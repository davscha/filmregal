package de.filmregal

import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbAuthException
import jcifs.smb.SmbFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties

/** Hier liegt das Backup der App. Nur in diesem Ordner schreibt oder löscht sie etwas. */
const val INFO_DIR = "!info"

/** Ordner, die Windows bzw. die FritzBox selbst anlegen. */
private val SYSTEM_FOLDERS = setOf("system volume information", "fritz", "lost+found", "recycler", "found.000", INFO_DIR)

val VIDEO_EXTENSIONS = setOf("mkv", "mp4", "m4v", "avi", "mov", "webm", "ts", "m2ts", "wmv", "mpg", "mpeg")

object Nas {
    /**
     * Ältere FritzBoxen können nur SMB1 und oft nur das alte
     * NTLMv1-Anmeldeverfahren. Deshalb probieren wir mehrere Varianten durch
     * und merken uns die erste, die klappt.
     */
    private class Variant(val label: String, val props: Map<String, String>)

    private val variants = listOf(
        Variant("SMB1–3, NTLMv2", mapOf("jcifs.smb.lmCompatibility" to "3")),
        Variant("SMB1–3, NTLMv1", mapOf("jcifs.smb.lmCompatibility" to "1")),
        Variant(
            "SMB1, NTLMv1",
            mapOf(
                "jcifs.smb.client.maxVersion" to "SMB1",
                "jcifs.smb.lmCompatibility" to "1",
            ),
        ),
        Variant(
            "SMB1, LM/NTLM ohne Extended Security",
            mapOf(
                "jcifs.smb.client.maxVersion" to "SMB1",
                "jcifs.smb.lmCompatibility" to "0",
                "jcifs.smb.client.useExtendedSecurity" to "false",
            ),
        ),
    )

    private val bases: List<CIFSContext> by lazy {
        variants.map { v ->
            val props = Properties().apply {
                setProperty("jcifs.smb.client.minVersion", "SMB1")
                setProperty("jcifs.smb.client.maxVersion", "SMB311")
                setProperty("jcifs.smb.client.connTimeout", "10000")
                setProperty("jcifs.smb.client.responseTimeout", "15000")
                setProperty("jcifs.smb.client.soTimeout", "20000")
                setProperty("jcifs.smb.client.sessionTimeout", "20000")
                setProperty("jcifs.netbios.retryTimeout", "3000")
                setProperty("jcifs.resolveOrder", "DNS")
                v.props.forEach { (k, value) -> setProperty(k, value) }
            }
            BaseContext(PropertyConfiguration(props))
        }
    }

    /** Index des funktionierenden Anmeldeverfahrens; wird in den Einstellungen gemerkt. */
    @Volatile var working = 0
    val workingLabel get() = variants[working].label

    /** Angemeldeter Kontext wird wiederverwendet, damit nicht jeder Ordner neu anmeldet. */
    private val contexts = HashMap<Pair<NasConfig, Int>, CIFSContext>()

    private fun context(cfg: NasConfig, i: Int): CIFSContext = synchronized(contexts) {
        contexts.getOrPut(cfg to i) {
            if (cfg.user.isBlank()) bases[i].withGuestCrendentials()
            else bases[i].withCredentials(NtlmPasswordAuthenticator("", cfg.user, cfg.password))
        }
    }

    /** Führt [block] mit dem zuletzt funktionierenden Verfahren aus, bei Anmeldefehlern mit den anderen. */
    private fun <T> withAuth(cfg: NasConfig, block: (CIFSContext) -> T): T {
        var last: Exception? = null
        val order = listOf(working) + variants.indices.filter { it != working }
        for (i in order) {
            try {
                val result = block(context(cfg, i))
                working = i
                return result
            } catch (e: SmbAuthException) {
                last = e
            }
        }
        throw last ?: IllegalStateException("Anmeldung fehlgeschlagen")
    }

    private fun smbUrl(cfg: NasConfig, path: String, dir: Boolean): String {
        val p = listOf(cfg.share, path).filter { it.isNotEmpty() }.joinToString("/")
        if (p.isEmpty()) return "smb://${cfg.host}/"
        return "smb://${cfg.host}/$p" + if (dir) "/" else ""
    }

    /** Listet Unterordner und Videodateien eines NAS-Ordners. */
    suspend fun list(cfg: NasConfig, path: String): List<Entry> = withContext(Dispatchers.IO) {
        withAuth(cfg) { ctx ->
            SmbFile(smbUrl(cfg, path, dir = true), ctx).use { dir ->
                dir.listFiles().mapNotNull { f ->
                    val isDir = f.name.endsWith("/")
                    val name = f.name.trimEnd('/')
                    // Zeitstempel kommen mit der Ordnerliste, kosten also keine extra Anfrage
                    val added = if (isDir) 0L else runCatching {
                        f.createTime().takeIf { it > 0 } ?: f.lastModified()
                    }.getOrDefault(0L)
                    f.close()
                    if (name.startsWith(".") || name.startsWith("@") || name.startsWith("$") || name.endsWith("$")) return@mapNotNull null
                    if (isDir && name.lowercase() in SYSTEM_FOLDERS) return@mapNotNull null
                    if (!isDir && name.substringAfterLast('.', "").lowercase() !in VIDEO_EXTENSIONS) return@mapNotNull null
                    Entry(name, joinPath(path, name), isDir, added)
                }
            }
        }.sortedWith { a, b ->
            if (a.isDir != b.isDir) (if (a.isDir) -1 else 1) else naturalCompare(a.name, b.name)
        }
    }

    /** Öffnet eine Videodatei zum Streamen (blockierend, nicht im Main-Thread aufrufen). */
    fun openFile(cfg: NasConfig, path: String): Pair<SmbFile, Long> = withAuth(cfg) { ctx ->
        val f = SmbFile(smbUrl(cfg, path, dir = false), ctx)
        f to f.length()
    }

    // ---------- Schreiben, ausschließlich in "!info". [rel] ist immer relativ zu diesem Ordner.

    /** Nimmt das Anmeldeverfahren, das beim Auflisten geklappt hat – deshalb vorher [list] aufrufen. */
    private fun info(cfg: NasConfig, rel: String, dir: Boolean = false): SmbFile {
        require(rel.split('/').none { it == ".." || it == "." }) { "Ungültiger Pfad: $rel" }
        val base = joinPath(cfg.root, INFO_DIR)
        return SmbFile(smbUrl(cfg, if (rel.isEmpty()) base else "$base/$rel", dir), context(cfg, working))
    }

    /** Legt einen Ordner in "!info" an ("" = "!info" selbst). */
    fun infoMkdir(cfg: NasConfig, rel: String) = info(cfg, rel, dir = true).use { if (!it.exists()) it.mkdir() }

    /** Dateien eines Ordners in "!info" mit ihrer Größe. */
    fun infoFiles(cfg: NasConfig, rel: String): Map<String, Long> = info(cfg, rel, dir = true).use { dir ->
        dir.listFiles().filter { !it.name.endsWith("/") }.associate { f -> f.use { it.name to it.length() } }
    }

    fun infoUpload(cfg: NasConfig, source: File, rel: String, alive: () -> Unit = {}) {
        info(cfg, rel).use { f ->
            f.openOutputStream().use { out -> source.inputStream().use { copy(it, out, alive) } }
        }
        val size = info(cfg, rel).use { it.length() }
        if (size != source.length()) throw IOException("$rel kam unvollständig an ($size statt ${source.length()} Bytes)")
    }

    fun infoDownload(cfg: NasConfig, rel: String, target: File, alive: () -> Unit = {}) {
        val part = File(target.path + ".teil")
        info(cfg, rel).use { f ->
            f.openInputStream().use { input -> part.outputStream().use { copy(input, it, alive) } }
        }
        target.delete()
        if (!part.renameTo(target)) throw IOException("${target.name} konnte nicht gespeichert werden")
    }

    fun infoDelete(cfg: NasConfig, rel: String) = info(cfg, rel).use { if (it.exists()) it.delete() }

    fun infoRename(cfg: NasConfig, from: String, to: String) =
        info(cfg, from).use { a -> info(cfg, to).use { b -> a.renameTo(b) } }

    private fun copy(input: InputStream, out: OutputStream, alive: () -> Unit) {
        val buffer = ByteArray(60_000)
        while (true) {
            alive()
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
        }
    }

    /** Listet die Freigaben des Servers (z. B. FRITZ.NAS oder den Namen der USB-Platte). */
    fun shares(cfg: NasConfig): List<String> = withAuth(cfg) { ctx ->
        SmbFile("smb://${cfg.host}/", ctx).use { root ->
            root.listFiles().map { it.name.trimEnd('/') }.filter { !it.endsWith("$") }
        }
    }

    /** Prüft Schritt für Schritt: Namensauflösung, Ports, Anmeldung, Ordnerliste. */
    suspend fun diagnose(cfg: NasConfig, report: (String) -> Unit) = withContext(Dispatchers.IO) {
        val lines = mutableListOf<String>()
        fun say(s: String) {
            lines += s
            report(lines.joinToString("\n"))
        }

        val ip = try {
            java.net.InetAddress.getByName(cfg.host).hostAddress
        } catch (e: Exception) {
            say("✗ Adresse ${cfg.host} nicht gefunden – probier 192.168.178.1")
            return@withContext
        }
        say("✓ ${cfg.host} → $ip")
        if (!ip.startsWith("192.168.") && !ip.startsWith("10.") && !ip.startsWith("172.")) {
            say("⚠ Das ist keine Heimnetz-Adresse – trag lieber die IP der FritzBox ein (meist 192.168.178.1)")
        }
        for (port in listOf(445, 139)) {
            try {
                java.net.Socket().use { it.connect(java.net.InetSocketAddress(ip, port), 4000) }
                say("✓ Port $port offen")
            } catch (e: Exception) {
                say("✗ Port $port geschlossen")
            }
        }
        say("… Anmeldung als ${cfg.user.ifBlank { "Gast" }}")
        val start = System.currentTimeMillis()
        try {
            val dirs = list(cfg, cfg.root).filter { it.isDir }.map { it.name }
            say("✓ Verbunden ($workingLabel) nach ${(System.currentTimeMillis() - start) / 1000} s")
            say("${dirs.size} Ordner: ${dirs.joinToString(", ")}")
        } catch (e: Exception) {
            var t: Throwable? = e
            val chain = mutableListOf<String>()
            while (t != null && chain.size < 4) {
                chain += "${t.javaClass.simpleName}: ${t.message}"
                t = t.cause
            }
            say("✗ Fehler nach ${(System.currentTimeMillis() - start) / 1000} s:\n" + chain.joinToString("\n"))
            try {
                val names = shares(cfg)
                say("Vorhandene Freigaben: ${names.joinToString(", ").ifEmpty { "keine" }}")
                if (names.isNotEmpty() && names.none { it.equals(cfg.share, ignoreCase = true) }) {
                    say("→ Trag bei „Freigabe“ einen dieser Namen ein")
                }
            } catch (e2: Exception) {
                say("Freigaben konnten nicht gelistet werden: ${e2.message}")
            }
        }
    }
}
