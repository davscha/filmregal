package de.filmregal

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

private val wide @Composable get() = LocalConfiguration.current.screenWidthDp >= 600
private val edge @Composable get() = if (wide) 24.dp else 12.dp

/** Übersicht aller Sammlungen. */
@Composable
fun SetsScreen(d: Deps, sets: List<FilmSet>) {
    var naming by remember { mutableStateOf(false) }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    val hidden = sets.filter { it.hidden }
    LazyVerticalGrid(
        GridCells.Adaptive(if (wide) 250.dp else 160.dp),
        contentPadding = PaddingValues(start = edge, end = edge, bottom = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        line("titel:eigene") { SectionTitle("Eigene Sammlungen") }
        item(key = "neu") {
            val shape = RoundedCornerShape(10.dp)
            Column(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(PlusTile).border(1.dp, Color.White.copy(alpha = 0.18f), shape).clickable { naming = true },
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Filled.Add, null, Modifier.size(34.dp), tint = Color.White)
                Text("Neue Sammlung", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            }
        }
        cards(sets.filter { it.own && !it.hidden })
        val theme = sets.filter { it.kind == FilmSet.Kind.THEME && !it.hidden }
        if (theme.isNotEmpty()) {
            line("titel:themen") { SectionTitle("Themen") }
            cards(theme)
        }
        line("titel:reihen") { SectionTitle("Filmreihen") }
        val series = sets.filter { it.kind == FilmSet.Kind.SERIES && !it.hidden }
        if (series.isEmpty()) line("leer") {
            Text("Filmreihen erscheinen hier von selbst, sobald mindestens zwei Filme einer Reihe gefunden wurden. Beim ersten Mal dauert das ein paar Minuten.", color = PlusDim)
        }
        cards(series)
        if (hidden.isNotEmpty()) {
            line("versteckt") {
                TextButton(onClick = { showHidden = !showHidden }) {
                    Text(if (showHidden) "Ausgeblendete verbergen" else "Ausgeblendete anzeigen (${hidden.size})")
                }
            }
            if (showHidden) cards(hidden)
        }
    }
    if (naming) NameDialog("Neue Sammlung", "", { naming = false }) { name ->
        naming = false
        Nav.addTo = d.createSet(name, emptyList())
        Nav.set = Nav.addTo
    }
}

@Composable
private fun SectionTitle(text: String) =
    Text(text, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))

private fun LazyGridScope.cards(list: List<FilmSet>) = items(list, key = { it.id }) { s ->
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(PlusTile).clickable(onClickLabel = "${s.name} öffnen") { Nav.set = s.id }) {
        s.cover?.let { AsyncImage(TMDB_BACKDROP + it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.25f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.88f))))
        Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
            Text(s.name, color = Color.White, fontSize = 19.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${s.titles.size} Titel", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
        }
    }
}

fun Deps.createSet(name: String, keys: List<String>): String {
    val id = FilmSets.newId()
    meta.saveSet(id, SetEdit(name = name, add = keys, created = Db.now()))
    return id
}

/** Spielt eine Sammlung der Reihe nach: weiter beim Angefangenen, sonst beim ersten ungesehenen Titel. */
private fun Deps.playSet(ctx: Context, s: FilmSet) {
    val queue = s.titles.flatMap { it.queue }
    if (queue.isEmpty()) return
    val paths = queue.withIndex().associate { (i, v) -> v.path to i }
    val start = store.history().firstOrNull { it.second.recent && it.first in paths }?.let { paths[it.first] }
        ?: queue.indexOfFirst { !store.isWatched(it.path) }.coerceAtLeast(0)
    ctx.play(queue.map { itemFor(it) }, start)
}

/** Die Seite einer Sammlung. [s] = null, solange sie noch nicht berechnet ist. */
@Composable
fun SetPage(d: Deps, id: String, s: FilmSet?, titles: List<Title>) {
    val ctx = LocalContext.current
    BackHandler { Nav.set = null }
    var known by remember { mutableStateOf(false) }
    // Durch eine Änderung aufgelöst (z. B. nur noch ein Film übrig): zurück zur Übersicht
    LaunchedEffect(s == null) { if (s != null) known = true else if (known) Nav.set = null }
    var menu by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Title?>(null) }
    val screen = LocalConfiguration.current
    val edge = edge
    fun edit(change: (SetEdit) -> SetEdit) = d.meta.saveSet(id, change(d.meta.setEdit(id)))

    Box(Modifier.fillMaxSize().background(PlusBack).clickable(enabled = false) {}) {
        if (s != null) LazyVerticalGrid(
            GridCells.Adaptive(if (wide) 160.dp else 100.dp),
            contentPadding = PaddingValues(bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = edge),
        ) {
            line("kopf") {
                Box(Modifier.bleed(edge).height((screen.screenHeightDp * if (screen.screenWidthDp > screen.screenHeightDp) 0.5f else 0.34f).coerceIn(230f, 440f).dp).background(PlusTile)) {
                    WideBackdrop(s.cover, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to PlusBack.copy(alpha = 0.7f), 0.65f to Color.Transparent)))
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to PlusBack)))
                    Column(Modifier.align(Alignment.BottomStart).padding(horizontal = edge, vertical = 12.dp)) {
                        Text(s.name, color = Color.White, fontSize = 38.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text(s.countText, color = Color.White.copy(alpha = 0.85f), fontSize = 16.sp, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (s.titles.isNotEmpty()) Button(
                                onClick = { d.playSet(ctx, s) },
                                modifier = Modifier.height(44.dp),
                            ) {
                                Icon(Icons.Filled.PlayArrow, null)
                                Spacer(Modifier.width(6.dp))
                                Text("Nacheinander abspielen", fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
                            }
                            Box {
                                Button(
                                    onClick = { menu = true },
                                    colors = ButtonDefaults.buttonColors(containerColor = PlusTile, contentColor = Color.White),
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    modifier = Modifier.height(44.dp),
                                ) {
                                    Icon(Icons.Filled.Edit, if (wide) null else "Bearbeiten")
                                    if (wide) Text("Bearbeiten", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(start = 8.dp))
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    @Composable fun entry(text: String, onClick: () -> Unit) = DropdownMenuItem(text = { Text(text) }, onClick = { menu = false; onClick() })
                                    entry("Titel hinzufügen oder entfernen …") { Nav.addTo = id }
                                    entry("Umbenennen …") { naming = true }
                                    if (s.own) entry("Sammlung löschen …") { deleting = true }
                                    else {
                                        entry(if (s.hidden) "Wieder einblenden" else "Ausblenden") { edit { it.copy(hidden = !s.hidden) } }
                                        if (s.edited) entry("Eigene Änderungen zurücksetzen") { d.meta.saveSet(id, null) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            line("hinweis") {
                Text(
                    if (s.titles.isEmpty()) "Noch leer. Über „Bearbeiten“ fügst du Filme und Serien hinzu."
                    else if (s.own) "Lange auf ein Poster drücken, um es zu verschieben, zu entfernen oder als Titelbild zu nehmen."
                    else "Lange auf ein Poster drücken, um es zu entfernen oder als Titelbild zu nehmen.",
                    color = PlusDim, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            items(s.titles, key = { it.key }) { t ->
                Box {
                    PlusCard(d, t, Modifier.fillMaxWidth(), onLong = { picked = t })
                    DropdownMenu(expanded = picked?.key == t.key, onDismissRequest = { picked = null }) {
                        @Composable fun entry(text: String, onClick: () -> Unit) = DropdownMenuItem(text = { Text(text) }, onClick = { picked = null; onClick() })
                        if (s.own) {
                            if (t != s.titles.first()) entry("Nach vorn verschieben") { edit { FilmSets.move(s, it, t.key, -1) } }
                            if (t != s.titles.last()) entry("Nach hinten verschieben") { edit { FilmSets.move(s, it, t.key, 1) } }
                        }
                        entry("Als Titelbild nehmen") { edit { it.copy(cover = t.key) } }
                        entry("Aus der Sammlung entfernen") { edit { FilmSets.toggle(s, it, t.key) } }
                    }
                }
            }
        }
        IconButton(
            onClick = { Nav.set = null },
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
        ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück", tint = Color.White) }

        if (Nav.addTo == id && s != null) PickTitles(d, s, titles, onToggle = { t -> edit { FilmSets.toggle(s, it, t.key) } }) { Nav.addTo = null }
    }

    if (naming && s != null) NameDialog("Sammlung umbenennen", s.name, { naming = false }) { name ->
        naming = false
        edit { it.copy(name = name) }
    }
    if (deleting && s != null) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("„${s.name}“ löschen?") },
        text = { Text("Nur die Sammlung verschwindet. Die Filme bleiben auf der Festplatte.") },
        confirmButton = { TextButton(onClick = { deleting = false; d.meta.saveSet(id, null); Nav.set = null }) { Text("Löschen") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Abbrechen") } },
    )
}

/** Titel an- und abwählen; jede Änderung gilt sofort. */
@Composable
private fun PickTitles(d: Deps, s: FilmSet, titles: List<Title>, onToggle: (Title) -> Unit, onDone: () -> Unit) {
    BackHandler { onDone() }
    var query by rememberSaveable { mutableStateOf("") }
    val inside = s.titles.mapTo(HashSet()) { it.key }
    // Beim Öffnen stehen die schon enthaltenen vorn; danach bleibt die Reihenfolge ruhig
    val first = remember { inside.toSet() }
    val found = remember(titles, query) {
        val q = query.trim()
        d.meta.sorted(titles.filter { t -> q.isEmpty() || t.name.contains(q, true) || d.meta.peek(t)?.title?.contains(q, true) == true }, "name")
            .sortedBy { it.key !in first }
    }
    Column(Modifier.fillMaxSize().background(PlusBack).clickable(enabled = false) {}) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = 8.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${inside.size} Titel ausgewählt", color = PlusDim, fontSize = 14.sp)
            }
            Button(onClick = onDone) { Text("Fertig") }
        }
        TextField(
            value = query, onValueChange = { query = it },
            placeholder = { Text("Titel suchen …") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Leeren") } },
            singleLine = true,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = PlusTile, unfocusedContainerColor = PlusTile,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        )
        LazyVerticalGrid(
            GridCells.Adaptive(if (wide) 142.dp else 100.dp),
            contentPadding = PaddingValues(start = edge, end = edge, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(found, key = { it.key }) { t ->
                val on = t.key in inside
                val shape = RoundedCornerShape(8.dp)
                Box(if (on) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier) {
                    PlusCard(d, t, Modifier.fillMaxWidth(), flag = false, onClick = { onToggle(t) })
                    if (on) Icon(
                        Icons.Filled.Check, "Ausgewählt", tint = PlusBack,
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(30.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun NameDialog(title: String, start: String, onClose: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onSave(name.trim()) }, enabled = name.isNotBlank()) { Text("Speichern") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Abbrechen") } },
    )
}

/** Einen Titel in eigene Sammlungen legen oder daraus entfernen. */
@Composable
fun AddToSetDialog(d: Deps, t: Title, sets: List<FilmSet>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Zu einer Sammlung") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                sets.filter { it.own }.forEach { s ->
                    val on = s.titles.any { it.key == t.key }
                    fun toggle() = d.meta.saveSet(s.id, FilmSets.toggle(s, d.meta.setEdit(s.id), t.key))
                    Row(Modifier.fillMaxWidth().clickable { toggle() }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { toggle() })
                        Text(s.name)
                    }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Neue Sammlung") }, singleLine = true, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isNotBlank()) {
                    d.createSet(name.trim(), listOf(t.key))
                    Toast.makeText(ctx, "Sammlung „${name.trim()}“ angelegt", Toast.LENGTH_SHORT).show()
                }
                onClose()
            }) { Text(if (name.isBlank()) "Fertig" else "Anlegen") }
        },
        dismissButton = { if (name.isNotBlank()) TextButton(onClick = onClose) { Text("Abbrechen") } },
    )
}

/** Knöpfe "Meine Liste" und "Sammlung" auf der Seite eines Titels. */
@Composable
fun TitleActions(d: Deps, t: Title, name: String, modifier: Modifier = Modifier) {
    val tick = UiRefresh.tick.intValue
    val mine = remember(t.key, tick) { t.key in d.store.myKeys() }
    var collecting by remember { mutableStateOf(false) }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { d.store.toggleMine(t, name); UiRefresh.tick.intValue++ }) {
            Icon(if (mine) Icons.Filled.Check else Icons.Filled.Add, if (mine) "Gemerkt" else null)
            Spacer(Modifier.width(8.dp))
            Text("Meine Liste")
        }
        OutlinedButton(onClick = { collecting = true }) {
            Icon(Icons.Filled.Collections, null)
            Spacer(Modifier.width(8.dp))
            Text("Sammlung")
        }
    }
    if (collecting) AddToSetDialog(d, t, Nav.sets) { collecting = false }
}

/** Die gemerkten Filme und Serien. */
@Composable
fun MineScreen(d: Deps, titles: List<Title>) {
    val ctx = LocalContext.current
    val mine = rememberMine(d, titles)
    Column(Modifier.fillMaxSize()) {
        Header("Meine Liste")
        if (mine.isEmpty()) CenterMessage("Noch nichts gemerkt.\nTippe bei einem Film oder einer Serie auf „Meine Liste“.")
        else PosterGrid {
            items(mine, key = { it.key }) { t ->
                val remove = {
                    d.store.toggleMine(t, t.name)
                    UiRefresh.tick.intValue++
                    Toast.makeText(ctx, "Aus „Meine Liste“ entfernt", Toast.LENGTH_SHORT).show()
                }
                t.movie?.let { MovieTile(d, it, onClick = { Nav.open(t) }, onLong = remove) }
                t.show?.let { ShowTile(d, it, onClick = { Nav.open(t) }, onLong = remove) }
            }
        }
    }
}

/** Eine Serie, geöffnet aus einer Sammlung, "Meine Liste" oder "Weiterschauen". */
@Composable
fun ShowPage(d: Deps, t: Title) {
    val show = t.show ?: return
    val meta = rememberMeta(d, t)
    var season by rememberSaveable { mutableStateOf<Int?>(null) }
    var add by remember { mutableStateOf<Pair<String, List<Video>>?>(null) }
    BackHandler { Nav.show = null }
    Column(Modifier.fillMaxSize().background(PlusBack).clickable(enabled = false) {}) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { Nav.show = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") }
            Text(
                meta.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp),
            )
        }
        ShowEpisodes(d, show, season, onSeason = { season = it }, onAdd = { label, videos -> add = label to videos })
    }
    add?.let { (label, videos) -> AddToPlaylistDialog(d, label, videos) { add = null } }
}

private fun LazyGridScope.line(key: String, content: @Composable () -> Unit) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

/** Zieht das Kopfbild über den Rand des Rasters hinaus bis an den Bildschirmrand. */
private fun Modifier.bleed(edge: androidx.compose.ui.unit.Dp) = layout { measurable, c ->
    val extra = edge.roundToPx() * 2
    val p = measurable.measure(c.copy(minWidth = c.maxWidth + extra, maxWidth = c.maxWidth + extra))
    layout(c.maxWidth, p.height) { p.place(-extra / 2, 0) }
}
