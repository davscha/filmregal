package de.filmregal

import android.content.Context
import coil.Coil
import coil.ImageLoader
import coil.map.Mapper
import coil.request.Options
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/** Verbindungsdaten zum NAS. Pfade sind immer relativ zur Freigabe und mit "/" getrennt. */
data class NasConfig(
    val host: String,
    val share: String,
    val root: String,
    val user: String,
    val password: String,
) {
    val isComplete get() = host.isNotBlank()
}

/** Ein Eintrag in einem NAS-Ordner (Unterordner oder Videodatei). */
data class Entry(val name: String, val path: String, val isDir: Boolean, val added: Long = 0)

/** Etwas Abspielbares: Pfad auf dem NAS plus Anzeigename. */
data class Item(
    val path: String,
    val title: String,
    val backdrop: String? = null,
    val poster: String? = null,
)

/** 1:23:45 bzw. 4:10 */
fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

data class Playlist(val name: String, val items: List<Item>)

/** Wie runCatching, schluckt aber keine Coroutine-Abbrüche. */
suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

fun joinPath(a: String, b: String) = if (a.isEmpty()) b else "$a/$b"

/** Sortiert "Folge 2" vor "Folge 10". */
fun naturalCompare(a: String, b: String): Int {
    val chunk = Regex("\\d+|\\D+")
    val ra = chunk.findAll(a.lowercase()).map { it.value }.toList()
    val rb = chunk.findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(ra.size, rb.size)) {
        val x = ra[i]
        val y = rb[i]
        val c = if (x[0].isDigit() && y[0].isDigit()) {
            x.toBigInteger().compareTo(y.toBigInteger())
        } else {
            x.compareTo(y)
        }
        if (c != 0) return c
    }
    return ra.size - rb.size
}

class Settings(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var nas: NasConfig
        get() = NasConfig(
            host = p.getString("host", "")!!,
            share = p.getString("share", "")!!,
            root = p.getString("root", "")!!,
            user = p.getString("user", "")!!,
            password = p.getString("password", "")!!,
        )
        set(v) {
            p.edit()
                .putString("host", v.host.trim())
                .putString("share", v.share.trim().trim('/'))
                .putString("root", v.root.trim().trim('/'))
                .putString("user", v.user.trim())
                .putString("password", v.password)
                .apply()
        }

    var smbVariant: Int
        get() = p.getInt("smbVariant", 0)
        set(v) = p.edit().putInt("smbVariant", v).apply()

    var tmdbKey: String
        get() = p.getString("tmdb", "")!!
        set(v) = p.edit().putString("tmdb", v.trim()).apply()

    /** Wird eingeschaltet, sobald der Schreibtest auf der Festplatte geklappt hat. */
    var backupOn: Boolean
        get() = p.getBoolean("backupOn", false)
        set(v) = p.edit().putBoolean("backupOn", v).apply()

    var lastBackup: Long
        get() = p.getLong("lastBackup", 0L)
        set(v) = p.edit().putLong("lastBackup", v).apply()

    var oldDataImported: Boolean
        get() = p.getBoolean("oldDataImported", false)
        set(v) = p.edit().putBoolean("oldDataImported", v).apply()
}

/** Wiedergabestand eines Videos. [changed] = wann zuletzt geändert, danach ist "Weiterschauen" sortiert. */
data class Progress(
    val title: String = "",
    val pos: Long = 0,
    val len: Long = 0,
    val seen: Boolean = false,
    val recent: Boolean = false,
    val changed: Long = 0,
)

/** Wiedergabestand, "Weiterschauen" und Wiedergabelisten. */
class Store(private val db: Db) {
    private val progress = HashMap(db.readProgress())

    /** Nach einem Abgleich mit dem Backup neu einlesen. */
    fun reload() = synchronized(progress) {
        val fresh = db.readProgress()
        progress.clear()
        progress.putAll(fresh)
    }

    private fun get(path: String) = synchronized(progress) { progress[path] }

    private fun change(path: String, block: (Progress) -> Progress) = synchronized(progress) {
        val p = block(progress[path] ?: Progress()).copy(changed = Db.now())
        progress[path] = p
        db.putProgress(path, p)
    }

    fun position(path: String) = get(path)?.pos ?: 0L

    fun progress(path: String): Float {
        val p = get(path) ?: return 0f
        return if (p.len > 0) (p.pos.toFloat() / p.len).coerceIn(0f, 1f) else 0f
    }

    /** Restzeit in Millisekunden, 0 = noch nicht angefangen. */
    fun remaining(path: String): Long = get(path)?.let { if (it.pos > 0) it.len - it.pos else 0L }?.coerceAtLeast(0) ?: 0L

    fun isWatched(path: String) = get(path)?.seen == true

    fun setWatched(path: String, watched: Boolean) = change(path) {
        if (watched) it.copy(pos = 0, len = 0, seen = true, recent = false) else it.copy(seen = false)
    }

    fun savePosition(item: Item, pos: Long, len: Long) {
        if (len <= 0) return
        if (pos >= len * 0.92) {
            change(item.path) { it.copy(title = item.title, pos = 0, len = 0, seen = true, recent = false) }
        } else if (pos > 30_000) {
            change(item.path) { it.copy(title = item.title, pos = pos, len = len, recent = true) }
        }
    }

    // --- Weiterschauen ---
    fun recents(): List<Item> = synchronized(progress) {
        progress.entries.filter { it.value.recent }.sortedByDescending { it.value.changed }.take(40)
            .map { Item(it.key, it.value.title.ifEmpty { it.key.substringAfterLast('/').substringBeforeLast('.') }) }
    }

    fun removeRecent(path: String) = change(path) { it.copy(recent = false) }

    /** Alles Gesehene und Angefangene, zuletzt Angesehenes zuerst. Übernommenes ohne Zeitangabe steht hinten. */
    fun history(): List<Pair<String, Progress>> = synchronized(progress) { progress.entries.map { it.key to it.value } }
        .sortedWith(compareByDescending<Pair<String, Progress>> { it.second.changed }.thenByDescending { it.first })

    // --- Meine Liste ---
    private fun mine() = db.readLists(Db.MINE).firstOrNull() ?: Playlist("Meine Liste", emptyList())

    /** Schlüssel der gemerkten Titel ([Title.key]), zuletzt gemerkte zuerst. */
    fun myKeys(): List<String> = mine().items.map { it.path }

    fun toggleMine(t: Title, name: String) {
        val list = mine()
        val without = list.items.filter { it.path != t.key }
        db.putList(Db.MINE, list.copy(items = if (without.size < list.items.size) without else listOf(Item(t.key, name)) + without))
    }

    // --- Wiedergabelisten ---
    fun playlists(): List<Playlist> = db.readLists(Db.PLAYLIST)

    private fun find(name: String) = playlists().firstOrNull { it.name.equals(name, ignoreCase = true) }

    private fun update(name: String, change: (List<Item>) -> List<Item>) {
        find(name)?.let { db.putList(Db.PLAYLIST, it.copy(items = change(it.items))) }
    }

    fun createPlaylist(name: String) {
        if (find(name) == null) db.putList(Db.PLAYLIST, Playlist(name, emptyList()))
    }

    /** Fügt hinzu; gibt es die Liste schon (Groß-/Kleinschreibung egal), wird sie ergänzt statt doppelt angelegt. */
    fun addToPlaylist(name: String, items: List<Item>) {
        val list = find(name) ?: Playlist(name, emptyList())
        db.putList(Db.PLAYLIST, list.copy(items = (list.items + items).distinctBy { it.path }))
    }

    fun deletePlaylist(name: String) = db.putList(Db.PLAYLIST, Playlist(name, emptyList()), deleted = true)

    fun removeFromPlaylist(name: String, index: Int) =
        update(name) { items -> items.filterIndexed { i, _ -> i != index } }

    fun moveInPlaylist(name: String, from: Int, to: Int) = update(name) { items ->
        if (from !in items.indices || to !in items.indices) items
        else items.toMutableList().apply { add(to, removeAt(from)) }
    }
}

/** Gemeinsame Objekte für die ganze App. */
class Deps private constructor(context: Context) {
    val settings = Settings(context)
    val db = Db(context).also {
        if (!settings.oldDataImported) {
            OldData.import(context, it)
            settings.oldDataImported = true
        }
    }
    val images = Images(File(context.filesDir, "bilder"))
    val store = Store(db)
    val meta = MetaRepo(db, settings)
    val libraries = LibraryStore(db)
    val backup = BackupEngine(db, images, File(context.cacheDir, "backup"))

    init {
        Nas.working = settings.smbVariant.coerceIn(0, 3)
        // Gespeicherte Poster und Hintergründe vom Gerät nehmen, erst danach aus dem Netz
        Coil.setImageLoader(
            ImageLoader.Builder(context).components {
                add(object : Mapper<String, File> {
                    override fun map(data: String, options: Options): File? = images.localFor(data)
                })
            }.build()
        )
    }

    /** Nach einem Abgleich: Alles, was im Speicher liegt, neu einlesen. */
    fun reload() {
        store.reload()
        meta.reload()
        libraries.reload()
    }

    /** Anzeigename für den Player, z. B. "Vaiana" oder "Sleepy Hollow S01E01 – Der kopflose Reiter". */
    fun itemFor(v: Video): Item = when (v) {
        is Movie -> {
            val m = meta.peekMovie(v)
            Item(v.path, m?.title ?: v.title, m?.backdrop, m?.poster)
        }
        is Episode -> {
            val show = meta.peekShow(v.show, v.showYear)
            val season = show?.let { meta.peekSeason(it.id, v.season) }
            val name = season?.episodes?.get(v.number)?.name
            Item(
                v.path,
                "${show?.title ?: v.show} ${v.code}" + (name?.takeIf { it.isNotBlank() }?.let { " – $it" } ?: ""),
                show?.backdrop,
                if (show?.customPoster == true) show.poster else season?.poster ?: show?.poster,
            )
        }
    }

    companion object {
        @Volatile private var instance: Deps? = null
        fun get(context: Context): Deps = instance ?: synchronized(this) {
            instance ?: Deps(context.applicationContext).also { instance = it }
        }
    }
}
