package app.foxbox.ios

import app.foxbox.kids.Instrument
import app.foxbox.kids.KidsSound
import app.foxbox.kids.KidsTake
import app.foxbox.kids.Shape
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.get
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy
import kotlin.math.ln
import kotlin.math.pow

/**
 * Little Eye Yeti on the iPhone: the same instruments as on Android ([KidsSound]), driven by
 * AVAudioEngine (KidsAudio.swift) and played from the SwiftUI screen. Pages: 0 synth, 1 drums,
 * 2 sampler. Settings and the recording are kept between launches.
 */
object IosKids {
    private var rate = 48000

    fun configure(sampleRate: Double) { rate = sampleRate.toInt(); KidsSound.init(rate); load() }

    /** Render `frames` into two (non-interleaved) channel buffers. Called on the audio thread. */
    fun render(left: CPointer<FloatVar>, right: CPointer<FloatVar>, frames: Int) {
        var done = 0
        while (done < frames) {
            val n = minOf(256, frames - done)
            KidsSound.render(n)
            val l = KidsSound.outL; val r = KidsSound.outR
            for (i in 0 until n) { left[done + i] = l[i]; right[done + i] = r[i] }
            done += n
        }
    }

    private fun inst(page: Int): Instrument = when (page) { 0 -> KidsSound.synth; 1 -> KidsSound.drums; else -> KidsSound.sampler }
    private fun shape(page: Int): Shape = if (page == 2) KidsSound.sampler.shape else KidsSound.synth.shape

    // ------------------------------------------------------------------ playing
    var root: Int get() = KidsSound.root; set(v) { KidsSound.root = ((v % 12) + 12) % 12 }
    fun noteName(): String = KidsSound.NOTE_NAMES[KidsSound.root]

    /** A key (0..7) goes down on a page: a note of the major scale (synth, sampler) or a drum. */
    fun keyDown(page: Int, finger: Int, i: Int) {
        val r = KidsSound.root; val m = KidsSound.MAJOR[i.coerceIn(0, 7)]
        when (page) {
            0 -> KidsSound.synth.noteOn(finger * 16 + i, 60 + r + m)
            1 -> KidsSound.drums.hit(i)
            else -> KidsSound.sampler.noteOn(finger * 16 + i, (if (r > 6) r - 12 else r) + m)
        }
    }
    fun keyUp(page: Int, finger: Int, i: Int) {
        if (page == 0) KidsSound.synth.noteOff(finger * 16 + i) else if (page == 2) KidsSound.sampler.noteOff(finger * 16 + i)
    }
    fun hits(page: Int): Int = inst(page).hits

    /** The silly-effects dot, -1..1 each way (0, 0 when let go). */
    fun setFx(page: Int, x: Float, y: Float) {
        for (p in 0..2) { val f = inst(p).fx; if (p == page) { f.x = x; f.y = y } else { f.x = 0f; f.y = 0f }; f.pitchMode = p != 0 }
    }

    var wave: Int get() = KidsSound.synth.wave; set(v) { KidsSound.synth.wave = v.coerceIn(0, 3) }
    fun filter(page: Int): Float = inst(page).filter
    fun setFilter(page: Int, v: Float) { inst(page).filter = v.coerceIn(0f, 1f) }
    fun filterEnv(page: Int): Boolean = inst(page).filterEnv
    fun toggleFilterEnv(page: Int) { inst(page).filterEnv = !inst(page).filterEnv }
    var drumPitch: Float get() = KidsSound.drums.pitch; set(v) { KidsSound.drums.pitch = v.coerceIn(0f, 1f) }

    // the envelope, as 0..1 handle positions (log scales, as on Android)
    private fun nLog(v: Float, lo: Float, hi: Float) = (ln(v / lo) / ln(hi / lo)).coerceIn(0f, 1f)
    private fun fromLog(n: Float, lo: Float, hi: Float) = lo * (hi / lo).pow(n.coerceIn(0f, 1f))
    fun attackN(page: Int) = nLog(shape(page).attack, Shape.A_MIN, Shape.A_MAX)
    fun decayN(page: Int) = nLog(shape(page).decay, Shape.D_MIN, Shape.D_MAX)
    fun sustain(page: Int) = shape(page).sustain
    fun releaseN(page: Int) = nLog(shape(page).release, Shape.R_MIN, Shape.R_MAX)
    fun setAttackN(page: Int, n: Float) { shape(page).attack = fromLog(n, Shape.A_MIN, Shape.A_MAX) }
    fun setDecayN(page: Int, n: Float) { shape(page).decay = fromLog(n, Shape.D_MIN, Shape.D_MAX) }
    fun setSustain(page: Int, v: Float) { shape(page).sustain = v }
    fun setReleaseN(page: Int, n: Float) { shape(page).release = fromLog(n, Shape.R_MIN, Shape.R_MAX) }

    var speaker: Boolean get() = KidsSound.speaker; set(v) { KidsSound.speaker = v }

    // ------------------------------------------------------------------ the sampler's recording
    fun peakCount(): Int = KidsSound.sampler.peaks.size
    fun peak(i: Int): Float = KidsSound.sampler.peaks.getOrElse(i) { 0f }

    fun tick(accent: Boolean) = KidsSound.tick(accent)
    private var take: KidsTake? = null
    private var scratch = FloatArray(4096)
    fun takeStart(micRate: Double) { take = KidsTake(micRate.toInt()) }
    /** Microphone samples as they arrive; true once the take has ended on its own. */
    fun takeFeed(p: CPointer<FloatVar>, n: Int): Boolean {
        val t = take ?: return true
        if (scratch.size < n) scratch = FloatArray(n)
        for (i in 0 until n) scratch[i] = p[i]
        return t.feed(scratch, n)
    }
    fun takeLevel(): Float = take?.level ?: 0f
    fun takeSeconds(): Float = take?.seconds ?: 0f
    /** Ends the take: true if something was heard (it's now on the keys, and kept). */
    fun takeFinish(micRate: Double): Boolean {
        val t = take ?: return false; take = null
        var d = t.result() ?: return false
        // recorded at the microphone's rate: brought to the output's
        val mr = micRate.toInt()
        if (mr != rate && mr > 0) { val k = mr.toDouble() / rate; d = FloatArray((d.size / k).toInt()) { i -> val p = i * k; val j = p.toInt(); val f = (p - j).toFloat(); val a = d[j.coerceAtMost(d.size - 1)]; val b = d[(j + 1).coerceAtMost(d.size - 1)]; a + (b - a) * f } }
        KidsSound.sampler.setSample(d)
        saveSample(d)
        return true
    }
    fun takeCancel() { take = null }

    // ------------------------------------------------------------------ remembering everything
    private val prefs get() = NSUserDefaults.standardUserDefaults
    var page: Int get() = prefs.integerForKey("page").toInt().coerceIn(0, 2); set(v) { prefs.setInteger(v.toLong(), "page"); save() }

    fun save() {
        val p = prefs; val s = KidsSound.synth; val dr = KidsSound.drums; val sm = KidsSound.sampler
        p.setInteger(KidsSound.root.toLong(), "root"); p.setInteger(s.wave.toLong(), "wave"); p.setBool(true, "saved")
        p.setFloat(s.filter, "sFilter"); p.setBool(s.filterEnv, "sEnv")
        p.setFloat(s.shape.attack, "sA"); p.setFloat(s.shape.decay, "sD"); p.setFloat(s.shape.sustain, "sS"); p.setFloat(s.shape.release, "sR")
        p.setFloat(dr.pitch, "dPitch"); p.setFloat(dr.filter, "dFilter"); p.setBool(dr.filterEnv, "dEnv")
        p.setFloat(sm.filter, "mFilter"); p.setBool(sm.filterEnv, "mEnv")
        p.setFloat(sm.shape.attack, "mA"); p.setFloat(sm.shape.decay, "mD"); p.setFloat(sm.shape.sustain, "mS"); p.setFloat(sm.shape.release, "mR")
    }
    private fun load() {
        val p = prefs
        if (!p.boolForKey("saved")) return
        val s = KidsSound.synth; val dr = KidsSound.drums; val sm = KidsSound.sampler
        KidsSound.root = p.integerForKey("root").toInt().coerceIn(0, 11); s.wave = p.integerForKey("wave").toInt().coerceIn(0, 3)
        s.filter = p.floatForKey("sFilter"); s.filterEnv = p.boolForKey("sEnv")
        s.shape.attack = p.floatForKey("sA"); s.shape.decay = p.floatForKey("sD"); s.shape.sustain = p.floatForKey("sS"); s.shape.release = p.floatForKey("sR")
        dr.pitch = p.floatForKey("dPitch"); dr.filter = p.floatForKey("dFilter"); dr.filterEnv = p.boolForKey("dEnv")
        sm.filter = p.floatForKey("mFilter"); sm.filterEnv = p.boolForKey("mEnv")
        sm.shape.attack = p.floatForKey("mA"); sm.shape.decay = p.floatForKey("mD"); sm.shape.sustain = p.floatForKey("mS"); sm.shape.release = p.floatForKey("mR")
        loadSample()
    }

    /** Where the recording is kept: set by the app (its Documents folder). */
    var sampleDir = ""
    private val samplePath get() = "$sampleDir/sample.f32"
    private fun saveSample(d: FloatArray) {
        if (sampleDir.isEmpty()) return
        // the rate, the length, then the samples (little-endian, as on Android)
        val bytes = ByteArray(8 + d.size * 4)
        fun putInt(at: Int, v: Int) { for (k in 0 until 4) bytes[at + k] = (v shr (8 * k)).toByte() }
        putInt(0, rate); putInt(4, d.size)
        for (i in d.indices) putInt(8 + i * 4, d[i].toRawBits())
        bytes.usePinned { pin -> NSData.create(bytes = pin.addressOf(0), length = bytes.size.toULong()).writeToFile(samplePath, true) }
    }
    private fun loadSample() {
        if (sampleDir.isEmpty()) return
        val data = NSData.dataWithContentsOfFile(samplePath) ?: return
        val len = data.length.toInt(); if (len < 8) return
        val bytes = ByteArray(len)
        bytes.usePinned { pin -> memcpy(pin.addressOf(0), data.bytes, data.length) }
        fun getInt(at: Int): Int { var v = 0; for (k in 0 until 4) v = v or ((bytes[at + k].toInt() and 0xFF) shl (8 * k)); return v }
        val r = getInt(0); val n = getInt(4)
        if (r != rate || n !in 64..(rate * 11) || len < 8 + n * 4) return
        KidsSound.sampler.setSample(FloatArray(n) { Float.fromBits(getInt(8 + it * 4)) })
    }
}
