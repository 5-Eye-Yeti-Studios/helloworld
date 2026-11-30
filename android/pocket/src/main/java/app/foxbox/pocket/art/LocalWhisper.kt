package app.foxbox.pocket.art

import android.content.Context
import android.net.Uri
import app.foxbox.rig.face.Word
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Whisper on the phone itself (whisper.cpp built into Pocket): no Termux, no server, nothing leaves the
 * phone. It needs a whisper.cpp model file (`ggml-….bin`): downloaded here once, or one you already have
 * (the Whisper small that SketchSolve uses is `ggml-small.en-q5_1.bin`), chosen from the phone.
 */
object LocalWhisper {
    class Model(val id: String, val name: String, val file: String, val url: String, val bytes: Long, val sha256: String, val note: String)
    /** Models to download (whisper.cpp's own, from its page on Hugging Face). */
    val MODELS = listOf(
        Model("small.en", "Whisper small (English)", "ggml-small.en-q5_1.bin", "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small.en-q5_1.bin",
            190_098_681L, "bfdff4894dcb76bbf647d56263ea2a96645423f1669176f4844a1bf8e478ad30", "the most accurate here; a few seconds a sentence"),
        Model("base.en", "Whisper base (English)", "ggml-base.en-q5_1.bin", "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.en-q5_1.bin",
            59_721_011L, "4baf70dd0d7c4247ba2b81fafd9c01005ac77c2f9ef064e00dcf195d0e2fdd2f", "smaller and quicker; fine in a quiet room"),
    )

    @JvmStatic private external fun nativeInit(path: String): Long
    @JvmStatic private external fun nativeEnglishOnly(handle: Long): Boolean
    @JvmStatic private external fun nativeWords(handle: Long, audio: FloatArray, language: String, threads: Int): String
    @JvmStatic private external fun nativeFree(handle: Long)

    private var lib: Boolean? = null
    /** Whether whisper.cpp is in this copy of Pocket (and works on this phone). */
    @Synchronized fun available(): Boolean = lib ?: runCatching { System.loadLibrary("pocket_whisper") }.isSuccess.also { lib = it }

    fun dir(ctx: Context) = File(ctx.filesDir, "whisper").apply { mkdirs() }
    /** The model in use (the one chosen last), or null. */
    fun model(ctx: Context): File? {
        val chosen = ctx.getSharedPreferences("pocket", 0).getString("whisperModel", null)?.let { File(dir(ctx), it) }?.takeIf { it.isFile && it.length() > 1_000_000 }
        return chosen ?: dir(ctx).listFiles()?.filter { it.isFile && it.name.endsWith(".bin") && it.length() > 1_000_000 }?.maxByOrNull { it.lastModified() }
    }
    fun ready(ctx: Context) = available() && model(ctx) != null
    private fun choose(ctx: Context, f: File) { ctx.getSharedPreferences("pocket", 0).edit().putString("whisperModel", f.name).apply(); drop() }

    private var handle = 0L; private var handlePath = ""
    @Synchronized private fun drop() { if (handle != 0L) { runCatching { nativeFree(handle) }; handle = 0L; handlePath = "" } }

    /** The words in a take, with their times, heard on the phone; throws if there's no model or it can't be read. */
    @Synchronized fun transcribe(ctx: Context, pcm: ShortArray, rate: Int): Whisper.Heard {
        if (!available()) throw IllegalStateException("Whisper isn't built into this copy of Pocket")
        val m = model(ctx) ?: throw IllegalStateException("No Whisper model yet: download one, or choose the ggml-….bin you have (Whisper on this phone…)")
        if (handle == 0L || handlePath != m.path) {
            drop()
            handle = nativeInit(m.path)
            if (handle == 0L) throw IllegalStateException("${m.name} couldn't be read as a Whisper model: it needs to be a whisper.cpp model (ggml-….bin)")
            handlePath = m.path
        }
        val p16 = Voice.resample(pcm, rate, 16000)
        val f = FloatArray(p16.size) { p16[it] / 32768f }
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val raw = nativeWords(handle, f, if (nativeEnglishOnly(handle)) "en" else "auto", threads)
        val words = ArrayList<Word>()
        for (line in raw.lineSequence()) {
            val p = line.split('\t', limit = 3); if (p.size < 3) continue
            val w = p[2].trim()
            // sound tags ([BLANK_AUDIO], (laughs)) aren't words
            if (w.isEmpty() || (w.startsWith("[") && w.endsWith("]")) || (w.startsWith("(") && w.endsWith(")"))) continue
            val t0 = (p[0].toLongOrNull() ?: continue) / 100f; val t1 = (p[1].toLongOrNull() ?: continue) / 100f
            // a piece with no space before it (a comma, the 't of don't) belongs to the word before
            if (words.isNotEmpty() && !p[2].startsWith(" ")) {
                val last = words.removeAt(words.size - 1); words += Word(last.text + w, last.start, maxOf(last.end, t1)); continue
            }
            words += Word(w, t0, maxOf(t1, t0 + 0.05f))
        }
        return Whisper.Heard(words, words.joinToString(" ") { it.text }, "on this phone, ${m.name}")
    }

    /** Whether a file starts like a whisper.cpp model (its "ggml" mark). */
    private fun looksLikeModel(head: ByteArray) = head.size >= 4 && head[0] == 0x6c.toByte() && head[1] == 0x6d.toByte() && head[2] == 0x67.toByte() && head[3] == 0x67.toByte()

    /**
     * A model file chosen on the phone, copied in (models in another app's own folder can't be reached: copy it
     * to Downloads first, or download it here). `progress` hears the fraction done.
     */
    fun bringIn(ctx: Context, uri: Uri, name: String, progress: (Float) -> Unit): File {
        val res = ctx.contentResolver
        val size = runCatching { res.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else -1L } }.getOrNull() ?: -1L
        val safe = name.replace(Regex("[^A-Za-z0-9._-]+"), "_").let { if (it.endsWith(".bin")) it else "$it.bin" }
        val tmp = File(dir(ctx), "$safe.part"); val out = File(dir(ctx), safe)
        res.openInputStream(uri)?.use { inp ->
            val head = ByteArray(4); val got = inp.read(head)
            if (got < 4 || !looksLikeModel(head)) throw IllegalArgumentException("That isn't a whisper.cpp model. It needs to be a ggml-….bin file (like ggml-small.en-q5_1.bin), not a .pt, .safetensors, .onnx or .tflite one.")
            tmp.outputStream().use { o ->
                o.write(head, 0, got)
                val buf = ByteArray(1 shl 16); var done = got.toLong()
                while (true) { val n = inp.read(buf); if (n < 0) break; o.write(buf, 0, n); done += n; if (size > 0) progress(done.toFloat() / size) }
            }
        } ?: throw IllegalStateException("Couldn't open that file")
        out.delete(); tmp.renameTo(out); choose(ctx, out)
        return out
    }

    /** Downloads a model (picking up where it left off), checks it, and uses it. `progress` hears the fraction done. */
    fun download(ctx: Context, m: Model, progress: (Float) -> Unit): File {
        val out = File(dir(ctx), m.file); val tmp = File(dir(ctx), m.file + ".part")
        if (!(out.isFile && out.length() == m.bytes)) {
            var have = if (tmp.isFile) tmp.length() else 0L
            if (have > m.bytes) { tmp.delete(); have = 0L }
            val c = URL(m.url).openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 60000; c.instanceFollowRedirects = true
            if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
            val code = c.responseCode
            if (code !in listOf(200, 206)) throw IllegalStateException("The download was refused ($code)")
            if (code == 200) have = 0L
            c.inputStream.use { inp ->
                java.io.FileOutputStream(tmp, have > 0).use { o ->
                    val buf = ByteArray(1 shl 16); var done = have
                    while (true) { val n = inp.read(buf); if (n < 0) break; o.write(buf, 0, n); done += n; progress(done.toFloat() / m.bytes) }
                }
            }
            val md = MessageDigest.getInstance("SHA-256")
            tmp.inputStream().use { inp -> val buf = ByteArray(1 shl 16); while (true) { val n = inp.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (hex != m.sha256) { tmp.delete(); throw IllegalStateException("The download came out wrong (its check didn't match): try again") }
            out.delete(); tmp.renameTo(out)
        }
        choose(ctx, out)
        return out
    }

    /** Takes a model off the phone. */
    fun remove(ctx: Context, f: File) { if (f.path == handlePath) drop(); f.delete() }
    fun models(ctx: Context): List<File> = dir(ctx).listFiles()?.filter { it.isFile && it.name.endsWith(".bin") }?.sortedBy { it.name } ?: emptyList()
    fun use(ctx: Context, f: File) = choose(ctx, f)
}
