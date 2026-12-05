package com.phage.ti2

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * The song clock everything plays to: tempo, play/stop, bar.beat, MIDI clock out and the
 * metronome. It counts 96 ticks per quarter note on its own thread and schedules each tick
 * about 40 ms ahead, timestamped, so Android delivers MIDI on time even if the thread wakes
 * late. The step sequencer, drum sequencer, clip launcher and loop recorder all run off it.
 */
object Transport {
    const val PPQN = 96
    const val BAR = PPQN * 4
    private const val LOOKAHEAD = 40_000_000L
    private val prefs by lazy { Engine.app.getSharedPreferences("transport", Context.MODE_PRIVATE) }

    @Volatile var playing = false
        private set
    /** The next tick to be scheduled (the audible one is a little behind it). */
    @Volatile var tick = 0L
        private set
    /** Tick being heard now, for the bar.beat display. */
    @Volatile var shownTick = 0L
        private set

    var bpm: Float
        get() = bpmCache
        set(v) {
            val b = v.coerceIn(30f, 300f)
            bpmCache = b; prefs.edit().putFloat("bpm", b).apply(); pendingTempo = true; notifyUi()
        }
    @Volatile private var bpmCache = 120f
    @Volatile private var pendingTempo = false

    var click: Boolean
        get() = prefs.getBoolean("click", true)
        set(v) { prefs.edit().putBoolean("click", v).apply(); notifyUi() }

    /** Bars of count-in clicked before recording from stop. */
    var countInTicks = 0L
        private set

    val listeners = ArrayList<() -> Unit>()
    private var thread: Thread? = null
    @Volatile private var anchorNs = 0L
    @Volatile private var anchorTick = 0L
    @Volatile private var tickNs = 0.0
    private var clockPorts: List<Profile> = emptyList()

    fun init() { bpmCache = prefs.getFloat("bpm", 120f) }

    fun timeOf(t: Long): Long = anchorNs + ((t - anchorTick) * tickNs).toLong()
    /** The tick (fractional) playing at System.nanoTime() [ns]. */
    fun tickAt(ns: Long): Double = if (!playing || tickNs <= 0) tick.toDouble() else anchorTick + (ns - anchorNs) / tickNs
    fun nextBar(from: Long = tick): Long = (from + BAR - 1) / BAR * BAR
    val stepNs get() = (60_000_000_000.0 / bpmCache / 4).toLong()

    /** Start from bar 1; [countInBars] bars of clicks come first (ticks run negative). */
    fun start(countInBars: Int = 0) {
        if (playing) return
        countInTicks = countInBars * BAR.toLong()
        tick = -countInTicks
        shownTick = tick
        tickNs = 60_000_000_000.0 / bpmCache / PPQN
        anchorTick = tick
        anchorNs = System.nanoTime() + LOOKAHEAD
        clockPorts = Rack.clockTargets()
        playing = true
        Clips.onStart()
        Metronome.start()
        if (countInTicks == 0L) Rack.sendRealtime(clockPorts, 0xFA, anchorNs)
        thread = Thread({ run() }, "transport").apply { start() }
        notifyUi()
    }

    fun stop() {
        if (!playing) return
        playing = false
        thread?.join(300)
        thread = null
        val after = System.nanoTime() + LOOKAHEAD + 5_000_000L
        Rack.sendRealtime(clockPorts, 0xFC, after)
        Recorder.onStop()
        Sequencer.onTransportStop(after)
        Clips.onStop(after)
        DrumSeq.onTransportStop()
        Metronome.stop()
        tick = 0; shownTick = 0; countInTicks = 0
        notifyUi()
    }

    fun toggle() { if (playing) stop() else start() }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var uiTick = Long.MIN_VALUE
        while (playing) {
            val now = System.nanoTime()
            if (pendingTempo) {
                // re-anchor at the next tick so a tempo change never jumps
                pendingTempo = false
                val at = timeOf(tick)
                anchorTick = tick; anchorNs = at
                tickNs = 60_000_000_000.0 / bpmCache / PPQN
            }
            while (playing && timeOf(tick) <= now + LOOKAHEAD) {
                val t = tick
                val at = timeOf(t)
                process(t, at)
                tick = t + 1
            }
            Sequencer.flushOffs(now + LOOKAHEAD)
            DrumSeq.flushOffs(now + LOOKAHEAD)
            val heard = tickAt(now).toLong()
            shownTick = heard
            val beat = Math.floorDiv(heard, PPQN.toLong())
            if (beat != uiTick) { uiTick = beat; notifyUi() }
            try { Thread.sleep(1) } catch (_: InterruptedException) {}
        }
    }

    private fun process(t: Long, at: Long) {
        if (t == 0L && countInTicks > 0) Rack.sendRealtime(clockPorts, 0xFA, at)
        if (t >= 0 && t % 4 == 0L) {
            if (t % BAR == 0L) clockPorts = Rack.clockTargets()
            Rack.sendRealtime(clockPorts, 0xF8, at)
        }
        if (t % PPQN == 0L) {
            val beatInBar = Math.floorMod(t / PPQN, 4L)
            if (click || t < 0 || Recorder.busy) Metronome.click(at, beatInBar == 0L)
        }
        if (t < 0) return
        Recorder.onTick(t, at)
        Clips.onTick(t, at)
        Sequencer.onTick(t, at)
        DrumSeq.onTick(t, at)
    }

    /** "bar.beat" of what is playing (count-in shows as negative bars). */
    fun position(): String {
        if (!playing) return "1.1"
        val t = shownTick
        val bar = Math.floorDiv(t, BAR.toLong())
        val beat = Math.floorMod(t / PPQN, 4L) + 1
        return if (t < 0) "−${-bar}.${beat}" else "${bar + 1}.${beat}"
    }

    private fun notifyUi() { Engine.main.post { listeners.toList().forEach { it() } } }
}

/**
 * The click: a little AudioTrack stream that plays a short sine blip at the exact time
 * each beat is due (AudioTrack.getTimestamp maps nanoTime to frames), higher on the one.
 */
object Metronome {
    private const val RATE = 48000
    private const val CHUNK = 256
    private val queue = ConcurrentLinkedQueue<LongArray>() // [time ns, accent]
    @Volatile private var running = false
    private var thread: Thread? = null
    var level = 0.5f
    private val hi = FloatArray(RATE * 30 / 1000) { val t = it / RATE.toFloat(); (sin(2 * PI * 2000 * t) * exp(-t * 160)).toFloat() }
    private val lo = FloatArray(RATE * 30 / 1000) { val t = it / RATE.toFloat(); (sin(2 * PI * 1350 * t) * exp(-t * 160)).toFloat() }

    private val disabled get() = Build.FINGERPRINT == "robolectric"

    /** Clicks heard so far (for tests); counted when scheduled. */
    @Volatile var scheduled = 0

    fun click(at: Long, accent: Boolean) { scheduled++; if (running) queue.add(longArrayOf(at, if (accent) 1 else 0)) }

    fun start() {
        if (running || disabled) return
        running = true
        thread = Thread({ run() }, "metronome").apply { start() }
    }

    fun stop() { running = false; thread?.join(200); thread = null; queue.clear() }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT), CHUNK * 4 * 4))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        } catch (_: Exception) { running = false; return }
        val buf = FloatArray(CHUNK)
        val active = ArrayList<IntArray>() // [offset into sample, accent]
        val ts = AudioTimestamp()
        var written = 0L
        val startNs = System.nanoTime()
        try {
            track.play()
            while (running) {
                // which frame is heard at a given nanoTime
                val haveTs = track.getTimestamp(ts) && ts.framePosition > 0
                fun frameOf(ns: Long): Long = if (haveTs) ts.framePosition + (ns - ts.nanoTime) * RATE / 1_000_000_000L
                    else (ns - startNs) * RATE / 1_000_000_000L
                java.util.Arrays.fill(buf, 0f)
                val it = queue.iterator()
                while (it.hasNext()) {
                    val c = it.next()
                    val f = frameOf(c[0])
                    if (f < written + CHUNK) { active.add(intArrayOf(-(maxOf(0L, f - written)).toInt(), c[1].toInt())); it.remove() }
                }
                val ai = active.iterator()
                while (ai.hasNext()) {
                    val a = ai.next()
                    val s = if (a[1] == 1) hi else lo
                    val g = if (a[1] == 1) level else level * 0.7f
                    for (i in 0 until CHUNK) { val k = a[0] + i; if (k in s.indices) buf[i] += s[k] * g }
                    a[0] += CHUNK
                    if (a[0] >= s.size) ai.remove()
                }
                track.write(buf, 0, CHUNK, AudioTrack.WRITE_BLOCKING)
                written += CHUNK
            }
        } catch (_: Exception) {
        } finally {
            try { track.stop() } catch (_: Exception) {}
            track.release()
        }
    }
}
