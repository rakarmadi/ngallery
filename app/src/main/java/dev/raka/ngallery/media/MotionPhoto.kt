package dev.raka.ngallery.media

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.nio.channels.FileChannel

/**
 * Motion Photo: an MP4 embedded in a JPEG/HEIC still. Two containers are supported:
 *  - Google XMP (`Camera:MotionPhoto`/`GCamera:MicroVideo`): the Container:Directory item with
 *    `Item:Semantic="MotionPhoto"` gives `Item:Length` (video = last Length bytes), or
 *    `GCamera:MicroVideoOffset` counts the video length back from EOF.
 *  - Samsung SEF trailer: little-endian SEFH directory near EOF; entry type 0x0a30
 *    ("MotionPhoto_Data") holds the MP4. Layout per ExifTool (Image::ExifTool::Samsung):
 *    each block ends with u32 length + 4-char type; the SEFT block's data starts with "SEFH",
 *    u32 version, u32 count, then 12-byte entries (u16 pad, u16 type, u32 negative offset from
 *    the SEFH start, u32 size). Entry data = u32 type copy, u32 name length, name, value.
 */
object MotionPhoto {
    private const val HEAD = 128 * 1024
    private const val TAIL = 64 * 1024 // SEF directory sits at EOF and is small
    private val NONE = 0L..-1L

    private val motionCache = LruCache<String, Boolean>(4096)
    private val rangeCache = LruCache<String, LongRange>(512)

    /** True when the still contains an embedded video. Cached by id+size (grid badge). */
    suspend fun isMotion(cr: ContentResolver, item: MediaItem): Boolean {
        if (item.video) return false
        val key = "${item.id}:${item.size}"
        motionCache.get(key)?.let { return it }
        return analyze(cr, item, key).first
    }

    /** Byte range of the embedded MP4 inside the still's file, or null. */
    suspend fun locate(cr: ContentResolver, item: MediaItem): LongRange? {
        if (item.video) return null
        val key = "${item.id}:${item.size}"
        rangeCache.get(key)?.let { return if (it == NONE) null else it }
        return analyze(cr, item, key).second
    }

    /** XMP (MediaStore column on Android 14+, else the file head), then the SEF trailer; fills both caches. */
    private suspend fun analyze(cr: ContentResolver, item: MediaItem, key: String): Pair<Boolean, LongRange?> =
        withContext(Dispatchers.IO) {
            var motion = false
            var range: LongRange? = null
            val colXmp = queryXmp(cr, item.uri)
            runCatching {
                cr.openFileDescriptor(item.uri, "r")?.use { pfd ->
                    val ch = FileInputStream(pfd.fileDescriptor).channel
                    val size = ch.size().takeIf { it > 0 } ?: item.size
                    val xmp = colXmp ?: extractXmpPacket(readAt(ch, 0, minOf(HEAD.toLong(), size).toInt()))
                    if (xmp != null) {
                        motion = xmpIsMotion(xmp)
                        val len = xmpVideoLength(xmp)
                        if (len != null && len in 1 until size && isMp4At(ch, size - len)) range = (size - len) until size
                    }
                    if (range == null) {
                        val tailBase = maxOf(0L, size - TAIL)
                        val tail = readAt(ch, tailBase, (size - tailBase).toInt())
                        val entry = sefVideoEntryRange(tail, tailBase)
                        if (entry != null) {
                            motion = true
                            range = sefVideo(ch, entry)
                        } else if (!motion) {
                            markerVideoRange(tail, tailBase, size)?.let { motion = true; range = it }
                        }
                    }
                }
            }
            motionCache.put(key, motion)
            rangeCache.put(key, range ?: NONE)
            motion to range
        }

    /** The MP4 inside a SEF entry: usually after a (u32 type, u32 name length, name) header, else the whole entry. */
    private fun sefVideo(ch: FileChannel, entry: LongRange): LongRange? {
        val hdr = readAt(ch, entry.first, 64)
        if (ascii(hdr, 4, 4) == "ftyp") return entry
        val nameLen = if (hdr.size >= 8) le32(hdr, 4).toInt() else -1
        return if (nameLen in 1..48 && ascii(hdr, 8 + nameLen + 4, 4) == "ftyp") (entry.first + 8 + nameLen)..entry.last else null
    }

    private fun queryXmp(cr: ContentResolver, uri: Uri): ByteArray? {
        if (Build.VERSION.SDK_INT < 34) return null
        return runCatching {
            cr.query(uri, arrayOf(MediaStore.MediaColumns.XMP), null, null, null)?.use { c ->
                if (!c.moveToFirst() || c.columnCount == 0) null
                else runCatching { c.getBlob(0) }.getOrNull() ?: c.getString(0)?.toByteArray(Charsets.ISO_8859_1)
            }
        }.getOrNull()
    }

    private fun isMp4At(ch: FileChannel, off: Long): Boolean {
        if (off < 0) return false
        val b = readAt(ch, off, 12)
        return b.size >= 8 && ascii(b, 4, 4) == "ftyp"
    }

    private fun readAt(ch: FileChannel, off: Long, len: Int): ByteArray {
        val buf = java.nio.ByteBuffer.allocate(len)
        var total = 0
        while (total < len) {
            val n = ch.read(buf, off + total)
            if (n < 0) break
            total += n
        }
        return if (total == len) buf.array() else buf.array().copyOf(total)
    }
}

/** Serves only [start, start+length) of the wrapped source: the embedded clip inside a still. */
@UnstableApi
class ByteRangeDataSource(
    private val upstream: DataSource,
    private val start: Long,
    private val length: Long,
) : DataSource {
    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        val rel = dataSpec.position.coerceIn(0L, length)
        remaining = length - rel
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) remaining = minOf(remaining, dataSpec.length)
        upstream.open(dataSpec.buildUpon().setPosition(start + rel).setLength(remaining).build())
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, readLength: Int): Int {
        if (readLength == 0) return 0
        if (remaining <= 0L) return C.RESULT_END_OF_INPUT
        val n = upstream.read(buffer, offset, minOf(readLength.toLong(), remaining).toInt())
        if (n > 0) remaining -= n
        return n
    }

    override fun getUri(): Uri? = upstream.uri
    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)
    override fun close() = upstream.close()
}

// ---- Pure parsers (no Android classes: unit-tested on the JVM) ----

private val XMP_START = "<x:xmpmeta".toByteArray(Charsets.ISO_8859_1)
private val XMP_END = "</x:xmpmeta>".toByteArray(Charsets.ISO_8859_1)
private val SEF_MARKER = "MotionPhoto_Data".toByteArray(Charsets.ISO_8859_1)
private val FTYP = "ftyp".toByteArray(Charsets.ISO_8859_1)

internal fun le16(b: ByteArray, off: Int) = (b[off].toInt() and 0xff) or (b[off + 1].toInt() and 0xff shl 8)

internal fun le32(b: ByteArray, off: Int): Long =
    (b[off].toLong() and 0xff) or (b[off + 1].toLong() and 0xff shl 8) or
        (b[off + 2].toLong() and 0xff shl 16) or (b[off + 3].toLong() and 0xff shl 24)

private fun be32(b: ByteArray, off: Int): Long =
    (b[off].toLong() and 0xff shl 24) or (b[off + 1].toLong() and 0xff shl 16) or
        (b[off + 2].toLong() and 0xff shl 8) or (b[off + 3].toLong() and 0xff)

private fun be64(b: ByteArray, off: Int): Long =
    (be32(b, off) shl 32) or be32(b, off + 4)

internal fun ascii(b: ByteArray, off: Int, len: Int): String =
    if (off < 0 || off + len > b.size) "" else String(b, off, len, Charsets.ISO_8859_1)

private fun indexOf(hay: ByteArray, needle: ByteArray, from: Int = 0, until: Int = hay.size): Int {
    if (needle.isEmpty() || hay.size < needle.size) return -1
    val last = minOf(until, hay.size) - needle.size
    var i = maxOf(from, 0)
    while (i <= last) {
        var j = 0
        while (j < needle.size && hay[i + j] == needle[j]) j++
        if (j == needle.size) return i
        i++
    }
    return -1
}

/** The XMP packet inside a file head, or null. */
internal fun extractXmpPacket(head: ByteArray): ByteArray? {
    val start = indexOf(head, XMP_START)
    if (start < 0) return null
    val end = indexOf(head, XMP_END, start)
    return if (end < 0) null else head.copyOfRange(start, end + XMP_END.size)
}

private val RX_MOTION_ATTR = Regex("""(?:Camera|GCamera):(?:MotionPhoto|MicroVideo)="1"""")
private val RX_SEMANTIC = Regex("""Item:Semantic="MotionPhoto"""")
private val RX_OFFSET = Regex("""MicroVideoOffset="(\d+)"""")
private val RX_LEN_ATTR = Regex("""Item:Length="(\d+)"""")
private val RX_LEN_ELEM = Regex("""Item:Length>(\d+)<""")

internal fun xmpIsMotion(xmp: ByteArray): Boolean {
    val s = String(xmp, Charsets.ISO_8859_1)
    return RX_MOTION_ATTR.containsMatchIn(s) || RX_SEMANTIC.containsMatchIn(s) || s.contains(">MotionPhoto<")
}

/** Video byte length per XMP (= distance from EOF to the video start), or null when unknown. */
internal fun xmpVideoLength(xmp: ByteArray): Long? {
    val s = String(xmp, Charsets.ISO_8859_1)
    RX_OFFSET.find(s)?.let { return it.groupValues[1].toLongOrNull() }
    val sem = RX_SEMANTIC.find(s) ?: Regex(""">MotionPhoto<""").find(s) ?: return null
    // Item:Length of the same directory entry (rdf:li), not the Primary item's.
    val from = s.lastIndexOf("<rdf:li", sem.range.first).takeIf { it >= 0 } ?: maxOf(0, sem.range.first - 400)
    val to = s.indexOf("</rdf:li>", sem.range.last).takeIf { it >= 0 } ?: minOf(s.length, sem.range.last + 400)
    val entry = s.substring(from, to)
    return RX_LEN_ATTR.find(entry)?.groupValues?.get(1)?.toLongOrNull()
        ?: RX_LEN_ELEM.find(entry)?.groupValues?.get(1)?.toLongOrNull()
}

/**
 * Absolute byte range of the SEF "MotionPhoto_Data" entry *including* its 8+nameLen header,
 * or null when the tail has no SEF trailer. [tail] must be the last bytes of the file and
 * [tailBase] the absolute offset of tail[0].
 */
internal fun sefVideoEntryRange(tail: ByteArray, tailBase: Long): LongRange? {
    val n = tail.size
    if (n < 14 || tail[n - 6] != 0.toByte() || tail[n - 5] != 0.toByte() || ascii(tail, n - 4, 4) != "SEFT") return null
    var blockEnd = n
    while (blockEnd >= 8) {
        val len = le32(tail, blockEnd - 8)
        val type = ascii(tail, blockEnd - 4, 4)
        if (type.any { !it.isLetterOrDigit() }) return null
        if (len < 4 || len >= 0x10000 || len + 8 > blockEnd) return null
        val blockStart = blockEnd - 8 - len.toInt()
        if (blockStart < 0) return null
        if (type != "SEFT") {
            blockEnd = blockStart
            continue
        }
        if (ascii(tail, blockStart, 4) != "SEFH") return null
        val count = le32(tail, blockStart + 8)
        if (12 + 12 * count > len) return null
        val dirPos = tailBase + blockStart
        var i = 0L
        while (i < count) {
            val e = blockStart + 12 + (12 * i).toInt()
            val entryType = le16(tail, e + 2)
            val noff = le32(tail, e + 4)
            val size = le32(tail, e + 8)
            if (noff > dirPos || size > noff || size < 8) return null
            if (entryType == 0x0A30) {
                val start = dirPos - noff
                return start..(start + size - 1)
            }
            i++
        }
        return null
    }
    return null
}

/** Fallback: ASCII "MotionPhoto_Data" marker followed by an MP4 ftyp box; the end comes from a box walk. */
internal fun markerVideoRange(tail: ByteArray, tailBase: Long, fileSize: Long): LongRange? {
    val m = indexOf(tail, SEF_MARKER)
    if (m < 0) return null
    val ftyp = indexOf(tail, FTYP, m + SEF_MARKER.size, minOf(tail.size, m + SEF_MARKER.size + 256))
    if (ftyp < 4) return null
    val end = mp4DataEnd(tail, ftyp - 4).takeIf { it > 0 } ?: tail.size
    val absStart = tailBase + ftyp - 4
    val absEnd = minOf(tailBase + end, fileSize) - 1
    return if (absEnd > absStart) absStart..absEnd else null
}

/** Walks MP4 top-level boxes from [off]; returns the end of the last valid box, or -1 when truncated/invalid. */
internal fun mp4DataEnd(buf: ByteArray, off: Int): Int {
    var pos = off
    while (pos + 8 <= buf.size) {
        var size = be32(buf, pos)
        val type = ascii(buf, pos + 4, 4)
        if (type.any { !it.isLetterOrDigit() }) break // not a box: whatever follows the MP4
        when {
            size == 1L -> {
                if (pos + 16 > buf.size) return -1
                size = be64(buf, pos + 8)
                if (size < 16) return -1
            }
            size == 0L -> return buf.size // box extends to end of data
            size < 8 -> return -1
        }
        if (size > buf.size - pos) return -1
        pos += size.toInt()
    }
    return if (pos > off) pos else -1
}
