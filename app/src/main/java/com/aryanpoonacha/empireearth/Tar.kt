package com.aryanpoonacha.empireearth

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files

/** Streaming extractor for the packs' POSIX/PAX tar: files, directories, symlinks and hard links (copied). */
object Tar {
    fun interface Links { fun symlink(target: String, link: File) }

    /** Extracts [input] under [dest]. Entry names must stay inside [dest]. Returns the number of entries. */
    fun extract(input: InputStream, dest: File, links: Links, progress: (Long) -> Unit = {}): Int {
        val root = dest.canonicalFile
        val header = ByteArray(512)
        var count = 0
        var pax = emptyMap<String, String>()
        var longName: String? = null
        var longLink: String? = null
        var offset = 0L
        while (true) {
            readFully(input, header)
            offset += 512
            if (header.all { it == 0.toByte() }) {
                readFully(input, header)
                if (header.any { it != 0.toByte() } || pax.isNotEmpty() || longName != null || longLink != null)
                    throw IOException("invalid tar end")
                break
            }
            val size = pax["size"]?.let { it.toLongOrNull() ?: throw IOException("invalid PAX size") } ?: octal(header, 124, 12)
            if (size !in 0..Long.MAX_VALUE - 511) throw IOException("invalid tar size")
            val type = header[156].toInt().toChar()
            val name = pax["path"] ?: longName ?: joinName(field(header, 345, 155), field(header, 0, 100))
            val linkName = pax["linkpath"] ?: longLink ?: field(header, 157, 100)
            val mode = octal(header, 100, 8).toInt()
            when (type) {
                'x', 'g' -> {
                    val data = readBytes(input, size); offset += padded(size)
                    val fields = parsePax(data)
                    if (type == 'x') pax = fields
                    skip(input, padded(size) - size); progress(offset); continue
                }
                'L', 'K' -> {
                    val data = readBytes(input, size); offset += padded(size)
                    val text = String(data, Charsets.UTF_8).trimEnd('\u0000')
                    if (type == 'L') longName = text else longLink = text
                    skip(input, padded(size) - size); progress(offset); continue
                }
            }
            pax = emptyMap(); longName = null; longLink = null
            val out = entry(root, name)
            if (type in "512" && size != 0L) throw IOException("invalid size for $name")
            when (type) {
                '5' -> { Files.createDirectories(out.toPath()); applyMode(out, 1) }
                '2' -> {
                    out.parentFile!!.mkdirs(); out.delete(); links.symlink(linkName, out)
                }
                '1' -> {
                    out.parentFile!!.mkdirs()
                    val source = entry(root, linkName)
                    if (!source.isFile || source == out) throw IOException("invalid hard link: $linkName")
                    source.copyTo(out, overwrite = true)
                    applyMode(out, mode)
                }
                '0', '\u0000', '7' -> {
                    out.parentFile!!.mkdirs()
                    out.outputStream().buffered(1 shl 16).use { copy(input, it, size) }
                    applyMode(out, mode)
                }
                else -> skip(input, size)            // devices and FIFOs have no place in the packs
            }
            skip(input, padded(size) - size)
            offset += padded(size); count++
            progress(offset)
        }
        return count
    }

    internal fun entry(root: File, name: String): File {
        // Lexical check: the rootfs holds absolute symlinks, so canonical paths would point outside it.
        if (name.startsWith('/') || name.isEmpty()) throw IOException("entry outside destination: $name")
        var file = root
        for (part in name.split('/')) {
            if (part.isEmpty() || part == ".") continue
            if (part == ".." || '\u0000' in part) throw IOException("entry outside destination: $name")
            file = File(file, part)
            if (Files.isSymbolicLink(file.toPath())) throw IOException("symlink traversal: $name")
        }
        if (file == root) throw IOException("empty entry: $name")
        return file
    }

    private fun applyMode(f: File, mode: Int) {
        if (mode and 0b001_001_001 != 0 && (!f.setExecutable(true, false) || !f.canExecute()))
            throw IOException("cannot make $f executable")
    }

    private fun padded(n: Long) = (n + 511) / 512 * 512

    private fun joinName(prefix: String, name: String) = if (prefix.isEmpty()) name else "$prefix/$name"

    private fun field(b: ByteArray, at: Int, len: Int): String {
        var end = at
        while (end < at + len && b[end] != 0.toByte()) end++
        return String(b, at, end - at, Charsets.UTF_8)
    }

    private fun octal(b: ByteArray, at: Int, len: Int): Long {
        if (b[at].toInt() and 0x80 != 0) {                      // GNU base-256 for large sizes
            if (b[at] != 0x80.toByte()) throw IOException("invalid tar number")
            var v = 0L
            for (i in at + 1 until at + len) {
                if (v > Long.MAX_VALUE ushr 8) throw IOException("tar number overflow")
                v = (v shl 8) or (b[i].toLong() and 0xff)
            }
            return v
        }
        val s = field(b, at, len).trim()
        return if (s.isEmpty()) 0 else s.toLongOrNull(8) ?: throw IOException("invalid tar number")
    }

    internal fun parsePax(data: ByteArray): Map<String, String> {
        val out = HashMap<String, String>()
        var i = 0
        while (i < data.size) {
            var sp = i
            while (sp < data.size && data[sp] != ' '.code.toByte()) sp++
            val len = String(data, i, sp - i, Charsets.US_ASCII).toIntOrNull() ?: throw IOException("invalid PAX length")
            if (len !in (sp - i + 4)..(data.size - i) || data[i + len - 1] != '\n'.code.toByte())
                throw IOException("invalid PAX record")
            val record = String(data, sp + 1, len - (sp + 1 - i) - 1, Charsets.UTF_8)
            val eq = record.indexOf('=')
            if (eq <= 0) throw IOException("invalid PAX key")
            out[record.substring(0, eq)] = record.substring(eq + 1)
            i += len
        }
        return out
    }

    private fun readFully(input: InputStream, buf: ByteArray) {
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) throw IOException("truncated tar")
            n += r
        }
    }

    private fun readBytes(input: InputStream, size: Long): ByteArray {
        if (size !in 1..1048576L) throw IOException("invalid tar metadata size")
        return ByteArray(size.toInt()).also { readFully(input, it) }
    }

    private fun copy(input: InputStream, out: java.io.OutputStream, size: Long) {
        val buf = ByteArray(1 shl 16); var left = size
        while (left > 0) {
            val r = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (r < 0) throw IOException("truncated tar")
            out.write(buf, 0, r); left -= r
        }
    }

    private fun skip(input: InputStream, n: Long) {
        var left = n
        val buf = ByteArray(512)
        while (left > 0) {
            val r = input.read(buf, 0, minOf(512L, left).toInt())
            if (r < 0) throw IOException("truncated tar")
            left -= r
        }
    }
}
