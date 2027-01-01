package house.kino

import org.junit.Assert.*
import org.junit.Test

class PickTest {
    private fun hit(t: String, gb: Double = 10.0, seeds: Int = 100, cat: Int = 2000) =
        Hit(t, (gb * 1073741824).toLong(), seeds, "x", "magnet:?", null, cat)

    private val franken = setOf(normName("Франкенштейн"), normName("Frankenstein"))

    @Test fun matchesNameAndYear() {
        assertTrue(sameFilm(hit("Франкенштейн / Frankenstein (2025) WEB-DL 1080p"), franken, 2025, false))
        assertTrue(sameFilm(hit("Frankenstein.2025.2160p.Hybrid.MULTI.WEB-DL.DV.HDR.H265-AOC"), franken, 2025, false))
        assertFalse(sameFilm(hit("Франкенштейн / Frankenstein (1931) BDRip 1080p"), franken, 2025, false))
        assertFalse(sameFilm(hit("Frankenstein  The Anatomy Lesson (2025) [1080p]"), franken, 2025, false))
    }

    @Test fun otherTitlesDoNotMatch() {
        val dune = setOf("дюна", "dune")
        assertFalse(sameFilm(hit("Золотая дюна (2021) WEB-DL"), dune, 2021, false))
        assertTrue(sameFilm(hit("Дюна / Dune: Part One (2021) BDRip 1080p"), dune, 2021, false))
        val bb = setOf("во все тяжкие", "breaking bad")
        assertFalse(sameFilm(hit("Путь: Во все тяжкие / El Camino: A Breaking Bad Movie (2019)"), bb, 2008, true))
        assertTrue(sameFilm(hit("Во все тяжкие / Breaking Bad, S1-5E1-62 of 62 (2008-2013) BDRip 720p"), bb, 2008, true))
    }

    @Test fun numbersInNames() {
        assertTrue(sameFilm(hit("Бегущий по лезвию 2049 / Blade Runner 2049 (2017) BDRip"), setOf("blade runner 2049"), 2017, false))
        assertTrue(sameFilm(hit("1917 (2019) BDRip 1080p"), setOf("1917"), 2019, false))
    }

    @Test fun seasons() {
        assertEquals(1..5, seasonsOf("Breaking Bad [S01-05] (2008-2013)"))
        assertEquals(1..8, seasonsOf("Outlander (2014-2026) (S1-8E1-101 of 101)"))
        assertEquals(7..7, seasonsOf("Чужестранка / Outlander [S7] (2023)"))
        assertEquals(2..2, seasonsOf("Сериал 2 сезон"))
        assertNull(seasonsOf("Дюна / Dune (2021)"))
    }

    @Test fun voiceAndHdr() {
        assertFalse(parseRelease(hit("THE HUNGER GAMES (2026) 1080p [Ukr Dub]")).russian)
        assertFalse(parseRelease(hit("Фильм (2026) 2160p | SDR | HDrezka Studio")).hdr)
        assertFalse("HDR" in quality("Фильм (2026) 2160p | SDR | HDrezka Studio", 1L).first)
    }

    @Test fun accentsAreIgnored() {
        assertTrue(namesMatch("Esref Tek s01 WEB DLRip720p", setOf(normName("Eşref Tek"))))
        assertEquals("йод", normName("Йод"))
    }

    @Test fun cinemaCopies() {
        assertEquals("CAMRip", camKind("Дюна 3 (2026) CAMRip 1080p"))
        assertEquals("TS", camKind("Dune.Part.Three.2026.1080p.TS.x264"))
        assertEquals("TS", camKind("Мстители (2026) TeleSynch"))
        assertEquals("TC", camKind("Мстители (2026) HDTC"))
        assertNull(camKind("Камера / Cam (2018) WEB-DL 1080p"))
        assertNull(camKind("Фильм (2026) WEB-DL 1080p | звук с TS"))
        assertTrue(hallSound("Фильм (2026) WEB-DL 1080p | звук с TS"))
        assertEquals("CAMRip", quality("Дюна 3 (2026) HDCAM 2160p", 1L).first.split(" · ").first())
    }

    @Test fun ranking() {
        val list = listOf(
            hit("Франкенштейн / Frankenstein (2025) WEB-DL 1080p", 7.5, 11000),
            hit("Франкенштейн / Frankenstein (2025) WEB-DL 2160p | HDR | D", 24.0, 15),
            hit("Франкенштейн / Frankenstein (2025) CAMRip 2160p", 5.0, 900),
            hit("Frankenstein.2025.2160p.WEB-DL.HDR.H265", 26.0, 177),
        )
        val r = rank(list, franken, 2025, false, null, 2160)
        assertEquals(4, r.size)
        assertEquals(list[2].title, r.last().hit.title)
        assertEquals(list[1].title, r[0].hit.title)
        assertEquals(list[0].title, rank(list, franken, 2025, false, null, 1080)[0].hit.title)
    }

    @Test fun deadFourKLosesToLiveFullHd() {
        val list = listOf(
            hit("Frankenstein / Франкенштейн (2025) 2160p HDR | D", 20.0, 1),
            hit("Франкенштейн / Frankenstein (2025) 1080p | D", 8.0, 50),
        )
        assertEquals(list[1].title, rank(list, franken, 2025, false, null, 2160)[0].hit.title)
    }
}
