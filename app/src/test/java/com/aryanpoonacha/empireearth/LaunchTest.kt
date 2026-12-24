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

    @Test fun aCrashShowsInTheLogBecauseWineExitsWithZero() {
        val dirs = Dirs(temp.root, temp.newFolder(), temp.newFolder())
        assertFalse(Launch.crashed(dirs))
        dirs.logs.mkdirs()
        val log = File(dirs.logs, "game.log")
        log.writeText("002c:err:winediag:getaddrinfo Failed to resolve your host name IP\n")
        assertFalse(Launch.crashed(dirs))
        log.appendText("wine: Unhandled page fault on read access to 00004985 at address 7BA4AC83 (thread 00ac), starting debugger...\n")
        assertTrue(Launch.crashed(dirs))
        log.appendText("module or thread listed by the debugger\n".repeat(200))
        assertTrue(Launch.crashed(dirs))
        log.writeText("00e8:err:seh:dispatch_exception ignoring exception c0000005\n")
        assertFalse(Launch.crashed(dirs))
        log.writeText("00e8:err:seh:NtRaiseException Exception frame is not in stack limits => unable to dispatch exception.\n")
        assertTrue(Launch.crashed(dirs))
        assertNotNull(Launch.failure(true, false, 0, null, false, crashed = true))
        assertNull(Launch.failure(true, true, 0, null, false, crashed = true))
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

    @Test fun gpuNeedsItsSelfTestAndTwoFailuresInARowTurnItOff() {
        val file = File(temp.root, "gpu-state")
        fun start(works: Boolean = true, version: String = "6") = Graphics(file, version).let { it to it.begin { works } }

        repeat(3) { assertFalse(start(works = false).second) }      // the test fails, is skipped, fails again
        assertFalse(Graphics(file, "6").enabled)
        file.delete()
        start().let { (g, gpu) -> assertTrue(gpu); g.ready(); g.end(worked = true) }
        assertFalse(file.exists())

        start().let { (g, gpu) -> assertTrue(gpu); g.ready(); g.end(worked = false) }       // crashed in play
        assertFalse(start().second)                         // so the next start uses the CPU
        assertTrue(start().second)                          // one more chance, and the app dies before the menu
        repeat(3) { assertFalse(start().second) }
        assertFalse(Graphics(file, "6").enabled)
        assertTrue(start(version = "7").second)             // an update tries again

        file.delete()
        repeat(4) { start().let { (g, gpu) -> assertTrue(gpu); g.end(worked = null) } }    // quit while loading
        assertFalse(file.exists())
        Graphics(file, "6").enabled = false                 // the player's own choice
        repeat(3) { assertFalse(start().second) }
        Graphics(file, "6").enabled = true
        assertTrue(start().second)

        file.delete()
        start().let { (g, _) -> g.ready() }                 // Android ended the app in the middle of a match
        assertTrue(start().second)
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

    @Test fun picksTheFasterCoresWhereThereAreFour() {
        assertEquals(0xf0L, Session.fastCores(List(4) { 1766400 } + List(4) { 2803200 }))
        assertEquals(0xf0L, Session.fastCores(List(4) { 1785600 } + List(3) { 2419200 } + 2841600))
        assertEquals(0xffL, Session.fastCores(List(6) { 1804800 } + List(2) { 2208000 }))
        assertEquals(0xffL, Session.fastCores(List(8) { 2000000 }))
        assertEquals(0xffL, Session.fastCores(List(7) { 1766400 } + null))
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
