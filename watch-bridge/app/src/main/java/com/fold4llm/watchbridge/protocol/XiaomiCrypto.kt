package com.fold4llm.watchbridge.protocol

import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Exact Xiaomi Vela authentication and transport encryption:
 *  - HKDF-HMAC-SHA256 ("miwear-auth") key derivation from 16-byte AuthKey + nonces
 *  - AES-128-CCM (32-bit MAC) for CompanionDevice info in Auth Step 2
 *  - AES/CTR/NoPadding (key = iv) for SPP V2 encrypted protobuf frames
 *  - CRC16-IBM (poly 0x8005, bit-reversed) for SPP V2 frame checksums
 */
class XiaomiCrypto {
    var decryptionKey = ByteArray(16)
    var encryptionKey = ByteArray(16)
    var decryptionNonce = ByteArray(4)
    var encryptionNonce = ByteArray(4)
    var authenticated = false

    fun deriveSessionKeys(authKey16: ByteArray, phoneNonce: ByteArray, watchNonce: ByteArray) {
        val miwearAuth = "miwear-auth".toByteArray(Charsets.UTF_8)
        val salt = phoneNonce + watchNonce
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(authKey16)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))

        val output = ByteArray(64)
        var tmp = ByteArray(0)
        var counter: Byte = 1
        var offset = 0
        while (offset < output.size) {
            mac.update(tmp)
            mac.update(miwearAuth)
            mac.update(counter)
            tmp = mac.doFinal()
            val copyLen = minOf(tmp.size, output.size - offset)
            System.arraycopy(tmp, 0, output, offset, copyLen)
            offset += copyLen
            counter++
        }

        System.arraycopy(output, 0, decryptionKey, 0, 16)
        System.arraycopy(output, 16, encryptionKey, 0, 16)
        System.arraycopy(output, 32, decryptionNonce, 0, 4)
        System.arraycopy(output, 36, encryptionNonce, 0, 4)
    }

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun encryptCcm(plain: ByteArray, counter: Int = 0): ByteArray {
        val nonce12 = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .put(encryptionNonce)
            .putInt(0)
            .putInt(counter)
            .array()
        val aes = AESEngine.newInstance()
        val ccm = CCMBlockCipher.newInstance(aes)
        ccm.init(true, AEADParameters(KeyParameter(encryptionKey), 32, nonce12, null))
        val out = ByteArray(ccm.getOutputSize(plain.size))
        val len = ccm.processBytes(plain, 0, plain.size, out, 0)
        ccm.doFinal(out, len)
        return out
    }

    fun encryptV2(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encryptionKey, "AES"), IvParameterSpec(encryptionKey))
        return cipher.doFinal(plain)
    }

    fun decryptV2(cipherBytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(decryptionKey, "AES"), IvParameterSpec(decryptionKey))
        return cipher.doFinal(cipherBytes)
    }

    companion object {
        fun parseHexAuthKey(raw: String): ByteArray? {
            val clean = raw.trim().removePrefix("0x").removePrefix("0X").replace(Regex("\\s+"), "")
            if (clean.length != 32) return null
            return runCatching {
                ByteArray(16) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            }.getOrNull()
        }

        fun crc16SppV2(data: ByteArray): Int {
            var crc = 0
            for (b in data) {
                for (j in 0 until 8) {
                    crc = crc shl 1
                    if ((((crc ushr 16) and 1) xor ((b.toInt() ushr j) and 1)) == 1) {
                        crc = crc xor 0x8005
                    }
                }
            }
            return Integer.reverse(crc) ushr 16
        }
    }
}
