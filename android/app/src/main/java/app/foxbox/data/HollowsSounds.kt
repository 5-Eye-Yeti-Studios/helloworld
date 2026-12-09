package app.foxbox.data

import android.content.Context
import android.net.Uri
import app.foxbox.json.JSONObject
import java.io.File

/**
 * Your library of Hollows sounds: each one sound's settings and name, kept on the device as a small file
 * (`.hollows`), so it can go onto any of the eight in any project, be shared, or come in from a file.
 */
object HollowsSounds {
    private lateinit var dir: File
    fun init(c: Context) { dir = File(c.filesDir, "hollows-sounds").apply { mkdirs() } }

    class Sound(val name: String, val file: File)

    fun list(): List<Sound> = (dir.listFiles { f -> f.name.endsWith(EXT) } ?: emptyArray())
        .map { Sound(runCatching { JSONObject(it.readText()).optString("name", "") }.getOrNull().orEmpty().ifEmpty { it.nameWithoutExtension }, it) }
        .sortedBy { it.name.lowercase() }

    /** Keeps a sound under its name (the same name again replaces it). */
    fun save(name: String, json: JSONObject): Sound {
        val clean = name.trim().take(14).ifEmpty { "Sound" }
        json.put("name", clean)
        val f = File(dir, ProjectStore.safe(clean) + EXT)
        f.writeText(json.toString())
        return Sound(clean, f)
    }

    fun delete(s: Sound) { s.file.delete() }

    fun read(s: Sound): JSONObject = JSONObject(s.file.readText())

    /** Reads a sound file into the library (a worker thread): returns it, or throws with what's wrong. */
    fun import(c: Context, uri: Uri): Sound {
        val bytes = c.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalArgumentException("Couldn't open that file")
        if (bytes.size > 256 * 1024) throw IllegalArgumentException("That file is too big to be a Hollows sound")
        val o = runCatching { JSONObject(String(bytes)) }.getOrNull()
        if (o == null || o.optString("type", "") != "hollows-sound" || o.optJSONObject("params") == null) throw IllegalArgumentException("That isn't a Hollows sound file")
        return save(o.optString("name", "").ifEmpty { "Imported" }, o)
    }

    /** Writes a copy where exports go (5IY/Hollows Sounds) and returns a Uri to share it. */
    fun export(s: Sound): Uri? = ProjectStore.export(null, "Hollows Sounds", ProjectStore.safe(s.name) + EXT, "application/json", s.file.readBytes())

    const val EXT = ".hollows"
}
