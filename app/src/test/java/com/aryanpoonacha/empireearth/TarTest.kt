package com.aryanpoonacha.empireearth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

/** Extracts a tar written by Python's tarfile (PAX) with a long name, a symlink, a hard link and an executable. */
class TarTest {
    @Test fun extractsThePacksTarFormat() {
        val dir = Files.createTempDirectory("tar").toFile()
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
