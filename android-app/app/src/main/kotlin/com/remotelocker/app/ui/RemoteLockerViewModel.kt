package com.remotelocker.app.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.remotelocker.app.data.DeviceRepository
import com.remotelocker.app.model.ClipboardHistoryItem
import com.remotelocker.app.model.CommandResult
import com.remotelocker.app.model.DiscoveredPc
import com.remotelocker.app.model.DroppedFileItem
import com.remotelocker.app.model.MonitorInfo
import com.remotelocker.app.model.PairedPc
import com.remotelocker.app.model.PairingUriParser
import com.remotelocker.app.model.PcStats
import com.remotelocker.app.model.ScreenQualityPreset
import com.remotelocker.app.network.RemoteLockerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RemoteLockerUiState(
    val devices: List<PairedPc> = emptyList(),
    val selectedDeviceId: String? = null,
    val isLocked: Boolean? = null,
    val activeTransport: String = "unknown",
    val isBusy: Boolean = false,
    val statusMessage: String = "Tap Refresh or pair a PC to begin",
    val isError: Boolean = false,
    val biometricForUnlock: Boolean = true,
    val discoveredPcs: List<DiscoveredPc> = emptyList(),
    val isScanningLan: Boolean = false,
    // Clipboard & Drop state
    val pcClipboardText: String = "",
    val clipboardHistory: List<ClipboardHistoryItem> = emptyList(),
    val droppedFiles: List<DroppedFileItem> = emptyList(),
    val isTransferringFile: Boolean = false,
    val transferLabel: String = "",
    val transferProgress: Float = 0f,
    val transferDetail: String = "",
    val clipNotice: String = "",
    // Desk Monitor & Controls state
    val pcStats: PcStats? = null,
    val deskNotice: String = "",
    // Live Screen & Remote Control state
    val monitors: List<MonitorInfo> = emptyList(),
    val selectedMonitor: Int = 0,
    val screenQuality: ScreenQualityPreset = ScreenQualityPreset.FAST_LAN,
    val isLiveScreen: Boolean = false,
    val isCapturingFrame: Boolean = false,
    val screenFrameBytes: ByteArray? = null,
    val screenFrameSeq: Long = 0L,
    val screenFps: Double = 0.0,
    val screenNotice: String = ""
) {
    val selectedDevice: PairedPc?
        get() = devices.firstOrNull { it.id == selectedDeviceId } ?: devices.firstOrNull()
}

class RemoteLockerViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = DeviceRepository(application)
    private val client = RemoteLockerClient()

    private val _uiState = MutableStateFlow(RemoteLockerUiState())
    val uiState: StateFlow<RemoteLockerUiState> = _uiState.asStateFlow()
    private var liveScreenJob: Job? = null

    init {
        val loaded = repo.loadDevices()
        val selected = repo.getSelectedDeviceId() ?: loaded.firstOrNull()?.id
        val bio = repo.isBiometricRequiredForUnlock()
        _uiState.value = RemoteLockerUiState(
            devices = loaded,
            selectedDeviceId = selected,
            biometricForUnlock = bio,
            statusMessage = if (loaded.isEmpty()) "Pair your Windows PC to get started" else "Checking PC status..."
        )
        if (loaded.isNotEmpty()) {
            refreshStatus()
        }
    }

    fun selectDevice(deviceId: String) {
        stopLiveScreen()
        repo.setSelectedDeviceId(deviceId)
        _uiState.update {
            it.copy(
                selectedDeviceId = deviceId,
                isLocked = null,
                activeTransport = "unknown",
                pcStats = null,
                pcClipboardText = "",
                clipboardHistory = emptyList(),
                droppedFiles = emptyList(),
                monitors = emptyList(),
                selectedMonitor = 0,
                screenFrameBytes = null,
                statusMessage = "Checking PC status...",
                isError = false
            )
        }
        refreshStatus()
    }

    fun upsertDevice(pc: PairedPc) {
        val current = _uiState.value.devices.toMutableList()
        val idx = current.indexOfFirst { it.id == pc.id }
        if (idx >= 0) current[idx] = pc else current.add(pc)
        repo.saveDevices(current)
        repo.setSelectedDeviceId(pc.id)
        _uiState.update {
            it.copy(
                devices = current,
                selectedDeviceId = pc.id,
                isError = false,
                statusMessage = "Paired ${pc.name}"
            )
        }
        refreshStatus()
    }

    fun handlePairingUri(uri: String): Boolean {
        val parsed = PairingUriParser.parse(uri) ?: return false
        upsertDevice(parsed)
        return true
    }

    fun removeSelectedDevice() {
        val sel = _uiState.value.selectedDevice ?: return
        val remaining = _uiState.value.devices.filterNot { it.id == sel.id }
        val nextId = remaining.firstOrNull()?.id
        repo.saveDevices(remaining)
        repo.setSelectedDeviceId(nextId)
        _uiState.update {
            it.copy(
                devices = remaining,
                selectedDeviceId = nextId,
                isLocked = null,
                activeTransport = "unknown",
                pcStats = null,
                statusMessage = if (remaining.isEmpty()) "PC removed. Pair a new PC." else "Switched PC",
                isError = false
            )
        }
        if (nextId != null) refreshStatus()
    }

    fun setBiometricRequired(enabled: Boolean) {
        repo.setBiometricRequiredForUnlock(enabled)
        _uiState.update { it.copy(biometricForUnlock = enabled) }
    }

    fun showNotice(message: String, isError: Boolean = false) {
        _uiState.update { it.copy(statusMessage = message, isError = isError) }
    }

    // ==================== LOCK CONTROLS ====================

    fun refreshStatus() {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, isError = false) }
            val res = client.sendCommand(pc, "STATUS")
            applyLockResult(res, "STATUS")
        }
    }

    fun sendLock() {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, isError = false, statusMessage = "Locking ${pc.name}...") }
            val res = client.sendCommand(pc, "LOCK")
            applyLockResult(res, "LOCK")
        }
    }

    fun sendUnlock() {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, isError = false, statusMessage = "Unlocking ${pc.name}...") }
            val res = client.sendCommand(pc, "UNLOCK")
            applyLockResult(res, "UNLOCK")
        }
    }

    // ==================== CLIPBOARD & FILE DROP ====================

    fun fetchClipboardAndFiles() {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            val clipRes = client.sendCommand(pc, "CLIP_GET")
            if (clipRes.ok && clipRes.payload != null) {
                applyClipboardPayload(clipRes.payload, clipRes.transport, null)
            } else if (!clipRes.ok) {
                _uiState.update { it.copy(clipNotice = clipRes.error ?: "Could not sync clipboard") }
            }

            val fileRes = client.sendCommand(pc, "FILE_LIST")
            if (fileRes.ok && fileRes.payload != null) {
                applyFilesPayload(fileRes.payload)
            }
        }
    }

    fun pullPcClipboardToPhone() {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(clipNotice = "Fetching PC clipboard...") }
            val res = client.sendCommand(pc, "CLIP_GET")
            if (res.ok && res.payload != null) {
                val text = res.payload.optString("clipboardText", "")
                if (text.isNotEmpty()) {
                    copyTextToPhoneClipboard(text)
                    applyClipboardPayload(res.payload, res.transport, "Copied PC clipboard to phone!")
                } else {
                    applyClipboardPayload(res.payload, res.transport, "PC clipboard is currently empty")
                }
            } else {
                _uiState.update { it.copy(clipNotice = res.error ?: "Failed to read PC clipboard") }
            }
        }
    }

    fun pushPhoneClipboardToPc() {
        val text = readPhoneClipboardText()
        if (text.isBlank()) {
            _uiState.update { it.copy(clipNotice = "Your phone clipboard is empty") }
            return
        }
        sendTextToPcClipboard(text)
    }

    fun sendTextToPcClipboard(text: String) {
        val pc = _uiState.value.selectedDevice ?: return
        if (text.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(clipNotice = "Sending to PC clipboard...") }
            val res = client.sendCommand(pc, "CLIP_SET", text)
            if (res.ok && res.payload != null) {
                applyClipboardPayload(res.payload, res.transport, "Copied to PC clipboard (${res.transport.uppercase()})")
            } else {
                _uiState.update { it.copy(clipNotice = res.error ?: "Failed to send clipboard") }
            }
        }
    }

    fun openUrlOnPc(url: String) {
        val pc = _uiState.value.selectedDevice ?: return
        val trimmed = url.trim()
        val normalized = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            trimmed
        } else {
            "https://$trimmed"
        }
        viewModelScope.launch {
            _uiState.update { it.copy(clipNotice = "Opening link in PC browser...") }
            val res = client.sendCommand(pc, "OPEN_URL", normalized)
            if (res.ok) {
                _uiState.update {
                    it.copy(
                        activeTransport = res.transport,
                        clipNotice = "Opened in PC browser!"
                    )
                }
                fetchClipboardAndFiles()
            } else {
                _uiState.update { it.copy(clipNotice = res.error ?: "Could not open URL on PC") }
            }
        }
    }

    fun copyTextToPhoneClipboard(text: String) {
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("RemoteLocker", text))
        _uiState.update { it.copy(clipNotice = "Copied to phone clipboard") }
    }

    private fun readPhoneClipboardText(): String {
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip ?: return ""
        if (clip.itemCount == 0) return ""
        return clip.getItemAt(0).coerceToText(getApplication())?.toString().orEmpty()
    }

    fun uploadFileUriToPc(uri: Uri) {
        uploadFileUrisToPc(listOf(uri))
    }

    fun uploadFileUrisToPc(uris: List<Uri>) {
        val pc = _uiState.value.selectedDevice ?: return
        if (uris.isEmpty()) return
        val maxLanBytes = 2L * 1024L * 1024L * 1024L // 2 GB

        viewModelScope.launch {
            val app = getApplication<Application>()
            var successCount = 0
            var lastTransport = _uiState.value.activeTransport
            var lastError: String? = null
            var lastMessage: String? = null

            for ((index, uri) in uris.withIndex()) {
                val batchPrefix = if (uris.size > 1) "[${index + 1}/${uris.size}] " else ""
                val name = withContext(Dispatchers.IO) { resolveDisplayName(app, uri) }

                _uiState.update {
                    it.copy(
                        isTransferringFile = true,
                        transferLabel = "${batchPrefix}Hashing $name...",
                        transferProgress = 0f,
                        transferDetail = "Computing SHA-256...",
                        clipNotice = "${batchPrefix}Preparing $name..."
                    )
                }

                val meta = withContext(Dispatchers.IO) { computeUriSizeAndSha256(app, uri) }
                if (meta == null || meta.first <= 0L) {
                    lastError = "Could not read '$name'"
                    continue
                }
                val (fileSize, sha256Hex) = meta
                if (fileSize > maxLanBytes) {
                    lastError = "'$name' exceeds 2 GB LAN limit"
                    continue
                }

                _uiState.update {
                    it.copy(
                        transferLabel = "${batchPrefix}Sending $name",
                        transferProgress = 0f,
                        transferDetail = "0 / ${formatByteSize(fileSize)}"
                    )
                }

                val res = client.uploadFileStream(
                    pc = pc,
                    fileName = name,
                    fileSize = fileSize,
                    sha256Hex = sha256Hex,
                    openStream = { app.contentResolver.openInputStream(uri) },
                    onProgress = { sent, total ->
                        val ratio = if (total > 0L) (sent.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 1f
                        val pct = (ratio * 100f).toInt()
                        _uiState.update {
                            it.copy(
                                transferProgress = ratio,
                                transferDetail = "$pct% • ${formatByteSize(sent)} / ${formatByteSize(total)}"
                            )
                        }
                    }
                )

                if (res.ok) {
                    successCount++
                    lastTransport = res.transport
                    lastMessage = res.message
                } else {
                    lastError = res.error ?: "Failed to upload '$name'"
                }
            }

            val summary = when {
                uris.size == 1 && successCount == 1 -> lastMessage ?: "File dropped to PC!"
                successCount == uris.size -> "Dropped $successCount files to PC (SHA-256 verified)"
                successCount > 0 -> "Dropped $successCount/${uris.size} files (${lastError ?: "some failed"})"
                else -> lastError ?: "Upload failed"
            }

            _uiState.update {
                it.copy(
                    isTransferringFile = false,
                    transferLabel = "",
                    transferProgress = 0f,
                    transferDetail = "",
                    activeTransport = lastTransport,
                    clipNotice = summary
                )
            }
            if (successCount > 0) {
                val listRes = client.sendCommand(pc, "FILE_LIST")
                if (listRes.ok && listRes.payload != null) applyFilesPayload(listRes.payload)
            }
        }
    }

    fun downloadFileFromPc(fileName: String) {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isTransferringFile = true,
                    transferLabel = "Downloading $fileName",
                    transferProgress = 0f,
                    transferDetail = "Connecting...",
                    clipNotice = "Downloading $fileName..."
                )
            }
            val app = getApplication<Application>()
            val result = withContext(Dispatchers.IO) {
                var targetUri: Uri? = null
                var targetFile: File? = null
                try {
                    val outStream = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/RemoteLocker")
                        }
                        targetUri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        targetUri?.let { app.contentResolver.openOutputStream(it) }
                    } else {
                        val dir = File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            "RemoteLocker"
                        )
                        dir.mkdirs()
                        targetFile = File(dir, fileName)
                        FileOutputStream(targetFile)
                    }

                    if (outStream == null) {
                        return@withContext com.remotelocker.app.network.StreamDownloadResult(
                            ok = false,
                            error = "Could not create file in Downloads"
                        )
                    }

                    val res = outStream.use { os ->
                        client.downloadFileStream(
                            pc = pc,
                            fileName = fileName,
                            outputStream = os,
                            onProgress = { recvd, total ->
                                val ratio = if (total > 0L) (recvd.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                                val pct = (ratio * 100f).toInt()
                                _uiState.update {
                                    it.copy(
                                        transferProgress = ratio,
                                        transferDetail = "$pct% • ${formatByteSize(recvd)} / ${formatByteSize(total)}"
                                    )
                                }
                            }
                        )
                    }

                    if (!res.ok) {
                        targetUri?.let { runCatching { app.contentResolver.delete(it, null, null) } }
                        targetFile?.let { runCatching { it.delete() } }
                    }
                    res
                } catch (e: Exception) {
                    targetUri?.let { runCatching { app.contentResolver.delete(it, null, null) } }
                    targetFile?.let { runCatching { it.delete() } }
                    com.remotelocker.app.network.StreamDownloadResult(
                        ok = false,
                        error = e.message ?: "Download failed"
                    )
                }
            }

            val suffix = if (result.sha256Verified) " (SHA-256 verified)" else ""
            _uiState.update {
                it.copy(
                    isTransferringFile = false,
                    transferLabel = "",
                    transferProgress = 0f,
                    transferDetail = "",
                    activeTransport = if (result.ok) result.transport else it.activeTransport,
                    clipNotice = if (result.ok) "Saved '$fileName' to Downloads/RemoteLocker$suffix" else (result.error ?: "Download failed")
                )
            }
        }
    }

    fun deleteDroppedFile(fileName: String) {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(clipNotice = "Deleting $fileName...") }
            val res = client.sendCommand(pc, "FILE_DELETE", fileName)
            if (res.ok) {
                res.payload?.let { applyFilesPayload(it) }
                _uiState.update {
                    it.copy(
                        activeTransport = res.transport,
                        clipNotice = "Deleted '$fileName' from PC Drops"
                    )
                }
            } else {
                _uiState.update { it.copy(clipNotice = res.error ?: "Could not delete file") }
            }
        }
    }

    private fun computeUriSizeAndSha256(context: Context, uri: Uri): Pair<Long, String>? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(65536)
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    digest.update(buf, 0, r)
                    total += r
                }
            } ?: return null
            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            total to hex
        } catch (_: Exception) {
            null
        }
    }

    private fun formatByteSize(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val n = c.getString(idx)
                        if (!n.isNullOrBlank()) return n
                    }
                }
            }
        } catch (_: Exception) { }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "drop_${System.currentTimeMillis()}.bin"
    }

    private fun saveBytesToPhoneDownloads(context: Context, fileName: String, bytes: ByteArray): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/RemoteLocker")
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return false
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return false
                true
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "RemoteLocker"
                )
                dir.mkdirs()
                File(dir, fileName).writeBytes(bytes)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    // ==================== PC DESK MONITOR & CONTROLS ====================

    fun fetchStats(silent: Boolean = true) {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            val res = client.sendCommand(pc, "STATS")
            if (res.ok && res.payload != null) {
                val p = res.payload
                val stats = PcStats(
                    cpuPercent = p.optInt("cpuPercent", 0),
                    ramUsedMb = p.optLong("ramUsedMb", 0),
                    ramTotalMb = p.optLong("ramTotalMb", 0),
                    ramPercent = p.optInt("ramPercent", 0),
                    diskUsedGb = p.optDouble("diskUsedGb", 0.0),
                    diskTotalGb = p.optDouble("diskTotalGb", 0.0),
                    diskPercent = p.optInt("diskPercent", 0),
                    netDownKbps = p.optDouble("netDownKbps", 0.0),
                    netUpKbps = p.optDouble("netUpKbps", 0.0),
                    uptimeSec = p.optLong("uptimeSec", 0),
                    batteryPercent = p.optInt("batteryPercent", -1),
                    isCharging = p.optBoolean("isCharging", false),
                    volumePercent = p.optInt("volumePercent", 50),
                    isMuted = p.optBoolean("isMuted", false),
                    timerActive = p.optBoolean("timerActive", false),
                    timerAction = p.optString("timerAction", ""),
                    timerRemainingSec = p.optInt("timerRemainingSec", 0)
                )
                _uiState.update {
                    it.copy(
                        pcStats = stats,
                        isLocked = res.locked ?: it.isLocked,
                        activeTransport = res.transport,
                        deskNotice = if (!silent) "Stats synced" else it.deskNotice
                    )
                }
            } else if (!silent) {
                _uiState.update { it.copy(deskNotice = res.error ?: "PC unreachable") }
            }
        }
    }

    fun sendMedia(action: String) {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            val res = client.sendCommand(pc, "MEDIA", action)
            _uiState.update {
                it.copy(
                    activeTransport = if (res.ok) res.transport else it.activeTransport,
                    deskNotice = if (res.ok) (res.message ?: action) else (res.error ?: "Media failed")
                )
            }
        }
    }

    fun setVolume(percent: Int) {
        val pc = _uiState.value.selectedDevice ?: return
        val clamped = percent.coerceIn(0, 100)
        // Optimistically update slider UI
        _uiState.update { st ->
            st.copy(pcStats = st.pcStats?.copy(volumePercent = clamped, isMuted = if (clamped > 0) false else st.pcStats.isMuted))
        }
        viewModelScope.launch {
            val res = client.sendCommand(pc, "VOLUME_SET", clamped.toString())
            if (res.ok && res.payload != null) {
                val vol = res.payload.optInt("volumePercent", clamped)
                val muted = res.payload.optBoolean("isMuted", false)
                _uiState.update { st ->
                    st.copy(
                        activeTransport = res.transport,
                        pcStats = st.pcStats?.copy(volumePercent = vol, isMuted = muted),
                        deskNotice = "Volume: $vol%"
                    )
                }
            } else if (!res.ok) {
                _uiState.update { it.copy(deskNotice = res.error ?: "Volume change failed") }
            }
        }
    }

    fun toggleMute() {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            val res = client.sendCommand(pc, "VOLUME_SET", "MUTE_TOGGLE")
            if (res.ok && res.payload != null) {
                val vol = res.payload.optInt("volumePercent", 50)
                val muted = res.payload.optBoolean("isMuted", false)
                _uiState.update { st ->
                    st.copy(
                        activeTransport = res.transport,
                        pcStats = st.pcStats?.copy(volumePercent = vol, isMuted = muted),
                        deskNotice = if (muted) "PC Muted" else "PC Unmuted ($vol%)"
                    )
                }
            } else {
                _uiState.update { it.copy(deskNotice = res.error ?: "Mute toggle failed") }
            }
        }
    }

    fun sendPowerAction(action: String) {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(deskNotice = "Sending $action...") }
            val res = client.sendCommand(pc, "POWER", action)
            _uiState.update {
                it.copy(deskNotice = if (res.ok) (res.message ?: action) else (res.error ?: "Power command failed"))
            }
        }
    }

    fun setPowerTimer(action: String, minutes: Int) {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            val json = JSONObject().apply {
                put("action", action)
                put("minutes", minutes)
            }.toString()
            val res = client.sendCommand(pc, "POWER_TIMER", json)
            if (res.ok && res.payload != null) {
                val active = res.payload.optBoolean("timerActive", false)
                val act = res.payload.optString("timerAction", "")
                val rem = res.payload.optInt("timerRemainingSec", 0)
                _uiState.update { st ->
                    st.copy(
                        activeTransport = res.transport,
                        pcStats = st.pcStats?.copy(timerActive = active, timerAction = act, timerRemainingSec = rem),
                        deskNotice = res.message ?: "Timer updated"
                    )
                }
            } else {
                _uiState.update { it.copy(deskNotice = res.error ?: "Timer failed") }
            }
        }
    }

    // ==================== LAN DISCOVERY ====================

    // ==================== LIVE SCREEN & REMOTE CONTROL ====================

    fun fetchMonitors() {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            val res = client.sendCommand(pc, "SCREEN_INFO")
            if (res.ok && res.payload != null) {
                val arr = res.payload.optJSONArray("monitors")
                val list = mutableListOf<MonitorInfo>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        list.add(
                            MonitorInfo(
                                index = o.optInt("index", i),
                                name = o.optString("name", "Monitor ${i + 1}"),
                                width = o.optInt("width", 1920),
                                height = o.optInt("height", 1080),
                                primary = o.optBoolean("primary", i == 0)
                            )
                        )
                    }
                }
                _uiState.update { st ->
                    st.copy(
                        monitors = list,
                        selectedMonitor = st.selectedMonitor.coerceIn(0, (list.size - 1).coerceAtLeast(0)),
                        activeTransport = res.transport
                    )
                }
            }
        }
    }

    fun selectMonitor(index: Int) {
        _uiState.update { it.copy(selectedMonitor = index.coerceAtLeast(0)) }
        if (!_uiState.value.isLiveScreen) {
            captureSingleFrame(hdSnapshot = false)
        }
    }

    fun selectScreenQuality(preset: ScreenQualityPreset) {
        _uiState.update { it.copy(screenQuality = preset) }
        if (!_uiState.value.isLiveScreen) {
            captureSingleFrame(hdSnapshot = false)
        }
    }

    fun startLiveScreen() {
        if (_uiState.value.isLiveScreen) return
        _uiState.update { it.copy(isLiveScreen = true, screenNotice = "Live view active") }
        liveScreenJob?.cancel()
        liveScreenJob = viewModelScope.launch {
            var lastFrameTime = System.currentTimeMillis()
            while (isActive && _uiState.value.isLiveScreen) {
                val pc = _uiState.value.selectedDevice ?: break
                val st = _uiState.value
                val startMs = System.currentTimeMillis()
                val res = client.fetchScreenFrame(
                    pc = pc,
                    monitorIndex = st.selectedMonitor,
                    maxWidth = st.screenQuality.maxWidth,
                    quality = st.screenQuality.jpegQuality
                )
                if (res.ok && res.jpegBytes != null) {
                    val now = System.currentTimeMillis()
                    val dt = (now - lastFrameTime).coerceAtLeast(1L)
                    lastFrameTime = now
                    val fps = (1000.0 / dt).coerceAtMost(30.0)
                    _uiState.update { cur ->
                        cur.copy(
                            screenFrameBytes = res.jpegBytes,
                            screenFrameSeq = cur.screenFrameSeq + 1,
                            screenFps = fps,
                            activeTransport = res.transport,
                            screenNotice = ""
                        )
                    }
                } else {
                    _uiState.update { cur ->
                        cur.copy(screenNotice = res.error ?: "Frame dropped")
                    }
                    delay(700)
                }

                val elapsed = System.currentTimeMillis() - startMs
                val waitMs = (_uiState.value.screenQuality.intervalMs - elapsed).coerceAtLeast(30L)
                delay(waitMs)
            }
        }
    }

    fun stopLiveScreen() {
        liveScreenJob?.cancel()
        liveScreenJob = null
        _uiState.update { it.copy(isLiveScreen = false, screenFps = 0.0) }
    }

    fun captureSingleFrame(hdSnapshot: Boolean = false) {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            val st = _uiState.value
            _uiState.update { it.copy(isCapturingFrame = true, screenNotice = if (hdSnapshot) "Capturing HD screenshot..." else "Refreshing screen...") }
            val w = if (hdSnapshot) 1600 else st.screenQuality.maxWidth
            val q = if (hdSnapshot) 88 else st.screenQuality.jpegQuality
            val res = client.fetchScreenFrame(pc, st.selectedMonitor, w, q)
            if (res.ok && res.jpegBytes != null) {
                _uiState.update { cur ->
                    cur.copy(
                        isCapturingFrame = false,
                        screenFrameBytes = res.jpegBytes,
                        screenFrameSeq = cur.screenFrameSeq + 1,
                        activeTransport = res.transport,
                        screenNotice = if (hdSnapshot) "HD Screenshot captured (${res.width}x${res.height})" else ""
                    )
                }
            } else {
                _uiState.update { cur ->
                    cur.copy(
                        isCapturingFrame = false,
                        screenNotice = res.error ?: "Could not capture screen"
                    )
                }
            }
        }
    }

    fun saveHdScreenshotToGallery() {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isCapturingFrame = true, screenNotice = "Capturing & saving HD screenshot...") }
            val st = _uiState.value
            val res = client.fetchScreenFrame(pc, st.selectedMonitor, maxWidth = 1920, quality = 90)
            val bytes = if (res.ok && res.jpegBytes != null) res.jpegBytes else st.screenFrameBytes
            if (bytes == null) {
                _uiState.update { it.copy(isCapturingFrame = false, screenNotice = res.error ?: "No screenshot available") }
                return@launch
            }
            if (res.ok && res.jpegBytes != null) {
                _uiState.update { cur ->
                    cur.copy(
                        screenFrameBytes = res.jpegBytes,
                        screenFrameSeq = cur.screenFrameSeq + 1,
                        activeTransport = res.transport
                    )
                }
            }
            val fileName = "PC_Screenshot_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.jpg"
            val saved = withContext(Dispatchers.IO) {
                saveImageToPhoneGallery(getApplication(), fileName, bytes)
            }
            _uiState.update {
                it.copy(
                    isCapturingFrame = false,
                    screenNotice = if (saved) "Saved $fileName to Pictures/RemoteLocker!" else "Failed to save screenshot"
                )
            }
        }
    }

    fun sendRemoteClick(nx: Float, ny: Float, type: String = "CLICK") {
        val pc = _uiState.value.selectedDevice ?: return
        val monitor = _uiState.value.selectedMonitor
        viewModelScope.launch {
            val payload = JSONObject().apply {
                put("type", type)
                put("monitor", monitor)
                put("nx", nx.coerceIn(0f, 1f).toDouble())
                put("ny", ny.coerceIn(0f, 1f).toDouble())
            }.toString()
            val res = client.sendCommand(pc, "REMOTE_INPUT", payload)
            if (!res.ok) {
                _uiState.update { it.copy(screenNotice = res.error ?: "Remote input failed") }
            } else if (!_uiState.value.isLiveScreen) {
                delay(180)
                captureSingleFrame(hdSnapshot = false)
            }
        }
    }

    fun sendRemoteScroll(delta: Int) {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            val payload = JSONObject().apply {
                put("type", "SCROLL")
                put("delta", delta)
            }.toString()
            val res = client.sendCommand(pc, "REMOTE_INPUT", payload)
            if (!res.ok) {
                _uiState.update { it.copy(screenNotice = res.error ?: "Scroll failed") }
            } else if (!_uiState.value.isLiveScreen) {
                delay(150)
                captureSingleFrame(hdSnapshot = false)
            }
        }
    }

    fun sendRemoteKey(key: String) {
        val pc = _uiState.value.selectedDevice ?: return
        viewModelScope.launch {
            val payload = JSONObject().apply {
                put("type", "KEY")
                put("key", key)
            }.toString()
            val res = client.sendCommand(pc, "REMOTE_INPUT", payload)
            if (!res.ok) {
                _uiState.update { it.copy(screenNotice = res.error ?: "Key failed") }
            } else if (!_uiState.value.isLiveScreen) {
                delay(150)
                captureSingleFrame(hdSnapshot = false)
            }
        }
    }

    fun sendRemoteText(text: String) {
        val pc = _uiState.value.selectedDevice ?: return
        if (text.isEmpty()) return
        viewModelScope.launch {
            val payload = JSONObject().apply {
                put("type", "TYPE_TEXT")
                put("text", text)
            }.toString()
            val res = client.sendCommand(pc, "REMOTE_INPUT", payload)
            _uiState.update {
                it.copy(screenNotice = if (res.ok) "Typed on PC" else (res.error ?: "Type failed"))
            }
            if (res.ok && !_uiState.value.isLiveScreen) {
                delay(180)
                captureSingleFrame(hdSnapshot = false)
            }
        }
    }

    private fun saveImageToPhoneGallery(context: Context, fileName: String, jpegBytes: ByteArray): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/RemoteLocker")
                }
                val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return false
                context.contentResolver.openOutputStream(uri)?.use { it.write(jpegBytes) } ?: return false
                true
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "RemoteLocker"
                )
                dir.mkdirs()
                File(dir, fileName).writeBytes(jpegBytes)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    override fun onCleared() {
        stopLiveScreen()
        super.onCleared()
    }

    fun scanLanDevices(autoUpdateSelectedIp: Boolean = false) {
        viewModelScope.launch {
            _uiState.update { it.copy(isScanningLan = true) }
            val discovered = client.discoverLanPcs()
            _uiState.update { it.copy(discoveredPcs = discovered, isScanningLan = false) }

            if (autoUpdateSelectedIp) {
                val sel = _uiState.value.selectedDevice
                val match = discovered.firstOrNull { it.deviceId == sel?.id }
                if (sel != null && match != null) {
                    val updated = sel.copy(host = match.host, port = match.port, name = match.pcName)
                    upsertDevice(updated)
                    showNotice("Updated LAN IP to ${match.host}:${match.port}")
                } else {
                    showNotice(
                        if (discovered.isEmpty()) "No RemoteLocker PCs found on Wi-Fi"
                        else "Found ${discovered.size} PC(s) on Wi-Fi, none matched paired ID",
                        isError = true
                    )
                }
            }
        }
    }

    // ==================== HELPERS ====================

    private fun applyClipboardPayload(payload: JSONObject, transport: String, notice: String?) {
        val clipText = payload.optString("clipboardText", "")
        val histArr = payload.optJSONArray("history")
        val items = mutableListOf<ClipboardHistoryItem>()
        if (histArr != null) {
            for (i in 0 until histArr.length()) {
                val o = histArr.optJSONObject(i) ?: continue
                items.add(
                    ClipboardHistoryItem(
                        id = o.optString("id", "$i"),
                        text = o.optString("text", ""),
                        source = o.optString("source", "pc"),
                        timestampMs = o.optLong("timestampMs", 0L)
                    )
                )
            }
        }
        _uiState.update {
            it.copy(
                activeTransport = transport,
                pcClipboardText = clipText,
                clipboardHistory = items,
                clipNotice = notice ?: it.clipNotice
            )
        }
    }

    private fun applyFilesPayload(payload: JSONObject) {
        val arr = payload.optJSONArray("files") ?: return
        val items = mutableListOf<DroppedFileItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            items.add(
                DroppedFileItem(
                    name = o.optString("name", ""),
                    sizeBytes = o.optLong("sizeBytes", 0L),
                    modifiedMs = o.optLong("modifiedMs", 0L)
                )
            )
        }
        _uiState.update { it.copy(droppedFiles = items) }
    }

    private fun applyLockResult(res: CommandResult, action: String) {
        val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        if (res.ok) {
            val transportName = if (res.transport == "relay") "Internet Relay" else "LAN Wi-Fi"
            val summary = when (action) {
                "LOCK" -> "PC locked via $transportName • $timeStr"
                "UNLOCK" -> "PC unlocked via $transportName • $timeStr"
                else -> "Synced via $transportName • $timeStr"
            }
            _uiState.update {
                it.copy(
                    isBusy = false,
                    isLocked = res.locked ?: it.isLocked,
                    activeTransport = res.transport,
                    statusMessage = summary,
                    isError = false
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    isBusy = false,
                    activeTransport = if (res.transport == "none") "offline" else res.transport,
                    statusMessage = res.error ?: "Command failed",
                    isError = true
                )
            }
        }
    }
}
