package com.example.model

import android.net.Uri
import androidx.compose.runtime.Immutable

/** Live GPU viewfinder inspection mode — identical pipeline runs during preview and recording. */
enum class ViewMode(val code: String, val label: String) {
    VDIA("VDIA", "Full Pipeline"),
    SPLIT("SPLIT", "Raw / VDIA Wipe"),
    RAW("RAW", "Raw Sensor"),
    DEPTH("DEPTH", "SLGF+TDFC Field"),
    RELIEF("RELIEF", "MSCR Micro-Relief")
}

/** Identifiers for the 8 original Voluma Dimensional Imaging Architecture (VDIA) stages. */
enum class VdiaTechId(val code: String, val stageNumber: Int) {
    STDC("STDC", 1),
    SLGF("SLGF", 2),
    TDFC("TDFC", 3),
    PDR0("PDR-0", 4),
    ISOT("ISOT", 5),
    MSCR("MSCR", 6),
    ALEC("ALEC", 7),
    RMDT("RMDT", 8)
}

@Immutable
data class VdiaTechSpec(
    val id: VdiaTechId,
    val title: String,
    val subtitle: String,
    val mechanism: String,
    val priorArtVsContribution: String,
    val realTimeArchitecture: String,
    val limitationsAndTargets: String,
    val passResolution: String,
    val targetCostMs: String
)

/** Real-time uniform state shared between Compose UI and the GLSL ES 3.0 render thread. */
@Immutable
data class VdiaParams(
    val globalContrast: Float = 0.08f,      // 0.00 = ultra-low global contrast, 1.00 = full macro slope
    val pdrDimension: Float = 0.84f,        // PDR-0 volumetric form energy at low contrast
    val slgfDepthWeight: Float = 0.78f,     // SLGF structural depth proxy weighting
    val tdfcStability: Float = 0.76f,       // TDFC temporal gyro-modulated smoothing
    val isotChromaSep: Float = 0.72f,       // ISOT Oklab warm-hue & skin differential separation
    val mscrRelief: Float = 0.54f,          // MSCR halo-free material-selective micro-relief
    val alecEquilibrium: Float = 0.65f,     // ALEC ambient light flicker equilibrium
    val rmdtDither: Float = 0.60f,          // RMDT blue-noise TPDF banding protection

    val stdcEnabled: Boolean = true,
    val slgfEnabled: Boolean = true,
    val tdfcEnabled: Boolean = true,
    val pdr0Enabled: Boolean = true,
    val isotEnabled: Boolean = true,
    val mscrEnabled: Boolean = true,
    val alecEnabled: Boolean = true,
    val rmdtEnabled: Boolean = true,

    val viewMode: ViewMode = ViewMode.VDIA,
    val splitPosition: Float = 0.50f,       // 0..1 vertical wipe position for SPLIT mode
    val activePresetId: String = "pdr_zero_08"
) {
    fun enabledCount(): Int {
        var count = 0
        if (stdcEnabled) count++
        if (slgfEnabled) count++
        if (tdfcEnabled) count++
        if (pdr0Enabled) count++
        if (isotEnabled) count++
        if (mscrEnabled) count++
        if (alecEnabled) count++
        if (rmdtEnabled) count++
        return count
    }

    fun isEnabled(id: VdiaTechId): Boolean = when (id) {
        VdiaTechId.STDC -> stdcEnabled
        VdiaTechId.SLGF -> slgfEnabled
        VdiaTechId.TDFC -> tdfcEnabled
        VdiaTechId.PDR0 -> pdr0Enabled
        VdiaTechId.ISOT -> isotEnabled
        VdiaTechId.MSCR -> mscrEnabled
        VdiaTechId.ALEC -> alecEnabled
        VdiaTechId.RMDT -> rmdtEnabled
    }

    fun strengthOf(id: VdiaTechId): Float = when (id) {
        VdiaTechId.STDC -> 1f
        VdiaTechId.SLGF -> slgfDepthWeight
        VdiaTechId.TDFC -> tdfcStability
        VdiaTechId.PDR0 -> pdrDimension
        VdiaTechId.ISOT -> isotChromaSep
        VdiaTechId.MSCR -> mscrRelief
        VdiaTechId.ALEC -> alecEquilibrium
        VdiaTechId.RMDT -> rmdtDither
    }
}

@Immutable
data class VdiaPreset(
    val id: String,
    val label: String,
    val shortCode: String,
    val summary: String,
    val params: VdiaParams
)

@Immutable
data class LensInfo(
    val cameraId: String,
    val label: String,
    val isFront: Boolean,
    val focalLengthMm: Float,
    val maxFps: Int,
    val hasOis: Boolean,
    val hasManualFocus: Boolean
)

@Immutable
data class HardwareProfile(
    val activeCameraId: String = "",
    val activeLensLabel: String = "1.0×",
    val sensorWidthMm: Float = 0f,
    val sensorHeightMm: Float = 0f,
    val captureWidth: Int = 1280,
    val captureHeight: Int = 720,
    val targetFps: Int = 30,
    val supportsHalfFloatFbo: Boolean = false,
    val supportsHevcEncoder: Boolean = false,
    val supportsOis: Boolean = false,
    val supportsEis: Boolean = false,
    val supportsAeLock: Boolean = false,
    val supportsAwbLock: Boolean = false,
    val availableLenses: List<LensInfo> = emptyList(),
    val glRenderer: String = "Probing...",
    val glVersion: String = "ES 3.0",
    val hardwareLevel: String = "UNKNOWN",
    val thermalStatus: String = "Nominal"
)

@Immutable
data class FrameTelemetry(
    val fps: Float = 0f,
    val avgFrameMs: Float = 0f,
    val maxFrameMs: Float = 0f,
    val droppedFrames: Long = 0L,
    val totalFrames: Long = 0L,
    val globalLumaMean: Float = 0f,
    val globalLumaVariance: Float = 0f,
    val rawLumaVariance: Float = 0f,
    val microVolumeEnergy: Float = 0f,
    val dimensionalityIndex: Float = 0f,
    val chromaSpread: Float = 0f,
    val iso: Int = 0,
    val shutterNs: Long = 0L,
    val focusDistanceDiopters: Float = 0f,
    val gyroAngularVelocity: Float = 0f,
    val alecGainTrim: Float = 1f,
    val thermalStatus: String = "Nominal",
    val histogramBins: List<Float> = List(24) { 0f },
    val isRecording: Boolean = false,
    val recordingDurationMs: Long = 0L
) {
    /** Formatted shutter denominator (e.g., 1/60s). */
    val shutterLabel: String
        get() {
            if (shutterNs <= 0L) return "AUTO"
            val denom = (1_000_000_000.0 / shutterNs.toDouble()).toInt().coerceAtLeast(1)
            return "1/${denom}s"
        }

    /** Ratio comparing micro-form volumetric energy against global macro variance. */
    val contrastCompressionRatio: Float
        get() = if (rawLumaVariance > 0.0005f) {
            (globalLumaVariance / rawLumaVariance).coerceIn(0f, 3f)
        } else 1f
}

enum class ValidationScenario(
    val id: String,
    val label: String,
    val prompt: String
) {
    BRIGHT_SUNLIGHT("sun", "Bright Sunlight", "Test specular highlight roll-off & sky blue separation"),
    LOW_LIGHT("low", "Low-Light Interior", "Check shadow micro-ramps, chroma noise & dithering"),
    HIGH_CONTRAST("hc", "High-Contrast Window", "Verify zero crushed shadows & flat-free midtones"),
    FACES_SKIN("skin", "Faces & Skin Tones", "Verify natural facial curvature & non-waxy texture"),
    RED_ORANGE("ro", "Red / Orange Shades", "Check distinct crimson, vermilion, terracotta & amber"),
    COMPLEX_TEXTURES("tex", "Complex Textures", "Inspect brick, wood, fabric or foliage with zero halos"),
    MOVING_SUBJECTS("move", "Moving Subjects", "Confirm depth continuity & zero liquid warping"),
    FAST_PAN_LR("pan", "Fast L → R Pan", "Verify TDFC gyro gate drops ghosting during sweep"),
    FAST_PUSH_NF("push", "Fast Near → Far Move", "Check exposure lock smoothness & depth tracking"),
    MIXED_LIGHTING("mix", "Mixed Light Sources", "Evaluate ALEC flicker dampening & WB consistency")
}

@Immutable
data class ValidationResult(
    val scenarioId: String,
    val timestampMs: Long,
    val contrastSetting: Float,
    val pdrSetting: Float,
    val activeStages: Int,
    val fps: Float,
    val avgFrameMs: Float,
    val droppedFrames: Long,
    val globalVariance: Float,
    val microVolumeEnergy: Float,
    val dimensionalityIndex: Float,
    val thermalStatus: String,
    val passedTarget: Boolean
)

@Immutable
data class RecordedTake(
    val uri: Uri,
    val displayName: String,
    val dateAddedSec: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val sidecar: TakeSidecar? = null
)

@Immutable
data class TakeSidecar(
    val contrastSetting: Float,
    val pdrSetting: Float,
    val slgfSetting: Float,
    val isotSetting: Float,
    val mscrSetting: Float,
    val activeStages: Int,
    val viewMode: String,
    val avgFps: Float,
    val avgFrameMs: Float,
    val droppedFrames: Long,
    val globalVariance: Float,
    val microVolumeEnergy: Float,
    val dimensionalityIndex: Float,
    val codecMime: String
)

object VdiaCatalog {
    val presets: List<VdiaPreset> = listOf(
        VdiaPreset(
            id = "pdr_zero_08",
            label = "PDR-0 Flat",
            shortCode = "F08",
            summary = "Minimum global contrast (0.08) with full volumetric form & warm-shade separation.",
            params = VdiaParams(
                globalContrast = 0.08f,
                pdrDimension = 0.84f,
                slgfDepthWeight = 0.78f,
                tdfcStability = 0.76f,
                isotChromaSep = 0.72f,
                mscrRelief = 0.54f,
                alecEquilibrium = 0.65f,
                rmdtDither = 0.60f,
                activePresetId = "pdr_zero_08"
            )
        ),
        VdiaPreset(
            id = "zero_00",
            label = "Zero-C Proof",
            shortCode = "F00",
            summary = "Extreme 0.00 global contrast stress test showing PDR-0 dimensionality without S-curve.",
            params = VdiaParams(
                globalContrast = 0.00f,
                pdrDimension = 0.96f,
                slgfDepthWeight = 0.88f,
                tdfcStability = 0.80f,
                isotChromaSep = 0.82f,
                mscrRelief = 0.62f,
                alecEquilibrium = 0.72f,
                rmdtDither = 0.68f,
                activePresetId = "zero_00"
            )
        ),
        VdiaPreset(
            id = "natural_3d",
            label = "Natural 3D",
            shortCode = "N3D",
            summary = "Balanced optical contrast (0.34) with subtle spatial separation and organic skin.",
            params = VdiaParams(
                globalContrast = 0.34f,
                pdrDimension = 0.66f,
                slgfDepthWeight = 0.68f,
                tdfcStability = 0.72f,
                isotChromaSep = 0.56f,
                mscrRelief = 0.44f,
                alecEquilibrium = 0.58f,
                rmdtDither = 0.48f,
                activePresetId = "natural_3d"
            )
        ),
        VdiaPreset(
            id = "low_light",
            label = "Night Relief",
            shortCode = "NGT",
            summary = "Extra shadow ramp integrity, stronger TDFC temporal stability, gentle micro-relief.",
            params = VdiaParams(
                globalContrast = 0.14f,
                pdrDimension = 0.74f,
                slgfDepthWeight = 0.55f,
                tdfcStability = 0.90f,
                isotChromaSep = 0.64f,
                mscrRelief = 0.32f,
                alecEquilibrium = 0.80f,
                rmdtDither = 0.82f,
                activePresetId = "low_light"
            )
        ),
        VdiaPreset(
            id = "raw_ref",
            label = "Raw Sensor",
            shortCode = "RAW",
            summary = "All 8 VDIA stages bypassed for direct Camera2 baseline measurement.",
            params = VdiaParams(
                globalContrast = 1.00f,
                pdrDimension = 0.00f,
                slgfDepthWeight = 0.00f,
                tdfcStability = 0.00f,
                isotChromaSep = 0.00f,
                mscrRelief = 0.00f,
                alecEquilibrium = 0.00f,
                rmdtDither = 0.00f,
                stdcEnabled = false,
                slgfEnabled = false,
                tdfcEnabled = false,
                pdr0Enabled = false,
                isotEnabled = false,
                mscrEnabled = false,
                alecEnabled = false,
                rmdtEnabled = false,
                viewMode = ViewMode.RAW,
                activePresetId = "raw_ref"
            )
        )
    )

    val techSpecs: List<VdiaTechSpec> = listOf(
        VdiaTechSpec(
            id = VdiaTechId.STDC,
            title = "Scene-Referred Transfer & Chromatic Linearization",
            subtitle = "Oklab opponent working space + exposure-linked highlight shoulder",
            mechanism = "Converts OES sensor RGB into approximate scene-referred linear radiance using an inverse gamma curve modulated by live Camera2 AE metadata, then maps into Oklab (L, a, b) so luminance shaping and hue separation remain mathematically decoupled.",
            priorArtVsContribution = "Prior art uses Rec.709/ACEScct curves or 3D LUTs where lowering contrast twists warm hues. STDC pairs live sensor exposure metadata with perceptual Oklab separation before any tonal pass runs.",
            realTimeArchitecture = "Pass 1 full-res fragment shader (RGBA16F when supported, RGBA8 packed fallback). Single-pass matrix + rational shoulder decode with zero texture indirection.",
            limitationsAndTargets = "Limited by 8-bit Camera2 ISP input on devices without RAW10 YUV bypass. Target: <1.2 ms at 720p/1080p.",
            passResolution = "Full Res",
            targetCostMs = "0.9 ms"
        ),
        VdiaTechSpec(
            id = VdiaTechId.SLGF,
            title = "Spatial Luminance Gradient Field",
            subtitle = "Deterministic halo-free 3-cue structural depth proxy (zero fake blur)",
            mechanism = "Computes a continuous 3D depth-relevance scalar Z(x,y) by fusing: (1) 3×3 structure tensor eigenvalue coherence (sharp anisotropic focus planes), (2) horizon-aligned vertical perspective rotated live by the device gravity sensor, and (3) Camera2 lens focus distance when available.",
            priorArtVsContribution = "Prior art relies on slow monocular CNNs or depth-blur bokeh that creates double edges and boiling masks. SLGF produces a smooth physical weighting field with zero portrait blur and deterministic per-frame timing.",
            realTimeArchitecture = "Pass 2 half-resolution FBO executing 3×3 Sobel gradients, tensor covariance Jxx/Jyy/Jxy, coherence, and IMU-rotated ground plane fusion.",
            limitationsAndTargets = "Cannot resolve true metric lidar distance in uniform fog or blank walls; intentionally acts as a perceptual depth-weighting field rather than a segmentation mask. Target: <1.5 ms.",
            passResolution = "Half Res",
            targetCostMs = "1.3 ms"
        ),
        VdiaTechSpec(
            id = VdiaTechId.TDFC,
            title = "Temporal Depth-Flux Coherence",
            subtitle = "Gyroscope-gated ping-pong stabilization against flicker & liquid warping",
            mechanism = "Stabilizes the SLGF field across frames via ping-pong exponential moving average where feedback weight α(x,y,ω) drops dynamically when either local luminance flux |Lt - Lt-1| or hardware gyroscope angular velocity |ω| spikes.",
            priorArtVsContribution = "Heavy optical-flow warping introduces liquid artifacts and thermal spikes. TDFC runs in constant O(1) per pixel with physical IMU gating so fast pans stay crisp with zero ghosting.",
            realTimeArchitecture = "Pass 3 half-res ping-pong FBO pair swapping read/write attachments each frame. Reads live Sensor.TYPE_GYROSCOPE magnitude uniform.",
            limitationsAndTargets = "Requires gyroscope sensor for peak pan gating; falls back gracefully to pure luminance flux gating if absent. Target: <0.4 ms.",
            passResolution = "Half Res (2×)",
            targetCostMs = "0.3 ms"
        ),
        VdiaTechSpec(
            id = VdiaTechId.PDR0,
            title = "Perceptual Dimension Rendering (Zero Flatness)",
            subtitle = "Global variance compression with depth-weighted meso-form curvature",
            mechanism = "Flattens the global macro-luminance curve monotonically around mid-gray pivot (keeping shadows & highlights inside a compact dynamic envelope), then extracts meso-form volume V = L − B via an edge-stopped multi-scale base and re-injects V using a hyperbolic sign-preserving energy function weighted by Z(x,y) plus Weber–Fechner shadow micro-ramps.",
            priorArtVsContribution = "Standard low-contrast video looks muddy; S-curves/CLAHE silently raise contrast or create bright halos. PDR-0 measurably reduces global histogram variance while preserving 3D roundness on faces and objects even at 0.00 contrast.",
            realTimeArchitecture = "Fused Pass 4 full-res shader sampling SLGF+TDFC depth field and edge-stopped 9-tap wide kernel directly in Oklab L channel.",
            limitationsAndTargets = "Excessive PDR values (>0.95) on synthetic high-edge graphics can exaggerate micro-relief. Target: global variance ↓ >35% while micro-volume retention ≥ 80%.",
            passResolution = "Full Res",
            targetCostMs = "2.2 ms"
        ),
        VdiaTechSpec(
            id = VdiaTechId.ISOT,
            title = "Iso-Chromatic Skin & Warm-Hue Identity",
            subtitle = "Differential Oklab hue-Jacobian separation for reds, oranges & skin",
            mechanism = "Transforms Oklab (a,b) to polar (C,h) and applies hue-selective differential separation inside the red–vermilion–terracotta–orange band (10°–75°) and sky-blue band (210°–265°), while capping skin-plane chroma inside a natural physiological envelope and dampening global tint wobble.",
            priorArtVsContribution = "Uniform saturation multipliers clip reds and make skin waxy. ISOT preserves distinct neighboring shades of red, orange, and blue without globally inflating saturation.",
            realTimeArchitecture = "Inline inside Pass 4 full-res shader operating in polar Oklab with branchless smoothstep hue masks.",
            limitationsAndTargets = "Extreme tungsten/neon clipping already saturated by hardware ISP cannot be un-clipped downstream. Target: ΔE hue drift < 1.5 across pans.",
            passResolution = "Full Res (Inline)",
            targetCostMs = "0.5 ms"
        ),
        VdiaTechSpec(
            id = VdiaTechId.MSCR,
            title = "Material-Selective Micro-Relief",
            subtitle = "Bounds-clamped isotropic texture recovery with zero overshoot halos",
            mechanism = "Uses the SLGF structure tensor anisotropy κ and local chroma variance σ to distinguish skin/smooth gradients (minimal gain), structured materials like fabric/wood/stone (phase-safe isotropic relief), and hard step edges (attenuated to zero). Every output pixel is hard-clamped to its local [min3×3, max3×3] luminance envelope.",
            priorArtVsContribution = "Unsharp Mask and AI sharpening trigger white halos, shimmering foliage, and plastic pores. Hard local-extrema clamping makes ringing halos mathematically impossible.",
            realTimeArchitecture = "Pass 4 neighborhood min/max clamp combined with precomputed anisotropic coherence from Pass 2.",
            limitationsAndTargets = "Cannot reconstruct optically defocused blur beyond sensor Nyquist limits. Target: zero overshoot edge ringing, <0.9 ms.",
            passResolution = "Full Res (Inline)",
            targetCostMs = "0.7 ms"
        ),
        VdiaTechSpec(
            id = VdiaTechId.ALEC,
            title = "Ambient Light Equilibrium Control",
            subtitle = "Asymmetric temporal exposure stabilizer for cloud & flicker immunity",
            mechanism = "Samples downsampled scene luminance on the GPU alongside Camera2 AE exposure time & ISO, running an asymmetric temporal equilibrium filter (faster smooth protection against highlight clipping, slower cinema-grade drift in shadows) applied as a seamless linear-space gain trim.",
            priorArtVsContribution = "Replaces jumpy ISP auto-exposure steps with physically damped luminance continuity across mixed lighting and rapid pans.",
            realTimeArchitecture = "Low-frequency 16×16 GPU readback + exponential trim uniform fed directly to Pass 1 & Pass 4 with zero CPU frame stall.",
            limitationsAndTargets = "Complemented best by AE lock during extreme backlit pans. Target: exposure step delta < 2% per frame.",
            passResolution = "16×16 Telemetry",
            targetCostMs = "0.2 ms"
        ),
        VdiaTechSpec(
            id = VdiaTechId.RMDT,
            title = "Rolling-Motion & Temporal Detail Dithering",
            subtitle = "Blue-noise-approximated TPDF dithering + unified dual-surface encoding",
            mechanism = "Adds ±0.45 LSB spatiotemporal triangular-PDF dither scaled inversely with local texture energy so ultra-low-contrast sky & shadow ramps survive 8-bit H.264/HEVC quantization cleanly without macroblock banding. Outputs identical pixels to both live preview EGLSurface and MediaCodec encoder EGLSurface.",
            priorArtVsContribution = "Low-contrast video normally bands heavily once compressed by mobile hardware encoders. RMDT eliminates banding while enforcing zero preview-vs-recording divergence.",
            realTimeArchitecture = "Final Stage 4 output + single shared EGL14 context blitting the exact rendered frame texture to both TextureView and MediaCodec Surface.",
            limitationsAndTargets = "Slight bitrate overhead on ultra-low-bitrate encoders (<6 Mbps); uses high-profile 16 Mbps CBR/VBR for 1080p. Target: 0 dropped frames.",
            passResolution = "Full Res + Dual Surface",
            targetCostMs = "0.4 ms"
        )
    )
}
