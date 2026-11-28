package org.themakereffect.infodots

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.themakereffect.infodots.output.Ddp

/** Runs on the PC (no phone needed): checks frames are split into correct DDP packets. */
class DdpPacketsTest {

    /** A frame whose bytes are 0,1,2,...,255,0,1,... so reassembly errors are visible. */
    private fun frame(width: Int, height: Int) = ByteArray(width * height * 3) { it.toByte() }

    private fun offsetOf(p: ByteArray): Int =
        ((p[4].toInt() and 0xFF) shl 24) or ((p[5].toInt() and 0xFF) shl 16) or
            ((p[6].toInt() and 0xFF) shl 8) or (p[7].toInt() and 0xFF)

    private fun lengthOf(p: ByteArray): Int =
        ((p[8].toInt() and 0xFF) shl 8) or (p[9].toInt() and 0xFF)

    @Test
    fun `64x64 frame is 9 packets`() {
        val packets = Ddp.buildPackets(frame(64, 64), seq = 1)
        assertEquals(9, packets.size)
        // 8 full packets of 1440 bytes, then 12288 - 8 * 1440 = 768 bytes
        assertEquals(1440, lengthOf(packets[0]))
        assertEquals(768, lengthOf(packets.last()))
    }

    @Test
    fun `256x64 frame is 35 packets with a 192 byte tail`() {
        val packets = Ddp.buildPackets(frame(256, 64), seq = 1)
        assertEquals(35, packets.size)
        assertEquals(192, lengthOf(packets.last()))
    }

    @Test
    fun `push flag is set on the last packet only`() {
        val packets = Ddp.buildPackets(frame(64, 64), seq = 1)
        for (p in packets.dropLast(1)) assertEquals(0x40, p[0].toInt() and 0xFF)
        assertEquals(0x41, packets.last()[0].toInt() and 0xFF)
    }

    @Test
    fun `header fields are correct on every packet`() {
        val packets = Ddp.buildPackets(frame(64, 64), seq = 7)
        var expectedOffset = 0
        for (p in packets) {
            assertEquals(7, p[1].toInt())      // sequence
            assertEquals(0x0B, p[2].toInt())   // RGB, 8 bits per channel
            assertEquals(0x01, p[3].toInt())   // default destination
            assertEquals(expectedOffset, offsetOf(p))
            assertEquals(p.size - Ddp.HEADER_SIZE, lengthOf(p))
            expectedOffset += lengthOf(p)
        }
        assertEquals(64 * 64 * 3, expectedOffset)
    }

    @Test
    fun `offset above 65535 is encoded big endian`() {
        // 256x64 = 49152 bytes; with 3 more rows the last offsets exceed 16 bits.
        val packets = Ddp.buildPackets(frame(256, 128), seq = 1)
        val last = packets.last()
        assertEquals(256 * 128 * 3, offsetOf(last) + lengthOf(last))
    }

    @Test
    fun `data reassembles to the original frame`() {
        val original = frame(256, 64)
        val rebuilt = ByteArray(original.size)
        for (p in Ddp.buildPackets(original, seq = 1)) {
            System.arraycopy(p, Ddp.HEADER_SIZE, rebuilt, offsetOf(p), lengthOf(p))
        }
        assertArrayEquals(original, rebuilt)
    }

    @Test
    fun `a frame that exactly fills a packet is one packet with push`() {
        val packets = Ddp.buildPackets(ByteArray(1440), seq = 1)
        assertEquals(1, packets.size)
        assertEquals(0x41, packets[0][0].toInt() and 0xFF)
    }

    @Test
    fun `sequence runs 1 to 15 and wraps, never 0`() {
        var seq = 1
        val seen = ArrayList<Int>()
        repeat(16) { seen.add(seq); seq = Ddp.nextSeq(seq) }
        assertEquals((1..15).toList() + listOf(1), seen)
    }
}
