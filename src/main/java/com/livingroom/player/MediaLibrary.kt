package com.livingroom.player

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.CancellationException

internal data class LibraryItem(
    val uri: Uri,
    val name: String,
    val audio: Boolean,
    val duration: Long = 0,
    val artist: String = "",
    val album: String = "",
    val sidecar: Uri? = null,
    val source: String = "",
    val added: Long = 0,
    val localPath: String = "",
    val metadata: VideoMetadata? = null,
    val scanVersion: String? = null
) {
    val id: String get() = uri.toString()
    val videoInfo: VideoMetadata get() = metadata ?: inferVideo(name)
    val caption: String get() = listOf(artist, album).filter { it.isNotBlank() }.joinToString(" · ")
}

private val videoExtensions = setOf("mp4", "m4v", "mkv", "webm", "avi", "ts", "m2ts", "mov", "flv", "mpg", "mpeg", "wmv", "vob", "3gp", "rmvb")
private val audioExtensions = setOf("mp3", "flac", "wav", "aac", "m4a", "alac", "ogg", "oga", "opus", "ape", "wma", "aiff", "mka", "ac3", "dts", "dsf")
internal val subtitleExtensions = setOf("srt", "ass", "ssa", "vtt", "sub", "ttml")

internal fun isAudio(uri: Uri, mime: String? = null): Boolean =
    mime.orEmpty().startsWith("audio/") || uri.lastPathSegment.orEmpty().substringAfterLast('.').lowercase(Locale.ROOT) in audioExtensions

internal fun mediaName(name: String): String = name.substringBeforeLast('.', name)

internal fun formatTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
}

internal class MediaLibrary(private val context: Context) {
    private val resolver = context.contentResolver
    private val local = LocalMediaFiles(context)
    private val prefs = context.getSharedPreferences("media_library", Context.MODE_PRIVATE)
    data class Progress(val time: Long = 0, val length: Long = 0, val played: Long = 0)

    fun sources(): List<String> = strings("sources")

    fun addSource(uri: Uri) {
        synchronized(prefs) {
            val source = uri.toString()
            prefs.edit().putString("sources", JSONArray((sources() + source).distinct()).toString())
                .putLong("sourceRevision/$source", sourceRevision(source) + 1).apply()
        }
    }

    fun removeSource(uri: Uri) {
        synchronized(prefs) {
            val source = uri.toString()
            prefs.edit().putString("sources", JSONArray(sources() - source).toString())
                .putString(INDEX_KEY, encodeIndex(storedIndex().filterNot { it.source == source }))
                .putStringSet(OFFLINE_KEY, offlineSources() - source)
                .putLong("sourceRevision/$source", sourceRevision(source) + 1).apply()
        }
        if (uri.scheme == "content") {
            runCatching { resolver.releasePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    fun offlineSources(): Set<String> = prefs.getStringSet(OFFLINE_KEY, emptySet()).orEmpty()

    fun observe(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(listener)

    fun stopObserving(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(listener)

    fun videoOrder(kind: VideoKind): VideoOrder {
        val stored = prefs.getString("videoOrder/${kind.name}", null)
        return VideoOrder.entries.firstOrNull { it.name == stored } ?: VideoOrder.IMPORTED
    }

    fun saveVideoOrder(kind: VideoKind, order: VideoOrder) {
        prefs.edit().putString("videoOrder/${kind.name}", order.name).apply()
    }

    private fun sourceRevision(source: String) = prefs.getLong("sourceRevision/$source", 0L)

    fun queue(): List<String> = strings("queue")

    fun updateQueue(ids: List<String>, remove: Boolean) {
        synchronized(prefs) {
            val current = queue()
            val next = if (remove) current - ids.toSet() else (current + ids).distinct()
            saveStrings("queue", next)
        }
    }

    fun favorites(): List<String> = strings("musicFavorites")

    fun toggleFavorite(id: String) {
        synchronized(prefs) {
            val current = favorites()
            saveStrings("musicFavorites", if (id in current) current - id else current + id)
        }
    }

    fun musicPlaybackQueue(): List<String> = strings("musicPlaybackQueue")

    fun saveMusicPlaybackQueue(ids: List<String>) = saveStrings("musicPlaybackQueue", ids.distinct())

    fun recentMusic(songs: List<LibraryItem>): List<LibraryItem> = songs.map { it to progress(it.id).played }
        .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }

    fun progress(id: String): Progress {
        val row = json("progress/$id") ?: return Progress()
        return Progress(row.optLong("time"), row.optLong("length"), row.optLong("played"))
    }

    fun saveProgress(item: LibraryItem, time: Long, length: Long, ended: Boolean) {
        if (time < 0 || length <= 0) return
        val row = JSONObject()
            .put("time", if (ended || length - time < 1000) 0 else time)
            .put("length", length)
            .put("played", System.currentTimeMillis())
        // External VIEW URIs may carry a temporary grant. Index discoveries through scanning.
        prefs.edit().putString("progress/${item.id}", row.toString()).apply()
    }

    fun saveLyrics(id: String, uri: Uri) {
        prefs.edit().putString("lyrics/$id", uri.toString()).apply()
    }

    fun lyricsFor(item: LibraryItem): Uri? = prefs.getString("lyrics/${item.id}", null)?.let(Uri::parse)

    fun siblingLyrics(item: LibraryItem): Uri? {
        if (item.uri.scheme == "smb") return item.sidecar ?: findSmbLyrics(context, Uri.parse(item.source), item.uri, item.name)
        val path = item.localPath.ifBlank { item.uri.path.takeIf { item.uri.scheme == "file" }.orEmpty() }
        if (path.isBlank()) return item.sidecar
        val audio = File(path)
        val adjacent = audio.parentFile?.listFiles()?.filter { it.isFile && it.extension.equals("lrc", true) }
            ?.map { it.name to Uri.fromFile(it) }.orEmpty()
        return findSidecar(audio.name, true, adjacent)
            ?: findSidecar(item.name + ".audio", true, adjacent) ?: item.sidecar
    }

    fun saveSubtitle(id: String, uri: Uri) {
        prefs.edit().putString("subtitle/$id", uri.toString()).apply()
    }

    fun subtitleFor(item: LibraryItem): Uri? =
        prefs.getString("subtitle/${item.id}", null)?.let(Uri::parse) ?: item.sidecar

    fun saveCorrection(item: LibraryItem, info: VideoMetadata?) {
        val key = "videoOverride/${item.id}"
        val edit = prefs.edit()
        if (info == null) edit.remove(key) else edit.putString(key, info.toJson().toString())
        edit.apply()
    }

    fun hasCorrection(item: LibraryItem) = prefs.contains("videoOverride/${item.id}")

    var tmdbSettings: TmdbSettings
        get() = synchronized(prefs) {
            TmdbSettings(prefs.getString("tmdbToken", "").orEmpty(),
                prefs.getString("tmdbApiBase", null)?.let(::normalizeTmdbEndpoint) ?: TMDB_API_BASE,
                prefs.getString("tmdbImageBase", null)?.let(::normalizeTmdbEndpoint) ?: TMDB_IMAGE_BASE)
        }
        set(value) = synchronized(prefs) {
            prefs.edit().putString("tmdbToken", value.token)
                .putString("tmdbApiBase", value.apiBase).putString("tmdbImageBase", value.imageBase).apply()
        }

    private fun lookupKey(info: VideoMetadata, prefix: String = "videoLookup/"): String = prefix + listOf(
        info.kind.name, normalizedTitle(info.title), info.year, info.tmdbId, info.imdbId
    ).joinToString("/")

    private fun detailsKey(info: VideoMetadata): String? = info.tmdbId?.takeIf { it > 0 && info.kind != VideoKind.UNKNOWN }
        ?.let { "videoDetails/${info.kind.name}/$it" }

    private fun recognitionHint(item: LibraryItem): VideoMetadata {
        val base = item.videoInfo
        if (base.fromNfo || base.tmdbId != null || base.imdbId != null) return base
        val parsed = inferVideo(item.name)
        val season = parsed.season ?: base.season
        val kind = if (base.kind == VideoKind.UNKNOWN || (parsed.kind == VideoKind.SERIES && parsed.episode != null)) {
            parsed.kind
        } else base.kind
        return base.copy(title = parsed.title.takeUnless { it == item.name } ?: base.title, kind = kind,
            year = (parsed.year ?: base.year).takeUnless { kind == VideoKind.SERIES && (season ?: 1) > 1 },
            season = season, episode = parsed.episode ?: base.episode, imdbId = parsed.imdbId)
    }

    private fun embeddedLookupKey(item: LibraryItem) = item.scanVersion?.let { "videoLookup/embedded/${item.id}/$it" }

    fun enrich(settings: TmdbSettings, retryUnmatched: Boolean, cancelled: () -> Boolean): Boolean {
        val client = TmdbCatalog(settings)
        val until = SystemClock.elapsedRealtime() + 180_000L
        fun stopped() = cancelled() || Thread.currentThread().isInterrupted || tmdbSettings != settings ||
            SystemClock.elapsedRealtime() >= until
        var changed = false
        val videos = storedIndex().filterNot { it.audio }
        val queue = if (retryUnmatched) videos.map { item ->
            val info = resolveMetadata(item).videoInfo
            val priority = when {
                info.kind == VideoKind.UNKNOWN -> 0
                detailsKey(info) == null -> 1
                else -> 2
            }
            item to priority
        }.sortedBy { it.second }.map { it.first } else videos
        val visited = HashSet<String>()
        val needsEmbeddedTitle = mutableListOf<Pair<LibraryItem, VideoMetadata>>()
        for (item in queue) {
            if (stopped()) break
            val manual = correction(item)
            if (manual?.kind == VideoKind.UNKNOWN) continue
            val info = manual ?: recognitionHint(item)
            if (info.imdbId == null && !info.fromNfo && info.year == null && info.kind == VideoKind.UNKNOWN &&
                (normalizedTitle(info.title).length < 3 || cameraFilename.containsMatchIn(item.name))) continue
            try {
                var matched = resolveMetadata(item).videoInfo
                if (detailsKey(matched) == null) {
                    val key = lookupKey(info)
                    val cached = json(key)
                    var found = cached?.optJSONObject("match")?.let(VideoMetadata::decode)
                    val recentMiss = cached?.optInt("matcherVersion") == MATCHER_VERSION && checkedRecently(cached, 86_400_000L)
                    if (found == null && visited.add(key) && (retryUnmatched || !recentMiss)) {
                        found = client.exactMatch(info, ::stopped)
                        if (stopped()) break
                        saveLookup(key, found)
                        changed = changed || found != null
                    }
                    if (stopped()) break
                    if (found == null && manual == null && !info.fromNfo && info.kind != VideoKind.SERIES) {
                        needsEmbeddedTitle += item to info
                    }
                    matched = found ?: continue
                }
                changed = cacheDetails(client, matched, ::stopped) || changed
            } catch (_: Exception) {
                // Leave transport/authentication failures eligible for the next requested scan.
                break
            }
        }
        for ((item, info) in needsEmbeddedTitle) {
            if (stopped()) break
            try {
                val match = matchEmbeddedTitle(client, item, info, ::stopped) ?: continue
                changed = true
                cacheDetails(client, match, ::stopped)
            } catch (_: Exception) {
                break
            }
        }
        return changed
    }

    private fun saveLookup(key: String, match: VideoMetadata?) {
        prefs.edit().putString(key, JSONObject().put("checked", System.currentTimeMillis())
            .put("matcherVersion", MATCHER_VERSION).put("match", match?.toJson()).toString()).apply()
    }

    private fun matchEmbeddedTitle(client: TmdbCatalog, item: LibraryItem, info: VideoMetadata,
                                   stopped: () -> Boolean): VideoMetadata? {
        val key = embeddedLookupKey(item) ?: return null
        if (checkedRecently(json(key), 86_400_000L) || stopped()) return null
        val title = runCatching { embeddedVideoTitle(context, item, stopped) }.getOrNull()
        val tags = title?.let { inferVideo(it) }
        val match = tags?.takeIf { it.kind != VideoKind.SERIES &&
            normalizedTitle(it.title) != normalizedTitle(info.title) }?.let {
            client.exactMatch(info.copy(title = it.title, year = it.year ?: info.year, imdbId = it.imdbId), stopped)
        }
        if (!stopped()) saveLookup(key, match)
        return match.takeUnless { stopped() }
    }

    fun enrichSelected(settings: TmdbSettings, match: VideoMetadata): Boolean =
        tmdbSettings == settings && cacheDetails(TmdbCatalog(settings), match) {
            tmdbSettings != settings || Thread.currentThread().isInterrupted
        }

    private fun cacheDetails(client: TmdbCatalog, match: VideoMetadata, stopped: () -> Boolean): Boolean {
        val key = detailsKey(match) ?: return false
        val cached = json(key)
        val previous = cached?.optJSONObject("metadata")
        val age = if (previous != null) 30 * 86_400_000L else 86_400_000L
        if (stopped() || checkedRecently(cached, age)) return false
        val details = client.details(match.kind, checkNotNull(match.tmdbId))
        if (stopped()) return false
        prefs.edit().putString(key, JSONObject().put("checked", System.currentTimeMillis())
            .put("metadata", details?.toJson() ?: previous).toString()).apply()
        return details?.toJson()?.toString()?.let { it != previous?.toString() } == true
    }

    private fun checkedRecently(cached: JSONObject?, age: Long) =
        cached != null && System.currentTimeMillis() - cached.optLong("checked") in 0 until age

    private fun correction(item: LibraryItem) = json("videoOverride/${item.id}")?.let(VideoMetadata::decode)

    private fun resolveMetadata(item: LibraryItem): LibraryItem {
        if (item.audio) return item
        val manual = correction(item)
        if (manual?.kind == VideoKind.UNKNOWN) return item.copy(metadata = manual)
        val original = item.videoInfo
        val base = manual ?: recognitionHint(item)
        fun cachedMatch(hint: VideoMetadata, prefix: String): VideoMetadata? {
            val match = json(lookupKey(hint, prefix))?.optJSONObject("match")?.let(VideoMetadata::decode)
            if (match != null || manual != null || hint.kind != VideoKind.MOVIE) return match
            val oldKey = lookupKey(hint.copy(kind = VideoKind.UNKNOWN), prefix)
            return json(oldKey)?.optJSONObject("match")?.let(VideoMetadata::decode)?.takeIf { it.kind == VideoKind.MOVIE }
        }
        val canReuseOriginal = manual == null && original != base
        fun originalMatch(prefix: String) = original.takeIf { canReuseOriginal }?.let { cachedMatch(it, prefix) }
            ?.takeIf { base.kind == VideoKind.UNKNOWN || it.kind == base.kind }
        val match = cachedMatch(base, "videoLookup/")
            ?: originalMatch("videoLookup/")
            ?: embeddedLookupKey(item)?.takeIf { manual == null }?.let(::json)?.optJSONObject("match")?.let(VideoMetadata::decode)
        val details = (detailsKey(base) ?: match?.let(::detailsKey))?.let(::json)
            ?.optJSONObject("metadata")?.let(VideoMetadata::decode)
        val tmdb = details?.let { match?.withMatch(it) ?: it } ?: match
        val public = cachedMatch(base, PUBLIC_LOOKUP_PREFIX) ?: originalMatch(PUBLIC_LOOKUP_PREFIX)
        val online = tmdb ?: public
        return item.copy(metadata = online?.let { base.withMatch(it, keepIdentity = manual != null || base.fromNfo) } ?: base)
    }

    fun scan(cancelled: () -> Boolean): Boolean {
        val requests = synchronized(prefs) {
            (builtInSources + sources()).associateWith(::sourceRevision)
        }
        var changed = false
        for ((source, revision) in requests) {
            val previous = storedIndex().filter { it.source == source }
            val incremental = IncrementalScan(previous, cancelled)
            incremental.checkpoint()
            val uri = Uri.parse(source)
            val completeView = source != "Movies/" || hasFullMediaAccess(audio = false)
            val fetched = try {
                when {
                    source in builtInSources -> mediaStore(source == "Music/", source, incremental)
                    uri.scheme == "smb" -> scanSmb(context, uri, incremental)
                    uri.scheme == LocalMediaFiles.SCHEME -> localDirectory(uri, incremental)
                    else -> tree(uri, incremental)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            incremental.checkpoint()
            synchronized(prefs) {
                if (sourceRevision(source) != revision) return@synchronized
                incremental.checkpoint()
                val offline = offlineSources()
                val edit = prefs.edit().putStringSet(OFFLINE_KEY,
                    if (fetched == null) offline + source else offline - source)
                if (fetched != null) {
                    val complete = completeView && (source != "Movies/" || hasFullMediaAccess(audio = false))
                    val confirmed = if (complete) fetched else {
                        val found = fetched.mapTo(HashSet(), LibraryItem::id)
                        fetched + previous.filter { it.id !in found }
                    }
                    val now = System.currentTimeMillis()
                    val snapshot = confirmed.distinctBy(LibraryItem::id).map { item ->
                        val key = "added/${item.id}"
                        val added = prefs.getLong(key, item.added)
                        if (added == 0L) edit.putLong(key, now)
                        item.copy(added = if (added == 0L) now else added)
                    }
                    val all = storedIndex().filterNot { it.source == source } + snapshot
                    val ordered = (builtInSources + sources()).withIndex().associate { it.value to it.index }
                    val updated = encodeIndex(all.sortedBy { ordered[it.source] ?: Int.MAX_VALUE })
                    if (updated != prefs.getString(INDEX_KEY, null)) {
                        edit.putString(INDEX_KEY, updated)
                        changed = true
                    }
                }
                check(edit.commit()) { "无法保存扫描结果" }
            }
            if (fetched != null && Log.isLoggable(SCAN_TAG, Log.DEBUG)) {
                Log.d(SCAN_TAG, "Scan ${uri.scheme ?: "system"}: refreshed=${incremental.refreshed} reused=${incremental.reused}")
            }
        }
        return changed
    }

    fun indexed(): List<LibraryItem> {
        val seen = HashSet<String>()
        val paths = HashSet<String>()
        return storedIndex().filter { seen.add(it.id) && (it.localPath.isEmpty() || paths.add(it.localPath)) }
            .map(::resolveMetadata)
    }

    fun recentVideos(rows: List<LibraryItem> = indexed()): List<LibraryItem> {
        val activeSources = sources().toSet()
        return rows.filter { !it.audio && (it.source == "Movies/" || it.source in activeSources) }
            .sortedByDescending(LibraryItem::added)
    }

    private fun storedIndex(): List<LibraryItem> {
        val rows = array(INDEX_KEY)
        return (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.let(::decode) }
    }

    fun describe(uri: Uri, mime: String?): LibraryItem {
        val path = if (uri.scheme == "file") uri.path?.let { runCatching { File(it).canonicalPath }.getOrNull() } else null
        indexed().firstOrNull { it.uri == uri || it.localPath == path }?.let { return it }
        val name = if (uri.scheme == "content") runCatching {
            resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() else uri.lastPathSegment
        val audio = isAudio(uri, mime) || name.orEmpty().extension() in audioExtensions
        return LibraryItem(uri, mediaName(name ?: "媒体文件"), audio, localPath = path.orEmpty())
    }

    fun sourceAddress(uri: Uri): String = when (uri.scheme) {
        "smb" -> "//${uri.encodedAuthority.orEmpty().substringAfterLast('@')}${uri.path.orEmpty().trimEnd('/')}"
        "content" -> runCatching {
            val tree = DocumentsContract.getTreeDocumentId(uri)
            val volume = tree.substringBefore(':', "").takeUnless { it.isEmpty() || it == "primary" }
            "/" + listOfNotNull(volume, tree.substringAfter(':').trim('/').takeIf(String::isNotEmpty)).joinToString("/")
        }.getOrDefault("授权目录")
        LocalMediaFiles.SCHEME -> "/" + local.label(uri).replace(" / ", "/").trim('/')
        else -> "/" + uri.path.orEmpty().trim('/')
    }

    private fun hasFullMediaAccess(audio: Boolean): Boolean {
        val permission = when {
            Build.VERSION.SDK_INT < 33 -> Manifest.permission.READ_EXTERNAL_STORAGE
            audio -> Manifest.permission.READ_MEDIA_AUDIO
            else -> Manifest.permission.READ_MEDIA_VIDEO
        }
        return Environment.isExternalStorageManager() || context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    fun missingMediaPermissions(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT < 33) {
            if (!hasFullMediaAccess(audio = false)) add(Manifest.permission.READ_EXTERNAL_STORAGE)
        } else {
            if (!hasFullMediaAccess(audio = false)) {
                add(Manifest.permission.READ_MEDIA_VIDEO)
                if (Build.VERSION.SDK_INT >= 34) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            }
            if (!hasFullMediaAccess(audio = true)) add(Manifest.permission.READ_MEDIA_AUDIO)
        }
    }.toTypedArray()

    private fun mediaStore(audio: Boolean, source: String, scan: IncrementalScan): List<LibraryItem> {
        val partialVideoAccess = Build.VERSION.SDK_INT >= 34 && !audio &&
            context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        check(hasFullMediaAccess(audio) || partialVideoAccess) { "媒体访问未授权" }
        check(Environment.getExternalStorageState() in setOf(Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY))
        val table = if (audio) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val columns = mutableListOf("_id", "_display_name", "title", "duration", "relative_path", "generation_modified", "_size", "date_modified")
        if (audio) columns += listOf("artist", "album")
        val volumes = local.volumes()
        val readSidecars = Environment.isExternalStorageManager()
        val companions = mutableMapOf<File, List<ScanFile>>()
        val catalogs = mutableMapOf<File, VideoDirectory>()
        fun entries(folder: File): List<ScanFile> = companions.getOrPut(folder) {
            val dir = local.location(folder)
            if (!readSidecars || dir == null) emptyList() else runCatching {
                local.children(dir, volumes).filter { it.isFile && it.canRead() }.map(ScanFile::local)
            }.getOrDefault(emptyList())
        }
        fun catalog(folder: File): VideoDirectory = catalogs.getOrPut(folder) {
            val parent = folder.parentFile
            val root = volumes.firstOrNull { folder.toPath().startsWith(it.root.toPath()) }?.root
            val parentCatalog = parent?.takeIf { root != null && it.toPath().startsWith(File(root, source).toPath()) }
                ?.let(::catalog)
            VideoDirectory(context, entries(folder), source, folder.name, parentCatalog)
        }
        return query(table, columns.toTypedArray(), "relative_path LIKE ?", arrayOf("$source%")) { cursor ->
            scan.checkpoint()
            val name = cursor.getString(1) ?: "媒体文件"
            val path = local.primaryFile(cursor.getString(4), name, volumes)
            val parent = path?.parentFile
            val nearby = parent?.let(::entries).orEmpty()
            val item = LibraryItem(ContentUris.withAppendedId(table, cursor.getLong(0)),
                cursor.getString(2)?.takeIf { it.isNotBlank() } ?: mediaName(name),
                audio, cursor.getLong(3),
                if (audio) cursor.getString(8).tag() else "",
                if (audio) cursor.getString(9).tag() else "",
                sidecar = findSidecar(name, audio, nearby.map { it.name to it.uri }), source = source, localPath = path?.path.orEmpty())
            val generation = cursor.getLong(5)
            val mediaVersion = if (generation > 0) "store:$generation:${cursor.getLong(6)}:${cursor.getLong(7)}:${item.localPath}"
            else fileVersion(cursor.getLong(6), cursor.getLong(7))
            if (audio) {
                scan.resolve(item, mediaVersion) {
                    if (name.extension() == "flac" && (item.artist.isBlank() || item.album.isBlank())) readFlacTags(item)
                    else item
                }
            } else {
                val directory = parent?.let(::catalog) ?: VideoDirectory(context, nearby, source)
                scan.resolve(item, directory.scanVersion(name, mediaVersion), directory::metadataAvailable) {
                    directory.identify(item, name)
                }
            }
        }
    }

    private fun localDirectory(source: Uri, scan: IncrementalScan): List<LibraryItem> {
        check(Environment.isExternalStorageManager()) { "需要共享存储访问权限" }
        val mounted = local.volumes()
        val folders = ArrayDeque<VideoFolder<Uri>>()
        folders.add(VideoFolder(source, source.lastPathSegment.orEmpty()))
        return buildList {
            while (folders.isNotEmpty()) {
                scan.checkpoint()
                val folder = folders.removeFirst()
                val entries = local.children(folder.address, mounted)
                val files = entries.filter { it.isFile && it.canRead() }.map(ScanFile::local)
                val nearby = files.map { it.name to it.uri }
                val catalog = VideoDirectory(context, files, source.toString(), folder.name, folder.parent)
                for (file in entries) {
                    if (file.isDirectory) {
                        folders.add(VideoFolder(folder.address.buildUpon().appendPath(file.name).build(), file.name, catalog))
                    }
                }
                for ((name, uri, version) in files) {
                    if (!playableExtension(name)) continue
                    val audio = isAudio(uri)
                    val item = LibraryItem(uri, mediaName(name), audio,
                        sidecar = findSidecar(name, audio, nearby), source = source.toString(), localPath = uri.path.orEmpty())
                    add(scan.resolve(item, if (audio) version else catalog.scanVersion(name, version), catalog::metadataAvailable) {
                        if (audio) readAudioTags(item, name) else catalog.identify(item, name)
                    })
                }
            }
        }
    }

    private data class Document(val id: String, val name: String, val mime: String, val version: String?)

    private fun tree(uri: Uri, scan: IncrementalScan): List<LibraryItem> {
        val queue = ArrayDeque<VideoFolder<String>>()
        val visited = HashSet<String>()
        val result = ArrayList<LibraryItem>()
        val root = DocumentsContract.getTreeDocumentId(uri)
        queue.add(VideoFolder(root, root.substringAfterLast('/').substringAfter(':')))
        while (queue.isNotEmpty()) {
            scan.checkpoint()
            val folder = queue.removeFirst()
            val parent = folder.address
            if (!visited.add(parent)) continue
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, parent)
            val documents = query(children, arrayOf("document_id", "_display_name", "mime_type", "_size", "last_modified")) {
                val size = it.getColumnIndex("_size")
                val modified = it.getColumnIndex("last_modified")
                val version = if (size >= 0 && modified >= 0 && !it.isNull(size)) fileVersion(it.getLong(size), it.getLong(modified)) else null
                Document(it.getString(0), it.getString(1).orEmpty(), it.getString(2).orEmpty(), version)
            }
            fun child(id: String) = DocumentsContract.buildDocumentUriUsingTree(uri, id)
            val files = documents.filterNot { it.mime == DocumentsContract.Document.MIME_TYPE_DIR }
                .map { ScanFile(it.name, child(it.id), it.version) }
            val sidecars = files.map { it.name to it.uri }
            val catalog = VideoDirectory(context, files, uri.toString(), folder.name, folder.parent)
            for (document in documents) {
                if (document.mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    queue.add(VideoFolder(document.id, document.name, catalog))
                    continue
                }
                val extension = document.name.extension()
                val audio = document.mime.startsWith("audio/") || extension in audioExtensions
                if (!audio && !document.mime.startsWith("video/") && extension !in videoExtensions) continue
                val item = LibraryItem(child(document.id), mediaName(document.name), audio,
                    sidecar = findSidecar(document.name, audio, sidecars), source = uri.toString())
                result += scan.resolve(item, if (audio) document.version else catalog.scanVersion(document.name, document.version),
                    catalog::metadataAvailable) {
                    if (audio) readAudioTags(item, document.name) else catalog.identify(item, document.name)
                }
            }
        }
        return result
    }

    private fun readAudioTags(item: LibraryItem, filename: String): LibraryItem {
        val fromAndroid = platformAudioTags(item)
        return if (filename.extension() == "flac") readFlacTags(fromAndroid) else fromAndroid
    }

    private fun readFlacTags(item: LibraryItem): LibraryItem = runCatching {
        val comments = resolver.openInputStream(item.uri)?.use(::flacComments).orEmpty()
        item.copy(name = comments["TITLE"] ?: item.name, artist = comments["ARTIST"] ?: item.artist,
            album = comments["ALBUM"] ?: item.album)
    }.getOrDefault(item)

    private fun platformAudioTags(item: LibraryItem): LibraryItem = runCatching {
        android.media.MediaMetadataRetriever().use { tags ->
            tags.setDataSource(context, item.uri)
            item.copy(
                name = tags.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE).tag().ifBlank { item.name },
                artist = tags.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST).tag(),
                album = tags.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM).tag(),
                duration = tags.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            )
        }
    }.getOrDefault(item)

    private fun <T> query(uri: Uri, columns: Array<String>, selection: String? = null, args: Array<String>? = null,
                          row: (android.database.Cursor) -> T): List<T> =
        resolver.query(uri, columns, selection, args, null)?.use { cursor ->
            buildList { while (cursor.moveToNext()) add(row(cursor)) }
        } ?: error("无法读取媒体目录")

    private fun strings(key: String): List<String> = array(key).let { json -> (0 until json.length()).map(json::getString) }
    private fun saveStrings(key: String, values: List<String>) = prefs.edit().putString(key, JSONArray(values).toString()).apply()
    private fun array(key: String): JSONArray = runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrElse { JSONArray() }
    private fun json(key: String): JSONObject? = prefs.getString(key, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
    private fun String?.tag() = this?.takeUnless { it == "<unknown>" }.orEmpty()

    private fun encode(item: LibraryItem) = JSONObject()
        .put("uri", item.id).put("name", item.name).put("audio", item.audio)
        .put("duration", item.duration).put("artist", item.artist).put("album", item.album)
        .put("sidecar", item.sidecar?.toString()).put("source", item.source).put("added", item.added)
        .put("localPath", item.localPath).put("metadata", item.metadata?.toJson()).put("scanVersion", item.scanVersion)

    private fun encodeIndex(items: List<LibraryItem>) = JSONArray(items.map(::encode)).toString()

    private fun decode(row: JSONObject) = LibraryItem(Uri.parse(row.getString("uri")), row.getString("name"), row.optBoolean("audio"),
        row.optLong("duration"), row.optString("artist"), row.optString("album"),
        row.optString("sidecar").takeIf { it.isNotBlank() }?.let(Uri::parse), row.optString("source"), row.optLong("added"),
        row.optString("localPath"), row.optJSONObject("metadata")?.let(VideoMetadata::decode),
        row.optString("scanVersion").takeIf(String::isNotBlank))

    companion object {
        private const val MATCHER_VERSION = 2
        const val PUBLIC_LOOKUP_PREFIX = "publicLookup/"
        const val INDEX_KEY = "index"
        const val OFFLINE_KEY = "scanOffline"
        const val SCAN_TAG = "StellaLibrary"
        val builtInSources = listOf("Movies/", "Music/")
        private val cameraFilename = Regex("(?i)^(?:IMG|VID|PXL|DSC|MVIMG|GOPR|DJI)[ _.-]?[0-9]")
    }
}

internal data class VideoFolder<T>(val address: T, val name: String, val parent: VideoDirectory? = null)

internal fun findSidecar(filename: String, audio: Boolean, nearby: List<Pair<String, Uri>>): Uri? {
    val base = mediaName(filename)
    val extensions = if (audio) setOf("lrc") else subtitleExtensions
    val sameType = nearby.filter { (name, _) -> name.extension() in extensions }
    return sameType.firstOrNull { mediaName(it.first).equals(base, true) }?.second
        ?: if (audio) null else sameType.filter { mediaName(it.first).startsWith("$base.", true) }.minByOrNull { it.first }?.second
}

internal fun String.extension(): String = substringAfterLast('.', "").lowercase(Locale.ROOT)
internal fun playableExtension(name: String): Boolean = name.extension() in videoExtensions || name.extension() in audioExtensions
internal fun adjacentFile(uri: Uri, extension: String): Uri? {
    if (uri.scheme != "file") return null
    val file = File(uri.path ?: return null)
    return File(file.parentFile, mediaName(file.name) + ".$extension").takeIf(File::canRead)?.let(Uri::fromFile)
}
