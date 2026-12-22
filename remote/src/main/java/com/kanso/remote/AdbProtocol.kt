package com.kanso.remote

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Low-level AOSP ADB protocol framing (24-byte little-endian header + payload).
 */
internal object AdbProtocol {
    const val A_CNXN = 0x4e584e43
    const val A_AUTH = 0x48545541
    const val A_OPEN = 0x4e45504f
    const val A_OKAY = 0x59414b4f
    const val A_CLSE = 0x45534c43
    const val A_WRTE = 0x45545257

    const val A_VERSION = 0x01000000
    const val MAX_PAYLOAD = 256 * 1024

    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3

    const val HEADER_SIZE = 24

    data class AdbPacket(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val data: ByteArray
    )

    fun payloadChecksum(data: ByteArray): Int {
        var sum = 0
        for (b in data) {
            sum += (b.toInt() and 0xFF)
        }
        return sum
    }

    fun encodePacket(command: Int, arg0: Int, arg1: Int, data: ByteArray = EMPTY_BYTES): ByteArray {
        val buf = ByteBuffer.allocate(HEADER_SIZE + data.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(command)
        buf.putInt(arg0)
        buf.putInt(arg1)
        buf.putInt(data.size)
        buf.putInt(payloadChecksum(data))
        buf.putInt(command xor -1)
        if (data.isNotEmpty()) {
            buf.put(data)
        }
        return buf.array()
    }

    fun writePacket(out: OutputStream, command: Int, arg0: Int, arg1: Int, data: ByteArray = EMPTY_BYTES) {
        out.write(encodePacket(command, arg0, arg1, data))
        out.flush()
    }

    fun readPacket(input: InputStream): AdbPacket {
        val headerBytes = readFully(input, HEADER_SIZE)
        val header = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        val command = header.getInt()
        val arg0 = header.getInt()
        val arg1 = header.getInt()
        val length = header.getInt()
        header.getInt() // checksum (ignored on read to support both ADB v1 and v2)
        val magic = header.getInt()
        if (magic != (command xor -1)) {
            throw IllegalStateException("Invalid ADB packet magic: 0x${magic.toString(16)}")
        }
        if (length < 0 || length > MAX_PAYLOAD) {
            throw IllegalStateException("Invalid ADB payload length: $length")
        }
        val payload = if (length > 0) readFully(input, length) else EMPTY_BYTES
        return AdbPacket(command, arg0, arg1, payload)
    }

    private fun readFully(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(out, offset, count - offset)
            if (n < 0) throw EOFException("ADB stream closed")
            offset += n
        }
        return out
    }

    val EMPTY_BYTES = ByteArray(0)
}
