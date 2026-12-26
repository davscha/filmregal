package de.filmregal

import kotlin.random.Random

/** Ein Film oder eine ganze Serie – egal, in welchem Ordner auf der Festplatte. */
data class Title(val movie: Movie?, val show: Show?) {
    val isShow get() = show != null
    val kind get() = if (isShow) "tv" else "movie"

    /** Steht stellvertretend für den Titel, z. B. beim Zuordnen der Infos. */
    val video: Video get() = movie ?: show!!.episodes.first()

    /** Alles, was nacheinander abgespielt werden kann. */
    val queue: List<Video> get() = movie?.let { listOf(it) } ?: show!!.episodes
    val key: String get() = keyOf(video)
    val name: String get() = movie?.title ?: show!!.name
    val year: String? get() = movie?.year ?: show?.year
    val added: Long get() = movie?.added ?: show!!.added

    companion object {
        fun keyOf(v: Video) = when (v) {
            is Movie -> "m|${v.path}"
            is Episode -> "t|${v.show.lowercase()}"
        }
    }
}

fun MetaRepo.peek(t: Title): Meta? = t.movie?.let { peekMovie(it) } ?: t.show?.let { peekShow(it.name, it.year) }

suspend fun MetaRepo.load(t: Title): Meta = t.movie?.let { movie(it) } ?: t.show!!.let { show(it.name, it.year) }

/** Sortiert wie im Menü "Sortieren" ([SORTS]). */
fun MetaRepo.sorted(list: List<Title>, sort: String): List<Title> {
    fun year(t: Title) = (peek(t)?.year ?: t.year)?.toIntOrNull() ?: 0
    return when (sort) {
        "added" -> list.sortedByDescending { it.added }
        "year_desc" -> list.sortedByDescending { year(it) }
        "year_asc" -> list.sortedBy { year(it) }
        "rating" -> list.sortedByDescending { peek(it)?.rating ?: 0.0 }
        else -> list.sortedWith { a, b -> naturalCompare(peek(a)?.title ?: a.name, peek(b)?.title ?: b.name) }
    }
}

fun LibraryData.titles(): List<Title> = movies.map { Title(it, null) } + shows.map { Title(null, it) }

/** Kategorien fassen die unterschiedlichen TMDB-Genres von Filmen und Serien zusammen. */
class Category(val label: String, vararg val ids: Int) {
    fun matches(m: Meta?) = m != null && m.genres.any { it in ids }

    companion object {
        val all = listOf(
            Category("Abenteuer", 12, 10759),
            Category("Action", 28, 10759),
            Category("Animation", 16),
            Category("Dokumentationen", 99),
            Category("Dramen", 18),
            Category("Familie", 10751, 10762),
            Category("Fantasy", 14, 10765),
            Category("Historisches", 36),
            Category("Horror", 27),
            Category("Komödien", 35),
            Category("Krieg", 10752, 10768),
            Category("Krimis", 80),
            Category("Musik", 10402),
            Category("Mystery", 9648),
            Category("Reality", 10764),
            Category("Romantisches", 10749),
            Category("Science-Fiction", 878, 10765),
            Category("Thriller", 53),
            Category("Western", 37),
        )
    }
}

/** Etwas zum Weiterschauen: der Titel und das Video, mit dem es weitergeht. */
data class Resume(val title: Title, val video: Video)

/** Auswahl für den Slider und für "Weiterschauen". */
object Rows {
    const val HEROES = 8

    /** Slider: Titel mit Hintergrund und Beschreibung, bevorzugt noch nicht gesehen. */
    fun heroes(titles: List<Title>, meta: (Title) -> Meta?, seen: (Title) -> Boolean, seed: Long): List<Title> {
        val pool = titles.filter { meta(it).let { m -> m?.backdrop != null && m.overview != null } }
        // Jeder Titel zieht sein eigenes Los; Ungesehenes und gut Bewertetes kommt zuerst dran
        return pool.sortedWith(
            compareBy<Title> { seen(it) }
                .thenBy { (meta(it)?.rating ?: 0.0) < 6.0 }
                .thenBy { Random(seed xor it.key.hashCode().toLong()).nextInt() }
        ).take(HEROES)
    }

    /**
     * "Weiterschauen": angefangene Videos und bei Serien die Folge nach der zuletzt gesehenen.
     * [history] ist nach dem letzten Ansehen sortiert, Neuestes zuerst.
     */
    fun resume(titles: List<Title>, history: List<Pair<String, Progress>>): List<Resume> {
        val byPath = HashMap<String, Title>()
        titles.forEach { t -> t.queue.forEach { byPath[it.path] = t } }
        val done = HashSet<String>()
        val seen = history.filter { it.second.seen }.mapTo(HashSet()) { it.first }
        return history.mapNotNull { (path, p) ->
            val t = byPath[path] ?: return@mapNotNull null
            if (!done.add(t.key)) return@mapNotNull null
            val i = t.queue.indexOfFirst { it.path == path }
            when {
                p.recent -> Resume(t, t.queue[i])
                p.seen && t.isShow -> t.queue.drop(i + 1).firstOrNull { it.path !in seen }?.let { Resume(t, it) }
                else -> null // fertig gesehen oder von Hand aus der Reihe entfernt
            }
        }.take(40)
    }
}
