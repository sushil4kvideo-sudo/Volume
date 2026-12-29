package com.example.ui.components

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.model.FrameTelemetry
import com.example.ui.theme.HairlineSlate
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.PhosphorAmber
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.SpectralCyan
import java.util.Locale

/**
 * Compact live GPU luminance histogram & PDR-0 dimensionality readout rendered directly
 * from real 16x16 readback telemetry. Shows whether global variance is compressed while
 * micro-form volumetric energy stays elevated.
 */
@Composable
fun TelemetryScope(
    telemetry: FrameTelemetry,
    globalContrast: Float,
    modifier: Modifier = Modifier
) {
    val surfaceColor = ObsidianVoid.copy(alpha = 0.72f)
    Column(
        modifier = modifier
            .width(172.dp)
            .background(surfaceColor, RoundedCornerShape(12.dp))
            .border(1.dp, HairlineSlate.copy(alpha = 0.75f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "LUMA / PDR-0",
                style = MaterialTheme.typography.labelSmall,
                color = InkMuted
            )
            Text(
                text = String.format(Locale.US, "C %.2f", globalContrast),
                style = MaterialTheme.typography.labelSmall,
                color = PhosphorAmber
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
        ) {
            val bins = telemetry.histogramBins
            if (bins.isEmpty()) return@Canvas
            val barGap = 2.dp.toPx()
            val barW = ((size.width - barGap * (bins.size - 1)) / bins.size).coerceAtLeast(1f)
            bins.forEachIndexed { i, v ->
                val clamped = v.coerceIn(0.04f, 1f)
                val barH = size.height * clamped
                val x = i * (barW + barGap)
                val color = when {
                    i < 6 -> SpectralCyan.copy(alpha = 0.80f)
                    i > 18 -> PhosphorAmber.copy(alpha = 0.85f)
                    else -> InkPrimary.copy(alpha = 0.75f)
                }
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x, size.height - barH),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                )
            }
            // Mid-gray pivot reference hairline
            val pivotX = size.width * 0.48f
            drawLine(
                color = PhosphorAmber.copy(alpha = 0.45f),
                start = Offset(pivotX, 0f),
                end = Offset(pivotX, size.height),
                strokeWidth = 1.dp.toPx()
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            MetricMini(
                label = "DIM",
                value = String.format(Locale.US, "%.1f", telemetry.dimensionalityIndex),
                valueColor = SignalEmerald
            )
            MetricMini(
                label = "VAR",
                value = String.format(Locale.US, "%.2f", telemetry.globalLumaVariance * 100f),
                valueColor = SpectralCyan
            )
            MetricMini(
                label = "ALEC",
                value = String.format(Locale.US, "%.2fx", telemetry.alecGainTrim),
                valueColor = InkPrimary
            )
        }
    }
}

@Composable
private fun MetricMini(label: String, value: String, valueColor: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = InkMuted
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = valueColor
        )
    }
}

/** Subtle machined cinema framing corner ticks overlaid softly on the live viewfinder. */
@Composable
fun CinemaFrameReticle(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val len = 18.dp.toPx()
        val stroke = 1.2.dp.toPx()
        val color = InkPrimary.copy(alpha = 0.30f)
        val pad = 16.dp.toPx()
        val w = size.width
        val h = size.height

        // Top-left
        drawLine(color, Offset(pad, pad), Offset(pad + len, pad), stroke)
        drawLine(color, Offset(pad, pad), Offset(pad, pad + len), stroke)
        // Top-right
        drawLine(color, Offset(w - pad, pad), Offset(w - pad - len, pad), stroke)
        drawLine(color, Offset(w - pad, pad), Offset(w - pad, pad + len), stroke)
        // Bottom-left
        drawLine(color, Offset(pad, h - pad), Offset(pad + len, h - pad), stroke)
        drawLine(color, Offset(pad, h - pad), Offset(pad, h - pad - len), stroke)
        // Bottom-right
        drawLine(color, Offset(w - pad, h - pad), Offset(w - pad - len, h - pad), stroke)
        drawLine(color, Offset(w - pad, h - pad), Offset(w - pad, h - pad - len), stroke)

        // Subtle optical center cross
        val cx = w / 2f
        val cy = h / 2f
        val cLen = 6.dp.toPx()
        val cCol = InkPrimary.copy(alpha = 0.22f)
        drawLine(cCol, Offset(cx - cLen, cy), Offset(cx + cLen, cy), stroke)
        drawLine(cCol, Offset(cx, cy - cLen), Offset(cx, cy + cLen), stroke)
    }
}

@Composable
fun TelemetryChip(
    text: String,
    accent: Color = InkPrimary,
    container: Color = ObsidianVoid.copy(alpha = 0.72f),
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(container, RoundedCornerShape(8.dp))
            .border(1.dp, HairlineSlate.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = accent
        )
    }
}
