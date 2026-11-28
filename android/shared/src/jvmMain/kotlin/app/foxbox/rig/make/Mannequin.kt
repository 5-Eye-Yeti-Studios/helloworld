package app.foxbox.rig.make

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The wooden artist's mannequin that comes with the 5IY apps: an original figure made of
 * ellipsoids, 1.75 m tall, standing in a T-pose and facing front, with a skeleton of 17 bones.
 * It's built here as an ordinary rigged glTF model, so it goes through the same 3D → 2D rig
 * maker as any model you bring in: pose it to plan a drawing, or use it to try things out.
 */
object Mannequin {
    private class B(val name: String, val parent: Int, val head: FloatArray)
    private class Egg(val bone: Int, val a: FloatArray, val b: FloatArray, val r: FloatArray, val color: Int)

    private const val WOOD = 0xFFD9B07A.toInt()
    private const val JOINT = 0xFFB7865A.toInt()
    private const val DARK = 0xFF8A5E3A.toInt()

    /** The mannequin as a .glb file. */
    fun glb(): ByteArray {
        val bones = ArrayList<B>()
        fun bone(n: String, p: Int, x: Float, y: Float, z: Float): Int { bones += B(n, p, floatArrayOf(x, y, z)); return bones.size - 1 }
        val hips = bone("Hips", -1, 0f, 0.96f, 0f)
        val spine = bone("Spine", hips, 0f, 1.08f, 0f)
        val chest = bone("Chest", spine, 0f, 1.26f, 0f)
        val neck = bone("Neck", chest, 0f, 1.47f, 0f)
        val head = bone("Head", neck, 0f, 1.55f, 0f)
        val bonesBySide = HashMap<String, Int>()
        for ((side, s) in listOf("Left" to 1f, "Right" to -1f)) {
            val ua = bone("${side}UpperArm", chest, 0.19f * s, 1.42f, 0f)
            val fa = bone("${side}ForeArm", ua, 0.46f * s, 1.42f, 0f)
            bonesBySide["${side}Hand"] = bone("${side}Hand", fa, 0.71f * s, 1.42f, 0f)
            val th = bone("${side}UpLeg", hips, 0.10f * s, 0.92f, 0f)
            val sh = bone("${side}Leg", th, 0.10f * s, 0.51f, 0f)
            bonesBySide["${side}Foot"] = bone("${side}Foot", sh, 0.10f * s, 0.09f, 0f)
            bonesBySide["${side}UpperArm"] = ua; bonesBySide["${side}ForeArm"] = fa; bonesBySide["${side}UpLeg"] = th; bonesBySide["${side}Leg"] = sh
        }
        fun h(i: Int) = bones[i].head
        val eggs = ArrayList<Egg>()
        fun egg(b: Int, a: FloatArray, bb: FloatArray, r: FloatArray, c: Int = WOOD) { eggs += Egg(b, a, bb, r, c) }
        fun ball(b: Int, p: FloatArray, r: Float, c: Int = JOINT) = egg(b, p, p, floatArrayOf(r, r, r), c)
        fun v(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)
        // the body: pelvis, belly, chest, neck and head (with a nose, so you can see which way it faces)
        egg(hips, v(0f, 0.86f, 0f), v(0f, 1.04f, 0f), v(0.16f, 0f, 0.11f))
        egg(spine, v(0f, 1.05f, 0f), v(0f, 1.22f, 0f), v(0.13f, 0f, 0.10f))
        egg(chest, v(0f, 1.20f, 0f), v(0f, 1.45f, 0f), v(0.19f, 0f, 0.12f))
        ball(spine, v(0f, 1.06f, 0f), 0.09f)
        egg(neck, v(0f, 1.44f, 0f), v(0f, 1.56f, 0f), v(0.045f, 0f, 0.045f))
        egg(head, v(0f, 1.56f, 0.01f), v(0f, 1.76f, 0.01f), v(0.095f, 0f, 0.105f))
        egg(head, v(0f, 1.645f, 0.10f), v(0f, 1.665f, 0.115f), v(0.018f, 0f, 0.02f), DARK)
        for (side in listOf("Left", "Right")) {
            val ua = bonesBySide["${side}UpperArm"]!!; val fa = bonesBySide["${side}ForeArm"]!!; val hd = bonesBySide["${side}Hand"]!!
            val th = bonesBySide["${side}UpLeg"]!!; val sh = bonesBySide["${side}Leg"]!!; val ft = bonesBySide["${side}Foot"]!!
            val s = if (side == "Left") 1f else -1f
            ball(ua, h(ua), 0.06f)
            egg(ua, h(ua), h(fa), v(0.048f, 0f, 0.048f))
            ball(fa, h(fa), 0.045f)
            egg(fa, h(fa), h(hd), v(0.04f, 0f, 0.04f))
            ball(hd, h(hd), 0.035f)
            egg(hd, h(hd), v(h(hd)[0] + 0.15f * s, 1.42f, 0f), v(0.022f, 0f, 0.045f))
            ball(th, h(th), 0.075f)
            egg(th, h(th), h(sh), v(0.075f, 0f, 0.075f))
            ball(sh, h(sh), 0.058f)
            egg(sh, h(sh), h(ft), v(0.058f, 0f, 0.058f))
            ball(ft, h(ft), 0.045f)
            egg(ft, v(h(ft)[0], 0.04f, -0.03f), v(h(ft)[0], 0.04f, 0.16f), v(0.045f, 0.035f, 0f))
        }
        return write(bones, eggs)
    }

    /** One egg: an ellipsoid stretched from a to b (r = its radius across; a ball if a == b). */
    private fun mesh(e: Egg, pos: ArrayList<Float>, nrm: ArrayList<Float>, col: ArrayList<Float>, jnt: ArrayList<Int>, idx: ArrayList<Int>) {
        val cx = (e.a[0] + e.b[0]) / 2; val cy = (e.a[1] + e.b[1]) / 2; val cz = (e.a[2] + e.b[2]) / 2
        var ax = e.b[0] - e.a[0]; var ay = e.b[1] - e.a[1]; var az = e.b[2] - e.a[2]
        val len = sqrt(ax * ax + ay * ay + az * az)
        // its own axes: along (a → b) and two across
        val along: Float; val r1: Float; val r2: Float
        if (len < 1e-6f) { ax = 0f; ay = 1f; az = 0f; along = e.r[0]; r1 = e.r[1].takeIf { it > 0 } ?: e.r[0]; r2 = e.r[2].takeIf { it > 0 } ?: e.r[0] }
        else { ax /= len; ay /= len; az /= len; along = len / 2 + minOf(e.r[0], if (e.r[2] > 0) e.r[2] else e.r[0]) * 0.6f; r1 = e.r[0]; r2 = if (e.r[2] > 0) e.r[2] else e.r[1] }
        // a side axis: x unless the egg lies along x, then z
        var sx = 1f; var sy = 0f; var sz = 0f
        if (kotlin.math.abs(ax) > 0.9f) { sx = 0f; sz = 1f }
        val d = sx * ax + sy * ay + sz * az; sx -= d * ax; sy -= d * ay; sz -= d * az
        val sl = sqrt(sx * sx + sy * sy + sz * sz); sx /= sl; sy /= sl; sz /= sl
        val tx = ay * sz - az * sy; val ty = az * sx - ax * sz; val tz = ax * sy - ay * sx
        // which radius goes on the side axis (x) and which on the third (z for upright eggs)
        val rs = r1; val rt = r2
        val rings = 10; val segs = 14
        val base = pos.size / 3
        val c = e.color
        for (i in 0..rings) {
            val th = PI * i / rings
            val ca = cos(th).toFloat(); val sa = sin(th).toFloat()
            for (j in 0..segs) {
                val ph = 2 * PI * j / segs
                val cp = cos(ph).toFloat(); val sp = sin(ph).toFloat()
                // a point on a unit sphere in the egg's axes, then stretched
                val ux = sa * cp; val uz = sa * sp; val uy = ca
                pos += cx + ax * uy * along + sx * ux * rs + tx * uz * rt
                pos += cy + ay * uy * along + sy * ux * rs + ty * uz * rt
                pos += cz + az * uy * along + sz * ux * rs + tz * uz * rt
                // the normal of an ellipsoid: divide by the radii
                var nx = ax * uy / along + sx * ux / rs + tx * uz / rt
                var ny = ay * uy / along + sy * ux / rs + ty * uz / rt
                var nz = az * uy / along + sz * ux / rs + tz * uz / rt
                val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-9f); nx /= nl; ny /= nl; nz /= nl
                nrm += nx; nrm += ny; nrm += nz
                col += ((c shr 16) and 255) / 255f; col += ((c shr 8) and 255) / 255f; col += (c and 255) / 255f; col += 1f
                jnt += e.bone
            }
        }
        for (i in 0 until rings) for (j in 0 until segs) {
            val a = base + i * (segs + 1) + j; val b = a + segs + 1
            idx += a; idx += b; idx += a + 1
            idx += a + 1; idx += b; idx += b + 1
        }
    }

    private fun write(bones: List<B>, eggs: List<Egg>): ByteArray {
        val pos = ArrayList<Float>(); val nrm = ArrayList<Float>(); val col = ArrayList<Float>(); val jnt = ArrayList<Int>(); val idx = ArrayList<Int>()
        for (e in eggs) mesh(e, pos, nrm, col, jnt, idx)
        val n = pos.size / 3
        // the binary part: positions, normals, colours, joints, weights, indices, inverse bind matrices
        val bin = ByteArrayOutputStream()
        val views = JSONArray(); val accessors = JSONArray()
        fun add(bytes: ByteArray, target: Int?): Int {
            while (bin.size() % 4 != 0) bin.write(0)
            val off = bin.size(); bin.write(bytes)
            views.put(JSONObject().put("buffer", 0).put("byteOffset", off).put("byteLength", bytes.size).also { if (target != null) it.put("target", target) })
            return views.length() - 1
        }
        fun floats(list: List<Float>): ByteArray { val b = ByteBuffer.allocate(list.size * 4).order(ByteOrder.LITTLE_ENDIAN); list.forEach { b.putFloat(it) }; return b.array() }
        fun acc(view: Int, ct: Int, count: Int, type: String, extra: (JSONObject) -> Unit = {}): Int {
            accessors.put(JSONObject().put("bufferView", view).put("componentType", ct).put("count", count).put("type", type).also(extra)); return accessors.length() - 1
        }
        var mn = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE); var mx = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (i in 0 until n) for (k in 0 until 3) { mn[k] = minOf(mn[k], pos[i * 3 + k]); mx[k] = maxOf(mx[k], pos[i * 3 + k]) }
        val aPos = acc(add(floats(pos), 34962), 5126, n, "VEC3") { it.put("min", JSONArray(mn.map { v -> v.toDouble() })).put("max", JSONArray(mx.map { v -> v.toDouble() })) }
        val aNrm = acc(add(floats(nrm), 34962), 5126, n, "VEC3")
        val aCol = acc(add(floats(col), 34962), 5126, n, "VEC4")
        val jb = ByteBuffer.allocate(n * 8).order(ByteOrder.LITTLE_ENDIAN); for (i in 0 until n) { jb.putShort(jnt[i].toShort()); jb.putShort(0); jb.putShort(0); jb.putShort(0) }
        val aJnt = acc(add(jb.array(), 34962), 5123, n, "VEC4")
        val aWgt = acc(add(floats(List(n * 4) { if (it % 4 == 0) 1f else 0f }), 34962), 5126, n, "VEC4")
        val ib = ByteBuffer.allocate(idx.size * 4).order(ByteOrder.LITTLE_ENDIAN); idx.forEach { ib.putInt(it) }
        val aIdx = acc(add(ib.array(), 34963), 5125, idx.size, "SCALAR")
        // joints stand at their rest places (no turn), so each inverse bind matrix just moves back by the joint's place
        val ibm = ArrayList<Float>()
        for (b in bones) ibm += listOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, -b.head[0], -b.head[1], -b.head[2], 1f)
        val aIbm = acc(add(floats(ibm), null), 5126, bones.size, "MAT4")
        // nodes: the bones (each placed relative to its parent), then the mesh
        val nodes = JSONArray()
        bones.forEachIndexed { i, b ->
            val p = if (b.parent >= 0) bones[b.parent].head else floatArrayOf(0f, 0f, 0f)
            val o = JSONObject().put("name", b.name).put("translation", JSONArray(listOf((b.head[0] - p[0]).toDouble(), (b.head[1] - p[1]).toDouble(), (b.head[2] - p[2]).toDouble())))
            val kids = bones.indices.filter { bones[it].parent == i }
            if (kids.isNotEmpty()) o.put("children", JSONArray(kids))
            nodes.put(o)
        }
        nodes.put(JSONObject().put("name", "Mannequin").put("mesh", 0).put("skin", 0))
        val json = JSONObject()
            .put("asset", JSONObject().put("version", "2.0").put("generator", "5IY mannequin").put("copyright", "5IY wooden mannequin: original, free to use"))
            .put("scene", 0).put("scenes", JSONArray().put(JSONObject().put("nodes", JSONArray(listOf(0, bones.size)))))
            .put("nodes", nodes)
            .put("meshes", JSONArray().put(JSONObject().put("name", "Mannequin").put("primitives", JSONArray().put(JSONObject()
                .put("attributes", JSONObject().put("POSITION", aPos).put("NORMAL", aNrm).put("COLOR_0", aCol).put("JOINTS_0", aJnt).put("WEIGHTS_0", aWgt))
                .put("indices", aIdx)))))
            .put("skins", JSONArray().put(JSONObject().put("joints", JSONArray(bones.indices.toList())).put("inverseBindMatrices", aIbm).put("skeleton", 0)))
            .put("accessors", accessors).put("bufferViews", views)
            .put("buffers", JSONArray().put(JSONObject().put("byteLength", bin.size())))
        while (bin.size() % 4 != 0) bin.write(0)
        var js = json.toString().toByteArray(Charsets.UTF_8)
        if (js.size % 4 != 0) js += ByteArray(4 - js.size % 4) { ' '.code.toByte() }
        val body = bin.toByteArray()
        val out = ByteBuffer.allocate(12 + 8 + js.size + 8 + body.size).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67); out.putInt(2); out.putInt(12 + 8 + js.size + 8 + body.size)
        out.putInt(js.size); out.putInt(0x4E4F534A); out.put(js)
        out.putInt(body.size); out.putInt(0x004E4942); out.put(body)
        return out.array()
    }

    /** The mannequin as a finished 2D rig (.5rig), drawn in the given look. */
    fun rig(style: String = "cel", heightPx: Int = 512, progress: (Float, String) -> Unit = { _, _ -> }): RigMaker.Result =
        RigMaker(Gltf.read(glb())) { null }.make(RigMaker.Options(name = "Mannequin", style = style, heightPx = heightPx, moves = false), progress)
}
