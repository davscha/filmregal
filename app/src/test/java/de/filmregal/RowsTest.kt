package de.filmregal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RowsTest {
    private val day = LocalDate.of(2026, 7, 1)
    private fun film(n: Int) = Title(Movie("Prime/F$n.mp4", "F$n", null, n.toLong()), null)
    private fun folge(s: Int, e: Int) = Episode("Hulu/S S%02dE%02d.mp4".format(s, e), "Serie", null, s, e, 5)
    private val serie = Title(null, Show("Serie", null, listOf(folge(1, 1), folge(1, 2), folge(2, 1))))
    private val filme = (1..60).map { film(it) }
    private val metas = filme.associate { t ->
        val n = t.name.drop(1).toInt()
        t.key to Meta(t.name, "/p.jpg", "Text", "${1980 + n % 45}", n, "/b.jpg", 5 + n % 5.0, genres = listOf(listOf(28, 12, 35)[n % 3], listOf(35, 18)[n % 2]))
    }
    @Test
    fun weiterschauenKenntDieNaechsteFolge() {
        fun p(changed: Long, seen: Boolean = false, recent: Boolean = false) = Progress("", 1, 2, seen, recent, changed)
        val alle = filme + serie
        val a = folge(1, 1).path
        val b = folge(1, 2).path
        assertEquals(b, Rows.resume(alle, listOf(a to p(9, seen = true))).single().video.path)
        assertEquals(folge(2, 1).path, Rows.resume(alle, listOf(b to p(9, seen = true), a to p(8, seen = true))).single().video.path)
        assertEquals(b, Rows.resume(alle, listOf(b to p(9, recent = true), a to p(8, seen = true))).single().video.path)
        // Von Hand entfernt: Die Serie taucht nicht über eine ältere Folge wieder auf
        assertTrue(Rows.resume(alle, listOf(b to p(9), a to p(8, seen = true))).isEmpty())
        // Fertiger Film und gelöschte Datei erscheinen nicht
        assertTrue(Rows.resume(alle, listOf("Prime/F1.mp4" to p(9, seen = true), "Prime/weg.mp4" to p(8, recent = true))).isEmpty())
    }

    @Test
    fun sliderZeigtUngeseheneZuerst() {
        val seen = filme.take(55).mapTo(HashSet()) { it.key }
        val h = Rows.heroes(filme, { metas[it.key] }, { it.key in seen }, 7L)
        assertEquals(8, h.map { it.key }.toSet().size)
        assertTrue(h.take(5).none { it.key in seen })
        assertTrue(Rows.heroes(listOf(serie), { metas[it.key] }, { false }, 7L).isEmpty())
    }

    @Test
    fun restzeit() {
        assertEquals("Noch 1 Std. 21 Min.", resumeLabel(filme[0].video, 81 * 60_000L))
        assertEquals("Noch 16 Min.", resumeLabel(filme[0].video, 16 * 60_000L))
        assertTrue(resumeLabel(folge(1, 2), 0).isNotBlank())
    }

    @Test
    fun neuSchild() {
        val now = 100 * 86_400_000L
        val alt = now - 40 * 86_400_000L
        assertNull(newFlag(Title(Movie("a", "a", null, alt), null), now))
        assertEquals("Neu hinzugefügt", newFlag(Title(Movie("a", "a", null, now), null), now))
        assertEquals("Neue Folgen", newFlag(Title(null, Show("S", null, listOf(folge(1, 1).copy(added = alt), folge(1, 2).copy(added = now)))), now))
    }

    @Test
    fun reihenEinerBibliothek() {
        val rows = plusRows("Marvel", filme + serie, { metas[it.key] }, day)
        assertEquals(listOf("Marvel Highlights", "Neu hinzugefügt", "Serien", "Filme"), rows.take(4).map { it.label })
        assertEquals("serien", rows[2].more)
        assertTrue(rows[2].titles.all { it.isShow } && rows[3].titles.none { it.isShow })
        assertEquals("F60", rows[1].titles.first().name)
        assertEquals(rows.size, rows.map { it.label }.toSet().size)
        assertEquals(rows, plusRows("Marvel", filme + serie, { metas[it.key] }, day))
        assertTrue(plusRows("Leer", emptyList(), { null }, day).isEmpty())
    }
}
