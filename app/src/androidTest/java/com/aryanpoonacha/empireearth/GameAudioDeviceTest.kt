package com.aryanpoonacha.empireearth

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.sin

/** GameAudio on a device: the FIFO the game writes plays through an AudioTrack at the speed it is heard. */
@RunWith(AndroidJUnit4::class)
class GameAudioDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fifo = File(Dirs(context).tmp.apply { mkdirs() }, "snd")

    private fun stop(audio: GameAudio) {
        val t0 = System.nanoTime()
        audio.stop()
        assertTrue("stop took too long", (System.nanoTime() - t0) / 1_000_000 < 1_500)
    }

    @Test fun stopsWithNoWriter() {
        val audio = GameAudio(fifo)
        audio.start()
        try { Thread.sleep(300) } finally { stop(audio) }
    }

    @Test fun stopsImmediatelyAndRestartsWithoutLeakingDescriptors() {
        val audio = GameAudio(fifo)
        val fds = File("/proc/self/fd")
        audio.start(); stop(audio)
        val before = fds.list()!!.size
        repeat(20) { audio.start(); stop(audio); stop(audio) }
        assertTrue("descriptors leaked", fds.list()!!.size <= before + 4)
    }

    @Test fun playsTheFifoInRealTime() {
        val audio = GameAudio(fifo)
        audio.start()
        try {
            val seconds = 3
            val tone = ByteArray(48000 * 4 * seconds)
            for (i in 0 until tone.size / 4) {
                val v = (sin(2 * PI * 440 * i / 48000) * 8000).toInt()
                for (c in 0..1) { tone[i * 4 + c * 2] = v.toByte(); tone[i * 4 + c * 2 + 1] = (v shr 8).toByte() }
            }
            val t0 = System.nanoTime()
            FileOutputStream(fifo).use { it.write(tone) }
            val ms = (System.nanoTime() - t0) / 1_000_000
            // The writer is held back to the playing speed, less what the pipe and the AudioTrack buffer hold.
            assertTrue("3 s of sound took $ms ms to write", ms in 2_300..4_000)
        } finally {
            stop(audio)
        }
    }

    /** Keeps the FIFO playing for `-e holdSeconds N` so a host can feed it the real game's sound. */
    @Test fun holdForHostFeed() {
        val seconds = InstrumentationRegistry.getArguments().getString("holdSeconds")?.toLong() ?: 0
        assumeTrue(seconds > 0)
        val audio = GameAudio(fifo)
        audio.start()
        try { Thread.sleep(seconds * 1000) } finally { audio.stop() }
    }
}
