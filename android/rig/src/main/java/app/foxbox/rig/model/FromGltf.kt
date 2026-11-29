package app.foxbox.rig.model

import app.foxbox.rig.make.Gltf
import app.foxbox.rig.make.M4

/**
 * glTF 2.0 (.glb, or .gltf with its files beside it): Meshy's GLB, and what Blender, Sketchfab and
 * most tools export. Already metres, y up, facing +z.
 */
object FromGltf {
    fun read(bytes: ByteArray, name: String = "Model", sibling: (String) -> ByteArray? = { null }): Scene3D {
        val g = Gltf.read(bytes, sibling)
        g.unsupported.takeIf { it.isNotEmpty() }?.let { throw IllegalArgumentException("this model needs ${it.joinToString()} (for example Draco compression), which can't be read here; export it again without it") }
        val scene = Scene3D(); scene.name = name; scene.credit = g.credit
        val rest = g.restWorld()
        // joints: every joint of every skin, parents before children
        val jointNodes = LinkedHashSet<Int>()
        for (s in g.skins) for (j in s.joints) if (j in g.nodes.indices) jointNodes += j
        fun depth(n: Int): Int { var d = 0; var p = g.nodes[n].parent; while (p >= 0 && d < 256) { d++; p = g.nodes[p].parent }; return d }
        val order = jointNodes.sortedBy { depth(it) }
        val jointOf = HashMap<Int, Int>()
        for (n in order) {
            var p = g.nodes[n].parent; var par = -1
            while (p >= 0) { val j = jointOf[p]; if (j != null) { par = j; break }; p = g.nodes[p].parent }
            jointOf[n] = scene.joints.size
            scene.joints += Scene3D.Joint(g.nodes[n].name.substringAfterLast(':').ifBlank { "bone" }, par, rest[n])
        }
        // materials
        val mats = g.materials.map { m ->
            val pic = if (m.texture >= 0) g.textureBytes(m.texture) else null
            scene.materials += Scene3D.Material(m.name, if (pic != null) floatArrayOf(m.color[0], m.color[1], m.color[2], m.color[3]) else m.color, pic, m.mask, m.cutoff)
            scene.materials.size - 1
        }
        var plain = -1
        fun matOf(i: Int): Int = mats.getOrNull(i) ?: run { if (plain < 0) { scene.materials += Scene3D.Material("plain", floatArrayOf(0.8f, 0.8f, 0.8f, 1f), null); plain = scene.materials.size - 1 }; plain }
        // meshes, in the rest pose (skinned ones moved by their joints' rest × inverse bind)
        for ((ni, node) in g.nodes.withIndex()) {
            if (node.mesh < 0) continue
            val skin = g.skins.getOrNull(node.skin)
            var holder = node.parent; while (holder >= 0 && holder !in jointOf) holder = g.nodes[holder].parent
            for (p in runCatching { g.meshPrims(node.mesh) }.getOrElse { emptyList() }) {
                val n = p.pos.size / 3
                val pos = FloatArray(n * 3); val nrm = p.nrm?.let { FloatArray(n * 3) }
                val skinned = skin != null && p.joints != null && p.weights != null
                val vj = IntArray(n * 4); val vw = FloatArray(n * 4)
                for (i in 0 until n) {
                    val x = p.pos[i * 3]; val y = p.pos[i * 3 + 1]; val z = p.pos[i * 3 + 2]
                    if (skinned) {
                        var sw = 0f; val q = FloatArray(3); val nq = FloatArray(3)
                        for (k in 0 until 4) {
                            val w = p.weights!![i * 4 + k]; if (w <= 0f) continue
                            val jn = skin!!.joints.getOrElse(p.joints!![i * 4 + k]) { -1 }
                            val j = jointOf[jn] ?: continue
                            val m = M4.mul(rest[jn], skin.ibm[p.joints[i * 4 + k]])
                            val r = M4.point(m, x, y, z); for (c in 0 until 3) q[c] += r[c] * w
                            p.nrm?.let { a -> val d = M4.dir(m, a[i * 3], a[i * 3 + 1], a[i * 3 + 2]); for (c in 0 until 3) nq[c] += d[c] * w }
                            vj[i * 4 + k] = j; vw[i * 4 + k] = w; sw += w
                        }
                        if (sw > 1e-6f) { for (c in 0 until 3) { pos[i * 3 + c] = q[c] / sw; nrm?.set(i * 3 + c, nq[c] / sw) }; for (k in 0 until 4) vw[i * 4 + k] /= sw; continue }
                    }
                    val r = M4.point(rest[ni], x, y, z); for (c in 0 until 3) pos[i * 3 + c] = r[c]
                    p.nrm?.let { a -> val d = M4.dir(rest[ni], a[i * 3], a[i * 3 + 1], a[i * 3 + 2]); for (c in 0 until 3) nrm!![i * 3 + c] = d[c] }
                    // a mesh with no skin rides on the joint it hangs from (a hat, a sword)
                    jointOf[holder]?.let { vj[i * 4] = it; vw[i * 4] = 1f }
                }
                val anyJoint = skinned || jointOf[holder] != null
                scene.parts += Scene3D.Part(pos, nrm, p.uv, p.col, if (anyJoint) vj else null, if (anyJoint) vw else null, p.idx, matOf(p.material))
            }
        }
        // animations: every joint's world matrix, 30 times a second
        for (a in g.anims.take(32)) {
            if (a.length <= 0f) continue
            val fps = 30f
            val n = minOf(1200, (a.length * fps).toInt() + 1)
            val frames = ArrayList<Array<FloatArray?>>(n)
            for (k in 0 until n) {
                val world = g.world(g.posedLocal(a, minOf(a.length, k / fps)))
                frames += Array(scene.joints.size) { j -> world[order[j]] }
            }
            scene.anims += Scene3D.Anim(a.name.ifBlank { "Move" }, fps, frames)
        }
        return scene
    }
}
