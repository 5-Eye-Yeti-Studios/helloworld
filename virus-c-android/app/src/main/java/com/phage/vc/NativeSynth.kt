package com.phage.vc

import android.net.Uri
import android.os.Process
import android.os.SystemClock
import java.io.File
import java.util.concurrent.DelayQueue
import java.util.concurrent.Delayed
import java.util.concurrent.TimeUnit

/**
 * The emulated Virus A/B/C (gearmulator, GPLv3), running inside the app.
 * Kotlin sends it MIDI (notes, controllers, parameter sysex, single dumps), it plays
 * through AAudio, and what it sends back (dumps, parameter changes) goes to [Engine].
 */
object NativeSynth {
    /** False on machines without the native library (unit tests on a PC). */
    val available: Boolean = try { System.loadLibrary("phagevc"); true } catch (_: Throwable) { false }

    @Volatile var ready = false
        private set
    @Volatile var booting = false
        private set
    var error = ""
        private set
    var model = ""
        private set
    var osVersion = ""
        private set

    @JvmStatic private external fun nInit(romPath: String): String
    @JvmStatic private external fun nModel(): String
    @JvmStatic private external fun nOsVersion(): String
    @JvmStatic external fun nStartAudio(rate: Int, bursts: Int, frames: Int, perf: Int, format: Int, deviceId: Int, exclusive: Boolean, dither: Boolean,
        headroom: Int, resampler: Int, pinFastCores: Boolean): Boolean
    /** Fast cores, raised priority and ADPF hints for the emulator's threads; returns what took (bits 1, 2, 4). */
    @JvmStatic external fun nBoost(): Int
    @JvmStatic external fun nStopAudio()
    @JvmStatic external fun nSetBufferBursts(bursts: Int): Int
    @JvmStatic private external fun nMidi(msg: ByteArray)
    @JvmStatic private external fun nReadMidiOut(): ByteArray?
    @JvmStatic external fun nRomBanks(): Int
    @JvmStatic external fun nPresetsPerBank(): Int
    @JvmStatic external fun nRomSingle(bank: Int, prog: Int): ByteArray?
    @JvmStatic external fun nSetGain(gain: Float)
    @JvmStatic external fun nSetDspClock(percent: Int): Boolean
    @JvmStatic external fun nStatus(): FloatArray
    @JvmStatic external fun nScope(out: FloatArray)

    // ---- the ROM ----
    fun romDir(): File = File(Engine.app.filesDir, "rom").apply { mkdirs() }
    /** The installed ROM keeps its own name: the loader tells a .bin ROM from a .mid OS update by it. */
    fun romFile(): File? = romDir().listFiles()?.firstOrNull { it.isFile }
    val hasRom get() = romFile() != null

    /** Copy a ROM the user picked into the app and boot it. */
    fun installRom(uri: Uri, displayName: String, done: (String) -> Unit) {
        Thread {
            val msg = try {
                val name = displayName.ifBlank { "virus.bin" }.replace(Regex("[^A-Za-z0-9._ -]"), "_")
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext != "bin" && ext != "mid") "Pick the Virus ROM (.bin) or OS update (.mid) file."
                else {
                    val tmp = File(romDir().parentFile, "rom_new").apply { deleteRecursively(); mkdirs() }
                    val f = File(tmp, name)
                    Engine.app.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
                    val old = romDir()
                    old.deleteRecursively()
                    tmp.renameTo(old)
                    bootNow()
                }
            } catch (e: Exception) { "Could not read that file: ${e.message}" }
            Engine.main.post { done(msg) }
        }.start()
    }

    /** Boot the installed ROM (in the background). */
    fun boot(done: ((String) -> Unit)? = null) {
        if (booting || !available) return
        Thread { val r = bootNow(); Engine.main.post { done?.invoke(r); Engine.fireStatus() } }.start()
    }

    @Synchronized private fun bootNow(): String {
        if (!available) { error = "The synth engine is not available on this device (it needs 64-bit ARM)."; return error }
        val rom = romFile() ?: run { error = "No ROM installed yet."; return error }
        booting = true; ready = false
        Engine.fireStatus()
        error = nInit(rom.absolutePath)
        booting = false
        if (error.isEmpty()) {
            model = nModel(); osVersion = nOsVersion()
            ready = true
            startThreads()
            Engine.audio.start()
            // put the sound that was being edited back into the synth
            // first time: start on the ROM's first sound; later: the sound being edited last time
            val first = !File(Engine.app.filesDir, "last_sound.syx").exists()
            Engine.main.postDelayed({
                val rp = if (first) romPreset(0, 0) else null
                if (rp != null) Engine.loadPatch(rp, true) else Engine.sendPatch()
            }, 1500)
        }
        Engine.fireStatus()
        return error
    }

    // ---- MIDI to the synth, on time ----
    /**
     * A message due at [at]. Messages due at the same time keep their order, except that
     * note-offs go before note-ons (so a repeated note never swallows its own restart).
     */
    private class Timed(val at: Long, val msg: ByteArray, val seq: Long) : Delayed {
        private val off = (msg[0].toInt() and 0xF0) == 0x80 || ((msg[0].toInt() and 0xF0) == 0x90 && msg.size > 2 && msg[2].toInt() == 0)
        override fun getDelay(unit: TimeUnit) = unit.convert(at - System.nanoTime(), TimeUnit.NANOSECONDS)
        override fun compareTo(other: Delayed): Int {
            val o = other as Timed
            if (at != o.at) return at.compareTo(o.at)
            if (off != o.off) return if (off) -1 else 1
            return seq.compareTo(o.seq)
        }
    }
    private val counter = java.util.concurrent.atomic.AtomicLong()
    private val queue = DelayQueue<Timed>()
    private var threads = false

    /** Send a message now, or at [timestampNanos] (System.nanoTime) for the sequencer. */
    fun send(msg: ByteArray, timestampNanos: Long = 0L) {
        if (!ready) return
        if (timestampNanos > System.nanoTime() + 500_000) queue.put(Timed(timestampNanos, msg, counter.incrementAndGet())) else nMidi(msg)
    }

    private fun startThreads() {
        if (threads) return
        threads = true
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            while (true) { val t = queue.take(); if (ready) nMidi(t.msg) }
        }, "synth-midi").apply { isDaemon = true }.start()
        Thread({
            while (true) {
                nReadMidiOut()?.let { split(it).forEach { m -> Engine.fromSynth(m) } }
                SystemClock.sleep(5)
            }
        }, "synth-out").apply { isDaemon = true }.start()
    }

    /** Split a byte stream into complete MIDI messages. */
    fun split(b: ByteArray): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        var i = 0
        while (i < b.size) {
            val s = b[i].toInt() and 0xff
            when {
                s == 0xF0 -> {
                    var j = i + 1
                    while (j < b.size && (b[j].toInt() and 0xff) != 0xF7) j++
                    out.add(b.copyOfRange(i, minOf(j + 1, b.size))); i = j + 1
                }
                s >= 0x80 -> {
                    val len = when (s and 0xf0) { 0xC0, 0xD0 -> 2; 0xF0 -> 1; else -> 3 }
                    out.add(b.copyOfRange(i, minOf(i + len, b.size))); i += len
                }
                else -> i++
            }
        }
        return out
    }

    // ---- ROM presets ----
    /** Name of a ROM single (the last 10 bytes of page B's name area). */
    fun romPreset(bank: Int, prog: Int): Patch? {
        if (!ready) return null
        val d = nRomSingle(bank, prog) ?: return null
        return Patch().also { it.setSingleData(d, 256) }
    }
}
