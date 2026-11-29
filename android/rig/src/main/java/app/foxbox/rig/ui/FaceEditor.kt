package app.foxbox.rig.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import app.foxbox.rig.Body
import app.foxbox.rig.Rig
import app.foxbox.rig.face.Eye
import app.foxbox.rig.face.EyeKey
import app.foxbox.rig.face.EyeLook
import app.foxbox.rig.face.EyeLooks
import app.foxbox.rig.face.Face
import app.foxbox.rig.face.FaceDraw
import app.foxbox.rig.face.FaceFind
import app.foxbox.rig.face.FaceTrack
import app.foxbox.rig.face.Mouth
import app.foxbox.rig.face.MouthArt
import app.foxbox.rig.face.MouthKey
import app.foxbox.rig.face.Sounds
import app.foxbox.rig.model.Picture
import kotlin.math.abs
import kotlin.math.hypot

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
 * Setting up a 3D rig's face: its eyes (found on the head, or put where they go; any number), the
 * mouth's place drawn across the face, a mouth for every sound (each vowel and consonant, other
 * sounds and feelings: a standard one, one made with sliders, one drawn by hand, one from another
 * rig, or a picture), and its eye expressions.
 */
object FaceEditor {
    private const val EYES = 0; private const val MOUTH = 1; private const val SOUNDS = 2; private const val LOOKS = 3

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

        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = k.col().apply { setBackgroundColor(t.bg) }
        val mv = ModelView(a, 0xFF2A2633.toInt()).also { it.rig = rig; it.pictures = pictures; it.head = true; it.faceDraw = FaceDraw(load) }
        val info = k.label("", 12f)
        val panel = k.col()
        fun refresh() { mv.face = test.state(face, 0); mv.invalidate() }
        fun bake(s: app.foxbox.rig.face.Spot, then: () -> Unit = {}) { Thread { FaceFind.bake(model, s); a.runOnUiThread { refresh(); then() } }.start() }

        // ---- the marks over the model: eyes (picked in gold) and the mouth's place
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = k.dp(2f) }
        var dragFrom: FloatArray? = null; var dragTo: FloatArray? = null
        mv.overlay = { c, _, sv ->
            if (tab == EYES) face.eyes.forEachIndexed { i, e ->
                val p = sv.art(sv.posed(e.spot.bone, e.spot.at)); val r = e.spot.w * 0.5f * mv.pose().size
                dot.color = if (i == picked) t.gold else 0xCC6CC8F0.toInt(); c.drawCircle(p[0], p[1], r.coerceAtLeast(k.dp(10f)), dot)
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
                EYES -> when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (adding) {
                            val (f, d) = mv.sight(e.x, e.y) ?: return@touch true
                            FaceFind.eyeAt(model, f, d, face.eyes.getOrNull(picked), head)?.let { ne -> face.eyes += ne; picked = face.eyes.size - 1; adding = false; refresh(); fill() } ?: k.note("Add an eye", "That's off the model: tap on the face.")
                        } else { movingEye = eyeNear(e.x, e.y); if (movingEye >= 0) { picked = movingEye; fill() } }
                    }
                    MotionEvent.ACTION_MOVE -> if (movingEye >= 0) hitAt(e.x, e.y)?.let { h -> val s = face.eyes[movingEye].spot; val n = FaceFind.spot(h, s.w, s.h, s.bone); s.at = n.at; s.normal = n.normal; s.up = n.up; s.heights = null; mv.quick = true; refresh() }
                    MotionEvent.ACTION_UP -> { if (movingEye >= 0) { mv.quick = false; bake(face.eyes[movingEye].spot) }; movingEye = -1 }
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
                            face.mouth = FaceFind.spot(h, w, hh, head); bake(face.mouth!!)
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
                            face.eyes.clear(); face.eyes += f.eyes; face.mouth = f.mouth; face.skin = f.skin; face.lips = f.lips; picked = 0
                            info.text = when (f.eyesFound) { 2 -> "Found both eyes"; 1 -> "Found one eye; the other is put opposite it: drag it where it goes"; else -> "Couldn't see the eyes: they're put where eyes usually are. Drag them, or + EYE and tap" } +
                                if (f.mouthFound) " and the mouth." else ". The mouth is put below them: MOUTH PLACE to draw it."
                            refresh(); fill()
                        }
                    }
                }.start()
            })
            top.put(button("WHOLE / HEAD", t.grey) { mv.head = !mv.head })
            top.put(button("?", t.grey) { note("Setting up the face", HELP) })
        }
        root.addView(HorizontalScrollView(a).apply { addView(top) })
        root.addView(mv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.15f))
        root.addView(info)
        root.addView(k.slider({ "Turn: ${it.toInt()}°" }, -180f, 180f, 0f) { v, _ -> mv.turn = v })
        root.addView(k.slider({ "Tilt: ${it.toInt()}°" }, -60f, 60f, 0f) { v, _ -> mv.tilt = v })
        val tabs = k.row(); val tabBtns = ArrayList<android.widget.TextView>()
        listOf("EYES", "MOUTH PLACE", "SOUNDS → MOUTHS", "EYE LOOKS").forEachIndexed { i, n -> tabBtns += k.button(n, t.panel) { tab = i; adding = false; fill() }.also { with(k) { tabs.put(it) } } }
        root.addView(HorizontalScrollView(a).apply { addView(tabs) })
        root.addView(ScrollView(a).apply { addView(panel) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val irises = listOf(0xFF5B3A24, 0xFF2E1E12, 0xFF3A6FA8, 0xFF4E8A4A, 0xFF7A8088, 0xFF0C0C0E, 0xFFB07A2A, 0xFF7A4AA8, 0xFFB02828).map { it.toInt() }
        val whites = listOf(0xFFF5F2EA, 0xFFFFFFFF, 0xFFEDE3C8, 0xFF101012).map { it.toInt() }
        val skins = { listOf(face.skin, 0xFFF1C9A8.toInt(), 0xFFD9A685.toInt(), 0xFFB57E5A.toInt(), 0xFF8A5A3C.toInt(), 0xFF5A3A26.toInt(), 0xFFB8C8D8.toInt(), 0xFF8AB06A.toInt()) }
        val lipsCols = listOf(0xFFA4544E, 0xFFC0605A, 0xFF8A3A3A, 0xFF6A2A30, 0xFFD48A8A, 0xFF5A3A3A, 0xFF1A1418).map { it.toInt() }
        val lashes = listOf(0xFF22161A, 0xFF000000, 0xFF4A3020, 0xFF6A6A70).map { it.toInt() }

        fun mouthPicture(m: Mouth?, w: Int = 96): Picture? {
            m ?: return null
            val sp = face.mouth; val h = if (sp != null) (w * sp.h / sp.w).toInt().coerceIn(16, 192) else w / 2
            return m.file?.let { load(it) } ?: m.shape?.let { MouthArt.mouth(it, w, h, face.lips) }
        }
        fun show(s: String) { sound = s; test.mouth.clear(); test.setMouth(MouthKey(0, "s:$s")); refresh() }
        fun eyesTo(l: String, gx: Float = 0f, gy: Float = 0f) { lookId = l; test.eyes.clear(); test.setEyes(EyeKey(0, l, gx, gy, change = 0)); refresh() }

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

        fill = {
            panel.removeAllViews()
            tabBtns.forEachIndexed { i, b -> k.paint(b, if (i == tab) t.gold else t.panel) }
            when (tab) {
                EYES -> {
                    val e = face.eyes.getOrNull(picked)
                    panel.addView(k.label("${face.eyes.size} eye${if (face.eyes.size == 1) "" else "s"}" + (if (e != null) " · eye ${picked + 1} picked (gold)" else "") +
                        ". Tap an eye to pick it, drag it to move it along the face." + if (adding) "\nNow tap where the new eye goes." else "", 12f))
                    val r = k.row()
                    with(k) {
                        r.put(button("+ EYE", if (adding) t.gold else t.green) { adding = !adding; fill() })
                        r.put(button("− EYE", t.red) { if (face.eyes.isNotEmpty()) { face.eyes.removeAt(picked.coerceIn(0, face.eyes.size - 1)); picked = 0; refresh(); fill() } })
                        r.put(button("LOOK ROUND", t.blue) { val g = listOf(-0.9f to 0f, 0.9f to 0f, 0f to 0.8f, 0f to -0.7f, 0f to 0f); val i = (test.eyes.firstOrNull()?.let { k0 -> g.indexOfFirst { it.first == k0.gx && it.second == k0.gy } } ?: -1) + 1; eyesTo(lookId, g[i % g.size].first, g[i % g.size].second) })
                        r.put(button("BLINK", t.blue) { eyesTo(if (lookId == "blink") "open" else "blink") })
                    }
                    panel.addView(HorizontalScrollView(a).apply { addView(r) })
                    if (e != null) {
                        val all = { ch: (Eye) -> Unit -> face.eyes.forEach(ch); refresh() }
                        val base = e.spot.w
                        panel.addView(k.slider({ "Size: ${"%.1f".format(it * 100)} cm across (all eyes)" }, base * 0.3f, base * 3f, base) { v, up -> face.eyes.forEach { x -> val ratio = x.spot.h / x.spot.w; x.spot.w = v; x.spot.h = v * ratio }; refresh(); if (up) face.eyes.forEach { bake(it.spot) } })
                        panel.addView(k.slider({ "Height: ${"%.2f".format(it)} of its width" }, 0.3f, 1.3f, e.spot.h / e.spot.w) { v, up -> face.eyes.forEach { it.spot.h = it.spot.w * v }; refresh(); if (up) face.eyes.forEach { bake(it.spot) } })
                        panel.addView(k.slider({ "Coloured ring: ${"%.2f".format(it)}" }, 0.15f, 0.9f, e.irisSize) { v, _ -> all { it.irisSize = v } })
                        panel.addView(k.button(if (e.cover) "PAINTED EYE COVERED (tap: draw over it)" else "DRAWN OVER THE PAINTED EYE (tap: cover it)", t.purple) { all { it.cover = !e.cover }; fill() })
                        panel.addView(k.label("Coloured ring", 11f)); panel.addView(HorizontalScrollView(a).apply { addView(k.swatches(irises) { c -> all { it.iris = c } }) })
                        panel.addView(k.label("Whites", 11f)); panel.addView(HorizontalScrollView(a).apply { addView(k.swatches(whites) { c -> all { it.white = c } }) })
                        panel.addView(k.label("Lids (skin)", 11f)); panel.addView(HorizontalScrollView(a).apply { addView(k.swatches(skins()) { c -> all { it.skin = c } }) })
                        panel.addView(k.label("Lash line", 11f)); panel.addView(HorizontalScrollView(a).apply { addView(k.swatches(lashes) { c -> all { it.lash = c } }) })
                    }
                }
                MOUTH -> {
                    val m = face.mouth
                    panel.addView(k.label(if (m == null) "Draw across the face where the mouth goes (drag a box)." else "Drag a box across the face to draw the mouth's place again; tap to move it.", 12f))
                    if (m != null) {
                        panel.addView(k.slider({ "Width: ${"%.1f".format(it * 100)} cm" }, m.w * 0.4f, m.w * 2.5f, m.w) { v, up -> m.w = v; refresh(); if (up) bake(m) })
                        panel.addView(k.slider({ "Height: ${"%.1f".format(it * 100)} cm" }, m.h * 0.4f, m.h * 2.5f, m.h) { v, up -> m.h = v; refresh(); if (up) bake(m) })
                    }
                    panel.addView(k.button(if (face.mouthCover) "PAINTED MOUTH COVERED WITH SKIN (tap: don't)" else "MOUTH DRAWN OVER THE MODEL (tap: cover the painted one)", t.purple) { face.mouthCover = !face.mouthCover; refresh(); fill() })
                    panel.addView(k.label("Skin round the mouth", 11f)); panel.addView(HorizontalScrollView(a).apply { addView(k.swatches(skins()) { c -> face.skin = c; refresh() }) })
                    panel.addView(k.label("Lips", 11f)); panel.addView(HorizontalScrollView(a).apply { addView(k.swatches(lipsCols) { c -> face.lips = c; refresh() }) })
                }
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
        dlg.show()
        if (rig0.face == null) top.getChildAt(2).performClick() else { refresh() }
        fill()
    }

    private const val HELP = "• FIND EYES & MOUTH looks at the head from the front for two dark marks side by side (the eyes) and a mouth below them. A missed eye is put opposite the one found; drag any eye where it goes, or + EYE and tap the face to add one (any number), − EYE to take the picked one off.\n" +
        "• Eyes are drawn on the face's own surface: they turn and hide with the head. Set their size, height, coloured ring, whites, lids and lash line; cover the model's own painted eyes or draw over them.\n" +
        "• MOUTH PLACE: drag a box across the face where the mouth goes. Its skin covers the model's painted mouth (or not).\n" +
        "• SOUNDS → MOUTHS: every vowel and consonant of speech, other sounds (a breath, hmm, uh, a laugh…) and feelings (smile, frown…) has a mouth. Tap one to change it: a standard mouth, one made with sliders, one you draw, one from another rig, or a picture. Each mouth has its own size. Lip sync in Pocket uses these.\n" +
        "• EYE LOOKS: the expressions keyed in Pocket (open, blink, happy, sad, angry, surprised, sleepy, winks…). Change any with sliders, make new ones, or draw one.\n" +
        "• SAVE keeps the face with the rig; it goes along to Pocket."
}
