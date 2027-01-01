package house.kino

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Catalogue data of the home screen, kept by App between visits. */
class HomeData {
    var trending by mutableStateOf<List<Film>?>(null)
    var movies by mutableStateOf<List<Film>?>(null)
    var shows by mutableStateOf<List<Film>?>(null)
    var genres by mutableStateOf(emptyMap<Int, String>())
    var error by mutableStateOf<String?>(null)
    var hero by mutableIntStateOf(0)
    var loaded = 0L
    val focus = Focus()

    suspend fun load() {
        if (System.currentTimeMillis() - loaded < 3600_000 && movies != null) return
        error = null
        suspend fun <T> io(block: () -> T): T? = runCatching { withContext(Dispatchers.IO) { block() } }
            .onFailure { error = it.message ?: it.javaClass.simpleName }.getOrNull()
        io { (Tmdb.genres(false) + Tmdb.genres(true)).toMap() }?.let { genres = it }
        movies = io { Tmdb.newMovies() } ?: movies ?: emptyList()
        shows = io { Tmdb.newShows() } ?: shows ?: emptyList()
        trending = io { Tmdb.trending() } ?: trending ?: emptyList()
        if (error == null) loaded = System.currentTimeMillis()
    }
}

/** Home with the catalogue: a featured banner, new releases, then the user's own shelf. */
@Composable
fun CatalogHome(data: HomeData, library: List<Group>, onDisk: List<Group>, banner: String?, update: Release?,
                onUpdate: (Release) -> Unit, open: (Film) -> Unit, openGroup: (List<Group>, Int) -> Unit) {
    val ctx = LocalContext.current
    val f = data.focus
    LaunchedEffect(Unit) { data.load() }
    val owned = remember(library) { library.map { it.key }.toSet() }
    val watched = remember(library) { Prefs.watched(ctx) }
    val resume = library.mapNotNull { g -> g.versions.mapNotNull { watched[it.hash] }.maxOrNull()?.let { g to it } }
        .sortedByDescending { it.second }.map { it.first }.take(15)
    // The banner shows new films that have a backdrop.
    val featured = data.movies.orEmpty().filter { it.backdropPath.isNotEmpty() && it.overview.isNotEmpty() }.take(6)

    PageScroll {
        LazyColumn(Modifier.fillMaxSize(), state = f.col, contentPadding = PaddingValues(bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Hero(featured, data, banner ?: data.error?.let { "Каталог: $it" }, update, onUpdate, open)
            }
            if (resume.isNotEmpty()) item { GroupRow("Продолжить", "resume", resume, f, openGroup) }
            item { FilmRow("Новые фильмы", "movies", data.movies, f, owned, open = open) }
            item { FilmRow("Новые сериалы", "shows", data.shows, f, owned, open = open) }
            item { FilmRow("Популярное за неделю", "trending", data.trending, f, owned, open = open) }
            if (library.isNotEmpty()) item { GroupRow("Мои недавние", "recent", library.take(20), f, openGroup) }
            if (onDisk.isNotEmpty()) item { GroupRow("На диске", "disk", onDisk, f, openGroup) }
        }
    }
}

@Composable
private fun Hero(featured: List<Film>, data: HomeData, banner: String?, update: Release?, onUpdate: (Release) -> Unit, open: (Film) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    // Rotates only while nobody is on the banner.
    LaunchedEffect(featured.size, focused) {
        while (!focused && featured.size > 1) { delay(8000); data.hero = (data.hero + 1) % featured.size }
    }
    val film = featured.getOrNull(data.hero % maxOf(featured.size, 1))
    Box(Modifier.fillMaxWidth().height(300.dp).onFocusChanged { focused = it.hasFocus }) {
        Crossfade(film?.backdrop, animationSpec = tween(600), label = "hero") { bd ->
            if (bd != null) AsyncImage(bd, null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to BG, 0.45f to Color(0xCC0B0E13), 0.8f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to BG)))
        Column(Modifier.align(Alignment.BottomStart).padding(start = RAIL, bottom = 6.dp).widthIn(max = 460.dp)) {
            if (film != null) {
                Text("НОВИНКА", fontSize = 10.sp, letterSpacing = 2.sp, color = AMBER, fontWeight = FontWeight.Bold)
                Text(film.name, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 34.sp)
                Text(listOf(if (film.rating.isEmpty()) "" else "★ ${film.rating}", film.year,
                    film.genres.mapNotNull { data.genres[it] }.take(3).joinToString(", ")).filter { it.isNotEmpty() }.joinToString("  ·  "),
                    fontSize = 12.sp, color = SOFT, modifier = Modifier.padding(vertical = 4.dp))
                Text(film.overview, fontSize = 12.sp, color = DIM, maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // One button: the film page starts the search for releases and shows what will play.
                    Chip("▶  Открыть", Modifier.remembered(data.focus, "hero", initial = true), active = true) { open(film) }
                    if (featured.size > 1) Chip("Следующий  ›", Modifier.remembered(data.focus, "hero-next")) { data.hero = (data.hero + 1) % featured.size }
                }
            }
        }
        Column(Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 32.dp), horizontalAlignment = Alignment.End) {
            if (update != null) Chip("⬆ Обновление ${update.version}", active = true) { onUpdate(update) }
            if (banner != null) Text(banner, fontSize = 12.sp, color = RED)
        }
    }
}

@Composable
private fun GroupRow(title: String, id: String, list: List<Group>, f: Focus, open: (List<Group>, Int) -> Unit) {
    Column {
        RowTitle(title, Modifier.padding(start = RAIL, bottom = 8.dp))
        SideScroll {
            LazyRow(state = f.row(id), contentPadding = PaddingValues(start = RAIL, end = 48.dp, top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(list, key = { _, g -> g.key }) { i, g ->
                    Poster(g, Modifier.remembered(f, "$id/${g.key}"), onFocus = {}) { open(list, i) }
                }
            }
        }
    }
}
