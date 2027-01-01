package house.kino

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*

/** Top-level sections reachable from the side menu. */
enum class Section(val icon: String, val title: String) {
    Home("🏠", "Главная"), Series("📺", "Сериалы"), Films("🎬", "Фильмы"),
}

/**
 * Side menu (collapsed to icons, expands when focused — press ◀ from the leftmost poster).
 * Items: sections, server (with live status dot), update (only when one is available).
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun MenuShell(
    section: Section, onSection: (Section) -> Unit,
    server: Server?, status: Probe?, update: Release?,
    onServers: () -> Unit, onUpdate: (Release) -> Unit, onExtras: () -> Unit, onDownloads: () -> Unit, onSearch: () -> Unit,
    content: @Composable () -> Unit,
) {
    val selectedFr = remember { FocusRequester() }
    // Not the modal drawer: focus search does not find the content covered by it, and ▶ is lost.
    NavigationDrawer(drawerContent = { value ->
        val open = value == DrawerValue.Open
        Column(
            // Entering the menu (◀ from content) lands on the current section, not on the nearest item.
            Modifier.fillMaxHeight().focusProperties { enter = { selectedFr } }.focusGroup().background(
                if (open) Brush.horizontalGradient(0f to BG, 0.75f to Color(0xF50B0E13), 1f to Color(0xCC0B0E13))
                else Brush.horizontalGradient(0f to BG, 0.65f to Color(0xE60B0E13), 1f to Color.Transparent)
            ).padding(horizontal = 10.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (open) Row(Modifier.height(36.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("TorrShelf", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = AMBER)
                Text("  ${BuildConfig.VERSION_NAME}", fontSize = 10.sp, color = DIM)
            } else Spacer(Modifier.height(36.dp))
            if (Jk.on || Tmdb.on) NavigationDrawerItem(selected = false, onClick = onSearch,
                leadingContent = { MenuIcon { Text("🔎", fontSize = 16.sp) } },
                colors = drawerColors()) { Text("Поиск", fontSize = 14.sp) }
            Section.entries.forEach { s ->
                NavigationDrawerItem(selected = s == section, onClick = { onSection(s) },
                    modifier = if (s == section) Modifier.focusRequester(selectedFr) else Modifier,
                    leadingContent = { MenuIcon { Text(s.icon, fontSize = 16.sp) } },
                    colors = drawerColors()) { Text(s.title, fontSize = 14.sp) }
            }
            Spacer(Modifier.weight(1f))
            if (update != null) NavigationDrawerItem(selected = false, onClick = { onUpdate(update) },
                leadingContent = { MenuIcon { Text("⬆", fontSize = 16.sp, color = AMBER) } },
                supportingContent = { Text("версия ${update.version}", fontSize = 10.sp) },
                colors = drawerColors()) { Text("Обновление", fontSize = 14.sp) }
            if (Qbt.on) NavigationDrawerItem(selected = false, onClick = onDownloads,
                leadingContent = { MenuIcon { Text("⬇", fontSize = 16.sp, color = AMBER) } },
                colors = drawerColors()) { Text("Загрузки", fontSize = 14.sp) }
            NavigationDrawerItem(selected = false, onClick = onExtras,
                leadingContent = { MenuIcon { Text("⚙", fontSize = 16.sp, color = SOFT) } },
                supportingContent = { Text(listOfNotNull("qBittorrent".takeIf { Qbt.on }, "Jellyfin".takeIf { Jf.on }, "Jackett".takeIf { Jk.on })
                    .joinToString().ifEmpty { "не настроено" }, fontSize = 10.sp, maxLines = 1) },
                colors = drawerColors()) { Text("Подключения", fontSize = 14.sp, maxLines = 1) }
            val (txt, c) = if (server == null) "не выбран" to RED else statusText(status)
            NavigationDrawerItem(selected = false, onClick = onServers,
                leadingContent = { MenuIcon { Box(Modifier.size(12.dp).background(c, CircleShape)) } },
                supportingContent = { Text(txt, fontSize = 10.sp, maxLines = 1) },
                colors = drawerColors()) { Text(server?.label ?: "Сервер", fontSize = 14.sp, maxLines = 1) }
        }
    }) { content() }
}

/** Icons of different widths share one centre line. */
@Composable
private fun MenuIcon(content: @Composable () -> Unit) = Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { content() }

@Composable
private fun drawerColors() = NavigationDrawerItemDefaults.colors(
    focusedContainerColor = Color(0x33FFB300), focusedContentColor = TEXT,
    selectedContainerColor = Color(0x1AFFFFFF), selectedContentColor = AMBER,
    contentColor = SOFT, inactiveContentColor = SOFT,
)

/** All series or all films as a poster grid; opening one gives ◀ ▶ over this same list. */
@Composable
fun GridScreen(title: String, list: List<Group>, lastKey: State<String?>, state: androidx.compose.foundation.lazy.grid.LazyGridState,
               open: (List<Group>, Int) -> Unit) {
    val first = remember { FocusRequester() }
    Column(Modifier.fillMaxSize().background(BG).padding(start = RAIL, top = 24.dp)) {
        RowTitle("$title · ${list.size}", Modifier.padding(bottom = 12.dp))
        LazyVerticalGrid(state = state, columns = GridCells.FixedSize(108.dp), contentPadding = PaddingValues(top = 10.dp, end = 40.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            itemsIndexed(list, key = { _, g -> g.key }) { i, g ->
                val restore = remember { FocusRequester() }
                val mod = when {
                    lastKey.value == g.key -> Modifier.focusRequester(restore)
                    i == 0 && list.none { it.key == lastKey.value } -> Modifier.focusRequester(first)
                    else -> Modifier
                }
                Poster(g, mod, onFocus = {}) { open(list, i) }
                if (lastKey.value == g.key) LaunchedEffect(Unit) { runCatching { restore.requestFocus() } }
            }
        }
    }
    LaunchedEffect(title) {
        val idx = list.indexOfFirst { it.key == lastKey.value }
        if (idx < 0) runCatching { first.requestFocus() }
        // ◀ ▶ on the film page may have moved past the visible part of the grid.
        else if (state.layoutInfo.visibleItemsInfo.none { it.index == idx }) state.scrollToItem(idx)
    }
}
