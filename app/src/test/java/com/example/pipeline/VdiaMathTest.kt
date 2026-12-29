package com.example.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VdiaMathTest {

    @Test
    fun tdfcGyroGateOpensOnFastPanAndStabilizesWhenStill() {
        val stillAlpha = VdiaMath.computeTdfcAlpha(
            stabilitySetting = 0.85f,
            lumaFlux = 0.0f,
            gyroAngularVelocityRadSec = 0.0f
        )
        val panAlpha = VdiaMath.computeTdfcAlpha(
            stabilitySetting = 0.85f,
            lumaFlux = 0.0f,
            gyroAngularVelocityRadSec = 3.5f
        )
        assertTrue("Stationary alpha ($stillAlpha) should be low for stability", stillAlpha < 0.35f)
        assertTrue("Fast pan alpha ($panAlpha) should jump near 1.0 to avoid ghosting", panAlpha > 0.90f)
    }

    @Test
    fun alecSmootherRespondsFasterToHighlightSpikesThanShadowDips() {
        val brightDrop = VdiaMath.computeAlecGainTrim(
            currentGain = 1.0f,
            measuredMeanLuma = 0.88f,
            targetLuma = 0.46f,
            equilibriumStrength = 0.8f
        )
        val shadowLift = VdiaMath.computeAlecGainTrim(
            currentGain = 1.0f,
            measuredMeanLuma = 0.14f,
            targetLuma = 0.46f,
            equilibriumStrength = 0.8f
        )
        val brightDelta = kotlin.math.abs(brightDrop - 1.0f)
        val shadowDelta = kotlin.math.abs(shadowLift - 1.0f)
        assertTrue("Highlight protection ($brightDelta) should react faster than shadow lift ($shadowDelta)", brightDelta > shadowDelta)
    }

    @Test
    fun dimensionalityIndexHigherWhenMicroVolumeSurvivesAtLowGlobalVariance() {
        val flatNoDetail = VdiaMath.computeDimensionalityIndex(microVolumeEnergy = 0.005f, globalLumaVariance = 0.008f)
        val lowContrastDimensional = VdiaMath.computeDimensionalityIndex(microVolumeEnergy = 0.075f, globalLumaVariance = 0.008f)
        assertTrue("Dimensional low-contrast signal should score far higher ($lowContrastDimensional vs $flatNoDetail)", lowContrastDimensional > flatNoDetail * 8f)
    }

    @Test
    fun readbackAnalyzerComputesVarianceAndHistogramAccurately() {
        // 4x4 checkerboard pattern in RGB, flat mid-gray in raw alpha
        val pixels = ByteArray(16 * 4)
        for (y in 0 until 4) {
            for (x in 0 until 4) {
                val i = (y * 4 + x) * 4
                val v = if ((x + y) % 2 == 0) 80.toByte() else 180.toByte()
                pixels[i] = v
                pixels[i + 1] = v
                pixels[i + 2] = v
                pixels[i + 3] = 128.toByte() // raw alpha flat
            }
        }
        val stats = VdiaMath.analyzeReadbackRgba(pixels, 4, 4)
        assertTrue("Processed variance should exceed flat raw alpha variance", stats.lumaVariance > stats.rawLumaVariance)
        assertTrue("Checkerboard should yield strong micro-volume gradient energy", stats.microVolumeEnergy > 0.30f)
        assertEquals(24, stats.histogramBins.size)
        assertEquals(1.0f, stats.histogramBins.maxOrNull() ?: 0f, 0.001f)
    }

    @Test
    fun formatTimecodeFormatsSmpteCorrectly() {
        assertEquals("00:01:05:15", VdiaMath.formatTimecode(65_500L, fps = 30))
        assertEquals("01:00:00:00", VdiaMath.formatTimecode(3_600_000L, fps = 30))
    }

    @Test
    fun validationPassChecksTimingAndLowContrastVolume() {
        assertTrue(VdiaMath.evaluatesAsPass(30f, 14f, 0L, 0.08f, 9.2f))
        assertFalse(VdiaMath.evaluatesAsPass(30f, 14f, 0L, 0.00f, 1.5f))
        assertFalse(VdiaMath.evaluatesAsPass(15f, 52f, 8L, 0.50f, 10f))
    }
}
