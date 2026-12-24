package de.filmregal

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/** Läuft nur bei GitHub, gegen einen Samba-Server, der wie die alte FritzBox nur SMB1 spricht. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NasTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val disk = File(System.getenv("NAS_DIR") ?: "/gibt-es-nicht")
    private val cfg = NasConfig("127.0.0.1", "davscha78/Seagate-Portable-01", "", "sammira", "geheim")
    private val info = File(disk, INFO_DIR)

    @Before
    fun vorbereiten() {
        assumeTrue(disk.isDirectory)
        info.deleteRecursively()
        Nas.working = 0
    }

    private class Device(ctx: Context, name: String, online: Boolean = true) {
        val db = Db(ctx, "$name.db")
        val images = Images(File(ctx.filesDir, name))
        val engine = BackupEngine(db, images, File(ctx.cacheDir, name)) { url, target ->
            if (!online) throw IOException("offline")
            target.writeText("Bild $url")
        }
        fun sync(cfg: NasConfig) = runBlocking { engine.run(cfg, {}, {}) }
    }

    private fun meta(t: String) = JSONObject().put("title", t).put("poster", "/p$t.jpg").put("backdrop", "/b$t.jpg")

    @Test
    fun schreibtestUndAusblenden() = runBlocking {
        val d = Device(ctx, "test")
        var text = ""
        d.engine.writeTest(cfg) { text = it }
        println(text)
        assertTrue(text.contains("wieder gelöscht"))
        assertTrue(info.list()!!.isEmpty())
        val names = Nas.list(cfg, "").map { it.name }
        assertTrue("Disney" in names)
        assertFalse(INFO_DIR in names)
    }

    @Test
    fun zweiGeraete() {
        val a = Device(ctx, "tablet")
        val filme = disk.walk().filter { it.isFile && it.extension == "mp4" }.associate { it.path to it.readText() }
        a.db.putJson("meta", "m|x|", meta("X"))
        a.db.putProgress("Disney/X.mp4", Progress("X", 5, 10, recent = true, changed = Db.now()))
        val r = a.sync(cfg)
        assertTrue(r.uploadedDb)
        assertEquals(2, r.uploadedImages)
        assertEquals(BackupEngine.Result(0, false, 0, 0), a.sync(cfg))
        assertEquals(setOf("db", "poster", "hintergrund", "sicherungen"), info.list()!!.toSet())

        // Neues Gerät ohne Internet bekommt alles von der Festplatte
        val b = Device(ctx, "handy", online = false)
        val rb = b.sync(cfg)
        assertEquals(2, rb.received)
        assertFalse(rb.uploadedDb)
        assertEquals(0, rb.missingImages)
        assertTrue(b.images.localFor(TMDB_IMG + "/pX.jpg")!!.readText().startsWith("Bild"))

        b.db.putList(Db.PLAYLIST, Playlist("Abend", listOf(Item("Disney/X.mp4", "X"))))
        assertTrue(b.sync(cfg).uploadedDb)
        assertEquals(1, a.sync(cfg).received)
        assertEquals("Abend", a.db.readLists(Db.PLAYLIST).single().name)
        assertEquals(1, File(info, "sicherungen").list()!!.size)
        assertEquals(listOf("filmregal.db"), File(info, "db").list()!!.toList())

        // Beschädigte Hauptdatei: Sicherung greift, eine heile Datei entsteht neu
        File(info, "db/filmregal.db").writeText("kaputt")
        val c = Device(ctx, "drittes", online = false)
        assertTrue(c.sync(cfg).uploadedDb)
        assertEquals(1, c.db.readProgress().size)
        assertTrue(a.sync(cfg).uploadedDb)
        c.sync(cfg)
        assertEquals("Abend", c.db.readLists(Db.PLAYLIST).single().name)
        assertEquals(filme, disk.walk().filter { it.isFile && it.extension == "mp4" }.associate { it.path to it.readText() })
    }

    @Test
    fun geloeschteFilmeVerschwinden() = runBlocking {
        val prime = File(disk, "Prime")
        val a = File(prime, "Filme/Abenteuer/A [2001].mp4")
        val b = File(prime, "Filme/Drama/B [2002].mp4")
        val c = File(disk, "Kurz/C.mp4")
        for (f in listOf(a, b, c)) {
            f.parentFile!!.mkdirs()
            f.writeText("Film")
        }
        val pa = "Prime/Filme/Abenteuer/A [2001].mp4"
        val pb = "Prime/Filme/Drama/B [2002].mp4"
        try {
            val db = Db(ctx, "pruefen.db")
            val lib = LibraryStore(db)
            assertTrue(lib.check(cfg, 0))
            assertFalse(lib.check(cfg, 0))
            assertEquals(4, lib.all().videos.size)

            // Ordner kurzzeitig nicht lesbar: Der Film bleibt
            b.parentFile!!.setReadable(false)
            assertFalse(lib.check(cfg, 0))
            b.parentFile!!.setReadable(true)

            a.delete()
            c.parentFile!!.deleteRecursively()
            assertTrue(lib.check(cfg, 0))
            assertEquals(setOf(pa, "Kurz/C.mp4"), lib.missing(listOf(pa, pb, "Kurz/C.mp4", "Unbekannt/D.mp4")))
            assertEquals(2, LibraryStore(db).all().videos.size)

            // Festplatte nicht erreichbar: Es wird nichts ausgeblendet
            assertTrue(runCatching { lib.check(cfg.copy(share = "davscha78/Weg"), 0) }.isFailure)
            assertEquals(2, lib.all().videos.size)
        } finally {
            b.parentFile!!.setReadable(true)
            prime.deleteRecursively()
            File(disk, "Kurz").deleteRecursively()
        }
    }

    /** Das Verfahren, das die FritzBox 7362 SL braucht. */
    @Test
    fun schreibenMitAltemAnmeldeverfahren() = runBlocking {
        Nas.working = 3
        var text = ""
        Device(ctx, "alt").engine.writeTest(cfg) { text = it }
        println(text)
        assertTrue(text.contains("wieder gelöscht"))
        assertEquals(3, Nas.working)
    }

    @Test
    fun ohneSchreibrechtKommtEineVerstaendlicheMeldung() {
        disk.setWritable(false)
        val e = try {
            runCatching { runBlocking { Device(ctx, "ro").engine.writeTest(cfg) {} } }.exceptionOrNull()
        } finally {
            disk.setWritable(true)
        }
        println(e)
        assertTrue(BackupEngine.explain(e as Exception, cfg).contains("nicht schreiben"))
    }
}
