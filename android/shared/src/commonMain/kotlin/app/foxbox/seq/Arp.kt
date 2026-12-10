package app.foxbox.seq

import kotlin.concurrent.Volatile

import app.foxbox.audio.Core
import app.foxbox.audio.Math
import app.foxbox.audio.Engine
import app.foxbox.audio.SRF
import app.foxbox.json.JSONObject

/**
 * The arpeggiator a melodic block carries. While it's on, the notes you hold (a tapped chord, strings on the
 * strum pad, note tiles, MIDI keys) don't sound straight away: the arp plays them one after another on the
 * beat, in the pattern, rate and octave range you choose. With Hold on, the last chord keeps going after you
 * let go, until you play a new one.
 *
 * It runs on the audio thread: [press] / [release] arrive via Audio.post, [advance] once per audio block.
 * It follows the transport when that's playing and keeps its own clock at the same tempo when it isn't.
 * The notes it plays are recorded into clips like any other.
 */
class Arp(private val engine: Engine) {
    /** On or off; safe to set from any thread (the audio thread catches up at its next block). */
    @Volatile var on = false
    /** Index into [MODES]. */
    @Volatile var mode = 0
    /** Index into [RATES]. */
    @Volatile var rate = 3
    /** How many octaves the pattern climbs (1–4). */
    @Volatile var octaves = 1
    /** How long each note sounds, as a share of a step (0.1–1). */
    @Volatile var gate = 0.6f
    /** Keep the last chord going after you let go; the next one you play replaces it. */
    @Volatile var hold = false

    // held notes in the order they were played (audio thread only)
    private val keys = IntArray(MAX); private val notes = IntArray(MAX); private val vels = FloatArray(MAX)
    private val down = BooleanArray(MAX)
    private var count = 0
    // the pattern, built at each step
    private val order = IntArray(MAX); private val seqNote = IntArray(MAX * 4); private val seqVel = FloatArray(MAX * 4)
    private var stepN = 0L
    private var lastRand = -1
    private var rng = 0x2545F491
    // what's sounding
    private val sounding = IntArray(MAX); private var soundCount = 0
    private var gateLeft = 0f
    private var lastIdx = Long.MIN_VALUE
    private var freeTick = 0.0
    private var kick = false
    // what the audio thread last acted on, so settings changed from the UI are caught up here
    private var running = false
    private var holding = false

    /** Audio thread: catch up with [on] and [hold] as the UI last set them. */
    private fun sync() {
        if (running != on) {
            running = on
            silence(); count = 0; stepN = 0; lastIdx = Long.MIN_VALUE; kick = false
        }
        if (holding != hold) {
            holding = hold
            // Hold off: notes no longer held down let go
            if (!holding) { var k = 0; while (k < count) { if (!down[k]) removeAt(k) else k++ }; if (count == 0) silence() }
        }
    }

    /** Audio thread: a note to play. Returns false (and does nothing) if the arp is off. */
    fun press(key: Int, note: Int, vel: Float): Boolean {
        sync()
        if (!running) return false
        // with Hold on, the first key of a new chord (nothing held down) clears the latched one
        if (hold && !anyDown()) count = 0
        val i = find(key)
        if (i >= 0) { notes[i] = note; vels[i] = vel; down[i] = true; return true }
        if (count >= MAX) return true
        val wasEmpty = count == 0
        keys[count] = key; notes[count] = note; vels[count] = vel; down[count] = true; count++
        if (wasEmpty) { stepN = 0; lastRand = -1; kick = true }
        return true
    }

    /** Audio thread: a note let go. Returns false if the arp didn't have it (so the block should hear the release). */
    fun release(key: Int): Boolean {
        sync()
        val i = find(key)
        if (i < 0) return false
        if (holding) { down[i] = false; return true }
        removeAt(i)
        if (count == 0) silence()
        return true
    }

    /** Audio thread: let go of everything, held or latched (Drop). */
    fun drop() { sync(); count = 0; silence() }

    private fun find(key: Int): Int { for (k in 0 until count) if (keys[k] == key) return k; return -1 }
    private fun anyDown(): Boolean { for (k in 0 until count) if (down[k]) return true; return false }

    private fun removeAt(i: Int) {
        for (k in i until count - 1) { keys[k] = keys[k + 1]; notes[k] = notes[k + 1]; vels[k] = vels[k + 1]; down[k] = down[k + 1] }
        count--
    }

    /** Once per audio block, before the block renders. */
    fun advance(n: Int) {
        if (!running && !on) return
        sync()
        if (!running) return
        if (soundCount > 0) { gateLeft -= n; if (gateLeft <= 0f) silence() }
        val t = Core.transport
        val stepT = RATE_TICKS[rate.coerceIn(0, RATE_TICKS.size - 1)]
        val dt = n * t.bpm * Ticks.PPQ / 60.0 / SRF
        val t0: Double
        if (t.playing) { t0 = t.blockStartTick; freeTick = t0 + dt } else { t0 = freeTick; freeTick += dt }
        if (count == 0) { kick = false; return }
        val t1 = t0 + dt
        val idx = kotlin.math.floor(t1 / stepT).toLong()
        if (kick) {
            // the first note of a new chord sounds at once; the beat takes over from the next grid line,
            // skipping one that's too close to give a proper step
            kick = false; fire(stepT)
            lastIdx = if (t1 / stepT - idx > 0.65) idx + 1 else idx
            return
        }
        if (idx != lastIdx) { lastIdx = idx; fire(stepT) }
    }

    private fun fire(stepT: Double) {
        silence()
        val len = build()
        if (len == 0) return
        val m = MODES[mode.coerceIn(0, MODES.size - 1)]
        val step = stepN++
        val stepFrames = (stepT * 60.0 / Core.transport.bpm / Ticks.PPQ * SRF).toFloat()
        gateLeft = stepFrames * gate.coerceIn(0.1f, 1f) * (if (gate >= 0.99f) 1.02f else 1f)
        if (m == "Chord") {
            // the whole chord on every step (its top octave only climbs when Octaves > 1)
            val oct = (step % octaves.coerceIn(1, 4)).toInt()
            for (k in 0 until count) sound(notes[k] + 12 * oct, vels[k], k)
            return
        }
        val i = when (m) {
            "Down" -> len - 1 - (step % len).toInt()
            "Up & Down" -> { val p = maxOf(1, 2 * len - 2); val k = (step % p).toInt(); if (k < len) k else p - k }
            "Random" -> {
                rng = rng xor (rng shl 13); rng = rng xor (rng ushr 17); rng = rng xor (rng shl 5)
                var r = Math.floorMod(rng, len)
                if (len > 1 && r == lastRand) r = (r + 1) % len
                lastRand = r; r
            }
            else -> (step % len).toInt()   // Up, As Played
        }
        sound(seqNote[i], seqVel[i], 0)
    }

    /** Lays out the pattern: the held notes (low to high, or as played) through each octave. */
    private fun build(): Int {
        for (k in 0 until count) order[k] = k
        if (MODES[mode.coerceIn(0, MODES.size - 1)] != "As Played") {
            // insertion sort by pitch (a few notes, no allocation)
            for (a in 1 until count) { val v = order[a]; var b = a - 1; while (b >= 0 && notes[order[b]] > notes[v]) { order[b + 1] = order[b]; b-- }; order[b + 1] = v }
        }
        var len = 0
        for (o in 0 until octaves.coerceIn(1, 4)) for (k in 0 until count) {
            val n = notes[order[k]] + 12 * o
            if (n > 120) continue
            seqNote[len] = n; seqVel[len] = vels[order[k]]; len++
        }
        return len
    }

    private fun sound(note: Int, vel: Float, slot: Int) {
        val key = KEY + slot
        engine.noteOn(key, note, vel); Core.transport.recNoteOn(engine, key, note, vel)
        sounding[soundCount++] = key
    }

    private fun silence() {
        for (k in 0 until soundCount) { engine.noteOff(sounding[k]); Core.transport.recNoteOff(engine, sounding[k]) }
        soundCount = 0
    }

    fun save(o: JSONObject) {
        o.put("arp", JSONObject().apply { put("on", on); put("mode", mode); put("rate", rate); put("oct", octaves); put("gate", gate.toDouble()); put("hold", hold) })
    }
    /** Settings from a saved project (any thread). Off unless the project had it on. */
    fun load(o: JSONObject?) {
        val a = o?.optJSONObject("arp")
        mode = a?.optInt("mode", 0) ?: 0; rate = a?.optInt("rate", 3) ?: 3; octaves = a?.optInt("oct", 1) ?: 1
        gate = a?.optDouble("gate", 0.6)?.toFloat() ?: 0.6f; hold = a?.optBoolean("hold", false) ?: false
        on = a?.optBoolean("on", false) == true
    }

    companion object {
        const val MAX = 16
        const val KEY = 0x7FFF0300
        val MODES = listOf("Up", "Down", "Up & Down", "Random", "As Played", "Chord")
        val RATES = listOf("1/4", "1/8", "1/8 triplet", "1/16", "1/16 triplet", "1/32")
        private val RATE_TICKS = doubleArrayOf(Ticks.PPQ.toDouble(), Ticks.PPQ / 2.0, Ticks.PPQ / 3.0, Ticks.PPQ / 4.0, Ticks.PPQ / 6.0, Ticks.PPQ / 8.0)
    }
}
