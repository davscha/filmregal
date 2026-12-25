package de.filmregal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val Soft = Color(0xFFB3B3B3)
private val Panel = Color(0xFF1C1C1C)

/** "1 Std. 52 Min." */
fun fmtDuration(ms: Long): String {
    val min = (ms / 60_000).coerceAtLeast(1)
    return if (min >= 60) "${min / 60} Std. ${min % 60} Min." else "$min Min."
}

/** Die Seite eines Films oder einer Serie. */
@Composable
fun TitlePage(d: Deps, t: Title, titles: List<Title>, loaded: Int, sets: List<FilmSet>) {
    val ctx = LocalContext.current
    val meta = rememberMeta(d, t)
    val tick = UiRefresh.tick.intValue
    val start = remember(t, tick) { Rows.startVideo(t, d.store.history()) }
    val watched = remember(t, tick) { t.queue.all { d.store.isWatched(it.path) } }
    val mine = remember(t.key, tick) { t.key in d.store.myKeys() }
    val seasons = remember(t) { t.show?.seasons.orEmpty() }
    var season by rememberSaveable { mutableIntStateOf((start as? Episode)?.season ?: 1) }
    if (t.isShow && season !in seasons) season = seasons.keys.first()
    val credits by produceState<Credits?>(null, meta.id) { value = d.meta.credits(t.kind, meta.id) }
    val seasonMeta by produceState<SeasonMeta?>(d.meta.peekSeason(meta.id, season), meta.id, season) {
        value = if (t.isShow) d.meta.season(meta.id, season) else null
    }
    val similar by produceState<List<Title>?>(null, titles, meta.id, meta.genres, loaded) {
        value = withContext(Dispatchers.Default) { Rows.similar(t, titles, d.meta::peek) }
    }
    // Die Filmreihe zuerst, sonst eine eigene Sammlung mit diesem Titel
    val set = remember(sets, t.key) {
        sets.filter { s -> !s.hidden && s.titles.size > 1 && s.titles.any { it.key == t.key } }
            .let { all -> all.firstOrNull { it.kind == FilmSet.Kind.SERIES } ?: all.firstOrNull { it.own } }
    }
    val tabs = listOfNotNull("Folgen".takeIf { t.isShow }, "Sammlung".takeIf { set != null }, "Ähnliche Titel", "Besetzung")
    var chosen by rememberSaveable { mutableStateOf("") }
    val tab = chosen.takeIf { it in tabs } ?: tabs.first()
    var collecting by remember { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<String?>(null) }
    var actions by remember { mutableStateOf<Episode?>(null) }
    var add by remember { mutableStateOf<Pair<String, List<Video>>?>(null) }

    fun mark(videos: List<Video>, value: Boolean) {
        videos.forEach { d.store.setWatched(it.path, value) }
        UiRefresh.tick.intValue++
    }

    Box(Modifier.fillMaxSize().background(Night).clickable(enabled = false) {}, contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 860.dp).fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
            item(key = "bild") {
                val screen = LocalConfiguration.current
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(minOf(minOf(screen.screenWidthDp, 860) * 9f / 16f, screen.screenHeightDp * 0.55f).dp)
                        .background(Panel)
                        .clickable(onClickLabel = "Abspielen") { d.playFrom(ctx, t, start) },
                ) {
                    meta.backdrop?.let {
                        AsyncImage(TMDB_BACKDROP + it, null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
                    }
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to Night)))
                    Box(
                        Modifier.align(Alignment.Center).size(68.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).border(2.dp, Color.White, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.PlayArrow, null, Modifier.size(38.dp), tint = Color.White) }
                }
            }
            item(key = "kopf") {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text(meta.title, fontSize = 30.sp, lineHeight = 35.sp, fontWeight = FontWeight.Black, color = Color.White)
                    val size = t.show?.let { s ->
                        val n = seasons.size
                        "$n ${if (n == 1) "Staffel" else "Staffeln"}, ${s.episodes.size} ${if (s.episodes.size == 1) "Folge" else "Folgen"}"
                    }
                    Text(
                        listOfNotNull(meta.year, size, ratingText(meta.rating), Genres.of(meta.genres).take(3).joinToString(", ").ifEmpty { null }).joinToString("   "),
                        color = Soft, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp),
                    )
                    PlayButton(d, t, Modifier.fillMaxWidth())
                    val position = d.store.position(start.path)
                    val progress = d.store.progress(start.path)
                    if (position > 30_000 && progress > 0f) {
                        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            ProgressLine(progress, Modifier.weight(1f).clip(CircleShape))
                            Text("noch " + fmtDuration((position / progress).toLong() - position), color = Soft, modifier = Modifier.padding(start = 14.dp))
                        }
                    }
                    val name = (start as? Episode)?.takeIf { it.season == season }?.let { e -> seasonMeta?.episodes?.get(e.number)?.name?.ifBlank { null } }
                    if (name != null) Text("${(start as Episode).code}: „$name“", color = Color.White, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 12.dp))
                    meta.overview?.let {
                        Text(
                            it, color = Color.White, fontSize = 16.sp, lineHeight = 23.sp,
                            maxLines = if (more) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 12.dp).clickable { more = !more },
                        )
                    }
                    if (meta.id == 0) OutlinedButton(onClick = { editor = "search" }, modifier = Modifier.padding(top = 12.dp)) {
                        Icon(Icons.Filled.Search, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Info suchen")
                    }
                    credits?.let { c ->
                        if (c.cast.isNotEmpty()) Text(
                            "Mit: " + c.cast.take(3).joinToString(", ") { it.name } + " … mehr",
                            color = Soft, modifier = Modifier.padding(top = 10.dp).clickable { chosen = "Besetzung" },
                        )
                        if (c.directors.isNotEmpty()) Text("Regie: " + c.directors.joinToString(", "), color = Soft, modifier = Modifier.padding(top = 2.dp))
                    }
                    Row(Modifier.padding(top = 14.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Action(if (mine) Icons.Filled.Check else Icons.Filled.Add, "Meine Liste", mine) {
                            d.store.toggleMine(t, meta.title)
                            UiRefresh.tick.intValue++
                        }
                        Action(if (watched) Icons.Filled.CheckCircle else Icons.Filled.Visibility, "Gesehen", watched) { mark(t.queue, !watched) }
                        if (d.store.position(start.path) > 30_000) Action(Icons.Filled.Replay, "Von Anfang") { d.playFrom(ctx, t, start, fromStart = true) }
                        Action(Icons.AutoMirrored.Filled.PlaylistAdd, "Zur Liste") { add = (if (t.isShow) "Ganze Serie „${t.name}“" else "Film") to t.queue }
                        Action(Icons.Filled.Collections, "Sammlung") { collecting = true }
                        Box {
                            Action(Icons.Filled.Edit, "Ändern") { menu = true }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                @Composable fun entry(text: String, onClick: () -> Unit) = DropdownMenuItem(text = { Text(text) }, onClick = { menu = false; onClick() })
                                entry("Info suchen / ${if (t.isShow) "Serie" else "Film"} zuordnen …") { editor = "search" }
                                if (meta.id != 0) {
                                    entry("Anderes Poster auswählen …") { editor = "poster" }
                                    entry("Anderes Hintergrundbild …") { editor = "backdrop" }
                                    entry("Info entfernen") { d.meta.removeInfo(t.video) }
                                }
                                if (d.meta.hasOverride(t.video)) entry("Automatische Erkennung wiederherstellen") { d.meta.resetOverride(t.video) }
                            }
                        }
                    }
                }
            }
            item(key = "reiter") {
                Column(Modifier.padding(top = 18.dp)) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.18f))
                    Row(Modifier.padding(horizontal = 6.dp)) {
                        tabs.forEach { name ->
                            val on = name == tab
                            Column(Modifier.width(IntrinsicSize.Max).clickable { chosen = name }) {
                                Box(Modifier.padding(horizontal = 10.dp).fillMaxWidth().height(4.dp).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent))
                                Text(name, color = if (on) Color.White else Soft, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp))
                            }
                        }
                    }
                }
            }
            when (tab) {
                "Folgen" -> {
                    val eps = seasons[season].orEmpty()
                    item(key = "staffel") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFF333333)).clickable(enabled = seasons.size > 1) { picking = true }
                                    .padding(start = 16.dp, end = if (seasons.size > 1) 10.dp else 16.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Staffel $season", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                if (seasons.size > 1) Icon(Icons.Filled.ArrowDropDown, "Staffel wählen", tint = Color.White)
                            }
                            Spacer(Modifier.weight(1f))
                            val all = eps.all { d.store.isWatched(it.path) }
                            TextButton(onClick = { mark(eps, !all) }) { Text(if (all) "Staffel ungesehen" else "Staffel gesehen") }
                            IconButton(onClick = { add = "Staffel $season" to eps }) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Staffel zur Wiedergabeliste", tint = Color.White) }
                        }
                    }
                    items(eps, key = { it.path }) { e ->
                        val (progress, seen) = progressOf(d, e.path)
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                            EpisodeRow(e, seasonMeta?.episodes?.get(e.number), progress, seen, onClick = { d.playFrom(ctx, t, e) }, onLong = { actions = e })
                        }
                    }
                }
                "Sammlung", "Ähnliche Titel" -> {
                    val list = if (tab == "Sammlung") set?.titles else similar
                    if (tab == "Sammlung" && set != null) item(key = "sammlung") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(set.name, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            TextButton(onClick = { Nav.titles.clear(); Nav.set = set.id }) { Text("Sammlung öffnen") }
                        }
                    }
                    if (list?.isEmpty() == true) item(key = "keine") { Text("In deiner Sammlung ist nichts Ähnliches.", color = Soft, modifier = Modifier.padding(16.dp)) }
                    val columns = if (ctx.resources.configuration.screenWidthDp >= 600) 4 else 3
                    items(list.orEmpty().chunked(columns), key = { it.first().key }) { line ->
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            line.forEach { Poster(d, it, Modifier.weight(1f)) }
                            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                else -> item(key = "besetzung") {
                    Column {
                        LazyRow(contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(credits?.cast.orEmpty()) { p ->
                                PersonCard(p.name, p.character, p.profile) { openPerson(Person(p.id, p.name, p.profile, null)) }
                            }
                        }
                        if (credits?.cast.isNullOrEmpty()) Text("Keine Angaben zur Besetzung.", color = Soft, modifier = Modifier.padding(horizontal = 16.dp))
                        Text("Datei: ${t.video.path}", color = Soft.copy(alpha = 0.7f), fontSize = 12.sp, modifier = Modifier.padding(16.dp))
                    }
                }
            }
        }

        IconButton(
            onClick = { Nav.titles.removeAt(Nav.titles.lastIndex) },
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
        ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück", tint = Color.White) }

        when (editor) {
            "search" -> MetaSearchScreen(d, t.video) { editor = null }
            "poster", "backdrop" -> ImagePickerScreen(d, t.video, editor!!) { editor = null }
        }
    }

    if (picking) SeasonPicker(seasons.keys.sorted(), season, onPick = { season = it; picking = false }) { picking = false }
    actions?.let { e -> EpisodeActions(d, e, t.queue, onAdd = { label, v -> add = label to v }) { actions = null } }
    if (collecting) AddToSetDialog(d, t, sets) { collecting = false }
    add?.let { (label, videos) -> AddToPlaylistDialog(d, label, videos) { add = null; UiRefresh.tick.intValue++ } }
}

@Composable
private fun Action(icon: ImageVector, label: String, on: Boolean = false, onClick: () -> Unit) {
    Column(
        Modifier.widthIn(min = 72.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(26.dp), tint = if (on) MaterialTheme.colorScheme.primary else Color.White)
        Text(label, color = Soft, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(top = 5.dp))
    }
}

// ---------------------------------------------------------------- Suche

@Composable
fun FindScreen(d: Deps, titles: List<Title>, loaded: Int) {
    val ctx = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    val person = AppNav.person
    val version = MetaVersion.tick.intValue
    BackHandler(enabled = person != null || query.isNotEmpty()) {
        if (person != null) AppNav.person = null else query = ""
    }

    val people by produceState<List<Person>>(emptyList(), query, person) {
        val q = query.trim()
        value = emptyList()
        if (person != null || q.length < 3) return@produceState
        delay(400)
        value = attempt { d.meta.searchPeople(q) }.getOrDefault(emptyList())
    }
    val credits by produceState<Set<String>?>(null, person?.id) {
        value = null
        value = person?.let { d.meta.personCredits(it.id) }
    }
    val q = query.trim()
    val found = remember(q, person?.id, credits, titles, version, loaded) {
        when {
            person != null -> titles.filter { t -> d.meta.peek(t)?.id?.let { it != 0 && "${t.kind}:$it" in credits.orEmpty() } == true }
            q.length >= 2 -> titles.filter { t -> t.name.contains(q, true) || d.meta.peek(t)?.title?.contains(q, true) == true }
                .sortedBy { t -> if ((d.meta.peek(t)?.title ?: t.name).startsWith(q, true)) 0 else 1 }
            else -> emptyList()
        }
    }
    val ideas = remember(titles, loaded) {
        titles.filter { d.meta.peek(it)?.backdrop != null }.shuffled(kotlin.random.Random(java.time.LocalDate.now().toEpochDay())).take(20)
    }

    Column(Modifier.fillMaxSize()) {
        TextField(
            value = query,
            onValueChange = { query = it; AppNav.person = null },
            placeholder = { Text("Filme, Serien, Schauspieler suchen …") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Leeren") } },
            singleLine = true,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color(0xFF3A3A3A), unfocusedContainerColor = Color(0xFF2B2B2B),
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        if (person == null && q.length < 2) {
            LazyColumn(contentPadding = PaddingValues(bottom = 130.dp)) {
                item { Text("Vorschläge für dich", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(start = 12.dp, top = 18.dp, bottom = 8.dp)) }
                items(ideas, key = { it.key }) { t ->
                    val meta = rememberMeta(d, t)
                    Row(Modifier.fillMaxWidth().clickable { Nav.open(t) }.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            meta.backdrop?.let { TMDB_BACKDROP + it }, null, contentScale = ContentScale.Crop,
                            modifier = Modifier.width(170.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp)).background(Panel),
                        )
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                            Text(meta.title, color = Color.White, fontWeight = FontWeight.Medium, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(if (t.isShow) "Serie" else "Film", meta.year).joinToString("  ·  "), color = Soft, fontSize = 13.sp)
                        }
                        IconButton(onClick = { d.playFrom(ctx, t, Rows.startVideo(t, d.store.history())) }) {
                            Icon(Icons.Filled.PlayCircleOutline, "${meta.title} abspielen", Modifier.size(32.dp), tint = Color.White)
                        }
                    }
                }
            }
            return@Column
        }
        LazyVerticalGrid(
            GridCells.Adaptive(gridPoster),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 130.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (person != null) item(span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Mit ${person.name}", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
                    IconButton(onClick = { AppNav.person = null }) { Icon(Icons.Filled.Close, "Schließen", tint = Color.White) }
                }
            }
            items(found, key = { it.key }) { t -> Poster(d, t, Modifier.fillMaxWidth()) }
            if (people.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Text("Schauspieler", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(vertical = 10.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(people, key = { it.id }) { p -> PersonCard(p.name, p.knownFor, p.profile) { openPerson(p) } }
                    }
                }
            }
            if (found.isEmpty() && people.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    when {
                        person != null && credits == null -> "Suche Titel mit ${person.name} …"
                        person != null -> "Keine Filme oder Serien mit ${person.name} in deiner Sammlung."
                        else -> "Nichts gefunden."
                    },
                    color = Soft, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 60.dp),
                )
            }
        }
    }
}
