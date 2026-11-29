package app.foxbox.rig.model

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

/** One record of an FBX file: its name, values and the records inside it. */
class FbxNode(val name: String, val props: List<Any?>, val kids: List<FbxNode>) {
    fun child(n: String) = kids.firstOrNull { it.name == n }
    fun all(n: String) = kids.filter { it.name == n }
    /** Properties70: name → its values (after the type and flags). */
    fun p70(): Map<String, List<Any?>> = child("Properties70")?.kids?.filter { it.name == "P" }?.associate { (it.props.getOrNull(0) as? String ?: "") to it.props.drop(4) } ?: emptyMap()
}

/**
 * FBX (binary, version 7.x, as Meshy, Blender, Maya, Mixamo and most tools write it): meshes and
 * their normals, picture coordinates and materials, the skeleton, how the mesh is skinned to it
 * (skin clusters), pictures embedded in the file (or beside it), and the animation stacks.
 */
object FromFbx {
    fun read(bytes: ByteArray, name: String = "Model", sibling: (String) -> ByteArray? = { null }): Scene3D {
        val root = parse(bytes)
        return Reader(root, sibling, name).scene()
    }

    // ---------------------------------------------------------------- the file's records
    fun parse(bytes: ByteArray): FbxNode {
        if (bytes.size < 27 || !String(bytes, 0, 18, Charsets.US_ASCII).startsWith("Kaydara FBX Binary")) {
            throw IllegalArgumentException(if (String(bytes, 0, minOf(bytes.size, 200), Charsets.ISO_8859_1).contains("FBXHeaderExtension")) "this is a text (ASCII) FBX: export it as binary FBX" else "not an FBX file")
        }
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val version = b.getInt(23)
        val wide = version >= 7500
        val kids = ArrayList<FbxNode>()
        var pos = 27
        while (pos < bytes.size) {
            val (node, next) = node(b, bytes, pos, wide)
            if (node == null) break
            kids += node; pos = next
        }
        return FbxNode("", emptyList(), kids)
    }

    private fun node(b: ByteBuffer, bytes: ByteArray, at: Int, wide: Boolean): Pair<FbxNode?, Int> {
        var p = at
        val end = if (wide) b.getLong(p).toInt().also { p += 8 } else b.getInt(p).also { p += 4 }
        val numProps = if (wide) b.getLong(p).toInt().also { p += 8 } else b.getInt(p).also { p += 4 }
        if (wide) p += 8 else p += 4   // property list length
        val nameLen = bytes[p].toInt() and 255; p += 1
        if (end == 0) return null to p
        val name = String(bytes, p, nameLen, Charsets.US_ASCII); p += nameLen
        val props = ArrayList<Any?>(numProps)
        repeat(numProps) {
            val t = bytes[p].toInt().toChar(); p += 1
            when (t) {
                'Y' -> { props += b.getShort(p).toInt(); p += 2 }
                'C' -> { props += bytes[p] != 0.toByte(); p += 1 }
                'I' -> { props += b.getInt(p); p += 4 }
                'F' -> { props += b.getFloat(p); p += 4 }
                'D' -> { props += b.getDouble(p); p += 8 }
                'L' -> { props += b.getLong(p); p += 8 }
                'S', 'R' -> {
                    val n = b.getInt(p); p += 4
                    props += if (t == 'S') String(bytes, p, n, Charsets.UTF_8) else bytes.copyOfRange(p, p + n)
                    p += n
                }
                'f', 'd', 'l', 'i', 'b' -> {
                    val n = b.getInt(p); val enc = b.getInt(p + 4); val clen = b.getInt(p + 8); p += 12
                    val size = when (t) { 'f', 'i' -> 4; 'd', 'l' -> 8; else -> 1 }
                    val raw = if (enc == 1) Inflater().let { inf -> inf.setInput(bytes, p, clen); val o = ByteArray(n * size); var got = 0; while (got < o.size && !inf.finished()) { val k = inf.inflate(o, got, o.size - got); if (k == 0 && inf.needsInput()) break; got += k }; inf.end(); o }
                              else bytes.copyOfRange(p, p + n * size)
                    p += clen
                    val rb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                    props += when (t) {
                        'f' -> FloatArray(n) { rb.getFloat(it * 4) }
                        'd' -> DoubleArray(n) { rb.getDouble(it * 8) }
                        'l' -> LongArray(n) { rb.getLong(it * 8) }
                        'i' -> IntArray(n) { rb.getInt(it * 4) }
                        else -> BooleanArray(n) { raw[it] != 0.toByte() }
                    }
                }
                else -> throw IllegalArgumentException("unreadable FBX value '$t'")
            }
        }
        val kids = ArrayList<FbxNode>()
        while (p < end) {
            val (k, next) = node(b, bytes, p, wide)
            p = next
            if (k == null) break
            kids += k
        }
        return FbxNode(name, props, kids) to end
    }

    // ---------------------------------------------------------------- the scene
    private class Reader(val root: FbxNode, val sibling: (String) -> ByteArray?, val name: String) {
        val scene = Scene3D()
        val objects = HashMap<Long, FbxNode>()
        /** child id → (parent id, property) for every connection. */
        val up = HashMap<Long, MutableList<Pair<Long, String?>>>()
        val down = HashMap<Long, MutableList<Pair<Long, String?>>>()

        init {
            root.child("Objects")?.kids?.forEach { o -> (o.props.getOrNull(0) as? Long)?.let { objects[it] = o } }
            root.child("Connections")?.all("C")?.forEach { c ->
                val child = c.props.getOrNull(1) as? Long ?: return@forEach; val parent = c.props.getOrNull(2) as? Long ?: return@forEach
                val prop = c.props.getOrNull(3) as? String
                up.getOrPut(child) { ArrayList() } += parent to prop
                down.getOrPut(parent) { ArrayList() } += child to prop
            }
        }
        fun kind(o: FbxNode) = o.props.getOrNull(2) as? String ?: ""
        fun nameOf(o: FbxNode) = (o.props.getOrNull(1) as? String ?: "").substringBefore('\u0000').substringAfter("::")
        fun parents(id: Long) = up[id].orEmpty()
        fun children(id: Long) = down[id].orEmpty()

        // ---- each model's transform from its properties (as the FBX spec composes it)
        class Xf(val t: DoubleArray, val r: DoubleArray, val s: DoubleArray, val pre: DoubleArray, val post: DoubleArray, val order: Int,
                 val rotOff: DoubleArray, val rotPivot: DoubleArray, val scaleOff: DoubleArray, val scalePivot: DoubleArray)
        fun vec(p: Map<String, List<Any?>>, n: String, d: Double): DoubleArray = p[n]?.let { v -> DoubleArray(3) { (v.getOrNull(it) as? Number)?.toDouble() ?: d } } ?: doubleArrayOf(d, d, d)
        val xfs = HashMap<Long, Xf>()
        fun xf(id: Long): Xf = xfs.getOrPut(id) {
            val p = objects[id]?.p70() ?: emptyMap()
            Xf(vec(p, "Lcl Translation", 0.0), vec(p, "Lcl Rotation", 0.0), vec(p, "Lcl Scaling", 1.0), vec(p, "PreRotation", 0.0), vec(p, "PostRotation", 0.0),
                (p["RotationOrder"]?.getOrNull(0) as? Number)?.toInt() ?: 0, vec(p, "RotationOffset", 0.0), vec(p, "RotationPivot", 0.0), vec(p, "ScalingOffset", 0.0), vec(p, "ScalingPivot", 0.0))
        }
        fun euler(a: DoubleArray, order: Int): FloatArray {
            val rx = Mat.rot(0, a[0].toFloat()); val ry = Mat.rot(1, a[1].toFloat()); val rz = Mat.rot(2, a[2].toFloat())
            // the first letter turns first
            return when (order) { 1 -> Mat.mul(ry, Mat.mul(rz, rx)); 2 -> Mat.mul(rx, Mat.mul(rz, ry)); 3 -> Mat.mul(rz, Mat.mul(rx, ry)); 4 -> Mat.mul(ry, Mat.mul(rx, rz)); 5 -> Mat.mul(rx, Mat.mul(ry, rz)); else -> Mat.mul(rz, Mat.mul(ry, rx)) }
        }
        fun local(x: Xf, t: DoubleArray = x.t, r: DoubleArray = x.r, s: DoubleArray = x.s): FloatArray {
            fun tr(v: DoubleArray, sign: Float = 1f) = Mat.translate(sign * v[0].toFloat(), sign * v[1].toFloat(), sign * v[2].toFloat())
            var m = tr(t)
            m = Mat.mul(m, tr(x.rotOff)); m = Mat.mul(m, tr(x.rotPivot))
            m = Mat.mul(m, euler(x.pre, 0)); m = Mat.mul(m, euler(r, x.order)); m = Mat.mul(m, Mat.inverse(euler(x.post, 0)))
            m = Mat.mul(m, tr(x.rotPivot, -1f)); m = Mat.mul(m, tr(x.scaleOff)); m = Mat.mul(m, tr(x.scalePivot))
            m = Mat.mul(m, Mat.scale(s[0].toFloat(), s[1].toFloat(), s[2].toFloat())); m = Mat.mul(m, tr(x.scalePivot, -1f))
            return m
        }
        fun parentModel(id: Long): Long? = parents(id).map { it.first }.firstOrNull { p -> objects[p]?.name == "Model" }
        val restWorld = HashMap<Long, FloatArray>()
        fun world(id: Long, override: Map<Long, FloatArray>? = null, cache: HashMap<Long, FloatArray> = restWorld): FloatArray = cache.getOrPut(id) {
            val l = override?.get(id) ?: local(xf(id))
            parentModel(id)?.let { Mat.mul(world(it, override, cache), l) } ?: l
        }

        // ---- materials
        val matIndex = HashMap<Long, Int>()
        fun material(id: Long): Int = matIndex.getOrPut(id) {
            val o = objects[id]
            val p = o?.p70() ?: emptyMap()
            val dc = (p["DiffuseColor"] ?: p["Diffuse"])?.let { v -> FloatArray(3) { (v.getOrNull(it) as? Number)?.toFloat() ?: 0.8f } } ?: floatArrayOf(0.8f, 0.8f, 0.8f)
            val df = (p["DiffuseFactor"]?.getOrNull(0) as? Number)?.toFloat() ?: 1f
            val op = (p["Opacity"]?.getOrNull(0) as? Number)?.toFloat() ?: (1f - ((p["TransparencyFactor"]?.getOrNull(0) as? Number)?.toFloat() ?: 0f))
            // the picture on its diffuse (base) colour, else any picture on it
            val texIds = children(id).filter { objects[it.first]?.name == "Texture" }
            val tex = (texIds.filter { it.second?.contains("Diffuse") == true || it.second?.contains("Base") == true } + texIds).firstNotNullOfOrNull { (tid, _) -> picture(tid) }
            val color = if (tex != null) floatArrayOf(1f, 1f, 1f, op) else floatArrayOf(dc[0] * df, dc[1] * df, dc[2] * df, op)
            scene.materials += Scene3D.Material(o?.let { nameOf(it) } ?: "plain", color, tex, cutout = op < 0.99f)
            scene.materials.size - 1
        }
        fun picture(texId: Long): ByteArray? {
            val tex = objects[texId] ?: return null
            // embedded in the file (a Video holding the bytes), or a file beside it
            children(texId).mapNotNull { objects[it.first] }.firstOrNull { it.name == "Video" }?.let { v ->
                (v.child("Content")?.props?.getOrNull(0) as? ByteArray)?.takeIf { it.size > 16 }?.let { return it }
            }
            val names = listOfNotNull(tex.child("RelativeFilename")?.props?.getOrNull(0) as? String, tex.child("FileName")?.props?.getOrNull(0) as? String)
            for (n in names) sibling(n.replace('\\', '/'))?.let { return it }
            return null
        }
        var plain = -1
        fun plainMaterial(): Int { if (plain < 0) { scene.materials += Scene3D.Material("plain", floatArrayOf(0.8f, 0.8f, 0.8f, 1f), null); plain = scene.materials.size - 1 }; return plain }

        // ---- the skeleton: limb nodes, and anything a skin cluster names
        val jointIds = ArrayList<Long>(); val jointOf = HashMap<Long, Int>()
        fun skeleton() {
            val bones = HashSet<Long>()
            for ((id, o) in objects) if (o.name == "Model" && (kind(o) == "LimbNode" || kind(o) == "Root")) bones += id
            for ((id, o) in objects) if (o.name == "Deformer" && kind(o) == "Cluster") children(id).forEach { (c, _) -> if (objects[c]?.name == "Model") bones += c }
            // and plain nodes between two bones (so the tree has no gaps); not the empty ones above it all
            fun boneAbove(id: Long): Boolean { var p = parentModel(id); var d = 0; while (p != null && d++ < 256) { if (p in bones) return true; p = parentModel(p) }; return false }
            for (b in bones.toList()) { var p = parentModel(b); var d = 0; while (p != null && d++ < 256) { if (p in bones) break; if (objects[p]?.let { kind(it) } == "Null" && boneAbove(p)) bones += p; p = parentModel(p) } }
            // parents before children
            fun depth(id: Long): Int { var d = 0; var p = parentModel(id); while (p != null && d < 256) { d++; p = parentModel(p) }; return d }
            for (id in bones.sortedBy { depth(it) }) {
                jointOf[id] = jointIds.size; jointIds += id
            }
            // where each joint was when the mesh was bound to it (the pose it was made in, usually a T- or
            // A-pose): the file's bind pose, else its skin clusters, else worked out from the joint above
            for ((pid, po) in objects) if (po.name == "Pose" && kind(po) == "BindPose") for (pn in po.all("PoseNode")) {
                val node = pn.child("Node")?.props?.getOrNull(0) as? Long ?: continue
                (pn.child("Matrix")?.props?.getOrNull(0) as? DoubleArray)?.let { bind[node] = Mat.fromRowVector(it) }
            }
            for ((cid, co) in objects) if (co.name == "Deformer" && kind(co) == "Cluster") {
                val boneId = children(cid).map { it.first }.firstOrNull { objects[it]?.name == "Model" } ?: continue
                if (boneId !in bind) (co.child("TransformLink")?.props?.getOrNull(0) as? DoubleArray)?.let { bind[boneId] = Mat.fromRowVector(it) }
            }
            for (id in jointIds) {
                var p = parentModel(id); var par = -1
                while (p != null) { val j = jointOf[p]; if (j != null) { par = j; break }; p = parentModel(p) }
                val b = bind[id] ?: (if (par >= 0) bind[jointIds[par]]?.let { Mat.mul(it, local(xf(id))) } else null) ?: world(id)
                bind[id] = b
                scene.joints += Scene3D.Joint(objects[id]?.let { nameOf(it) } ?: "bone", par, b)
            }
        }
        /** Each joint's (and mesh's) world matrix in the bind pose. */
        val bind = HashMap<Long, FloatArray>()

        // ---- meshes
        fun mesh(geoId: Long) {
            val geo = objects[geoId] ?: return
            val verts = geo.child("Vertices")?.props?.getOrNull(0) as? DoubleArray ?: return
            val polys = geo.child("PolygonVertexIndex")?.props?.getOrNull(0) as? IntArray ?: return
            val model = parents(geoId).map { it.first }.firstOrNull { objects[it]?.name == "Model" } ?: return
            val mp = objects[model]?.p70() ?: emptyMap()
            // the mesh's own offset, which doesn't pass to anything below it
            val gt = vec(mp, "GeometricTranslation", 0.0)
            val geom = Mat.mul(Mat.translate(gt[0].toFloat(), gt[1].toFloat(), gt[2].toFloat()),
                Mat.mul(euler(vec(mp, "GeometricRotation", 0.0), 0), vec(mp, "GeometricScaling", 1.0).let { Mat.scale(it[0].toFloat(), it[1].toFloat(), it[2].toFloat()) }))
            val meshWorld = Mat.mul(world(model), geom)
            val nv = verts.size / 3
            // skin: each cluster's bone, which points and how much
            val vj = IntArray(nv * 4) { -1 }; val vw = FloatArray(nv * 4)
            val skinMat = HashMap<Int, FloatArray>()   // joint → matrix taking a point from the mesh at bind to the rest pose
            var skinned = false
            for ((skin, _) in children(geoId)) {
                val so = objects[skin] ?: continue
                if (so.name != "Deformer" || kind(so) != "Skin") continue
                for ((cl, _) in children(skin)) {
                    val co = objects[cl] ?: continue
                    if (kind(co) != "Cluster") continue
                    val boneId = children(cl).map { it.first }.firstOrNull { objects[it]?.name == "Model" } ?: continue
                    val j = jointOf[boneId] ?: continue
                    val idx = co.child("Indexes")?.props?.getOrNull(0) as? IntArray ?: continue
                    val w = co.child("Weights")?.props?.getOrNull(0) as? DoubleArray ?: continue
                    // FBX files keep a cluster's "Transform" already in the bone's space (mesh at bind → bone),
                    // whatever the SDK's documentation says of it; with none, work it out from the bind matrices
                    val link = (co.child("TransformLink")?.props?.getOrNull(0) as? DoubleArray)?.let { Mat.fromRowVector(it) } ?: world(boneId)
                    val toBone = (co.child("Transform")?.props?.getOrNull(0) as? DoubleArray)?.let { Mat.fromRowVector(it) } ?: Mat.mul(Mat.inverse(link), meshWorld)
                    // mesh point → bone space at bind → where the bone is at rest (its bind pose)
                    skinMat[j] = Mat.mul(bind[boneId] ?: world(boneId), Mat.mul(toBone, geom))
                    for (k in idx.indices) {
                        val v = idx[k]; if (v !in 0 until nv) continue
                        val wt = w.getOrElse(k) { 0.0 }.toFloat(); if (wt <= 0f) continue
                        // keep the 4 strongest
                        var slot = -1; var least = Float.MAX_VALUE
                        for (q in 0 until 4) { if (vj[v * 4 + q] < 0) { slot = q; break }; if (vw[v * 4 + q] < least) { least = vw[v * 4 + q]; slot = q } }
                        if (vj[v * 4 + slot] < 0 || wt > vw[v * 4 + slot]) { vj[v * 4 + slot] = j; vw[v * 4 + slot] = wt }
                    }
                    skinned = true
                }
            }
            // rest positions: skinned points moved by their bones' blend; others where the mesh sits
            val rest = FloatArray(nv * 3)
            val rigid = jointOf[model] ?: run { var p = parentModel(model); var f: Int? = null; while (p != null && f == null) { f = jointOf[p]; p = parentModel(p) }; f }
            for (v in 0 until nv) {
                val x = verts[v * 3].toFloat(); val y = verts[v * 3 + 1].toFloat(); val z = verts[v * 3 + 2].toFloat()
                var sw = 0f; var ox = 0f; var oy = 0f; var oz = 0f
                if (skinned) for (q in 0 until 4) {
                    val j = vj[v * 4 + q]; if (j < 0) continue
                    val m = skinMat[j] ?: continue; val w = vw[v * 4 + q]
                    val r = Mat.point(m, x, y, z); ox += r[0] * w; oy += r[1] * w; oz += r[2] * w; sw += w
                }
                if (sw > 1e-6f) { rest[v * 3] = ox / sw; rest[v * 3 + 1] = oy / sw; rest[v * 3 + 2] = oz / sw; for (q in 0 until 4) vw[v * 4 + q] /= sw }
                else {
                    val r = Mat.point(meshWorld, x, y, z); rest[v * 3] = r[0]; rest[v * 3 + 1] = r[1]; rest[v * 3 + 2] = r[2]
                    // not skinned: it rides on the bone it hangs from (a hat, a sword), if any
                    if (rigid != null) { vj[v * 4] = rigid; vw[v * 4] = 1f; for (q in 1 until 4) { vj[v * 4 + q] = -1; vw[v * 4 + q] = 0f } }
                }
            }
            val anySkin = skinned || rigid != null
            // layers: normals, picture coordinates, materials
            fun layer(n: String, data: String, index: String): Triple<Any?, IntArray?, Pair<String, String>>? {
                val l = geo.child(n) ?: return null
                return Triple(l.child(data)?.props?.getOrNull(0), l.child(index)?.props?.getOrNull(0) as? IntArray,
                    (l.child("MappingInformationType")?.props?.getOrNull(0) as? String ?: "ByPolygonVertex") to (l.child("ReferenceInformationType")?.props?.getOrNull(0) as? String ?: "Direct"))
            }
            val nL = layer("LayerElementNormal", "Normals", "NormalsIndex")
            val uvL = layer("LayerElementUV", "UV", "UVIndex")
            val matL = geo.child("LayerElementMaterial")
            val matIds = matL?.child("Materials")?.props?.getOrNull(0) as? IntArray
            val matAll = (matL?.child("MappingInformationType")?.props?.getOrNull(0) as? String ?: "AllSame") == "AllSame"
            val modelMats = children(model).map { it.first }.filter { objects[it]?.name == "Material" }
            fun attrIndex(map: Pair<String, String>, idx: IntArray?, corner: Int, point: Int, poly: Int): Int {
                val i = when (map.first) { "ByPolygonVertex" -> corner; "ByPolygon" -> poly; "AllSame" -> 0; else -> point }
                return if (map.second.startsWith("IndexToDirect") || map.second == "Index") idx?.getOrElse(i) { i } ?: i else i
            }
            val nrmD = nL?.first as? DoubleArray; val uvD = uvL?.first as? DoubleArray
            class B { val pt = ArrayList<Int>(); val n = ArrayList<Int>(); val t = ArrayList<Int>(); val tri = ArrayList<Int>(); val seen = HashMap<Long, Int>() }
            val byMat = HashMap<Int, B>()
            var corner = 0; var poly = 0; var start = 0
            while (start < polys.size) {
                var end = start; while (end < polys.size && polys[end] >= 0) end++
                if (end >= polys.size) break
                val count = end - start + 1
                val mi = if (matAll) 0 else matIds?.getOrElse(poly) { 0 } ?: 0
                val mat = modelMats.getOrNull(mi)?.let { material(it) } ?: modelMats.firstOrNull()?.let { material(it) } ?: plainMaterial()
                val bd = byMat.getOrPut(mat) { B() }
                val ids = IntArray(count) { k ->
                    val raw = polys[start + k]; val pt = if (raw < 0) raw.inv() else raw
                    val ni = if (nrmD != null) attrIndex(nL.third, nL.second, corner + k, pt, poly) else -1
                    val ti = if (uvD != null) attrIndex(uvL.third, uvL.second, corner + k, pt, poly) else -1
                    val key = (pt.toLong() shl 40) xor ((ni.toLong() and 0xFFFFF) shl 20) xor (ti.toLong() and 0xFFFFF)
                    bd.seen.getOrPut(key) { bd.pt += pt; bd.n += ni; bd.t += ti; bd.pt.size - 1 }
                }
                for (k in 1 until count - 1) { bd.tri += ids[0]; bd.tri += ids[k]; bd.tri += ids[k + 1] }
                corner += count; poly++; start = end + 1
            }
            // normals turn with the mesh into the rest pose (by the strongest bone's turn, or the mesh's)
            for ((mat, bd) in byMat) {
                val n = bd.pt.size
                val pos = FloatArray(n * 3); val nn = if (nrmD != null) FloatArray(n * 3) else null; val uv = if (uvD != null) FloatArray(n * 2) else null
                val pj = if (anySkin) IntArray(n * 4) else null; val pw = if (anySkin) FloatArray(n * 4) else null
                for (i in 0 until n) {
                    val pt = bd.pt[i]
                    for (k in 0 until 3) pos[i * 3 + k] = rest[pt * 3 + k]
                    if (nn != null && nrmD != null) {
                        val ni = bd.n[i]
                        if (ni * 3 + 2 < nrmD.size) {
                            val turn = (if (skinned && vj[pt * 4] >= 0) skinMat[vj[pt * 4]] else null) ?: meshWorld
                            val x = nrmD[ni * 3].toFloat(); val y = nrmD[ni * 3 + 1].toFloat(); val z = nrmD[ni * 3 + 2].toFloat()
                            nn[i * 3] = turn[0] * x + turn[4] * y + turn[8] * z; nn[i * 3 + 1] = turn[1] * x + turn[5] * y + turn[9] * z; nn[i * 3 + 2] = turn[2] * x + turn[6] * y + turn[10] * z
                        }
                    }
                    if (uv != null && uvD != null) { val ti = bd.t[i]; if (ti * 2 + 1 < uvD.size) { uv[i * 2] = uvD[ti * 2].toFloat(); uv[i * 2 + 1] = 1f - uvD[ti * 2 + 1].toFloat() } }
                    if (pj != null) for (k in 0 until 4) { pj[i * 4 + k] = vj[pt * 4 + k].coerceAtLeast(0); pw!![i * 4 + k] = if (vj[pt * 4 + k] >= 0) vw[pt * 4 + k] else 0f }
                }
                scene.parts += Scene3D.Part(pos, nn, uv, null, pj, pw, bd.tri.toIntArray(), mat)
            }
        }

        // ---- animation stacks: each joint's world matrix, frame by frame
        fun animations() {
            val second = 46186158000.0
            val stacks = objects.values.filter { it.name == "AnimationStack" }
            for (stack in stacks) {
                val sid = stack.props[0] as Long
                val layer = children(sid).map { it.first }.firstOrNull { objects[it]?.name == "AnimationLayer" } ?: continue
                // curve nodes on models: model → (T|R|S) → x, y, z curves
                class Ch(val times: LongArray, val values: FloatArray)
                val anim = HashMap<Long, HashMap<String, Array<Ch?>>>()
                var t0 = Long.MAX_VALUE; var t1 = Long.MIN_VALUE
                for ((cn, _) in children(layer)) {
                    val node = objects[cn] ?: continue
                    if (node.name != "AnimationCurveNode") continue
                    val target = parents(cn).firstOrNull { objects[it.first]?.name == "Model" } ?: continue
                    val prop = target.second ?: continue
                    val slot = when { prop.contains("Translation") -> "T"; prop.contains("Rotation") -> "R"; prop.contains("Scaling") -> "S"; else -> continue }
                    val axes = arrayOfNulls<Ch>(3)
                    for ((cv, cp) in children(cn)) {
                        val c = objects[cv] ?: continue
                        if (c.name != "AnimationCurve") continue
                        val ax = when (cp) { "d|X" -> 0; "d|Y" -> 1; "d|Z" -> 2; else -> continue }
                        val times = c.child("KeyTime")?.props?.getOrNull(0) as? LongArray ?: continue
                        val vals = (c.child("KeyValueFloat")?.props?.getOrNull(0) as? FloatArray) ?: (c.child("KeyValueFloat")?.props?.getOrNull(0) as? DoubleArray)?.let { d -> FloatArray(d.size) { d[it].toFloat() } } ?: continue
                        if (times.isEmpty()) continue
                        axes[ax] = Ch(times, vals); t0 = minOf(t0, times.first()); t1 = maxOf(t1, times.last())
                    }
                    anim.getOrPut(target.first) { HashMap() }[slot] = axes
                }
                if (anim.isEmpty() || t1 <= t0) continue
                val fps = 30f
                val n = minOf(1200, ((t1 - t0) / second * fps).toInt() + 1)
                fun sample(c: Ch, t: Long): Float {
                    val ts = c.times; if (t <= ts[0]) return c.values[0]; if (t >= ts[ts.size - 1]) return c.values[ts.size - 1]
                    var lo = 0; var hi = ts.size - 1
                    while (hi - lo > 1) { val m = (lo + hi) / 2; if (ts[m] <= t) lo = m else hi = m }
                    val f = ((t - ts[lo]).toDouble() / (ts[hi] - ts[lo]).toDouble()).toFloat()
                    return c.values[lo] + (c.values[hi] - c.values[lo]) * f
                }
                val frames = ArrayList<Array<FloatArray?>>()
                for (k in 0 until n) {
                    val t = t0 + (k / fps * second).toLong()
                    val locals = HashMap<Long, FloatArray>()
                    for ((id, ch) in anim) {
                        val x = xf(id)
                        fun get(slot: String, d: DoubleArray): DoubleArray = ch[slot]?.let { a -> DoubleArray(3) { i -> a[i]?.let { sample(it, t).toDouble() } ?: d[i] } } ?: d
                        locals[id] = local(x, get("T", x.t), get("R", x.r), get("S", x.s))
                    }
                    val cache = HashMap<Long, FloatArray>()
                    frames += Array(scene.joints.size) { j -> world(jointIds[j], locals, cache) }
                }
                scene.anims += Scene3D.Anim(nameOf(stack).ifBlank { "Take" }, fps, frames)
            }
        }

        fun scene(): Scene3D {
            scene.name = name
            skeleton()
            objects.filter { it.value.name == "Geometry" && kind(it.value) == "Mesh" }.keys.forEach { g -> runCatching { mesh(g) }.onFailure { scene.notes += "A mesh couldn't be read (${it.message})" } }
            runCatching { animations() }.onFailure { scene.notes += "Its animation couldn't be read (${it.message})" }
            // the file's axes and units → metres, y up, facing +z
            val gs = root.child("GlobalSettings")?.p70() ?: emptyMap()
            fun gi(n: String, d: Int) = (gs[n]?.getOrNull(0) as? Number)?.toInt() ?: d
            val unit = ((gs["UnitScaleFactor"]?.getOrNull(0) as? Number)?.toFloat() ?: 1f) / 100f
            val upA = gi("UpAxis", 1); val upS = gi("UpAxisSign", 1).toFloat(); val frA = gi("FrontAxis", 2); val frS = gi("FrontAxisSign", 1).toFloat(); val coA = gi("CoordAxis", 0); val coS = gi("CoordAxisSign", 1).toFloat()
            val m = Mat.identity()
            if (setOf(upA, frA, coA).size == 3) {
                // rows: our x, y, z in the file's axes
                for (c in 0 until 3) { m[c * 4] = 0f; m[c * 4 + 1] = 0f; m[c * 4 + 2] = 0f }
                m[coA * 4] = coS; m[upA * 4 + 1] = upS; m[frA * 4 + 2] = frS
                // keep it right-handed
                val det = m[0] * (m[5] * m[10] - m[9] * m[6]) - m[4] * (m[1] * m[10] - m[9] * m[2]) + m[8] * (m[1] * m[6] - m[5] * m[2])
                if (det < 0f) { m[coA * 4] = -m[coA * 4] }
            }
            scene.transform(Mat.mul(Mat.scale(unit, unit, unit), m))
            return scene
        }
    }
}
