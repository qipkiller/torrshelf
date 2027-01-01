package house.kino

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** One catalogue section (films or series): filters, loaded pages, and the "my shelf" tab. */
class CatalogData(val tv: Boolean) {
    var filters by mutableStateOf(Filters())
    var shelf by mutableStateOf(false)
    var films by mutableStateOf<List<Film>?>(null)
    var genres by mutableStateOf(emptyList<Pair<Int, String>>())
    var error by mutableStateOf<String?>(null)
    var page by mutableIntStateOf(1)
    var end = false
    var loadedFor: Pair<Filters, Int>? = null
    val focus = Focus()

    fun set(f: Filters) {
        if (f == filters) return
        filters = f; films = null; page = 1; end = false
    }

    suspend fun load() {
        val want = filters to page
        if (loadedFor == want && films != null) return
        runCatching { withContext(Dispatchers.IO) { Tmdb.discover(tv, want.first, want.second) } }
            .onSuccess { r ->
                error = null; loadedFor = want; end = r.isEmpty()
                films = (if (want.second == 1) r else films.orEmpty() + r).distinctBy { it.id }
            }
            .onFailure { error = it.message ?: it.javaClass.simpleName; if (films == null) films = emptyList() }
    }
}

private val SORTS = listOf("popular" to "Популярные", "new" to "Сначала новые", "rating" to "По рейтингу")
private val COUNTRIES = listOf("" to "Любая", "US" to "США", "GB" to "Великобритания", "RU" to "Россия", "SU" to "СССР", "FR" to "Франция",
    "DE" to "Германия", "IT" to "Италия", "ES" to "Испания", "KR" to "Южная Корея", "JP" to "Япония", "CN" to "Китай", "IN" to "Индия",
    "RO" to "Румыния", "TR" to "Турция")
private val RATINGS = listOf(0 to "Любой", 5 to "от 5", 6 to "от 6", 7 to "от 7", 8 to "от 8")
private fun years(): List<Pair<String, String>> {
    val now = LocalDate.now().year
    return listOf("" to "Любой") + (now downTo now - 7).map { "$it" to "$it" } +
        listOf("2010-е", "2000-е", "1990-е", "1980-е", "1970-е").map { it to it }
}

@Composable
fun CatalogScreen(data: CatalogData, library: List<Group>, open: (Film) -> Unit, openGroup: (List<Group>, Int) -> Unit) {
    val ctx = LocalContext.current
    val f = data.focus
    val title = if (data.tv) "Сериалы" else "Фильмы"
    val mine = library.filter { it.isTv == data.tv }
    val owned = remember(library) { library.map { it.key }.toSet() }
    var panel by remember { mutableStateOf("") }
    val x = data.filters

    LaunchedEffect(data.filters, data.page) { data.load() }
    LaunchedEffect(Unit) { if (data.genres.isEmpty()) data.genres = withContext(Dispatchers.IO) { runCatching { Tmdb.genres(data.tv) }.getOrDefault(emptyList()) } }

    fun set(n: Filters) { data.set(n); Prefs.setFilters(ctx, data.tv, n) }

    Column(Modifier.fillMaxSize().background(BG).padding(start = RAIL, top = 20.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RowTitle(title, Modifier.padding(end = 12.dp, top = 6.dp))
            Chip("Каталог", Modifier.remembered(f, "tab-catalog", initial = true), active = !data.shelf) { data.shelf = false }
            Chip("Моя полка · ${mine.size}", Modifier.remembered(f, "tab-shelf"), active = data.shelf) { data.shelf = true }
        }
        if (!data.shelf) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(data.genres.firstOrNull { it.first == x.genre }?.second ?: "Жанр", Modifier.remembered(f, "f-genre"), x.genre > 0) { panel = "genre" }
            Chip(x.year.ifEmpty { "Год" }, Modifier.remembered(f, "f-year"), x.year.isNotEmpty()) { panel = "year" }
            Chip(if (x.country.isEmpty()) "Страна" else COUNTRIES.first { it.first == x.country }.second, Modifier.remembered(f, "f-country"), x.country.isNotEmpty()) { panel = "country" }
            Chip(if (x.rating == 0) "Рейтинг" else "★ от ${x.rating}", Modifier.remembered(f, "f-rating"), x.rating > 0) { panel = "rating" }
            Chip(SORTS.first { it.first == x.sort }.second, Modifier.remembered(f, "f-sort"), x.sort != "popular") { panel = "sort" }
            if (x != Filters()) Chip("✕ Сбросить", Modifier.remembered(f, "f-reset")) { set(Filters()) }
        }
        data.error?.let { if (!data.shelf) Text("Каталог: $it", fontSize = 12.sp, color = RED, modifier = Modifier.padding(top = 8.dp)) }

        val films = data.films
        if (!data.shelf && films == null) Skeleton(Modifier.padding(top = 20.dp))
        else if (!data.shelf && films!!.isEmpty()) Text("Ничего не нашлось. Сбрось часть фильтров.", color = DIM, modifier = Modifier.padding(top = 20.dp))
        else LazyVerticalGrid(state = if (data.shelf) rememberShelfState() else f.grid, columns = GridCells.FixedSize(108.dp),
            contentPadding = PaddingValues(top = 14.dp, end = 40.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (data.shelf) itemsIndexed(mine, key = { _, g -> g.key }) { i, g ->
                Poster(g, Modifier.remembered(f, "g/${g.key}"), onFocus = {}) { openGroup(mine, i) }
            } else itemsIndexed(films.orEmpty(), key = { _, m -> m.id }) { i, m ->
                // Load the next page a couple of rows before the end.
                if (i >= films.orEmpty().size - 12 && !data.end) LaunchedEffect(films.orEmpty().size) {
                    if (data.loadedFor?.second == data.page) data.page++
                }
                FilmCard(m, m.key in owned, Modifier.remembered(f, "c/${m.id}")) { open(m) }
            }
        }
    }

    when (panel) {
        "genre" -> PickPanel("Жанр", listOf(0 to "Любой") + data.genres, x.genre, { set(x.copy(genre = it)) }) { panel = "" }
        "year" -> PickPanel("Год", years(), x.year, { set(x.copy(year = it)) }) { panel = "" }
        "country" -> PickPanel("Страна", COUNTRIES, x.country, { set(x.copy(country = it)) }) { panel = "" }
        "rating" -> PickPanel("Рейтинг TMDB", RATINGS, x.rating, { set(x.copy(rating = it)) }) { panel = "" }
        "sort" -> PickPanel("Сортировка", SORTS, x.sort, { set(x.copy(sort = it)) }) { panel = "" }
    }
}

@Composable
private fun rememberShelfState() = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
