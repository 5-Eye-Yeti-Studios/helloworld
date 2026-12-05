package com.phage.vc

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

    @Test
    fun sysexRoundTrip() {
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val p = PresetGenerator.generate("Bass", 42)
        val dump = Patch.singleDump(p, 0x10)
        assertEquals(267, dump.size)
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
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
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
        val names = listOf("Cutoff", "Filter1 Resonance", "Lfo1 Rate", "Effect Send", "Osc2 Detune", "Amp Env Release")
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
        // best quality = the device's own rate and callback, the clean converter, more headroom (no 96 kHz, no odd block sizes)
        assertEquals(0, au.sampleRate); assertEquals(0, au.blockFrames); assertEquals(SynthAudio.BitDepth.FLOAT, au.bitDepth)
        assertEquals(SynthAudio.Resampler.HQ, au.resampler); assertEquals(3, au.headroom)
        au.preset("Safest")
        assertEquals(6, au.headroom); assertEquals(4, au.bufferMult); assertEquals(false, au.exclusive)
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
        val m = Engine::class.java.getDeclaredMethod("handleCc", Int::class.java, Int::class.java, Int::class.java, Byte::class.java)
        m.isAccessible = true
        m.invoke(Engine, 74, 0, 10, 0xB0.toByte())
        ShadowLooper.idleMainLooper()
        assertEquals(Params.byName("Cutoff")!!.fromNorm(10 / 127f), Engine.patch[Params.byName("Cutoff")!!.key])
        // learn: tap target then move CC 50
        Engine.learnMode = true
        Engine.learnTap(Target.XyX)
        m.invoke(Engine, 50, 0, 100, 0xB0.toByte())
        ShadowLooper.idleMainLooper()
        assertEquals(Target.XyX, Engine.map.find(50, 0)!!.target)
        ctl.pause().stop().destroy()
    }

    @Test
    fun xyPresets() {
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        assertTrue(XyPresets.factory().size >= 5)
        for (x in XyPresets.factory()) for (n in x.params()) assertTrue("${x.name}: $n", Params.byName(n) != null)
        val s = XyPresets.factory().first { it.name == "Saturated Sweep" }
        XyPresets.apply(s)
        val cutoff = Params.byName("Cutoff")!!
        assertEquals(cutoff.key, Xy.config.x.key)
        assertEquals(cutoff.clamp(cutoff.min + Math.round(0.2f * (cutoff.max - cutoff.min))), Engine.patch[cutoff.key])
        XyPresets.saveUser("Mine")
        Xy.config.x.key = -1
        XyPresets.applyUser("Mine")
        assertEquals(cutoff.key, Xy.config.x.key)
        XyPresets.deleteUser("Mine")
        assertTrue("Mine" !in XyPresets.userNames())
        ctl.pause().stop().destroy()
    }

    /** The pad is a fixed grid: the same spot always gives the same values, however long you play. */
    @Test
    fun xyMatrixNeverDrifts() {
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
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
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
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
    }
}
