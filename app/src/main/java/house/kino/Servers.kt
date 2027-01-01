package house.kino

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import house.kino.Prefs.scanPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val GREEN = Color(0xFF4CAF50)
val RED = Color(0xFFEF5350)
val DIM = Color(0xFF8A98A8)
val AMBER = Color(0xFFFFB300)

fun statusText(p: Probe?): Pair<String, Color> = when (p) {
    null -> "проверяю…" to DIM
    is Probe.Ok -> "${p.version} · ${p.ms} мс" to GREEN
    Probe.NeedAuth -> "нужен пароль" to AMBER
    is Probe.Down -> "нет связи (${p.why})" to RED
}

@Composable
fun Dot(c: Color) = Box(Modifier.size(10.dp).background(c, CircleShape))

/** Small status pill: green = online, red = offline. Click opens the server screen. */
@Composable
fun StatusChip(server: Server?, p: Probe?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val (txt, c) = if (server == null) "сервер не выбран" to RED else statusText(p)
    Surface(onClick = onClick, modifier = modifier, shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xCC171D25), focusedContainerColor = Color(0xFFE6EDF5),
            contentColor = Color(0xFFE6EDF5), focusedContentColor = Color(0xFF0F1318))) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(c)
            Spacer(Modifier.width(8.dp))
            Text((server?.label?.let { "$it · " } ?: "") + txt, fontSize = 12.sp, color = LocalContentColor.current)
        }
    }
}

/**
 * TV text field in two states, like system TV settings:
 * - idle: a normal focusable button showing the value; the D-pad moves between fields, no keyboard pops up;
 * - editing (after OK): the real text field with the TV keyboard, cursor at the end; ✓ / Back returns to idle.
 */
@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier,
          number: Boolean = false, ip: Boolean = false, password: Boolean = false, width: Int = 260,
          onSubmit: (() -> Unit)? = null) {
    var editing by remember { mutableStateOf(false) }
    val idleFr = remember { FocusRequester() }
    val editFr = remember { FocusRequester() }
    val kb = LocalSoftwareKeyboardController.current
    var tfv by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (tfv.text != value) tfv = TextFieldValue(value, TextRange(value.length))
    var hadFocus by remember { mutableStateOf(false) }
    fun finish() { editing = false; hadFocus = false; kb?.hide() }
    Column(modifier) {
        Text(label, fontSize = 11.sp, color = DIM, modifier = Modifier.padding(bottom = 3.dp))
        if (!editing) {
            Surface(onClick = { editing = true }, modifier = Modifier.width(width.dp).focusRequester(idleFr),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
                colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF171D25), focusedContainerColor = Color(0xFF26303C),
                    contentColor = Color(0xFFE6EDF5), focusedContentColor = Color(0xFFE6EDF5)),
                border = ClickableSurfaceDefaults.border(
                    border = Border(androidx.compose.foundation.BorderStroke(2.dp, Color(0xFF26303C)), shape = RoundedCornerShape(8.dp)),
                    focusedBorder = Border(androidx.compose.foundation.BorderStroke(2.dp, AMBER), shape = RoundedCornerShape(8.dp)))) {
                Text(if (password) "•".repeat(value.length) else value, fontSize = 15.sp, maxLines = 1,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
            }
        } else {
            BasicTextField(
                value = tfv, onValueChange = { tfv = it; if (it.text != value) onChange(it.text) }, singleLine = true,
                textStyle = TextStyle(color = Color(0xFFE6EDF5), fontSize = 15.sp),
                cursorBrush = SolidColor(AMBER),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, keyboardType = when {
                    number -> KeyboardType.Number; ip -> KeyboardType.Decimal; password -> KeyboardType.Password; else -> KeyboardType.Uri }),
                keyboardActions = KeyboardActions(onDone = { finish(); onSubmit?.invoke() }),
                modifier = Modifier.width(width.dp).focusRequester(editFr)
                    .onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyUp && (e.key == Key.Back || e.key == Key.DirectionUp || e.key == Key.DirectionDown)) { finish(); true }
                        else e.key == Key.DirectionUp || e.key == Key.DirectionDown
                    }
                    // The first callback comes before focus is requested (isFocused=false): ignore it, exit only on a real loss.
                    .onFocusChanged { if (it.isFocused) hadFocus = true else if (hadFocus && editing) finish() }
                    .background(Color(0xFF171D25), RoundedCornerShape(8.dp))
                    .border(2.dp, AMBER, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            )
            LaunchedEffect(Unit) {
                tfv = tfv.copy(selection = TextRange(tfv.text.length))
                runCatching { editFr.requestFocus() }
                kb?.show()
            }
        }
    }
    // Back from editing: focus returns to the same field.
    var wasEditing by remember { mutableStateOf(false) }
    LaunchedEffect(editing) {
        if (wasEditing && !editing) runCatching { idleFr.requestFocus() }
        wasEditing = editing
    }
}

/**
 * Server screen: current server status, saved servers, LAN search on a chosen port, manual address with login.
 * [first] = no server yet: search starts by itself.
 */
@Composable
fun ServersScreen(first: Boolean, current: Server?, onUpdate: (Release) -> Unit, onChosen: (Server) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf(Prefs.servers(ctx)) }
    val savedStatus = remember { mutableStateMapOf<String, Probe>() }
    var port by remember { mutableStateOf(ctx.scanPort.toString()) }
    var scanning by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0 to 0) }
    val found = remember { mutableStateListOf<Found>() }
    var scanDone by remember { mutableStateOf(false) }
    val ips0 = remember { localIps(ctx) }
    // Prefilled with this TV's network ("192.168.100."), so usually only the last number is typed.
    var addr by remember { mutableStateOf(ips0.firstOrNull { !it.startsWith("127.") }?.substringBeforeLast('.')?.plus(".") ?: "") }
    var mport by remember { mutableStateOf(DEFAULT_PORT.toString()) }
    /** Puts a known URL into the manual form: host in one field, port in the other. */
    fun fillForm(url: String) {
        val hp = url.substringAfter("://").substringBefore('/')
        addr = hp.substringBefore(':')
        mport = hp.substringAfter(':', DEFAULT_PORT.toString())
    }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var formMsg by remember { mutableStateOf<Pair<String, Color>?>(null) }
    val firstFocus = remember { FocusRequester() }
    val ips = remember { localIps(ctx) }

    fun refreshSaved() {
        saved = Prefs.servers(ctx)
        saved.forEach { s -> scope.launch { savedStatus[s.url] = withContext(Dispatchers.IO) { probe(s.url, s.user, s.pass, 3000) } } }
    }

    fun startScan() {
        val p = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: run { port = DEFAULT_PORT.toString(); DEFAULT_PORT }
        ctx.scanPort = p
        found.clear(); scanning = true; scanDone = false
        scope.launch {
            scan(ctx, p, onProgress = { a, b -> progress = a to b }) { f -> if (found.none { it.url == f.url }) found += f }
            scanning = false; scanDone = true
        }
    }

    fun connect(s: Server) {
        formMsg = "подключаюсь…" to DIM
        scope.launch {
            when (val r = withContext(Dispatchers.IO) { probe(s.url, s.user, s.pass, 4000) }) {
                is Probe.Ok -> { Prefs.use(ctx, s); onChosen(s) }
                Probe.NeedAuth -> { fillForm(s.url); formMsg = "Сервер просит логин и пароль" to AMBER }
                is Probe.Down -> formMsg = "Не отвечает: ${r.why}" to RED
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshSaved()
        if (first || saved.isEmpty()) startScan()
        runCatching { firstFocus.requestFocus() }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 48.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Text("TorrServer", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(if (first) "Найдём сервер в сети или укажи адрес вручную." else "IP этого ТВ: " + ips.joinToString().ifEmpty { "нет сети" },
                fontSize = 13.sp, color = DIM, modifier = Modifier.padding(bottom = 10.dp))
        }

        if (saved.isNotEmpty()) {
            item { Section("Сохранённые · долгое нажатие удаляет") }
            items(saved, key = { "s" + it.url }) { s ->
                val (t, c) = statusText(savedStatus[s.url])
                ListItem(selected = s.url == current?.url, onClick = { connect(s) },
                    colors = rowColors(), border = rowBorder(), scale = rowScale(), shape = rowShapeC(),
                    onLongClick = { Prefs.remove(ctx, s); refreshSaved() },
                    modifier = if (s == saved.first()) Modifier.focusRequester(firstFocus) else Modifier,
                    leadingContent = { Dot(c) },
                    headlineContent = { Text(s.label + if (s.url == current?.url) "  · текущий" else "", fontSize = 15.sp) },
                    supportingContent = { Text(s.url.substringAfter("://") + " · " + t, fontSize = 12.sp) })
            }
        }

        item { Section("Поиск в сети") }
        item {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Field("Порт", port, { v -> port = v.filter { it.isDigit() }.take(5) }, number = true, width = 110)
                Button(onClick = { if (!scanning) startScan() }, modifier = if (saved.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier) { Text(if (scanning) "Ищу…" else "Искать") }
                if (port != DEFAULT_PORT.toString()) Button(onClick = { port = DEFAULT_PORT.toString() }) { Text("$DEFAULT_PORT") }
            }
            val (a, b) = progress
            Text(when {
                scanning -> "Проверено $a из $b адресов (этот ТВ и ${ips.joinToString { it.substringBeforeLast('.') + ".*" }})"
                scanDone && found.isEmpty() -> "На порту $port в сети никого. Проверь, что TorrServer запущен, или попробуй другой порт."
                scanDone -> "Готово: найдено ${found.size}"
                else -> ""
            }, fontSize = 12.sp, color = DIM, modifier = Modifier.padding(top = 6.dp))
        }
        items(found, key = { "f" + it.url }) { f ->
            val isLocal = f.url.contains("127.0.0.1")
            ListItem(selected = false, colors = rowColors(), border = rowBorder(), scale = rowScale(), shape = rowShapeC(), onClick = {
                    if (f.needAuth) { fillForm(f.url); formMsg = "Сервер просит логин и пароль" to AMBER } else connect(Server(f.url))
                },
                leadingContent = { Dot(if (f.needAuth) AMBER else GREEN) },
                headlineContent = { Text(if (isLocal) "Этот телевизор" else f.url.substringAfter("://"), fontSize = 15.sp) },
                supportingContent = { Text(if (f.needAuth) "нужен логин и пароль" else f.version, fontSize = 12.sp) })
        }

        item { Section("Вручную") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                Field("IP-адрес", addr, { v ->
                    // "192.168.1.5:8091" typed or pasted into the address goes to the port field.
                    val h = v.trim().removePrefix("http://").removePrefix("https://").substringBefore('/')
                    if (h.count { it == ':' } == 1 && h.substringAfter(':').all { it.isDigit() } && h.substringAfter(':').isNotEmpty()) {
                        addr = h.substringBefore(':'); mport = h.substringAfter(':').take(5)
                    } else addr = v.trim()
                }, ip = true, width = 240)
                Field("Порт", mport, { v -> mport = v.filter { it.isDigit() }.take(5) }, number = true, width = 90)
                Field("Логин (если есть)", user, { user = it }, width = 150)
                Field("Пароль", pass, { pass = it }, password = true, width = 150)
                Button(onClick = {
                    val p = mport.toIntOrNull()?.takeIf { it in 1..65535 }
                    when {
                        addr.isBlank() || addr.endsWith(".") -> formMsg = "Допиши адрес" to AMBER
                        p == null -> formMsg = "Порт: число от 1 до 65535" to AMBER
                        else -> connect(Server("http://${addr.removePrefix("http://").removePrefix("https://").substringBefore('/')}:$p", user.trim(), pass))
                    }
                }) { Text("Подключить") }
            }
            formMsg?.let { (t, c) -> Text(t, color = c, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
        }

        item { Section("Приложение") }
        item {
            var upd by remember { mutableStateOf<String?>(null) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("TorrShelf ${BuildConfig.VERSION_NAME}", fontSize = 14.sp, color = TEXT)
                Button(onClick = {
                    upd = "проверяю…"
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { checkUpdate() } }
                            .onSuccess { r -> UpdatePrefs.mark(ctx); if (r != null) { upd = null; onUpdate(r) } else upd = "Установлена последняя версия" }
                            .onFailure { upd = "Не удалось проверить: ${it.message}" }
                    }
                }) { Text("Проверить обновления") }
                upd?.let { Text(it, fontSize = 12.sp, color = DIM) }
            }
        }
    }
}

@Composable
fun Section(t: String) = Text(t, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
