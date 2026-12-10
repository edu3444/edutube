// AiVoiceRecorder.kt

package com.mochyy.mochymusic.ai

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.coroutineContext

/** a short voice command, recorded as the 16 kHz mono wav whisper wants */
object AiVoiceRecorder {
    const val SampleRate = 16_000

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * Records up to [seconds] of speech and returns a complete wav file, or null when the microphone
     * is unavailable or nothing was captured. It stops on silence at the end so a short command isn't
     * padded with seconds of room tone.
     */
    @SuppressLint("MissingPermission")
    suspend fun recordWav(context: Context, seconds: Int = 8): ByteArray? = withContext(Dispatchers.IO) {
        if (!hasPermission(context)) return@withContext null
        val minBuffer = AudioRecord.getMinBufferSize(
            SampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return@withContext null
        val bufferSize = maxOf(minBuffer, SampleRate / 2 * 2)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize,
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return@withContext null
        }
        val output = ByteArrayOutputStream(SampleRate * seconds)
        val buffer = ByteArray(bufferSize)
        val startedAt = System.currentTimeMillis()
        var voiced = false
        try {
            recorder.startRecording()
            while (coroutineContext.isActive && System.currentTimeMillis() - startedAt < seconds * 1000L) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read <= 0) break
                output.write(buffer, 0, read)
                if (!voiced && loudEnough(buffer, read)) voiced = true
            }
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
        val pcm = output.toByteArray()
        // a second of audio is the shortest thing whisper can read usefully; anything less is a stray tap
        if (!voiced || pcm.size < SampleRate) return@withContext null
        wav(pcm, SampleRate, channels = 1)
    }

    private fun loudEnough(buffer: ByteArray, length: Int): Boolean {
        // 16-bit little endian samples: anything over roughly -40 dBFS counts as speech, not room tone
        var sum = 0.0
        var count = 0
        var i = 0
        while (i + 1 < length) {
            val sample = ((buffer[i].toInt() and 0xFF) or (buffer[i + 1].toInt() shl 8)).toShort().toInt()
            sum += sample.toDouble() * sample
            count++
            i += 2
        }
        if (count == 0) return false
        val rms = kotlin.math.sqrt(sum / count)
        return rms > 600.0
    }

    /** a plain 44-byte pcm wav header, the format every whisper endpoint accepts */
    fun wav(pcm: ByteArray, sampleRate: Int = SampleRate, channels: Int = 1, bits: Int = 16): ByteArray {
        val byteRate = sampleRate * channels * bits / 8
        val blockAlign = channels * bits / 8
        val out = ByteArrayOutputStream(44 + pcm.size)
        fun le32(value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
            out.write((value shr 16) and 0xFF)
            out.write((value shr 24) and 0xFF)
        }
        fun le16(value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
        }
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        le32(36 + pcm.size)
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        out.write("fmt ".toByteArray(Charsets.US_ASCII))
        le32(16)
        le16(1) // pcm
        le16(channels)
        le32(sampleRate)
        le32(byteRate)
        le16(blockAlign)
        le16(bits)
        out.write("data".toByteArray(Charsets.US_ASCII))
        le32(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }
}
