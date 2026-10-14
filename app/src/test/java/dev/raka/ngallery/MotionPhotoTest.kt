package dev.raka.ngallery

import dev.raka.ngallery.media.extractXmpPacket
import dev.raka.ngallery.media.markerVideoRange
import dev.raka.ngallery.media.mp4DataEnd
import dev.raka.ngallery.media.sefVideoEntryRange
import dev.raka.ngallery.media.xmpIsMotion
import dev.raka.ngallery.media.xmpVideoLength
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-parser coverage: Google Container directory, MicroVideoOffset, Samsung SEF trailer, plain JPEG. */
class MotionPhotoTest {
    private fun le16(v: Int) = byteArrayOf((v and 0xff).toByte(), (v shr 8 and 0xff).toByte())
    private fun le32(v: Long) = ByteArray(4) { (v shr (8 * it) and 0xff).toByte() }
    private fun be32(v: Long) = ByteArray(4) { (v shr (8 * (3 - it)) and 0xff).toByte() }
    private fun s(v: String) = v.toByteArray(Charsets.ISO_8859_1)

    /** ftyp box (24 B: size, type, major brand, 12 B minor version + brands) + mdat box with [payloadLen] bytes. */
    private fun mp4(payloadLen: Int): ByteArray =
        be32(24) + s("ftyp") + s("isom") + ByteArray(24 - 12) + be32((8 + payloadLen).toLong()) + s("mdat") + ByteArray(payloadLen)

    private fun xmpDirectory(length: Int) = s(
        """<x:xmpmeta xmlns:x="adobe:ns:meta/">
        <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
         <rdf:Description xmlns:Camera="http://ns.google.com/photos/1.0/camera/" Camera:MotionPhoto="1" Camera:MotionPhotoVersion="1">
          <Container:Directory xmlns:Container="http://ns.google.com/photos/1.0/container/" xmlns:Item="http://ns.google.com/photos/1.0/container/item/">
           <rdf:Seq>
            <rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0"/></rdf:li>
            <rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="$length"/></rdf:li>
           </rdf:Seq>
          </Container:Directory>
         </rdf:Description>
        </rdf:RDF>
        </x:xmpmeta>"""
    )

    private fun xmpMicroVideo(offset: Int) = s(
        """<x:xmpmeta xmlns:x="adobe:ns:meta/">
        <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
         <rdf:Description xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
          GCamera:MicroVideo="1" GCamera:MicroVideoVersion="1" GCamera:MicroVideoOffset="$offset"/>
        </rdf:RDF>
        </x:xmpmeta>"""
    )

    /** [pad] + entry data + SEFH dir + u32 len + "SEFT". Entry data sits right before the dir. */
    private fun sefTail(padSize: Int): Pair<ByteArray, LongRange> {
        val video = mp4(40)
        val entryData = le32(0x0A30L shl 16) + le32(16) + s("MotionPhoto_Data") + video
        val pad = ByteArray(padSize) { 0x11 }
        val dirPos = pad.size + entryData.size
        val entry = le16(0) + le16(0x0A30) + le32(entryData.size.toLong()) + le32(entryData.size.toLong())
        val sefh = s("SEFH") + le32(101) + le32(1) + entry
        val tail = pad + entryData + sefh + le32(sefh.size.toLong()) + s("SEFT")
        return tail to (pad.size.toLong()..(dirPos - 1L))
    }

    @Test
    fun containerDirectory() {
        val xmp = xmpDirectory(2_521_888)
        assertTrue(xmpIsMotion(xmp))
        assertEquals(2_521_888L, xmpVideoLength(xmp))
    }

    @Test
    fun containerDirectoryElementForm() {
        val xmp = s(
            """<x:xmpmeta><rdf:li rdf:parseType="Resource"><Container:Item>
            <Item:Semantic>MotionPhoto</Item:Semantic><Item:Mime>video/mp4</Item:Mime><Item:Length>333</Item:Length>
            </Container:Item></rdf:li></x:xmpmeta>"""
        )
        assertTrue(xmpIsMotion(xmp))
        assertEquals(333L, xmpVideoLength(xmp))
    }

    @Test
    fun microVideoOffset() {
        val xmp = xmpMicroVideo(2048)
        assertTrue(xmpIsMotion(xmp))
        assertEquals(2048L, xmpVideoLength(xmp))
    }

    @Test
    fun sefTrailer() {
        val (tail, expectedLocal) = sefTail(100)
        val tailBase = 1000L
        val r = sefVideoEntryRange(tail, tailBase)
        assertEquals((tailBase + expectedLocal.first)..(tailBase + expectedLocal.last), r)
    }

    @Test
    fun sefEntryHeaderYieldsMp4() {
        // locate() skips the entry header (u32 type, u32 name length, name) to reach the MP4.
        val (tail, entryLocal) = sefTail(0)
        val entry = sefVideoEntryRange(tail, 0)!!
        assertEquals(entryLocal, entry)
        val nameLenOff = (entry.first + 4).toInt()
        val nameLen = (tail[nameLenOff].toInt() and 0xff).toLong()
        assertEquals(16L, nameLen)
        val videoStart = (entry.first + 8 + nameLen).toInt()
        assertEquals("ftyp", String(tail, videoStart + 4, 4, Charsets.ISO_8859_1))
        assertEquals((videoStart + mp4(40).size - 1).toLong(), entry.last)
    }

    @Test
    fun markerFallback() {
        val video = mp4(24)
        val tail = ByteArray(50) { 0x22 } + s("MotionPhoto_Data") + ByteArray(4) + video + ByteArray(8)
        val r = markerVideoRange(tail, 0, tail.size.toLong())
        val start = 50 + 16 + 4
        assertEquals(start.toLong()..(start + video.size - 1).toLong(), r)
    }

    @Test
    fun mp4Walk() {
        val video = mp4(100)
        assertEquals(video.size, mp4DataEnd(video, 0))
        assertEquals(-1, mp4DataEnd(video.copyOf(video.size - 5), 0)) // truncated
        assertEquals(-1, mp4DataEnd(s("not a video at all........"), 0))
    }

    @Test
    fun plainJpeg() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + ByteArray(2048) + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        assertNull(extractXmpPacket(jpeg))
        assertNull(sefVideoEntryRange(jpeg, 0))
        assertNull(markerVideoRange(jpeg, 0, jpeg.size.toLong()))
    }

    @Test
    fun notMotionXmp() {
        val xmp = s("""<x:xmpmeta><rdf:Description Camera:MotionPhoto="0"/></x:xmpmeta>""")
        assertFalse(xmpIsMotion(xmp))
        assertNull(xmpVideoLength(xmp))
    }

    @Test
    fun extractXmpFromJpegHead() {
        val packet = xmpMicroVideo(99)
        val head = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + s("http://ns.adobe.com/xap/1.0/\u0000") + packet + ByteArray(128)
        val got = extractXmpPacket(head)
        assertTrue(got != null && xmpIsMotion(got) && xmpVideoLength(got) == 99L)
    }
}
