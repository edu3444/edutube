package com.mochyy.mochymusic.stems

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lock-free WAV writer: the audio render thread only pushes pre-sized PCM chunks into a bounded
 * queue (never blocks, never touches disk), while a background IO thread flushes them to WAV.
 */
class EduStemWavRecorder(private val outputFile: File) {
    private val queue = ArrayBlockingQueue<ByteArray>(128)
    private val running = AtomicBoolean(true)
    @Volatile private var sampleRate = 44100
    @Volatile private var channels = 2
    private var totalAudioBytes = 0L

    private val writerThread = Thread({
        runCatching {
            RandomAccessFile(outputFile, "rw").use { raf ->
                raf.setLength(0)
                // Reserve 44-byte WAV header
                raf.write(ByteArray(44))
                while (running.get() || queue.isNotEmpty()) {
                    val chunk = queue.poll()
                    if (chunk != null) {
                        raf.write(chunk)
                        totalAudioBytes += chunk.size
                    } else {
                        Thread.sleep(10)
                    }
                }
                writeWavHeader(raf, sampleRate, channels, totalAudioBytes)
            }
        }
    }, "EduStemWavWriter").apply { start() }

    fun configure(sr: Int, ch: Int) {
        if (sr > 0) sampleRate = sr
        if (ch > 0) channels = ch
    }

    /** Non-blocking push from audio thread: drops frame rather than blocking audio render thread. */
    fun offerPcm16(pcm: ShortArray, sampleCount: Int) {
        if (!running.get() || sampleCount <= 0) return
        val bytes = ByteArray(sampleCount * 2)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            bb.putShort(pcm[i])
        }
        queue.offer(bytes)
    }

    fun finish(): File? {
        running.set(false)
        runCatching { writerThread.join(2000L) }
        return if (outputFile.exists() && outputFile.length() > 44L) outputFile else null
    }

    private fun writeWavHeader(raf: RandomAccessFile, sr: Int, ch: Int, dataSize: Long) {
        val byteRate = sr * ch * 2
        val blockAlign = (ch * 2).toShort()
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt((36L + dataSize).toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM chunk size
        header.putShort(1) // PCM format
        header.putShort(ch.toShort())
        header.putInt(sr)
        header.putInt(byteRate)
        header.putShort(blockAlign)
        header.putShort(16) // 16-bit
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize.toInt())
        raf.seek(0)
        raf.write(header.array())
    }
}
