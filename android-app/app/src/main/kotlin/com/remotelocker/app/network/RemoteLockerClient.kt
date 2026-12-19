package com.remotelocker.app.network

import android.util.Base64
import com.remotelocker.app.model.CommandResult
import com.remotelocker.app.model.DiscoveredPc
import com.remotelocker.app.model.PairedPc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.security.MessageDigest
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class FileDownloadResult(
    val ok: Boolean,
    val fileName: String = "",
    val bytes: ByteArray? = null,
    val transport: String = "none",
    val error: String? = null
)

data class StreamDownloadResult(
    val ok: Boolean,
    val fileName: String = "",
    val bytesTransferred: Long = 0L,
    val sha256Verified: Boolean = false,
    val transport: String = "none",
    val error: String? = null
)

data class ScreenFrameResult(
    val ok: Boolean,
    val jpegBytes: ByteArray? = null,
    val width: Int = 0,
    val height: Int = 0,
    val monitorCount: Int = 1,
    val transport: String = "none",
    val error: String? = null
)

class RemoteLockerClient {
    companion object {
        const val DISCOVERY_UDP_PORT = 9848
        const val DISCOVERY_MAGIC = "REMOTELOCKER_DISCOVER_V1"
        const val MAX_RELAY_FILE_BYTES = 2_500_000
    }

    suspend fun sendCommand(
        pc: PairedPc,
        action: String,
        data: String? = null
    ): CommandResult = withContext(Dispatchers.IO) {
        val lanEnvelope = CryptoSigner.buildSignedEnvelopeJson(
            action = action,
            deviceId = pc.id,
            secret = pc.secret,
            data = data
        )

        var lanError: String? = null
        if (pc.host.isNotBlank()) {
            val lanUrl = "http://${pc.host.trim()}:${pc.port}/api/command"
            val lanRes = postJson(lanUrl, lanEnvelope, connectTimeoutMs = 2200, readTimeoutMs = 5000, transportLabel = "lan")
            if (lanRes.ok || lanRes.transport == "lan_auth_error") {
                return@withContext lanRes.copy(transport = "lan")
            }
            lanError = lanRes.error
        }

        val relayBase = pc.relayUrl.trim().trimEnd('/')
        if (relayBase.isNotEmpty()) {
            val relayEnvelope = CryptoSigner.buildSignedEnvelopeJson(
                action = action,
                deviceId = pc.id,
                secret = pc.secret,
                data = data
            )
            val relayEndpoint = if (relayBase.endsWith("/api/command") || relayBase.endsWith("/api/relay/phone/command")) {
                relayBase
            } else {
                "$relayBase/api/relay/phone/command"
            }
            val relayRes = postJson(
                urlStr = relayEndpoint,
                jsonBody = relayEnvelope,
                connectTimeoutMs = 6000,
                readTimeoutMs = 18000,
                transportLabel = "relay"
            )
            if (relayRes.ok || relayRes.transport == "relay_auth_error") {
                return@withContext relayRes.copy(transport = "relay")
            }
            return@withContext CommandResult(
                ok = false,
                error = "LAN failed (${lanError ?: "unreachable"}) • Relay failed (${relayRes.error ?: "offline"})",
                transport = "none"
            )
        }

        CommandResult(
            ok = false,
            error = lanError ?: "PC unreachable on LAN",
            transport = "none"
        )
    }

    /**
     * Uploads a file to the PC's Downloads\RemoteLocker Drops folder.
     * Uses fast raw binary streaming over LAN (up to 50 MB), with automatic Base64 Relay fallback (<= 2.5 MB).
     */
    suspend fun uploadFile(
        pc: PairedPc,
        fileName: String,
        bytes: ByteArray
    ): CommandResult = withContext(Dispatchers.IO) {
        val safeName = sanitizeName(fileName)

        // 1. Try direct binary LAN upload
        if (pc.host.isNotBlank()) {
            var conn: HttpURLConnection? = null
            try {
                val auth = CryptoSigner.buildHeaderAuth("FILE_UPLOAD", pc.id, pc.secret, safeName)
                val encodedName = URLEncoder.encode(safeName, "UTF-8").replace("+", "%20")
                val url = URL("http://${pc.host.trim()}:${pc.port}/api/files/upload")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 3000
                    readTimeout = 30000
                    doOutput = true
                    setFixedLengthStreamingMode(bytes.size)
                    setRequestProperty("Content-Type", "application/octet-stream")
                    setRequestProperty("X-Device-Id", auth.deviceId)
                    setRequestProperty("X-Timestamp", auth.timestampMs.toString())
                    setRequestProperty("X-Nonce", auth.nonce)
                    setRequestProperty("X-Signature", auth.signature)
                    setRequestProperty("X-Filename", encodedName)
                }
                conn.outputStream.use { os ->
                    os.write(bytes)
                    os.flush()
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.use { BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).readText() }.orEmpty()
                if (code in 200..299 && body.isNotBlank()) {
                    val obj = JSONObject(body)
                    return@withContext CommandResult(
                        ok = obj.optBoolean("ok", true),
                        message = "Dropped ${obj.optString("fileName", safeName)} to PC",
                        transport = "lan",
                        payload = obj
                    )
                }
                if (code == 401) {
                    return@withContext CommandResult(ok = false, error = "Authentication rejected by PC", transport = "lan")
                }
            } catch (_: Exception) {
                // fall through to relay
            } finally {
                conn?.disconnect()
            }
        }

        // 2. Fallback to Relay Base64 upload for files <= 2.5 MB
        if (pc.relayUrl.isNotBlank()) {
            if (bytes.size > MAX_RELAY_FILE_BYTES) {
                return@withContext CommandResult(
                    ok = false,
                    error = "File is >2.5 MB — connect to the same Wi-Fi (LAN) to drop large files",
                    transport = "none"
                )
            }
            val payloadJson = JSONObject().apply {
                put("name", safeName)
                put("base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
            }.toString()
            return@withContext sendCommand(pc, "FILE_UPLOAD_B64", payloadJson)
        }

        CommandResult(ok = false, error = "Could not reach PC over Wi-Fi to drop file", transport = "none")
    }

    /**
     * Downloads a dropped file from PC -> Phone.
     * Uses binary LAN download first, with automatic Relay Base64 fallback.
     */
    suspend fun downloadFile(pc: PairedPc, fileName: String): FileDownloadResult = withContext(Dispatchers.IO) {
        val safeName = sanitizeName(fileName)

        // 1. Try direct binary LAN download
        if (pc.host.isNotBlank()) {
            var conn: HttpURLConnection? = null
            try {
                val auth = CryptoSigner.buildHeaderAuth("FILE_DOWNLOAD", pc.id, pc.secret, safeName)
                val encoded = URLEncoder.encode(safeName, "UTF-8")
                val url = URL("http://${pc.host.trim()}:${pc.port}/api/files/download?name=$encoded")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 3000
                    readTimeout = 30000
                    setRequestProperty("X-Device-Id", auth.deviceId)
                    setRequestProperty("X-Timestamp", auth.timestampMs.toString())
                    setRequestProperty("X-Nonce", auth.nonce)
                    setRequestProperty("X-Signature", auth.signature)
                }
                val code = conn.responseCode
                if (code == 200) {
                    val out = ByteArrayOutputStream()
                    conn.inputStream.use { input ->
                        val buf = ByteArray(16384)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                        }
                    }
                    return@withContext FileDownloadResult(
                        ok = true,
                        fileName = safeName,
                        bytes = out.toByteArray(),
                        transport = "lan"
                    )
                }
            } catch (_: Exception) {
                // fall through to relay
            } finally {
                conn?.disconnect()
            }
        }

        // 2. Fallback to Relay Base64 download
        if (pc.relayUrl.isNotBlank()) {
            val res = sendCommand(pc, "FILE_DOWNLOAD_B64", safeName)
            if (res.ok && res.payload != null) {
                val b64 = res.payload.optString("base64", "")
                if (b64.isNotEmpty()) {
                    return@withContext FileDownloadResult(
                        ok = true,
                        fileName = res.payload.optString("fileName", safeName),
                        bytes = Base64.decode(b64, Base64.DEFAULT),
                        transport = res.transport
                    )
                }
            }
            return@withContext FileDownloadResult(ok = false, error = res.error ?: "Download failed")
        }

        FileDownloadResult(ok = false, error = "PC unreachable on LAN for file download")
    }

    /**
     * Streams a file directly from InputStream -> PC in 64 KB chunks with SHA-256 verification.
     * Supports up to 2 GB over LAN without buffering the file in RAM, with Relay Base64 fallback for <= 2.5 MB.
     */
    suspend fun uploadFileStream(
        pc: PairedPc,
        fileName: String,
        fileSize: Long,
        sha256Hex: String?,
        openStream: () -> InputStream?,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): CommandResult = withContext(Dispatchers.IO) {
        val safeName = sanitizeName(fileName)

        // 1. Try direct streaming binary LAN upload
        if (pc.host.isNotBlank() && fileSize > 0L) {
            var conn: HttpURLConnection? = null
            try {
                val auth = CryptoSigner.buildHeaderAuth("FILE_UPLOAD", pc.id, pc.secret, safeName)
                val encodedName = URLEncoder.encode(safeName, "UTF-8").replace("+", "%20")
                val url = URL("http://${pc.host.trim()}:${pc.port}/api/files/upload")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 4000
                    readTimeout = 300000
                    doOutput = true
                    setFixedLengthStreamingMode(fileSize)
                    setRequestProperty("Content-Type", "application/octet-stream")
                    setRequestProperty("X-Device-Id", auth.deviceId)
                    setRequestProperty("X-Timestamp", auth.timestampMs.toString())
                    setRequestProperty("X-Nonce", auth.nonce)
                    setRequestProperty("X-Signature", auth.signature)
                    setRequestProperty("X-Filename", encodedName)
                    if (!sha256Hex.isNullOrBlank()) {
                        setRequestProperty("X-Content-SHA256", sha256Hex)
                    }
                }
                val input = openStream()
                    ?: return@withContext CommandResult(ok = false, error = "Could not open file stream", transport = "none")
                input.use { srcStream ->
                    conn.outputStream.use { os ->
                        val buf = ByteArray(65536)
                        var sent = 0L
                        var lastReport = 0L
                        while (true) {
                            val r = srcStream.read(buf)
                            if (r <= 0) break
                            os.write(buf, 0, r)
                            sent += r
                            if (sent - lastReport >= 131072L || sent >= fileSize) {
                                lastReport = sent
                                onProgress(sent, fileSize)
                            }
                        }
                        os.flush()
                    }
                }
                val code = conn.responseCode
                val respStream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = respStream?.use { BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).readText() }.orEmpty()
                if (code in 200..299 && body.isNotBlank()) {
                    val obj = JSONObject(body)
                    val verified = obj.optBoolean("verified", false)
                    val suffix = if (verified) " (SHA-256 verified)" else ""
                    return@withContext CommandResult(
                        ok = obj.optBoolean("ok", true),
                        message = "Dropped ${obj.optString("fileName", safeName)} to PC$suffix",
                        transport = "lan",
                        payload = obj
                    )
                }
                if (code == 401) {
                    return@withContext CommandResult(ok = false, error = "Authentication rejected by PC", transport = "lan")
                }
                if (code == 400 && body.isNotBlank()) {
                    val err = JSONObject(body).optString("error", "Upload rejected by PC")
                    return@withContext CommandResult(ok = false, error = err, transport = "lan")
                }
            } catch (_: Exception) {
                // fall through to relay if small enough
            } finally {
                conn?.disconnect()
            }
        }

        // 2. Fallback to Relay Base64 upload for files <= 2.5 MB
        if (pc.relayUrl.isNotBlank()) {
            if (fileSize > MAX_RELAY_FILE_BYTES) {
                return@withContext CommandResult(
                    ok = false,
                    error = "File is >2.5 MB — connect to the same Wi-Fi (LAN) for large streaming drops",
                    transport = "none"
                )
            }
            val bytes = openStream()?.use { it.readBytes() }
                ?: return@withContext CommandResult(ok = false, error = "Could not read file for relay upload", transport = "none")
            onProgress(bytes.size.toLong(), bytes.size.toLong())
            val payloadJson = JSONObject().apply {
                put("name", safeName)
                put("base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
            }.toString()
            return@withContext sendCommand(pc, "FILE_UPLOAD_B64", payloadJson)
        }

        CommandResult(ok = false, error = "Could not reach PC over Wi-Fi to drop file", transport = "none")
    }

    /**
     * Streams a dropped file from PC -> Phone OutputStream in 64 KB chunks with SHA-256 integrity verification.
     */
    suspend fun downloadFileStream(
        pc: PairedPc,
        fileName: String,
        outputStream: OutputStream,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): StreamDownloadResult = withContext(Dispatchers.IO) {
        val safeName = sanitizeName(fileName)

        // 1. Try direct streaming binary LAN download
        if (pc.host.isNotBlank()) {
            var conn: HttpURLConnection? = null
            try {
                val auth = CryptoSigner.buildHeaderAuth("FILE_DOWNLOAD", pc.id, pc.secret, safeName)
                val encoded = URLEncoder.encode(safeName, "UTF-8")
                val url = URL("http://${pc.host.trim()}:${pc.port}/api/files/download?name=$encoded")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4000
                    readTimeout = 300000
                    setRequestProperty("X-Device-Id", auth.deviceId)
                    setRequestProperty("X-Timestamp", auth.timestampMs.toString())
                    setRequestProperty("X-Nonce", auth.nonce)
                    setRequestProperty("X-Signature", auth.signature)
                }
                val code = conn.responseCode
                if (code == 200) {
                    val totalBytes = conn.contentLengthLong
                    val expectedSha = conn.getHeaderField("X-Content-SHA256")?.trim()?.lowercase().orEmpty()
                    val digest = MessageDigest.getInstance("SHA-256")
                    var received = 0L
                    var lastReport = 0L
                    conn.inputStream.use { input ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            outputStream.write(buf, 0, r)
                            digest.update(buf, 0, r)
                            received += r
                            if (received - lastReport >= 131072L || (totalBytes > 0 && received >= totalBytes)) {
                                lastReport = received
                                onProgress(received, totalBytes.coerceAtLeast(received))
                            }
                        }
                        outputStream.flush()
                    }
                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (expectedSha.isNotEmpty() && actualSha != expectedSha) {
                        return@withContext StreamDownloadResult(
                            ok = false,
                            fileName = safeName,
                            error = "SHA-256 checksum mismatch on downloaded file"
                        )
                    }
                    return@withContext StreamDownloadResult(
                        ok = true,
                        fileName = safeName,
                        bytesTransferred = received,
                        sha256Verified = expectedSha.isNotEmpty(),
                        transport = "lan"
                    )
                }
            } catch (_: Exception) {
                // fall through to relay
            } finally {
                conn?.disconnect()
            }
        }

        // 2. Fallback to Relay Base64 download
        if (pc.relayUrl.isNotBlank()) {
            val res = sendCommand(pc, "FILE_DOWNLOAD_B64", safeName)
            if (res.ok && res.payload != null) {
                val b64 = res.payload.optString("base64", "")
                if (b64.isNotEmpty()) {
                    val decoded = Base64.decode(b64, Base64.DEFAULT)
                    outputStream.write(decoded)
                    outputStream.flush()
                    onProgress(decoded.size.toLong(), decoded.size.toLong())
                    return@withContext StreamDownloadResult(
                        ok = true,
                        fileName = res.payload.optString("fileName", safeName),
                        bytesTransferred = decoded.size.toLong(),
                        sha256Verified = false,
                        transport = res.transport
                    )
                }
            }
            return@withContext StreamDownloadResult(ok = false, error = res.error ?: "Download failed")
        }

        StreamDownloadResult(ok = false, error = "PC unreachable on LAN for file download")
    }

    /**
     * Captures a live screen JPEG frame from the PC.
     * Uses raw binary JPEG streaming over LAN (fast ~6-8 FPS), with automatic Relay Base64 fallback.
     */
    suspend fun fetchScreenFrame(
        pc: PairedPc,
        monitorIndex: Int,
        maxWidth: Int,
        quality: Int
    ): ScreenFrameResult = withContext(Dispatchers.IO) {
        val extra = "$monitorIndex|$maxWidth|$quality"

        // 1. Try fast binary LAN JPEG frame
        if (pc.host.isNotBlank()) {
            var conn: HttpURLConnection? = null
            try {
                val auth = CryptoSigner.buildHeaderAuth("SCREEN_FRAME", pc.id, pc.secret, extra)
                val url = URL(
                    "http://${pc.host.trim()}:${pc.port}/api/screen/frame" +
                        "?monitor=$monitorIndex&width=$maxWidth&quality=$quality"
                )
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 2000
                    readTimeout = 4000
                    setRequestProperty("X-Device-Id", auth.deviceId)
                    setRequestProperty("X-Timestamp", auth.timestampMs.toString())
                    setRequestProperty("X-Nonce", auth.nonce)
                    setRequestProperty("X-Signature", auth.signature)
                }
                val code = conn.responseCode
                if (code == 200) {
                    val out = ByteArrayOutputStream()
                    conn.inputStream.use { input ->
                        val buf = ByteArray(16384)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                        }
                    }
                    val w = conn.getHeaderField("X-Frame-Width")?.toIntOrNull() ?: 0
                    val h = conn.getHeaderField("X-Frame-Height")?.toIntOrNull() ?: 0
                    val mc = conn.getHeaderField("X-Monitor-Count")?.toIntOrNull() ?: 1
                    return@withContext ScreenFrameResult(
                        ok = true,
                        jpegBytes = out.toByteArray(),
                        width = w,
                        height = h,
                        monitorCount = mc,
                        transport = "lan"
                    )
                }
                if (code == 401) {
                    return@withContext ScreenFrameResult(ok = false, error = "Auth rejected by PC")
                }
            } catch (_: Exception) {
                // fall through to relay
            } finally {
                conn?.disconnect()
            }
        }

        // 2. Fallback to Base64 screen frame over Internet Relay
        if (pc.relayUrl.isNotBlank()) {
            val reqJson = JSONObject().apply {
                put("monitor", monitorIndex)
                put("width", maxWidth.coerceAtMost(960))
                put("quality", quality.coerceAtMost(65))
            }.toString()
            val res = sendCommand(pc, "SCREEN_FRAME_B64", reqJson)
            if (res.ok && res.payload != null) {
                val b64 = res.payload.optString("base64", "")
                if (b64.isNotEmpty()) {
                    return@withContext ScreenFrameResult(
                        ok = true,
                        jpegBytes = Base64.decode(b64, Base64.DEFAULT),
                        width = res.payload.optInt("width", 0),
                        height = res.payload.optInt("height", 0),
                        monitorCount = res.payload.optInt("monitorCount", 1),
                        transport = res.transport
                    )
                }
            }
            return@withContext ScreenFrameResult(ok = false, error = res.error ?: "Screen capture failed")
        }

        ScreenFrameResult(ok = false, error = "PC unreachable on LAN for screen view")
    }

    private fun sanitizeName(raw: String): String {
        val cleaned = raw.substringAfterLast('/').substringAfterLast('\\').trim()
            .replace("..", "_")
            .replace(Regex("[<>:\"|?*]"), "_")
        return cleaned.ifEmpty { "drop.bin" }.takeLast(120)
    }

    private fun postJson(
        urlStr: String,
        jsonBody: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        transportLabel: String
    ): CommandResult {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(urlStr)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
            }

            conn.outputStream.use { os ->
                os.write(jsonBody.toByteArray(StandardCharsets.UTF_8))
                os.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { s ->
                BufferedReader(InputStreamReader(s, StandardCharsets.UTF_8)).readText()
            }.orEmpty()

            if (body.isNotBlank()) {
                val obj = JSONObject(body)
                val ok = obj.optBoolean("ok", code in 200..299)
                val locked = if (obj.has("locked")) obj.optBoolean("locked") else null
                val pcName = obj.optString("pcName").takeIf { it.isNotBlank() }
                val message = obj.optString("message").takeIf { it.isNotBlank() }
                val error = obj.optString("error").takeIf { it.isNotBlank() }
                val payload = obj.optJSONObject("payload")
                val effectiveTransport = if (code == 401) "${transportLabel}_auth_error" else transportLabel
                CommandResult(
                    ok = ok,
                    locked = locked,
                    pcName = pcName,
                    message = message,
                    error = error ?: if (!ok) "HTTP $code" else null,
                    transport = effectiveTransport,
                    payload = payload
                )
            } else {
                CommandResult(ok = false, error = "Empty response (HTTP $code)", transport = "none")
            }
        } catch (e: Exception) {
            CommandResult(
                ok = false,
                error = e.message ?: e.javaClass.simpleName,
                transport = "none"
            )
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun discoverLanPcs(timeoutMs: Int = 1500): List<DiscoveredPc> = withContext(Dispatchers.IO) {
        val found = linkedMapOf<String, DiscoveredPc>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = 350
            }

            val payload = DISCOVERY_MAGIC.toByteArray(StandardCharsets.UTF_8)
            val targets = collectBroadcastAddresses()
            for (addr in targets) {
                try {
                    val packet = DatagramPacket(payload, payload.size, addr, DISCOVERY_UDP_PORT)
                    socket.send(packet)
                } catch (_: Exception) { }
            }

            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(2048)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val respPacket = DatagramPacket(buf, buf.size)
                    socket.receive(respPacket)
                    val text = String(respPacket.data, 0, respPacket.length, StandardCharsets.UTF_8)
                    val obj = JSONObject(text)
                    if (obj.optString("app") == "RemoteLocker") {
                        val id = obj.optString("deviceId")
                        if (id.isNotBlank()) {
                            found[id] = DiscoveredPc(
                                deviceId = id,
                                pcName = obj.optString("pcName", "Windows PC"),
                                host = respPacket.address.hostAddress ?: "",
                                port = obj.optInt("port", 9847),
                                locked = obj.optBoolean("locked", false)
                            )
                        }
                    }
                } catch (_: SocketTimeoutException) {
                } catch (_: Exception) { }
            }
        } catch (_: Exception) {
        } finally {
            socket?.close()
        }
        found.values.toList()
    }

    private fun collectBroadcastAddresses(): List<InetAddress> {
        val result = linkedSetOf<InetAddress>()
        try {
            result.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Exception) { }
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val ni = ifaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) {
                    val bcast = ia.broadcast
                    if (bcast is Inet4Address) {
                        result.add(bcast)
                    }
                }
            }
        } catch (_: Exception) { }
        return result.toList()
    }
}
