package house.kino

import kotlin.math.ln

/** What a release title says about the file. Pure functions, covered by unit tests. */
data class Rel(
    val hit: Hit,
    val res: Int,
    val hdr: Boolean,
    val dv: Boolean,
    val dub: Boolean,
    val multi: Boolean,
    val russian: Boolean,
    val seasons: IntRange?,
    val cam: Boolean,
)

private val CYR = Regex("[а-яё]", RegexOption.IGNORE_CASE)
private val DUB = Regex("""(?i)\bdub\b|дубляж|дублирован|\|\s*d\b|\|\s*дб\b""")
private val MVO = Regex("""(?i)\bmvo\b|многоголос|\|\s*p\b|lostfilm|newstudio|hdrezka|jaskier|кубик в кубе|лостфильм""")
private val JUNK = Regex("""(?i)\b(trailer|soundtrack|ost|flac|mp3|fb2|epub|pdf)\b|трейлер|саундтрек""")

// "Good picture, sound recorded in the cinema": the marker there describes the audio only.
private val HALL_SOUND = Regex("""(?i)(звук|аудио|audio|sound)\s*(с|из|from)?\s*(ts|cam(rip)?|telesync|экранк[аи]|кинотеатр[а]?|зала)(?![\p{L}\d])""")
private val CAM_SURE = listOf(
    "CAMRip" to Regex("""(?i)(?<![\p{L}\d])(cam-?rip|hd-?cam(rip)?|экранка)(?![\p{L}\d])"""),
    "TS" to Regex("""(?i)(?<![\p{L}\d])(tele-?synch?|hd-?ts(rip)?|ts-?rip)(?![\p{L}\d])"""),
    "TC" to Regex("""(?i)(?<![\p{L}\d])(tele-?cine|hd-?tc(rip)?|tc-?rip)(?![\p{L}\d])"""),
)
// Short words that may be part of a film name, so they count only after the year.
private val CAM_SHORT = listOf("CAMRip" to Regex("""(?i)(?<![\p{L}\d])cam(?![\p{L}\d])"""), "TS" to Regex("""(?<![\p{L}\d])TS(?![\p{L}\d])"""))

fun hallSound(title: String) = HALL_SOUND.containsMatchIn(title)

/** "CAMRip", "TS" or "TC" when the picture was filmed or copied in a cinema, else null. */
fun camKind(title: String): String? {
    val t = title.replace(HALL_SOUND, " ")
    CAM_SURE.firstOrNull { it.second.containsMatchIn(t) }?.let { return it.first }
    val tail = Regex("""(19|20)\d\d""").find(t)?.let { t.substring(it.range.last + 1) } ?: t
    return CAM_SHORT.firstOrNull { it.second.containsMatchIn(tail) }?.first
}

fun seasonsOf(title: String): IntRange? {
    val t = title.lowercase()
    val patterns = listOf(
        Regex("""\bs(\d{1,2})\s*-\s*s?(\d{1,2})(?!\d)"""),
        Regex("""(\d{1,2})\s*-\s*(\d{1,2})\s*сезон"""),
        Regex("""сезоны?:?\s*(\d{1,2})\s*-\s*(\d{1,2})"""),
        Regex("""\bs(\d{1,2})()(?!\d)"""),
        Regex("""(\d{1,2})()\s*сезон"""),
        Regex("""сезон:?\s*(\d{1,2})()"""),
        Regex("""\bseason\s*(\d{1,2})()"""),
    )
    for (p in patterns) {
        val m = p.find(t) ?: continue
        val a = m.groupValues[1].toInt()
        val b = m.groupValues[2].toIntOrNull() ?: a
        if (a > 0 && b >= a) return a..b
    }
    return null
}

fun parseRelease(h: Hit): Rel {
    val t = h.title.lowercase()
    val res = when {
        "2160p" in t -> 2160
        "1080p" in t || "1080i" in t -> 1080
        "720p" in t -> 720
        Regex("""\b(4k|uhd)\b""").containsMatchIn(t) -> 2160
        else -> 0
    }
    // A Ukrainian dub is not what "дубляж" means here.
    val ukr = Regex("""\bukr\b""").containsMatchIn(t)
    val dub = !ukr && DUB.containsMatchIn(h.title)
    val multi = MVO.containsMatchIn(h.title)
    return Rel(
        hit = h, res = res,
        hdr = Regex("""\bhdr(10)?\+?\b""").containsMatchIn(t),
        dv = "dolby vision" in t || Regex("""\bdv\b""").containsMatchIn(t),
        dub = dub, multi = multi,
        russian = dub || multi || CYR.containsMatchIn(h.title),
        seasons = seasonsOf(h.title),
        cam = camKind(h.title) != null,
    )
}

private val CUT = Regex("""(19|20)\d\d|2160p|1080p|720p|4k|uhd|s\d{1,2}(e\d+)?|season|сезон|web|webrip|bdrip|bluray|hdrip|dvdrip|remux|hybrid|repack""")

/** True when one of the names in the release title is exactly one of [names] (normalised). */
fun namesMatch(title: String, names: Set<String>): Boolean {
    val head = cleanTitle(title).split(Regex("""\s*[(\[]""")).first()
    return head.split("/", "|").any { seg ->
        val tokens = normName(seg).split(' ').filter { it.isNotEmpty() }
        tokens.joinToString(" ") in names ||
            (1 until tokens.size).any { i -> CUT.matches(tokens[i]) && tokens.take(i).joinToString(" ") in names }
    }
}

/** Is this release the film / series [names] of [year]? */
fun sameFilm(h: Hit, names: Set<String>, year: Int?, tv: Boolean): Boolean {
    if (h.category in 1000..1999 || h.category in 3000..4999 || h.category in 6000..7999) return false
    if (JUNK.containsMatchIn(h.title) || !namesMatch(h.title, names)) return false
    if (year == null) return true
    // Years after the name; a title that is itself a year ("1917") must not count.
    val years = Regex("""(?<![\dx])(19\d\d|20\d\d)(?![\dpx])""").findAll(h.title).map { it.value.toInt() }
        .filter { it.toString() !in names }.toList()
    return if (tv) years.isEmpty() || years.first() >= year - 1
    else years.isEmpty() || years.any { it in year - 1..year + 1 }
}

/** Higher = better. [want] is the preferred resolution: 2160 or 1080. */
fun score(r: Rel, want: Int): Double {
    var s = 0.0
    // A cinema copy is below anything else, however well seeded.
    if (r.cam) s -= 1_000_000
    if (r.hit.seeders >= 5) s += 100_000
    else if (r.hit.seeders >= 1) s += 50_000
    if (r.russian) s += 20_000
    val order = if (want >= 2160) listOf(2160, 1080, 720, 0) else listOf(1080, 720, 2160, 0)
    s += (4 - order.indexOf(r.res)) * 2000
    if (want >= 2160 && r.res == 2160 && r.hdr) s += 500
    // Dolby Vision without an HDR10 layer plays with wrong colours on many TVs.
    if (r.dv && !r.hdr) s -= 800
    if (r.dub) s += 300 else if (r.multi) s += 150
    val t = r.hit.title.lowercase()
    if ("web-dl" in t || "bdrip" in t || "bluray" in t || "blu-ray" in t) s += 100
    val gb = r.hit.size / 1073741824.0
    if (gb > 60) s -= 1500
    // Tiny files at a high resolution look bad.
    if (r.res >= 1080 && !r.multi && gb in 0.01..1.5 && r.seasons == null) s -= 400
    return s + 40 * ln(1.0 + r.hit.seeders)
}

/** Releases of one film, best first, cinema copies last. */
fun rank(hits: List<Hit>, names: Set<String>, year: Int?, tv: Boolean, season: Int?, want: Int): List<Rel> =
    hits.filter { sameFilm(it, names, year, tv) }
        .distinctBy { normName(it.title) + it.size / 10_000_000 }
        .map(::parseRelease)
        .filter { season == null || it.seasons?.contains(season) == true }
        .sortedByDescending { score(it, want) }
