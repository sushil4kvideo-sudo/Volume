package com.example.ui.screens

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Equalizer
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.model.FrameTelemetry
import com.example.model.HardwareProfile
import com.example.model.VdiaCatalog
import com.example.model.VdiaParams
import com.example.model.VdiaPreset
import com.example.model.VdiaTechId
import com.example.model.ViewMode
import com.example.pipeline.VdiaMath
import com.example.pipeline.VolumaCameraEngine
import com.example.ui.components.CinemaFrameReticle
import com.example.ui.components.TelemetryChip
import com.example.ui.components.TelemetryScope
import com.example.ui.theme.GraphiteElevated
import com.example.ui.theme.HairlineSlate
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.PhosphorAmber
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.SpectralCyan
import com.example.ui.theme.TallyVermilion
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full-bleed live Camera2 viewfinder rendered through the unified VDIA 8-stage GLSL pipeline.
 * Supports real-time split-screen wipe (RAW <-> VDIA), live quick tuning rack (so users watch
 * contrast drop to 0.00 with zero flatness live!), AE/AWB lock, and hardware MP4 recording.
 */
@Composable
fun CaptureScreen(
    hasCameraPermission: Boolean,
    onRequestPermissions: () -> Unit,
    cameraState: VolumaCameraEngine.CameraEngineState,
    hardwareProfile: HardwareProfile,
    params: VdiaParams,
    telemetry: FrameTelemetry,
    isAeAwbLocked: Boolean,
    showScope: Boolean,
    showQuickRack: Boolean,
    takesCount: Int,
    lastSavedNotice: String?,
    onSurfaceReady: (Surface, Int, Int) -> Unit,
    onSurfaceSizeChanged: (Int, Int) -> Unit,
    onRetryCamera: () -> Unit,
    onToggleRecording: () -> Unit,
    onToggleAeAwbLock: () -> Unit,
    onToggleScope: () -> Unit,
    onToggleQuickRack: (Boolean) -> Unit,
    onSwitchLens: (String) -> Unit,
    onSelectViewMode: (ViewMode) -> Unit,
    onSplitPositionChanged: (Float) -> Unit,
    onContrastChanged: (Float) -> Unit,
    onTechStrengthChanged: (VdiaTechId, Float) -> Unit,
    onApplyPreset: (VdiaPreset) -> Unit,
    onOpenPipelineLab: () -> Unit,
    onOpenTakes: () -> Unit,
    onDismissNotice: () -> Unit
) {
    var viewportWidthPx by remember { mutableStateOf(1) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianVoid)
            .onSizeChanged { viewportWidthPx = it.width.coerceAtLeast(1) }
    ) {
        // 1) Live hardware TextureView driven by the VDIA OpenGL ES pipeline
        if (hasCameraPermission) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    TextureView(ctx).apply {
                        isOpaque = true
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                onSurfaceReady(Surface(st), w, h)
                            }

                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                onSurfaceSizeChanged(w, h)
                            }

                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                        }
                    }
                }
            )
        }

        // Subtle atmospheric gradient scrims so HUD stays razor-legible over bright daylight
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(ObsidianVoid.copy(alpha = 0.80f), Color.Transparent)
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, ObsidianVoid.copy(alpha = 0.88f))
                    )
                )
        )

        // Subtle cinema reticle when streaming
        if (hasCameraPermission && cameraState == VolumaCameraEngine.CameraEngineState.Streaming) {
            CinemaFrameReticle(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing))
        }

        // Interactive Split-Screen Wipe Handle (Raw Sensor left <-> VDIA right)
        if (hasCameraPermission && params.viewMode == ViewMode.SPLIT) {
            val handleDesc = stringResource(R.string.split_handle_desc)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(viewportWidthPx) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            val norm = (change.position.x / viewportWidthPx.toFloat()).coerceIn(0.08f, 0.92f)
                            onSplitPositionChanged(norm)
                        }
                    }
            ) {
                val xPx = (params.splitPosition * viewportWidthPx).roundToInt()
                Box(
                    modifier = Modifier
                        .offset { IntOffset(xPx - 24, 0) }
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(ObsidianVoid.copy(alpha = 0.82f))
                            .border(1.5.dp, PhosphorAmber, CircleShape)
                            .semantics { contentDescription = handleDesc },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Compare,
                            contentDescription = null,
                            tint = PhosphorAmber,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(top = 104.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TelemetryChip(text = "RAW SENSOR", accent = InkSecondary)
                    TelemetryChip(text = "VDIA ${params.enabledCount()}/8", accent = PhosphorAmber)
                }
            }
        }

        // 2) Permission / Unavailable Center States
        if (!hasCameraPermission) {
            CameraPermissionOverlay(onRequestPermissions = onRequestPermissions)
        } else if (cameraState is VolumaCameraEngine.CameraEngineState.Unavailable ||
            cameraState is VolumaCameraEngine.CameraEngineState.Error
        ) {
            val detail = (cameraState as? VolumaCameraEngine.CameraEngineState.Error)?.message
            CameraUnavailableOverlay(detail = detail, onRetry = onRetryCamera)
        }

        // 3) TOP HUD: Timecode, Telemetry Strip, View Mode Selector
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Timecode / Brand Badge
                Row(
                    modifier = Modifier
                        .background(
                            if (telemetry.isRecording) TallyVermilion.copy(alpha = 0.22f)
                            else ObsidianVoid.copy(alpha = 0.72f),
                            RoundedCornerShape(10.dp)
                        )
                        .border(
                            1.dp,
                            if (telemetry.isRecording) TallyVermilion else HairlineSlate.copy(alpha = 0.8f),
                            RoundedCornerShape(10.dp)
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (telemetry.isRecording) TallyVermilion else SignalEmerald)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (telemetry.isRecording) {
                            VdiaMath.formatTimecode(telemetry.recordingDurationMs)
                        } else {
                            "VDIA ${params.enabledCount()}/8"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (telemetry.isRecording) TallyVermilion else InkPrimary
                    )
                }

                // Live Telemetry Chips
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TelemetryChip(
                        text = String.format(Locale.US, "%.0f FPS", telemetry.fps.coerceAtLeast(0f)),
                        accent = if (telemetry.fps >= 24f || !hasCameraPermission) SignalEmerald else PhosphorAmber
                    )
                    TelemetryChip(
                        text = String.format(Locale.US, "%.1f ms", telemetry.avgFrameMs),
                        accent = SpectralCyan
                    )
                    TelemetryChip(
                        text = "ISO ${if (telemetry.iso > 0) telemetry.iso else "AUTO"}",
                        accent = InkPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // View Mode inspection pills (VDIA / SPLIT / DEPTH / RELIEF / RAW)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ViewMode.entries) { mode ->
                    val selected = params.viewMode == mode
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (selected) PhosphorAmber else ObsidianVoid.copy(alpha = 0.65f)
                            )
                            .border(
                                1.dp,
                                if (selected) PhosphorAmber else HairlineSlate.copy(alpha = 0.7f),
                                RoundedCornerShape(8.dp)
                            )
                            .clickable { onSelectViewMode(mode) }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("view_mode_${mode.code.lowercase()}")
                    ) {
                        Text(
                            text = mode.code,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) ObsidianVoid else InkSecondary
                        )
                    }
                }
            }
        }

        // Saved take toast pill
        AnimatedVisibility(
            visible = lastSavedNotice != null,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = 92.dp)
        ) {
            lastSavedNotice?.let { msg ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(GraphiteElevated.copy(alpha = 0.94f))
                        .border(1.dp, SignalEmerald.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
                        .clickable { onDismissNotice() }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(msg, style = MaterialTheme.typography.labelMedium, color = SignalEmerald)
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = InkSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // Live Luminance Histogram + PDR-0 Dimensionality Scope (top-left below modes)
        AnimatedVisibility(
            visible = showScope && hasCameraPermission && !showQuickRack,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 14.dp, bottom = 100.dp)
        ) {
            TelemetryScope(telemetry = telemetry, globalContrast = params.globalContrast)
        }

        // Right-side Quick Optical Rail (AE Lock, Scope toggle, Lens Switcher)
        if (hasCameraPermission && !showQuickRack) {
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 12.dp, bottom = 60.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                OpticalRailButton(
                    icon = if (isAeAwbLocked) Icons.Rounded.Lock else Icons.Outlined.LockOpen,
                    contentDesc = if (isAeAwbLocked) stringResource(R.string.ae_locked) else stringResource(R.string.ae_lock),
                    active = isAeAwbLocked,
                    activeColor = PhosphorAmber,
                    testTag = "ae_lock_button",
                    onClick = onToggleAeAwbLock
                )
                OpticalRailButton(
                    icon = Icons.Outlined.Equalizer,
                    contentDesc = stringResource(R.string.histogram_toggle),
                    active = showScope,
                    activeColor = SpectralCyan,
                    testTag = "scope_toggle_button",
                    onClick = onToggleScope
                )
                // Detected Camera2 lenses
                hardwareProfile.availableLenses.take(4).forEach { lens ->
                    val isActive = hardwareProfile.activeCameraId == lens.cameraId
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(
                                if (isActive) PhosphorAmber.copy(alpha = 0.24f)
                                else ObsidianVoid.copy(alpha = 0.72f)
                            )
                            .border(
                                1.dp,
                                if (isActive) PhosphorAmber else HairlineSlate,
                                CircleShape
                            )
                            .clickable { onSwitchLens(lens.cameraId) }
                            .testTag("lens_${lens.label}"),
                        contentAlignment = Alignment.Center
                    ) {
                        if (lens.isFront) {
                            Icon(
                                imageVector = Icons.Rounded.Cameraswitch,
                                contentDescription = stringResource(R.string.lens_switch),
                                tint = if (isActive) PhosphorAmber else InkPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Text(
                                text = lens.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isActive) PhosphorAmber else InkPrimary
                            )
                        }
                    }
                }
            }
        }

        // 4) Live Quick Tuning Sheet (semi-transparent over bottom so user sees live video react!)
        AnimatedVisibility(
            visible = showQuickRack,
            enter = slideInVertically(spring(dampingRatio = 0.85f)) { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            QuickLiveTuningSheet(
                params = params,
                telemetry = telemetry,
                onContrastChanged = onContrastChanged,
                onTechStrengthChanged = onTechStrengthChanged,
                onApplyPreset = onApplyPreset,
                onOpenFullLab = onOpenPipelineLab,
                onClose = { onToggleQuickRack(false) }
            )
        }

        // 5) Bottom Cinema Capture Deck
        if (!showQuickRack) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 16.dp, top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Quick Presets Row
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(VdiaCatalog.presets) { preset ->
                        val active = params.activePresetId == preset.id
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (active) PhosphorAmber.copy(alpha = 0.22f)
                                    else ObsidianVoid.copy(alpha = 0.68f)
                                )
                                .border(
                                    1.dp,
                                    if (active) PhosphorAmber else HairlineSlate.copy(alpha = 0.7f),
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { onApplyPreset(preset) }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                                .testTag("preset_${preset.id}")
                        ) {
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) PhosphorAmber else InkSecondary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Main Transport Deck: Takes | Record | Live Tune
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Takes Library Button
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(ObsidianVoid.copy(alpha = 0.76f))
                                .border(1.dp, HairlineSlate, RoundedCornerShape(16.dp))
                                .clickable { onOpenTakes() }
                                .testTag("open_takes_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.VideoLibrary,
                                contentDescription = stringResource(R.string.takes_open),
                                tint = InkPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                            if (takesCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .background(PhosphorAmber, CircleShape)
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = takesCount.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ObsidianVoid
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("TAKES", style = MaterialTheme.typography.labelSmall, color = InkSecondary)
                    }

                    // Signature Cinema Record Button
                    val innerCorner by animateDpAsState(
                        targetValue = if (telemetry.isRecording) 10.dp else 32.dp,
                        animationSpec = spring(dampingRatio = 0.7f),
                        label = "rec_corner"
                    )
                    val innerScale by animateFloatAsState(
                        targetValue = if (telemetry.isRecording) 0.56f else 0.84f,
                        animationSpec = spring(dampingRatio = 0.68f),
                        label = "rec_scale"
                    )
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .clip(CircleShape)
                            .border(3.dp, if (telemetry.isRecording) TallyVermilion else InkPrimary, CircleShape)
                            .clickable(enabled = hasCameraPermission) { onToggleRecording() }
                            .testTag("record_button")
                            .semantics {
                                contentDescription = if (telemetry.isRecording) {
                                    "Stop video recording"
                                } else {
                                    "Start video recording"
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(66.dp)
                                .scale(innerScale)
                                .clip(RoundedCornerShape(innerCorner))
                                .background(if (hasCameraPermission) TallyVermilion else InkMuted)
                        )
                    }

                    // Quick Live Pipeline Rack Button
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(PhosphorAmber.copy(alpha = 0.16f))
                                .border(1.dp, PhosphorAmber.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                                .clickable { onToggleQuickRack(true) }
                                .testTag("open_rack_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = stringResource(R.string.engine_rack_open),
                                tint = PhosphorAmber,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("VDIA", style = MaterialTheme.typography.labelSmall, color = PhosphorAmber)
                    }
                }
            }
        }
    }
}

@Composable
private fun OpticalRailButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDesc: String,
    active: Boolean,
    activeColor: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (active) activeColor.copy(alpha = 0.22f) else ObsidianVoid.copy(alpha = 0.72f))
            .border(1.dp, if (active) activeColor else HairlineSlate, CircleShape)
            .clickable { onClick() }
            .testTag(testTag)
            .semantics { contentDescription = contentDesc },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) activeColor else InkPrimary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun QuickLiveTuningSheet(
    params: VdiaParams,
    telemetry: FrameTelemetry,
    onContrastChanged: (Float) -> Unit,
    onTechStrengthChanged: (VdiaTechId, Float) -> Unit,
    onApplyPreset: (VdiaPreset) -> Unit,
    onOpenFullLab: () -> Unit,
    onClose: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars),
        color = ObsidianSurface.copy(alpha = 0.90f),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    HairlineSlate.copy(alpha = 0.7f),
                    RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                )
                .padding(horizontal = 18.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "LIVE VDIA CONTROL",
                        style = MaterialTheme.typography.labelLarge,
                        color = PhosphorAmber
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "DIM %.1f  •  VAR %.2f  •  %.0f FPS",
                            telemetry.dimensionalityIndex,
                            telemetry.globalLumaVariance * 100f,
                            telemetry.fps
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = SignalEmerald
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(GraphiteElevated)
                            .border(1.dp, PhosphorAmber.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                            .clickable { onOpenFullLab() }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .testTag("open_full_lab_button")
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Science, null, tint = PhosphorAmber, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("8-TECH LAB", style = MaterialTheme.typography.labelSmall, color = PhosphorAmber)
                        }
                    }
                    IconButton(onClick = onClose, modifier = Modifier.testTag("close_quick_rack")) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = InkPrimary)
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            CompactSlider(
                label = "GLOBAL CONTRAST (MIN = ZERO FLATNESS TEST)",
                value = params.globalContrast,
                accent = PhosphorAmber,
                onChange = onContrastChanged
            )
            CompactSlider(
                label = "PDR-0 PERCEPTUAL DIMENSION",
                value = params.pdrDimension,
                accent = SignalEmerald,
                onChange = { onTechStrengthChanged(VdiaTechId.PDR0, it) }
            )
            CompactSlider(
                label = "ISOT WARM-HUE & SKIN SEPARATION",
                value = params.isotChromaSep,
                accent = SpectralCyan,
                onChange = { onTechStrengthChanged(VdiaTechId.ISOT, it) }
            )
            CompactSlider(
                label = "MSCR HALO-FREE MICRO-RELIEF",
                value = params.mscrRelief,
                accent = InkPrimary,
                onChange = { onTechStrengthChanged(VdiaTechId.MSCR, it) }
            )

            Spacer(modifier = Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(VdiaCatalog.presets) { preset ->
                    val active = params.activePresetId == preset.id
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) PhosphorAmber else GraphiteElevated)
                            .clickable { onApplyPreset(preset) }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = preset.shortCode,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) ObsidianVoid else InkSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactSlider(
    label: String,
    value: Float,
    accent: Color,
    onChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = InkSecondary)
            Text(
                String.format(Locale.US, "%.2f", value),
                style = MaterialTheme.typography.labelSmall,
                color = accent
            )
        }
        Slider(
            value = value,
            onValueChange = onChange,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = HairlineSlate
            ),
            modifier = Modifier.height(34.dp)
        )
    }
}

@Composable
private fun CameraPermissionOverlay(onRequestPermissions: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .background(ObsidianSurface.copy(alpha = 0.92f), RoundedCornerShape(24.dp))
                .border(1.dp, HairlineSlate, RoundedCornerShape(24.dp))
                .padding(26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(PhosphorAmber.copy(alpha = 0.14f))
                    .border(1.dp, PhosphorAmber.copy(alpha = 0.6f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Videocam,
                    contentDescription = null,
                    tint = PhosphorAmber,
                    modifier = Modifier.size(30.dp)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.perm_camera_title),
                style = MaterialTheme.typography.headlineSmall,
                color = InkPrimary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.perm_camera_body),
                style = MaterialTheme.typography.bodyMedium,
                color = InkSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.perm_camera_audio_hint),
                style = MaterialTheme.typography.bodySmall,
                color = InkMuted,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = onRequestPermissions,
                colors = ButtonDefaults.buttonColors(
                    containerColor = PhosphorAmber,
                    contentColor = ObsidianVoid
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("grant_camera_button")
            ) {
                Text(
                    text = stringResource(R.string.perm_camera_grant),
                    style = MaterialTheme.typography.titleSmall
                )
            }
        }
    }
}

@Composable
private fun CameraUnavailableOverlay(detail: String?, onRetry: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .background(ObsidianSurface.copy(alpha = 0.92f), RoundedCornerShape(24.dp))
                .border(1.dp, HairlineSlate, RoundedCornerShape(24.dp))
                .padding(26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.camera_unavailable_title),
                style = MaterialTheme.typography.headlineSmall,
                color = InkPrimary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = detail ?: stringResource(R.string.camera_unavailable_body),
                style = MaterialTheme.typography.bodyMedium,
                color = InkSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(18.dp))
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(
                    containerColor = PhosphorAmber,
                    contentColor = ObsidianVoid
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.height(48.dp).testTag("retry_camera_button")
            ) {
                Text(stringResource(R.string.camera_retry))
            }
        }
    }
}
