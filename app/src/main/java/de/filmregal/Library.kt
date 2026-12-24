package de.filmregal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

sealed interface Video {
    val path: String
    /** Wann die Datei aufs NAS kam (ms), 0 = unbekannt. */
    val added: Long
}

data class Movie(
    override val path: String,
    val title: String,
    val year: String?,
    override val added: Long = 0,
) : Video

data class Episode(
    override val path: String,
    val show: String,
    val showYear: String?,
    val season: Int,
    val number: Int,
    override val added: Long = 0,
) : Video {
    val code get() = "S%02dE%02d".format(season, number)
}

data class Show(val name: String, val year: String?, val episodes: List<Episode>) {
    val added: Long get() = episodes.maxOfOrNull { it.added } ?: 0
    val seasons: Map<Int, List<Episode>> get() = episodes.groupBy { it.season }.toSortedMap()
}

data class LibraryData(val videos: List<Video>, val scannedAt: Long) {
    val movies: List<Movie> by lazy {
        videos.filterIsInstance<Movie>().sortedWith { a, b -> naturalCompare(a.title, b.title) }
    }
    val shows: List<Show> by lazy {
        videos.filterIsInstance<Episode>()
            .groupBy { it.show.lowercase() }
            .map { (_, eps) ->
                val sorted = eps.sortedWith(compareBy<Episode>({ it.season }, { it.number }))
                Show(sorted.first().show, sorted.firstNotNullOfOrNull { it.showYear }, sorted)
            }
            .sortedWith { a, b -> naturalCompare(a.name, b.name) }
    }
}

/** Entscheidet anhand des Dateinamens: Folge (S01E01, 1x02 …) oder Film. */
fun classify(path: String, added: Long = 0): Video {
    val file = path.substringAfterLast('/')
    val base = file.substringBeforeLast('.')
    val m = Titles.episode.find(base)
    if (m != null) {
        val season = m.groupValues[1].ifEmpty { m.groupValues[3] }.toInt()
        val number = m.groupValues[2].ifEmpty { m.groupValues[4] }.toInt()
        val prefix = base.substring(0, m.range.first)
        var (show, year) = Titles.clean(prefix, isDir = true)
        if (prefix.trim(' ', '.', '-', '_').isEmpty()) {
            // Dateiname ist nur "S01E01.mkv" → Serienname aus dem Ordner (Staffel-Ordner überspringen)
            val folder = path.split('/').dropLast(1).reversed()
                .firstOrNull { !Titles.seasonDir.matches(it.trim()) } ?: "Unbekannt"
            val c = Titles.clean(folder, isDir = true)
            show = c.first
            year = c.second
        }
        return Episode(path, show, year, season, number, added)
    }
    val (title, year) = Titles.clean(file, isDir = false)
    return Movie(path, title, year, added)
}

/** Durchsucht eine Bibliothek inklusive aller Unterordner und speichert das Ergebnis. */
class LibraryStore(private val db: Db) {
    private val memory = HashMap<String, LibraryData>()

    fun load(root: String): LibraryData? = synchronized(memory) {
        memory[root] ?: db.readLibrary(root)?.also { memory[root] = it }
    }

    fun reload() = synchronized(memory) { memory.clear() }

    /** Speichert nur echte Änderungen, damit das Backup nicht bei jeder Prüfung neu geschrieben wird. */
    private fun save(root: String, data: LibraryData): LibraryData = synchronized(memory) {
        checked[root] = System.currentTimeMillis()
        val old = load(root)
        if (old != null && old.videos.toSet() == data.videos.toSet()) return old
        db.putLibrary(root, data.videos.map { it.path to it.added }, data.scannedAt)
        memory[root] = data
        return data
    }

    /** Wann die Ordner zuletzt mit der Festplatte verglichen wurden (nur seit dem Start der App). */
    private val checked = HashMap<String, Long>()
    private val scanLock = Mutex()

    private fun fresh(root: String, maxAge: Long) =
        System.currentTimeMillis() - (synchronized(memory) { checked[root] } ?: 0L) < maxAge

    /**
     * Vergleicht alle Bibliotheken mit der Festplatte: Gelöschte Filme verschwinden, neue kommen dazu.
     * Liefert true, wenn sich etwas geändert hat.
     */
    suspend fun check(cfg: NasConfig, maxAge: Long, say: (String) -> Unit = {}): Boolean {
        val roots = Nas.list(cfg, cfg.root).filter { it.isDir }.map { it.path }
        // Gar kein Ordner da: Die Festplatte ist vermutlich nicht angemeldet – dann nichts ausblenden
        if (roots.isEmpty()) return false
        var changed = false
        for (root in roots) {
            say("Prüfe ${root.substringAfterLast('/')} …")
            val before = load(root)
            if (scan(cfg, root, maxAge) { _, _ -> } !== before) changed = true
        }
        for (gone in db.libraryRoots() - roots.toSet()) {
            if (load(gone)?.videos.isNullOrEmpty()) continue
            save(gone, LibraryData(emptyList(), System.currentTimeMillis()))
            changed = true
        }
        return changed
    }

    /** Sucht nach Videos, die es auf der Festplatte nicht mehr gibt. Noch nie durchsuchte Ordner gelten als vorhanden. */
    fun missing(paths: List<String>): Set<String> {
        val roots = db.libraryRoots()
        val known = roots.flatMapTo(HashSet()) { r -> load(r)?.videos.orEmpty().map { it.path } }
        return paths.filterTo(HashSet()) { p -> p !in known && roots.any { p.startsWith("$it/") } }
    }

    /** Alle durchsuchten Bibliotheken zusammen (für die Suche). */
    fun all(): LibraryData =
        LibraryData(db.libraryRoots().flatMap { load(it)?.videos.orEmpty() }.distinctBy { it.path }, 0)

    /** Alle Folgen derselben Serie aus allen gespeicherten Bibliotheken (für "Nächste Folge"). */
    fun episodesOf(e: Episode): List<Episode> {
        val lib = db.libraryRoots().firstNotNullOfOrNull { root ->
            load(root)?.takeIf { l -> l.videos.any { it.path == e.path } }
        } ?: return listOf(e)
        return lib.shows.firstOrNull { it.name.equals(e.show, ignoreCase = true) }?.episodes ?: listOf(e)
    }

    /** Nur den Zwischenspeicher leeren – die Datenbank räumt [Db.resetMeta] auf. */
    fun clear() {
        reload()
        synchronized(memory) { checked.clear() }
    }

    /** Scannt bis zu 4 Ordner gleichzeitig. Wurde vor weniger als [maxAge] ms geprüft, gilt der gespeicherte Stand. */
    suspend fun scan(cfg: NasConfig, root: String, maxAge: Long = 0, progress: (Int, Int) -> Unit): LibraryData = scanLock.withLock {
        load(root)?.takeIf { fresh(root, maxAge) }?.let { return@withLock it }
        val videos = mutableListOf<Video>()
        val unreadable = mutableListOf<String>()
        var pending = listOf(root)
        var folders = 0
        while (pending.isNotEmpty()) {
            val next = mutableListOf<String>()
            for (batch in pending.chunked(4)) {
                val lists = coroutineScope {
                    batch.map { dirPath ->
                        async {
                            try {
                                Nas.list(cfg, dirPath)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                if (dirPath == root) throw e else null
                            }
                        }
                    }.awaitAll()
                }
                batch.zip(lists).forEach { (dirPath, list) ->
                    if (list == null) unreadable += dirPath
                    list?.forEach { e -> if (e.isDir) next += e.path else videos += classify(e.path, e.added) }
                }
                folders += batch.size
                progress(folders, videos.size)
            }
            pending = next
        }
        // Ein Ordner ließ sich gerade nicht lesen: Seine Filme behalten statt sie auszublenden
        if (unreadable.isNotEmpty()) {
            videos += load(root)?.videos.orEmpty().filter { v -> unreadable.any { v.path.startsWith("$it/") } }
        }
        withContext(Dispatchers.IO) { save(root, LibraryData(videos, System.currentTimeMillis())) }
    }
}

/** Wird erhöht, wenn Filme verschwunden oder dazugekommen sind → Listen laden neu. */
object LibraryVersion { val tick = androidx.compose.runtime.mutableIntStateOf(0) }
