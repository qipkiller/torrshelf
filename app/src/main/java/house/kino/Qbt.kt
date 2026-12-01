package house.kino

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Optional qBittorrent (WebUI API v2) used to download a TorrServer torrent to the server's disk.
 * The torrent is added by its infohash, so a TorrServer version and its download share the same hash.
 * Settings are the user's own: any host/port, optional login, optional categories.
 * Pause / resume / delete happen only from an explicit user action on the downloads screen.
 */
data class QbtConf(val url: String, val user: String = "", val pass: String = "", val catMovie: String = "", val catTv: String = "")

/** Download state of one torrent: progress 0..1 and qBittorrent's state string (downloading, stalledUP, pausedDL…). */
data class Dl(val progress: Double, val state: String) {
    val done get() = progress >= 1.0
    val error get() = state == "error" || state == "missingFiles"
    val paused get() = state.startsWith("paused") || state.startsWith("stopped")
}

/** One torrent in qBittorrent, for the downloads screen. */
data class QTorrent(
    val hash: String, val name: String, val dl: Dl, val size: Long, val done: Long,
    val dlSpeed: Long, val upSpeed: Long, val eta: Long, val seeds: Int, val peers: Int,
    val category: String, val tags: String, val savePath: String, val addedOn: Long, val ratio: Double,
)

const val QBT_TAG = "torrshelf"

class QbtAuthException : Exception("неверный логин или пароль")

/** One qBittorrent WebUI session (SID cookie). */
class QbtClient(val conf: QbtConf) {
    @Volatile private var sid: String? = null

    private fun open(path: String, timeout: Int): HttpURLConnection {
        val c = URL(conf.url + path).openConnection() as HttpURLConnection
        c.connectTimeout = timeout
        c.readTimeout = timeout
        // WebUI CSRF protection wants Referer/Origin to match the host.
        c.setRequestProperty("Referer", conf.url)
        c.setRequestProperty("Origin", conf.url)
        sid?.let { c.setRequestProperty("Cookie", "SID=$it") }
        return c
    }

    private fun form(m: Map<String, String>) = m.entries.joinToString("&") {
        URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
    }

    private fun once(path: String, post: Map<String, String>?, timeout: Int): Pair<Int, String> {
        val c = open(path, timeout)
        if (post != null) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(form(post).toByteArray()) }
        }
        val code = c.responseCode
        val body = runCatching { (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() } }.getOrNull() ?: ""
        return code to body
    }

    /** Logs in when credentials are set; without them the WebUI must allow this client (localhost / whitelisted subnet). */
    fun login() {
        if (conf.user.isEmpty()) throw QbtAuthException()
        val c = open("/api/v2/auth/login", 5000)
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.outputStream.use { it.write(form(mapOf("username" to conf.user, "password" to conf.pass)).toByteArray()) }
        val body = runCatching { c.inputStream.use { it.readBytes().decodeToString() } }.getOrNull() ?: ""
        val cookie = c.headerFields.entries.filter { it.key.equals("Set-Cookie", true) }.flatMap { it.value }
            .firstOrNull { it.startsWith("SID=") }
        if (c.responseCode != 200 || body.contains("Fails") || cookie == null) throw QbtAuthException()
        sid = cookie.substringAfter("SID=").substringBefore(';')
    }

    /** Request with one re-login on 401/403 (expired session). */
    fun call(path: String, post: Map<String, String>? = null, timeout: Int = 8000): String {
        var (code, body) = once(path, post, timeout)
        if (code == 401 || code == 403) {
            login()
            val r = once(path, post, timeout)
            code = r.first; body = r.second
        }
        if (code == 401 || code == 403) throw QbtAuthException()
        if (code !in 200..299) throw Exception("qBittorrent: HTTP $code ${body.take(80)}")
        return body
    }

    fun version(): String = call("/api/v2/app/version", timeout = 4000).trim()

    fun categories(): List<String> = runCatching { JSONObject(call("/api/v2/torrents/categories")).keys().asSequence().toList().sorted() }
        .getOrDefault(emptyList())

    /** All torrents in qBittorrent by lower-case hash (downloads started elsewhere count too). */
    fun states(): Map<String, Dl> {
        val a = JSONArray(call("/api/v2/torrents/info"))
        return (0 until a.length()).map { a.getJSONObject(it) }
            .associate { it.optString("hash").lowercase() to Dl(it.optDouble("progress", 0.0), it.optString("state")) }
    }

    /** Full list for the downloads screen, newest first. */
    fun list(): List<QTorrent> {
        val a = JSONArray(call("/api/v2/torrents/info?sort=added_on&reverse=true"))
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            QTorrent(it.optString("hash").lowercase(), it.optString("name"), Dl(it.optDouble("progress", 0.0), it.optString("state")),
                it.optLong("size"), it.optLong("completed"), it.optLong("dlspeed"), it.optLong("upspeed"), it.optLong("eta"),
                it.optInt("num_seeds"), it.optInt("num_leechs"), it.optString("category"), it.optString("tags"),
                it.optString("save_path"), it.optLong("added_on"), it.optDouble("ratio", 0.0))
        }
    }

    /** File names (relative paths) inside a torrent. */
    fun files(hash: String): List<String> {
        val a = JSONArray(call("/api/v2/torrents/files?hash=$hash"))
        return (0 until a.length()).map { a.getJSONObject(it).optString("name") }
    }

    // qBittorrent 5 renamed pause/resume to stop/start; older versions answer 404 to the new names.
    private fun either(new: String, old: String, hash: String) {
        try { call("/api/v2/torrents/$new", mapOf("hashes" to hash)) }
        catch (e: Exception) { if (e.message?.contains("404") == true) call("/api/v2/torrents/$old", mapOf("hashes" to hash)) else throw e }
    }
    fun pause(hash: String) = either("stop", "pause", hash)
    fun resume(hash: String) = either("start", "resume", hash)

    /** Removes the torrent; with [files] also its downloaded data. Only on an explicit, confirmed user action. */
    fun delete(hash: String, files: Boolean) {
        call("/api/v2/torrents/delete", mapOf("hashes" to hash, "deleteFiles" to files.toString()))
    }

    /** Free space in the default save path, or -1 when the server does not report it. */
    fun freeSpace(): Long = runCatching {
        JSONObject(call("/api/v2/sync/maindata")).optJSONObject("server_state")?.optLong("free_space_on_disk", -1L) ?: -1L
    }.getOrDefault(-1L)

    /** Adds the torrent by infohash (peers come from DHT), tagged so the user can find TV downloads. */
    fun add(hash: String, title: String, category: String) {
        val magnet = "magnet:?xt=urn:btih:$hash&dn=" + URLEncoder.encode(title, "UTF-8")
        val body = call("/api/v2/torrents/add", buildMap {
            put("urls", magnet)
            put("tags", QBT_TAG)
            if (category.isNotEmpty()) put("category", category)
        }, 15000)
        if (body.contains("Fails")) throw Exception("qBittorrent не принял торрент")
    }
}

/** The configured qBittorrent, or null when the user has not set it up. */
object Qbt {
    @Volatile var client: QbtClient? = null
    val on get() = client != null
    fun apply(c: QbtConf?) { client = c?.let { QbtClient(it) } }
}

/** Checks qBittorrent at [conf]: Ok with its version, NeedAuth when it asks for a login, else Down. */
fun probeQbt(conf: QbtConf): Probe {
    val t0 = System.currentTimeMillis()
    return try {
        val v = QbtClient(conf).version()
        if (v.startsWith("v") && v.length < 30) Probe.Ok("qBittorrent $v", System.currentTimeMillis() - t0)
        else Probe.Down("это не qBittorrent")
    } catch (e: QbtAuthException) {
        Probe.NeedAuth
    } catch (e: Exception) {
        Probe.Down(e.javaClass.simpleName.removeSuffix("Exception").ifEmpty { "ошибка" })
    }
}
