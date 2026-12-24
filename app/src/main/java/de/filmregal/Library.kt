package de.filmregal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

    private fun save(root: String, data: LibraryData) = synchronized(memory) {
        db.putLibrary(root, data.videos.map { it.path to it.added }, data.scannedAt)
        memory[root] = data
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
    fun clear() = reload()

    /** Scannt bis zu 4 Ordner gleichzeitig. [progress] bekommt (Ordner, Videos). */
    suspend fun scan(cfg: NasConfig, root: String, progress: (Int, Int) -> Unit): LibraryData {
        val videos = mutableListOf<Video>()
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
                                if (dirPath == root) throw e else emptyList()
                            }
                        }
                    }.awaitAll()
                }
                lists.flatten().forEach { e -> if (e.isDir) next += e.path else videos += classify(e.path, e.added) }
                folders += batch.size
                progress(folders, videos.size)
            }
            pending = next
        }
        val data = LibraryData(videos, System.currentTimeMillis())
        withContext(Dispatchers.IO) { save(root, data) }
        return data
    }
}
