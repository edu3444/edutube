package com.mochyy.mochymusic.ui.screens.torrent

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavController
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.playback.queues.ListQueue
import com.mochyy.mochymusic.torrent.TorrentFileItem
import com.mochyy.mochymusic.torrent.TorrentItem
import com.mochyy.mochymusic.torrent.TorrentMediaKind
import com.mochyy.mochymusic.torrent.TorrentState
import com.mochyy.mochymusic.torrent.TorrentUtils
import com.mochyy.mochymusic.ui.component.SubSettingsScaffold
import java.io.File

const val TorrentRoute = "torrents"

@Composable
fun TorrentScreen(
    navController: NavController,
    viewModel: TorrentViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val playerConnection = LocalPlayerConnection.current

    val torrents by viewModel.torrents.collectAsState()
    val stats by viewModel.stats.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()
    val isBusy by viewModel.isBusy.collectAsState()

    var magnetInput by remember { mutableStateOf("") }
    var activeVideo by remember { mutableStateOf<Pair<String, String>?>(null) }
    var deleteCandidate by remember { mutableStateOf<TorrentItem?>(null) }

    val torrentFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.addTorrentFile(uri)
        }
    }

    fun playAudioFiles(title: String, files: List<TorrentFileItem>, startIndex: Int = 0) {
        val conn = playerConnection ?: return
        val items = files.map { fileItem ->
            val cleanName = fileItem.name.substringBeforeLast('.')
            MediaMetadata(
                id = "LOCAL_TORRENT_${fileItem.absolutePath.hashCode()}",
                title = cleanName.ifBlank { fileItem.name },
                artists = listOf(MediaMetadata.Artist(id = null, name = "EduTube Torrent")),
                duration = -1,
                localUri = Uri.fromFile(File(fileItem.absolutePath)).toString(),
            ).toMediaItem()
        }
        if (items.isNotEmpty()) {
            conn.playQueue(
                ListQueue(
                    title = title,
                    items = items,
                    startIndex = startIndex.coerceIn(0, items.lastIndex),
                )
            )
        }
    }

    SubSettingsScaffold(
        title = stringResource(R.string.torrent_title),
        onBack = navController::navigateUp,
        scrollable = false,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Spacer(Modifier.height(4.dp))
                // Engine status header
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(
                                text = if (stats.isRunning) {
                                    stringResource(R.string.torrent_engine_online)
                                } else {
                                    stringResource(R.string.torrent_engine_starting)
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = if (stats.isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "DHT: ${stats.dhtNodes} nodos · ↓ ${TorrentUtils.formatSpeed(stats.totalDownloadRate)} · ↑ ${TorrentUtils.formatSpeed(stats.totalUploadRate)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            item {
                // Add magnet / .torrent card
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
                            text = stringResource(R.string.torrent_add_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        OutlinedTextField(
                            value = magnetInput,
                            onValueChange = { magnetInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("magnet:?xt=urn:btih:...") },
                            singleLine = true,
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                        if (clip.isNotBlank()) {
                                            magnetInput = clip.trim()
                                        }
                                    },
                                ) {
                                    Icon(Icons.Rounded.ContentPaste, contentDescription = "Pegar")
                                }
                            },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    if (magnetInput.isNotBlank()) {
                                        viewModel.addMagnet(magnetInput)
                                        magnetInput = ""
                                    }
                                },
                                enabled = !isBusy && magnetInput.isNotBlank(),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.torrent_add_magnet))
                            }
                            OutlinedButton(
                                onClick = {
                                    torrentFilePicker.launch(arrayOf("application/x-bittorrent", "*/*"))
                                },
                                enabled = !isBusy,
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(".torrent")
                            }
                        }
                    }
                }
            }

            if (!statusMessage.isNullOrBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.clearStatusMessage() },
                    ) {
                        Text(
                            text = statusMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
            }

            if (torrents.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.torrent_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.torrent_empty_desc),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(torrents, key = { it.infoHash }) { torrent ->
                    TorrentCard(
                        torrent = torrent,
                        onPause = { viewModel.pause(torrent.infoHash) },
                        onResume = { viewModel.resume(torrent.infoHash) },
                        onToggleSequential = { viewModel.toggleSequential(torrent.infoHash, it) },
                        onDeleteRequest = { deleteCandidate = torrent },
                        onPlayAudio = { fileItem ->
                            val audioList = torrent.audioFiles.filter { it.isPlayableNow }
                            val idx = audioList.indexOfFirst { it.index == fileItem.index }.coerceAtLeast(0)
                            if (audioList.isNotEmpty()) {
                                playAudioFiles(torrent.name, audioList, idx)
                            } else {
                                playAudioFiles(fileItem.name, listOf(fileItem), 0)
                            }
                        },
                        onPlayAllAudio = {
                            val playable = torrent.audioFiles.filter { it.isPlayableNow }
                            if (playable.isNotEmpty()) {
                                playAudioFiles(torrent.name, playable, 0)
                            }
                        },
                        onPlayVideo = { fileItem ->
                            activeVideo = fileItem.name to fileItem.absolutePath
                        },
                    )
                }
            }

            item { Spacer(Modifier.height(32.dp)) }
        }
    }

    activeVideo?.let { (title, path) ->
        TorrentVideoPlayerDialog(
            title = title,
            filePath = path,
            onDismiss = { activeVideo = null },
        )
    }

    deleteCandidate?.let { item ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text(stringResource(R.string.torrent_delete_title)) },
            text = { Text(item.name) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.remove(item.infoHash, deleteFiles = true)
                        deleteCandidate = null
                    },
                ) {
                    Text(stringResource(R.string.torrent_delete_with_files), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            viewModel.remove(item.infoHash, deleteFiles = false)
                            deleteCandidate = null
                        },
                    ) {
                        Text(stringResource(R.string.torrent_delete_keep_files))
                    }
                    TextButton(onClick = { deleteCandidate = null }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                }
            },
        )
    }
}

@Composable
private fun TorrentCard(
    torrent: TorrentItem,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onToggleSequential: (Boolean) -> Unit,
    onDeleteRequest: () -> Unit,
    onPlayAudio: (TorrentFileItem) -> Unit,
    onPlayAllAudio: () -> Unit,
    onPlayVideo: (TorrentFileItem) -> Unit,
) {
    var expanded by remember(torrent.infoHash) { mutableStateOf(torrent.mediaFiles.size <= 4) }

    val stateLabel = when (torrent.state) {
        TorrentState.METADATA -> "Obteniendo metadatos…"
        TorrentState.CHECKING -> "Verificando…"
        TorrentState.DOWNLOADING -> "Descargando"
        TorrentState.PAUSED -> "Pausado"
        TorrentState.FINISHED -> "Completado"
        TorrentState.SEEDING -> "Completado (compartiendo)"
        TorrentState.ERROR -> torrent.errorMessage ?: "Error"
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = torrent.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$stateLabel · ${(torrent.progress * 100).toInt()}% · ${TorrentUtils.formatBytes(torrent.downloadedBytes)} / ${TorrentUtils.formatBytes(torrent.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "↓ ${TorrentUtils.formatSpeed(torrent.downloadRateBytesPerSec)} · ↑ ${TorrentUtils.formatSpeed(torrent.uploadRateBytesPerSec)} · ${torrent.numSeeds} semillas · ${torrent.numPeers} pares",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = if (torrent.isPaused) onResume else onPause) {
                    Icon(
                        imageVector = if (torrent.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = if (torrent.isPaused) "Reanudar" else "Pausar",
                    )
                }
                IconButton(onClick = onDeleteRequest) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = "Eliminar",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }

            LinearProgressIndicator(
                progress = { torrent.progress },
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = torrent.isSequential,
                    onClick = { onToggleSequential(!torrent.isSequential) },
                    label = { Text("Streaming secuencial") },
                )
                val playableAudioCount = torrent.audioFiles.count { it.isPlayableNow }
                if (playableAudioCount > 1) {
                    OutlinedButton(onClick = onPlayAllAudio) {
                        Icon(Icons.Rounded.QueueMusic, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Audio ($playableAudioCount)")
                    }
                }
                Spacer(Modifier.weight(1f))
                if (torrent.mediaFiles.isNotEmpty()) {
                    IconButton(onClick = { expanded = !expanded }) {
                        Icon(
                            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = "Archivos",
                        )
                    }
                }
            }

            AnimatedVisibility(visible = expanded && torrent.mediaFiles.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HorizontalDivider()
                    torrent.mediaFiles.forEach { fileItem ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = fileItem.isPlayableNow) {
                                    when (fileItem.mediaKind) {
                                        TorrentMediaKind.VIDEO -> onPlayVideo(fileItem)
                                        TorrentMediaKind.AUDIO -> onPlayAudio(fileItem)
                                        TorrentMediaKind.OTHER -> Unit
                                    }
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (fileItem.mediaKind == TorrentMediaKind.VIDEO) {
                                    Icons.Rounded.Movie
                                } else {
                                    Icons.Rounded.MusicNote
                                },
                                contentDescription = null,
                                tint = if (fileItem.isPlayableNow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = fileItem.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${(fileItem.progress * 100).toInt()}% · ${TorrentUtils.formatBytes(fileItem.sizeBytes)}" +
                                        if (fileItem.isPlayableNow) " · Listo para reproducir" else " · Almacenando en búfer…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (fileItem.isPlayableNow) {
                                TextButton(
                                    onClick = {
                                        when (fileItem.mediaKind) {
                                            TorrentMediaKind.VIDEO -> onPlayVideo(fileItem)
                                            TorrentMediaKind.AUDIO -> onPlayAudio(fileItem)
                                            TorrentMediaKind.OTHER -> Unit
                                        }
                                    },
                                ) {
                                    Text(if (fileItem.mediaKind == TorrentMediaKind.VIDEO) "Ver" else "Oír")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
