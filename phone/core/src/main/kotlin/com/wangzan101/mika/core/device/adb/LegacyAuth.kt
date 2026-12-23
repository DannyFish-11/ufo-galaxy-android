package com.wangzan101.mika.core.device.adb

import javax.crypto.Cipher

/**
 * adb 老式认证的签名:设备用 `RSA_verify(NID_sha1, token, …)` 核对,也就是把 token 当成 SHA-1 摘要,
 * 按 PKCS#1 v1.5 签名格式(00 01 FF… 00 + SHA-1 的 DigestInfo 前缀 + token)补齐后用私钥做一次 RSA。
 * 手工补齐再用 NoPadding,JVM 和安卓上结果一致。
 */
object LegacyAuth {
    private val SHA1_PREFIX = byteArrayOf(
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
    )

    fun sign(identity: AdbIdentity, token: ByteArray): ByteArray {
        val size = (identity.publicKey.modulus.bitLength() + 7) / 8
        val payload = SHA1_PREFIX + token
        require(payload.size + 11 <= size) { "token too long: ${token.size}" }
        val padded = ByteArray(size)
        padded[1] = 0x01
        for (i in 2 until size - payload.size - 1) padded[i] = 0xff.toByte()
        payload.copyInto(padded, size - payload.size)
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, identity.keyPair.private)
        return cipher.doFinal(padded)
    }
}
