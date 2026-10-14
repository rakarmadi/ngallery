package dev.raka.ngallery.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Run: ANDROID_SERIAL=<device> ./gradlew :app:generateReleaseBaselineProfile. Uninstall any differently signed nGallery first. */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = "dev.raka.ngallery", includeInStartupProfile = true) {
        // Reinstall drops grants; without them the run only profiles onboarding.
        for (p in listOf("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "ACCESS_MEDIA_LOCATION")) {
            device.executeShellCommand("pm grant $packageName android.permission.$p")
        }
        pressHome()
        startActivityAndWait()
        device.wait(Until.hasObject(By.text("Foto")), 5_000)
        // Timeline scroll: the hot path (grid layout + thumbnail binding).
        device.findObject(By.scrollable(true))?.let { grid ->
            grid.fling(Direction.DOWN)
            grid.fling(Direction.DOWN)
            grid.fling(Direction.UP)
        }
        device.findObject(By.text("Album"))?.click()
        device.waitForIdle()
        device.findObject(By.text("Foto"))?.click()
        device.waitForIdle()
    }
}
