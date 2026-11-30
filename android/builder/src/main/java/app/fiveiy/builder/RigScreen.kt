package app.fiveiy.builder

import app.foxbox.rig.ui.showBarless
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import app.foxbox.rig.make.Gltf
import app.foxbox.rig.make.Img
import app.foxbox.rig.make.RigMaker
import app.foxbox.rig.Body
import app.foxbox.rig.Joint
import app.foxbox.rig.JointAxes
import app.foxbox.rig.NamedPose
import app.foxbox.rig.Pose
import app.foxbox.rig.Rig
import app.foxbox.rig.RigMove
import app.foxbox.rig.RigMoves
import app.foxbox.rig.RigSolver
import app.foxbox.rig.Template
import app.foxbox.rig.V3
import app.foxbox.rig.Values
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 3D → 2D rigs. Pick a rigged 3D model (.glb or .gltf, from Blender, Mixamo, Sketchfab…);
 * the Builder draws every body part from every angle and saves a 2D rig (.5rig) in the
 * world folder's rigs/ folder. Look at it turned and tilted, play its moves, pose it (drag the
 * joints, or pick a standard pose or move and set its sliders), keep poses and moves with it,
 * and send it to 5IY Pocket to animate: what's kept goes with it.
 */
class RigScreen(private val a: MainActivity, private val ws: Workspace, private val close: () -> Unit) {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private fun dp(v: Float) = v * a.resources.displayMetrics.density
    private fun dpi(v: Float) = dp(v).toInt()

    private var rig: Rig? = null
    private var rigFile = ""
    private val bitmaps = HashMap<String, Bitmap>()
    private lateinit var preview: Preview
    private lateinit var list: LinearLayout
    private lateinit var info: TextView
    private lateinit var moveBtn: TextView
    private lateinit var poseBtn: TextView
    /** Which of the rig's moves plays (−1 none). */
    private var moveAt = -1
    /** The picked joint's sliders (shown while posing): forwards/back, up/down (or out/in), twist, size. */
    private lateinit var jointBox: LinearLayout
    private val jointBars = ArrayList<Pair<TextView, SeekBar>>()
    private var syncing = false

    fun build(): View {
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(MainActivity.BG) }
        val top = row()
        top.put(button("◀ BACK", MainActivity.GREY) { release(); close() })
        top.put(button("+ FROM A 3D MODEL", MainActivity.GREEN) { chooseModel() })
        top.put(button("SEND TO POCKET", MainActivity.PURPLE) { share() })
        top.put(button("DELETE", MainActivity.RED) { delete() })
        top.put(button("?", MainActivity.GREY) { help() })
        root.addView(HorizontalScrollView(a).apply { addView(top) })
        list = row()
        root.addView(HorizontalScrollView(a).apply { addView(list) })
        preview = Preview()
        root.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        info = TextView(a).apply { setTextColor(0xFFD8D8E0.toInt()); textSize = 12f; typeface = Typeface.MONOSPACE; setPadding(dpi(10f), dpi(4f), dpi(10f), dpi(4f)) }
        root.addView(info)
        root.addView(slider("TURN", 360, 0) { preview.turn = it - 180f })
        root.addView(slider("TILT", 120, 60) { preview.tilt = it - 60f })
        jointBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        repeat(4) { k ->
            val lab = label("").apply { textSize = 11f }
            val sb = SeekBar(a).apply {
                max = 1000
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { if (u && !syncing) jointSlid(k, p / 1000f) }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }
            jointBox.addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dpi(8f), 0, dpi(8f), 0)
                addView(lab, LinearLayout.LayoutParams(dpi(170f), ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(sb, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
            jointBars += lab to sb
        }
        root.addView(jointBox)
        val r2 = row()
        r2.put(button("POSES & MOVES", MainActivity.GREEN) { library() })
        poseBtn = button("✥ POSE IT", MainActivity.GREY) { posing(!preview.posing) }
        r2.put(poseBtn)
        r2.put(button("KEEP POSE", MainActivity.PURPLE) { keepPose() })
        r2.put(button("KEPT…", MainActivity.PURPLE) { kept() })
        moveBtn = button("▶ MOVE", MainActivity.BLUE) { nextMove() }
        r2.put(moveBtn)
        r2.put(button("🦴 RIGGING", MainActivity.GOLD) { rigging() })
        r2.put(button("☺ FACE", MainActivity.GOLD) { face() })
        r2.put(button("✋ HANDS", MainActivity.GOLD) { hands() })
        r2.put(button("■ STILL", MainActivity.GREY) { still() })
        r2.put(button("RESET", MainActivity.GREY) { preview.still = null; heldProps = emptyList(); heldModel = null; preview.resetView(); still(); preview.invalidate() })
        root.addView(HorizontalScrollView(a).apply { addView(r2) })
        refreshList()
        return root
    }

    // ---------------------------------------------------------------- the rigs in the folder
    private fun rigsDir() = ws.dir("rigs")
    private fun refreshList() {
        io.execute {
            val names = runCatching { rigsDir()?.let { d -> ws.list(d).filter { it.name.endsWith(".5rig") }.map { it.name } } }.getOrNull() ?: emptyList()
            main.post {
                list.removeAllViews()
                if (names.isEmpty()) list.put(label("No rigs yet: tap + FROM A 3D MODEL"))
                for (n in names.sorted()) list.put(button(n.removeSuffix(".5rig"), if (n == rigFile) MainActivity.GOLD else MainActivity.PANEL) { open(n) })
                if (rig == null) names.firstOrNull()?.let { open(it) }
            }
        }
    }

    private fun open(name: String) {
        io.execute {
            val r = runCatching {
                val d = rigsDir() ?: error("no rigs folder")
                val e = ws.list(d).firstOrNull { it.name == name } ?: error("not found")
                load(ws.read(e.id, 200L shl 20) ?: error("too big"))
            }
            main.post {
                r.onSuccess { (rg, bm) ->
                    release(); rig = rg; rigFile = name; heldProps = emptyList(); heldModel = null; bitmaps.putAll(bm); synchronized(facePics) { facePics.clear() }
                    preview.rig = rg; preview.still = null; still(); posing(false)
                    showInfo(); preview.invalidate(); refreshList()
                }.onFailure { a.toastIt("Couldn't open $name: ${it.message}") }
            }
        }
    }

    private fun load(zip: ByteArray): Pair<Rig, Map<String, Bitmap>> {
        var json: String? = null; val bm = HashMap<String, Bitmap>(); var mesh: ByteArray? = null; var model: ByteArray? = null
        val tex = HashMap<String, ByteArray>(); val face = HashMap<String, ByteArray>()
        ZipInputStream(zip.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val b = z.readBytes()
                when {
                    e.name == "rig.json" -> json = String(b)
                    e.name == "mesh.bin" -> mesh = b
                    e.name == "model.bin" -> model = b
                    e.name.startsWith("tex/") -> tex[e.name] = b
                    e.name.startsWith("face/") -> face[e.name] = b
                    e.name.endsWith(".png") && e.name.startsWith("parts/") -> BitmapFactory.decodeByteArray(b, 0, b.size)?.let { bm[e.name] = it }
                }
            }
        }
        val rig = Rig.fromJson(org.json.JSONObject(json ?: error("not a rig")))
        mesh?.let { rig.mesh = app.foxbox.rig.RigMesh.from(it) }
        model?.let { rig.model = app.foxbox.rig.model.Model3D.from(it) }
        // a 3D model's pictures, at most 1024 across
        pics3d = rig.model?.materials?.map { m -> m.picture?.let { tex[it] }?.let { b ->
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(b, 0, b.size, o)
            var sample = 1; while (maxOf(o.outWidth, o.outHeight) / sample > 1024) sample *= 2
            BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample })?.let { x ->
                val px = IntArray(x.width * x.height); x.getPixels(px, 0, x.width, 0, 0, x.width, x.height); app.foxbox.rig.model.Picture(x.width, x.height, px).also { x.recycle() }
            }
        } } ?: emptyList()
        faceFiles = face
        return rig to bm
    }
    private var pics3d: List<app.foxbox.rig.model.Picture?> = emptyList()
    /** The rig's face pictures (drawn mouths and eyes), by file name. */
    private var faceFiles: Map<String, ByteArray> = emptyMap()
    private val facePics = HashMap<String, app.foxbox.rig.model.Picture?>()
    private fun facePicture(f: String) = synchronized(facePics) { facePics.getOrPut(f) { faceFiles[f]?.let { app.foxbox.rig.ui.Kit.decode(it, 512) } } }
    private val faceDraw = app.foxbox.rig.face.FaceDraw { facePicture(it) }

    private fun release() { bitmaps.values.forEach { it.recycle() }; bitmaps.clear(); rig = null; preview.rig = null }

    private fun showInfo() {
        val rg = rig ?: run { info.text = ""; return }
        val kind = when (Body(rg).kind) { Body.Kind.PERSON -> "a person"; Body.Kind.ANIMAL -> "an animal (four legs)"; else -> "not a person or animal" }
        info.text = (rg.model?.let { m -> "${rg.name}: a 3D model, drawn live · ${m.triangles} triangles · ${rg.bones.size} joints · ${"%.2f".format(rg.height)} m tall · $kind" }
            ?: "${rg.name}: ${rg.bones.size} bones · ${rg.views.size} angles · ${"%.2f".format(rg.height)} m tall · ${rg.style} · $kind") +
            (if (rg.poses.isNotEmpty() || rg.moves.isNotEmpty()) " · kept: ${rg.poses.size} poses, ${rg.moves.size} moves" else "") +
            (rg.face?.let { f -> " · face: ${f.eyes.size} eye${if (f.eyes.size == 1) "" else "s"}, ${if (f.mouth != null) "${f.mouths.size} mouths" else "no mouth place yet"}" } ?: "") +
            (if (rg.model != null && rg.bones.size <= 1) "\nNo skeleton yet: 🦴 RIGGING › RIG AS A PERSON fits one to it." else "") +
            (if (rg.model == null && (rg.mesh == null || rg.maker < Rig.MAKER)) "\nMade by an older Builder: make it again from its model so joints stay closed and twisted or raised limbs look right." else "") +
            (if (rg.credit.isNotBlank()) "\n${rg.credit}" else "")
    }

    // ---------------------------------------------------------------- making one from a 3D model
    private fun chooseModel() {
        io.execute {
            val models = runCatching { ws.dir("models")?.let { d -> ws.list(d).filter { f -> app.foxbox.rig.model.ModelFiles.ENDINGS.any { f.name.endsWith(".$it", true) } } } }.getOrNull() ?: emptyList()
            main.post {
                val items = models.map { it.name } + "Pick a file on the phone…" + "The wooden mannequin (comes with the Builder)"
                AlertDialog.Builder(a).setTitle("Which 3D model? (GLB, FBX or USDZ, e.g. from Meshy)").setItems(items.toTypedArray()) { _, i ->
                    if (i == models.size + 1) options("Mannequin.glb", app.foxbox.rig.make.Mannequin.glb()) { null }
                    else if (i < models.size) {
                        val e = models[i]
                        io.execute {
                            val bytes = runCatching { ws.read(e.id, 300L shl 20) }.getOrNull()
                            val dirId = ws.dir("models")
                            main.post { if (bytes == null) a.toastIt("Couldn't read ${e.name}") else options(e.name, bytes) { n -> dirId?.let { d -> ws.list(d).firstOrNull { it.name.equals(n.substringAfterLast('/'), true) }?.let { ws.read(it.id, 300L shl 20) } } } }
                        }
                    } else a.pickModel()
                }.showBarless()
            }
        }
    }

    /** A model file picked from anywhere on the phone (a .gltf picked this way must have its data inside it). */
    fun modelPicked(uri: Uri) {
        io.execute {
            val r = runCatching {
                val name = a.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "model.glb"
                name to (a.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("couldn't read it"))
            }
            main.post { r.onSuccess { (n, b) -> options(n, b) { null } }.onFailure { a.toastIt("Couldn't read the model: ${it.message}") } }
        }
    }

    private fun options(fileName: String, bytes: ByteArray, sibling: (String) -> ByteArray?) {
        val scene = runCatching { app.foxbox.rig.model.ModelFiles.read(bytes, fileName, sibling) }.getOrElse { a.toastIt("Not a model I can read: ${it.message}"); return }
        // flat 2D pieces can only be drawn from glTF (GLB)
        val g = runCatching { Gltf.read(bytes, sibling) }.getOrNull()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(20f), dpi(8f), dpi(20f), 0) }
        fun cap(s: String) = TextView(a).apply { text = s; textSize = 13f; setPadding(0, dpi(10f), 0, dpi(2f)) }
        val name = EditText(a).apply { setText(fileName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _-]"), "_")); inputType = InputType.TYPE_CLASS_TEXT }
        box.addView(cap("Name")); box.addView(name)
        fun radios(title: String, opts: List<String>, sel: Int): RadioGroup {
            box.addView(cap(title))
            return RadioGroup(a).apply { orientation = RadioGroup.VERTICAL; opts.forEachIndexed { i, s -> addView(RadioButton(a).apply { text = s; id = 1000 + i; isChecked = i == sel }) } }.also { box.addView(it) }
        }
        val kind = radios("Kind", listOf("3D model, drawn live in Pocket: any angle, any pose (recommended)", "Flat 2D pieces drawn from every angle (the older way; GLB only)"), 0)
        if (g == null) kind.getChildAt(1).isEnabled = false
        box.addView(cap("For flat 2D pieces only:").apply { setPadding(0, dpi(14f), 0, 0) })
        val look = radios("Look", listOf("Cel-shaded (bands of shade, like the game's art)", "Smooth shading", "Pixel art (blocky, few colours)"), 0)
        val angles = radios("Angles (every piece is drawn from all of them)", listOf(
            "All round: 8 turns × 5 heights, and from above and below (best for twisting and bending any way)",
            "Lighter: 8 turns × 3 heights, and from above and below (quicker, smaller)",
            "Smoothest turning: 16 turns × 5 heights, and from above and below (slow, big)"), 0)
        val detail = radios("Detail (how many pixels tall)", listOf("Small: 256 px", "Normal: 512 px", "Large: 1024 px (for 4K)"), 1)
        box.addView(cap("Real height in metres (empty = work it out)"))
        val height = EditText(a).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; hint = "e.g. 1.75" }
        box.addView(height)
        val moves = CheckBox(a).apply { text = "Bring in the model's moves (${scene.anims.size}: ${scene.anims.take(4).joinToString { it.name }}${if (scene.anims.size > 4) "…" else ""})"; isChecked = scene.anims.isNotEmpty(); isEnabled = scene.anims.isNotEmpty() }
        box.addView(moves)
        AlertDialog.Builder(a).setTitle("Make a rig").setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Make it") { _, _ ->
                val nm = name.text.toString().trim().ifEmpty { "Rig" }
                if (kind.checkedRadioButtonId == 1000 || g == null) {
                    if (!moves.isChecked) scene.anims.clear()
                    make3d(scene, nm, height.text.toString().toFloatOrNull() ?: 0f)
                    return@setPositiveButton
                }
                val o = RigMaker.Options(
                    name = name.text.toString().trim().ifEmpty { "Rig" },
                    style = listOf("cel", "smooth", "pixel")[look.checkedRadioButtonId - 1000],
                    turns = if (angles.checkedRadioButtonId == 1002) 16 else 8,
                    tilts = if (angles.checkedRadioButtonId == 1001) floatArrayOf(-45f, 0f, 45f) else floatArrayOf(-60f, -30f, 0f, 30f, 60f),
                    poles = true,
                    heightPx = listOf(256, 512, 1024)[detail.checkedRadioButtonId - 1000],
                    moves = moves.isChecked,
                    realHeight = height.text.toString().toFloatOrNull() ?: 0f,
                )
                make(g, o)
            }.setNegativeButton("Cancel", null).showBarless()
    }

    /** A 3D rig: the model itself, its skeleton and moves, packed as a .5rig for Pocket to draw live. */
    private fun make3d(scene: app.foxbox.rig.model.Scene3D, name: String, realHeight: Float) {
        val msg = TextView(a).apply { setPadding(dpi(24f), dpi(18f), dpi(24f), dpi(18f)); textSize = 15f; text = "Making $name…" }
        val dlg = AlertDialog.Builder(a).setTitle("Making $name").setView(msg).setCancelable(false).showBarless()
        io.execute {
            val r = runCatching {
                val res = app.foxbox.rig.model.Model3DMaker.make(scene, name, realHeight)
                val bo = java.io.ByteArrayOutputStream()
                ZipOutputStream(bo).use { z ->
                    fun put(n: String, b: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
                    put("rig.json", res.rig.toJson().toString().toByteArray())
                    put("model.bin", res.model.bytes())
                    for ((n, b) in res.pictures) put(n, b)
                }
                val file = name.replace(Regex("[^A-Za-z0-9 _-]"), "_") + ".5rig"
                ws.write(rigsDir() ?: error("no rigs folder"), file, "application/octet-stream", bo.toByteArray())
                file to res.notes
            }
            main.post {
                dlg.dismiss()
                r.onSuccess { (file, notes) ->
                    AlertDialog.Builder(a).setTitle("Made rigs/$file").setMessage(notes.joinToString("\n\n") + "\n\nIt's the 3D model itself: Pocket draws it live in every pose. Turn it, pose it and keep poses here, then SEND TO POCKET.").setPositiveButton("OK", null).showBarless()
                    rigFile = file; open(file)
                }.onFailure { AlertDialog.Builder(a).setTitle("Couldn't make the rig").setMessage(it.message ?: it.toString()).setPositiveButton("OK", null).showBarless() }
            }
        }
    }

    private fun make(g: Gltf, o: RigMaker.Options) {
        val msg = TextView(a).apply { setPadding(dpi(24f), dpi(18f), dpi(24f), dpi(18f)); textSize = 15f; text = "Starting…" }
        val dlg = AlertDialog.Builder(a).setTitle("Making ${o.name}").setView(msg).setCancelable(false).showBarless()
        io.execute {
            val r = runCatching {
                val res = RigMaker(g) { b -> BitmapFactory.decodeByteArray(b, 0, b.size)?.let { bm -> Img(bm.width, bm.height).also { bm.getPixels(it.px, 0, bm.width, 0, 0, bm.width, bm.height); bm.recycle() } } }
                    .make(o) { p, s -> main.post { msg.text = "$s\n${(p * 100).toInt()}%" } }
                val file = o.name.replace(Regex("[^A-Za-z0-9 _-]"), "_") + ".5rig"
                ws.write(rigsDir() ?: error("no rigs folder"), file, "application/octet-stream", res.zip())
                file to res.notes
            }
            main.post {
                dlg.dismiss()
                r.onSuccess { (file, notes) ->
                    AlertDialog.Builder(a).setTitle("Made rigs/$file").setMessage(notes.joinToString("\n\n") + "\n\nTurn and tilt it below, play its moves, then SEND TO POCKET to animate it.").setPositiveButton("OK", null).showBarless()
                    rigFile = file; open(file)
                }.onFailure { AlertDialog.Builder(a).setTitle("Couldn't make the rig").setMessage(it.message ?: it.toString()).setPositiveButton("OK", null).showBarless() }
            }
        }
    }

    // ---------------------------------------------------------------- sending and deleting
    private fun share() {
        if (rigFile.isEmpty()) { a.toastIt("Make or pick a rig first"); return }
        io.execute {
            val e = runCatching { rigsDir()?.let { d -> ws.list(d).firstOrNull { it.name == rigFile } } }.getOrNull()
            main.post {
                if (e == null) { a.toastIt("Couldn't find $rigFile"); return@post }
                val send = Intent(Intent.ACTION_SEND).setType("application/x-5iy-rig").putExtra(Intent.EXTRA_STREAM, ws.uri(e.id)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                runCatching { a.startActivity(Intent.createChooser(send, "Send ${rigFile.removeSuffix(".5rig")} to…")) }.onFailure { a.toastIt("Nothing on this phone takes rigs yet: install 5IY Pocket") }
            }
        }
    }

    private fun delete() {
        if (rigFile.isEmpty()) return
        AlertDialog.Builder(a).setMessage("Delete rigs/$rigFile? (The 3D model stays.)").setPositiveButton("Delete") { _, _ ->
            val f = rigFile
            io.execute { runCatching { rigsDir()?.let { d -> ws.list(d).firstOrNull { it.name == f }?.let { ws.delete(it.id) } } }; main.post { release(); rigFile = ""; refreshList(); preview.invalidate(); info.text = "" } }
        }.setNegativeButton("Cancel", null).showBarless()
    }

    private fun help() {
        AlertDialog.Builder(a).setTitle("3D models → 2D rigs").setMessage(
            "• Put rigged 3D models in your world folder's models/ folder (.glb is best; a .gltf works with its .bin and pictures beside it), or pick one anywhere on the phone (a .glb).\n" +
            "• Rigged means it has a skeleton (bones) and skin weights: models from Mixamo, Blender, Sketchfab and most 3D tools are. Export as glTF 2.0 Binary (.glb), without Draco compression.\n" +
            "• The Builder keeps the bones that matter (fingers ride with the hand), draws every body part from every angle in the look you pick, and brings in the model's own moves (walk, run…).\n" +
            "• It saves a .5rig in rigs/. Turn and tilt it with the sliders. ✥ POSE IT: drag a joint to swing the bone to it, or a hand, foot or head (red) to reach with the limb. Tap a joint for its sliders: forwards/back, up/down (out/in for a leg), twist (turning a forearm palm up, say) and size, so any joint can turn any way.\n" +
            "• POSES & MOVES: standard poses (stand, sit, kneel, wave, point, cheer, crouch, lie down…) and moves (walk, run, jump, dance, wave, punch, kick…), each with sliders. Animals get walk, trot, sit and lie down; anything else gets breathe, bob, sway, spin and wobble.\n" +
            "• KEEP POSE or KEEP WITH THE RIG saves poses and moves inside the rig, by name; KEPT… shows, renames or removes them. SEND TO POCKET takes them along: in Pocket they're under Poses… › Kept with this rig.\n" +
            "• 🦴 RIGGING (3D rigs): see the bones over the model, move joints, add bones (a jaw, a tail, ears, hair, fingers) that take over the body round them, take bones out, work out the skin weights again, or fit a person's skeleton to a model with none.\n" +
            "• ☺ FACE (3D rigs): the eyes are found on the head (or put where they go, any number), drag a box for the mouth's place, then give every sound (each vowel and consonant, a breath, hmm, a laugh, smile, frown…) a mouth: standard, made with sliders, drawn by hand, from another rig or the mouths/ folder, or a picture. Eye expressions too. Pocket keys them on frames and lip-syncs voice-overs with them.\n" +
            "• Only use models you have the right to use. Many free models need you to credit their maker: the rig keeps the credit the model carries.")
            .setPositiveButton("OK", null).showBarless()
    }

    // ---------------------------------------------------------------- rigging and the face (3D rigs)
    private val theme = app.foxbox.rig.ui.Theme(MainActivity.BG, MainActivity.PANEL, 0xFFD8D8E0.toInt(), MainActivity.INK, MainActivity.GOLD, MainActivity.GREEN,
        MainActivity.RED, MainActivity.BLUE, MainActivity.PURPLE, MainActivity.GREY)

    /** Bones: move joints, add (a jaw, a tail…) and take out bones, work out weights, or fit a person's skeleton to a model with none. */
    private fun rigging() {
        val r = rig ?: run { a.toastIt("Make or pick a rig first"); return }
        if (r.model == null) { a.toastIt("Rigging is for 3D rigs: make one from a 3D model (Kind: 3D model)"); return }
        still(); posing(false)
        app.foxbox.rig.ui.RigEditor.show(a, theme, r, pics3d) { nr, nm, done ->
            saveRig(nr.also { it.model = nm }, nm) { preview.still = null; done(); a.toastIt("Rigging kept: SEND TO POCKET takes it along") }
        }
    }

    /** Props in the hands, to try out (Pocket keeps them with the frames). */
    private var heldProps: List<Pair<app.foxbox.rig.model.Grasp.Hold, app.foxbox.rig.model.Props.Prop>> = emptyList()
    private var heldModel: Pair<app.foxbox.rig.model.Model3D, Pair<app.foxbox.rig.model.Model3D, List<app.foxbox.rig.model.Picture?>>>? = null

    /** Hand poses (only the hands change), and the fingers rigged for a model whose hands came without them. */
    private fun hands() {
        val r = rig ?: run { a.toastIt("Make or pick a rig first"); return }
        if (r.model == null) { a.toastIt("Hand poses are for 3D rigs: make one from a 3D model (Kind: 3D model)"); return }
        still(); posing(false)
        val start = (preview.still?.copy() ?: Pose(r.bones.size)).also { it.turn = preview.turn; it.tilt = preview.tilt }
        app.foxbox.rig.ui.HandPoser.show(a, theme, r, pics3d, start, "Hands", { then ->
            val cur = rig
            if (cur == null) then(null) else io.execute {
                val res = runCatching { app.foxbox.rig.model.Hands.rigFingers(cur, cur.model!!) }.getOrNull()
                main.post {
                    if (res == null || res.rig.bones.size == cur.bones.size) then(null)
                    else saveRig(res.rig.also { it.model = res.model }, res.model) { then(rig); a.toastIt("Fingers rigged and kept with ${cur.name}: SEND TO POCKET takes them along") }
                }
            }
        }, heldProps) { pz, hs -> preview.still = pz; heldProps = hs; heldModel = null; preview.invalidate(); showJoint()
            a.toastIt(if (hs.isEmpty()) "Hands posed: KEEP POSE keeps the whole pose with the rig" else "Holding ${hs.joinToString(" and ") { it.second.name.lowercase() }} (here to try out; in Pocket it's kept with the frame)")
        }
    }

    /** The face: find or place the eyes, draw the mouth's place, a mouth for every sound, eye expressions. */
    private fun face() {
        val r = rig ?: run { a.toastIt("Make or pick a rig first"); return }
        if (r.model == null) { a.toastIt("Faces are for 3D rigs: make one from a 3D model (Kind: 3D model)"); return }
        still(); posing(false)
        io.execute {
            // other rigs (and pictures in mouths/) whose mouths can be used here
            val others = runCatching { rigsDir()?.let { d -> ws.list(d).filter { it.name.endsWith(".5rig") && it.name != rigFile }.map { it.name } } }.getOrNull() ?: emptyList()
            val loose = runCatching { ws.dir("mouths")?.let { d -> ws.list(d).filter { f -> listOf(".png", ".jpg", ".jpeg", ".webp").any { f.name.endsWith(it, true) } } } }.getOrNull() ?: emptyList()
            main.post {
                val names = others.map { it.removeSuffix(".5rig") } + (if (loose.isNotEmpty()) listOf("Pictures in the mouths/ folder (${loose.size})") else emptyList())
                app.foxbox.rig.ui.FaceEditor.show(a, theme, r, pics3d, object : app.foxbox.rig.ui.FaceHost {
                    override fun picture(file: String) = facePicture(file)
                    override fun others() = names
                    override fun mouthsOf(i: Int): List<Pair<app.foxbox.rig.face.Mouth, app.foxbox.rig.model.Picture?>> {
                        if (i >= others.size) return loose.mapNotNull { f -> ws.read(f.id, 20L shl 20)?.let { b -> app.foxbox.rig.ui.Kit.decode(b, 512)?.let { p -> app.foxbox.rig.face.Mouth("x", f.name.substringBeforeLast('.')) to p } } }
                        val d = rigsDir() ?: return emptyList()
                        val e = ws.list(d).firstOrNull { it.name == others[i] } ?: return emptyList()
                        var json: String? = null; val pics = HashMap<String, ByteArray>()
                        ZipInputStream((ws.read(e.id, 300L shl 20) ?: return emptyList()).inputStream()).use { z ->
                            while (true) { val en = z.nextEntry ?: break; if (en.name == "rig.json") json = String(z.readBytes()) else if (en.name.startsWith("face/")) pics[en.name] = z.readBytes() }
                        }
                        val f = runCatching { Rig.fromJson(org.json.JSONObject(json ?: return emptyList())).face }.getOrNull() ?: return emptyList()
                        return f.mouths.map { m -> m to m.file?.let { pics[it] }?.let { app.foxbox.rig.ui.Kit.decode(it, 512) } }
                    }
                    override fun pickPicture(then: (ByteArray) -> Unit) = a.pickImage(then)
                    override fun save(face: app.foxbox.rig.face.Face, files: Map<String, ByteArray>, done: () -> Unit) {
                        val cur = rig ?: return
                        saveRig(cur.with().also { it.face = face }, null, files) { done(); a.toastIt("Face kept with ${cur.name}: SEND TO POCKET takes it along") }
                    }
                })
            }
        }
    }

    private fun nextMove() {
        val r = rig ?: return
        if (r.moves.isEmpty()) { a.toastIt("No moves kept with this rig yet: try POSES & MOVES"); return }
        moveAt = (moveAt + 1) % r.moves.size
        play(r.moves[moveAt])
    }
    private fun play(mv: RigMove) {
        posing(false)
        preview.frames = mv.frames; preview.fps = mv.fps; preview.t0 = System.nanoTime(); preview.invalidate()
        moveBtn.text = "▶ " + mv.name.uppercase().take(14)
    }
    private fun still() { preview.frames = null; moveAt = -1; moveBtn.text = "▶ MOVE"; preview.invalidate() }
    private fun posing(on: Boolean) {
        if (on && rig == null) return
        if (on) still()
        preview.posing = on
        poseBtn.text = if (on) "✥ POSING" else "✥ POSE IT"
        poseBtn.background = GradientDrawable().apply { cornerRadius = dp(8f); setColor(if (on) MainActivity.GOLD else MainActivity.GREY) }
        poseBtn.setTextColor(if (on) MainActivity.INK else 0xFFFFFFFF.toInt())
        if (on) a.toastIt("Drag a joint to swing the bone to it; drag a hand, foot or head to reach. Tap a joint for its sliders: forwards/back, up/down, twist, size")
        showJoint()
        preview.invalidate()
    }

    /** Shows (or hides) the picked joint's sliders, set to how it's turned now. */
    private fun showJoint() {
        val r = rig; val b = preview.picked
        val on = r != null && preview.posing && b in r.bones.indices
        jointBox.visibility = if (on) View.VISIBLE else View.GONE
        if (!on || r == null) return
        val j = preview.still?.joints?.getOrNull(b) ?: Joint()
        val f = JointAxes.frame(r, b); val an = JointAxes.angles(r, j, b, f)
        syncing = true
        val name = r.bones[b].name
        jointBars[0].first.text = "$name\n${f.label1}: ${an[0].roundToInt()}°"; jointBars[0].second.progress = ((an[0] + 180f) / 360f * 1000).roundToInt()
        jointBars[1].first.text = "${f.label2}: ${an[1].roundToInt()}°"; jointBars[1].second.progress = ((an[1] + 90f) / 180f * 1000).roundToInt()
        jointBars[2].first.text = "${f.label3}: ${an[2].roundToInt()}°"; jointBars[2].second.progress = ((an[2] + 180f) / 360f * 1000).roundToInt()
        jointBars[3].first.text = "Size: ${"%.2f".format(j.size)}×"; jointBars[3].second.progress = (ln(j.size / 0.25f) / ln(16f) * 1000).roundToInt().coerceIn(0, 1000)
        syncing = false
    }

    /** A joint slider moved: k is forwards/back, up/down, twist or size; v from 0 to 1. */
    private fun jointSlid(k: Int, v: Float) {
        val r = rig ?: return; val b = preview.picked
        if (b !in r.bones.indices) return
        val st = preview.still ?: Pose(r.bones.size).also { preview.still = it }
        val j = st.joints[b]
        if (k == 3) j.size = 0.25f * 16f.pow(v)
        else {
            val f = JointAxes.frame(r, b); val an = JointAxes.angles(r, j, b, f)
            when (k) { 0 -> an[0] = v * 360f - 180f; 1 -> an[1] = v * 180f - 90f; else -> an[2] = v * 360f - 180f }
            JointAxes.set(r, j, b, an[0], an[1], an[2], f)
        }
        showJoint(); preview.invalidate()
    }

    // ---------------------------------------------------------------- keeping poses and moves with the rig
    /** Writes the rig's description back into its .5rig (pictures and skins are copied as they are). */
    private fun saveRig(r: Rig, model: app.foxbox.rig.model.Model3D? = null, files: Map<String, ByteArray> = emptyMap(), done: () -> Unit = {}) {
        val file = rigFile.ifEmpty { return }
        io.execute {
            val res = runCatching {
                val d = rigsDir() ?: error("no rigs folder")
                val e = ws.list(d).firstOrNull { it.name == file } ?: error("$file isn't there any more")
                val old = ws.read(e.id, 300L shl 20) ?: error("too big")
                val out = ByteArrayOutputStream()
                ZipOutputStream(out).use { zo ->
                    ZipInputStream(old.inputStream()).use { zi ->
                        while (true) {
                            val en = zi.nextEntry ?: break
                            if (files.containsKey(en.name)) continue
                            val b = when {
                                en.name == "rig.json" -> r.toJson().toString().toByteArray()
                                en.name == "model.bin" && model != null -> model.bytes()
                                else -> zi.readBytes()
                            }
                            zo.putNextEntry(ZipEntry(en.name)); zo.write(b); zo.closeEntry()
                        }
                    }
                    for ((n, b) in files) { zo.putNextEntry(ZipEntry(n)); zo.write(b); zo.closeEntry() }
                }
                ws.write(d, file, "application/octet-stream", out.toByteArray())
            }
            main.post {
                res.onSuccess { if (files.isNotEmpty()) { faceFiles = faceFiles + files; synchronized(facePics) { facePics.clear() } }; rig = r; preview.rig = r; showInfo(); preview.invalidate(); done() }
                    .onFailure { a.toastIt("Couldn't save the rig: ${it.message}") }
            }
        }
    }

    private fun askName(title: String, start: String, then: (String) -> Unit) {
        val box = EditText(a).apply { setText(start); setSelection(start.length); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
        AlertDialog.Builder(a).setTitle(title).setView(LinearLayout(a).apply { setPadding(dpi(20f), dpi(8f), dpi(20f), 0); addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) })
            .setPositiveButton("OK") { _, _ -> then(box.text.toString().trim().ifEmpty { start }) }.setNegativeButton("Cancel", null).showBarless()
    }

    private fun keepPose() {
        val r = rig ?: return
        val p = preview.shownPose() ?: run { a.toastIt("Pose it first: ✥ POSE IT, or pick one in POSES & MOVES"); return }
        askName("Keep this pose with ${r.name} as…", "Pose ${r.poses.size + 1}") { n ->
            saveRig(r.with(poses = r.poses.filter { it.name != n } + NamedPose(n, p))) { a.toastIt("Kept \"$n\": SEND TO POCKET takes it along") }
        }
    }

    /** The poses and moves kept with this rig: show one, rename it, or take it off. */
    private fun kept() {
        val r = rig ?: return
        val names = r.poses.map { "◆ ${it.name} (pose)" } + r.moves.map { "▶ ${it.name} (move, ${"%.1f".format(it.frames.size / it.fps)} s)" }
        if (names.isEmpty()) { a.toastIt("Nothing kept yet: pose it, or pick a standard pose or move, then keep it"); return }
        AlertDialog.Builder(a).setTitle("Kept with ${r.name}").setItems(names.toTypedArray()) { _, i ->
            val isPose = i < r.poses.size
            val name = if (isPose) r.poses[i].name else r.moves[i - r.poses.size].name
            AlertDialog.Builder(a).setTitle(name).setItems(arrayOf("Show it", "Rename", "Take it off the rig")) { _, k ->
                when (k) {
                    0 -> if (isPose) { still(); preview.still = r.poses[i].pose.copy(); preview.invalidate() } else play(r.moves[i - r.poses.size])
                    1 -> askName("Rename \"$name\"", name) { n ->
                        saveRig(if (isPose) r.with(poses = r.poses.mapIndexed { j, p -> if (j == i) NamedPose(n, p.pose) else p })
                                else r.with(moves = r.moves.mapIndexed { j, m -> if (j == i - r.poses.size) RigMove(n, m.fps, m.frames) else m }))
                    }
                    else -> saveRig(if (isPose) r.with(poses = r.poses.filterIndexed { j, _ -> j != i }) else r.with(moves = r.moves.filterIndexed { j, _ -> j != i - r.poses.size }))
                }
            }.showBarless()
        }.setNegativeButton("Close", null).showBarless()
    }

    // ---------------------------------------------------------------- standard poses and moves, with sliders
    private val remembered = HashMap<String, FloatArray>()

    private fun library() {
        val r = rig ?: run { a.toastIt("Make or pick a rig first"); return }
        val body = Body(r)
        val all = RigMoves.forRig(body)
        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(MainActivity.BG) }
        val pv = Preview().also { it.rig = r; it.turn = preview.turn; it.tilt = preview.tilt; it.dragTurns = true }
        var tab = 0
        var chosen: Template? = null
        val values = HashMap<String, Values>()
        fun valuesOf(t: Template) = values.getOrPut(t.id) { Values(t, remembered[t.id]?.takeIf { it.size == t.params.size }?.copyOf() ?: FloatArray(t.params.size) { t.params[it].def }) }
        val about = label("").apply { textSize = 12f }
        val sliders = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val names = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun refresh() {
            val t = chosen ?: return
            val v = valuesOf(t); remembered[t.id] = v.a.copyOf()
            val fr = RigMoves.frames(r, body, v, 24f)
            if (t.move) { pv.frames = fr; pv.fps = 24f; pv.t0 = System.nanoTime(); pv.still = null } else { pv.frames = null; pv.still = fr[0] }
            pv.invalidate()
        }
        fun choose(t: Template) {
            chosen = t
            about.text = t.about + if (t.params.any { it.key == "travel" }) " (Where: moving forwards walks it across the picture when used; here it stays in view.)" else ""
            sliders.removeAllViews()
            val v = valuesOf(t)
            for ((i, p) in t.params.withIndex()) {
                val cap = label("${p.label}: ${p.text(v.a[i])}").apply { textSize = 12f; setPadding(dpi(6f), dpi(6f), dpi(6f), 0) }
                sliders.addView(cap)
                val choices = p.choices
                if (choices != null) {
                    val rw = row()
                    val btns = ArrayList<TextView>()
                    choices.forEachIndexed { k, ch ->
                        btns += button(ch, if (v.a[i].roundToInt() == k) MainActivity.GOLD else MainActivity.PANEL) {
                            v.a[i] = k.toFloat(); cap.text = "${p.label}: ${p.text(v.a[i])}"
                            btns.forEachIndexed { q, b -> b.background = GradientDrawable().apply { cornerRadius = dp(8f); setColor(if (q == k) MainActivity.GOLD else MainActivity.PANEL) }; b.setTextColor(if (q == k) MainActivity.INK else 0xFFFFFFFF.toInt()) }
                            refresh()
                        }.also { rw.put(it) }
                    }
                    sliders.addView(HorizontalScrollView(a).apply { addView(rw) })
                } else {
                    sliders.addView(SeekBar(a).apply {
                        max = 1000; progress = (((v.a[i] - p.min) / (p.max - p.min)) * 1000).roundToInt()
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(s: SeekBar?, pr: Int, u: Boolean) {
                                if (!u) return
                                v.a[i] = p.min + (p.max - p.min) * pr / 1000f; cap.text = "${p.label}: ${p.text(v.a[i])}"
                                // a still pose follows the finger; a move is worked out again when the finger lifts
                                if (!t.move) refresh()
                            }
                            override fun onStartTrackingTouch(s: SeekBar?) {}
                            override fun onStopTrackingTouch(s: SeekBar?) { refresh() }
                        })
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(40f)))
                }
            }
            for (k in 0 until names.childCount) (names.getChildAt(k) as? TextView)?.let { b -> val on = b.tag == t.id
                b.background = GradientDrawable().apply { cornerRadius = dp(8f); setColor(if (on) MainActivity.GOLD else MainActivity.PANEL) }; b.setTextColor(if (on) MainActivity.INK else 0xFFFFFFFF.toInt()) }
            refresh()
        }
        val tabs = row()
        val tabBtns = ArrayList<TextView>()
        fun fill() {
            names.removeAllViews()
            val list = all.filter { it.move == (tab == 1) }
            for (t in list) names.addView(button(t.name, MainActivity.PANEL) { choose(t) }.apply { tag = t.id; gravity = Gravity.START or Gravity.CENTER_VERTICAL },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dpi(4f) })
            tabBtns.forEachIndexed { k, b -> b.background = GradientDrawable().apply { cornerRadius = dp(8f); setColor(if (k == tab) MainActivity.GOLD else MainActivity.PANEL) }; b.setTextColor(if (k == tab) MainActivity.INK else 0xFFFFFFFF.toInt()) }
            list.firstOrNull()?.let { choose(it) }
        }
        tabs.put(button("◀ CLOSE", MainActivity.GREY) { dlg.dismiss() })
        listOf("POSES", "MOVES").forEachIndexed { k, n -> tabBtns += button(n, MainActivity.PANEL) { tab = k; fill() }.also { tabs.put(it) } }
        root.addView(HorizontalScrollView(a).apply { addView(tabs) })
        val mid = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        mid.addView(ScrollView(a).apply { addView(names); setPadding(dpi(4f), 0, dpi(4f), 0) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.36f))
        val right = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        right.addView(pv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.1f))
        right.addView(about)
        right.addView(ScrollView(a).apply { addView(sliders) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        mid.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.64f))
        root.addView(mid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val keys = row()
        keys.put(button("SHOW ON THE RIG", MainActivity.BLUE) {
            val t = chosen ?: return@button
            val fr = RigMoves.frames(r, body, valuesOf(t), 24f)
            if (t.move) play(RigMove(t.name, 24f, fr)) else { still(); preview.still = fr[0]; preview.invalidate() }
            dlg.dismiss()
        })
        keys.put(button("KEEP WITH THE RIG", MainActivity.PURPLE) {
            val t = chosen ?: return@button
            askName("Keep with ${r.name} as…", t.name) { n ->
                val cur = rig ?: return@askName
                val v = valuesOf(t)
                saveRig(if (t.move) cur.with(moves = cur.moves.filter { it.name != n } + RigMoves.move(cur, body, v, n, 24f))
                        else cur.with(poses = cur.poses.filter { it.name != n } + NamedPose(n, RigMoves.pose(cur, body, v, 0f)))) {
                    a.toastIt("Kept \"$n\" with ${cur.name}: SEND TO POCKET takes it along")
                }
            }
        })
        root.addView(HorizontalScrollView(a).apply { addView(keys) })
        dlg.setContentView(root)
        dlg.setOnDismissListener { pv.stopped = true }
        app.foxbox.rig.ui.Bars.show(dlg)
        fill()
    }

    // ---------------------------------------------------------------- the preview
    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private inner class Preview : View(a) {
        var rig: Rig? = null
        var turn = 0f; set(v) { field = v; invalidate() }
        var tilt = 0f; set(v) { field = v; invalidate() }
        /** The pose shown when no move plays (joints and hips; null: at rest). */
        var still: Pose? = null
        /** A move playing: one pose per frame at `fps`. */
        var frames: List<Pose>? = null
        var fps = 24f
        var t0 = System.nanoTime()
        /** Joints shown, and dragged to pose it. */
        var posing = false
        /** Dragging sideways turns it round (the poses & moves screen). */
        var dragTurns = false
        /** The joint whose sliders show (the bone starting at it), −1 none. */
        var picked = -1
        var stopped = false
        private val bp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val mp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val ink = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = PorterDuffColorFilter(0xFF1A1420.toInt(), PorterDuff.Mode.SRC_IN) }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val mtx = Matrix()
        private var buf: Bitmap? = null

        /** The pose as drawn now: standing in the middle, turned and tilted, with the still pose or the move's frame. */
        private fun posed(r: Rig): Pose {
            val pose = RigSolver.standing(r, width / 2f, height * 0.92f, height * 0.8f)
            pose.turn = turn; pose.tilt = tilt
            val f = frames
            if (f != null && f.isNotEmpty()) {
                val k = (((System.nanoTime() - t0) / 1e9 * fps).toInt()) % f.size
                pose.setJoints(f[k])
                // stays in view: a move that walks forwards walks on the spot here
                pose.lift = V3(0f, f[k].lift.y, 0f)
            } else still?.let { pose.setJoints(it) }
            if (zoom != 1f || panX != 0f || panY != 0f) {
                val cx = width / 2f; val cy = height / 2f
                pose.size *= zoom; pose.x = cx + (pose.x - cx) * zoom + panX; pose.y = cy + (pose.y - cy) * zoom + panY
            }
            return pose
        }

        // two fingers: pinch to zoom, drag to pan
        var zoom = 1f; private var panX = 0f; private var panY = 0f
        fun resetView() { zoom = 1f; panX = 0f; panY = 0f; invalidate() }
        private var pinching = false; private var lastSpan = 0f; private var lastFx = 0f; private var lastFy = 0f
        private fun pinch(e: MotionEvent): Boolean {
            if (e.pointerCount < 2 && !pinching) return false
            fun span() = kotlin.math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
            when (e.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN -> if (!pinching) { pinching = true; dragBone = -1; dragging = true; lastSpan = span(); lastFx = (e.getX(0) + e.getX(1)) / 2; lastFy = (e.getY(0) + e.getY(1)) / 2 }
                MotionEvent.ACTION_MOVE -> if (pinching && e.pointerCount >= 2) {
                    val sp = span(); val fx = (e.getX(0) + e.getX(1)) / 2; val fy = (e.getY(0) + e.getY(1)) / 2
                    val nz = (zoom * (if (lastSpan > 10f) sp / lastSpan else 1f)).coerceIn(0.4f, 12f)
                    val cx = width / 2f; val cy = height / 2f
                    panX = fx - cx - (lastFx - cx - panX) * nz / zoom; panY = fy - cy - (lastFy - cy - panY) * nz / zoom
                    zoom = nz; lastSpan = sp; lastFx = fx; lastFy = fy; invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { pinching = false; dragging = false; invalidate() }
            }
            return true
        }

        /** The pose shown (joints only), to keep. */
        fun shownPose(): Pose? { val r = rig ?: return null; val p = Pose(r.bones.size); still?.let { p.setJoints(it) } ?: return null; return p }

        override fun onDraw(c: Canvas) {
            c.drawColor(0xFF2A2633.toInt())
            val r = rig ?: return
            if (width <= 0 || height <= 0) return
            val pose = posed(r)
            if (frames != null && !stopped) postInvalidateOnAnimation()
            // the rig, then an outline round all of it
            val b = buf?.takeIf { it.width == width && it.height == height } ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { buf?.recycle(); buf = it }
            b.eraseColor(0)
            val bc = Canvas(b)
            val mesh = r.mesh
            val sv = RigSolver.solve(r, pose)
            r.model?.let { model ->
                // the 3D model itself, drawn live (quickly while it moves, smoothly when it's still)
                if (px3d.size != width * height) px3d = IntArray(width * height) else java.util.Arrays.fill(px3d, 0)
                val decals = r.face?.let { f -> faceDraw.decals(f, restFace.state(f, 0)) } ?: emptyList()
                val (m3, p3) = if (heldProps.isEmpty()) model to pics3d
                    else (heldModel?.takeIf { it.first === model }?.second ?: app.foxbox.rig.model.Grasp.withProps(r, model, pics3d, heldProps).also { heldModel = model to it })
                render3d.draw(r, m3, p3, pose, px3d, width, height, if (frames != null || dragBone >= 0 || dragging) 1 else 2, decals)
                b.setPixels(px3d, 0, width, 0, 0, width, height)
            }
            for (d in RigSolver.layout(sv)) {
                val img = bitmaps[d.img.file] ?: continue
                val pts = d.pts; val mi = d.img.mesh
                if (pts != null && mi != null && mesh != null) {
                    // over its skin, so it bends at the joints
                    val st = app.foxbox.rig.RigMesh.STRIDE
                    val tex = FloatArray(mi[1] * 2) { k -> mesh.v[(mi[0] + k / 2) * st + k % 2] }
                    val idx = ShortArray(mi[3]) { mesh.idx[mi[2] + it] }
                    mp.shader = android.graphics.BitmapShader(img, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
                    bc.drawVertices(Canvas.VertexMode.TRIANGLES, pts.size, pts, 0, tex, 0, null, 0, idx, 0, idx.size, mp)
                } else {
                    mtx.setValues(floatArrayOf(d.m[0], d.m[1], d.m[2], d.m[3], d.m[4], d.m[5], 0f, 0f, 1f))
                    bc.drawBitmap(img, mtx, bp)
                }
            }
            val o = dp(2.5f)
            for (k in 0 until 12) { val an = k * Math.PI / 6; c.drawBitmap(b, (cos(an) * o).toFloat(), (sin(an) * o).toFloat(), ink) }
            c.drawBitmap(b, 0f, 0f, null)
            if (posing) {
                // the bones, and a dot on every joint (ends of hands, feet and head in red: drag them to reach)
                dot.strokeWidth = dp(2f); dot.color = 0xAA6CC8F0.toInt()
                for (i in r.bones.indices) { val h = sv.head(i); val t = sv.tail(i); c.drawLine(h[0], h[1], t[0], t[1], dot) }
                for (i in r.bones.indices) {
                    val h = sv.head(i)
                    dot.color = if (i == picked || i == dragBone && !dragEnd) MainActivity.GOLD else 0xFF6CC8F0.toInt(); c.drawCircle(h[0], h[1], dp(if (i == picked) 8f else 6f), dot)
                    if (r.children(i).isEmpty()) { val t = sv.tail(i); dot.color = if (i == dragBone && dragEnd) MainActivity.GOLD else 0xFFE05050.toInt(); c.drawCircle(t[0], t[1], dp(6f), dot) }
                }
            }
        }

        private var dragBone = -1; private var dragEnd = false; private var lastX = 0f
        private var dragging = false
        private var px3d = IntArray(0)
        private val restFace = app.foxbox.rig.face.FaceTrack()
        private val render3d = app.foxbox.rig.model.Render3D()
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val r = rig ?: return false
            if (e.actionMasked == MotionEvent.ACTION_DOWN) parent?.requestDisallowInterceptTouchEvent(true)
            if (pinch(e)) return true
            if (!posing) {
                if (!dragTurns) return true   // (kept, so a second finger can pinch)
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { lastX = e.x; dragging = true; parent?.requestDisallowInterceptTouchEvent(true) }
                    MotionEvent.ACTION_MOVE -> { turn += (e.x - lastX) / width * 360f; lastX = e.x }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { dragging = false; invalidate() }
                }
                return true
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val hit = RigSolver.hit(RigSolver.solve(r, posed(r)), e.x, e.y, dp(28f))
                    dragBone = hit?.first ?: -1; dragEnd = hit?.second ?: false
                    // the joint touched shows its sliders (an end: its bone's joint)
                    picked = dragBone; showJoint()
                    // a joint swings the bone that leads to it; the root's joint does nothing
                    if (dragBone >= 0 && !dragEnd) dragBone = r.bones[dragBone].parent.let { if (it < 0) -1 else dragBone }
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> if (dragBone >= 0) {
                    val p = posed(r)
                    if (dragEnd) RigSolver.reach(r, p, dragBone, e.x, e.y, 2) else RigSolver.aim(r, p, r.bones[dragBone].parent, e.x, e.y)
                    still = Pose(r.bones.size).also { it.setJoints(p) }
                    showJoint(); invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { dragBone = -1; invalidate() }
            }
            return true
        }
    }

    // ---------------------------------------------------------------- small widgets
    private fun row() = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dpi(4f), dpi(3f), dpi(4f), dpi(3f)) }
    private fun LinearLayout.put(v: View) = addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dpi(5f) })
    private fun label(s: String) = TextView(a).apply { text = s; setTextColor(0xFFB8B8C4.toInt()); textSize = 13f; typeface = Typeface.MONOSPACE; setPadding(dpi(6f), dpi(8f), dpi(6f), dpi(8f)) }
    private fun button(s: String, col: Int, click: () -> Unit) = TextView(a).apply {
        text = s; textSize = 13f; setTextColor(if (col == MainActivity.GOLD) MainActivity.INK else 0xFFFFFFFF.toInt()); typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        gravity = Gravity.CENTER; background = GradientDrawable().apply { cornerRadius = dp(8f); setColor(col) }; setPadding(dpi(12f), dpi(9f), dpi(12f), dpi(9f))
        setOnClickListener { click() }
    }
    private fun slider(name: String, max: Int, start: Int, on: (Float) -> Unit) = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dpi(8f), 0, dpi(8f), 0)
        addView(label(name), LinearLayout.LayoutParams(dpi(64f), ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(SeekBar(a).apply { this.max = max; progress = start; setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { on(p.toFloat()) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        }) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
}
