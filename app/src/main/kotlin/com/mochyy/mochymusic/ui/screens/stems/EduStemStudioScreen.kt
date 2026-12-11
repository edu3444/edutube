package com.mochyy.mochymusic.ui.screens.stems

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.media3.common.PlaybackParameters
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.stems.StemChannel
import com.mochyy.mochymusic.stems.StemProcessingBackend
import com.mochyy.mochymusic.stems.StemQuickMode
import com.mochyy.mochymusic.ui.component.SubSettingsScaffold
import kotlinx.coroutines.delay
import java.util.Locale

const val EduStemStudioRoute = "edustem_studio"

@Composable
fun EduStemStudioScreen(
    navController: NavController,
    viewModel: EduStemStudioViewModel = hiltViewModel(),
) {
    val playerConnection = LocalPlayerConnection.current
    val mediaMetadata by (playerConnection?.mediaMetadata?.collectAsState() ?: remember { mutableStateOf(null) })
    val isPlaying by (playerConnection?.isPlaying?.collectAsState() ?: remember { mutableStateOf(false) })
    val state by viewModel.state.collectAsState()

    var meters by remember { mutableStateOf(FloatArray(6)) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var presetNameInput by remember { mutableStateOf("") }
    var remoteUrlInput by remember(state.remoteDemucsUrl) { mutableStateOf(state.remoteDemucsUrl) }

    // Apply real-time Pitch Shift & Time Stretch to ExoPlayer
    LaunchedEffect(state.playbackSpeed, state.pitchSemitones, playerConnection) {
        val player = playerConnection?.player ?: return@LaunchedEffect
        runCatching {
            player.playbackParameters = PlaybackParameters(state.playbackSpeed, state.pitchFactor)
        }
    }

    // Live 20 FPS stem waveform meters + A-B Loop Studio monitor
    LaunchedEffect(playerConnection, state.loopEnabled, state.loopStartMs, state.loopEndMs) {
        while (true) {
            meters = viewModel.meterSnapshot()
            if (state.loopEnabled) {
                val start = state.loopStartMs
                val end = state.loopEndMs
                val player = playerConnection?.player
                if (player != null && start != null && end != null && end > start) {
                    val pos = player.currentPosition
                    if (pos >= end || pos < start - 300L) {
                        player.seekTo(start)
                    }
                }
            }
            delay(50L)
        }
    }

    SubSettingsScaffold(
        title = stringResource(R.string.edustem_title),
        onBack = navController::navigateUp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header badge + Now Playing track card
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AsyncImage(
                        model = mediaMetadata?.thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "AI MULTITRACK ENGINE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = mediaMetadata?.title ?: stringResource(R.string.edustem_no_track),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = mediaMetadata?.artists?.joinToString { it.name }
                                ?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.edustem_play_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = { playerConnection?.togglePlayPause() },
                        enabled = playerConnection != null,
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Pausar" else "Reproducir",
                        )
                    }
                }
            }

            // Quick modes: Original / Karaoke / A capela
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = state.quickMode == StemQuickMode.ORIGINAL,
                    onClick = { viewModel.applyQuickMode(StemQuickMode.ORIGINAL) },
                    label = { Text("Original") },
                )
                FilterChip(
                    selected = state.quickMode == StemQuickMode.KARAOKE,
                    onClick = { viewModel.applyQuickMode(StemQuickMode.KARAOKE) },
                    label = { Text("Karaoke") },
                )
                FilterChip(
                    selected = state.quickMode == StemQuickMode.ACAPELLA,
                    onClick = { viewModel.applyQuickMode(StemQuickMode.ACAPELLA) },
                    label = { Text("A capela") },
                )
                OutlinedButton(
                    onClick = {
                        viewModel.resetMix()
                        runCatching {
                            playerConnection?.player?.playbackParameters = PlaybackParameters(1f, 1f)
                        }
                    },
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Restablecer mezcla")
                }
            }

            // 6 Interactive Stem Faders with Live Waveforms + Solo
            StemChannel.entries.forEach { channel ->
                val rawGain = state.gains[channel.index]
                val effective = state.effectiveGain(channel)
                val isSolo = state.soloChannel == channel
                val accent = stemColor(channel)

                StemFaderCard(
                    channel = channel,
                    accent = accent,
                    gain = rawGain,
                    effectiveGain = effective,
                    isSolo = isSolo,
                    meterLevel = meters.getOrElse(channel.index) { 0f },
                    onGainChange = { viewModel.setStemGain(channel, it) },
                    onToggleSolo = { viewModel.toggleSolo(channel) },
                )
            }

            // Pitch Shift & Time Stretch card
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Pitch Shift y Time Stretch",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Tonalidad (Pitch)", style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = if (state.pitchSemitones > 0) "+${state.pitchSemitones} st" else "${state.pitchSemitones} st",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Slider(
                        value = state.pitchSemitones.toFloat(),
                        onValueChange = { viewModel.setPitchSemitones(it.toInt()) },
                        valueRange = -6f..6f,
                        steps = 11,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Velocidad (Time Stretch)", style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = String.format(Locale.US, "%.2fx", state.playbackSpeed),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Slider(
                        value = state.playbackSpeed,
                        onValueChange = { viewModel.setPlaybackSpeed(it) },
                        valueRange = 0.5f..2.0f,
                    )
                }
            }

            // Loop Studio (A-B)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Loop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Loop Studio (A–B)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = "A: ${formatTimeMs(state.loopStartMs)}  ·  B: ${formatTimeMs(state.loopEndMs)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val pos = playerConnection?.player?.currentPosition ?: 0L
                                viewModel.setLoopStart(pos)
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Marcar A") }
                        OutlinedButton(
                            onClick = {
                                val pos = playerConnection?.player?.currentPosition ?: 0L
                                viewModel.setLoopEnd(pos)
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Marcar B") }
                        FilterChip(
                            selected = state.loopEnabled,
                            onClick = { viewModel.toggleLoop(!state.loopEnabled) },
                            label = { Text(if (state.loopEnabled) "Activo" else "Bucle") },
                        )
                        TextButton(onClick = { viewModel.clearLoop() }) {
                            Text("Limpiar")
                        }
                    }
                }
            }

            // Export Studio (WAV) + Mix Presets
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Export Studio y Mix Presets",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                if (state.isRecordingWav) {
                                    viewModel.stopWavExport()
                                } else {
                                    viewModel.startWavExport(mediaMetadata?.title ?: "EduStem_Mix")
                                }
                            },
                            colors = if (state.isRecordingWav) {
                                ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                            } else {
                                ButtonDefaults.buttonColors()
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = if (state.isRecordingWav) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.isRecordingWav) "Guardar WAV" else "Grabar mezcla WAV")
                        }
                        FilledTonalButton(onClick = { showSavePresetDialog = true }) {
                            Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Preset")
                        }
                    }
                    if (!state.lastExportedWavPath.isNullOrBlank()) {
                        Text(
                            text = "Último WAV guardado: ${state.lastExportedWavPath}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (state.customPresets.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            state.customPresets.forEach { preset ->
                                OutlinedButton(onClick = { viewModel.applyPreset(preset) }) {
                                    Text(preset.name)
                                }
                            }
                        }
                    }
                }
            }

            // Engine backend selector: Local DSP vs Remote HTDemucs 6s / MDX-Net
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Motor de separación",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = state.backend == StemProcessingBackend.LOCAL_DSP,
                            onClick = { viewModel.setBackend(StemProcessingBackend.LOCAL_DSP) },
                            label = { Text("Local DSP (Tiempo real)") },
                        )
                        FilterChip(
                            selected = state.backend == StemProcessingBackend.REMOTE_DEMUCS,
                            onClick = { viewModel.setBackend(StemProcessingBackend.REMOTE_DEMUCS, remoteUrlInput) },
                            label = { Text("Remoto HTDemucs 6s") },
                        )
                    }
                    if (state.backend == StemProcessingBackend.REMOTE_DEMUCS) {
                        OutlinedTextField(
                            value = remoteUrlInput,
                            onValueChange = {
                                remoteUrlInput = it
                                viewModel.setBackend(StemProcessingBackend.REMOTE_DEMUCS, it)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("URL servidor Demucs / MDX-Net") },
                            placeholder = { Text("https://tu-servidor-demucs/separate") },
                        )
                    } else {
                        Text(
                            text = "Procesamiento local lock-free en tiempo real (0 créditos API) integrado directamente en el motor de audio de EduTube.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }

    if (showSavePresetDialog) {
        AlertDialog(
            onDismissRequest = { showSavePresetDialog = false },
            title = { Text("Guardar preset de mezcla") },
            text = {
                OutlinedTextField(
                    value = presetNameInput,
                    onValueChange = { presetNameInput = it },
                    singleLine = true,
                    placeholder = { Text("Ej. Mi Karaoke Acústico") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.saveCustomPreset(presetNameInput)
                        presetNameInput = ""
                        showSavePresetDialog = false
                    },
                ) { Text("Guardar") }
            },
            dismissButton = {
                TextButton(onClick = { showSavePresetDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun StemFaderCard(
    channel: StemChannel,
    accent: Color,
    gain: Float,
    effectiveGain: Float,
    isSolo: Boolean,
    meterLevel: Float,
    onGainChange: (Float) -> Unit,
    onToggleSolo: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = stemIcon(channel),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = channel.labelEs,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                LiveMiniWaveform(
                    level = meterLevel,
                    color = accent,
                    modifier = Modifier
                        .width(64.dp)
                        .height(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${(effectiveGain * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                )
                Spacer(Modifier.width(8.dp))
                FilterChip(
                    selected = isSolo,
                    onClick = onToggleSolo,
                    label = { Text("Solo") },
                )
            }
            Slider(
                value = gain,
                onValueChange = onGainChange,
                valueRange = 0f..1.5f,
                colors = SliderDefaults.colors(
                    thumbColor = accent,
                    activeTrackColor = accent,
                ),
            )
        }
    }
}

@Composable
private fun LiveMiniWaveform(
    level: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val barCount = 10
        val gap = 3f
        val barWidth = (size.width - gap * (barCount - 1)) / barCount
        for (i in 0 until barCount) {
            val weight = 0.45f + 0.55f * kotlin.math.sin((i + 1) * 0.9f).let { kotlin.math.abs(it) }
            val h = (size.height * (0.14f + level * weight * 0.86f)).coerceIn(3f, size.height)
            val top = (size.height - h) / 2f
            drawRoundRect(
                color = color.copy(alpha = 0.35f + 0.65f * level),
                topLeft = Offset(i * (barWidth + gap), top),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

private fun stemColor(channel: StemChannel): Color = when (channel) {
    StemChannel.VOCALS -> Color(0xFF00E5FF)
    StemChannel.DRUMS -> Color(0xFFFF5252)
    StemChannel.BASS -> Color(0xFFB388FF)
    StemChannel.PIANO -> Color(0xFFFFD740)
    StemChannel.GUITAR -> Color(0xFF69F0AE)
    StemChannel.OTHER -> Color(0xFFFFAB40)
}

private fun stemIcon(channel: StemChannel): ImageVector = when (channel) {
    StemChannel.VOCALS -> Icons.Rounded.Mic
    StemChannel.DRUMS -> Icons.Rounded.GraphicEq
    StemChannel.BASS -> Icons.Rounded.GraphicEq
    StemChannel.PIANO -> Icons.Rounded.Piano
    StemChannel.GUITAR -> Icons.Rounded.MusicNote
    StemChannel.OTHER -> Icons.Rounded.MusicNote
}

private fun formatTimeMs(ms: Long?): String {
    if (ms == null || ms < 0L) return "--:--"
    val totalSec = ms / 1000L
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", min, sec)
}
