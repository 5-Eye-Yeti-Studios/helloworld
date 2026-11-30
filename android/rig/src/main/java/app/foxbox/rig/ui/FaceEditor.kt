package app.foxbox.rig.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.Window
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import app.foxbox.rig.Body
import app.foxbox.rig.Rig
import app.foxbox.rig.face.Brow
import app.foxbox.rig.face.Eye
import app.foxbox.rig.face.EyeKey
import app.foxbox.rig.face.EyeLook
import app.foxbox.rig.face.EyeLooks
import app.foxbox.rig.face.EyeStyle
import app.foxbox.rig.face.Face
import app.foxbox.rig.face.FaceDraw
import app.foxbox.rig.face.FaceFind
import app.foxbox.rig.face.FaceTrack
import app.foxbox.rig.face.MouthStyle
import app.foxbox.rig.face.Mouth
import app.foxbox.rig.face.MouthArt
import app.foxbox.rig.face.MouthKey
import app.foxbox.rig.face.Sounds
import app.foxbox.rig.model.Picture
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** What the face screen needs from the app showing it. */
interface FaceHost {
    /** A picture among this rig's own files (e.g. face/m3.png). */
    fun picture(file: String): Picture?
    /** Other rigs (by name) whose mouths can be used here. */
    fun others(): List<String>
    /** The mouths of another rig (from [others]), each with its picture if it's drawn. */
    fun mouthsOf(i: Int): List<Pair<Mouth, Picture?>>
    /** Lets the person pick a picture (PNG or JPEG); hears its bytes. */
    fun pickPicture(then: (ByteArray) -> Unit)
    /** Keeps the face with the rig, and new pictures by file name (face/…). */
    fun save(face: Face, files: Map<String, ByteArray>, done: () -> Unit)
}

/**
 * Setting up a 3D rig's face, per character: its eyes (found on the head, or put where they go; any
 * number, each picked and changed on its own or all together: place, size, how far they stand out,
 * their style and colours), their eyebrows (bushiness, arch, tilt, taper, hair, colour…), the mouth's
 * place and depth, the mouth's inside (how dark, teeth one by one, gums, tongue, uvula, colours), a
 * mouth for every sound, and its eye expressions (brows included).
 */
object FaceEditor {
    private const val EYES = 0; private const val BROWS = 1; private const val MOUTH = 2; private const val INSIDE = 3; private const val SOUNDS = 4; private const val LOOKS = 5

    fun show(a: Activity, t: Theme, rig0: Rig, pictures: List<Picture?>, host: FaceHost) {
        val model = rig0.model ?: run { Kit(a, t).note("Face", "Faces are for 3D models (GLB, FBX, USDZ)."); return }
        val k = Kit(a, t)
        val face = rig0.face?.copy() ?: Face.standard()
        val rig = rig0.with().also { it.face = face; it.model = model }
        val files = HashMap<String, ByteArray>(); val made = HashMap<String, Picture>()
        val load: (String) -> Picture? = { f -> made[f] ?: host.picture(f) }
        val test = FaceTrack()
        val head = Body(rig).head.takeIf { it >= 0 } ?: 0
        var tab = EYES; var picked = 0; var adding = false; var sound = Sounds.REST; var lookId = "open"
        /** Changes go to the picked eye only, or to every eye. */
        var allEyes = true
        var tooth = -1

        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = k.col().apply { setBackgroundColor(t.bg) }
        val mv = ModelView(a, 0xFF2A2633.toInt()).also { it.rig = rig; it.pictures = pictures; it.head = true; it.faceDraw = FaceDraw(load) }
        val info = k.label("", 12f)
        val panel = k.col()
        fun refresh() { mv.face = test.state(face, 0); mv.invalidate() }
        fun bake(s: app.foxbox.rig.face.Spot, then: () -> Unit = {}) {
            Thread { FaceFind.bake(model, s); face.eyes.firstOrNull { it.spot === s }?.let { FaceFind.lidsFromModel(model, pictures, it) }; a.runOnUiThread { refresh(); then() } }.start()
        }
        fun eyesNow(): List<Eye> = if (allEyes) face.eyes else listOfNotNull(face.eyes.getOrNull(picked))

        // ---- the marks over the model: eyes (picked in gold) and the mouth's place
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = k.dp(2f) }
        var dragFrom: FloatArray? = null; var dragTo: FloatArray? = null
        mv.overlay = { c, _, sv ->
            if (tab == EYES || tab == BROWS) face.eyes.forEachIndexed { i, e ->
                val p = sv.art(sv.posed(e.spot.bone, e.spot.at)); val r = e.spot.w * 0.5f * mv.pose().size
                dot.color = if (i == picked) t.gold else 0xCC6CC8F0.toInt(); if (!allEyes || i == picked) c.drawCircle(p[0], p[1], r.coerceAtLeast(k.dp(10f)), dot)
            }
            if (tab == MOUTH) {
                face.mouth?.let { m -> val p = sv.art(sv.posed(m.bone, m.at)); val s = mv.pose().size
                    dot.color = t.gold; c.drawRect(p[0] - m.w * s / 2, p[1] - m.h * s / 2, p[0] + m.w * s / 2, p[1] + m.h * s / 2, dot) }
                val f0 = dragFrom; val f1 = dragTo
                if (f0 != null && f1 != null) { dot.color = 0xFFFFFFFF.toInt(); c.drawRect(RectF(minOf(f0[0], f1[0]), minOf(f0[1], f1[1]), maxOf(f0[0], f1[0]), maxOf(f0[1], f1[1])), dot) }
            }
        }
        fun eyeNear(x: Float, y: Float): Int {
            val p = mv.pose(); val sv = app.foxbox.rig.RigSolver.solve(rig, p)
            return face.eyes.indices.minByOrNull { i -> val q = sv.art(sv.posed(face.eyes[i].spot.bone, face.eyes[i].spot.at)); hypot(q[0] - x, q[1] - y) }
                ?.takeIf { i -> val q = sv.art(sv.posed(face.eyes[i].spot.bone, face.eyes[i].spot.at)); hypot(q[0] - x, q[1] - y) < k.dp(48f) } ?: -1
        }
        fun hitAt(x: Float, y: Float): FaceFind.Hit? { val (f, d) = mv.sight(x, y) ?: return null; return FaceFind.ray(model, f, d) }
        var movingEye = -1
        lateinit var fill: () -> Unit
        mv.touch = touch@{ e, p ->
            when (tab) {
                EYES, BROWS -> when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (adding && tab == EYES) {
                            val (f, d) = mv.sight(e.x, e.y) ?: return@touch true
                            FaceFind.eyeAt(model, f, d, face.eyes.getOrNull(picked), head)?.let { ne -> FaceFind.lidsFromModel(model, pictures, ne); face.eyes += ne; picked = face.eyes.size - 1; adding = false; refresh(); fill() }
                                ?: k.note("Add an eye", "That's off the model: tap on the face.")
                        } else { movingEye = eyeNear(e.x, e.y); if (movingEye >= 0) { picked = movingEye; fill() } }
                    }
                    MotionEvent.ACTION_MOVE -> if (movingEye >= 0 && tab == EYES) hitAt(e.x, e.y)?.let { h ->
                        // it moves along the face: its middle stays on the surface, its shape and size stay the same
                        val s = face.eyes[movingEye].spot; val n = FaceFind.spot(h, s.w, s.h, s.bone)
                        s.at = n.at; s.normal = n.normal; s.up = n.up; s.heights = null; s.fit = null; mv.quick = true; refresh()
                    }
                    MotionEvent.ACTION_UP -> { if (movingEye >= 0 && tab == EYES) { mv.quick = false; bake(face.eyes[movingEye].spot) }; movingEye = -1 }
                }
                MOUTH -> when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { dragFrom = floatArrayOf(e.x, e.y); dragTo = floatArrayOf(e.x, e.y) }
                    MotionEvent.ACTION_MOVE -> { dragTo = floatArrayOf(e.x, e.y); mv.invalidate() }
                    MotionEvent.ACTION_UP -> {
                        val f0 = dragFrom!!; val f1 = floatArrayOf(e.x, e.y)
                        val wpx = abs(f1[0] - f0[0]); val hpx = abs(f1[1] - f0[1])
                        val old = face.mouth
                        val cx = (f0[0] + f1[0]) / 2; val cy = (f0[1] + f1[1]) / 2
                        hitAt(cx, cy)?.let { h ->
                            val big = wpx > k.dp(14f) && hpx > k.dp(6f)
                            val w = if (big) wpx / p.size else old?.w ?: (rig.height * 0.03f)
                            val hh = if (big) hpx / p.size else old?.h ?: (w * 0.5f)
                            face.mouth = FaceFind.spot(h, w, hh, head).also { ns -> old?.let { ns.depth = it.depth; ns.inset = it.inset } }; bake(face.mouth!!)
                        } ?: k.note("The mouth's place", "That's off the model: draw across the face.")
                        dragFrom = null; dragTo = null; fill()
                    }
                }
            }
            true
        }

        // ---- top keys
        val top = k.row()
        with(k) {
            top.put(button("✓ SAVE", t.green) { host.save(face, files) { dlg.dismiss() } })
            top.put(button("CANCEL", t.grey) { dlg.dismiss() })
            top.put(button("FIND EYES & MOUTH", t.purple) {
                info.text = "Looking at the face…"
                Thread {
                    val f = runCatching { FaceFind.find(rig, model, pictures) }.getOrNull()
                    a.runOnUiThread {
                        if (f == null) { info.text = "Couldn't look at the face" } else {
                            // found places, the styles already chosen kept
                            val styles = face.eyes.map { it }
                            face.eyes.clear(); face.eyes += f.eyes
                            face.eyes.forEachIndexed { i, ne -> styles.getOrNull(i)?.let { old -> val skin = ne.skin; val bc = ne.brow.color; ne.copyLook(old); if (ne.lidsFromModel) ne.skin = skin; if (old.brow.color == Brow().color) ne.brow.color = bc } }
                            face.mouth = f.mouth?.also { ns -> rig0.face?.mouth?.let { o -> ns.depth = o.depth; ns.inset = o.inset } }
                            if (rig0.face == null) { face.skin = f.skin; face.lips = f.lips }
                            picked = 0
                            info.text = when (f.eyesFound) { 2 -> "Found both eyes"; 1 -> "Found one eye; the other is put opposite it: drag it where it goes"; else -> "Couldn't see the eyes: they're put where eyes usually are. Drag them, or + EYE and tap" } +
                                if (f.mouthFound) " and the mouth." else ". The mouth is put below them: MOUTH PLACE to draw it."
                            refresh(); fill()
                        }
                    }
                }.start()
            })
            top.put(button("WHOLE / HEAD", t.grey) { mv.head = !mv.head; mv.resetView() })
            top.put(button("RESET VIEW", t.grey) { mv.resetView() })
            top.put(button("?", t.grey) { note("Setting up the face", HELP) })
        }
        root.addView(HorizontalScrollView(a).apply { addView(top) })
        root.addView(mv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.15f))
        root.addView(info)
        root.addView(k.slider({ "Turn: ${it.toInt()}°" }, -180f, 180f, 0f) { v, _ -> mv.turn = v })
        root.addView(k.slider({ "Tilt: ${it.toInt()}°" }, -60f, 60f, 0f) { v, _ -> mv.tilt = v })
        val tabs = k.row(); val tabBtns = ArrayList<android.widget.TextView>()
        listOf("EYES", "BROWS", "MOUTH PLACE", "INSIDE THE MOUTH", "SOUNDS → MOUTHS", "EYE LOOKS").forEachIndexed { i, n ->
            tabBtns += k.button(n, t.panel) {
                tab = i; adding = false
                // the mouth open wide while its inside is being set; at rest otherwise
                if (i == INSIDE) { test.mouth.clear(); test.setMouth(MouthKey(0, "s:laugh")) } else if (i != SOUNDS) { test.mouth.clear(); test.setMouth(MouthKey(0, "s:$sound")) }
                refresh(); fill()
            }.also { with(k) { tabs.put(it) } }
        }
        root.addView(HorizontalScrollView(a).apply { addView(tabs) })
        root.addView(ScrollView(a).apply { addView(panel) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val irises = listOf(0xFF5B3A24, 0xFF2E1E12, 0xFF3A6FA8, 0xFF4E8A4A, 0xFF7A8088, 0xFF0C0C0E, 0xFFB07A2A, 0xFF7A4AA8, 0xFFB02828).map { it.toInt() }
        val whites = listOf(0xFFF5F2EA, 0xFFFFFFFF, 0xFFEDE3C8, 0xFF101012, 0xFFF0D040).map { it.toInt() }
        val skins = { listOf(face.skin, 0xFFF1C9A8.toInt(), 0xFFD9A685.toInt(), 0xFFB57E5A.toInt(), 0xFF8A5A3C.toInt(), 0xFF5A3A26.toInt(), 0xFFB8C8D8.toInt(), 0xFF8AB06A.toInt()) }
        val lipsCols = listOf(0xFFA4544E, 0xFFC0605A, 0xFF8A3A3A, 0xFF6A2A30, 0xFFD48A8A, 0xFF5A3A3A, 0xFF1A1418).map { it.toInt() }
        val darks = listOf(0xFF22161A, 0xFF000000, 0xFF3A281E, 0xFF5A3A20, 0xFF8A5A30, 0xFFC09050, 0xFF6A6A70, 0xFFE0E0E0, 0xFFB03020).map { it.toInt() }
        val teethCols = listOf(0xFFF3EFE4, 0xFFFFFFFF, 0xFFE8DCA8, 0xFFC8B478, 0xFF9AA0A8).map { it.toInt() }
        val gumCols = listOf(0xFFD9787E, 0xFFE8A0A0, 0xFFB05060, 0xFF8A3040, 0xFF4A3A40).map { it.toInt() }

        fun mouthPicture(m: Mouth?, w: Int = 96): Picture? {
            m ?: return null
            val sp = face.mouth; val h = if (sp != null) (w * sp.h / sp.w).toInt().coerceIn(16, 192) else w / 2
            return m.file?.let { load(it) } ?: m.shape?.let { MouthArt.mouth(it, face.style, face.lips, w, h) }
        }
        fun show(s: String) { sound = s; test.mouth.clear(); test.setMouth(MouthKey(0, "s:$s")); refresh() }
        fun eyesTo(l: String, gx: Float = 0f, gy: Float = 0f) { lookId = l; test.eyes.clear(); test.setEyes(EyeKey(0, l, gx, gy, change = 0)); refresh() }
        fun colourKey(name: String, now: Int, presets: List<Int>, set: (Int) -> Unit): android.view.View =
            k.button("$name…", t.panel) { k.colour(name, now, presets, live = { c -> set(c); refresh() }) { c -> set(c); refresh(); fill() } }.apply {
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = k.dp(8f); setColor(now); setStroke(k.dpi(2f), 0xFF000000.toInt()) }
                setTextColor(if ((now shr 16 and 255) + (now shr 8 and 255) + (now and 255) > 380) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
            }
        fun line(vararg v: android.view.View) = HorizontalScrollView(a).apply { addView(k.row().apply { v.forEach { x -> with(k) { put(x) } } }) }
        /** A labelled row of choices, the one in use lit. */
        fun choices(title: String, names: List<String>, now: Int, pick: (Int) -> Unit) {
            panel.addView(k.label(title, 12f))
            panel.addView(line(*names.mapIndexed { i, n -> k.button(n.uppercase(), if (i == now) t.gold else t.panel) { pick(i); refresh(); fill() } }.toTypedArray()))
        }
        val shadows = listOf(0xFF7A4E7E, 0xFF4E6A8A, 0xFF8A6A4E, 0xFF2A2A30, 0xFFB0606A, 0xFF4E7A5A, 0xFFC0A060, 0xFF603040).map { it.toInt() }
        fun whichEyes() = line(
            k.button(if (allEyes) "CHANGING: ALL EYES" else "CHANGING: EYE ${picked + 1} ONLY", if (allEyes) t.blue else t.gold) { allEyes = !allEyes; fill(); mv.invalidate() },
            *face.eyes.indices.map { i -> k.button("EYE ${i + 1}", if (i == picked) t.gold else t.panel) { picked = i; allEyes = false; fill(); mv.invalidate() } }.toTypedArray())

        /** A new mouth for a sound (or the mouth it has, if that's its own already). */
        fun give(s: String, m: Mouth) { if (face.mouths.none { it.id == m.id }) face.mouths += m; face.sounds[s] = m.id; show(s); fill() }
        fun ownFor(s: String): Mouth? = face.mouth(face.sounds[s])?.takeIf { m -> MouthArt.STANDARD.none { it.first == m.id } && face.sounds.count { it.value == m.id } == 1 }

        fun sliders(s: String) {
            val cur = face.mouthFor(s)
            val m = ownFor(s) ?: Mouth(face.newId("m"), Sounds.byKey(s)?.name ?: s, (cur?.shape ?: MouthArt.STANDARD[0].third).copy(), null, cur?.scale ?: 1f)
            if (m.shape == null) m.shape = MouthArt.STANDARD[0].third.copy()
            m.file = null
            give(s, m)
            val box = k.col()
            box.addView(k.label("${Sounds.byKey(s)?.name ?: s}: shape it with the sliders (it shows on the face as you go)", 12f))
            for (sl in MouthArt.Shape.SLIDERS) box.addView(k.slider({ "${sl.label}: ${"%.2f".format(it)}" }, sl.min, sl.max, m.shape!!.get(sl.key)) { v, _ -> m.shape!!.set(sl.key, v); refresh() })
            panel.removeAllViews(); panel.addView(box)
            panel.addView(k.button("DONE", t.green) { fill() })
        }

        fun choose(s: String) {
            show(s)
            val opts = listOf("Use a mouth (standard or this rig's)…", "Make one with sliders…", "Draw one…", "Use one from another rig…", "Bring in a picture…", "Size of this mouth…", "Back to its usual shape")
            k.choose(Sounds.byKey(s)?.name ?: s, opts) { o ->
                when (o) {
                    0 -> { val all = face.mouths; k.choose("Mouth for ${Sounds.byKey(s)?.name ?: s}", all.map { it.name }) { i -> face.sounds[s] = all[i].id; show(s); fill() } }
                    1 -> sliders(s)
                    2 -> {
                        val sp = face.mouth; val w = 320; val h = if (sp != null) (w * sp.h / sp.w).toInt().coerceIn(60, 400) else 160
                        val start = mouthPicture(face.mouthFor(s), w)
                        MouthPad.show(a, t, "A mouth for ${Sounds.byKey(s)?.name ?: s}", w, h, face.skin, face.lips, start) { pic ->
                            val m = ownFor(s) ?: Mouth(face.newId("m"), "${Sounds.byKey(s)?.name ?: s} (drawn)")
                            val file = "face/${m.id}_${System.currentTimeMillis() % 100000}.png"
                            files[file] = Kit.png(pic); made[file] = pic; m.file = file; m.shape = null
                            give(s, m)
                        }
                    }
                    3 -> {
                        val others = host.others()
                        if (others.isEmpty()) { k.note("Other rigs", "There are no other rigs with mouths yet."); return@choose }
                        k.choose("From which rig?", others) { ri ->
                            Thread {
                                val list = runCatching { host.mouthsOf(ri) }.getOrDefault(emptyList())
                                a.runOnUiThread {
                                    if (list.isEmpty()) { k.note(others[ri], "That rig has no mouths of its own."); return@runOnUiThread }
                                    k.choose("Which mouth?", list.map { it.first.name }) { mi ->
                                        val (om, op) = list[mi]
                                        val m = om.copy(face.newId("m"))
                                        if (op != null) { val file = "face/${m.id}_${System.currentTimeMillis() % 100000}.png"; files[file] = Kit.png(op); made[file] = op; m.file = file }
                                        else m.file = null
                                        give(s, m)
                                    }
                                }
                            }.start()
                        }
                    }
                    4 -> host.pickPicture { bytes ->
                        val pic = Kit.decode(bytes, 512) ?: run { k.note("A picture", "That isn't a picture I can read (PNG or JPEG)."); return@pickPicture }
                        val m = ownFor(s) ?: Mouth(face.newId("m"), "${Sounds.byKey(s)?.name ?: s} (picture)")
                        val file = "face/${m.id}_${System.currentTimeMillis() % 100000}.png"
                        files[file] = Kit.png(pic); made[file] = pic; m.file = file; m.shape = null
                        give(s, m)
                    }
                    5 -> {
                        val m = face.mouthFor(s) ?: return@choose
                        panel.removeAllViews()
                        panel.addView(k.label("${m.name}: its size on the face (every sound using it)", 12f))
                        panel.addView(k.slider({ "Size: ${"%.2f".format(it)}×" }, 0.3f, 2f, m.scale) { v, _ -> m.scale = v; refresh() })
                        panel.addView(k.button("DONE", t.green) { fill() })
                    }
                    else -> { Sounds.byKey(s)?.let { face.sounds[s] = it.mouth }; show(s); fill() }
                }
            }
        }

        fun looks() {
            val all = face.allLooks
            val l = face.look(lookId)
            panel.addView(HorizontalScrollView(a).apply { addView(k.row().apply { for (x in all) with(k) { put(button(x.name, if (x.id == lookId) t.gold else t.panel) { eyesTo(x.id); fill() }) } }) })
            val own = face.looks.firstOrNull { it.id == l.id }
            panel.addView(k.label(if (own != null) "${l.name}: change it with the sliders" else "${l.name}: a standard look. Move a slider to make this rig's own version of it.", 12f))
            fun edit(ch: (EyeLook) -> Unit) { val o = face.looks.firstOrNull { it.id == l.id } ?: l.copy().also { face.looks += it }; ch(o); refresh() }
            panel.addView(k.slider({ "Upper lids: ${"%.2f".format(it)}" }, -0.4f, 1f, l.upper) { v, _ -> edit { it.upper = v } })
            panel.addView(k.slider({ "Lower lids: ${"%.2f".format(it)}" }, -0.3f, 1f, l.lower) { v, _ -> edit { it.lower = v } })
            panel.addView(k.slider({ "Slant (+ cross, − worried): ${"%.2f".format(it)}" }, -1f, 1f, l.slant) { v, _ -> edit { it.slant = v } })
            panel.addView(k.slider({ "Smiling lower lids: ${"%.2f".format(it)}" }, 0f, 1f, l.curve) { v, _ -> edit { it.curve = v } })
            panel.addView(k.slider({ "Coloured ring size: ${"%.2f".format(it)}" }, 0.4f, 1.5f, l.iris) { v, _ -> edit { it.iris = v } })
            panel.addView(k.slider({ "Brows up / down: ${"%.2f".format(it)}" }, -1f, 1f, l.browRaise) { v, _ -> edit { it.browRaise = v } })
            panel.addView(k.slider({ "Brows' inner ends (+ worried, − cross): ${"%.2f".format(it)}" }, -1.2f, 1.2f, l.browInner) { v, _ -> edit { it.browInner = v } })
            panel.addView(k.slider({ "Brows drawn together: ${"%.2f".format(it)}" }, 0f, 1f, l.browSqueeze) { v, _ -> edit { it.browSqueeze = v } })
            val r = k.row()
            with(k) {
                r.put(button("FOR: " + when (l.only) { 0 -> "ITS LEFT EYE"; 1 -> "ITS RIGHT EYE"; else -> "BOTH EYES" }, t.blue) { edit { it.only = when (it.only) { -1 -> 0; 0 -> 1; else -> -1 } }; fill() })
                r.put(button("+ NEW LOOK", t.green) { ask("A new eye look", "Look ${face.looks.size + 1}") { n -> val nl = l.copy(face.newId("look")); nl.name = n; face.looks += nl; eyesTo(nl.id); fill() } })
                r.put(button("DRAW IT INSTEAD…", t.purple) {
                    val e = face.eyes.firstOrNull() ?: return@button
                    MouthPad.show(a, t, "An eye: ${l.name}", 192, (192 * e.spot.h / e.spot.w).toInt().coerceIn(40, 240), e.skin, e.lash, null) { pic ->
                        val file = "face/eye_${l.id}_${System.currentTimeMillis() % 100000}.png"; files[file] = Kit.png(pic); made[file] = pic
                        edit { it.picture = file }; fill()
                    }
                })
                if (l.picture != null) r.put(button("DRAWN → MADE FROM SLIDERS", t.grey) { edit { it.picture = null }; fill() })
                if (own != null && EyeLooks.byId(own.id) == null) r.put(button("DELETE LOOK", t.red) { face.looks.remove(own); eyesTo("open"); fill() })
            }
            panel.addView(HorizontalScrollView(a).apply { addView(r) })
        }

        fun eyesTab() {
            val e = face.eyes.getOrNull(picked)
            panel.addView(k.label("${face.eyes.size} eye${if (face.eyes.size == 1) "" else "s"}. Tap an eye to pick it; drag it to move it along the face (it keeps its shape and size)." +
                if (adding) "\nNow tap where the new eye goes." else "", 12f))
            panel.addView(line(
                k.button("+ EYE", if (adding) t.gold else t.green) { adding = !adding; fill() },
                k.button("− EYE", t.red) { if (face.eyes.isNotEmpty()) { face.eyes.removeAt(picked.coerceIn(0, face.eyes.size - 1)); picked = 0; refresh(); fill() } },
                k.button("LOOK ROUND", t.blue) { val g = listOf(-0.9f to 0f, 0.9f to 0f, 0f to 0.8f, 0f to -0.7f, 0f to 0f); val i = (test.eyes.firstOrNull()?.let { k0 -> g.indexOfFirst { it.first == k0.gx && it.second == k0.gy } } ?: -1) + 1; eyesTo(lookId, g[i % g.size].first, g[i % g.size].second) },
                k.button("BLINK", t.blue) { eyesTo(if (lookId == "blink") "open" else "blink") }))
            if (e == null) return
            panel.addView(whichEyes())
            val es = eyesNow()
            fun each(ch: (Eye) -> Unit) { es.forEach(ch); refresh() }
            val base = e.spot.w
            panel.addView(k.slider({ "Size: ${"%.1f".format(it * 100)} cm across" }, base * 0.3f, base * 3f, base) { v, up -> es.forEach { x -> val ratio = x.spot.h / x.spot.w; x.spot.w = v; x.spot.h = v * ratio; x.spot.refitted() }; refresh(); if (up) es.forEach { bake(it.spot) } })
            panel.addView(k.slider({ "Height: ${"%.2f".format(it)} of its width" }, 0.3f, 1.3f, e.spot.h / e.spot.w) { v, up -> es.forEach { it.spot.h = it.spot.w * v; it.spot.refitted() }; refresh(); if (up) es.forEach { bake(it.spot) } })
            panel.addView(k.slider({ "Stands out of the face: ${"%.1f".format(it * 1000)} mm" }, 0f, e.spot.h * 0.6f, e.spot.depth) { v, _ -> es.forEach { it.spot.depth = v }; refresh() })
            panel.addView(k.slider({ "Sinks into it before hiding: ${"%.1f".format(it * 1000)} mm" }, e.spot.h * 0.05f, e.spot.h * 0.8f, e.spot.inset) { v, _ -> es.forEach { it.spot.inset = v }; refresh() })
            panel.addView(k.label("Style", 13f).apply { setTextColor(t.gold) })
            val st = e.style
            fun styl(name: String, lo: Float, hi: Float, get: (EyeStyle) -> Float, set: (EyeStyle, Float) -> Unit) =
                panel.addView(k.slider({ "$name: ${"%.2f".format(it)}" }, lo, hi, get(st)) { v, _ -> es.forEach { set(it.style, v) }; refresh() })
            styl("Almond ↔ round", 0f, 1f, { it.round }, { s, v -> s.round = v })
            styl("Tilt (outer corners up +)", -1f, 1f, { it.tilt }, { s, v -> s.tilt = v })
            styl("Lash line", 0f, 1f, { it.lash }, { s, v -> s.lash = v })
            styl("Lash flick", 0f, 1f, { it.wing }, { s, v -> s.wing = v })
            styl("Lower lashes", 0f, 1f, { it.lower }, { s, v -> s.lower = v })
            styl("Outline", 0f, 1f, { it.outline }, { s, v -> s.outline = v })
            panel.addView(k.slider({ "Coloured ring: ${"%.2f".format(it)}" }, 0.15f, 0.9f, e.irisSize) { v, _ -> each { it.irisSize = v } })
            styl("Pupil", 0.1f, 0.85f, { it.pupil }, { s, v -> s.pupil = v })
            styl("Shine", 0f, 1f, { it.shine }, { s, v -> s.shine = v })
            styl("Ring's dark edge", 0f, 1f, { it.ring }, { s, v -> s.ring = v })
            choices("Pupil", EyeStyle.PUPILS, st.pupilShape) { i -> es.forEach { it.style.pupilShape = i } }
            choices("Coloured ring's texture", EyeStyle.IRISES, st.irisTex) { i -> es.forEach { it.style.irisTex = i } }
            styl("Glow", 0f, 1f, { it.glow }, { s, v -> s.glow = v })
            styl("Whites shaded at the corners", 0f, 1f, { it.sclera }, { s, v -> s.sclera = v })
            styl("Veins", 0f, 1f, { it.veins }, { s, v -> s.veins = v })
            styl("Lashes standing up", 0f, 1f, { it.spikes }, { s, v -> s.spikes = v })
            styl("Eyeshadow", 0f, 1f, { it.shadow }, { s, v -> s.shadow = v })
            styl("Lines on the lids (creases, wrinkles)", 0f, 1f, { it.lidLines }, { s, v -> s.lidLines = v })
            styl("Lids' skin texture", 0f, 1f, { it.lidTex }, { s, v -> s.lidTex = v })
            panel.addView(k.label("Drawn on by hand", 13f).apply { setTextColor(t.gold) })
            panel.addView(line(
                k.button(if (e.detail == null) "DRAW ON THE EYES…" else "CHANGE THE DRAWING…", t.purple) {
                    val pw = 192; val ph = (192 * e.spot.h * MouthArt.EYE_MY / (e.spot.w * MouthArt.EYE_MX)).toInt().coerceIn(40, 260)
                    val inner = if (face.eyes.size >= 2) (if (FaceTrack.sideOf(face, picked) == 0) -1f else 1f) else -1f
                    // drawn over the eye as it is now (closed, if it's for the lids)
                    val guide = MouthArt.eye(e, if (e.detailWhen == 1) 1f else 0f, 0f, 0f, 0f, 1f, 0f, 0f, inner, pw, ph)
                    val start = e.detail?.let { load(it) }?.let { p0 -> if (e.detailInner != inner) Picture(p0.w, p0.h, IntArray(p0.w * p0.h) { i -> p0.px[(i / p0.w) * p0.w + (p0.w - 1 - i % p0.w)] }) else p0 }
                    MouthPad.show(a, t, "On the eye" + if (e.detailWhen == 1) " (the closed lid)" else "", pw, ph, e.skin, e.lash, start, guide) { pic ->
                        val file = "face/eyedetail_${System.currentTimeMillis() % 1000000}.png"; files[file] = Kit.png(pic); made[file] = pic
                        es.forEach { it.detail = file; it.detailInner = inner }; refresh(); fill()
                    }
                },
                k.button("SHOWN: " + listOf("ALWAYS", "ONLY WHEN CLOSED", "ONLY WHEN OPEN")[e.detailWhen], t.blue) { val w = (e.detailWhen + 1) % 3; es.forEach { it.detailWhen = w }; if (w == 1) eyesTo("blink") else eyesTo("open"); fill() },
                k.button("CLEAR THE DRAWING", t.red) { es.forEach { it.detail = null }; refresh(); fill() }))
            panel.addView(k.button(if (e.cover) "PAINTED EYE COVERED (tap: draw over it)" else "DRAWN OVER THE PAINTED EYE (tap: cover it)", t.purple) { each { it.cover = !e.cover }; fill() })
            panel.addView(k.label("Colours", 13f).apply { setTextColor(t.gold) })
            panel.addView(line(
                colourKey("Coloured ring", e.iris, irises) { c -> es.forEach { it.iris = c } },
                colourKey("Whites", e.white, whites) { c -> es.forEach { it.white = c } },
                colourKey("Lash line", e.lash, darks) { c -> es.forEach { it.lash = c } },
                colourKey("Lids", e.skin, skins()) { c -> es.forEach { it.skin = c; it.lidsFromModel = false } },
                colourKey("Ring's inner colour", if (st.iris2 != 0) st.iris2 else MouthArt.shade(e.iris, 1.4f), irises) { c -> es.forEach { it.style.iris2 = c } },
                colourKey("Eyeshadow", st.shadowColor, shadows) { c -> es.forEach { it.style.shadowColor = c } }))
            panel.addView(k.button(if (e.lidsFromModel) "LIDS: THE FACE'S OWN COLOUR ✓ (a blink matches the face)" else "LIDS: CHOSEN COLOUR (tap: take the face's own)", t.blue) {
                val on = !e.lidsFromModel
                es.forEach { it.lidsFromModel = on }
                if (on) Thread { es.forEach { FaceFind.lidsFromModel(model, pictures, it) }; a.runOnUiThread { refresh(); fill() } }.start() else fill()
            })
        }

        fun browsTab() {
            val e = face.eyes.getOrNull(picked) ?: run { panel.addView(k.label("Add an eye first: each brow sits over its eye.", 12f)); return }
            panel.addView(k.label("Each eye's brow moves with it, and with every expression (EYE LOOKS: up, down, inner ends, together).", 12f))
            panel.addView(whichEyes())
            val bs = eyesNow().map { it.brow }
            val b = e.brow
            fun br(name: String, lo: Float, hi: Float, get: (Brow) -> Float, set: (Brow, Float) -> Unit) =
                panel.addView(k.slider({ "$name: ${"%.2f".format(it)}" }, lo, hi, get(b)) { v, _ -> bs.forEach { set(it, v) }; refresh() })
            panel.addView(k.button(if (b.show) "BROWS SHOWN (tap: hide)" else "BROWS HIDDEN (tap: show)", t.purple) { val on = !b.show; bs.forEach { it.show = on }; refresh(); fill() })
            br("Bushy", 0f, 1f, { it.thick }, { x, v -> x.thick = v })
            br("Length (of the eye's width)", 0.5f, 1.8f, { it.length }, { x, v -> x.length = v })
            br("Arch", -0.3f, 1f, { it.arch }, { x, v -> x.arch = v })
            br("Tilt (outer end up +)", -1f, 1f, { it.tilt }, { x, v -> x.tilt = v })
            br("Taper to the outer end", 0f, 1f, { it.taper }, { x, v -> x.taper = v })
            br("Hairy", 0f, 1f, { it.hair }, { x, v -> x.hair = v })
            br("Height over the eye", 0.5f, 1.6f, { it.height }, { x, v -> x.height = v })
            br("In towards the nose", -0.4f, 0.5f, { it.inward }, { x, v -> x.inward = v })
            choices("Shape", Brow.SHAPES, b.shape) { i -> bs.forEach { it.shape = i } }
            choices("Drawn as", Brow.TEXTURES, b.tex) { i -> bs.forEach { it.tex = i } }
            br("Outline", 0f, 1f, { it.outline }, { x, v -> x.outline = v })
            br("Fades to its second colour", 0f, 1f, { it.ombre }, { x, v -> x.ombre = v })
            panel.addView(line(colourKey("Brow colour", b.color, darks) { c -> bs.forEach { it.color = c } },
                colourKey("Second colour (outer end)", b.color2, darks) { c -> bs.forEach { it.color2 = c } }))
            panel.addView(k.label("Try them", 12f))
            panel.addView(line(*listOf("open", "surprised", "angry", "sad", "worried", "happy").map { id -> k.button(face.look(id).name, if (lookId == id) t.gold else t.panel) { eyesTo(id); fill() } }.toTypedArray()))
        }

        fun mouthTab() {
            val m = face.mouth
            panel.addView(k.label(if (m == null) "Drag a box across the face where the mouth goes." else "Drag a box across the face to draw the mouth's place again; tap to move it. It keeps its shape wherever it is.", 12f))
            if (m != null) {
                panel.addView(k.slider({ "Width: ${"%.1f".format(it * 100)} cm" }, m.w * 0.4f, m.w * 2.5f, m.w) { v, up -> m.w = v; m.refitted(); refresh(); if (up) bake(m) })
                panel.addView(k.slider({ "Height: ${"%.1f".format(it * 100)} cm" }, m.h * 0.4f, m.h * 2.5f, m.h) { v, up -> m.h = v; m.refitted(); refresh(); if (up) bake(m) })
                panel.addView(k.slider({ "Stands out of the face: ${"%.1f".format(it * 1000)} mm" }, 0f, m.h * 0.6f, m.depth) { v, _ -> m.depth = v; refresh() })
                panel.addView(k.slider({ "Sinks into it before hiding: ${"%.1f".format(it * 1000)} mm" }, m.h * 0.05f, m.h * 0.8f, m.inset) { v, _ -> m.inset = v; refresh() })
            }
            panel.addView(k.button(if (face.mouthCover) "PAINTED MOUTH COVERED WITH SKIN (tap: don't)" else "MOUTH DRAWN OVER THE MODEL (tap: cover the painted one)", t.purple) { face.mouthCover = !face.mouthCover; refresh(); fill() })
            panel.addView(line(colourKey("Skin round the mouth", face.skin, skins()) { c -> face.skin = c }, colourKey("Lips", face.lips, lipsCols) { c -> face.lips = c }))
            if (m != null) panel.addView(line(
                k.button(if (face.mouthDetail == null) "DRAW ROUND THE MOUTH…" else "CHANGE THE DRAWING…", t.purple) {
                    val pw = 200; val ph = (200 * m.h * FaceDraw.DETAIL_MY / (m.w * FaceDraw.DETAIL_MX)).toInt().coerceIn(40, 300)
                    // the mouth at rest, in the middle of the drawing's area, as a guide
                    val mw = (pw / FaceDraw.DETAIL_MX).toInt(); val mh = (ph / FaceDraw.DETAIL_MY).toInt()
                    val rest = face.mouthFor(Sounds.REST)?.let { mm -> mm.file?.let { load(it) } ?: mm.shape?.let { MouthArt.mouth(it, face.style, face.lips, mw, mh) } }
                    val guide = Picture(pw, ph, IntArray(pw * ph)).also { g -> rest?.let { r -> val ox = (pw - mw) / 2; val oy = (ph - mh) / 2
                        for (y in 0 until mh) for (x in 0 until mw) { val sx = x * r.w / mw; val sy = y * r.h / mh; g.px[(oy + y) * pw + ox + x] = r.px[sy * r.w + sx] } } }
                    MouthPad.show(a, t, "Round the mouth (dimples, stubble, a scar…)", pw, ph, face.skin, face.lips, face.mouthDetail?.let { load(it) }, guide) { pic ->
                        val file = "face/mouthdetail_${System.currentTimeMillis() % 1000000}.png"; files[file] = Kit.png(pic); made[file] = pic
                        face.mouthDetail = file; refresh(); fill()
                    }
                },
                k.button("CLEAR THE DRAWING", t.red) { face.mouthDetail = null; refresh(); fill() }))
        }

        fun insideTab() {
            val st = face.style
            panel.addView(k.label("The inside of the mouth, for every mouth made from numbers (shown open wide).", 12f))
            fun sl(name: String, lo: Float, hi: Float, v0: Float, set: (Float) -> Unit) = panel.addView(k.slider({ "$name: ${"%.2f".format(it)}" }, lo, hi, v0) { v, _ -> set(v); refresh() })
            fun cnt(name: String, lo: Int, hi: Int, v0: Int, set: (Int) -> Unit) = panel.addView(k.slider({ "$name: ${it.roundToInt()}" }, lo.toFloat(), hi.toFloat(), v0.toFloat()) { v, up -> set(v.roundToInt()); refresh(); if (up) fill() })
            sl("Inside: black … pink", 0f, 1f, st.inside) { st.inside = it }
            sl("Lips' edge", 0f, 1f, st.edge) { st.edge = it }
            sl("Lips' shine", 0f, 1f, st.shine) { st.shine = it }
            choices("Lips", MouthStyle.LIPS, st.lipTex) { i -> st.lipTex = i }
            sl("Lip liner", 0f, 1f, st.liner) { st.liner = it }
            sl("Throat (how dark at the back)", 0f, 1f, st.throat) { st.throat = it }
            panel.addView(line(colourKey("Lips", face.lips, lipsCols) { c -> face.lips = c }, colourKey("Teeth", st.teethColor, teethCols) { c -> st.teethColor = c },
                colourKey("Gums", st.gumColor, gumCols) { c -> st.gumColor = c }, colourKey("Tongue", st.tongueColor, gumCols) { c -> st.tongueColor = c },
                colourKey("Lip liner", st.linerColor, lipsCols) { c -> st.linerColor = c }))
            panel.addView(k.label("Teeth", 13f).apply { setTextColor(t.gold) })
            cnt("Upper teeth showing", 0, 16, st.teethUp) { st.teethUp = it }
            cnt("Lower teeth showing", 0, 16, st.teethDown) { st.teethDown = it }
            sl("Square ↔ rounded", 0f, 1f, st.round) { st.round = it }
            sl("Pointed", 0f, 1f, st.point) { st.point = it }
            sl("Gaps between", 0f, 0.6f, st.gap) { st.gap = it }
            sl("Length", 0.4f, 2f, st.length) { st.length = it }
            sl("Fangs", 0f, 1f, st.fangs) { st.fangs = it }
            sl("Gums showing", 0f, 1f, st.gum) { st.gum = it }
            choices("Teeth drawn", MouthStyle.TEETH, st.teethTex) { i -> st.teethTex = i }
            // tooth by tooth: tap one to pick it, then take it out or change its length
            panel.addView(k.label("Tooth by tooth (from its right to its left): tap one to pick it", 12f))
            fun row(n: Int, base: Int) = line(*(0 until n).map { i ->
                val id = base + i; val gone = id in st.missing
                k.button(if (gone) "·" else "▮", if (id == tooth) t.gold else if (gone) t.grey else t.panel) { tooth = id; fill() }
            }.toTypedArray())
            panel.addView(row(st.teethUp, 0)); panel.addView(row(st.teethDown, 100))
            if (tooth >= 0) {
                val gone = tooth in st.missing
                panel.addView(line(k.button(if (gone) "PUT THIS TOOTH BACK" else "TAKE THIS TOOTH OUT", if (gone) t.green else t.red) { if (gone) st.missing.remove(tooth) else st.missing.add(tooth); refresh(); fill() }))
                panel.addView(k.slider({ "This tooth's length: ${"%.2f".format(it)}×" }, 0.3f, 2.5f, st.toothLength[tooth] ?: 1f) { v, _ -> st.toothLength[tooth] = v; refresh() })
                val tc = st.toothColor[tooth] ?: 0
                panel.addView(line(*MouthStyle.TOOTH_COLOURS.map { (n, c) -> k.button(n.uppercase(), if (c == tc) t.gold else t.panel) { if (c == 0) st.toothColor.remove(tooth) else st.toothColor[tooth] = c; refresh(); fill() } }.toTypedArray()))
            }
            panel.addView(k.label("Tongue and uvula", 13f).apply { setTextColor(t.gold) })
            sl("Tongue size", 0.4f, 1.6f, st.tongue) { st.tongue = it }
            sl("Tongue's texture (groove and bumps)", 0f, 1f, st.tongueTex) { st.tongueTex = it }
            sl("Uvula", 0f, 1.5f, st.uvula) { st.uvula = it }
        }

        fill = {
            panel.removeAllViews()
            tabBtns.forEachIndexed { i, b -> k.paint(b, if (i == tab) t.gold else t.panel) }
            when (tab) {
                EYES -> eyesTab()
                BROWS -> browsTab()
                MOUTH -> mouthTab()
                INSIDE -> insideTab()
                SOUNDS -> {
                    panel.addView(k.label("Every sound's mouth. Tap one to see it on the face and change it: a standard mouth, one made with sliders, drawn by hand, from another rig, or a picture.", 12f))
                    for (g in Sounds.GROUPS) {
                        panel.addView(k.label(g.uppercase(), 13f).apply { setTextColor(t.gold) })
                        for (s in Sounds.ALL.filter { it.group == g }) {
                            val m = face.mouthFor(s.key)
                            val rw = k.row().apply { setOnClickListener { choose(s.key) } }
                            mouthPicture(m, 72)?.let { p -> rw.addView(ImageView(a).apply { setImageBitmap(Kit.bitmap(p)); setBackgroundColor(face.skin) }, LinearLayout.LayoutParams(k.dpi(72f), k.dpi((72f * p.h / p.w).coerceAtLeast(18f)))) }
                            rw.addView(k.label("${s.name}  →  ${m?.name ?: "—"}${if (m != null && m.scale != 1f) " (${"%.2f".format(m.scale)}×)" else ""}", 12f).apply { gravity = Gravity.CENTER_VERTICAL; if (s.key == sound) setTextColor(t.gold) })
                            panel.addView(rw)
                        }
                    }
                }
                else -> looks()
            }
        }

        dlg.setContentView(root)
        Bars.show(dlg)
        if (rig0.face == null) top.getChildAt(2).performClick() else { refresh() }
        fill()
    }

    private const val HELP = "• FIND EYES & MOUTH looks at the head from the front for two dark marks side by side (the eyes) and a mouth below them. A missed eye is put opposite the one found; drag any eye where it goes, or + EYE and tap the face to add one (any number), − EYE to take the picked one off.\n" +
        "• Eyes, brows and the mouth are rigid parts lying on a smooth fit of the face: they follow its curve, never its polygons, keep their shape and size wherever they move along it, and turn and hide with the head. 'Stands out' raises them off the face; 'Sinks in' is how far into the mesh they may go before it hides them.\n" +
        "• CHANGING: ALL EYES or one eye: size, height, depth, style and colours for every eye at once, or the picked eye alone.\n" +
        "• EYES: almond or round, tilt, lash line and flick, lower lashes, lashes standing up, outline, the coloured ring (smooth, fibres, rings, two-tone, sparkle, toon; a glow), the pupil (round, cat's slit, star, heart, none, button), shine, whites shaded at the corners and veins, eyeshadow; colours of each. Lids take the face's own colour round each eye, so a blink matches the face.\n" +
        "• DRAWN ON BY HAND: draw on the eyes (shown always, only when closed — marks on the lids — or only when open; mirrored for the other eye) and round the mouth (dimples, stubble, scars). The eye or mouth shows behind as a guide.\n" +
        "• VIEW: pinch to zoom, drag with two fingers to move; RESET VIEW goes back.\n" +
        "• BROWS: bushy, length, arch, tilt, taper, hairy, height, in towards the nose; shape (natural, straight, angled, round, tadpole); drawn as hairs, solid, soft powder, sketched or dotted; an outline; a colour fading to a second one. They move with every expression.\n" +
        "• MOUTH PLACE: drag a box across the face. Its skin covers the model's painted mouth (or not).\n" +
        "• INSIDE THE MOUTH: black to pink inside, the throat's depth, lips (smooth, glossy, matte, creased, toon; edge, shine, a liner), teeth (how many show, square or rounded, pointed, gaps, length, fangs, gums; plain, shaded, outlined or with braces; tooth by tooth: take one out, change its length or make it gold, silver, dark or diamond), the tongue (size, groove and bumps) and the uvula, and every colour.\n" +
        "• SOUNDS → MOUTHS: every vowel and consonant of speech, other sounds and feelings has a mouth: standard, made with sliders, drawn, from another rig, or a picture.\n" +
        "• EYE LOOKS: the expressions keyed in Pocket (brows included). Change any with sliders, make new ones, or draw one.\n" +
        "• SAVE keeps the face with the rig; it goes along to Pocket."
}
