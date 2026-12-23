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

    @Test fun runtimeEnvKeepsX87FidelityAndUsesEveryCore() {
        val env = Session.env(8)
        assertEquals("1", env["BOX64_DYNAREC_X87DOUBLE"])
        assertEquals("0", env["BOX64_DYNAREC_FASTROUND"])
        assertEquals("0", env["BOX64_DYNAREC_FASTNAN"])
        assertEquals("0", env["BOX64_X87_NO80BITS"])
        assertEquals("/dev/null", env["VK_ICD_FILENAMES"])
        assertEquals("2", env["MALLOC_ARENA_MAX"])
        assertEquals("8", env["LP_NUM_THREADS"])
    }

    @Test fun disablesOnlyTheServicesTheGameDoesNotNeed() {
        fun service(name: String, start: Int) = "[System\\\\ControlSet001\\\\Services\\\\$name] 1793914335\n" +
            "\"ErrorControl\"=dword:00000001\n\"ImagePath\"=str(2):\"C:\\\\x.exe\"\n\"Start\"=dword:0000000$start\n\n"
        val key = "[System\\\\ControlSet001\\\\Services\\\\Eventlog\\\\Application] 1\n\"Start\"=dword:00000002\n\n"
        val before = service("MountMgr", 0) + service("Eventlog", 2) + key + service("PlugPlay", 2) + service("RpcSs", 3)
        val after = service("MountMgr", 0) + service("Eventlog", 4) + key + service("PlugPlay", 4) + service("RpcSs", 3)
        assertEquals(after, disableServices(before))
        assertEquals(after, disableServices(after))
    }
}
