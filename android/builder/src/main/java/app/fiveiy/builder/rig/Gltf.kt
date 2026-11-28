package app.fiveiy.builder.rig

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Reads a glTF 2.0 model (.glb, or .gltf with its data inside it or beside it): meshes, the
 * skin (bones and how strongly each bone holds each vertex), materials and their pictures,
 * the node tree, and animations. glTF is the open standard most 3D tools export rigged models
 * to (Blender, Mixamo, Maya, 3ds Max, Unity, Unreal, Sketchfab…).
 */
class Gltf private constructor(val json: JSONObject, private val buffers: List<ByteArray>, private val sibling: (String) -> ByteArray?) {
    class Node(val name: String, val children: IntArray, val mesh: Int, val skin: Int, val t: FloatArray, val r: FloatArray, val s: FloatArray, val matrix: FloatArray?) {
        var parent = -1
        fun local(t2: FloatArray = t, r2: FloatArray = r, s2: FloatArray = s): FloatArray = matrix ?: M4.trs(t2, r2, s2)
    }
    class Skin(val joints: IntArray, val ibm: List<FloatArray>)
    class Prim(val pos: FloatArray, val nrm: FloatArray?, val uv: FloatArray?, val col: FloatArray?, val joints: IntArray?, val weights: FloatArray?, val idx: IntArray, val material: Int)
    class Material(val color: FloatArray, val texture: Int, val texCoord: Int, val cutoff: Float, val mask: Boolean, val name: String)
    class Channel(val node: Int, val path: String, val times: FloatArray, val values: FloatArray, val interp: String)
    class Anim(val name: String, val channels: List<Channel>) { val length get() = channels.maxOfOrNull { it.times.lastOrNull() ?: 0f } ?: 0f }

    val nodes: List<Node>
    val skins: List<Skin>
    val materials: List<Material>
    val anims: List<Anim>
    val credit: String

    init {
        val na = json.optJSONArray("nodes") ?: JSONArray()
        nodes = (0 until na.length()).map { i ->
            val o = na.getJSONObject(i)
            Node(o.optString("name", "node$i"), ints(o.optJSONArray("children")), o.optInt("mesh", -1), o.optInt("skin", -1),
                floats(o.optJSONArray("translation"), floatArrayOf(0f, 0f, 0f)), floats(o.optJSONArray("rotation"), floatArrayOf(0f, 0f, 0f, 1f)),
                floats(o.optJSONArray("scale"), floatArrayOf(1f, 1f, 1f)), o.optJSONArray("matrix")?.let { floats(it, M4.identity()) })
        }
        nodes.forEachIndexed { i, n -> n.children.forEach { c -> if (c in nodes.indices) nodes[c].parent = i } }
        val sa = json.optJSONArray("skins") ?: JSONArray()
        skins = (0 until sa.length()).map { i ->
            val o = sa.getJSONObject(i)
            val joints = ints(o.optJSONArray("joints"))
            val ibmData = if (o.has("inverseBindMatrices")) accessor(o.getInt("inverseBindMatrices")).first else null
            Skin(joints, joints.indices.map { k -> ibmData?.copyOfRange(k * 16, k * 16 + 16) ?: M4.identity() })
        }
        val ma = json.optJSONArray("materials") ?: JSONArray()
        materials = (0 until ma.length()).map { i ->
            val o = ma.getJSONObject(i)
            val pbr = o.optJSONObject("pbrMetallicRoughness") ?: JSONObject()
            val tex = pbr.optJSONObject("baseColorTexture")
            Material(floats(pbr.optJSONArray("baseColorFactor"), floatArrayOf(1f, 1f, 1f, 1f)), tex?.optInt("index", -1) ?: -1, tex?.optInt("texCoord", 0) ?: 0,
                o.optDouble("alphaCutoff", 0.5).toFloat(), o.optString("alphaMode", "OPAQUE") == "MASK", o.optString("name", "material$i"))
        }
        val aa = json.optJSONArray("animations") ?: JSONArray()
        anims = (0 until aa.length()).mapNotNull { i ->
            runCatching {
                val o = aa.getJSONObject(i)
                val samplers = o.getJSONArray("samplers")
                val ch = o.getJSONArray("channels")
                Anim(o.optString("name", "Move ${i + 1}"), (0 until ch.length()).mapNotNull { k ->
                    val c = ch.getJSONObject(k); val tg = c.getJSONObject("target")
                    val path = tg.optString("path"); val node = tg.optInt("node", -1)
                    if (node < 0 || path !in setOf("translation", "rotation", "scale")) return@mapNotNull null
                    val sm = samplers.getJSONObject(c.getInt("sampler"))
                    Channel(node, path, accessor(sm.getInt("input")).first, accessor(sm.getInt("output")).first, sm.optString("interpolation", "LINEAR"))
                })
            }.getOrNull()
        }
        val asset = json.optJSONObject("asset")
        credit = listOfNotNull(asset?.optString("copyright")?.takeIf { it.isNotBlank() }, asset?.optJSONObject("extras")?.optString("author")?.takeIf { it.isNotBlank() },
            asset?.optJSONObject("extras")?.optString("license")?.takeIf { it.isNotBlank() }).joinToString(" · ")
    }

    /** Extensions the model needs that can't be read here (e.g. Draco-compressed meshes). */
    val unsupported: List<String> get() {
        val req = json.optJSONArray("extensionsRequired") ?: return emptyList()
        val ok = setOf("KHR_materials_unlit", "KHR_texture_transform", "KHR_mesh_quantization", "KHR_materials_emissive_strength")
        return (0 until req.length()).map { req.getString(it) }.filter { it !in ok }
    }

    fun meshPrims(mesh: Int): List<Prim> {
        val m = json.getJSONArray("meshes").getJSONObject(mesh)
        val pa = m.getJSONArray("primitives")
        return (0 until pa.length()).mapNotNull { i ->
            val p = pa.getJSONObject(i)
            val mode = p.optInt("mode", 4)
            if (mode !in 4..6) return@mapNotNull null    // points and lines don't make a body
            val at = p.getJSONObject("attributes")
            if (!at.has("POSITION")) return@mapNotNull null
            val pos = accessor(at.getInt("POSITION")).first
            val n = pos.size / 3
            val raw = if (p.has("indices")) accessorInts(p.getInt("indices")) else IntArray(n) { it }
            val idx = when (mode) {
                5 -> IntArray(maxOf(0, raw.size - 2) * 3).also { o -> for (k in 0 until raw.size - 2) { val a = raw[k]; val b = raw[k + 1]; val c = raw[k + 2]; if (k % 2 == 0) { o[k * 3] = a; o[k * 3 + 1] = b; o[k * 3 + 2] = c } else { o[k * 3] = b; o[k * 3 + 1] = a; o[k * 3 + 2] = c } } }
                6 -> IntArray(maxOf(0, raw.size - 2) * 3).also { o -> for (k in 0 until raw.size - 2) { o[k * 3] = raw[0]; o[k * 3 + 1] = raw[k + 1]; o[k * 3 + 2] = raw[k + 2] } }
                else -> raw
            }
            val material = p.optInt("material", -1)
            val tc = materials.getOrNull(material)?.texCoord ?: 0
            Prim(pos, if (at.has("NORMAL")) accessor(at.getInt("NORMAL")).first else null,
                if (at.has("TEXCOORD_$tc")) accessor(at.getInt("TEXCOORD_$tc")).first else null,
                if (at.has("COLOR_0")) accessor(at.getInt("COLOR_0")).let { (d, c) -> if (c == 4) d else FloatArray(n * 4) { k -> if (k % 4 == 3) 1f else d[(k / 4) * 3 + k % 4] } } else null,
                if (at.has("JOINTS_0")) accessorInts(at.getInt("JOINTS_0")) else null,
                if (at.has("WEIGHTS_0")) accessor(at.getInt("WEIGHTS_0")).first else null,
                idx, material)
        }
    }

    /** The encoded picture (PNG or JPEG) behind texture `tex`. */
    fun textureBytes(tex: Int): ByteArray? = runCatching {
        val t = json.getJSONArray("textures").getJSONObject(tex)
        val src = t.optInt("source", -1).takeIf { it >= 0 } ?: t.optJSONObject("extensions")?.let { e -> e.keys().asSequence().firstNotNullOfOrNull { k -> e.getJSONObject(k).optInt("source", -1).takeIf { it >= 0 } } } ?: return null
        val im = json.getJSONArray("images").getJSONObject(src)
        if (im.has("bufferView")) view(im.getInt("bufferView")).let { (b, off, len, _) -> b.copyOfRange(off, off + len) }
        else uriBytes(im.getString("uri"))
    }.getOrNull()

    /** Node world matrices for a set of local matrices. */
    fun world(local: List<FloatArray>): List<FloatArray> {
        val out = arrayOfNulls<FloatArray>(nodes.size)
        fun w(i: Int, depth: Int): FloatArray {
            out[i]?.let { return it }
            val p = nodes[i].parent
            val m = if (p < 0 || depth > 256) local[i] else M4.mul(w(p, depth + 1), local[i])
            out[i] = m; return m
        }
        for (i in nodes.indices) w(i, 0)
        return out.map { it!! }
    }
    fun restWorld() = world(nodes.map { it.local() })

    /** Node local matrices at time `t` (seconds) in animation `a`. */
    fun posedLocal(a: Anim, t: Float): List<FloatArray> {
        val tt = nodes.map { it.t.copyOf() }; val rr = nodes.map { it.r.copyOf() }; val ss = nodes.map { it.s.copyOf() }
        for (c in a.channels) {
            if (c.node !in nodes.indices || nodes[c.node].matrix != null) continue
            val n = when (c.path) { "rotation" -> 4; else -> 3 }
            val cubic = c.interp == "CUBICSPLINE"
            val stride = if (cubic) n * 3 else n
            val base = if (cubic) n else 0
            val times = c.times
            if (times.isEmpty()) continue
            var k = times.indexOfLast { it <= t }.coerceAtLeast(0)
            if (k >= times.size - 1) k = times.size - 1
            val dst = when (c.path) { "rotation" -> rr[c.node]; "scale" -> ss[c.node]; else -> tt[c.node] }
            fun v(key: Int, j: Int) = c.values.getOrElse(key * stride + base + j) { 0f }
            if (k == times.size - 1 || c.interp == "STEP" || t <= times[0]) { for (j in 0 until n) dst[j] = v(if (t <= times[0]) 0 else k, j); continue }
            val f = ((t - times[k]) / (times[k + 1] - times[k]).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
            if (n == 4) {
                // the short way round, then normalised (close enough to slerp for frames this close)
                var dot = 0f; for (j in 0 until 4) dot += v(k, j) * v(k + 1, j)
                val sgn = if (dot < 0) -1f else 1f
                var len = 0f
                for (j in 0 until 4) { dst[j] = v(k, j) * (1 - f) + sgn * v(k + 1, j) * f; len += dst[j] * dst[j] }
                len = kotlin.math.sqrt(len).coerceAtLeast(1e-9f); for (j in 0 until 4) dst[j] /= len
            } else for (j in 0 until n) dst[j] = v(k, j) * (1 - f) + v(k + 1, j) * f
        }
        return nodes.indices.map { nodes[it].local(tt[it], rr[it], ss[it]) }
    }

    // ------------------------------------------------------------------ accessors

    private data class View(val buf: ByteArray, val off: Int, val len: Int, val stride: Int)
    private fun view(i: Int): View {
        val v = json.getJSONArray("bufferViews").getJSONObject(i)
        return View(buffers[v.optInt("buffer", 0)], v.optInt("byteOffset", 0), v.getInt("byteLength"), v.optInt("byteStride", 0))
    }

    /** An accessor's numbers as floats (normalised integers become 0…1), and how many per element. */
    fun accessor(i: Int, asInts: Boolean = false): Pair<FloatArray, Int> {
        val a = json.getJSONArray("accessors").getJSONObject(i)
        val n = comps(a.getString("type")); val count = a.getInt("count"); val ct = a.getInt("componentType")
        val norm = !asInts && a.optBoolean("normalized", false)
        val out = FloatArray(count * n)
        if (a.has("bufferView")) {
            val v = view(a.getInt("bufferView"))
            val size = csize(ct)
            val stride = if (v.stride > 0) v.stride else size * n
            val bb = ByteBuffer.wrap(v.buf).order(ByteOrder.LITTLE_ENDIAN)
            val start = v.off + a.optInt("byteOffset", 0)
            for (e in 0 until count) for (c in 0 until n) {
                val p = start + e * stride + c * size
                out[e * n + c] = when (ct) {
                    5126 -> bb.getFloat(p)
                    5120 -> bb.get(p).toFloat().let { if (norm) maxOf(it / 127f, -1f) else it }
                    5121 -> (bb.get(p).toInt() and 255).toFloat().let { if (norm) it / 255f else it }
                    5122 -> bb.getShort(p).toFloat().let { if (norm) maxOf(it / 32767f, -1f) else it }
                    5123 -> (bb.getShort(p).toInt() and 0xFFFF).toFloat().let { if (norm) it / 65535f else it }
                    5125 -> (bb.getInt(p).toLong() and 0xFFFFFFFFL).toFloat()
                    else -> 0f
                }
            }
        }
        a.optJSONObject("sparse")?.let { sp ->
            // a few elements replaced (used for morph targets mostly, sometimes for positions)
            val cnt = sp.getInt("count")
            val ix = sp.getJSONObject("indices"); val vx = sp.getJSONObject("values")
            val iv = view(ix.getInt("bufferView")); val vv = view(vx.getInt("bufferView"))
            val ib = ByteBuffer.wrap(iv.buf).order(ByteOrder.LITTLE_ENDIAN); val vb = ByteBuffer.wrap(vv.buf).order(ByteOrder.LITTLE_ENDIAN)
            val ict = ix.getInt("componentType"); val isz = csize(ict)
            for (k in 0 until cnt) {
                val ip = iv.off + ix.optInt("byteOffset", 0) + k * isz
                val e = when (ict) { 5121 -> ib.get(ip).toInt() and 255; 5123 -> ib.getShort(ip).toInt() and 0xFFFF; else -> ib.getInt(ip) }
                for (c in 0 until n) if (e in 0 until count) out[e * n + c] = vb.getFloat(vv.off + vx.optInt("byteOffset", 0) + (k * n + c) * 4)
            }
        }
        return out to n
    }
    fun accessorInts(i: Int): IntArray { val (f, _) = accessor(i, asInts = true); return IntArray(f.size) { f[it].toInt() } }

    private fun uriBytes(uri: String): ByteArray? = if (uri.startsWith("data:")) java.util.Base64.getDecoder().decode(uri.substringAfter(",")) else sibling(java.net.URLDecoder.decode(uri, "UTF-8"))

    companion object {
        private fun comps(t: String) = when (t) { "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; "MAT2" -> 4; "MAT3" -> 9; "MAT4" -> 16; else -> 1 }
        private fun csize(ct: Int) = when (ct) { 5120, 5121 -> 1; 5122, 5123 -> 2; else -> 4 }
        private fun ints(a: JSONArray?) = if (a == null) IntArray(0) else IntArray(a.length()) { a.getInt(it) }
        private fun floats(a: JSONArray?, def: FloatArray) = if (a == null || a.length() < def.size) def else FloatArray(def.size) { a.getDouble(it).toFloat() }

        /**
         * Reads a .glb (binary) or .gltf (text) file. `sibling` fetches a file next to it by name
         * (for a .gltf whose data or pictures are separate files).
         */
        fun read(bytes: ByteArray, sibling: (String) -> ByteArray? = { null }): Gltf {
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val json: JSONObject; var bin: ByteArray? = null
            if (bytes.size >= 12 && bb.getInt(0) == 0x46546C67) {
                // glb: header, then a JSON chunk and a BIN chunk
                var p = 12
                var js: String? = null
                while (p + 8 <= bytes.size) {
                    val len = bb.getInt(p); val type = bb.getInt(p + 4)
                    val start = p + 8
                    if (start + len > bytes.size) break
                    when (type) { 0x4E4F534A -> js = String(bytes, start, len, Charsets.UTF_8); 0x004E4942 -> bin = bytes.copyOfRange(start, start + len) }
                    p = start + len + ((4 - len % 4) % 4)
                }
                json = JSONObject(js ?: throw IllegalArgumentException("the .glb has no description inside"))
            } else {
                val text = String(bytes, Charsets.UTF_8).trimStart('﻿')
                if (!text.trimStart().startsWith("{")) throw IllegalArgumentException("not a glTF model (.glb or .gltf)")
                json = JSONObject(text)
            }
            val ver = json.optJSONObject("asset")?.optString("version") ?: ""
            if (!ver.startsWith("2")) throw IllegalArgumentException("this is glTF $ver; only glTF 2.0 can be read (re-export it as glTF 2.0)")
            val ba = json.optJSONArray("buffers") ?: JSONArray()
            val buffers = (0 until ba.length()).map { i ->
                val b = ba.getJSONObject(i)
                val uri = b.optString("uri", "")
                when {
                    uri.isEmpty() -> bin ?: ByteArray(0)
                    uri.startsWith("data:") -> java.util.Base64.getDecoder().decode(uri.substringAfter(","))
                    else -> sibling(java.net.URLDecoder.decode(uri, "UTF-8")) ?: throw IllegalArgumentException("the model's data file \"$uri\" isn't beside it")
                }
            }
            return Gltf(json, buffers, sibling)
        }
    }
}

/** 4×4 matrices as glTF stores them: 16 floats, column by column. */
object M4 {
    fun identity() = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
    fun trs(t: FloatArray, q: FloatArray, s: FloatArray): FloatArray {
        val x = q[0]; val y = q[1]; val z = q[2]; val w = q[3]
        val r = floatArrayOf(
            1 - 2 * (y * y + z * z), 2 * (x * y + z * w), 2 * (x * z - y * w),
            2 * (x * y - z * w), 1 - 2 * (x * x + z * z), 2 * (y * z + x * w),
            2 * (x * z + y * w), 2 * (y * z - x * w), 1 - 2 * (x * x + y * y))
        return floatArrayOf(r[0] * s[0], r[1] * s[0], r[2] * s[0], 0f, r[3] * s[1], r[4] * s[1], r[5] * s[1], 0f, r[6] * s[2], r[7] * s[2], r[8] * s[2], 0f, t[0], t[1], t[2], 1f)
    }
    fun mul(a: FloatArray, b: FloatArray): FloatArray {
        val o = FloatArray(16)
        for (c in 0 until 4) for (r in 0 until 4) { var s = 0f; for (k in 0 until 4) s += a[k * 4 + r] * b[c * 4 + k]; o[c * 4 + r] = s }
        return o
    }
    fun point(m: FloatArray, x: Float, y: Float, z: Float) = floatArrayOf(m[0] * x + m[4] * y + m[8] * z + m[12], m[1] * x + m[5] * y + m[9] * z + m[13], m[2] * x + m[6] * y + m[10] * z + m[14])
    fun dir(m: FloatArray, x: Float, y: Float, z: Float) = floatArrayOf(m[0] * x + m[4] * y + m[8] * z, m[1] * x + m[5] * y + m[9] * z, m[2] * x + m[6] * y + m[10] * z)
    /** The rotation inside a matrix, with any scale taken out, as a row-major 3×3. */
    fun rotation(m: FloatArray): FloatArray {
        val sx = len(m[0], m[1], m[2]).coerceAtLeast(1e-9f); val sy = len(m[4], m[5], m[6]).coerceAtLeast(1e-9f); val sz = len(m[8], m[9], m[10]).coerceAtLeast(1e-9f)
        return floatArrayOf(m[0] / sx, m[4] / sy, m[8] / sz, m[1] / sx, m[5] / sy, m[9] / sz, m[2] / sx, m[6] / sy, m[10] / sz)
    }
    private fun len(a: Float, b: Float, c: Float) = kotlin.math.sqrt(a * a + b * b + c * c)
    fun inverse(m: FloatArray): FloatArray {
        val inv = FloatArray(16)
        inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10]
        inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10]
        inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9]
        inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9]
        inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10]
        inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10]
        inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9]
        inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9]
        inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6]
        inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6]
        inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5]
        inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5]
        inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6]
        inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6]
        inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5]
        inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5]
        var det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12]
        if (kotlin.math.abs(det) < 1e-20f) return identity()
        det = 1f / det
        for (i in 0 until 16) inv[i] *= det
        return inv
    }
}
