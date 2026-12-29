package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.FrameTelemetry
import com.example.model.HardwareProfile
import com.example.model.ValidationResult
import com.example.model.ValidationScenario
import com.example.model.VdiaCatalog
import com.example.model.VdiaParams
import com.example.model.VdiaPreset
import com.example.model.VdiaTechId
import com.example.model.VdiaTechSpec
import com.example.ui.theme.GraphiteElevated
import com.example.ui.theme.HairlineSlate
import com.example.ui.theme.HairlineSubtle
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

private enum class LabTab(val label: String) {
    TUNE("8-Tech Rack"),
    SPECS("R&D Specs"),
    VALIDATE("Validation")
}

@Composable
fun PipelineLabScreen(
    params: VdiaParams,
    telemetry: FrameTelemetry,
    hardwareProfile: HardwareProfile,
    validationResults: Map<String, ValidationResult>,
    onBack: () -> Unit,
    onContrastChanged: (Float) -> Unit,
    onTechStrengthChanged: (VdiaTechId, Float) -> Unit,
    onTechEnabledChanged: (VdiaTechId, Boolean) -> Unit,
    onApplyPreset: (VdiaPreset) -> Unit,
    onLogScenario: (ValidationScenario) -> Unit,
    onClearValidationLog: () -> Unit
) {
    BackHandler { onBack() }
    var activeTab by remember { mutableStateOf(LabTab.TUNE) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianVoid)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("lab_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to Capture",
                            tint = InkPrimary
                        )
                    }
                    Column {
                        Text(
                            text = "VDIA v1 Pipeline Lab",
                            style = MaterialTheme.typography.headlineSmall,
                            color = InkPrimary
                        )
                        Text(
                            text = "${params.enabledCount()}/8 stages live • ${hardwareProfile.captureWidth}×${hardwareProfile.captureHeight} • ${telemetry.thermalStatus}",
                            style = MaterialTheme.typography.labelSmall,
                            color = PhosphorAmber
                        )
                    }
                }
                if (activeTab == LabTab.VALIDATE && validationResults.isNotEmpty()) {
                    IconButton(onClick = onClearValidationLog, modifier = Modifier.testTag("clear_validation_button")) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Reset validation log", tint = InkSecondary)
                    }
                }
            }

            // Segmented Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .background(ObsidianSurface, RoundedCornerShape(12.dp))
                    .border(1.dp, HairlineSubtle, RoundedCornerShape(12.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LabTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) GraphiteElevated else Color.Transparent)
                            .border(
                                1.dp,
                                if (selected) PhosphorAmber.copy(alpha = 0.55f) else Color.Transparent,
                                RoundedCornerShape(9.dp)
                            )
                            .clickable { activeTab = tab }
                            .testTag("lab_tab_${tab.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) PhosphorAmber else InkSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            when (activeTab) {
                LabTab.TUNE -> TuneRackContent(
                    params = params,
                    telemetry = telemetry,
                    onContrastChanged = onContrastChanged,
                    onTechStrengthChanged = onTechStrengthChanged,
                    onTechEnabledChanged = onTechEnabledChanged,
                    onApplyPreset = onApplyPreset
                )
                LabTab.SPECS -> SpecsContent(hardwareProfile = hardwareProfile)
                LabTab.VALIDATE -> ValidationContent(
                    telemetry = telemetry,
                    params = params,
                    validationResults = validationResults,
                    onLogScenario = onLogScenario
                )
            }
        }
    }
}

@Composable
private fun TuneRackContent(
    params: VdiaParams,
    telemetry: FrameTelemetry,
    onContrastChanged: (Float) -> Unit,
    onTechStrengthChanged: (VdiaTechId, Float) -> Unit,
    onTechEnabledChanged: (VdiaTechId, Boolean) -> Unit,
    onApplyPreset: (VdiaPreset) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Live Zero-Flatness Master Proof Card
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurface, RoundedCornerShape(16.dp))
                    .border(1.dp, PhosphorAmber.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("ZERO-FLATNESS MASTER", style = MaterialTheme.typography.labelLarge, color = PhosphorAmber)
                    Text(
                        String.format(Locale.US, "DIM %.1f", telemetry.dimensionalityIndex),
                        style = MaterialTheme.typography.labelLarge,
                        color = SignalEmerald
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Lower global contrast toward 0.00 while PDR-0 preserves 3D object curvature, skin volume, and shade distinction.",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Global Macro Contrast", style = MaterialTheme.typography.titleSmall, color = InkPrimary)
                    Text(
                        String.format(Locale.US, "%.2f", params.globalContrast),
                        style = MaterialTheme.typography.labelLarge,
                        color = PhosphorAmber
                    )
                }
                Slider(
                    value = params.globalContrast,
                    onValueChange = onContrastChanged,
                    colors = SliderDefaults.colors(
                        thumbColor = PhosphorAmber,
                        activeTrackColor = PhosphorAmber,
                        inactiveTrackColor = HairlineSlate
                    ),
                    modifier = Modifier.testTag("master_contrast_slider")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    StatMini("RAW VAR", String.format(Locale.US, "%.2f", telemetry.rawLumaVariance * 100f), InkSecondary)
                    StatMini("OUT VAR", String.format(Locale.US, "%.2f", telemetry.globalLumaVariance * 100f), SpectralCyan)
                    StatMini("MICRO VOL", String.format(Locale.US, "%.3f", telemetry.microVolumeEnergy), SignalEmerald)
                    StatMini("FRAME", String.format(Locale.US, "%.1fms", telemetry.avgFrameMs), PhosphorAmber)
                }
                Spacer(modifier = Modifier.height(12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(VdiaCatalog.presets) { preset ->
                        val active = params.activePresetId == preset.id
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) PhosphorAmber else GraphiteElevated)
                                .clickable { onApplyPreset(preset) }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                preset.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) ObsidianVoid else InkPrimary
                            )
                        }
                    }
                }
            }
        }

        // Individual 8-Stage Hardware Rack Cards
        items(VdiaCatalog.techSpecs, key = { it.id.name }) { spec ->
            val enabled = params.isEnabled(spec.id)
            val strength = params.strengthOf(spec.id)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurface, RoundedCornerShape(14.dp))
                    .border(
                        1.dp,
                        if (enabled) HairlineSlate else HairlineSubtle,
                        RoundedCornerShape(14.dp)
                    )
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (enabled) PhosphorAmber.copy(alpha = 0.16f) else GraphiteElevated)
                                .border(
                                    1.dp,
                                    if (enabled) PhosphorAmber.copy(alpha = 0.6f) else HairlineSubtle,
                                    RoundedCornerShape(8.dp)
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "0${spec.id.stageNumber} ${spec.id.code}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (enabled) PhosphorAmber else InkMuted
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = spec.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (enabled) InkPrimary else InkMuted
                            )
                            Text(
                                text = "${spec.passResolution} • target ${spec.targetCostMs}",
                                style = MaterialTheme.typography.labelSmall,
                                color = InkMuted
                            )
                        }
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = { onTechEnabledChanged(spec.id, it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianVoid,
                            checkedTrackColor = PhosphorAmber,
                            uncheckedThumbColor = InkSecondary,
                            uncheckedTrackColor = GraphiteElevated
                        ),
                        modifier = Modifier.testTag("switch_${spec.id.code.lowercase()}")
                    )
                }
                if (spec.id != VdiaTechId.STDC && enabled) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(spec.subtitle, style = MaterialTheme.typography.bodySmall, color = InkSecondary, modifier = Modifier.weight(1f))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            String.format(Locale.US, "%.2f", strength),
                            style = MaterialTheme.typography.labelMedium,
                            color = SpectralCyan
                        )
                    }
                    Slider(
                        value = strength,
                        onValueChange = { onTechStrengthChanged(spec.id, it) },
                        colors = SliderDefaults.colors(
                            thumbColor = SpectralCyan,
                            activeTrackColor = SpectralCyan,
                            inactiveTrackColor = HairlineSlate
                        )
                    )
                } else {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(spec.subtitle, style = MaterialTheme.typography.bodySmall, color = InkMuted)
                }
            }
        }
        item { Spacer(modifier = Modifier.height(20.dp)) }
    }
}

@Composable
private fun SpecsContent(hardwareProfile: HardwareProfile) {
    var expandedId by remember { mutableStateOf<VdiaTechId?>(VdiaTechId.PDR0) }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Real Hardware Capability Probe Card
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurface, RoundedCornerShape(16.dp))
                    .border(1.dp, SpectralCyan.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Memory, null, tint = SpectralCyan, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("LIVE HARDWARE PROBE", style = MaterialTheme.typography.labelLarge, color = SpectralCyan)
                }
                Spacer(modifier = Modifier.height(10.dp))
                HardwareRow("GPU Renderer", hardwareProfile.glRenderer)
                HardwareRow("OpenGL ES", hardwareProfile.glVersion)
                HardwareRow("Camera2 Level", hardwareProfile.hardwareLevel)
                HardwareRow(
                    "Active Sensor",
                    if (hardwareProfile.sensorWidthMm > 0f) {
                        String.format(Locale.US, "%.2f × %.2f mm (%s)", hardwareProfile.sensorWidthMm, hardwareProfile.sensorHeightMm, hardwareProfile.activeLensLabel)
                    } else "Pending sensor open"
                )
                HardwareRow("Half-Float FBO", if (hardwareProfile.supportsHalfFloatFbo) "Supported (RGBA8-packed)" else "RGBA8 Packed Safe")
                HardwareRow("Video Codecs", if (hardwareProfile.supportsHevcEncoder) "H.264 AVC + H.265 HEVC" else "H.264 AVC High")
                HardwareRow(
                    "Stabilization",
                    "OIS ${if (hardwareProfile.supportsOis) "YES" else "NO"} • EIS ${if (hardwareProfile.supportsEis) "YES" else "NO"} • AE Lock ${if (hardwareProfile.supportsAeLock) "YES" else "NO"}"
                )
                HardwareRow("Thermal State", hardwareProfile.thermalStatus)
            }
        }

        items(VdiaCatalog.techSpecs, key = { "spec_${it.id.name}" }) { spec ->
            TechDossierCard(
                spec = spec,
                expanded = expandedId == spec.id,
                onToggle = { expandedId = if (expandedId == spec.id) null else spec.id }
            )
        }
        item { Spacer(modifier = Modifier.height(20.dp)) }
    }
}

@Composable
private fun TechDossierCard(spec: VdiaTechSpec, expanded: Boolean, onToggle: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ObsidianSurface, RoundedCornerShape(14.dp))
            .border(1.dp, if (expanded) PhosphorAmber.copy(alpha = 0.55f) else HairlineSubtle, RoundedCornerShape(14.dp))
            .clickable { onToggle() }
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "STAGE ${spec.id.stageNumber} • ${spec.id.code}",
                    style = MaterialTheme.typography.labelSmall,
                    color = PhosphorAmber
                )
                Text(spec.title, style = MaterialTheme.typography.titleSmall, color = InkPrimary)
            }
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = InkSecondary
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DossierField("MECHANISM", spec.mechanism, InkPrimary)
                DossierField("PRIOR ART VS CONTRIBUTION", spec.priorArtVsContribution, SpectralCyan)
                DossierField("REAL-TIME ARCHITECTURE", spec.realTimeArchitecture, SignalEmerald)
                DossierField("LIMITATIONS & TARGETS", spec.limitationsAndTargets, PhosphorAmber)
            }
        }
    }
}

@Composable
private fun DossierField(label: String, body: String, accent: Color) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(GraphiteElevated, RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = accent)
        Spacer(modifier = Modifier.height(3.dp))
        Text(body, style = MaterialTheme.typography.bodySmall, color = InkSecondary)
    }
}

@Composable
private fun ValidationContent(
    telemetry: FrameTelemetry,
    params: VdiaParams,
    validationResults: Map<String, ValidationResult>,
    onLogScenario: (ValidationScenario) -> Unit
) {
    val loggedCount = validationResults.size
    val passedCount = validationResults.values.count { it.passedTarget }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurface, RoundedCornerShape(16.dp))
                    .border(1.dp, HairlineSlate, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Speed, null, tint = SignalEmerald, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("BENCHMARK MATRIX", style = MaterialTheme.typography.labelLarge, color = SignalEmerald)
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        "$loggedCount / ${ValidationScenario.entries.size} logged • $passedCount passed real-time target",
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        String.format(Locale.US, "%.0f FPS", telemetry.fps),
                        style = MaterialTheme.typography.labelLarge,
                        color = InkPrimary
                    )
                    Text(
                        String.format(Locale.US, "C %.2f • DIM %.1f", params.globalContrast, telemetry.dimensionalityIndex),
                        style = MaterialTheme.typography.labelSmall,
                        color = PhosphorAmber
                    )
                }
            }
        }

        items(ValidationScenario.entries, key = { it.id }) { scenario ->
            val result = validationResults[scenario.id]
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurface, RoundedCornerShape(14.dp))
                    .border(
                        1.dp,
                        when {
                            result == null -> HairlineSubtle
                            result.passedTarget -> SignalEmerald.copy(alpha = 0.55f)
                            else -> TallyVermilion.copy(alpha = 0.55f)
                        },
                        RoundedCornerShape(14.dp)
                    )
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (result != null) {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = if (result.passedTarget) SignalEmerald else TallyVermilion,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(scenario.label, style = MaterialTheme.typography.titleSmall, color = InkPrimary)
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(scenario.prompt, style = MaterialTheme.typography.bodySmall, color = InkSecondary)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { onLogScenario(scenario) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = GraphiteElevated,
                            contentColor = PhosphorAmber
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.height(48.dp).testTag("log_${scenario.id}")
                    ) {
                        Text(if (result == null) "Log" else "Update", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (result != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(GraphiteElevated, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        StatMini("FPS", String.format(Locale.US, "%.1f", result.fps), InkPrimary)
                        StatMini("MS", String.format(Locale.US, "%.1f", result.avgFrameMs), SpectralCyan)
                        StatMini("DROP", result.droppedFrames.toString(), if (result.droppedFrames == 0L) SignalEmerald else TallyVermilion)
                        StatMini("C / DIM", String.format(Locale.US, "%.2f/%.1f", result.contrastSetting, result.dimensionalityIndex), PhosphorAmber)
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(20.dp)) }
    }
}

@Composable
private fun HardwareRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = InkMuted)
        Text(value, style = MaterialTheme.typography.labelSmall, color = InkPrimary)
    }
}

@Composable
private fun StatMini(label: String, value: String, accent: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = InkMuted)
        Text(value, style = MaterialTheme.typography.labelMedium, color = accent)
    }
}
