package house.kino

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Releases come from GitHub: tag vX.Y.Z with one .apk asset (published by .github/workflows/build.yml). */
const val RELEASES_API = "https://api.github.com/repos/qipkiller/torrshelf/releases/latest"
const val RELEASES_PAGE = "https://github.com/qipkiller/torrshelf/releases"

data class Release(val version: String, val code: Int, val notes: String, val apkUrl: String, val size: Long)

fun versionCode(v: String): Int = v.removePrefix("v").split('.', '-').take(3).map { it.toIntOrNull() ?: 0 }
    .let { (it + listOf(0, 0, 0)).take(3) }.let { (a, b, c) -> a * 10000 + b * 100 + c }

/** Latest release if it is newer than the installed build, else null. Throws on network errors. */
fun checkUpdate(): Release? {
    val c = URL(RELEASES_API).openConnection() as HttpURLConnection
    c.connectTimeout = 8000
    c.readTimeout = 10000
    c.setRequestProperty("Accept", "application/vnd.github+json")
    c.setRequestProperty("User-Agent", "TorrShelf/${BuildConfig.VERSION_NAME}")
    if (c.responseCode == 404) return null // no releases yet
    val o = JSONObject(c.inputStream.use { it.readBytes().decodeToString() })
    if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
    val tag = o.optString("tag_name")
    val assets = o.optJSONArray("assets") ?: return null
    val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk") } ?: return null
    val r = Release(tag.removePrefix("v"), versionCode(tag), o.optString("body"), apk.optString("browser_download_url"), apk.optLong("size"))
    return if (r.code > BuildConfig.VERSION_CODE) r else null
}

/** Downloads the APK into cache/updates, reporting progress 0..1. */
fun downloadApk(ctx: Context, r: Release, progress: (Float) -> Unit): File {
    val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
    val out = File(dir, "TorrShelf-${r.version}.apk")
    var url = URL(r.apkUrl)
    var c: HttpURLConnection
    // GitHub redirects to its CDN; follow manually so it also works across hosts.
    var hops = 0
    while (true) {
        c = url.openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = 10000
        c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "TorrShelf/${BuildConfig.VERSION_NAME}")
        val code = c.responseCode
        if (code in 300..399 && hops++ < 5) { url = URL(url, c.getHeaderField("Location")); continue }
        if (code != 200) throw IllegalStateException("HTTP $code")
        break
    }
    val total = c.contentLengthLong.takeIf { it > 0 } ?: r.size
    c.inputStream.use { inp ->
        out.outputStream().use { o ->
            val buf = ByteArray(64 * 1024)
            var done = 0L
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                o.write(buf, 0, n)
                done += n
                if (total > 0) progress(done / total.toFloat())
            }
        }
    }
    return out
}

/** True if Android lets this app open the package installer (Android 8+: "install unknown apps" per app). */
fun canInstall(ctx: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ctx.packageManager.canRequestPackageInstalls()

/** Opens the system screen where the user allows TorrShelf to install apps. */
fun openInstallPermission(ctx: Context): Boolean = try {
    ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    false
}

/** Hands the APK to the system installer; Android shows its own confirmation. */
fun installApk(ctx: Context, f: File) {
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
    ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
}

object UpdatePrefs {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("kino", Context.MODE_PRIVATE)
    /** Automatic check at most every 6 hours; the manual button always checks. */
    fun due(ctx: Context) = System.currentTimeMillis() - sp(ctx).getLong("upd_checked", 0) > 6 * 3600_000L
    fun mark(ctx: Context) = sp(ctx).edit().putLong("upd_checked", System.currentTimeMillis()).apply()
}
