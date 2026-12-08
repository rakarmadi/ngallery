package dev.raka.ngallery

import dev.raka.ngallery.media.sha256
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream

class DuplicatesTest {
    @Test fun hashesContentsRatherThanSize() {
        fun hash(value: String) = sha256(ByteArrayInputStream(value.toByteArray()))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hash("abc"))
        assertEquals(hash("abc"), hash("abc"))
        assertNotEquals(hash("abc"), hash("abd"))
    }

    @Test fun honoursCancellation() {
        assertThrows(IllegalStateException::class.java) {
            sha256(ByteArrayInputStream(byteArrayOf(1))) { error("cancelled") }
        }
    }
}
