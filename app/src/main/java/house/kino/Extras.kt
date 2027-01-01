package house.kino

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun hostOf(url: String) = url.substringAfter("://").substringBefore('/').substringBefore(':')
private fun portOf(url: String, def: Int) = url.substringAfter("://").substringBefore('/').substringAfter(':', def.toString())
private fun urlOf(host: String, port: String): String? {
    val h = host.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').substringBefore(':')
    val p = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    if (h.isEmpty() || h.endsWith(".")) return null
    return "http://$h:$p"
}

/**
 * "Загрузка на диск": optional qBittorrent (download a torrent to the server) and Jellyfin (play downloaded files).
 * Both are independent; with neither set up the rest of the app behaves as without this screen.
 */
@Composable
fun ExtrasScreen(server: Server?, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // Default host: the TorrServer machine (often the same box), else this TV's network prefix.
    val guessHost = remember {
        server?.takeIf { !it.isLocal }?.host
            ?: localIps(ctx).firstOrNull { !it.startsWith("127.") }?.substringBeforeLast('.')?.plus(".") ?: ""
    }
    val firstFocus = remember { FocusRequester() }

    // qBittorrent
    val q0 = remember { Prefs.qbt(ctx) }
    var qConf by remember { mutableStateOf(q0) }
    var qHost by remember { mutableStateOf(q0?.url?.let(::hostOf) ?: guessHost) }
    var qPort by remember { mutableStateOf(q0?.url?.let { portOf(it, 8080) } ?: "8080") }
    var qUser by remember { mutableStateOf(q0?.user ?: "") }
    var qPass by remember { mutableStateOf(q0?.pass ?: "") }
    var qStatus by remember { mutableStateOf<Probe?>(null) }
    var qMsg by remember { mutableStateOf<Pair<String, Color>?>(null) }
    var cats by remember { mutableStateOf(emptyList<String>()) }

    fun loadCats(c: QbtConf) = scope.launch {
        cats = withContext(Dispatchers.IO) { QbtClient(c).categories() }
        // First connect: preselect categories whose names look like films / series.
        if (c.catMovie.isEmpty() && c.catTv.isEmpty() && cats.isNotEmpty()) {
            val m = cats.firstOrNull { Regex("(?i)movie|film|фильм|кино").containsMatchIn(it) } ?: ""
            val t = cats.firstOrNull { Regex("(?i)series|serial|tv|show|сериал").containsMatchIn(it) } ?: ""
            if (m.isNotEmpty() || t.isNotEmpty()) {
                val n = c.copy(catMovie = m, catTv = t)
                Prefs.setQbt(ctx, n); qConf = n
            }
        }
    }

    fun qConnect(url: String) {
        val c = QbtConf(url, qUser.trim(), qPass, qConf?.catMovie ?: "", qConf?.catTv ?: "")
        qMsg = "подключаюсь…" to DIM
        scope.launch {
            when (val r = withContext(Dispatchers.IO) { probeQbt(c) }) {
                is Probe.Ok -> { Prefs.setQbt(ctx, c); qConf = c; qStatus = r; qMsg = null; loadCats(c); onChanged() }
                Probe.NeedAuth -> { qStatus = r; qMsg = (if (qUser.isBlank()) "qBittorrent просит логин и пароль от веб-интерфейса"
                    else "Неверный логин или пароль") to AMBER }
                is Probe.Down -> { qStatus = r; qMsg = "Не отвечает: ${r.why}" to RED }
            }
        }
    }

    fun qFind() {
        qMsg = "ищу qBittorrent на $qHost…" to DIM
        scope.launch {
            val ports = (listOf(qPort) + listOf("8080", "8081", "8082", "9090")).distinct()
            for (p in ports) {
                val u = urlOf(qHost, p) ?: continue
                val r = withContext(Dispatchers.IO) { probeQbt(QbtConf(u, qUser.trim(), qPass)) }
                if (r !is Probe.Down) { qPort = p; qConnect(u); return@launch }
            }
            qMsg = "Не нашёл на портах ${ports.joinToString()}. Укажи порт веб-интерфейса qBittorrent." to AMBER
        }
    }

    // Jellyfin
    val j0 = remember { Prefs.jf(ctx) }
    var jConf by remember { mutableStateOf(j0) }
    var jHost by remember { mutableStateOf(j0?.url?.let(::hostOf) ?: guessHost) }
    var jPort by remember { mutableStateOf(j0?.url?.let { portOf(it, 8096) } ?: "8096") }
    var jStatus by remember { mutableStateOf<Probe?>(null) }
    var jMsg by remember { mutableStateOf<Pair<String, Color>?>(null) }
    var qcCode by remember { mutableStateOf<String?>(null) }
    var qcJob by remember { mutableStateOf<Job?>(null) }

    fun jFind() {
        jMsg = "ищу Jellyfin в сети…" to DIM
        scope.launch {
            val found = withContext(Dispatchers.IO) {
                (listOfNotNull(urlOf(jHost, jPort)) + discoverJf()).distinct().firstOrNull { probeJf(it) is Probe.Ok }
            }
            if (found == null) { jMsg = "Не нашёл. Укажи адрес и порт Jellyfin (обычно 8096)." to AMBER; return@launch }
            jHost = hostOf(found); jPort = portOf(found, 8096)
            jStatus = withContext(Dispatchers.IO) { probeJf(found) }
            jMsg = "Найден. Теперь «Войти через Quick Connect»." to GREEN
        }
    }

    fun jLogin() {
        val url = urlOf(jHost, jPort) ?: run { jMsg = "Допиши адрес и порт" to AMBER; return }
        qcJob?.cancel()
        jMsg = "подключаюсь…" to DIM
        qcJob = scope.launch {
            val p = withContext(Dispatchers.IO) { probeJf(url) }
            jStatus = p
            if (p !is Probe.Ok) { jMsg = "Jellyfin не отвечает: ${(p as? Probe.Down)?.why ?: ""}" to RED; return@launch }
            val qc = QuickConnect(url)
            try {
                withContext(Dispatchers.IO) { qc.start() }
                qcCode = qc.code
                jMsg = null
                val until = System.currentTimeMillis() + 5 * 60_000
                while (System.currentTimeMillis() < until) {
                    delay(3000)
                    if (withContext(Dispatchers.IO) { qc.approved() }) {
                        val c = withContext(Dispatchers.IO) { qc.finish(p.version.substringBefore(" · Jellyfin")) }
                        Prefs.setJf(ctx, c); jConf = c; qcCode = null
                        jMsg = "Готово: вошли как ${c.userName}" to GREEN
                        onChanged()
                        return@launch
                    }
                }
                qcCode = null
                jMsg = "Код не подтвердили за 5 минут. Попробуй ещё раз." to AMBER
            } catch (e: JfQuickConnectOff) {
                qcCode = null
                jMsg = "В Jellyfin выключен Quick Connect: Панель управления → Общие → «Разрешить Quick Connect»." to AMBER
            } catch (e: Exception) {
                qcCode = null
                jMsg = "Ошибка: ${e.message ?: e.javaClass.simpleName}" to RED
            }
        }
    }

    // Jackett
    val k0 = remember { Prefs.jk(ctx) }
    var kConf by remember { mutableStateOf(k0) }
    var kHost by remember { mutableStateOf(k0?.url?.let(::hostOf) ?: guessHost) }
    var kPort by remember { mutableStateOf(k0?.url?.let { portOf(it, 9117) } ?: "9117") }
    var kKey by remember { mutableStateOf(k0?.key ?: "") }
    var kMsg by remember { mutableStateOf<Pair<String, Color>?>(null) }

    fun kConnect() {
        val url = urlOf(kHost, kPort)
        if (url == null || kKey.isBlank()) { kMsg = "Допиши адрес, порт и API-ключ" to AMBER; return }
        val c = JkConf(url, kKey.trim())
        kMsg = "проверяю…" to DIM
        scope.launch {
            // A query that matches nothing is enough to check the address and the key.
            runCatching { withContext(Dispatchers.IO) { Jk.search("torrshelf-connection-check", c) } }
                .onSuccess { Prefs.setJk(ctx, c); kConf = c; kMsg = "Подключён. Поиск появился в боковом меню." to GREEN; onChanged() }
                .onFailure { kMsg = "Не получилось: ${it.message ?: it.javaClass.simpleName}" to RED }
        }
    }

    // TMDB catalogue
    var tKey by remember { mutableStateOf(Prefs.tmdbKey(ctx)) }
    var tOn by remember { mutableStateOf(Tmdb.on) }
    var tMsg by remember { mutableStateOf<Pair<String, Color>?>(null) }
    var want by remember { mutableIntStateOf(Prefs.wantRes(ctx)) }

    fun tConnect() {
        val k = tKey.trim()
        if (k.isEmpty()) { tMsg = "Впиши API Key с themoviedb.org" to AMBER; return }
        tMsg = "проверяю…" to DIM
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Tmdb.check(k) } }
                .onSuccess { Prefs.setTmdbKey(ctx, k); tOn = true; tMsg = "Подключён. На главной появились новинки." to GREEN; onChanged() }
                .onFailure { tMsg = "Не получилось: ${it.message ?: it.javaClass.simpleName}" to RED }
        }
    }

    LaunchedEffect(Unit) {
        q0?.let { c -> qStatus = withContext(Dispatchers.IO) { probeQbt(c) }; if (qStatus is Probe.Ok) loadCats(c) }
        j0?.let { c -> jStatus = withContext(Dispatchers.IO) { probeJf(c.url) } }
    }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 48.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Text("Подключения", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("Необязательно. qBittorrent скачивает раздачу на диск твоего сервера, Jellyfin даёт смотреть скачанное " +
                "с диска вместо торрента, Jackett добавляет поиск. Можно подключить что-то одно.", fontSize = 13.sp, color = DIM,
                modifier = Modifier.padding(bottom = 6.dp).widthIn(max = 760.dp))
        }

        // TMDB
        item { Section("TMDB · каталог и новинки") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                Field("API Key", tKey, { tKey = it.trim() }, password = true, width = 260)
                Button(onClick = { tConnect() }) { Text("Подключить") }
                if (tOn) Button(onClick = { Prefs.setTmdbKey(ctx, ""); tKey = ""; tOn = false; tMsg = null; onChanged() }) { Text("Отключить") }
                Button(onClick = { want = if (want >= 2160) 1080 else 2160; Prefs.setWantRes(ctx, want); onChanged() }) {
                    Text("Качество: ${if (want >= 2160) "4K HDR" else "1080p"}")
                }
            }
            tMsg?.let { (t, c) -> Text(t, color = c, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
            Text("Данные и постеры: TMDB. Приложение использует API TMDB, но не одобрено и не сертифицировано TMDB.",
                fontSize = 11.sp, color = DIM, modifier = Modifier.padding(top = 6.dp))
        }

        // Jackett
        item { Section("Jackett · поиск") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                Field("Адрес", kHost, { kHost = it.trim() }, ip = true, width = 200)
                Field("Порт", kPort, { v -> kPort = v.filter { it.isDigit() }.take(5) }, number = true, width = 90)
                Field("API-ключ", kKey, { kKey = it.trim() }, password = true, width = 260)
                Button(onClick = { kConnect() }) { Text("Подключить") }
                if (kConf != null) Button(onClick = { Prefs.setJk(ctx, null); kConf = null; kMsg = null; onChanged() }) { Text("Отключить") }
            }
            kMsg?.let { (t, c) -> Text(t, color = c, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
        }

        // qBittorrent
        item { Section("qBittorrent") }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (t, c) = if (qConf == null) "не подключён" to DIM else statusText(qStatus)
                Dot(c); Text("  " + (qConf?.url?.substringAfter("://")?.let { "$it · " } ?: "") + t, fontSize = 13.sp, color = SOFT)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                Field("Адрес", qHost, { qHost = it.trim() }, Modifier.focusRequester(firstFocus), ip = true, width = 200)
                Field("Порт", qPort, { v -> qPort = v.filter { it.isDigit() }.take(5) }, number = true, width = 90)
                Field("Логин (если есть)", qUser, { qUser = it }, width = 150)
                Field("Пароль", qPass, { qPass = it }, password = true, width = 150)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
                Button(onClick = { urlOf(qHost, qPort)?.let { qConnect(it) } ?: run { qMsg = "Допиши адрес и порт" to AMBER } }) { Text("Подключить") }
                Button(onClick = { qFind() }) { Text("Найти порт") }
                if (qConf != null) Button(onClick = { Prefs.setQbt(ctx, null); qConf = null; qStatus = null; cats = emptyList(); qMsg = null; onChanged() }) {
                    Text("Отключить")
                }
            }
            qMsg?.let { (t, c) -> Text(t, color = c, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
        }
        if (qConf != null && cats.isNotEmpty()) item {
            val c = qConf!!
            val opts = listOf("") + cats
            fun next(cur: String) = opts[(opts.indexOf(cur) + 1) % opts.size]
            fun label(v: String) = v.ifEmpty { "папка по умолчанию" }
            Column(Modifier.padding(top = 6.dp)) {
                Text("Категория определяет папку загрузки. OK — следующая.", fontSize = 11.sp, color = DIM)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
                    Button(onClick = { val n = c.copy(catMovie = next(c.catMovie)); Prefs.setQbt(ctx, n); qConf = n }) { Text("Фильмы → ${label(c.catMovie)}") }
                    Button(onClick = { val n = c.copy(catTv = next(c.catTv)); Prefs.setQbt(ctx, n); qConf = n }) { Text("Сериалы → ${label(c.catTv)}") }
                }
            }
        }

        // Jellyfin
        item { Section("Jellyfin") }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (t, c) = if (jConf == null) "не подключён" to DIM else statusText(jStatus)
                Dot(c)
                Text("  " + (jConf?.let { "${it.url.substringAfter("://")} · ${it.userName} · " } ?: "") + t, fontSize = 13.sp, color = SOFT)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                Field("Адрес", jHost, { jHost = it.trim() }, ip = true, width = 200)
                Field("Порт", jPort, { v -> jPort = v.filter { it.isDigit() }.take(5) }, number = true, width = 90)
                Button(onClick = { jLogin() }) { Text(if (jConf == null) "Войти через Quick Connect" else "Войти заново") }
                Button(onClick = { jFind() }) { Text("Найти") }
                if (jConf != null) Button(onClick = { qcJob?.cancel(); Prefs.setJf(ctx, null); jConf = null; jStatus = null; jMsg = null; onChanged() }) {
                    Text("Отключить")
                }
            }
            qcCode?.let { code ->
                Column(Modifier.padding(top = 10.dp)) {
                    Text(code, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, color = AMBER, letterSpacing = 6.sp)
                    Text("Открой Jellyfin на телефоне или в браузере → профиль → Quick Connect и введи этот код. Жду подтверждения…",
                        fontSize = 13.sp, color = SOFT, modifier = Modifier.widthIn(max = 700.dp))
                }
            }
            jMsg?.let { (t, c) -> Text(t, color = c, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
        }
        item {
            Text("Чтобы фильм с диска открывался из TorrShelf, папка загрузок qBittorrent должна входить в библиотеку Jellyfin.",
                fontSize = 11.sp, color = DIM, modifier = Modifier.padding(top = 14.dp).widthIn(max = 760.dp))
        }
    }
}
