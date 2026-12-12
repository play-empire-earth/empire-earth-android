package com.aryanpoonacha.empireearth

import android.annotation.TargetApi
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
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
    private var wakeWriteFd: FileDescriptor? = null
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
        // Nonblocking: the worker waits in poll, which the wake pipe interrupts.
        val fifoFd = Os.open(fifo.path, OsConstants.O_RDWR or OsConstants.O_NONBLOCK, 0)
        var wake: Array<FileDescriptor>? = null
        var audioTrack: AudioTrack? = null
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Api30.shrinkPipe(fifoFd, PIPE_BYTES)
            wake = Os.pipe()
            val wakeReadFd = wake[0]
            wakeWriteFd = wake[1]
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
            audioTrack = t
            track = t
            t.setVolume(if (muted) 0f else 1f)        // after publishing, so a concurrent mute is never lost
            t.play()
            running = true
            thread = Thread({
                try {
                    if (running) play(fifoFd, wakeReadFd, t)
                } catch (e: Throwable) {
                    if (running) Log.w("EE", "game sound stopped", e)
                } finally {
                    running = false
                    track = null
                    runCatching { t.release() }
                    runCatching { Os.close(fifoFd) }
                    runCatching { Os.close(wakeReadFd) }
                }
            }, "ee-audio").apply { start() }
        } catch (e: Throwable) {
            running = false; track = null; wakeWriteFd = null
            runCatching { audioTrack?.release() }
            wake?.forEach { runCatching { Os.close(it) } }
            runCatching { Os.close(fifoFd) }
            throw e
        }
    }

    private fun poll(fds: Array<StructPollfd>, timeout: Int): Boolean {
        while (running) {
            try {
                Os.poll(fds, timeout)
                return running && fds[0].revents.toInt() == 0
            } catch (e: ErrnoException) {
                if (e.errno != OsConstants.EINTR && e.errno != OsConstants.EAGAIN) throw e
            }
        }
        return false
    }

    private fun play(fifoFd: FileDescriptor, wakeReadFd: FileDescriptor, t: AudioTrack) {
        fun reader(file: FileDescriptor) = StructPollfd().apply { fd = file; events = OsConstants.POLLIN.toShort() }
        val wakeOnly = arrayOf(reader(wakeReadFd))
        val fds = arrayOf(wakeOnly[0], reader(fifoFd))
        fun read(buf: ByteArray, off: Int, len: Int): Int {
            while (poll(fds, -1)) {
                val events = fds[1].revents.toInt()
                if (events and (OsConstants.POLLERR or OsConstants.POLLNVAL or OsConstants.POLLHUP) != 0) break
                if (events and OsConstants.POLLIN == 0) continue
                try { return Os.read(fifoFd, buf, off, len) }
                catch (e: ErrnoException) { if (e.errno != OsConstants.EAGAIN && e.errno != OsConstants.EINTR) throw e }
            }
            return 0
        }
        pump(::read, { buf, off, len ->
            var at = off
            while (running && at < off + len) {
                val n = t.write(buf, at, off + len - at, AudioTrack.WRITE_NON_BLOCKING)
                check(n >= 0) { "AudioTrack write failed: $n" }
                if (n == 0 && !poll(wakeOnly, 10)) { running = false; break }
                at += n
            }
        })
    }

    /** Stops playing; the game's next write to the FIFO then fails, which ALSA reports and the game ignores. */
    @Synchronized fun stop() {
        val worker = thread ?: return
        running = false
        wakeWriteFd?.let {
            // Wakes the worker's poll; one byte into a fresh pipe never blocks.
            runCatching { Os.write(it, byteArrayOf(1), 0, 1) }
            runCatching { Os.close(it) }
        }
        var interrupted = false
        while (worker.isAlive) try { worker.join() } catch (_: InterruptedException) { interrupted = true }
        thread = null; wakeWriteFd = null
        if (interrupted) Thread.currentThread().interrupt()
    }

    @TargetApi(Build.VERSION_CODES.R)
    private object Api30 {
        fun shrinkPipe(fd: FileDescriptor, bytes: Int) {
            runCatching { Os.fcntlInt(fd, F_SETPIPE_SZ, bytes) }
        }
    }
}
