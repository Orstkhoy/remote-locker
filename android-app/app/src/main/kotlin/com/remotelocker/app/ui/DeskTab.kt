package com.remotelocker.app.ui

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.remotelocker.app.model.PcStats
import com.remotelocker.app.ui.theme.AmberWarn
import com.remotelocker.app.ui.theme.CardBorder
import com.remotelocker.app.ui.theme.CardSurface
import com.remotelocker.app.ui.theme.CrimsonLocked
import com.remotelocker.app.ui.theme.ElectricBlue
import com.remotelocker.app.ui.theme.EmeraldUnlocked
import com.remotelocker.app.ui.theme.ObsidianBg
import com.remotelocker.app.ui.theme.SlateMuted
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun DeskTab(
    state: RemoteLockerUiState,
    viewModel: RemoteLockerViewModel
) {
    val stats = state.pcStats ?: PcStats()
    var sliderVol by remember(stats.volumePercent) { mutableFloatStateOf(stats.volumePercent.toFloat()) }
    var isDraggingVol by remember { mutableStateOf(false) }
    var timerMode by remember { mutableStateOf("SLEEP") }
    var pendingPowerConfirm by remember { mutableStateOf<String?>(null) }

    // Live auto-refresh every 2.5 seconds while viewing the Desk tab
    LaunchedEffect(state.selectedDeviceId) {
        viewModel.fetchStats(silent = false)
        while (true) {
            delay(2500)
            viewModel.fetchStats(silent = true)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Active Sleep/Shutdown Countdown Banner
        if (stats.timerActive && stats.timerRemainingSec > 0) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = AmberWarn.copy(alpha = 0.16f)),
                border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Timer, contentDescription = null, tint = AmberWarn)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${stats.timerAction} Timer Active",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp
                        )
                        Text(
                            text = "Remaining: ${formatDuration(stats.timerRemainingSec.toLong())}",
                            color = AmberWarn,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    IconButton(onClick = { viewModel.setPowerTimer("CANCEL", 0) }) {
                        Icon(Icons.Default.Close, contentDescription = "Cancel Timer", tint = Color.White)
                    }
                }
            }
        }

        // 1. Live System Telemetry (2x2 Grid)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MetricTile(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Speed,
                label = "CPU Usage",
                value = "${stats.cpuPercent}%",
                subtext = "Live load",
                progress = stats.cpuPercent / 100f,
                accent = if (stats.cpuPercent > 80) CrimsonLocked else ElectricBlue
            )
            MetricTile(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Memory,
                label = "Memory (RAM)",
                value = "${stats.ramPercent}%",
                subtext = String.format(
                    Locale.US,
                    "%.1f / %.1f GB",
                    stats.ramUsedMb / 1024.0,
                    stats.ramTotalMb / 1024.0
                ),
                progress = stats.ramPercent / 100f,
                accent = if (stats.ramPercent > 85) AmberWarn else EmeraldUnlocked
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MetricTile(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Storage,
                label = "System Disk",
                value = "${stats.diskPercent}%",
                subtext = String.format(Locale.US, "%.0f / %.0f GB", stats.diskUsedGb, stats.diskTotalGb),
                progress = stats.diskPercent / 100f,
                accent = if (stats.diskPercent > 90) CrimsonLocked else Color(0xFF8B5CF6)
            )
            MetricTile(
                modifier = Modifier.weight(1f),
                icon = Icons.Default.SwapVert,
                label = "Network",
                value = formatRate(stats.netDownKbps),
                subtext = "↑ ${formatRate(stats.netUpKbps)}",
                progress = null,
                accent = EmeraldUnlocked
            )
        }

        // Uptime & Battery bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp, vertical = 9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Uptime: ${formatDuration(stats.uptimeSec)}",
                    color = SlateMuted,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (stats.batteryPercent >= 0) {
                        Icon(
                            Icons.Default.BatteryChargingFull,
                            contentDescription = null,
                            tint = if (stats.isCharging) EmeraldUnlocked else SlateMuted,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "${stats.batteryPercent}%" + if (stats.isCharging) " ⚡" else "",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    } else {
                        Text("AC Power", color = SlateMuted, fontSize = 12.sp)
                    }
                }
            }
        }

        // 2. Media & Volume Remote Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = CardSurface),
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Media & Volume Remote", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Spacer(Modifier.height(14.dp))

                // Media Transport Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { viewModel.sendMedia("PREV") },
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(ObsidianBg)
                    ) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(28.dp))
                    }

                    IconButton(
                        onClick = { viewModel.sendMedia("PLAY_PAUSE") },
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(ElectricBlue)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "Play / Pause", tint = Color.White, modifier = Modifier.size(34.dp))
                    }

                    IconButton(
                        onClick = { viewModel.sendMedia("NEXT") },
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(ObsidianBg)
                    ) {
                        Icon(Icons.Default.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(28.dp))
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Master Volume Slider + Mute
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { viewModel.toggleMute() }) {
                        Icon(
                            imageVector = if (stats.isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "Mute Toggle",
                            tint = if (stats.isMuted) CrimsonLocked else EmeraldUnlocked
                        )
                    }
                    Slider(
                        value = if (isDraggingVol) sliderVol else stats.volumePercent.toFloat(),
                        onValueChange = {
                            isDraggingVol = true
                            sliderVol = it
                        },
                        onValueChangeFinished = {
                            isDraggingVol = false
                            viewModel.setVolume(sliderVol.toInt())
                        },
                        valueRange = 0f..100f,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = EmeraldUnlocked,
                            activeTrackColor = EmeraldUnlocked,
                            inactiveTrackColor = CardBorder
                        )
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (stats.isMuted) "MUTE" else "${(if (isDraggingVol) sliderVol.toInt() else stats.volumePercent)}%",
                        color = if (stats.isMuted) CrimsonLocked else Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.width(42.dp)
                    )
                }
            }
        }

        // 3. Power Controls & Sleep Timer Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = CardSurface),
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Power & Sleep Timer", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Spacer(Modifier.height(10.dp))

                // Timer mode toggle (Sleep vs Shutdown)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("SLEEP" to "Sleep Timer", "SHUTDOWN" to "Shutdown Timer").forEach { (mode, label) ->
                        val selected = timerMode == mode
                        OutlinedButton(
                            onClick = { timerMode = mode },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (selected) ElectricBlue else CardBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) ElectricBlue.copy(alpha = 0.18f) else Color.Transparent
                            )
                        ) {
                            Text(label, fontSize = 12.sp, color = if (selected) Color.White else SlateMuted)
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(15, 30, 60).forEach { mins ->
                        Button(
                            onClick = { viewModel.setPowerTimer(timerMode, mins) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = ObsidianBg)
                        ) {
                            Text("${mins}m", fontSize = 12.5.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    OutlinedButton(
                        onClick = { viewModel.setPowerTimer("CANCEL", 0) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Text("Off", fontSize = 12.sp, color = SlateMuted)
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Immediate Power Buttons (with confirmation)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { pendingPowerConfirm = "SLEEP" },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, ElectricBlue.copy(alpha = 0.5f))
                    ) {
                        Icon(Icons.Default.Bedtime, contentDescription = null, tint = ElectricBlue, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sleep", fontSize = 12.sp, color = Color.White)
                    }
                    OutlinedButton(
                        onClick = { pendingPowerConfirm = "RESTART" },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.5f))
                    ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = null, tint = AmberWarn, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Restart", fontSize = 12.sp, color = Color.White)
                    }
                    OutlinedButton(
                        onClick = { pendingPowerConfirm = "SHUTDOWN" },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CrimsonLocked.copy(alpha = 0.5f))
                    ) {
                        Icon(Icons.Default.PowerSettingsNew, contentDescription = null, tint = CrimsonLocked, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Off", fontSize = 12.sp, color = Color(0xFFFCA5A5))
                    }
                }
            }
        }

        if (state.deskNotice.isNotBlank()) {
            Text(
                text = state.deskNotice,
                color = SlateMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }

    pendingPowerConfirm?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingPowerConfirm = null },
            containerColor = CardSurface,
            title = { Text("Confirm PC $action?", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Are you sure you want to send $action to ${state.selectedDevice?.name ?: "your PC"} right now?",
                    color = SlateMuted
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingPowerConfirm = null
                    viewModel.sendPowerAction(action)
                }) {
                    Text(action, color = CrimsonLocked, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPowerConfirm = null }) {
                    Text("Cancel", color = SlateMuted)
                }
            }
        )
    }
}

@Composable
private fun MetricTile(
    modifier: Modifier,
    icon: ImageVector,
    label: String,
    value: String,
    subtext: String,
    progress: Float?,
    accent: Color
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(label, color = SlateMuted, fontSize = 11.5.sp)
            }
            Spacer(Modifier.height(6.dp))
            Text(value, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(subtext, color = SlateMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            if (progress != null) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = accent,
                    trackColor = ObsidianBg
                )
            }
        }
    }
}

private fun formatRate(kbps: Double): String {
    return if (kbps >= 1024.0) String.format(Locale.US, "%.1f MB/s", kbps / 1024.0)
    else String.format(Locale.US, "%.0f KB/s", kbps)
}

private fun formatDuration(totalSec: Long): String {
    if (totalSec <= 0) return "0m"
    val days = totalSec / 86400
    val hrs = (totalSec % 86400) / 3600
    val mins = (totalSec % 3600) / 60
    val secs = totalSec % 60
    return when {
        days > 0 -> "${days}d ${hrs}h ${mins}m"
        hrs > 0 -> "${hrs}h ${mins}m"
        mins > 0 -> "${mins}m ${secs}s"
        else -> "${secs}s"
    }
}
