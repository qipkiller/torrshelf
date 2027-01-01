package house.kino

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Optional Jackett: search on the user's own Jackett instance with the trackers they configured there.
 * The app ships no trackers and no default address.
 */
data class JkConf(val url: String, val key: String)

data class Hit(val title: String, val size: Long, val seeders: Int, val tracker: String, val magnet: String?, val link: String?, val category: Int = 0)

class JkKeyException : Exception("неверный API-ключ")

object Jk {
    @Volatile var conf: JkConf? = null
    val on get() = conf != null

    fun search(query: String, c: JkConf = conf!!): List<Hit> {
        val u = "${c.url}/api/v2.0/indexers/all/results?apikey=${enc(c.key)}&Query=${enc(query)}"
        val con = URL(u).openConnection() as HttpURLConnection
        con.connectTimeout = 5000
        // "all" waits for the slowest tracker.
        con.readTimeout = 90_000
        con.instanceFollowRedirects = false
        if (con.responseCode == 401 || con.responseCode == 403) throw JkKeyException()
        if (con.responseCode != 200) throw Exception("HTTP ${con.responseCode}")
        val a = JSONObject(con.inputStream.use { it.readBytes().decodeToString() }).getJSONArray("Results")
        return (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            fun str(k: String) = if (o.isNull(k)) null else o.optString(k).ifEmpty { null }
            Hit(o.optString("Title"), o.optLong("Size"), o.optInt("Seeders"), o.optString("Tracker"), str("MagnetUri"), str("Link"), o.optJSONArray("Category")?.optInt(0) ?: 0)
        }.filter { it.magnet != null || it.link != null }.sortedByDescending { it.seeders }.take(400)
    }

    /**
     * What to hand to TorrServer: the magnet, else Jackett's download link. Some trackers answer that link
     * with a redirect to a magnet, which TorrServer cannot follow, so it is resolved here.
     */
    fun source(h: Hit): String {
        h.magnet?.let { return it }
        val link = h.link!!
        val con = URL(link).openConnection() as HttpURLConnection
        con.connectTimeout = 5000
        con.readTimeout = 30_000
        con.instanceFollowRedirects = false
        val to = try { con.getHeaderField("Location") } finally { con.disconnect() }
        return if (to != null && to.startsWith("magnet:")) to else link
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
