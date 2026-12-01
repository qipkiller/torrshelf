package house.kino

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "What's new" + download with progress + system installer. Handles the one-time install permission. */
@Composable
fun UpdateScreen(r: Release) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var file by remember { mutableStateOf<java.io.File?>(null) }
    val fr = remember { FocusRequester() }

    fun install() {
        val f = file ?: return
        if (!canInstall(ctx)) {
            // Some TVs (Xiaomi with a second profile) list the app twice; only the entry of the current profile counts.
            msg = "Разреши TorrShelf устанавливать приложения: включи переключатель и вернись кнопкой «Назад». " +
                "Если «${ctx.applicationInfo.loadLabel(ctx.packageManager)}» в списке дважды, включи оба."
            if (!openInstallPermission(ctx)) msg = "Открой Настройки → Приложения → Специальный доступ → Установка неизвестных приложений → TorrShelf."
            return
        }
        installApk(ctx, f)
    }

    Column(Modifier.fillMaxSize().background(BG).padding(horizontal = 64.dp, vertical = 40.dp)) {
        Text("Обновление ${r.version}", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = TEXT)
        Text("Сейчас установлена ${BuildConfig.VERSION_NAME} · ${gb(r.size).ifEmpty { "" }}", fontSize = 13.sp, color = DIM,
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
        RowTitle("Что нового", Modifier.padding(bottom = 6.dp))
        Text(r.notes.ifBlank { "—" }.replace(Regex("""\*\*|##+ ?"""), "").take(1200), fontSize = 12.sp, color = SOFT, lineHeight = 17.sp,
            modifier = Modifier.weight(1f, fill = false).heightIn(max = 260.dp))
        Spacer(Modifier.height(18.dp))
        progress?.let { p ->
            Box(Modifier.width(420.dp).height(6.dp).background(Color0x22, RoundedCornerShape(3.dp))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(p.coerceIn(0f, 1f)).background(AMBER, RoundedCornerShape(3.dp)))
            }
            Text(if (file != null) "Скачано" else "Скачиваю… ${(p * 100).toInt()}%", fontSize = 12.sp, color = DIM, modifier = Modifier.padding(top = 6.dp))
        }
        msg?.let { Text(it, fontSize = 13.sp, color = AMBER, modifier = Modifier.padding(top = 8.dp).widthIn(max = 700.dp)) }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(modifier = Modifier.focusRequester(fr), onClick = {
                if (file != null) { install(); return@Button }
                if (progress != null) return@Button
                msg = null; progress = 0f
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { downloadApk(ctx, r) { p -> progress = p } } }
                        .onSuccess { file = it; progress = 1f; install() }
                        .onFailure { progress = null; msg = "Не скачалось: ${it.message}" }
                }
            }) { Text(when { file != null -> "Установить"; progress != null -> "Скачиваю…"; else -> "Скачать и установить" }) }
        }
        HintBar(listOf("OK" to "обновить", "Назад" to "позже"), Modifier.padding(top = 18.dp))
    }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
}

private val Color0x22 = androidx.compose.ui.graphics.Color(0x22FFFFFF)
