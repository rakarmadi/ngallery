package dev.raka.ngallery.vault

import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/*
 * Pure JVM crypto for the locked folder (no Android classes: unit-tested on the JVM).
 *
 * Chunk stream (used by vault item files and .ngv backups):
 *   frame = u32 plaintextLength (big-endian) | AES-256-GCM(ciphertext + 16-byte tag)
 *   nonce = 8-byte random stream prefix | u32 chunk index
 *   AAD   = u32 chunk index | u8 final flag
 * Every frame but the last holds exactly chunkSize bytes; the last has final=1 and 0..chunkSize bytes.
 * Reordering, dropping or truncating frames fails authentication.
 */
object VaultCrypto {
    const val TAG = 16
    const val KEY = 32
    private val rng = SecureRandom()

    fun random(n: Int) = ByteArray(n).also(rng::nextBytes)

    fun pbkdf2(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, KEY * 8)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /** nonce(12) | ciphertext | tag. For small blobs: keys, metadata, thumbnails. */
    fun seal(key: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
        val nonce = random(12)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
        c.updateAAD(aad)
        return nonce + c.doFinal(plain)
    }

    /** Throws AEADBadTagException on a wrong key or tampered blob. */
    fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray {
        if (sealed.size < 12 + TAG) throw AEADBadTagException("short")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, sealed, 0, 12))
        c.updateAAD(aad)
        return c.doFinal(sealed, 12, sealed.size - 12)
    }

    fun sha256() = MessageDigest.getInstance("SHA-256")

    internal fun nonce(prefix: ByteArray, index: Int) = ByteBuffer.allocate(12).put(prefix).putInt(index).array()
    internal fun aad(index: Int, final: Boolean) = ByteBuffer.allocate(5).putInt(index).put(if (final) 1 else 0).array()

    internal fun chunkCipher(mode: Int, key: ByteArray, prefix: ByteArray, index: Int, final: Boolean): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce(prefix, index)))
            updateAAD(aad(index, final))
        }
}

/** Encrypting side of the chunk stream. Holds one chunk back so the last one can be flagged final on close(). */
class ChunkOutputStream(
    private val out: OutputStream,
    private val key: ByteArray,
    private val prefix: ByteArray,
    private val chunkSize: Int,
) : OutputStream() {
    private val buf = ByteArray(chunkSize)
    private var n = 0
    private var index = 0
    private var closed = false

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        var o = off
        var left = len
        while (left > 0) {
            // A full buffer is emitted only when more data follows: then it is certainly not the last chunk.
            if (n == chunkSize) emit(final = false)
            val k = minOf(left, chunkSize - n)
            System.arraycopy(b, o, buf, n, k)
            n += k; o += k; left -= k
        }
    }

    private fun emit(final: Boolean) {
        val ct = VaultCrypto.chunkCipher(Cipher.ENCRYPT_MODE, key, prefix, index, final).doFinal(buf, 0, n)
        out.write(ByteBuffer.allocate(4).putInt(n).array())
        out.write(ct)
        index++
        n = 0
    }

    override fun flush() = out.flush()

    /** Writes the final chunk (always shorter than chunkSize, possibly empty). Does not close the underlying stream. */
    fun finish() {
        if (closed) return
        closed = true
        if (n == chunkSize) emit(final = false)
        emit(final = true)
        out.flush()
    }

    override fun close() {
        finish()
        out.close()
    }
}

/** Sequential decrypting side of the chunk stream. Throws AEADBadTagException / EOFException on tampering. */
class ChunkInputStream(
    private val input: InputStream,
    private val key: ByteArray,
    private val prefix: ByteArray,
    private val chunkSize: Int,
) : InputStream() {
    private var buf = ByteArray(0)
    private var pos = 0
    private var index = 0
    private var done = false
    private val head = ByteArray(4)

    private fun fill(): Boolean {
        while (pos == buf.size) {
            if (done) return false
            readFully(input, head)
            val len = ByteBuffer.wrap(head).int
            if (len < 0 || len > chunkSize) throw IOException("bad frame")
            val ct = ByteArray(len + VaultCrypto.TAG)
            readFully(input, ct)
            // The final frame is always shorter than chunkSize (see ChunkOutputStream.finish).
            val final = len < chunkSize
            buf = VaultCrypto.chunkCipher(Cipher.DECRYPT_MODE, key, prefix, index, final).doFinal(ct)
            pos = 0
            index++
            done = final
        }
        return true
    }

    override fun read(): Int = if (!fill()) -1 else buf[pos++].toInt() and 0xff

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!fill()) return -1
        val k = minOf(len, buf.size - pos)
        System.arraycopy(buf, pos, b, off, k)
        pos += k
        return k
    }

    /** True once the authenticated final chunk has been consumed (detects truncation at a chunk boundary). */
    val complete get() = done && pos == buf.size

    override fun close() = input.close()
}

internal fun readFully(input: InputStream, b: ByteArray) {
    var o = 0
    while (o < b.size) {
        val r = input.read(b, o, b.size - o)
        if (r < 0) throw EOFException()
        o += r
    }
}

/**
 * Vault item file:
 *   "NGVI" | u8 version=1 | u32 chunkSize | 8-byte prefix | u16 wrappedKeyLength | wrappedKey | chunk stream
 * wrappedKey = seal(MK, fileKey, aad = "NGVI" + prefix). Each file has its own random 256-bit key.
 */
object ItemFile {
    const val CHUNK = 64 * 1024
    private val MAGIC = "NGVI".toByteArray()
    private const val FRAME = 4 + CHUNK + VaultCrypto.TAG

    class Written(val length: Long, val sha256: ByteArray)

    fun write(input: InputStream, dst: File, mk: ByteArray): Written {
        val fileKey = VaultCrypto.random(VaultCrypto.KEY)
        try {
            val prefix = VaultCrypto.random(8)
            val wrapped = VaultCrypto.seal(mk, fileKey, MAGIC + prefix)
            val md = VaultCrypto.sha256()
            var total = 0L
            dst.outputStream().use { fos ->
                val out = fos.buffered(256 * 1024)
                out.write(MAGIC)
                out.write(1)
                out.write(ByteBuffer.allocate(4).putInt(CHUNK).array())
                out.write(prefix)
                out.write(ByteBuffer.allocate(2).putShort(wrapped.size.toShort()).array())
                out.write(wrapped)
                val enc = ChunkOutputStream(out, fileKey, prefix, CHUNK)
                val b = ByteArray(CHUNK)
                while (true) {
                    val r = input.read(b)
                    if (r < 0) break
                    md.update(b, 0, r)
                    enc.write(b, 0, r)
                    total += r
                }
                enc.finish()
                fos.fd.sync()
            }
            return Written(total, md.digest())
        } finally {
            fileKey.fill(0)
        }
    }

    /** Random-access plaintext reader. Caches the last decrypted chunk (sequential reads decrypt each chunk once). */
    class Reader(file: File, mk: ByteArray) : AutoCloseable {
        private val raf = RandomAccessFile(file, "r")
        private val key: ByteArray
        private val prefix = ByteArray(8)
        private val dataStart: Long
        private val chunkCount: Int
        val length: Long

        init {
            try {
                val magic = ByteArray(4)
                raf.readFully(magic)
                if (!magic.contentEquals(MAGIC) || raf.read() != 1) throw IOException("not a vault file")
                if (raf.readInt() != CHUNK) throw IOException("chunk size")
                raf.readFully(prefix)
                val wrapped = ByteArray(raf.readUnsignedShort())
                raf.readFully(wrapped)
                key = VaultCrypto.open(mk, wrapped, MAGIC + prefix)
                dataStart = raf.filePointer
                val payload = raf.length() - dataStart
                // All frames are full except the last (4 + 0..CHUNK + 16 bytes).
                val full = (payload - 4 - VaultCrypto.TAG) / FRAME
                val lastLen = payload - full * FRAME - 4 - VaultCrypto.TAG
                if (payload < 4 + VaultCrypto.TAG || lastLen < 0 || lastLen > CHUNK) throw IOException("truncated")
                chunkCount = full.toInt() + 1
                length = full * CHUNK + lastLen
            } catch (t: Throwable) {
                runCatching { raf.close() }
                throw t
            }
        }

        private var cachedIndex = -1
        private var cached = ByteArray(0)

        private fun chunk(i: Int): ByteArray {
            if (i == cachedIndex) return cached
            val final = i == chunkCount - 1
            raf.seek(dataStart + i.toLong() * FRAME)
            val len = raf.readInt()
            if (len < 0 || len >= CHUNK && final || len != CHUNK && !final) throw IOException("bad frame")
            val ct = ByteArray(len + VaultCrypto.TAG)
            raf.readFully(ct)
            cached = VaultCrypto.chunkCipher(Cipher.DECRYPT_MODE, key, prefix, i, final).doFinal(ct)
            cachedIndex = i
            return cached
        }

        /** Reads up to [len] plaintext bytes at [position]; -1 at end. */
        fun read(position: Long, b: ByteArray, off: Int, len: Int): Int {
            if (position < 0 || off < 0 || len < 0 || off > b.size || len > b.size - off) {
                throw IllegalArgumentException("invalid read bounds")
            }
            if (len == 0) return 0
            if (position >= length) return -1
            val i = (position / CHUNK).toInt()
            val c = chunk(i)
            val within = (position - i.toLong() * CHUNK).toInt()
            val k = minOf(len, c.size - within)
            System.arraycopy(c, within, b, off, k)
            return k
        }

        fun stream(from: Long = 0): InputStream = object : InputStream() {
            var p = from
            override fun read(): Int {
                val one = ByteArray(1)
                return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                val r = this@Reader.read(p, b, off, len)
                if (r > 0) p += r
                return r
            }
            override fun skip(n: Long): Long {
                val k = minOf(n, length - p).coerceAtLeast(0)
                p += k
                return k
            }
            override fun available() = minOf(Int.MAX_VALUE.toLong(), length - p).toInt()
        }

        override fun close() {
            key.fill(0)
            cached.fill(0)
            raf.close()
        }
    }
}

