package app.fiveiy.builder

import android.annotation.SuppressLint
import android.app.AlertDialog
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
import android.view.View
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
import app.foxbox.rig.Pose
import app.foxbox.rig.Rig
import app.foxbox.rig.RigSolver
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream
import kotlin.math.cos
import kotlin.math.sin

/**
 * 3D → 2D rigs. Pick a rigged 3D model (.glb or .gltf, from Blender, Mixamo, Sketchfab…);
 * the Builder draws every body part from every angle and saves a 2D rig (.5rig) in the
 * world folder's rigs/ folder. Look at it turned and tilted, play the moves it came with,
 * and send it to 5IY Pocket to animate.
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
        val r2 = row()
        moveBtn = button("▶ MOVE", MainActivity.BLUE) { nextMove() }
        r2.put(moveBtn)
        r2.put(button("■ STILL", MainActivity.GREY) { preview.move = -1; moveBtn.text = "▶ MOVE" })
        root.addView(r2)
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
                    release(); rig = rg; rigFile = name; bitmaps.putAll(bm)
                    preview.rig = rg; preview.move = -1; moveBtn.text = "▶ MOVE"
                    info.text = "${rg.name}: ${rg.bones.size} bones · ${rg.views.size} angles · ${"%.2f".format(rg.height)} m tall · ${rg.style}" +
                        (if (rg.moves.isNotEmpty()) " · moves: " + rg.moves.joinToString { it.name } else "") + (if (rg.credit.isNotBlank()) "\n${rg.credit}" else "")
                    preview.invalidate(); refreshList()
                }.onFailure { a.toastIt("Couldn't open $name: ${it.message}") }
            }
        }
    }

    private fun load(zip: ByteArray): Pair<Rig, Map<String, Bitmap>> {
        var json: String? = null; val bm = HashMap<String, Bitmap>(); var mesh: ByteArray? = null
        ZipInputStream(zip.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val b = z.readBytes()
                when {
                    e.name == "rig.json" -> json = String(b)
                    e.name == "mesh.bin" -> mesh = b
                    e.name.endsWith(".png") && e.name.startsWith("parts/") -> BitmapFactory.decodeByteArray(b, 0, b.size)?.let { bm[e.name] = it }
                }
            }
        }
        val rig = Rig.fromJson(org.json.JSONObject(json ?: error("not a rig")))
        mesh?.let { rig.mesh = app.foxbox.rig.RigMesh.from(it) }
        return rig to bm
    }

    private fun release() { bitmaps.values.forEach { it.recycle() }; bitmaps.clear(); rig = null; preview.rig = null }

    // ---------------------------------------------------------------- making one from a 3D model
    private fun chooseModel() {
        io.execute {
            val models = runCatching { ws.dir("models")?.let { d -> ws.list(d).filter { it.name.endsWith(".glb", true) || it.name.endsWith(".gltf", true) } } }.getOrNull() ?: emptyList()
            main.post {
                val items = models.map { it.name } + "Pick a file on the phone…" + "The wooden mannequin (comes with the Builder)"
                AlertDialog.Builder(a).setTitle("Which 3D model? (rigged, glTF 2.0)").setItems(items.toTypedArray()) { _, i ->
                    if (i == models.size + 1) options("Mannequin.glb", app.foxbox.rig.make.Mannequin.glb()) { null }
                    else if (i < models.size) {
                        val e = models[i]
                        io.execute {
                            val bytes = runCatching { ws.read(e.id, 300L shl 20) }.getOrNull()
                            val dirId = ws.dir("models")
                            main.post { if (bytes == null) a.toastIt("Couldn't read ${e.name}") else options(e.name, bytes) { n -> dirId?.let { d -> ws.list(d).firstOrNull { it.name.equals(n.substringAfterLast('/'), true) }?.let { ws.read(it.id, 300L shl 20) } } } }
                        }
                    } else a.pickModel()
                }.show()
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
        val g = runCatching { Gltf.read(bytes, sibling) }.getOrElse { a.toastIt("Not a model I can read: ${it.message}"); return }
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(20f), dpi(8f), dpi(20f), 0) }
        fun cap(s: String) = TextView(a).apply { text = s; textSize = 13f; setPadding(0, dpi(10f), 0, dpi(2f)) }
        val name = EditText(a).apply { setText(fileName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _-]"), "_")); inputType = InputType.TYPE_CLASS_TEXT }
        box.addView(cap("Name")); box.addView(name)
        fun radios(title: String, opts: List<String>, sel: Int): RadioGroup {
            box.addView(cap(title))
            return RadioGroup(a).apply { orientation = RadioGroup.VERTICAL; opts.forEachIndexed { i, s -> addView(RadioButton(a).apply { text = s; id = 1000 + i; isChecked = i == sel }) } }.also { box.addView(it) }
        }
        val look = radios("Look", listOf("Cel-shaded (bands of shade, like the game's art)", "Smooth shading", "Pixel art (blocky, few colours)"), 0)
        val angles = radios("Angles", listOf("8 turns × 3 tilts (quick, light)", "16 turns × 3 tilts (smoother turning)", "8 turns × 5 tilts (more up and down)"), 0)
        val detail = radios("Detail (how many pixels tall)", listOf("Small: 256 px", "Normal: 512 px", "Large: 1024 px (for 4K)"), 1)
        box.addView(cap("Real height in metres (empty = work it out)"))
        val height = EditText(a).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; hint = "e.g. 1.75" }
        box.addView(height)
        val moves = CheckBox(a).apply { text = "Bring in the model's moves (${g.anims.size}: ${g.anims.take(4).joinToString { it.name }}${if (g.anims.size > 4) "…" else ""})"; isChecked = g.anims.isNotEmpty(); isEnabled = g.anims.isNotEmpty() }
        box.addView(moves)
        AlertDialog.Builder(a).setTitle("Make a 2D rig").setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Make it") { _, _ ->
                val o = RigMaker.Options(
                    name = name.text.toString().trim().ifEmpty { "Rig" },
                    style = listOf("cel", "smooth", "pixel")[look.checkedRadioButtonId - 1000],
                    turns = if (angles.checkedRadioButtonId == 1001) 16 else 8,
                    tilts = if (angles.checkedRadioButtonId == 1002) floatArrayOf(-50f, -25f, 0f, 25f, 50f) else floatArrayOf(-30f, 0f, 30f),
                    heightPx = listOf(256, 512, 1024)[detail.checkedRadioButtonId - 1000],
                    moves = moves.isChecked,
                    realHeight = height.text.toString().toFloatOrNull() ?: 0f,
                )
                make(g, o)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun make(g: Gltf, o: RigMaker.Options) {
        val msg = TextView(a).apply { setPadding(dpi(24f), dpi(18f), dpi(24f), dpi(18f)); textSize = 15f; text = "Starting…" }
        val dlg = AlertDialog.Builder(a).setTitle("Making ${o.name}").setView(msg).setCancelable(false).show()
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
                    AlertDialog.Builder(a).setTitle("Made rigs/$file").setMessage(notes.joinToString("\n\n") + "\n\nTurn and tilt it below, play its moves, then SEND TO POCKET to animate it.").setPositiveButton("OK", null).show()
                    rigFile = file; open(file)
                }.onFailure { AlertDialog.Builder(a).setTitle("Couldn't make the rig").setMessage(it.message ?: it.toString()).setPositiveButton("OK", null).show() }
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
        }.setNegativeButton("Cancel", null).show()
    }

    private fun help() {
        AlertDialog.Builder(a).setTitle("3D models → 2D rigs").setMessage(
            "• Put rigged 3D models in your world folder's models/ folder (.glb is best; a .gltf works with its .bin and pictures beside it), or pick one anywhere on the phone (a .glb).\n" +
            "• Rigged means it has a skeleton (bones) and skin weights: models from Mixamo, Blender, Sketchfab and most 3D tools are. Export as glTF 2.0 Binary (.glb), without Draco compression.\n" +
            "• The Builder keeps the bones that matter (fingers ride with the hand), draws every body part from every angle in the look you pick, and brings in the model's own moves (walk, run…).\n" +
            "• It saves a .5rig in rigs/. In 5IY Pocket, bring it into a drawing and pose it: drag joints, turn and tilt the whole figure, resize, key poses on frames and Pocket fills in the in-betweens.\n" +
            "• Only use models you have the right to use. Many free models need you to credit their maker: the rig keeps the credit the model carries.")
            .setPositiveButton("OK", null).show()
    }

    private fun nextMove() {
        val r = rig ?: return
        if (r.moves.isEmpty()) { a.toastIt("This rig has no moves of its own"); return }
        preview.move = (preview.move + 1) % r.moves.size
        moveBtn.text = "▶ " + r.moves[preview.move].name.uppercase().take(14)
        preview.t0 = System.nanoTime(); preview.invalidate()
    }

    // ---------------------------------------------------------------- the preview
    @SuppressLint("ViewConstructor")
    private inner class Preview : View(a) {
        var rig: Rig? = null
        var turn = 0f; set(v) { field = v; invalidate() }
        var tilt = 0f; set(v) { field = v; invalidate() }
        var move = -1
        var t0 = System.nanoTime()
        private val bp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val mp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val ink = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = PorterDuffColorFilter(0xFF1A1420.toInt(), PorterDuff.Mode.SRC_IN) }
        private val mtx = Matrix()
        private var buf: Bitmap? = null

        override fun onDraw(c: Canvas) {
            c.drawColor(0xFF2A2633.toInt())
            val r = rig ?: return
            val pose = RigSolver.standing(r, width / 2f, height * 0.92f, height * 0.8f)
            pose.turn = turn; pose.tilt = tilt
            if (move >= 0) r.moves.getOrNull(move)?.let { mv ->
                val f = (((System.nanoTime() - t0) / 1e9 * mv.fps).toInt()) % mv.frames.size
                pose.setJoints(mv.frames[f]); postInvalidateOnAnimation()
            }
            // the rig, then an outline round all of it
            val b = buf?.takeIf { it.width == width && it.height == height } ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { buf?.recycle(); buf = it }
            b.eraseColor(0)
            val bc = Canvas(b)
            val mesh = r.mesh
            for (d in RigSolver.layout(RigSolver.solve(r, pose))) {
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
