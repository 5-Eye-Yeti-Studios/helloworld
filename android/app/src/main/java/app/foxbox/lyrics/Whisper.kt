package app.foxbox.lyrics

import app.foxbox.Studio
import app.foxbox.score.Lyrics
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/**
 * Hearing the words in a sung take, on the phone: whisper.cpp (MIT), built into the app, with a voice model the
 * player downloads once (Whisper's weights are MIT too). Nothing is sent anywhere: the audio stays on the phone.
 */
object Whisper {
    /** whisper.cpp's own model files (English), the same ones 5IY Pocket uses, checked by SHA-256 when downloaded. */
    enum class Model(val id: String, val label: String, val bytes: Long, val sha256: String) {
        BASE("base.en-q5_1", "Quick (60 MB)", 59_721_011L, "4baf70dd0d7c4247ba2b81fafd9c01005ac77c2f9ef064e00dcf195d0e2fdd2f"),
        SMALL("small.en-q5_1", "Best (190 MB, slower)", 190_098_681L, "bfdff4894dcb76bbf647d56263ea2a96645423f1669176f4844a1bf8e478ad30");
        val url get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-$id.bin"
    }

    /** Built for this phone? (64-bit phones only.) */
    val available: Boolean by lazy { runCatching { System.loadLibrary("foxbox_whisper"); true }.getOrDefault(false) }

    @JvmStatic private external fun nativeInit(path: String): Long
    @JvmStatic private external fun nativeFree(ctx: Long)
    @JvmStatic private external fun nativeCancel()
    @JvmStatic private external fun nativeTranscribe(ctx: Long, pcm: FloatArray, lang: String, threads: Int, progress: ((Int) -> Unit)?): ByteArray
    @JvmStatic private external fun nativeDetect(ctx: Long, pcm: FloatArray, threads: Int): String

    private fun dir() = File(Studio.app.filesDir, "whisper").apply { mkdirs() }
    fun file(m: Model) = File(dir(), "ggml-${m.id}.bin")
    fun installed(m: Model) = file(m).let { it.isFile && it.length() == m.bytes && magicOk(it) }
    fun installedModels() = Model.values().filter { installed(it) }
    fun remove(m: Model) { file(m).delete(); File(dir(), "ggml-${m.id}.bin.part").delete() }

    private fun magicOk(f: File) = runCatching {
        RandomAccessFile(f, "r").use { r -> val b = ByteArray(4); r.readFully(b); b[0] == 0x6c.toByte() && b[1] == 0x6d.toByte() && b[2] == 0x67.toByte() && b[3] == 0x67.toByte() }
    }.getOrDefault(false)

    @Volatile private var stopDownload = false
    fun cancelDownload() { stopDownload = true }

    /** Fetch [m] (resuming a broken download). [progress] gets 0..1. Returns null, or why it failed. */
    fun download(m: Model, progress: (Float) -> Unit): String? {
        stopDownload = false
        val part = File(dir(), "ggml-${m.id}.bin.part")
        var url = URL(m.url)
        try {
            var redirects = 0
            while (true) {
                val have = if (part.isFile) part.length() else 0L
                val c = url.openConnection() as HttpURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = 15000; c.readTimeout = 30000
                c.setRequestProperty("User-Agent", "5EyeYeti")
                if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: return "The download went nowhere."
                    c.disconnect(); url = URL(url, loc)
                    if (++redirects > 8) return "The download went round in circles."
                    continue
                }
                if (code == 416 && have > 0) { part.delete(); c.disconnect(); continue }
                if (code != 200 && code != 206) return "The server said $code."
                val append = code == 206
                val total = (if (append) have else 0L) + c.contentLengthLong.coerceAtLeast(0L)
                var got = if (append) have else 0L
                c.inputStream.use { input ->
                    java.io.FileOutputStream(part, append).use { out ->
                        val buf = ByteArray(1 shl 16)
                        var last = 0L
                        while (true) {
                            if (stopDownload) return "Stopped."
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); got += n
                            if (total > 0 && got - last > (1 shl 20)) { last = got; progress((got.toDouble() / total).toFloat()) }
                        }
                    }
                }
                if (total > 0 && got < total) return "The download was cut short. Try again to carry on from where it stopped."
                if (part.length() != m.bytes || !magicOk(part) || sha256(part) != m.sha256) { part.delete(); return "The download came out wrong (its check didn't match). Try again." }
                val f = file(m); f.delete()
                if (!part.renameTo(f)) return "Couldn't save the model."
                progress(1f)
                return null
            }
        } catch (e: Exception) {
            return "No connection (${e.javaClass.simpleName}). Try again on Wi-Fi: it carries on from where it stopped."
        }
    }

    private fun sha256(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered(1 shl 16).use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private var ctx = 0L
    private var ctxModel: Model? = null

    fun cancel() { if (available) nativeCancel() }

    /**
     * The words in [pcm] (at [rate] Hz), each with its time in ms from the start. The models are English ones;
     * [lang] "auto" lets a multilingual model work the language out. Slow: call off the main thread. Null if it couldn't run.
     */
    @Synchronized
    fun hear(m: Model, pcm: FloatArray, rate: Int, lang: String = "en", progress: ((Int) -> Unit)? = null): List<Lyrics.Heard>? {
        if (!available || !installed(m)) return null
        if (ctxModel != m) { if (ctx != 0L) nativeFree(ctx); ctx = nativeInit(file(m).path); ctxModel = if (ctx != 0L) m else null }
        if (ctx == 0L) return null
        val x = Takes.resample(pcm, rate, 16000)
        // a touch of level: quiet takes are heard better brought up to a steady peak
        var pk = 0f; for (v in x) pk = maxOf(pk, Math.abs(v))
        if (pk in 1e-4f..0.5f) { val g = 0.5f / pk; for (i in x.indices) x[i] *= g }
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val language = if (lang == "auto" && !m.id.contains(".en")) nativeDetect(ctx, x, threads) else if (m.id.contains(".en")) "en" else lang
        val txt = String(nativeTranscribe(ctx, x, language, threads, progress), Charsets.UTF_8)
        return txt.lineSequence().mapNotNull { l ->
            val f = l.split('\t'); if (f.size < 3) return@mapNotNull null
            val a = f[0].toDoubleOrNull() ?: return@mapNotNull null; val b = f[1].toDoubleOrNull() ?: return@mapNotNull null
            Lyrics.Heard(a, b, f[2])
        }.toList()
    }

    /** Let the model's memory go (when leaving the Songbook). */
    @Synchronized
    fun release() { if (ctx != 0L) nativeFree(ctx); ctx = 0L; ctxModel = null }
}
