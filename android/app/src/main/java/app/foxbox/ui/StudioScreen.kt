package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import app.foxbox.Studio
import app.foxbox.FireEscape
import app.foxbox.audio.Audio
import app.foxbox.audio.Engine
import app.foxbox.audio.XyState
import app.foxbox.blocks.Blocks
import app.foxbox.data.Macro
import app.foxbox.engines.SampleEngine
import app.foxbox.fx.Flower
import app.foxbox.seq.Clip
import app.foxbox.seq.Ticks
import app.foxbox.seq.Transport

/** What the screens need from the activity. */
interface Host {
    fun showProjects()
    fun showClibbins()
    /** The Arrangement view: the song laid out in time. */
    fun showFireEscape()
    /** Hold the tempo: tap tempo, metronome settings and tempo / key detection from a file. */
    fun tempoTools()
    /** Pop up the tuner listening to `source` (see Audio.tunerSource). */
    fun showTuner(source: Int)
    /** Load audio into "reflections", "leaves" or "pad<i>" (a Pickup pad). */
    fun pickAudio(target: String)
    fun toggleMic(target: String)
    fun micTarget(): String?
    fun clipMenu(clip: Clip)
    fun flowerMenu(f: Flower)
    fun chooseXyTarget(xy: XyState, isX: Boolean)
    fun midiMenu()
    fun bpmDialog()
    fun fileMenu()
    fun audioSettings()
    fun presetMenu(engineId: String)
    /** Bumble's imported wavetables: import a WAV into a slot, or clear one. */
    fun wavetableMenu()
    /** Hollows: your library of sounds for sound [slot] (save, import, load, export, delete); [after] when one is loaded. */
    fun hollowsSounds(slot: Int, after: () -> Unit)
    /** Pickup sample banks: load, save, import, share. */
    fun bankMenu()
    /** Chop a Pickup pad's sound across the pads. */
    fun chopMenu(pad: Int)
    fun addBlockMenu()
    /** Rename a clip or take (from Clibbins). */
    fun renameItem(id: String)
    /** Choose which input an audio track records. */
    fun channelInput(ch: Int)
    /** File, Audio and MIDI in one menu. */
    fun mainMenu()
    /** Dynamics and effects for audio track `ch` (0–2) or the master (3). */
    fun stripFx(ch: Int)
}

/**
 * The writing screen: the rail of blocks (hold one and drag it to the
 * tombstone to remove it; + adds one), the top bar (transport, tempo, the
 * block's own tools, ☰ Menu), the page, and the clip bar: record clips
 * and prepare them for Clibbins.
 */
@SuppressLint("ViewConstructor")
class StudioScreen(c: Context, private val host: Host) : FrameLayout(c) {
    private val pages = HashMap<String, View>()
    private val content = FrameLayout(c)
    private val drawer = FrameLayout(c)
    private val tabBtns = HashMap<String, Btn>()
    private val rail = LinearLayout(c)
    private val clipBar = LinearLayout(c)
    private val chips = LinearLayout(c)
    private val drag = DragLayer(c)
    /** The block in front's own tools (Sound, Presets, Load, Mic), at the right of the top bar. */
    private val instr = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
    private var drawerOpen = false

    init {
        // the wood-grain cabinet of an old projection TV, speaker cloth behind the rail and clip bar
        background = Tv.WoodDrawable()
        val body = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        rail.orientation = LinearLayout.VERTICAL
        rail.background = Tv.GrilleDrawable()
        rail.setPadding(Px.dp(4), Px.dp(4), Px.dp(2), Px.dp(4))
        body.addView(rail, lp(Px.dp(62), MATCH))

        val main = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        main.addView(topBar(c), lp(MATCH, Px.dp(BAR)))
        content.addView(drawer, LayoutParams(MATCH, MATCH))
        drawer.visibility = GONE
        main.addView(content, lp(MATCH, 0, 1f))
        clipBar.orientation = LinearLayout.HORIZONTAL
        clipBar.background = Tv.GrilleDrawable()
        clipBar.gravity = android.view.Gravity.CENTER_VERTICAL
        main.addView(clipBar, lp(MATCH, Px.dp(BAR)))
        body.addView(main, lp(0, MATCH, 1f))
        addView(body, LayoutParams(MATCH, MATCH))
        addView(drag, LayoutParams(MATCH, MATCH))
        select(Studio.page)
        onStudio { refresh() }
    }

    // ------------------------------------------------------------------ the rail of blocks

    private var railSig = ""
    private fun buildRail() {
        val sig = Studio.project.blocks.joinToString()
        if (sig == railSig) return
        railSig = sig
        rail.removeAllViews(); tabBtns.clear()
        Studio.project.blocks.forEach { id ->
            val b = Btn(context, "", Pal.accent(id)).apply {
                icon = Sprites.icon(id); onClick = { select(id) }
                onDrag = { x, y, phase -> dragBlock(id, x, y, phase) }
            }
            tabBtns[id] = b
            rail.addView(b, lp(Px.dp(56), 0, 1f))
        }
        if (Studio.canAddBlock) rail.addView(Btn(context, "+", Pal.AQUA).apply { onClick = { host.addBlockMenu() } }, lp(Px.dp(56), 0, 1f))
        val fl = Btn(context, "", Pal.accent(Studio.FLOWERS)).apply { icon = Sprites.icon(Studio.FLOWERS); onClick = { select(Studio.FLOWERS) } }
        tabBtns[Studio.FLOWERS] = fl
        rail.addView(fl, lp(Px.dp(56), 0, 1f))
        rail.addView(Btn(context, "", Pal.GREEN).apply { icon = Iso.iconClibbins; onClick = { host.showClibbins() } }, lp(Px.dp(56), 0, 1.2f))
        rail.addView(Btn(context, "", 0xFFB0503C.toInt()).apply { icon = Iso.iconFireEscape; onClick = { host.showFireEscape() } }, lp(Px.dp(56), 0, 1.2f))
        // Pages of removed blocks are dropped.
        pages.keys.filter { it != Studio.FLOWERS && it !in Studio.project.blocks }.forEach { content.removeView(pages.remove(it)) }
        if (Studio.page !in Studio.pages) select(Studio.pages.first())
    }

    private fun dragBlock(id: String, x: Float, y: Float, phase: Int) {
        when (phase) {
            0 -> drag.start(Sprites.icon(id), x, y)
            1 -> drag.move(x, y)
            2 -> { val hit = drag.overStone(); drag.end(); if (hit) Studio.removeBlock(id) }
            else -> drag.end()
        }
    }

    // ------------------------------------------------------------------ top bar

    private lateinit var playBtn: Btn

    private lateinit var songBtn: Btn
    /** The song's macro keys, in the scrolling part of the top bar. */
    private lateinit var macroRow: LinearLayout
    private var macroSig = ""
    private lateinit var metroBtn: Btn
    /** The tempo box: redrawn on every change, since Noodle Forge and the tempo tools set the tempo from elsewhere. */
    private var bpmBox: View? = null
    private lateinit var nameBtn: Btn

    /** A phone too narrow for the whole top bar: it goes compact so every button stays in view. */
    /** Short screens (under 390dp tall) get slimmer top and clip bars, leaving the instruments more room. */
    private val short: Boolean get() = resources.displayMetrics.heightPixels / Px.density < 390f
    private val BAR get() = if (short) 40 else 48
    private val KEY get() = if (short) 38 else 44

    private val narrow: Boolean get() {
        val dm = resources.displayMetrics
        return maxOf(dm.widthPixels, dm.heightPixels) / Px.density < 800f
    }

    private fun topBar(c: Context): View {
        val t = Audio.transport
        nameBtn = Btn(c, Studio.project.name, Pal.BROWN).apply { if (narrow) maxW = 54 }.apply { onClick = { Studio.save(true); host.showProjects() } }
        playBtn = Btn(c, "▶", Pal.AQUA, 40).apply { onClick = { Studio.play() } }
        val stopBtn = Btn(c, "■", Pal.BROWN_L, 40).apply { onClick = { Studio.stop() } }
        // song record: everything played (and the armed audio tracks) straight onto the Arrangement view
        songBtn = Btn(c, "● Song", Snes.RED).apply { onClick = { FireEscape.recordSong() } }
        // Macros: set up the song's Follow / Drop / Queue keys (fixed beside the menu when there's room)
        val macrosBtn = Btn(c, "Macros", Snes.PURPLE).apply { if (narrow) maxW = 58; onClick = { MacroUi.open(context as android.app.Activity) } }
        macroRow = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        macroSig = ""
        val bpm = Stepper(c, "BPM", if (narrow) 78 else 92, { Studio.project.bpm.toInt().toString() }) { Studio.setBpm(Studio.project.bpm + it) }
        bpm.onMiddle = { host.bpmDialog() }
        bpmBox = bpm
        bpm.onLong = { host.tempoTools() }
        metroBtn = Btn(c, "Click", Pal.AQUA).apply { onClick = { Studio.setMetronome(!t.metronome) } }
        val left = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        // (on narrow phones the metronome switch lives in the tempo's long-press menu, so everything fits)
        (if (narrow) listOf(nameBtn, playBtn, stopBtn, songBtn, macrosBtn) else listOf(nameBtn, playBtn, stopBtn, songBtn)).forEach { left.addView(it, lp(WRAP, Px.dp(KEY))) }
        left.addView(macroRow, lp(WRAP, Px.dp(KEY)))
        (if (narrow) listOf(Position(c), bpm) else listOf(Position(c), bpm, metroBtn)).forEach { left.addView(it, lp(WRAP, Px.dp(KEY))) }
        left.addView(View(c), lp(Px.dp(if (narrow) 1 else 10), 1))
        left.addView(instr, lp(WRAP, Px.dp(KEY)))
        val menu = Btn(c, if (narrow) "☰" else "☰ Menu", Snes.PURPLE, if (narrow) 44 else 0).apply { onClick = { host.mainMenu() } }
        return LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(left) }, lp(0, Px.dp(BAR), 1f))
            if (!narrow) addView(macrosBtn, lp(WRAP, Px.dp(KEY)))
            addView(menu, lp(WRAP, Px.dp(KEY)))
            // the corner where the radio and notebook keys live
            setPadding(0, 0, (TopKeys.WIDTH + NoodlerKey.WIDTH + Px.dp(4f)).toInt(), 0)
        }
    }

    /** The macro keys: rebuilt when the song's macros change; lit while a Follow is in force or a Queue waits. */
    private fun refreshMacros() {
        val all = Studio.project.macros
        val sig = all.joinToString { it.id + it.kind + it.name } + System.identityHashCode(Studio.project)
        if (sig != macroSig) {
            macroSig = sig
            macroRow.removeAllViews()
            all.forEach { m ->
                macroRow.addView(Btn(context, MacroUi.label(m, all), MacroUi.lit(m)).apply {
                    stacked = true; face = MacroUi.face(m, all); tag = m.id
                    // (by id: setting a macro up again puts a new copy in its place)
                    onClick = { Studio.macro(m.id)?.let { Studio.fireMacro(it) } }
                    onLong = { Studio.macro(m.id)?.let { MacroUi.edit(context as android.app.Activity, it) } }
                }, lp(WRAP, Px.dp(KEY)))
            }
        }
        for (i in 0 until macroRow.childCount) {
            val b = macroRow.getChildAt(i) as Btn
            val m = Studio.macro(b.tag as String) ?: continue
            when (m.kind) {
                Macro.Kind.FOLLOW -> { b.on = m.id in Studio.project.follows; b.blink = false }
                Macro.Kind.QUEUE -> { val w = Studio.queueArmed(m); b.on = w; b.blink = w }
                Macro.Kind.DROP -> b.on = false
                Macro.Kind.PICKUP -> { b.on = Studio.pickedUp(m); b.blink = false }
                Macro.Kind.SHIFT -> { b.on = Studio.shifted(m); b.blink = false }
                // listening: blinks; ready: flickers violet, teal and sky like an exotic; melting: blinks lit
                Macro.Kind.MELT -> { val st = Studio.meltState(m); b.exotic = st == 2; b.on = st == 1 || st == 3 || st == 4; b.blink = st == 1 || st == 3 }
            }
        }
    }

    /** Bar.beat counter with record / count-in status. */
    private inner class Position(c: Context) : PixelView(c) {
        private val p = Px.text(13f, Pal.CREAM)
        init { animated = true }
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(Px.dp(if (narrow) 64 else 80), Px.dp(KEY))
        override fun paint(c: Canvas) {
            val t = Audio.transport
            val counting = (t.rec == Transport.Rec.ARMED && t.tick < t.recStart) || t.audioRec == Transport.Rec.ARMED || (t.sampRec == Transport.Rec.ARMED && t.tick < 0)
            val recording = t.rec == Transport.Rec.RECORDING || t.audioRec == Transport.Rec.RECORDING || t.sampRec == Transport.Rec.RECORDING
            val bg = when { recording -> Pal.ORANGE_D; counting -> Pal.ORANGE_L; else -> Tv.BEZEL }
            c.pixelBox(u, u, width - u, height - u, bg)
            val s = when {
                counting -> "count ${t.beat + 1}"
                !t.playing -> "stopped"
                else -> "${t.bar + 1}.${t.beat + 1}" + if (recording) " REC" else ""
            }
            p.textSize = Px.dp(13f)
            c.textFit(s, width / 2f, height / 2f, width - Px.dp(8f), p)
        }
    }

    // ------------------------------------------------------------------ pages

    private fun select(id: String) {
        Studio.select(id)
        val page = pages.getOrPut(id) { buildPage(id) }
        for (i in 0 until content.childCount) content.getChildAt(i).let { if (it !== drawer) it.visibility = GONE }
        if (page.parent == null) content.addView(page, 0, LayoutParams(MATCH, MATCH))
        page.visibility = VISIBLE
        closeDrawer()
        buildClipBar()
        refresh()
    }

    private fun buildPage(id: String): View = when (id) {
        "minds" -> MindsPage(context, host).apply { setPadding(Px.dp(4), Px.dp(4), Px.dp(4), Px.dp(4)) }
        "hollows" -> HollowsPage(context, host).apply { setPadding(Px.dp(4), Px.dp(4), Px.dp(4), Px.dp(4)) }
        "pickup" -> PickupPage(context, host)
        Studio.FLOWERS -> FlowersPage(context, host)
        else -> InstrumentPage(context, id, host)
    }

    // ------------------------------------------------------------------ the clip bar

    private var soundBtn: Btn? = null
    private var micBtn: Btn? = null
    private var auditionBtn: Btn? = null
    private var procRec: Btn? = null
    private var clipBarBuilt = false

    private fun bar(v: View) = clipBar.addView(v, lp(WRAP, Px.dp(KEY)))

    private fun buildClipBar() {
        val c = context
        clipBar.removeAllViews(); instr.removeAllViews()
        soundBtn = null; micBtn = null; auditionBtn = null; procRec = null
        (chips.parent as? android.view.ViewGroup)?.removeView(chips)
        clipBarBuilt = true
        if (Studio.page == Studio.FLOWERS) {
            auditionBtn = Btn(c, "Audition", Pal.AQUA).apply { onClick = { Studio.setAudition(!Studio.auditioning) } }.also { bar(it) }
            bar(Btn(c, "+ New flower", Pal.ORANGE).apply { onClick = { Studio.newFlower() } })
            return
        }
        val e = Studio.current
        // the block's own tools, up in the top bar
        fun tool(v: View) = instr.addView(v, lp(WRAP, Px.dp(KEY)))
        soundBtn = Btn(c, "Sound Design", Pal.accent(e.id)).apply { stacked = true; onClick = { if (drawerOpen) closeDrawer() else openDrawer(e) } }.also { tool(it) }
        // (on narrow phones Presets lives in the Sound drawer, so the top bar fits)
        if (!narrow) tool(Btn(c, "Presets", Pal.accent(e.id)).apply { onClick = { host.presetMenu(e.id) } })
        // (samplers' Load and Mic live on the instrument page itself, above the chords, always in view)
        // record clips for the block in front; they go straight into the Clip Launcher
        procRec = Btn(c, "● Record clip", Snes.RED).apply { onClick = { Studio.recordMidi() } }.also { bar(it) }
        bar(Stepper(c, "Clip length", 104, { "${Studio.barsFor(e)} bar" + if (Studio.barsFor(e) > 1) "s" else "" }) { Studio.setBarsFor(e, Studio.barsFor(e) + it) })
        chips.orientation = LinearLayout.HORIZONTAL
        clipBar.addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, lp(0, Px.dp(KEY), 1f))
        chipSig = ""
    }

    private var chipSig = ""
    private fun refreshChips() {
        val e = Studio.current
        val clips = Studio.clipsFor(e)
        val sel = Studio.selectedClip
        val sig = e.id + clips.joinToString { it.id + it.name + it.bars + Studio.isPlaying(it) + Studio.isCued(it) + it.muted } + sel?.id
        if (sig == chipSig) return
        chipSig = sig
        chips.removeAllViews()
        if (clips.isEmpty()) chips.addView(Btn(context, "No clips yet: ● Record clip", Pal.BROWN), lp(WRAP, Px.dp(KEY)))
        clips.forEach { clip ->
            val playing = Studio.isPlaying(clip)
            val cued = Studio.isCued(clip)
            val label = (if (playing) "▶ " else if (cued) "◆ " else "") + clip.name + " · ${fmtBars(clip)}"
            chips.addView(Btn(context, label, Pal.accent(clip.engine)).apply {
                on = cued || playing; icon = Sprites.icon(clip.engine)
                // tap highlights it (one per instrument); Play or ● Record clip starts every highlighted clip together
                onClick = { Studio.cueClip(clip) }
                onLong = { host.clipMenu(clip) }
            }, lp(WRAP, Px.dp(KEY)))
        }
    }
    private fun fmtBars(c: Clip) = if (c.lengthTicks % Ticks.BAR == 0) "${c.lengthTicks / Ticks.BAR}b" else "%.1fb".format(c.bars)

    private fun refresh() {
        buildRail()
        if (Studio.page != Studio.FLOWERS && !clipBarBuilt) buildClipBar()
        val t = Audio.transport
        tabBtns.forEach { (id, b) -> b.on = id == Studio.page }
        nameBtn.text = Studio.project.name
        playBtn.on = t.playing
        val song = FireEscape.songRecording
        val counting = t.rec == Transport.Rec.ARMED || t.audioRec == Transport.Rec.ARMED
        songBtn.on = song; songBtn.blink = song && counting
        val st = if (!song) "● Song" else if (counting) "count-in…" else "■ Song"
        if (songBtn.text != st) { songBtn.text = st; songBtn.requestLayout() }
        refreshMacros()
        val rec = t.rec != Transport.Rec.OFF && !FireEscape.songRecording
        procRec?.let { b ->
            b.on = rec; b.blink = rec && t.rec == Transport.Rec.ARMED
            b.text = when { rec && t.rec == Transport.Rec.ARMED -> "count-in…"; rec -> "■ Stop"; else -> "● Record clip" }
            b.requestLayout()
        }
        metroBtn.on = t.metronome
        bpmBox?.invalidate()
        micBtn?.let { b ->
            val on = host.micTarget() == Studio.current.id
            b.on = on; b.blink = on && t.sampRec != Transport.Rec.RECORDING
            b.text = when {
                !on -> "Mic"
                t.sampRec == Transport.Rec.ARMED -> if (t.tick < 0) "count-in…" else "next bar…"
                t.sampEnd >= 0 -> "ending on bar…"
                else -> "■ Stop mic"
            }
            b.requestLayout()
        }
        auditionBtn?.let { it.on = Studio.auditioning }
        if (Studio.page != Studio.FLOWERS) refreshChips()
        listOf(nameBtn, playBtn, metroBtn).forEach { it.requestLayout(); it.invalidate() }
        for (i in 0 until clipBar.childCount) clipBar.getChildAt(i).invalidate()
        for (i in 0 until instr.childCount) instr.getChildAt(i).invalidate()
    }

    // ------------------------------------------------------------------ sound drawer

    /** Screenshot runs (`--es sound 1`): open the selected block's sound design drawer. */
    fun openSoundForCheck(scrollDp: Int = 0) {
        if (!drawerOpen) runCatching { openDrawer(Studio.current) }
        // (and scrolled along, to see the panels ghost out under the keys)
        if (scrollDp > 0) postDelayed({ firstScroller(drawer)?.scrollBy(Px.dp(scrollDp), 0) }, 400)
    }
    private fun firstScroller(v: View): HorizontalScrollView? = when (v) {
        is HorizontalScrollView -> v
        is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { firstScroller(v.getChildAt(it)) }
        else -> null
    }

    private fun openDrawer(e: Engine) {
        drawerOpen = true; soundBtn?.on = true
        drawer.removeAllViews()
        if (e is app.foxbox.audio.Patchable) {
            // Gusts and Bumble have their own: patch cords (and Gusts' left / right voice sets, Bumble's tables)
            drawer.setBackgroundColor(0)
            val extra = if (e is app.foxbox.engines.Bumble) listOf("Tables…" to { host.wavetableMenu() }) else emptyList()
            drawer.addView(CordSound(context, e, { closeDrawer() }, { host.presetMenu(e.id) }, extra), LayoutParams(MATCH, MATCH))
            drawer.visibility = VISIBLE; drawer.bringToFront()
            return
        }
        drawer.setBackgroundColor(Pal.alpha(Snes.INK, 0.6f))
        // the panels scroll under a fixed column of keys on the left, ghosting out before they reach it
        val strip = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(Px.dp(SoundKeys.START), Px.dp(6), Px.dp(6), Px.dp(6)) }
        var k = 0
        e.p.sections.forEach { (name, params) ->
            // the drum blocks show only the whole kit's settings and effects here; each drum or instrument
            // has its own Sound design window on the page
            // the step sequencer lives on the instrument page, not here; Leaves plays its expression from the XY pad
            if (name == "XY Pad" || name.endsWith("Sequencer") || (e.id == "leaves" && name == "Expression") || name.startsWith("Pad ") || (e === Audio.minds && name in app.foxbox.engines.Minds.DRUMS) ||
                (e.id == "hollows" && name.startsWith("Instrument "))) return@forEach
            val col = Snes.accent(k++)
            val panel = Panel(context, name, accent = col)
            // Surf: which strings its oscillator plays on, a string at a time
            if (name == "Osc Strings" && e is app.foxbox.engines.Surf) {
                panel.addView(OscStringPicker(context, e, col), lp(Px.dp(240), Px.dp(64)))
                strip.addView(panel, lp(WRAP, WRAP).apply { rightMargin = Px.dp(6) })
                return@forEach
            }
            val flow = Flow(context)
            params.forEach { flow.addView(Knob(context, it, col)) }
            panel.addView(flow, lp(Px.dp(74) * ((params.size + 1) / 2), WRAP))
            strip.addView(panel, lp(WRAP, WRAP).apply { rightMargin = Px.dp(6) })
            // Reflections and Leaves: a tuner beside the Sample settings, switched on and off like Pickup's pad tuner
            // (Leaves playing Reflections' sample is tuned from that sample)
            if (name == "Sample" && (e.id == "reflections" || e.id == "leaves") && e is SampleEngine) {
                val tp = Panel(context, "Tuner", accent = col)
                val t = SampleTuner(context, e) {
                    if (e is app.foxbox.engines.Leaves && e.source.value.toInt() == 1) (Audio.engine("reflections") as? SampleEngine ?: e) else e
                }
                tp.addView(t, lp(Px.dp(190), Px.dp(76)))
                tp.addView(PickupPage.SlideSwitch(context, { SampleTuner.on }) { SampleTuner.on = it; t.invalidate() }, lp(Px.dp(190), Px.dp(30)).apply { topMargin = Px.dp(3) })
                strip.addView(tp, lp(WRAP, WRAP).apply { rightMargin = Px.dp(6) })
            }
        }
        drawer.addView(FadeLeft(context).apply { addView(HorizontalScrollView(context).apply { addView(strip) }, LayoutParams(MATCH, MATCH)) }, LayoutParams(MATCH, MATCH))
        drawer.addView(SoundKeys.column(context, e, { closeDrawer() }, { host.presetMenu(e.id) }), SoundKeys.columnParams())
        drawer.visibility = VISIBLE
        drawer.bringToFront()
    }

    private fun closeDrawer() {
        if (!drawerOpen) return
        drawerOpen = false
        soundBtn?.on = false
        drawer.visibility = GONE
        Studio.save()
    }
}

/** Overlay while a block is being dragged: the ghost icon and the R.I.P. tombstone. */
@SuppressLint("ViewConstructor")
class DragLayer(c: Context) : PixelView(c) {
    private var icon: Sprite? = null
    private var x = 0f; private var y = 0f
    private val loc = IntArray(2)
    private val ripP = Px.text(11f, Pal.CREAM, headFont = true)
    private val stone = FloatArray(4)

    init { isClickable = false; visibility = GONE }

    fun start(s: Sprite, rx: Float, ry: Float) { icon = s; visibility = VISIBLE; animated = true; move(rx, ry) }
    fun move(rx: Float, ry: Float) { getLocationOnScreen(loc); x = rx - loc[0]; y = ry - loc[1]; invalidate() }
    fun end() { icon = null; animated = false; visibility = GONE }
    fun overStone() = x in stone[0]..stone[2] && y in stone[1]..stone[3]

    override fun paint(c: Canvas) {
        val ic = icon ?: return
        val h = minOf(height / 3.2f, Px.dp(190f))
        val cx = width / 2f; val bottom = height - Px.dp(8f)
        stone[0] = cx - h * 0.6f; stone[1] = bottom - h * 1.1f; stone[2] = cx + h * 0.6f; stone[3] = bottom
        with(Iso) { c.tombstone(cx, bottom, h, overStone(), ripP) }
        c.spriteCentered(ic, x, y - Px.dp(30f), Px.u * 1.4f, alpha = 220)
    }
    override fun onTouchEvent(event: android.view.MotionEvent?) = false
}
