package com.aryanpoonacha.empireearth

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.File
import java.io.FileDescriptor

/**
 * Plays the game's sound. Wine plays through ALSA, which [ASOUND] points at a FIFO as 48 kHz 16-bit stereo; this
 * reads the FIFO into an AudioTrack. Nothing paces the null device behind the FIFO, so the game's sound runs at the
 * rate the AudioTrack plays it: a full pipe makes Wine wait.
 */
class GameAudio(private val fifo: File) {
    companion object {
        private const val RATE = 48000
        private const val FRAME = 4                    // 16-bit stereo
        private const val F_SETPIPE_SZ = 1031          // Linux fcntl
        private const val PIPE_BYTES = 16384           // about 85 ms of sound waiting in the pipe

        /** /etc/asound.conf in the rootfs: convert anything Wine plays, write it to the FIFO (/tmp is [Dirs.tmp]). */
        const val ASOUND = """pcm.!default { type plug; slave { pcm "ee"; format S16_LE; rate $RATE; channels 2 } }
pcm.ee { type file; slave.pcm { type null }; file "/tmp/snd"; format "raw" }
ctl.!default { type null }
"""

        /**
         * Copies [read] to [write] until [read] returns 0 or less, passing on whole frames only: a pipe read can end
         * in the middle of a frame, and AudioTrack takes whole frames.
         */
        fun pump(read: (ByteArray, Int, Int) -> Int, write: (ByteArray, Int, Int) -> Unit, buf: ByteArray = ByteArray(8192)) {
            var held = 0
            while (true) {
                val n = read(buf, held, buf.size - held)
                if (n <= 0) return
                held += n
                val whole = held - held % FRAME
                if (whole > 0) write(buf, 0, whole)
                System.arraycopy(buf, whole, buf, 0, held - whole)
                held -= whole
            }
        }
    }

    @Volatile private var running = false
    @Volatile private var fd: FileDescriptor? = null
    @Volatile private var track: AudioTrack? = null
    private var thread: Thread? = null

    /** Silences the game while it is not on screen; the stream keeps flowing so the game never waits. */
    @Volatile var muted = false
        set(value) { field = value; track?.setVolume(if (value) 0f else 1f) }

    /** Creates the FIFO and starts playing it; call before the game starts. */
    @Synchronized fun start() {
        stop()
        fifo.delete()
        Os.mkfifo(fifo.path, "600".toInt(8))
        // Read-write: the game's open never waits for a reader, and the read never sees end-of-file between streams.
        val fd = Os.open(fifo.path, OsConstants.O_RDWR, 0)
        runCatching { Os.fcntlInt(fd, F_SETPIPE_SZ, PIPE_BYTES) }
        this.fd = fd
        running = true
        thread = Thread({ play(fd) }, "ee-audio").apply { start() }
    }

    private fun play(fd: FileDescriptor) {
        val format = AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(min, RATE * FRAME / 10))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        t.setVolume(if (muted) 0f else 1f)        // after publishing, so a concurrent mute is never lost
        try {
            t.play()
            pump({ b, off, len -> if (running) Os.read(fd, b, off, len) else 0 }, { b, off, len -> t.write(b, off, len) })
        } catch (e: ErrnoException) {
            if (running) Log.w("EE", "game sound stopped", e)
        } finally {
            track = null
            t.release()
        }
    }

    /** Stops playing; the game's next write to the FIFO then fails, which ALSA reports and the game ignores. */
    @Synchronized fun stop() {
        if (!running) return
        running = false
        fd?.let {
            // Wakes a blocked read (the loop then sees running == false) without ever blocking here on a full pipe.
            runCatching { Os.fcntlInt(it, OsConstants.F_SETFL, OsConstants.O_RDWR or OsConstants.O_NONBLOCK) }
            runCatching { Os.write(it, ByteArray(FRAME), 0, FRAME) }
            thread?.join(2000)
            runCatching { Os.close(it) }
        }
        thread = null; fd = null
    }
}
