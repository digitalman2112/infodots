package org.themakereffect.infodots.output

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * DDP (Distributed Display Protocol) packet building.
 *
 * This is plain Kotlin with no Android imports, so it can be unit-tested on the PC
 * (see DdpPacketsTest).
 *
 * One frame is split into packets of at most 1440 data bytes (480 RGB pixels), each
 * with a 10-byte header:
 *
 *   byte 0     0x40 (version 1), plus 0x01 (PUSH) on the last packet of the frame only
 *   byte 1     sequence number 1-15, the same for every packet of one frame
 *   byte 2     data type 0x0B (RGB, 8 bits per channel)
 *   byte 3     destination id 0x01 (default output)
 *   bytes 4-7  offset of this packet's data within the frame, in bytes, big-endian
 *   bytes 8-9  length of this packet's data in bytes, big-endian
 */
object Ddp {
    const val PORT = 4048
    const val HEADER_SIZE = 10
    const val MAX_DATA = 1440

    private const val VERSION_1 = 0x40
    private const val PUSH = 0x01
    private const val TYPE_RGB_8BIT = 0x0B
    private const val DEST_DEFAULT = 0x01

    /** Splits one RGB frame into ready-to-send DDP packets. */
    fun buildPackets(rgb: ByteArray, seq: Int): List<ByteArray> {
        val packets = ArrayList<ByteArray>()
        var offset = 0
        while (offset < rgb.size) {
            val len = minOf(MAX_DATA, rgb.size - offset)
            val isLast = offset + len >= rgb.size

            val p = ByteArray(HEADER_SIZE + len)
            p[0] = (VERSION_1 or (if (isLast) PUSH else 0)).toByte()
            p[1] = seq.toByte()
            p[2] = TYPE_RGB_8BIT.toByte()
            p[3] = DEST_DEFAULT.toByte()
            p[4] = (offset ushr 24).toByte()
            p[5] = (offset ushr 16).toByte()
            p[6] = (offset ushr 8).toByte()
            p[7] = offset.toByte()
            p[8] = (len ushr 8).toByte()
            p[9] = len.toByte()
            System.arraycopy(rgb, offset, p, HEADER_SIZE, len)

            packets.add(p)
            offset += len
        }
        return packets
    }

    /** Sequence numbers run 1..15 and wrap. 0 means "not used", so it is skipped. */
    fun nextSeq(seq: Int): Int = seq % 15 + 1
}

/**
 * Sends frames to one WLED device over UDP.
 *
 * Must only be used from a background thread: both the host lookup and the send
 * are network calls, which Android forbids on the main thread.
 */
class DdpSender(private val host: String, private val port: Int = Ddp.PORT) {
    // Looked up on first send. If the lookup fails it throws, and is retried on the next send.
    private val address: InetAddress by lazy { InetAddress.getByName(host) }
    private val socket = DatagramSocket()
    private var seq = 1

    /** Sends one whole frame. Returns the number of packets sent. */
    fun send(rgb: ByteArray): Int {
        val packets = Ddp.buildPackets(rgb, seq)
        for (p in packets) {
            socket.send(DatagramPacket(p, p.size, address, port))
        }
        seq = Ddp.nextSeq(seq)
        return packets.size
    }

    fun close() = socket.close()
}
