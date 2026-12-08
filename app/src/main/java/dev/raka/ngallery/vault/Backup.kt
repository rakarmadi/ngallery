package dev.raka.ngallery.vault

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.AEADBadTagException

/**
 * .ngv backup (pure JVM):
 *   "NGV1" | u8 version=1 | 16-byte salt | u32 iterations | 8-byte prefix | u32 chunkSize | chunk stream (see VaultCrypto)
 * key = PBKDF2-HMAC-SHA256(password, salt, iterations). The decrypted stream is a container:
 *   "NGVC" | { u8 1 | u32 metaLen | meta JSON | u32 thumbLen | thumb JPEG | u64 contentLen | content }* | u8 0
 * Plaintext only exists in memory, one chunk at a time.
 */
object Backup {
    const val ITERATIONS = 600_000
    const val CHUNK = 1 shl 20
    private val MAGIC = "NGV1".toByteArray()
    private val INNER = "NGVC".toByteArray()

    class WrongPassword : Exception()

    class Entry(val meta: ByteArray, val thumb: ByteArray, val length: Long, val open: () -> InputStream)

    /** [onBytes] gets the running count of content bytes written. Throws if an entry's stream length differs. */
    fun write(out: OutputStream, password: CharArray, entries: List<Entry>, iterations: Int = ITERATIONS, onBytes: (Long) -> Unit = {}) {
        val salt = VaultCrypto.random(16)
        val prefix = VaultCrypto.random(8)
        val key = VaultCrypto.pbkdf2(password, salt, iterations)
        try {
            val head = DataOutputStream(out)
            head.write(MAGIC); head.write(1); head.write(salt); head.writeInt(iterations); head.write(prefix); head.writeInt(CHUNK)
            val enc = ChunkOutputStream(out, key, prefix, CHUNK)
            val d = DataOutputStream(enc)
            d.write(INNER)
            var done = 0L
            val buf = ByteArray(256 * 1024)
            for (e in entries) {
                d.write(1)
                d.writeInt(e.meta.size); d.write(e.meta)
                d.writeInt(e.thumb.size); d.write(e.thumb)
                d.writeLong(e.length)
                var n = 0L
                e.open().use { src ->
                    while (true) {
                        val r = src.read(buf)
                        if (r < 0) break
                        d.write(buf, 0, r)
                        n += r; done += r
                        onBytes(done)
                    }
                }
                if (n != e.length) throw IOException("length changed while exporting")
            }
            d.write(0)
            d.flush()
            enc.finish()
        } finally {
            key.fill(0)
        }
    }

    class Item(val meta: ByteArray, val thumb: ByteArray, val length: Long, val content: InputStream)

    /** Sequential reader. Consume (or ignore) each item's content before calling [next] again. */
    class Reader(input: InputStream, password: CharArray) : AutoCloseable {
        private val src = BufferedInputStream(input, CHUNK + 64)
        private val d: DataInputStream
        private val dec: ChunkInputStream
        private var current: Bounded? = null
        private val key: ByteArray

        init {
            var derived: ByteArray? = null
            try {
                val h = DataInputStream(src)
                val magic = ByteArray(4); h.readFully(magic)
                if (!magic.contentEquals(MAGIC) || h.read() != 1) throw IOException("not an nGallery backup")
                val salt = ByteArray(16); h.readFully(salt)
                val iterations = h.readInt()
                // Hostile files must not make us spin for hours.
                if (iterations !in 1..10_000_000) throw IOException("bad iterations")
                val prefix = ByteArray(8); h.readFully(prefix)
                val chunk = h.readInt()
                if (chunk !in 1..(16 shl 20)) throw IOException("bad chunk size")
                derived = VaultCrypto.pbkdf2(password, salt, iterations)
                key = derived
                dec = ChunkInputStream(src, key, prefix, chunk)
                d = DataInputStream(dec)
                val inner = ByteArray(4)
                try {
                    d.readFully(inner)
                } catch (e: AEADBadTagException) {
                    throw WrongPassword()
                }
                if (!inner.contentEquals(INNER)) throw IOException("bad container")
            } catch (t: Throwable) {
                derived?.fill(0)
                runCatching { src.close() }
                throw t
            }
        }

        fun next(): Item? {
            current?.let { while (it.skip(Long.MAX_VALUE) > 0) Unit }
            when (d.read()) {
                0 -> {
                    if (dec.read() != -1) throw IOException("trailing data")
                    return null
                }
                1 -> Unit
                else -> throw IOException("bad container")
            }
            val meta = ByteArray(d.readInt().also { if (it !in 0..(1 shl 20)) throw IOException("bad meta") }).also(d::readFully)
            val thumb = ByteArray(d.readInt().also { if (it !in 0..(16 shl 20)) throw IOException("bad thumb") }).also(d::readFully)
            val len = d.readLong()
            if (len < 0) throw IOException("bad length")
            return Item(meta, thumb, len, Bounded(d, len).also { current = it })
        }

        // Every chunk builds its cipher from [key]: zero it only when done.
        override fun close() {
            key.fill(0)
            src.close()
        }
    }

    private class Bounded(private val input: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int {
            if (left <= 0) return -1
            val b = input.read()
            if (b < 0) throw IOException("truncated")
            left--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val r = input.read(b, off, minOf(len.toLong(), left).toInt())
            if (r < 0) throw IOException("truncated")
            left -= r
            return r
        }

        override fun skip(n: Long): Long {
            val buf = ByteArray(64 * 1024)
            var s = 0L
            while (s < n && left > 0) {
                val r = read(buf, 0, minOf(buf.size.toLong(), n - s).toInt())
                if (r < 0) break
                s += r
            }
            return s
        }

        override fun close() = Unit
    }
}
