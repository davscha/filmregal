package de.filmregal

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

private val Soft = Color(0xFFB3B3B3)
private val Panel = Color(0xFF1C1C1C)
private val Wine = Color(0xFF4D0D18)

private val wide @Composable get() = LocalConfiguration.current.screenWidthDp >= 600
private val edge @Composable get() = if (wide) 16.dp else 12.dp

/** Breites Banner auf der Startseite: links Name und Knopf, rechts die Poster. */
@Composable
fun SetBanner(d: Deps, s: FilmSet) {
    val phone = !wide
    @Composable
    fun Head(modifier: Modifier) = Column(modifier) {
        Text(s.name, color = Color.White, fontSize = if (phone) 26.sp else 32.sp, lineHeight = if (phone) 30.sp else 36.sp, fontWeight = FontWeight.Black, maxLines = 4, overflow = TextOverflow.Ellipsis)
        Text(s.countText, color = Color.White.copy(alpha = 0.85f), fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))
        Button(
            onClick = { Nav.set = s.id },
            shape = RoundedCornerShape(5.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.2f), contentColor = Color.White),
            modifier = Modifier.height(44.dp),
        ) { Text("Alle ansehen", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    }

    @Composable
    fun Posters(modifier: Modifier, start: androidx.compose.ui.unit.Dp) = LazyRow(
        modifier, contentPadding = PaddingValues(start = start, end = edge), horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) { items(s.titles, key = { it.key }) { t -> Poster(d, t, Modifier.width(posterWidth)) } }

    Box(Modifier.padding(top = 30.dp, bottom = 6.dp).fillMaxWidth().background(Wine)) {
        s.cover?.let { AsyncImage(TMDB_BACKDROP + it, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to Wine.copy(alpha = 0.97f), 0.3f to Wine.copy(alpha = 0.88f), 1f to Wine.copy(alpha = 0.45f))))
        if (phone) Column(Modifier.padding(vertical = 22.dp)) {
            Head(Modifier.padding(horizontal = edge))
            Posters(Modifier.padding(top = 18.dp).fillMaxWidth(), edge)
        } else Row(Modifier.padding(vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Head(Modifier.width((LocalConfiguration.current.screenWidthDp * 0.32f).dp).padding(start = edge, end = 18.dp))
            Posters(Modifier.weight(1f), 0.dp)
        }
    }
}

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
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(Panel).border(1.dp, Color.White.copy(alpha = 0.18f), shape).clickable { naming = true },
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
            Text("Filmreihen erscheinen hier von selbst, sobald mindestens zwei Filme einer Reihe gefunden wurden. Beim ersten Mal dauert das ein paar Minuten.", color = Soft)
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
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Wine).clickable(onClickLabel = "${s.name} öffnen") { Nav.set = s.id }) {
        s.cover?.let { AsyncImage(TMDB_BACKDROP + it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.25f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.88f))))
        Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
            Text(s.name, color = Color.White, fontSize = 19.sp, lineHeight = 22.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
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

    Box(Modifier.fillMaxSize().background(Night).clickable(enabled = false) {}) {
        if (s != null) LazyVerticalGrid(
            GridCells.Adaptive(gridPoster),
            contentPadding = PaddingValues(bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = edge),
        ) {
            line("kopf") {
                Box(Modifier.bleed(edge).height((screen.screenHeightDp * 0.36f).coerceIn(230f, 380f).dp).background(Wine)) {
                    s.cover?.let {
                        AsyncImage(TMDB_BACKDROP + it, null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
                    }
                    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Night.copy(alpha = 0.7f), 0.65f to Color.Transparent)))
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Night)))
                    Column(Modifier.align(Alignment.BottomStart).padding(horizontal = edge, vertical = 12.dp)) {
                        Text(s.name, color = Color.White, fontSize = 38.sp, lineHeight = 42.sp, fontWeight = FontWeight.Black, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text(s.countText, color = Color.White.copy(alpha = 0.85f), fontSize = 16.sp, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (s.titles.isNotEmpty()) Button(
                                onClick = { d.playSet(ctx, s) },
                                shape = RoundedCornerShape(5.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                                modifier = Modifier.height(44.dp),
                            ) {
                                Icon(Icons.Filled.PlayArrow, null)
                                Spacer(Modifier.width(6.dp))
                                Text("Nacheinander abspielen", fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
                            }
                            Box {
                                Button(
                                    onClick = { menu = true },
                                    shape = RoundedCornerShape(5.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xB3505050), contentColor = Color.White),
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
                    color = Soft, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            items(s.titles, key = { it.key }) { t ->
                Box {
                    Poster(d, t, Modifier.fillMaxWidth(), onLong = { picked = t })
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
    Column(Modifier.fillMaxSize().background(Night).clickable(enabled = false) {}) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = 8.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${inside.size} Titel ausgewählt", color = Soft, fontSize = 14.sp)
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
                focusedContainerColor = Color(0xFF3A3A3A), unfocusedContainerColor = Color(0xFF2B2B2B),
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        )
        LazyVerticalGrid(
            GridCells.Adaptive(if (wide) 142.dp else 100.dp),
            contentPadding = PaddingValues(start = edge, end = edge, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(found, key = { it.key }) { t ->
                val on = t.key in inside
                val shape = RoundedCornerShape(6.dp)
                Box(if (on) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier) {
                    Poster(d, t, Modifier.fillMaxWidth(), flag = false, onClick = { onToggle(t) })
                    if (on) Icon(
                        Icons.Filled.Check, "Ausgewählt", tint = Color.White,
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
