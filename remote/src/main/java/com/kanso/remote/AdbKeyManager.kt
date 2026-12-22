package com.kanso.remote

import android.content.Context
import android.util.Base64
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * Manages the phone's persistent 2048-bit RSA key pair used to authenticate with Android TV adbd.
 */
internal class AdbKeyManager(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val keyPair: KeyPair by lazy { loadOrCreateKeyPair() }

    fun signToken(token: ByteArray): ByteArray {
        val payload = ByteArray(SHA1_DIGEST_INFO_PREFIX.size + token.size)
        System.arraycopy(SHA1_DIGEST_INFO_PREFIX, 0, payload, 0, SHA1_DIGEST_INFO_PREFIX.size)
        System.arraycopy(token, 0, payload, SHA1_DIGEST_INFO_PREFIX.size, token.size)

        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, keyPair.private as RSAPrivateKey)
        return cipher.doFinal(payload)
    }

    fun getAdbPublicKeyPayload(): ByteArray {
        val rsaPub = keyPair.public as RSAPublicKey
        val structBytes = encodeAdbPublicKeyStruct(rsaPub)
        val encoded = Base64.encodeToString(structBytes, Base64.NO_WRAP)
        return "$encoded kanso@remote\u0000".toByteArray(Charsets.UTF_8)
    }

    private fun loadOrCreateKeyPair(): KeyPair {
        val privB64 = prefs.getString(KEY_PRIVATE, null)
        val pubB64 = prefs.getString(KEY_PUBLIC, null)
        if (!privB64.isNullOrEmpty() && !pubB64.isNullOrEmpty()) {
            try {
                val kf = KeyFactory.getInstance("RSA")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.decode(privB64, Base64.NO_WRAP)))
                val pub = kf.generatePublic(X509EncodedKeySpec(Base64.decode(pubB64, Base64.NO_WRAP)))
                return KeyPair(pub, priv)
            } catch (_: Throwable) {
                // Regenerate below if stored keys were corrupted.
            }
        }
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val generated = kpg.generateKeyPair()
        prefs.edit()
            .putString(KEY_PRIVATE, Base64.encodeToString(generated.private.encoded, Base64.NO_WRAP))
            .putString(KEY_PUBLIC, Base64.encodeToString(generated.public.encoded, Base64.NO_WRAP))
            .apply()
        return generated
    }

    companion object {
        private const val PREFS_NAME = "kanso_remote_adb_keys"
        private const val KEY_PRIVATE = "rsa_private"
        private const val KEY_PUBLIC = "rsa_public"
        private const val KEY_WORDS = 64 // 2048 bits / 32 bits

        // ASN.1 DigestInfo header for SHA-1 (15 bytes)
        internal val SHA1_DIGEST_INFO_PREFIX = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )

        /**
         * Encodes an RSA-2048 public key into AOSP's 524-byte RSAPublicKey C struct.
         */
        internal fun encodeAdbPublicKeyStruct(pub: RSAPublicKey): ByteArray {
            val modulus = pub.modulus
            val r32 = BigInteger.ONE.shiftLeft(32)
            val n0inv = r32.subtract(modulus.modInverse(r32))
            val rr = BigInteger.ONE.shiftLeft(4096).mod(modulus)

            val buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(KEY_WORDS)
            buf.putInt(n0inv.toInt())
            writeBigIntWords(buf, modulus, r32)
            writeBigIntWords(buf, rr, r32)
            buf.putInt(pub.publicExponent.toInt())
            return buf.array()
        }

        private fun writeBigIntWords(buf: ByteBuffer, value: BigInteger, r32: BigInteger) {
            var cur = value
            for (i in 0 until KEY_WORDS) {
                val divRem = cur.divideAndRemainder(r32)
                buf.putInt(divRem[1].toInt())
                cur = divRem[0]
            }
        }
    }
}
