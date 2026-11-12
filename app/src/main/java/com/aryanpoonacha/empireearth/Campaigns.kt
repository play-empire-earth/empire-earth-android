package com.aryanpoonacha.empireearth

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/** Native campaign-selection userdata. No saves or game archives are changed. */
object Campaigns {
    private val charset = charset("windows-1252")
    data class Archive(val entries: LinkedHashMap<String, ByteArray>, val tags: LinkedHashMap<String, String>)

    fun read(bytes: ByteArray): Archive {
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun number(): Int = input.int.also { require(it >= 0) }
        fun string(): String {
            val size = number(); require(size in 1..65536 && size <= input.remaining())
            val data = ByteArray(size); input.get(data); require(data.last() == 0.toByte())
            return String(data, 0, size - 1, charset)
        }
        require(input.int == 0x73736172 && input.int == 1 && input.int == 0)
        val end = 16 + number(); require(end in 16..bytes.size)
        val entries = linkedMapOf<String, ByteArray>()
        while (input.position() < end) {
            val name = string(); val start = number(); val last = number(); val size = number()
            require(start >= end && size > 0 && size <= bytes.size - start && last == start + size - 1)
            require(!entries.containsKey(name)); entries[name] = bytes.copyOfRange(start, start + size)
        }
        require(input.position() == end)
        val count = number(); require(count <= 1024)
        val tags = linkedMapOf<String, String>()
        repeat(count) { val key = string(); tags[key] = string() }
        return Archive(entries, tags)
    }

    fun write(archive: Archive): ByteArray {
        fun number(value: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
        fun string(value: String): ByteArray = value.toByteArray(charset).let { number(it.size + 1) + it + byteArrayOf(0) }
        val indexSize = archive.entries.keys.sumOf { string(it).size + 12 }
        val tags = ByteArrayOutputStream().apply {
            write(number(archive.tags.size))
            archive.tags.forEach { (key, value) -> write(string(key)); write(string(value)) }
        }.toByteArray()
        var offset = 16 + indexSize + tags.size
        return ByteArrayOutputStream().apply {
            write("rass".toByteArray()); write(number(1)); write(number(0)); write(number(indexSize))
            archive.entries.forEach { (name, data) ->
                write(string(name)); write(number(offset)); write(number(offset + data.size - 1)); write(number(data.size))
                offset += data.size
            }
            write(tags); archive.entries.values.forEach { write(it) }
        }.toByteArray()
    }

    /** Keep all earned records, adding only the missing prefix needed to select the last mission. */
    fun unlock(existing: ByteArray?, campaign: String, checksum: String, scenarios: List<String>): ByteArray {
        val archive = existing?.let(::read) ?: Archive(linkedMapOf(), linkedMapOf())
        val count = archive.tags["NumScenariosCompleted"]?.toInt() ?: 0
        require(count in 0..scenarios.size)
        if (count >= scenarios.size - 1) return existing!!
        for (i in count until scenarios.size - 1) {
            val name = scenarios[i]
            val key = i.toString().padStart(3, '0')
            archive.tags["ScenarioName$key"] = name
            archive.tags["NumCivPointsAvailable$key"] = "0"
            // The original game's neutral civilization: name length, name bytes, zero bonuses.
            val path = "civilizations\\$campaign.$name.$checksum.civ".lowercase(Locale.ROOT)
            archive.entries[path] = byteArrayOf(8, 0, 0, 0) + "Tutorial".toByteArray() + byteArrayOf(0, 0, 0, 0)
        }
        archive.tags["Checksum"] = checksum
        archive.tags["NumScenariosCompleted"] = (scenarios.size - 1).toString()
        return write(archive)
    }

    /** Runs before Wine starts, including existing installations and every local user profile. */
    fun install(game: File, manifest: String) {
        val users = File(game, "Users").apply { mkdirs() }
        File(users, "default").mkdirs()
        manifest.lineSequence().filter { it.isNotBlank() }.forEach { row ->
            val fields = row.split('\t'); val campaign = fields[0]; val checksum = fields[1]
            users.listFiles()?.filter { it.isDirectory }?.forEach { user ->
                val file = File(user, "$campaign$checksum.ssa")
                val old = file.takeIf { it.exists() }?.readBytes()
                val updated = unlock(old, campaign, checksum, fields.drop(3))
                if (old == null || !old.contentEquals(updated)) {
                    // Retain original earned data for recovery, and publish the update atomically.
                    if (old != null && !File(user, "${file.name}.before-unlock").exists())
                        File(user, "${file.name}.before-unlock").writeBytes(old)
                    val staging = File(user, "${file.name}.new"); staging.writeBytes(updated)
                    check(staging.renameTo(file)) { "Cannot unlock campaign ${file.name}" }
                }
            }
        }
    }
}
