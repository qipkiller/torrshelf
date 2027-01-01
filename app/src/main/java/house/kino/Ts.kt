package house.kino

import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Current TorrServer: base URL like http://192.168.1.10:8090, optional basic auth. Set from Prefs. */
object Ts {
    @Volatile var base = ""
    @Volatile var user = ""
    @Volatile var pass = ""
}

class AuthException : Exception("Нужен логин и пароль")

private fun open(path: String, connect: Int, read: Int): HttpURLConnection {
    val c = URL(Ts.base + path).openConnection() as HttpURLConnection
    c.connectTimeout = connect
    c.readTimeout = read
    if (Ts.user.isNotEmpty()) {
        val tok = android.util.Base64.encodeToString("${Ts.user}:${Ts.pass}".toByteArray(), android.util.Base64.NO_WRAP)
        c.setRequestProperty("Authorization", "Basic $tok")
    }
    return c
}

private fun HttpURLConnection.text(): String {
    if (responseCode == 401) throw AuthException()
    return inputStream.use { it.readBytes().decodeToString() }
}
const val TMDB_IMG = "https://image.tmdb.org/t/p/"

/** One torrent (magnet) in TorrServer. */
data class Version(
    val hash: String,
    val title: String,
    val size: Long,
    val time: Long,
    val poster: String?,
    val quality: String,
    val rank: Int,
)

/** One film / series: all torrents that point to the same TMDB id or the same name. */
data class Group(
    val key: String,
    val name: String,
    val year: String,
    val poster: String?,
    val backdrop: String?,
    val overview: String,
    val rating: String,
    val isTv: Boolean,
    val versions: List<Version>,
) {
    val latest get() = versions.maxOfOrNull { it.time } ?: 0L
}

data class VFile(val id: Int, val path: String, val size: Long) {
    val name get() = path.substringAfterLast('/')
}

private fun post(path: String, body: String, timeout: Int = 20000): String {
    val c = open(path, 5000, timeout)
    c.requestMethod = "POST"
    c.doOutput = true
    c.outputStream.use { it.write(body.toByteArray()) }
    return c.text()
}

private fun get(path: String, timeout: Int = 45000): String = open(path, 5000, timeout).text()

/** Adds a magnet or .torrent link to TorrServer's library and returns its infohash. */
fun addTorrent(link: String, title: String, film: Film? = null): String {
    val body = JSONObject().put("action", "add").put("link", link).put("title", title).put("save_to_db", true)
    if (film != null) body.put("poster", film.poster() ?: "").put("category", if (film.tv) "tv" else "movie").put("data", torrentData(film))
    return JSONObject(post("/torrents", body.toString(), 60_000)).optString("hash")
        .ifEmpty { throw Exception("TorrServer не принял раздачу") }
}

/** Raw torrent list JSON (cached by the caller for offline start). */
fun loadListJson(): String = post("/torrents", """{"action":"list"}""")

private val VIDEO = Regex("""\.(mkv|mp4|avi|m4v|mov|ts|m2ts|webm|wmv|mpg|mpeg)$""", RegexOption.IGNORE_CASE)

fun cleanTitle(t: String) = t.removePrefix("[LAMPA]").trim()

private fun shortName(t: String): String {
    val first = cleanTitle(t).split(" / ").first()
    return first.replace(Regex("""\s*[(\[].*$"""), "").trim().ifEmpty { cleanTitle(t) }
}

/** Lower case, ё→е, punctuation to spaces: "Человек-паук: Новый день" -> "человек паук новый день". */
// Accents on Latin letters are dropped: trackers write "Eşref" as "Esref". Cyrillic "й" and "ё" stay as they are.
private val ACCENTS = Regex("""(?<=[a-z])\p{Mn}+""")

fun normName(s: String) = Normalizer.normalize(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(ACCENTS, ""), Normalizer.Form.NFC)
    .replace('ё', 'е').replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

/** All names of a release title: the "A / B / C" part before "(" or "[", up to a bare year; season / episode parts dropped. */
fun altNames(title: String): Set<String> {
    val head = cleanTitle(title).split(Regex("""\s[(\[]""")).first()
    return head.split(" / ").takeWhile { !it.trim().matches(Regex("""\d{4}(-\d{4})?""")) }
        .filterNot { Regex("""(?i)сезон|серии|season""").containsMatchIn(it) }
        .map(::normName).filter { it.isNotEmpty() }.toSet()
}

/** Short quality label from a release title, plus a rank to sort versions (higher = better picture). */
fun quality(title: String, size: Long): Pair<String, Int> {
    val t = title.lowercase()
    val parts = mutableListOf<String>()
    var rank = 0
    // First, so that a cinema copy is seen before anything else.
    val cam = camKind(title)
    if (cam != null) parts += cam else if (hallSound(title)) parts += "Звук из зала"
    when {
        "2160p" in t || "4k" in t || "uhd" in t -> { parts += "4K"; rank += 400 }
        "1080p" in t || "1080i" in t -> { parts += "1080p"; rank += 300 }
        "720p" in t -> { parts += "720p"; rank += 200 }
        else -> rank += 100
    }
    if ("dolby vision" in t || Regex("""\bdv\b""").containsMatchIn(t)) parts += "DV"
    else if (Regex("""\bhdr(10)?(?![a-z])""").containsMatchIn(t)) parts += "HDR"
    when {
        "remux" in t -> { parts += "Remux"; rank += 30 }
        "web-dl" in t || "webdl" in t -> { parts += "WEB-DL"; rank += 20 }
        "bdrip" in t || "blu-ray" in t || "bluray" in t -> { parts += "BDRip"; rank += 10 }
        "hdrip" in t || "dvdrip" in t -> parts += "Rip"
    }
    Regex("""(\d+\s*(-|–)\s*\d+\s*сезон[ыа]?|сезон:?\s*\d+|\d+\s*сезон)""").find(t)?.let { parts += it.value.replace(Regex("""\s+"""), " ") }
    parts += gb(size)
    if (cam != null) rank = 0
    return parts.joinToString(" · ") to rank
}

fun gb(n: Long) = if (n <= 0) "" else String.format("%.1f ГБ", n / 1073741824.0)

fun parseGroups(json: String): List<Group> {
    val arr = JSONArray(json)
    class Raw(val key: String, val name: String, val v: Version, val movie: JSONObject?, val cat: String)
    val raws = (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        val title = o.optString("title")
        val size = o.optString("torrent_size").toLongOrNull() ?: 0L
        val movie = runCatching { JSONObject(o.optString("data").ifEmpty { "{}" }).optJSONObject("movie") }.getOrNull()
        val id = movie?.optInt("id", 0) ?: 0
        val name = movie?.optString("title")?.ifEmpty { null } ?: movie?.optString("name")?.ifEmpty { null } ?: shortName(title)
        val (q, r) = quality(title, size)
        Raw(
            key = if (id > 0) "tmdb:$id" else "t:" + shortName(title).lowercase(),
            name = name,
            v = Version(o.optString("hash"), title, size, o.optString("timestamp").toLongOrNull() ?: 0L,
                o.optString("poster").ifEmpty { null }, q, r),
            movie = movie,
            cat = o.optString("category"),
        )
    }
    // Torrents added without Lampa have no TMDB id. Attach them to a TMDB group of the same film when one of their
    // names (Russian / original, "A / B" in the title) and the year match, so "300 спартанцев" is one poster.
    val index = HashMap<String, MutableList<Pair<String, String>>>() // name -> (tmdb key, year)
    raws.filter { it.key.startsWith("tmdb:") }.forEach { r ->
        val m = r.movie
        val y = (m?.optString("release_date")?.ifEmpty { null } ?: m?.optString("first_air_date") ?: "").take(4)
        val ns = altNames(r.v.title) + listOf("title", "original_title", "name", "original_name")
            .mapNotNull { k -> m?.optString(k)?.let(::normName)?.ifEmpty { null } }
        ns.forEach { n -> index.getOrPut(n) { mutableListOf() }.let { l -> if (l.none { it.first == r.key }) l += r.key to y } }
    }
    fun attach(r: Raw): String {
        if (r.key.startsWith("tmdb:")) return r.key
        val y = Regex("""\b(19|20)\d{2}\b""").find(cleanTitle(r.v.title))?.value?.toInt()
        val hits = altNames(r.v.title).flatMap { index[it].orEmpty() }.distinctBy { it.first }
            .filter { (_, ty) -> y == null || ty.toIntOrNull()?.let { kotlin.math.abs(it - y) <= 1 } != false }
        return hits.singleOrNull()?.first ?: r.key
    }
    return raws.groupBy { attach(it) }.map { (key, list) ->
        val m = list.firstNotNullOfOrNull { it.movie }
        val firstTitle = cleanTitle(list.first().v.title)
        val year = (m?.optString("release_date")?.ifEmpty { null } ?: m?.optString("first_air_date")?.ifEmpty { null })?.take(4)
            ?: Regex("""\b(19|20)\d{2}\b""").find(firstTitle)?.value ?: ""
        val isTv = list.any { it.cat == "tv" } || m?.has("first_air_date") == true || m?.has("number_of_seasons") == true ||
            list.any { Regex("""сезон|серии|s\d\d""", RegexOption.IGNORE_CASE).containsMatchIn(it.v.title) }
        val poster = m?.optString("poster_path")?.ifEmpty { null }?.let { TMDB_IMG + "w342" + it } ?: list.firstNotNullOfOrNull { it.v.poster }
        val backdrop = m?.optString("backdrop_path")?.ifEmpty { null }?.let { TMDB_IMG + "w1280" + it }
        val rating = m?.optDouble("vote_average", 0.0)?.takeIf { it > 0 }?.let { String.format("%.1f", it) } ?: ""
        Group(key, list.firstOrNull { it.movie != null }?.name ?: list.first().name, year, poster, backdrop, m?.optString("overview") ?: "", rating, isTv,
            list.map { it.v }.sortedWith(compareByDescending<Version> { it.rank }.thenBy { it.size }))
    }.sortedByDescending { it.latest }
}

/** Loads the torrent in TorrServer (if idle) and returns its video files. */
fun loadFiles(hash: String): List<VFile> {
    val o = JSONObject(get("/stream?link=$hash&stat"))
    val fs = o.optJSONArray("file_stats") ?: return emptyList()
    return (0 until fs.length()).map { fs.getJSONObject(it) }
        .map { VFile(it.optInt("id"), it.optString("path"), it.optLong("length")) }
        .filter { VIDEO.containsMatchIn(it.path) }
}

fun loadViewed(hash: String): Set<Int> = runCatching {
    val a = JSONArray(post("/viewed", """{"action":"list","hash":"$hash"}"""))
    (0 until a.length()).map { a.getJSONObject(it).optInt("file_index") }.toSet()
}.getOrDefault(emptySet())

fun setViewed(hash: String, index: Int) {
    runCatching { post("/viewed", """{"action":"set","hash":"$hash","file_index":$index}""") }
}

/** Stream URL for an external player; basic auth goes into the URL because players cannot ask for it. */
fun streamUrl(hash: String, f: VFile): String {
    val base = if (Ts.user.isEmpty()) Ts.base else Ts.base.replaceFirst("://",
        "://" + URLEncoder.encode(Ts.user, "UTF-8") + ":" + URLEncoder.encode(Ts.pass, "UTF-8") + "@")
    return "$base/stream/" + URLEncoder.encode(f.name, "UTF-8").replace("+", "%20") + "?link=$hash&index=${f.id}&play"
}
