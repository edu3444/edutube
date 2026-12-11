package com.mochyy.mochymusic.torrent

import android.content.Context
import android.os.Environment
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.libtorrent4j.AlertListener
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.TorrentAlert
import timber.log.Timber
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TorrentEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val session = SessionManager()
    private val handles = ConcurrentHashMap<String, TorrentHandle>()
    private val magnetNames = ConcurrentHashMap<String, String>()

    private val _torrents = MutableStateFlow<List<TorrentItem>>(emptyList())
    val torrents: StateFlow<List<TorrentItem>> = _torrents.asStateFlow()

    private val _stats = MutableStateFlow(TorrentEngineStats())
    val stats: StateFlow<TorrentEngineStats> = _stats.asStateFlow()

    private val _pendingMagnet = MutableStateFlow<String?>(null)
    val pendingMagnet: StateFlow<String?> = _pendingMagnet.asStateFlow()

    private var pollJob: Job? = null
    private var restored = false
    private val startLock = Any()

    val downloadDir: File
        get() {
            val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            return File(base, "EduTubeTorrents").apply { mkdirs() }
        }

    private val metaDir: File
        get() = File(context.filesDir, "edutube_torrents_meta").apply { mkdirs() }

    private val listener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.ADD_TORRENT.swig(),
            AlertType.METADATA_RECEIVED.swig(),
            AlertType.TORRENT_FINISHED.swig(),
            AlertType.TORRENT_REMOVED.swig(),
            AlertType.TORRENT_PAUSED.swig(),
        )

        override fun alert(alert: Alert<*>) {
            val torrentAlert = alert as? TorrentAlert<*> ?: return
            val handle = runCatching { torrentAlert.handle() }.getOrNull() ?: return
            val hash = runCatching { handle.infoHash().toHex().lowercase(Locale.ROOT) }.getOrNull() ?: return
            when (alert.type()) {
                AlertType.ADD_TORRENT, AlertType.METADATA_RECEIVED -> {
                    if (handle.isValid) {
                        handles[hash] = handle
                        runCatching { handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) }
                    }
                    refreshSnapshot()
                }
                AlertType.TORRENT_REMOVED -> {
                    handles.remove(hash)
                    refreshSnapshot()
                }
                AlertType.TORRENT_FINISHED, AlertType.TORRENT_PAUSED -> {
                    refreshSnapshot()
                }
                else -> Unit
            }
        }
    }

    fun submitExternalMagnet(magnetUri: String) {
        if (TorrentUtils.isValidMagnet(magnetUri)) {
            _pendingMagnet.value = magnetUri.trim()
        }
    }

    fun consumePendingMagnet(): String? {
        val current = _pendingMagnet.value
        _pendingMagnet.value = null
        return current
    }

    suspend fun ensureStarted(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            synchronized(startLock) {
                if (!session.isRunning) {
                    session.addListener(listener)
                    session.start()
                    Timber.i("EduTube TorrentEngine started, saveDir=%s", downloadDir.absolutePath)
                }
            }
            if (!restored) {
                restored = true
                restoreSavedTorrents()
            }
            startPolling()
            refreshSnapshot()
        }.onFailure {
            Timber.e(it, "Failed to start TorrentEngine")
        }
    }

    suspend fun addMagnet(rawMagnet: String): Result<String> = withContext(Dispatchers.IO) {
        val magnet = rawMagnet.trim()
        if (!TorrentUtils.isValidMagnet(magnet)) {
            return@withContext Result.failure(IllegalArgumentException("Enlace magnet no válido"))
        }
        ensureStarted().getOrElse { return@withContext Result.failure(it) }
        runCatching {
            val hashHint = TorrentUtils.extractMagnetInfoHash(magnet)
            val nameHint = TorrentUtils.extractMagnetName(magnet)
            if (hashHint != null && nameHint != null) {
                magnetNames[hashHint] = nameHint
            }
            saveMagnetMetadata(hashHint ?: magnet.hashCode().toString(), magnet)
            session.download(magnet, downloadDir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
            delay(250)
            refreshSnapshot()
            nameHint ?: "Torrent añadido"
        }
    }

    suspend fun addTorrentBytes(bytes: ByteArray, displayName: String? = null): Result<String> = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Archivo .torrent vacío"))
        }
        ensureStarted().getOrElse { return@withContext Result.failure(it) }
        runCatching {
            val ti = TorrentInfo(bytes)
            if (!ti.isValid) {
                error("Archivo .torrent no válido")
            }
            val hash = ti.infoHash().toHex().lowercase(Locale.ROOT)
            val targetMeta = File(metaDir, "$hash.torrent")
            targetMeta.writeBytes(bytes)
            session.download(ti, downloadDir)
            val handle = session.find(ti.infoHash())
            if (handle != null && handle.isValid) {
                handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                handles[hash] = handle
            }
            refreshSnapshot()
            ti.name().takeIf { it.isNotBlank() } ?: displayName ?: "Torrent añadido"
        }
    }

    fun pause(infoHash: String) {
        scope.launch {
            val handle = handles[infoHash.lowercase(Locale.ROOT)] ?: return@launch
            if (handle.isValid) {
                runCatching { handle.pause() }
                refreshSnapshot()
            }
        }
    }

    fun resume(infoHash: String) {
        scope.launch {
            val handle = handles[infoHash.lowercase(Locale.ROOT)] ?: return@launch
            if (handle.isValid) {
                runCatching { handle.resume() }
                refreshSnapshot()
            }
        }
    }

    fun toggleSequential(infoHash: String, enabled: Boolean) {
        scope.launch {
            val handle = handles[infoHash.lowercase(Locale.ROOT)] ?: return@launch
            if (handle.isValid) {
                runCatching {
                    if (enabled) {
                        handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                    } else {
                        handle.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                    }
                }
                refreshSnapshot()
            }
        }
    }

    fun remove(infoHash: String, deleteFiles: Boolean) {
        scope.launch {
            val key = infoHash.lowercase(Locale.ROOT)
            val handle = handles.remove(key)
            deleteMetadataFiles(key)
            if (handle != null && handle.isValid) {
                runCatching {
                    if (deleteFiles) {
                        session.remove(handle, SessionHandle.DELETE_FILES)
                    } else {
                        session.remove(handle)
                    }
                }
            }
            refreshSnapshot()
        }
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive && session.isRunning) {
                refreshSnapshot()
                delay(1000L)
            }
        }
    }

    private fun restoreSavedTorrents() {
        val files = metaDir.listFiles() ?: return
        for (file in files) {
            runCatching {
                when (file.extension.lowercase(Locale.ROOT)) {
                    "magnet" -> {
                        val uri = file.readText().trim()
                        if (TorrentUtils.isValidMagnet(uri)) {
                            val hash = TorrentUtils.extractMagnetInfoHash(uri)
                            val name = TorrentUtils.extractMagnetName(uri)
                            if (hash != null && name != null) magnetNames[hash] = name
                            session.download(uri, downloadDir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
                        }
                    }
                    "torrent" -> {
                        val ti = TorrentInfo(file)
                        if (ti.isValid) {
                            session.download(ti, downloadDir)
                            val handle = session.find(ti.infoHash())
                            if (handle != null && handle.isValid) {
                                handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                                handles[ti.infoHash().toHex().lowercase(Locale.ROOT)] = handle
                            }
                        }
                    }
                }
            }.onFailure {
                Timber.w(it, "Could not restore torrent metadata %s", file.name)
            }
        }
    }

    private fun saveMagnetMetadata(key: String, magnetUri: String) {
        runCatching {
            val safeKey = key.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            File(metaDir, "$safeKey.magnet").writeText(magnetUri)
        }
    }

    private fun deleteMetadataFiles(hash: String) {
        runCatching {
            File(metaDir, "$hash.magnet").delete()
            File(metaDir, "$hash.torrent").delete()
        }
    }

    private fun refreshSnapshot() {
        if (!session.isRunning) {
            _stats.value = TorrentEngineStats(isRunning = false)
            return
        }
        val items = mutableListOf<TorrentItem>()
        val iterator = handles.entries.iterator()
        while (iterator.hasNext()) {
            val (hash, handle) = iterator.next()
            if (!handle.isValid) {
                iterator.remove()
                continue
            }
            val item = runCatching { buildTorrentItem(hash, handle) }.getOrNull()
            if (item != null) {
                items += item
            }
        }
        items.sortByDescending { it.downloadRateBytesPerSec }
        _torrents.value = items
        _stats.value = TorrentEngineStats(
            isRunning = session.isRunning,
            dhtNodes = runCatching { session.dhtNodes() }.getOrDefault(0L),
            totalDownloadRate = runCatching { session.downloadRate() }.getOrDefault(0L),
            totalUploadRate = runCatching { session.uploadRate() }.getOrDefault(0L),
            activeCount = items.count { !it.isPaused && it.state != TorrentState.FINISHED && it.state != TorrentState.SEEDING },
        )
    }

    private fun buildTorrentItem(hash: String, handle: TorrentHandle): TorrentItem {
        val status = handle.status()
        val flags = status.flags()
        val isPaused = flags.and_(TorrentFlags.PAUSED).to_int() != 0
        val isSequential = flags.and_(TorrentFlags.SEQUENTIAL_DOWNLOAD).to_int() != 0
        val error = status.errorCode()?.let { ec ->
            if (ec.isError) ec.message else null
        }

        val state = when {
            error != null -> TorrentState.ERROR
            isPaused -> TorrentState.PAUSED
            status.state() == TorrentStatus.State.DOWNLOADING_METADATA -> TorrentState.METADATA
            status.state() == TorrentStatus.State.CHECKING_FILES ||
                status.state() == TorrentStatus.State.CHECKING_RESUME_DATA -> TorrentState.CHECKING
            status.isSeeding -> TorrentState.SEEDING
            status.isFinished -> TorrentState.FINISHED
            else -> TorrentState.DOWNLOADING
        }

        val ti = runCatching { handle.torrentFile() }.getOrNull()
        val fileProgress = runCatching { handle.fileProgress() }.getOrNull()
        val fileItems = mutableListOf<TorrentFileItem>()
        if (ti != null && ti.isValid) {
            val fs = ti.files()
            val count = fs.numFiles()
            for (i in 0 until count) {
                val relPath = fs.filePath(i)
                val fullFile = File(downloadDir, relPath)
                val fileName = fullFile.name
                val size = fs.fileSize(i)
                val done = if (fileProgress != null && i < fileProgress.size) fileProgress[i] else 0L
                fileItems += TorrentFileItem(
                    index = i,
                    name = fileName,
                    relativePath = relPath,
                    absolutePath = fullFile.absolutePath,
                    sizeBytes = size,
                    downloadedBytes = done,
                    mediaKind = TorrentUtils.classifyMedia(fileName),
                )
            }
        }

        val displayName = status.name().takeIf { !it.isNullOrBlank() }
            ?: ti?.name()?.takeIf { !it.isNullOrBlank() }
            ?: magnetNames[hash]
            ?: "Torrent ${hash.take(8)}"

        return TorrentItem(
            infoHash = hash,
            name = displayName,
            state = state,
            progress = status.progress().coerceIn(0f, 1f),
            downloadedBytes = status.totalDone(),
            totalBytes = status.totalWanted(),
            downloadRateBytesPerSec = status.downloadRate().toLong().coerceAtLeast(0L),
            uploadRateBytesPerSec = status.uploadRate().toLong().coerceAtLeast(0L),
            numSeeds = status.numSeeds(),
            numPeers = status.numPeers(),
            isPaused = isPaused,
            isSequential = isSequential,
            saveDir = downloadDir.absolutePath,
            files = fileItems,
            errorMessage = error,
        )
    }
}
