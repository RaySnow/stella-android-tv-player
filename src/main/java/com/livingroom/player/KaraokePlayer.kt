package com.livingroom.player

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

@UnstableApi
internal class KaraokePlayer(context: Context, initialVolume: Int) {
    private val mixer = VocalMixer(initialVolume)
    private val renderers = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(mixer)).build()
    }
    val player: ExoPlayer = ExoPlayer.Builder(context, renderers).build().apply {
        setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
    }

    fun setVocalVolume(value: Int) { mixer.volume = value }
}

@UnstableApi
internal class VocalMixer(initialVolume: Int) : BaseAudioProcessor() {
    @Volatile var volume = initialVolume
    private var attenuation = (100 - initialVolume) / 100f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.channelCount != 4 || inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, C.ENCODING_PCM_16BIT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        inputBuffer.order(ByteOrder.nativeOrder())
        check(inputBuffer.remaining() % 8 == 0)
        val output = replaceOutputBuffer(inputBuffer.remaining() / 2)
        val target = (100 - volume) / 100f
        while (inputBuffer.hasRemaining()) {
            val left = inputBuffer.short.toInt()
            val right = inputBuffer.short.toInt()
            // Smooth a change over a few milliseconds to avoid clicks.
            attenuation += (target - attenuation).coerceIn(-.004f, .004f)
            output.putShort(mix(left, inputBuffer.short.toInt(), attenuation))
            output.putShort(mix(right, inputBuffer.short.toInt(), attenuation))
        }
        output.flip()
    }

    private fun mix(original: Int, vocal: Int, attenuation: Float) =
        (original - vocal * attenuation).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
}
