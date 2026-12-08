package com.remotelocker.app.model

import android.net.Uri
import org.json.JSONObject

const val DEFAULT_RELAY_URL = "https://remotelocker.onrender.com"

data class PairedPc(
    val id: String,
    val name: String,
    val host: String,
    val port: Int = 9847,
    val secret: String,
    val relayUrl: String = DEFAULT_RELAY_URL
)

data class DiscoveredPc(
    val deviceId: String,
    val pcName: String,
    val host: String,
    val port: Int,
    val locked: Boolean
)

data class CommandResult(
    val ok: Boolean,
    val locked: Boolean? = null,
    val pcName: String? = null,
    val message: String? = null,
    val error: String? = null,
    val transport: String = "none",
    val payload: JSONObject? = null
)

data class ClipboardHistoryItem(
    val id: String,
    val text: String,
    val source: String,
    val timestampMs: Long
)

data class DroppedFileItem(
    val name: String,
    val sizeBytes: Long,
    val modifiedMs: Long
)

data class PcStats(
    val cpuPercent: Int = 0,
    val ramUsedMb: Long = 0,
    val ramTotalMb: Long = 0,
    val ramPercent: Int = 0,
    val diskUsedGb: Double = 0.0,
    val diskTotalGb: Double = 0.0,
    val diskPercent: Int = 0,
    val netDownKbps: Double = 0.0,
    val netUpKbps: Double = 0.0,
    val uptimeSec: Long = 0,
    val batteryPercent: Int = -1,
    val isCharging: Boolean = false,
    val volumePercent: Int = 50,
    val isMuted: Boolean = false,
    val timerActive: Boolean = false,
    val timerAction: String = "",
    val timerRemainingSec: Int = 0
)

data class MonitorInfo(
    val index: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val primary: Boolean
)

enum class ScreenQualityPreset(
    val label: String,
    val maxWidth: Int,
    val jpegQuality: Int,
    val intervalMs: Long
) {
    FAST_LAN("Fast LAN", 960, 55, 140L),
    CRISP_HD("Crisp HD", 1280, 75, 350L),
    RELAY_SAVER("Relay Saver", 640, 42, 850L)
}

object PairingUriParser {
    fun parse(raw: String): PairedPc? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("remotelocker://pair", ignoreCase = true)) {
            return null
        }
        return try {
            val uri = Uri.parse(trimmed)
            val id = uri.getQueryParameter("id")?.trim().orEmpty()
            val secret = uri.getQueryParameter("secret")?.trim().orEmpty()
            val host = uri.getQueryParameter("host")?.trim().orEmpty()
            val port = uri.getQueryParameter("port")?.toIntOrNull() ?: 9847
            val name = uri.getQueryParameter("name")?.trim().takeUnless { it.isNullOrEmpty() } ?: "My PC"
            val relayParam = uri.getQueryParameter("relay")
            val relay = if (relayParam != null) relayParam.trim() else DEFAULT_RELAY_URL
            if (id.isEmpty() || secret.isEmpty()) return null
            PairedPc(
                id = id,
                name = name,
                host = host,
                port = port,
                secret = secret,
                relayUrl = relay
            )
        } catch (_: Exception) {
            null
        }
    }
}
