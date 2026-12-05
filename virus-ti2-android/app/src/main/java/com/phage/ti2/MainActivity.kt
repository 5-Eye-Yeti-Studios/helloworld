package com.phage.ti2

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity(), Engine.StatusListener, Engine.PatchListener, RailView.Host {
    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var patchName: TextView
    private lateinit var learnBtn: Button
    private lateinit var learnBar: TextView
    private val navButtons = ArrayList<Button>()
    private var screen = 1
    private var editor: EditorScreen? = null
    private var perform: PerformScreen? = null
    private var presets: PresetsScreen? = null
    private var setup: SetupScreen? = null
    private var drum: DrumScreen? = null
    private var clipsScreen: ClipScreen? = null
    private lateinit var rail: RailView
    private var full: XyFullscreen? = null
    private val navColors get() = intArrayOf(Ui.CYAN, Ui.MAGENTA, Ui.LIME, Ui.ORANGE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.init(this)
        Xy.init()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG

        root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        root.addView(Profiles.background(this), FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val outer = Ui.row(this, Gravity.TOP)
        rail = RailView(this, this)
        outer.addView(rail, Ui.lp(Ui.dpi(this, 66f), Ui.MATCH))
        val main = Ui.col(this)
        outer.addView(main, Ui.lp(0, Ui.MATCH, 1f))
        main.addView(topBar(), Ui.lp(Ui.MATCH, Ui.dpi(this, 52f)))
        learnBar = Ui.text(this, "", 12f, Ui.BG, true).apply {
            gravity = Gravity.CENTER; setBackgroundColor(Ui.YELLOW); visibility = View.GONE
            setPadding(0, Ui.dpi(context, 4f), 0, Ui.dpi(context, 4f))
        }
        main.addView(learnBar, Ui.lp(Ui.MATCH, Ui.WRAP))
        content = FrameLayout(this)
        main.addView(content, Ui.lp(Ui.MATCH, 0, 1f))
        root.addView(outer, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        val overlay = DragOverlay(this)
        root.addView(overlay, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        DragManager.overlay = overlay

        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (full == null) {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        show(getPreferences(MODE_PRIVATE).getInt("screen", 1))
        Engine.addStatusListener(this)
        Engine.addPatchListener(this)
        if (Engine.audio.enabled && Engine.audio.hasPermission()) Engine.audio.start()
        if (!Profiles.chosen(this)) root.post { pickProfile(first = true) }
    }

    /** Ask which synth is connected (first run, or tapping the title). */
    fun pickProfile(first: Boolean = false) {
        val items = Profiles.all.map { (if (it === Profiles.current && !first) "● " else "") + it.name + if (it.maker.isNotEmpty()) "  ·  ${it.maker}" else "" }
        Ui.pick(this, if (first) "Which synth are you playing?" else "Hardware profile", items) { i ->
            val p = Profiles.all[i]
            if (first) Profiles.select(this, Profiles.current) // remember the choice even if it is the current one
            switchProfile(p)
        }
    }

    /** Change hardware: the engine swaps its sheet, then every screen is rebuilt in the new colours. */
    fun switchProfile(p: Profile) {
        Rack.add(p)
        if (p === Profiles.current) { if (!Profiles.chosen(this)) Profiles.select(this, p); return }
        if (screen == 4) getPreferences(MODE_PRIVATE).edit().putInt("screen", 1).apply()
        Engine.switchProfile(p)
        recreate()
    }

    // ---- the instrument rail ----
    override fun onPickInstrument(p: Profile) {
        if (p === Profiles.current) { if (screen == 4 || screen == 3) show(1); return }
        switchProfile(p)
    }

    override fun onAddInstrument() {
        val list = Rack.addable()
        if (list.isEmpty()) return
        Ui.pick(this, "Add an instrument", list.map { it.name + if (it.maker.isNotEmpty()) "  ·  ${it.maker}" else "" }) { i -> switchProfile(list[i]) }
    }

    override fun onRemoveInstrument(p: Profile) {
        if (Rack.profiles().size <= 1) { Ui.toast(this, "Keep at least one instrument"); return }
        Ui.confirm(this, "Take ${p.name} off the rail? Its clips and sounds are kept for when you add it again.") {
            val front = p === Profiles.current
            Rack.remove(p)
            if (front) switchProfile(Rack.profiles().first())
        }
    }

    override fun onClips() = show(4)
    override fun clipsShown() = screen == 4

    override fun onResume() { super.onResume(); immersive(true) }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive(true)
    }

    override fun onPause() {
        Notes.allOff()
        Engine.saveLast()
        Xy.save()
        super.onPause()
    }

    override fun onDestroy() {
        Engine.removeStatusListener(this)
        Engine.removePatchListener(this)
        DragManager.overlay = null
        super.onDestroy()
    }

    private fun topBar(): View {
        val bar = Ui.row(this)
        bar.background = HudBarDrawable(resources.displayMetrics.density)
        val m = Ui.dpi(this, 4f)
        bar.setPadding(m, 0, m, 0)
        val logo = PhageIcon(this)
        bar.addView(logo, Ui.lp(Ui.dpi(this, 40f), Ui.dpi(this, 46f)))
        val titleCol = Ui.col(this)
        titleCol.addView(Ui.text(this, Profiles.current.title, 10f, Ui.MAGENTA, true).apply {
            setOnClickListener { pickProfile() }
        })
        patchName = Ui.text(this, "", 16f, Ui.TEXT, true).apply {
            setOnClickListener {
                Ui.askText(context, "Sound name (10 characters)", Engine.patch.name, 10) { n ->
                    if (n.isNotBlank()) { Engine.patch.name = n; Xy.rename(n); Engine.sendPatch(); onStatus() }
                }
            }
        }
        titleCol.addView(patchName)
        bar.addView(titleCol, Ui.lp(Ui.dpi(this, 120f), Ui.WRAP).apply { setMargins(m, 0, m, 0) })

        val nav = Ui.row(this)
        nav.addView(TransportBar(this), Ui.lp(Ui.WRAP, Ui.dpi(this, 40f)).apply { setMargins(0, 0, m * 2, 0) })
        for ((i, n) in listOf("EDIT", "PLAY", "SOUNDS", "SETUP").withIndex()) {
            val b = Ui.button(this, n, navColors[i]) { show(i) }
            navButtons.add(b)
            nav.addView(b, Ui.lp(Ui.WRAP, Ui.dpi(this, 36f)).apply { setMargins(m / 2, 0, m / 2, 0) })
        }
        learnBtn = Ui.button(this, "LEARN", Ui.YELLOW) { Engine.learnMode = !Engine.learnMode; Engine.learnMessage = "" }
        nav.addView(learnBtn, Ui.lp(Ui.WRAP, Ui.dpi(this, 36f)).apply { setMargins(m * 2, 0, m / 2, 0) })
        if (Profiles.current.virus) nav.addView(Ui.button(this, "⇩ Get", Ui.CYAN) { Engine.requestPatch() }, Ui.lp(Ui.WRAP, Ui.dpi(this, 36f)).apply { setMargins(m / 2, 0, m / 2, 0) })
        nav.addView(Ui.button(this, "⇧ Send", Ui.CYAN) { Engine.sendPatch(); Ui.toast(this, "Sound sent to the ${Profiles.current.name}") }, Ui.lp(Ui.WRAP, Ui.dpi(this, 36f)).apply { setMargins(m / 2, 0, m / 2, 0) })
        nav.addView(StatusLights(this), Ui.lp(Ui.WRAP, Ui.dpi(this, 40f)).apply { setMargins(m, 0, 0, 0) })
        bar.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(nav) }, Ui.lp(0, Ui.WRAP, 1f))
        return bar
    }

    fun show(i: Int) {
        screen = i
        getPreferences(MODE_PRIVATE).edit().putInt("screen", i).apply()
        for ((k, b) in navButtons.withIndex()) Ui.style(b, navColors[k], k == i)
        val v: View = when (i) {
            0 -> editor ?: EditorScreen(this).also { editor = it }
            1 -> if (Profiles.current.isDrum) drum ?: DrumScreen(this, this).also { drum = it }
                 else perform ?: PerformScreen(this, this).also { perform = it }
            2 -> presets ?: PresetsScreen(this, this).also { presets = it }
            4 -> clipsScreen ?: ClipScreen(this).also { clipsScreen = it }
            else -> setup ?: SetupScreen(this, this).also { setup = it }
        }
        content.removeAllViews()
        content.addView(v, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        if (::rail.isInitialized) rail.invalidate()
        onStatus()
    }

    override fun onStatus() {
        patchName.text = Engine.patch.name.ifBlank { "(no name)" }
        Ui.style(learnBtn, Ui.YELLOW, Engine.learnMode)
        learnBar.visibility = if (Engine.learnMode) View.VISIBLE else View.GONE
        learnBar.text = "MIDI LEARN · " + Engine.learnMessage.ifEmpty { "tap a knob, then move a knob on your controller (or the other way round) · press LEARN to finish" }
    }

    override fun onPatchLoaded() { onStatus() }

    // ---- full-screen XY ----
    fun showFullscreenXy(on: Boolean) {
        if (on && full == null) {
            val f = XyFullscreen(this, this)
            full = f
            XyPadView.fullscreenOpen = true
            root.addView(f, root.childCount - 1, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH)) // under the drag overlay
            root.setPadding(0, 0, 0, 0)
            immersive(true)
        } else if (!on) {
            full?.let { root.removeView(it) }
            full = null
            XyPadView.fullscreenOpen = false
            immersive(true)
            root.requestApplyInsets()
        }
    }

    /** The whole app runs full screen: swipe from an edge to bring Android's bars back for a moment. */
    private fun immersive(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            val c = window.insetsController ?: return
            if (on) {
                c.hide(WindowInsets.Type.systemBars())
                c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else c.show(WindowInsets.Type.systemBars())
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (on)
                (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY) else 0
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (full != null) { showFullscreenXy(false); return }
        if (Engine.learnMode) { Engine.learnMode = false; return }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    // ---- files ----
    private var openCb: ((Uri) -> Unit)? = null
    private var createCb: ((Uri) -> Unit)? = null

    fun openDocument(cb: (Uri) -> Unit) {
        openCb = cb
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true) }
        @Suppress("DEPRECATION")
        startActivityForResult(i, REQ_OPEN)
    }

    fun createDocument(name: String, cb: (Uri) -> Unit) {
        createCb = cb
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"; putExtra(Intent.EXTRA_TITLE, name) }
        @Suppress("DEPRECATION")
        startActivityForResult(i, REQ_CREATE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            REQ_OPEN -> {
                val clip = data.clipData
                if (clip != null) for (k in 0 until clip.itemCount) openCb?.invoke(clip.getItemAt(k).uri)
                else data.data?.let { openCb?.invoke(it) }
            }
            REQ_CREATE -> data.data?.let { createCb?.invoke(it) }
        }
    }

    // ---- permissions ----
    fun requestAudioPermission() { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO) }

    private fun btPerms(): Array<String> = if (Build.VERSION.SDK_INT >= 31)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasBluetoothPermission() = btPerms().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    fun requestBluetoothPermission() { requestPermissions(btPerms(), REQ_BT) }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AUDIO && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            Engine.audio.enabled = true
            setup?.refresh()
        }
        if (requestCode == REQ_BT && grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            Engine.midi.reconnectRemembered()
            setup?.let { if (it.isAttachedToWindow) it.scanBluetooth() }
        }
    }

    companion object {
        const val REQ_OPEN = 11
        const val REQ_CREATE = 12
        const val REQ_AUDIO = 13
        const val REQ_BT = 14
    }

    @Suppress("unused")
    private fun unused(l: LinearLayout) = l
}
