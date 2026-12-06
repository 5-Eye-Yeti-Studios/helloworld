package app.foxbox.ios

import app.foxbox.nam.Ir
import app.foxbox.nam.Nam
import app.foxbox.nam.ir_free
import app.foxbox.nam.ir_load
import app.foxbox.nam.ir_process
import app.foxbox.nam.nam_free
import app.foxbox.nam.nam_load
import app.foxbox.nam.nam_process
import app.foxbox.session.AmpMaker
import app.foxbox.session.AmpModel
import app.foxbox.session.TrackAmp
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_after
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

/**
 * The tracks' amps on iPhone: the Android app's C runner (nam_core.h, through cinterop). The app
 * reads the .nam and cab files (bundled in the app, or your own) and hands them over here.
 */
object IosAmps : AmpMaker {
    private val amps get() = IosAudio.mixer.amps

    /** The audio thread's buffer for the C side (made once, so processing allocates nothing). */
    private class Buf { val p = nativeHeap.allocArray<FloatVar>(4096) }

    private class NamModel(val m: CPointer<Nam>) : AmpModel {
        private val b = Buf()
        override fun process(buf: FloatArray, n: Int) {
            for (i in 0 until n) b.p[i] = buf[i]
            nam_process(m, b.p, n)
            for (i in 0 until n) buf[i] = b.p[i]
        }
        override fun free() { nam_free(m); nativeHeap.free(b.p.rawValue) }
    }
    private class IrModel(val r: CPointer<Ir>) : AmpModel {
        private val b = Buf()
        override fun process(buf: FloatArray, n: Int) {
            for (i in 0 until n) b.p[i] = buf[i]
            ir_process(r, b.p, n)
            for (i in 0 until n) buf[i] = b.p[i]
        }
        override fun free() { ir_free(r); nativeHeap.free(b.p.rawValue) }
    }

    override fun amp(cfg: IntArray, weights: FloatArray): AmpModel? {
        val m = cfg.usePinned { c -> weights.usePinned { w -> nam_load(c.addressOf(0), cfg.size, w.addressOf(0), weights.size) } } ?: return null
        return NamModel(m)
    }
    override fun cab(taps: FloatArray): AmpModel? {
        val r = taps.usePinned { t -> ir_load(t.addressOf(0), taps.size) } ?: return null
        return IrModel(r)
    }
    override fun later(ms: Int, fn: () -> Unit) {
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, ms * 1_000_000L), dispatch_get_main_queue()) { fn() }
    }

    // ---- for the iPhone screens
    fun isOn(ch: Int) = amps[ch].on.on
    fun setOn(ch: Int, on: Boolean) { amps[ch].on.set(if (on) 1f else 0f); IosSession.session.save() }
    fun ampName(ch: Int) = amps[ch].ampName
    fun cabName(ch: Int) = amps[ch].cabName
    /** What's chosen but not loaded yet ("" when it's all loaded). */
    fun ampToLoad(ch: Int) = amps[ch].let { if (it.ampName != it.loadedAmp) it.ampName else "" }
    fun cabToLoad(ch: Int) = amps[ch].let { if (it.cabName != it.loadedCab) it.cabName else "" }
    fun choose(ch: Int, amp: String?, cab: String?) {
        if (amp == "") amps[ch].clearAmp(this) else amps[ch].choose(amp, cab)
        if (amp == "" && cab != null) amps[ch].choose(null, cab)
        IosSession.session.save()
    }
    /** Off the main thread: a .nam file's text. Returns "" or what went wrong. */
    fun loadAmp(ch: Int, name: String, text: String): String = amps[ch].loadAmp(name, text, this)
    /** Off the main thread: a cab impulse decoded by the app (mono, the app's rate). */
    fun loadCab(ch: Int, name: String, p: CPointer<FloatVar>, n: Int): String = amps[ch].loadCab(name, FloatArray(n) { p[it] }, this)
    /** Check a .nam file can be played before keeping it ("" when it can). */
    fun check(text: String): String = runCatching { TrackAmp.parse(text); "" }.getOrElse { it.message ?: "Couldn't read that file" }
    val defaultAmp get() = TrackAmp.DEFAULT_AMP
    val about get() = TrackAmp.ABOUT
    val defaultCab get() = TrackAmp.DEFAULT_CAB
}
