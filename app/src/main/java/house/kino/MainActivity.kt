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
import kotlinx.coroutines.launch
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
    data object Extras : Screen
    data object Downloads : Screen
    data object Search : Screen
    data class Title(val film: Film) : Screen
    data class Releases(val title: String, val film: Film?) : Screen
}

/** Group keys that have something on disk (finished qBittorrent download or the film / series in Jellyfin). */
val LocalDisk = compositionLocalOf { emptySet<String>() }

/**
 * What is on disk: [keys] of groups with a finished qBittorrent download or a match in Jellyfin (badge on the poster),
 * and [shelf], the "На диске" row: Jellyfin films and series, newest first, as their TorrServer group when there is
 * one, else as a Jellyfin-only group (downloaded elsewhere). Empty when neither integration is set up.
 */
class DiskInfo(val keys: Set<String> = emptySet(), val shelf: List<Group> = emptyList())

fun diskInfo(groups: List<Group>): DiskInfo {
    val dl = Qbt.client?.let { c -> runCatching { c.states() }.getOrNull() }
    val lib = runCatching { Jf.library() }.getOrNull()
    if (dl == null && lib == null) return DiskInfo()
    val byItem = HashMap<String, Group>()
    val keys = groups.filter { g ->
        val m = lib?.match(g)?.also { byItem.putIfAbsent(it.id, g) }
        g.versions.any { dl?.get(it.hash.lowercase())?.done == true } || m != null
    }.map { it.key }.toMutableSet()
    val shelf = lib?.items.orEmpty().sortedByDescending { it.added }.take(40)
        .map { byItem[it.id] ?: it.toGroup() }.distinctBy { it.key }
    keys += shelf.map { it.key }
    return DiskInfo(keys, shelf)
}

/**
 * Where to play [f] from: Jellyfin (file already on disk) when it is set up and has this file, else TorrServer.
 * Returns the URL and an optional note for a toast.
 */
fun sourceFor(g: Group, v: Version, f: VFile): Pair<String, String?> {
    val done = Qbt.client?.let { c -> runCatching { c.states()[v.hash.lowercase()] }.getOrNull() }?.done == true
    if (Jf.on) {
        // A film is one file: when its own file name is not there, take the Jellyfin film of the same TMDB id or name
        // and year (the copy on disk may be another release than this torrent).
        fun look(force: Boolean) = runCatching { Jf.library(force) }.getOrNull()?.let { lib ->
            lib.find(f.path) ?: if (g.isTv) null else lib.match(g)?.id
        }
        // A download that has just finished may be newer than the cached library index.
        val id = look(false) ?: if (done) look(true) else null
        if (id != null) return Jf.streamUrl(id) to "С диска (Jellyfin)"
        if (done) return streamUrl(v.hash, f) to "Jellyfin пока не видит скачанный файл — проверь, что папка загрузок входит в его библиотеку"
    }
    return streamUrl(v.hash, f) to null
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

suspend fun play(ctx: android.content.Context, g: Group, v: Version, f: VFile) {
    val (url, note) = withContext(Dispatchers.IO) { sourceFor(g, v, f) }
    if (note != null) Toast.makeText(ctx, note, Toast.LENGTH_LONG).show()
    launchPlayer(ctx, url, g.name, f.name)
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
    // Scroll positions survive opening a film, so Back lands on the same poster in the same row.
    val homeNav = remember { HomeNav() }
    val gridStates = remember { mutableMapOf<Section, androidx.compose.foundation.lazy.grid.LazyGridState>() }
    var update by remember { mutableStateOf<Release?>(null) }
    var section by remember { mutableStateOf(Section.Home) }
    remember { Prefs.applyExtras(ctx) }
    var extrasRev by remember { mutableIntStateOf(0) }
    var disk by remember { mutableStateOf(DiskInfo()) }
    val search = remember { SearchState() }
    val home = remember { HomeData() }
    val catalogs = remember { mapOf(false to CatalogData(false).also { it.filters = Prefs.filters(ctx, false) },
        true to CatalogData(true).also { it.filters = Prefs.filters(ctx, true) }) }
    val titles = remember { mutableMapOf<String, TitleData>() }
    val releases = remember { mutableMapOf<String, ReleasesData>() }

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
    // On-disk marks for posters: refreshed with the library and after the download settings change.
    LaunchedEffect(groups, extrasRev) {
        val g = groups ?: return@LaunchedEffect
        disk = if (!Qbt.on && !Jf.on) DiskInfo() else withContext(Dispatchers.IO) { diskInfo(g) }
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
    // A screen that is shown again gives focus back to what was focused there.
    fun restore(s: Screen) {
        home.focus.pending = true
        catalogs.values.forEach { it.focus.pending = true }
        when (s) {
            Screen.Search -> search.focus.pending = true
            is Screen.Title -> titles[s.film.key]?.focus?.pending = true
            is Screen.Releases -> releases[s.title]?.focus?.pending = true
            else -> {}
        }
    }
    fun push(s: Screen) { restore(s); stack = stack + s }
    BackHandler(enabled = stack.size > 1 || section != Section.Home) {
        if (stack.size > 1) { restore(stack[stack.size - 2]); stack = stack.dropLast(1) }
        else { restore(Screen.Home); section = Section.Home; lastKey.value = null }
    }
    val openServers = { stack = stack + Screen.Servers() }
    val openExtras = { stack = stack + Screen.Extras }
    val openDownloads = { stack = stack + Screen.Downloads }

    val openSearch = { push(Screen.Search) }
    val openFilmPage: (Film) -> Unit = { film ->
        titles.getOrPut(film.key) { TitleData(film) }.focus.pending = true
        push(Screen.Title(film))
    }
    val openGroup: (List<Group>, Int) -> Unit = { list, i -> lastKey.value = list[i].key; push(Screen.Details(list, i)) }
    val played: (Group, Version) -> Unit = { g, v -> reload++; push(Screen.Files(g, v)) }
    val want = Prefs.wantRes(ctx)

    // Films and series only in Jellyfin (downloaded elsewhere) join the Films / Series grids too.
    val all = groups?.let { g -> g + disk.shelf.filter { it.key.startsWith("jf:") } }
    CompositionLocalProvider(LocalDisk provides disk.keys) {
    when (val s = stack.last()) {
        Screen.Search -> SearchScreen(search, all.orEmpty(), openFilmPage, openGroup) { q ->
            releases[q] = ReleasesData(q, null)
            push(Screen.Releases(q, null))
        }
        is Screen.Title -> key(s.film.key) {
            val data = titles.getOrPut(s.film.key) { TitleData(s.film) }
            TitleScreen(data, want, all.orEmpty(), played, allReleases = {
                val t = data.film.name + (data.season?.let { " · сезон $it" } ?: "")
                releases[t] = ReleasesData(t, data.film).also { it.list = data.releases(want) }
                push(Screen.Releases(t, data.film))
            }, openGroup = { g -> openGroup(listOf(g), 0) }, open = openFilmPage)
        }
        is Screen.Releases -> ReleasesScreen(releases.getOrPut(s.title) { ReleasesData(s.title, s.film) }, want, played)
        Screen.Extras -> ExtrasScreen(server) { extrasRev++ }
        Screen.Downloads -> DownloadsScreen(groups.orEmpty()) { g, v -> stack = stack + Screen.Files(g, v) }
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
            groups!!.isEmpty() && !Tmdb.on && !Jk.on -> Offline(server, status, "В TorrServer пока нет торрентов. Добавь их через веб-интерфейс сервера (${server?.url}) или другим клиентом.",
                onRetry = { reload++ }, onServers = openServers)
            else -> {
                val openFilm: (List<Group>, Int) -> Unit = { list, i -> lastKey.value = list[i].key; stack = stack + Screen.Details(list, i) }
                val onUpd: (Release) -> Unit = { r -> stack = stack + Screen.Update(r) }
                MenuShell(section, { section = it }, server, status, update, openServers, onUpd, openExtras, openDownloads, openSearch) {
                    when (section) {
                        Section.Home -> if (Tmdb.on) CatalogHome(home, groups!!, disk.shelf,
                            if (error != null) "Нет связи с TorrServer" else null, update, onUpd, openFilmPage, openGroup)
                        else Home(groups!!, disk.shelf, lastKey, homeNav, server, status,
                            if (error != null) "Нет связи с сервером — показан сохранённый список" else null, openServers, update, onUpd, openFilm)
                        Section.Series -> if (Tmdb.on) CatalogScreen(catalogs.getValue(true), all!!, openFilmPage, openGroup)
                        else GridScreen("Сериалы", all!!.filter { it.isTv }, lastKey,
                            gridStates.getOrPut(Section.Series) { androidx.compose.foundation.lazy.grid.LazyGridState() }, openFilm)
                        Section.Films -> if (Tmdb.on) CatalogScreen(catalogs.getValue(false), all!!, openFilmPage, openGroup)
                        else GridScreen("Фильмы", all!!.filter { !it.isTv }, lastKey,
                            gridStates.getOrPut(Section.Films) { androidx.compose.foundation.lazy.grid.LazyGridState() }, openFilm)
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
fun Home(groups: List<Group>, onDisk: List<Group>, lastKey: State<String?>, nav: HomeNav, server: Server?, status: Probe?, banner: String?,
         onServers: () -> Unit, update: Release?, onUpdate: (Release) -> Unit, open: (List<Group>, Int) -> Unit) {
    val jfOnly = onDisk.filter { it.key.startsWith("jf:") }
    val rows = buildList {
        add("Недавние" to groups.take(15))
        add("На диске" to onDisk)
        add("Сериалы" to groups.filter { it.isTv } + jfOnly.filter { it.isTv })
        add("Фильмы" to groups.filter { !it.isTv } + jfOnly.filter { !it.isTv })
    }.filter { it.second.isNotEmpty() }
    val first = remember { FocusRequester() }
    var focused by remember { mutableStateOf<Group?>(null) }
    // Row to return to: the one the film was opened from (a film can be in "Недавние" and in "Фильмы").
    val target = lastKey.value?.let { k -> nav.lastRow?.takeIf { r -> rows.getOrNull(r)?.second?.any { it.key == k } == true }
        ?: rows.indexOfFirst { r -> r.second.any { it.key == k } } } ?: -1
    // ◀ ▶ on the film page may have moved to a poster that is scrolled out: bring row and poster into view first,
    // so the poster is composed and can take focus.
    LaunchedEffect(Unit) {
        if (target < 0) return@LaunchedEffect
        val idx = rows[target].second.indexOfFirst { it.key == lastKey.value }
        if (nav.col.layoutInfo.visibleItemsInfo.none { it.index == target }) nav.col.scrollToItem(target)
        val rs = nav.row(target)
        if (rs.layoutInfo.visibleItemsInfo.none { it.index == idx }) rs.scrollToItem((idx - 1).coerceAtLeast(0))
    }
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
                modifier = Modifier.align(Alignment.TopStart).padding(start = RAIL, top = 22.dp))
        }
        LazyColumn(state = nav.col, contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            itemsIndexed(rows) { ri, (title, list) ->
                Column {
                    RowTitle(title, Modifier.padding(start = RAIL, bottom = 8.dp))
                    LazyRow(state = nav.row(ri), contentPadding = PaddingValues(start = RAIL, end = 48.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(list, key = { _, g -> g.key }) { i, g ->
                            val restore = remember { FocusRequester() }
                            val mod = when {
                                lastKey.value == g.key && ri == target -> Modifier.focusRequester(restore)
                                ri == 0 && i == 0 && lastKey.value == null -> Modifier.focusRequester(first)
                                else -> Modifier
                            }
                            Poster(g, mod, onFocus = { focused = g }) { nav.lastRow = ri; open(list, i) }
                            if (lastKey.value == g.key && ri == target) LaunchedEffect(Unit) { runCatching { restore.requestFocus() } }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        if (lastKey.value == null) {
            nav.col.scrollToItem(0); nav.row(0).scrollToItem(0)
            runCatching { first.requestFocus() }
        }
    }
}

/** Home scroll state kept by App while a film page is open. */
class HomeNav {
    val col = androidx.compose.foundation.lazy.LazyListState()
    private val rows = mutableMapOf<Int, androidx.compose.foundation.lazy.LazyListState>()
    fun row(i: Int) = rows.getOrPut(i) { androidx.compose.foundation.lazy.LazyListState() }
    var lastRow: Int? = null
}

@Composable
fun Header(g: Group?) {
    Box(Modifier.fillMaxWidth().height(170.dp)) {
        if (g?.backdrop != null) AsyncImage(g.backdrop, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().alpha(0.45f))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, BG))))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(BG, Color.Transparent, Color.Transparent))))
        if (g != null) Column(Modifier.align(Alignment.BottomStart).padding(start = RAIL, end = 300.dp, bottom = 12.dp)) {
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
                else Text(g.name, Modifier.align(Alignment.Center).padding(8.dp), fontSize = 14.sp, lineHeight = 18.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                if (g.key in LocalDisk.current) Text("💾", fontSize = 13.sp, modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                if (g.versions.size > 1) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).background(Color(0xCC000000), androidx.compose.foundation.shape.RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 2.dp)) {
                    Text("×${g.versions.size}", fontSize = 13.sp, color = Color(0xFFFFB300), fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(g.name, fontSize = 11.sp, color = Color(0xFFB8C7D9), lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp))
    }
}

@Composable
fun Details(list: List<Group>, i: Int, go: (Int) -> Unit, pick: (Version) -> Unit) {
    var dir by remember { mutableIntStateOf(1) }
    // qBittorrent download state of the versions (only when qBittorrent is set up), refreshed every 10 s.
    var dl by remember { mutableStateOf(emptyMap<String, Dl>()) }
    var rev by remember { mutableIntStateOf(0) }
    var ask by remember { mutableStateOf(false) }
    if (Qbt.on) LaunchedEffect(rev) {
        while (true) {
            Qbt.client?.let { c -> withContext(Dispatchers.IO) { runCatching { c.states() } }.onSuccess { dl = it } }
            delay(10_000)
        }
    }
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
            DetailsPage(list, idx, dl, pick) { ask = true }
        }

        val g = list[i]
        HintBar(buildList {
            if (g.versions.size > 1) add("▲▼" to "версия")
            add("OK" to if (g.isTv) "серии" else "смотреть")
            if (Qbt.on && !g.key.startsWith("jf:")) add("▲" to "скачать на диск")
            if (list.size > 1) add("◀ ▶" to "другие фильмы · ${i + 1} из ${list.size}")
            add("Назад" to "к списку")
        }, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
    }
    if (ask) DiskDialog(list[i], dl, onChanged = { rev++ }, open = pick) { ask = false }
}

@Composable
private fun DetailsPage(list: List<Group>, i: Int, dl: Map<String, Dl>, pick: (Version) -> Unit, download: () -> Unit) {
    val g = list[i]
    val first = remember(g.key) { FocusRequester() }
    val jfOnly = g.key.startsWith("jf:")
    val canDl = Qbt.on && !jfOnly
    // Jellyfin-only films load their overview here (the library index does not carry it).
    var about by remember(g.key) { mutableStateOf(g.overview) }
    if (jfOnly && about.isEmpty()) LaunchedEffect(g.key) {
        about = withContext(Dispatchers.IO) { runCatching { Jf.overview(g.key.removePrefix("jf:")) }.getOrDefault("") }
    }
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
                    if (about.isNotEmpty()) Text(about, fontSize = 11.sp, color = DIM, maxLines = if (canDl) 3 else 5, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp)
                    if (canDl) {
                        // Summary of this film's downloads on the button itself.
                        val st = g.versions.mapNotNull { dl[it.hash.lowercase()] }
                        val label = when {
                            st.any { it.done } -> "💾 На диске"
                            st.isNotEmpty() -> dlLabel(st.maxBy { it.progress }) + " · загрузка"
                            else -> "⬇ Скачать на диск"
                        }
                        Button(onClick = download, modifier = Modifier.padding(top = 8.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) { Text(label, fontSize = 13.sp) }
                    }
                }
            }
            RowTitle(if (g.versions.size > 1) "Версии · ${g.versions.size}" else "Версия", Modifier.padding(top = 14.dp, bottom = 6.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(g.versions, key = { _, v -> v.hash }) { vi, v ->
                    val st = dl[v.hash.lowercase()]
                    ListItem(selected = false, onClick = { pick(v) },
                        trailingContent = st?.let { d -> { Text(dlLabel(d), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            color = if (d.done) GREEN else if (d.error) RED else AMBER) } },
                        modifier = if (vi == 0) Modifier.focusRequester(first) else Modifier,
                        colors = rowColors(), border = rowBorder(), scale = rowScale(), shape = rowShapeC(),
                        headlineContent = { Badges(v.quality.ifEmpty { "—" }) },
                        supportingContent = { Text(if (jfOnly) "Jellyfin · уже на диске" else cleanTitle(v.title), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 10.sp, color = DIM) })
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
    if (v.hash.startsWith("jf:")) return JfFiles(g, v.hash.removePrefix("jf:"))
    val ctx = LocalContext.current
    var files by remember { mutableStateOf<List<VFile>?>(null) }
    var viewed by remember { mutableStateOf(emptySet<Int>()) }
    var err by remember { mutableStateOf<String?>(null) }
    var autoPlayed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(v.hash) {
        runCatching { withContext(Dispatchers.IO) { loadFiles(v.hash) to loadViewed(v.hash) } }
            .onSuccess { (f, w) -> files = f; viewed = w }
            .onFailure { err = it.message ?: it.toString() }
    }
    val fs = files
    // A film with one video file plays straight away.
    // The effect must not depend on [autoPlayed]: leaving composition would cancel it before the player starts.
    LaunchedEffect(fs) {
        if (fs == null || fs.size != 1 || autoPlayed) return@LaunchedEffect
        autoPlayed = true
        withContext(Dispatchers.IO) { setViewed(v.hash, fs[0].id) }
        Prefs.addWatched(ctx, v.hash)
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
                            Prefs.addWatched(ctx, v.hash)
                            Thread { setViewed(v.hash, f.id) }.start()
                            scope.launch { play(ctx, g, v, f) }
                        }, modifier = if (i == next) Modifier.focusRequester(fr) else Modifier,
                            colors = rowColors(), border = rowBorder(), scale = rowScale(), shape = rowShapeC(),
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

/** A film / series that is only in Jellyfin: a film plays straight away from disk, a series lists its episodes. */
@Composable
fun JfFiles(g: Group, id: String) {
    val ctx = LocalContext.current
    var eps by remember { mutableStateOf<List<JfEpisode>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(id) {
        if (!g.isTv) { launchPlayer(ctx, Jf.streamUrl(id), g.name, g.name); eps = emptyList(); return@LaunchedEffect }
        runCatching { withContext(Dispatchers.IO) { Jf.episodes(id) } }.onSuccess { eps = it }.onFailure { err = it.message ?: it.toString() }
    }
    Box(Modifier.fillMaxSize().background(BG)) {
        if (g.backdrop != null) AsyncImage(g.backdrop, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().alpha(0.18f))
        Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 28.dp)) {
            Text(g.name, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = TEXT, modifier = Modifier.padding(bottom = 14.dp))
            val list = eps
            when {
                err != null -> Text("Ошибка: $err", color = RED)
                list == null -> Text("Загружаю серии…", color = DIM, fontSize = 16.sp)
                !g.isTv -> Text("Запускаю с диска (Jellyfin)…", color = DIM, fontSize = 16.sp)
                list.isEmpty() -> Text("В Jellyfin нет серий этого сериала", color = DIM)
                else -> {
                    val next = list.indexOfFirst { !it.played }.coerceAtLeast(0)
                    val fr = remember { FocusRequester() }
                    val ls = rememberLazyListState()
                    LazyColumn(state = ls, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                        itemsIndexed(list) { i, e ->
                            val label = listOfNotNull(e.season?.let { "Сезон $it" }, e.number?.let { "Серия $it" }).joinToString(" · ")
                            ListItem(selected = false, onClick = { launchPlayer(ctx, Jf.streamUrl(e.id), g.name, e.name) },
                                modifier = if (i == next) Modifier.focusRequester(fr) else Modifier,
                                colors = rowColors(), border = rowBorder(), scale = rowScale(), shape = rowShapeC(),
                                headlineContent = { Text(label.ifEmpty { e.name }, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, color = if (e.played) DIM else TEXT) },
                                supportingContent = if (label.isNotEmpty()) ({ Text(e.name, fontSize = 10.sp, color = DIM, maxLines = 1, overflow = TextOverflow.Ellipsis) }) else null,
                                leadingContent = {
                                    Box(Modifier.size(26.dp).background(if (e.played) Color(0x334CAF50) else Color(0x33FFB300), androidx.compose.foundation.shape.CircleShape),
                                        contentAlignment = Alignment.Center) {
                                        Text(if (e.played) "✓" else "▶", fontSize = 12.sp, color = if (e.played) GREEN else AMBER)
                                    }
                                })
                        }
                    }
                    LaunchedEffect(list) { ls.scrollToItem(next); delay(50); runCatching { fr.requestFocus() } }
                }
            }
        }
    }
}
