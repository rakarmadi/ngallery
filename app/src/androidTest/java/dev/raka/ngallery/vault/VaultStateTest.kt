package dev.raka.ngallery.vault

import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class VaultStateTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun testCorruptStateCannotBeReplaced() {
        val root = File(instrumentation.targetContext.cacheDir, "vault-state-test").apply { deleteRecursively(); mkdirs() }
        try {
            val context = object : ContextWrapper(instrumentation.targetContext) {
                override fun getFilesDir() = File(root, "files").apply { mkdirs() }
                override fun getNoBackupFilesDir() = File(root, "noBackup").apply { mkdirs() }
                override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
            }
            val state = File(context.noBackupFilesDir, "vault.json").apply { writeText("{broken") }
            val vault = Vault(context)
            assertTrue(vault.stateCorrupt)
            try {
                vault.createPin("123456".toCharArray())
                fail("corrupt state must never be overwritten")
            } catch (_: IllegalStateException) { }
            assertEquals("{broken", state.readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun testMissingStateWithExistingFilesRequiresRecovery() {
        val root = File(instrumentation.targetContext.cacheDir, "vault-missing-test").apply { deleteRecursively(); mkdirs() }
        try {
            val context = object : ContextWrapper(instrumentation.targetContext) {
                override fun getFilesDir() = File(root, "files").apply { mkdirs() }
                override fun getNoBackupFilesDir() = File(root, "noBackup").apply { mkdirs() }
                override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
            }
            File(context.filesDir, "vault").apply { mkdirs() }.resolve("old.bin").writeBytes(byteArrayOf(1))
            assertTrue(Vault(context).stateCorrupt)
        } finally { root.deleteRecursively() }
    }
}
