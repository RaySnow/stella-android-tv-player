package com.livingroom.player

import android.net.Uri
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI

internal const val TMDB_API_BASE = "https://$TMDB_API_HOST/3"
internal const val TMDB_IMAGE_BASE = "https://image.tmdb.org/t/p"
internal const val CATALOG_USER_AGENT = "StellaVideoPlayer/0.1 (Android TV; com.livingroom.player)"

internal data class TmdbSettings(
    val token: String,
    val apiBase: String = TMDB_API_BASE,
    val imageBase: String = TMDB_IMAGE_BASE
)

internal class TmdbApiException(val status: Int) : IOException("TMDB HTTP $status")

internal fun normalizeTmdbEndpoint(value: String): String? {
    val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.host == null || uri.rawUserInfo != null ||
        uri.rawQuery != null || uri.rawFragment != null || uri.port !in -1..65535) return null
    val path = uri.rawPath.orEmpty().trimEnd('/')
    if (!path.matches(Regex("[a-zA-Z0-9._~/-]*")) || path.split('/').any { it == "." || it == ".." }) return null
    return "https://${uri.rawAuthority}$path"
}

internal class TmdbCatalog(private val settings: TmdbSettings) {
    private data class Candidate(val info: VideoMetadata, val originalTitle: String, val votes: Int)

    fun exactMatch(hint: VideoMetadata, stopped: () -> Boolean = { false }): VideoMetadata? {
        val explicit = (hint.tmdbId != null && hint.kind != VideoKind.UNKNOWN) || hint.imdbId != null
        val year = hint.year.takeUnless { hint.kind == VideoKind.SERIES && !hint.fromNfo && (hint.season ?: 1) > 1 }
        val titles = titleVariants(hint.title)
        val names = titles.map(::normalizedTitle).toSet()
        val results = candidates(hint, hint.title, year)
        if (explicit) return results.singleOrNull()?.info
        fun plausible(item: Candidate) = if (year != null) year == item.info.year else item.info.rating != null
        fun exact(items: List<Candidate>) = items.filter {
            plausible(it) && (normalizedTitle(it.info.title) in names || normalizedTitle(it.originalTitle) in names)
        }
        val direct = exact(results)
        if (direct.isNotEmpty()) return direct.singleOrNull()?.info
        val expanded = (results + titles.drop(1).flatMap { title ->
            if (stopped()) emptyList() else candidates(hint, title, year)
        }).distinctBy { it.info.kind to it.info.tmdbId }
        val matches = exact(expanded)
        if (matches.isNotEmpty()) return matches.singleOrNull()?.info

        // TMDB search can find a match by an alias without including that alias in the search result.
        val candidatesForAliases = expanded.filter(::plausible).sortedByDescending { it.votes }.take(5)
        return candidatesForAliases.filter { candidate ->
            if (stopped()) return null
            val info = candidate.info
            val key = if (info.kind == VideoKind.MOVIE) "titles" else "results"
            get("${info.kind.endpoint}/${info.tmdbId}/alternative_titles")?.optJSONArray(key).objects().any {
                it.nonBlankText("title")?.let(::normalizedTitle) in names
            }
        }.singleOrNull()?.info
    }

    private fun titleVariants(title: String): List<String> {
        val parts = bilingualTitle.matchEntire(title)?.groupValues?.drop(1).orEmpty()
        return (listOf(title) + parts).filter { normalizedTitle(it).length >= 2 }.distinctBy(::normalizedTitle)
    }

    fun search(title: String, year: Int?): List<VideoMetadata> {
        val query = normalizedTitle(title)
        return candidates(VideoMetadata(title), title, year)
            .sortedByDescending { normalizedTitle(it.info.title) == query || normalizedTitle(it.originalTitle) == query }
            .take(16).map(Candidate::info)
    }

    fun testPoster(): Uri? = get("movie/11")?.let { candidate(it, VideoKind.MOVIE) }?.info?.poster

    fun details(kind: VideoKind, id: Int): VideoMetadata? {
        require(kind != VideoKind.UNKNOWN && id > 0)
        val credits = if (kind == VideoKind.MOVIE) "credits" else "aggregate_credits"
        val path = "${kind.endpoint}/$id"
        val row = get(path, "append_to_response" to "$credits,external_ids") ?: return null
        val base = candidate(row, kind)?.info?.takeIf { it.tmdbId == id } ?: return null
        val fallback = if (base.overview == null || base.poster == null) {
            try {
                get(path, language = "en-US")?.let { candidate(it, kind)?.info }
            } catch (_: IOException) {
                null
            }
        } else null
        return base.copy(
            poster = base.poster ?: fallback?.poster,
            overview = base.overview ?: fallback?.overview,
            genres = row.optJSONArray("genres").objects().mapNotNull { it.nonBlankText("name") }.distinct().take(12),
            cast = row.optJSONObject(credits)?.optJSONArray("cast").objects().asSequence().mapNotNull { person ->
                val name = person.nonBlankText("name") ?: return@mapNotNull null
                val role = person.nonBlankText("character") ?: person.optJSONArray("roles").objects()
                    .maxByOrNull { it.optInt("episode_count") }?.nonBlankText("character")
                CastMember(name, role)
            }.distinct().take(16).toList(),
            imdbId = (row.nonBlankText("imdb_id") ?: row.optJSONObject("external_ids")?.nonBlankText("imdb_id"))
                ?.takeIf { it.matches(Regex("tt[0-9]{5,12}")) }
        )
    }

    private fun candidates(hint: VideoMetadata, title: String, year: Int?): List<Candidate> {
        val kinds = listOf(VideoKind.MOVIE, VideoKind.SERIES).filter { hint.kind == VideoKind.UNKNOWN || hint.kind == it }
        return when {
            hint.tmdbId != null && kinds.size == 1 -> {
                val kind = kinds.single()
                listOfNotNull(get("${kind.endpoint}/${hint.tmdbId}")?.let { candidate(it, kind) })
            }
            hint.imdbId != null -> {
                val result = get("find/${hint.imdbId}", "external_source" to "imdb_id")
                kinds.flatMap { rows(result?.optJSONArray("${it.endpoint}_results"), it) }
            }
            normalizedTitle(title).length >= 2 -> kinds.flatMap { kind ->
                val params = mutableListOf("query" to title, "include_adult" to "false")
                if (year != null) params += (if (kind == VideoKind.MOVIE) "primary_release_year" else "first_air_date_year") to year.toString()
                rows(get("search/${kind.endpoint}", *params.toTypedArray())?.optJSONArray("results"), kind)
            }
            else -> emptyList()
        }.distinctBy { it.info.kind to it.info.tmdbId }
    }

    private fun rows(array: JSONArray?, kind: VideoKind): List<Candidate> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let { row -> candidate(row, kind) } }
    }

    private fun candidate(row: JSONObject, kind: VideoKind): Candidate? {
        val movie = kind == VideoKind.MOVIE
        val title = row.nonBlankText(if (movie) "title" else "name") ?: return null
        val id = row.optInt("id").takeIf { it > 0 } ?: return null
        val date = row.nonBlankText(if (movie) "release_date" else "first_air_date")
        val rating = row.optDouble("vote_average").takeIf { row.optInt("vote_count") > 0 && it in 0.0..10.0 }
        val posterPath = row.optString("poster_path").takeIf { it.matches(Regex("/[a-zA-Z0-9_-]+\\.(?:jpg|png)")) }
        val original = row.optString(if (movie) "original_title" else "original_name")
        val info = VideoMetadata(title, kind, date?.take(4)?.toIntOrNull(), date = date,
            rating = rating, ratingSource = rating?.let { "TMDB" }, tmdbId = id,
            poster = posterPath?.let { Uri.parse("$TMDB_IMAGE_BASE/w500$it") },
            overview = row.nonBlankText("overview")?.take(12_000))
        return Candidate(info, original, row.optInt("vote_count"))
    }

    private fun get(path: String, vararg params: Pair<String, String>, language: String = "zh-CN"): JSONObject? {
        val uri = Uri.parse("${settings.apiBase}/$path").buildUpon().appendQueryParameter("language", language)
        for ((key, value) in params) uri.appendQueryParameter(key, value)
        val request = Request.Builder().url(uri.build().toString())
            .header("Authorization", "Bearer ${settings.token}")
            .header("Accept", "application/json")
            .header("User-Agent", CATALOG_USER_AGENT)
            .build()
        return TmdbHttp.execute(request).use { response ->
            when (response.code) {
                200 -> JSONObject(response.body.byteStream().readLimited(2 * 1024 * 1024).toString(Charsets.UTF_8))
                404 -> null
                else -> throw TmdbApiException(response.code)
            }
        }
    }

    private val VideoKind.endpoint: String get() = if (this == VideoKind.MOVIE) "movie" else "tv"

    private companion object {
        val bilingualTitle = Regex("""^([\p{IsHan}][^A-Za-z]*?)\s+([A-Za-z][A-Za-z0-9].+)$""")
    }
}
