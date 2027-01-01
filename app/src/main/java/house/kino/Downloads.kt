package house.kino

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.*
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Hands a URL to Vimu (or the system chooser). */
fun launchPlayer(ctx: Context, url: String, title: String, name: String) {
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*")
        .putExtra("forcename", name).putExtra("title", title)
    if (runCatching { ctx.packageManager.getPackageInfo(VIMU, 0) }.isSuccess) i.setPackage(VIMU)
    try { ctx.startActivity(i) } catch (e: Exception) {
        Toast.makeText(ctx, "Нет плеера: ${e.message}", Toast.LENGTH_LONG).show()
    }
}

fun speed(b: Long) = when {
    b <= 0 -> ""
    b >= 1048576 -> String.format("%.1f МБ/с", b / 1048576.0)
    else -> "${b / 1024} КБ/с"
}

fun etaText(s: Long) = when {
    s <= 0 || s >= 8640000 -> ""
    s < 60 -> "меньше минуты"
    s < 3600 -> "${s / 60} мин"
    else -> "${s / 3600} ч ${s % 3600 / 60} мин"
}

fun pct(d: Dl) = "${(d.progress * 100).toInt()}%"

/** Short status of a download for badges and rows. */
fun dlLabel(d: Dl) = when {
    d.done -> "💾 на диске"
    d.error -> "⚠ ошибка"
    d.paused -> "⏸ ${pct(d)}"
    else -> "⬇ ${pct(d)}"
}

/** Human state from qBittorrent's state string. */
fun stateText(d: Dl) = when {
    d.error -> "ошибка: файлы недоступны"
    d.done && d.paused -> "скачано"
    d.done -> "скачано, раздаётся"
    d.paused -> "на паузе"
    d.state == "metaDL" -> "получаю данные торрента…"
    d.state == "stalledDL" -> "нет пиров, жду"
    d.state.startsWith("queued") -> "в очереди"
    d.state.startsWith("checking") -> "проверка файлов"
    d.state == "moving" -> "перемещение"
    else -> "качается"
}

fun dlColor(d: Dl) = when { d.done -> GREEN; d.error -> RED; d.paused -> DIM; else -> AMBER }

/**
 * Blocks keys for a dialog opened while OK may still be held: until that key is released,
 * or until key repeats stop for 400 ms. Back always passes.
 */
@Composable
fun keyGuard(): Modifier {
    var armed by remember { mutableStateOf(false) }
    var last by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (!armed) { delay(100); if (System.currentTimeMillis() - last > 400) armed = true } }
    return Modifier.onPreviewKeyEvent { e ->
        if (armed) false else {
            last = System.currentTimeMillis()
            if (e.type == KeyEventType.KeyUp && (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter)) armed = true
            e.key != Key.Back
        }
    }
}

@Composable
private fun DialogBox(content: @Composable ColumnScope.() -> Unit) =
    Column(keyGuard().width(680.dp).background(CARD, RoundedCornerShape(16.dp))
        .border(1.dp, LINE, RoundedCornerShape(16.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)

@Composable
fun ProgressBar(d: Dl, width: Int = 360) =
    Box(Modifier.width(width.dp).height(5.dp).background(Color(0x22FFFFFF), RoundedCornerShape(3.dp))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(d.progress.toFloat().coerceIn(0f, 1f)).background(dlColor(d), RoundedCornerShape(3.dp)))
    }

/**
 * "⬇ Скачать на диск" on a film page: pick a version (if several), then confirm the download,
 * or manage it when this version is already in qBittorrent.
 */
@Composable
fun DiskDialog(g: Group, dl: Map<String, Dl>, onChanged: () -> Unit, open: (Version) -> Unit, close: () -> Unit) {
    var step by remember { mutableStateOf(g.versions.singleOrNull()) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val v = step
        when {
            v == null -> DialogBox {
                Text("Скачать на диск", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TEXT)
                Text("${g.name} · выбери версию", fontSize = 13.sp, color = SOFT)
                val fr = remember { FocusRequester() }
                LazyColumn(Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(g.versions, key = { it.hash }) { ver ->
                        val st = dl[ver.hash.lowercase()]
                        ListItem(selected = false, onClick = { step = ver },
                            modifier = if (ver == g.versions.first()) Modifier.focusRequester(fr) else Modifier,
                            colors = rowColors(), border = rowBorder(), scale = rowScale(), shape = rowShapeC(),
                            headlineContent = { Badges(ver.quality.ifEmpty { "—" }) },
                            supportingContent = { Text(cleanTitle(ver.title), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 10.sp, color = DIM) },
                            trailingContent = st?.let { d -> { Text(dlLabel(d), fontSize = 12.sp, color = dlColor(d), fontWeight = FontWeight.SemiBold) } })
                    }
                }
                LaunchedEffect(Unit) { delay(100); runCatching { fr.requestFocus() } }
            }
            dl[v.hash.lowercase()] != null -> TorrentPanel(v.hash.lowercase(), g.name, g.poster, onChanged, onOpen = { close(); open(v) }, close = close)
            else -> ConfirmDownload(g, v, onDone = onChanged, close = close)
        }
    }
}

/** Confirm a new download: folder (category), size, free space; blocked when less than 10 GB would stay free. */
@Composable
private fun ConfirmDownload(g: Group, v: Version, onDone: () -> Unit, close: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Qbt.client ?: return
    val cat = if (g.isTv) c.conf.catTv else c.conf.catMovie
    var free by remember { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { free = withContext(Dispatchers.IO) { c.freeSpace() } }
    val tooBig = v.size > 0 && (free ?: -1) >= 0 && free!! - v.size < 10L * 1073741824
    DialogBox {
        Text("Скачать на диск?", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TEXT)
        Text(g.name, fontSize = 15.sp, color = TEXT, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Badges(v.quality.ifEmpty { "—" })
        Text(cleanTitle(v.title), fontSize = 10.sp, color = DIM, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("Папка: " + (cat.ifEmpty { null }?.let { "категория «$it»" } ?: "папка по умолчанию qBittorrent"), fontSize = 13.sp, color = SOFT)
        Text(when (val f = free) { null -> "Свободно: проверяю…"; -1L -> "Свободно: сервер не сообщает"; else -> "Свободно: ${gb(f)}" },
            fontSize = 13.sp, color = if (tooBig) RED else SOFT)
        if (tooBig) Text("Мало места: после загрузки останется меньше 10 ГБ.", fontSize = 13.sp, color = RED)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
            if (!tooBig) Button(enabled = !busy, modifier = Modifier.focusRequester(fr), onClick = {
                busy = true
                scope.launch {
                    withContext(Dispatchers.IO) { runCatching { c.add(v.hash, cleanTitle(v.title), cat) } }
                        .onSuccess { Toast.makeText(ctx, "Добавлено в загрузки", Toast.LENGTH_SHORT).show(); onDone(); close() }
                        .onFailure { busy = false; Toast.makeText(ctx, "Не получилось: ${it.message}", Toast.LENGTH_LONG).show() }
                }
            }) { Text(if (busy) "Добавляю…" else "⬇ Скачать") }
            Button(onClick = close, modifier = if (tooBig) Modifier.focusRequester(fr) else Modifier) { Text("Отмена") }
        }
    }
    LaunchedEffect(Unit) { delay(100); runCatching { fr.requestFocus() } }
}

/**
 * One download with live details and actions: watch, pause / resume, delete (from the list or with files).
 * [onOpen] = null when the torrent is not linked to anything playable.
 */
@Composable
fun TorrentPanel(hash: String, title: String, poster: String?, onChanged: () -> Unit, onOpen: (() -> Unit)?, close: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Qbt.client ?: return
    var t by remember { mutableStateOf<QTorrent?>(null) }
    var gone by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(hash) {
        while (true) {
            withContext(Dispatchers.IO) { runCatching { c.list().firstOrNull { it.hash == hash } } }
                .onSuccess { t = it; gone = it == null }
            delay(2000)
        }
    }
    fun act(what: String, f: () -> Unit) {
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) { runCatching(f) }
                .onSuccess { busy = false; onChanged(); if (what.isNotEmpty()) Toast.makeText(ctx, what, Toast.LENGTH_SHORT).show() }
                .onFailure { busy = false; Toast.makeText(ctx, "Не получилось: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }
    DialogBox {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (poster != null) AsyncImage(poster, null, contentScale = ContentScale.Crop,
                modifier = Modifier.width(64.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TEXT, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val x = t
                when {
                    gone -> Text("Этой загрузки больше нет в qBittorrent", fontSize = 13.sp, color = DIM)
                    x == null -> Text("Загружаю…", fontSize = 13.sp, color = DIM)
                    else -> {
                        Text(x.name, fontSize = 10.sp, color = DIM, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stateText(x.dl), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = dlColor(x.dl))
                            Text("  ${pct(x.dl)} · ${gb(x.done).ifEmpty { "0" }} из ${gb(x.size)}", fontSize = 13.sp, color = SOFT)
                        }
                        ProgressBar(x.dl)
                        Text(listOf(
                            speed(x.dlSpeed).let { if (it.isEmpty()) "" else "⬇ $it" },
                            speed(x.upSpeed).let { if (it.isEmpty()) "" else "⬆ $it" },
                            etaText(x.eta).let { if (it.isEmpty() || x.dl.done || x.dl.paused) "" else "осталось $it" },
                            "сиды ${x.seeds} · пиры ${x.peers}",
                        ).filter { it.isNotEmpty() }.joinToString("  ·  "), fontSize = 12.sp, color = SOFT)
                        Text(listOf(x.category.ifEmpty { null }?.let { "категория $it" }, x.savePath.ifEmpty { null },
                            if (x.ratio > 0) String.format("рейтинг %.2f", x.ratio) else null).filterNotNull().joinToString("  ·  "),
                            fontSize = 11.sp, color = DIM, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        val x = t
        if (confirmDelete && x != null) {
            Text("Удалить «${title}» из загрузок?", fontSize = 14.sp, color = TEXT, modifier = Modifier.padding(top = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { act("Убрано из загрузок, файлы остались") { c.delete(x.hash, false) }; close() },
                    modifier = Modifier.focusRequester(fr)) { Text("Только из списка") }
                Button(onClick = { act("Удалено вместе с файлами") { c.delete(x.hash, true) }; close() },
                    colors = ButtonDefaults.colors(focusedContainerColor = RED, focusedContentColor = Color.White)) { Text("🗑 С файлами") }
                Button(onClick = { confirmDelete = false }) { Text("Отмена") }
            }
            LaunchedEffect(Unit) { delay(50); runCatching { fr.requestFocus() } }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                if (onOpen != null && !gone) Button(onClick = onOpen, modifier = Modifier.focusRequester(fr)) { Text("▶ Смотреть") }
                if (x != null && !gone) {
                    // One button that changes its label, so focus stays on it after pause / resume.
                    Button(enabled = !busy, onClick = { if (x.dl.paused) act("Продолжаю") { c.resume(x.hash) } else act("На паузе") { c.pause(x.hash) } },
                        modifier = if (onOpen == null) Modifier.focusRequester(fr) else Modifier) { Text(if (x.dl.paused) "▶ Продолжить" else "⏸ Пауза") }
                    Button(enabled = !busy, onClick = { confirmDelete = true }) { Text("🗑 Удалить") }
                }
                Button(onClick = close, modifier = if (gone) Modifier.focusRequester(fr) else Modifier) { Text("Закрыть") }
            }
            LaunchedEffect(t != null, gone) { if (t != null || gone) { delay(100); runCatching { fr.requestFocus() } } }
        }
    }
}

/** All qBittorrent torrents with live progress; OK opens the panel with details and actions. */
@Composable
fun DownloadsScreen(groups: List<Group>, open: (Group, Version) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Qbt.client
    var list by remember { mutableStateOf<List<QTorrent>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var free by remember { mutableLongStateOf(-1L) }
    var rev by remember { mutableIntStateOf(0) }
    var sel by remember { mutableStateOf<QTorrent?>(null) }
    val byHash = remember(groups) { groups.flatMap { g -> g.versions.map { it.hash.lowercase() to (g to it) } }.toMap() }
    LaunchedEffect(rev) {
        if (c == null) return@LaunchedEffect
        free = withContext(Dispatchers.IO) { c.freeSpace() }
        while (true) {
            withContext(Dispatchers.IO) { runCatching { c.list() } }
                .onSuccess { list = it; err = null }.onFailure { err = it.message ?: it.toString() }
            delay(2000)
        }
    }

    /** Not from this library (e.g. added elsewhere): play the first video through Jellyfin if it has it. */
    fun playExternal(t: QTorrent) = scope.launch {
        val url = withContext(Dispatchers.IO) {
            runCatching {
                val lib = Jf.library(true) ?: return@runCatching null
                c?.files(t.hash)?.filter { Regex("""\.(mkv|mp4|avi|m4v|mov|ts|m2ts|webm)$""", RegexOption.IGNORE_CASE).containsMatchIn(it) }
                    ?.firstNotNullOfOrNull { lib.find(it) }?.let { Jf.streamUrl(it) }
            }.getOrNull()
        }
        if (url != null) launchPlayer(ctx, url, t.name, t.name)
        else Toast.makeText(ctx, "Jellyfin пока не видит этот файл", Toast.LENGTH_LONG).show()
    }

    val first = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(BG)) {
    Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 28.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Загрузки", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            val l = list.orEmpty()
            Text(listOf(
                "${l.size}",
                l.sumOf { it.dlSpeed }.let { if (it > 0) "⬇ ${speed(it)}" else "" },
                if (free >= 0) "свободно ${gb(free)}" else "",
            ).filter { it.isNotEmpty() }.joinToString("  ·  "), fontSize = 14.sp, color = DIM, modifier = Modifier.padding(start = 16.dp))
        }
        Spacer(Modifier.height(12.dp))
        when {
            c == null -> Text("qBittorrent не подключён", color = DIM)
            err != null && list == null -> Text("Нет связи с qBittorrent: $err", color = RED)
            list == null -> Text("Загружаю…", color = DIM)
            list!!.isEmpty() -> Text("Пока пусто. На странице фильма нажми «⬇ Скачать на диск».", color = DIM)
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 40.dp)) {
                items(list!!, key = { it.hash }) { t ->
                    val m = byHash[t.hash]
                    ListItem(selected = false, onClick = { sel = t },
                        modifier = if (t == list!!.first()) Modifier.focusRequester(first) else Modifier,
                        colors = rowColors(), border = rowBorder(), scale = rowScale(), shape = rowShapeC(),
                        leadingContent = {
                            Box(Modifier.width(36.dp).aspectRatio(2f / 3f).background(Color(0xFF171D25), RoundedCornerShape(5.dp))) {
                                m?.first?.poster?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(5.dp))) }
                            }
                        },
                        headlineContent = { Text(m?.first?.name ?: t.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(listOf(stateText(t.dl), "${gb(t.done).ifEmpty { "0" }} из ${gb(t.size)}",
                                    speed(t.dlSpeed).let { if (it.isEmpty() || t.dl.done) "" else "⬇ $it" },
                                    etaText(t.eta).let { if (it.isEmpty() || t.dl.done || t.dl.paused) "" else "осталось $it" },
                                    m?.second?.quality?.substringBefore(" · ") ?: "",
                                ).filter { it.isNotEmpty() }.joinToString("  ·  "), fontSize = 11.sp, color = DIM, maxLines = 1)
                                ProgressBar(t.dl, 420)
                            }
                        },
                        trailingContent = { Text(dlLabel(t.dl), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = dlColor(t.dl)) })
                }
            }
        }
    }
    LaunchedEffect(list != null) { if (list?.isNotEmpty() == true) runCatching { first.requestFocus() } }
    HintBar(listOf("OK" to "подробно и действия", "Назад" to "выход"), Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
    }

    sel?.let { t ->
        val m = byHash[t.hash]
        Dialog(onDismissRequest = { sel = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            TorrentPanel(t.hash, m?.first?.name ?: t.name, m?.first?.poster, onChanged = { rev++ },
                onOpen = when {
                    m != null -> ({ sel = null; open(m.first, m.second) })
                    t.dl.done && Jf.on -> ({ sel = null; playExternal(t) })
                    else -> null
                }, close = { sel = null })
        }
    }
}
