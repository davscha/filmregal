package de.filmregal

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import java.time.LocalDate
import kotlin.math.absoluteValue
import kotlin.random.Random

/** Das Aussehen der App: ruhiges Anthrazit mit Weiß. */
val PlusBack = Color(0xFF17161B)
val PlusTile = Color(0xFF2C2F38)
private val Line = Color(0xFF3E3D42)
val PlusDim = Color(0xFFB9B9C0)

private val Cabin = FontFamily(
    Font(R.font.cabin_regular, FontWeight.Normal),
    Font(R.font.cabin_semibold, FontWeight.SemiBold),
    Font(R.font.cabin_bold, FontWeight.Bold),
)

private val PlusColors = darkColorScheme(
    primary = Color(0xFFF4F4F4),
    onPrimary = PlusBack,
    primaryContainer = PlusTile,
    onPrimaryContainer = Color.White,
    secondary = PlusDim,
    onSecondary = PlusBack,
    secondaryContainer = PlusTile,
    onSecondaryContainer = Color.White,
    tertiary = PlusDim,
    onTertiary = PlusBack,
    background = PlusBack,
    onBackground = Color(0xFFF4F4F4),
    surface = PlusBack,
    onSurface = Color(0xFFF4F4F4),
    surfaceVariant = PlusTile,
    onSurfaceVariant = PlusDim,
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = PlusBack,
    surfaceContainerLow = Color(0xFF1D1D23),
    surfaceContainer = Color(0xFF24252D),
    surfaceContainerHigh = Color(0xFF282A32),
    surfaceContainerHighest = PlusTile,
    outline = Color(0xFF5B5C66),
    outlineVariant = Line,
    error = Color(0xFFFF8A80),
)

private val PlusType = Typography().run {
    fun TextStyle.cabin() = copy(fontFamily = Cabin)
    copy(
        displayLarge.cabin(), displayMedium.cabin(), displaySmall.cabin(),
        headlineLarge.cabin(), headlineMedium.cabin(), headlineSmall.cabin(),
        titleLarge.cabin(), titleMedium.cabin(), titleSmall.cabin(),
        bodyLarge.cabin(), bodyMedium.cabin(), bodySmall.cabin(),
        labelLarge.cabin(), labelMedium.cabin(), labelSmall.cabin(),
    )
}

@Composable
fun PlusTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = PlusColors, typography = PlusType, content = content)

/** Eine Reihe auf der Startseite einer Bibliothek. */
data class PlusRow(val label: String, val titles: List<Title>, val look: Look, val more: String? = null) {
    /** WIDE = Querformat, BIG = große Poster */
    enum class Look { POSTER, WIDE, BIG }
}

/** Reihen einer Bibliothek: feste oben, darunter täglich gemischte Genres. */
fun plusRows(name: String, titles: List<Title>, meta: (Title) -> Meta?, day: LocalDate): List<PlusRow> {
    val random = Random(day.toEpochDay() * 31 + name.hashCode())
    val series = titles.filter { it.isShow }
    val films = titles.filter { !it.isShow }
    val rows = mutableListOf<PlusRow>()
    fun add(label: String, list: List<Title>, look: PlusRow.Look, min: Int = 1, more: String? = null) {
        if (list.size >= min) rows += PlusRow(label, list.take(20), look, more)
    }
    add("$name Highlights", titles.filter { meta(it)?.poster != null }.sortedByDescending { meta(it)?.rating ?: 0.0 }, PlusRow.Look.POSTER, min = 4)
    add("Neu hinzugefügt", titles.filter { it.added > 0 && meta(it)?.backdrop != null }.sortedByDescending { it.added }, PlusRow.Look.WIDE)
    add("Serien", series.shuffled(random), PlusRow.Look.POSTER, more = "serien")
    add("Filme", films.shuffled(random), PlusRow.Look.BIG, more = "filme")
    Category.all.map { c -> c to titles.filter { c.matches(meta(it)) } }.filter { it.second.size >= 4 }
        .shuffled(random).take(8).forEach { (c, list) -> add(c.label, list.shuffled(random), PlusRow.Look.POSTER) }
    return rows
}

/** Startseite einer Bibliothek: Slider und Reihen. */
@Composable
fun PlusOverview(
    d: Deps,
    name: String,
    titles: List<Title>,
    loaded: Int,
    state: LazyListState,
    onOpen: (Title) -> Unit,
    onLong: (Title) -> Unit,
    onMode: (String) -> Unit,
) {
    val version = MetaVersion.tick.intValue
    val heroes = remember(titles, loaded, version) {
        Rows.heroes(titles, d.meta::peek, { t -> t.queue.any { d.store.isWatched(it.path) } }, Nav.heroSeed)
    }
    val rows = remember(titles, loaded, version) { plusRows(name, titles, d.meta::peek, LocalDate.now()) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = maxWidth
        // Die Seitenleiste nimmt Platz weg, deshalb zählt hier die Breite der Seite, nicht des Bildschirms
        val poster = (width - 40.dp) / (if (width > 800.dp) 5.6f else if (width > 450.dp) 3.5f else 2.4f)
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 40.dp)) {
            if (heroes.isNotEmpty()) item(key = "slider") { PlusSlider(d, heroes, width, onOpen) }
            items(rows, key = { it.label }) { row ->
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 26.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.label, fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    row.more?.let { mode ->
                        Row(Modifier.clip(CircleShape).clickable { onMode(mode) }.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Alle anzeigen", color = PlusDim, fontSize = 15.sp)
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = PlusDim)
                        }
                    }
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(row.titles, key = { it.key }) { t ->
                        val w = if (row.look == PlusRow.Look.POSTER) poster else poster * 1.7f
                        PlusCard(d, t, Modifier.width(w), row.look == PlusRow.Look.WIDE, onLong = { onLong(t) }) { onOpen(t) }
                    }
                }
            }
        }
    }
}

/** Poster oder Hintergrundbild eines Titels. Antippen öffnet ihn. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlusCard(d: Deps, t: Title, modifier: Modifier, landscape: Boolean = false, flag: Boolean = true, onLong: (() -> Unit)? = null, onClick: () -> Unit = { Nav.open(t) }) {
    val meta = rememberMeta(d, t)
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier.aspectRatio(if (landscape) 16f / 9f else 2f / 3f).clip(shape).background(PlusTile).border(1.dp, Color.White.copy(alpha = 0.14f), shape)
            .combinedClickable(onClickLabel = meta.title, onClick = onClick, onLongClick = onLong),
    ) {
        val image = if (landscape) meta.backdrop?.let { TMDB_BACKDROP + it } else meta.poster?.let { TMDB_IMG + it }
        if (image == null) Text(meta.title, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(10.dp))
        else AsyncImage(image, meta.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        if (landscape) {
            // Auf Hintergrundbildern steht kein Titel, deshalb kommt er hier dazu
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to PlusBack.copy(alpha = 0.9f))))
            Text(
                meta.title, color = Color.White, fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
            )
        } else remember(t, flag) { if (flag) newFlag(t, System.currentTimeMillis()) else null }?.let { sign ->
            Text(
                if (sign == "Neue Folgen") sign else "Neu", color = PlusBack, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFFF4F4F4)).padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }
        val progress = if (t.isShow) 0f else progressOf(d, t.video.path).first
        if (progress > 0f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.3f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(Color.White))
        }
    }
}

/** Breite Bilder zum Wischen; die Nachbarn schauen etwas kleiner am Rand hervor. */
@Composable
private fun PlusSlider(d: Deps, titles: List<Title>, width: Dp, onOpen: (Title) -> Unit) {
    val n = titles.size
    val pager = rememberPagerState(initialPage = if (n > 1) n * 500 else 0) { if (n > 1) n * 1000 else n }
    val touched by pager.interactionSource.collectIsDraggedAsState()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(pager.settledPage, touched, n) {
        if (touched || n < 2) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(7_500)
                if (DetailNav.current == null && Nav.set == null && Nav.show == null) break
            }
            pager.animateScrollToPage(pager.currentPage + 1, animationSpec = tween(700))
        }
    }
    Column {
        HorizontalPager(
            pager,
            contentPadding = PaddingValues(horizontal = 24.dp),
            pageSpacing = 12.dp,
            modifier = Modifier.padding(top = 4.dp).height((width * 0.37f).coerceIn(200.dp, 390.dp)),
        ) { page ->
            val t = titles[page % n]
            val meta = rememberMeta(d, t)
            val shape = RoundedCornerShape(10.dp)
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val away = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                        scaleY = 1f - 0.13f * away
                    }
                    .clip(shape).background(PlusTile).border(1.dp, Line, shape).clickable(onClickLabel = meta.title) { onOpen(t) },
            ) {
                WideBackdrop(meta.backdrop, Modifier.fillMaxSize(), PlusBack)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to PlusBack.copy(alpha = 0.8f))))
                Column(Modifier.align(Alignment.CenterStart).padding(start = 28.dp, end = 16.dp, top = 10.dp).widthIn(max = width * 0.42f)) {
                    TitleLogo(d, t, meta)
                    Text(
                        (listOfNotNull(meta.year ?: t.year) + Genres.of(meta.genres).take(2).joinToString(", ")).filter { it.isNotEmpty() }.joinToString(" • "),
                        color = Color.White.copy(alpha = 0.88f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
        }
        if (n > 1) Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.Center) {
            repeat(n) { i ->
                val on = pager.currentPage % n == i
                val w by animateDpAsState(if (on) 20.dp else 7.dp, label = "Punkt")
                Box(Modifier.padding(horizontal = 4.dp).size(w, 7.dp).clip(CircleShape).background(Color.White.copy(alpha = if (on) 0.95f else 0.3f)))
            }
        }
    }
}
