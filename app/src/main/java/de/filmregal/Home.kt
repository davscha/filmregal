package de.filmregal

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Wo man in der neuen Oberfläche gerade ist. */
object Nav {
    /** Die bisherige Ansicht – daraus wird später der Admin-Bereich. */
    var classic by mutableStateOf(false)
    var tab by mutableStateOf("start")

    /** Seite über den Reitern: "einstellungen", "listen", "meine", "gesehen", eine Bibliothek ([Shelf.page]) oder leer. */
    var page by mutableStateOf("")

    /** Offene Titelseiten; von einer Titelseite kommt man zur nächsten und mit Zurück wieder hierher. */
    val titles = mutableStateListOf<Title>()

    fun open(t: Title) {
        if (titles.lastOrNull()?.key != t.key) titles.add(t)
    }

    /** Offene Sammlung ([FilmSet.id]); liegt über den Seiten, aber unter den Titelseiten. */
    var set by mutableStateOf<String?>(null)

    /** Sammlung, für die gerade Titel ausgewählt werden. */
    var addTo by mutableStateOf<String?>(null)

    fun openSearch() {
        tab = "suche"
        page = ""
        set = null
        addTo = null
        titles.clear()
    }

    /** Je Start der App ein anderes Titelbild. */
    val heroSeed = System.currentTimeMillis()
}

val Night = Color(0xFF050505)
private val Panel = Color(0xFF1C1C1C)
private val Soft = Color(0xFFB3B3B3)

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
fun NewApp(d: Deps) {
    var configured by remember { mutableStateOf(d.settings.nas.isComplete) }
    val titles = rememberTitles(d)
    var loaded by remember { mutableIntStateOf(0) }

    // Fehlende Infos im Hintergrund holen; die Reihen füllen sich dabei nach und nach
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

    val sets by produceState(emptyList<FilmSet>(), titles, loaded, MetaVersion.tick.intValue, UiRefresh.tick.intValue) {
        value = withContext(Dispatchers.Default) { FilmSets.build(titles.orEmpty(), d.meta::peek, d.meta::peekPart, d.meta.setEdits()) }
    }

    val tabs = rememberSaveableStateHolder()
    Box(Modifier.fillMaxSize().background(Night).systemBarsPadding()) {
        if (!configured) {
            SettingsScreen(d) {
                configured = d.settings.nas.isComplete
                Backup.auto(d)
            }
            return@Box
        }
        BackHandler(enabled = Nav.tab != "start") { Nav.tab = "start" }
        tabs.SaveableStateProvider(Nav.tab) {
            when (Nav.tab) {
                "suche" -> FindScreen(d, titles.orEmpty(), loaded)
                "mein" -> MineScreen(d, titles.orEmpty(), sets)
                else -> StartScreen(d, titles, loaded, sets)
            }
        }
        if (Nav.page.isEmpty() && Nav.set == null && Nav.titles.isEmpty()) BottomPill(Modifier.align(Alignment.BottomCenter))

        val shelf = Shelf.of(Nav.page)
        if (shelf != null) key(shelf.name) {
            Box(Modifier.fillMaxSize().clickable(enabled = false) {}) { ShelfPage(d, shelf, titles, loaded) { Nav.page = "" } }
        } else if (Nav.page.isNotEmpty()) key(Nav.page) {
            Column(Modifier.fillMaxSize().background(Night).clickable(enabled = false) {}) {
                BackHandler { Nav.page = "" }
                val label = when (Nav.page) {
                    "meine" -> "Meine Liste"
                    "gesehen" -> "Gesehen"
                    "sammlungen" -> "Sammlungen"
                    else -> null
                }
                PageBar(label.orEmpty()) { Nav.page = "" }
                when (Nav.page) {
                    "einstellungen" -> SettingsScreen(d) { Nav.page = ""; Backup.auto(d) }
                    "listen" -> PlaylistsScreen(d)
                    "sammlungen" -> SetsScreen(d, sets)
                    "meine" -> TitleGrid(d, rememberMine(d, titles.orEmpty()))
                    "gesehen" -> TitleGrid(d, remember(titles, UiRefresh.tick.intValue) { titles.orEmpty().filter { t -> t.queue.all { d.store.isWatched(it.path) } } })
                }
            }
        }

        Nav.set?.let { id -> key(id) { SetPage(d, id, sets.firstOrNull { it.id == id }, titles.orEmpty()) } }

        Nav.titles.lastOrNull()?.let { open ->
            // Nach einer Prüfung der Festplatte den aktuellen Stand der Serie zeigen
            val current = titles?.firstOrNull { it.key == open.key } ?: open
            BackHandler { Nav.titles.removeAt(Nav.titles.lastIndex) }
            key(open.key) { TitlePage(d, current, titles.orEmpty(), loaded, sets) }
        }
    }
}

@Composable
fun rememberMine(d: Deps, titles: List<Title>): List<Title> = remember(titles, UiRefresh.tick.intValue) {
    val byKey = titles.associateBy { it.key }
    d.store.myKeys().mapNotNull { byKey[it] }
}

@Composable
fun PageBar(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück", tint = Color.White) }
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Schwebende Leiste am unteren Rand. */
@Composable
private fun BottomPill(modifier: Modifier) {
    Box(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Night.copy(alpha = 0.95f))))
            .padding(top = 40.dp, bottom = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .clip(CircleShape)
                .background(Color(0xF02A2A2A))
                .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                .padding(6.dp),
        ) {
            listOf(
                Triple("start", "Start", Icons.Outlined.Home),
                Triple("suche", "Suche", Icons.Filled.Search),
                Triple("mein", "Mein Filmregal", Icons.Outlined.VideoLibrary),
            ).forEach { (id, label, icon) ->
                val on = Nav.tab == id
                Column(
                    Modifier
                        .widthIn(min = 108.dp)
                        .clip(CircleShape)
                        .background(if (on) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable(role = Role.Tab) { Nav.tab = id }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val tint = if (on) Color.White else Soft
                    Icon(icon, null, Modifier.size(24.dp), tint = tint)
                    Text(label, fontSize = 12.sp, color = if (on) Color.White else Soft, maxLines = 1)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Startseite

private val wide @Composable get() = LocalConfiguration.current.screenWidthDp >= 600
private val edge @Composable get() = if (wide) 16.dp else 12.dp

private data class HomeData(val heroes: List<Title>, val resume: List<Resume>, val rows: List<HomeRow>)

@Composable
private fun StartScreen(d: Deps, titles: List<Title>?, loaded: Int, sets: List<FilmSet>) {
    val ctx = LocalContext.current
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    val version = MetaVersion.tick.intValue
    val tick = UiRefresh.tick.intValue

    val data by produceState<HomeData?>(null, titles, filter, version, loaded, tick) {
        val all = titles ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val history = d.store.history()
            val byPath = HashMap<String, Title>().apply { all.forEach { t -> t.queue.forEach { put(it.path, t) } } }
            val byKey = all.associateBy { it.key }
            HomeData(
                heroes = Rows.heroes(all, d.meta::peek, filter, { t -> t.queue.any { d.store.isWatched(it.path) } }, Nav.heroSeed),
                resume = Rows.resume(all, history).filter { filter == Filter.ALL || it.title.isShow == (filter == Filter.SERIES) },
                rows = Rows.build(
                    all, d.meta::peek, filter, LocalDate.now(),
                    watched = history.filter { it.second.changed > 1 && (it.second.seen || it.second.recent) }
                        .mapNotNull { byPath[it.first] }.distinctBy { it.key },
                    mine = d.store.myKeys().mapNotNull { byKey[it] },
                    started = history.filter { it.second.seen || it.second.pos > 0 }.mapNotNullTo(HashSet()) { byPath[it.first]?.key },
                ),
            )
        }
    }

    // Einmal gewählt, bleiben die Titelbilder stehen, auch wenn weitere Infos eintreffen
    val chosen = remember { HashMap<Filter, List<Title>>() }
    val heroes = remember(data, titles) {
        val fresh = data?.heroes.orEmpty()
        val now = titles.orEmpty().associateBy { it.key }
        val kept = chosen[filter]?.mapNotNull { now[it.key] }.orEmpty()
        // Beim Umschalten zwischen Filmen und Serien ist "data" kurz noch das alte
        val fits = fresh.all { filter == Filter.ALL || it.isShow == (filter == Filter.SERIES) }
        if (kept.size >= Rows.HEROES || kept.size >= fresh.size && kept.isNotEmpty()) kept
        else fresh.also { if (fits) chosen[filter] = it }
    }

    val banners = remember(sets, filter) { FilmSets.forHome(sets, filter, LocalDate.now()) }
    val list = rememberLazyListState()
    val glow by animateFloatAsState(if (list.firstVisibleItemIndex <= 1) 1f else 0f, label = "Schimmer")
    if (category == null) Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = glow }.drawBehind {
            drawRect(Brush.radialGradient(listOf(Color(0xFF56101C), Color.Transparent), center = Offset(size.width, 0f), radius = size.width * 1.15f))
        }
    )

    category?.let { name ->
        BackHandler { category = null }
        CategoryScreen(d, titles.orEmpty(), Category.all.first { it.label == name }, filter, version + loaded) { category = null }
    } ?: LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 130.dp)) {
        item(key = "top") {
            Row(
                Modifier.fillMaxWidth().padding(start = edge, end = 8.dp, top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Wordmark()
                Spacer(Modifier.weight(1f))
                if (Backup.running) {
                    Text(Backup.status.orEmpty().lines().last(), color = Soft, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp))
                    CircularProgressIndicator(Modifier.padding(horizontal = 14.dp).size(18.dp), strokeWidth = 2.dp)
                } else IconButton(onClick = { Backup.refresh(d) { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show() } }) {
                    Icon(Icons.Filled.Refresh, "Festplatte prüfen", tint = Color.White)
                }
            }
        }
        item(key = "chips") {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = edge, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Chip("Kategorien", Icons.Filled.GridView, false) { choosing = true }
                Chip("Filme", null, filter == Filter.FILMS) { filter = if (filter == Filter.FILMS) Filter.ALL else Filter.FILMS }
                Chip("Serien", null, filter == Filter.SERIES) { filter = if (filter == Filter.SERIES) Filter.ALL else Filter.SERIES }
                Chip("Sammlungen", null, false) { Nav.page = "sammlungen" }
            }
        }
        val h = data
        if (h == null || titles.isNullOrEmpty()) {
            item(key = "empty") {
                Column(Modifier.fillMaxWidth().padding(top = 140.dp, start = 32.dp, end = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (h == null || Backup.running) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(20.dp))
                        Text("Deine Filme werden eingelesen …", color = Soft)
                    } else {
                        Text(Backup.status ?: "Auf der Festplatte wurden keine Videos gefunden.", color = Soft, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { Nav.page = "einstellungen" }) { Text("Einstellungen öffnen") }
                    }
                }
            }
            return@LazyColumn
        }
        if (heroes.isNotEmpty()) item(key = "hero") { HeroSlider(d, heroes) }
        if (h.resume.isNotEmpty()) item(key = "resume") { ResumeRow(d, h.resume) }
        if (Shelf.ON_HOME) item(key = "shelves") { ShelfTiles(d, titles) }
        // Nach der zweiten Reihe und dann nach jeder vierten ein Banner
        h.rows.forEachIndexed { i, row ->
            item(key = row.id) { PosterRow(d, row) }
            if (i % 4 == 1) banners.getOrNull(i / 4)?.let { s -> item(key = "banner:${s.id}") { SetBanner(d, s) } }
        }
    }

    if (choosing) CategoryPanel(d, titles.orEmpty(), filter, onPick = { category = it; choosing = false }) { choosing = false }
}

private val Righteous = FontFamily(Font(R.font.righteous))

/** Der Schriftzug oben links auf der Startseite. */
@Composable
private fun Wordmark() = Text(
    buildAnnotatedString {
        withStyle(SpanStyle(color = Color(0xFF2F8CFF))) { append("DISNEY") }
        withStyle(SpanStyle(color = Color(0xFFEC2632))) { append("Prime") }
    },
    fontFamily = Righteous,
    fontSize = if (wide) 36.sp else 28.sp,
    maxLines = 1,
)

@Composable
fun Chip(label: String, icon: ImageVector?, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .clip(shape)
            .background(if (on) Color.White else Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = if (on) 0f else 0.14f), shape)
            .clickable(onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = if (on) Color.Black else Color.White
        icon?.let { Icon(it, null, Modifier.padding(end = 8.dp).size(20.dp), tint = color) }
        Text(label, color = color, fontWeight = FontWeight.Medium)
        if (on) Icon(Icons.Filled.Close, "Auswahl aufheben", Modifier.padding(start = 8.dp).size(18.dp), tint = color)
    }
}

/** Wischbare Titelbilder; links und rechts schaut das nächste hervor. Läuft von selbst weiter, außer man berührt es. */
@Composable
private fun HeroSlider(d: Deps, titles: List<Title>) {
    val n = titles.size
    // Viele Runden, damit man in beide Richtungen endlos wischen kann
    val pager = rememberPagerState(initialPage = if (n > 1) n * 500 else 0) { if (n > 1) n * 1000 else n }
    val touched by pager.interactionSource.collectIsDraggedAsState()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(pager.settledPage, touched, n) {
        if (touched || n < 2) return@LaunchedEffect
        // Läuft nur, solange die Startseite wirklich zu sehen ist
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(7_500)
                if (Nav.titles.isEmpty() && Nav.page.isEmpty() && Nav.set == null) break
            }
            pager.animateScrollToPage(pager.currentPage + 1, animationSpec = tween(700))
        }
    }
    val screen = LocalConfiguration.current
    val height = if (wide) (screen.screenHeightDp * if (screen.screenWidthDp > screen.screenHeightDp) 0.56f else 0.3f).coerceIn(260f, 480f).dp else 230.dp
    Column {
        HorizontalPager(
            pager,
            contentPadding = PaddingValues(horizontal = if (wide) 30.dp else 20.dp),
            pageSpacing = 10.dp,
            modifier = Modifier.padding(top = 4.dp).height(height),
        ) { page -> Hero(d, titles[page % n]) }
        if (n > 1) Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.Center) {
            repeat(n) { i ->
                val on = pager.currentPage % n == i
                val w by animateDpAsState(if (on) 22.dp else 8.dp, label = "Punkt")
                Box(Modifier.padding(horizontal = 4.dp).size(w, 8.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.3f)))
            }
        }
    }
}

@Composable
private fun Hero(d: Deps, t: Title) {
    val meta = rememberMeta(d, t)
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .fillMaxSize()
            .clip(shape)
            .background(Panel)
            .border(1.dp, Color.White.copy(alpha = 0.12f), shape)
            .clickable(onClickLabel = meta.title) { Nav.open(t) },
    ) {
        WideBackdrop(meta.backdrop, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Night.copy(alpha = 0.6f), 0.45f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Night.copy(alpha = 0.75f))))
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 22.dp, vertical = 18.dp).widthIn(max = 420.dp)) {
            TitleLogo(d, t, meta)
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(if (t.isShow) "Serie" else "Film") }
                    (listOfNotNull(meta.year) + Genres.of(meta.genres).take(2)).forEach { append("  ·  $it") }
                },
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

/** Schriftzug des Titels; ohne Schriftzug oder wenn er auf Dunkel nicht lesbar wäre, einfach der Name. */
@Composable
private fun TitleLogo(d: Deps, t: Title, meta: Meta) {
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
        Text(meta.title, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Black, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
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

@Composable
fun PlayButton(d: Deps, t: Title, modifier: Modifier, label: String = "Abspielen") {
    val ctx = LocalContext.current
    val start = remember(t, UiRefresh.tick.intValue) { Rows.startVideo(t, d.store.history()) }
    val going = d.store.position(start.path) > 30_000
    Button(
        onClick = { d.playFrom(ctx, t, start) },
        shape = RoundedCornerShape(5.dp),
        contentPadding = PaddingValues(horizontal = 14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
        modifier = modifier.height(44.dp),
    ) {
        Icon(Icons.Filled.PlayArrow, null)
        Spacer(Modifier.width(6.dp))
        Text(
            (if (going) "Fortsetzen" else if (start is Episode && start != t.queue.first()) "Abspielen" else label) + if (start is Episode && (going || start != t.queue.first())) " ${start.code}" else "",
            fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1,
        )
    }
}

fun Deps.playFrom(ctx: android.content.Context, t: Title, v: Video, fromStart: Boolean = false) {
    val queue = t.queue
    ctx.play(queue.map { itemFor(it) }, queue.indexOfFirst { it.path == v.path }.coerceAtLeast(0), fromStart)
}

@Composable
private fun RowTitle(text: String, onMore: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().let { if (onMore != null) it.clickable(onClick = onMore) else it }.padding(start = edge, end = edge, top = 24.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = if (wide) 23.sp else 20.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (onMore != null) {
            Text("Alle anzeigen", color = Soft)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Soft)
        }
    }
}

/** Anteil an der Bildschirmbreite: quer gut 6 Poster nebeneinander, hoch gut 4, auf dem Handy 3. */
val posterWidth: Dp @Composable get() {
    val c = LocalConfiguration.current
    val share = when {
        !wide -> 0.3f
        c.screenWidthDp > c.screenHeightDp -> 0.155f
        else -> 0.224f
    }
    return (c.screenWidthDp * share).dp.coerceIn(104.dp, 230.dp)
}

/** Große Poster: hoch gut 3 nebeneinander, quer gut 4. */
private val bigPosterWidth: Dp @Composable get() = (posterWidth.value * 1.36f).dp

private val resumeWidth: Dp @Composable get() {
    val c = LocalConfiguration.current
    val share = if (!wide) 0.62f else if (c.screenWidthDp > c.screenHeightDp) 0.225f else 0.305f
    return (c.screenWidthDp * share).dp.coerceIn(200.dp, 340.dp)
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

/** Kleinste Posterbreite in Rastern (Kategorien, Suche, Meine Liste). */
val gridPoster: Dp @Composable get() = if (wide) 176.dp else 100.dp

@Composable
private fun PosterRow(d: Deps, row: HomeRow) {
    Column {
        RowTitle(row.label, if (row.id == "mine") ({ Nav.page = "meine" }) else null)
        LazyRow(contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            items(row.titles, key = { it.key }) { t -> Poster(d, t, Modifier.width(if (row.big) bigPosterWidth else posterWidth)) }
        }
    }
}

/** Ein Poster mit "Neu"-Schild. Antippen öffnet die Titelseite. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Poster(d: Deps, t: Title, modifier: Modifier, flag: Boolean = true, onLong: (() -> Unit)? = null, onClick: () -> Unit = { Nav.open(t) }) {
    val meta = rememberMeta(d, t)
    Box(
        modifier.aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)).background(Panel).combinedClickable(onClickLabel = meta.title, onLongClick = onLong, onClick = onClick),
    ) {
        PosterImage(meta)
        val sign = remember(t, flag) { if (flag) newFlag(t, System.currentTimeMillis()) else null }
        if (sign != null) Text(
            sign,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                .background(MaterialTheme.colorScheme.primary)
                .padding(horizontal = 9.dp, vertical = 3.dp),
        )
    }
}

fun newFlag(t: Title, now: Long): String? {
    val since = now - 14 * 86_400_000L
    return when {
        t.added < since -> null
        t.show != null && t.show.episodes.any { it.added in 1 until since } -> "Neue Folgen"
        else -> "Neu hinzugefügt"
    }
}

@Composable
private fun BoxScope.PosterImage(meta: Meta) {
    Text(
        meta.title,
        color = Color.White,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        maxLines = 5,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.align(Alignment.Center).padding(10.dp),
    )
    meta.poster?.let {
        AsyncImage(TMDB_IMG + it, meta.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResumeRow(d: Deps, list: List<Resume>) {
    val ctx = LocalContext.current
    Column {
        RowTitle("Weiterschauen")
        LazyRow(contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            items(list, key = { it.title.key }) { r ->
                val meta = rememberMeta(d, r.title)
                var menu by remember { mutableStateOf(false) }
                val (progress) = progressOf(d, r.video.path)
                // Antippen spielt weiter, lange drücken öffnet das Menü
                Column(
                    Modifier
                        .width(resumeWidth)
                        .clip(RoundedCornerShape(8.dp))
                        .combinedClickable(
                            onClickLabel = "${meta.title} fortsetzen",
                            onLongClickLabel = "Mehr zu ${meta.title}",
                            onLongClick = { menu = true },
                        ) { d.playFrom(ctx, r.title, r.video) },
                ) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Panel), contentAlignment = Alignment.Center) {
                        AsyncImage(
                            model = meta.backdrop?.let { TMDB_BACKDROP + it } ?: meta.poster?.let { TMDB_IMG + it },
                            contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            Modifier.size(48.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).border(1.5.dp, Color.White, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.PlayArrow, null, tint = Color.White) }
                        if (progress > 0f) ProgressLine(progress, Modifier.align(Alignment.BottomCenter))
                    }
                    Text(
                        remember(r, progress) { resumeLabel(r.video, d.store.remaining(r.video.path)) },
                        color = Soft, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp),
                    )
                    Text(meta.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Infos anzeigen") }, onClick = {
                            menu = false
                            Nav.open(r.title)
                        })
                        DropdownMenuItem(text = { Text("Aus der Reihe entfernen") }, onClick = {
                            menu = false
                            d.store.removeRecent(r.video.path)
                            UiRefresh.tick.intValue++
                        })
                        DropdownMenuItem(text = { Text("Als gesehen markieren") }, onClick = {
                            menu = false
                            d.store.setWatched(r.video.path, true)
                            UiRefresh.tick.intValue++
                        })
                    }
                }
            }
        }
    }
}

@Composable
fun ProgressLine(progress: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.22f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(MaterialTheme.colorScheme.primary))
    }
}

// ---------------------------------------------------------------- Kategorien und Raster

@Composable
private fun CategoryPanel(d: Deps, titles: List<Title>, filter: Filter, onPick: (String) -> Unit, onClose: () -> Unit) {
    BackHandler { onClose() }
    val pool = remember(titles, filter) {
        titles.filter { filter == Filter.ALL || it.isShow == (filter == Filter.SERIES) }.map { d.meta.peek(it) }
    }
    val counts = remember(pool) { Category.all.map { c -> c to pool.count { c.matches(it) } }.filter { it.second > 0 } }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose),
    ) {
        LazyColumn(
            Modifier.fillMaxHeight().width(320.dp).background(Color(0xFF141414)).clickable(enabled = false) {},
            contentPadding = PaddingValues(vertical = 20.dp),
        ) {
            item {
                Text("Kategorien", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(start = 24.dp, bottom = 10.dp))
            }
            items(counts, key = { it.first.label }) { (c, n) ->
                Row(Modifier.fillMaxWidth().clickable { onPick(c.label) }.padding(horizontal = 24.dp, vertical = 13.dp)) {
                    Text(c.labelFor(filter), color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Text("$n", color = Soft)
                }
            }
        }
    }
}

@Composable
private fun CategoryScreen(d: Deps, titles: List<Title>, c: Category, filter: Filter, version: Int, onBack: () -> Unit) {
    var sort by rememberSaveable { mutableStateOf("added") }
    val list = remember(titles, c, filter, sort, version) {
        d.meta.sorted(titles.filter { (filter == Filter.ALL || it.isShow == (filter == Filter.SERIES)) && c.matches(d.meta.peek(it)) }, sort)
    }
    Column(Modifier.fillMaxSize()) {
        PageBar(c.labelFor(filter), onBack)
        Box(Modifier.padding(horizontal = edge)) {
            MenuButton(Icons.AutoMirrored.Filled.Sort, SORTS.first { it.first == sort }.second, SORTS, sort) { sort = it }
        }
        TitleGrid(d, list)
    }
}

@Composable
fun TitleGrid(d: Deps, list: List<Title>) {
    if (list.isEmpty()) {
        CenterMessage("Hier ist noch nichts.")
        return
    }
    LazyVerticalGrid(
        GridCells.Adaptive(gridPoster),
        contentPadding = PaddingValues(start = edge, end = edge, top = 12.dp, bottom = 130.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(list, key = { it.key }) { t -> Poster(d, t, Modifier.fillMaxWidth()) }
    }
}

// ---------------------------------------------------------------- Mein Filmregal

@Composable
private fun MineScreen(d: Deps, titles: List<Title>, sets: List<FilmSet>) {
    val tick = UiRefresh.tick.intValue
    val resume = remember(titles, tick) { Rows.resume(titles, d.store.history()) }
    val mine = rememberMine(d, titles)
    val lists = remember(tick, Nav.page) { d.store.playlists().size }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 130.dp)) {
        item {
            Text("Mein Filmregal", fontSize = 26.sp, fontWeight = FontWeight.Black, color = Color.White, modifier = Modifier.padding(start = edge, top = 16.dp))
        }
        if (resume.isNotEmpty()) item(key = "resume") { ResumeRow(d, resume) }
        if (mine.isNotEmpty()) item(key = "mine") { PosterRow(d, HomeRow("mine", "Meine Liste", mine)) }
        else item(key = "nomine") {
            Column {
                RowTitle("Meine Liste")
                Text("Tippe bei einem Titel auf „Meine Liste“, um ihn dir hier zu merken.", color = Soft, modifier = Modifier.padding(horizontal = edge))
            }
        }
        item(key = "links") {
            Column(Modifier.padding(horizontal = edge, vertical = 24.dp).widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val shown = sets.count { !it.hidden }
                Link(Icons.Filled.Collections, "Sammlungen", if (shown == 1) "1 Sammlung" else "$shown Sammlungen") { Nav.page = "sammlungen" }
                Link(Icons.AutoMirrored.Filled.PlaylistPlay, "Wiedergabelisten", if (lists == 1) "1 Liste" else "$lists Listen") { Nav.page = "listen" }
                Link(Icons.Filled.Check, "Gesehen", "Fertig geschaute Filme und Serien") { Nav.page = "gesehen" }
                Link(Icons.Filled.Settings, "Einstellungen", "Festplatte, Poster, Backup") { Nav.page = "einstellungen" }
                Link(Icons.Filled.Folder, "Alte Ansicht", "Nach Ordnern sortiert, wie bisher") { Nav.classic = true }
            }
        }
    }
}

@Composable
private fun Link(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Medium, fontSize = 17.sp)
            Text(sub, color = Soft, fontSize = 14.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Soft)
    }
}
