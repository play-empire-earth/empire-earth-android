package com.aryanpoonacha.empireearth

import java.io.File
import java.io.IOException
import java.io.InputStream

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
            if (!readFully(input, header)) break
            offset += 512
            if (header.all { it == 0.toByte() }) break
            val size = (pax["size"]?.toLong()) ?: octal(header, 124, 12)
            val type = header[156].toInt().toChar()
            val name = pax["path"] ?: longName ?: joinName(field(header, 345, 155), field(header, 0, 100))
            val linkName = pax["linkpath"] ?: longLink ?: field(header, 157, 100)
            val mode = octal(header, 100, 8).toInt()
            when (type) {
                'x', 'g' -> {
                    val data = readBytes(input, size); offset += padded(size)
                    if (type == 'x') pax = parsePax(data)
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
            // Lexical check: the rootfs holds absolute symlinks, so canonical paths would point outside it.
            if (name.startsWith("/") || name.split('/').any { it == ".." }) throw IOException("entry outside destination: $name")
            val out = File(root, name.trimEnd('/'))
            when (type) {
                '5' -> { out.mkdirs(); out.setExecutable(true, false) }
                '2' -> {
                    out.parentFile!!.mkdirs(); out.delete(); links.symlink(linkName, out)
                }
                '1' -> {
                    out.parentFile!!.mkdirs()
                    File(root, linkName).copyTo(out, overwrite = true)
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

    private fun applyMode(f: File, mode: Int) {
        if (mode and 0b001_001_001 != 0) f.setExecutable(true, false)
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
            var v = 0L
            for (i in at + 1 until at + len) v = (v shl 8) or (b[i].toLong() and 0xff)
            return v
        }
        val s = field(b, at, len).trim()
        return if (s.isEmpty()) 0 else s.toLong(8)
    }

    internal fun parsePax(data: ByteArray): Map<String, String> {
        val out = HashMap<String, String>()
        var i = 0
        while (i < data.size) {
            var sp = i
            while (sp < data.size && data[sp] != ' '.code.toByte()) sp++
            if (sp >= data.size) break
            val len = String(data, i, sp - i, Charsets.US_ASCII).toInt()
            val record = String(data, sp + 1, len - (sp + 1 - i) - 1, Charsets.UTF_8)
            val eq = record.indexOf('=')
            if (eq > 0) out[record.substring(0, eq)] = record.substring(eq + 1)
            i += len
        }
        return out
    }

    private fun readFully(input: InputStream, buf: ByteArray): Boolean {
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) { if (n == 0) return false; throw IOException("truncated tar") }
            n += r
        }
        return true
    }

    private fun readBytes(input: InputStream, size: Long): ByteArray {
        val b = ByteArray(size.toInt()); if (!readFully(input, b) && size > 0) throw IOException("truncated tar"); return b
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
