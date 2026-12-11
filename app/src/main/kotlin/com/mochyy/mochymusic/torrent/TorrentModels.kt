package com.mochyy.mochymusic.torrent

import java.io.File
import java.net.URLDecoder
import java.util.Locale

enum class TorrentMediaKind {
    AUDIO,
    VIDEO,
    OTHER,
}

enum class TorrentState {
    METADATA,
    CHECKING,
    DOWNLOADING,
    PAUSED,
    FINISHED,
    SEEDING,
    ERROR,
}

data class TorrentFileItem(
    val index: Int,
    val name: String,
    val relativePath: String,
    val absolutePath: String,
    val sizeBytes: Long,
    val downloadedBytes: Long,
    val mediaKind: TorrentMediaKind,
) {
    val progress: Float
        get() = if (sizeBytes <= 0L) 0f else (downloadedBytes.toFloat() / sizeBytes.toFloat()).coerceIn(0f, 1f)

    val isPlayableNow: Boolean
        get() {
            if (mediaKind == TorrentMediaKind.OTHER) return false
            val f = File(absolutePath)
            if (!f.exists() || f.length() <= 0L) return false
            return progress >= 0.99f || downloadedBytes >= 512L * 1024L || (sizeBytes in 1L..512L * 1024L && downloadedBytes >= sizeBytes / 2)
        }
}

data class TorrentItem(
    val infoHash: String,
    val name: String,
    val state: TorrentState,
    val progress: Float,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val downloadRateBytesPerSec: Long,
    val uploadRateBytesPerSec: Long,
    val numSeeds: Int,
    val numPeers: Int,
    val isPaused: Boolean,
    val isSequential: Boolean,
    val saveDir: String,
    val files: List<TorrentFileItem> = emptyList(),
    val errorMessage: String? = null,
) {
    val audioFiles: List<TorrentFileItem>
        get() = files.filter { it.mediaKind == TorrentMediaKind.AUDIO }

    val videoFiles: List<TorrentFileItem>
        get() = files.filter { it.mediaKind == TorrentMediaKind.VIDEO }

    val mediaFiles: List<TorrentFileItem>
        get() = files.filter { it.mediaKind != TorrentMediaKind.OTHER }
}

data class TorrentEngineStats(
    val isRunning: Boolean = false,
    val dhtNodes: Long = 0L,
    val totalDownloadRate: Long = 0L,
    val totalUploadRate: Long = 0L,
    val activeCount: Int = 0,
)

object TorrentUtils {
    private val audioExtensions = setOf(
        "mp3", "flac", "wav", "ogg", "oga", "opus", "m4a", "aac", "alac", "wma", "aiff", "aif", "webm"
    )
    private val videoExtensions = setOf(
        "mp4", "mkv", "mov", "avi", "m4v", "ts", "3gp", "flv", "wmv", "mpeg", "mpg"
    )

    fun isValidMagnet(input: String): Boolean {
        val trimmed = input.trim()
        return trimmed.startsWith("magnet:?", ignoreCase = true) &&
            trimmed.contains("xt=urn:btih:", ignoreCase = true)
    }

    fun extractMagnetName(magnetUri: String): String? {
        val query = magnetUri.substringAfter('?', "")
        if (query.isBlank()) return null
        val dnParam = query.split('&')
            .firstOrNull { it.startsWith("dn=", ignoreCase = true) }
            ?.substringAfter('=')
            ?: return null
        return runCatching { URLDecoder.decode(dnParam, "UTF-8") }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    fun extractMagnetInfoHash(magnetUri: String): String? {
        val query = magnetUri.substringAfter('?', "")
        val xt = query.split('&')
            .firstOrNull { it.startsWith("xt=", ignoreCase = true) }
            ?.substringAfter('=')
            ?: return null
        val decoded = runCatching { URLDecoder.decode(xt, "UTF-8") }.getOrDefault(xt)
        val btih = decoded.substringAfter("urn:btih:", "").takeIf { it.isNotBlank() } ?: return null
        return btih.lowercase(Locale.ROOT)
    }

    fun classifyMedia(fileName: String): TorrentMediaKind {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isEmpty()) return TorrentMediaKind.OTHER
        return when {
            ext in videoExtensions -> TorrentMediaKind.VIDEO
            ext in audioExtensions -> TorrentMediaKind.AUDIO
            else -> TorrentMediaKind.OTHER
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 KB/s"
        return "${formatBytes(bytesPerSec)}/s"
    }
}
