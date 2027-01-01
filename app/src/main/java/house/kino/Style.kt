package house.kino

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.Text

val BG = Color(0xFF0B0E13)
val CARD = Color(0xFF151A22)
val TEXT = Color(0xFFE9EEF5)
val SOFT = Color(0xFFB8C4D3)
val LINE = Color(0x22FFFFFF)

/** Focused list rows: dark glass with an amber outline instead of the default white slab. */
@Composable
fun rowColors() = ListItemDefaults.colors(
    containerColor = Color.Transparent, contentColor = TEXT,
    focusedContainerColor = Color(0x1FFFB300), focusedContentColor = TEXT,
    selectedContainerColor = Color(0x14FFFFFF), selectedContentColor = TEXT,
)

@Composable
fun rowBorder() = ListItemDefaults.border(
    focusedBorder = Border(BorderStroke(2.dp, AMBER), shape = RoundedCornerShape(12.dp)),
)

@Composable
fun rowShapeC() = ListItemDefaults.shape(RoundedCornerShape(12.dp))

/** Coloured tag for one part of a quality label ("4K", "HDR", "Remux", "1 сезон", "61,8 ГБ"). */
@Composable
fun Badge(part: String) {
    val p = part.lowercase()
    val (bg, fg, outline) = when {
        p == "camrip" || p == "ts" || p == "tc" -> Triple(Brush.horizontalGradient(listOf(Color(0xFFD32F2F), Color(0xFFFF5252))), Color.White, false)
        p == "звук из зала" -> Triple(null, RED, true)
        p == "4k" -> Triple(Brush.horizontalGradient(listOf(Color(0xFFFFC107), Color(0xFFFF8F00))), Color(0xFF1A1200), false)
        p == "dv" || p == "hdr" -> Triple(Brush.horizontalGradient(listOf(Color(0xFF8E5BFF), Color(0xFFE05BFF))), Color.White, false)
        p == "1080p" -> Triple(Brush.horizontalGradient(listOf(Color(0xFF2F80ED), Color(0xFF56CCF2))), Color.White, false)
        p == "720p" -> Triple(Brush.horizontalGradient(listOf(Color(0xFF4F5B6B), Color(0xFF6B7788))), Color.White, false)
        p.endsWith("гб") -> Triple(null, SOFT, false)
        "сезон" in p -> Triple(null, Color(0xFF7BE0A0), true)
        else -> Triple(null, Color(0xFF8FD3E0), true)
    }
    val m = Modifier.padding(end = 6.dp)
        .let { if (bg != null) it.background(bg, RoundedCornerShape(6.dp)) else it }
        .let { if (outline) it.border(1.dp, fg.copy(alpha = 0.6f), RoundedCornerShape(6.dp)) else it }
        .padding(horizontal = 7.dp, vertical = 2.dp)
    Text(part, fontSize = 11.sp, fontWeight = if (bg != null) FontWeight.Bold else FontWeight.Medium, color = fg, modifier = m)
}

@Composable
fun Badges(label: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    label.split(" · ").filter { it.isNotBlank() }.forEach { Badge(it) }
}

/** Remote key hint: a small key cap plus what it does. */
@Composable
fun KeyHint(key: String, what: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(key, fontSize = 10.sp, color = TEXT, fontWeight = FontWeight.Bold,
        modifier = Modifier.background(Color(0x26FFFFFF), RoundedCornerShape(5.dp))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
    Text(what, fontSize = 11.sp, color = DIM, modifier = Modifier.padding(start = 6.dp))
}

@Composable
fun HintBar(items: List<Pair<String, String>>, modifier: Modifier = Modifier) =
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
        items.forEach { (k, w) -> KeyHint(k, w) }
    }

/** Section title with a short amber bar in front. */
@Composable
fun RowTitle(t: String, modifier: Modifier = Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(width = 4.dp, height = 16.dp).background(AMBER, RoundedCornerShape(2.dp)))
    Text(t, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TEXT, modifier = Modifier.padding(start = 8.dp))
}
