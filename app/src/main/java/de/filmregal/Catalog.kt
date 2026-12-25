package de.filmregal

import java.time.LocalDate
import kotlin.math.abs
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
class Category(val label: String, val films: String, val series: String, vararg val ids: Int) {
    fun matches(m: Meta?) = m != null && m.genres.any { it in ids }
    fun labelFor(filter: Filter) = when (filter) {
        Filter.ALL -> label
        Filter.FILMS -> films
        Filter.SERIES -> series
    }

    companion object {
        val all = listOf(
            Category("Abenteuer", "Abenteuerfilme", "Abenteuerserien", 12, 10759),
            Category("Action", "Actionfilme", "Actionserien", 28, 10759),
            Category("Animation", "Animationsfilme", "Animationsserien", 16),
            Category("Dokumentationen", "Dokumentarfilme", "Dokuserien", 99),
            Category("Dramen", "Filmdramen", "Dramaserien", 18),
            Category("Familie", "Familienfilme", "Familienserien", 10751, 10762),
            Category("Fantasy", "Fantasyfilme", "Fantasyserien", 14, 10765),
            Category("Historisches", "Historienfilme", "Historienserien", 36),
            Category("Horror", "Horrorfilme", "Horrorserien", 27),
            Category("Komödien", "Filmkomödien", "Comedyserien", 35),
            Category("Krieg", "Kriegsfilme", "Kriegsserien", 10752, 10768),
            Category("Krimis", "Kriminalfilme", "Krimiserien", 80),
            Category("Musik", "Musikfilme", "Musikserien", 10402),
            Category("Mystery", "Mysteryfilme", "Mysteryserien", 9648),
            Category("Reality", "Reality", "Reality-Serien", 10764),
            Category("Romantisches", "Liebesfilme", "Romantische Serien", 10749),
            Category("Science-Fiction", "Science-Fiction-Filme", "Science-Fiction-Serien", 878, 10765),
            Category("Thriller", "Thriller", "Thrillerserien", 53),
            Category("Western", "Western", "Westernserien", 37),
        )
    }
}

enum class Filter { ALL, FILMS, SERIES }

/** Etwas zum Weiterschauen: der Titel und das Video, mit dem es weitergeht. */
data class Resume(val title: Title, val video: Video)

/** [big] = große Poster, damit nicht jede Reihe gleich aussieht. */
data class HomeRow(val id: String, val label: String, val titles: List<Title>, val big: Boolean = false)

/** Stellt die Reihen der Startseite zusammen. Auswahl und Reihenfolge wechseln täglich, bleiben aber den Tag über gleich. */
object Rows {
    private const val MIN = 4
    /** Bewusst nur ein Ausschnitt: Morgen sind andere Titel dran, das ganze Archiv steht in den Kategorien. */
    private const val MAX = 20
    private const val ROWS = 18
    const val HEROES = 8

    /** Mischungen aus zwei Genres, damit nicht immer dieselben Reihen erscheinen. */
    private val mixes = listOf(
        Triple("Romantische Komödien", 10749, 35),
        Triple("Actionkomödien", 28, 35),
        Triple("Fantastische Abenteuer", 14, 12),
        Triple("Animierter Familienspaß", 16, 10751),
        Triple("Komödien für die ganze Familie", 35, 10751),
        Triple("Spannende Krimis", 80, 53),
        Triple("Action im Weltall und in der Zukunft", 878, 28),
        Triple("Gruselige Geheimnisse", 27, 9648),
        Triple("Große Gefühle", 18, 10749),
    )

    private val christmas = Regex("(?i)weihnacht|christmas|santa|nikolaus|grinch|nussknacker|rentier")

    fun build(
        titles: List<Title>,
        meta: (Title) -> Meta?,
        filter: Filter,
        day: LocalDate,
        watched: List<Title> = emptyList(),
        mine: List<Title> = emptyList(),
        started: Set<String> = emptySet(),
    ): List<HomeRow> {
        val pool = titles.filter { filter == Filter.ALL || it.isShow == (filter == Filter.SERIES) }
        val metas = pool.associate { it.key to meta(it) }
        fun m(t: Title) = metas[t.key]
        val random = Random(day.toEpochDay() * 31 + filter.ordinal)
        val shown = HashMap<String, Int>()

        // Was heute schon in einer Reihe steht, rutscht in den nächsten nach hinten
        fun row(id: String, label: String, list: List<Title>, keepOrder: Boolean = false, min: Int = MIN): HomeRow? {
            if (list.size < min) return null
            val picked = (if (keepOrder) list else list.shuffled(random).sortedBy { shown[it.key] ?: 0 }).take(MAX)
            picked.take(8).forEach { shown[it.key] = (shown[it.key] ?: 0) + 1 }
            return HomeRow(id, label, picked)
        }

        val poolKeys = pool.mapTo(HashSet()) { it.key }
        val fixed = mutableListOf<HomeRow?>()
        // Überraschung des Tages: Titel, die noch nie gestartet wurden
        fixed += row("treasure", "Schätze aus deinem Regal", pool.filter { it.key !in started })?.copy(big = true)
        fixed += row("mine", "Meine Liste", mine.filter { it.key in poolKeys }, keepOrder = true, min = 1)
        fixed += row("new", "Neu hinzugefügt", pool.filter { it.added > 0 }.sortedByDescending { it.added }, keepOrder = true, min = 1)
        if (day.monthValue == 12 || day.dayOfYear <= 6) {
            fixed += row("xmas", "Weihnachtszeit", pool.filter { t ->
                christmas.containsMatchIn(listOfNotNull(t.name, m(t)?.title, m(t)?.overview).joinToString(" "))
            })
        }

        val rest = mutableListOf<() -> HomeRow?>()
        for (c in Category.all) rest += { row("cat:${c.label}", c.labelFor(filter), pool.filter { c.matches(m(it)) }) }
        if (filter != Filter.SERIES) for ((label, a, b) in mixes) rest += {
            row("mix:$label", label, pool.filter { t -> m(t)?.genres?.let { a in it && b in it } == true })
        }
        for (decade in 1950..2020 step 10) rest += {
            val label = if (decade < 2000) "Aus den ${decade % 100}ern" else if (decade == 2000) "Aus den 2000ern" else "Aus den ${decade}ern"
            row("dec:$decade", label, pool.filter { t -> (m(t)?.year ?: t.year)?.toIntOrNull()?.let { it / 10 * 10 == decade } == true })
        }
        rest += { row("best", "Besonders gut bewertet", pool.filter { (m(it)?.rating ?: 0.0) >= 7.5 }) }
        for (seed in watched.filter { it.key in poolKeys }.take(6).shuffled(random).take(2)) rest += {
            val list = similar(seed, pool, ::m)
            row("like:${seed.key}", "Weil du „${m(seed)?.title ?: seed.name}“ gesehen hast", list, keepOrder = true)
        }

        val rows = fixed.filterNotNull().toMutableList()
        for (make in rest.shuffled(random)) {
            if (rows.size >= ROWS) break
            // Jede vierte Reihe mit großen Postern
            make()?.let { rows += it.copy(big = rows.size % 4 == 0) }
        }
        // Kaum Infos vorhanden: Damit trotzdem alles erreichbar ist
        if (rows.size < 3 && pool.isNotEmpty()) row("all", "Alle Titel", pool, min = 1)?.let { rows += it }
        return rows
    }

    /** Ähnliche Titel aus der eigenen Sammlung: gemeinsame Genres, gleiche Art, ähnliches Alter, gute Bewertung. */
    fun similar(t: Title, pool: List<Title>, meta: (Title) -> Meta?): List<Title> {
        val own = meta(t) ?: return emptyList()
        if (own.genres.isEmpty()) return emptyList()
        val ownYear = own.year?.toIntOrNull()
        return pool.mapNotNull { o ->
            val m = meta(o)
            if (o.key == t.key || m == null) return@mapNotNull null
            val common = m.genres.count { it in own.genres }
            if (common == 0) return@mapNotNull null
            val overlap = common.toDouble() / (m.genres + own.genres).distinct().size
            val year = m.year?.toIntOrNull()
            val age = if (ownYear != null && year != null) (1 - abs(ownYear - year) / 30.0).coerceAtLeast(0.0) else 0.0
            o to overlap * 3 + age * 0.6 + (m.rating ?: 0.0) / 20 + if (o.isShow == t.isShow) 0.4 else 0.0
        }.sortedByDescending { it.second }.take(24).map { it.first }
    }

    /** Slider: Titel mit Hintergrund und Beschreibung, bevorzugt noch nicht gesehen. */
    fun heroes(titles: List<Title>, meta: (Title) -> Meta?, filter: Filter, seen: (Title) -> Boolean, seed: Long): List<Title> {
        val pool = titles.filter { (filter == Filter.ALL || it.isShow == (filter == Filter.SERIES)) && meta(it).let { m -> m?.backdrop != null && m.overview != null } }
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

    /** Womit "Abspielen" beginnt: angefangene Folge, sonst die nach der zuletzt gesehenen, sonst die erste. */
    fun startVideo(t: Title, history: List<Pair<String, Progress>>): Video {
        resume(listOf(t), history).firstOrNull()?.let { return it.video }
        val seen = history.filter { it.second.seen }.mapTo(HashSet()) { it.first }
        return t.queue.firstOrNull { it.path !in seen } ?: t.queue.first()
    }
}
