package com.livingroom.player

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class MusicSpectrum(durationMs: Long) {
    private val levels = ByteArray(((durationMs.takeIf { it > 0 } ?: 1_200_000)
        .coerceIn(60_000, 7_200_000) / FRAME_MS + 2).toInt() * LEVEL_COUNT)
    @Volatile private var frameCount = 0
    val isFull get() = frameCount == levels.size / LEVEL_COUNT

    fun append(values: FloatArray) {
        if (isFull) return
        val offset = frameCount * LEVEL_COUNT
        values.forEachIndexed { index, value ->
            levels[offset + index] = (value.coerceIn(0f, 1f) * 255).roundToInt().toByte()
        }
        frameCount++
    }

    fun read(position: Long, output: FloatArray): Boolean {
        val count = frameCount
        val index = (position.coerceAtLeast(0) / FRAME_MS).toInt()
        if (position < 0 || index !in 0 until count) {
            output.fill(0f)
            return false
        }
        val blend = (position % FRAME_MS) / FRAME_MS.toFloat()
        val offset = index * LEVEL_COUNT
        val next = minOf(index + 1, count - 1) * LEVEL_COUNT
        output.indices.forEach { band ->
            val current = levels[offset + band].toInt() and 255
            val following = levels[next + band].toInt() and 255
            output[band] = (current + (following - current) * blend) / 255f
        }
        return true
    }

    companion object {
        const val BAND_COUNT = 12
        const val LEVEL_COUNT = BAND_COUNT + 1
        private const val FRAME_MS = 40L
    }
}

internal fun analyzeMusicSpectrum(context: Context, track: LibraryItem, spectrum: MusicSpectrum) {
    var sampler: SpectrumSampler? = null
    decodeMusicPcm(context, track, { !spectrum.isFull }) { format, buffer ->
        if (sampler == null || sampler?.format !== format) sampler = SpectrumSampler(format, spectrum)
        sampler?.accept(buffer)
    }
}

internal fun decodeMusicPcm(context: Context, track: LibraryItem, keepReading: () -> Boolean,
                            accept: (MediaFormat, ByteBuffer) -> Unit) {
    fun analyze(setSource: (MediaExtractor) -> Unit) {
        val extractor = MediaExtractor()
        try {
            setSource(extractor)
            decodeMusicPcm(extractor, keepReading, accept)
        } finally {
            extractor.release()
        }
    }
    if (track.uri.scheme == "smb") {
        readSmbMediaAt(context, Uri.parse(track.source), track.uri) { size, read ->
            analyze { it.setDataSource(SmbAudioSource(size, read)) }
        }
    } else {
        analyze { it.setDataSource(context, track.uri, null) }
    }
}

private fun decodeMusicPcm(extractor: MediaExtractor, keepReading: () -> Boolean,
                           accept: (MediaFormat, ByteBuffer) -> Unit) {
    val trackIndex = (0 until extractor.trackCount).firstOrNull {
        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
    } ?: error("没有可解码的音频轨")
    val format = extractor.getTrackFormat(trackIndex)
    val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
    extractor.selectTrack(trackIndex)
    if (mime == "audio/raw") {
        val buffer = ByteBuffer.allocateDirect(256 * 1024).order(ByteOrder.nativeOrder())
        while (!Thread.currentThread().isInterrupted && keepReading()) {
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size <= 0) break
            buffer.position(0).limit(size)
            accept(format, buffer)
            extractor.advance()
        }
        return
    }
    val decoder = MediaCodec.createDecoderByType(mime)
    try {
        decoder.configure(format, null, null, 0)
        decoder.start()
        var pcmFormat = format
        val info = MediaCodec.BufferInfo()
        var inputEnded = false
        var idle = 0
        while (!Thread.currentThread().isInterrupted && keepReading()) {
            check(idle < 350) { "音频解码没有响应" }
            if (!inputEnded) {
                val input = decoder.dequeueInputBuffer(2_000)
                if (input >= 0) {
                    val buffer = requireNotNull(decoder.getInputBuffer(input)).apply { clear() }
                    val size = extractor.readSampleData(buffer, 0)
                    if (size >= 0) {
                        decoder.queueInputBuffer(input, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    } else {
                        decoder.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEnded = true
                    }
                }
            }
            val output = decoder.dequeueOutputBuffer(info, 6_000)
            when {
                output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> pcmFormat = decoder.outputFormat
                output >= 0 -> {
                    idle = 0
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        decoder.getOutputBuffer(output)?.let { buffer ->
                            buffer.order(ByteOrder.nativeOrder()).position(info.offset).limit(info.offset + info.size)
                            accept(pcmFormat, buffer)
                        }
                    }
                    decoder.releaseOutputBuffer(output, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
                else -> idle++
            }
        }
    } finally {
        decoder.release()
    }
}

private class SpectrumSampler(val format: MediaFormat, private val spectrum: MusicSpectrum) {
    private val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1)
    private val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
    private val stride = (rate / 12_000).coerceAtLeast(1)
    private val window = FloatArray((rate / (25f * stride)).roundToInt().coerceAtLeast(1))
    private val taper = FloatArray(window.size) { (0.5 - 0.5 * cos(2 * PI * it / window.size)).toFloat() }
    private val coefficients = intArrayOf(60, 95, 150, 230, 350, 550, 800, 1200, 1700, 2400, 3300, 4500).map {
        (2 * cos(2 * PI * minOf(it.toDouble(), rate.toDouble() / stride * .46) * stride / rate)).toFloat()
    }.toFloatArray()
    private val levels = FloatArray(MusicSpectrum.LEVEL_COUNT)
    private val encoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
    private var decimation = 0
    private var samples = 0
    private var energy = 0f

    fun accept(buffer: ByteBuffer) {
        val bytes = pcmSampleBytes(encoding)
        while (buffer.remaining() >= channels * bytes && !spectrum.isFull) {
            if (++decimation < stride) {
                buffer.position(buffer.position() + channels * bytes)
                continue
            }
            decimation = 0
            var mono = 0f
            repeat(minOf(channels, 2)) {
                mono += buffer.readPcmSample(encoding)
            }
            buffer.position(buffer.position() + (channels - minOf(channels, 2)) * bytes)
            mono = (mono / minOf(channels, 2)).coerceIn(-1f, 1f)
            energy += mono * mono
            window[samples] = mono * taper[samples]
            if (++samples == window.size) finishWindow()
        }
    }

    private fun finishWindow() {
        coefficients.forEachIndexed { band, coefficient ->
            var previous = 0f
            var before = 0f
            for (sample in window) {
                val value = sample + coefficient * previous - before
                before = previous
                previous = value
            }
            val power = (previous * previous + before * before - coefficient * previous * before).coerceAtLeast(0f)
            levels[band] = sqrt(sqrt(power) * (3.8f + band * .32f) / window.size)
        }
        levels[MusicSpectrum.BAND_COUNT] = sqrt(energy / window.size) * 2.4f
        spectrum.append(levels)
        samples = 0
        energy = 0f
    }
}

internal fun pcmSampleBytes(encoding: Int) = when (encoding) {
    AudioFormat.ENCODING_PCM_8BIT -> 1
    AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4
    AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
    else -> 2
}

internal fun ByteBuffer.readPcmSample(encoding: Int): Float = when (encoding) {
    AudioFormat.ENCODING_PCM_FLOAT -> float
    AudioFormat.ENCODING_PCM_32BIT -> int / 2_147_483_648f
    AudioFormat.ENCODING_PCM_24BIT_PACKED ->
        ((get().toInt() and 255) or ((get().toInt() and 255) shl 8) or (get().toInt() shl 16)) / 8_388_608f
    AudioFormat.ENCODING_PCM_8BIT -> ((get().toInt() and 255) - 128) / 128f
    else -> short / 32768f
}

private class SmbAudioSource(
    private val length: Long,
    private val read: (Long, ByteArray, Int, Int) -> Int
) : MediaDataSource() {
    private val cache = ByteArray(64 * 1024)
    private var start = -1L
    private var available = 0

    override fun getSize() = length
    override fun close() = Unit

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position >= length) return -1
        if (position < start || position >= start + available) {
            start = position
            available = read(position, cache, 0, minOf(cache.size.toLong(), length - position).toInt())
            if (available <= 0) return -1
        }
        val from = (position - start).toInt()
        val count = minOf(size, available - from)
        cache.copyInto(buffer, offset, from, from + count)
        return count
    }
}
