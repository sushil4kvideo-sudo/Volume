package com.example.ui.screens

import android.content.Intent
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.model.RecordedTake
import com.example.pipeline.VdiaMath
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

@Composable
fun TakesScreen(
    takes: List<RecordedTake>,
    selectedTake: RecordedTake?,
    onBack: () -> Unit,
    onSelectTake: (RecordedTake?) -> Unit,
    onDeleteTake: (RecordedTake) -> Unit
) {
    val context = LocalContext.current

    if (selectedTake != null) {
        BackHandler { onSelectTake(null) }
        TakePlayerOverlay(
            take = selectedTake,
            onClose = { onSelectTake(null) },
            onShare = {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "video/mp4"
                    putExtra(Intent.EXTRA_STREAM, selectedTake.uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(share, "Share ${selectedTake.displayName}"))
            },
            onDelete = { onDeleteTake(selectedTake) }
        )
        return
    }

    BackHandler { onBack() }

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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("takes_back_button")) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to Capture",
                        tint = InkPrimary
                    )
                }
                Column {
                    Text("Recorded Takes", style = MaterialTheme.typography.headlineSmall, color = InkPrimary)
                    Text(
                        "${takes.size} clip${if (takes.size == 1) "" else "s"} • Movies/Voluma",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkMuted
                    )
                }
            }

            if (takes.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .background(ObsidianSurface, RoundedCornerShape(24.dp))
                            .border(1.dp, HairlineSlate, RoundedCornerShape(24.dp))
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(CircleShape)
                                .background(PhosphorAmber.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Videocam, null, tint = PhosphorAmber, modifier = Modifier.size(28.dp))
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            stringResource(R.string.takes_empty_title),
                            style = MaterialTheme.typography.headlineSmall,
                            color = InkPrimary,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.takes_empty_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkSecondary,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Button(
                            onClick = onBack,
                            colors = ButtonDefaults.buttonColors(containerColor = PhosphorAmber, contentColor = ObsidianVoid),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text(stringResource(R.string.takes_back_to_capture))
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(takes, key = { it.uri.toString() }) { take ->
                        TakeCard(take = take, onClick = { onSelectTake(take) })
                    }
                }
            }
        }
    }
}

@Composable
private fun TakeCard(take: RecordedTake, onClick: () -> Unit) {
    val sidecar = take.sidecar
    val sizeMb = take.sizeBytes / (1024f * 1024f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(ObsidianSurface, RoundedCornerShape(16.dp))
            .border(1.dp, HairlineSlate, RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(GraphiteElevated)
                .border(1.dp, PhosphorAmber.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = stringResource(R.string.take_play), tint = PhosphorAmber, modifier = Modifier.size(28.dp))
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(take.displayName, style = MaterialTheme.typography.titleSmall, color = InkPrimary)
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                String.format(
                    Locale.US,
                    "%dx%d • %s • %.1f MB",
                    take.width,
                    take.height,
                    VdiaMath.formatTimecode(take.durationMs),
                    sizeMb
                ),
                style = MaterialTheme.typography.labelSmall,
                color = InkSecondary
            )
            if (sidecar != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        String.format(Locale.US, "C %.2f", sidecar.contrastSetting),
                        style = MaterialTheme.typography.labelSmall,
                        color = PhosphorAmber
                    )
                    Text(
                        String.format(Locale.US, "DIM %.1f", sidecar.dimensionalityIndex),
                        style = MaterialTheme.typography.labelSmall,
                        color = SignalEmerald
                    )
                    Text(
                        "${sidecar.activeStages}/8",
                        style = MaterialTheme.typography.labelSmall,
                        color = SpectralCyan
                    )
                    Text(
                        String.format(Locale.US, "%.0f fps • %d drop", sidecar.avgFps, sidecar.droppedFrames),
                        style = MaterialTheme.typography.labelSmall,
                        color = InkMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun TakePlayerOverlay(
    take: RecordedTake,
    onClose: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianVoid)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.take_close), tint = InkPrimary)
            }
            Text(take.displayName, style = MaterialTheme.typography.labelMedium, color = InkPrimary)
            Row {
                IconButton(onClick = onShare) {
                    Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.take_share), tint = SpectralCyan)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(R.string.take_delete), tint = TallyVermilion)
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(ObsidianVoid),
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    VideoView(ctx).apply {
                        val mc = MediaController(ctx)
                        mc.setAnchorView(this)
                        setMediaController(mc)
                        setVideoURI(take.uri)
                        setOnPreparedListener { mp ->
                            mp.isLooping = true
                            start()
                        }
                    }
                }
            )
        }

        take.sidecar?.let { s ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurface)
                    .border(1.dp, HairlineSlate)
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                SidecarMetric("CONTRAST", String.format(Locale.US, "%.2f", s.contrastSetting), PhosphorAmber)
                SidecarMetric("PDR-0", String.format(Locale.US, "%.2f", s.pdrSetting), SignalEmerald)
                SidecarMetric("DIM", String.format(Locale.US, "%.1f", s.dimensionalityIndex), SignalEmerald)
                SidecarMetric("FPS", String.format(Locale.US, "%.1f", s.avgFps), SpectralCyan)
                SidecarMetric("DROP", s.droppedFrames.toString(), if (s.droppedFrames == 0L) SignalEmerald else TallyVermilion)
            }
        }
    }
}

@Composable
private fun SidecarMetric(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = InkMuted)
        Text(value, style = MaterialTheme.typography.labelMedium, color = color)
    }
}
