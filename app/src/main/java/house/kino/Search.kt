package house.kino

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Search state kept by App, so Back from a film lands on the same results. */
class SearchState {
    var query by mutableStateOf("")
    var films by mutableStateOf<List<Film>>(emptyList())
    var found by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    var layout by mutableIntStateOf(0)
    val focus = Focus()
}

private val LAYOUTS = listOf(
    "РУС" to "абвгдежзийклмнопрстуфхцчшщъыьэюя",
    "ENG" to "abcdefghijklmnopqrstuvwxyz",
    "123" to "1234567890-:.,!?'&",
)

@Composable
private fun Key(text: String, modifier: Modifier, width: Int = 38, onClick: () -> Unit) =
    Surface(onClick = onClick, modifier = modifier.size(width.dp, 34.dp), shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF171D25), contentColor = TEXT,
            focusedContainerColor = AMBER, focusedContentColor = Color(0xFF1A1200))) {
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().align(Alignment.Center))
    }

/**
 * Remote-friendly search: own keyboard on the left, posters from the catalogue that follow the typing on the right.
 * Titles already in the library come first. [direct] searches the trackers by the typed text.
 */
@Composable
fun SearchScreen(state: SearchState, library: List<Group>, open: (Film) -> Unit, openGroup: (List<Group>, Int) -> Unit, direct: (String) -> Unit) {
    val ctx = LocalContext.current
    val f = state.focus
    var recent by remember { mutableStateOf(Prefs.recent(ctx)) }
    val owned = remember(library) { library.map { it.key }.toSet() }
    val q = state.query.trim()
    val norm = normName(q)
    val mine = if (norm.length < 2) emptyList() else library.filter { g ->
        normName(g.name).contains(norm) || g.versions.any { v -> altNames(v.title).any { it.contains(norm) } }
    }.take(12)
    val mineKeys = mine.map { it.key }.toSet()
    val films = state.films.filter { it.key !in mineKeys }

    LaunchedEffect(q) {
        if (q == state.found) return@LaunchedEffect
        if (!Tmdb.on || q.length < 2) { state.films = emptyList(); state.found = q; return@LaunchedEffect }
        delay(350)
        runCatching { withContext(Dispatchers.IO) { Tmdb.search(q) } }
            .onSuccess { state.films = it; state.found = q; state.error = null }
            .onFailure { state.error = it.message ?: it.javaClass.simpleName }
    }
    fun remember() { if (q.length >= 2) { Prefs.addRecent(ctx, q); recent = Prefs.recent(ctx) } }

    val voice = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
    }
    val canSpeak = remember { voice.resolveActivity(ctx.packageManager) != null }
    val speak = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { state.query = it }
    }

    Row(Modifier.fillMaxSize().background(BG).padding(start = 40.dp, top = 24.dp)) {
        Column(Modifier.width(270.dp).fillMaxHeight()) {
            Text(q.ifEmpty { "Название фильма…" }, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (q.isEmpty()) DIM else TEXT,
                maxLines = 2, modifier = Modifier.height(56.dp))
            val keys = LAYOUTS[state.layout].second.toList().chunked(6)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                keys.forEachIndexed { row, chars ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        chars.forEachIndexed { i, c -> Key("$c", Modifier.remembered(f, "k$row-$i", initial = row == 0 && i == 0)) { state.query += c } }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Key("␣", Modifier.remembered(f, "space"), 80) { if (state.query.isNotEmpty()) state.query += " " }
                    Key("⌫", Modifier.remembered(f, "del"), 80) { state.query = state.query.dropLast(1) }
                    Key("✕", Modifier.remembered(f, "clear"), 80) { state.query = "" }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val next = (state.layout + 1) % LAYOUTS.size
                    Key(LAYOUTS[next].first, Modifier.remembered(f, "layout"), 80) { state.layout = next }
                    if (canSpeak) Key("🎤 Голос", Modifier.remembered(f, "mic"), 164) { runCatching { speak.launch(voice) } }
                }
            }
            if (Jk.on && q.length >= 2) Chip("Искать в раздачах", Modifier.padding(top = 10.dp).remembered(f, "direct")) { remember(); direct(q) }
            if (q.isEmpty() && recent.isNotEmpty()) Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                recent.take(3).forEach { r -> Chip("↺ $r", Modifier.remembered(f, "h/$r")) { state.query = r } }
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            state.error?.let { Text("Каталог: $it", fontSize = 12.sp, color = RED) }
            if (q.length >= 2 && q == state.found && mine.isEmpty() && films.isEmpty())
                Text(if (Tmdb.on) "В каталоге не нашлось. Попробуй «Искать в раздачах»." else "В библиотеке нет. Нажми «Искать в раздачах».", color = DIM)
            LazyVerticalGrid(state = f.grid, columns = GridCells.FixedSize(108.dp),
                contentPadding = PaddingValues(top = 10.dp, start = 8.dp, end = 32.dp, bottom = 40.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                itemsIndexed(mine, key = { _, g -> "g" + g.key }) { i, g ->
                    Poster(g, Modifier.remembered(f, "g/${g.key}"), onFocus = {}) { remember(); openGroup(mine, i) }
                }
                itemsIndexed(films, key = { _, m -> m.key }) { _, m ->
                    FilmCard(m, m.key in owned, Modifier.remembered(f, "c/${m.key}")) { remember(); open(m) }
                }
            }
        }
    }
}
