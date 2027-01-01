package house.kino

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Film page state kept by App: details, found releases, chosen season. */
class TitleData(val film: Film) {
    var info by mutableStateOf<FilmInfo?>(null)
    var hits by mutableStateOf<List<Hit>?>(null)
    var error by mutableStateOf<String?>(null)
    var season by mutableStateOf<Int?>(null)
    var msg by mutableStateOf<String?>(null)
    var adding by mutableStateOf(false)
    val focus = Focus()

    fun releases(want: Int): List<Rel>? = hits?.let {
        rank(it, setOf(normName(film.name), normName(film.original)), film.year.toIntOrNull(), film.tv, season, want)
    }

    suspend fun load() {
        if (info == null) runCatching { withContext(Dispatchers.IO) { Tmdb.info(film.id, film.tv) } }.onSuccess {
            info = it
            if (film.tv && season == null) season = it.seasons.lastOrNull()
        }.onFailure { error = it.message }
        if (hits == null && Jk.on) runCatching { findHits(film) }
            .onSuccess { hits = it }.onFailure { error = "Jackett: ${it.message ?: it.javaClass.simpleName}" }
    }
}

/** Russian and original names are searched side by side: trackers know one or the other. */
private suspend fun findHits(f: Film): List<Hit> = coroutineScope {
    val queries = listOf(f.name, f.original).distinct().map { if (f.tv || f.year.isEmpty()) it else "$it ${f.year}" }
    val answers = queries.map { q -> async(Dispatchers.IO) { runCatching { Jk.search(q) } } }.map { it.await() }
    if (answers.all { it.isFailure }) throw answers.first().exceptionOrNull()!!
    answers.flatMap { it.getOrDefault(emptyList()) }
}

/** Adds the first release TorrServer accepts (up to three tries) and opens its files. */
suspend fun addBest(list: List<Rel>, film: Film?, say: (String?) -> Unit, opened: (Group, Version) -> Unit) {
    var last = "нет раздач"
    for ((n, r) in list.take(3).withIndex()) {
        say(if (n == 0) "Добавляю в TorrServer…" else "Не вышло, пробую следующую раздачу…")
        val res = runCatching { withContext(Dispatchers.IO) { addTorrent(Jk.source(r.hit), r.hit.title, film) } }
        res.onSuccess { hash ->
            say(null)
            val (q, rank) = quality(r.hit.title, r.hit.size)
            val v = Version(hash, r.hit.title, r.hit.size, System.currentTimeMillis() / 1000, film?.poster(), q, rank)
            opened(Group(film?.key ?: "t:$hash", film?.name ?: r.hit.title, film?.year ?: "", film?.poster(), film?.backdrop,
                film?.overview ?: "", film?.rating ?: "", film?.tv ?: (r.seasons != null), listOf(v)), v)
            return
        }.onFailure { last = it.message ?: it.javaClass.simpleName }
    }
    say("Не удалось добавить: $last")
}

private fun short(r: Rel) = listOfNotNull(
    when (r.res) { 2160 -> "4K"; 1080 -> "1080p"; 720 -> "720p"; else -> null },
    if (r.dv) "DV" else if (r.hdr) "HDR" else null,
    gb(r.hit.size).ifEmpty { null },
).joinToString(" · ")

@Composable
fun TitleScreen(data: TitleData, want: Int, library: List<Group>, opened: (Group, Version) -> Unit,
                allReleases: () -> Unit, openGroup: (Group) -> Unit, open: (Film) -> Unit) {
    val scope = rememberCoroutineScope()
    val f = data.focus
    val film = data.info?.film ?: data.film
    val mine = library.firstOrNull { it.key == film.key }
    val owned = remember(library) { library.map { it.key }.toSet() }
    LaunchedEffect(Unit) { data.load() }
    val list = data.releases(want)
    val good = list.orEmpty().filter { !it.cam }
    val best = good.firstOrNull()
    // Nothing but cinema copies: say so instead of offering to watch one.
    val camOnly = if (best == null) list?.firstOrNull()?.let { camKind(it.hit.title) } else null

    Box(Modifier.fillMaxSize().background(BG)) {
        if (film.backdrop != null) AsyncImage(film.backdrop, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().alpha(0.55f))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to BG, 0.5f to Color(0xD90B0E13), 1f to Color(0x330B0E13))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 0.85f to BG)))
        PageScroll {
            LazyColumn(state = f.col, contentPadding = PaddingValues(top = 36.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item {
                    Column(Modifier.padding(start = 56.dp).widthIn(max = 560.dp)) {
                        Text(film.name, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 34.sp)
                        if (film.original != film.name) Text(film.original, fontSize = 12.sp, color = DIM)
                        val mins = data.info?.runtime ?: 0
                        Text(listOf(if (film.rating.isEmpty()) "" else "★ ${film.rating}", film.year,
                            if (mins > 0) "${mins / 60} ч ${mins % 60} мин" else "",
                            data.info?.genreNames?.joinToString(", ") { it.replaceFirstChar(Char::uppercase) } ?: "")
                            .filter { it.isNotEmpty() }.joinToString("  ·  "), fontSize = 12.sp, color = SOFT, modifier = Modifier.padding(vertical = 6.dp))
                        Text(film.overview, fontSize = 13.sp, color = SOFT, maxLines = 5, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
                        data.info?.cast?.takeIf { it.isNotEmpty() }?.let {
                            Text("В ролях: " + it.joinToString(", "), fontSize = 11.sp, color = DIM, maxLines = 2, modifier = Modifier.padding(top = 6.dp))
                        }
                        val seasons = data.info?.seasons.orEmpty()
                        if (film.tv && seasons.size > 1) SideScroll { LazyRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                            state = f.row("seasons"), contentPadding = PaddingValues(4.dp)) {
                            itemsIndexed(seasons) { _, n -> Chip("Сезон $n", Modifier.remembered(f, "s$n"), data.season == n) { data.season = n; data.msg = null } }
                        } }
                        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val watch = when {
                                !Jk.on -> "Поиск раздач не подключён"
                                data.hits == null && data.error == null -> "Ищу раздачи…"
                                camOnly != null -> "⚠  Только экранка ($camOnly)"
                            best == null -> "Раздач не нашлось"
                                else -> "▶  Смотреть · ${short(best)}"
                            }
                            Chip(watch, Modifier.remembered(f, "watch", initial = true), active = best != null) {
                                if (camOnly != null) allReleases()
                            else if (best != null && !data.adding) scope.launch {
                                    data.adding = true
                                    addBest(good, film, { data.msg = it }, opened)
                                    data.adding = false
                                }
                            }
                            if (!list.isNullOrEmpty()) Chip("Все раздачи · ${list.size}", Modifier.remembered(f, "all")) { allReleases() }
                            if (mine != null) Chip("В моей библиотеке", Modifier.remembered(f, "mine")) { openGroup(mine) }
                        }
                        (data.msg ?: data.error)?.let { Text(it, fontSize = 12.sp, color = AMBER, modifier = Modifier.padding(top = 8.dp)) }
                        if (best != null && data.msg == null) Text(best.hit.title, fontSize = 10.sp, color = DIM, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                    }
                }
                item { FilmRow("Похожие", "similar", data.info?.similar.orEmpty(), f, owned, 56.dp, open) }
            }
        }
    }
}

/** State of the releases list: filters are kept while the user is inside a file list. */
class ReleasesData(val title: String, val film: Film?) {
    var list by mutableStateOf<List<Rel>?>(null)
    var error by mutableStateOf<String?>(null)
    var res by mutableIntStateOf(0)
    var hdr by mutableStateOf(false)
    var voice by mutableStateOf("")
    var maxGb by mutableIntStateOf(0)
    var sort by mutableStateOf("best")
    var msg by mutableStateOf<String?>(null)
    var adding by mutableStateOf(false)
    val focus = Focus()
}

private val RES = listOf(0 to "Любое", 2160 to "4K", 1080 to "1080p", 720 to "720p")
private val VOICE = listOf("" to "Любая", "dub" to "Дубляж", "multi" to "Многоголосая", "ru" to "Любая русская")
private val SIZE = listOf(0 to "Любой", 5 to "до 5 ГБ", 15 to "до 15 ГБ", 30 to "до 30 ГБ", 60 to "до 60 ГБ")
private val SORT = listOf("best" to "Лучшие", "seeds" to "По сидам", "size" to "По размеру")

@Composable
fun ReleasesScreen(data: ReleasesData, want: Int, opened: (Group, Version) -> Unit) {
    val scope = rememberCoroutineScope()
    val f = data.focus
    var panel by remember { mutableStateOf("") }
    // Without a film (direct search) the list is filled from Jackett here.
    LaunchedEffect(Unit) {
        if (data.list == null) runCatching { withContext(Dispatchers.IO) { Jk.search(data.title) } }
            .onSuccess { hits -> data.list = hits.map(::parseRelease).sortedByDescending { score(it, want) } }
            .onFailure { data.error = "Jackett: ${it.message ?: it.javaClass.simpleName}"; data.list = emptyList() }
    }
    val all = data.list
    val shown = all.orEmpty().filter { r ->
        (data.res == 0 || r.res == data.res) && (!data.hdr || r.hdr || r.dv) &&
            when (data.voice) { "dub" -> r.dub; "multi" -> r.multi; "ru" -> r.russian; else -> true } &&
            (data.maxGb == 0 || r.hit.size <= data.maxGb * 1073741824L)
    }.let { l -> when (data.sort) { "seeds" -> l.sortedByDescending { it.hit.seeders }; "size" -> l.sortedByDescending { it.hit.size }; else -> l } }

    Column(Modifier.fillMaxSize().background(BG).padding(start = 48.dp, end = 48.dp, top = 24.dp)) {
        RowTitle(data.title + if (all != null) "  ·  ${shown.size} из ${all.size}" else "", Modifier.padding(start = 16.dp, bottom = 10.dp))
        Row(Modifier.padding(start = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(if (data.res == 0) "Качество" else RES.first { it.first == data.res }.second, Modifier.remembered(f, "res", initial = true), data.res != 0) { panel = "res" }
            Chip("HDR / DV", Modifier.remembered(f, "hdr"), data.hdr) { data.hdr = !data.hdr }
            Chip(if (data.voice.isEmpty()) "Озвучка" else VOICE.first { it.first == data.voice }.second, Modifier.remembered(f, "voice"), data.voice.isNotEmpty()) { panel = "voice" }
            Chip(if (data.maxGb == 0) "Размер" else "до ${data.maxGb} ГБ", Modifier.remembered(f, "size"), data.maxGb > 0) { panel = "size" }
            Chip(SORT.first { it.first == data.sort }.second, Modifier.remembered(f, "sort"), data.sort != "best") { panel = "sort" }
        }
        (data.msg ?: data.error)?.let { Text(it, fontSize = 12.sp, color = AMBER, modifier = Modifier.padding(top = 8.dp)) }
        if (all == null) Text("Ищу… опрашиваю трекеры", color = DIM, modifier = Modifier.padding(top = 16.dp))
        else if (shown.isEmpty()) Text("Нет подходящих раздач", color = DIM, modifier = Modifier.padding(top = 16.dp))
        LazyColumn(state = f.col, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp)) {
            itemsIndexed(shown) { _, r ->
                ListItem(selected = false, onClick = {
                    if (!data.adding) scope.launch {
                        data.adding = true
                        addBest(listOf(r), data.film, { data.msg = it }, opened)
                        data.adding = false
                    }
                }, modifier = Modifier.remembered(f, "r/" + r.hit.title + r.hit.size),
                    colors = rowColors(), border = rowBorder(), scale = rowScale(), shape = rowShapeC(),
                    headlineContent = { Text(r.hit.title, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                            Badges(quality(r.hit.title, r.hit.size).first)
                            if (r.dub) Badge("Дубляж") else if (r.multi) Badge("Многоголосая")
                            Text(r.hit.tracker, fontSize = 10.sp, color = DIM)
                        }
                    },
                    trailingContent = { Text("▲ ${r.hit.seeders}", fontSize = 13.sp, color = if (r.hit.seeders > 0) GREEN else DIM) })
            }
        }
    }

    when (panel) {
        "res" -> PickPanel("Качество", RES, data.res, { data.res = it }) { panel = "" }
        "voice" -> PickPanel("Озвучка", VOICE, data.voice, { data.voice = it }) { panel = "" }
        "size" -> PickPanel("Размер", SIZE, data.maxGb, { data.maxGb = it }) { panel = "" }
        "sort" -> PickPanel("Сортировка", SORT, data.sort, { data.sort = it }) { panel = "" }
    }
}
