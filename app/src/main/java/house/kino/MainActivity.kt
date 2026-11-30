package house.kino

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

const val VIMU = "net.gtvbox.videoplayer"

sealed interface Screen {
    data object Home : Screen
    data class Servers(val first: Boolean = false) : Screen
    data class Update(val r: Release) : Screen
    /** A film opened from a home row: [list] is that row, so ◀ ▶ walk through it. */
    data class Details(val list: List<Group>, val i: Int) : Screen {
        val g get() = list[i]
    }
    data class Files(val g: Group, val v: Version) : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFFFB300))) {
                Surface(Modifier.fillMaxSize(), colors = SurfaceDefaults.colors(containerColor = BG, contentColor = TEXT)) { App() }
            }
        }
    }
}

fun play(ctx: android.content.Context, g: Group, v: Version, f: VFile) {
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(streamUrl(v.hash, f)), "video/*")
        .putExtra("forcename", f.name).putExtra("title", g.name)
    val vimu = runCatching { ctx.packageManager.getPackageInfo(VIMU, 0) }.isSuccess
    if (vimu) i.setPackage(VIMU)
    try { ctx.startActivity(i) } catch (e: Exception) {
        Toast.makeText(ctx, "Нет плеера: ${e.message}", Toast.LENGTH_LONG).show()
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    var server by remember { mutableStateOf(Prefs.current(ctx).also { Prefs.apply(it) }) }
    var groups by remember { mutableStateOf<List<Group>?>(null) }
    var fromCache by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var stack by remember { mutableStateOf(listOf(if (server == null) Screen.Servers(first = true) else Screen.Home)) }
    var reload by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<Probe?>(null) }
    val lastKey = remember { mutableStateOf<String?>(null) }
    var update by remember { mutableStateOf<Release?>(null) }
    var section by remember { mutableStateOf(Section.Home) }

    // Updates: GitHub releases, checked on start at most every 6 h.
    LaunchedEffect(Unit) {
        if (UpdatePrefs.due(ctx)) runCatching { withContext(Dispatchers.IO) { checkUpdate() } }
            .onSuccess { update = it; UpdatePrefs.mark(ctx) }
    }

    // Library: cached copy first (instant start, works offline), then the live list.
    LaunchedEffect(server, reload) {
        val s = server ?: return@LaunchedEffect
        error = null
        if (groups == null) Prefs.cache(ctx, s.url)?.let { c ->
            runCatching { withContext(Dispatchers.Default) { parseGroups(c) } }.onSuccess { groups = it; fromCache = true }
        }
        runCatching { withContext(Dispatchers.IO) { loadListJson() } }
            .onSuccess { j ->
                Prefs.putCache(ctx, s.url, j)
                groups = withContext(Dispatchers.Default) { parseGroups(j) }
                fromCache = false
            }
            .onFailure { error = if (it is AuthException) "сервер просит логин и пароль" else (it.message ?: it.toString()) }
    }
    // Availability: ping /echo every 15 s; reload the library when the server comes back.
    LaunchedEffect(server) {
        val s = server ?: return@LaunchedEffect
        status = null
        while (true) {
            val p = withContext(Dispatchers.IO) { probe(s.url, s.user, s.pass, 3000) }
            val wasDown = status != null && status !is Probe.Ok
            status = p
            if (p is Probe.Ok && (wasDown || error != null)) reload++
            delay(15000)
        }
    }
    BackHandler(enabled = stack.size > 1 || section != Section.Home) {
        if (stack.size > 1) stack = stack.dropLast(1) else { section = Section.Home; lastKey.value = null }
    }
    val openServers = { stack = stack + Screen.Servers() }

    when (val s = stack.last()) {
        is Screen.Update -> UpdateScreen(s.r)
        is Screen.Servers -> ServersScreen(s.first, server, onUpdate = { r -> update = r; stack = stack + Screen.Update(r) }) { chosen ->
            if (chosen != server) { groups = null; lastKey.value = null; fromCache = false }
            server = chosen
            reload++
            stack = listOf(Screen.Home)
        }
        Screen.Home -> when {
            groups == null && error != null -> Offline(server, status, error!!, onRetry = { reload++ }, onServers = openServers)
            groups == null -> Message("Загружаю…")
            groups!!.isEmpty() -> Offline(server, status, "В TorrServer пока нет торрентов. Добавь их через веб-интерфейс сервера (${server?.url}) или другим клиентом.",
                onRetry = { reload++ }, onServers = openServers)
            else -> {
                val openFilm: (List<Group>, Int) -> Unit = { list, i -> lastKey.value = list[i].key; stack = stack + Screen.Details(list, i) }
                val onUpd: (Release) -> Unit = { r -> stack = stack + Screen.Update(r) }
                MenuShell(section, { section = it }, server, status, update, openServers, onUpd) {
                    when (section) {
                        Section.Home -> Home(groups!!, lastKey, server, status,
                            if (error != null) "Нет связи с сервером — показан сохранённый список" else null, openServers, update, onUpd, openFilm)
                        Section.Series -> GridScreen("Сериалы", groups!!.filter { it.isTv }, lastKey, openFilm)
                        Section.Films -> GridScreen("Фильмы", groups!!.filter { !it.isTv }, lastKey, openFilm)
                    }
                }
            }
        }
        is Screen.Details -> Details(s.list, s.i,
            go = { j -> lastKey.value = s.list[j].key; stack = stack.dropLast(1) + Screen.Details(s.list, j) }) { v ->
            stack = stack + Screen.Files(s.g, v)
        }
        is Screen.Files -> Files(s.g, s.v)
    }
}

/** Server unreachable and nothing cached (or an empty library): explain and offer the way out. */
@Composable
fun Offline(server: Server?, status: Probe?, why: String, onRetry: () -> Unit, onServers: () -> Unit) {
    val ctx = LocalContext.current
    val fr = remember { FocusRequester() }
    val canStartApp = server?.isLocal == true && runCatching { ctx.packageManager.getPackageInfo(TORRSERVE_APP, 0) }.isSuccess
    Column(Modifier.fillMaxSize().padding(48.dp), verticalArrangement = Arrangement.Center) {
        StatusChip(server, status) { onServers() }
        Text(why, fontSize = 18.sp, modifier = Modifier.padding(vertical = 18.dp).widthIn(max = 700.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onRetry, modifier = Modifier.focusRequester(fr)) { Text("Повторить") }
            Button(onClick = onServers) { Text("Выбрать сервер") }
            if (canStartApp) Button(onClick = {
                ctx.packageManager.getLaunchIntentForPackage(TORRSERVE_APP)?.let { ctx.startActivity(it) }
            }) { Text("Запустить TorrServe") }
        }
    }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
}

@Composable
fun Message(text: String, onClick: (() -> Unit)? = null) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (onClick != null) {
            val fr = remember { FocusRequester() }
            Button(onClick = onClick, modifier = Modifier.focusRequester(fr)) { Text(text) }
            LaunchedEffect(Unit) { fr.requestFocus() }
        } else Text(text, fontSize = 22.sp, color = Color(0xFF8A98A8))
    }
}

@Composable
fun Home(groups: List<Group>, lastKey: State<String?>, server: Server?, status: Probe?, banner: String?,
         onServers: () -> Unit, update: Release?, onUpdate: (Release) -> Unit, open: (List<Group>, Int) -> Unit) {
    val rows = buildList {
        add("Недавние" to groups.take(15))
        add("Сериалы" to groups.filter { it.isTv })
        add("Фильмы" to groups.filter { !it.isTv })
    }.filter { it.second.isNotEmpty() }
    val first = remember { FocusRequester() }
    var focused by remember { mutableStateOf<Group?>(null) }
    Column(Modifier.fillMaxSize()) {
        Box {
            Header(focused ?: groups.firstOrNull())
            Row(Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 32.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (update != null) Surface(onClick = { onUpdate(update) }, shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = AMBER, focusedContainerColor = Color.White,
                        contentColor = Color(0xFF1A1200), focusedContentColor = Color(0xFF1A1200))) {
                    Text("⬆ Обновление ${update.version}", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
                }
                StatusChip(server, status) { onServers() }
            }
            if (banner != null) Text(banner, fontSize = 12.sp, color = Color(0xFFEF5350),
                modifier = Modifier.align(Alignment.TopStart).padding(start = 72.dp, top = 22.dp))
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            itemsIndexed(rows) { ri, (title, list) ->
                Column {
                    RowTitle(title, Modifier.padding(start = 72.dp, bottom = 8.dp))
                    LazyRow(contentPadding = PaddingValues(start = 72.dp, end = 48.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(list, key = { _, g -> g.key }) { i, g ->
                            val restore = remember { FocusRequester() }
                            val mod = when {
                                lastKey.value == g.key && ri == rowOf(rows, g) -> Modifier.focusRequester(restore)
                                ri == 0 && i == 0 && lastKey.value == null -> Modifier.focusRequester(first)
                                else -> Modifier
                            }
                            Poster(g, mod, onFocus = { focused = g }) { open(list, i) }
                            if (lastKey.value == g.key && ri == rowOf(rows, g)) LaunchedEffect(Unit) { runCatching { restore.requestFocus() } }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { if (lastKey.value == null) runCatching { first.requestFocus() } }
}

private fun rowOf(rows: List<Pair<String, List<Group>>>, g: Group) = rows.indexOfFirst { r -> r.second.any { it.key == g.key } }

@Composable
fun Header(g: Group?) {
    Box(Modifier.fillMaxWidth().height(170.dp)) {
        if (g?.backdrop != null) AsyncImage(g.backdrop, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().alpha(0.45f))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, BG))))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(BG, Color.Transparent, Color.Transparent))))
        if (g != null) Column(Modifier.align(Alignment.BottomStart).padding(start = 72.dp, end = 300.dp, bottom = 12.dp)) {
            Text(g.name, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOf(g.year, g.rating.let { if (it.isEmpty()) "" else "★ $it" }, versionsLabel(g.versions.size)).filter { it.isNotEmpty() }.joinToString("  ·  "),
                fontSize = 13.sp, color = Color(0xFFB8C7D9))
            if (g.overview.isNotEmpty()) Text(g.overview, fontSize = 12.sp, color = Color(0xFF8A98A8), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

fun versionsLabel(n: Int) = when {
    n == 1 -> ""
    n % 10 == 1 && n % 100 != 11 -> "$n версия"
    n % 10 in 2..4 && n % 100 !in 12..14 -> "$n версии"
    else -> "$n версий"
}

@Composable
fun Poster(g: Group, modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit) {
    Column(modifier.width(108.dp)) {
        Card(onClick = onClick, modifier = Modifier.width(108.dp).aspectRatio(2f / 3f)
            .onFocusChanged { if (it.isFocused) onFocus() },
            shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
            border = CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, AMBER), shape = RoundedCornerShape(10.dp))),
            // Small scale + tight glow: the focused poster must not cover its title underneath.
            scale = CardDefaults.scale(focusedScale = 1.05f),
            glow = CardDefaults.glow(focusedGlow = Glow(AMBER.copy(alpha = 0.35f), 8.dp))) {
            Box(Modifier.fillMaxSize().background(Color(0xFF171D25))) {
                if (g.poster != null) AsyncImage(g.poster, g.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Text(g.name, Modifier.align(Alignment.Center).padding(8.dp), fontSize = 14.sp)
                if (g.versions.size > 1) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).background(Color(0xCC000000), androidx.compose.foundation.shape.RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 2.dp)) {
                    Text("×${g.versions.size}", fontSize = 13.sp, color = Color(0xFFFFB300), fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(g.name, fontSize = 11.sp, color = Color(0xFFB8C7D9), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp))
    }
}

@Composable
fun Details(list: List<Group>, i: Int, go: (Int) -> Unit, pick: (Version) -> Unit) {
    var dir by remember { mutableIntStateOf(1) }
    Box(Modifier.fillMaxSize().background(BG)
        // ◀ ▶ switch to the neighbour film of the same home row; ▲ ▼ stay in the versions list.
        .onPreviewKeyEvent { e ->
            when {
                e.type != KeyEventType.KeyDown -> false
                e.key == Key.DirectionLeft -> { if (i > 0) { dir = -1; go(i - 1) }; true }
                e.key == Key.DirectionRight -> { if (i < list.lastIndex) { dir = 1; go(i + 1) }; true }
                else -> false
            }
        }) {
        // Backdrop crossfades between films; vignette keeps text readable.
        Crossfade(list[i].backdrop, animationSpec = tween(450), label = "bd") { bd ->
            if (bd != null) AsyncImage(bd, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().alpha(0.4f))
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(BG, Color(0x990B0E13), Color(0x990B0E13), BG))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x660B0E13), Color.Transparent, BG))))

        AnimatedContent(i, transitionSpec = {
            (slideInHorizontally(tween(320)) { w -> dir * w / 5 } + fadeIn(tween(320))) togetherWith
                (slideOutHorizontally(tween(320)) { w -> -dir * w / 5 } + fadeOut(tween(200)))
        }, label = "film") { idx ->
            DetailsPage(list, idx, pick)
        }

        val g = list[i]
        HintBar(buildList {
            if (g.versions.size > 1) add("▲▼" to "версия")
            add("OK" to if (g.isTv) "серии" else "смотреть")
            if (list.size > 1) add("◀ ▶" to "другие фильмы · ${i + 1} из ${list.size}")
            add("Назад" to "к списку")
        }, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
    }
}

@Composable
private fun DetailsPage(list: List<Group>, i: Int, pick: (Version) -> Unit) {
    val g = list[i]
    val first = remember(g.key) { FocusRequester() }
    // Layout: neighbour 0.6 · current film 1.8 · neighbour 0.6 (of 3).
    Row(Modifier.fillMaxSize().padding(top = 26.dp, bottom = 44.dp)) {
        Neighbour(list.getOrNull(i - 1), "◀", Modifier.weight(0.6f))
        Column(Modifier.weight(1.8f).fillMaxHeight()
            .shadow(24.dp, RoundedCornerShape(18.dp))
            .background(Brush.verticalGradient(listOf(Color(0xF2161B24), Color(0xF20E1218))), RoundedCornerShape(18.dp))
            .border(1.dp, LINE, RoundedCornerShape(18.dp))
            .padding(horizontal = 24.dp, vertical = 20.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Box(Modifier.width(112.dp).aspectRatio(2f / 3f).shadow(12.dp, RoundedCornerShape(10.dp))
                    .background(CARD, RoundedCornerShape(10.dp))) {
                    if (g.poster != null) AsyncImage(g.poster, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)))
                }
                Column(Modifier.weight(1f)) {
                    Text(g.name, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold, color = TEXT, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 27.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                        if (g.rating.isNotEmpty()) {
                            Text("★ ${g.rating}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AMBER)
                            Spacer(Modifier.width(12.dp))
                        }
                        if (g.year.isNotEmpty()) { Text(g.year, fontSize = 13.sp, color = SOFT); Spacer(Modifier.width(12.dp)) }
                        Text(if (g.isTv) "СЕРИАЛ" else "ФИЛЬМ", fontSize = 10.sp, letterSpacing = 1.5.sp, color = SOFT,
                            modifier = Modifier.border(1.dp, Color(0x55B8C4D3), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
                    }
                    if (g.overview.isNotEmpty()) Text(g.overview, fontSize = 11.sp, color = DIM, maxLines = 5, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp)
                }
            }
            RowTitle(if (g.versions.size > 1) "Версии · ${g.versions.size}" else "Версия", Modifier.padding(top = 14.dp, bottom = 6.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(g.versions, key = { _, v -> v.hash }) { vi, v ->
                    ListItem(selected = false, onClick = { pick(v) },
                        modifier = if (vi == 0) Modifier.focusRequester(first) else Modifier,
                        colors = rowColors(), border = rowBorder(), shape = rowShapeC(),
                        headlineContent = { Badges(v.quality.ifEmpty { "—" }) },
                        supportingContent = { Text(cleanTitle(v.title), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 10.sp, color = DIM) })
                }
            }
        }
        Neighbour(list.getOrNull(i + 1), "▶", Modifier.weight(0.6f))
    }
    LaunchedEffect(g.key) { runCatching { first.requestFocus() } }
}

/** Side preview of the previous / next film: dimmed, slightly smaller poster with arrow and name. */
@Composable
fun Neighbour(g: Group?, arrow: String, modifier: Modifier) {
    Box(modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
        if (g == null) return@Box
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 20.dp).graphicsLayer { scaleX = 0.92f; scaleY = 0.92f; alpha = 0.6f }) {
            Box(Modifier.fillMaxWidth(0.82f).aspectRatio(2f / 3f).shadow(16.dp, RoundedCornerShape(12.dp))
                .background(CARD, RoundedCornerShape(12.dp))) {
                if (g.poster != null) AsyncImage(g.poster, g.name, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)))
            }
            Text(arrow, fontSize = 18.sp, color = AMBER, modifier = Modifier.padding(top = 10.dp))
            Text(g.name, fontSize = 11.sp, color = SOFT, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
fun Files(g: Group, v: Version) {
    val ctx = LocalContext.current
    var files by remember { mutableStateOf<List<VFile>?>(null) }
    var viewed by remember { mutableStateOf(emptySet<Int>()) }
    var err by remember { mutableStateOf<String?>(null) }
    var autoPlayed by remember { mutableStateOf(false) }
    LaunchedEffect(v.hash) {
        runCatching { withContext(Dispatchers.IO) { loadFiles(v.hash) to loadViewed(v.hash) } }
            .onSuccess { (f, w) -> files = f; viewed = w }
            .onFailure { err = it.message ?: it.toString() }
    }
    val fs = files
    // A film with one video file plays straight away.
    if (fs != null && fs.size == 1 && !autoPlayed) LaunchedEffect(Unit) {
        autoPlayed = true
        withContext(Dispatchers.IO) { setViewed(v.hash, fs[0].id) }
        play(ctx, g, v, fs[0])
    }
    Box(Modifier.fillMaxSize().background(BG)) {
    if (g.backdrop != null) AsyncImage(g.backdrop, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().alpha(0.18f))
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(BG, Color(0xCC0B0E13), Color(0x660B0E13)))))
    Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 28.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 14.dp)) {
            if (g.poster != null) AsyncImage(g.poster, null, contentScale = ContentScale.Crop,
                modifier = Modifier.width(54.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
            Column(Modifier.padding(start = 16.dp)) {
                Text(g.name, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = TEXT)
                Row(Modifier.padding(top = 4.dp)) { Badges(v.quality) }
                val total = fs?.size ?: 0
                if (total > 1) {
                    val seenN = fs!!.count { it.id in viewed }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        Box(Modifier.width(160.dp).height(4.dp).background(Color(0x22FFFFFF), RoundedCornerShape(2.dp))) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(seenN / total.toFloat()).background(AMBER, RoundedCornerShape(2.dp)))
                        }
                        Text("$seenN из $total", fontSize = 11.sp, color = DIM, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
        when {
            err != null -> Text("Ошибка: $err", color = RED)
            fs == null -> Text("Подключаюсь к раздаче…", color = DIM, fontSize = 16.sp)
            fs.isEmpty() -> Text("Видеофайлы не найдены (нет пиров?)", color = DIM)
            else -> {
                val next = fs.indexOfFirst { it.id !in viewed }.coerceAtLeast(0)
                val fr = remember { FocusRequester() }
                val ls = rememberLazyListState()
                LazyColumn(state = ls, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                    itemsIndexed(fs) { i, f ->
                        val seen = f.id in viewed
                        val ep = episodeLabel(f.name)
                        ListItem(selected = false, onClick = {
                            viewed = viewed + f.id
                            Thread { setViewed(v.hash, f.id) }.start()
                            play(ctx, g, v, f)
                        }, modifier = if (i == next) Modifier.focusRequester(fr) else Modifier,
                            colors = rowColors(), border = rowBorder(), shape = rowShapeC(),
                            headlineContent = { Text(ep ?: f.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (seen) DIM else TEXT) },
                            supportingContent = if (ep != null) ({ Text(f.name, fontSize = 10.sp, color = DIM, maxLines = 1, overflow = TextOverflow.Ellipsis) }) else null,
                            leadingContent = {
                                Box(Modifier.size(26.dp).background(if (seen) Color(0x334CAF50) else Color(0x33FFB300), androidx.compose.foundation.shape.CircleShape),
                                    contentAlignment = Alignment.Center) {
                                    Text(if (seen) "✓" else "▶", fontSize = 12.sp, color = if (seen) GREEN else AMBER)
                                }
                            },
                            trailingContent = { Text(gb(f.size), fontSize = 12.sp, color = DIM) })
                    }
                }
                LaunchedEffect(fs) { ls.scrollToItem(next); kotlinx.coroutines.delay(50); runCatching { fr.requestFocus() } }
            }
        }
    }
    }
}

/** "S01E02" / "1-002" / "серия 5" -> "Сезон 1 · Серия 2"; null when the name has no episode number. */
fun episodeLabel(name: String): String? {
    Regex("""[Ss](\d{1,2})[ ._-]?[Ee](\d{1,3})""").find(name)?.let { return "Сезон ${it.groupValues[1].toInt()} · Серия ${it.groupValues[2].toInt()}" }
    Regex("""^(\d{1,2})-(\d{1,3})\.""").find(name)?.let { return "Сезон ${it.groupValues[1].toInt()} · Серия ${it.groupValues[2].toInt()}" }
    Regex("""(?i)(?:серия|episode|ep)[ ._-]*(\d{1,3})""").find(name)?.let { return "Серия ${it.groupValues[1].toInt()}" }
    return null
}
