package com.livingroom.player

import android.content.Context
import android.net.Uri
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.CancellationException

internal enum class VideoKind { UNKNOWN, MOVIE, SERIES }

internal data class CastMember(val name: String, val role: String? = null)

internal fun JSONObject.nonBlankText(key: String): String? =
    if (isNull(key)) null else optString(key).trim().takeIf(String::isNotBlank)

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

internal data class VideoMetadata(
    val title: String,
    val kind: VideoKind = VideoKind.UNKNOWN,
    val year: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    val date: String? = null,
    val rating: Double? = null,
    val ratingSource: String? = null,
    val tmdbId: Int? = null,
    val imdbId: String? = null,
    val poster: Uri? = null,
    val fromNfo: Boolean = false,
    val overview: String? = null,
    val cast: List<CastMember> = emptyList(),
    val genres: List<String> = emptyList(),
    val catalogUrl: String? = null,
    val posterCredit: String? = null
) {
    val seriesKey: String get() = tmdbId?.let { "tmdb:$it" } ?: imdbId?.let { "imdb:$it" }
        ?: "${normalizedTitle(title)}:${year ?: ""}"

    fun withMatch(match: VideoMetadata, keepIdentity: Boolean = fromNfo): VideoMetadata {
        val keepLocalRating = keepIdentity && rating != null
        val replacePoster = match.poster != null && (poster == null || poster.scheme == "https")
        return copy(
            title = if (keepIdentity) title else match.title,
            kind = match.kind,
            year = if (keepIdentity) year ?: match.year else match.year ?: year,
            date = if (keepIdentity) date ?: match.date else match.date ?: date,
            rating = if (keepLocalRating) rating else match.rating ?: rating,
            ratingSource = if (!keepLocalRating && match.rating != null) match.ratingSource else ratingSource,
            tmdbId = match.tmdbId ?: tmdbId,
            imdbId = match.imdbId ?: imdbId,
            poster = if (replacePoster) match.poster else poster,
            posterCredit = if (replacePoster) match.posterCredit else posterCredit,
            overview = overview ?: match.overview,
            cast = cast.ifEmpty { match.cast },
            genres = genres.ifEmpty { match.genres },
            catalogUrl = match.catalogUrl ?: catalogUrl
        )
    }

    fun toJson() = JSONObject()
        .put("title", title).put("kind", kind.name).put("year", year).put("season", season)
        .put("episode", episode).put("episodeTitle", episodeTitle).put("date", date)
        .put("rating", rating).put("ratingSource", ratingSource).put("tmdbId", tmdbId)
        .put("imdbId", imdbId).put("poster", poster?.toString()).put("fromNfo", fromNfo)
        .put("overview", overview).put("genres", JSONArray(genres))
        .put("cast", JSONArray(cast.map { JSONObject().put("name", it.name).put("role", it.role) }))
        .put("catalogUrl", catalogUrl).put("posterCredit", posterCredit)

    companion object {
        fun decode(row: JSONObject): VideoMetadata {
            fun text(key: String) = row.nonBlankText(key)
            fun number(key: String) = row.optInt(key, -1).takeIf { it >= 0 }
            val kind = VideoKind.entries.firstOrNull { it.name == text("kind") } ?: VideoKind.UNKNOWN
            return VideoMetadata(row.getString("title"), kind, number("year"), number("season"),
                number("episode"), text("episodeTitle"), text("date"), row.optDouble("rating").takeIf { it in 0.0..10.0 },
                text("ratingSource"), number("tmdbId"), text("imdbId"), text("poster")?.let(Uri::parse),
                row.optBoolean("fromNfo"), text("overview"), row.optJSONArray("cast").objects().mapNotNull {
                    it.nonBlankText("name")?.let { name -> CastMember(name, it.nonBlankText("role")) }
                }, row.optJSONArray("genres")?.let { genres ->
                    (0 until genres.length()).mapNotNull { genres.optString(it).takeUnless(String::isBlank) }
                }.orEmpty(), text("catalogUrl"), text("posterCredit"))
        }
    }
}

internal fun normalizedTitle(title: String): String = title.lowercase(Locale.ROOT)
    .filter(Char::isLetterOrDigit)

private val yearPattern = Regex("""(?<![\p{L}\p{N}])(?:18|19|20)\d{2}(?![\p{L}\p{N}])""")
private val numberedEpisode = Regex("""(?i)(?<![a-z0-9])S(\d{1,2})[ ._-]*E(\d{1,3})(?!\d)""")
private val chineseSeason = Regex("""第\s*([0-9一二三四五六七八九十两]{1,3})\s*季""")
private val chineseEpisode = Regex("""第\s*(\d{1,3})\s*集""")
private val episodeAfterSeason = Regex("""(?i)^[ ._-]*(?:第\s*|EP?[ ._-]*)?(\d{1,3})(?![a-z0-9])""")
private val releaseTags = Regex("""(?i)(?<![a-z0-9])(?:2160p|1080[pi]|720[pi]|480p|4k|uhd|blu[ ._-]?ray|web[ ._-]?(?:dl|rip)|hdtv|x26[45]|hevc|av1|remux|(?:BD|HD|DVD)(?:rip|[ ._-]*(?:2160[pi]?|1080[pi]?|1280[pi]?|720[pi]?))?)(?![a-z0-9])""")
private val releasePrefix = Regex("""^\s*(?:(?:\[[^\]]+\]|【[^】]+】)[ ._-]*)+""")
private val sitePrefix = Regex("""(?i)^(?:[\p{IsHan}]+[ ._-]*)?\(?(?:[a-z0-9-]+\.)+(?:com|org|net|cc|cn)(?![a-z0-9])\)?[ ._-]*""")
private val editionTag = Regex("""[（(](?:HD)?[高清蓝光美亚]*修复(?:版)?[）)]|[（(](?:国|粤|英|韩|日)语[）)]|(?i)\bCD[1-9]\b""")
private val seasonFolder = Regex("""(?i)^(?:season[ ._-]*|s|第\s*)(\d{1,2})(?:\s*季)?$""")
private val possibleEpisode = Regex("""(?i)(?:^|[ ._\-])(?:EP?[ ._\-]*\d{1,3}|[1-9]\d?x[1-9]\d{0,2})(?=$|[ ._\-])|第[一二三四五六七八九十百]+集|^\d{1,3}$""")
private val extraVideo = Regex("""(?i)(?:^|[ ._\-])(?:sample|trailer|featurette)(?=$|[ ._\-])|预告片|花絮""")
private val namedImdbId = Regex("""(?i)(?<![a-z0-9])tt\d{5,12}(?![a-z0-9])""")
private val movieFolders = setOf("电影", "电影库", "电影片库", "movie", "movies", "film", "films")
private val seriesFolders = setOf("电视剧", "剧集", "电视连续剧", "series", "tv", "tv shows", "tvshows")

internal fun inferVideo(name: String, folder: String = "", showFolder: String = ""): VideoMetadata {
    val cleaned = name.replace(releasePrefix, "").replace(sitePrefix, "").replace(editionTag, " ")
    val seasonLabel = chineseSeason.find(cleaned)
    val seasonTail = seasonLabel?.let { cleaned.substring(it.range.last + 1) }.orEmpty()
    val stdEpisode = numberedEpisode.find(cleaned)
    val cnEpisode = chineseEpisode.find(cleaned)
    val seasonEpisode = episodeAfterSeason.find(seasonTail)
        ?: episodeAfterSeason.find(seasonTail.replaceFirst(Regex("""^[ ._-]*(?:19|20)\d{2}(?=[ ._-])"""), ""))
    val episode = stdEpisode?.groupValues?.get(2)?.toIntOrNull() ?: cnEpisode?.groupValues?.get(1)?.toIntOrNull()
        ?: seasonEpisode?.groupValues?.get(1)?.toIntOrNull()
    val episodeStart = listOfNotNull(seasonLabel?.range?.first, stdEpisode?.range?.first, cnEpisode?.range?.first).minOrNull()
    val year = yearPattern.findAll(cleaned).lastOrNull {
        it.range.first > 0 && (episodeStart == null || it.range.first < episodeStart)
    }
    val release = releaseTags.find(cleaned)
    val imdb = namedImdbId.find(cleaned)
    val idStart = imdb?.range?.first?.takeIf { it > 0 }?.let { start ->
        val prefix = cleaned.take(start)
        prefix.indexOfLast { it == '[' || it == '{' || it == '(' }.takeIf { it >= 0 &&
            prefix.substring(it + 1).matches(Regex("""(?i)\s*(?:imdb(?:id)?[-:]?\s*)?""")) } ?: start
    }
    val titleEnd = listOfNotNull(episodeStart, year?.range?.first, release?.range?.first, idStart)
        .minOrNull() ?: cleaned.length
    val season = stdEpisode?.groupValues?.get(1)?.toIntOrNull()
        ?: seasonLabel?.groupValues?.get(1)?.let(::seasonNumber)
        ?: seasonFolder.matchEntire(folder)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { episode != null }
    val title = cleaned.take(titleEnd).replace(Regex("""[._\s]+"""), " ")
        .trim(' ', '-', '[', '(', '（', '·')
        .ifBlank { if (seasonFolder.matches(folder)) showFolder else folder }
        .ifBlank { name }
    val series = episode != null || seasonLabel != null
    return VideoMetadata(title, if (series) VideoKind.SERIES else VideoKind.UNKNOWN, year?.value?.toInt(),
        season, episode, imdbId = imdb?.value?.lowercase(Locale.ROOT).takeUnless { series })
}

private fun seasonNumber(text: String): Int? {
    text.toIntOrNull()?.let { return it }
    fun digit(value: String) = "一二三四五六七八九".indexOf(value.singleOrNull() ?: ' ').plus(1)
    if (text == "两") return 2
    if ('十' !in text) return digit(text).takeIf { it > 0 }
    val tens = text.substringBefore('十')
    return (if (tens.isEmpty()) 1 else digit(tens)) * 10 + digit(text.substringAfter('十'))
}

internal fun <T> readLibraryCompanion(context: Context, source: String, uri: Uri, consume: (InputStream) -> T): T =
    if (uri.scheme == "smb") readSmbCompanion(context, Uri.parse(source), uri, consume)
    else (context.contentResolver.openInputStream(uri) ?: error("文件不可读")).use(consume)

internal fun InputStream.readLimited(limit: Int): ByteArray {
    val target = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) return target.toByteArray()
        require(count <= limit - target.size()) { "文件太大" }
        target.write(buffer, 0, count)
    }
}

internal class VideoDirectory(
    private val context: Context,
    files: List<ScanFile>,
    private val source: String,
    private val folder: String = "",
    private val parent: VideoDirectory? = null,
    private val readMetadata: (Uri) -> ByteArray = { uri ->
        readLibraryCompanion(context, source, uri) { it.readLimited(256 * 1024) }
    }
) {
    private val filesByName = files.associateBy { it.name.lowercase(Locale.ROOT) }
    private val videoCount = files.count { playableExtension(it.name) && !isAudio(it.uri) }
    private val category: VideoKind? by lazy {
        val internalRoot = source == "Movies/" && parent == null && folder.equals("movies", true)
        val current = folderKind(folder).takeUnless { internalRoot }
        current ?: parent?.category ?: if (parent == null && source != "Movies/") {
            Uri.parse(source).pathSegments.flatMap { it.substringAfter(':').split('/') }.asReversed()
                .firstNotNullOfOrNull(::folderKind)
        } else null
    }
    private var nfoReadable = true
    val metadataAvailable: Boolean get() = nfoReadable && parent?.metadataAvailable != false
    private val showVersion: String? by lazy {
        val inherited = if (parent == null) "" else parent.showVersion
        if (inherited == null) null else version(inherited, file("tvshow.nfo"), image("poster"), image("folder"))
    }
    private val show: VideoMetadata? by lazy {
        val metadata = readNfo(file("tvshow.nfo"))?.takeIf { it.kind == VideoKind.SERIES }
        metadata?.copy(poster = (image("poster") ?: image("folder"))?.uri) ?: parent?.show
    }

    fun scanVersion(filename: String, mediaVersion: String?): String? {
        val inherited = showVersion ?: return null
        if (mediaVersion == null) return null
        val base = mediaName(filename)
        return version("v3/$mediaVersion/$inherited", nfoFile(base), image("$base-poster"), image(base),
            image("poster"), image("folder"))
    }

    fun identify(item: LibraryItem, filename: String): LibraryItem {
        val base = mediaName(filename)
        val inferred = inferVideo(base, folder, parent?.folder.orEmpty())
        val nfo = readNfo(nfoFile(base))
        val series = if (nfo?.kind == VideoKind.MOVIE) null else show
        val inferredKind = if (inferred.kind == VideoKind.UNKNOWN && category == VideoKind.MOVIE &&
            !possibleEpisode.containsMatchIn(base) && !extraVideo.containsMatchIn(base)) VideoKind.MOVIE else inferred.kind
        val kind = nfo?.kind ?: series?.kind ?: inferredKind
        val episodeNfo = nfo?.takeIf { it.kind == VideoKind.SERIES }
        val movieNfo = nfo?.takeIf { it.kind == VideoKind.MOVIE }
        val main = movieNfo ?: series
        val poster = (image("$base-poster") ?: image(base))?.uri ?: series?.poster
            ?: (image("poster") ?: image("folder")).takeIf { videoCount == 1 || kind == VideoKind.SERIES }?.uri
        return item.copy(metadata = inferred.copy(
            title = (main?.title ?: episodeNfo?.title)?.takeIf(String::isNotBlank) ?: inferred.title,
            kind = kind,
            year = main?.year ?: inferred.year,
            season = episodeNfo?.season ?: inferred.season,
            episode = episodeNfo?.episode ?: inferred.episode,
            episodeTitle = episodeNfo?.episodeTitle,
            date = main?.date,
            rating = main?.rating,
            ratingSource = main?.ratingSource,
            tmdbId = main?.tmdbId,
            imdbId = main?.imdbId ?: inferred.imdbId.takeIf { kind != VideoKind.SERIES },
            poster = poster,
            fromNfo = main?.title?.isNotBlank() == true,
            overview = main?.overview,
            cast = main?.cast.orEmpty(),
            genres = main?.genres.orEmpty()
        ))
    }

    private fun nfoFile(base: String) = file("$base.nfo") ?: file("movie.nfo").takeIf { videoCount == 1 }
    private fun file(name: String) = filesByName[name.lowercase(Locale.ROOT)]
    private fun folderKind(name: String) = when (name.trim().lowercase(Locale.ROOT)) {
        in movieFolders -> VideoKind.MOVIE
        in seriesFolders -> VideoKind.SERIES
        else -> if (seasonFolder.matches(name)) VideoKind.SERIES else null
    }
    private fun image(base: String) = listOf("jpg", "jpeg", "png", "webp").firstNotNullOfOrNull { file("$base.$it") }

    private fun version(base: String, vararg files: ScanFile?): String? {
        if (files.any { it != null && it.version == null }) return null
        return "$base/${files.joinToString("/") { it?.let { file -> "${file.uri}:${file.version}" }.orEmpty() }}"
            .toByteArray().sha256()
    }

    private fun readNfo(file: ScanFile?): VideoMetadata? = file?.let {
        val bytes = try {
            readMetadata(it.uri)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            nfoReadable = false
            return null
        }
        runCatching { parseNfo(bytes) }.getOrNull()
    }
}

internal fun parseNfo(data: ByteArray): VideoMetadata? {
    val xml = Xml.newPullParser()
    xml.setInput(data.inputStream(), null)
    val values = mutableMapOf<String, String>()
    val actors = mutableListOf<CastMember>()
    val genres = mutableListOf<String>()
    val actor = mutableMapOf<String, String>()
    val genre = StringBuilder()
    var kind = VideoKind.UNKNOWN
    var path = ""
    var ratingName = ""
    var idType = ""
    var episodeRoot = false
    var preferredRating: String? = null
    var event = xml.nextToken()
    while (event != XmlPullParser.END_DOCUMENT) {
        require(event != XmlPullParser.DOCDECL && xml.depth <= 64) { "NFO 结构不受支持" }
        if (event == XmlPullParser.START_TAG) {
            val tag = xml.name.lowercase(Locale.ROOT)
            if (xml.depth == 1) {
                episodeRoot = tag == "episodedetails"
                kind = when (tag) {
                    "movie" -> VideoKind.MOVIE
                    "tvshow", "episodedetails" -> VideoKind.SERIES
                    else -> return null
                }
            }
            path += "/$tag"
            if (xml.depth == 2 && tag == "actor") actor.clear()
            if (xml.depth == 2 && tag == "genre") genre.clear()
            if (tag == "rating") {
                ratingName = xml.getAttributeValue(null, "name").orEmpty().ifBlank { "NFO" }
                if (xml.getAttributeValue(null, "default").equals("true", true)) preferredRating = ratingName
            }
            if (tag == "uniqueid") idType = xml.getAttributeValue(null, "type").orEmpty().lowercase(Locale.ROOT)
        } else if (event == XmlPullParser.TEXT || event == XmlPullParser.CDSECT || event == XmlPullParser.ENTITY_REF) {
            val text = xml.text.orEmpty()
            val key = when {
                xml.depth == 2 && path.endsWith("/genre") -> {
                    genre.append(text)
                    ""
                }
                xml.depth == 3 && (path.endsWith("/actor/name") || path.endsWith("/actor/role")) -> {
                    val field = path.substringAfterLast('/')
                    actor[field] = actor[field].orEmpty() + text
                    ""
                }
                xml.depth == 2 && path.endsWith("/uniqueid") -> idType
                xml.depth == 2 -> path.substringAfterLast('/')
                path.endsWith("/ratings/rating/value") -> "rating/$ratingName"
                else -> ""
            }
            if (key.isNotBlank()) values[key] = values[key].orEmpty() + text
        } else if (event == XmlPullParser.END_TAG) {
            if (xml.depth == 2 && path.endsWith("/actor") && actors.size < 16) {
                actor["name"]?.trim()?.takeIf(String::isNotBlank)?.let {
                    actors += CastMember(it, actor["role"]?.trim()?.takeIf(String::isNotBlank))
                }
            }
            if (xml.depth == 2 && path.endsWith("/genre") && genres.size < 12) {
                genre.toString().trim().takeIf(String::isNotBlank)?.let(genres::add)
            }
            path = path.substringBeforeLast('/')
        }
        event = xml.nextToken()
    }
    fun value(key: String) = values[key]?.trim()?.takeIf(String::isNotBlank)
    fun score(raw: String?) = raw?.trim()?.toDoubleOrNull()?.takeIf { it in 0.0..10.0 }
    val titledRatings = values.entries.filter { it.key.startsWith("rating/") && score(it.value) != null }
    val titledRating = titledRatings.firstOrNull { it.key == "rating/$preferredRating" } ?: titledRatings.firstOrNull()
    val rating = score(titledRating?.value ?: value("rating"))
    val date = value("premiered") ?: value("aired")
    val title = value(if (episodeRoot) "showtitle" else "title").orEmpty()
    return VideoMetadata(title, kind,
        (value("year")?.toIntOrNull() ?: date?.take(4)?.toIntOrNull())?.takeIf { it in 1800..2100 },
        value("season")?.toIntOrNull()?.takeIf { it in 0..999 },
        value("episode")?.toIntOrNull()?.takeIf { it in 0..9999 },
        episodeTitle = value("title").takeIf { episodeRoot }, date = date, rating = rating,
        ratingSource = rating?.let { titledRating?.key?.substringAfter('/') ?: "NFO" },
        tmdbId = value("tmdb")?.toIntOrNull()?.takeIf { !episodeRoot && it > 0 },
        imdbId = (value("imdb") ?: value("imdbid") ?: value("id"))
            ?.takeIf { !episodeRoot && it.matches(Regex("tt[0-9]{5,12}")) },
        fromNfo = true, overview = (value("plot") ?: value("outline"))?.take(12_000),
        cast = actors.distinct(), genres = genres.distinct()).takeIf { kind != VideoKind.UNKNOWN }
}
