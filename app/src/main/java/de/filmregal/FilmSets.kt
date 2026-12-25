package de.filmregal

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import kotlin.random.Random

/** Die Filmreihe, zu der ein Film laut TMDB gehört. */
data class Part(val id: Int, val name: String)

/** Eine Sammlung, z. B. "Terminator". [cover] = Hintergrundbild. */
data class FilmSet(
    val id: String,
    val name: String,
    val titles: List<Title>,
    val cover: String?,
    val kind: Kind,
    val hidden: Boolean = false,
    /** Wurde von Hand angepasst (nur bei automatischen Sammlungen von Bedeutung). */
    val edited: Boolean = false,
) {
    /** Filmreihe und Thema entstehen von selbst, eigene legt man an. */
    enum class Kind { SERIES, THEME, OWN }

    val own get() = kind == Kind.OWN
    val countText get() = "Sammlung mit ${titles.size} ${if (titles.size == 1) "Titel" else "Titeln"}"
}

/**
 * Was von Hand an einer Sammlung geändert wurde. Bei eigenen Sammlungen ist [add] der ganze Inhalt in der
 * gewünschten Reihenfolge, bei automatischen nur das Ergänzte – neue Filme der Reihe kommen weiter von selbst dazu.
 */
data class SetEdit(
    val name: String? = null,
    val add: List<String> = emptyList(),
    val remove: List<String> = emptyList(),
    val cover: String? = null,
    val hidden: Boolean = false,
    val created: Long = 0,
) {
    fun toJson(): JSONObject = JSONObject().put("name", name.orEmpty()).put("add", JSONArray(add)).put("remove", JSONArray(remove))
        .put("cover", cover.orEmpty()).put("hidden", hidden).put("created", created)

    companion object {
        fun from(o: JSONObject): SetEdit {
            fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            return SetEdit(
                o.optString("name").ifEmpty { null }, list("add"), list("remove"),
                o.optString("cover").ifEmpty { null }, o.optBoolean("hidden"), o.optLong("created"),
            )
        }
    }
}

object FilmSets {
    private const val OWN = "eigen:"
    const val CHRISTMAS = "thema:weihnachten"
    private val christmas = Regex("(?i)weihnacht|christmas|santa|nikolaus|grinch|nussknacker|rentier")
    private val suffix = Regex("(?i)[\\s\\-–:]*[(\\[]?(filmreihe|filmserie|collection|kollektion|sammlung|reihe)[)\\]]?\\s*$")

    fun newId() = OWN + Db.now()

    /** "Terminator Filmreihe" → "Terminator" */
    fun shortName(s: String) = suffix.replace(s, "").trim().ifEmpty { s }

    fun build(titles: List<Title>, meta: (Title) -> Meta?, part: (Int) -> Part?, edits: Map<String, SetEdit>): List<FilmSet> {
        val byKey = titles.associateBy { it.key }
        fun year(t: Title) = (meta(t)?.year ?: t.year)?.toIntOrNull() ?: 9999

        fun make(id: String, name: String, base: List<Title>, kind: FilmSet.Kind): FilmSet? {
            val e = edits[id] ?: SetEdit()
            val removed = e.remove.toSet()
            var list = (base.filter { it.key !in removed } + e.add.mapNotNull { byKey[it] }).distinctBy { it.key }
            if (kind == FilmSet.Kind.SERIES) list = list.sortedBy { year(it) }
            val min = when (kind) {
                FilmSet.Kind.SERIES -> 2
                FilmSet.Kind.THEME -> 4
                FilmSet.Kind.OWN -> 0
            }
            if (list.size < min) return null
            val image = list.firstOrNull { it.key == e.cover }?.let { meta(it)?.backdrop }
                ?: list.filter { meta(it)?.backdrop != null }.maxByOrNull { meta(it)?.rating ?: 0.0 }?.let { meta(it)?.backdrop }
            return FilmSet(id, e.name ?: name, list, image, kind, e.hidden, e != SetEdit())
        }

        val own = edits.filterKeys { it.startsWith(OWN) }.entries.sortedByDescending { it.value.created }
            .mapNotNull { (id, e) -> make(id, e.name ?: "Sammlung", emptyList(), FilmSet.Kind.OWN) }

        val groups = LinkedHashMap<Part, MutableList<Title>>()
        val names = HashMap<Int, Part>()
        for (t in titles) {
            if (t.isShow) continue
            val id = meta(t)?.id?.takeIf { it != 0 } ?: continue
            val p = part(id) ?: continue
            groups.getOrPut(names.getOrPut(p.id) { p }) { mutableListOf() } += t
        }
        val series = groups.mapNotNull { (p, list) ->
            // Derselbe Film in zwei Ordnern zählt nur einmal
            make("reihe:${p.id}", shortName(p.name), list.distinctBy { meta(it)?.id }, FilmSet.Kind.SERIES)
        }.sortedWith { a, b -> naturalCompare(a.name, b.name) }

        val xmas = titles.filter { t -> christmas.containsMatchIn(listOfNotNull(t.name, meta(t)?.title, meta(t)?.overview).joinToString(" ")) }
            .sortedByDescending { meta(it)?.rating ?: 0.0 }
        return own + listOfNotNull(make(CHRISTMAS, "Weihnachten im Regal", xmas, FilmSet.Kind.THEME)) + series
    }

    /** Banner für heute: zur Weihnachtszeit zuerst die passende Sammlung, sonst jeden Tag andere. */
    fun forHome(sets: List<FilmSet>, filter: Filter, day: LocalDate, count: Int = 4): List<FilmSet> {
        val season = day.monthValue == 12 || day.dayOfYear <= 6
        val fits = sets.filter { !it.hidden && (it.id != CHRISTMAS || season) }
            .map { s -> s.copy(titles = s.titles.filter { filter == Filter.ALL || it.isShow == (filter == Filter.SERIES) }) }
            .filter { it.titles.size >= 2 }
        fun lot(s: FilmSet) = Random(day.toEpochDay() * 31 xor s.id.hashCode().toLong()).nextInt()
        return fits.sortedWith(compareBy<FilmSet> { it.id != CHRISTMAS }.thenBy { lot(it) }).take(count)
    }

    // ---------- Bearbeiten: liefert jeweils die neue Fassung

    fun toggle(s: FilmSet, e: SetEdit, key: String): SetEdit {
        val inside = s.titles.any { it.key == key }
        return when {
            inside -> e.copy(add = e.add - key, remove = if (s.own) emptyList() else (e.remove + key).distinct(), cover = e.cover.takeIf { it != key })
            key in e.remove -> e.copy(remove = e.remove - key)
            else -> e.copy(add = (e.add + key).distinct())
        }
    }

    /** Verschiebt einen Titel um [by] Plätze (nur eigene Sammlungen). Gerade fehlende Dateien behalten ihren Eintrag. */
    fun move(s: FilmSet, e: SetEdit, key: String, by: Int): SetEdit {
        val shown = s.titles.map { it.key }.toMutableList()
        val from = shown.indexOf(key)
        val to = from + by
        if (!s.own || from < 0 || to !in shown.indices) return e
        shown.add(to, shown.removeAt(from))
        return e.copy(add = shown + (e.add - shown.toSet()))
    }
}
