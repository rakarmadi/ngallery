package dev.raka.ngallery.baselineprofile

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Run on a physical device with a populated gallery, not an emulator used for development. */
@RunWith(AndroidJUnit4::class)
class GalleryBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test fun coldStart() = rule.measureRepeated(
        packageName = "dev.raka.ngallery", metrics = listOf(StartupTimingMetric()),
        compilationMode = CompilationMode.Partial(), startupMode = StartupMode.COLD, iterations = 5,
        setupBlock = { grantMedia() },
    ) { startActivityAndWait() }

    @Test fun timelineScroll() = rule.measureRepeated(
        packageName = "dev.raka.ngallery", metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(), iterations = 5,
        setupBlock = {
            grantMedia()
            pressHome()
            startActivityAndWait()
            device.wait(Until.hasObject(By.text("Foto")), 5_000)
        },
    ) {
        val grid = checkNotNull(device.findObject(By.scrollable(true))) { "Timeline unavailable; populate the gallery and grant access" }
        grid.fling(Direction.DOWN)
        grid.fling(Direction.UP)
        device.waitForIdle()
    }
}

private fun androidx.benchmark.macro.MacrobenchmarkScope.grantMedia() {
    for (p in listOf("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "ACCESS_MEDIA_LOCATION")) {
        device.executeShellCommand("pm grant $packageName android.permission.$p")
    }
}
