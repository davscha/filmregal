package de.filmregal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.ImageLoader
import coil.map.Mapper
import coil.request.Options
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Öffnet die neuen Seiten mit erfundenen Titeln und legt Bilder davon in build/ansichten ab. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w825dp-h1290dp-port-hdpi")
class AnsichtTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun picture(f: File, w: Int, h: Int, hue: Float, text: String) {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun hsv(a: Float, s: Float, v: Float) = android.graphics.Color.HSVToColor(floatArrayOf(a % 360, s, v))
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), hsv(hue, 0.6f, 0.9f), hsv(hue + 60, 0.8f, 0.3f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = android.graphics.Color.WHITE
        p.textSize = w / 9f
        if (w > h) {
            c.drawCircle(w * 0.62f, h * 0.2f, h * 0.14f, p)
            c.drawRoundRect(w * 0.52f, h * 0.37f, w * 0.72f, h * 1.1f, 60f, 60f, p)
        }
        c.drawText(text, w * 0.08f, h * 0.85f, p)
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }
    }

    private fun shot(scenario: ActivityScenario<MainActivity>, name: String) {
        repeat(12) {
            rule.waitForIdle()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(150)
        }
        scenario.onActivity { a ->
            val v = a.window.decorView
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(b))
            File("build/ansichten").mkdirs()
            File("build/ansichten/$name.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 72, it) }
        }
    }

    @Test
    fun seitenLassenSichOeffnen() {
        val d = Deps.get(ctx)
        d.settings.nas = NasConfig("127.0.0.1", "x", "", "", "")
        Coil.setImageLoader(
            ImageLoader.Builder(ctx).allowHardware(false).crossfade(false).components {
                add(object : Mapper<String, File> {
                    override fun map(data: String, options: Options) = d.images.localFor(data)
                })
            }.build()
        )
        val names = listOf("Nebelküste", "Der letzte Leuchtturm", "Sternenfänger", "Kaffee um Mitternacht", "Das rote Zelt", "Winterlicht", "Hafen der Diebe", "Zwei Sommer")
        val genres = listOf(listOf(12, 14), listOf(18, 9648), listOf(878, 28), listOf(35, 10749), listOf(53, 80), listOf(10751, 16), listOf(28, 35), listOf(18, 10749))
        val now = System.currentTimeMillis()
        val files = mutableListOf<Pair<String, Long>>()
        fun meta(i: Int, title: String) = JSONObject().put("id", i + 1).put("title", title).put("poster", "/p$i.jpg").put("backdrop", "/b$i.jpg")
            .put("overview", (if (i % 8 == 6) "Kurz vor Weihnachten: " else "") + "Als in einem verschlafenen Küstenort ein altes Schiff auftaucht, muss sich eine Uhrmacherin ihrer Vergangenheit stellen und findet dabei ungeahnte Verbündete.")
            .put("year", "${1988 + i}").put("rating", 6.0 + i % 4).put("genres", JSONArray(genres[i % 8]))
        repeat(40) { i ->
            val title = names[i % 8] + if (i >= 8) " ${i / 8 + 1}" else ""
            picture(d.images.file(Images.Kind.POSTER, "p$i.jpg"), 342, 513, i * 47f, title)
            picture(d.images.file(Images.Kind.BACKDROP, "b$i.jpg"), 1280, 720, i * 47f, "")
            val added = now - (i * 3 + 1) * 86_400_000L
            if (i % 4 == 1) {
                for (s in 1..2) for (e in 1..6) files += "Hulu/$title/$title S0${s}E0$e.mp4" to added
                d.db.putJson("meta", "t|${title.lowercase()}|", meta(i, title))
            } else {
                files += "${if (i % 8 == 0) "Disney" else if (i % 8 == 4) "Pixar" else "Prime"}/$title.mp4" to added
                d.db.putJson("meta", "m|${title.lowercase()}|", meta(i, title))
            }
        }
        repeat(40) { i ->
            val reihe = i % 8 == 2 || i % 8 == 3
            d.db.putJson("meta", "k|${i + 1}", if (reihe) JSONObject().put("id", 100 + i % 8).put("name", names[i % 8] + " Filmreihe") else JSONObject())
        }
        d.db.putJson("meta", "s|2|1", JSONObject().put("v2", true).put("episodes", JSONArray((1..6).map {
            JSONObject().put("n", it).put("name", "Kapitel $it").put("overview", "Ein Sturm zieht auf und niemand traut dem neuen Wärter.").put("rt", 44)
        })))
        d.db.putJson("meta", "c|tv|2", JSONObject().put("directors", JSONArray()).put("cast", JSONArray((1..6).map {
            JSONObject().put("id", it).put("name", "Beispiel Person $it").put("character", "Rolle $it")
        })))
        for (root in listOf("Prime", "Hulu", "Disney", "Pixar")) d.db.putLibrary(root, files.filter { it.first.startsWith(root) }, now)
        d.reload()
        d.store.savePosition(Item("Prime/Sternenfänger.mp4", "Sternenfänger"), 2_000_000, 7_000_000)
        d.store.savePosition(Item("Hulu/Der letzte Leuchtturm/Der letzte Leuchtturm S01E02.mp4", "x"), 900_000, 2_640_000)
        val all = d.libraries.all().titles()
        fun find(n: String) = all.first { it.name == n }
        listOf("Winterlicht", "Das rote Zelt").filter { n -> all.any { it.name == n } }.forEach { d.store.toggleMine(find(it), it) }

        ActivityScenario.launch(MainActivity::class.java).use { s ->
            shot(s, "1_start")
            rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction() and androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).performScrollToNode(androidx.compose.ui.test.hasText("Weihnachten im Regal"))
            shot(s, "1b_banner")
            Nav.page = "sammlungen"
            shot(s, "13_sammlungen")
            Nav.set = "reihe:102"
            shot(s, "14_reihe")
            Nav.set = d.createSet("Kuscheliger Sonntag", listOf("Zwei Sommer", "Das rote Zelt", "Kaffee um Mitternacht").map { find(it).key })
            Nav.addTo = Nav.set
            shot(s, "15_auswahl")
            Nav.addTo = null
            Nav.set = null
            Nav.page = "bibliothek:Prime"
            shot(s, "10_prime")
            Nav.page = "bibliothek:Marvel"
            shot(s, "11_marvel")
            Nav.page = ""
            Nav.open(find("Der letzte Leuchtturm"))
            shot(s, "2_serie")
            Nav.titles.clear()
            Nav.open(find("Sternenfänger"))
            shot(s, "3_film")
            Nav.openSearch()
            shot(s, "4_suche")
            Nav.tab = "mein"
            shot(s, "5_mein")
            Nav.page = "einstellungen"
            shot(s, "9_einstellungen")
            Nav.page = ""
            Nav.classic = true
            AppNav.screen = "lib:Prime"
            shot(s, "6_alt")
            DetailNav.current = DetailTarget(find("Sternenfänger").movie!!, listOf(find("Sternenfänger").movie!!))
            shot(s, "6b_alt_info")
            DetailNav.current = null
            AppNav.screen = "settings"
            shot(s, "6c_alt_einstellungen")
            Nav.classic = false
        }
        RuntimeEnvironment.setQualifiers("w1290dp-h780dp-land-hdpi")
        Nav.tab = "start"
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            shot(s, "7_start_quer")
            rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction() and androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).performScrollToNode(androidx.compose.ui.test.hasText("Weihnachten im Regal"))
            shot(s, "7b_banner_quer")
            Nav.page = "bibliothek:Disney"
            shot(s, "12_disney_quer")
            Nav.set = "reihe:102"
            shot(s, "16_reihe_quer")
            Nav.set = null
            Nav.page = ""
            Nav.open(find("Der letzte Leuchtturm"))
            shot(s, "8_serie_quer")
            Nav.titles.clear()
            Nav.classic = true
            AppNav.screen = "lib:Hulu"
            shot(s, "17_alt_quer")
            Nav.classic = false
        }
    }
}
