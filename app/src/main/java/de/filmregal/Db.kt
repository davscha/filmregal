package de.filmregal

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Das Backup stammt aus einer neueren App-Version und darf nicht überschrieben werden. */
class BackupTooNew : IOException("Das Backup stammt aus einer neueren Filmregal-Version. Bitte zuerst die App aktualisieren.")

/** Die Datei ist keine lesbare Filmregal-Datenbank. */
class BackupUnreadable(cause: Throwable? = null) : IOException("Die Datenbank im Backup ist beschädigt.", cause)

/**
 * Die Datenbank der App. Jede Zeile trägt in "changed", wann sie zuletzt geändert wurde.
 * Beim Abgleich mit einem anderen Gerät gewinnt immer die neuere Zeile. Gelöschtes
 * bleibt deshalb als Zeile mit json = NULL bzw. deleted = 1 stehen.
 *
 * Verbindungsdaten, Passwort und TMDB-Schlüssel stehen bewusst NICHT hier drin,
 * weil diese Datei auf die Festplatte kopiert wird.
 */
class Db(context: Context, name: String = "filmregal.db") : SQLiteOpenHelper(context, name, null, VERSION) {

    init {
        // Alles in einer einzigen Datei, damit sie sich einfach kopieren lässt
        setWriteAheadLoggingEnabled(false)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE stand (k TEXT PRIMARY KEY, v TEXT, changed INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE meta (k TEXT PRIMARY KEY, json TEXT, changed INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE korrektur (k TEXT PRIMARY KEY, json TEXT, changed INTEGER NOT NULL)")
        db.execSQL(
            "CREATE TABLE fortschritt (path TEXT PRIMARY KEY, title TEXT, pos INTEGER NOT NULL, len INTEGER NOT NULL, " +
                "seen INTEGER NOT NULL, recent INTEGER NOT NULL, changed INTEGER NOT NULL)"
        )
        // art: "wiedergabe" = Wiedergabeliste; "meine" = Meine Liste; Sammlungen kommen später dazu
        db.execSQL(
            "CREATE TABLE liste (id TEXT PRIMARY KEY, art TEXT NOT NULL, name TEXT NOT NULL, items TEXT NOT NULL, " +
                "created INTEGER NOT NULL, deleted INTEGER NOT NULL, changed INTEGER NOT NULL)"
        )
        db.execSQL("CREATE TABLE bibliothek (root TEXT PRIMARY KEY, changed INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE video (root TEXT NOT NULL, path TEXT NOT NULL, added INTEGER NOT NULL, PRIMARY KEY (root, path))")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    inline fun <T> tx(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val r = block(db)
            db.setTransactionSuccessful()
            return r
        } finally {
            db.endTransaction()
        }
    }

    private fun SQLiteDatabase.put(table: String, v: ContentValues) {
        insertWithOnConflict(table, null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private inline fun SQLiteDatabase.each(sql: String, vararg args: String, block: (Cursor) -> Unit) =
        rawQuery(sql, args).use { c -> while (c.moveToNext()) block(c) }

    // ---------- Infos von TMDB und eigene Korrekturen

    fun readJson(table: String): Map<String, JSONObject> = HashMap<String, JSONObject>().apply {
        readableDatabase.each("SELECT k, json FROM $table WHERE json IS NOT NULL") { c ->
            runCatching { put(c.getString(0), JSONObject(c.getString(1))) }
        }
    }

    /** [json] = null heißt: gelöscht (und bleibt es auch nach einem Abgleich). */
    fun putJson(table: String, k: String, json: JSONObject?, changed: Long = now()) =
        writableDatabase.put(table, values("k" to k, "json" to json?.toString(), "changed" to changed))

    /** "Alles neu laden": Infos und Ordnerlisten verwerfen – auch die älteren im Backup. */
    fun resetMeta() = tx { db ->
        val t = now()
        db.put("stand", values("k" to RESET, "v" to t.toString(), "changed" to t))
        applyReset(db)
    }

    private fun resetTime(db: SQLiteDatabase): Long {
        var t = 0L
        db.each("SELECT changed FROM stand WHERE k = ?", RESET) { t = it.getLong(0) }
        return t
    }

    private fun applyReset(db: SQLiteDatabase) {
        val t = arrayOf<Any>(resetTime(db))
        db.execSQL("DELETE FROM meta WHERE changed <= ?", t)
        db.execSQL("DELETE FROM video WHERE root IN (SELECT root FROM bibliothek WHERE changed <= ?)", t)
        db.execSQL("DELETE FROM bibliothek WHERE changed <= ?", t)
    }

    /** Dateinamen aller Poster ("poster") bzw. Hintergrundbilder ("backdrop"). */
    fun images(kind: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (table in listOf("korrektur", "meta")) {
            readableDatabase.each("SELECT json FROM $table WHERE json IS NOT NULL AND (k LIKE 'm|%' OR k LIKE 't|%' OR k LIKE 's|%')") { c ->
                val name = runCatching { JSONObject(c.getString(0)).optString(kind) }.getOrDefault("").trimStart('/')
                if (SAFE_NAME.matches(name)) out += name
            }
        }
        return out
    }

    // ---------- Fortschritt

    fun readProgress(): Map<String, Progress> = HashMap<String, Progress>().apply {
        readableDatabase.each("SELECT path, title, pos, len, seen, recent, changed FROM fortschritt") { c ->
            put(
                c.getString(0),
                Progress(c.getString(1).orEmpty(), c.getLong(2), c.getLong(3), c.getInt(4) == 1, c.getInt(5) == 1, c.getLong(6)),
            )
        }
    }

    fun putProgress(path: String, p: Progress) = writableDatabase.put(
        "fortschritt",
        values(
            "path" to path, "title" to p.title, "pos" to p.pos, "len" to p.len,
            "seen" to p.seen, "recent" to p.recent, "changed" to p.changed,
        ),
    )

    // ---------- Listen

    fun readLists(art: String): List<Playlist> {
        val out = mutableListOf<Playlist>()
        readableDatabase.each("SELECT name, items FROM liste WHERE art = ? AND deleted = 0 ORDER BY created, name", art) { c ->
            out += Playlist(c.getString(0), itemsFrom(JSONArray(c.getString(1))))
        }
        return out
    }

    fun putList(art: String, list: Playlist, deleted: Boolean = false, changed: Long = now(), order: Long = changed) = tx { db ->
        val id = "$art|${list.name.lowercase()}"
        var created = order
        db.each("SELECT created FROM liste WHERE id = ? AND deleted = 0", id) { created = it.getLong(0) }
        db.put(
            "liste",
            values(
                "id" to id, "art" to art, "name" to list.name, "items" to itemsJson(list.items).toString(),
                "created" to created, "deleted" to deleted, "changed" to changed,
            ),
        )
    }

    // ---------- Bibliotheken

    fun readLibrary(root: String): LibraryData? {
        var scanned = -1L
        readableDatabase.each("SELECT changed FROM bibliothek WHERE root = ?", root) { scanned = it.getLong(0) }
        if (scanned < 0) return null
        val videos = mutableListOf<Video>()
        readableDatabase.each("SELECT path, added FROM video WHERE root = ?", root) { videos += classify(it.getString(0), it.getLong(1)) }
        return LibraryData(videos, scanned)
    }

    fun libraryRoots(): List<String> {
        val out = mutableListOf<String>()
        readableDatabase.each("SELECT root FROM bibliothek ORDER BY root") { out += it.getString(0) }
        return out
    }

    fun putLibrary(root: String, files: List<Pair<String, Long>>, scannedAt: Long) = tx { putLibrary(it, root, files, scannedAt) }

    private fun putLibrary(db: SQLiteDatabase, root: String, files: List<Pair<String, Long>>, scannedAt: Long) {
        db.execSQL("DELETE FROM video WHERE root = ?", arrayOf(root))
        db.put("bibliothek", values("root" to root, "changed" to scannedAt))
        files.forEach { (path, added) -> db.put("video", values("root" to root, "path" to path, "added" to added)) }
    }

    // ---------- Backup

    /** Legt eine vollständige Kopie der Datenbank an. */
    fun snapshot(target: File) {
        val db = writableDatabase
        db.beginTransaction() // niemand schreibt, während kopiert wird
        try {
            File(db.path).copyTo(target, overwrite = true)
        } finally {
            db.endTransaction()
        }
    }

    /** [incoming] = Zeilen, die übernommen wurden; [outgoing] = das Backup kennt noch nicht alles. */
    data class Merge(val incoming: Int, val outgoing: Boolean)

    /**
     * Übernimmt aus der Datenbank [file] alles, was dort neuer ist.
     * Die Datei wird getrennt geöffnet: Ist sie kaputt, passiert der eigenen Datenbank nichts.
     */
    fun merge(file: File): Merge {
        val other = try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY) { /* nichts löschen */ }
        } catch (e: Exception) {
            throw BackupUnreadable(e)
        }
        other.use { o ->
            val version = try {
                o.rawQuery("PRAGMA quick_check", null).use { c ->
                    if (!c.moveToFirst() || c.getString(0) != "ok") throw BackupUnreadable()
                }
                o.version
            } catch (e: BackupUnreadable) {
                throw e
            } catch (e: Exception) {
                throw BackupUnreadable(e)
            }
            if (version > VERSION) throw BackupTooNew()
            if (version < 1) throw BackupUnreadable()
            return tx { db -> mergeFrom(db, o) }
        }
    }

    private fun mergeFrom(db: SQLiteDatabase, o: SQLiteDatabase): Merge {
        var incoming = 0
        var outgoing = false

        fun stamps(d: SQLiteDatabase, table: String, key: String) = HashMap<String, Long>().apply {
            d.each("SELECT $key, changed FROM $table") { put(it.getString(0), it.getLong(1)) }
        }

        // "stand" zuerst: Danach gilt ein "Alles neu laden" auch für dieses Gerät
        for ((table, key) in listOf("stand" to "k", "meta" to "k", "korrektur" to "k", "fortschritt" to "path", "liste" to "id")) {
            val mine = stamps(db, table, key)
            val theirs = stamps(o, table, key)
            val reset = if (table == "meta") resetTime(db) else -1L
            o.each("SELECT * FROM $table") { c ->
                val changed = c.getLong(c.getColumnIndexOrThrow("changed"))
                if (changed > reset && changed > (mine[c.getString(c.getColumnIndexOrThrow(key))] ?: -1L)) {
                    db.put(table, row(c))
                    incoming++
                }
            }
            if (mine.any { (k, t) -> t > (theirs[k] ?: -1L) }) outgoing = true
            if (table == "stand") applyReset(db)
        }

        val reset = resetTime(db)
        val mine = stamps(db, "bibliothek", "root")
        val theirs = stamps(o, "bibliothek", "root")
        for ((root, changed) in theirs) {
            if (changed <= reset || changed <= (mine[root] ?: -1L)) continue
            val files = mutableListOf<Pair<String, Long>>()
            o.each("SELECT path, added FROM video WHERE root = ?", root) { files += it.getString(0) to it.getLong(1) }
            putLibrary(db, root, files, changed)
            incoming++
        }
        if (mine.any { (k, t) -> t > (theirs[k] ?: -1L) }) outgoing = true
        return Merge(incoming, outgoing)
    }

    private fun row(c: Cursor) = ContentValues().apply {
        for (i in 0 until c.columnCount) when (c.getType(i)) {
            Cursor.FIELD_TYPE_NULL -> putNull(c.getColumnName(i))
            Cursor.FIELD_TYPE_INTEGER -> put(c.getColumnName(i), c.getLong(i))
            else -> put(c.getColumnName(i), c.getString(i))
        }
    }

    companion object {
        const val VERSION = 1
        const val PLAYLIST = "wiedergabe"
        const val MINE = "meine"
        private const val RESET = "metaReset"
        val SAFE_NAME = Regex("[A-Za-z0-9_-]+\\.(jpg|jpeg|png|webp)")

        fun now() = System.currentTimeMillis()

        private fun values(vararg pairs: Pair<String, Any?>) = ContentValues().apply {
            pairs.forEach { (k, v) ->
                when (v) {
                    null -> putNull(k)
                    is Boolean -> put(k, if (v) 1 else 0)
                    is Long -> put(k, v)
                    else -> put(k, v.toString())
                }
            }
        }

        fun itemsFrom(a: JSONArray): List<Item> = (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Item(o.getString("path"), o.getString("title"))
        }

        fun itemsJson(items: List<Item>) = JSONArray().apply {
            items.forEach { put(JSONObject().put("path", it.path).put("title", it.title)) }
        }
    }
}

/** Übernimmt einmalig die Daten der Versionen bis 0.1.18. Die alten Dateien bleiben unverändert liegen. */
object OldData {
    fun import(context: Context, db: Db) = db.tx {
        val filesDir = context.filesDir

        fun jsonFile(name: String, table: String) {
            val f = File(filesDir, name)
            val o = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return
            o.keys().forEach { k -> o.optJSONObject(k)?.let { db.putJson(table, k, it, f.lastModified()) } }
        }
        jsonFile("meta4.json", "meta")
        jsonFile("overrides.json", "korrektur")

        File(filesDir, "libraries").listFiles()?.forEach { f ->
            runCatching {
                val o = JSONObject(f.readText())
                val paths = o.getJSONArray("paths")
                val added = o.optJSONArray("added")
                val files = (0 until paths.length()).map { paths.getString(it) to (added?.optLong(it) ?: 0L) }
                Triple(o.getString("root"), files, o.getLong("scannedAt"))
            }.onSuccess { (root, files, at) -> db.putLibrary(root, files, at) }
        }

        val p = context.getSharedPreferences("store", Context.MODE_PRIVATE)
        val time = File(context.dataDir, "shared_prefs/store.xml").lastModified().takeIf { it > 0 } ?: Db.now()
        val recents = runCatching { Db.itemsFrom(JSONArray(p.getString("recent", "[]"))) }.getOrDefault(emptyList())
        val order = recents.withIndex().associate { (i, item) -> item.path to i }
        val paths = p.all.keys.mapNotNull { k ->
            listOf("pos:", "len:", "seen:").firstOrNull { k.startsWith(it) }?.let { k.removePrefix(it) }
        }.toSet() + order.keys
        paths.forEach { path ->
            val i = order[path]
            db.putProgress(
                path,
                Progress(
                    title = i?.let { recents[it].title }.orEmpty(),
                    pos = p.getLong("pos:$path", 0L),
                    len = p.getLong("len:$path", 0L),
                    seen = p.getBoolean("seen:$path", false),
                    recent = i != null,
                    // Zuletzt Gesehenes zuerst; für den Rest ist kein Zeitpunkt bekannt
                    changed = if (i != null) time - i else 1L,
                ),
            )
        }

        val lists = runCatching { JSONArray(p.getString("playlists", "[]")) }.getOrDefault(JSONArray())
        for (i in 0 until lists.length()) runCatching {
            val o = lists.getJSONObject(i)
            db.putList(Db.PLAYLIST, Playlist(o.getString("name"), Db.itemsFrom(o.getJSONArray("items"))), changed = time, order = time + i)
        }
    }
}
