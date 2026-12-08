package app.foxbox.data

import android.content.Context
import android.net.Uri
import app.foxbox.audio.Wavetables
import java.io.File

/**
 * Bumble's imported wavetables: eight slots kept on the device (the WAV as it came, and its name), loaded at start.
 * A sound that uses "User 3" plays whatever table is in slot 3 on this device.
 */
object WavetableStore {
    private lateinit var dir: File

    fun init(c: Context) {
        dir = File(c.filesDir, "wavetables").apply { mkdirs() }
        Thread {
            for (slot in 0 until Wavetables.USER_SLOTS) {
                val f = File(dir, "slot$slot.wav"); if (!f.exists()) continue
                val name = File(dir, "slot$slot.txt").takeIf { it.exists() }?.readText()?.trim().orEmpty().ifEmpty { "User ${slot + 1}" }
                runCatching { Wavetables.setUser(slot, Wavetables.fromWav(name, f.readBytes())) }
            }
        }.start()
    }

    /** Reads a WAV into a slot (a worker thread): returns its name, or throws with what's wrong. */
    fun import(c: Context, uri: Uri, name: String, slot: Int): String {
        val bytes = c.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalArgumentException("couldn't open it")
        if (bytes.size > 16 * 1024 * 1024) throw IllegalArgumentException("too big for a wavetable")
        val clean = name.substringBeforeLast('.').trim().take(14).ifEmpty { "Table ${slot + 1}" }
        val t = Wavetables.fromWav(clean, bytes)
        File(dir, "slot$slot.wav").writeBytes(bytes); File(dir, "slot$slot.txt").writeText(clean)
        Wavetables.setUser(slot, t)
        return "$clean (${t.frames} frame" + (if (t.frames == 1) ")" else "s)")
    }

    fun clear(slot: Int) {
        File(dir, "slot$slot.wav").delete(); File(dir, "slot$slot.txt").delete()
        Wavetables.setUser(slot, null)
    }
}
