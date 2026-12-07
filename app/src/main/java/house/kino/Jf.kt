package house.kino

import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder

/**
 * Optional Jellyfin: plays files that are already on disk (direct stream, no transcoding) in the same external player.
 * Login is Quick Connect only (a code approved from another Jellyfin client), so nothing is typed on the TV.
 * Files are matched by file name (mount paths differ between setups, names do not), films also by TMDB id.
 */
data class JfConf(val url: String, val token: String, val userId: String, val userName: String = "", val server: String = "")

class JfAuthException : Exception("Jellyfin: вход устарел, войди заново")
class JfQuickConnectOff : Exception("В Jellyfin выключен Quick Connect")

/** A film or a series in Jellyfin. [names] are normalised (title and original title), [added] is epoch seconds. */
data class JfItem(val id: String, val tv: Boolean, val name: String, val year: String, val tmdb: String?, val overview: String,
                  val rating: String, val added: Long, val names: Set<String>)

/** One episode of a Jellyfin series. */
data class JfEpisode(val id: String, val name: String, val season: Int?, val number: Int?, val played: Boolean)

/**
 * What the Jellyfin library holds: items by lower-case file name (id, full path), by TMDB id (films and series),
 * and the films / series themselves ([items]) for matching by name and year and for the "На диске" row.
 */
class JfLib(val byFile: Map<String, List<Pair<String, String>>>, val movieByTmdb: Map<String, String>, val seriesTmdb: Set<String>,
            val items: List<JfItem> = emptyList()) {
    /**
     * The Jellyfin film / series of a TorrServer group: by TMDB id, else by one of the release names plus the year
     * (±1, release years differ between sources). Torrents added without Lampa have no TMDB id, and a film downloaded
     * elsewhere is a different torrent, so the name is the only link. Ambiguous = null.
     */
    fun match(g: Group): JfItem? {
        if (g.key.startsWith("jf:")) return items.firstOrNull { "jf:" + it.id == g.key }
        val pool = items.filter { it.tv == g.isTv }
        g.key.removePrefix("tmdb:").takeIf { g.key.startsWith("tmdb:") }?.let { t -> pool.firstOrNull { it.tmdb == t }?.let { return it } }
        val names = g.versions.flatMap { altNames(it.title) }.toSet() + normName(g.name)
        val y = g.year.toIntOrNull()
        return pool.filter { it.names.any { n -> n in names } &&
            (y == null || it.year.toIntOrNull()?.let { iy -> kotlin.math.abs(iy - y) <= 1 } != false) }.singleOrNull()
    }

    /**
     * Item id for a torrent file path like "Show.S01/01.mkv". Names such as "01.mkv" repeat between series,
     * so several candidates are narrowed by the parent folders; still ambiguous = null (play from the torrent).
     */
    fun find(path: String): String? {
        val c = byFile[fileName(path).lowercase()] ?: return null
        if (c.size == 1) return c[0].first
        val dirs = path.replace('\\', '/').split('/').dropLast(1).map { it.lowercase() }.reversed()
        for (depth in 1..dirs.size) {
            val want = dirs.take(depth)
            val m = c.filter { (_, p) -> p.replace('\\', '/').split('/').dropLast(1).map { it.lowercase() }.reversed().take(depth) == want }
            if (m.size == 1) return m[0].first
            if (m.isEmpty()) return null
        }
        return null
    }
}

object Jf {
    @Volatile var conf: JfConf? = null
    @Volatile var deviceId = "torrshelf"
    @Volatile private var lib: JfLib? = null
    @Volatile private var libAt = 0L
    val on get() = conf != null

    fun apply(c: JfConf?) { conf = c; lib = null; libAt = 0 }

    private fun authHeader(token: String?) = "MediaBrowser Client=\"TorrShelf\", Device=\"Android TV\", DeviceId=\"$deviceId\", " +
        "Version=\"${BuildConfig.VERSION_NAME}\"" + (token?.let { ", Token=\"$it\"" } ?: "")

    /** Raw request; returns (code, body). */
    fun req(base: String, path: String, method: String = "GET", json: String? = null, token: String? = null, timeout: Int = 8000): Pair<Int, String> {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.connectTimeout = timeout
        c.readTimeout = timeout
        c.requestMethod = method
        c.setRequestProperty("Authorization", authHeader(token))
        c.setRequestProperty("Accept", "application/json")
        if (json != null || method == "POST") {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write((json ?: "").toByteArray()) }
        }
        val code = c.responseCode
        val body = runCatching { (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() } }.getOrNull() ?: ""
        return code to body
    }

    /** Library index, cached for a minute. */
    fun library(force: Boolean = false): JfLib? {
        val c = conf ?: return null
        lib?.let { if (!force && System.currentTimeMillis() - libAt < 60_000) return it }
        val q = "/Items?userId=${c.userId}&Recursive=true&IncludeItemTypes=Movie,Series,Episode" +
            "&Fields=Path,ProviderIds,OriginalTitle,DateCreated&EnableImages=false&EnableUserData=false"
        val (code, body) = req(c.url, q, token = c.token, timeout = 20000)
        if (code == 401) throw JfAuthException()
        if (code != 200) throw Exception("Jellyfin: HTTP $code")
        val items = JSONObject(body).optJSONArray("Items")
        val byFile = HashMap<String, MutableList<Pair<String, String>>>()
        val movies = HashMap<String, String>()
        val series = HashSet<String>()
        val titles = mutableListOf<JfItem>()
        for (i in 0 until (items?.length() ?: 0)) {
            val o = items!!.getJSONObject(i)
            val id = o.optString("Id")
            val tmdb = o.optJSONObject("ProviderIds")?.optString("Tmdb")?.ifEmpty { null }
            when (o.optString("Type")) {
                "Movie" -> tmdb?.let { movies[it] = id }
                "Series" -> tmdb?.let { series += it }
            }
            if (o.optString("Type") in setOf("Movie", "Series")) {
                val name = o.optString("Name")
                titles += JfItem(id, o.optString("Type") == "Series", name, o.optInt("ProductionYear", 0).takeIf { it > 0 }?.toString() ?: "",
                    tmdb, "", o.optDouble("CommunityRating", 0.0).takeIf { it > 0 }?.let { String.format("%.1f", it) } ?: "",
                    parseJfDate(o.optString("DateCreated")),
                    setOf(normName(name), normName(o.optString("OriginalTitle"))).filter { it.isNotEmpty() }.toSet())
            }
            val path = o.optString("Path")
            if (path.isNotEmpty() && o.optString("Type") != "Series") byFile.getOrPut(fileName(path).lowercase()) { mutableListOf() } += id to path
        }
        return JfLib(byFile, movies, series, titles).also { lib = it; libAt = System.currentTimeMillis() }
    }

    /** Overview of one film / series (not in the library index: it would make the index of every episode heavy). */
    fun overview(id: String): String {
        val c = conf ?: return ""
        val (code, body) = req(c.url, "/Users/${c.userId}/Items/$id", token = c.token)
        return if (code == 200) JSONObject(body).optString("Overview") else ""
    }

    /** Episodes of a series in season / episode order. */
    fun episodes(seriesId: String): List<JfEpisode> {
        val c = conf ?: return emptyList()
        val (code, body) = req(c.url, "/Shows/$seriesId/Episodes?userId=${c.userId}&EnableImages=false", token = c.token, timeout = 20000)
        if (code == 401) throw JfAuthException()
        if (code != 200) throw Exception("Jellyfin: HTTP $code")
        val a = JSONObject(body).optJSONArray("Items") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            JfEpisode(it.optString("Id"), it.optString("Name"), it.optInt("ParentIndexNumber", -1).takeIf { n -> n >= 0 },
                it.optInt("IndexNumber", -1).takeIf { n -> n >= 0 }, it.optJSONObject("UserData")?.optBoolean("Played") == true)
        }
    }

    /** Poster / backdrop of an item; images need no login, the token is added for servers that ask for it. */
    fun image(id: String, kind: String, size: String): String {
        val c = conf!!
        return "${c.url}/Items/$id/Images/$kind?$size&quality=85&api_key=" + URLEncoder.encode(c.token, "UTF-8")
    }

    /** Direct (static) stream of the original file; the token goes into the URL because players cannot send headers. */
    fun streamUrl(id: String): String {
        val c = conf!!
        return "${c.url}/Videos/$id/stream?static=true&api_key=" + URLEncoder.encode(c.token, "UTF-8")
    }
}

fun fileName(path: String) = path.substringAfterLast('/').substringAfterLast('\\')

/** "2026-12-06T21:11:03.1234567Z" -> epoch seconds (0 when missing). */
fun parseJfDate(s: String): Long = runCatching {
    java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        .parse(s.take(19))!!.time / 1000
}.getOrDefault(0L)

/** A Jellyfin film / series that has no torrent in TorrServer, shown as a poster with one "С диска" version. */
fun JfItem.toGroup() = Group("jf:$id", name, year, Jf.image(id, "Primary", "maxHeight=480"), Jf.image(id, "Backdrop", "maxWidth=1280"),
    overview, rating, tv, listOf(Version("jf:$id", name, 0, added, null, "С диска", 0)))

/** Checks /System/Info/Public: Ok with "server name · version" when it is Jellyfin. */
fun probeJf(url: String): Probe {
    val t0 = System.currentTimeMillis()
    return try {
        val (code, body) = Jf.req(url, "/System/Info/Public", timeout = 3000)
        if (code != 200) return Probe.Down("HTTP $code")
        val o = JSONObject(body)
        if (!o.has("Version") || !o.has("Id")) Probe.Down("это не Jellyfin")
        else Probe.Ok(listOf(o.optString("ServerName"), "Jellyfin " + o.optString("Version")).filter { it.isNotBlank() }
            .joinToString(" · "), System.currentTimeMillis() - t0)
    } catch (e: Exception) {
        Probe.Down(e.javaClass.simpleName.removeSuffix("Exception").ifEmpty { "ошибка" })
    }
}

/** Jellyfin's own LAN discovery: UDP broadcast on 7359, servers answer with {Address, Name}. Returns base URLs. */
fun discoverJf(timeoutMs: Int = 1500): List<String> {
    val out = mutableListOf<String>()
    runCatching {
        DatagramSocket().use { s ->
            s.broadcast = true
            s.soTimeout = timeoutMs
            val msg = "who is JellyfinServer?".toByteArray()
            s.send(DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), 7359))
            val buf = ByteArray(2048)
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end) {
                val p = DatagramPacket(buf, buf.size)
                runCatching { s.receive(p) }.getOrNull() ?: break
                runCatching { JSONObject(String(p.data, 0, p.length)).optString("Address").trimEnd('/') }
                    .getOrNull()?.takeIf { it.startsWith("http") }?.let { out += it }
            }
        }
    }
    return out.distinct()
}

/** Quick Connect: start → show [code] → [poll] until approved → [finish] gives the access token. */
class QuickConnect(val url: String) {
    var secret = ""
    var code = ""

    fun start() {
        var (c, b) = Jf.req(url, "/QuickConnect/Initiate", "POST")
        if (c == 404 || c == 405) { val r = Jf.req(url, "/QuickConnect/Initiate"); c = r.first; b = r.second } // servers before 10.9
        if (c == 401 || c == 403) throw JfQuickConnectOff()
        if (c != 200) throw Exception("Jellyfin: HTTP $c")
        val o = JSONObject(b)
        secret = o.getString("Secret")
        code = o.getString("Code")
    }

    /** True once the code is approved in another Jellyfin client. */
    fun approved(): Boolean {
        val (c, b) = Jf.req(url, "/QuickConnect/Connect?secret=" + URLEncoder.encode(secret, "UTF-8"))
        if (c == 404 || c == 401) throw Exception("код устарел, начни заново")
        return c == 200 && JSONObject(b).optBoolean("Authenticated")
    }

    fun finish(serverName: String): JfConf {
        val (c, b) = Jf.req(url, "/Users/AuthenticateWithQuickConnect", "POST", JSONObject().put("Secret", secret).toString())
        if (c != 200) throw Exception("Jellyfin: HTTP $c")
        val o = JSONObject(b)
        val u = o.getJSONObject("User")
        return JfConf(url, o.getString("AccessToken"), u.getString("Id"), u.optString("Name"), serverName)
    }
}
