package com.aryanpoonacha.empireearth

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LaunchTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun exitRequiresReadinessAndSuccessUnlessPlayerQuit() {
        assertNull(Launch.failure(true, false, 0, null, false))
        assertNull(Launch.failure(false, true, 143, InterruptedException(), true))
        assertNotNull(Launch.failure(false, false, 0, null, false))
        assertNotNull(Launch.failure(true, false, 1, null, false))
        assertTrue(Launch.failure(false, false, 0, null, true)!!.contains("/proc"))
        assertTrue(Launch.failure(false, false, null, LinkageError("missing"), false)!!.contains("LinkageError: missing"))
    }

    @Test fun interruptedLaunchSurvivesRestartWithBoundedLogsAndIsConsumedOnce() {
        val dirs = Dirs(temp.root, temp.newFolder(), temp.newFolder())
        dirs.logs.mkdirs()
        File(dirs.logs, "game.log").writeText((1..50).joinToString("\n") { "entry $it" })
        File(dirs.logs, "xvfb.log").writeText("x".repeat(9000) + "display")
        Launch.save(dirs, "Interrupted: launching")
        val restored = Dirs(dirs.files, temp.newFolder(), dirs.nativeLibs)
        val details = Launch.consume(restored)!!
        assertTrue(details.contains("entry 50") && details.contains("display"))
        assertFalse(details.contains("entry 30"))
        assertTrue(details.length < 5000)
        assertNull(Launch.consume(restored))
        Launch.save(dirs, "failure")
        assertEquals("failure", Launch.consume(restored))
    }

    @Test fun runtimeEnvKeepsX87FidelityAndLowRamTuning() {
        val low = 4608L shl 20
        val lowEnv = Session.env(low)
        val highEnv = Session.env(low + 1)
        for (env in listOf(lowEnv, highEnv)) {
            assertEquals("1", env["BOX64_DYNAREC_X87DOUBLE"])
            assertEquals("0", env["BOX64_DYNAREC_FASTROUND"])
            assertEquals("0", env["BOX64_DYNAREC_FASTNAN"])
            assertEquals("0", env["BOX64_X87_NO80BITS"])
            assertEquals("/dev/null", env["VK_ICD_FILENAMES"])
            assertEquals("2", env["MALLOC_ARENA_MAX"])
        }
        assertEquals("2", lowEnv["LP_NUM_THREADS"])
        assertNull(highEnv["LP_NUM_THREADS"])
    }
}
