package com.aryanpoonacha.empireearth

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PacksTest {
    @get:Rule val temp = TemporaryFolder()
    private val dirs by lazy { Dirs(temp.root, temp.newFolder(), temp.newFolder()) }

    @Test fun deletingWineLinksDoesNotTouchTargets() {
        val prefix = temp.newFolder()
        val outside = temp.newFile()
        Files.createSymbolicLink(prefix.toPath().resolve("z:"), temp.root.toPath())
        Files.createSymbolicLink(prefix.toPath().resolve("c:"), File("../${outside.name}").toPath())
        Packs.removeTree(prefix)
        assertFalse(prefix.exists())
        assertTrue(outside.exists())
    }

    @Test fun resumesEitherSideOfSwapWithoutLosingProfilesOrSaves() {
        val packs = Packs(dirs, "")
        val backup = File(dirs.ee, ".prefix.old/drive_c/Empire Earth")
        val paths = listOf("Users/player/record", "Data/Saved Games/save")
        paths.forEach { File(backup, it).apply { parentFile!!.mkdirs(); writeText("earned") } }
        packs.recover("prefix")
        assertTrue(dirs.prefix.renameTo(File(dirs.ee, ".prefix.old")))
        dirs.prefix.mkdirs()
        packs.recover("prefix")
        assertTrue(dirs.game.renameTo(File(dirs.game.parentFile, ".Empire Earth.old")))
        File(dirs.game, "Users/player").mkdirs()
        repeat(2) { packs.recover("game") }
        paths.forEach { assertEquals("earned", File(dirs.game, it).readText()) }
    }

    @Test fun readinessNeedsValidMarkersAndUsableFiles() {
        val sha = "a".repeat(64)
        dirs.destinations.keys.forEach { dirs.markInstalled(it, sha) }
        assertFalse(dirs.ready)
        val files = listOf("usr/bin/Xvfb", "opt/ee/run-box64", "opt/ee/box64",
            "opt/ee/lib/ld-linux-aarch64.so.1", "opt/wine/bin/wine").map { File(dirs.rootfs, it) } +
            listOf(File(dirs.prefix, "user.reg"), File(dirs.game, "Empire Earth.exe"))
        files.forEach { it.parentFile!!.mkdirs(); it.writeText("ok"); it.setExecutable(true) }
        assertFalse(dirs.ready)
        File(dirs.game, "redist").mkdir()
        assertTrue(dirs.ready)
        for (bad in listOf("", "z".repeat(64), sha.drop(1))) {
            dirs.markInstalled("runtime", bad)
            assertFalse(dirs.ready)
        }
        dirs.markInstalled("runtime", sha)
        files.forEach { it.writeText(""); assertFalse(dirs.ready); it.writeText("ok") }
    }
}
