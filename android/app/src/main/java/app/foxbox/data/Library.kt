package app.foxbox.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch

/**
 * Everything Leshy Groove Studio saves where the person can see it, in one folder:
 *
 *     5iY/ Audio/{Songs, Audio takes, Samples/{User, Reflections, Leaves, Pickup}}
 *          Sheet music/{Chord charts, Fake books, Staff, Tablature}
 *          Drawings/  Notes/  MIDI files/  Presets & sounds/
 *
 * Nothing goes there by itself: recordings, clips and samples live inside the app until the person saves one, and
 * each save first offers a name that says what it is, which song it came from and when ([prompt]). Every file saved
 * is remembered (with its song), so renaming a song renames its files, and deleting a song or a take can take its
 * files with it.
 */
object Library {
    const val ROOT = "5iY"

    enum class Folder(val path: String) {
        SONGS("Audio/Songs"), TAKES("Audio/Audio takes"),
        SAMPLES_USER("Audio/Samples/User"), SAMPLES_REFLECTIONS("Audio/Samples/Reflections"),
        SAMPLES_LEAVES("Audio/Samples/Leaves"), SAMPLES_PICKUP("Audio/Samples/Pickup"),
        CHORD_CHARTS("Sheet music/Chord charts"), FAKE_BOOKS("Sheet music/Fake books"),
        STAFF("Sheet music/Staff"), TABLATURE("Sheet music/Tablature"),
        DRAWINGS("Drawings"), NOTES("Notes"), MIDI("MIDI files"), PRESETS("Presets & sounds");

        /** The samples folder for a sampler block (User for anything else). */
        companion object {
            fun samplesFor(engineId: String) = when (engineId) {
                "reflections" -> SAMPLES_REFLECTIONS; "leaves" -> SAMPLES_LEAVES; "pickup" -> SAMPLES_PICKUP; else -> SAMPLES_USER
            }
        }
    }

    /** A file saved where the person can see it: its Uri, name, folder, and the song (and take) it came from. */
    class Entry(var uri: String, var name: String, val folder: String, val project: String?, var projectName: String?, val take: String?) {
        fun json() = JSONObject().put("uri", uri).put("name", name).put("folder", folder).put("project", project ?: "")
            .put("projectName", projectName ?: "").put("take", take ?: "")
        companion object {
            fun from(o: JSONObject) = Entry(o.getString("uri"), o.getString("name"), o.optString("folder"),
                o.optString("project").ifEmpty { null }, o.optString("projectName").ifEmpty { null }, o.optString("take").ifEmpty { null })
        }
    }

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val entries = ArrayList<Entry>()
    private val listFile get() = File(app.filesDir, "saved-files.json")

    fun init(c: Context) {
        app = c.applicationContext
        synchronized(entries) {
            entries.clear()
            runCatching { val a = JSONArray(listFile.readText()); for (i in 0 until a.length()) entries += Entry.from(a.getJSONObject(i)) }
        }
    }

    private fun store() = synchronized(entries) {
        runCatching { listFile.writeText(JSONArray().apply { entries.forEach { put(it.json()) } }.toString()) }
    }

    /**
     * Asks the person for the name (and folder) before a save: the activity sets it. It's called on a background
     * thread and returns the chosen folder and name (without extension), or null for Cancel.
     */
    var prompt: ((title: String, folder: Folder, suggested: String, alt: Folder?) -> Pair<Folder, String>?)? = null

    // ------------------------------------------------------------------ names

    fun date(): String = java.text.SimpleDateFormat("yyyy-MM-dd HHmm", java.util.Locale.US).format(java.util.Date())
    fun safe(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").replace(Regex("\\s+"), " ").trim().ifEmpty { ROOT }

    /** "What - Song - Where from - 2026-12-20 1432": what it is, the song, where it came from and when. */
    fun name(what: String, project: String?, from: String? = null): String =
        listOfNotNull(what, project?.takeIf { it.isNotBlank() }, from?.takeIf { it.isNotBlank() }, date()).joinToString(" - ") { safe(it) }

    /** Where a folder is, as the person would find it ("Documents/5iY/Audio/Songs", or the folder they chose by name). */
    fun where(f: Folder): String = "${rootWhere()}/${f.path}"

    /** The 5iY folder itself, as the person would find it. */
    fun rootWhere(): String = when (location()) {
        ProjectStore.Location.FOLDER -> treeName().let { n -> if (n.substringAfterLast('/').equals(ROOT, true)) n else "$n/$ROOT" }
        ProjectStore.Location.DOWNLOADS -> "Download/$ROOT"
        else -> "Documents/$ROOT"
    }

    /** The chosen folder's path as the Files app shows it ("Music/Beats"; "Internal storage" for the top). */
    private fun treeName(): String = runCatching {
        DocumentsContract.getTreeDocumentId(ProjectStore.folderUri).substringAfter(':').trim('/').ifEmpty { "Internal storage" }
    }.getOrDefault("your folder")

    /** The app still holds Android's permission to write in the folder the person chose (it can be lost). */
    fun folderReachable(): Boolean {
        val tree = ProjectStore.folderUri ?: return false
        return runCatching { app.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission } }.getOrDefault(false)
    }

    /**
     * Where saves really go: the chosen folder while the app can reach it, otherwise Documents (so a save never
     * fails silently because the folder's permission went away).
     */
    fun location(): ProjectStore.Location =
        if (ProjectStore.location == ProjectStore.Location.FOLDER && !folderReachable()) ProjectStore.Location.DOCUMENTS else ProjectStore.location

    /** Tells the person something about where a file went (the activity sets it: a toast). */
    var notify: ((String) -> Unit)? = null

    // ------------------------------------------------------------------ saving

    /**
     * Save with the name box first (from a background thread; on the main thread it saves without asking). [ext]
     * without the dot. Returns the Uri, or null if the person cancelled or it couldn't be written ([cancelled] says
     * which).
     */
    fun save(title: String, folder: Folder, suggested: String, ext: String, mime: String, project: Project?, take: String? = null,
             alt: Folder? = null, bytes: () -> ByteArray): Uri? {
        cancelled = false
        var f = folder; var n = suggested
        val ask = prompt
        if (ask != null && Looper.myLooper() != Looper.getMainLooper()) {
            val got = ask(title, folder, suggested, alt) ?: run { cancelled = true; return null }
            f = got.first; n = got.second
        }
        lastFolder = f
        return write(f, safe(n) + "." + ext, mime, bytes(), project, take)
    }
    /** The folder the last [save] went to (the person can switch it in the name box). */
    @Volatile var lastFolder: Folder? = null
    /** The last [save] was cancelled by the person (not a failure). */
    @Volatile var cancelled = false

    /** Write a file into a 5iY folder and remember it. No questions asked. */
    fun write(folder: Folder, fileName: String, mime: String, bytes: ByteArray, project: Project?, take: String? = null): Uri? = runCatching {
        if (ProjectStore.location == ProjectStore.Location.FOLDER && location() != ProjectStore.Location.FOLDER)
            notify?.invoke("Leshy Groove Studio can't reach your chosen folder any more, so this goes in Documents/$ROOT. Choose the folder again in ☰ › File › Where your 5iY folder lives.")
        var uri: Uri? = null
        if (location() == ProjectStore.Location.FOLDER) {
            uri = runCatching {
                val tree = ProjectStore.folderUri!!
                treeDir(tree, listOf(ROOT) + folder.path.split('/'))?.let { dir -> DocumentsContract.createDocument(app.contentResolver, dir, mime, fileName) }
            }.getOrNull()
            // the chosen folder refused it: keep the file anyway, in Documents
            if (uri == null) notify?.invoke("Couldn't write in your chosen folder, so this goes in Documents/$ROOT/${folder.path}")
        }
        if (uri == null) {
            val (collection, top) = if (location() == ProjectStore.Location.DOWNLOADS)
                MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
            else MediaStore.Files.getContentUri("external") to Environment.DIRECTORY_DOCUMENTS
            uri = app.contentResolver.insert(collection, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$top/$ROOT/${folder.path}")
            })
        }
        if (uri == null) return@runCatching null
        app.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return@runCatching null
        synchronized(entries) { entries += Entry(uri.toString(), fileName, folder.path, project?.dir?.name, project?.name, take) }
        store()
        uri
    }.getOrNull()

    /** A folder under the chosen tree, made where missing ([ROOT] is skipped when the chosen folder is itself 5iY). */
    private fun treeDir(tree: Uri, path: List<String>): Uri? {
        val cr = app.contentResolver
        var docId = DocumentsContract.getTreeDocumentId(tree)
        val segs = if (docId.substringAfterLast('/').substringAfterLast(':').equals(ROOT, ignoreCase = true)) path.drop(1) else path
        for (seg in segs) {
            val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            var found: String? = null
            cr.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
                while (c.moveToNext()) if (c.getString(1) == seg && c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) { found = c.getString(0); break }
            }
            docId = found ?: DocumentsContract.createDocument(cr, DocumentsContract.buildDocumentUriUsingTree(tree, docId), DocumentsContract.Document.MIME_TYPE_DIR, seg)
                ?.let { DocumentsContract.getDocumentId(it) } ?: return null
        }
        return DocumentsContract.buildDocumentUriUsingTree(tree, docId)
    }

    // ------------------------------------------------------------------ finding, renaming and deleting

    fun forProject(p: Project): List<Entry> = synchronized(entries) { entries.filter { it.project == p.dir.name } }
    fun forTake(takeId: String): List<Entry> = synchronized(entries) { entries.filter { it.take == takeId } }

    /** Delete these files (off the main thread). Returns how many went, and how many couldn't be reached. */
    fun delete(list: List<Entry>): Pair<Int, Int> {
        var gone = 0; var missed = 0
        for (e in list) {
            val ok = runCatching {
                val u = Uri.parse(e.uri)
                if (DocumentsContract.isDocumentUri(app, u)) DocumentsContract.deleteDocument(app.contentResolver, u)
                else app.contentResolver.delete(u, null, null) > 0
            }.getOrDefault(false)
            if (ok) gone++ else if (exists(e)) missed++
            synchronized(entries) { entries.remove(e) }
        }
        store()
        return gone to missed
    }

    private fun exists(e: Entry): Boolean = runCatching {
        app.contentResolver.query(Uri.parse(e.uri), arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { it.moveToFirst() } ?: false
    }.getOrDefault(false)

    /**
     * A song was renamed: its files follow, so it stays clear what belongs to what. The song's name is swapped in
     * each file's name where it appears as a part ("Take 1 - Old name - ..."); a file the person named without it
     * keeps its name. Returns how many were renamed and how many couldn't be reached. Off the main thread.
     */
    fun renameProject(p: Project, oldName: String, newName: String): Pair<Int, Int> {
        val old = safe(oldName); val new = safe(newName)
        if (old == new) return 0 to 0
        var done = 0; var missed = 0
        for (e in forProject(p)) {
            val parts = e.name.substringBeforeLast('.').split(" - ")
            val ext = e.name.substringAfterLast('.', "")
            if (old !in parts) { e.projectName = newName; continue }
            val renamed = parts.joinToString(" - ") { if (it == old) new else it } + if (ext.isNotEmpty()) ".$ext" else ""
            val ok = runCatching {
                val u = Uri.parse(e.uri)
                if (DocumentsContract.isDocumentUri(app, u)) {
                    val nu = DocumentsContract.renameDocument(app.contentResolver, u, renamed) ?: u
                    e.uri = nu.toString(); true
                } else app.contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, renamed) }, null, null) > 0
            }.getOrDefault(false)
            if (ok) { e.name = renamed; e.projectName = newName; done++ } else missed++
        }
        store()
        return done to missed
    }

    // ------------------------------------------------------------------ loading

    /**
     * Where "Load sample…" opens: 5iY/Audio/Samples, so every sampler's folder (User, Reflections, Leaves, Pickup) is
     * one tap away. A hint: the picker falls back if it isn't there yet. Off the main thread for a chosen folder
     * (finding it can mean making it).
     */
    fun samplesUserHint(): Uri? = hint(listOf(ROOT, "Audio", "Samples"))

    /** The 5iY folder itself, for "Open my 5iY folder". */
    fun rootHint(): Uri? = hint(listOf(ROOT))

    private fun hint(path: List<String>): Uri? = runCatching {
        when (location()) {
            ProjectStore.Location.FOLDER -> ProjectStore.folderUri?.let { treeDir(it, path) }
            ProjectStore.Location.DOWNLOADS -> DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download/" + path.joinToString("/"))
            else -> DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents/" + path.joinToString("/"))
        }
    }.getOrNull()

    /** Run on the main thread and wait for the answer (for [prompt] from a background thread). */
    fun <T> onMain(block: ((T) -> Unit) -> Unit): T? {
        val latch = CountDownLatch(1)
        var out: T? = null
        main.post { block { v -> out = v; latch.countDown() } }
        latch.await()
        return out
    }
}
