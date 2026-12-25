package de.filmregal

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FilmSetsTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private fun film(name: String, dir: String = "Prime") = Title(Movie("$dir/$name.mp4", name, null), null)
    private val t1 = film("Alpha 1")
    private val t2 = film("Alpha 2")
    private val t3 = film("Alpha 3")
    private val solo = film("Einzelgänger")
    private val doppelt = film("Alpha 1", "Disney")
    private val all = listOf(t3, t1, solo, t2, doppelt)
    private val ids = mapOf(t1.key to 1, t2.key to 2, t3.key to 3, solo.key to 4, doppelt.key to 1)
    private fun meta(t: Title) = Meta(t.name, null, null, "${1990 + ids.getValue(t.key)}", ids.getValue(t.key), "/b${ids[t.key]}.jpg", 5.0 + ids.getValue(t.key))
    private fun part(id: Int) = if (id <= 3) Part(9, "Alpha Filmreihe") else if (id == 4) Part(8, "Solo Collection") else null
    private fun build(edits: Map<String, SetEdit> = emptyMap(), titles: List<Title> = all) = FilmSets.build(titles, ::meta, ::part, edits)

    @Test
    fun filmreihenEntstehenVonSelbst() {
        val s = build().single()
        assertEquals("Alpha", s.name)
        assertEquals(listOf("Alpha 1", "Alpha 2", "Alpha 3"), s.titles.map { it.name }) // nach Jahr, ohne Doppelten
        assertEquals("/b3.jpg", s.cover)
        assertEquals("Stirb langsam", FilmSets.shortName("Stirb langsam Filmreihe"))
        assertEquals("Alien", FilmSets.shortName("Alien (Filmreihe)"))
        assertEquals("James Bond 007", FilmSets.shortName("James Bond 007 - Collection"))
        assertEquals("Bereihert", FilmSets.shortName("Bereihert"))
    }

    @Test
    fun automatischeSammlungAnpassen() {
        val s = build().single()
        var e = FilmSets.toggle(s, SetEdit(), t2.key)
        assertEquals(listOf("Alpha 1", "Alpha 3"), build(mapOf(s.id to e)).single().titles.map { it.name })
        val kleiner = build(mapOf(s.id to e)).single()
        e = FilmSets.toggle(kleiner, e, t2.key)
        assertEquals(SetEdit(), e) // wieder drin, keine Spur
        e = FilmSets.toggle(s, e, solo.key).copy(name = "Meine Alphas", cover = t1.key)
        val neu = build(mapOf(s.id to e)).single()
        assertEquals("Meine Alphas", neu.name)
        assertEquals("/b1.jpg", neu.cover)
        assertEquals(4, neu.titles.size)
        assertTrue(neu.edited)
        // Nur noch ein Film übrig → keine Sammlung mehr
        assertTrue(build(titles = listOf(t1, solo)).isEmpty())
    }

    @Test
    fun eigeneSammlungBehaeltReihenfolge() {
        val id = "eigen:1"
        var e = SetEdit(name = "Abend", add = listOf(solo.key, "m|weg.mp4", t3.key, t1.key), created = 1)
        fun s() = build(mapOf(id to e)).first { it.id == id }
        assertEquals(listOf("Einzelgänger", "Alpha 3", "Alpha 1"), s().titles.map { it.name })
        e = FilmSets.move(s(), e, t1.key, -1)
        assertEquals(listOf("Einzelgänger", "Alpha 1", "Alpha 3"), s().titles.map { it.name })
        assertTrue("m|weg.mp4" in e.add) // Datei fehlt gerade, bleibt aber gemerkt
        assertEquals(e, FilmSets.move(s(), e, solo.key, -1))
        e = FilmSets.toggle(s(), e, solo.key)
        assertEquals(2, s().titles.size)
        assertEquals(e, SetEdit.from(e.toJson()))
    }

    @Test
    fun aenderungenWandernMitInsBackup() {
        val a = Db(ctx, "sa.db")
        val b = Db(ctx, "sb.db")
        val tmp = File(ctx.cacheDir, "s.db")
        val ma = MetaRepo(a, Settings(ctx))
        ma.saveSet("eigen:1", SetEdit(name = "Abend", add = listOf(t1.key)))
        a.snapshot(tmp)
        b.merge(tmp)
        assertEquals("Abend", MetaRepo(b, Settings(ctx)).setEdits().getValue("eigen:1").name)
        ma.saveSet("eigen:1", null)
        a.snapshot(tmp)
        b.merge(tmp)
        assertTrue(MetaRepo(b, Settings(ctx)).setEdits().isEmpty())
        assertNull(ma.peekPart(5))
        assertFalse(ma.hasPart(5))
    }

    @Test
    fun bannerJeNachTag() {
        val own = (1..9).associate { "eigen:$it" to SetEdit(name = "S$it", add = listOf(t1.key, t2.key), created = it.toLong()) }
        val sets = build(own) + FilmSet(FilmSets.CHRISTMAS, "Weihnachten im Regal", all, null, FilmSet.Kind.THEME) +
            FilmSet("reihe:77", "Versteckt", all, null, FilmSet.Kind.SERIES, hidden = true)
        val winter = LocalDate.of(2026, 12, 25)
        val sommer = LocalDate.of(2026, 7, 1)
        assertEquals(FilmSets.CHRISTMAS, FilmSets.forHome(sets, Filter.ALL, winter).first().id)
        val heute = FilmSets.forHome(sets, Filter.ALL, sommer).map { it.id }
        assertEquals(4, heute.size)
        assertFalse(FilmSets.CHRISTMAS in heute || "reihe:77" in heute)
        assertEquals(heute, FilmSets.forHome(sets, Filter.ALL, sommer).map { it.id })
        assertTrue((1L..5L).any { FilmSets.forHome(sets, Filter.ALL, sommer.plusDays(it)).map { s -> s.id } != heute })
        assertTrue(FilmSets.forHome(sets, Filter.SERIES, sommer).isEmpty())
    }
}
