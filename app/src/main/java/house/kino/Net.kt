package house.kino

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL

const val DEFAULT_PORT = 8090
const val TORRSERVE_APP = "ru.yourok.torrserve"

/** A saved TorrServer. url = http://host:port without a trailing slash. */
data class Server(val url: String, val user: String = "", val pass: String = "") {
    val host get() = url.substringAfter("://").substringBefore(':').substringBefore('/')
    val isLocal get() = host == "127.0.0.1" || host == "localhost"
    val label get() = if (isLocal) "Этот телевизор" else url.substringAfter("://")
}

/** Result of asking a host for /echo. */
sealed interface Probe {
    data class Ok(val version: String, val ms: Long) : Probe
    data object NeedAuth : Probe
    data class Down(val why: String) : Probe
}

data class Found(val url: String, val version: String, val needAuth: Boolean)

fun normalizeUrl(input: String, port: Int = DEFAULT_PORT): String {
    var s = input.trim().removeSuffix("/")
    if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
    val hostPort = s.substringAfter("://").substringBefore('/')
    if (!hostPort.contains(':')) s = s.replaceFirst(hostPort, "$hostPort:$port")
    return s
}

object Prefs {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("kino", Context.MODE_PRIVATE)

    fun servers(ctx: Context): List<Server> = runCatching {
        val a = JSONArray(sp(ctx).getString("servers", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { Server(it.getString("url"), it.optString("user"), it.optString("pass")) }
    }.getOrDefault(emptyList())

    fun saveServers(ctx: Context, l: List<Server>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("url", it.url).put("user", it.user).put("pass", it.pass)) }
        sp(ctx).edit().putString("servers", a.toString()).apply()
    }

    fun current(ctx: Context): Server? {
        val l = servers(ctx)
        val u = sp(ctx).getString("current", null)
        return l.firstOrNull { it.url == u } ?: l.firstOrNull()
    }

    /** Adds or updates the server, makes it current and applies it to Ts. */
    fun use(ctx: Context, s: Server) {
        val l = servers(ctx).filter { it.url != s.url } + s
        saveServers(ctx, l)
        sp(ctx).edit().putString("current", s.url).apply()
        apply(s)
    }

    fun remove(ctx: Context, s: Server) {
        saveServers(ctx, servers(ctx).filter { it.url != s.url })
        if (sp(ctx).getString("current", null) == s.url) sp(ctx).edit().remove("current").apply()
    }

    fun apply(s: Server?) {
        Ts.base = s?.url ?: ""
        Ts.user = s?.user ?: ""
        Ts.pass = s?.pass ?: ""
    }

    var Context.scanPort: Int
        get() = sp(this).getInt("scan_port", DEFAULT_PORT)
        set(v) { sp(this).edit().putInt("scan_port", v).apply() }

    /** Optional qBittorrent; null = not set up. */
    fun qbt(ctx: Context): QbtConf? = runCatching {
        val o = JSONObject(sp(ctx).getString("qbt", null) ?: return null)
        QbtConf(o.getString("url"), o.optString("user"), o.optString("pass"), o.optString("catMovie"), o.optString("catTv"))
    }.getOrNull()

    fun setQbt(ctx: Context, c: QbtConf?) {
        if (c == null) sp(ctx).edit().remove("qbt").apply()
        else sp(ctx).edit().putString("qbt", JSONObject().put("url", c.url).put("user", c.user).put("pass", c.pass)
            .put("catMovie", c.catMovie).put("catTv", c.catTv).toString()).apply()
        Qbt.apply(c)
    }

    /** Optional Jellyfin; null = not set up. */
    fun jf(ctx: Context): JfConf? = runCatching {
        val o = JSONObject(sp(ctx).getString("jf", null) ?: return null)
        JfConf(o.getString("url"), o.getString("token"), o.getString("userId"), o.optString("userName"), o.optString("server"))
    }.getOrNull()

    fun setJf(ctx: Context, c: JfConf?) {
        if (c == null) sp(ctx).edit().remove("jf").apply()
        else sp(ctx).edit().putString("jf", JSONObject().put("url", c.url).put("token", c.token).put("userId", c.userId)
            .put("userName", c.userName).put("server", c.server).toString()).apply()
        Jf.apply(c)
    }

    /** Optional Jackett; null = not set up. */
    fun jk(ctx: Context): JkConf? = runCatching {
        val o = JSONObject(sp(ctx).getString("jk", null) ?: return null)
        JkConf(o.getString("url"), o.getString("key"))
    }.getOrNull()

    fun setJk(ctx: Context, c: JkConf?) {
        if (c == null) sp(ctx).edit().remove("jk").apply()
        else sp(ctx).edit().putString("jk", JSONObject().put("url", c.url).put("key", c.key).toString()).apply()
        Jk.conf = c
    }

    /** Optional TMDB catalogue key. */
    fun tmdbKey(ctx: Context): String = sp(ctx).getString("tmdb_key", "") ?: ""
    fun setTmdbKey(ctx: Context, k: String) { sp(ctx).edit().putString("tmdb_key", k).apply(); Tmdb.key = k }

    /** Preferred resolution for the automatic choice of a release. */
    fun wantRes(ctx: Context) = sp(ctx).getInt("want_res", 1080)
    fun setWantRes(ctx: Context, r: Int) { sp(ctx).edit().putInt("want_res", r).apply() }

    fun filters(ctx: Context, tv: Boolean): Filters = runCatching {
        val o = JSONObject(sp(ctx).getString("filters:$tv", null) ?: return Filters())
        Filters(o.optInt("genre"), o.optString("year"), o.optString("country"), o.optInt("rating"), o.optString("sort", "popular"))
    }.getOrDefault(Filters())

    fun setFilters(ctx: Context, tv: Boolean, f: Filters) {
        sp(ctx).edit().putString("filters:$tv", JSONObject().put("genre", f.genre).put("year", f.year).put("country", f.country)
            .put("rating", f.rating).put("sort", f.sort).toString()).apply()
    }

    fun recent(ctx: Context): List<String> = runCatching {
        val a = JSONArray(sp(ctx).getString("recent", "[]"))
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    fun addRecent(ctx: Context, q: String) {
        sp(ctx).edit().putString("recent", JSONArray((listOf(q) + recent(ctx).filter { it != q }).take(8)).toString()).apply()
    }

    /** Torrent hash -> when it was last played on this device. */
    fun watched(ctx: Context): Map<String, Long> = runCatching {
        val o = JSONObject(sp(ctx).getString("watched", "{}")!!)
        o.keys().asSequence().associateWith { o.getLong(it) }
    }.getOrDefault(emptyMap())

    fun addWatched(ctx: Context, hash: String) {
        val m = (watched(ctx) + (hash to System.currentTimeMillis())).entries.sortedByDescending { it.value }.take(50)
        sp(ctx).edit().putString("watched", JSONObject().apply { m.forEach { put(it.key, it.value) } }.toString()).apply()
    }

    /** Loads the optional integrations into Qbt / Jf; Jellyfin needs a stable device id per install. */
    fun applyExtras(ctx: Context) {
        val id = sp(ctx).getString("device_id", null) ?: java.util.UUID.randomUUID().toString().also {
            sp(ctx).edit().putString("device_id", it).apply()
        }
        Jf.deviceId = id
        Qbt.apply(qbt(ctx))
        Jf.apply(jf(ctx))
        Jk.conf = jk(ctx)
        Tmdb.key = tmdbKey(ctx)
        Tmdb.cacheDir = ctx.cacheDir
    }

    fun cache(ctx: Context, url: String): String? = sp(ctx).getString("cache:$url", null)
    fun putCache(ctx: Context, url: String, json: String) { sp(ctx).edit().putString("cache:$url", json).apply() }
}

/** Asks http://host:port/echo; TorrServer answers with its version (e.g. MatriX.150). */
fun probe(url: String, user: String = "", pass: String = "", timeout: Int = 1500): Probe {
    val t0 = System.currentTimeMillis()
    return try {
        val c = URL("$url/echo").openConnection() as HttpURLConnection
        c.connectTimeout = timeout
        c.readTimeout = timeout
        if (user.isNotEmpty()) c.setRequestProperty("Authorization", "Basic " +
            android.util.Base64.encodeToString("$user:$pass".toByteArray(), android.util.Base64.NO_WRAP))
        when (c.responseCode) {
            401 -> Probe.NeedAuth
            200 -> {
                val body = c.inputStream.use { it.readBytes().decodeToString() }.trim()
                if (body.isNotEmpty() && body.length < 40 && '<' !in body) Probe.Ok(body, System.currentTimeMillis() - t0)
                else Probe.Down("это не TorrServer")
            }
            else -> Probe.Down("HTTP ${c.responseCode}")
        }
    } catch (e: Exception) {
        Probe.Down(e.javaClass.simpleName.removeSuffix("Exception").ifEmpty { "ошибка" })
    }
}

/** IPv4 addresses of this device (non-loopback), e.g. 192.168.100.204. */
fun localIps(ctx: Context): List<String> {
    val out = mutableListOf<String>()
    runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        cm.getLinkProperties(cm.activeNetwork)?.linkAddresses?.forEach { la ->
            val a = la.address
            if (a is Inet4Address && !a.isLoopbackAddress) out += a.hostAddress!!
        }
    }
    if (out.isEmpty()) runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.forEach { ni ->
            ni.inetAddresses.toList().filterIsInstance<Inet4Address>().forEach { out += it.hostAddress!! }
        }
    }
    return out.distinct()
}

/**
 * Looks for TorrServer on this TV (127.0.0.1) and on every host of the local /24 networks, on [port].
 * Calls [onFound] as soon as a server answers; [onProgress] gets (checked, total).
 */
suspend fun scan(ctx: Context, port: Int, onProgress: (Int, Int) -> Unit, onFound: (Found) -> Unit) = withContext(Dispatchers.IO) {
    val mine = localIps(ctx)
    val hosts = buildList {
        add("127.0.0.1")
        mine.forEach { ip ->
            val p = ip.substringBeforeLast('.')
            (1..254).map { "$p.$it" }.filter { it != ip }.forEach { add(it) }
        }
    }.distinct()
    var done = 0
    val sem = Semaphore(64)
    coroutineScope {
        hosts.map { h ->
            async {
                sem.withPermit {
                    val url = "http://$h:$port"
                    when (val r = probe(url, timeout = if (h == "127.0.0.1") 800 else 700)) {
                        is Probe.Ok -> withContext(Dispatchers.Main) { onFound(Found(url, r.version, false)) }
                        Probe.NeedAuth -> withContext(Dispatchers.Main) { onFound(Found(url, "", true)) }
                        else -> {}
                    }
                    synchronized(this@withContext) { done++ }
                    withContext(Dispatchers.Main) { onProgress(done, hosts.size) }
                }
            }
        }.awaitAll()
    }
}
