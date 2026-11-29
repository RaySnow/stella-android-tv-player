package com.livingroom.player

import android.content.Context
import android.media.AudioFormat
import android.media.MediaFormat
import android.os.StatFs
import android.provider.OpenableColumns
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import kotlin.math.roundToInt

/** The cache stores original L/R and synchronized isolated vocal L/R in one PCM stream. */
internal class KaraokeCache(private val context: Context) {
    private val folder = File(context.cacheDir, "karaoke-v1")

    fun hasPreparedMix(track: LibraryItem): Boolean = resultFile(track).length() > WAV_HEADER

    fun prepare(track: LibraryItem, status: (String) -> Unit): File {
        check(folder.isDirectory || folder.mkdirs())
        val result = resultFile(track)
        if (result.length() > WAV_HEADER) return result.apply { setLastModified(System.currentTimeMillis()) }
        evictOldTracks()
        val pcm = File.createTempFile("decode-", ".pcm", folder)
        val pending = File.createTempFile("mix-", ".part", folder)
        try {
            status("正在读取歌曲…")
            decode(track, pcm)
            require(pcm.length() > 0) { "歌曲没有可用的音频" }
            check(StatFs(folder.path).availableBytes > pcm.length() * 2 + RESERVE) { "存储空间不足" }
            status("正在分离人声 0%")
            KaraokeSeparator(openModel()).use { separator -> separate(pcm, pending, separator, status) }
            check(!Thread.currentThread().isInterrupted)
            check(pending.renameTo(result)) { "无法保存伴奏缓存" }
            return result
        } finally {
            pcm.delete()
            pending.delete()
        }
    }

    private fun resultFile(track: LibraryItem) = File(folder, "${fingerprint(track)}.wav")

    private fun fingerprint(track: LibraryItem): String {
        val file = (track.localPath.ifEmpty { track.uri.path.orEmpty() }).takeIf { track.uri.scheme == "file" || track.localPath.isNotEmpty() }
            ?.let(::File)
        val length = if (file?.isFile == true) file.length() else if (track.uri.scheme == "content") runCatching {
            context.contentResolver.query(track.uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) it.getLong(0) else 0L
            }
        }.getOrNull() else null
        val key = listOf(track.id, track.scanVersion, track.added, track.duration, length, file?.lastModified()).joinToString("\n")
        return MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).hex()
    }

    private fun openModel(): ByteBuffer = context.assets.openFd(MODEL_ASSET).use { asset ->
        asset.createInputStream().use { input ->
            input.channel.map(FileChannel.MapMode.READ_ONLY, asset.startOffset, asset.length)
        }
    }

    private fun decode(track: LibraryItem, target: File) {
        DataOutputStream(target.outputStream().buffered()).use { output ->
            var writer: ResamplePcm? = null
            var currentFormat: MediaFormat? = null
            decodeMusicPcm(context, track, { true }) { format, samples ->
                if (format !== currentFormat) {
                    check(currentFormat == null) { "歌曲中途切换了音频格式" }
                    currentFormat = format
                    writer = ResamplePcm(format, output)
                }
                requireNotNull(writer).write(samples)
            }
            check(!Thread.currentThread().isInterrupted)
        }
    }

    private fun separate(pcm: File, target: File, separator: KaraokeSeparator, status: (String) -> Unit) {
        val total = pcm.length() / 4
        require(total * 8 <= Int.MAX_VALUE - WAV_HEADER) { "音频太长，无法创建伴奏缓存" }
        val input = FloatArray(KaraokeSeparator.INPUT_FRAMES * 2)
        val vocals = FloatArray(input.size)
        val bytes = ByteArray(input.size * 2)
        val source = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val output = ByteBuffer.allocate(CHUNK * 8).order(ByteOrder.LITTLE_ENDIAN)
        val tail = FloatArray(OVERLAP * 2)
        var position = 0L
        var lastProgress = -1
        RandomAccessFile(pcm, "r").use { raw ->
            target.outputStream().buffered().use { dest ->
                dest.write(waveHeader((total * 8).toInt()))
                while (position < total) {
                    check(!Thread.currentThread().isInterrupted)
                    val start = position - CONTEXT
                    val first = maxOf(0, -start).toInt()
                    val frames = minOf(KaraokeSeparator.INPUT_FRAMES - first.toLong(), total - maxOf(0, start)).toInt()
                    raw.seek(maxOf(0, start) * 4)
                    raw.readFully(bytes, 0, frames * 4)
                    input.fill(0f)
                    source.rewind()
                    for (sample in first * 2 until (first + frames) * 2) input[sample] = source.short / 32768f
                    separator.vocals(input, vocals)
                    val count = minOf(CHUNK.toLong(), total - position).toInt()
                    val write = if (position + count == total) count else count - OVERLAP
                    output.clear()
                    for (frame in 0 until write) {
                        val sample = (CONTEXT + frame) * 2
                        output.putShort(toPcm16(input[sample])).putShort(toPcm16(input[sample + 1]))
                        for (channel in 0..1) {
                            val current = vocals[sample + channel]
                            val value = if (position > 0 && frame < OVERLAP) {
                                val fraction = (frame + 1f) / (OVERLAP + 1)
                                tail[frame * 2 + channel] * (1f - fraction) + current * fraction
                            } else current
                            output.putShort(toPcm16(value))
                        }
                    }
                    dest.write(output.array(), 0, output.position())
                    if (write < count) vocals.copyInto(tail, 0, (CONTEXT + write) * 2, (CONTEXT + count) * 2)
                    position += write
                    val percent = (position * 100 / total).toInt()
                    if (percent != lastProgress) {
                        lastProgress = percent
                        status("正在分离人声 $percent%")
                    }
                }
            }
        }
    }

    private fun evictOldTracks() {
        val tracks = folder.listFiles { file -> file.name.endsWith(".wav") }.orEmpty().sortedBy(File::lastModified)
        var size = tracks.sumOf(File::length)
        for (file in tracks) {
            if (size <= CACHE_BUDGET && StatFs(folder.path).availableBytes >= RESERVE * 3) break
            val length = file.length()
            if (file.delete()) size -= length
        }
    }

    private class ResamplePcm(format: MediaFormat, private val output: DataOutputStream) {
        private val sourceRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        private val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        private val encoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        private val sampleBytes = pcmSampleBytes(encoding)
        private var index = 0L
        private var next = 0L
        private var prevLeft = 0f
        private var prevRight = 0f

        init {
            require(sourceRate > 0 && channels > 0)
            if (channels > 2) throw UnsupportedOperationException("唱歌模式支持单声道和立体声歌曲。")
        }

        fun write(buffer: ByteBuffer) {
            while (buffer.remaining() >= channels * sampleBytes) {
                val first = buffer.readPcmSample(encoding)
                val right = if (channels > 1) buffer.readPcmSample(encoding) else first
                val end = index * KaraokeSeparator.SAMPLE_RATE
                while (next <= end) {
                    val blend = 1f - (end - next) / KaraokeSeparator.SAMPLE_RATE.toFloat()
                    output.writeShort(java.lang.Short.reverseBytes(toPcm16(prevLeft + (first - prevLeft) * blend)).toInt())
                    output.writeShort(java.lang.Short.reverseBytes(toPcm16(prevRight + (right - prevRight) * blend)).toInt())
                    next += sourceRate
                }
                prevLeft = first
                prevRight = right
                index++
            }
        }
    }

    companion object {
        // Model published at https://github.com/k2-fsa/sherpa-onnx/releases/tag/source-separation-models
        private const val MODEL_ASSET = "karaoke/UVR_MDXNET_9482.onnx"
        private const val WAV_HEADER = 44
        private const val CONTEXT = 8192
        private const val OVERLAP = 2048
        private const val CHUNK = KaraokeSeparator.INPUT_FRAMES - 2 * CONTEXT
        private const val CACHE_BUDGET = 384L * 1024 * 1024
        private const val RESERVE = 32L * 1024 * 1024

        private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
        private fun toPcm16(value: Float): Short = if (value.isFinite())
            (value.coerceIn(-1f, 1f) * 32768).roundToInt().coerceIn(-32768, 32767).toShort() else 0

        private fun waveHeader(bytes: Int): ByteArray = ByteBuffer.allocate(WAV_HEADER).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(bytes + 36).put("WAVEfmt ".toByteArray())
            putInt(16).putShort(1).putShort(4).putInt(KaraokeSeparator.SAMPLE_RATE)
            putInt(KaraokeSeparator.SAMPLE_RATE * 8).putShort(8).putShort(16)
            put("data".toByteArray()).putInt(bytes)
        }.array()
    }
}
