package com.remotelocker.app.network

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class HeaderAuth(
    val deviceId: String,
    val timestampMs: Long,
    val nonce: String,
    val signature: String
)

object CryptoSigner {
    fun computeSha256Hex(data: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(data.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun computeHmacSha256Hex(secret: String, data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        val keySpec = SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256")
        mac.init(keySpec)
        val digest = mac.doFinal(data.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun buildHeaderAuth(
        action: String,
        deviceId: String,
        secret: String,
        extra: String,
        timestampMs: Long = System.currentTimeMillis(),
        nonce: String = UUID.randomUUID().toString()
    ): HeaderAuth {
        val canonical = "${action.uppercase()}|$deviceId|$timestampMs|$nonce|$extra"
        val sig = computeHmacSha256Hex(secret, canonical)
        return HeaderAuth(deviceId, timestampMs, nonce, sig)
    }

    private fun escapeJson(s: String): String = buildString(s.length + 2) {
        append('"')
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (ch.code < 0x20) append("\\u%04x".format(ch.code))
                    else append(ch)
                }
            }
        }
        append('"')
    }

    fun buildSignedEnvelopeJson(
        action: String,
        deviceId: String,
        secret: String,
        data: String? = null,
        timestampMs: Long = System.currentTimeMillis(),
        nonce: String = UUID.randomUUID().toString()
    ): String {
        val upperAction = action.uppercase()
        val canonical = if (data.isNullOrEmpty()) {
            "$upperAction|$deviceId|$timestampMs|$nonce"
        } else {
            "$upperAction|$deviceId|$timestampMs|$nonce|${computeSha256Hex(data)}"
        }
        val sig = computeHmacSha256Hex(secret, canonical)

        val sb = StringBuilder()
        sb.append("{\"action\":").append(escapeJson(upperAction))
        sb.append(",\"deviceId\":").append(escapeJson(deviceId))
        sb.append(",\"timestampMs\":").append(timestampMs)
        sb.append(",\"nonce\":").append(escapeJson(nonce))
        if (data != null) {
            sb.append(",\"data\":").append(escapeJson(data))
        }
        sb.append(",\"sig\":").append(escapeJson(sig)).append('}')
        return sb.toString()
    }
}
