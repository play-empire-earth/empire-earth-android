package com.aryanpoonacha.empireearth

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CampaignsTest {
    @Test fun freshProfilesCanSelectEveryMission() {
        val manifest = File("src/main/assets/campaigns.tsv").readText()
        val game = Files.createTempDirectory("campaigns").toFile()
        try {
            Campaigns.install(game, manifest)
            for (row in manifest.trim().lines()) {
                val f = row.split('\t'); val names = f.drop(3)
                val progress = Campaigns.read(File(game, "Users/default/${f[0]}${f[1]}.ssa").readBytes())
                assertEquals((names.size - 1).toString(), progress.tags["NumScenariosCompleted"])
                assertEquals(names.dropLast(1), (0 until names.size - 1).map { progress.tags["ScenarioName${it.toString().padStart(3, '0')}"] })
                assertEquals(names.size - 1, progress.entries.size)
            }
        } finally { game.deleteRecursively() }
    }

    @Test fun earnedCivilizationsAndPointsSurviveUnlock() {
        val earned = byteArrayOf(3, 0, 0, 0, 65, 66, 67, 1, 0, 0, 0, 42, 0, 0, 0)
        val original = Campaigns.Archive(linkedMapOf("civilizations\\test.first.12.civ" to earned), linkedMapOf(
            "NumScenariosCompleted" to "1", "ScenarioName000" to "First", "NumCivPointsAvailable000" to "17", "Checksum" to "12"))
        val result = Campaigns.read(Campaigns.unlock(Campaigns.write(original), "Test", "12", listOf("First", "Second", "Third")))
        assertArrayEquals(earned, result.entries["civilizations\\test.first.12.civ"])
        assertEquals("17", result.tags["NumCivPointsAvailable000"])
        assertEquals("2", result.tags["NumScenariosCompleted"])
        assertEquals("Second", result.tags["ScenarioName001"])
        assertFalse(result.tags.containsValue("Third"))
    }

    @Test fun fullyCompletedProgressIsUnchanged() {
        val bytes = Campaigns.write(Campaigns.Archive(linkedMapOf(), linkedMapOf("NumScenariosCompleted" to "3")))
        assertArrayEquals(bytes, Campaigns.unlock(bytes, "Test", "12", listOf("First", "Second", "Third")))
    }

    @Test fun updatesAllProfilesOnceAndLeavesSavesAlone() {
        val game = Files.createTempDirectory("campaigns").toFile()
        try {
            val user = File(game, "Users/Player").apply { mkdirs() }
            val save = File(game, "Data/Saved Games/my.ees").apply { parentFile.mkdirs(); writeText("my save") }
            val file = File(user, "Test12.ssa")
            val earned = Campaigns.write(Campaigns.Archive(linkedMapOf(), linkedMapOf("NumScenariosCompleted" to "0")))
            file.writeBytes(earned)
            val manifest = "Test\t12\tunused\tFirst\tSecond\tThird\n"
            Campaigns.install(game, manifest)
            val first = file.readBytes()
            Campaigns.install(game, manifest)
            assertArrayEquals(first, file.readBytes())
            assertArrayEquals(earned, File(user, "Test12.ssa.before-unlock").readBytes())
            assertEquals("my save", save.readText())
            assertTrue(File(game, "Users/default/Test12.ssa").exists())
        } finally { game.deleteRecursively() }
    }
}
