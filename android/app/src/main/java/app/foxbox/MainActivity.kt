package app.foxbox

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.EditText
import android.widget.Toast
import app.foxbox.audio.Audio
import app.foxbox.audio.AudioPrefs
import app.foxbox.audio.AudioTest
import app.foxbox.audio.DeviceAudio
import app.foxbox.audio.SR
import app.foxbox.audio.XyState
import app.foxbox.blocks.Blocks
import app.foxbox.data.AudioFiles
import app.foxbox.data.AudioIn
import app.foxbox.data.CrashLog
import app.foxbox.data.Presets
import app.foxbox.data.Project
import app.foxbox.data.ProjectStore
import app.foxbox.data.Store
import app.foxbox.engines.SampleEngine
import app.foxbox.fx.Flower
import app.foxbox.midi.MidiInput
import app.foxbox.midi.MidiMap
import app.foxbox.seq.Clip
import app.foxbox.seq.Ticks
import app.foxbox.ui.Host
import app.foxbox.ui.ProjectScreen
import app.foxbox.ui.Px
import app.foxbox.ui.StudioScreen
import app.foxbox.ui.ClibbinsScreen
import app.foxbox.ui.SnesDialog
import app.foxbox.ui.Snes

/** One activity, three screens: projects → studio ⇄ Clibbins. */
class MainActivity : Activity(), Host, app.foxbox.radio.RadioHost, app.foxbox.ui.FireHost, app.foxbox.ui.TutorialDialog.Stage {
    private lateinit var midi: MidiInput
    private var screen = 0 // 0 projects, 1 studio, 2 Clibbins, 3 the Arrangement view
    private var fireScreen: app.foxbox.ui.FireEscapeScreen? = null
    private var studio: StudioScreen? = null
    private var pickFor: String? = null
    private var mic: AudioFiles.Mic? = null
    private var micFor: String? = null
    private val main = Handler(Looper.getMainLooper())
    override fun micTarget() = Studio.samplerTarget ?: if (mic != null) micFor else null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // phones with a camera hole keep the app clear of it in landscape: that strip shows the window
        // background, so make it black (it blends into the bezel) rather than the splash cream
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        CrashLog.install(this)
        // Crashed last time? Open a plain screen first, with nothing else started (no audio, MIDI or
        // billing), so the report can always be sent, even if the crash happens again at start-up.
        // (`--es fakecrash 1`, beta check only: pretend there was a crash, to see this screen)
        if (intent?.getStringExtra("fakecrash") != null) CrashLog.fake()
        if (savedInstanceState == null && intent?.getStringExtra("screen") == null && CrashLog.pending() != null) { safeStart(); return }
        startApp()
    }

    /** True once the app proper has started (false while the after-a-crash screen is up). */
    private var started = false

    private fun startApp() {
        started = true
        DeviceAudio.configure(this) // before anything creates the engines
        Px.init(this)
        app.foxbox.kit.AudioBoost.init(this)
        ProjectStore.init(this)
        app.foxbox.data.Entitlements.init(this)
        app.foxbox.data.Library.init(this)
        // every save offers its name (and folder) first; a background save waits for the answer
        app.foxbox.data.Library.prompt = { title, folder, suggested, alt ->
            app.foxbox.data.Library.onMain<Pair<app.foxbox.data.Library.Folder, String>?> { reply -> app.foxbox.ui.SaveAs.show(this, title, folder, suggested, alt) { reply(it) } }
        }
        Presets.init(this)
        app.foxbox.data.AmpLibrary.init(this)
        app.foxbox.data.WavetableStore.init(this)
        app.foxbox.data.HollowsSounds.init(this)
        app.foxbox.data.WraithPresets.init(this)
        Noodler.init(this)
        Noodler.onChange = { noodleKey?.invalidate() }
        Noodler.onCaptured = { clip, msg -> noodlerCaught(clip, msg) }
        applyMetronomePrefs()
        app.foxbox.data.Banks.init(this)
        Store.init(this)
        MidiMap.init(this)
        Studio.init(this)
        app.foxbox.notes.Notes.init(this)
        app.foxbox.pocket.art.RigLibrary.init(filesDir)
        app.foxbox.pocket.art.PropLibrary.init(filesDir)
        app.foxbox.radio.Radio.init(this)
        app.foxbox.kit.Export.init(this)
        app.foxbox.kit.Export.handler = { kind, name, mime, bytes -> ProjectStore.export(null, kind, name, mime, bytes) }
        app.foxbox.kit.Export.wasCancelled = { app.foxbox.data.Library.cancelled }
        app.foxbox.kit.Export.whereFor = { kind -> app.foxbox.data.Library.where(when (kind) {
            "Notebooks" -> app.foxbox.data.Library.Folder.NOTES; "Radio" -> app.foxbox.data.Library.Folder.SAMPLES_USER
            else -> app.foxbox.data.Library.Folder.DRAWINGS }) }
        Studio.saveSample = { id, d, n -> saveSample(id, d, n) }
        app.foxbox.data.Library.notify = { Studio.message(it) }
        Studio.askDeleteSaved = { what, yes -> ask("Delete the saved copy too?", "$what was also saved to your 5iY folder. Delete that file as well?", "Keep it" to null, "Delete it" to yes) }
        app.foxbox.jam.Jam.init(this)
        Studio.onMessage = { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() }
        Studio.needMic = { then -> withMic(then) }
        Studio.needFull = { why -> app.foxbox.ui.UpgradeDialog.show(this, why) }
        midi = MidiInput(this, Studio)
        // (guarded: whatever MIDI devices the phone lists, they can't stop the app from opening)
        runCatching { midi.start() }
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { goBack() }
        }
        showProjects()
        if (!openForCheck()) offerCrashReport()
    }

    /** The after-a-crash screen: plain views only, so it can't trip over whatever crashed. */
    private fun safeStart() {
        val d = resources.displayMetrics.density
        val col = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER
            setBackgroundColor(0xFF12261B.toInt()); setPadding((32 * d).toInt(), (24 * d).toInt(), (32 * d).toInt(), (24 * d).toInt())
        }
        fun text(t: String, size: Float, color: Int) = android.widget.TextView(this).apply {
            text = t; textSize = size; setTextColor(color); gravity = android.view.Gravity.CENTER; setPadding(0, 0, 0, (14 * d).toInt())
        }
        fun button(t: String, go: () -> Unit) = android.widget.Button(this).apply {
            text = t; isAllCaps = false; setOnClickListener { go() }
            layoutParams = android.widget.LinearLayout.LayoutParams((280 * d).toInt(), android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (8 * d).toInt() }
        }
        col.addView(text("Leshy Groove Studio closed unexpectedly", 22f, 0xFFFFD666.toInt()))
        col.addView(text("Sorry about that! Please send the crash report: it shows exactly what went wrong so it can be fixed. " +
            "You'll see the email before it's sent.", 16f, 0xFFF3EFE3.toInt()))
        col.addView(button("Send crash report") { reportProblem() })
        col.addView(button("Start the app") { CrashLog.clear(); startApp(); Audio.start(); immersive(); app.foxbox.kit.AudioBoost.sustained(this, true); app.foxbox.data.Entitlements.refresh() })
        setContentView(android.widget.ScrollView(this).apply { isFillViewport = true; addView(col) })
    }

    /**
     * For automated screenshot runs (the beta check in CI): `am start ... --es screen studio|clibbins|notebook
     * [--es page gusts|minds|...]` opens that screen on a project called "Beta check". Nothing else uses it.
     */
    /** Screenshot runs only: a finger down (and left there) on chord [d] of the visible page. */
    private fun holdChord(v: android.view.View, d: Int): Boolean {
        if (v is app.foxbox.ui.ChordButtons && v.isShown) {
            val t = android.os.SystemClock.uptimeMillis()
            val e = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, v.width * 0.6f, v.height * (d + 0.5f) / 7f, 0)
            v.dispatchTouchEvent(e); e.recycle(); return true
        }
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) if (holdChord(v.getChildAt(i), d)) return true
        return false
    }

    /** Screenshot runs only: give the check project a few clips and one daisy chain. */
    private fun seedClips() {
        val p = Studio.project
        p.clips.clear(); p.chains.clear(); p.queued.clear()
        for (id in listOf("gusts", "minds")) if (id !in p.blocks && Studio.canAddBlock) Studio.addBlock(id)
        val bar = app.foxbox.seq.Ticks.BAR; val q = bar / 4
        val gusts = Studio.engine("gusts"); val minds = Studio.engine("minds")
        val a = Studio.addNoodleClip(gusts, (0 until 4).map { app.foxbox.seq.Clip.Note(it * q, q, 60 + it * 3, 0.8f) }, bar)
        Studio.addNoodleClip(gusts, (0 until 4).map { app.foxbox.seq.Clip.Note(it * q, q, 67 - it * 2, 0.8f) }, bar)
        Studio.addNoodleClip(minds, (0 until 4).map { app.foxbox.seq.Clip.Note(it * q, q / 2, 36, 0.9f) }, bar)
        val f = p.flowers.first()
        if (a != null) Studio.makeChain(f.id, listOf(a.id), emptyList())
    }

    /** Screenshot runs only: clips, two flowers, the scene twice in the Arranger, buses and automation. */
    private fun seedSong() {
        seedClips()
        val p = Studio.project
        if (p.flowers.size < 2) Studio.newFlower()
        p.arrangement.load(null)
        val ids = Studio.clibbinsClips.map { it.id }
        FireEscape.addScene(ids); FireEscape.addScene(ids)
        val fs = Studio.clibbinsFlowers
        p.blocks.forEachIndexed { i, b -> p.arrangement.flowerBus[b] = fs[i % fs.size].id }
        val bar = app.foxbox.seq.Ticks.BAR
        p.arrangement.auto["${fs[0].id}/bloom"] = mutableListOf(app.foxbox.seq.AutoPoint(0, 0.2f), app.foxbox.seq.AutoPoint(bar, 0.9f))
        p.arrangement.auto["${fs.last().id}/mute"] = mutableListOf(app.foxbox.seq.AutoPoint(0, 0f), app.foxbox.seq.AutoPoint(bar, 1f))
        Studio.save()
    }

    private fun openForCheck(): Boolean {
        val target = intent?.getStringExtra("screen") ?: return false
        // `--es project Forest_Groove`: the store-listing screenshots use a song name rather than "Beta check"
        // (underscores for spaces: adb's shell would split the name)
        val pname = intent.getStringExtra("project")?.replace('_', ' ') ?: "Beta check"
        val p = ProjectStore.list().firstOrNull { it.name == pname } ?: ProjectStore.create(pname)
        when (target) {
            "studio", "clibbins", "fireescape" -> {
                Studio.open(p)
                intent.getStringExtra("page")?.let { pg ->
                    // a block page the check project doesn't have yet: add it (making room if the session is full)
                    if (Blocks.get(pg) != null && pg !in Studio.project.blocks) {
                        if (!Studio.canAddBlock) Studio.project.blocks.lastOrNull { it != "gusts" }?.let { Studio.removeBlock(it) }
                        runCatching { Studio.addBlock(pg) }
                    }
                    runCatching { Studio.select(pg) }
                }
                // `--es demo clips` (screenshot runs): two clips on Gusts and one on Minds, the first Gusts
                // clip daisy-chained to the first flower, so the launcher and the chain can be checked
                if (intent.getStringExtra("demo") == "clips") runCatching { seedClips() }
                // `--es demo song`: those clips, a second flower, and the scene laid twice in the Arranger, each
                // block lane on a flower bus, with a little flower automation (for the mixer's screenshots)
                if (intent.getStringExtra("demo") == "song") runCatching { seedSong() }
                studio = StudioScreen(this, this); showStudio()
                if (target == "clibbins") showClibbins()
                if (target == "fireescape") showFireEscape()
                // `--es mix 1`: the Arrangement view's mixer; `--es selftest 1`: drive its newer features and log the results
                if (target == "fireescape" && intent.getStringExtra("mix") != null) fireScreen?.openMixer()
                // `--es perform 1`: a block's play surface over the alley
                if (target == "fireescape" && intent.getStringExtra("perform") != null) fireScreen?.performForCheck()
                if (target == "fireescape" && intent.getStringExtra("selftest") != null) main.postDelayed({ SelfTest.arranger() }, 1500)
                // `--es select flower`: the first flower picked in the Clip Launcher (its grow and bloom faders show)
                if (target == "clibbins" && intent.getStringExtra("select") == "flower") clibbinsView?.selectForCheck(Studio.clibbinsFlowers.first().id)
                // `--es hold 2` (screenshot runs): hold that chord down so the strum pad shows its strings
                intent.getStringExtra("hold")?.toIntOrNull()?.let { d -> main.postDelayed({ holdChord(window.decorView, d) }, 1500) }
                // `--es tutorial 3` (screenshot runs): that page of the tour
                intent.getStringExtra("tutorial")?.toIntOrNull()?.let { k -> main.postDelayed({ app.foxbox.ui.TutorialDialog.show(this, k.coerceIn(0, app.foxbox.session.Tutorial.count() - 1)) }, 1500) }
                intent.getStringExtra("manual")?.toIntOrNull()?.let { k -> main.postDelayed({ if (k < 0) app.foxbox.ui.ManualDialog.show(this) else app.foxbox.ui.ManualDialog.chapter(this, k.coerceIn(0, app.foxbox.session.Manual.count() - 1)) }, 1500) }
                // `--es menu 1` (screenshot runs): the ☰ menu
                if (intent.getStringExtra("menu") != null) main.postDelayed({ mainMenu() }, 1500)
                // `--es sound 1` (screenshot runs): the sound design drawer, with its root note key
                if (intent.getStringExtra("sound") != null) main.postDelayed({ studio?.openSoundForCheck(if (intent.getStringExtra("sound") == "2") 150 else 0) }, 1500)
            }
            "notebook" -> openNotebook()
            // Noodle Forge and the Noodler's settings, for checking their text fits
            "forge", "noodler" -> {
                Studio.open(p)
                studio = StudioScreen(this, this); showStudio()
                val step = intent.getStringExtra("forge") ?: ""
                main.postDelayed({
                    if (target == "noodler") noodlerSettings()
                    else {
                        getSharedPreferences("noodler", MODE_PRIVATE).edit().putBoolean("forge_intro", step != "intro").apply()
                        app.foxbox.ui.NoodleForge(this).apply { show(); if (step.isNotEmpty() && step != "intro") demo(step) }
                    }
                }, 1500)
            }
        }
        return true
    }

    /**
     * If the app crashed last time, offer to email the details to support in one tap (nothing is sent automatically).
     * "Later" keeps the report: ☰ › Report a problem… sends it whenever the person likes.
     */
    private fun offerCrashReport() {
        CrashLog.pending() ?: return
        SnesDialog.ask(this, "Leshy Groove Studio closed unexpectedly", "Sorry about that! Tap Send report to email the crash details to us " +
            "(you'll see the email before it goes, and can add what you were doing). It really helps us fix it.\n\nNot now? It's kept: ☰ Menu › Report a problem… sends it later.",
            "Later" to null,
            "Send report" to { reportProblem() })
    }

    /** ☰ › Report a problem…: an email to support with the last crash (if any) and the phone's details, ready to send. */
    private fun reportProblem() {
        val crash = CrashLog.pending()
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"
        val body = "What were you doing when it happened? (optional)\n\n\n" +
            "----- details for the developer -----\n" +
            (crash ?: "Leshy Groove Studio $version on ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})\nNo crash saved.")
        val subject = "Leshy Groove Studio " + (if (crash != null) "crash report" else "problem report") + " ($version)"
        val mail = Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:")).apply {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL)); putExtra(Intent.EXTRA_SUBJECT, subject); putExtra(Intent.EXTRA_TEXT, body)
        }
        val sent = runCatching { startActivity(mail) }.isSuccess || runCatching {
            // no email app: any app that can share text (the address is in the text, to copy)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, subject); putExtra(Intent.EXTRA_TEXT, "To: $SUPPORT_EMAIL\n\n$body")
            }, "Send the report"))
        }.isSuccess
        if (sent) { if (started) CrashLog.clear() } else Toast.makeText(this, "No app here can send email. Write to $SUPPORT_EMAIL", Toast.LENGTH_LONG).show()
    }

    private fun goBack() {
        if (closeNotebook()) return
        if (screen == 3 && fireScreen?.back() == true) return
        when (screen) { 3 -> leaveFireEscape(); 2 -> showStudio(); 1 -> showProjects(); else -> finish() }
    }

    // a steady processor while the app is in front (where the phone supports it), so the audio never glitches as it throttles
    override fun onResume() { super.onResume(); if (!started) return; app.foxbox.kit.AudioBoost.sustained(this, true); app.foxbox.data.Entitlements.refresh() }
    override fun onPause() { if (started) app.foxbox.kit.AudioBoost.sustained(this, false); super.onPause() }

    override fun onStart() { super.onStart(); if (!started) return; Audio.start(); immersive() }
    override fun onStop() {
        if (!started) { super.onStop(); return }
        if (projectOpen) Studio.save(true)
        // keep the drawing safe if the app is put away mid-drawing
        sketchView?.let { v -> boardSketch?.let { savePicture(v, it) } }
        if (!Studio.taping && !Studio.audioRecording) Audio.stop()
        super.onStop()
    }
    override fun onDestroy() { if (started) midi.stop(); super.onDestroy() }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus && started) immersive() }

    private fun immersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    // ------------------------------------------------------------------ navigation

    override fun showProjects() {
        if (projectOpen) { Studio.save(true); Audio.post { Audio.transport.stop() } }
        screen = 0; studio = null
        setContentView(ProjectScreen(this, ::openProject, ::newProject, ::manageProject))
        addTopKeys()
    }

    private fun openProject(p: Project) {
        Studio.open(p)
        studio = StudioScreen(this, this)
        showStudio()
        main.postDelayed({ if (screen == 1) app.foxbox.ui.TutorialDialog.firstTime(this) }, 600)
    }

    private fun showStudio() {
        screen = 1
        setContentView(studio ?: StudioScreen(this, this).also { studio = it })
        addTopKeys()
    }

    private var clibbinsView: ClibbinsScreen? = null
    override fun showClibbins() {
        Studio.enterClibbins()
        screen = 2
        (studio?.parent as? android.view.ViewGroup)?.removeView(studio)
        setContentView(ClibbinsScreen(this, this).apply { backToStudio = { showStudio() }; toArranger = { showFireEscape() } }.also { clibbinsView = it })
        addTopKeys()
    }

    /** A project is open everywhere but the title screen. */
    private val projectOpen get() = screen != 0

    // ------------------------------------------------------------------ the notebook (every screen but the game)

    private var notebook: app.foxbox.notes.NotebookView? = null
    private var hiddenViews: List<View> = emptyList()
    private var restorePending = false
    private fun restoreViews() {
        if (!restorePending) return
        restorePending = false
        hiddenViews.forEach { it.visibility = View.VISIBLE }
        hiddenViews = emptyList()
    }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!started) return
        if (restorePending && newConfig.orientation != android.content.res.Configuration.ORIENTATION_PORTRAIT) restoreViews()
    }
    private var orientationBefore = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var sketchView: app.foxbox.pocket.art.ArtBoard? = null
    private var boardSketch: app.foxbox.notes.Notes.Sketch? = null
    private val content get() = findViewById<android.widget.FrameLayout>(android.R.id.content)

    /** The radio and notebook keys, in the top right corner of the screen just shown (setContentView took the last ones away). */
    private var topKeys: app.foxbox.ui.TopKeys? = null
    private fun addTopKeys() {
        notebook = null; sketchView = null; boardSketch = null; hiddenViews = emptyList(); restorePending = false
        val k = app.foxbox.ui.TopKeys(this, { app.foxbox.radio.RadioPanel.show(this, this) }) { if (notebook != null) closeNotebook() else openNotebook() }
        k.radioOn = app.foxbox.radio.Radio.playing; k.radioRec = app.foxbox.radio.Radio.recording
        app.foxbox.radio.Radio.onChange = { runOnUiThread { topKeys?.radioOn = app.foxbox.radio.Radio.playing; topKeys?.radioRec = app.foxbox.radio.Radio.recording } }
        topKeys = k
        addContentView(k, android.widget.FrameLayout.LayoutParams(app.foxbox.ui.TopKeys.WIDTH.toInt(), app.foxbox.ui.TopKeys.HEIGHT.toInt(), android.view.Gravity.TOP or android.view.Gravity.END).apply { topMargin = Px.dp(4); rightMargin = Px.dp(4) })
        // the Noodler key, just left of them, on the studio, Clibbins and the Arrangement view
        noodleKey = null
        if (screen in 1..3) {
            val nk = app.foxbox.ui.NoodlerKey(this, { noodlerPressed() }) { noodlerSettings() }
            noodleKey = nk
            addContentView(nk, android.widget.FrameLayout.LayoutParams(app.foxbox.ui.NoodlerKey.WIDTH.toInt(), app.foxbox.ui.TopKeys.HEIGHT.toInt(), android.view.Gravity.TOP or android.view.Gravity.END).apply {
                topMargin = Px.dp(4); rightMargin = (Px.dp(6f) + app.foxbox.ui.TopKeys.WIDTH).toInt()
            })
        } else if (Noodler.active) Noodler.stop()
    }

    private fun openNotebook() {
        if (notebook != null) return
        val nb = app.foxbox.notes.NotebookView(this, { closeNotebook() }) { s -> openSketch(s) }
        notebook = nb
        // pictures and drawing boards, from the memo-book menu
        nb.extraMenu = { d ->
            d.item("Insert a picture on this page…", app.foxbox.ui.Snes.GREEN) { insertPicture() }
            d.item("New drawing board…", app.foxbox.ui.Snes.YELLOW) { newBoard() }
        }
        // the screen underneath steps aside (so it isn't laid out upright while the notebook is open)
        hiddenViews = (0 until content.childCount).map { content.getChildAt(it) }.filter { it.visibility == View.VISIBLE && it !== topKeys }
        hiddenViews.forEach { it.visibility = View.GONE }
        // held upright, like a memo pad in the hand
        orientationBefore = requestedOrientation
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        addContentView(nb, android.widget.FrameLayout.LayoutParams(-1, -1))
        topKeys?.let { it.visibility = View.VISIBLE; it.bringToFront(); it.notebookOpen = true }
    }

    // ---- the drawing board (the same 2D board as 5IY Pocket: layers, pictures, selections, frames and
    // onion skin, playback, export; rigs, 3D models, faces and voice-overs stay in Pocket)

    private fun artDir(id: String) = java.io.File(filesDir, "art/$id")

    private fun openSketch(s: app.foxbox.notes.Notes.Sketch, setup: ((app.foxbox.pocket.art.ArtDoc) -> Unit)? = null, then: ((app.foxbox.pocket.art.ArtBoard) -> Unit)? = null) {
        if (sketchView != null) return
        val doc = app.foxbox.pocket.art.ArtDoc(artDir(s.id))
        if (!doc.load()) {
            // a sketch drawn on the notebook's first drawing board comes across with its strokes
            app.foxbox.notes.Notes.sketchData(s.id)?.let { if (!it.optBoolean("art")) doc.importOldSketch(it) }
            if (doc.layers.isEmpty()) { doc.w = if (s.tall) 1500 else if (s.square) 1600 else 2000; doc.h = if (s.tall) 2000 else if (s.square) 1600 else 1500 }
            setup?.invoke(doc)
        }
        val v = app.foxbox.pocket.art.ArtBoard(this, doc, object : app.foxbox.pocket.art.ArtBoard.Host {
            override fun pickImage(then: (android.graphics.Bitmap) -> Unit) = this@MainActivity.pickImage(then)
            override fun closed() = closeBoard()
            override val rigs: Boolean get() = false
        })
        sketchView = v; boardSketch = s
        // the drawing board turns with the phone, whichever way suits the picture
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        addContentView(v, android.widget.FrameLayout.LayoutParams(-1, -1))
        topKeys?.bringToFront()
        then?.invoke(v)
    }

    private fun closeBoard() {
        val v = sketchView ?: return
        val s = boardSketch ?: return
        savePicture(v, s)
        v.release()
        content.removeView(v); sketchView = null; boardSketch = null
        // back on the page (upright again), showing what was just drawn
        if (notebook != null) requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        notebook?.refresh()
    }

    /** Saves the drawing, and the picture the page shows (fitted into the window's shape); an animation plays on the page. */
    private fun savePicture(v: app.foxbox.pocket.art.ArtBoard, s: app.foxbox.notes.Notes.Sketch) {
        val pic = runCatching { v.saveNow() }.getOrNull() ?: return
        val out = letterbox(pic, 1200, s)
        pic.recycle()
        app.foxbox.notes.Notes.saveSketch(s.id, org.json.JSONObject().put("art", true), out)
        if (v.doc.frames < 2) { app.foxbox.notes.Notes.clearAnimation(s.id); return }
        Thread {
            runCatching {
                // its own copy of the drawing (just saved), so it never shares paints with the open board
                val doc = app.foxbox.pocket.art.ArtDoc(artDir(s.id)).takeIf { it.load() } ?: return@runCatching
                val step = (doc.frames + 95) / 96
                val pw = 360
                val scale = minOf(1f, pw * 1.5f / maxOf(doc.w, doc.h))
                val frames = (0 until doc.frames step step).map { f ->
                    val b = app.foxbox.pocket.art.Exporter.frame(doc, f, scale, transparent = false)
                    letterbox(b, pw, s).also { b.recycle() }
                }
                app.foxbox.notes.Notes.saveAnimation(s.id, frames, doc.fps / step.toFloat())
                runOnUiThread { notebook?.invalidate() }
            }
        }.start()
    }

    private fun letterbox(pic: android.graphics.Bitmap, ww: Int, s: app.foxbox.notes.Notes.Sketch): android.graphics.Bitmap {
        val wh = (ww * s.ratio).toInt()
        val out = android.graphics.Bitmap.createBitmap(ww, wh, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out); c.drawColor(android.graphics.Color.WHITE)
        val k = minOf(ww / pic.width.toFloat(), wh / pic.height.toFloat())
        val dw = pic.width * k; val dh = pic.height * k
        c.drawBitmap(pic, null, android.graphics.RectF((ww - dw) / 2, (wh - dh) / 2, (ww + dw) / 2, (wh + dh) / 2), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** The window shape for a picture `w` × `h`: (square, tall). */
    private fun shapeFor(w: Int, h: Int): Pair<Boolean, Boolean> {
        val tall = h > w * 1.15f
        return Pair(!tall && w < h * 1.15f, tall)
    }

    /** A picture from the phone, onto a new window on the page, ready to size and place. */
    private fun insertPicture() = pickImage { bmp ->
        val nb = notebook ?: return@pickImage
        val (sq, tl) = shapeFor(bmp.width, bmp.height)
        val s = nb.placeWindow(square = sq, tall = tl)
        openSketch(s, setup = { doc ->
            val k = minOf(1f, 2400f / maxOf(bmp.width, bmp.height))
            doc.w = maxOf(16, (bmp.width * k).toInt()); doc.h = maxOf(16, (bmp.height * k).toInt()); doc.title = "Picture"
        }) { it.beginPlace(bmp) }
    }

    private fun newBoard() {
        val kinds = listOf("Sketch", "4K animation (3840 × 2160, frames)", "4K asset (see-through, sized for a 4K project)")
        SnesDialog.choose(this, "New drawing board", kinds) { k ->
            val presets: List<Pair<String, Pair<Int, Int>>> = when (k) {
                0 -> listOf("Landscape 4:3 (2000 × 1500)" to (2000 to 1500), "Portrait 3:4 (1500 × 2000)" to (1500 to 2000), "Square (1600 × 1600)" to (1600 to 1600),
                    "Wide 16:9 (1920 × 1080)" to (1920 to 1080), "Tall 9:16 (1080 × 1920)" to (1080 to 1920), "Photo 3:2 (2400 × 1600)" to (2400 to 1600))
                1 -> listOf("4K frame (3840 × 2160)" to (3840 to 2160))
                else -> listOf("Character, full height (1080 × 2160)" to (1080 to 2160), "Character, half height (540 × 1080)" to (540 to 1080),
                    "Prop (1024 × 1024)" to (1024 to 1024), "Wide prop (2048 × 1024)" to (2048 to 1024), "Icon or UI piece (512 × 512)" to (512 to 512),
                    "Full 4K background (3840 × 2160)" to (3840 to 2160))
            }
            fun make(i: Int) {
                val (w, h) = presets[i].second
                val nb = notebook ?: return
                val (sq, tl) = shapeFor(w, h)
                val s = nb.placeWindow(square = sq, tall = tl)
                openSketch(s, setup = { doc ->
                    doc.w = w; doc.h = h
                    doc.kind = when (k) { 0 -> app.foxbox.pocket.art.ArtDoc.KIND_SKETCH; 1 -> app.foxbox.pocket.art.ArtDoc.KIND_4K_FRAME; else -> app.foxbox.pocket.art.ArtDoc.KIND_4K_ASSET }
                    doc.bg = if (k == 2) 0 else android.graphics.Color.WHITE
                    doc.title = when (k) { 0 -> "Sketch"; 1 -> "4K animation"; else -> "4K asset" }
                })
            }
            if (presets.size == 1) make(0) else SnesDialog.choose(this, "Size", presets.map { it.first }) { make(it) }
        }
    }

    // ---- choosing a picture from the phone (decoded upright, at most 4096 px across, plain 8-bit colour)
    private var pickedImage: ((android.graphics.Bitmap) -> Unit)? = null
    private fun pickImage(then: (android.graphics.Bitmap) -> Unit) { pickedImage = then; openDocument(REQ_IMAGE, "image/*") }
    private fun imagePicked(uri: Uri) {
        val then = pickedImage ?: return
        pickedImage = null
        Thread {
            val bmp = runCatching {
                val src = android.graphics.ImageDecoder.createSource(contentResolver, uri)
                val b = android.graphics.ImageDecoder.decodeBitmap(src) { dec, info, _ ->
                    dec.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width; val h = info.size.height
                    val k = minOf(1f, 4096f / maxOf(w, h))
                    if (k < 1f) dec.setTargetSize(maxOf(1, (w * k).toInt()), maxOf(1, (h * k).toInt()))
                }
                if (b.config == android.graphics.Bitmap.Config.ARGB_8888) b else b.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            }.getOrNull()
            runOnUiThread {
                if (bmp == null) android.widget.Toast.makeText(this, "Couldn't open that picture", android.widget.Toast.LENGTH_SHORT).show() else then(bmp)
            }
        }.start()
    }

    /** Back (or Close): the sketch first, then the notebook. True if something closed. */
    private fun closeNotebook(): Boolean {
        sketchView?.let { it.back(); return true }
        val nb = notebook ?: return false
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(nb.windowToken, 0)
        content.removeView(nb)
        notebook = null
        topKeys?.notebookOpen = false
        requestedOrientation = orientationBefore
        // bring the screen back once the phone has turned back (or straight away if it won't turn)
        restorePending = true
        main.postDelayed({ restoreViews() }, 800)
        app.foxbox.notes.Notes.save()
        immersive()
        return true
    }

    @Deprecated("Back handling for Android 12 and older")
    override fun onBackPressed() { if (started) goBack() else finish() }

    override fun textDialog(title: String, initial: String, numeric: Boolean, done: (String) -> Unit) {
        SnesDialog.text(this, title, initial, numeric, done)
    }

    override fun choose(title: String, items: List<String>, checked: Int, pick: (Int) -> Unit) {
        SnesDialog.choose(this, title, items, checked, pick)
    }

    // ------------------------------------------------------------------ the Arrangement view

    override fun showFireEscape() {
        if (!projectOpen) return
        screen = 3
        (studio?.parent as? android.view.ViewGroup)?.removeView(studio)
        FireEscape.enter()
        fireScreen = app.foxbox.ui.FireEscapeScreen(this, this, this)
        setContentView(fireScreen)
        addTopKeys()
    }

    override fun arrangerToLauncher() {
        FireEscape.leave()
        fireScreen = null
        showClibbins()
    }

    // ------------------------------------------------------------------ the tour shows the screens it explains

    private var tourForge: app.foxbox.ui.NoodleForge? = null
    override fun tourScreen(which: String) {
        if (!projectOpen) return
        if (which.startsWith("forge:")) {
            val f = tourForge ?: app.foxbox.ui.NoodleForge(this, tour = true).also { tourForge = it; it.show() }
            f.demo(which.removePrefix("forge:"))
            return
        }
        tourForge?.let { it.dismiss(); tourForge = null }
        when (which) {
            "studio" -> when (screen) { 3 -> leaveFireEscape(); 2 -> showStudio() }
            "clips" -> when (screen) { 3 -> arrangerToLauncher(); 1 -> showClibbins() }
            "arrange" -> if (screen != 3) showFireEscape()
        }
    }
    override fun tourEnded() { tourScreen("studio") }

    override fun leaveFireEscape() {
        FireEscape.leave()
        fireScreen = null
        showStudio()
    }

    private var importFor = 0
    override fun importAmp(ch: Int) { importFor = ch; openDocuments(REQ_AMP, "*/*") }
    private var exportAmpName = ""
    override fun exportAmp(name: String) {
        exportAmpName = name
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"; putExtra(Intent.EXTRA_TITLE, "$name.nam") }
        @Suppress("DEPRECATION") startActivityForResult(i, REQ_AMP_SAVE)
    }
    override fun importCab(ch: Int) { importFor = ch; openDocument(REQ_CAB, "audio/*") }
    override fun showCredits(text: String) { SnesDialog(this, "Amp captures: credits & licence", wide = 0.9f).message(text.ifBlank { "No bundled captures." }).key("Done", app.foxbox.ui.Snes.GREEN, then = null).show() }

    private fun ask(title: String, msg: String, vararg keys: Pair<String, (() -> Unit)?>) = SnesDialog.ask(this, title, msg, *keys)

    /** Room for another song? (Free keeps a few; at the limit the upgrade screen says so.) */
    private fun songRoom(): Boolean {
        if (app.foxbox.data.Entitlements.full || ProjectStore.list().size < app.foxbox.data.Entitlements.FREE_SONGS) return true
        app.foxbox.ui.UpgradeDialog.show(this, "The free version keeps ${app.foxbox.data.Entitlements.FREE_SONGS} songs. Delete one, or get the full version for as many as you like.")
        return false
    }

    private fun newProject() { if (songRoom()) newProjectNamed() }
    private fun newProjectNamed() = textDialog("Name your project", "Song ${ProjectStore.list().size + 1}") { name ->
        openProject(ProjectStore.create(name))
        ask("How do you want to start?", "Noodle Forge can set up your new song from a quick idea: tap a beat, hum a tune, and it picks the tempo and scale. Or start with a blank song.",
            "Blank song" to null, "⚒ Noodle Forge" to { forgeSong() })
    }

    /** Noodle Forge: a one-time set-up for a song. A song that's already set up asks first. */
    private fun forgeSong() {
        if (!projectOpen) return
        val open = { withMic { app.foxbox.ui.NoodleForge(this).show() } }
        if (Studio.project.forged) ask("Set this song up again?", "This song was already set up with Noodle Forge. Doing it again will replace its tempo and scale (your clips stay).",
            "Cancel" to null, "Forge again" to open)
        else open()
    }

    private fun manageProject(p: Project) {
        choose(p.name, listOf("Open", "Rename", "Duplicate", "Delete")) { which ->
            when (which) {
                0 -> openProject(p)
                1 -> textDialog("Rename project", p.name) { n -> renameProject(p, n) }
                2 -> if (songRoom()) textDialog("Name the copy", p.name + " copy") { ProjectStore.duplicate(p, it); showProjects() }
                3 -> deleteProject(p)
            }
        }
    }

    /** Rename a song, and the files saved from it, so it stays clear what belongs to what. */
    private fun renameProject(p: Project, name: String) {
        val old = p.name
        if (name.isBlank() || name == old) return
        ProjectStore.rename(p, name); showProjects()
        if (app.foxbox.data.Library.forProject(p).isEmpty()) return
        Thread {
            val (done, missed) = app.foxbox.data.Library.renameProject(p, old, name)
            if (done > 0 || missed > 0) Studio.message("Renamed $done saved file" + (if (done == 1) "" else "s") + " to match" +
                if (missed > 0) " ($missed couldn't be reached: moved or deleted outside the app?)" else "")
        }.start()
    }

    /** Delete a song: its clips, takes and samples in the app, and (if wanted) the files saved from it. */
    private fun deleteProject(p: Project) {
        val saved = app.foxbox.data.Library.forProject(p)
        if (saved.isEmpty()) {
            ask("Delete ${p.name}?", "Its clips, takes and samples will be removed.", "Cancel" to null, "Delete" to { ProjectStore.delete(p); showProjects() })
            return
        }
        val n = saved.size
        ask("Delete ${p.name}?", "Its clips, takes and samples will be removed. You also saved $n file" + (if (n == 1) "" else "s") +
            " from this song to your 5iY folder. Delete " + (if (n == 1) "it" else "them") + " too?",
            "Cancel" to null,
            "Keep files" to { ProjectStore.delete(p); showProjects() },
            "Delete all" to {
                ProjectStore.delete(p); showProjects()
                Thread {
                    val (gone, missed) = app.foxbox.data.Library.delete(saved)
                    Studio.message("Deleted $gone file" + (if (gone == 1) "" else "s") + if (missed > 0) " ($missed couldn't be deleted: saved before a reinstall?)" else "")
                }.start()
            })
    }

    // ------------------------------------------------------------------ Host: basics

    override fun bpmDialog() = textDialog("Tempo (BPM)", Studio.project.bpm.toInt().toString(), numeric = true) { s ->
        s.toFloatOrNull()?.let { Studio.setBpm(it) }
    }

    override fun clipMenu(clip: Clip) {
        val playing = Studio.isPlaying(clip)
        val lengths = listOf(1, 2, 3, 4, 6, 8, 12, 16)
        fun length() = choose("Length (now ${clip.lengthTicks / Ticks.BAR} bars)", lengths.map { "$it bar" + if (it > 1) "s" else "" }) { i -> Studio.setClipBars(clip, lengths[i]) }
        val items = listOf(if (playing) "Stop" else "Play", "Clip length…", "Rename", "Save MIDI file…", "Delete")
        choose(clip.name, items) { which ->
            when (which) {
                0 -> Studio.toggleClip(clip)
                1 -> length()
                2 -> textDialog("Rename clip", clip.name) { Studio.renameClip(clip, it) }
                3 -> saveClipMidi(clip)
                4 -> Studio.deleteClip(clip)
            }
        }
    }

    override fun stripFx(ch: Int) {
        val fx = if (ch == 3) Audio.masterFx else Audio.stripFx[ch]
        val name = if (ch == 3) "Master" else Studio.CHANNEL_NAMES[ch] + " track"
        val d = app.foxbox.ui.SnesDialog(this, "$name · dynamics & effects", wide = 0.94f)
        val strip = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
        var k = 0
        fx.p.sections.forEach { (section, params) ->
            val col = app.foxbox.ui.Snes.accent(k++)
            val panel = app.foxbox.ui.Panel(this, section, accent = col)
            val flow = app.foxbox.ui.Flow(this)
            params.forEach { flow.addView(app.foxbox.ui.Knob(this, it, col)) }
            panel.addView(flow, android.widget.LinearLayout.LayoutParams(Px.dp(74) * ((params.size + 1) / 2), android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
            strip.addView(panel, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = Px.dp(6) })
        }
        // the amp: an effect a track has only once it's added
        if (ch < 3) strip.addView(app.foxbox.ui.AmpPanel(this, ch, this), 0, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = Px.dp(6) })
        d.view(android.widget.HorizontalScrollView(this).apply { addView(strip) })
        if (ch < 3) d.toggleKey("Mon", app.foxbox.ui.Snes.GREEN, { Studio.monitor[ch] }) { Studio.toggleMonitor(ch) }
        if (ch < 3) d.key("Tuner", app.foxbox.ui.Snes.YELLOW, close = false) { showTuner(AudioPrefs.planeInput(ch).coerceIn(0, 2)) }
        d.key("Reset", app.foxbox.ui.Snes.RED, close = false) { fx.reset(); Studio.save() }
        d.key("Done", app.foxbox.ui.Snes.GREEN) { Studio.save() }
        d.onDismiss { Studio.save() }
        d.show()
    }

    // Jam over the internet (app.foxbox.jam) is held back for a later free update: its menu entry is
    // removed until the relay is run by 5iY studios. Restore it here with JamPanel.show(this).
    override fun mainMenu() = choose("Menu", listOf("File…", "Songbook…", "Audio settings…", "MIDI…", "Tuner", "Tutorial", "User manual", "Credits & licences", "Privacy policy", "Terms of use", "Support",
        "Report a problem…" + (if (CrashLog.pending() != null) " (crash saved)" else ""),
        ) + (if (!app.foxbox.data.Entitlements.PAYWALL) emptyList() else listOf(if (app.foxbox.data.Entitlements.beta) "Beta: everything unlocked ✓" else if (app.foxbox.data.Entitlements.tester) "Beta tester: unlocked for life ✓" else if (app.foxbox.data.Entitlements.full) "Full version: unlocked ✓" else "Get the full version…"))) { i ->
        when (i) { 0 -> fileMenu(); 1 -> app.foxbox.ui.SongbookDialog.show(this); 2 -> audioSettings(); 3 -> midiMenu(); 4 -> showTuner(2); 5 -> app.foxbox.ui.TutorialDialog.show(this); 6 -> app.foxbox.ui.ManualDialog.show(this); 7 -> app.foxbox.ui.Licences.show(this); 8 -> openWeb(PRIVACY_URL); 9 -> openWeb(TERMS_URL); 10 -> openWeb(SUPPORT_URL); 11 -> reportProblem(); 12 -> app.foxbox.ui.UpgradeDialog.show(this) }
    }

    override fun showTuner(source: Int) = app.foxbox.ui.Tuner.show(this, source)

    // ------------------------------------------------------------------ Noodler

    private var noodleKey: app.foxbox.ui.NoodlerKey? = null
    /** The metronome warning is given once a session. */
    private var warnedMetronome = false

    private fun noodlerPressed() {
        if (Noodler.active) {
            val capture = Noodler.mode == Noodler.Mode.CAPTURE || Noodler.mode == Noodler.Mode.CHORDS
            Noodler.stop()
            if (capture) noodlerWorking()
            return
        }
        withMic { noodlerChecks() }
    }

    private fun noodlerChecks() {
        if (Audio.transport.metronome && !warnedMetronome) {
            warnedMetronome = true
            ask("Metronome is on", "If the metronome plays where the mic can hear it, its clicks can get into the notes Noodler picks up. Headphones fix that.",
                "Got it" to { noodlerMode() })
            return
        }
        noodlerMode()
    }

    private fun noodlerMode() {
        if (Noodler.mode == Noodler.Mode.CHORDS && !app.foxbox.data.Entitlements.useTry("chords"))
            return app.foxbox.ui.UpgradeDialog.show(this, "Chords from playing had ${app.foxbox.data.Entitlements.FREE_TRIES} free tries. The full version hears them as often as you like.")
        when (Noodler.mode) {
            Noodler.Mode.LIVE -> ask("Headphones needed", "Live Noodler plays ${Noodler.targetEngine().title} as you sing. Headphones (or keeping the mic well away from the instrument's sound) are needed for it to work properly, or it will hear the synth and follow itself.",
                "Cancel" to null, "Headphones on: start" to { Noodler.start() })
            else -> Noodler.start()
        }
    }

    private fun noodlerSettings() {
        val d = SnesDialog(this, "Noodler", wide = 0.8f)
        val box = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        fun rebuild() {
            box.removeAllViews()
            fun row(text: String, color: Int, then: () -> Unit) = box.addView(app.foxbox.ui.Btn(this, text, color).apply { onClick = then }, android.widget.LinearLayout.LayoutParams(-1, Px.dp(42)).apply { bottomMargin = Px.dp(4) })
            row("Mode: ${Noodler.mode.label}", app.foxbox.ui.Snes.PURPLE) {
                val modes = listOf(Noodler.Mode.CAPTURE, Noodler.Mode.CHORDS, Noodler.Mode.LIVE)
                choose("Noodler mode", modes.map { it.label }, modes.indexOf(Noodler.mode)) { i -> Noodler.mode = modes[i]; rebuild() }
            }
            row("⚒ Set up this song with Noodle Forge", app.foxbox.ui.Pal.ROSE) { d.dismiss(); forgeSong() }
            val blocks = Studio.project.blocks.filter { app.foxbox.blocks.Blocks.get(it)?.melodic == true }
            row("Block: " + (if (Noodler.block.isEmpty()) "the one in front (${Noodler.targetEngine().title})" else Audio.engine(Noodler.block).title), app.foxbox.ui.Pal.ORANGE) {
                choose("Noodle into which block?", listOf("The melodic block in front") + blocks.map { Audio.engine(it).title }) { i -> Noodler.block = if (i == 0) "" else blocks[i - 1]; rebuild() }
            }
            row("Notes: " + (if (Noodler.snap) "in the project's scale" else "every semitone") + " (Noodle Forge ignores this)", app.foxbox.ui.Pal.AQUA) { Noodler.snap = !Noodler.snap; rebuild() }
            row("Listens to: " + listOf("Input 1", "Input 2", "Inputs 1+2")[Noodler.input], app.foxbox.ui.Pal.AQUA) {
                choose("Noodler listens to", listOf("Input 1", "Input 2", "Inputs 1+2"), Noodler.input) { i -> Noodler.input = i; rebuild() }
            }
            row("Capture grid: " + listOf("off (as played)", "1/16 notes", "1/8 notes")[Noodler.quantize], app.foxbox.ui.Pal.GREEN) {
                choose("Line captured notes up to", listOf("Off (as played)", "1/16 notes", "1/8 notes"), Noodler.quantize) { i -> Noodler.quantize = i; rebuild() }
            }
            box.addView(app.foxbox.ui.Stepper(this, "Listens to sounds louder than", 200, { "${Noodler.sensitivity.toInt()} dB" }) { Noodler.sensitivity = (Noodler.sensitivity + it * 3f).coerceIn(-66f, -18f) },
                android.widget.LinearLayout.LayoutParams(-1, Px.dp(44)).apply { bottomMargin = Px.dp(4) })
            box.addView(app.foxbox.ui.Stepper(this, "Octave", 200, { (if (Noodler.octave > 0) "+" else "") + Noodler.octave }) { Noodler.octave = Noodler.octave + it },
                android.widget.LinearLayout.LayoutParams(-1, Px.dp(44)).apply { bottomMargin = Px.dp(4) })
            // what is being played: picks the detection steps below
            val ways = app.foxbox.audio.NoteSegmenter.Playing.entries
            row("Playing: ${ways[Noodler.playing].label}", app.foxbox.ui.Pal.ROSE) {
                choose("What are you playing?", listOf("Bare melody (held notes, sung lines, vibrato)", "Runs & flourishes (fast notes, ornaments, octave jumps)"), Noodler.playing) { i -> Noodler.playing = i; rebuild() }
            }
            // how eagerly it lands on notes
            fun step(label: String, value: () -> String, change: (Int) -> Unit) = box.addView(app.foxbox.ui.Stepper(this, label, 200, value, change),
                android.widget.LinearLayout.LayoutParams(-1, Px.dp(44)).apply { bottomMargin = Px.dp(4) })
            step("Pitch confidence (higher: only clear notes)", { "${Math.round(Noodler.confidence * 100)}%" }) { Noodler.confidence = Noodler.confidence + it * 0.03f }
            step("Settle time (hold before a note counts)", { "${Noodler.settleMs} ms" }) { Noodler.settleMs = Noodler.settleMs + it * 10 }
            step("Stickiness (move this far to change note)", { "${Noodler.stickCents} ct" }) { Noodler.stickCents = Noodler.stickCents + it * 5 }
            step("Shortest note kept", { "${Noodler.shortestMs} ms" }) { Noodler.shortestMs = Noodler.shortestMs + it * 10 }
            row("Reset note detection to suit ${ways[Noodler.playing].label.lowercase()}", app.foxbox.ui.Snes.YELLOW) { Noodler.resetDetection(); rebuild() }
        }
        rebuild()
        d.view(box)
        d.key("Done", app.foxbox.ui.Snes.GREEN, then = null)
        d.show()
    }

    /**
     * The song set-up wizard: Noodle Forge heard too few notes to be sure of the key,
     * so it lists the scales they fit. Tap one to try it (it plays the scale and then
     * your idea in it, and the chords and strum follow it), then keep the one you like.
     */
    private var workingDialog: SnesDialog? = null
    /** Capture's listen-back: a box that counts up, so it's clear the app is working. */
    private fun noodlerWorking() {
        val d = SnesDialog(this, "Noodler", wide = 0.6f).message("Listening back to your idea carefully… 0%").cancelable(false)
        workingDialog = d
        d.show()
        val tick = object : Runnable {
            override fun run() {
                if (workingDialog !== d) return
                d.message("Listening back to your idea carefully… ${Math.round(Noodler.workProgress * 100)}%")
                main.postDelayed(this, 150)
            }
        }
        main.postDelayed(tick, 150)
    }

    /** What Capture caught, said plainly, with a way to hear it. */
    private fun noodlerCaught(clip: app.foxbox.seq.Clip?, msg: String) {
        workingDialog?.dismiss(); workingDialog = null
        val d = SnesDialog(this, if (clip != null) "Noodler caught your idea" else "Noodler", wide = 0.7f).message(msg)
        if (clip != null && clip.notes.isNotEmpty()) d.key("▶ Play it", app.foxbox.ui.Snes.YELLOW, close = false) { playIdea(clip) }
        if (clip != null && Noodler.mode == Noodler.Mode.CHORDS && Noodler.lastChords.isNotEmpty()) d.key("To palette", app.foxbox.ui.Snes.PURPLE) { chordsToPalette() }
        d.onDismiss { stopAudition() }
        d.key("OK", app.foxbox.ui.Snes.GREEN, then = null).show()
    }

    /** The chords Noodler heard become the chord palette (the first seven different ones, in the order played). */
    private fun chordsToPalette() {
        val p = Studio.project
        val seen = LinkedHashMap<String, app.foxbox.seq.Chords.Slot>()
        var missed = 0
        for (h in Noodler.lastChords) {
            val key = "${h.root}:${h.type}"
            if (key in seen) continue
            val slot = app.foxbox.seq.Chords.slotFor(p.root, Studio.scale, h.root, app.foxbox.score.ChordNames.TYPES[h.type].iv)
            if (slot == null) { missed++; continue }
            if (seen.size < 7) seen[key] = slot else missed++
        }
        if (seen.isEmpty()) { Studio.message("Those chords don't sit on the key's degrees: change the key to suit them, then try again"); return }
        val pal = p.palette.copy("Heard chords")
        seen.values.forEachIndexed { i, sl -> pal.slots[i] = sl }
        p.palette = pal
        Studio.respell(); Studio.save(); Studio.changed()
        Studio.message("The chord palette now has the ${seen.size} chords you played" + (if (missed > 0) " ($missed more didn't fit)" else "") + ". Save it in the palette editor to keep it.")
    }

    private val auditionHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private fun stopAudition() {
        auditionHandler.removeCallbacksAndMessages(null)
        val e = Noodler.targetEngine()
        Audio.post { for (k in 0 until 64) e.noteOff(0x7D000000 + k) }
    }

    /** Play the idea as it was sung, on the Noodler's block. */
    private fun playIdea(c: app.foxbox.seq.Clip) {
        stopAudition()
        val e = Noodler.targetEngine()
        val msPerTick = 60000.0 / Studio.project.bpm / app.foxbox.seq.Ticks.PPQ
        c.notes.take(48).forEachIndexed { k, n ->
            val on = (n.tick * msPerTick).toLong(); val off = on + (n.dur * msPerTick).toLong().coerceAtLeast(80)
            auditionHandler.postDelayed({ Audio.post { e.noteOn(0x7D000010 + k, n.note, n.vel) } }, on)
            auditionHandler.postDelayed({ Audio.post { e.noteOff(0x7D000010 + k) } }, off)
        }
    }

    // ------------------------------------------------------------------ tempo tools (hold the tempo)

    private val metPrefs get() = getSharedPreferences("metronome", MODE_PRIVATE)
    private fun applyMetronomePrefs() {
        val t = Audio.transport; val p = metPrefs
        t.clickVolume = p.getFloat("vol", 1f); t.clickSound = p.getInt("sound", 0); t.clickAccent = p.getBoolean("accent", true); t.clickAlways = p.getBoolean("always", false)
    }
    private fun saveMetronomePrefs() {
        val t = Audio.transport
        metPrefs.edit().putFloat("vol", t.clickVolume).putInt("sound", t.clickSound).putBoolean("accent", t.clickAccent).putBoolean("always", t.clickAlways).apply()
    }

    private val taps = ArrayList<Long>()

    override fun tempoTools() {
        val t = Audio.transport
        val d = SnesDialog(this, "Tempo & metronome", wide = 0.84f)
        val box = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        fun lpw(h: Int) = android.widget.LinearLayout.LayoutParams(-1, Px.dp(h)).apply { bottomMargin = Px.dp(4) }
        val bpmBox = app.foxbox.ui.Stepper(this, "Tempo", 200, { "${Studio.project.bpm.toInt()} BPM" }) { Studio.setBpm(Studio.project.bpm + it) }
        box.addView(bpmBox, lpw(46))
        taps.clear()
        box.addView(app.foxbox.ui.Btn(this, "TAP TEMPO", app.foxbox.ui.Pal.ORANGE).apply {
            onDown = {
                val now = System.nanoTime()
                if (taps.isNotEmpty() && now - taps.last() > 2_000_000_000L) taps.clear()
                taps += now; while (taps.size > 6) taps.removeAt(0)
                if (taps.size >= 3) {
                    val gaps = (1 until taps.size).map { (taps[it] - taps[it - 1]) / 1e9 }
                    Studio.setBpm(Math.round(60.0 / gaps.average()).toFloat()); bpmBox.invalidate()
                }
            }
        }, lpw(58))
        fun toggle(text: String, on: Boolean, then: () -> Unit) = app.foxbox.ui.Btn(this, text, app.foxbox.ui.Pal.AQUA).apply { this.on = on; onClick = { then(); this.on = !this.on; invalidate(); saveMetronomePrefs() } }
        box.addView(toggle("Metronome", t.metronome) { Studio.setMetronome(!t.metronome) }, lpw(42))
        box.addView(toggle("Click whenever playing (not just recording)", t.clickAlways) { t.clickAlways = !t.clickAlways }, lpw(42))
        box.addView(toggle("Accent the first beat", t.clickAccent) { t.clickAccent = !t.clickAccent }, lpw(42))
        val sounds = listOf("Beep", "Wood", "Tick")
        box.addView(app.foxbox.ui.Stepper(this, "Click sound", 200, { sounds[t.clickSound] }) { t.clickSound = Math.floorMod(t.clickSound + it, 3); saveMetronomePrefs() }, lpw(44))
        box.addView(app.foxbox.ui.Stepper(this, "Click volume", 200, { "${(t.clickVolume * 100).toInt()}%" }) { t.clickVolume = (t.clickVolume + it * 0.1f).coerceIn(0.1f, 1.5f); saveMetronomePrefs() }, lpw(44))
        box.addView(app.foxbox.ui.Btn(this, "Find the BPM and scale of an audio file…", app.foxbox.ui.Snes.PURPLE).apply { onClick = { d.dismiss(); openDocument(REQ_ANALYZE, "audio/*") } }, lpw(44))
        d.view(box)
        d.key("Done", app.foxbox.ui.Snes.GREEN, then = null)
        d.show()
    }

    private fun showAnalysis(name: String, r: app.foxbox.audio.Analysis.Result) {
        val bpm = Math.round(r.bpm)
        val scale = app.foxbox.seq.Theory.SCALES.indexOfFirst { it.name == if (r.minor) "Minor" else "Major" }.coerceAtLeast(0)
        val keyName = app.foxbox.seq.Theory.noteName(r.root) + " " + app.foxbox.seq.Theory.SCALES[scale].name
        ask(name, "Tempo: about $bpm BPM\nScale: $keyName" + (if (r.confidence < 0.25f) " (not certain: it could be its relative major / minor)" else ""),
            "Close" to null,
            "Use the tempo" to { Studio.setBpm(bpm.toFloat()) },
            "Use both" to { Studio.setBpm(bpm.toFloat()); Studio.setKey(root = r.root, scale = scale) })
    }

    override fun chooseXyTarget(xy: XyState, isX: Boolean) {
        val choice = if (isX) xy.xTarget else xy.yTarget
        val amt = if (isX) xy.amtX else xy.amtY
        // how much the axis moves its setting, then what it controls
        val d = SnesDialog(this, if (isX) "X axis controls…" else "Y axis controls…")
        d.message("Amount: how far the pad moves the setting. All the way sweeps its whole range; less moves it that much either side of where its knob is set now. The pad works the same either way: in Stay mode the dot stays where you leave it.")
        d.view(android.widget.LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            // the amount in the setting's own units: what the pad sweeps, e.g. "200–3.1k Hz"
            addView(app.foxbox.ui.Knob(this@MainActivity, amt, Snes.YELLOW).apply {
                wide = true
                valueText = { xy.span(isX) }
                title = { val p = if (isX) xy.xParam else xy.yParam; "Amount · " + p.name + (if (p.unit.isEmpty()) "" else " (${p.unit})") }
            })
        })
        val amt0 = amt.value
        xy.targets.forEachIndexed { i, p -> if (xy.offers(p) || i == choice.index) d.item(p.name, Snes.accent(i), checked = i == choice.index) { choice.set(i.toFloat()); xy.recentre(); Studio.save(); Studio.changed() } }
        d.key("Presets…", Snes.PURPLE) { if (amt.value != amt0) xy.recentre(); xyPresets(xy) }
        d.key("Done", Snes.GREEN) { if (amt.value != amt0) xy.recentre(); Studio.save(); Studio.changed() }
        d.show()
    }

    /** Ready-made pads: both axes, their amounts and spring-back in one go. Only the ones this instrument can play. */
    private fun xyPresets(xy: XyState) {
        val list = app.foxbox.audio.XyPreset.ALL.filter { xy.canUse(it) }
        choose("XY pad presets", list.map { "${it.name}  (${xy.targets[xy.find(it.x)].name} / ${xy.targets[xy.find(it.y)].name})" }) { i ->
            list.getOrNull(i)?.let { xy.apply(it); Studio.save(); Studio.changed(); Studio.message("XY pad: ${it.name}") }
        }
    }

    override fun flowerMenu(f: Flower) {
        choose(f.name, listOf("Rename", "Duplicate", "Delete")) { which ->
            when (which) {
                0 -> textDialog("Rename flower", f.name) { Studio.renameFlower(f, it) }
                1 -> Studio.duplicateFlower(f)
                2 -> Studio.deleteFlower(f)
            }
        }
    }

    override fun renameItem(id: String) {
        val rename = { textDialog("Rename", Studio.nameOf(id)) { Studio.renameItem(id, it) } }
        val take = Studio.project.audioClips.firstOrNull { it.id == id }
        val clip = Studio.project.clips.firstOrNull { it.id == id }
        when {
            take != null -> choose(take.name, listOf("Rename", "Save take to files…")) { if (it == 0) rename() else saveTake(take) }
            clip != null && clip.notes.isNotEmpty() -> choose(clip.name, listOf("Rename", "Save MIDI file…")) { if (it == 0) rename() else saveClipMidi(clip) }
            else -> rename()
        }
    }

    /** Save a clip as a MIDI file into 5iY/MIDI files (the name box first). */
    private fun saveClipMidi(clip: Clip) {
        val p = Studio.project
        val inst = Blocks.type(clip.engine)?.title ?: clip.engine
        Thread {
            val uri = app.foxbox.data.Library.save("Save MIDI file", app.foxbox.data.Library.Folder.MIDI,
                app.foxbox.data.Library.name("MIDI", p.name, "${clip.name} ($inst)"), "mid", "audio/midi", p) { ProjectStore.clipMidi(p, clip) }
            if (uri != null) Studio.message("Saved to " + app.foxbox.data.Library.where(app.foxbox.data.Library.Folder.MIDI))
            else if (!app.foxbox.data.Library.cancelled) Studio.message("Couldn't save the MIDI file")
        }.start()
    }

    /** Save an audio take as a WAV into 5iY/Audio/Audio takes (the name box first); deleting the take can take it too. */
    private fun saveTake(take: app.foxbox.seq.AudioClip) {
        val p = Studio.project
        Thread {
            val uri = app.foxbox.data.Library.save("Save audio take", app.foxbox.data.Library.Folder.TAKES,
                app.foxbox.data.Library.name("Audio take", p.name, take.name), "wav", "audio/wav", p, take = take.id) {
                val f = java.io.File(cacheDir, "take.wav")
                take.dataR?.let { r -> AudioFiles.writeWavStereo(f, take.data, r) } ?: AudioFiles.writeWav(f, take.data)
                f.readBytes().also { f.delete() }
            }
            if (uri != null) Studio.message("Saved to " + app.foxbox.data.Library.where(app.foxbox.data.Library.Folder.TAKES))
            else if (!app.foxbox.data.Library.cancelled) Studio.message("Couldn't save the take")
        }.start()
    }

    /** Save a sampler's sound (Reflections, Leaves or a Pickup pad) into its Samples folder, or User. */
    fun saveSample(engineId: String, data: FloatArray, soundName: String) {
        if (data.size < 64) return Studio.message("There's no sound to save yet")
        val p = Studio.project
        val inst = Blocks.type(engineId)?.title ?: "Sample"
        val folder = app.foxbox.data.Library.Folder.samplesFor(engineId)
        Thread {
            val uri = app.foxbox.data.Library.save("Save sample", folder, app.foxbox.data.Library.name(inst, p.name, soundName), "wav", "audio/wav", p,
                alt = app.foxbox.data.Library.Folder.SAMPLES_USER) {
                val f = java.io.File(cacheDir, "sample.wav"); AudioFiles.writeWav(f, data); f.readBytes().also { f.delete() }
            }
            if (uri != null) Studio.message("Saved to " + app.foxbox.data.Library.where(app.foxbox.data.Library.lastFolder ?: folder))
            else if (!app.foxbox.data.Library.cancelled) Studio.message("Couldn't save the sample")
        }.start()
    }

    override fun channelInput(ch: Int) {
        val opts = listOf("Input 1 (left)", "Input 2 (right)", "Inputs 1+2 mixed")
        choose("${Studio.CHANNEL_NAMES[ch]} track records…", opts, AudioPrefs.planeInput(ch)) { k -> AudioPrefs.setPlaneInput(ch, k); Studio.refreshLive(); Studio.changed() }
    }

    /** Opens a web page (the privacy policy, terms of use or support page) in the person's browser. */
    private fun openWeb(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
            .onFailure { Studio.message("No browser found. Visit $url") }
    }

    override fun addBlockMenu() {
        if (!app.foxbox.data.Entitlements.full && Studio.project.blocks.size >= app.foxbox.data.Entitlements.FREE_BLOCKS)
            return app.foxbox.ui.UpgradeDialog.show(this, "The free version plays ${app.foxbox.data.Entitlements.FREE_BLOCKS} instruments in a song: remove one to swap in another, or get the full version for up to ${app.foxbox.blocks.Blocks.MAX}.")
        val blocks = Studio.addableBlocks()
        val items = blocks.map { "${it.title}: ${it.type.blurb}" } + MORE_TO_COME
        choose("Add a block (${Studio.project.blocks.size}/${Blocks.MAX})", items) { i ->
            if (i < blocks.size) Studio.addBlock(blocks[i].id) else Studio.message(MORE_TO_COME_NOTE)
        }
    }

    // ------------------------------------------------------------------ File

    override fun fileMenu() {
        val items = listOf(
            "Undo" + if (Studio.canUndo) "" else " (nothing yet)",
            "Redo" + if (Studio.canRedo) "" else " (nothing yet)",
            "Duplicate project…",
            "Rename project…",
            "Where your 5iY folder is: ${app.foxbox.data.Library.rootWhere()}…",
            "Open my 5iY folder…",
            "Export a song: arm Master in the Clip Launcher, then play…",
            "Sample packs…",
            "Blocks…",
            "Import a preset file…",
            "Close project",
        )
        choose("File · ${Studio.project.name}", items) { i ->
            when (i) {
                0 -> Studio.undo()
                1 -> Studio.redo()
                2 -> if (songRoom()) textDialog("Name the copy", Studio.project.name + " copy") { name ->
                    Studio.save(true)
                    val copy = ProjectStore.duplicate(Studio.project, name)
                    openProject(copy); Studio.message("Now working in ${copy.name}")
                }
                3 -> textDialog("Rename project", Studio.project.name) { ProjectStore.rename(Studio.project, it); Studio.changed() }
                4 -> chooseLocation()
                5 -> browseFolder()
                6 -> Studio.message("In the Clip Launcher, arm the Master strip, then press play. Stopping exports the song.")
                7 -> packsMenu()
                8 -> storeMenu()
                9 -> openDocuments(REQ_PRESET, "*/*")
                10 -> showProjects()
            }
        }
    }

    /**
     * Open my 5iY folder: the phone's file picker opens on the 5iY folder, to see what's been saved; a file tapped
     * there can be shared (sent, or opened in another app).
     */
    private fun browseFolder() {
        Thread {
            val hint = app.foxbox.data.Library.rootHint()
            runOnUiThread {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                    hint?.let { putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, it) }
                }
                Studio.message("Your files are in " + app.foxbox.data.Library.rootWhere())
                runCatching { @Suppress("DEPRECATION") startActivityForResult(i, REQ_BROWSE) }
                    .onFailure { Studio.message("Open your Files app and go to " + app.foxbox.data.Library.rootWhere()) }
            }
        }.start()
    }

    private fun chooseLocation() {
        val locs = ProjectStore.Location.values()
        choose("Where your 5iY folder lives", locs.map { it.label }, locs.indexOf(ProjectStore.location)) { i ->
            if (locs[i] == ProjectStore.Location.FOLDER) {
                @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE)
            } else { ProjectStore.location = locs[i]; Studio.message("Saving to " + app.foxbox.data.Library.rootWhere()) }
        }
    }

    private fun storeMenu() {
        val built = Blocks.types.map { "${it.title}: ${it.blurb}" }
        choose("Blocks", built + MORE_TO_COME) { i -> if (i >= built.size) Studio.message(MORE_TO_COME_NOTE) }
    }

    private fun packsMenu() {
        val packs = Store.packs()
        choose("Sample packs", listOf("Import a pack (a .zip of WAV files)…") + packs.map { "${it.name} (${it.sounds.size} sounds)" }) { i ->
            if (i == 0) openDocument(REQ_PACK, "application/zip")
            else {
                val pack = packs[i - 1]
                val sounds = pack.sounds
                choose(pack.name, listOf("Delete this pack") + sounds.map { it.nameWithoutExtension }) { k ->
                    if (k == 0) { Store.deletePack(pack); Studio.message("Deleted ${pack.name}") }
                    else {
                        val f = sounds[k - 1]
                        val data = AudioFiles.readWav(f) ?: return@choose Studio.message("Couldn't read ${f.name}")
                        val dests = listOf("Reflections", "Leaves", "Pickup pad ${Studio.selectedPad + 1}")
                        choose("Load ${f.nameWithoutExtension} into…", dests) { d ->
                            when (d) {
                                0 -> Studio.setSample(Audio.reflections, data, f.nameWithoutExtension)
                                1 -> Studio.setSample(Audio.leaves, data, f.nameWithoutExtension)
                                else -> Studio.setPadSample(Studio.selectedPad, data, f.nameWithoutExtension)
                            }
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ presets

    private var tableSlot = 0
    override fun wavetableMenu() {
        val W = app.foxbox.audio.Wavetables
        val slots = (0 until W.USER_SLOTS).map { k -> "User slot ${k + 1}: " + (W.userName(k) ?: "empty") }
        choose("Bumble's wavetables: import a WAV (2048-sample frames, as most wavetable synths save them) into a slot", slots, -1) { k ->
            tableSlot = k
            if (W.userName(k) == null) { openDocument(REQ_TABLE, "audio/*"); return@choose }
            choose("Slot ${k + 1}: ${W.userName(k)}", listOf("Replace with another WAV…", "Clear the slot"), -1) { j ->
                if (j == 0) openDocument(REQ_TABLE, "audio/*")
                else ask("Clear slot ${k + 1}?", "Sounds that use ${W.userName(k)} will play Basic until you import a table here.",
                    "Clear" to { app.foxbox.data.WavetableStore.clear(k); Studio.message("Slot ${k + 1} cleared"); Studio.changed() }, "Keep" to null)
            }
        }
    }

    /** Your library of Hollows sounds: save the chosen one, import a file, or load / export / delete one. */
    override fun hollowsSounds(slot: Int, after: () -> Unit) {
        val S = app.foxbox.data.HollowsSounds
        val h = Audio.hollows
        val list = S.list()
        val items = listOf("Save ${h.names[slot]} to your sounds…", "Import a sound file…") + list.map { it.name }
        choose(if (list.isEmpty()) "Your Hollows sounds (none saved yet)" else "Your Hollows sounds", items) { i ->
            when (i) {
                0 -> textDialog("Save as", h.names[slot]) { name ->
                    val saved = S.save(name, h.soundJson(slot))
                    Studio.message("Saved ${saved.name} to your sounds")
                }
                1 -> openDocument(REQ_SOUND, "*/*")
                else -> {
                    val snd = list[i - 2]
                    choose(snd.name, listOf("Put it on ${h.names[slot]}", "Export…", "Delete")) { k ->
                        when (k) {
                            0 -> runCatching { h.loadSound(slot, S.read(snd)) }
                                .onSuccess { Studio.save(); Studio.changed(); after(); Studio.message("${snd.name} is on sound ${slot + 1}") }
                                .onFailure { Studio.message("Couldn't read ${snd.name}") }
                            1 -> Thread {
                                val uri = S.export(snd)
                                runOnUiThread {
                                    if (uri == null) return@runOnUiThread if (app.foxbox.data.Library.cancelled) Unit else Studio.message("Couldn't export ${snd.name}")
                                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                        type = "application/json"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, "${snd.name} (Hollows sound)")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }, "Export ${snd.name}"))
                                }
                            }.start()
                            2 -> ask("Delete ${snd.name}?", "It goes from your sounds on this phone. Sounds already in your projects stay as they are.",
                                "Keep it" to null, "Delete" to { S.delete(snd); Studio.message("Deleted ${snd.name}") })
                        }
                    }
                }
            }
        }
    }

    override fun presetMenu(engineId: String) {
        val block = Blocks.get(engineId) ?: return
        val list = Presets.list(engineId)
        val mine = list.count { !it.factory }
        val top = listOf("Save this sound as a preset…", "Share this sound as a preset file…", "Import presets (files or bundles)…") +
            (if (mine > 0) listOf("Share all my ${block.title} presets ($mine) as one file…") else emptyList())
        val items = top + list.map { (if (it.factory) "★ " else "") + it.name }
        choose("${block.title} presets", items) { i ->
            when (i) {
                0 -> textDialog("Name the preset", "${block.title} ${mine + 1}") { name ->
                    val p = Presets.saveUser(block, name)
                    Studio.message("Saved ${p.name}" + if (p.samples.isNotEmpty()) " (sample included)" else "")
                }
                1 -> textDialog("Name the sound", "${block.title} ${mine + 1}") { name -> sharePreset(Presets.capture(block, name)) }
                2 -> openDocuments(REQ_PRESET, "*/*")
                in 3 until top.size -> Thread {
                    val uri = Presets.exportAll(engineId, block.title)
                    runOnUiThread {
                        if (uri == null) return@runOnUiThread if (app.foxbox.data.Library.cancelled) Unit else Studio.message("Couldn't save the presets file")
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, "${block.title} presets (5IY)")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }, "Share ${block.title} presets"))
                        Studio.message("Saved $mine presets in one file: import it under Presets on any Leshy Groove Studio")
                    }
                }.start()
                else -> {
                    val p = list[i - top.size]
                    if (p.factory) { Presets.apply(block, p); Studio.save(); Studio.changed(); Studio.message("Loaded ${p.name}"); return@choose }
                    choose(p.name, listOf("Load", "Share…", "Delete")) { k ->
                        when (k) {
                            0 -> { Presets.apply(block, p); Studio.save(); Studio.changed(); Studio.message("Loaded ${p.name}") }
                            1 -> sharePreset(p)
                            2 -> { Presets.delete(p); Studio.message("Deleted ${p.name}") }
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ Pickup banks and chops

    override fun bankMenu() {
        Thread {
            val banks = app.foxbox.data.Banks.list()
            runOnUiThread {
                val items = listOf("Save these pads as a bank…", "Import a bank (.foxbank or a zip of WAVs)…", "Put audio files onto pads from pad ${Studio.selectedPad + 1}…") +
                    banks.map { (if (it.builtIn) "★ " else "") + it.name }
                choose("Pickup banks", items) { i ->
                    when (i) {
                        0 -> textDialog("Name the bank", "My bank ${banks.count { !it.builtIn } + 1}") { name ->
                            Studio.message("Saving $name…")
                            Thread { runCatching { app.foxbox.data.Banks.save(name) }.onSuccess { Studio.message("Saved the $name bank") }.onFailure { Studio.message("Couldn't save the bank") } }.start()
                        }
                        1 -> openDocument(REQ_BANK, "*/*")
                        2 -> openDocuments(REQ_PADS, "audio/*")
                        else -> {
                            val b = banks[i - 3]
                            if (b.builtIn) { Studio.applyBank(b); return@choose }
                            choose(b.name, listOf("Load onto the pads", "Share…", "Delete")) { k ->
                                when (k) {
                                    0 -> Studio.applyBank(b)
                                    1 -> shareBank(b)
                                    2 -> { app.foxbox.data.Banks.delete(b); Studio.message("Deleted ${b.name}") }
                                }
                            }
                        }
                    }
                }
            }
        }.start()
    }

    private fun shareBank(b: app.foxbox.data.Banks.Bank) {
        Thread {
            val uri = runCatching { app.foxbox.data.Banks.export(b) }.getOrNull()
            runOnUiThread {
                if (uri == null) return@runOnUiThread if (app.foxbox.data.Library.cancelled) Unit else Studio.message("Couldn't save the bank file")
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, "${b.name} (5IY bank)")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, "Share ${b.name}"))
            }
        }.start()
    }

    override fun chopMenu(pad: Int) = app.foxbox.ui.ChopPopup.show(this, this, pad)

    private fun openDocuments(req: Int, type: String) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); this.type = type; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true) }
        @Suppress("DEPRECATION") startActivityForResult(i, req)
    }

    /** Presets from files: single presets, bundles or JSON, for any block; says what came in and where. */
    private fun importPresets(uris: List<Uri>) {
        if (uris.isEmpty()) return
        Thread {
            val got = ArrayList<Presets.Preset>(); val problems = ArrayList<String>()
            for (u in uris) try { got += Presets.import(this, u) } catch (ex: Exception) { problems += "${displayName(u) ?: "A file"}: ${ex.message ?: "couldn't import"}" }
            val byBlock = got.groupBy { it.blockId }.entries.joinToString { (b, ps) -> "${ps.size} for ${Blocks.type(b)?.title ?: b}" }
            Studio.message(when {
                got.isEmpty() -> problems.firstOrNull() ?: "Couldn't import those presets"
                got.size == 1 -> "Imported ${got[0].name} for ${Blocks.type(got[0].blockId)?.title}: find it under Presets" + (if (problems.isNotEmpty()) " (${problems.size} file couldn't be read)" else "")
                else -> "Imported ${got.size} presets ($byBlock): find them under Presets" + (if (problems.isNotEmpty()) " (${problems.size} files couldn't be read)" else "")
            })
            runOnUiThread { Studio.changed() }
        }.start()
    }

    private fun sharePreset(p: Presets.Preset) {
        Thread {
            val uri = Presets.export(p)
            runOnUiThread {
                if (uri == null) return@runOnUiThread if (app.foxbox.data.Library.cancelled) Unit else Studio.message("Couldn't save the preset file")
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, "${p.name} (5IY preset)")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, "Share ${p.name}"))
            }
        }.start()
    }

    // ------------------------------------------------------------------ MIDI

    override fun midiMenu() {
        val devs = midi.devices
        // MIDI ports from other apps or the phone itself aren't connected by themselves: they're offered here
        val other = midi.available()
        val items = listOf("Mapping & MIDI learn…", "Pair a Bluetooth MIDI controller…",
            if (MidiMap.snap) "Keys: snap to the scale (tap for chromatic)" else "Keys: chromatic, every key plays (tap to snap to the scale)") + devs.map { "${it.name}: plays as ${it.role.name.lowercase()}" } +
            other.map { "Connect ${it.second}" }
        choose(if (devs.isEmpty()) "MIDI (no controllers connected)" else "MIDI", items) { which ->
            when (which) {
                0 -> mappingMenu()
                1 -> if (midi.hasBluetoothPermission()) midi.pairBluetooth() else requestPermissions(midi.bluetoothPermissions(), REQ_BT)
                2 -> {
                    MidiMap.snap = !MidiMap.snap
                    Studio.message(if (MidiMap.snap) "MIDI keys outside the scale play its nearest note" else "MIDI keys play chromatically")
                    midiMenu()
                }
                in 3 until 3 + devs.size -> {
                    val d = devs[which - 3]
                    val roles = MidiInput.Role.values()
                    choose("${d.name} plays as…", listOf("Keys", "MPE keys (ROLI Seaboard)", "Pads (TempoPad C16)", "Disconnect"), d.role.ordinal) { r ->
                        if (r == 3) { midi.disconnect(d.id); Studio.message("${d.name} disconnected") } else d.role = roles[r]
                    }
                }
                else -> other.getOrNull(which - 3 - devs.size)?.let { midi.connect(it.first) }
            }
        }
    }

    private fun targetName(t: String): String = when {
        t == "xy:x" -> "XY pad X"; t == "xy:y" -> "XY pad Y"
        t == "block:volume" -> "Block volume"; t == "block:reverb" -> "Block reverb send"
        t == "transport:play" -> "Play"; t == "transport:stop" -> "Stop"; t == "transport:record" -> "Record"
        t.startsWith("param:") -> t.removePrefix("param:").split(".").let { (b, p) -> "${Blocks.type(b)?.title ?: b}: ${Audio.engines.firstOrNull { it.id == b }?.p?.all?.get(p)?.name ?: p}" }
        else -> t
    }

    private fun mappingMenu() {
        val entries = MidiMap.map.entries.toList()
        val items = listOf("Learn: map a control…", "Reset to the standard mapping") + entries.map { "${MidiMap.describe(it.key)} → ${targetName(it.value)}" }
        choose("MIDI mapping (tap one to remove it)", items) { i ->
            when (i) {
                0 -> learnMenu()
                1 -> { MidiMap.standard(); Studio.message("Standard mapping: CC1 → Y, CC74 → X, CC7 volume, CC91 reverb, CC115–117 transport") }
                else -> { MidiMap.remove(entries[i - 2].key); mappingMenu() }
            }
        }
    }

    private fun learnMenu() {
        val e = Studio.current
        val fixed = listOf("xy:x", "xy:y", "block:volume", "block:reverb", "transport:play", "transport:stop", "transport:record")
        val params = e.p.all.values.filter { !it.id.startsWith("xy") }
        choose("Map which control?", fixed.map { targetName(it) } + params.map { "${e.title}: ${it.name}" }) { i ->
            val target = if (i < fixed.size) fixed[i] else "param:${e.id}.${params[i - fixed.size].id}"
            MidiMap.learning = target
            val d = ask("MIDI learn", "Move a knob, fader or button on your controller for “${targetName(target)}”…", "Cancel" to { MidiMap.learning = null })
            val poll = object : Runnable { override fun run() { if (MidiMap.learning == null) d.dismiss() else if (d.isShowing) main.postDelayed(this, 150) } }
            main.postDelayed(poll, 150)
        }
    }

    // ------------------------------------------------------------------ audio settings

    override fun audioSettings() {
        val outs = AudioIn.outputs(this); val ins = AudioIn.inputs(this)
        val outName = outs.firstOrNull { it.id == AudioPrefs.outputDevice }?.let { AudioIn.label(it) } ?: "System default"
        val inName = ins.firstOrNull { it.id == AudioPrefs.inputDevice }?.let { AudioIn.label(it) } ?: "System default"
        val buf = AudioPrefs.bufferFrames
        val status = "${Audio.outputName} · ${"%.1f".format(Audio.latencyMs)} ms · ${Audio.xruns} dropouts"
        val items = listOf(
            "Output: $outName", "Input: $inName",
            "Sample rate: ${AudioPrefs.sampleRate / 1000f} kHz" + if (AudioPrefs.sampleRate != SR) " (restart needed)" else "",
            "Bit depth: ${AudioPrefs.fileBits}-bit", "Buffer: " + (if (buf == 0) "Automatic" else "$buf frames (${"%.1f".format(buf * 1000f / SR)} ms)"),
            "Channel inputs…", "Recording offset: ${AudioPrefs.offsetMs} ms",
            "Run the audio test (suggests settings)…", "Troubleshooting wizard…", "Restore defaults (48 kHz, 24-bit, 128)", "Now: $status",
        )
        choose("Audio settings", items) { i ->
            when (i) {
                0 -> choose("Output device", listOf("System default") + outs.map { AudioIn.label(it) }) { k -> AudioPrefs.outputDevice = if (k == 0) 0 else outs[k - 1].id; Audio.restart(); audioSettings() }
                1 -> choose("Input device", listOf("System default") + ins.map { AudioIn.label(it) }) { k -> AudioPrefs.inputDevice = if (k == 0) 0 else ins[k - 1].id; audioSettings() }
                2 -> choose("Sample rate", AudioPrefs.SAMPLE_RATES.map { "${it / 1000f} kHz" }, AudioPrefs.SAMPLE_RATES.indexOf(AudioPrefs.sampleRate)) { k ->
                    AudioPrefs.sampleRate = AudioPrefs.SAMPLE_RATES[k]
                    if (AudioPrefs.sampleRate != SR) askRestart() else audioSettings()
                }
                3 -> choose("Bit depth for recordings and exports", AudioPrefs.BIT_DEPTHS.map { (if (it == 32) "32-bit float" else "$it-bit") + (if (it != 16 && !app.foxbox.data.Entitlements.full) " (full version)" else "") }, AudioPrefs.BIT_DEPTHS.indexOf(AudioPrefs.fileBits)) { k ->
                    val b = AudioPrefs.BIT_DEPTHS[k]
                    if (b != 16 && !app.foxbox.ui.UpgradeDialog.allow(this, "The free version saves 16-bit audio. The full version saves 24-bit and 32-bit float.")) return@choose
                    AudioPrefs.bitDepth = b; audioSettings() }
                4 -> choose("Buffer size (smaller = less delay)", AudioPrefs.BUFFERS.map { if (it == 0) "Automatic (grows if audio drops out)" else "$it frames (${"%.1f".format(it * 1000f / SR)} ms)" }, AudioPrefs.BUFFERS.indexOf(buf)) { k ->
                    AudioPrefs.bufferFrames = AudioPrefs.BUFFERS[k]; Audio.restart(); audioSettings()
                }
                5 -> planeInputs()
                6 -> textDialog("Recording offset in ms (positive moves takes earlier)", AudioPrefs.offsetMs.toString(), numeric = true) { s -> s.toIntOrNull()?.let { AudioPrefs.offsetMs = it.coerceIn(-500, 500) }; audioSettings() }
                7 -> runAudioTest()
                8 -> wizard(0)
                9 -> {
                    val rateChanged = SR != 48000
                    AudioPrefs.sampleRate = 48000; AudioPrefs.bitDepth = 24; AudioPrefs.bufferFrames = 128; AudioPrefs.outputDevice = 0; AudioPrefs.inputDevice = 0; AudioPrefs.offsetMs = 0
                    Audio.restart(); if (rateChanged) askRestart() else Studio.message("Audio settings restored")
                }
                10 -> audioSettings()
            }
        }
    }

    private fun planeInputs() {
        val opts = listOf("Input 1 (left)", "Input 2 (right)", "Inputs 1+2 mixed")
        choose("Which input does each audio channel record?", Studio.CHANNEL_NAMES.mapIndexed { ch, n -> "$n channel: ${opts[AudioPrefs.planeInput(ch)]}" }) { ch ->
            choose("${Studio.CHANNEL_NAMES[ch]} channel records…", opts, AudioPrefs.planeInput(ch)) { k -> AudioPrefs.setPlaneInput(ch, k); planeInputs() }
        }
    }

    private fun askRestart() {
        ask("Restart Leshy Groove Studio?", "The new sample rate takes effect when Leshy Groove Studio restarts. Your project is saved first.", "Later" to null, "Restart now" to { restartApp() })
    }

    private fun restartApp() {
        if (Studio.isOpen) Studio.save(true)
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
        (getSystemService(ALARM_SERVICE) as AlarmManager).set(AlarmManager.RTC, System.currentTimeMillis() + 400, pi)
        finishAffinity()
        Runtime.getRuntime().exit(0)
    }

    private fun runAudioTest() {
        val d = SnesDialog(this, "Audio test").message("You'll hear a quiet tone for about 12 seconds while Leshy Groove Studio tries each buffer size…").cancelable(false).show()
        Thread {
            val report = AudioTest.run { msg -> runOnUiThread { d.message(msg) } }
            runOnUiThread {
                d.dismiss()
                ask("Audio test results", report.text,
                    "Keep mine" to null,
                    "Automatic" to { AudioPrefs.bufferFrames = 0; Audio.restart() },
                    "Use ${report.recommended} frames" to { AudioPrefs.bufferFrames = report.recommended; Audio.restart(); Studio.message("Buffer set to ${report.recommended} frames") })
            }
        }.start()
    }

    /** A few yes/no questions that walk through the usual audio problems. */
    private fun wizard(step: Int) {
        fun ask(title: String, msg: String, yes: String, no: String, onYes: () -> Unit, onNo: () -> Unit) =
            ask(title, msg, "Stop" to null, no to onNo, yes to onYes)
        when (step) {
            0 -> { Audio.testTone = true; ask("1 · Can you hear a tone?", "Leshy Groove Studio is playing a quiet 440 Hz tone now.", "Yes", "No", { Audio.testTone = false; wizard(2) }, { Audio.testTone = false; wizard(1) }) }
            1 -> ask("No sound", "• Turn the media volume up (use the volume keys while Leshy Groove Studio is open).\n• If you use a USB interface, check its monitor / headphone level and that it is class-compliant (it should work without drivers).\n• Bluetooth headphones work but add a long delay; wired or USB is best.\n\nLeshy Groove Studio will now switch output back to the system default.",
                "Try again", "Skip", { AudioPrefs.outputDevice = 0; Audio.restart(); wizard(0) }, { wizard(2) })
            2 -> ask("2 · Crackles or dropouts?", "Do you hear clicks, crackles or gaps while playing?", "Yes", "No", {
                Studio.message("Running the audio test to find a safe buffer…"); runAudioTest()
            }, { wizard(3) })
            3 -> ask("3 · Too much delay?", "Does sound come noticeably late after you touch a pad or key?", "Yes", "No", {
                AudioPrefs.bufferFrames = 128; Audio.restart()
                ask("Lower latency", "Buffer set to 128 frames. Also:\n• Use wired or USB headphones (Bluetooth adds 100–200 ms).\n• Close other audio apps.\n• If it now crackles, run the audio test.", "Next" to { wizard(4) })
            }, { wizard(4) })
            4 -> ask("4 · Recordings out of time?", "Do audio takes land a little late or early against the beat?", "Yes", "No", {
                textDialog("Recording offset in ms (try 20–60 if takes land late)", AudioPrefs.offsetMs.toString(), numeric = true) { s -> s.toIntOrNull()?.let { AudioPrefs.offsetMs = it.coerceIn(-500, 500) }; wizard(5) }
            }, { wizard(5) })
            5 -> ask("5 · Interface not showing up?", "Is your USB audio interface or MIDI controller missing from the lists?", "Yes", "No", {
                ask("Connecting USB gear", "• Use a USB-C OTG adapter or hub; bus-powered interfaces may need a powered hub.\n• Class-compliant devices need no drivers. Some have a \"class compliant\" or \"iOS\" mode switch.\n• Unplug and replug after Leshy Groove Studio is open; it picks devices up live.\n• Choose it under Audio → Output / Input, and MIDI devices appear under MIDI.", "Done" to null)
            }, { Studio.message("All good. Happy music making!") })
        }
    }

    // ------------------------------------------------------------------ loading and recording samples

    private fun openDocument(req: Int, type: String) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); this.type = type }
        @Suppress("DEPRECATION") startActivityForResult(i, req)
    }

    /** Load a sound: the picker opens at 5iY/Audio/Samples, with each sampler's folder and User inside. */
    override fun pickAudio(target: String) {
        pickFor = target
        Thread {
            val hint = app.foxbox.data.Library.samplesUserHint()
            runOnUiThread {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "audio/*"
                    hint?.let { putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, it) }
                }
                @Suppress("DEPRECATION") startActivityForResult(i, REQ_FILE)
            }
        }.start()
    }

    private fun displayName(uri: Uri) = contentResolver.query(uri, null, null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow(android.provider.OpenableColumns.DISPLAY_NAME)) else null
    }

    // ---- the radio's recordings go to the open project's samplers
    override fun sampleTargets(): List<Pair<String, String>> {
        if (!projectOpen) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        Audio.active.filterIsInstance<SampleEngine>().forEach { out += it.id to "Load into ${it.title}" }
        if (Audio.active.any { it.id == "pickup" }) out += "pad${Studio.selectedPad}" to "Load onto Pickup pad ${Studio.selectedPad + 1}"
        return out
    }
    override fun deliverSample(target: String, data: FloatArray, rate: Int, name: String) = deliver(target, AudioFiles.resample(data, rate), name)

    private fun deliver(target: String, data: FloatArray, name: String) {
        when {
            target == "chopsrc" -> Studio.setChopSource(data, name)
            target.startsWith("pad") -> Studio.setPadSample(target.removePrefix("pad").toInt(), data, name)
            else -> (Audio.engine(target) as? SampleEngine)?.let { Studio.setSample(it, data, name) }
        }
    }

    @Deprecated("Activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (!started) return
        if (requestCode == REQ_PADS && resultCode == RESULT_OK && data != null) {
            val uris = data.clipData?.let { cd -> (0 until cd.itemCount).map { cd.getItemAt(it).uri } } ?: listOfNotNull(data.data)
            val first = Studio.selectedPad
            Studio.message("Loading ${uris.size} sound" + if (uris.size == 1) "…" else "s…")
            Thread {
                val sounds = uris.mapNotNull { u -> runCatching { (displayName(u)?.substringBeforeLast('.') ?: "Sound").take(16) to AudioFiles.decode(this, u) }.getOrNull() }
                runOnUiThread { if (sounds.isEmpty()) Studio.message("Couldn't read those files") else { Studio.fillPads(first, sounds); Studio.message("Loaded ${sounds.size} onto pads from pad ${first + 1}") } }
            }.start()
            return
        }
        if (requestCode == REQ_PRESET && resultCode == RESULT_OK && data != null) {
            importPresets(data.clipData?.let { cd -> (0 until cd.itemCount).map { cd.getItemAt(it).uri } } ?: listOfNotNull(data.data))
            return
        }
        if (requestCode == REQ_AMP && resultCode == RESULT_OK && data != null) {
            val uris = data.clipData?.let { cd -> (0 until cd.itemCount).map { cd.getItemAt(it).uri } } ?: listOfNotNull(data.data)
            val ch = importFor
            Studio.message("Importing…")
            Thread {
                val names = mutableListOf<String>(); var problem: String? = null
                for (u in uris) try { names += app.foxbox.data.AmpLibrary.importAmp(u, displayName(u)) } catch (ex: Exception) { problem = "${displayName(u) ?: "A file"}: ${ex.message ?: "couldn't import"}" }
                runOnUiThread {
                    names.firstOrNull()?.let { first ->
                        val rig = Audio.amps[ch]
                        rig.chooseAmp(first); if (!rig.on.on) rig.on.set(1f)
                        Studio.save(); fireScreen?.ampChanged(); app.foxbox.ui.AmpPanel.refreshAll()
                    }
                    Studio.message(problem ?: if (names.size == 1) "Imported ${names[0]}" else "Imported ${names.size} captures")
                }
            }.start()
            return
        }
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQ_AMP_SAVE -> {
                val name = exportAmpName
                Thread {
                    val ok = runCatching { contentResolver.openOutputStream(uri)?.use { it.write(app.foxbox.data.AmpLibrary.ampText(name).toByteArray()) } != null }.getOrDefault(false)
                    Studio.message(if (ok) "Saved a copy of $name" else "Couldn't save $name")
                }.start()
            }
            REQ_IMAGE -> imagePicked(uri)
            REQ_FILE -> {
                val target = pickFor ?: return
                Studio.message("Loading…")
                Thread {
                    try {
                        val pcm = AudioFiles.decode(this, uri)
                        val name = displayName(uri)?.substringBeforeLast('.') ?: "Sample"
                        runOnUiThread { deliver(target, pcm, name) }
                    } catch (ex: Exception) { Studio.message("Couldn't read that file: ${ex.message}") }
                }.start()
            }
            REQ_SOUND -> Thread {
                val msg = try { val snd = app.foxbox.data.HollowsSounds.import(this, uri); "Imported ${snd.name}: find it under Sounds… in Hollows' sound design" }
                    catch (ex: Exception) { ex.message ?: "Couldn't import that sound" }
                runOnUiThread { Studio.message(msg) }
            }.start()
            REQ_TABLE -> {
                val slot = tableSlot
                Studio.message("Reading the wavetable…")
                Thread {
                    val msg = try { "Wavetable in slot ${slot + 1}: " + app.foxbox.data.WavetableStore.import(this, uri, displayName(uri) ?: "Table", slot) + ". Choose it under Osc 1 or 2 Table." }
                        catch (ex: Exception) { "Couldn't use that file: ${ex.message ?: "not a wavetable"}" }
                    runOnUiThread { Studio.message(msg); Studio.changed() }
                }.start()
            }
            REQ_PRESET -> importPresets(listOf(uri))
            REQ_BANK -> {
                val name = displayName(uri)?.substringBeforeLast('.') ?: "Imported bank"
                Thread {
                    try {
                        val b = app.foxbox.data.Banks.import(this, uri, name)
                        Studio.message("Imported the ${b.name} bank: Pickup → Banks…")
                    } catch (ex: Exception) { Studio.message(ex.message ?: "Couldn't import that bank") }
                }.start()
            }
            REQ_PACK -> {
                val name = displayName(uri)?.substringBeforeLast('.') ?: "Pack"
                Thread {
                    val n = runCatching { Store.importPack(uri, name) }.getOrDefault(0)
                    Studio.message(if (n > 0) "Imported $name ($n sounds): File → Sample packs" else "No WAV files found in that zip")
                }.start()
            }
            REQ_ANALYZE -> {
                val name = displayName(uri)?.substringBeforeLast('.') ?: "Audio"
                Studio.message("Listening to $name…")
                Thread {
                    try {
                        val pcm = AudioFiles.decode(this, uri)
                        val r = app.foxbox.audio.Analysis.analyze(pcm, app.foxbox.audio.SR)
                        runOnUiThread { showAnalysis(name, r) }
                    } catch (ex: Exception) { Studio.message("Couldn't read that file: ${ex.message}") }
                }.start()
            }
            REQ_CAB -> {
                val ch = importFor; val isAmp = false
                Studio.message("Importing…")
                Thread {
                    try {
                        val name = if (isAmp) app.foxbox.data.AmpLibrary.importAmp(uri, displayName(uri)) else app.foxbox.data.AmpLibrary.importCab(uri, displayName(uri))
                        runOnUiThread {
                            val rig = Audio.amps[ch]
                            if (isAmp) { rig.chooseAmp(name); if (!rig.on.on) rig.on.set(1f) } else rig.chooseCab(name)
                            Studio.save(); fireScreen?.ampChanged(); app.foxbox.ui.AmpPanel.refreshAll()
                            Studio.message("Imported $name")
                        }
                    } catch (ex: Exception) { Studio.message(ex.message ?: "Couldn't import that file") }
                }.start()
            }
            REQ_TREE -> {
                val kept = runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }.isSuccess
                if (!kept) return Studio.message("Android didn't let Leshy Groove Studio keep that folder. Try another folder (not the top of Download), or use Documents.")
                ProjectStore.folderUri = uri; ProjectStore.location = ProjectStore.Location.FOLDER
                Studio.message("Saving to " + app.foxbox.data.Library.rootWhere())
            }
            REQ_BROWSE -> runCatching {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = contentResolver.getType(uri) ?: "*/*"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, displayName(uri) ?: "Share"))
            }
        }
    }

    override fun toggleMic(target: String) {
        // Reflections and Leaves record through the clock (count-in, looper takes). Pickup pads do too in Bars
        // mode; in Free mode they keep the simple recorder, which starts the moment you tap.
        val clocked = Audio.engines.any { it.id == target && it is SampleEngine } ||
            (target.startsWith("pad") && mic == null && (Studio.samplerTarget != null || AudioPrefs.recBars("pickup")))
        if (clocked) {
            if (Studio.samplerTarget != null) Studio.samplerMic(target) else withMic { Studio.samplerMic(target) }
            return
        }
        val m = mic
        if (m != null) {
            val t = micFor ?: target
            mic = null; micFor = null
            Thread { val data = m.stop(); runOnUiThread { deliver(t, data, if (t.startsWith("pad")) "Recording" else "Mic recording") } }.start()
            Studio.changed(); return
        }
        withMic {
            mic = try { AudioFiles.Mic() } catch (ex: Exception) { Studio.message(ex.message ?: "Couldn't open the microphone"); return@withMic }
            micFor = target
            Studio.message("Recording… tap Stop when done")
            Studio.changed()
        }
    }

    private var afterMic: (() -> Unit)? = null
    private fun withMic(then: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return then()
        afterMic = then; requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (!started) return
        val ok = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        when (requestCode) {
            REQ_MIC -> { val f = afterMic; afterMic = null; if (ok) f?.invoke() else Studio.message("Leshy Groove Studio needs the microphone / audio input to record") }
            REQ_BT -> if (ok) midi.pairBluetooth() else Studio.message("Leshy Groove Studio needs Bluetooth permission to find controllers")
        }
    }

    companion object {
        private const val MORE_TO_COME = "More to come"
        private const val MORE_TO_COME_NOTE = "More blocks are on the way in free updates."
        private const val PRIVACY_URL = "https://5-eye-yeti-studios.github.io/5-Eye-Yeti-Music-App/privacy-policy"
        private const val TERMS_URL = "https://5-eye-yeti-studios.github.io/5-Eye-Yeti-Music-App/terms"
        private const val SUPPORT_URL = "https://5-eye-yeti-studios.github.io/5-Eye-Yeti-Music-App/support"
        private const val SUPPORT_EMAIL = "5iyetistudios@gmail.com"
        private const val REQ_FILE = 1
        private const val REQ_MIC = 2
        private const val REQ_BT = 3
        private const val REQ_PRESET = 4
        private const val REQ_PACK = 5
        private const val REQ_BANK = 20
        private const val REQ_PADS = 21
        private const val REQ_TREE = 6
        private const val REQ_BROWSE = 36
        private const val REQ_AMP = 30
        private const val REQ_CAB = 31
        private const val REQ_TABLE = 34
        private const val REQ_SOUND = 35
        private const val REQ_AMP_SAVE = 60
        private const val REQ_ANALYZE = 32
        private const val REQ_IMAGE = 33
    }
}
