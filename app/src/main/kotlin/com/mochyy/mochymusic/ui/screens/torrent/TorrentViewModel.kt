package com.mochyy.mochymusic.ui.screens.torrent

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mochyy.mochymusic.torrent.TorrentEngine
import com.mochyy.mochymusic.torrent.TorrentEngineStats
import com.mochyy.mochymusic.torrent.TorrentItem
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class TorrentViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val engine: TorrentEngine,
) : ViewModel() {

    val torrents: StateFlow<List<TorrentItem>> = engine.torrents
    val stats: StateFlow<TorrentEngineStats> = engine.stats

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    init {
        viewModelScope.launch {
            engine.ensureStarted().onFailure { err ->
                _statusMessage.value = "Error al iniciar motor BitTorrent: ${err.message}"
            }
            engine.consumePendingMagnet()?.let { magnet ->
                addMagnet(magnet)
            }
        }
        viewModelScope.launch {
            engine.pendingMagnet.collect { magnet ->
                if (!magnet.isNullOrBlank()) {
                    val consumed = engine.consumePendingMagnet()
                    if (!consumed.isNullOrBlank()) {
                        addMagnet(consumed)
                    }
                }
            }
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun addMagnet(magnetUri: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = engine.addMagnet(magnetUri)
            _isBusy.value = false
            res.onSuccess { name ->
                _statusMessage.value = "Descarga iniciada: $name"
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "No se pudo añadir el enlace magnet"
            }
        }
    }

    fun addTorrentFile(uri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("No se pudo leer el archivo .torrent")
                    engine.addTorrentBytes(bytes, uri.lastPathSegment).getOrThrow()
                }
            }
            _isBusy.value = false
            res.onSuccess { name ->
                _statusMessage.value = "Torrent añadido: $name"
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "Archivo .torrent no válido"
            }
        }
    }

    fun pause(infoHash: String) = engine.pause(infoHash)

    fun resume(infoHash: String) = engine.resume(infoHash)

    fun toggleSequential(infoHash: String, enabled: Boolean) = engine.toggleSequential(infoHash, enabled)

    fun remove(infoHash: String, deleteFiles: Boolean) {
        engine.remove(infoHash, deleteFiles)
        _statusMessage.value = if (deleteFiles) "Torrent y archivos eliminados" else "Torrent quitado de la lista"
    }
}
