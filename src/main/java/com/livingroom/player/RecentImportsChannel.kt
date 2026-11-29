package com.livingroom.player

import android.content.BroadcastReceiver
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.tv.TvContract
import android.media.tv.TvContract.Channels
import android.media.tv.TvContract.PreviewPrograms
import android.net.Uri
import android.util.Log
import java.util.concurrent.Executors

internal object RecentImportsChannel {
    const val OPEN_LIBRARY = "com.livingroom.player.OPEN_RECENT_IMPORTS"
    const val SCHEME = "stella-preview"
    private const val CHANNEL_KEY = "stella-recent-imports"
    private const val MAX_PROGRAMS = 16
    private const val TAG = "RecentImportsChannel"
    private val writer = Executors.newSingleThreadExecutor()
    private val artwork = Executors.newSingleThreadExecutor()
    private var artworkRunning = false
    private var artworkPending: List<LibraryItem>? = null

    fun schedule(context: Context, prepareArtwork: Boolean = true, complete: () -> Unit = {}) {
        val app = context.applicationContext
        writer.execute {
            try {
                val rows = publishSafely(app)
                if (prepareArtwork && rows != null) {
                    artworkPending = rows.filter { it.videoInfo.poster != null }
                    startArtwork(app)
                }
            } finally {
                complete()
            }
        }
    }

    fun resolve(library: MediaLibrary, uri: Uri): LibraryItem? {
        if (uri.scheme != SCHEME || uri.encodedAuthority != "recent" ||
            uri.query != null || uri.fragment != null || uri.pathSegments.size != 1) return null
        val target = uri.lastPathSegment ?: return null
        if (!target.matches(Regex("[0-9a-f]{64}"))) return null
        return publishedItems(library).firstOrNull { token(it) == target }
    }

    private fun startArtwork(context: Context) {
        if (artworkRunning) return
        val pending = artworkPending ?: return
        artworkPending = null
        if (pending.isEmpty()) return
        artworkRunning = true
        artwork.execute {
            val posters = HomePosters(context)
            val library = MediaLibrary(context)
            val settings = library.tmdbSettings
            val prepared = pending.mapNotNull { item ->
                runCatching { posters.prepare(item, token(item), settings) }.getOrNull()
            }
            writer.execute {
                try {
                    val current = publishedItems(library).associateBy(::token)
                    prepared.filter { image -> current[image.token]?.let(posters::origin) == image.origin }
                        .forEach { image -> runCatching { posters.store(image) } }
                    if (prepared.isNotEmpty()) publishSafely(context)
                } finally {
                    artworkRunning = false
                    startArtwork(context)
                }
            }
        }
    }

    private fun publishSafely(context: Context): List<LibraryItem>? {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            context.packageManager.resolveContentProvider(TvContract.AUTHORITY, 0) == null) return null
        return runCatching { publish(context) }.getOrElse {
            Log.w(TAG, "Unable to synchronize recent imports (${it.javaClass.simpleName})")
            null
        }
    }

    private fun publish(context: Context): List<LibraryItem> {
        val expected = publishedItems(MediaLibrary(context))
        val resolver = context.contentResolver
        val prefs = context.getSharedPreferences("recent_imports_channel", Context.MODE_PRIVATE)
        val posters = HomePosters(context)
        val existingId = channelId(context)
        if (existingId == null && expected.isEmpty()) {
            posters.keepPublished(emptySet(), emptySet())
            return expected
        }

        val id = existingId ?: createChannel(context)
        if (prefs.getLong("logo", -1) != id && writeLogo(context, id)) prefs.edit().putLong("logo", id).apply()
        if (expected.isNotEmpty()) posters.prepareFallback()
        val desired = linkedMapOf<String, ContentValues>()
        expected.forEachIndexed { index, item ->
            val token = token(item)
            desired[token] = program(context, item, token, MAX_PROGRAMS - index, posters.uri(item, token))
        }
        val names = desired.values.mapNotNullTo(mutableSetOf()) {
            Uri.parse(it.getAsString(PreviewPrograms.COLUMN_POSTER_ART_URI)).lastPathSegment
        }
        val tokens = desired.keys.toSet()
        val ops = ArrayList<ContentProviderOperation>()
        resolver.query(TvContract.buildPreviewProgramsUriForChannel(id), programColumns, null, null, null)
            ?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) != context.packageName) continue
                    val uri = TvContract.buildPreviewProgramUri(cursor.getLong(0))
                    val values = desired.remove(cursor.getString(2))
                    if (values == null) {
                        ops += ContentProviderOperation.newDelete(uri).build()
                    } else if (programColumns.drop(2).any { cursor.getString(cursor.getColumnIndexOrThrow(it)) != values.getAsString(it) }) {
                        ops += ContentProviderOperation.newUpdate(uri).withValues(values).build()
                    }
                }
            } ?: error("TvProvider returned no preview program cursor")
        desired.values.forEach { values ->
            values.put(PreviewPrograms.COLUMN_CHANNEL_ID, id)
            ops += ContentProviderOperation.newInsert(PreviewPrograms.CONTENT_URI).withValues(values).build()
        }
        if (ops.isNotEmpty()) {
            val previousNames = posters.publishedNames()
            posters.allowPublished(previousNames + names)
            try {
                resolver.applyBatch(TvContract.AUTHORITY, ops)
            } catch (failure: Exception) {
                posters.allowPublished(previousNames)
                throw failure
            }
        }
        posters.keepPublished(tokens, names)
        if (expected.isNotEmpty() && prefs.getLong("requested", -1) != id) {
            TvContract.requestChannelBrowsable(context, id)
            prefs.edit().putLong("requested", id).apply()
        }
        return expected
    }

    private fun channelId(context: Context): Long? {
        val columns = arrayOf(Channels._ID, Channels.COLUMN_PACKAGE_NAME, Channels.COLUMN_TYPE, Channels.COLUMN_INTERNAL_PROVIDER_ID)
        return context.contentResolver.query(Channels.CONTENT_URI, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == context.packageName && cursor.getString(2) == Channels.TYPE_PREVIEW &&
                    cursor.getString(3) == CHANNEL_KEY) return@use cursor.getLong(0)
            }
            null
        }
    }

    private fun createChannel(context: Context): Long {
        val values = ContentValues().apply {
            put(Channels.COLUMN_TYPE, Channels.TYPE_PREVIEW)
            put(Channels.COLUMN_DISPLAY_NAME, "最近导入")
            put(Channels.COLUMN_INTERNAL_PROVIDER_ID, CHANNEL_KEY)
            put(Channels.COLUMN_APP_LINK_INTENT_URI,
                Intent(OPEN_LIBRARY).setClass(context, LibraryActivity::class.java).toUri(Intent.URI_INTENT_SCHEME))
        }
        val uri = context.contentResolver.insert(Channels.CONTENT_URI, values) ?: error("TvProvider did not create a channel")
        return ContentUris.parseId(uri)
    }

    private fun writeLogo(context: Context, id: Long): Boolean = runCatching {
        val drawable = context.getDrawable(R.drawable.player_banner) ?: return false
        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 56, 256, 200)
        drawable.draw(Canvas(bitmap))
        context.contentResolver.openOutputStream(TvContract.buildChannelLogoUri(id))?.use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        } == true
    }.getOrDefault(false)

    private fun program(context: Context, item: LibraryItem, token: String, weight: Int, poster: Uri): ContentValues {
        val info = item.videoInfo
        val link = Uri.Builder().scheme(SCHEME).authority("recent").appendPath(token).build()
        val launch = Intent(Intent.ACTION_VIEW, link).setClass(context, HomePlaybackActivity::class.java)
        return ContentValues().apply {
            put(PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, token)
            put(PreviewPrograms.COLUMN_TYPE, when (info.kind) {
                VideoKind.MOVIE -> PreviewPrograms.TYPE_MOVIE
                VideoKind.SERIES -> PreviewPrograms.TYPE_TV_EPISODE
                VideoKind.UNKNOWN -> PreviewPrograms.TYPE_CLIP
            })
            put(PreviewPrograms.COLUMN_TITLE, info.title)
            put(PreviewPrograms.COLUMN_SEASON_DISPLAY_NUMBER, info.season?.toString())
            put(PreviewPrograms.COLUMN_EPISODE_DISPLAY_NUMBER, info.episode?.toString())
            put(PreviewPrograms.COLUMN_EPISODE_TITLE, info.episodeTitle)
            put(PreviewPrograms.COLUMN_DURATION_MILLIS, item.duration.takeIf { it > 0 })
            put(PreviewPrograms.COLUMN_WEIGHT, weight)
            put(PreviewPrograms.COLUMN_POSTER_ART_URI, poster.toString())
            put(PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, PreviewPrograms.ASPECT_RATIO_2_3)
            put(PreviewPrograms.COLUMN_INTENT_URI, launch.toUri(Intent.URI_INTENT_SCHEME))
        }
    }

    private fun publishedItems(library: MediaLibrary) = library.recentVideos().take(MAX_PROGRAMS)
    private fun token(item: LibraryItem) = item.id.toByteArray().sha256()

    private val programColumns = arrayOf(
        PreviewPrograms._ID, PreviewPrograms.COLUMN_PACKAGE_NAME, PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID,
        PreviewPrograms.COLUMN_TYPE, PreviewPrograms.COLUMN_TITLE, PreviewPrograms.COLUMN_SEASON_DISPLAY_NUMBER,
        PreviewPrograms.COLUMN_EPISODE_DISPLAY_NUMBER, PreviewPrograms.COLUMN_EPISODE_TITLE,
        PreviewPrograms.COLUMN_DURATION_MILLIS, PreviewPrograms.COLUMN_WEIGHT, PreviewPrograms.COLUMN_POSTER_ART_URI,
        PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, PreviewPrograms.COLUMN_INTENT_URI
    )
}

class RecentImportsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TvContract.ACTION_INITIALIZE_PROGRAMS && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val result = goAsync()
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) LibraryScans.clearLegacySchedules(context)
        RecentImportsChannel.schedule(context, prepareArtwork = false, complete = result::finish)
    }
}
