package de.filmregal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import jcifs.smb.SmbAuthException
import jcifs.smb.SmbException
import jcifs.smb.NtStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/** Poster und Hintergründe, die dauerhaft auf dem Gerät liegen. */
class Images(root: File) {
    /** [field] = Feld in den Infos, [folder] = Ordner auf Gerät und Festplatte. */
    enum class Kind(val field: String, val folder: String, val url: String) {
        POSTER("poster", "poster", TMDB_IMG),
        BACKDROP("backdrop", "hintergrund", TMDB_BACKDROP),
    }

    private val dirs = Kind.entries.associateWith { File(root, it.folder).apply { mkdirs() } }

    fun file(kind: Kind, name: String) = File(dirs.getValue(kind), name)

    /** Die gespeicherte Datei zu einer TMDB-Adresse, falls vorhanden. */
    fun localFor(url: String): File? {
        val kind = Kind.entries.firstOrNull { url.startsWith(it.url + "/") } ?: return null
        val name = url.removePrefix(kind.url + "/")
        if (!Db.SAFE_NAME.matches(name)) return null
        return file(kind, name).takeIf { it.isFile }
    }
}

/** Lädt ein Bild aus dem Netz. */
fun download(url: String, target: File) {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 10_000
    c.readTimeout = 15_000
    try {
        if (c.responseCode != 200) throw IOException("Bild nicht verfügbar (${c.responseCode})")
        val part = File(target.path + ".teil")
        c.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
        if (!part.renameTo(target)) throw IOException("${target.name} konnte nicht gespeichert werden")
    } finally {
        c.disconnect()
    }
}

/**
 * Gleicht dieses Gerät mit "!info" auf der Festplatte ab:
 *
 *     !info/db/filmregal.db      alle Infos, Fortschritt, Listen
 *     !info/poster, hintergrund  Bilder
 *     !info/sicherungen          ältere Stände der Datenbank (höchstens einer pro Tag, die letzten 10)
 */
class BackupEngine(
    private val db: Db,
    private val images: Images,
    private val work: File,
    private val fetch: (String, File) -> Unit = ::download,
) {
    data class Result(val received: Int, val uploadedDb: Boolean, val uploadedImages: Int, val missingImages: Int)

    /** Prüft Schritt für Schritt, ob die App in "!info" schreiben darf. */
    suspend fun writeTest(cfg: NasConfig, say: (String) -> Unit) = withContext(Dispatchers.IO) {
        val name = "schreibtest.txt"
        work.mkdirs()
        val local = File(work, name).apply { writeText("Filmregal Schreibtest ${Date()}") }
        val back = File(work, "zurueck.txt")
        val lines = mutableListOf<String>()
        fun ok(s: String) {
            lines += "✓ $s"
            say(lines.joinToString("\n"))
        }
        Nas.list(cfg, cfg.root)
        ok("Verbunden (${Nas.workingLabel})")
        Nas.infoMkdir(cfg, "")
        ok("Ordner $INFO_DIR ist da")
        Nas.infoUpload(cfg, local, name)
        ok("Testdatei geschrieben")
        Nas.infoDownload(cfg, name, back)
        if (back.readText() != local.readText()) throw IOException("Die Testdatei kam verändert zurück.")
        ok("Testdatei richtig zurückgelesen")
        Nas.infoRename(cfg, name, "$name.alt")
        Nas.infoDelete(cfg, "$name.alt")
        if (Nas.infoFiles(cfg, "").keys.any { it.startsWith(name) }) throw IOException("Die Testdatei ließ sich nicht löschen.")
        ok("Testdatei wieder gelöscht")
    }

    /** [onMerged] läuft, sobald neue Daten vom Backup in der eigenen Datenbank stehen. */
    suspend fun run(cfg: NasConfig, say: (String) -> Unit, onMerged: () -> Unit): Result = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        val alive = { ctx.ensureActive() }
        work.mkdirs()

        say("Verbinde mit der Festplatte …")
        Nas.list(cfg, cfg.root)
        for (dir in listOf("", "db", OLD) + Images.Kind.entries.map { it.folder }) Nas.infoMkdir(cfg, dir)

        say("Gleiche die Datenbank ab …")
        val (received, uploaded) = syncDb(cfg, alive, onMerged)

        var sent = 0
        var missing = 0
        for (kind in Images.Kind.entries) {
            val (s, m) = syncImages(cfg, kind, alive, say)
            sent += s
            missing += m
        }
        Result(received, uploaded, sent, missing)
    }

    private fun syncDb(cfg: NasConfig, alive: () -> Unit, onMerged: () -> Unit): Pair<Int, Boolean> {
        val remote = File(work, "festplatte.db")
        val exists = MAIN_NAME in Nas.infoFiles(cfg, "db")
        val old = Nas.infoFiles(cfg, OLD).keys.filter { OLD_NAME.matches(it) }.sortedDescending()

        var merge: Db.Merge? = null
        var broken = false
        if (exists) {
            Nas.infoDownload(cfg, MAIN, remote, alive)
            try {
                merge = db.merge(remote)
            } catch (e: BackupUnreadable) {
                broken = true
            }
        }
        // Hauptdatei fehlt oder ist defekt → die neueste lesbare Sicherung nehmen
        if (merge == null) for (name in old) {
            Nas.infoDownload(cfg, "$OLD/$name", remote, alive)
            try {
                merge = db.merge(remote).copy(outgoing = true)
                break
            } catch (e: BackupUnreadable) {
                continue
            }
        }
        remote.delete()
        val received = merge?.incoming ?: 0
        if (received > 0) onMerged()
        if (merge?.outgoing == false) return received to false

        // Erst vollständig hochladen, dann austauschen: Ein Abbruch kostet nie den alten Stand
        val local = File(work, "geraet.db")
        db.snapshot(local)
        Nas.infoUpload(cfg, local, "$MAIN.neu", alive)
        local.delete()
        if (exists) {
            val today = "filmregal_" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".db"
            when {
                broken -> Nas.infoRename(cfg, MAIN, "$OLD/defekt_${System.currentTimeMillis()}.db")
                today in old -> Nas.infoDelete(cfg, MAIN)
                else -> {
                    Nas.infoRename(cfg, MAIN, "$OLD/$today")
                    old.drop(KEEP - 1).forEach { Nas.infoDelete(cfg, "$OLD/$it") }
                }
            }
        }
        Nas.infoRename(cfg, "$MAIN.neu", MAIN)
        return received to true
    }

    /** Fehlende Bilder holen (TMDB, sonst Festplatte) und auf der Festplatte ergänzen. */
    private suspend fun syncImages(cfg: NasConfig, kind: Images.Kind, alive: () -> Unit, say: (String) -> Unit): Pair<Int, Int> {
        val label = if (kind == Images.Kind.POSTER) "Poster" else "Hintergründe"
        val names = db.images(kind.field).toList()
        val remote = Nas.infoFiles(cfg, kind.folder)
        var sent = 0
        var done = 0
        var missing = 0
        var failedInRow = 0
        for (batch in names.chunked(4)) {
            alive()
            if (failedInRow < 8) coroutineScope {
                batch.map { name ->
                    async {
                        val file = images.file(kind, name)
                        if (file.isFile) null
                        else try {
                            fetch("${kind.url}/$name", file)
                            true
                        } catch (e: IOException) {
                            false
                        }
                    }
                }.awaitAll()
            }.forEach { ok -> if (ok == true) failedInRow = 0 else if (ok == false) failedInRow++ }

            for (name in batch) {
                alive()
                val file = images.file(kind, name)
                if (!file.isFile && (remote[name] ?: 0L) > 0L) Nas.infoDownload(cfg, "${kind.folder}/$name", file, alive)
                if (!file.isFile) missing++
                else if (remote[name] != file.length()) {
                    Nas.infoUpload(cfg, file, "${kind.folder}/$name", alive)
                    sent++
                }
                done++
            }
            say("$label: $done von ${names.size}")
        }
        return sent to missing
    }

    companion object {
        private const val MAIN_NAME = "filmregal.db"
        private const val MAIN = "db/$MAIN_NAME"
        private const val OLD = "sicherungen"
        private const val KEEP = 10
        private val OLD_NAME = Regex("filmregal_\\d{4}-\\d{2}-\\d{2}\\.db")

        /** Verständlicher Text zu einem Fehler. */
        fun explain(e: Exception, cfg: NasConfig): String {
            val denied = e is SmbAuthException || (e is SmbException && e.ntStatus in DENIED)
            return if (denied) {
                "✗ Die FritzBox lässt „${cfg.user.ifBlank { "Gast" }}“ nicht schreiben.\n" +
                    "In der FritzBox unter System → FRITZ!Box-Benutzer den Benutzer öffnen und bei " +
                    "„Zugang zu NAS-Inhalten“ für die Festplatte Lesen und Schreiben erlauben. (${e.message})"
            } else {
                "✗ ${e.message ?: e.javaClass.simpleName}"
            }
        }

        private val DENIED = setOf(NtStatus.NT_STATUS_ACCESS_DENIED, 0xC00000A2.toInt()) // 0xC00000A2 = schreibgeschützt
    }
}

/** Startet Schreibtest und Abgleich und hält den Stand für die Einstellungen fest. */
object Backup {
    var status: String? by mutableStateOf(null)
        private set
    var running by mutableStateOf(false)
        private set
    private var on: Boolean? by mutableStateOf(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var lastAuto = 0L

    fun enabled(d: Deps) = on ?: d.settings.backupOn

    /**
     * Beim Öffnen der App und nach dem Schauen, höchstens alle zwei Minuten:
     * erst prüfen, welche Filme noch da sind, danach das Backup abgleichen.
     */
    fun auto(d: Deps) {
        val now = System.currentTimeMillis()
        if (!d.settings.nas.isComplete || now - lastAuto < 120_000) return
        lastAuto = now
        launch(d) { cfg ->
            checkFiles(d, cfg)
            if (enabled(d)) sync(d, cfg) else status = null
        }
    }

    /** Auf Knopfdruck: sofort alle Ordner mit der Festplatte vergleichen. */
    fun refresh(d: Deps, onDone: (String) -> Unit) = launch(d) { cfg ->
        val before = d.libraries.all().videos.mapTo(HashSet()) { it.path }
        try {
            checkFiles(d, cfg, maxAge = 0)
        } catch (e: java.io.IOException) {
            onDone("Festplatte nicht erreichbar")
            throw e
        }
        val now = d.libraries.all().videos.mapTo(HashSet()) { it.path }
        val added = (now - before).size
        val gone = (before - now).size
        onDone(if (added + gone == 0) "Alles aktuell" else "$added neu, $gone nicht mehr vorhanden")
        if (enabled(d)) sync(d, cfg) else status = null
    }

    private suspend fun checkFiles(d: Deps, cfg: NasConfig, maxAge: Long = 15 * 60_000L) {
        val changed = withContext(Dispatchers.IO) { d.libraries.check(cfg, maxAge) { status = it } }
        d.settings.smbVariant = Nas.working
        if (changed) LibraryVersion.tick.intValue++
    }

    fun start(d: Deps) = launch(d) { cfg -> sync(d, cfg) }

    fun test(d: Deps) = launch(d) { cfg ->
        status = "Verbinde …"
        d.backup.writeTest(cfg) { status = it }
        d.settings.smbVariant = Nas.working
        d.settings.backupOn = true
        on = true
        sync(d, cfg, "Schreibtest bestanden.\n")
    }

    fun stop() {
        job?.cancel()
    }

    private suspend fun sync(d: Deps, cfg: NasConfig, prefix: String = "") {
        val r = d.backup.run(cfg, say = { status = prefix + it }) {
            d.reload()
            scope.launch {
                MetaVersion.tick.intValue++
                UiRefresh.tick.intValue++
                LibraryVersion.tick.intValue++
            }
        }
        d.settings.smbVariant = Nas.working
        d.settings.lastBackup = System.currentTimeMillis()
        status = prefix + buildList {
            add("✓ Backup ist aktuell.")
            if (r.received > 0) add("${r.received} neuere Einträge von der Festplatte übernommen.")
            if (r.uploadedImages > 0) add("${r.uploadedImages} Bilder gesichert.")
            if (r.missingImages > 0) add("${r.missingImages} Bilder waren nicht erreichbar, nächstes Mal wieder.")
        }.joinToString("\n")
    }

    private fun launch(d: Deps, block: suspend (NasConfig) -> Unit) {
        if (running) return
        running = true
        val cfg = d.settings.nas
        job = scope.launch {
            try {
                block(cfg)
            } catch (e: CancellationException) {
                status = "Unterbrochen, geht nach dem Abspielen weiter."
                lastAuto = 0
                throw e
            } catch (e: Exception) {
                status = BackupEngine.explain(e, cfg)
            } finally {
                running = false
            }
        }
    }
}
