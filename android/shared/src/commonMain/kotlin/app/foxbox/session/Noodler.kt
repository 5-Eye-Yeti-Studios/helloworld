package app.foxbox.session

import app.foxbox.audio.Analysis
import app.foxbox.audio.Core
import app.foxbox.audio.Engine
import app.foxbox.audio.NoteSegmenter
import app.foxbox.audio.PitchTrack
import app.foxbox.audio.SR
import app.foxbox.audio.TakeAnalyzer
import app.foxbox.audio.locked
import app.foxbox.seq.Clip
import app.foxbox.seq.Theory
import app.foxbox.seq.Ticks
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.TimeSource

/**
 * Noodler, in the shared core (the iPhone app's; Android has its own with the same ears):
 * audio to MIDI. Sing or play one note at a time and it follows the pitch, note by note.
 *  - Capture: what you noodle becomes a clip on a block (in the project's scale unless snap is off).
 *  - Live: a melodic block plays as you sing (headphones, so it doesn't hear the block).
 *  - Forge: count in four steady beats, then sing an idea: the count sets the tempo, the idea the key
 *    and scale, and the idea becomes a clip. Nothing changes until it's kept.
 *
 * The app feeds the input with [feed] (any thread), calls [look] about every 10 ms off the main
 * thread while [active], and [finish] (slow: a careful listen-back) off the main thread after [stop].
 */
class Noodler(private val s: Session) {
    enum class Mode { CAPTURE, LIVE, FORGE }

    // settings (the app keeps them)
    var snap = true
    var sensitivity = -42f
    var confidence = 0.65f
    var settleMs = 60
    var stickCents = 70
    var shortestMs = 110
    /** 0 a bare melody, 1 runs and flourishes (see NoteSegmenter.Playing); the app sets the steps above to match. */
    var playing = 0
    var octave = 0
    /** Capture's grid: 0 off, 1 sixteenths, 2 eighths. */
    var quantize = 1
    /** The block it plays or writes to ("" = the melodic block in front). */
    var block = ""

    // the input, at the app's rate
    private val ring = FloatArray(16384)
    @Volatile private var write = 0
    fun feed(x: FloatArray, n: Int) = feedWith(n) { x[it] }
    fun feedWith(n: Int, get: (Int) -> Float) { var w = write; for (i in 0 until n) { ring[w] = get(i); w = (w + 1) and 16383 }; write = w }

    @Volatile var active = false; private set
    @Volatile var noteNow = -1; private set
    /** Forge: 0 counting in, 1 hearing the idea. */
    @Volatile var phase = 0; private set
    @Volatile var levelDb = -120f; private set
    @Volatile var peakDb = -120f; private set
    @Volatile var beatsLit = 0; private set
    @Volatile var countHint = ""; private set
    @Volatile var working = false; private set
    @Volatile var workProgress = 0f; private set
    val countBpm get() = if (beatMs > 0) 60000.0 / beatMs else 0.0
    var mode = Mode.CAPTURE; private set
    /** What the last [finish] said, for the screen. */
    var message = ""; private set

    /** What Forge made of the count and the idea. */
    class ForgeResult(val bpm: Int, val notes: List<Clip.Note>, val lengthTicks: Int, val cands: List<Pair<Int, Int>>,
                      val sung: Set<Int>, val sure: Boolean, val cents: Int, val engine: Engine)
    var result: ForgeResult? = null; private set

    private var clock = TimeSource.Monotonic.markNow()
    fun clockMs() = clock.elapsedNow().inWholeMicroseconds / 1000.0
    private var target: Engine = Core.gusts
    private val tracker = PitchTrack(2048)
    private val win = FloatArray(1024)
    private var cand = -1; private var candFrames = 0; private var cur = -1; private var silentFrames = 0
    private var envFloor = 0f; private var lastOnset = -1e9
    private var tx = 0.0; private var ty = 0.0
    private var rp = 0

    private val MAXF = 36000
    private val fT = DoubleArray(MAXF); private val fM = FloatArray(MAXF); private val fDb = FloatArray(MAXF)
    private var fN = 0
    private var take = FloatArray(0)
    private var takeN = 0
    private var takeStartMs = -1.0

    private class N(var note: Int, val startMs: Double, var endMs: Double, val vel: Float)
    private val notes = ArrayList<N>()
    private val onsets = ArrayList<Double>()
    private var beatMs = 0.0
    private var downbeatMs = 0.0
    private val KEY = 0x7E000000

    fun targetEngine(): Engine = if (block.isNotEmpty() && block in s.blockIds()) Core.engine(block) else s.melodic
    fun targetTitle() = targetEngine().title

    /** The notes caught so far (newest last). */
    fun caught(): List<Int> = locked(notes) { notes.filter { it.endMs - it.startMs > 40 || it === notes.last() }.map { it.note } }

    /** For the iPhone screens: "capture", "live" or "forge". */
    fun startNamed(name: String) = start(when (name) { "live" -> Mode.LIVE; "forge" -> Mode.FORGE; else -> Mode.CAPTURE })
    val isLive get() = mode == Mode.LIVE
    fun start(m: Mode) {
        if (active) return
        mode = m; target = targetEngine(); result = null; message = ""
        locked(notes) { notes.clear() }; onsets.clear(); phase = 0; beatMs = 0.0; downbeatMs = 0.0
        beatsLit = 0; countHint = ""; levelDb = -120f; peakDb = -120f; fN = 0
        cand = -1; candFrames = 0; cur = -1; silentFrames = 0; envFloor = 0f; lastOnset = -1e9; tx = 0.0; ty = 0.0
        if (m != Mode.LIVE && take.isEmpty()) take = FloatArray((SR / 2) * 120)
        takeN = 0; takeStartMs = -1.0; rp = write
        clock = TimeSource.Monotonic.markNow()
        active = true
        when (m) {
            Mode.CAPTURE -> s.host.message("Noodler is listening: sing or play your idea, one note at a time. Tap NOODLE again to finish.")
            Mode.LIVE -> s.host.message("Noodler live: ${target.title} follows your voice. Tap NOODLE to stop.")
            Mode.FORGE -> {}
        }
    }
    /** Stop and throw away what was heard. */
    fun cancel() { if (!active) return; active = false; if (cur >= 0 && mode == Mode.LIVE) s.noteOff(target, KEY); cur = -1; noteNow = -1 }
    /** Stop listening; then call [finish] (except Live). */
    fun stop(): Boolean {
        if (!active) return false
        active = false
        if (cur >= 0) noteOff(cur, clockMs()); cur = -1; noteNow = -1
        if (mode == Mode.LIVE) { s.host.message("Noodler stopped"); return false }
        working = true; workProgress = 0f
        return true
    }

    /** One look at the newest ~43 ms of input. */
    fun look() {
        if (!active) return
        val now = clockMs()
        val w = write
        for (i in 0 until 1024) { val a = ring[(w - 2048 + i * 2) and 16383]; val b = ring[(w - 2047 + i * 2) and 16383]; win[i] = (a + b) * 0.5f }
        var e = 0f; for (v in win) e += v * v
        val rms = sqrt(e / win.size)
        val db = if (rms > 1e-6f) 20f * log10(rms) else -120f
        levelDb = db; if (db > peakDb) peakDb = db
        if (mode != Mode.LIVE && (mode != Mode.FORGE || phase == 1)) {
            var avail = (w - rp) and 16383
            if (avail > 16000) { rp = (w - 16000) and 16383; avail = 16000 }
            if (takeStartMs < 0) takeStartMs = now - avail * 1000.0 / SR
            var k = takeN
            while (avail >= 2 && k < take.size) { take[k++] = (ring[rp] + ring[(rp + 1) and 16383]) * 0.5f; rp = (rp + 2) and 16383; avail -= 2 }
            takeN = k
        } else rp = w
        if (mode == Mode.FORGE && phase == 0) {
            if (db > sensitivity && db - envFloor > 9f && now - lastOnset > 160) { lastOnset = now; onsets += now; checkCount() }
            envFloor = if (db < envFloor) db else envFloor + (db - envFloor) * 0.04f
            if (phase == 0) return
        }
        val settleLooks = if (mode == Mode.LIVE) (settleMs / 20).coerceAtLeast(2) else (settleMs / 10).coerceAtLeast(2)
        var n = -1
        var raw = Float.NaN
        if (db > sensitivity) {
            val hz = tracker.detect(win, 0, 1024, SR / 2f, 60f, 1200f)
            if (hz > 0f && tracker.clarity > confidence) {
                raw = PitchTrack.midi(hz) + 12 * octave
                val f = raw - raw.roundToInt()
                tx = tx * 0.998 + cos(2 * PI * f); ty = ty * 0.998 + sin(2 * PI * f)
                val off = if (hypot(tx, ty) > 3.0) (atan2(ty, tx) / (2 * PI)).toFloat() else 0f
                val m = raw - off
                n = if (mode == Mode.FORGE || !snap) m.roundToInt() else PitchTrack.nearestInScale(m, s.scaleMask)
            }
        }
        // stamped at the middle of the ~43 ms it looked at, where the sound it heard actually was
            if (fN < MAXF) { fT[fN] = now - 1024 * 1000.0 / SR; fM[fN] = raw; fDb[fN] = db; fN++ }
        if (n >= 0 && n == cand) candFrames++ else { cand = n; candFrames = if (n >= 0) 1 else 0 }
        if (n >= 0) silentFrames = 0 else silentFrames++
        if (candFrames >= settleLooks && cand != cur) {
            if (cur >= 0) noteOff(cur, now)
            cur = cand
            noteOn(cur, now, ((db + 50f) / 40f).coerceIn(0.35f, 1f))
        } else if (cur >= 0 && silentFrames >= 6) { noteOff(cur, now); cur = -1 }
        noteNow = cur
    }

    private fun noteOn(note: Int, ms: Double, vel: Float) {
        if (mode == Mode.LIVE) s.noteOn(target, KEY, note, vel) else locked(notes) { notes += N(note, ms, ms + 50, vel) }
    }
    private fun noteOff(note: Int, ms: Double) {
        if (mode == Mode.LIVE) s.noteOff(target, KEY) else locked(notes) { notes.lastOrNull { it.note == note }?.endMs = ms }
    }

    private fun checkCount() {
        val o = onsets
        var run = 1
        if (o.size >= 2) {
            val g0 = o[o.size - 1] - o[o.size - 2]
            if (g0 in 250.0..1600.0) {
                run = 2
                var i = o.size - 2
                while (run < 4 && i >= 1) { val g = o[i] - o[i - 1]; if (abs(g - g0) < g0 * 0.18) { run++; i-- } else break }
            }
        }
        val prev = beatsLit
        countHint = if (prev >= 2 && run <= prev) "Not quite steady. Counting again from here." else ""
        beatsLit = run
        if (run >= 4) {
            val last = o.takeLast(4)
            val mean = (last[3] - last[0]) / 3.0
            beatMs = mean; downbeatMs = last[3] + mean; phase = 1; countHint = ""
        }
    }

    // ------------------------------------------------------------------ the listen-back

    /** The slow part, off the main thread. Capture adds the clip (on the main thread); Forge leaves [result]. */
    fun finish() {
        try {
            if (mode == Mode.CAPTURE) finishCapture() else if (mode == Mode.FORGE) finishForge()
        } catch (e: Exception) { message = "Something went wrong working out the notes. Try again." }
        finally { working = false; s.host.changed() }
    }

    private fun clipNotes(startMs: Double, msPerTick: Double, grid: Int): Pair<List<Clip.Note>, Int> {
        val list = locked(notes) { notes.filter { it.endMs - it.startMs > 40 }.toList() }
        val out = ArrayList<Clip.Note>()
        for (nn in list) {
            var t = ((nn.startMs - startMs) / msPerTick).toInt()
            if (t < 0) continue
            if (grid > 1) t = (t / grid.toFloat()).roundToInt() * grid
            val d = maxOf(Ticks.STEP / 2, ((nn.endMs - nn.startMs) / msPerTick).toInt())
            out += Clip.Note(t, d, nn.note.coerceIn(0, 127), nn.vel)
        }
        val end = out.maxOfOrNull { it.tick + it.dur } ?: Ticks.BAR
        val len = ((end + Ticks.BAR - 1) / Ticks.BAR).coerceAtLeast(1) * Ticks.BAR
        return out to len
    }

    private var lastCents = 0
    private fun settleNotes(fromMs: Double, mask: Int) {
        val r = if (takeN > SR) {
            val tr = TakeAnalyzer.track(take, takeN, SR / 2f, takeStartMs, sensitivity, confidence, octave) { workProgress = it * 0.95f }
            var st = 0; while (st < tr.n && tr.t[st] < fromMs) st++
            NoteSegmenter.segment(tr.t.copyOfRange(st, tr.n), tr.m.copyOfRange(st, tr.n), tr.db.copyOfRange(st, tr.n), tr.n - st, mask,
                minMs = shortestMs.toDouble(), settleMs = settleMs.toDouble(), stick = stickCents / 100f,
                median = NoteSegmenter.Playing.entries[playing].median, vibratoMax = NoteSegmenter.Playing.entries[playing].vibratoMax)
        } else {
            val n = fN
            var st = 0; while (st < n && fT[st] < fromMs) st++
            NoteSegmenter.segment(fT.copyOfRange(st, n), fM.copyOfRange(st, n), fDb.copyOfRange(st, n), n - st, mask,
                minMs = shortestMs.toDouble(), settleMs = settleMs.toDouble(), stick = stickCents / 100f,
                median = NoteSegmenter.Playing.entries[playing].median, vibratoMax = NoteSegmenter.Playing.entries[playing].vibratoMax)
        }
        workProgress = 1f
        lastCents = r.cents
        locked(notes) { notes.clear(); for (x in r.notes) notes += N(x.note, x.startMs, x.endMs, x.vel) }
    }
    private fun tunedWords() = when {
        lastCents <= -8 -> " You were about ${-lastCents} cents flat, so it was tuned up to fit."
        lastCents >= 8 -> " You were about $lastCents cents sharp, so it was tuned down to fit."
        else -> ""
    }

    fun nothingHeard(): String {
        val pk = peakDb
        return when {
            pk < -90f -> "The input was silent the whole time. Check that Leshy Groove Studio may use the microphone."
            pk < sensitivity -> "The loudest sound was ${pk.toInt()} dB, but Noodler only listens above ${sensitivity.toInt()} dB. Sing closer, or lower the threshold."
            else -> "It heard sound but no clear notes. Sing or play one note at a time, held steady, without chords or lots of noise."
        }
    }

    private fun finishCapture() {
        settleNotes(0.0, if (snap) s.scaleMask else 0)
        val list = locked(notes) { notes.toList() }
        if (list.isEmpty()) { message = "Didn't catch any notes. " + nothingHeard(); s.host.message(message); return }
        val tuned = tunedWords()
        val msPerTick = 60000.0 / s.bpm / Ticks.PPQ
        val grid = when (quantize) { 1 -> Ticks.STEP; 2 -> Ticks.STEP * 2; else -> 1 }
        val (cn, len) = clipNotes(list.first().startMs - 20.0, msPerTick, grid)
        val e = target
        s.host.onMain {
            val c = s.addNoodleClip(e, cn, len)
            message = if (c != null) "Caught ${cn.size} notes. They're in the clip \"${c.name}\" on ${e.title}.$tuned"
                else "Caught ${cn.size} notes, but ${e.title} has no room for another clip. Delete one and try again."
            s.host.message(message)
        }
    }

    private fun finishForge() {
        if (phase == 0 || beatMs <= 0.0) { message = "The count didn't land. Tap 4 steady beats first, then your idea."; return }
        settleNotes(downbeatMs - beatMs * 0.5, 0)
        val all = locked(notes) { notes.toList() }
        if (all.isEmpty()) { message = "Got the beat, but no notes after it. " + nothingHeard(); return }
        val bpm = (60000.0 / beatMs).roundToInt().coerceIn(40, 220)
        val chroma = DoubleArray(12)
        for (nn in all) chroma[pc(nn.note)] += (nn.endMs - nn.startMs).coerceAtLeast(60.0)
        val (root, minor, conf) = Analysis.key(chroma)
        val scale = Theory.SCALES.indexOfFirst { it.name == if (minor) "Minor" else "Major" }.coerceAtLeast(0)
        val barMs = beatMs * 4
        var startMs = downbeatMs
        while (all.first().startMs - startMs > barMs - beatMs * 0.25) startMs += barMs
        val (cn, len) = clipNotes(startMs, 60000.0 / bpm / Ticks.PPQ, Ticks.STEP)
        val share = DoubleArray(12); for (nn in all) share[pc(nn.note)] += nn.endMs - nn.startMs
        val tot = share.sum().coerceAtLeast(1.0)
        val sung = (0 until 12).filter { share[it] / tot >= 0.06 }.toSet().ifEmpty { all.map { pc(it.note) }.toSet() }
        val sure = sung.size >= 7 && conf >= 0.3f
        val fitsAll = { r: Int, si: Int -> sung.all { p -> Theory.SCALES[si].steps.any { (r + it) % 12 == p } } }
        val cands = ((if (fitsAll(root, scale)) listOf(root to scale) else emptyList()) + candidates(all)).distinct()
        result = ForgeResult(bpm, cn, len, cands, sung, sure && cands.firstOrNull() == (root to scale), lastCents, target)
    }
    private fun pc(n: Int) = ((n % 12) + 12) % 12

    private fun candidates(list: List<N>): List<Pair<Int, Int>> {
        val dur = DoubleArray(12)
        for (nn in list) dur[pc(nn.note)] += (nn.endMs - nn.startMs).coerceAtLeast(60.0)
        val total = dur.sum().coerceAtLeast(1.0)
        val sung = (0 until 12).filter { dur[it] / total >= 0.06 }
        val firstPc = list.firstOrNull()?.let { pc(it.note) } ?: -1
        val lastPc = list.lastOrNull()?.let { pc(it.note) } ?: -1
        class C(val root: Int, val si: Int, val miss: Double, val score: Double)
        val out = ArrayList<C>()
        for ((si, sc) in Theory.SCALES.withIndex()) for (root in 0 until 12) {
            val pcs = sc.steps.map { (root + it) % 12 }.toSet()
            val miss = sung.filter { it !in pcs }.sumOf { dur[it] } / total
            var score = 0.0
            if (root in sung) score += 2.0
            if (root == firstPc) score += 1.0
            if (root == lastPc) score += 1.5
            score += dur[(root + 7) % 12] / total + dur[root] / total * 1.5
            score -= si * 0.12
            score -= (sc.steps.size - sung.size) * 0.05
            out += C(root, si, miss, score)
        }
        val fits = out.filter { it.miss < 1e-9 }.sortedByDescending { it.score }
        val near = out.filter { it.miss >= 1e-9 }.sortedWith(compareBy<C> { (it.miss * 20).roundToInt() }.thenByDescending { it.score })
        return (fits.take(14) + near.take((10 - fits.size.coerceAtMost(14)).coerceAtLeast(0))).map { it.root to it.si }
    }

    // ------------------------------------------------------------------ for the screen
    fun resultBpm() = result?.bpm ?: 0
    fun resultCents() = result?.cents ?: 0
    fun resultSure() = result?.sure ?: false
    fun resultNoteCount() = result?.notes?.size ?: 0
    fun resultCandCount() = result?.cands?.size ?: 0
    fun resultCandName(i: Int): String = result?.cands?.getOrNull(i)?.let { (r, si) -> Theory.noteName(r) + " " + Theory.SCALES[si].name } ?: ""
    /** The scale's notes, with the ones that were sung marked. */
    fun resultCandNotes(i: Int): String {
        val r = result ?: return ""
        val (root, si) = r.cands.getOrNull(i) ?: return ""
        return Theory.SCALES[si].steps.joinToString(" ") { st -> val p = (root + st) % 12; Theory.noteName(p) + if (p in r.sung) "•" else "" }
    }
    /** The idea's notes as tick/dur/note triples, for playing it back. */
    fun resultNotes(): List<Int> = result?.notes?.take(96)?.flatMap { listOf(it.tick, it.dur, it.note) } ?: emptyList()
    /** Keep it: set the tempo, the key and scale (the chosen candidate), and add the clip. */
    fun keep(cand: Int): String {
        val r = result ?: return ""
        val (root, si) = r.cands.getOrNull(cand) ?: (0 to 0)
        s.setBpm(r.bpm.toFloat())
        s.setKey(root = root, scale = si)
        val c = s.addNoodleClip(r.engine, r.notes, r.lengthTicks)
        return if (c != null) "Kept: ${r.bpm} BPM in ${Theory.noteName(root)} ${Theory.SCALES[si].name}, and the idea is the clip \"${c.name}\" on ${r.engine.title}."
            else "Set ${r.bpm} BPM in ${Theory.noteName(root)} ${Theory.SCALES[si].name}, but ${r.engine.title} has no room for another clip."
    }
}
