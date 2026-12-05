package app.foxbox.seq

import app.foxbox.audio.Math
import kotlin.concurrent.Volatile

import app.foxbox.audio.Core
import app.foxbox.audio.Engine
import app.foxbox.audio.Fmt
import app.foxbox.audio.Params
import app.foxbox.audio.SRF
import app.foxbox.json.JSONArray
import app.foxbox.json.JSONObject

/**
 * A step note sequencer (16, 32, 48 or 64 steps of 16th notes) that any melodic block can carry. Steps are scale
 * degrees relative to the chord you tap, so lines follow your chords.
 * Runs on the audio thread (onStep from the transport, advance per block).
 */
class NoteSeq(private val engine: Engine, p: Params, defaultOctave: Int = 0, defaultOn: Boolean = false) {
    init { p.section("Step Sequencer") }
    val enabled = p.toggle("seqOn", "Step Sequencer", defaultOn)
    /** Keep running when you leave the Studio for Clibbins. */
    val latch = p.toggle("seqLatch", "Seq Latch")
    val length = p.num("seqSteps", "Steps", Loop.BAR.toFloat(), Loop.MAX.toFloat(), 16f, step = Loop.BAR.toFloat())
    /** Changes the loop length; bars that come in empty start as a copy of the bar before. */
    fun setLength(n: Int) {
        val old = length.value.toInt(); val nn = Loop.snap(n)
        length.set(nn.toFloat())
        var b = (old + Loop.BAR - 1) / Loop.BAR * Loop.BAR
        while (b < nn && b + Loop.BAR <= Loop.MAX) {
            if (b >= Loop.BAR && (b until b + Loop.BAR).none { steps[it].on }) for (k in 0 until Loop.BAR) steps[b - Loop.BAR + k].let { f -> steps[b + k].on = f.on; steps[b + k].degree = f.degree; steps[b + k].accent = f.accent; steps[b + k].slide = f.slide }
            b += Loop.BAR
        }
    }
    /** Kept so old projects load; every step is a 16th note now. */
    val rate = p.choice("seqRate", "Rate", listOf("1/16"), 0)
    val gate = p.num("seqGate", "Gate Length", 0.1f, 1f, 0.55f, Fmt.PCT)
    val octave = p.num("seqOct", "Seq Octave", -2f, 2f, defaultOctave.toFloat(), step = 1f)

    class Step(var on: Boolean = false, var degree: Int = 0, var accent: Boolean = false, var slide: Boolean = false)
    val steps = Array(Loop.MAX) { Step() }
    @Volatile var playStep = -1
    /** Degree of the chord the sequence is built on (set by tapping a chord). */
    @Volatile var chordDegree = 0
    var defaultLine: IntArray? = null

    private var gateLeft = -1f
    private var playing = false

    fun noteFor(degree: Int) = Theory.degree(scale, root, 48 + octave.value.toInt() * 12, chordDegree + degree)

    fun onStep(step: Long) {
        if (!enabled.on) { playStep = -1; return }
        val div = 1   // every step is a 16th note
        if (step % div != 0L) return
        val len = length.value.toInt().coerceIn(1, Loop.MAX)
        val i = ((step / div) % len).toInt()
        playStep = i
        val st = steps[i]
        if (!st.on) return
        val prev = steps[Math.floorMod(i - 1, len)]
        val legato = prev.on && prev.slide && playing
        val n = noteFor(st.degree)
        val vel = if (st.accent) 1f else 0.72f
        val stepFrames = SRF * 60f / Core.transport.bpm / 4f * div
        // Slides start the new note before releasing the old one (legato on mono blocks).
        engine.noteOn(KEY_A + (i and 1), n, vel)
        Core.transport.recNoteOn(engine, KEY_A + (i and 1), n, vel)
        if (playing) {
            val old = KEY_A + ((i + 1) and 1)
            engine.noteOff(old); Core.transport.recNoteOff(engine, old)
        }
        playing = true
        gateLeft = stepFrames * (if (st.slide) 1.05f else gate.value)
        if (legato) gateLeft = maxOf(gateLeft, stepFrames * 0.5f)
    }

    /** Called once per audio block. */
    fun advance(n: Int) {
        if (!playing) return
        if (!Core.transport.playing) { release(); return }
        gateLeft -= n
        if (gateLeft <= 0f) release()
    }

    private fun release() {
        for (k in 0..1) { engine.noteOff(KEY_A + k); Core.transport.recNoteOff(engine, KEY_A + k) }
        playing = false; gateLeft = -1f
    }

    fun clear() = steps.forEach { it.on = false; it.accent = false; it.slide = false }

    fun save(o: JSONObject) {
        o.put("seq", JSONArray().apply { steps.forEach { put(JSONArray(listOf(it.on, it.degree, it.accent, it.slide))) } })
    }
    fun load(o: JSONObject?) {
        val a = o?.optJSONArray("seq") ?: o?.optJSONArray("steps")
        if (a == null) {
            clear()
            defaultLine?.let { line -> for (i in 0 until 16) steps[i].let { it.on = line[i] >= 0; it.degree = maxOf(0, line[i]); it.accent = i % 4 == 0 } }
            return
        }
        clear()
        for (i in 0 until minOf(Loop.MAX, a.length())) a.getJSONArray(i).let { steps[i].on = it.getBoolean(0); steps[i].degree = it.getInt(1); steps[i].accent = it.getBoolean(2); steps[i].slide = it.getBoolean(3) }
    }

    companion object {
        const val KEY_A = 0x7FFF0100
        /** Key for every sequencer (set by the Studio when the key changes). */
        @Volatile var scale: Theory.Scale = Theory.SCALES[1]
        @Volatile var root = 0
    }
}
