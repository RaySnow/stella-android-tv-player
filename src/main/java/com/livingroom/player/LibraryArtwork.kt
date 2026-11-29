package com.livingroom.player

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.inspector.frame.FrameExtractor
import java.util.concurrent.Executors

@OptIn(UnstableApi::class)
internal class LibraryArtwork(private val context: Context, private val loadVideoFrames: Boolean = true,
                              private val tmdbSettings: () -> TmdbSettings) {
    private data class Request(val item: LibraryItem, val views: MutableList<ImageView>)
    private data class Extraction(val request: Request, val extractor: FrameExtractor, val timeout: Runnable)

    private val handler = Handler(Looper.getMainLooper())
    private val thumbnails = LruCache<String, Bitmap>(32)
    private val posters = LruCache<String, Bitmap>(24)
    private val posterWorker = Executors.newSingleThreadExecutor()
    private val posterRequests = mutableMapOf<String, MutableList<Pair<LibraryItem, ImageView>>>()
    private val pending = linkedMapOf<String, Request>()
    private var active: Extraction? = null
    private var closed = false

    fun load(item: LibraryItem, view: ImageView) {
        val poster = item.videoInfo.poster
        if (poster == null) {
            loadFrame(item, view)
            return
        }
        val key = "${item.source}/$poster"
        posters.get(key)?.let { view.setImageBitmap(it); return }
        val queued = posterRequests[key]
        if (queued != null) {
            queued += item to view
            return
        }
        posterRequests[key] = mutableListOf(item to view)
        posterWorker.execute {
            val image = runCatching { readVideoPoster(context, item.source, poster, tmdbSettings()) }.getOrNull()
            handler.post {
                if (closed) return@post
                if (image != null) posters.put(key, image)
                for ((media, target) in posterRequests.remove(key).orEmpty()) {
                    if (!target.isAttachedToWindow) continue
                    if (image != null) target.setImageBitmap(image) else loadFrame(media, target)
                }
            }
        }
    }

    private fun loadFrame(item: LibraryItem, view: ImageView) {
        if (!loadVideoFrames || item.uri.scheme !in listOf("content", "file")) return
        thumbnails.get(item.id)?.let { view.setImageBitmap(it); return }
        pending.getOrPut(item.id) { Request(item, mutableListOf()) }.views += view
        startNext()
    }

    private fun startNext() {
        if (closed || active != null) return
        // The ROCK 5B firmware's system thumbnail retriever can terminate its media
        // service. Decode a frame through Media3 instead, independently of playback.
        while (pending.isNotEmpty()) {
            val request = pending.values.first()
            if (request.views.none { it.isAttachedToWindow }) {
                pending.remove(request.item.id)
                continue
            }
            val extractor = runCatching {
                FrameExtractor.Builder(context, MediaItem.fromUri(request.item.uri))
                    .setSeekParameters(SeekParameters.CLOSEST_SYNC)
                    .setEffects(listOf(Presentation.createForHeight(360)))
                    .build()
            }.getOrNull()
            if (extractor == null) {
                pending.remove(request.item.id)
                continue
            }
            val timeout = Runnable { active?.takeIf { it.extractor === extractor }?.let { finish(it, null) } }
            val extraction = Extraction(request, extractor, timeout)
            active = extraction
            handler.postDelayed(timeout, 7_000)
            val result = runCatching {
                if (request.item.duration > 0) extractor.getFrame(request.item.duration / 3) else extractor.thumbnail
            }.getOrNull()
            if (result == null) {
                finish(extraction, null)
                return
            }
            result.addListener({
                if (active === extraction) finish(extraction, runCatching { result.get().bitmap }.getOrNull())
            }, context.mainExecutor)
            return
        }
    }

    private fun finish(extraction: Extraction, bitmap: Bitmap?) {
        active = null
        handler.removeCallbacks(extraction.timeout)
        runCatching(extraction.extractor::close)
        val (item, views) = extraction.request
        pending.remove(item.id)
        if (bitmap != null) {
            thumbnails.put(item.id, bitmap)
            views.filter { it.isAttachedToWindow }.forEach { it.setImageBitmap(bitmap) }
        }
        startNext()
    }

    fun close() {
        closed = true
        active?.let { extraction ->
            handler.removeCallbacks(extraction.timeout)
            runCatching(extraction.extractor::close)
        }
        active = null
        pending.clear()
        posterWorker.shutdownNow()
        posterRequests.clear()
        posters.evictAll()
        thumbnails.evictAll()
    }
}
