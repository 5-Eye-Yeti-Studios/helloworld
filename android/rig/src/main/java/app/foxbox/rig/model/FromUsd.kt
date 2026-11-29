package app.foxbox.rig.model

import java.util.zip.ZipInputStream

/**
 * USD files: .usdz (a zip holding the scene and its pictures, what Apple tools, Blender and Meshy
 * write), or a lone .usdc. Reads the meshes (UsdGeomMesh), the skeleton and how the meshes are
 * skinned to it (UsdSkel), the materials' base colour and picture (UsdPreviewSurface + UsdUVTexture),
 * and the skeleton's animation.
 */
object FromUsd {
    fun read(bytes: ByteArray, name: String = "Model"): Scene3D {
        val files = HashMap<String, ByteArray>()
        var main: String? = null
        if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            ZipInputStream(bytes.inputStream()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.isDirectory) continue
                    val n = e.name.replace('\\', '/')
                    files[n] = z.readBytes()
                    // the first scene file in the package is its main layer
                    if (main == null && (n.endsWith(".usdc", true) || n.endsWith(".usda", true) || n.endsWith(".usd", true))) main = n
                }
            }
        } else { main = "model.usdc"; files[main!!] = bytes }
        val m = main ?: throw IllegalArgumentException("no USD scene inside this file")
        val data = files[m]!!
        val layer = if (String(data, 0, minOf(8, data.size), Charsets.US_ASCII) == "PXR-USDC") UsdCrate(data).read()
                    else UsdText(String(data, Charsets.UTF_8)).read()
        val dir = m.substringBeforeLast('/', "")
        return Reader(layer, { path -> resolve(files, dir, path) }, name).scene()
    }

    private fun resolve(files: Map<String, ByteArray>, dir: String, path: String): ByteArray? {
        val p = path.removePrefix("./").replace('\\', '/')
        val tries = listOf(if (dir.isEmpty()) p else "$dir/$p", p, p.substringAfterLast('/'))
        for (t in tries) files[t]?.let { return it }
        return files.entries.firstOrNull { it.key.endsWith("/" + p.substringAfterLast('/')) || it.key == p.substringAfterLast('/') }?.value
    }

    private class Reader(val layer: UsdLayer, val file: (String) -> ByteArray?, val name: String) {
        val scene = Scene3D()
        val prims = layer.specs.values.filter { it.type == UsdLayer.PRIM }.associateBy { it.path }

        fun type(p: String) = prims[p]?.fields?.get("typeName") as? String ?: ""
        fun attr(prim: String, a: String): UsdLayer.Spec? = layer.specs["$prim.$a"]
        /** An attribute's value: its default, or else its first time sample. */
        fun value(prim: String, a: String): Any? {
            val s = attr(prim, a) ?: return null
            s.fields["default"]?.let { return it }
            return (s.fields["timeSamples"] as? UsdLayer.Samples)?.values?.firstOrNull()
        }
        fun targets(prim: String, rel: String): List<String> {
            val s = layer.specs["$prim.$rel"] ?: return emptyList()
            @Suppress("UNCHECKED_CAST")
            return (s.fields["targetPaths"] as? List<String>) ?: (s.fields["connectionPaths"] as? List<String>) ?: emptyList()
        }
        fun parentOf(p: String) = p.substringBeforeLast('/').ifEmpty { "/" }

        // ---------------------------------------------------------------- transforms
        private val worlds = HashMap<String, FloatArray>()
        fun local(p: String): FloatArray {
            @Suppress("UNCHECKED_CAST")
            val order = value(p, "xformOpOrder") as? List<String> ?: return Mat.identity()
            var m = Mat.identity()
            for (op0 in order) {
                val inv = op0.startsWith("!invert!"); val op = op0.removePrefix("!invert!")
                val v = value(p, op)
                val kind = op.removePrefix("xformOp:").substringBefore(':')
                var o: FloatArray = when {
                    kind == "translate" -> (v as? FloatArray)?.let { Mat.translate(it[0], it[1], it[2]) } ?: Mat.identity()
                    kind == "scale" -> (v as? FloatArray)?.let { Mat.scale(it[0], it[1], it[2]) } ?: (v as? Float)?.let { Mat.scale(it, it, it) } ?: Mat.identity()
                    kind == "orient" -> (v as? FloatArray)?.let { Mat.trs(null, it, null) } ?: Mat.identity()
                    kind == "transform" -> (v as? DoubleArray)?.let { Mat.fromRowVector(it) } ?: Mat.identity()
                    kind.startsWith("rotate") && kind.length == 7 -> {
                        val ax = "XYZ".indexOf(kind[6]); val d = (v as? Float) ?: (v as? Double)?.toFloat() ?: 0f
                        Mat.rot(ax, d)
                    }
                    kind.startsWith("rotate") && kind.length == 9 -> {
                        // rotateXYZ: first about X, then Y, then Z
                        val a = v as? FloatArray ?: floatArrayOf(0f, 0f, 0f)
                        var r = Mat.identity()
                        for (k in 0 until 3) { val ax = "XYZ".indexOf(kind[6 + k]); r = Mat.mul(Mat.rot(ax, a[ax]), r) }
                        r
                    }
                    else -> Mat.identity()
                }
                if (inv) o = Mat.inverse(o)
                m = Mat.mul(m, o)
            }
            return m
        }
        fun world(p: String): FloatArray = worlds.getOrPut(p) { if (p == "/" || p.isEmpty()) Mat.identity() else Mat.mul(world(parentOf(p)), local(p)) }

        // ---------------------------------------------------------------- skeleton
        class Skel(val path: String, val joints: List<String>, val index: IntArray /* skeleton joint → scene joint */, val bind: Array<FloatArray>, val restLocal: Array<FloatArray?>)
        val skels = HashMap<String, Skel>()

        fun skeleton(path: String): Skel? = skels[path] ?: run {
            @Suppress("UNCHECKED_CAST")
            val joints = value(path, "joints") as? List<String> ?: return null
            val bind = value(path, "bindTransforms") as? DoubleArray
            val rest = value(path, "restTransforms") as? DoubleArray
            val w = world(path)
            val index = IntArray(joints.size)
            val base = scene.joints.size
            val binds = Array(joints.size) { k -> if (bind != null && bind.size >= (k + 1) * 16) Mat.fromRowVector(bind, k * 16) else Mat.identity() }
            val rests = Array(joints.size) { k -> if (rest != null && rest.size >= (k + 1) * 16) Mat.fromRowVector(rest, k * 16) else null }
            // a joint with no bind matrix: from its rest pose down the tree
            if (bind == null) {
                for (k in joints.indices) {
                    val par = joints.indexOf(joints[k].substringBeforeLast('/', ""))
                    binds[k] = if (par >= 0 && par < k) Mat.mul(binds[par], rests[k] ?: Mat.identity()) else rests[k] ?: Mat.identity()
                }
            }
            for ((k, jp) in joints.withIndex()) {
                val par = joints.indexOf(jp.substringBeforeLast('/', ""))
                scene.joints += Scene3D.Joint(jp.substringAfterLast('/'), if (par >= 0) base + par else -1, Mat.mul(w, binds[k]))
                index[k] = base + k
            }
            Skel(path, joints, index, binds, rests).also { skels[path] = it }
        }

        // ---------------------------------------------------------------- materials
        private val mats = HashMap<String, Int>()
        fun material(meshPath: String): Int {
            val target = targets(meshPath, "material:binding").firstOrNull() ?: run {
                // bound on a parent?
                var p = parentOf(meshPath); var found: String? = null
                while (p != "/" && found == null) { found = targets(p, "material:binding").firstOrNull(); p = parentOf(p) }
                found
            } ?: return defaultMaterial()
            return mats.getOrPut(target) {
                val shaders = prims.keys.filter { it.startsWith("$target/") && type(it) == "Shader" }
                val surface = shaders.firstOrNull { (value(it, "info:id") as? String) == "UsdPreviewSurface" }
                var color = floatArrayOf(0.8f, 0.8f, 0.8f, 1f)
                (surface?.let { value(it, "inputs:diffuseColor") } as? FloatArray)?.let { color = floatArrayOf(it[0], it[1], it[2], 1f) }
                (surface?.let { value(it, "inputs:opacity") } as? Float)?.let { color[3] = it }
                // the picture feeding the base colour (or any picture in the material)
                val fed = surface?.let { targets(it, "inputs:diffuseColor").firstOrNull()?.substringBefore(".outputs") }
                val tex = (listOfNotNull(fed) + shaders.filter { (value(it, "info:id") as? String) == "UsdUVTexture" }).firstNotNullOfOrNull { sh ->
                    (value(sh, "inputs:file") as? String)?.let { file(it) }
                }
                if (tex != null) color = floatArrayOf(1f, 1f, 1f, color[3])
                scene.materials += Scene3D.Material(target.substringAfterLast('/'), color, tex, cutout = color[3] < 0.99f)
                scene.materials.size - 1
            }
        }
        private var plain = -1
        fun defaultMaterial(): Int { if (plain < 0) { scene.materials += Scene3D.Material("plain", floatArrayOf(0.8f, 0.8f, 0.8f, 1f), null); plain = scene.materials.size - 1 }; return plain }

        // ---------------------------------------------------------------- meshes
        fun mesh(p: String) {
            val pts = value(p, "points") as? FloatArray ?: return
            val counts = value(p, "faceVertexCounts") as? IntArray ?: return
            val idx = value(p, "faceVertexIndices") as? IntArray ?: return
            val nv = pts.size / 3
            // the skeleton it's skinned to, if any
            val skelPath = targets(p, "skel:skeleton").firstOrNull() ?: run {
                var q = parentOf(p); var f: String? = null
                while (q != "/" && f == null) { f = targets(q, "skel:skeleton").firstOrNull(); q = parentOf(q) }
                f ?: prims.keys.firstOrNull { type(it) == "Skeleton" && p.startsWith(parentOf(it)) }
            }
            val sk = skelPath?.let { skeleton(it) }
            val jIdx = value(p, "primvars:skel:jointIndices") as? IntArray
            val jW = value(p, "primvars:skel:jointWeights") as? FloatArray
            val es = (attr(p, "primvars:skel:jointIndices")?.fields?.get("elementSize") as? Int) ?: 1
            val constant = attr(p, "primvars:skel:jointIndices")?.fields?.get("interpolation") == "constant"
            @Suppress("UNCHECKED_CAST")
            val meshJoints = value(p, "skel:joints") as? List<String>
            val gb = (value(p, "primvars:skel:geomBindTransform") as? DoubleArray)?.let { Mat.fromRowVector(it) }
            // where the points are at rest: skinned meshes in the skeleton's bind space, others where the mesh sits
            val toWorld = if (sk != null && jIdx != null) Mat.mul(world(sk.path), gb ?: Mat.identity()) else world(p)
            val wp = pts.copyOf().also { Mat.points(toWorld, it) }
            // joints and weights per point (4 strongest)
            var vj: IntArray? = null; var vw: FloatArray? = null
            if (sk != null && jIdx != null && jW != null) {
                vj = IntArray(nv * 4); vw = FloatArray(nv * 4)
                for (v in 0 until nv) {
                    val src = if (constant) 0 else v
                    val pairs = (0 until es).map { k -> (jIdx.getOrElse(src * es + k) { 0 }) to (jW.getOrElse(src * es + k) { 0f }) }.sortedByDescending { it.second }.take(4)
                    val sum = pairs.sumOf { it.second.toDouble() }.toFloat().takeIf { it > 1e-6f } ?: 1f
                    for ((k, pr) in pairs.withIndex()) {
                        val local = pr.first
                        val skIndex = if (meshJoints != null) sk.joints.indexOf(meshJoints.getOrElse(local) { "" }) else local
                        vj[v * 4 + k] = sk.index.getOrElse(skIndex) { sk.index.firstOrNull() ?: 0 }
                        vw[v * 4 + k] = pr.second / sum
                    }
                }
            }
            // what's drawn per corner: normals and picture coordinates may be per point or per corner
            val nrm = value(p, "normals") as? FloatArray ?: value(p, "primvars:normals") as? FloatArray
            val nInterp = (attr(p, "normals") ?: attr(p, "primvars:normals"))?.fields?.get("interpolation") as? String ?: "vertex"
            val stName = layer.specs.keys.filter { it.startsWith("$p.primvars:") && !it.endsWith(":indices") }
                .firstOrNull { k -> val t = layer.specs[k]?.fields?.get("typeName") as? String; t != null && (t.startsWith("texCoord2") || t.startsWith("float2")) }?.substringAfter("$p.")
            val st = stName?.let { value(p, it) as? FloatArray }
            val stIdx = stName?.let { value(p, "$it:indices") as? IntArray }
            val stInterp = stName?.let { attr(p, it)?.fields?.get("interpolation") as? String } ?: "vertex"
            val leftHanded = value(p, "orientation") == "leftHanded"
            // faces by material (GeomSubsets), else all one material
            val faceMat = IntArray(counts.size) { -1 }
            prims.keys.filter { parentOf(it) == p && type(it) == "GeomSubset" }.forEach { sub ->
                val m = targets(sub, "material:binding").firstOrNull()?.let { material(sub) } ?: return@forEach
                (value(sub, "indices") as? IntArray)?.forEach { f -> if (f in faceMat.indices) faceMat[f] = m }
            }
            val whole = material(p)
            // split per material, making a vertex for each different (point, normal, uv) a corner uses
            val byMat = HashMap<Int, Builder>()
            var corner = 0
            for ((f, c) in counts.withIndex()) {
                val m = if (faceMat[f] >= 0) faceMat[f] else whole
                val bld = byMat.getOrPut(m) { Builder() }
                val ids = IntArray(c) { k ->
                    val fc = corner + k; val pt = idx.getOrElse(fc) { 0 }
                    val ni = when (nInterp) { "faceVarying" -> fc; "uniform" -> f; else -> pt }
                    val ti = when (stInterp) { "faceVarying" -> fc; "uniform" -> f; else -> pt }.let { t -> stIdx?.getOrElse(t) { t } ?: t }
                    bld.vertex(pt, if (nrm != null) ni else -1, if (st != null) ti else -1)
                }
                for (k in 1 until c - 1) { if (leftHanded) bld.tri(ids[0], ids[k + 1], ids[k]) else bld.tri(ids[0], ids[k], ids[k + 1]) }
                corner += c
            }
            val rot = toWorld.copyOf().also { it[12] = 0f; it[13] = 0f; it[14] = 0f }
            for ((m, bld) in byMat) {
                val n = bld.size
                val pos = FloatArray(n * 3); val nn = if (nrm != null) FloatArray(n * 3) else null; val uv = if (st != null) FloatArray(n * 2) else null
                val pj = if (vj != null) IntArray(n * 4) else null; val pw = if (vw != null) FloatArray(n * 4) else null
                for (i in 0 until n) {
                    val pt = bld.pt[i]
                    for (k in 0 until 3) pos[i * 3 + k] = wp[pt * 3 + k]
                    if (nn != null && nrm != null) { val ni = bld.ni[i]; if (ni * 3 + 2 < nrm.size) { val r = Mat.point(rot, nrm[ni * 3], nrm[ni * 3 + 1], nrm[ni * 3 + 2]); nn[i * 3] = r[0]; nn[i * 3 + 1] = r[1]; nn[i * 3 + 2] = r[2] } }
                    // USD pictures run bottom-up; ours top-down
                    if (uv != null && st != null) { val ti = bld.ti[i]; if (ti * 2 + 1 < st.size) { uv[i * 2] = st[ti * 2]; uv[i * 2 + 1] = 1f - st[ti * 2 + 1] } }
                    if (pj != null && vj != null) for (k in 0 until 4) { pj[i * 4 + k] = vj[pt * 4 + k]; pw!![i * 4 + k] = vw!![pt * 4 + k] }
                }
                if (leftHanded && nn != null) for (i in nn.indices) nn[i] = -nn[i]
                scene.parts += Scene3D.Part(pos, nn, uv, null, pj, pw, bld.tris.toIntArray(), m)
            }
        }

        private class Builder {
            val pt = ArrayList<Int>(); val ni = ArrayList<Int>(); val ti = ArrayList<Int>(); val tris = ArrayList<Int>()
            private val seen = HashMap<Long, Int>()
            val size get() = pt.size
            fun vertex(p: Int, n: Int, t: Int): Int {
                val key = (p.toLong() shl 40) xor ((n.toLong() and 0xFFFFF) shl 20) xor (t.toLong() and 0xFFFFF)
                return seen.getOrPut(key) { pt += p; ni += n; ti += t; pt.size - 1 }
            }
            fun tri(a: Int, b: Int, c: Int) { tris += a; tris += b; tris += c }
        }

        // ---------------------------------------------------------------- animation
        fun animations() {
            val tps = (layer.meta["timeCodesPerSecond"] as? Double)?.toFloat() ?: (layer.meta["framesPerSecond"] as? Double)?.toFloat() ?: 24f
            for (sk in skels.values) {
                val src = targets(sk.path, "skel:animationSource").firstOrNull()
                    ?: prims.keys.firstOrNull { type(it) == "SkelAnimation" && it.startsWith(sk.path) } ?: continue
                @Suppress("UNCHECKED_CAST")
                val aj = value(src, "joints") as? List<String> ?: continue
                val tS = attr(src, "translations")?.fields?.get("timeSamples") as? UsdLayer.Samples
                val rS = attr(src, "rotations")?.fields?.get("timeSamples") as? UsdLayer.Samples
                val sS = attr(src, "scales")?.fields?.get("timeSamples") as? UsdLayer.Samples
                val times = sortedSetOf<Double>().also { set -> listOfNotNull(tS, rS, sS).forEach { s -> s.times.forEach { set += it } } }.toList()
                if (times.size < 2) continue
                fun at(s: UsdLayer.Samples?, fallback: Any?, t: Double): FloatArray? {
                    if (s == null || s.times.isEmpty()) return fallback as? FloatArray
                    var k = s.times.indexOfFirst { it >= t }; if (k < 0) k = s.times.size - 1
                    return s.values.getOrNull(k) as? FloatArray
                }
                val tD = value(src, "translations"); val rD = value(src, "rotations"); val sD = value(src, "scales")
                val map = IntArray(sk.joints.size) { aj.indexOf(sk.joints[it]) }
                val w = world(sk.path)
                val frames = ArrayList<Array<FloatArray?>>()
                for (t in times) {
                    val tr = at(tS, tD, t); val ro = at(rS, rD, t); val sc = at(sS, sD, t)
                    val skelSpace = arrayOfNulls<FloatArray>(sk.joints.size)
                    val out = arrayOfNulls<FloatArray>(scene.joints.size)
                    for (k in sk.joints.indices) {
                        val a = map[k]
                        val local = if (a >= 0) Mat.trs(tr?.let { floatArrayOf(it[a * 3], it[a * 3 + 1], it[a * 3 + 2]) }, ro?.let { floatArrayOf(it[a * 4], it[a * 4 + 1], it[a * 4 + 2], it[a * 4 + 3]) },
                            sc?.let { floatArrayOf(it[a * 3], it[a * 3 + 1], it[a * 3 + 2]) }) else sk.restLocal[k] ?: Mat.identity()
                        val par = sk.joints.indexOf(sk.joints[k].substringBeforeLast('/', ""))
                        skelSpace[k] = if (par >= 0) Mat.mul(skelSpace[par] ?: Mat.identity(), local) else local
                        out[sk.index[k]] = Mat.mul(w, skelSpace[k]!!)
                    }
                    frames += out
                }
                scene.anims += Scene3D.Anim(src.substringAfterLast('/'), tps, frames)
            }
        }

        fun scene(): Scene3D {
            scene.name = name
            // skeletons first (so meshes can skin to them), then meshes, then animation
            prims.keys.filter { type(it) == "Skeleton" }.forEach { skeleton(it) }
            prims.keys.filter { type(it) == "Mesh" }.forEach { runCatching { mesh(it) }.onFailure { e -> scene.notes += "A mesh couldn't be read (${e.message})" } }
            runCatching { animations() }.onFailure { scene.notes += "Its animation couldn't be read (${it.message})" }
            // y up: a stage made z-up is turned over; and into metres
            val up = layer.meta["upAxis"] as? String
            val mpu = (layer.meta["metersPerUnit"] as? Double)?.toFloat() ?: 0.01f
            var m = Mat.scale(mpu, mpu, mpu)
            if (up == "Z") m = Mat.mul(Mat.rot(0, -90f), m)
            scene.transform(m)
            return scene
        }
    }
}
