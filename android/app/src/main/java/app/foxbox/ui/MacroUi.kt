package app.foxbox.ui

import android.app.Activity
import app.foxbox.Studio
import app.foxbox.audio.Audio
import app.foxbox.blocks.Blocks
import app.foxbox.data.Macro
import app.foxbox.seq.Harmony

/**
 * The Macros menus, step by step: Follow and Pick-up (what follows → how far / which chord → hold or move → roster →
 * each instrument's style), Melt (the clip → bars → how it comes apart),
 * Drop (what it keeps) and Queue (clips → sequencers → follows → drops → a flower → when).
 */
object MacroUi {
    /** Each kind's colours: a key gets the next one along, so two of a kind never look alike. */
    private val FACES = mapOf(
        Macro.Kind.FOLLOW to intArrayOf(Pal.AQUA_L, 0xFFA9D8F0.toInt(), Pal.GREEN_L, 0xFFC4E8D8.toInt(), 0xFF9FC4E0.toInt()),
        Macro.Kind.PICKUP to intArrayOf(0xFFB8E0A0.toInt(), 0xFFD2EBA8.toInt(), 0xFFA6D6B4.toInt(), 0xFFC9E6C0.toInt(), 0xFFDDEFB0.toInt()),
        Macro.Kind.SHIFT to intArrayOf(0xFFB4C8F0.toInt(), 0xFFC8D4EE.toInt(), 0xFFA8BCE8.toInt(), 0xFFD4DCF4.toInt(), 0xFF9CB4E2.toInt()),
        Macro.Kind.MELT to intArrayOf(0xFFF0B8A8.toInt(), 0xFFF5C9B0.toInt(), 0xFFE8A8B8.toInt(), 0xFFF2D0C0.toInt(), 0xFFEEB0A0.toInt()),
        Macro.Kind.DROP to intArrayOf(Pal.SUN, Pal.ORANGE_L, Pal.HONEY, 0xFFF2CFA0.toInt(), Pal.ROSE),
        Macro.Kind.QUEUE to intArrayOf(0xFFC9B6EC.toInt(), 0xFFE6B3D6.toInt(), 0xFFB7BEF0.toInt(), 0xFFD9C9F2.toInt(), 0xFFEFB8C8.toInt()),
    )
    private val LIT = mapOf(Macro.Kind.FOLLOW to Pal.AQUA_D, Macro.Kind.PICKUP to Pal.GREEN_D, Macro.Kind.DROP to Pal.ORANGE_D,
        Macro.Kind.QUEUE to Snes.PURPLE_D, Macro.Kind.MELT to Pal.ROSE, Macro.Kind.SHIFT to 0xFF3A5A9A.toInt())

    fun face(m: Macro, all: List<Macro>): Int {
        val k = all.filter { it.kind == m.kind }.indexOf(m).coerceAtLeast(0)
        val f = FACES.getValue(m.kind)
        return f[k % f.size]
    }
    fun lit(m: Macro) = LIT.getValue(m.kind)
    /** What the key says: its type over its name or number. */
    fun label(m: Macro, all: List<Macro>) = "${m.kind.label} ${m.tag(all)}"

    private val macros get() = Studio.project.macros

    /** The Macros key: the project's macros, and new ones. */
    fun open(a: Activity) {
        val d = SnesDialog(a, "Macros (${macros.size} of ${Macro.MAX})")
        d.message(
            if (macros.isEmpty()) "One-press performance moves for this project, on the top bar. Follow: switch it on, then hold notes or a chord on an instrument and change instrument, and it joins in following you. Pick-up: its whole roster starts following you at once. Shift: everything moves to a new way of following at once (and it can change key); followers it doesn't cover let go. Drop stops everything but the open instrument (and what you keep). Queue waits for the bar, then launches clips and sequencers, switches Follows and Pick-ups on, fires Drops and changes a flower. Melt (experimental) melts the clip playing on an instrument into another."
            else "Tap a macro to change it. On the top bar: tap to fire, hold to change."
        )
        macros.forEachIndexed { i, m -> d.item("${label(m, macros)}: ${m.about()}", Snes.accent(i)) { edit(a, m) } }
        if (!app.foxbox.data.Entitlements.full && macros.size >= app.foxbox.data.Entitlements.FREE_MACROS) {
            d.item("+ More macros (full version)", Snes.GREEN) { UpgradeDialog.show(a, "The free version keeps ${app.foxbox.data.Entitlements.FREE_MACROS} macro in a song.") }
        } else if (macros.size < Macro.MAX) {
            d.item("+ New Follow", Snes.GREEN) { follow(a, Macro(kind = Macro.Kind.FOLLOW), true) }
            d.item("+ New Pick-up", Snes.GREEN) { follow(a, Macro(kind = Macro.Kind.PICKUP), true) }
            d.item("+ New Shift", Snes.GREEN) { shift(a, Macro(kind = Macro.Kind.SHIFT), true) }
            d.item("+ New Drop", Snes.YELLOW) { drop(a, Macro(kind = Macro.Kind.DROP), true) }
            d.item("+ New Queue", Snes.PURPLE) { queue(a, Macro(kind = Macro.Kind.QUEUE), true) }
            d.item("+ New Melt (experimental)", Snes.RED) { melt(a, Macro(kind = Macro.Kind.MELT), true) }
        }
        d.key("Close", Snes.RED, then = null).show()
    }

    /** One macro: set it up again, name it, move it, or delete it. */
    fun edit(a: Activity, m: Macro) {
        val d = SnesDialog(a, label(m, macros)).message(m.about())
        d.item("Set it up again…", Snes.GREEN) {
            // (set up on a copy: backing out part-way leaves the macro as it was)
            val c = Macro.fromJson(m.toJson()) ?: return@item
            when (c.kind) {
                Macro.Kind.FOLLOW, Macro.Kind.PICKUP -> follow(a, c, false); Macro.Kind.DROP -> drop(a, c, false)
                Macro.Kind.SHIFT -> shift(a, c, false)
                Macro.Kind.QUEUE -> queue(a, c, false); Macro.Kind.MELT -> melt(a, c, false)
            }
        }
        d.item("Name it…", Snes.YELLOW) {
            SnesDialog.text(a, "A short name (up to 5 letters)", m.name) { s ->
                m.name = s.filter { !it.isWhitespace() }.take(5); Studio.updateMacro(m)
            }
        }
        val i = macros.indexOf(m)
        if (i > 0) d.item("Move left", Snes.PURPLE) { macros.removeAt(i); macros.add(i - 1, m); Studio.updateMacro(m) }
        if (i in 0 until macros.size - 1) d.item("Move right", Snes.PURPLE) { macros.removeAt(i); macros.add(i + 1, m); Studio.updateMacro(m) }
        d.item("Delete", Snes.RED) {
            SnesDialog.ask(a, "Delete ${label(m, macros)}?", "Queues that use it let it go.", "Keep" to null, "Delete" to { Studio.deleteMacro(m) })
        }
        d.key("Close", Snes.RED, then = null).show()
    }

    private fun finish(m: Macro, new: Boolean) { if (new) Studio.addMacro(m) else Studio.replaceMacro(m) }

    /**
     * Pick any number of [items] (ticked ones in [chosen]); Next passes the ticks on. Each tap redraws the list
     * with the item ticked or not.
     */
    private fun pickMany(a: Activity, title: String, msg: String, items: List<String>, chosen: Set<Int>, next: (Set<Int>) -> Unit) {
        val d = SnesDialog(a, title).message(if (items.isEmpty()) "$msg\n\nThere are none in this project yet." else msg)
        items.forEachIndexed { i, s -> d.item(s, Snes.accent(i), i in chosen) { pickMany(a, title, msg, items, if (i in chosen) chosen - i else chosen + i, next) } }
        d.key("Cancel", Snes.RED, then = null)
        d.key(if (chosen.isEmpty()) "None ▶" else "Next ▶", Snes.GREEN) { next(chosen) }
        d.show()
    }

    // ------------------------------------------------------------------ Shift

    /** Shift: how its instruments come in (Pick-up or Follow style), a key change or none, then the Follow steps. */
    private fun shift(a: Activity, m: Macro, new: Boolean) {
        val modes = Macro.ShiftMode.values()
        SnesDialog.choose(a, "Shift: how do its instruments come in?", modes.map { "${it.label}: ${it.about}" }, if (new) -1 else m.shiftMode.ordinal) { i ->
            m.shiftMode = modes[i]; shiftKey(a, m, new)
        }
    }

    private fun shiftKey(a: Activity, m: Macro, new: Boolean) {
        val roots = (0 until 12).toList()
        SnesDialog.choose(a, "Shift: change key?", listOf("No key change") + roots.map { "Key to ${app.foxbox.seq.Theory.noteName(it)}…" },
            if (m.keyRoot < 0) 0 else m.keyRoot + 1) { i ->
            if (i == 0) { m.keyRoot = -1; m.keyScale = -1; follow(a, m, new); return@choose }
            m.keyRoot = roots[i - 1]
            val scales = app.foxbox.seq.Theory.SCALES
            SnesDialog.choose(a, "Shift: key to ${app.foxbox.seq.Theory.noteName(m.keyRoot)}, which scale?", listOf("Keep the scale playing then") + scales.map { it.name },
                if (m.keyScale in scales.indices) m.keyScale + 1 else 0) { j ->
                m.keyScale = j - 1; follow(a, m, new)
            }
        }
    }

    // ------------------------------------------------------------------ Follow

    private fun follow(a: Activity, m: Macro, new: Boolean) {
        SnesDialog.choose(a, "${m.kind.label}: what goes along with you?", listOf(
            "Notes: a note answers each note you play",
            "Chords: a chord answers each chord you play",
            "Both: notes and chords",
        ), if (new) -1 else when (m.what) { Macro.What.NOTES -> 0; Macro.What.CHORDS -> 1; Macro.What.BOTH -> 2 }) { i ->
            m.what = arrayOf(Macro.What.NOTES, Macro.What.CHORDS, Macro.What.BOTH)[i]
            if (m.notes) steps(a, m, new) else chords(a, m, new)
        }
    }

    private fun steps(a: Activity, m: Macro, new: Boolean) {
        val opts = (7 downTo -7).toList()
        SnesDialog.choose(a, "Notes: how many steps away?", opts.map { s ->
            when (s) { 0 -> "0: the same note"; else -> (if (s > 0) "+$s up" else "$s down") }
        }, opts.indexOf(m.steps)) { i ->
            m.steps = opts[i]
            SnesDialog.choose(a, "Steps of the scale, or semitones?", listOf(
                "Diatonic: steps of the project's scale (stays in key)",
                "Chromatic: semitones (any note)",
            ), if (m.chromatic) 1 else 0) { j ->
                m.chromatic = j == 1
                if (m.chords) chords(a, m, new) else motion(a, m, new)
            }
        }
    }

    private fun chords(a: Activity, m: Macro, new: Boolean) {
        SnesDialog.choose(a, "Chords: the same chord, or a complementary one?", listOf(
            "Same: it plays your chord",
            "Complementary: a chord related to yours…",
        ), if (m.profile == Harmony.Profile.SAME) 0 else 1) { i ->
            if (i == 0) { m.profile = Harmony.Profile.SAME; motion(a, m, new); return@choose }
            val ps = Harmony.Profile.values().filter { it != Harmony.Profile.SAME }
            SnesDialog.choose(a, "Pick a relation", ps.map { it.label }, ps.indexOf(m.profile)) { j ->
                m.profile = ps[j]; motion(a, m, new)
            }
        }
    }

    private fun motion(a: Activity, m: Macro, new: Boolean) {
        val ms = Macro.Motion.values()
        SnesDialog.choose(a, "Hold last, or harmony?", ms.map { "${it.label}: ${it.about}" }, m.motion.ordinal) { i ->
            m.motion = ms[i]; roster(a, m, new)
        }
    }

    /** The roster: which instruments follow (a Follow may leave it empty for any instrument; a Pick-up needs some). */
    private fun roster(a: Activity, m: Macro, new: Boolean) {
        val blocks = Audio.active.filter { Blocks.get(it.id)?.melodic == true }
        val pick = m.pickStyle
        val shift = m.kind == Macro.Kind.SHIFT
        val lead = if (shift) "Pressing the Shift drops any follower not ticked here, switches other Follows off and moves the rest to this way of following. " else ""
        pickMany(a, if (pick) "${m.kind.label}: its roster" else "${m.kind.label}: who can join?",
            lead + if (pick) "Pressing it makes all of these follow the instrument you're playing, from your next note or chord (nothing sounds on the press). Press again to let them go."
            else "While it's on, an instrument you hold and leave joins it. Choose none for any instrument." + if (shift) "" else " Different Follows for different instruments can be on together.",
            blocks.map { it.title }, blocks.indices.filter { blocks[it].id in m.players }.toSet()) { set ->
            if (pick && set.isEmpty()) { Studio.message("${m.kind.label} in Pick-up style needs at least one instrument"); roster(a, m, new); return@pickMany }
            m.players.clear(); m.players += set.sorted().map { blocks[it].id }
            m.styles.keys.retainAll((m.players + "*").toSet())
            style(a, m, new, m.players.ifEmpty { listOf("*") }, 0)
        }
    }

    /** Each roster instrument's own way of following: notes (staccato, mirror, drone), chords (first only, every strike), strum. */
    private fun style(a: Activity, m: Macro, new: Boolean, ids: List<String>, i: Int, gotNote: Boolean = false, gotChord: Boolean = false) {
        if (i >= ids.size) { finish(m, new); return }
        val id = ids[i]
        val st = m.styles.getOrPut(id) { Macro.Style() }
        val name = if (id == "*") "every instrument" else Audio.active.firstOrNull { it.id == id }?.title ?: id
        val d = SnesDialog(a, "How $name follows (${i + 1} of ${ids.size})")
        val again = { style(a, m, new, ids, i, gotNote, gotChord) }
        // once this instrument has each choice it needs, on to the next (after the last one, it's saved and closes)
        fun chose(note: Boolean, chord: Boolean) {
            val n = gotNote || note || !m.notes; val c = gotChord || chord || !m.chords
            if (n && c) style(a, m, new, ids, i + 1) else style(a, m, new, ids, i, n, c)
        }
        d.message(listOfNotNull("Strum off first if you want it.".takeIf { m.notes }, "Notes: pick one.".takeIf { m.notes && !gotNote }, "Chords: pick one.".takeIf { m.chords && !gotChord }).joinToString(" ") +
            if (i == ids.size - 1) " Then it's saved and this closes." else " Then it's on to the next instrument.")
        if (m.notes) {
            d.item("Strum off: it doesn't answer the strum pad", Snes.YELLOW, st.strumOff) { st.strumOff = !st.strumOff; again() }
            Macro.NoteStyle.values().forEachIndexed { k, ns -> d.item("Notes · ${ns.label}: ${ns.about}", Snes.accent(k), st.note == ns) { st.note = ns; chose(true, false) } }
        }
        if (m.chords) Macro.ChordStyle.values().forEachIndexed { k, cs -> d.item("Chords · ${cs.label}: ${cs.about}", Snes.accent(k + 3), st.chord == cs) { st.chord = cs; chose(false, true) } }
        d.key("Cancel", Snes.RED, then = null)
        d.key(if (i == ids.size - 1) "Done" else "Next ▶", Snes.GREEN) { style(a, m, new, ids, i + 1) }
        d.show()
    }

    // ------------------------------------------------------------------ Melt

    /** Melt: the scene it melts into (any clips), over how many bars, and how it comes apart on the way. */
    private fun melt(a: Activity, m: Macro, new: Boolean) {
        val clips = Studio.project.clips.filter { !it.jam && !it.arr }
        if (clips.isEmpty()) { Studio.message("Melt needs clips to melt into: record some first"); return }
        pickMany(a, "Melt: into which scene?", "Tick the clips the music becomes (any instruments). Whatever is playing when you press Melt is what melts into them; an instrument with nothing to become ghosts out, one with nothing playing grows in.",
            clips.map { "${it.name} (${Audio.engine(it.engine).title})" }, clips.indices.filter { clips[it].id in m.targets }.toSet()) { set ->
            if (set.isEmpty()) { Studio.message("Tick at least one clip to melt into"); melt(a, m, new); return@pickMany }
            m.targets.clear(); m.targets += set.sorted().map { clips[it].id }
            val opts = (1..8).toList()
            SnesDialog.choose(a, "Melt: over how many bars?", opts.map { "$it bar${if (it == 1) "" else "s"}" }, opts.indexOf(m.bars)) { j ->
                m.bars = opts[j]; meltKnobs(a, m, new)
            }
        }
    }

    private fun meltKnobs(a: Activity, m: Macro, new: Boolean) {
        val ps = app.foxbox.audio.Params()
        val knobs = app.foxbox.seq.Melt.CONTROLS.map { c -> ps.num(c.id, c.name, 0f, 1f, m.melt[c.id] ?: c.def, app.foxbox.audio.Fmt.PCT) }
        val d = SnesDialog(a, "Melt: how it comes apart")
        d.message("Press Melt and it listens to the scene playing and works out the melt; its key flickers when it's ready. Press again and, at the next bar, the scene melts into yours through ${m.bars} bar${if (m.bars == 1) "" else "s"} of made-up notes: it starts like the old scene, comes apart in the middle and lands on the new one, kept in key and on the beat. Each knob is a way of coming apart: " +
            app.foxbox.seq.Melt.CONTROLS.joinToString("; ") { "${it.name}: ${it.about}" } + ".")
        val grid = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.VERTICAL }
        knobs.chunked(4).forEachIndexed { row, ks ->
            grid.addView(android.widget.LinearLayout(a).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                ks.forEachIndexed { k, p -> addView(Knob(a, p, Snes.accent(row * 4 + k))) }
            })
        }
        d.view(grid)
        d.key("Cancel", Snes.RED, then = null)
        d.key("Shake up", Snes.PURPLE) {
            knobs.forEach { m.melt[it.id] = if (Math.random() < 0.45) (Math.random() * 0.9).toFloat() else 0f }
            meltKnobs(a, m, new)
        }
        d.key("Next", Snes.GREEN) { knobs.forEach { m.melt[it.id] = it.value }; meltArc(a, m, new) }
        d.show()
    }

    /** How the melt is paced. */
    private fun meltArc(a: Activity, m: Macro, new: Boolean) {
        val arcs = app.foxbox.seq.Melt.Arc.values()
        val d = SnesDialog(a, "Melt: how it's paced")
        d.message("The notes and the melt's own sound (a reverb that keeps growing, smears, wobbles, the pitch sagging) follow the same shape.")
        arcs.forEachIndexed { i, arc -> d.item("${arc.label}: ${arc.about}", Snes.accent(i), arc == m.arc) { m.arc = arc; meltFlower(a, m, new) } }
        d.key("Back", Snes.RED) { meltKnobs(a, m, new) }
        d.show()
    }

    /** Where the effects land: one of your flowers, turned up from nothing to a spot on its XY pad, held after the melt. */
    private fun meltFlower(a: Activity, m: Macro, new: Boolean) {
        val flowers = Studio.project.flowers
        val d = SnesDialog(a, "Melt: where the effects land")
        d.message("Choose one of your flowers and where its XY dot lands: as the melt plays it climbs from nothing (dry) to there, and stays on afterwards (the Melt key stays lit; press it and the flower fades out over a bar). Auditioning a flower yourself takes over from it.")
        d.item("Skip: no flower", Snes.RED, m.meltFlower == null) { m.meltFlower = null; finish(m, new) }
        flowers.forEachIndexed { i, f -> d.item(f.name, Snes.accent(i + 1), f.id == m.meltFlower) { landing(a, m, new, f) } }
        d.key("Back", Snes.RED) { meltArc(a, m, new) }
        d.show()
    }

    /** The landing spot on the flower's XY pad, on a colour-inverted flower (it's the melt's flower, not the one you play). */
    private fun landing(a: Activity, m: Macro, new: Boolean, f: app.foxbox.fx.Flower) {
        if (m.meltFlower != f.id) { m.landX = f.xy.restX(); m.landY = f.xy.restY() }
        val d = SnesDialog(a, "Melt: ${f.name} lands here")
        d.message("Drag the cross to where ${f.name}'s XY dot lands. X: ${f.xy.xParam.name}; Y: ${f.xy.yParam.name}.")
        val pad = LandingPad(a, f, m.landX, m.landY)
        val box = android.widget.FrameLayout(a).apply {
            addView(pad, android.widget.FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, Px.dp(240)))
            // inverted colours: the effects screen of a melt
            val inv = android.graphics.ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))
            setLayerType(android.view.View.LAYER_TYPE_HARDWARE, android.graphics.Paint().apply { colorFilter = android.graphics.ColorMatrixColorFilter(inv) })
        }
        d.view(box)
        d.key("Back", Snes.RED) { meltFlower(a, m, new) }
        d.key("Done", Snes.GREEN) { m.meltFlower = f.id; m.landX = pad.lx; m.landY = pad.ly; finish(m, new) }
        d.show()
    }

    // ------------------------------------------------------------------ Drop

    private fun drop(a: Activity, m: Macro, new: Boolean) {
        val p = Studio.project
        // (clips here: the blocks' clips, then the audio takes)
        val clips = p.clips.filter { !it.jam && !it.arr }.map { it.id to "Clip: ${it.name} (${Audio.engine(it.engine).title})" } +
            p.audioClips.map { it.id to "Audio take: ${it.name}" }
        val seqs = Audio.active.filter { it.seqSwitch != null }
        val items = clips.map { it.second } + seqs.map { "Sequencer: ${it.title}" }
        val chosen = clips.indices.filter { clips[it].first in m.keepClips } + seqs.indices.filter { seqs[it].id in m.keepSeqs }.map { it + clips.size }
        pickMany(a, "Drop: what keeps playing?",
            "A Drop stops every clip and sequencer, and lets go of what's ringing, except the instrument you have open and what you tick here. Tap it to drop now; put it in a Queue to drop on the bar.",
            items, chosen.toSet()) { set ->
            m.keepClips.clear(); m.keepClips += set.filter { it < clips.size }.map { clips[it].first }
            m.keepSeqs.clear(); m.keepSeqs += set.filter { it >= clips.size }.map { seqs[it - clips.size].id }
            finish(m, new)
        }
    }

    // ------------------------------------------------------------------ Queue

    private fun queue(a: Activity, m: Macro, new: Boolean) {
        val p = Studio.project
        val clips = p.clips.filter { !it.jam && !it.arr }
        pickMany(a, "Queue: clips to launch", "Step 1 of 6. These clips start when the Queue fires.",
            clips.map { "${it.name} (${Audio.engine(it.engine).title})" }, clips.indices.filter { clips[it].id in m.clips }.toSet()) { c ->
            m.clips.clear(); m.clips += c.sorted().map { clips[it].id }
            val seqs = Audio.active.filter { it.seqSwitch != null }
            pickMany(a, "Queue: sequencers to start", "Step 2 of 6.", seqs.map { it.title }, seqs.indices.filter { seqs[it].id in m.seqs }.toSet()) { s ->
                m.seqs.clear(); m.seqs += s.sorted().map { seqs[it].id }
                val follows = macros.filter { it.kind == Macro.Kind.FOLLOW || it.kind == Macro.Kind.PICKUP || it.kind == Macro.Kind.SHIFT }
                pickMany(a, "Queue: follows, pick-ups and shifts", "Step 3 of 6. On the bar, these Follows switch on, these Pick-ups take up their rosters and these Shifts shift.",
                    follows.map { "${label(it, macros)}: ${it.about()}" }, follows.indices.filter { follows[it].id in m.follows }.toSet()) { f ->
                    m.follows.clear(); m.follows += f.sorted().map { follows[it].id }
                    val drops = macros.filter { it.kind == Macro.Kind.DROP }
                    pickMany(a, "Queue: drops", "Step 4 of 6. Drops are queued only from here. They happen first, then the rest.",
                        drops.map { "${label(it, macros)}: ${it.about()}" }, drops.indices.filter { drops[it].id in m.drops }.toSet()) { dr ->
                        m.drops.clear(); m.drops += dr.sorted().map { drops[it].id }
                        flower(a, m, new)
                    }
                }
            }
        }
    }

    private fun flower(a: Activity, m: Macro, new: Boolean) {
        val fl = Studio.project.flowers
        SnesDialog.choose(a, "Queue: a flower's FX state (step 5 of 6)", listOf("No flower change") + fl.map { it.name },
            if (m.flower == null || m.flowerTo == Macro.FlowerTo.NONE) 0 else fl.indexOfFirst { it.id == m.flower } + 1) { i ->
            if (i == 0) { m.flower = null; m.flowerTo = Macro.FlowerTo.NONE; whenQ(a, m, new); return@choose }
            m.flower = fl[i - 1].id
            val tos = Macro.FlowerTo.values().filter { it != Macro.FlowerTo.NONE }
            SnesDialog.choose(a, "${fl[i - 1].name}: change it to…", tos.map { it.label }, tos.indexOf(m.flowerTo)) { j ->
                m.flowerTo = tos[j]; whenQ(a, m, new)
            }
        }
    }

    private fun whenQ(a: Activity, m: Macro, new: Boolean) {
        SnesDialog.choose(a, "Queue: when does it fire? (step 6 of 6)", listOf(
            "After 1 bar: at the next bar line",
            "After the longest clip: when the longest clip playing comes back round",
        ), if (m.afterLongest) 1 else 0) { i ->
            m.afterLongest = i == 1; finish(m, new)
        }
    }
}

/** A melt flower's XY pad: drag the cross to where its dot lands. Shows what each axis will be set to. */
@android.annotation.SuppressLint("ViewConstructor")
private class LandingPad(c: android.content.Context, private val f: app.foxbox.fx.Flower, var lx: Float, var ly: Float) : PixelView(c) {
    private val label = Px.text(11f, Pal.CREAM, align = android.graphics.Paint.Align.LEFT)
    private val line = android.graphics.Paint().apply { color = Pal.CREAM; strokeWidth = Px.dp(2f) }
    private val t0 = System.nanoTime()
    init { animated = true }
    override fun paint(c: android.graphics.Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.bands(0f, 0f, w, h * 0.72f, intArrayOf(0xFFF3D9B1.toInt(), Pal.SUN, Pal.DUSK, Pal.ROSE))
        c.bands(0f, h * 0.72f, w, h, intArrayOf(Pal.GREEN, Pal.GREEN_D, Pal.GREEN_DD))
        val t = (System.nanoTime() - t0) / 1e9f
        c.flower(w / 2, h * 0.45f, 3.2f, 0.3f + 0.7f * ((lx + (1 - ly)) / 2f), f.variant, t, true)
        val x = lx * w; val y = (1 - ly) * h
        c.drawLine(x, 0f, x, h, line); c.drawLine(0f, y, w, y, line)
        c.drawCircle(x, y, Px.dp(7f), line)
        fun at(isX: Boolean, s: Float): String { val p = if (isX) f.xy.xParam else f.xy.yParam; return p.textOf(f.xy.padValue(isX, s)) + if (p.fmt == app.foxbox.audio.Fmt.HZ) " Hz" else "" }
        val xs = "X ${f.xy.xParam.name}: ${at(true, lx)}"; val ys = "Y ${f.xy.yParam.name}: ${at(false, ly)}"
        c.fill(0f, 0f, label.measureText(ys) + Px.dp(12f), Px.dp(20f), 0xC0000000.toInt()); c.drawText(ys, Px.dp(6f), Px.dp(14f), label)
        c.fill(0f, h - Px.dp(20f), label.measureText(xs) + Px.dp(12f), h, 0xC0000000.toInt()); c.drawText(xs, Px.dp(6f), h - Px.dp(6f), label)
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        lx = (e.x / width).coerceIn(0f, 1f); ly = (1f - e.y / height).coerceIn(0f, 1f)
        invalidate(); return true
    }
}
