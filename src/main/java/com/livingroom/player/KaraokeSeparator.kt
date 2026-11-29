package com.livingroom.player

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** UVR MDX-Net uses a centered STFT with stereo real/imaginary planes in NCHW order. */
internal class KaraokeSeparator(model: ByteBuffer) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads((Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4))
        options.setInterOpNumThreads(1)
        environment.createSession(model, options)
    }
    private val spectrum = ByteBuffer.allocateDirect(4 * BINS * FRAMES * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val real = FloatArray(FFT)
    private val imaginary = FloatArray(FFT)
    private val hann = FloatArray(FFT) { (.5 - .5 * cos(2 * PI * it / FFT)).toFloat() }
    private val reverse = IntArray(FFT) { Integer.reverse(it) ushr (32 - Integer.numberOfTrailingZeros(FFT)) }
    private val twiddleReal = FloatArray(FFT / 2) { cos(2 * PI * it / FFT).toFloat() }
    private val twiddleImag = FloatArray(FFT / 2) { sin(2 * PI * it / FFT).toFloat() }
    private val normalizer = FloatArray(INPUT_FRAMES)

    fun vocals(mix: FloatArray, output: FloatArray) {
        require(mix.size == INPUT_FRAMES * 2 && output.size == mix.size)
        repeat(2) { channel -> encode(mix, channel) }
        spectrum.rewind()
        output.fill(0f)
        normalizer.fill(0f)
        OnnxTensor.createTensor(environment, spectrum, longArrayOf(1, 4, BINS.toLong(), FRAMES.toLong())).use { tensor ->
            session.run(mapOf("input" to tensor)).use { result ->
                val prediction = (result[0] as OnnxTensor).floatBuffer
                repeat(2) { channel -> decode(prediction, output, channel) }
            }
        }
        normalizer.forEachIndexed { frame, weight ->
            if (weight > 0f) {
                output[frame * 2] /= weight
                output[frame * 2 + 1] /= weight
            }
        }
    }

    private fun encode(mix: FloatArray, channel: Int) {
        val base = channel * 2 * BINS * FRAMES
        repeat(FRAMES) { frame ->
            val start = frame * HOP - FFT / 2
            repeat(FFT) { i ->
                val source = start + i
                real[i] = if (source in 0 until INPUT_FRAMES) mix[source * 2 + channel] * hann[i] else 0f
                imaginary[i] = 0f
            }
            transform(inverse = false)
            repeat(BINS) { bin ->
                val index = base + bin * FRAMES + frame
                spectrum.put(index, real[bin])
                spectrum.put(index + BINS * FRAMES, imaginary[bin])
            }
        }
    }

    private fun decode(prediction: FloatBuffer, output: FloatArray, channel: Int) {
        val base = channel * 2 * BINS * FRAMES
        repeat(FRAMES) { frame ->
            repeat(BINS) { bin ->
                val index = base + bin * FRAMES + frame
                real[bin] = prediction.get(index)
                imaginary[bin] = prediction.get(index + BINS * FRAMES)
            }
            imaginary[0] = 0f
            real[BINS] = 0f
            imaginary[BINS] = 0f
            for (bin in 1 until BINS) {
                real[FFT - bin] = real[bin]
                imaginary[FFT - bin] = -imaginary[bin]
            }
            transform(inverse = true)
            val start = frame * HOP - FFT / 2
            val first = maxOf(0, -start)
            val end = minOf(FFT, INPUT_FRAMES - start)
            for (i in first until end) {
                val destination = start + i
                output[destination * 2 + channel] += real[i] * hann[i] / FFT
                if (channel == 0) normalizer[destination] += hann[i] * hann[i]
            }
        }
    }

    private fun transform(inverse: Boolean) {
        for (i in 0 until FFT) {
            val j = reverse[i]
            if (i >= j) continue
            var value = real[i]
            real[i] = real[j]
            real[j] = value
            value = imaginary[i]
            imaginary[i] = imaginary[j]
            imaginary[j] = value
        }
        var span = 2
        while (span <= FFT) {
            val half = span / 2
            val stride = FFT / span
            for (start in 0 until FFT step span) {
                for (offset in 0 until half) {
                    val left = start + offset
                    val right = left + half
                    val cosine = twiddleReal[offset * stride]
                    val sine = twiddleImag[offset * stride] * if (inverse) 1f else -1f
                    val x = real[right] * cosine - imaginary[right] * sine
                    val y = real[right] * sine + imaginary[right] * cosine
                    real[right] = real[left] - x
                    imaginary[right] = imaginary[left] - y
                    real[left] += x
                    imaginary[left] += y
                }
            }
            span *= 2
        }
    }

    override fun close() = session.close()

    companion object {
        const val SAMPLE_RATE = 44_100
        private const val FFT = 4096
        private const val HOP = 1024
        private const val BINS = FFT / 2
        private const val FRAMES = 256
        const val INPUT_FRAMES = (FRAMES - 1) * HOP
    }
}
