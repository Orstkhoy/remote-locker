package com.remotelocker.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.remotelocker.app.model.DEFAULT_RELAY_URL
import com.remotelocker.app.model.DiscoveredPc
import com.remotelocker.app.model.PairedPc
import com.remotelocker.app.model.PairingUriParser
import com.remotelocker.app.ui.theme.AmberWarn
import com.remotelocker.app.ui.theme.CardBorder
import com.remotelocker.app.ui.theme.CardSurface
import com.remotelocker.app.ui.theme.CrimsonLocked
import com.remotelocker.app.ui.theme.ElectricBlue
import com.remotelocker.app.ui.theme.EmeraldUnlocked
import com.remotelocker.app.ui.theme.ObsidianBg
import com.remotelocker.app.ui.theme.SlateMuted

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteLockerScreen(
    activity: FragmentActivity,
    viewModel: RemoteLockerViewModel
) {
    val state by viewModel.uiState.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Lock, 1 = Clipboard, 2 = Desk, 3 = Screen
    var isFullscreenScreen by remember { mutableStateOf(false) }
    var showPairDialog by remember { mutableStateOf(false) }
    var editingDevice by remember { mutableStateOf<PairedPc?>(null) }
    var showDeviceDropdown by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val qrLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (!contents.isNullOrBlank()) {
            if (viewModel.handlePairingUri(contents)) {
                showPairDialog = false
            } else {
                viewModel.showNotice("Invalid QR code — scan the QR shown in RemoteLocker PC", isError = true)
            }
        }
    }

    fun launchQrScanner() {
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt("Scan the QR Code on RemoteLocker PC")
            setBeepEnabled(true)
            setOrientationLocked(false)
        }
        qrLauncher.launch(options)
    }

    fun triggerUnlockFlow(pc: PairedPc) {
        if (state.biometricForUnlock) {
            BiometricHelper.authenticateForUnlock(
                activity = activity,
                pcName = pc.name,
                onSuccess = { viewModel.sendUnlock() },
                onFailure = { err -> viewModel.showNotice(err, isError = true) }
            )
        } else {
            viewModel.sendUnlock()
        }
    }

    if (isFullscreenScreen && state.selectedDevice != null) {
        FullscreenScreenOverlay(
            activity = activity,
            state = state,
            viewModel = viewModel,
            onExit = { isFullscreenScreen = false }
        )
        return
    }

    Scaffold(
        containerColor = ObsidianBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = ObsidianBg,
                    titleContentColor = Color.White
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = EmeraldUnlocked,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "RemoteLocker Hub",
                            fontWeight = FontWeight.Bold,
                            fontSize = 19.sp
                        )
                    }
                },
                actions = {
                    if (state.selectedDevice != null) {
                        IconButton(
                            onClick = {
                                when (selectedTab) {
                                    0 -> viewModel.refreshStatus()
                                    1 -> viewModel.fetchClipboardAndFiles()
                                    2 -> viewModel.fetchStats(silent = false)
                                    else -> viewModel.captureSingleFrame(hdSnapshot = false)
                                }
                            },
                            enabled = !state.isBusy
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = SlateMuted)
                        }
                    }
                    IconButton(onClick = {
                        editingDevice = null
                        showPairDialog = true
                    }) {
                        Icon(Icons.Default.Add, contentDescription = "Pair PC", tint = ElectricBlue)
                    }
                }
            )
        },
        bottomBar = {
            if (state.selectedDevice != null) {
                NavigationBar(
                    containerColor = CardSurface,
                    contentColor = Color.White
                ) {
                    val navColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = EmeraldUnlocked,
                        selectedTextColor = EmeraldUnlocked,
                        indicatorColor = EmeraldUnlocked.copy(alpha = 0.14f),
                        unselectedIconColor = SlateMuted,
                        unselectedTextColor = SlateMuted
                    )
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = {
                            if (selectedTab == 3) viewModel.stopLiveScreen()
                            selectedTab = 0
                        },
                        icon = { Icon(Icons.Default.Shield, contentDescription = "Lock") },
                        label = { Text("Lock") },
                        colors = navColors
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = {
                            if (selectedTab == 3) viewModel.stopLiveScreen()
                            selectedTab = 1
                        },
                        icon = { Icon(Icons.Default.ContentPaste, contentDescription = "Clipboard") },
                        label = { Text("Clipboard") },
                        colors = navColors
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = {
                            if (selectedTab == 3) viewModel.stopLiveScreen()
                            selectedTab = 2
                        },
                        icon = { Icon(Icons.Default.Tune, contentDescription = "Desk") },
                        label = { Text("Desk") },
                        colors = navColors
                    )
                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        icon = { Icon(Icons.Default.DesktopWindows, contentDescription = "Screen") },
                        label = { Text("Screen") },
                        colors = navColors
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val activePc = state.selectedDevice
            if (activePc == null) {
                UnpairedOnboardingCard(
                    onScanQr = { launchQrScanner() },
                    onManualPair = {
                        editingDevice = null
                        showPairDialog = true
                    }
                )
            } else {
                // Shared active PC header card across all 3 tabs
                PcHeaderCard(
                    pc = activePc,
                    allDevices = state.devices,
                    activeTransport = state.activeTransport,
                    showDropdown = showDeviceDropdown,
                    onToggleDropdown = { showDeviceDropdown = it },
                    onSelectDevice = { viewModel.selectDevice(it) },
                    onEditDevice = {
                        editingDevice = activePc
                        showPairDialog = true
                    }
                )

                Spacer(Modifier.height(18.dp))

                when (selectedTab) {
                    0 -> LockTabContent(
                        activePc = activePc,
                        state = state,
                        viewModel = viewModel,
                        onTriggerUnlock = { triggerUnlockFlow(activePc) },
                        onEditConnection = {
                            editingDevice = activePc
                            showPairDialog = true
                        },
                        onScanNewQr = { launchQrScanner() },
                        onDeletePc = { showDeleteConfirm = true }
                    )
                    1 -> ClipboardTab(state = state, viewModel = viewModel)
                    2 -> DeskTab(state = state, viewModel = viewModel)
                    3 -> ScreenTab(
                        state = state,
                        viewModel = viewModel,
                        onEnterFullscreen = { isFullscreenScreen = true }
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showPairDialog) {
        PairOrEditPcDialog(
            initialPc = editingDevice,
            discoveredPcs = state.discoveredPcs,
            isScanningLan = state.isScanningLan,
            onScanQr = { launchQrScanner() },
            onScanLan = { viewModel.scanLanDevices(autoUpdateSelectedIp = false) },
            onSave = { pc ->
                viewModel.upsertDevice(pc)
                showPairDialog = false
            },
            onDismiss = { showPairDialog = false }
        )
    }

    if (showDeleteConfirm && state.selectedDevice != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = CardSurface,
            title = { Text("Remove ${state.selectedDevice?.name}?", color = Color.White) },
            text = {
                Text(
                    "You will need to scan the QR code on your PC again to control it from this phone.",
                    color = SlateMuted
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    viewModel.removeSelectedDevice()
                }) {
                    Text("Remove", color = CrimsonLocked, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel", color = SlateMuted)
                }
            }
        )
    }
}

@Composable
private fun LockTabContent(
    activePc: PairedPc,
    state: RemoteLockerUiState,
    viewModel: RemoteLockerViewModel,
    onTriggerUnlock: () -> Unit,
    onEditConnection: () -> Unit,
    onScanNewQr: () -> Unit,
    onDeletePc: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(6.dp))

        HeroLockControl(
            isLocked = state.isLocked,
            isBusy = state.isBusy,
            biometricEnabled = state.biometricForUnlock,
            onTapLock = { viewModel.sendLock() },
            onTapUnlock = onTriggerUnlock
        )

        Spacer(Modifier.height(20.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = { viewModel.sendLock() },
                enabled = !state.isBusy,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = CrimsonLocked)
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Lock PC", fontWeight = FontWeight.SemiBold)
            }

            Button(
                onClick = onTriggerUnlock,
                enabled = !state.isBusy,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldUnlocked)
            ) {
                Icon(
                    imageVector = if (state.biometricForUnlock) Icons.Default.Fingerprint else Icons.Default.LockOpen,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("Unlock PC", fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(14.dp))
        StatusBanner(message = state.statusMessage, isError = state.isError)
        Spacer(Modifier.height(18.dp))

        SecurityAndConnectionCard(
            pc = activePc,
            biometricForUnlock = state.biometricForUnlock,
            isScanningLan = state.isScanningLan,
            onToggleBiometric = { viewModel.setBiometricRequired(it) },
            onRefreshLanIp = { viewModel.scanLanDevices(autoUpdateSelectedIp = true) },
            onEditConnection = onEditConnection,
            onScanNewQr = onScanNewQr,
            onDeletePc = onDeletePc
        )
    }
}

@Composable
private fun UnpairedOnboardingCard(
    onScanQr: () -> Unit,
    onManualPair: () -> Unit
) {
    Spacer(Modifier.height(24.dp))
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(CircleShape)
                    .background(ElectricBlue.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Computer,
                    contentDescription = null,
                    tint = ElectricBlue,
                    modifier = Modifier.size(42.dp)
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = "Pair Your Windows PC",
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Open RemoteLockerPC.exe on your computer, then scan its QR code to unlock Remote Lock, Two-Way Clipboard, File Drop, and PC Desk Controls.",
                fontSize = 14.sp,
                color = SlateMuted,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp
            )
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onScanQr,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                Spacer(Modifier.width(10.dp))
                Text("Scan PC QR Code", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onManualPair,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Text("Paste Pairing Link / Manual Setup", color = Color.White)
            }
        }
    }
}

@Composable
private fun PcHeaderCard(
    pc: PairedPc,
    allDevices: List<PairedPc>,
    activeTransport: String,
    showDropdown: Boolean,
    onToggleDropdown: (Boolean) -> Unit,
    onSelectDevice: (String) -> Unit,
    onEditDevice: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(ElectricBlue.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Computer, contentDescription = null, tint = ElectricBlue, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Box(modifier = Modifier.weight(1f)) {
                Column(
                    modifier = Modifier.clickable(enabled = allDevices.size > 1) {
                        onToggleDropdown(true)
                    }
                ) {
                    Text(
                        text = pc.name + if (allDevices.size > 1) " ▾" else "",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${pc.host.ifBlank { "No LAN IP" }}:${pc.port}" +
                            if (pc.relayUrl.isNotBlank()) " • Relay Ready" else "",
                        color = SlateMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                DropdownMenu(
                    expanded = showDropdown,
                    onDismissRequest = { onToggleDropdown(false) }
                ) {
                    allDevices.forEach { dev ->
                        DropdownMenuItem(
                            text = { Text("${dev.name} (${dev.host})") },
                            onClick = {
                                onToggleDropdown(false)
                                onSelectDevice(dev.id)
                            }
                        )
                    }
                }
            }
            TransportBadge(activeTransport)
            IconButton(onClick = onEditDevice, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Edit, contentDescription = "Edit PC", tint = SlateMuted, modifier = Modifier.size(17.dp))
            }
        }
    }
}

@Composable
private fun TransportBadge(transport: String) {
    val (label, color, icon) = when (transport) {
        "lan" -> Triple("LAN", EmeraldUnlocked, Icons.Default.Wifi)
        "relay" -> Triple("RELAY", ElectricBlue, Icons.Default.Cloud)
        "offline" -> Triple("OFFLINE", CrimsonLocked, Icons.Default.WifiOff)
        else -> Triple("SYNC", AmberWarn, Icons.Default.Wifi)
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(color.copy(alpha = 0.15f))
            .border(1.dp, color.copy(alpha = 0.4f), RoundedCornerShape(20.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, color = color, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun HeroLockControl(
    isLocked: Boolean?,
    isBusy: Boolean,
    biometricEnabled: Boolean,
    onTapLock: () -> Unit,
    onTapUnlock: () -> Unit
) {
    val targetColor = when (isLocked) {
        true -> CrimsonLocked
        false -> EmeraldUnlocked
        null -> ElectricBlue
    }
    val accent by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(durationMillis = 350),
        label = "accentColor"
    )

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(204.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.28f), Color.Transparent)
                    )
                )
                .clickable(enabled = !isBusy) {
                    if (isLocked == true) onTapUnlock() else onTapLock()
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(156.dp)
                    .clip(CircleShape)
                    .background(CardSurface)
                    .border(3.dp, accent, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        color = accent,
                        strokeWidth = 4.dp,
                        modifier = Modifier.size(50.dp)
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = if (isLocked == true) Icons.Default.Lock else Icons.Default.LockOpen,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(54.dp)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = when (isLocked) {
                                true -> "LOCKED"
                                false -> "UNLOCKED"
                                null -> "TAP TO LOCK"
                            },
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp,
                            letterSpacing = 1.2.sp
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = when (isLocked) {
                true -> if (biometricEnabled) "Tap shield & verify fingerprint to unlock PC" else "Tap shield to unlock PC"
                false -> "Tap shield to lock your PC completely"
                null -> "Status unknown — tap to lock or press refresh"
            },
            color = SlateMuted,
            fontSize = 13.sp,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun StatusBanner(message: String, isError: Boolean) {
    val bg = if (isError) CrimsonLocked.copy(alpha = 0.14f) else CardSurface
    val border = if (isError) CrimsonLocked.copy(alpha = 0.45f) else CardBorder
    val fg = if (isError) Color(0xFFFCA5A5) else Color(0xFFCBD5E1)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(
            text = message,
            color = fg,
            fontSize = 12.5.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun SecurityAndConnectionCard(
    pc: PairedPc,
    biometricForUnlock: Boolean,
    isScanningLan: Boolean,
    onToggleBiometric: (Boolean) -> Unit,
    onRefreshLanIp: () -> Unit,
    onEditConnection: () -> Unit,
    onScanNewQr: () -> Unit,
    onDeletePc: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Security & Connectivity",
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp
            )
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Fingerprint, contentDescription = null, tint = EmeraldUnlocked)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Biometric Unlock Confirmation", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Require Fingerprint / Face / PIN before unlocking PC", color = SlateMuted, fontSize = 12.sp)
                }
                Switch(
                    checked = biometricForUnlock,
                    onCheckedChange = onToggleBiometric,
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = EmeraldUnlocked)
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = CardBorder)

            Text(
                text = "Internet Relay: " + pc.relayUrl.ifBlank { "Not configured (LAN Wi-Fi only)" },
                color = SlateMuted,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onRefreshLanIp,
                    enabled = !isScanningLan,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Text(
                        if (isScanningLan) "Scanning..." else "Find IP on Wi-Fi",
                        fontSize = 12.sp,
                        color = Color.White
                    )
                }
                OutlinedButton(
                    onClick = onEditConnection,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Text("Edit Relay / IP", fontSize = 12.sp, color = Color.White)
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = onScanNewQr) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Re-scan QR")
                }
                TextButton(onClick = onDeletePc) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = CrimsonLocked, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Remove PC", color = CrimsonLocked)
                }
            }
        }
    }
}

@Composable
private fun PairOrEditPcDialog(
    initialPc: PairedPc?,
    discoveredPcs: List<DiscoveredPc>,
    isScanningLan: Boolean,
    onScanQr: () -> Unit,
    onScanLan: () -> Unit,
    onSave: (PairedPc) -> Unit,
    onDismiss: () -> Unit
) {
    var pasteUri by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(initialPc?.name ?: "") }
    var host by remember { mutableStateOf(initialPc?.host ?: "") }
    var port by remember { mutableStateOf((initialPc?.port ?: 9847).toString()) }
    var deviceId by remember { mutableStateOf(initialPc?.id ?: "") }
    var secret by remember { mutableStateOf(initialPc?.secret ?: "") }
    var relayUrl by remember { mutableStateOf(initialPc?.relayUrl ?: DEFAULT_RELAY_URL) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurface,
        title = {
            Text(
                if (initialPc == null) "Pair Windows PC" else "Edit PC Connection",
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onScanQr,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Scan QR", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onScanLan,
                        enabled = !isScanningLan,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Text(if (isScanningLan) "Scanning..." else "Find LAN PC", fontSize = 12.sp, color = Color.White)
                    }
                }

                if (discoveredPcs.isNotEmpty()) {
                    Text("Discovered on Wi-Fi (tap to fill):", color = EmeraldUnlocked, fontSize = 12.sp)
                    discoveredPcs.forEach { d ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(ObsidianBg)
                                .clickable {
                                    name = d.pcName
                                    host = d.host
                                    port = d.port.toString()
                                    deviceId = d.deviceId
                                }
                                .padding(8.dp)
                        ) {
                            Text("${d.pcName} • ${d.host}:${d.port}", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }

                if (initialPc == null) {
                    OutlinedTextField(
                        value = pasteUri,
                        onValueChange = { text ->
                            pasteUri = text
                            PairingUriParser.parse(text)?.let { parsed ->
                                name = parsed.name
                                host = parsed.host
                                port = parsed.port.toString()
                                deviceId = parsed.id
                                secret = parsed.secret
                                relayUrl = parsed.relayUrl
                                errorMsg = null
                            }
                        },
                        label = { Text("Paste Pairing Link (optional)", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("PC Name", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text("LAN IP", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(2f)
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it },
                        label = { Text("Port", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = relayUrl,
                    onValueChange = { relayUrl = it },
                    label = { Text("Internet Relay URL (built-in default)", fontSize = 12.sp) },
                    placeholder = { Text(DEFAULT_RELAY_URL, fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = deviceId,
                    onValueChange = { deviceId = it },
                    label = { Text("Device ID", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text("Shared Secret", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                errorMsg?.let {
                    Text(it, color = CrimsonLocked, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (deviceId.isBlank() || secret.isBlank()) {
                        errorMsg = "Device ID and Shared Secret are required (scan QR or paste link)."
                        return@Button
                    }
                    if (host.isBlank() && relayUrl.isBlank()) {
                        errorMsg = "Enter at least a LAN IP or an Internet Relay URL."
                        return@Button
                    }
                    onSave(
                        PairedPc(
                            id = deviceId.trim(),
                            name = name.trim().ifEmpty { "My PC" },
                            host = host.trim(),
                            port = port.trim().toIntOrNull() ?: 9847,
                            secret = secret.trim(),
                            relayUrl = relayUrl.trim().trimEnd('/')
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldUnlocked)
            ) {
                Text("Save PC")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = SlateMuted)
            }
        }
    )
}
