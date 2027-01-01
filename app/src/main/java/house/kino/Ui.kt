package house.kino

import androidx.tv.material3.ListItemDefaults
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.*
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

/**
 * Focus and scroll position of one screen, kept by App so Back lands where the user was.
 * [pending] is set when the screen is shown again; the matching element takes focus once.
 */
class Focus {
    var last: String? = null
    var pending = true
    val col = LazyListState()
    val grid = LazyGridState()
    private val rows = mutableMapOf<String, LazyListState>()
    fun row(id: String) = rows.getOrPut(id) { LazyListState() }
}

@Composable
fun Modifier.remembered(f: Focus, id: String, initial: Boolean = false): Modifier {
    val fr = remember { FocusRequester() }
    var has by remember { mutableStateOf(false) }
    LaunchedEffect(initial) {
        if (!f.pending || !(f.last == id || (f.last == null && initial))) return@LaunchedEffect
        // Inside a lazy list the element may not be placed yet on the first frames.
        // Asked too early, the card takes focus without showing it.
        delay(120)
        repeat(20) {
            runCatching { fr.requestFocus() }
            if (has) { f.pending = false; return@LaunchedEffect }
            delay(50)
        }
    }
    return focusRequester(fr).onFocusChanged { has = it.hasFocus; if (it.hasFocus) f.last = id }
}

/** Poster with title; the one card used for catalogue rows and grids. */
@Composable
fun FilmCard(film: Film, owned: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.width(108.dp)) {
        PosterFrame(onClick) {
            AsyncImage(film.poster(), film.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (film.rating.isNotEmpty()) Tag("★ ${film.rating}", Modifier.align(Alignment.TopEnd))
            if (owned) Tag("✓ есть", Modifier.align(Alignment.BottomStart), GREEN)
        }
        Text(film.name, fontSize = 11.sp, color = SOFT, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
        Text(film.year, fontSize = 10.sp, color = DIM)
    }
}

@Composable
fun PosterFrame(onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    Card(onClick = onClick, modifier = Modifier.width(108.dp).aspectRatio(2f / 3f),
        shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
        border = CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, AMBER), shape = RoundedCornerShape(10.dp))),
        scale = CardDefaults.scale(focusedScale = 1.06f),
        glow = CardDefaults.glow(focusedGlow = Glow(AMBER.copy(alpha = 0.35f), 8.dp))) {
        Box(Modifier.fillMaxSize().background(CARD), content = content)
    }
}

@Composable
fun Tag(text: String, modifier: Modifier = Modifier, color: Color = AMBER) = Text(text, fontSize = 10.sp, fontWeight = FontWeight.Bold,
    color = color, modifier = modifier.padding(5.dp).background(Color(0xD9000000), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp))

/** Grey placeholders shown while a row is loading. */
@Composable
fun Skeleton(modifier: Modifier = Modifier) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    repeat(8) { Box(Modifier.width(108.dp).aspectRatio(2f / 3f).background(CARD, RoundedCornerShape(10.dp))) }
}

@Composable
fun FilmRow(title: String, id: String, films: List<Film>?, focus: Focus, owned: Set<String>, startPadding: Dp = RAIL, open: (Film) -> Unit) {
    if (films != null && films.isEmpty()) return
    Column {
        RowTitle(title, Modifier.padding(start = startPadding, bottom = 8.dp))
        if (films == null) Skeleton(Modifier.padding(start = startPadding))
        else SideScroll {
            LazyRow(state = focus.row(id), contentPadding = PaddingValues(start = startPadding, end = 48.dp, top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(films) { i, f ->
                    FilmCard(f, f.key in owned, Modifier.remembered(focus, "$id/${f.key}")) { open(f) }
                }
            }
        }
    }
}

/** Pill button for filters and tabs; amber when it holds a non-default value. */
@Composable
fun Chip(text: String, modifier: Modifier = Modifier, active: Boolean = false, onClick: () -> Unit) {
    // Surface misses focus that was requested as the screen opened and stays grey, so the colours follow the real focus.
    var focused by remember { mutableStateOf(false) }
    val container = if (focused) AMBER else if (active) Color(0x33FFB300) else Color(0xFF1B222C)
    val content = if (focused) Color(0xFF1A1200) else if (active) AMBER else SOFT
    Surface(onClick = onClick, modifier = modifier.onFocusChanged { focused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        // The default 1.1 pushes a wide button out of its column and into its neighbour.
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        colors = ClickableSurfaceDefaults.colors(containerColor = container, contentColor = content,
            focusedContainerColor = AMBER, focusedContentColor = Color(0xFF1A1200))) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
    }
}

/** One-of-many choice in a panel on the right side; Back closes it. */
@Composable
fun <T> PickPanel(title: String, options: List<Pair<T, String>>, current: T, onPick: (T) -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.CenterEnd) {
            val fr = remember { FocusRequester() }
            val cur = options.indexOfFirst { it.first == current }.coerceAtLeast(0)
            val state = remember { LazyListState((cur - 3).coerceAtLeast(0)) }
            Column(Modifier.fillMaxHeight().width(300.dp).background(CARD).padding(16.dp)) {
                RowTitle(title, Modifier.padding(start = 16.dp, bottom = 10.dp))
                LazyColumn(state = state, contentPadding = PaddingValues(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(options) { i, (v, label) ->
                        ListItem(selected = i == cur, onClick = { onPick(v); onClose() },
                            modifier = if (i == cur) Modifier.focusRequester(fr) else Modifier,
                            colors = rowColors(), border = rowBorder(), scale = rowScale(), shape = rowShapeC(),
                            headlineContent = { Text(label, fontSize = 14.sp) })
                    }
                }
            }
            LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
        }
    }
}

/** Left margin of the screens that have the side menu. The collapsed menu takes its own 76 dp, this is only the gap. */
val RAIL = 20.dp

@OptIn(ExperimentalFoundationApi::class)
private val LocalRowScroll = staticCompositionLocalOf<BringIntoViewSpec?> { null }

/**
 * Vertical scrolling of a page made of rows. The TV default keeps the focused element at 30% of the height,
 * which cuts the top of the page even on the first focus. Here the focused element sits near the bottom,
 * so the page stays at its start as long as possible and the row above stays whole.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PageScroll(content: @Composable () -> Unit) {
    val rows = LocalBringIntoViewSpec.current
    val bottom = with(LocalDensity.current) { 72.dp.toPx() }
    val page = remember(bottom) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) =
                offset - (containerSize - size - bottom).coerceAtLeast(0f)
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides page, LocalRowScroll provides rows, content = content)
}

/** A horizontal row inside [PageScroll] keeps the default scrolling. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SideScroll(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalBringIntoViewSpec provides (LocalRowScroll.current ?: LocalBringIntoViewSpec.current), content = content)

fun rowScale() = ListItemDefaults.scale(focusedScale = 1f)
