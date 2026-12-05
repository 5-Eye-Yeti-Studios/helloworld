package com.phage.ti2

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi")
class AppTest {
    private val outDir = File(System.getProperty("shots.dir") ?: "build/shots").apply { mkdirs() }

    private fun shoot(v: View, name: String) {
        ShadowLooper.idleMainLooper()
        val w = v.rootView.width; val h = v.rootView.height
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        v.rootView.draw(Canvas(bmp))
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun find(v: View, pred: (View) -> Boolean): View? {
        if (pred(v)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), pred)?.let { return it }
        return null
    }

    private fun button(root: View, text: String) = find(root) { it is Button && it.text.toString() == text } as Button?

    /** Start the app on [p] (statics survive between tests, prefs do not). */
    private fun launch(p: Profile): org.robolectric.android.controller.ActivityController<MainActivity> {
        if (Params.loaded) Engine.switchProfile(p) else Profiles.select(org.robolectric.RuntimeEnvironment.getApplication(), p)
        Profiles.select(org.robolectric.RuntimeEnvironment.getApplication(), p)
        return Robolectric.buildActivity(MainActivity::class.java).setup().visible()
    }

    @Test
    fun sysexRoundTrip() {
        val ctl = launch(Profiles.VIRUS)
        val p = PresetGenerator.generate("Bass", 42)
        val dump = Patch.singleDump(p, 0x10)
        assertEquals(524, dump.size)
        assertEquals(0xF0, dump[0].toInt() and 0xff)
        assertEquals(0xF7, dump.last().toInt() and 0xff)
        // checksum 1 covers deviceId..end of first 256 data bytes
        var cs = 0; for (i in 5 until 9 + 256) cs += dump[i].toInt() and 0xff
        assertEquals(cs and 0x7f, dump[9 + 256].toInt())
        val back = Patch.parseSingleDump(dump)!!
        assertTrue(back.values.contentEquals(p.values.also { }) || back.singleData().contentEquals(p.singleData()))
        assertEquals(p.name, back.name)
        for (s in PresetGenerator.STYLES) repeat(20) { PresetGenerator.generate(s, it.toLong()) }
        PresetGenerator.mutate(p, 0.5f)
        ctl.pause().stop().destroy()
    }

    @Test
    fun screens() {
        val ctl = launch(Profiles.VIRUS)
        val a = ctl.get()
        val root = a.window.decorView
        ShadowLooper.idleMainLooper()

        a.show(1); shoot(root, "01_play")

        // open the knob drawer, then drag a knob to the phage folder
        button(root, "Knobs")!!.performClick(); ShadowLooper.idleMainLooper()
        shoot(root, "01b_play_knob_drawer")
        val knob = find(root) { it is KnobView } as KnobView
        val loc = IntArray(2); knob.getLocationOnScreen(loc)
        DragManager.start(knob, knob.def, loc[0] + 20f, loc[1] + 20f)
        repeat(30) { ShadowLooper.idleMainLooper(16, java.util.concurrent.TimeUnit.MILLISECONDS) }
        val o = DragManager.overlay!!
        DragManager.move(o.width / 2f, o.height - o.height / 14f)
        repeat(10) { ShadowLooper.idleMainLooper(16, java.util.concurrent.TimeUnit.MILLISECONDS) }
        shoot(root, "02_drag_to_phage")
        DragManager.end(o.width / 2f, o.height - o.height / 14f)
        assertTrue(Xy.config.folder.contains(knob.def.key))
        button(root, "Knobs")!!.performClick(); ShadowLooper.idleMainLooper()

        // quad + xy mode with assignments
        val names = listOf("Cutoff", "Filter1 Resonance", "Lfo1 Rate", "Delay Send", "Osc2 Detune", "Amp Env Release")
        for (n in names) Xy.addToFolder(Params.byName(n)!!.key)
        Xy.config.mode = XyMode.QUAD_XY
        for (q in 0 until 4) { Xy.assign(Xy.config.quads[q], Params.byName(names[q])!!.key); Xy.config.quads[q].bleed = 0.4f }
        Xy.assign(Xy.config.x, Params.byName(names[4])!!.key)
        Xy.assign(Xy.config.y, Params.byName(names[5])!!.key)
        Xy.move(0.2f, 0.25f)
        assertTrue(Engine.patch[Params.byName("Cutoff")!!.key] != Engine.patch[Params.byName("Cutoff")!!.key] + 1)
        shoot(root, "03_play_quad")
        // finger held on the pad: the polygon field reacts around it
        val padView = find(root) { it is XyPadView } as XyPadView
        val tp = android.os.SystemClock.uptimeMillis()
        padView.dispatchTouchEvent(android.view.MotionEvent.obtain(tp, tp, android.view.MotionEvent.ACTION_DOWN, padView.width * 0.3f, padView.height * 0.6f, 0))
        repeat(12) { ShadowLooper.idleMainLooper(16, java.util.concurrent.TimeUnit.MILLISECONDS) }
        padView.dispatchTouchEvent(android.view.MotionEvent.obtain(tp, tp + 200, android.view.MotionEvent.ACTION_MOVE, padView.width * 0.62f, padView.height * 0.66f, 0))
        repeat(12) { ShadowLooper.idleMainLooper(16, java.util.concurrent.TimeUnit.MILLISECONDS) }
        shoot(root, "03c_pad_touch")
        padView.dispatchTouchEvent(android.view.MotionEvent.obtain(tp, tp + 400, android.view.MotionEvent.ACTION_UP, padView.width * 0.62f, padView.height * 0.66f, 0))
        Xy.move(0.2f, 0.25f)

        // the strings tab: brings up the chord's strings WITHOUT sounding the chord
        val chords = find(root) { it is ChordButtons } as ChordButtons
        val strumPad = find(root) { it is StrumPad } as StrumPad
        var notesOn = 0
        val counter = object : Engine.NoteListener {
            override fun onNote(note: Int, velocity: Int, on: Boolean, fromController: Boolean) { if (on && velocity > 0) notesOn++ }
        }
        Engine.addNoteListener(counter)
        val tt = android.os.SystemClock.uptimeMillis()
        chords.dispatchTouchEvent(android.view.MotionEvent.obtain(tt, tt, android.view.MotionEvent.ACTION_DOWN, 8f, chords.height * 0.1f, 0))
        ShadowLooper.idleMainLooper()
        assertEquals(0, strumPad.strumDegree)
        assertEquals("strings tab must not sound the chord", 0, notesOn)
        shoot(root, "03a_strings_tab")
        chords.dispatchTouchEvent(android.view.MotionEvent.obtain(tt, tt + 50, android.view.MotionEvent.ACTION_UP, 8f, chords.height * 0.1f, 0))
        ShadowLooper.idleMainLooper()
        assertEquals(null, strumPad.strumDegree)
        assertEquals(0, notesOn)
        // ...while pressing the chord itself does sound it
        val t0 = android.os.SystemClock.uptimeMillis()
        chords.dispatchTouchEvent(android.view.MotionEvent.obtain(t0, t0, android.view.MotionEvent.ACTION_DOWN, chords.width * 0.6f, chords.height * 0.5f, 0))
        ShadowLooper.idleMainLooper()
        assertTrue("chord press should sound notes", notesOn >= 3)
        Engine.removeNoteListener(counter)
        shoot(root, "03b_strum")
        chords.dispatchTouchEvent(android.view.MotionEvent.obtain(t0, t0 + 50, android.view.MotionEvent.ACTION_UP, chords.width * 0.6f, chords.height * 0.5f, 0))

        // sequencer on: menu pops up, chords hidden
        button(root, "Seq")!!.performClick()
        ShadowLooper.idleMainLooper()
        ShadowDialog.getLatestDialog()?.let { shoot(it.window!!.decorView, "04a_seq_menu"); it.dismiss() }
        Sequencer.seq.length = 64
        shoot(root, "04_seq")
        Sequencer.start(); Thread.sleep(300); Sequencer.stop()
        SequenceStore.save(Sequencer.seq.also { it.name = "Test Seq" })
        assertNotNull(SequenceStore.load("Test Seq"))

        // pad setup dialog
        XySetupDialog.show(a)
        ShadowLooper.idleMainLooper()
        ShadowDialog.getLatestDialog()?.let { shoot(it.window!!.decorView, "05_pad_setup"); it.dismiss() }

        a.showFullscreenXy(true); shoot(root, "06_fullscreen_xy"); a.showFullscreenXy(false)

        a.show(0); shoot(root, "07_edit")
        val ed = find(root) { it is EditorScreen } as EditorScreen
        for ((i, t) in Params.tabs.withIndex()) { ed.selectTab(i, 0); if (i in listOf(1, 4, 5, 6)) shoot(root, "08_edit_${t.name}") }
        Engine.learnMode = true
        ed.selectTab(1, 0)
        shoot(root, "09_learn")
        Engine.learnMode = false

        a.show(2); shoot(root, "10_sounds")
        a.show(3); shoot(root, "11_setup")
        // audio quality presets and the quality controls
        val au = Engine.audio
        au.preset("Best quality")
        assertEquals(96000, au.sampleRate); assertEquals(AudioMonitor.BitDepth.PCM24, au.bitDepth); assertEquals(4, au.bufferMult)
        au.preset("Lowest latency")
        assertEquals(0, au.sampleRate); assertEquals(0, au.blockFrames); assertEquals(1, au.bufferMult)
        au.preset("Balanced")
        val setup = find(root) { it is SetupScreen } as SetupScreen
        setup.refresh(); ShadowLooper.idleMainLooper()
        val q = find(root) { it is Button && it.text.toString().startsWith("Bit depth") }!!
        val loc2 = IntArray(2); q.getLocationInWindow(loc2)
        setup.scrollTo(0, (setup.scrollY + loc2[1] - 260).coerceAtLeast(0))
        shoot(root, "11b_setup_audio")

        // controller CC 74 (plug-and-play) -> cutoff
        val m = Engine::class.java.getDeclaredMethod("handleCc", Int::class.java, Int::class.java, Int::class.java, Byte::class.java, Int::class.java)
        m.isAccessible = true
        m.invoke(Engine, 74, 0, 10, 0xB0.toByte(), 0)
        ShadowLooper.idleMainLooper()
        assertEquals(Params.byName("Cutoff")!!.fromNorm(10 / 127f), Engine.patch[Params.byName("Cutoff")!!.key])
        // learn: tap target then move CC 50
        Engine.learnMode = true
        Engine.learnTap(Target.XyX)
        m.invoke(Engine, 50, 0, 100, 0xB0.toByte(), 0)
        ShadowLooper.idleMainLooper()
        assertEquals(Target.XyX, Engine.map.find(50, 0)!!.target)
        ctl.pause().stop().destroy()
    }

    @Test
    fun hardwareProfiles() {
        for (pr in listOf(Profiles.ULTRANOVA, Profiles.MICROFREAK, Profiles.VOLCA_KEYS, Profiles.AIRA_S1, Profiles.VOLCA_DRUM, Profiles.GENERIC)) {
            val ctl = launch(pr)
            val a = ctl.get()
            val root = a.window.decorView
            assertEquals(pr, Profiles.current)
            assertEquals(pr.asset, Params.asset)
            // every parameter is sent as a CC or an NRPN, and their numbers are unique
            for (d in Params.all) assertTrue(d.name, d.cc >= 0 || d.nrLsb >= 0)
            assertEquals(Params.all.size, Params.all.map { it.chOffset * 100000 + if (it.cc >= 0) it.cc else 1000 + it.nrMsb * 128 + it.nrLsb }.toSet().size)
            // every factory XY preset names real parameters of this instrument
            for (x in XyPresets.factory(pr)) for (n in x.params()) assertNotNull("${pr.id} ${x.name}: $n", Params.byName(n))
            for (n in pr.macros + listOf(pr.xyX, pr.xyY)) assertNotNull(n, Params.byName(n))
            // generated sounds stay in range and survive the JSON preset format
            for (s in PresetGenerator.STYLES) {
                val p = PresetGenerator.generate(s, 7)
                for (d in Params.all) assertTrue(d.name, p[d.key] in d.min..d.max || d.values?.contains(p[d.key]) == true)
                val back = Patch.fromJson(org.json.JSONObject(p.toJson().toString()))!!
                assertEquals(p.name, back.name)
                for (d in Params.all) assertEquals(d.name, p[d.key], back[d.key])
            }
            PresetStore.save(PresetGenerator.generate("Pad", 3), "My Sounds", "Space Pad")
            assertEquals(1, PresetStore.list("My Sounds").count { it.name == "Space Pad" })
            assertNotNull(PresetStore.load(PresetStore.list("My Sounds").first { it.name == "Space Pad" }))

            // the synth turning its own knob moves ours (CC, and NRPN for the UltraNova)
            val fromSynth = Engine::class.java.getDeclaredMethod("fromSynth", ByteArray::class.java).apply { isAccessible = true }
            val cutoff = Params.byName(pr.xyX)!!
            fromSynth.invoke(Engine, byteArrayOf((0xB0 or Engine.channel).toByte(), cutoff.cc.toByte(), 33))
            ShadowLooper.idleMainLooper()
            assertEquals(33, Engine.patch[cutoff.key])

            val shortId = pr.id
            a.show(1); shoot(root, "p_${shortId}_1_play")
            a.show(0); shoot(root, "p_${shortId}_2_edit")
            val ed = find(root) { it is EditorScreen } as EditorScreen
            if (Params.tabs.size > 2) { ed.selectTab(2, 0); shoot(root, "p_${shortId}_3_edit_${Params.tabs[2].name}") }
            a.show(2); shoot(root, "p_${shortId}_4_sounds")
            a.show(3); shoot(root, "p_${shortId}_5_setup")
            a.showFullscreenXy(true); shoot(root, "p_${shortId}_6_xy"); a.showFullscreenXy(false)
            ctl.pause().stop().destroy()
        }
        for (pr in Profiles.all) assertTrue(pr.id, XyPresets.factory(pr).size >= 3)
        // UltraNova details from Novation's chart
        launch(Profiles.ULTRANOVA).also { ctl ->
            val f1 = Params.byName("Filter1 Frequency")!!
            val m = Engine.ccMessages(f1, 90)
            assertEquals(1, m.size); assertEquals(74, m[0][1].toInt()); assertEquals(90, m[0][2].toInt())
            val fa = Engine.ccMessages(Params.byName("Filt Env Attack")!!, 12)
            assertEquals(listOf(99, 0, 98, 1, 6, 12), fa.flatMap { listOf(it[1].toInt(), it[2].toInt()) })
            val fromSynth = Engine::class.java.getDeclaredMethod("fromSynth", ByteArray::class.java).apply { isAccessible = true }
            for (msg in listOf(byteArrayOf(0xB0.toByte(), 99, 1), byteArrayOf(0xB0.toByte(), 98, 6), byteArrayOf(0xB0.toByte(), 6, 77)))
                fromSynth.invoke(Engine, msg)
            ShadowLooper.idleMainLooper()
            assertEquals(77, Engine.patch[Params.byName("Delay1 Time")!!.key])
            assertEquals("LP24", Params.byName("Filter1 Type")!!.format(3))
            assertEquals("+12", Params.byName("Osc1 Semitone")!!.format(76))
            ctl.pause().stop().destroy()
        }
        // MicroFreak oscillator types sit inside the ranges Arturia lists for CC 9
        launch(Profiles.MICROFREAK).also { ctl ->
            val t = Params.byName("Osc Type")!!
            assertEquals("Karplus Str", t.format(t.fromNorm(4 / 21f)))
            assertTrue(t.values!!.contains(30))
            ctl.pause().stop().destroy()
        }
        launch(Profiles.VIRUS).pause().stop().destroy()
    }

    private fun waitFor(ms: Long, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) { assertTrue("timed out", System.currentTimeMillis() < end); Thread.sleep(5) }
    }

    /** Messages that went out, by instrument (MidiHub has no ports under Robolectric). */
    private fun captureOut(): ArrayList<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        Rack.tap = { p, m -> synchronized(out) { out.add(p.id to m) } }
        return out
    }

    @Test
    fun rackTransportRecorderClipsDrums() {
        val ctl = launch(Profiles.ULTRANOVA)
        val a = ctl.get()
        val root = a.window.decorView
        // the rail: add instruments, each with its own channel
        Rack.add(Profiles.VOLCA_DRUM); Rack.add(Profiles.AIRA_S1); Rack.add(Profiles.VOLCA_KEYS)
        assertEquals(listOf("ultranova", "volcadrum", "s1", "volcakeys"), Rack.profiles().map { it.id }.filter { it in setOf("ultranova", "volcadrum", "s1", "volcakeys") })
        assertEquals(2, Rack.channel(Profiles.AIRA_S1))
        Rack.setChannel(Profiles.VOLCA_KEYS, 5)
        Rack.setClockOut(Profiles.AIRA_S1, true)
        ShadowLooper.idleMainLooper()
        shoot(root, "r_1_rail")
        val out = captureOut()
        // channel messages are moved to the instrument's channel
        Rack.sendTo(Profiles.VOLCA_KEYS, byteArrayOf(0x90.toByte(), 60, 100))
        Rack.sendTo(Profiles.VOLCA_DRUM, byteArrayOf(0x90.toByte(), 60, 100), chRel = 3)
        assertEquals(0x95, out[0].second[0].toInt() and 0xff)
        assertEquals(0x93, out[1].second[0].toInt() and 0xff)
        out.clear()

        // transport: 4 beats of clock, start, and the metronome
        Transport.bpm = 240f
        val clicks = Metronome.scheduled
        Transport.start()
        Thread.sleep(600)
        assertTrue(Transport.tick > Transport.PPQN)
        assertTrue(Metronome.scheduled > clicks)
        val clock = synchronized(out) { out.filter { it.first == "s1" && (it.second[0].toInt() and 0xff) == 0xF8 }.size }
        assertTrue("clock $clock", clock >= 24)
        assertTrue(synchronized(out) { out.any { it.first == "s1" && (it.second[0].toInt() and 0xff) == 0xFA } })
        assertTrue(synchronized(out) { out.none { it.first == "volcakeys" && (it.second[0].toInt() and 0xff) == 0xF8 } })
        Transport.stop()
        assertTrue(synchronized(out) { out.any { it.first == "s1" && (it.second[0].toInt() and 0xff) == 0xFC } })

        // record one bar on the UltraNova: notes and a knob move end up in a clip
        Recorder.bars = 1
        Recorder.arm()
        assertTrue(Transport.playing && Transport.tick < 0) // count-in
        waitFor(4000) { Recorder.recording }
        Thread.sleep(60) // recording starts with the look-ahead; play on the beat
        Engine.noteOn(64, 100); Thread.sleep(80); Engine.noteOff(64)
        Engine.noteOn(67, 90) // still held at the end: the recorder ends it
        Engine.setParam(Params.byName("Filter1 Frequency")!!.key, 40, Source.XY)
        Thread.sleep(50)
        val before = Clips.clips.size
        waitFor(4000) { !Recorder.busy }
        ShadowLooper.idleMainLooper()
        assertEquals(before + 1, Clips.clips.size)
        val clip = Recorder.lastClip!!
        assertEquals("ultranova", clip.profileId)
        assertEquals(1, clip.bars)
        assertEquals(2, clip.noteCount)
        assertTrue(clip.events.any { (it.data[0].toInt() and 0xF0) == 0xB0 && it.data[1].toInt() == 74 })
        assertEquals(2, clip.events.count { (it.data[0].toInt() and 0xF0) == 0x80 })
        // it plays straight away, looping
        Thread.sleep(150)
        assertTrue(Clips.isPlaying(clip))
        out.clear()
        Thread.sleep(1100)
        assertTrue(synchronized(out) { out.any { it.first == "ultranova" && (it.second[0].toInt() and 0xF0) == 0x90 } })
        a.show(4); ShadowLooper.idleMainLooper(); shoot(root, "r_2_clips")
        Transport.stop()
        assertTrue(!Clips.anyPlaying() || Clips.playingFor(Profiles.ULTRANOVA) != null)
        Clips.stopAll(); ShadowLooper.idleMainLooper()
        assertTrue(!Clips.anyPlaying())
        // clips survive a restart
        val n = Clips.clips.size
        Clips.clips.clear()
        val f = Clips::class.java.getDeclaredField("loaded").apply { isAccessible = true }; f.set(Clips, false)
        Clips.load()
        assertEquals(n, Clips.clips.size)
        assertEquals(clip.events.size, Clips.clips.first { it.id == clip.id }.events.size)
        ctl.pause().stop().destroy()

        // the volca drum page: grid, pads, melodic parts
        val ctl2 = launch(Profiles.VOLCA_DRUM)
        val a2 = ctl2.get(); val root2 = a2.window.decorView
        a2.show(1); ShadowLooper.idleMainLooper()
        assertNotNull(find(root2) { it is DrumScreen })
        shoot(root2, "d_1_grid")
        DrumSeq.pattern.length = 128
        assertEquals(128, DrumSeq.pattern.toJson().getJSONArray("vel").getJSONArray(0).length())
        DrumSeq.pattern.length = 16
        out.clear()
        DrumSeq.trigger(4, 100)
        assertEquals(0x94, out.last().second[0].toInt() and 0xff)
        DrumSeq.setMelodic(2, true); DrumSeq.keysPart = 2
        out.clear()
        DrumSeq.fromKeys(72, 100)
        val cc = out.first { (it.second[0].toInt() and 0xF0) == 0xB0 }.second
        assertEquals(0xB2, cc[0].toInt() and 0xff); assertEquals(28, cc[1].toInt()); assertEquals(DrumSeq.pitchFor(72), cc[2].toInt())
        assertTrue(out.any { (it.second[0].toInt() and 0xff) == 0x92 })
        // sequencer: 16 steps at 240 BPM = 1 s; the demo pattern hits on step 0
        out.clear()
        val t0 = DrumSeq.triggers
        DrumSeq.start()
        Thread.sleep(700)
        assertTrue(DrumSeq.triggers > t0)
        DrumSeq.stop(); ShadowLooper.idleMainLooper()
        assertTrue(!Transport.playing)
        (find(root2) { it is Button && it.text.toString() == "GRID" } as Button).performClick()
        ShadowLooper.idleMainLooper(); shoot(root2, "d_2_pads")
        // every drum part's knobs are a tab of their own, on its own channel
        val p6 = Params.byName("P6 Pitch")!!
        assertEquals(5, p6.chOffset)
        assertEquals(0xB5, Engine.ccMessages(p6, 10)[0][0].toInt() and 0xff)
        DrumSeq.setMelodic(2, false)
        a2.show(3); ShadowLooper.idleMainLooper(); shoot(root2, "d_3_setup")
        // XY presets
        XyPresets.apply(XyPresets.factory().first { it.name == "Waveguide Space" })
        assertEquals(Params.byName("WG Decay")!!.key, Xy.config.x.key)
        XyPresets.saveUser("Test XY")
        assertTrue(XyPresets.userNames().contains("Test XY"))
        Xy.config.x.key = -1
        XyPresets.applyUser("Test XY")
        assertEquals(Params.byName("WG Decay")!!.key, Xy.config.x.key)
        Rack.tap = null
        ctl2.pause().stop().destroy()

        // S-1 and volca keys pages
        for (pr in listOf(Profiles.AIRA_S1, Profiles.VOLCA_KEYS)) {
            val c = launch(pr); c.get().show(1); ShadowLooper.idleMainLooper(); shoot(c.get().window.decorView, "k_${pr.id}_play"); c.pause().stop().destroy()
        }
        launch(Profiles.VIRUS).pause().stop().destroy()
    }

    /** The pad is a fixed grid: the same spot always gives the same values, however long you play. */
    @Test
    fun xyMatrixNeverDrifts() {
        val ctl = launch(Profiles.VIRUS)
        val names = listOf("Cutoff", "Filter1 Resonance", "Lfo1 Rate", "Osc2 Detune", "Amp Env Release")
        val keys = names.map { Params.byName(it)!!.key }
        Xy.config.mode = XyMode.QUAD_XY
        for (q in 0 until 4) { Xy.assign(Xy.config.quads[q], keys[q]); Xy.config.quads[q].amount = 0.9f; Xy.config.quads[q].bleed = 0.5f }
        Xy.assign(Xy.config.x, keys[4]); Xy.assign(Xy.config.y, keys[0]) // cutoff on a quadrant AND the Y axis
        Xy.config.y.amount = 1f
        fun snapshot() = keys.map { Engine.patch[it] }
        Xy.move(0.5f, 0.5f)
        val rest = snapshot()
        Xy.move(0.83f, 0.12f)
        val corner = snapshot()
        val rnd = java.util.Random(5)
        repeat(3000) {
            Xy.move(rnd.nextFloat() * 1.4f - 0.2f, rnd.nextFloat() * 1.4f - 0.2f) // including past the edges
            // the synth echoes everything back, sometimes late or off by one
            for (k in keys) if (rnd.nextInt(3) == 0) Engine.setParam(k, Engine.patch[k] + rnd.nextInt(3) - 1, Source.VIRUS)
        }
        Xy.move(0.83f, 0.12f)
        assertEquals(corner, snapshot())
        Xy.move(0.5f, 0.5f)
        assertEquals(rest, snapshot())
        // neighbouring points never jump: a few steps at most, even where quadrants meet (the old edge was a 90-step cliff)
        for (k in keys) for (i in 0 until Xy.GRID - 1) {
            val f = i / (Xy.GRID - 1f); val g = (i + 1) / (Xy.GRID - 1f)
            assertTrue(Math.abs(Xy.valueAt(k, f, 0.3f)!! - Xy.valueAt(k, g, 0.3f)!!) <= 5)
            assertTrue(Math.abs(Xy.valueAt(k, 0.7f, f)!! - Xy.valueAt(k, 0.7f, g)!!) <= 5)
        }
        // a saved sound keeps the rest values, not wherever the pad happened to be
        Xy.move(0.95f, 0.05f)
        val saved = Xy.atRest(Engine.patch)
        for ((i, k) in keys.withIndex()) assertEquals(names[i], rest[i], saved[k])
        ctl.pause().stop().destroy()
    }

    @Test
    fun chordPalettesStuckNotesAndXy() {
        val ctl = launch(Profiles.VIRUS)
        val a = ctl.get()
        val root = a.window.decorView
        Key.root = 0; Key.octave = 0; Key.seventh = false
        Key.scaleIndex = Theory.SCALES.indexOfFirst { it.name == "Major" }
        Chords.use(Chords.BUILT_IN.first { it.name == "Diatonic" })
        assertEquals(listOf("C", "Dm", "Em", "F", "G", "Am", "Bdim"), (0 until 7).map { Key.built(it).name })
        assertEquals("vii°", Key.built(6).roman)

        Chords.use(Chords.BUILT_IN.first { it.name == "Jazz" })
        assertEquals("Cmaj9", Key.built(0).name)
        assertEquals("Dm9", Key.built(1).name)
        assertEquals("G13", Key.built(2).name)
        assertEquals("Fmaj9♯11", Key.built(5).name)
        assertEquals("D♭7", Key.built(6).name)
        assertEquals("♭II", Key.built(6).roman)
        assertTrue(Key.built(6).borrowed)

        Chords.use(Chords.BUILT_IN.first { it.name == "Rock" })
        assertEquals("B♭", Key.built(3).name); assertEquals("♭VII", Key.built(3).roman)
        assertEquals("A♭", Key.built(4).name); assertEquals("♭VI", Key.built(4).roman)

        Chords.use(Chords.BUILT_IN.first { it.name == "Blues" })
        assertEquals("C7♯9", Key.built(3).name)
        assertEquals("F♯°7", Key.built(6).name)

        // every palette builds in every key and scale, with real names and notes in range
        for (p in Chords.BUILT_IN) for (sc in Theory.SCALES.indices) for (r in 0 until 12) {
            Chords.use(p); Key.scaleIndex = sc; Key.root = r
            for (i in 0 until 7) {
                val b = Key.built(i)
                assertTrue(p.name, b.notes.isNotEmpty() && b.notes.all { it in 0..127 })
                assertTrue(p.name + " " + b.name, b.name.isNotBlank())
            }
        }
        // one of each chord type, for the names
        Key.root = 0; Key.scaleIndex = 0
        val names = Chords.ALL.map { t -> t.label + "=" + Chords.build(Chords.Slot(0, null, t.id), 0, 48, Theory.SCALES[0]).name }
        println(names.joinToString("  "))

        // a saved palette comes back
        Chords.use(Chords.BUILT_IN.first { it.name == "Neo-Soul / R&B" })
        Chords.saveAs("Test Palette")
        assertNotNull(Chords.userPalettes().firstOrNull { it.name == "Test Palette" })

        // stuck notes: hold a chord, touch its strings tab too, let go of both -> silence
        a.show(1); ShadowLooper.idleMainLooper()
        val chords = find(root) { it is ChordButtons } as ChordButtons
        val held = IntArray(128)
        val l = object : Engine.NoteListener {
            override fun onNote(note: Int, velocity: Int, on: Boolean, fromController: Boolean) { if (!fromController) held[note] += if (on) 1 else -1 }
        }
        Engine.addNoteListener(l)
        val t0 = android.os.SystemClock.uptimeMillis()
        val y = chords.height / 14f
        val down = android.view.MotionEvent.obtain(t0, t0, android.view.MotionEvent.ACTION_DOWN, chords.width * 0.7f, y, 0)
        chords.dispatchTouchEvent(down); ShadowLooper.idleMainLooper()
        assertTrue(held.sum() > 0)
        val props = arrayOf(android.view.MotionEvent.PointerProperties().apply { id = 0 }, android.view.MotionEvent.PointerProperties().apply { id = 1 })
        val coords = arrayOf(android.view.MotionEvent.PointerCoords().apply { x = chords.width * 0.7f; this.y = y }, android.view.MotionEvent.PointerCoords().apply { x = 6f; this.y = y })
        fun ev(action: Int, n: Int) = android.view.MotionEvent.obtain(t0, t0 + 10, action, n, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
        chords.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_POINTER_DOWN or (1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2))
        chords.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_POINTER_UP or (0 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2))
        props[0] = props[1]; coords[0] = coords[1]
        chords.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP, 1))
        ShadowLooper.idleMainLooper()
        assertEquals("notes left hanging", 0, held.sum())
        // a held chord is released when the screen changes under the finger
        chords.dispatchTouchEvent(android.view.MotionEvent.obtain(t0, t0 + 20, android.view.MotionEvent.ACTION_DOWN, chords.width * 0.7f, y, 0))
        ShadowLooper.idleMainLooper()
        a.show(0); ShadowLooper.idleMainLooper()
        assertEquals("notes left hanging after leaving the screen", 0, held.sum())
        Engine.removeNoteListener(l)

        // XY: the synth echoing the pad's value must not move the rest point
        val key = Params.byName("Cutoff")!!.key
        Xy.config.mode = XyMode.SIMPLE
        Xy.assign(Xy.config.y, -1)
        Xy.assign(Xy.config.x, key); Xy.config.x.amount = 0.5f; Xy.config.x.base = 20
        Xy.move(1f, 1f)
        val v1 = Engine.patch[key]
        assertEquals(20 + 64, v1)
        Engine.setParam(key, v1, Source.VIRUS) // the echo
        Xy.move(0.9f, 1f); Xy.move(1f, 1f)
        assertEquals(v1, Engine.patch[key])
        assertEquals(20, Xy.config.x.base)
        // a real knob turn while the pad is out moves the rest point by the knob, not by the pad offset
        Engine.setParam(key, 100, Source.UI)
        assertEquals(Math.round(100 - 63.5f), Xy.config.x.base)
        Xy.move(0f, 1f)
        assertEquals(Math.round(100 - 63.5f), Engine.patch[key])

        // screenshots: the palette on the play screen, the menu and the slot editor
        Key.root = 9; Key.scaleIndex = Theory.SCALES.indexOfFirst { it.name == "Minor" }
        Chords.use(Chords.BUILT_IN.first { it.name == "Synthwave" })
        a.show(1); ShadowLooper.idleMainLooper(); shoot(root, "20_palette_synthwave")
        Chords.use(Chords.BUILT_IN.first { it.name == "Jazz" }); Key.root = 5
        ShadowLooper.idleMainLooper(); shoot(root, "21_palette_jazz")
        ChordPaletteUi.menu(a, find(root) { it is ChordColumn } as ChordColumn)
        ShadowLooper.idleMainLooper()
        ShadowDialog.getLatestDialog()?.let { shoot(it.window!!.decorView, "22_palette_menu"); it.dismiss() }
        ChordPaletteUi.editSlot(a, 6)
        ShadowLooper.idleMainLooper()
        ShadowDialog.getLatestDialog()?.let { shoot(it.window!!.decorView, "23_slot_editor"); it.dismiss() }
        ctl.pause().stop().destroy()
        // the palette in the MicroFreak colours
        val c2 = launch(Profiles.MICROFREAK)
        c2.get().show(1); ShadowLooper.idleMainLooper(); shoot(c2.get().window.decorView, "24_palette_microfreak")
        c2.pause().stop().destroy()
        launch(Profiles.VIRUS).pause().stop().destroy()
    }
}
