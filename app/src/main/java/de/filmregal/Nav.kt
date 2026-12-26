package de.filmregal

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** Seiten, die rechts über der gewählten Seite liegen: eine Sammlung und darüber eine Serie. */
object Nav {
    /** Offene Sammlung ([FilmSet.id]). */
    var set by mutableStateOf<String?>(null)

    /** Sammlung, für die gerade Titel ausgewählt werden. */
    var addTo by mutableStateOf<String?>(null)

    /** Serie, die aus einer Sammlung oder "Meine Liste" geöffnet wurde. */
    var show by mutableStateOf<Title?>(null)

    /** Alle Sammlungen, laufend berechnet in [rememberCatalog]. */
    var sets by mutableStateOf<List<FilmSet>>(emptyList())

    fun open(t: Title) {
        t.movie?.let { DetailNav.current = DetailTarget(it, listOf(it)) }
        if (t.isShow) show = t
    }

    fun close() {
        set = null
        addTo = null
        show = null
    }

    /** Je Start der App andere Titel im Slider. */
    val heroSeed = System.currentTimeMillis()
}

/** Alle Titel; holt nebenbei fehlende Infos und stellt daraus die Sammlungen zusammen. */
@Composable
fun rememberCatalog(d: Deps): List<Title> {
    val titles = rememberTitles(d)
    var loaded by remember { mutableIntStateOf(0) }

    LaunchedEffect(titles, MetaVersion.tick.intValue) {
        var n = 0
        titles.orEmpty().forEach {
            if (d.meta.peek(it) == null) {
                d.meta.load(it)
                if (++n % 20 == 0) loaded++
            }
        }
        if (n > 0) loaded++

        // Danach herausfinden, welche Filme zu einer Reihe gehören
        val ids = titles.orEmpty().filter { !it.isShow }.mapNotNull { d.meta.peek(it)?.id }.filter { it != 0 && !d.meta.hasPart(it) }.distinct()
        for ((i, batch) in ids.chunked(4).withIndex()) {
            val ok = coroutineScope { batch.map { async { d.meta.loadPart(it) } }.awaitAll() }
            if (ok.none { it }) break // kein Netz: beim nächsten Mal weiter
            if (i % 15 == 14) loaded++
        }
        if (ids.isNotEmpty()) loaded++
    }

    LaunchedEffect(titles, loaded, MetaVersion.tick.intValue, UiRefresh.tick.intValue) {
        if (titles != null) Nav.sets = withContext(Dispatchers.Default) { FilmSets.build(titles, d.meta::peek, d.meta::peekPart, d.meta.setEdits()) }
    }
    return titles.orEmpty()
}

/** Alle Titel aus allen Ordnern. null = wird noch gelesen. */
@Composable
fun rememberTitles(d: Deps): List<Title>? {
    val version = LibraryVersion.tick.intValue
    return produceState<List<Title>?>(null, version) {
        value = withContext(Dispatchers.Default) { d.libraries.all().titles() }
    }.value
}

@Composable
fun rememberMeta(d: Deps, t: Title): Meta {
    val version = MetaVersion.tick.intValue
    val fallback = remember(t.key) { Meta(t.name, null, null, t.year) }
    return produceState(d.meta.peek(t) ?: fallback, t.key, version) { value = d.meta.load(t) }.value
}

@Composable
fun rememberMine(d: Deps, titles: List<Title>): List<Title> = remember(titles, UiRefresh.tick.intValue) {
    val byKey = titles.associateBy { it.key }
    d.store.myKeys().mapNotNull { byKey[it] }
}

/** Schriftzug des Titels; ohne Schriftzug oder wenn er auf Dunkel nicht lesbar wäre, einfach der Name. */
@Composable
fun TitleLogo(d: Deps, t: Title, meta: Meta) {
    val ctx = LocalContext.current
    val path by produceState<String?>(null, meta.id) { value = d.meta.logo(t.kind, meta.id) }
    var failed by remember(path) { mutableStateOf(false) }
    val logo = path
    if (logo != null && !failed) {
        AsyncImage(
            model = ImageRequest.Builder(ctx).data(TMDB_LOGO + logo).allowHardware(false).build(),
            contentDescription = meta.title,
            contentScale = ContentScale.Fit,
            alignment = Alignment.BottomStart,
            onSuccess = { s -> if (isDark((s.result.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap)) failed = true },
            onError = { failed = true },
            modifier = Modifier.widthIn(max = 300.dp).fillMaxWidth().height(110.dp),
        )
    } else {
        Text(meta.title, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

private fun isDark(b: android.graphics.Bitmap?): Boolean {
    if (b == null) return false
    var sum = 0L
    var n = 0
    for (y in 0 until b.height step maxOf(1, b.height / 24)) for (x in 0 until b.width step maxOf(1, b.width / 48)) {
        val c = b.getPixel(x, y)
        if (android.graphics.Color.alpha(c) < 128) continue
        sum += (android.graphics.Color.red(c) * 3 + android.graphics.Color.green(c) * 6 + android.graphics.Color.blue(c)) / 10
        n++
    }
    return n > 0 && sum / n < 70
}

/** "Noch 1 Std. 21 Min.", bei Serien mit der Folge davor. */
fun resumeLabel(v: Video, remaining: Long): String {
    val min = ((remaining + 59_999) / 60_000).toInt()
    val rest = when {
        min <= 0 -> null
        min < 60 -> "Noch $min Min."
        min % 60 == 0 -> "Noch ${min / 60} Std."
        else -> "Noch ${min / 60} Std. ${min % 60} Min."
    }
    return listOfNotNull((v as? Episode)?.code, rest).joinToString("  ·  ").ifEmpty { "Weiterschauen" }
}

fun newFlag(t: Title, now: Long): String? {
    val since = now - 14 * 86_400_000L
    return when {
        t.added < since -> null
        t.show != null && t.show.episodes.any { it.added in 1 until since } -> "Neue Folgen"
        else -> "Neu hinzugefügt"
    }
}
