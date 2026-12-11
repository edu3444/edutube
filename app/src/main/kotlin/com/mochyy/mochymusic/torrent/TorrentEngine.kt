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
import org.libtorrent4j.Sha1Hash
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

    // IMPORTANT: Never cache TorrentHandle from AlertListener across calls!
    // libtorrent4j frees alert-backed C++ torrent_handle memory when alert() returns.
    // We store ONLY 40-char hex info-hashes and resolve fresh Java-owned handles via session.find().
    private val knownHashes = ConcurrentHashMap.newKeySet<String>()
    private val magnetNames = ConcurrentHashMap<String, String>()
    private val sessionLock = Any()

    private val _torrents = MutableStateFlow<List<TorrentItem>>(emptyList())
    val torrents: StateFlow<List<TorrentItem>> = _torrents.asStateFlow()

    private val _stats = MutableStateFlow(TorrentEngineStats())
    val stats: StateFlow<TorrentEngineStats> = _stats.asStateFlow()

    private val _pendingMagnet = MutableStateFlow<String?>(null)
    val pendingMagnet: StateFlow<String?> = _pendingMagnet.asStateFlow()

    private var pollJob: Job? = null
    private var restored = false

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
            // Extract ONLY the immutable hex string while inside alert(); never keep the handle!
            val hash = runCatching {
                val h = torrentAlert.handle()
                if (h != null && h.isValid) h.infoHash().toHex().lowercase(Locale.ROOT) else null
            }.getOrNull() ?: return

            if (hash.length != 40) return

            when (alert.type()) {
                AlertType.ADD_TORRENT, AlertType.METADATA_RECEIVED -> {
                    knownHashes.add(hash)
                    scope.launch {
                        synchronized(sessionLock) {
                            findHandleLocked(hash)?.let { fresh ->
                                runCatching { fresh.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) }
                            }
                        }
                        refreshSnapshot()
                    }
                }
                AlertType.TORRENT_REMOVED -> {
                    knownHashes.remove(hash)
                    scope.launch { refreshSnapshot() }
                }
                AlertType.TORRENT_FINISHED, AlertType.TORRENT_PAUSED -> {
                    scope.launch { refreshSnapshot() }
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
            synchronized(sessionLock) {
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
            synchronized(sessionLock) {
                session.download(magnet, downloadDir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
            }
            if (hashHint != null && hashHint.length == 40) {
                knownHashes.add(hashHint)
            }
            delay(300)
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
            synchronized(sessionLock) {
                session.download(ti, downloadDir)
                knownHashes.add(hash)
                findHandleLocked(hash)?.let { fresh ->
                    runCatching { fresh.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) }
                }
            }
            refreshSnapshot()
            ti.name().takeIf { it.isNotBlank() } ?: displayName ?: "Torrent añadido"
        }
    }

    fun pause(infoHash: String) {
        scope.launch {
            synchronized(sessionLock) {
                findHandleLocked(infoHash)?.let { handle ->
                    runCatching { handle.pause() }
                }
            }
            refreshSnapshot()
        }
    }

    fun resume(infoHash: String) {
        scope.launch {
            synchronized(sessionLock) {
                findHandleLocked(infoHash)?.let { handle ->
                    runCatching { handle.resume() }
                }
            }
            refreshSnapshot()
        }
    }

    fun toggleSequential(infoHash: String, enabled: Boolean) {
        scope.launch {
            synchronized(sessionLock) {
                findHandleLocked(infoHash)?.let { handle ->
                    runCatching {
                        if (enabled) {
                            handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                        } else {
                            handle.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                        }
                    }
                }
            }
            refreshSnapshot()
        }
    }

    fun remove(infoHash: String, deleteFiles: Boolean) {
        scope.launch {
            val key = infoHash.lowercase(Locale.ROOT)
            knownHashes.remove(key)
            deleteMetadataFiles(key)
            synchronized(sessionLock) {
                findHandleLocked(key)?.let { handle ->
                    runCatching {
                        if (deleteFiles) {
                            session.remove(handle, SessionHandle.DELETE_FILES)
                        } else {
                            session.remove(handle)
                        }
                    }
                }
            }
            refreshSnapshot()
        }
    }

    private fun findHandleLocked(hex: String): TorrentHandle? {
        if (!session.isRunning) return null
        val clean = hex.trim().lowercase(Locale.ROOT)
        if (clean.length != 40) return null
        return runCatching {
            val h = session.find(Sha1Hash.parseHex(clean))
            if (h != null && h.isValid && h.inSession()) h else null
        }.getOrNull()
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
                            synchronized(sessionLock) {
                                session.download(uri, downloadDir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
                            }
                            if (hash != null && hash.length == 40) {
                                knownHashes.add(hash)
                            }
                        }
                    }
                    "torrent" -> {
                        val ti = TorrentInfo(file)
                        if (ti.isValid) {
                            val hash = ti.infoHash().toHex().lowercase(Locale.ROOT)
                            synchronized(sessionLock) {
                                session.download(ti, downloadDir)
                                knownHashes.add(hash)
                                findHandleLocked(hash)?.let { fresh ->
                                    runCatching { fresh.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) }
                                }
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
        val items = mutableListOf<TorrentItem>()
        val statsSnapshot: TorrentEngineStats
        synchronized(sessionLock) {
            if (!session.isRunning) {
                _stats.value = TorrentEngineStats(isRunning = false)
                return
            }
            val stale = mutableListOf<String>()
            for (hash in knownHashes) {
                val handle = findHandleLocked(hash)
                if (handle == null) {
                    // Keep hash briefly if it was just added via magnet; drop only if not in session & no meta file
                    if (!File(metaDir, "$hash.magnet").exists() && !File(metaDir, "$hash.torrent").exists()) {
                        stale += hash
                    }
                    continue
                }
                val item = runCatching { buildTorrentItemLocked(hash, handle) }.getOrNull()
                if (item != null) {
                    items += item
                }
            }
            stale.forEach { knownHashes.remove(it) }
            items.sortByDescending { it.downloadRateBytesPerSec }
            statsSnapshot = TorrentEngineStats(
                isRunning = session.isRunning,
                dhtNodes = runCatching { session.dhtNodes() }.getOrDefault(0L),
                totalDownloadRate = runCatching { session.downloadRate() }.getOrDefault(0L),
                totalUploadRate = runCatching { session.uploadRate() }.getOrDefault(0L),
                activeCount = items.count { !it.isPaused && it.state != TorrentState.FINISHED && it.state != TorrentState.SEEDING },
            )
        }
        _torrents.value = items
        _stats.value = statsSnapshot
    }

    private fun buildTorrentItemLocked(hash: String, handle: TorrentHandle): TorrentItem {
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

        val fileItems = mutableListOf<TorrentFileItem>()
        var tiName: String? = null
        if (status.hasMetadata()) {
            val ti = runCatching { handle.torrentFile() }.getOrNull()
            if (ti != null && ti.isValid) {
                tiName = runCatching { ti.name() }.getOrNull()
                val fileProgress = runCatching { handle.fileProgress() }.getOrNull()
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
        }

        val displayName = status.name().takeIf { !it.isNullOrBlank() }
            ?: tiName?.takeIf { it.isNotBlank() }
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
