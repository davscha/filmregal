package de.filmregal

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DbTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val tmp = File(ctx.cacheDir, "kopie.db")

    private fun Db.pull(from: Db): Db.Merge {
        from.snapshot(tmp)
        return merge(tmp)
    }

    private fun meta(title: String) = JSONObject().put("title", title).put("poster", "/p$title.jpg").put("backdrop", "/b$title.jpg")

    @Test
    fun alteDatenWerdenUebernommen() {
        val film = "Disney/Filme/Vaiana [2016].mp4"
        val folge = "Hulu/Serien/Mystery/Sleepy Hollow/Staffel 01/Sleepy Hollow S01E02.mp4"
        File(ctx.filesDir, "meta4.json").writeText(JSONObject().put("m|vaiana|2016", meta("Vaiana")).toString())
        File(ctx.filesDir, "overrides.json").writeText(JSONObject().put("m|$film", meta("Eigener")).toString())
        File(ctx.filesDir, "libraries").mkdirs()
        File(ctx.filesDir, "libraries/lib_1.json").writeText(
            JSONObject().put("root", "Hulu").put("scannedAt", 5L).put("paths", JSONArray(listOf(folge))).put("added", JSONArray(listOf(7L))).toString()
        )
        fun item(p: String, t: String) = JSONObject().put("path", p).put("title", t)
        ctx.getSharedPreferences("store", Context.MODE_PRIVATE).edit()
            .putLong("pos:$film", 60_000).putLong("len:$film", 120_000)
            .putLong("pos:$folge", 40_000).putLong("len:$folge", 80_000)
            .putBoolean("seen:Pixar/Oben.mp4", true)
            .putString("recent", JSONArray(listOf(item(folge, "Folge 2"), item(film, "Vaiana"))).toString())
            .putString(
                "playlists",
                JSONArray(
                    listOf(
                        JSONObject().put("name", "Zuerst").put("items", JSONArray(listOf(item(film, "Vaiana")))),
                        JSONObject().put("name", "Abends").put("items", JSONArray()),
                    )
                ).toString(),
            ).commit()

        val db = Db(ctx, "alt.db")
        OldData.import(ctx, db)
        val store = Store(db)
        assertEquals(listOf("Folge 2", "Vaiana"), store.recents().map { it.title })
        assertEquals(0.5f, store.progress(film))
        assertTrue(store.isWatched("Pixar/Oben.mp4"))
        assertEquals(listOf("Zuerst", "Abends"), store.playlists().map { it.name })
        assertEquals(film, store.playlists()[0].items.single().path)
        val repo = MetaRepo(db, Settings(ctx))
        assertEquals("Eigener", repo.peekMovie(classify(film) as Movie)?.title)
        assertEquals("Vaiana", repo.peekMovie("Vaiana", "2016")?.title)
        val lib = LibraryStore(db).load("Hulu")!!
        assertEquals("Sleepy Hollow", lib.shows.single().name)
        assertEquals(7L, lib.videos.single().added)
        assertTrue(File(ctx.filesDir, "meta4.json").exists())
        assertEquals(setOf("pEigener.jpg", "pVaiana.jpg"), db.images("poster"))
    }

    @Test
    fun neuererStandGewinnt() {
        val a = Db(ctx, "a.db")
        val b = Db(ctx, "b.db")
        a.putJson("korrektur", "m|x", meta("Alt"), 10)
        b.putJson("korrektur", "m|x", meta("Neu"), 20)
        a.putProgress("x", Progress("X", 5, 10, recent = true, changed = 30))
        b.putProgress("x", Progress("X", 1, 10, recent = true, changed = 5))
        a.putLibrary("Disney", listOf("Disney/A.mp4" to 1L), 100)
        b.putLibrary("Disney", listOf("Disney/B.mp4" to 1L, "Disney/C.mp4" to 1L), 200)

        assertTrue(a.pull(b).outgoing)          // a weiß mehr über "x"
        assertFalse(b.pull(a).outgoing)         // danach sind beide gleich
        assertEquals(Db.Merge(0, false), a.pull(b))
        for (db in listOf(a, b)) {
            assertEquals("Neu", db.readJson("korrektur")["m|x"]!!.getString("title"))
            assertEquals(5L, db.readProgress()["x"]!!.pos)
            assertEquals(2, db.readLibrary("Disney")!!.videos.size)
        }
    }

    @Test
    fun geloeschtesBleibtGeloescht() {
        val a = Db(ctx, "a2.db")
        val b = Db(ctx, "b2.db")
        a.putJson("korrektur", "m|x", meta("X"), 10)
        a.putList(Db.PLAYLIST, Playlist("Abend", listOf(Item("x", "X"))), changed = 10)
        b.pull(a)
        assertEquals(1, b.readLists(Db.PLAYLIST).size)
        b.putJson("korrektur", "m|x", null)
        b.putList(Db.PLAYLIST, Playlist("Abend", emptyList()), deleted = true)
        a.pull(b)
        b.pull(a)
        for (db in listOf(a, b)) {
            assertNull(db.readJson("korrektur")["m|x"])
            assertTrue(db.readLists(Db.PLAYLIST).isEmpty())
        }
    }

    @Test
    fun allesNeuLadenGiltAuchFuerDasBackup() {
        val a = Db(ctx, "a3.db")
        val b = Db(ctx, "b3.db")
        a.putJson("meta", "m|x|", meta("Falsch"), 10)
        a.putJson("korrektur", "m|x", meta("Eigene"), 10)
        a.putLibrary("Disney", listOf("Disney/A.mp4" to 1L), 10)
        b.pull(a)
        a.resetMeta()
        a.pull(b)
        assertTrue(a.readJson("meta").isEmpty())
        assertTrue(a.libraryRoots().isEmpty())
        assertEquals(1, a.readJson("korrektur").size)
        b.pull(a)
        assertTrue(b.readJson("meta").isEmpty())
    }

    @Test
    fun kaputteDateiSchadetNicht() {
        val a = Db(ctx, "a4.db")
        a.putJson("korrektur", "m|x", meta("X"))
        tmp.writeText("Das ist keine Datenbank. ".repeat(500))
        assertTrue(runCatching { a.merge(tmp) }.exceptionOrNull() is BackupUnreadable)
        tmp.writeText("")
        assertTrue(runCatching { a.merge(tmp) }.exceptionOrNull() is BackupUnreadable)
        assertEquals(1, a.readJson("korrektur").size)
    }
}
