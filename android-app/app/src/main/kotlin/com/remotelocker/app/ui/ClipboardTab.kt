package com.remotelocker.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.remotelocker.app.model.ClipboardHistoryItem
import com.remotelocker.app.model.DroppedFileItem
import com.remotelocker.app.ui.theme.CardBorder
import com.remotelocker.app.ui.theme.CardSurface
import com.remotelocker.app.ui.theme.ElectricBlue
import com.remotelocker.app.ui.theme.EmeraldUnlocked
import com.remotelocker.app.ui.theme.ObsidianBg
import com.remotelocker.app.ui.theme.SlateMuted
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ClipboardTab(
    state: RemoteLockerUiState,
    viewModel: RemoteLockerViewModel
) {
    var draftText by remember { mutableStateOf("") }

    LaunchedEffect(state.selectedDeviceId) {
        viewModel.fetchClipboardAndFiles()
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.uploadFileUrisToPc(uris)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Notice pill
        if (state.clipNotice.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ElectricBlue.copy(alpha = 0.14f))
                    .border(1.dp, ElectricBlue.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Text(
                    text = state.clipNotice,
                    color = Color(0xFFDBEAFE),
                    fontSize = 12.5.sp
                )
            }
        }

        // 1. Instant Two-Way Clipboard Sync Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = CardSurface),
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, tint = EmeraldUnlocked, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Two-Way Clipboard", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    IconButton(onClick = { viewModel.fetchClipboardAndFiles() }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = "Sync", tint = SlateMuted, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { viewModel.pushPhoneClipboardToPc() },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                    ) {
                        Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Phone → PC", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = { viewModel.pullPcClipboardToPhone() },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldUnlocked)
                    ) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("PC → Phone", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Current PC Clipboard Preview
                Text("Current PC Clipboard:", color = SlateMuted, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianBg)
                        .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    Text(
                        text = state.pcClipboardText.ifBlank { "(Empty — tap PC → Phone or Refresh to sync)" },
                        color = if (state.pcClipboardText.isBlank()) SlateMuted else Color.White,
                        fontSize = 13.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.height(12.dp))

                // Send Text or Link to PC
                OutlinedTextField(
                    value = draftText,
                    onValueChange = { draftText = it },
                    label = { Text("Type text or paste URL to send to PC", fontSize = 12.sp) },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (draftText.isNotBlank()) {
                                viewModel.sendTextToPcClipboard(draftText)
                                draftText = ""
                            }
                        },
                        enabled = draftText.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy to PC", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            if (draftText.isNotBlank()) {
                                viewModel.openUrlOnPc(draftText)
                                draftText = ""
                            }
                        },
                        enabled = draftText.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Icon(Icons.Default.OpenInBrowser, contentDescription = null, tint = EmeraldUnlocked, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open on PC", fontSize = 12.sp, color = Color.White)
                    }
                }
            }
        }

        // 2. Two-Way Photo & File Drop Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = CardSurface),
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, tint = ElectricBlue, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("LAN File & Photo Drop", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    if (state.isTransferringFile) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = EmeraldUnlocked)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Streaming LAN drop up to 2 GB with SHA-256 integrity check (≤2.5 MB over Relay).",
                    color = SlateMuted,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(12.dp))

                Button(
                    onClick = { filePicker.launch(arrayOf("*/*")) },
                    enabled = !state.isTransferringFile,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Drop Photo(s) or File(s) to PC", fontWeight = FontWeight.SemiBold)
                }

                if (state.isTransferringFile && state.transferLabel.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ObsidianBg)
                            .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                            .padding(10.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = state.transferLabel,
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            LinearProgressIndicator(
                                progress = { state.transferProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = EmeraldUnlocked,
                                trackColor = CardBorder
                            )
                            if (state.transferDetail.isNotBlank()) {
                                Text(
                                    text = state.transferDetail,
                                    color = SlateMuted,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }

                if (state.droppedFiles.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text("PC Drops Folder (tap ↓ to save to phone):", color = SlateMuted, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    state.droppedFiles.take(12).forEachIndexed { idx, file ->
                        if (idx > 0) HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 4.dp))
                        DroppedFileRow(
                            file = file,
                            enabled = !state.isTransferringFile,
                            onDownload = { viewModel.downloadFileFromPc(file.name) },
                            onDelete = { viewModel.deleteDroppedFile(file.name) }
                        )
                    }
                }
            }
        }

        // 3. Clipboard History Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = CardSurface),
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.History, contentDescription = null, tint = EmeraldUnlocked, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Clipboard History", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Spacer(Modifier.height(10.dp))

                if (state.clipboardHistory.isEmpty()) {
                    Text(
                        text = "No clipboard history yet. Copy something on your PC or push from your phone.",
                        color = SlateMuted,
                        fontSize = 12.5.sp
                    )
                } else {
                    state.clipboardHistory.take(15).forEachIndexed { idx, item ->
                        if (idx > 0) HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 6.dp))
                        ClipboardHistoryRow(
                            item = item,
                            onCopyPhone = { viewModel.copyTextToPhoneClipboard(item.text) },
                            onSendPc = { viewModel.sendTextToPcClipboard(item.text) },
                            onOpenUrl = { viewModel.openUrlOnPc(item.text) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DroppedFileRow(
    file: DroppedFileItem,
    enabled: Boolean,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.AutoMirrored.Filled.InsertDriveFile, contentDescription = null, tint = SlateMuted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(file.name, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(formatBytes(file.sizeBytes), color = SlateMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        IconButton(onClick = onDownload, enabled = enabled, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Download, contentDescription = "Download to Phone", tint = EmeraldUnlocked)
        }
        IconButton(onClick = onDelete, enabled = enabled, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.DeleteOutline, contentDescription = "Delete from PC Drops", tint = SlateMuted, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun ClipboardHistoryRow(
    item: ClipboardHistoryItem,
    onCopyPhone: () -> Unit,
    onSendPc: () -> Unit,
    onOpenUrl: () -> Unit
) {
    val isLink = item.text.trim().startsWith("http://", true) || item.text.trim().startsWith("https://", true)
    val timeStr = remember(item.timestampMs) {
        if (item.timestampMs > 0) SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(item.timestampMs)) else ""
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (item.source == "phone") ElectricBlue.copy(alpha = 0.2f) else EmeraldUnlocked.copy(alpha = 0.2f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = item.source.uppercase(),
                        color = if (item.source == "phone") ElectricBlue else EmeraldUnlocked,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (timeStr.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Text(timeStr, color = SlateMuted, fontSize = 10.sp)
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = item.text,
                color = Color.White,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onCopyPhone, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Default.ContentCopy, contentDescription = "Copy to Phone", tint = EmeraldUnlocked, modifier = Modifier.size(17.dp))
        }
        IconButton(onClick = onSendPc, modifier = Modifier.size(34.dp)) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send to PC", tint = ElectricBlue, modifier = Modifier.size(17.dp))
        }
        if (isLink) {
            IconButton(onClick = onOpenUrl, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.OpenInBrowser, contentDescription = "Open on PC", tint = Color(0xFFFBBF24), modifier = Modifier.size(17.dp))
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}
