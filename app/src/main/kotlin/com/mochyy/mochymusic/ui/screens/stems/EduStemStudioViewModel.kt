package com.mochyy.mochymusic.ui.screens.stems

import androidx.lifecycle.ViewModel
import com.mochyy.mochymusic.stems.EduStemEngine
import com.mochyy.mochymusic.stems.EduStemState
import com.mochyy.mochymusic.stems.StemChannel
import com.mochyy.mochymusic.stems.StemMixPreset
import com.mochyy.mochymusic.stems.StemProcessingBackend
import com.mochyy.mochymusic.stems.StemQuickMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import javax.inject.Inject

@HiltViewModel
class EduStemStudioViewModel @Inject constructor(
    private val engine: EduStemEngine,
) : ViewModel() {

    val state: StateFlow<EduStemState> = engine.state

    fun setStemGain(channel: StemChannel, value: Float) = engine.setStemGain(channel, value)
    fun toggleSolo(channel: StemChannel) = engine.toggleSolo(channel)
    fun applyQuickMode(mode: StemQuickMode) = engine.applyQuickMode(mode)
    fun resetMix() = engine.resetMix()
    fun setPitchSemitones(semitones: Int) = engine.setPitchSemitones(semitones)
    fun setPlaybackSpeed(speed: Float) = engine.setPlaybackSpeed(speed)
    fun setLoopStart(ms: Long) = engine.setLoopStart(ms)
    fun setLoopEnd(ms: Long) = engine.setLoopEnd(ms)
    fun toggleLoop(enabled: Boolean) = engine.toggleLoop(enabled)
    fun clearLoop() = engine.clearLoop()
    fun saveCustomPreset(name: String) = engine.saveCustomPreset(name)
    fun applyPreset(preset: StemMixPreset) = engine.applyPreset(preset)
    fun setBackend(backend: StemProcessingBackend, url: String? = null) = engine.setBackend(backend, url)
    fun startWavExport(trackTitle: String): File = engine.startWavExport(trackTitle)
    fun stopWavExport(): File? = engine.stopWavExport()
    fun meterSnapshot(): FloatArray = engine.meterSnapshot()
}
