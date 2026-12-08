package dev.raka.ngallery.vault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.random.Random

class VaultCryptoTest {
    private val mk = VaultCrypto.random(32)

    private fun roundtrip(size: Int): Pair<File, ByteArray> {
        val data = Random(size).nextBytes(size)
        val f = File.createTempFile("vault", ".bin").apply { deleteOnExit() }
        val w = ItemFile.write(ByteArrayInputStream(data), f, mk)
        assertEquals(size.toLong(), w.length)
        assertArrayEquals(VaultCrypto.sha256().digest(data), w.sha256)
        ItemFile.Reader(f, mk).use { r ->
            assertEquals(size.toLong(), r.length)
            assertArrayEquals(data, r.stream().readBytes())
        }
        return f to data
    }

    @Test fun itemFileSizes() {
        for (size in listOf(0, 1, ItemFile.CHUNK - 1, ItemFile.CHUNK, ItemFile.CHUNK + 1, 3 * ItemFile.CHUNK)) roundtrip(size)
    }

    @Test fun randomAccess() {
        val (f, data) = roundtrip(5 * ItemFile.CHUNK + 1234)
        ItemFile.Reader(f, mk).use { r ->
            val rnd = Random(7)
            repeat(200) {
                val pos = rnd.nextLong(data.size.toLong())
                val buf = ByteArray(rnd.nextInt(1, 100_000))
                val n = r.read(pos, buf, 0, buf.size)
                assertTrue(n > 0)
                assertArrayEquals(data.copyOfRange(pos.toInt(), pos.toInt() + n), buf.copyOf(n))
            }
            assertEquals(-1, r.read(data.size.toLong(), ByteArray(1), 0, 1))
            assertArrayEquals(data.copyOfRange(ItemFile.CHUNK + 5, data.size), r.stream(ItemFile.CHUNK + 5L).readBytes())
        }
    }

    private fun assertBroken(f: File) {
        try {
            ItemFile.Reader(f, mk).use { it.stream().readBytes() }
            fail("tampered file decrypted")
        } catch (_: Exception) {
        }
    }

    @Test fun flippedByteFails() {
        val (f, _) = roundtrip(2 * ItemFile.CHUNK + 10)
        RandomAccessFile(f, "rw").use { it.seek(it.length() / 2); val b = it.read(); it.seek(it.length() / 2); it.write(b xor 1) }
        assertBroken(f)
    }

    @Test fun truncationFails() {
        val (f, _) = roundtrip(2 * ItemFile.CHUNK + 10)
        // Drop the whole final frame: what remains still parses as frames but the last is not flagged final.
        RandomAccessFile(f, "rw").use { it.setLength(it.length() - (4 + 10 + 16)) }
        assertBroken(f)
    }

    @Test fun swappedChunksFail() {
        val (f, _) = roundtrip(3 * ItemFile.CHUNK + 10)
        val frame = 4 + ItemFile.CHUNK + 16
        RandomAccessFile(f, "rw").use { raf ->
            val start = raf.length() - (4 + 10 + 16) - 3L * frame
            val a = ByteArray(frame); val b = ByteArray(frame)
            raf.seek(start); raf.readFully(a); raf.readFully(b)
            raf.seek(start); raf.write(b); raf.write(a)
        }
        assertBroken(f)
    }

    @Test fun wrongMasterKeyFails() {
        val (f, _) = roundtrip(100)
        try {
            ItemFile.Reader(f, VaultCrypto.random(32)).close()
            fail()
        } catch (_: Exception) {
        }
    }

    @Test fun pinWrap() {
        val salt = VaultCrypto.random(16)
        val k = VaultCrypto.pbkdf2("123456".toCharArray(), salt, 1000)
        val sealed = VaultCrypto.seal(k, mk, "pin".toByteArray())
        assertArrayEquals(mk, VaultCrypto.open(VaultCrypto.pbkdf2("123456".toCharArray(), salt, 1000), sealed, "pin".toByteArray()))
        try {
            VaultCrypto.open(VaultCrypto.pbkdf2("123457".toCharArray(), salt, 1000), sealed, "pin".toByteArray())
            fail()
        } catch (_: javax.crypto.AEADBadTagException) {
        }
    }

    private fun backup(entries: List<ByteArray>, password: String): ByteArray {
        val out = ByteArrayOutputStream()
        Backup.write(out, password.toCharArray(), entries.mapIndexed { i, c ->
            Backup.Entry("""{"i":$i}""".toByteArray(), byteArrayOf(i.toByte()), c.size.toLong()) { ByteArrayInputStream(c) }
        }, iterations = 1000)
        return out.toByteArray()
    }

    @Test fun backupRoundtrip() {
        val contents = listOf(ByteArray(0), Random(1).nextBytes(Backup.CHUNK * 2 + 7), Random(2).nextBytes(10))
        val ngv = backup(contents, "correct horse")
        Backup.Reader(ByteArrayInputStream(ngv), "correct horse".toCharArray()).use { r ->
            // Item 1 is skipped without reading: next() must drain it.
            val a = r.next()!!; assertArrayEquals(contents[0], a.content.readBytes())
            val b = r.next()!!; assertEquals(contents[1].size.toLong(), b.length); assertArrayEquals(byteArrayOf(1), b.thumb)
            val c = r.next()!!; assertArrayEquals("""{"i":2}""".toByteArray(), c.meta); assertArrayEquals(contents[2], c.content.readBytes())
            assertNull(r.next())
        }
    }

    @Test(expected = Backup.WrongPassword::class)
    fun backupWrongPassword() {
        Backup.Reader(ByteArrayInputStream(backup(listOf(ByteArray(5)), "correct horse")), "wrong horse".toCharArray())
    }

    @Test fun truncatedBackupFails() {
        val ngv = backup(listOf(Random(3).nextBytes(Backup.CHUNK + 100)), "pw-pw-pw-pw")
        try {
            Backup.Reader(ByteArrayInputStream(ngv.copyOf(ngv.size - 50)), "pw-pw-pw-pw".toCharArray()).use { r ->
                while (true) { val it = r.next() ?: break; it.content.readBytes() }
            }
            fail("truncated backup accepted")
        } catch (_: Exception) {
        }
    }

    @Test fun readerRejectsInvalidReadBounds() {
        val (f, _) = roundtrip(64)
        ItemFile.Reader(f, mk).use { r ->
            val buf = ByteArray(16)
            assertEquals(0, r.read(0, buf, 0, 0))
            for (bad in listOf<() -> Int>(
                { r.read(-1, buf, 0, 4) },
                { r.read(0, buf, -1, 4) },
                { r.read(0, buf, 0, -1) },
                { r.read(0, buf, 12, 8) },
            )) {
                try {
                    bad()
                    fail("invalid bounds accepted")
                } catch (_: IllegalArgumentException) {
                }
            }
        }
    }

    @Test fun vaultPathAndNameSanitization() {
        assertEquals("photo.jpg", Vault.safeFileName("photo.jpg", "fallback.bin"))
        assertEquals(".._.._etc_passwd", Vault.safeFileName("../../etc/passwd", "fallback.bin"))
        assertEquals("fallback.bin", Vault.safeFileName("..", "fallback.bin"))
        assertEquals("fallback.bin", Vault.safeFileName(".", "fallback.bin"))
        assertEquals("fallback.bin", Vault.safeFileName("   ", "fallback.bin"))

        assertEquals("DCIM/Camera/", Vault.safeRelativePath("DCIM/Camera/"))
        assertEquals("Pictures/nGallery/", Vault.safeRelativePath("DCIM/../../Download/"))
        assertEquals("Pictures/nGallery/", Vault.safeRelativePath("Download/Secret/"))
        assertEquals("Pictures/nGallery/", Vault.safeRelativePath(""))
    }
}
