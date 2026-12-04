package com.phage.ti2

import android.os.Process
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One step: a scale degree (0..7, relative to the chord the line follows), accent and slide. */
class Step(var on: Boolean = false, var degree: Int = 0, var accent: Boolean = false, var slide: Boolean = false) {
    fun set(o: Step) { on = o.on; degree = o.degree; accent = o.accent; slide = o.slide }
}

/** A named sequence of up to 64 steps. Sequences are saved on their own, not inside presets. */
class Sequence(var name: String = "New Sequence") {
    val steps = Array(64) { Step() }
    var length = 16            // 16, 32, 48 or 64
    var bpm = 120f
    var gate = 0.55f           // fraction of a step
    var rate = 0               // 0 = 1/16, 1 = 1/8, 2 = 1/4
    var octave = 0             // -2..2
    var chordDegree = 0        // the chord (I..VII) the line is built on

    fun toJson(): JSONObject {
        val a = JSONArray()
        steps.forEach { a.put(JSONArray(listOf(it.on, it.degree, it.accent, it.slide))) }
        return JSONObject().put("name", name).put("len", length).put("bpm", bpm.toDouble()).put("gate", gate.toDouble())
            .put("rate", rate).put("oct", octave).put("chord", chordDegree).put("steps", a)
    }

    fun copyFrom(o: Sequence) {
        name = o.name; length = o.length; bpm = o.bpm; gate = o.gate; rate = o.rate; octave = o.octave; chordDegree = o.chordDegree
        for (i in steps.indices) steps[i].set(o.steps[i])
    }

    fun clear() = steps.forEach { it.on = false; it.accent = false; it.slide = false }

    fun noteFor(degree: Int) = Theory.degree(Key.scale, Key.root, Key.base + octave * 12, chordDegree + degree)

    companion object {
        val RATES = listOf("1/16", "1/8", "1/4")

        fun from(o: JSONObject) = Sequence(o.optString("name", "Sequence")).apply {
            length = (o.optInt("len", 16) / 16 * 16).coerceIn(16, 64)
            bpm = o.optDouble("bpm", 120.0).toFloat()
            gate = o.optDouble("gate", 0.55).toFloat()
            rate = o.optInt("rate", 0).coerceIn(0, 2)
            octave = o.optInt("oct", 0).coerceIn(-2, 2)
            chordDegree = o.optInt("chord", 0).coerceIn(0, 6)
            val a = o.optJSONArray("steps")
            if (a != null) for (i in 0 until minOf(64, a.length())) a.getJSONArray(i).let {
                steps[i].on = it.getBoolean(0); steps[i].degree = it.getInt(1); steps[i].accent = it.getBoolean(2); steps[i].slide = it.getBoolean(3)
            }
        }

        /** A friendly starting line. */
        fun demo(): Sequence = Sequence("Demo").apply {
            val line = intArrayOf(0, -1, 2, 0, 4, -1, 2, 7, 0, -1, 2, 4, 5, 4, 2, -1)
            for (i in 0 until 16) steps[i].let { it.on = line[i] >= 0; it.degree = maxOf(0, line[i]); it.accent = i % 4 == 0 }
        }
    }
}

/** Sequences saved in the user's folder: Android/data/com.phage.ti2/files/Sequences. */
object SequenceStore {
    fun dir(): File = File(Engine.app.getExternalFilesDir(null) ?: Engine.app.filesDir, "Sequences").apply { mkdirs() }
    private fun safe(n: String) = n.trim().replace(Regex("[^A-Za-z0-9 _+#~.-]"), "_").ifEmpty { "Sequence" }
    fun names(): List<String> = dir().listFiles()?.filter { it.name.endsWith(".json") }?.map { it.nameWithoutExtension }?.sortedBy { it.lowercase() } ?: emptyList()
    fun save(s: Sequence) { File(dir(), safe(s.name) + ".json").writeText(s.toJson().toString()) }
    fun load(name: String): Sequence? = try { Sequence.from(JSONObject(File(dir(), safe(name) + ".json").readText())) } catch (_: Exception) { null }
    fun delete(name: String) { File(dir(), safe(name) + ".json").delete() }
    fun rename(old: String, s: Sequence) { File(dir(), safe(old) + ".json").delete(); save(s) }
    fun exists(name: String) = File(dir(), safe(name) + ".json").exists()
}

/**
 * Plays the current sequence to the Virus. Notes are timestamped a little ahead so
 * Android's MIDI scheduler delivers them on time even if this thread wakes late.
 */
object Sequencer {
    val seq = Sequence.demo()
    @Volatile var playing = false
        private set
    @Volatile var currentStep = -1
    var sendClock = true
    val listeners = ArrayList<() -> Unit>()
    private var thread: Thread? = null
    private val held = ArrayList<Pair<Int, Long>>() // note, off time

    fun start() {
        if (playing) return
        playing = true
        thread = Thread({ run() }, "sequencer").apply { start() }
        notifyUi()
    }

    fun stop() {
        playing = false
        thread?.join(300)
        thread = null
        // Note-ons can still be waiting up to the look-ahead (30 ms) in the send queue, so the
        // note-offs are timed after them; sending them "now" left those notes hanging.
        val after = System.nanoTime() + 45_000_000L
        synchronized(held) { held.forEach { Engine.noteOff(it.first, after); Engine.fireNote(it.first, 0, false, false) }; held.clear() }
        if (sendClock) Engine.send(byteArrayOf(0xFC.toByte()))
        currentStep = -1
        notifyUi()
    }

    fun toggle() { if (playing) stop() else start() }

    private fun notifyUi() { Engine.main.post { listeners.toList().forEach { it() } } }

    private fun ms(at: Long) = ((at - System.nanoTime()) / 1_000_000).coerceAtLeast(0)

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val lookahead = 30_000_000L
        var t = System.nanoTime() + lookahead
        var step = 0
        if (sendClock) Engine.send(byteArrayOf(0xFA.toByte()), t)
        var nextClock = t
        while (playing) {
            val s = seq
            val sixteenth = (60_000_000_000.0 / s.bpm / 4).toLong()
            val stepNs = sixteenth shl s.rate
            val len = s.length
            val i = step % len
            val at = t
            while (playing && System.nanoTime() < at - lookahead) {
                val now = System.nanoTime()
                while (sendClock && nextClock <= now + lookahead) {
                    Engine.send(byteArrayOf(0xF8.toByte()), nextClock)
                    nextClock += sixteenth / 6
                }
                flushOffs(now + lookahead)
                Thread.sleep(1)
            }
            if (!playing) break
            val st = s.steps[i]
            if (st.on) {
                val n = s.noteFor(st.degree).coerceIn(0, 127)
                val vel = if (st.accent) 127 else 92
                // a slide starts the next note before this one ends (legato on the Virus)
                val gate = if (st.slide) 1.05f else s.gate
                val offAt = at + (stepNs * gate).toLong()
                synchronized(held) {
                    // retriggering the same pitch: end the old note first
                    val it = held.iterator()
                    while (it.hasNext()) { val (hn, _) = it.next(); if (hn == n) { Engine.noteOff(hn, at - 1); Engine.main.post { Engine.fireNote(hn, 0, false, false) }; it.remove() } }
                    held.add(n to offAt)
                }
                Engine.noteOn(n, vel, at)
                Engine.main.postDelayed({ Engine.fireNote(n, vel, true, false) }, ms(at))
            }
            Engine.main.postDelayed({ if (playing) { currentStep = i; listeners.toList().forEach { it() } } }, ms(at))
            t += stepNs
            step++
        }
    }

    private fun flushOffs(until: Long) {
        synchronized(held) {
            val it = held.iterator()
            while (it.hasNext()) {
                val (n, off) = it.next()
                if (off <= until) {
                    Engine.noteOff(n, off)
                    Engine.main.postDelayed({ Engine.fireNote(n, 0, false, false) }, ms(off))
                    it.remove()
                }
            }
        }
    }
}
