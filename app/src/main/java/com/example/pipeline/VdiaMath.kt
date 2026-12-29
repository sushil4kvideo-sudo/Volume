package com.example.pipeline

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Pure computational videography math used both by the live pipeline telemetry loop
 * and verified directly by local JVM unit tests.
 */
object VdiaMath {

    /**
     * Asymmetric temporal exposure smoother for ALEC (Stage 7).
     * Responds faster to highlight blowouts than shadow dips so video feels physically locked.
     */
    fun computeAlecGainTrim(
        currentGain: Float,
        measuredMeanLuma: Float,
        targetLuma: Float = 0.46f,
        equilibriumStrength: Float
    ): Float {
        if (equilibriumStrength <= 0.01f || measuredMeanLuma <= 0.005f) return 1.0f
        val rawDesired = (targetLuma / measuredMeanLuma.coerceIn(0.08f, 0.92f)).coerceIn(0.72f, 1.38f)
        val dampedTarget = 1.0f + (rawDesired - 1.0f) * (equilibriumStrength * 0.52f)
        // Asymmetric attack: gentle fast guard when darkening highlights, slower cinema drift lifting shadows
        val alpha = if (dampedTarget < currentGain) 0.14f else 0.055f
        return (currentGain + (dampedTarget - currentGain) * alpha).coerceIn(0.76f, 1.32f)
    }

    /**
     * Computes TDFC temporal update weight alpha given local luminance delta and gyro angular velocity.
     * Higher returned alpha means stronger preference for current frame (less ghosting during fast motion).
     */
    fun computeTdfcAlpha(
        stabilitySetting: Float,
        lumaFlux: Float,
        gyroAngularVelocityRadSec: Float
    ): Float {
        val basePersistence = (0.12f + 0.78f * stabilitySetting.coerceIn(0f, 1f))
        val fluxGate = exp(-abs(lumaFlux) * 18.0f)
        val gyroGate = exp(-gyroAngularVelocityRadSec.coerceAtLeast(0f) * 2.2f)
        val effectivePersistence = basePersistence * fluxGate * gyroGate
        return (1.0f - effectivePersistence).coerceIn(0.18f, 1.0f)
    }

    /**
     * Dimensionality Index: measures how much meso-scale volumetric relief survives relative
     * to global macro luminance variance. Higher values indicate strong 3D form at low global contrast.
     */
    fun computeDimensionalityIndex(
        microVolumeEnergy: Float,
        globalLumaVariance: Float
    ): Float {
        val stdDev = sqrt(globalLumaVariance.coerceAtLeast(0f))
        val rawIndex = (microVolumeEnergy * 100f) / (stdDev * 10f + 0.55f)
        return rawIndex.coerceIn(0f, 99.9f)
    }

    data class FrameStats(
        val meanLuma: Float,
        val lumaVariance: Float,
        val rawLumaVariance: Float,
        val microVolumeEnergy: Float,
        val chromaSpread: Float,
        val dimensionalityIndex: Float,
        val histogramBins: List<Float>
    )

    /**
     * Computes real-time frame statistics from a small RGBA byte readback buffer (e.g. 16x16).
     * Alpha channel carries the original raw sensor luminance for live variance comparison.
     */
    fun analyzeReadbackRgba(
        pixels: ByteArray,
        width: Int,
        height: Int
    ): FrameStats {
        val count = width * height
        if (count <= 0 || pixels.size < count * 4) {
            return FrameStats(0f, 0f, 0f, 0f, 0f, 0f, List(24) { 0f })
        }

        val lumas = FloatArray(count)
        val rawLumas = FloatArray(count)
        val bins = FloatArray(24)
        var sumL = 0.0
        var sumRaw = 0.0
        var sumChroma = 0.0

        for (i in 0 until count) {
            val base = i * 4
            val r = (pixels[base].toInt() and 0xFF) / 255f
            val g = (pixels[base + 1].toInt() and 0xFF) / 255f
            val b = (pixels[base + 2].toInt() and 0xFF) / 255f
            val rawL = (pixels[base + 3].toInt() and 0xFF) / 255f

            val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
            lumas[i] = l
            rawLumas[i] = rawL
            sumL += l
            sumRaw += rawL

            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            sumChroma += (maxC - minC)

            val binIdx = (l * 23.99f).toInt().coerceIn(0, 23)
            bins[binIdx] += 1f
        }

        val meanL = (sumL / count).toFloat()
        val meanRaw = (sumRaw / count).toFloat()

        var varSum = 0.0
        var rawVarSum = 0.0
        var microGradSum = 0.0
        var gradCount = 0

        for (y in 0 until height) {
            for (x in 0 until width) {
                val idx = y * width + x
                val d = lumas[idx] - meanL
                val dr = rawLumas[idx] - meanRaw
                varSum += d * d
                rawVarSum += dr * dr

                if (x < width - 1) {
                    microGradSum += abs(lumas[idx + 1] - lumas[idx])
                    gradCount++
                }
                if (y < height - 1) {
                    microGradSum += abs(lumas[idx + width] - lumas[idx])
                    gradCount++
                }
            }
        }

        val variance = (varSum / count).toFloat()
        val rawVariance = (rawVarSum / count).toFloat()
        val microEnergy = if (gradCount > 0) (microGradSum / gradCount).toFloat() else 0f
        val chromaSpread = (sumChroma / count).toFloat()

        var maxBin = 1f
        for (v in bins) if (v > maxBin) maxBin = v
        val normalizedBins = bins.map { (it / maxBin).coerceIn(0f, 1f) }

        val dimIndex = computeDimensionalityIndex(microEnergy, variance)
        return FrameStats(
            meanLuma = meanL,
            lumaVariance = variance,
            rawLumaVariance = rawVariance,
            microVolumeEnergy = microEnergy,
            chromaSpread = chromaSpread,
            dimensionalityIndex = dimIndex,
            histogramBins = normalizedBins
        )
    }

    /** Formats milliseconds into cinema SMPTE-style HH:MM:SS:FF timecode (30fps default). */
    fun formatTimecode(durationMs: Long, fps: Int = 30): String {
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        val frames = (((durationMs % 1000L) * fps.coerceAtLeast(1)) / 1000L)
        return String.format("%02d:%02d:%02d:%02d", hours, minutes, seconds, frames)
    }

    /** Evaluates whether a ValidationResult meets real-time VDIA performance targets. */
    fun evaluatesAsPass(
        fps: Float,
        avgFrameMs: Float,
        droppedFrames: Long,
        contrastSetting: Float,
        dimensionalityIndex: Float
    ): Boolean {
        val smoothTiming = fps >= 22f && avgFrameMs <= 36f && droppedFrames <= 3L
        val lowContrastVolumeOk = if (contrastSetting <= 0.15f) dimensionalityIndex >= 4.0f else true
        return smoothTiming && lowContrastVolumeOk
    }
}
