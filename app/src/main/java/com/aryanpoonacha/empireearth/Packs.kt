package com.aryanpoonacha.empireearth

import android.system.Os
import com.github.luben.zstd.ZstdInputStream
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Collections

/**
 * Downloads and installs the three packs that tools/build_packs.py publishes: the runtime (rootfs), the Wine
 * prefix and the game. Parts are verified by SHA-256 and kept until their pack is extracted, so an interrupted
 * download resumes at the first missing part. Each pack is extracted beside its destination and renamed into place.
 */
class Packs(private val dirs: Dirs, private val baseUrl: String) {
    data class Part(val path: String, val bytes: Long, val sha256: String)
    data class Pack(val id: String, val sha256: String, val bytes: Long, val tarBytes: Long, val parts: List<Part>)

    /** Progress across all packs: [done] of [total] bytes downloaded, [step] names what is happening. */
    fun interface Listener { fun progress(step: String, done: Long, total: Long) }

    @Volatile var cancelled = false

    fun manifest(): List<Pack> = parse(String(fetch(URL(URL(baseUrl), "manifest.json")), Charsets.UTF_8))

    fun missing(packs: List<Pack>) = packs.filter { dirs.installed(it.id) != it.sha256 }

    fun install(packs: List<Pack>, listener: Listener) {
        val todo = missing(packs)
        val total = todo.sumOf { it.bytes + it.tarBytes }
        var done = 0L
        for (pack in todo) {
            val files = pack.parts.map { part ->
                val f = File(dirs.parts, part.sha256)
                if (!(f.length() == part.bytes && sha256(f) == part.sha256)) {
                    download(URL(URL(baseUrl), part.path), f, part) { n -> listener.progress("Downloading ${title(pack.id)}", done + n, total) }
                }
                done += part.bytes
                listener.progress("Downloading ${title(pack.id)}", done, total)
                f
            }
            check(!cancelled) { "cancelled" }
            val base = done
            extract(pack, files) { n -> listener.progress("Installing ${title(pack.id)}", base + n, total) }
            done += pack.tarBytes
            dirs.markInstalled(pack.id, pack.sha256)
            files.forEach { it.delete() }
        }
        listener.progress("Ready", total, total)
    }

    private fun extract(pack: Pack, parts: List<File>, progress: (Long) -> Unit) {
        val (parent, top) = when (pack.id) {
            "runtime" -> dirs.files to "rootfs"
            "prefix" -> dirs.ee to "prefix"
            "game" -> File(dirs.prefix, "drive_c") to "Empire Earth"
            else -> throw IOException("unknown pack ${pack.id}")
        }
        val staging = File(parent, ".$top.new")
        staging.deleteRecursively(); staging.mkdirs()
        val streams = Collections.enumeration(parts.map { it.inputStream().buffered(1 shl 20) as InputStream })
        ZstdInputStream(SequenceInputStream(streams)).buffered(1 shl 20).use { input ->
            Tar.extract(input, staging, { target, link -> Os.symlink(target, link.path) }, progress)
        }
        val final = File(parent, top)
        if (pack.id == "prefix") File(final, "drive_c/Empire Earth").takeIf { it.exists() }?.let {
            File(staging, "prefix/drive_c/Empire Earth").let(it::renameTo)          // a prefix update keeps the game
        }
        final.deleteRecursively()
        if (!File(staging, top).renameTo(final)) throw IOException("cannot install $top")
        staging.deleteRecursively()
    }

    private fun download(url: URL, dest: File, part: Part, progress: (Long) -> Unit) {
        var attempt = 0
        while (true) {
            check(!cancelled) { "cancelled" }
            try {
                val c = url.openConnection() as HttpURLConnection
                c.connectTimeout = 20_000; c.readTimeout = 30_000
                if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode} for $url")
                val md = MessageDigest.getInstance("SHA-256")
                var n = 0L
                val tmp = File(dest.path + ".tmp")
                c.inputStream.use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            check(!cancelled) { "cancelled" }
                            val r = input.read(buf); if (r < 0) break
                            out.write(buf, 0, r); md.update(buf, 0, r); n += r; progress(n)
                        }
                    }
                }
                if (n != part.bytes || hex(md.digest()) != part.sha256) throw IOException("part ${part.sha256.take(12)} failed its check")
                tmp.renameTo(dest); return
            } catch (e: IOException) {
                if (++attempt >= 5) throw e
                Thread.sleep(2000L * attempt)
            }
        }
    }

    companion object {
        fun title(id: String) = when (id) { "runtime" -> "the runtime"; "prefix" -> "Windows files"; else -> "the game" }

        fun parse(json: String): List<Pack> {
            val o = JSONObject(json)
            require(o.getInt("schema") == 1) { "unsupported manifest" }
            val packs = o.getJSONArray("packs")
            return (0 until packs.length()).map { i ->
                val p = packs.getJSONObject(i); val parts = p.getJSONArray("parts")
                Pack(p.getString("id"), p.getString("sha256"), p.getLong("bytes"), p.getLong("tarBytes"),
                    (0 until parts.length()).map { j ->
                        val q = parts.getJSONObject(j); Part(q.getString("path"), q.getLong("bytes"), q.getString("sha256"))
                    })
            }
        }

        fun fetch(url: URL): ByteArray {
            val c = url.openConnection() as HttpURLConnection
            c.connectTimeout = 20_000; c.readTimeout = 30_000
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode} for $url")
            return c.inputStream.use { it.readBytes() }
        }

        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input -> val buf = ByteArray(1 shl 16); while (true) { val r = input.read(buf); if (r < 0) break; md.update(buf, 0, r) } }
            return hex(md.digest())
        }

        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    }
}
