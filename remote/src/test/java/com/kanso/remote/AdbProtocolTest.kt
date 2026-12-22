package com.kanso.remote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey

class AdbProtocolTest {

    @Test
    fun encodeAndDecodePacket_roundTripsCleanly() {
        val payload = "host::\u0000".toByteArray(Charsets.UTF_8)
        val encoded = AdbProtocol.encodePacket(
            AdbProtocol.A_CNXN,
            AdbProtocol.A_VERSION,
            AdbProtocol.MAX_PAYLOAD,
            payload
        )
        val decoded = AdbProtocol.readPacket(ByteArrayInputStream(encoded))
        assertEquals(AdbProtocol.A_CNXN, decoded.command)
        assertEquals(AdbProtocol.A_VERSION, decoded.arg0)
        assertEquals(AdbProtocol.MAX_PAYLOAD, decoded.arg1)
        assertArrayEquals(payload, decoded.data)
    }

    @Test
    fun encodeAdbPublicKeyStruct_hasValidMontgomeryConstants() {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val pub = kpg.generateKeyPair().public as RSAPublicKey

        val structBytes = AdbKeyManager.encodeAdbPublicKeyStruct(pub)
        assertEquals(524, structBytes.size)

        val buf = ByteBuffer.wrap(structBytes).order(ByteOrder.LITTLE_ENDIAN)
        val len = buf.getInt()
        val n0inv = buf.getInt().toLong() and 0xFFFFFFFFL
        assertEquals(64, len)

        val r32 = BigInteger.ONE.shiftLeft(32)
        val lowWord = pub.modulus.mod(r32).toLong()
        val check = (n0inv * lowWord + 1L) % (1L shl 32)
        assertEquals(0L, check)
    }
}
