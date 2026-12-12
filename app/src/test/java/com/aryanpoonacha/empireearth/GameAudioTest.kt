package com.aryanpoonacha.empireearth

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class GameAudioTest {
    @Test fun stopDropsOnlyAnIncompleteFrame() {
        val sound = ByteArray(11) { it.toByte() }.inputStream()
        val out = ByteArrayOutputStream()
        GameAudio.pump(sound::read, out::write, ByteArray(5))
        assertArrayEquals(ByteArray(8) { it.toByte() }, out.toByteArray())
    }

    @Test fun passesWholeFramesOnlyAndKeepsEveryByte() {
        val sound = ByteArray(4 * 1000) { (it * 7).toByte() }
        val sizes = listOf(3, 1, 6, 4093, 2, 5, 9, 4000)          // pipe reads that split frames
        var at = 0; var i = 0
        val out = ByteArrayOutputStream()
        GameAudio.pump({ b, off, len ->
            if (at == sound.size) 0
            else minOf(sizes[i++ % sizes.size], len, sound.size - at).also { System.arraycopy(sound, at, b, off, it); at += it }
        }, { b, off, len -> assertEquals(0, len % 4); out.write(b, off, len) }, ByteArray(4096))
        assertArrayEquals(sound, out.toByteArray())
    }

    @Test fun configWritesTheFifoAsTheAudioTrackFormat() {
        val conf = GameAudio.ASOUND
        assertTrue(conf.contains("file \"/tmp/snd\""))
        assertTrue(conf.contains("format S16_LE; rate 48000; channels 2"))
        assertTrue(conf.contains("pcm.!default"))
    }
}
