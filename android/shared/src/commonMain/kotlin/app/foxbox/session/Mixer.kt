package app.foxbox.session

import app.foxbox.audio.Core
import app.foxbox.audio.Engine
import app.foxbox.audio.Limiter
import app.foxbox.audio.Reverb
import app.foxbox.audio.StripFx
import app.foxbox.fx.LaneFx
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.max

/** Live sound coming in (an interface or microphone), read a block at a time on the audio thread. */
interface LiveInput {
    /** Fills l and r (input 1 and input 2; the same for a mono microphone) with the latest n frames. */
    fun readMonitor(l: FloatArray, r: FloatArray, n: Int)
}

/**
 * The whole mix, as Leshy Groove Studio plays it on Android (shared, so the iPhone sounds the same): every block
 * through its lane inserts (pitch correct, filter, compressor and multiband with sidechains from any
 * lane, Wraith, flower effects), its volume, pan and reverb send, the daisy chains' flowers; the three
 * audio tracks (their takes and live input) through their inserts, strip and fader; the reverb, the
 * auditioned flower, the master strip, the click and the limiter; and a tap for recording the mix to tape.
 * Each audio track can also run an amp capture and cab ([amps]), before its inserts, as on Android.
 */
class Mixer(private val block: Int) {
    private val t get() = Core.transport
    val engines: List<Engine> = Core.engines
    /** Every lane: each block type (in [engines] order), then the three audio tracks. */
    /** An amp and cab on each audio track (off until switched on). */
    val amps = Array(3) { TrackAmp(it) }
    val laneIds: List<String> = engines.map { it.id } + listOf("track0", "track1", "track2")
    val laneNames: List<String> = engines.map { it.title } + listOf("Red track", "Yellow track", "Blue track")
    val laneFx: Array<LaneFx> = Array(laneIds.size) { LaneFx(laneNames) }
    fun laneFx(id: String): LaneFx = laneFx[laneIds.indexOf(id).coerceAtLeast(0)]
    val laneMuted = BooleanArray(laneIds.size)
    val stripFx = Array(3) { StripFx(false) }
    val masterFx = StripFx(true)
    val channelLevel = floatArrayOf(0.9f, 0.9f, 0.9f)
    val channelPeak = FloatArray(3)
    /** Pitch classes in the project's scale (bit n = pitch class n), for Wraith and pitch correct. */
    @Volatile var scaleMask = 0xAB5
    @Volatile var liveIn: LiveInput? = null
    /** Tracks armed (their input goes to tape), monitored (heard), and which input each takes (0, 1, both). */
    val liveArm = BooleanArray(3); val liveMonitor = BooleanArray(3); val liveInput = IntArray(3) { 2 }
    /** Set to capture the mix (recording the song to tape). */
    @Volatile var tap: ((FloatArray, FloatArray, Int) -> Unit)? = null
    @Volatile var peak = 0f

    val mixL = FloatArray(block); val mixR = FloatArray(block)
    private val revL = FloatArray(block); private val revR = FloatArray(block)
    private val chL = Array(3) { FloatArray(block) }; private val chR = Array(3) { FloatArray(block) }
    private val busL = Array(3) { FloatArray(block) }; private val busR = Array(3) { FloatArray(block) }
    private val inL = FloatArray(block); private val inR = FloatArray(block)
    private val liveL = FloatArray(block); private val liveR = FloatArray(block)
    private val laneL = Array(engines.size) { FloatArray(block) }; private val laneR = Array(engines.size) { FloatArray(block) }
    private val keyBuf = Array(laneIds.size) { FloatArray(block) }
    private val keyLive = BooleanArray(laneIds.size)
    private val silent = FloatArray(block)
    private val engineIndex = HashMap<Engine, Int>().apply { engines.forEachIndexed { i, e -> put(e, i) } }
    private val reverb = Reverb()
    private val limiter = Limiter()
    private val tapeLimiter = Limiter()
    var onSpeaker: Boolean get() = limiter.speaker; set(v) { limiter.speaker = v }

    private fun keyFor(k: Int): FloatArray? = if (k < 0) null else if (k < keyLive.size && keyLive[k]) keyBuf[k] else silent

    /** Mixes one block (n ≤ the block size) of the active engines into [mixL]/[mixR]. Audio thread. */
    fun process(n: Int, act: Array<Engine>, masterVolume: Float) {
        t.process(n)
        mixL.fill(0f); mixR.fill(0f); revL.fill(0f); revR.fill(0f)
        for (k in 0 until 3) { chL[k].fill(0f, 0, n); chR[k].fill(0f, 0, n) }
        val rack = Core.flowers
        val chains = rack.chains; val routes = rack.blockRoute
        val E = engines.size
        keyLive.fill(false)
        // every block renders into its own buffer first, so any lane can key another's compressor
        for (e in act) {
            val idx = engineIndex[e] ?: continue
            if (e.seq != null) e.arp.advance(n)
            e.seq?.advance(n)
            val bl = laneL[idx]; val br = laneR[idx]
            bl.fill(0f, 0, n); br.fill(0f, 0, n)
            e.render(bl, br, n)
            val v = e.v(e.volume) * e.outLevel; val key = keyBuf[idx]
            for (i in 0 until n) key[i] = (bl[i] + br[i]) * 0.5f * v
            keyLive[idx] = true
        }
        // audio tracks: their takes, plus live input on monitored tracks
        for (ch in 0 until 3) { busL[ch].fill(0f, 0, n); busR[ch].fill(0f, 0, n) }
        t.renderAudio(busL, busR, n, t.blockStartTick)
        val li = liveIn
        if (li != null) li.readMonitor(inL, inR, n) else { inL.fill(0f, 0, n); inR.fill(0f, 0, n) }
        for (ch in 0 until 3) {
            val bl = busL[ch]; val br = busR[ch]
            if (li != null && liveMonitor[ch]) {
                if (laneFx[E + ch].stereo.on) for (i in 0 until n) { bl[i] += inL[i]; br[i] += inR[i] }
                else { val src = liveInput[ch]; for (i in 0 until n) { val v = when (src) { 0 -> inL[i]; 1 -> inR[i]; else -> (inL[i] + inR[i]) * 0.5f }; bl[i] += v; br[i] += v } }
            }
            amps[ch].process(bl, br, n)
            val key = keyBuf[E + ch]
            for (i in 0 until n) key[i] = (bl[i] + br[i]) * 0.5f
            keyLive[E + ch] = true
        }
        val bpm = t.bpm; val tk = t.blockStartTick; val mask = scaleMask
        for (e in act) {
            val idx = engineIndex[e] ?: continue
            val eL = laneL[idx]; val eR = laneR[idx]
            val fx = laneFx[idx]
            if (fx.active) fx.process(eL, eR, n, keyFor(fx.compKey), keyFor(fx.bandKey), bpm, tk, mask) else fx.wraith.idle()
            val v = e.v(e.volume) * e.outLevel; val s = e.v(e.reverb) * v
            val c = routes[e.id] ?: -1
            val dl = if (c >= 0 && chains[c] != null) chL[c] else mixL
            val dr = if (c >= 0 && chains[c] != null) chR[c] else mixR
            val pn = (e.livePan + fx.pan.value).coerceIn(-1f, 1f)
            val mv = if (laneMuted[idx]) 0f else v
            val pl = mv * minOf(1f, 1f - pn); val pr = mv * minOf(1f, 1f + pn)
            var pk = e.meter * 0.985f
            for (i in 0 until n) {
                dl[i] += eL[i] * pl; dr[i] += eR[i] * pr
                revL[i] += eL[i] * s; revR[i] += eR[i] * s
                pk = max(pk, max(abs(eL[i] * pl), abs(eR[i] * pr)))
            }
            e.meter = pk
        }
        for (ch in 0 until 3) {
            val bl = busL[ch]; val br = busR[ch]
            val fx = laneFx[E + ch]
            if (fx.active) fx.process(bl, br, n, keyFor(fx.compKey), keyFor(fx.bandKey), bpm, tk, mask) else fx.wraith.idle()
            stripFx[ch].process(bl, br, n, revL, revR)
            val c = rack.channelRoute[ch]
            val g = if (laneMuted[E + ch]) 0f else channelLevel[ch]
            val tp = fx.pan.value
            if (tp != 0f) { val gl = minOf(1f, 1f - tp); val gr = minOf(1f, 1f + tp); for (i in 0 until n) { bl[i] *= gl; br[i] *= gr } }
            val dl = if (c >= 0 && chains[c] != null) chL[c] else mixL
            val dr = if (c >= 0 && chains[c] != null) chR[c] else mixR
            var pk = channelPeak[ch] * 0.95f
            for (i in 0 until n) { val l = bl[i] * g; val r = br[i] * g; dl[i] += l; dr[i] += r; pk = max(pk, max(abs(l), abs(r))) }
            channelPeak[ch] = pk
        }
        for (k in 0 until 3) if (chains[k] != null) {
            rack.processChain(k, chL[k], chR[k], n)
            val l = chL[k]; val r = chR[k]; val g = rack.busGain(k)
            for (i in 0 until n) { mixL[i] += l[i] * g; mixR[i] += r[i] * g }
        }
        reverb.process(revL, revR, mixL, mixR, n)
        rack.processAudition(mixL, mixR, n)
        masterFx.process(mixL, mixR, n)
        t.renderClick(mixL, mixR, n)
        limiter.process(mixL, mixR, n, masterVolume * Limiter.MASTER_TRIM)
        var pk = peak * 0.97f
        for (i in 0 until n) pk = max(pk, abs(mixL[i]))
        peak = pk
        // armed tracks that aren't monitored still go onto the tape (not the speakers, so a mic can't feed back)
        val tp = tap ?: return
        if (li == null) { tp(mixL, mixR, n); return }
        var any = false
        for (i in 0 until n) { liveL[i] = 0f; liveR[i] = 0f }
        for (ch in 0 until 3) if (liveArm[ch] && !liveMonitor[ch]) {
            any = true
            val src = liveInput[ch]; val g = channelLevel[ch]
            for (i in 0 until n) { val v = (when (src) { 0 -> inL[i]; 1 -> inR[i]; else -> (inL[i] + inR[i]) * 0.5f }) * g; liveL[i] += v; liveR[i] += v }
        }
        if (!any) { tp(mixL, mixR, n); return }
        for (i in 0 until n) { liveL[i] = mixL[i] + liveL[i] * masterVolume; liveR[i] = mixR[i] + liveR[i] * masterVolume }
        tapeLimiter.process(liveL, liveR, n, 1f)
        tp(liveL, liveR, n)
    }
}
