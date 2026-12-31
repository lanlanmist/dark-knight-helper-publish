package com.landosol.toolbox.protocol.tw

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 台服（So-net）协议加密（对照 docs/tw-credential-extraction-guide.md 附录 A）：
 * - key 每次请求随机生成 32 个 ASCII 字符（字符集 0123456789abcdef）；
 * - IV = udid 去掉 '-' 后前 16 个字符的 ASCII，同一账号每个请求相同；
 * - 请求体 = AES-CBC-PKCS7(key, IV, msgpack(request)) + key（二进制，不 base64）；
 * - 响应体 = base64( AES-CBC-PKCS7(key, IV, msgpack(response)) + key )，解密取末尾 32 字节为 key。
 */
class TwGameProtocolCrypto(
    private val secureRandom: SecureRandom = SecureRandom(),
) {
    fun createKey(): ByteArray = ByteArray(KEY_SIZE) { HEX[secureRandom.nextInt(HEX.size)].code.toByte() }

    fun ivFor(udid: String): ByteArray {
        val compact = udid.replace("-", "").trim()
        require(compact.length >= IV_SIZE) { "Invalid udid" }
        return compact.substring(0, IV_SIZE).toByteArray(Charsets.US_ASCII)
    }

    /** 模拟抓包客户端里每次随机的 32 位 hex DEVICE-ID。 */
    fun createDeviceId(): String = buildString(DEVICE_ID_LENGTH) {
        repeat(DEVICE_ID_LENGTH) { append(HEX[secureRandom.nextInt(HEX.size)]) }
    }

    fun encryptRequest(plain: ByteArray, key: ByteArray, iv: ByteArray): ByteArray = encrypt(plain, key, iv) + key

    fun encryptViewerId(viewerId: String, key: ByteArray, iv: ByteArray): String =
        Base64.getEncoder().encodeToString(encrypt(viewerId.toByteArray(Charsets.UTF_8), key, iv) + key)

    fun decryptResponse(body: ByteArray, iv: ByteArray): ByteArray {
        val decoded = decodeBase64(body)
        require(decoded.size > KEY_SIZE && (decoded.size - KEY_SIZE) % BLOCK_SIZE == 0) {
            "Invalid encrypted response"
        }
        val key = decoded.copyOfRange(decoded.size - KEY_SIZE, decoded.size)
        return decrypt(decoded.copyOfRange(0, decoded.size - KEY_SIZE), key, iv)
    }

    /**
     * SHORT-UDID：`len:04x` + 把 short_udid 每位数字展开成 4 个字符
     * （i % 4 == 2 的位置是 chr(ord(digit) + 10)，其余位置随机数字）+ 32 位随机数字后缀。
     */
    fun encodeShortUdid(shortUdid: String): String {
        val digits = shortUdid.trim()
        require(digits.isNotEmpty() && digits.all { it in '0'..'9' }) { "Invalid short_udid" }
        return encodeIdentifier(digits)
    }

    /**
     * UDID 头（仅匿名 tool 接口携带）：与 SHORT-UDID 同一套展开算法，
     * 但输入是带 '-' 与小写字母的 36 位 uuid。
     */
    fun encodeUdid(udid: String): String {
        val value = udid.trim()
        require(value.isNotEmpty()) { "Invalid udid" }
        return encodeIdentifier(value)
    }

    private fun encodeIdentifier(value: String): String {
        val body = buildString(value.length * 4) {
            for (i in 0 until value.length * 4) {
                if (i % 4 == 2) append((value[i / 4].code + 10).toChar())
                else append(RANDOM_DIGITS[secureRandom.nextInt(RANDOM_DIGITS.length)])
            }
        }
        val suffix = buildString(SUFFIX_LENGTH) {
            repeat(SUFFIX_LENGTH) { append(RANDOM_DIGITS[secureRandom.nextInt(RANDOM_DIGITS.length)]) }
        }
        return "%04x".format(value.length) + body + suffix
    }

    internal fun encryptResponseForTest(plain: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        Base64.getEncoder().encode(encrypt(plain, key, iv) + key)

    internal fun decryptRequestForTest(body: ByteArray, iv: ByteArray): ByteArray {
        require(body.size > KEY_SIZE) { "Invalid encrypted request" }
        val key = body.copyOfRange(body.size - KEY_SIZE, body.size)
        return decrypt(body.copyOfRange(0, body.size - KEY_SIZE), key, iv)
    }

    internal fun decryptViewerIdForTest(encoded: String, iv: ByteArray): String {
        val decoded = Base64.getDecoder().decode(encoded)
        require(decoded.size > KEY_SIZE) { "Invalid encrypted viewer_id" }
        val key = decoded.copyOfRange(decoded.size - KEY_SIZE, decoded.size)
        val plain = decrypt(decoded.copyOfRange(0, decoded.size - KEY_SIZE), key, iv)
        return plain.toString(Charsets.UTF_8)
    }

    private fun decodeBase64(body: ByteArray): ByteArray = try {
        // 与 Python base64.b64decode(..., validate=False) 对齐：忽略换行/空白等非字母表字符。
        Base64.getMimeDecoder().decode(body)
    } catch (failure: IllegalArgumentException) {
        throw IllegalArgumentException("Invalid encrypted response", failure)
    }

    private fun encrypt(plain: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        require(key.size == KEY_SIZE) { "Invalid protocol key" }
        require(iv.size == IV_SIZE) { "Invalid protocol iv" }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            cipher.doFinal(plain)
        } catch (failure: GeneralSecurityException) {
            throw IllegalArgumentException("Protocol encryption failed", failure)
        }
    }

    private fun decrypt(ciphertext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        require(key.size == KEY_SIZE) { "Invalid protocol key" }
        require(iv.size == IV_SIZE) { "Invalid protocol iv" }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            cipher.doFinal(ciphertext)
        } catch (failure: GeneralSecurityException) {
            throw IllegalArgumentException("Protocol decryption failed", failure)
        }
    }

    private companion object {
        const val KEY_SIZE = 32
        const val BLOCK_SIZE = 16
        const val IV_SIZE = 16
        const val DEVICE_ID_LENGTH = 32
        const val SUFFIX_LENGTH = 32
        const val TRANSFORMATION = "AES/CBC/PKCS5Padding"
        const val RANDOM_DIGITS = "0123456789"
        val HEX = "0123456789abcdef".toCharArray()
    }
}
