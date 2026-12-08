package dev.raka.ngallery.vault

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class BackupTest {
    private fun backup(): ByteArray {
        val bytes = "private image".toByteArray()
        val out = ByteArrayOutputStream()
        Backup.write(out, "correct password".toCharArray(), listOf(
            Backup.Entry("meta".toByteArray(), "thumb".toByteArray(), bytes.size.toLong()) { ByteArrayInputStream(bytes) },
        ), iterations = 10)
        return out.toByteArray()
    }

    @Test fun roundTrip() {
        Backup.Reader(ByteArrayInputStream(backup()), "correct password".toCharArray()).use { reader ->
            val item = reader.next()!!
            assertEquals("meta", item.meta.toString(Charsets.UTF_8))
            assertEquals("private image", item.content.readBytes().toString(Charsets.UTF_8))
            assertNull(reader.next())
        }
    }

    @Test fun wrongPasswordRejected() {
        assertThrows(Backup.WrongPassword::class.java) {
            Backup.Reader(ByteArrayInputStream(backup()), "wrong password".toCharArray())
        }
    }

    @Test fun truncatedBackupRejected() {
        val data = backup()
        assertThrows(Exception::class.java) {
            Backup.Reader(ByteArrayInputStream(data.copyOf(data.size - 1)), "correct password".toCharArray()).use { reader ->
                while (reader.next() != null) Unit
            }
        }
    }

    @Test fun lengthMismatchRejected() {
        assertThrows(java.io.IOException::class.java) {
            Backup.write(ByteArrayOutputStream(), "password".toCharArray(), listOf(
                Backup.Entry(byteArrayOf(), byteArrayOf(), 9) { ByteArrayInputStream(byteArrayOf(1)) },
            ), iterations = 10)
        }
    }
}
