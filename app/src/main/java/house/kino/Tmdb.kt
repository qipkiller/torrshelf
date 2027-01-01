package house.kino

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate

/** A film or series from the TMDB catalogue. */
data class Film(
    val id: Int,
    val tv: Boolean,
    val name: String,
    val original: String,
    val date: String,
    val posterPath: String,
    val backdropPath: String,
    val overview: String,
    val vote: Double,
    val genres: List<Int>,
) {
    val year get() = date.take(4)
    val key get() = "tmdb:$id"
    val rating get() = if (vote > 0) String.format("%.1f", vote) else ""
    fun poster(w: String = "w342") = posterPath.ifEmpty { null }?.let { TMDB_IMG + w + it }
    val backdrop get() = backdropPath.ifEmpty { null }?.let { TMDB_IMG + "w1280" + it }
}

data class FilmInfo(
    val film: Film,
    val genreNames: List<String>,
    val runtime: Int,
    val cast: List<String>,
    val similar: List<Film>,
    val seasons: List<Int>,
)

/** Catalogue filters; empty / 0 = any. */
data class Filters(val genre: Int = 0, val year: String = "", val country: String = "", val rating: Int = 0, val sort: String = "popular")

class TmdbKeyException : Exception("неверный ключ TMDB")

/** Optional TMDB v3 client with the user's own API key. Answers are kept on disk for a few hours. */
object Tmdb {
    @Volatile var key = ""
    @Volatile var cacheDir: File? = null
    val on get() = key.isNotEmpty()

    private const val BASE = "https://api.themoviedb.org/3"
    private const val TTL = 6 * 3600_000L

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 15000
        if (c.responseCode == 401) throw TmdbKeyException()
        if (c.responseCode != 200) throw Exception("TMDB: HTTP ${c.responseCode}")
        return c.inputStream.use { it.readBytes().decodeToString() }
    }

    private fun get(path: String, params: Map<String, String> = emptyMap(), apiKey: String = key): JSONObject {
        val q = (params + ("language" to "ru-RU")).entries.joinToString("&") { "${it.key}=${enc(it.value)}" }
        // The cache file name must not depend on the key.
        val file = cacheDir?.let { File(it, "tmdb-" + (path + "?" + q).hashCode().toUInt().toString(16)) }
        if (file != null && file.exists() && System.currentTimeMillis() - file.lastModified() < TTL && apiKey == key)
            runCatching { return JSONObject(file.readText()) }
        return try {
            val text = fetch("$BASE$path?api_key=${enc(apiKey)}&$q")
            runCatching { file?.writeText(text) }
            JSONObject(text)
        } catch (e: TmdbKeyException) {
            throw e
        } catch (e: Exception) {
            // No network: an old answer is better than an empty screen.
            if (file != null && file.exists()) JSONObject(file.readText()) else throw e
        }
    }

    /** Throws when the key is wrong. */
    fun check(apiKey: String) {
        get("/configuration", apiKey = apiKey)
    }

    private fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k)

    private fun film(o: JSONObject, tv: Boolean): Film {
        val ids = o.optJSONArray("genre_ids")
        return Film(
            id = o.optInt("id"), tv = tv,
            name = o.str(if (tv) "name" else "title"),
            original = o.str(if (tv) "original_name" else "original_title"),
            date = o.str(if (tv) "first_air_date" else "release_date"),
            posterPath = o.str("poster_path"), backdropPath = o.str("backdrop_path"),
            overview = o.str("overview"), vote = o.optDouble("vote_average", 0.0),
            genres = (0 until (ids?.length() ?: 0)).map { ids!!.getInt(it) },
        )
    }

    private fun films(a: JSONArray?, tv: Boolean?): List<Film> = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }
        .mapNotNull { o ->
            val type = o.optString("media_type")
            val isTv = tv ?: when (type) { "tv" -> true; "movie" -> false; else -> return@mapNotNull null }
            film(o, isTv).takeIf { it.posterPath.isNotEmpty() && it.name.isNotEmpty() }
        }

    fun trending(): List<Film> = films(get("/trending/all/week").optJSONArray("results"), null)

    /** Films with a digital release in the last 90 days: those usually have good releases already. */
    fun newMovies(page: Int = 1): List<Film> = films(get("/discover/movie", mapOf(
        "sort_by" to "popularity.desc", "with_release_type" to "4", "region" to "US",
        "release_date.gte" to LocalDate.now().minusDays(90).toString(), "release_date.lte" to LocalDate.now().toString(),
        "vote_count.gte" to "20", "page" to "$page",
    )).optJSONArray("results"), false)

    fun newShows(): List<Film> = films(get("/discover/tv", mapOf(
        "sort_by" to "popularity.desc",
        "first_air_date.gte" to LocalDate.now().minusDays(150).toString(), "first_air_date.lte" to LocalDate.now().toString(),
        "without_genres" to "10763,10764,10766,10767", "vote_count.gte" to "5",
    )).optJSONArray("results"), true)

    fun discover(tv: Boolean, f: Filters, page: Int): List<Film> {
        val date = if (tv) "first_air_date" else "primary_release_date"
        val p = mutableMapOf("page" to "$page")
        p["sort_by"] = when (f.sort) { "new" -> "$date.desc"; "rating" -> "vote_average.desc"; else -> "popularity.desc" }
        p["vote_count.gte"] = when {
            f.sort == "rating" -> "300"
            f.rating > 0 -> "100"
            f.sort == "new" -> "10"
            // Without a floor the popular series are mostly endless daily shows.
            tv -> "100"
            else -> "0"
        }
        // News, reality and talk shows only when asked for.
        if (tv && f.genre == 0) p["without_genres"] = "10763,10764,10767"
        if (f.sort == "new") p["$date.lte"] = LocalDate.now().toString()
        if (f.genre > 0) p["with_genres"] = "${f.genre}"
        if (f.year.isNotEmpty()) {
            if (f.year.endsWith("-е")) {
                val y = f.year.take(4).toInt()
                p["$date.gte"] = "$y-01-01"; p["$date.lte"] = "${y + 9}-12-31"
            } else p[if (tv) "first_air_date_year" else "primary_release_year"] = f.year
        }
        if (f.country.isNotEmpty()) p["with_origin_country"] = f.country
        if (f.rating > 0) p["vote_average.gte"] = "${f.rating}"
        return films(get(if (tv) "/discover/tv" else "/discover/movie", p).optJSONArray("results"), tv)
    }

    fun search(query: String): List<Film> = films(get("/search/multi", mapOf("query" to query)).optJSONArray("results"), null)

    fun genres(tv: Boolean): List<Pair<Int, String>> {
        val a = get(if (tv) "/genre/tv/list" else "/genre/movie/list").getJSONArray("genres")
        return (0 until a.length()).map { a.getJSONObject(it) }
            .map { it.getInt("id") to it.getString("name").replaceFirstChar(Char::uppercase) }
    }

    fun info(id: Int, tv: Boolean): FilmInfo {
        val o = get("/${if (tv) "tv" else "movie"}/$id", mapOf("append_to_response" to "credits,recommendations"))
        fun names(a: JSONArray?, n: Int) = (0 until minOf(a?.length() ?: 0, n)).map { a!!.getJSONObject(it).str("name") }
        val g = o.optJSONArray("genres")
        val seasons = o.optJSONArray("seasons")
        return FilmInfo(
            film = film(o, tv).copy(genres = (0 until (g?.length() ?: 0)).map { g!!.getJSONObject(it).getInt("id") }),
            genreNames = names(g, 4),
            runtime = o.optInt("runtime"),
            cast = names(o.optJSONObject("credits")?.optJSONArray("cast"), 6),
            similar = films(o.optJSONObject("recommendations")?.optJSONArray("results"), tv).take(20),
            seasons = (0 until (seasons?.length() ?: 0)).map { seasons!!.getJSONObject(it) }
                .filter { it.optInt("episode_count") > 0 && it.optInt("season_number") > 0 && it.str("air_date").isNotEmpty() }
                .map { it.getInt("season_number") },
        )
    }
}

/** The same shape Lampa stores in TorrServer, so added torrents get a poster and group by TMDB id. */
fun torrentData(f: Film): String {
    val m = JSONObject().put("id", f.id).put("poster_path", f.posterPath).put("backdrop_path", f.backdropPath)
        .put("overview", f.overview).put("vote_average", f.vote)
    if (f.tv) m.put("name", f.name).put("original_name", f.original).put("first_air_date", f.date)
    else m.put("title", f.name).put("original_title", f.original).put("release_date", f.date)
    return JSONObject().put("movie", m).toString()
}
