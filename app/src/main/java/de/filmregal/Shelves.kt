package de.filmregal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import java.time.LocalDate
import kotlin.random.Random

/** Eine Bibliothek mit eigener Kachel: Sie gehört zum gleichnamigen Ordner ganz oben auf der Festplatte. */
class Shelf(val name: String, val color: Color) {
    val page get() = PREFIX + name

    /** [root] = Startordner aus den Einstellungen; Groß-/Kleinschreibung, Leerzeichen und Striche sind egal. */
    fun contains(t: Title, root: String) = t.queue.any { simple(folder(it.path, root)) == simple(name) }

    companion object {
        const val PREFIX = "bibliothek:"

        /** Die Kacheln sind fertig, aber vorerst ausgeblendet: Sie lohnen sich erst mit mehr Titeln. */
        const val ON_HOME = false

        val all = listOf(
            Shelf("Disney", Color(0xFF2743A6)),
            Shelf("Pixar", Color(0xFF2C8A8F)),
            Shelf("Marvel", Color(0xFFB3202A)),
            Shelf("Star Wars", Color(0xFF8A7420)),
            Shelf("Hulu", Color(0xFF1F8A4C)),
            Shelf("Prime", Color(0xFF2677B8)),
        )

        fun of(page: String) = all.firstOrNull { it.page == page }

        private fun simple(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()

        private fun folder(path: String, root: String): String {
            val start = root.trim('/')
            val rest = if (start.isNotEmpty() && path.startsWith("$start/")) path.substring(start.length + 1) else path
            return rest.substringBefore('/', "")
        }
    }
}

private val Soft = Color(0xFFB3B3B3)

private fun tint(c: Color) = Brush.linearGradient(0f to c, 0.85f to Color(0xFF1D1B1F), start = Offset.Zero, end = Offset.Infinite)

/** Die Kacheln auf der Startseite: auf dem Tablet alle nebeneinander, auf dem Handy zwei je Zeile. */
@Composable
fun ShelfTiles(d: Deps, titles: List<Title>) {
    val root = d.settings.nas.root
    val filled = remember(titles, root) { Shelf.all.filter { s -> titles.any { s.contains(it, root) } }.toSet() }
    val width = LocalConfiguration.current.screenWidthDp
    val wide = width >= 600
    Column(
        Modifier.padding(start = if (wide) 16.dp else 12.dp, end = if (wide) 16.dp else 12.dp, top = 26.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (line in Shelf.all.chunked(if (wide) 6 else 2)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (s in line) Column(
                Modifier
                    .weight(1f)
                    .height((width * 0.09f).coerceIn(66f, 96f).dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(tint(s.color))
                    .clickable(onClickLabel = "${s.name} öffnen") { Nav.page = s.page },
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(s.name, color = Color.White, fontSize = if (width >= 1000) 23.sp else 19.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (s !in filled) Text("Kommt später", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

/** Die Seite einer Bibliothek: Kopfbild, darunter Filme und Serien. [titles] = null, solange noch gelesen wird. */
@Composable
fun ShelfPage(d: Deps, s: Shelf, titles: List<Title>?, loaded: Int, onBack: () -> Unit) {
    BackHandler { onBack() }
    val version = MetaVersion.tick.intValue
    val root = d.settings.nas.root
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var sort by rememberSaveable { mutableStateOf("added") }
    val own = remember(titles, root) { titles.orEmpty().filter { s.contains(it, root) } }
    val films = remember(own, sort, version, loaded) { d.meta.sorted(own.filter { !it.isShow }, sort) }
    val series = remember(own, sort, version, loaded) { d.meta.sorted(own.filter { it.isShow }, sort) }
    // Jeden Tag ein anderes Bild; jeder Titel zieht sein eigenes Los, damit es beim Laden nicht umspringt
    val cover = remember(own, version, loaded) {
        val seed = LocalDate.now().toEpochDay()
        own.filter { d.meta.peek(it)?.backdrop != null }.maxByOrNull { Random(seed xor it.key.hashCode().toLong()).nextInt() }
    }
    val screen = LocalConfiguration.current
    val edge = if (screen.screenWidthDp >= 600) 16.dp else 12.dp

    Box(Modifier.fillMaxSize().background(Night)) {
        LazyVerticalGrid(
            GridCells.Adaptive(gridPoster),
            contentPadding = PaddingValues(bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = edge),
        ) {
            line("kopf") {
                Box(
                    Modifier
                        .bleed(edge)
                        .height((screen.screenHeightDp * 0.32f).coerceIn(190f, 340f).dp)
                        .background(tint(s.color)),
                ) {
                    cover?.let { t ->
                        AsyncImage(
                            TMDB_BACKDROP + d.meta.peek(t)?.backdrop, null, contentScale = ContentScale.Crop,
                            alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize(),
                        )
                        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Night.copy(alpha = 0.6f), 0.6f to Color.Transparent)))
                    }
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Night)))
                    Column(Modifier.align(Alignment.BottomStart).padding(horizontal = edge, vertical = 14.dp)) {
                        Text(s.name, color = Color.White, fontSize = 46.sp, lineHeight = 50.sp, fontWeight = FontWeight.Black)
                        if (own.isNotEmpty()) Text(
                            listOfNotNull(count(films.size, "Film", "Filme"), count(series.size, "Serie", "Serien")).joinToString("  ·  "),
                            color = Color.White.copy(alpha = 0.85f), fontSize = 16.sp,
                        )
                    }
                }
            }
            if (own.isEmpty()) {
                line("leer") {
                    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (titles == null) CircularProgressIndicator()
                        else {
                            Text("Kommt später", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "Hier erscheinen die Titel von selbst, sobald der Ordner „${s.name}“ mit Filmen oder Serien auf der Festplatte liegt.",
                                color = Soft, fontSize = 16.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp).widthIn(max = 460.dp),
                            )
                        }
                    }
                }
                return@LazyVerticalGrid
            }
            line("auswahl") {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (films.isNotEmpty() && series.isNotEmpty()) {
                        Chip("Filme", null, filter == Filter.FILMS) { filter = if (filter == Filter.FILMS) Filter.ALL else Filter.FILMS }
                        Chip("Serien", null, filter == Filter.SERIES) { filter = if (filter == Filter.SERIES) Filter.ALL else Filter.SERIES }
                    }
                    Spacer(Modifier.weight(1f))
                    MenuButton(Icons.AutoMirrored.Filled.Sort, SORTS.first { it.first == sort }.second, SORTS, sort) { sort = it }
                }
            }
            // Sind nur Filme oder nur Serien da, ist die Auswahl ohne Bedeutung
            val both = films.isNotEmpty() && series.isNotEmpty()
            if (films.isNotEmpty() && (!both || filter != Filter.SERIES)) section(d, "Filme", films)
            if (series.isNotEmpty() && (!both || filter != Filter.FILMS)) section(d, "Serien", series)
        }
        IconButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
        ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück", tint = Color.White) }
    }
}

private fun count(n: Int, one: String, many: String) = if (n == 0) null else "$n ${if (n == 1) one else many}"

private fun LazyGridScope.line(key: String, content: @Composable () -> Unit) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

private fun LazyGridScope.section(d: Deps, label: String, list: List<Title>) {
    line("titel:$label") { Text(label, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp)) }
    items(list, key = { it.key }) { t -> Poster(d, t, Modifier.fillMaxWidth()) }
}

/** Zieht das Kopfbild über den Rand des Rasters hinaus bis an den Bildschirmrand. */
private fun Modifier.bleed(edge: androidx.compose.ui.unit.Dp) = layout { measurable, c ->
    val extra = edge.roundToPx() * 2
    val p = measurable.measure(c.copy(minWidth = c.maxWidth + extra, maxWidth = c.maxWidth + extra))
    layout(c.maxWidth, p.height) { p.place(-extra / 2, 0) }
}
