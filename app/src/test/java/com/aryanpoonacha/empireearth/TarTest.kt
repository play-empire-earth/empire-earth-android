package com.aryanpoonacha.empireearth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths

/** Extracts a tar written by Python's tarfile (PAX) with a long name, a symlink, a hard link and an executable. */
class TarTest {
    @get:Rule val temp = TemporaryFolder()

    private fun header(name: String, type: Char = '0', target: String = "", size: String = "0") = ByteArray(512).apply {
        name.toByteArray().copyInto(this)
        size.toByteArray().copyInto(this, 124)
        this[156] = type.code.toByte()
        target.toByteArray().copyInto(this, 157)
    }

    @Test fun rejectsTruncationInvalidSizesAndMalformedPax() {
        val dir = temp.root
        for (data in listOf(ByteArray(0), ByteArray(512), header("a"), header("a", size = "2") + byteArrayOf(1),
            header("a", size = "-1") + ByteArray(1024), header("a", size = "98") + ByteArray(1024))) {
            assertThrows(IOException::class.java) { Tar.extract(data.inputStream(), dir, { _, _ -> }) }
        }
        for (record in listOf("0 a=b\n", "8 a=b\n", "6 a=b!", "5 ab\n", "junk"))
            assertThrows(IOException::class.java) { Tar.parsePax(record.toByteArray()) }
    }

    @Test fun rejectsEscapingLinksAndWritesThroughSymlinks() {
        val dir = temp.root
        val outside = File(dir, "outside").apply { writeText("safe") }
        val root = File(dir, "out").apply { mkdirs() }
        Files.createSymbolicLink(root.toPath().resolve("link"), dir.toPath())
        for (entry in listOf(header("a", '1', "../outside"), header("a", '1', outside.path),
            header("a", '1', "link/outside"), header("link/outside"), header("link"))) {
            assertThrows(IOException::class.java) { Tar.extract((entry + ByteArray(1024)).inputStream(), root, { _, _ -> }) }
        }
        assertEquals("safe", outside.readText())
    }

    @Test fun extractsThePacksTarFormat() {
        val dir = temp.root
        val src = File(dir, "src").apply { mkdirs() }
        val long = "d/" + "x".repeat(120) + "/file.txt"
        File(src, long).apply { parentFile!!.mkdirs(); writeText("hello") }
        File(src, "bin").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
        Files.createSymbolicLink(Paths.get(src.path, "link"), Paths.get("/opt/wine/lib/x.dll"))
        Files.createLink(Paths.get(src.path, "hard"), Paths.get(src.path, "bin"))
        val tar = File(dir, "t.tar")
        val py = ProcessBuilder("python3", "-c",
            "import tarfile,sys; t=tarfile.open(sys.argv[1],'w',format=tarfile.PAX_FORMAT); t.add(sys.argv[2],'top'); t.close()",
            tar.path, src.path).inheritIO().start()
        assertEquals(0, py.waitFor())
        val out = File(dir, "out")
        val links = mutableMapOf<String, String>()
        val n = tar.inputStream().use { Tar.extract(it, out, { target, link -> links[link.relativeTo(out).path] = target }) }
        assertTrue(n >= 5)
        assertEquals("hello", File(out, "top/$long").readText())
        assertTrue(File(out, "top/bin").canExecute())
        assertEquals("#!/bin/sh\n", File(out, "top/hard").readText())
        assertEquals("/opt/wine/lib/x.dll", links["top/link"])
    }
}
