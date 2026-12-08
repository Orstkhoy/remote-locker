package com.remotelocker.app.ui

import android.content.pm.ActivityInfo
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.remotelocker.app.model.ScreenQualityPreset
import com.remotelocker.app.ui.theme.AmberWarn
import com.remotelocker.app.ui.theme.CardBorder
import com.remotelocker.app.ui.theme.CardSurface
import com.remotelocker.app.ui.theme.CrimsonLocked
import com.remotelocker.app.ui.theme.ElectricBlue
import com.remotelocker.app.ui.theme.EmeraldUnlocked
import com.remotelocker.app.ui.theme.ObsidianBg
import com.remotelocker.app.ui.theme.SlateMuted
import java.util.Locale

@Composable
fun ScreenTab(
    state: RemoteLockerUiState,
    viewModel: RemoteLockerViewModel,
    onEnterFullscreen: () -> Unit
) {
    var rightClickMode by remember { mutableStateOf(false) }
    var textInput by remember { mutableStateOf("") }

    LaunchedEffect(state.selectedDeviceId) {
        viewModel.fetchMonitors()
        if (state.screenFrameBytes == null) {
            viewModel.captureSingleFrame(hdSnapshot = false)
        }
    }

    // Pause live stream cleanly when navigating away from the Screen tab
    DisposableEffect(Unit) {
        onDispose {
            // Note: Fullscreen keeps live stream running because ScreenTab stays mounted or restarts smoothly
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Live Screen Viewport Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = CardSurface),
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (state.isLiveScreen) CrimsonLocked else SlateMuted)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = if (state.isLiveScreen) {
                                String.format(Locale.US, "LIVE • %.1f FPS", state.screenFps)
                            } else {
                                "PC Screen Preview"
                            },
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { viewModel.saveHdScreenshotToGallery() },
                            enabled = !state.isCapturingFrame,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.SaveAlt, contentDescription = "Save Screenshot", tint = EmeraldUnlocked, modifier = Modifier.size(19.dp))
                        }
                        IconButton(
                            onClick = onEnterFullscreen,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.Fullscreen, contentDescription = "Fullscreen Landscape", tint = ElectricBlue, modifier = Modifier.size(22.dp))
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Interactive Zoomable Screen Surface
                InteractiveScreenSurface(
                    frameBytes = state.screenFrameBytes,
                    frameSeq = state.screenFrameSeq,
                    isLoading = state.isCapturingFrame,
                    rightClickMode = rightClickMode,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black)
                        .border(1.dp, CardBorder, RoundedCornerShape(12.dp)),
                    onTapNormalized = { nx, ny ->
                        viewModel.sendRemoteClick(nx, ny, if (rightClickMode) "RIGHT_CLICK" else "CLICK")
                    },
                    onDoubleTapNormalized = { nx, ny ->
                        viewModel.sendRemoteClick(nx, ny, "DOUBLE_CLICK")
                    },
                    onLongPressNormalized = { nx, ny ->
                        viewModel.sendRemoteClick(nx, ny, "RIGHT_CLICK")
                    }
                )

                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Tap = ${if (rightClickMode) "Right-Click" else "Click"} • Double-tap = Double-Click • Long-press = Right-Click • Pinch = Zoom",
                    color = SlateMuted,
                    fontSize = 10.5.sp
                )

                Spacer(Modifier.height(10.dp))

                // Primary Stream / Screenshot Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (state.isLiveScreen) viewModel.stopLiveScreen() else viewModel.startLiveScreen()
                        },
                        modifier = Modifier
                            .weight(1.2f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isLiveScreen) CrimsonLocked else ElectricBlue
                        )
                    ) {
                        Icon(
                            imageVector = if (state.isLiveScreen) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (state.isLiveScreen) "Stop Live" else "Start Live",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    OutlinedButton(
                        onClick = { viewModel.captureSingleFrame(hdSnapshot = true) },
                        enabled = !state.isCapturingFrame,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, tint = EmeraldUnlocked, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Snap HD", fontSize = 12.sp, color = Color.White)
                    }

                    OutlinedButton(
                        onClick = onEnterFullscreen,
                        modifier = Modifier.height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ElectricBlue.copy(alpha = 0.5f))
                    ) {
                        Icon(Icons.Default.Fullscreen, contentDescription = "Fullscreen", tint = ElectricBlue, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Notice banner
        if (state.screenNotice.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ElectricBlue.copy(alpha = 0.14f))
                    .border(1.dp, ElectricBlue.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(state.screenNotice, color = Color(0xFFDBEAFE), fontSize = 12.sp)
            }
        }

        // 2. Monitor & Quality / FPS Selector Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = CardSurface),
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                if (state.monitors.size > 1) {
                    Text("Display Monitor", color = SlateMuted, fontSize = 11.5.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.monitors.forEach { m ->
                            val sel = state.selectedMonitor == m.index
                            OutlinedButton(
                                onClick = { viewModel.selectMonitor(m.index) },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, if (sel) EmeraldUnlocked else CardBorder),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (sel) EmeraldUnlocked.copy(alpha = 0.16f) else Color.Transparent
                                )
                            ) {
                                Text(m.name, fontSize = 11.5.sp, color = if (sel) Color.White else SlateMuted)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }

                Text("Stream Quality & FPS", color = SlateMuted, fontSize = 11.5.sp)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ScreenQualityPreset.entries.forEach { preset ->
                        val sel = state.screenQuality == preset
                        OutlinedButton(
                            onClick = { viewModel.selectScreenQuality(preset) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (sel) ElectricBlue else CardBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (sel) ElectricBlue.copy(alpha = 0.18f) else Color.Transparent
                            )
                        ) {
                            Text(preset.label, fontSize = 11.sp, color = if (sel) Color.White else SlateMuted, maxLines = 1)
                        }
                    }
                }
            }
        }

        // 3. Remote Mouse & Keyboard Controls Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = CardSurface),
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("Remote Controls & Keyboard", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))

                // Mouse mode + Scroll buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { rightClickMode = !rightClickMode },
                        modifier = Modifier.weight(1.3f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (rightClickMode) AmberWarn else CardBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (rightClickMode) AmberWarn.copy(alpha = 0.18f) else Color.Transparent
                        )
                    ) {
                        Icon(Icons.Default.Mouse, contentDescription = null, tint = if (rightClickMode) AmberWarn else EmeraldUnlocked, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(if (rightClickMode) "Right-Click ON" else "Left-Click", fontSize = 11.5.sp, color = Color.White)
                    }
                    OutlinedButton(
                        onClick = { viewModel.sendRemoteScroll(4) },
                        modifier = Modifier.weight(0.85f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Scroll Up", tint = Color.White, modifier = Modifier.size(18.dp))
                        Text("Up", fontSize = 11.5.sp, color = Color.White)
                    }
                    OutlinedButton(
                        onClick = { viewModel.sendRemoteScroll(-4) },
                        modifier = Modifier.weight(0.85f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Scroll Down", tint = Color.White, modifier = Modifier.size(18.dp))
                        Text("Dn", fontSize = 11.5.sp, color = Color.White)
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Special Keys Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("ESCAPE" to "Esc", "TAB" to "Tab", "WIN" to "Win").forEach { (k, label) ->
                        Button(
                            onClick = { viewModel.sendRemoteKey(k) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(9.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = ObsidianBg)
                        ) {
                            Text(label, fontSize = 11.5.sp, color = Color.White)
                        }
                    }
                    Button(
                        onClick = { viewModel.sendRemoteKey("BACKSPACE") },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(9.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ObsidianBg)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "Backspace", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                    Button(
                        onClick = { viewModel.sendRemoteKey("ENTER") },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(9.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardReturn, contentDescription = "Enter", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Type text directly onto PC
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = textInput,
                        onValueChange = { textInput = it },
                        label = { Text("Type text onto PC...", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            if (textInput.isNotEmpty()) {
                                viewModel.sendRemoteText(textInput)
                                textInput = ""
                            }
                        },
                        enabled = textInput.isNotEmpty(),
                        modifier = Modifier.height(52.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldUnlocked)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Type", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun FullscreenScreenOverlay(
    activity: FragmentActivity,
    state: RemoteLockerUiState,
    viewModel: RemoteLockerViewModel,
    onExit: () -> Unit
) {
    var rightClickMode by remember { mutableStateOf(false) }
    var showKeyboardBar by remember { mutableStateOf(false) }
    var textInput by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        val prev = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            activity.requestedOrientation = prev
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        InteractiveScreenSurface(
            frameBytes = state.screenFrameBytes,
            frameSeq = state.screenFrameSeq,
            isLoading = state.isCapturingFrame,
            rightClickMode = rightClickMode,
            modifier = Modifier.fillMaxSize(),
            onTapNormalized = { nx, ny ->
                viewModel.sendRemoteClick(nx, ny, if (rightClickMode) "RIGHT_CLICK" else "CLICK")
            },
            onDoubleTapNormalized = { nx, ny ->
                viewModel.sendRemoteClick(nx, ny, "DOUBLE_CLICK")
            },
            onLongPressNormalized = { nx, ny ->
                viewModel.sendRemoteClick(nx, ny, "RIGHT_CLICK")
            }
        )

        // Floating compact top-right controls
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(12.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(ObsidianBg.copy(alpha = 0.80f))
                .border(1.dp, CardBorder, RoundedCornerShape(24.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (state.isLiveScreen) {
                Text(
                    text = String.format(Locale.US, "%.1f fps", state.screenFps),
                    color = EmeraldUnlocked,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(start = 8.dp, end = 4.dp)
                )
            }
            IconButton(
                onClick = { if (state.isLiveScreen) viewModel.stopLiveScreen() else viewModel.startLiveScreen() },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = if (state.isLiveScreen) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = "Live Toggle",
                    tint = if (state.isLiveScreen) CrimsonLocked else ElectricBlue
                )
            }
            IconButton(
                onClick = { rightClickMode = !rightClickMode },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Mouse,
                    contentDescription = "Right Click Mode",
                    tint = if (rightClickMode) AmberWarn else Color.White
                )
            }
            IconButton(
                onClick = { showKeyboardBar = !showKeyboardBar },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Keyboard,
                    contentDescription = "Keyboard",
                    tint = if (showKeyboardBar) ElectricBlue else Color.White
                )
            }
            IconButton(
                onClick = { viewModel.saveHdScreenshotToGallery() },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(Icons.Default.SaveAlt, contentDescription = "Save Screenshot", tint = EmeraldUnlocked)
            }
            IconButton(
                onClick = onExit,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(Icons.Default.FullscreenExit, contentDescription = "Exit Fullscreen", tint = Color.White)
            }
        }

        // Optional compact bottom keyboard bar
        if (showKeyboardBar) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(ObsidianBg.copy(alpha = 0.92f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it },
                    placeholder = { Text("Type text to PC...", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        if (textInput.isNotEmpty()) {
                            viewModel.sendRemoteText(textInput)
                            textInput = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldUnlocked)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", modifier = Modifier.size(18.dp))
                }
                Button(
                    onClick = { viewModel.sendRemoteKey("ENTER") },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardReturn, contentDescription = "Enter", modifier = Modifier.size(18.dp))
                }
                Button(
                    onClick = { viewModel.sendRemoteKey("BACKSPACE") },
                    colors = ButtonDefaults.buttonColors(containerColor = CardSurface)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "Backspace", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun InteractiveScreenSurface(
    frameBytes: ByteArray?,
    frameSeq: Long,
    isLoading: Boolean,
    rightClickMode: Boolean,
    modifier: Modifier,
    onTapNormalized: (Float, Float) -> Unit,
    onDoubleTapNormalized: (Float, Float) -> Unit,
    onLongPressNormalized: (Float, Float) -> Unit
) {
    val imageBitmap = remember(frameSeq, frameBytes) {
        frameBytes?.let { bytes ->
            try {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            } catch (_: Exception) {
                null
            }
        }
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    fun mapTapToNormalized(tap: Offset): Pair<Float, Float>? {
        val bmp = imageBitmap ?: return null
        if (boxSize.width <= 0 || boxSize.height <= 0 || bmp.width <= 0 || bmp.height <= 0) return null

        val bw = boxSize.width.toFloat()
        val bh = boxSize.height.toFloat()

        // Invert graphicsLayer zoom & pan around container center
        val cx = bw / 2f
        val cy = bh / 2f
        val unscaledX = (tap.x - cx - offset.x) / scale + cx
        val unscaledY = (tap.y - cy - offset.y) / scale + cy

        // Compute ContentScale.Fit image rectangle inside container
        val imgAspect = bmp.width.toFloat() / bmp.height.toFloat()
        val boxAspect = bw / bh
        val fittedW: Float
        val fittedH: Float
        if (imgAspect > boxAspect) {
            fittedW = bw
            fittedH = bw / imgAspect
        } else {
            fittedH = bh
            fittedW = bh * imgAspect
        }
        val left = (bw - fittedW) / 2f
        val top = (bh - fittedH) / 2f

        val nx = ((unscaledX - left) / fittedW).coerceIn(0f, 1f)
        val ny = ((unscaledY - top) / fittedH).coerceIn(0f, 1f)
        return nx to ny
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged { boxSize = it }
            .pointerInput(imageBitmap, scale, offset, boxSize, rightClickMode) {
                detectTapGestures(
                    onTap = { pos ->
                        mapTapToNormalized(pos)?.let { (nx, ny) -> onTapNormalized(nx, ny) }
                    },
                    onDoubleTap = { pos ->
                        mapTapToNormalized(pos)?.let { (nx, ny) -> onDoubleTapNormalized(nx, ny) }
                    },
                    onLongPress = { pos ->
                        mapTapToNormalized(pos)?.let { (nx, ny) -> onLongPressNormalized(nx, ny) }
                    }
                )
            }
            .pointerInput(boxSize) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(1f, 4f)
                    if (newScale <= 1.01f) {
                        scale = 1f
                        offset = Offset.Zero
                    } else {
                        val maxPanX = (boxSize.width * (newScale - 1f)) / 2f
                        val maxPanY = (boxSize.height * (newScale - 1f)) / 2f
                        scale = newScale
                        offset = Offset(
                            x = (offset.x + pan.x).coerceIn(-maxPanX, maxPanX),
                            y = (offset.y + pan.y).coerceIn(-maxPanY, maxPanY)
                        )
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = "PC Screen",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y
                    )
            )
        } else if (!isLoading) {
            Text(
                text = "Tap Start Live or Snap HD to view PC screen",
                color = SlateMuted,
                fontSize = 12.5.sp
            )
        }

        if (isLoading && imageBitmap == null) {
            CircularProgressIndicator(color = ElectricBlue, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
        }

        if (scale > 1.05f) {
            IconButton(
                onClick = {
                    scale = 1f
                    offset = Offset.Zero
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(ObsidianBg.copy(alpha = 0.75f))
            ) {
                Icon(Icons.Default.ZoomOutMap, contentDescription = "Reset Zoom", tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
    }
}
