package app.foxbox.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.zip.ZipInputStream

/** Sample packs: zips of WAV files the person imports. Everything else is included in the app. */
object Store {
    private lateinit var app: Context
    private lateinit var packsDir: File
    fun init(c: Context) { app = c.applicationContext; packsDir = File(app.filesDir, "packs").apply { mkdirs() } }

    // ------------------------------------------------------------------ sample packs

    class Pack(val name: String, val dir: File) { val sounds get() = dir.listFiles()?.filter { it.name.endsWith(".wav", true) }?.sortedBy { it.name } ?: emptyList() }

    fun packs(): List<Pack> = packsDir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.map { Pack(it.name, it) } ?: emptyList()

    /** Import a zip of WAV files as a sample pack. Returns the number of sounds. */
    fun importPack(uri: Uri, name: String): Int {
        val dir = File(packsDir, ProjectStore.safe(name)).apply { mkdirs() }
        var n = 0
        app.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (!e.isDirectory && e.name.endsWith(".wav", true)) {
                        File(dir, ProjectStore.safe(e.name.substringAfterLast('/'))).writeBytes(z.readBytes()); n++
                    }
                }
            }
        }
        if (n == 0) dir.deleteRecursively()
        return n
    }

    fun deletePack(p: Pack) = p.dir.deleteRecursively()
}
