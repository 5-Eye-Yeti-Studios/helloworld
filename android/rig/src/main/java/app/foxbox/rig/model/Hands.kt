package app.foxbox.rig.model

import app.foxbox.rig.Body
import app.foxbox.rig.M3
import app.foxbox.rig.Pose
import app.foxbox.rig.Rig
import app.foxbox.rig.RigSolver
import app.foxbox.rig.V3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Hands. Finding them (a person's hands are found with the rest of the body, fingers and thumb by name
 * or by shape), rigging the fingers of a hand that came without them (a "mitten": the fingers are
 * found in the mesh, where they part, each given three bones and the hand's weight passed along them),
 * and hand poses that touch nothing but the hands.
 */
object Hands {
    /** For testing: hears what the finger finder measured. */
    var debug: ((String) -> Unit)? = null
    var plot: ((List<FloatArray>) -> Unit)? = null
    /** Which hands have no finger bones (0 its left, 1 its right). */
    fun missingFingers(rig: Rig): List<Int> {
        val body = Body(rig)
        if (body.kind != Body.Kind.PERSON) return emptyList()
        return (0..1).filter { i -> body.hand[i] >= 0 && body.digits.values.none { it.side == i } }
    }

    /**
     * Fingers for the hands that have none: in each hand's mesh, where the fingers part from the palm
     * and from each other (or, where they're joined as a mitten, the hand's width shared out), each
     * finger's line, three bones along it, and a thumb; the hand's points passed on to them, blending at
     * every joint.
     */
    fun rigFingers(rig: Rig, model: Model3D, sides: List<Int> = missingFingers(rig)): Rigging.Result {
        var cur = Rigging.Result(rig, model)
        for (side in sides) cur = rigHand(cur.rig, cur.model, side) ?: cur
        return cur
    }

    private class Finger(val name: String, val joints: List<V3>, val tip: V3, val radius: Float)

    /**
     * A part of the hand that sticks out (a finger, a thumb, a mitten's fingers together): the point at its
     * end, how far each of its points is from there over the skin, how far back it reaches before it widens
     * into the hand, its points, how thick it is, and the middle of its slice at a distance from its end.
     */
    private class Prong(val tip: Int, val g: Map<Int, Float>, val reach: Float, val verts: Set<Int>, val radius: Float, val centre: (Float) -> V3?,
                        val web: Float, val atWeb: Set<Int>, val line: List<Pair<Float, V3>>) {
        /** The point `x` along the part's middle line from its end (past where it meets the hand, carried on straight). */
        fun along(x: Float): V3 {
            if (line.size < 2) return line.firstOrNull()?.second ?: V3.ZERO
            for (i in 1 until line.size) if (line[i].first >= x) {
                val (x0, p0) = line[i - 1]; val (x1, p1) = line[i]
                return p0 + (p1 - p0) * ((x - x0) / (x1 - x0).coerceAtLeast(1e-9f)).coerceIn(0f, 1f)
            }
            val last = line.last(); val back = line.lastOrNull { it.first <= last.first - 0.4f * last.first } ?: line[line.size - 2]
            val dir = (last.second - back.second).let { if (it.length() > 1e-6f) it.normal() else V3.ZERO }
            return last.second + dir * (x - last.first)
        }
        val length get() = line.lastOrNull()?.first ?: 0f
    }

    private fun smooth(e0: Float, e1: Float, x: Float): Float { val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    private fun rigHand(rig: Rig, model: Model3D, side: Int): Rigging.Result? {
        val body = Body(rig)
        val h = body.hand[side]; if (h < 0) return null
        val hb = rig.bones[h]
        val nv = model.vertices
        // the hand's own points (held mostly by the hand)
        val mine = (0 until nv).filter { v -> var bb = -1; var bw = -1f; for (q in 0 until 4) { val w = model.weight[v * 4 + q]; if (w > bw) { bw = w; bb = model.bone[v * 4 + q].toInt() } }; bb == h }
        if (mine.size < 30) return null
        fun pt(v: Int) = V3(model.pos[v * 3], model.pos[v * 3 + 1], model.pos[v * 3 + 2])
        fun centroid(vs: Collection<Int>): V3 {
            var x = 0.0; var y = 0.0; var z = 0.0
            for (v in vs) { x += model.pos[v * 3]; y += model.pos[v * 3 + 1]; z += model.pos[v * 3 + 2] }
            val k = vs.size.coerceAtLeast(1).toDouble(); return V3((x / k).toFloat(), (y / k).toFloat(), (z / k).toFloat())
        }
        val w0 = hb.head
        // along the hand: from the wrist towards its farthest points (the longest fingertips), which a hand
        // bone's own line needn't follow (a rest pose's bent wrist, a bone made for fingers it no longer has)
        val d = run {
            val d0 = (hb.tail - hb.head).let { if (it.length() > 1e-6f) it.normal() else (hb.head - rig.bones[body.lower[side]].head).normal() }
            val far = mine.sortedByDescending { (pt(it) - w0).dot(d0).coerceAtLeast(0f) + (pt(it) - w0).length() }.take(max(6, mine.size / 12))
            val v = centroid(far) - w0
            if (v.length() > 1e-5f && v.normal().dot(d0) > 0.3f) v.normal() else d0
        }
        val s = HashMap<Int, Float>(); for (v in mine) s[v] = (pt(v) - w0).dot(d)
        val len = mine.maxOf { s[it]!! }
        if (len < 1e-4f) return null

        // the mesh: which points touch which (its own edges); points at the same place are one (a mesh
        // splits its points along its picture's seams)
        val mineSet = mine.toHashSet()
        val q = (len * 0.002f).coerceAtLeast(1e-5f)
        val weld = HashMap<Long, Int>(); val same = HashMap<Int, Int>()
        for (v in mine) {
            val p = pt(v)
            val key = (Math.round(p.x / q).toLong() * 73856093L) xor (Math.round(p.y / q).toLong() * 19349663L) xor (Math.round(p.z / q).toLong() * 83492791L)
            same[v] = weld.getOrPut(key) { v }
        }
        val adj = HashMap<Int, MutableSet<Int>>()
        fun link(x: Int, y: Int) { if (x != y) { adj.getOrPut(x) { HashSet() } += y; adj.getOrPut(y) { HashSet() } += x } }
        for (tIdx in 0 until model.tri.size / 3) {
            val x = model.tri[tIdx * 3]; val y = model.tri[tIdx * 3 + 1]; val z = model.tri[tIdx * 3 + 2]
            if (x !in mineSet || y !in mineSet || z !in mineSet) continue
            link(x, y); link(y, z); link(z, x)
        }
        for (v in mine) link(v, same[v]!!)
        // a hand made of separate pieces (a robot's finger segments, a glove over a hand) is joined where its pieces
        // come closest: each piece to its nearest, as few joins as join them all (shortest first)
        val comp = HashMap<Int, Int>(); var nc = 0
        for (v0 in mine) {
            if (v0 in comp) continue
            val q0 = ArrayDeque<Int>(); q0.add(v0); comp[v0] = nc
            while (q0.isNotEmpty()) { val v = q0.removeFirst(); for (u in adj[v] ?: emptySet<Int>()) if (u !in comp) { comp[u] = nc; q0.add(u) } }
            nc++
        }
        val bridges = HashSet<Long>()
        run {
            if (nc < 2 || nc > 400) return@run
            val r = 0.12f * len
            val cell = HashMap<Long, MutableList<Int>>()
            fun key(x: Int, y: Int, z: Int) = (x.toLong() * 73856093L) xor (y.toLong() * 19349663L) xor (z.toLong() * 83492791L)
            fun ci(f: Float) = kotlin.math.floor(f / r).toInt()
            for (v in mine) { val p = pt(v); cell.getOrPut(key(ci(p.x), ci(p.y), ci(p.z))) { ArrayList() } += v }
            // for each two pieces near each other, their closest pairs of points
            val pairs = HashMap<Long, MutableList<Triple<Float, Int, Int>>>()
            for (v in mine) {
                val p = pt(v); val cv = comp[v]!!
                val best = HashMap<Int, Pair<Float, Int>>()
                for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) for (u in cell[key(ci(p.x) + dx, ci(p.y) + dy, ci(p.z) + dz)] ?: continue) {
                    val cu = comp[u]!!; if (cu <= cv) continue
                    val dd = (pt(u) - p).length(); if (dd > r) continue
                    if (dd < (best[cu]?.first ?: Float.MAX_VALUE)) best[cu] = dd to u
                }
                for ((cu, b) in best) pairs.getOrPut(cv.toLong() * 100000L + cu) { ArrayList() } += Triple(b.first, v, b.second)
            }
            val par = IntArray(nc) { it }
            fun find(x: Int): Int { var y = x; while (par[y] != y) { par[y] = par[par[y]]; y = par[y] }; return y }
            for ((k, list) in pairs.entries.sortedBy { e -> e.value.minOf { it.first } }) {
                val a0 = find((k / 100000L).toInt()); val b0 = find((k % 100000L).toInt())
                if (a0 == b0) continue
                par[a0] = b0
                for ((_, x, y) in list.sortedBy { it.first }.take(8)) { link(x, y); bridges += x.toLong() * nv + y; bridges += y.toLong() * nv + x }
            }
        }
        /** How far over the skin each point is from the nearest of `from` (only as far as `limit`). */
        fun geodesic(from: Collection<Int>, limit: Float = Float.MAX_VALUE): HashMap<Int, Float> {
            val dist = HashMap<Int, Float>()
            val pq = java.util.PriorityQueue<Pair<Float, Int>>(compareBy { it.first })
            for (f in from) { dist[f] = 0f; pq.add(0f to f) }
            while (pq.isNotEmpty()) {
                val (dv, v) = pq.poll()
                if (dv > (dist[v] ?: Float.MAX_VALUE) || dv > limit) continue
                val pv = pt(v)
                for (u in adj[v] ?: emptySet<Int>()) {
                    val nd = dv + (pt(u) - pv).length()
                    if (nd <= limit && nd < (dist[u] ?: Float.MAX_VALUE)) { dist[u] = nd; pq.add(nd to u) }
                }
            }
            return dist
        }

        // the hand's ends: the points farthest over the skin from the wrist, each the farthest of its neighbourhood
        val wrist = mine.filter { s[it]!! < 0.06f * len }.ifEmpty { mine.sortedBy { s[it]!! }.take(12) }
        val gw = geodesic(wrist)
        val gMax = gw.values.maxOrNull() ?: return null
        val ends = gw.keys.filter { v -> val g = gw[v]!!; g > 0.35f * gMax && (adj[v] ?: emptySet<Int>()).all { u -> (gw[u] ?: 0f) <= g } }
            .sortedByDescending { gw[it]!! }.take(240)
        val tips = ArrayList<Int>()
        for (c in ends) { if (tips.size >= 16) break; if (tips.isEmpty() || geodesic(listOf(c), 0.2f * len).keys.none { it in tips }) tips += c }
        // each end's part: going back from the end over the skin, its slices stay as thick as near the end
        // until it meets the hand (or the next finger) and widens
        val step = 0.02f * len
        fun prong(tip: Int): Prong? {
            val limit = 0.9f * len
            val g = geodesic(listOf(tip), limit)
            val nR = (limit / step).toInt() + 1
            val rings = Array(nR) { ArrayList<Int>() }
            for ((v, x) in g) rings[min(nR - 1, (x / step).toInt())] += v
            val ws = rings.map { r -> if (r.size < 3) -1f else { val c = centroid(r); r.maxOf { (pt(it) - c).length() } } }
            val refs = (3..8).map { ws[it] }.filter { it > 0f }.sorted()
            if (refs.size < 3) return null
            val ref = refs[refs.size / 2]
            var reach = -1f
            for (k in 6 until nR - 1) if (ws[k] > ref * 1.7f) { reach = k * step; break }
            if (reach < 0f) return null
            // where it starts to meet the hand: the first slice that stays wider than near the end
            var webK = (reach / step).toInt()
            for (k in 6 until min(webK, nR - 3)) if (ws[k] > ref * 1.35f && ws[k + 1] > ref * 1.3f && ws[k + 2] > ref * 1.3f) { webK = k; break }
            // its middle line: the middle of each slice (each with its neighbours, to steady it) out from the end, measured
            // straight (going over the skin from point to point makes it seem longer than it is)
            val line = ArrayList<Pair<Float, V3>>(); line += 0f to pt(tip)
            for (k in 1..webK) {
                val vs = (max(0, k - 1)..min(nR - 1, k + 1)).flatMap { rings[it] }
                if (vs.size < 4) continue
                val c = centroid(vs); val prev = line.last()
                line += (prev.first + (c - prev.second).length()) to c
            }
            val verts = g.filterValues { it < reach }.keys
            val atWeb = g.filterValues { it < webK * step }.keys
            val centre: (Float) -> V3? = { at -> val vs = g.filter { abs(it.value - at) < step * 1.5f }.keys; if (vs.size < 3) null else centroid(vs) }
            return Prong(tip, g, reach, verts, ref, centre, webK * step, atWeb, line)
        }
        // the parts: long for their thickness (a bump, a bolt, a knuckle isn't a finger), the most finger-like first,
        // the same part found from two of its ends (a mitten's) counted once; five at most
        val found = tips.mapNotNull { t -> prong(t)?.takeIf { it.reach >= 0.15f * len && it.reach >= 2.5f * it.radius } }
            .sortedByDescending { it.reach / it.radius }
        val prongs = ArrayList<Prong>()
        for (p in found) {
            if (prongs.size >= 5) break
            if (prongs.any { o -> o.verts.count { it in p.verts } > 0.3f * min(o.verts.size, p.verts.size) }) continue
            prongs += p
        }
        // the thumb: the part that meets the hand nearest the wrist, reaches least far along it, points most
        // off its line and is thickest
        fun baseOf(p: Prong) = p.centre(p.reach - step) ?: centroid(p.verts)
        val baseS = prongs.associateWith { (baseOf(it) - w0).dot(d) }
        val score = prongs.associateWith { p ->
            val dir = (pt(p.tip) - baseOf(p)).let { if (it.length() > 1e-6f) it.normal() else d }
            (baseS[p]!! + s[p.tip]!! - 2f * p.radius) / len + 0.6f * dir.dot(d)
        }
        val ranked = prongs.sortedBy { score[it]!! }
        val thumb = ranked.firstOrNull()?.takeIf { t ->
            val others = prongs.filter { it !== t }
            when {
                others.isEmpty() -> s[t.tip]!! < 0.8f * len
                // a thumb and a mitten: the thumb meets the hand well short of it
                others.size == 1 -> baseS[t]!! < baseS[others[0]]!! - 0.06f * len
                // a thumb and fingers: clearly the most thumb-like
                else -> score[ranked[1]]!! - score[t]!! > 0.12f || baseS[t]!! < others.minOf { baseS[it]!! } - 0.06f * len
            }
        }
        // fingers modelled apart (two or more, past the thumb), else a mitten: the fingers in one
        var fingerProngs = prongs.filter { it !== thumb }
        if (fingerProngs.size < 2) fingerProngs = emptyList()
        if (fingerProngs.size > 4) fingerProngs = fingerProngs.sortedByDescending { it.reach }.take(4)

        // the palm's facing (the hand's thinnest way) and across it, the thumb's way positive
        val inward = if (side == 0) V3(-1f, 0f, 0f) else V3(1f, 0f, 0f)
        val want = V3(0f, -1f, 0f) + inward * 0.6f
        var n = thinnest(mine.map { pt(it) }, d) ?: (want - d * d.dot(want)).normal()
        if (n.dot(want) < 0f) n = n * -1f
        val across = n.cross(d).normal()
        val thumbWay = when {
            thumb != null -> {
                val rest = if (fingerProngs.isNotEmpty()) centroid(fingerProngs.flatMap { it.verts }) else centroid(mine.filter { s[it]!! > 0.6f * len && it !in thumb.verts })
                if ((centroid(thumb.verts) - rest).dot(across) >= 0f) 1f else -1f
            }
            // a hand resting at the side, or out in a T, has its thumb forwards
            else -> if (across.dot(V3(0f, 0f, 1f)) >= 0f) 1f else -1f
        }
        val a = HashMap<Int, Float>(); for (v in mine) a[v] = (pt(v) - w0).dot(across) * thumbWay

        val sideName = if (side == 0) "Left" else "Right"
        val names = when (fingerProngs.size) { 2 -> listOf("Index", "Pinky"); 3 -> listOf("Index", "Middle", "Pinky"); else -> listOf("Index", "Middle", "Ring", "Pinky") }
        val fingers = ArrayList<Finger>()
        // weights to give: each point's share for each new finger (by its place in `fingers`, and how far along)
        val share = HashMap<Int, MutableList<Triple<Int, Float, Float>>>()   // v -> (finger, weight, x along 0..3)
        fun give(v: Int, f: Int, w: Float, x: Float) { if (w > 1e-3f) share.getOrPut(v) { ArrayList() } += Triple(f, w, x) }
        /** Where a point is along a finger's line (0 at its knuckle … 3 at its tip, by bone), and how far from it. */
        fun along(fg: Finger, p: V3): Pair<Float, Float> {
            val pts = fg.joints + fg.tip
            var best = 0f; var bd = Float.MAX_VALUE
            for (sg in 0 until 3) {
                val aa = pts[sg]; val ab = pts[sg + 1] - aa; val l2 = ab.dot(ab).coerceAtLeast(1e-12f)
                val t = (p - aa).dot(ab) / l2
                val dd = (p - (aa + ab * t.coerceIn(0f, 1f))).length()
                if (dd < bd) { bd = dd; best = sg + t.coerceIn(if (sg == 0) -1f else 0f, if (sg == 2) 1.2f else 1f) }
            }
            return best to bd
        }

        if (fingerProngs.isNotEmpty()) {
            // fingers apart: each its own part, its joints at a finger's proportions back from its end
            // (the knuckle a little past where it meets the hand, as a finger's web is past its knuckle)
            val ordered = fingerProngs.sortedByDescending { p -> p.verts.sumOf { a[it]!!.toDouble() } / p.verts.size }
            for ((k, p) in ordered.withIndex()) {
                // its whole length: from its end to where it's found to meet the hand is most of it (the knuckle is
                // a little further in; the skin between the fingers reaches past it)
                val fl = p.length / 0.85f
                val fg = Finger("${sideName}Hand${names[min(k, names.size - 1)]}", listOf(p.along(fl), p.along(fl * 0.56f), p.along(fl * 0.26f)), pt(p.tip), p.radius)
                fingers += fg
                for (v in p.atWeb) give(v, fingers.size - 1, 1f, along(fg, pt(v)).first.coerceAtLeast(0.2f))
            }
        } else {
            // a mitten: where its fingers would part (or a hand's proportions), its width shared out in four
            val rest = mine.filter { v -> thumb == null || v !in thumb.verts }
            val farA = rest.filter { s[it]!! > 0.75f * len }.map { a[it]!! }.sorted().ifEmpty { return null }
            val a0 = farA[(farA.size * 0.02f).toInt()]; val a1 = farA[((farA.size - 1) * 0.98f).toInt()]
            val knuckle = 0.52f * len
            val w = (a1 - a0) / 4f
            val lanes = (0 until 4).map { k -> a1 - (k + 0.5f) * w }
            for ((k, mid) in lanes.withIndex()) {
                val vs = rest.filter { v -> s[v]!! >= knuckle && abs(a[v]!! - mid) < w * 0.5f }
                if (vs.size < 4) continue
                val tip = vs.maxOf { s[it]!! }; val flen = tip - knuckle
                fun mid(at: Float): V3 { val sl = vs.filter { abs(s[it]!! - at) < flen * 0.12f + 1e-5f }.ifEmpty { vs }; return centroid(sl) }
                val fg = Finger("${sideName}Hand${names[k]}", listOf(mid(knuckle + flen * 0.02f), mid(knuckle + flen * 0.48f), mid(knuckle + flen * 0.76f)), mid(tip - flen * 0.02f), w * 0.5f)
                fingers += fg
            }
            // each point between two lanes shared between them, so the mitten bends without tearing
            if (fingers.size == 4) for (v in rest) {
                val u = (a1 - a[v]!!) / w - 0.5f   // 0 at the first lane's middle … 3 at the last
                val k0 = u.toInt().coerceIn(0, 3); val k1 = (k0 + 1).coerceAtMost(3); val f = (u - k0).coerceIn(0f, 1f)
                val wk = if (u < 0f) 1f else 1f - smooth(0.3f, 0.7f, f)
                for ((fk, ww) in listOf(k0 to wk, k1 to 1f - wk)) {
                    if (ww <= 0f) continue
                    val (x, dd) = along(fingers[fk], pt(v))
                    if (x < -0.6f || dd > w * 1.6f) continue
                    give(v, fk, ww * smooth(-0.45f, 0.15f, x), x)
                }
            }
        }
        // the palm round each knuckle follows its finger a little
        if (fingerProngs.isNotEmpty()) for (v in mine) {
            if (share.containsKey(v)) continue
            var bk = -1; var bd = Float.MAX_VALUE; var bx = 0f
            for ((k, fg) in fingers.withIndex()) { val (x, dd) = along(fg, pt(v)); if (x > -0.6f && dd < fg.radius * 2.2f && dd < bd) { bd = dd; bk = k; bx = x } }
            if (bk >= 0) give(v, bk, smooth(-0.45f, 0.15f, bx), bx)
        }
        // the thumb: three bones from where it starts in the palm (near the wrist) to its end
        if (thumb != null) {
            val lp = thumb.reach; val off = 0.57f * thumb.radius
            val tipP = pt(thumb.tip)
            val c90 = thumb.centre(lp * 0.9f) ?: centroid(thumb.verts); val c50 = thumb.centre(lp * 0.5f) ?: tipP
            val back = (c90 - c50).let { if (it.length() > 1e-6f) it.normal() else d * -1f }
            val mcp = c90
            val ip = thumb.centre(lp * 0.42f + off) ?: (mcp + (tipP - mcp) * 0.5f)
            // where it starts: out past its knuckle as far again as most of its length, drawn in towards the
            // heel of the hand on its side (a thumb's root is deep in the palm)
            val heelWidth = run { val xs = mine.filter { s[it]!! in (0.1f * len)..(0.3f * len) }.map { a[it]!! }; if (xs.isEmpty()) 0f else xs.max() - xs.min() }
            val heel = w0 + d * (0.18f * len) + across * (thumbWay * 0.28f * heelWidth)
            var cmc = (mcp + back * (0.75f * lp)) * 0.6f + heel * 0.4f
            val cs = (cmc - w0).dot(d); if (cs < 0.06f * len) cmc = cmc + d * (0.06f * len - cs)
            val fg = Finger("${sideName}HandThumb", listOf(cmc, mcp, ip), tipP, thumb.radius)
            fingers += fg
            val ti = fingers.size - 1
            for (v in thumb.verts) { share.remove(v); give(v, ti, 1f, along(fg, pt(v)).first.coerceAtLeast(0.2f)) }
            // the ball of the thumb (the palm along its first bone) goes with it, less so away from it
            for (v in mine) {
                if (v in thumb.verts) continue
                val (x, dd) = along(fg, pt(v))
                if (x < -0.3f || x > 1.2f) continue
                val k = smooth(-0.25f, 0.35f, x) * (1f - smooth(1.4f * thumb.radius, 2.8f * thumb.radius, dd))
                if (k <= 0.02f) continue
                val cur = share[v]?.maxOfOrNull { it.second } ?: 0f
                if (k > cur) { share.remove(v); give(v, ti, k, x) }
            }
        }
        plot?.invoke(mine.map { v -> floatArrayOf(s[v]!!, a[v]!!, (share[v]?.maxByOrNull { it.second }?.first ?: -1).toFloat()) })
        debug?.invoke("scores: " + prongs.joinToString { "%.2f".format(score[it]!!) })
        debug?.invoke("side $side: verts ${mine.size} len $len tips ${tips.size} prongs ${prongs.joinToString { "%.2f/%.3f".format(it.reach / len, it.radius / len) }} " +
            "thumb ${thumb?.verts?.size} fingers ${fingerProngs.size} shared ${share.size}")
        if (fingers.isEmpty()) return null

        // the new bones: three a finger, each hanging from the one before, the first from the hand
        val names2 = rig.bones.map { it.name }.toMutableList(); val parents = rig.bones.map { it.parent }.toMutableList(); val heads = rig.bones.map { it.head }.toMutableList()
        val from = rig.bones.indices.toMutableList(); val tails = HashMap<Int, V3>()
        val firstBone = IntArray(fingers.size)
        for ((fi, fg) in fingers.withIndex()) {
            firstBone[fi] = names2.size
            for (j in 0 until 3) { names2 += "${fg.name}${j + 1}"; parents += if (j == 0) h else names2.size - 2; heads += fg.joints[j]; from += -1 }
            tails[firstBone[fi] + 2] = fg.tip
        }
        // the hand's own line: to its fingers' knuckles
        val knuckles = fingers.filter { !it.name.endsWith("Thumb") }.map { it.joints[0] }
        if (knuckles.isNotEmpty()) tails[h] = V3(knuckles.map { it.x }.average().toFloat(), knuckles.map { it.y }.average().toFloat(), knuckles.map { it.z }.average().toFloat())
        val bone = model.bone.copyOf(); val weight = model.weight.copyOf()
        for ((v, list) in share) {
            // each finger's share passed along its bones, blending at the joints
            val add = HashMap<Int, Float>(); var total = 0f
            for ((fi, w, x0) in list) {
                val x = x0.coerceIn(0f, 3f)
                val ws = FloatArray(3)
                when {
                    x < 0.85f -> ws[0] = 1f
                    x < 1.15f -> { val k = smooth(0.85f, 1.15f, x); ws[0] = 1 - k; ws[1] = k }
                    x < 1.85f -> ws[1] = 1f
                    x < 2.15f -> { val k = smooth(1.85f, 2.15f, x); ws[1] = 1 - k; ws[2] = k }
                    else -> ws[2] = 1f
                }
                for (j in 0 until 3) if (ws[j] > 0f) add[firstBone[fi] + j] = (add[firstBone[fi] + j] ?: 0f) + w * ws[j]
                total += w
            }
            total = total.coerceAtMost(1f)
            if (total < 1f) for (q2 in 0 until 4) { val b = bone[v * 4 + q2].toInt(); val ww = weight[v * 4 + q2]; if (ww > 0f) add[b] = (add[b] ?: 0f) + ww * (1f - total) }
            val top = add.entries.sortedByDescending { it.value }.take(4)
            val sum = top.sumOf { it.value.toDouble() }.toFloat().coerceAtLeast(1e-6f)
            for (q2 in 0 until 4) { val e = top.getOrNull(q2); bone[v * 4 + q2] = (e?.key ?: 0).toShort(); weight[v * 4 + q2] = (e?.value ?: 0f) / sum }
        }
        // points the skin doesn't reach (a nail, a separate piece) go as the nearest point that's reached
        val reached = mine.filter { it in gw }
        if (reached.isNotEmpty()) for (v in mine) if (v !in gw) {
            val p = pt(v); val near = reached.minByOrNull { (pt(it) - p).length() } ?: continue
            for (q2 in 0 until 4) { bone[v * 4 + q2] = bone[near * 4 + q2]; weight[v * 4 + q2] = weight[near * 4 + q2] }
        }
        // smoothed over the skin (the mesh's own edges, not the joins between pieces), so no edge goes from all one
        // bone to all another: between fingers, and across a joint where the mesh is coarse
        run {
            val region = mine.filter { s[it]!! > 0.05f * len }
            val cur = HashMap<Int, Map<Int, Float>>()
            fun read(v: Int): Map<Int, Float> = cur[v] ?: HashMap<Int, Float>().also { o -> for (q2 in 0 until 4) { val w = weight[v * 4 + q2]; if (w > 0f) o[bone[v * 4 + q2].toInt()] = (o[bone[v * 4 + q2].toInt()] ?: 0f) + w } }
            for (v in mine) cur[v] = read(v)
            repeat(4) {
                val next = HashMap<Int, Map<Int, Float>>()
                for (v in region) {
                    val nb = (adj[v] ?: emptySet<Int>()).filter { u -> u in cur && (v.toLong() * nv + u) !in bridges }
                    if (nb.isEmpty()) continue
                    val o = HashMap<Int, Float>()
                    for ((b, w) in cur[v]!!) o[b] = w * 0.5f
                    val k = 0.5f / nb.size
                    for (u in nb) for ((b, w) in cur[u]!!) o[b] = (o[b] ?: 0f) + w * k
                    next[v] = o
                }
                cur.putAll(next)
            }
            for (v in region) {
                val top = cur[v]!!.entries.sortedByDescending { it.value }.take(4)
                val sum = top.sumOf { it.value.toDouble() }.toFloat().coerceAtLeast(1e-6f)
                for (q2 in 0 until 4) { val e = top.getOrNull(q2); bone[v * 4 + q2] = (e?.key ?: 0).toShort(); weight[v * 4 + q2] = (e?.value ?: 0f) / sum }
            }
        }
        // a hand of separate small pieces (a robot's finger segments, a nail) moves each piece whole, with the bone
        // that holds most of it
        if (nc > 1) {
            val members = HashMap<Int, MutableList<Int>>(); for (v in mine) members.getOrPut(comp[v]!!) { ArrayList() } += v
            for (vs in members.values) {
                if (vs.size > mine.size / 4) continue
                val ext = run { val c = centroid(vs); vs.maxOf { (pt(it) - c).length() } }
                if (ext > 0.25f * len) continue
                val tot = HashMap<Int, Float>()
                for (v in vs) for (q2 in 0 until 4) { val w = weight[v * 4 + q2]; if (w > 0f) tot[bone[v * 4 + q2].toInt()] = (tot[bone[v * 4 + q2].toInt()] ?: 0f) + w }
                val b = tot.maxByOrNull { it.value }?.key ?: continue
                for (v in vs) for (q2 in 0 until 4) { bone[v * 4 + q2] = if (q2 == 0) b.toShort() else 0; weight[v * 4 + q2] = if (q2 == 0) 1f else 0f }
            }
        }
        val m = Model3D(model.pos, model.nrm, model.uv, bone, weight, model.tri, model.parts, model.materials)
        return Rigging.Result(Rigging.rebuild(rig, m, names2, parents, heads, from, tails), m)
    }

    /** The direction across which a set of points is thinnest, other than along `d` (a hand's palm facing). */
    private fun thinnest(ps: List<V3>, d: V3): V3? {
        if (ps.size < 6) return null
        val c = V3(ps.map { it.x }.average().toFloat(), ps.map { it.y }.average().toFloat(), ps.map { it.z }.average().toFloat())
        // try directions round d and keep the one with the least spread
        val e1 = (if (abs(d.y) < 0.9f) V3(0f, 1f, 0f) else V3(1f, 0f, 0f)).let { (it - d * d.dot(it)).normal() }
        val e2 = d.cross(e1).normal()
        var best: V3? = null; var bv = Float.MAX_VALUE
        for (k in 0 until 36) {
            val ang = k * Math.PI.toFloat() / 36
            val dir = (e1 * kotlin.math.cos(ang) + e2 * kotlin.math.sin(ang)).normal()
            var s = 0f; for (p in ps) { val x = (p - c).dot(dir); s += x * x }
            if (s < bv) { bv = s; best = dir }
        }
        return best
    }

    // ------------------------------------------------------------------ hand poses

    /**
     * A hand pose: each finger's curl at its three joints (degrees; thumb, index, middle, ring, little),
     * how far the fingers fan apart, the thumb brought across the palm, and (if it's above 0) which
     * finger the thumb's tip meets (an OK sign, a pinch: the two are bent until they do).
     */
    class HandPose(val id: String, val name: String, val curls: List<FloatArray>, val spread: Float = 0f, val across: Float = 0f, val meet: Int = 0)

    private fun f(a: Float, b: Float, c: Float) = floatArrayOf(a, b, c)
    val POSES: List<HandPose> = listOf(
        HandPose("relaxed", "Relaxed", listOf(f(14f, 18f, 12f), f(18f, 24f, 14f), f(22f, 28f, 16f), f(26f, 30f, 18f), f(30f, 32f, 20f)), 4f, 28f),
        HandPose("open", "Open", listOf(f(0f, 4f, 2f), f(2f, 4f, 2f), f(2f, 4f, 2f), f(2f, 4f, 2f), f(2f, 4f, 2f)), 6f),
        HandPose("spread", "Spread wide", listOf(f(-5f, 0f, 0f), f(-4f, 0f, 0f), f(-4f, 0f, 0f), f(-4f, 0f, 0f), f(-4f, 0f, 0f)), 22f, -10f),
        HandPose("fist", "Fist", listOf(f(20f, 40f, 30f), f(85f, 100f, 65f), f(88f, 100f, 65f), f(90f, 100f, 65f), f(92f, 100f, 65f)), 0f, 30f),
        HandPose("point", "Point", listOf(f(20f, 40f, 30f), f(0f, 2f, 2f), f(85f, 95f, 60f), f(88f, 95f, 60f), f(90f, 95f, 60f)), 0f, 30f),
        HandPose("thumbsup", "Thumbs up", listOf(f(-10f, 0f, 0f), f(88f, 100f, 65f), f(90f, 100f, 65f), f(92f, 100f, 65f), f(94f, 100f, 65f)), 0f, -15f),
        HandPose("peace", "Peace (V)", listOf(f(20f, 40f, 30f), f(0f, 2f, 2f), f(0f, 2f, 2f), f(88f, 95f, 60f), f(90f, 95f, 60f)), 16f, 30f),
        HandPose("ok", "OK", listOf(f(25f, 30f, 20f), f(50f, 60f, 40f), f(6f, 8f, 4f), f(10f, 12f, 8f), f(14f, 16f, 10f)), 10f, 40f, meet = 1),
        HandPose("pinch", "Pinch", listOf(f(20f, 25f, 20f), f(40f, 45f, 25f), f(55f, 60f, 40f), f(70f, 75f, 50f), f(75f, 80f, 55f)), 0f, 35f, meet = 1),
        HandPose("grip", "Grip (a handle)", listOf(f(18f, 30f, 25f), f(55f, 70f, 45f), f(58f, 72f, 45f), f(60f, 74f, 45f), f(62f, 76f, 45f)), 0f, 35f),
        HandPose("claw", "Claw", listOf(f(10f, 30f, 30f), f(20f, 60f, 60f), f(20f, 60f, 60f), f(20f, 60f, 60f), f(20f, 60f, 60f)), 14f, 10f),
        HandPose("flat", "Flat (a salute, a karate chop)", listOf(f(0f, 0f, 0f), f(0f, 0f, 0f), f(0f, 0f, 0f), f(0f, 0f, 0f), f(0f, 0f, 0f)), 0f, 15f),
        HandPose("horns", "Horns", listOf(f(20f, 40f, 30f), f(0f, 2f, 2f), f(85f, 95f, 60f), f(88f, 95f, 60f), f(0f, 2f, 2f)), 12f, 30f),
        HandPose("call", "Call me", listOf(f(-10f, 0f, 0f), f(88f, 100f, 65f), f(90f, 100f, 65f), f(92f, 100f, 65f), f(0f, 2f, 2f)), 10f, -10f),
        HandPose("count1", "Count: 1", listOf(f(20f, 40f, 30f), f(0f, 2f, 2f), f(85f, 95f, 60f), f(88f, 95f, 60f), f(90f, 95f, 60f)), 4f, 30f),
        HandPose("count3", "Count: 3", listOf(f(20f, 40f, 30f), f(0f, 2f, 2f), f(0f, 2f, 2f), f(0f, 2f, 2f), f(90f, 95f, 60f)), 10f, 30f),
    )
    fun pose(id: String) = POSES.firstOrNull { it.id == id }

    /**
     * Puts a hand pose on one hand (0 its left, 1 its right) of a pose: only that hand's finger and
     * thumb joints change. `curl` scales how far they bend (1 as the pose has it), `spread` how far
     * they fan apart (1 as the pose has it).
     */
    fun apply(rig: Rig, body: Body, pose: Pose, side: Int, hp: HandPose, curl: Float = 1f, spread: Float = 1f) {
        val curls = hp.curls.map { c -> FloatArray(3) { c.getOrElse(it) { 0f } * curl } }
        put(rig, body, pose, side, curls, hp.spread * spread, hp.across * curl)
        if (hp.meet > 0 && curl > 0.6f) meet(rig, body, pose, side, curls, hp.spread * spread, hp.across * curl, hp.meet)
    }

    /** Each finger's joints bent as `curls` has them (thumb first), fanned by `spread`, the thumb brought `across`. */
    fun put(rig: Rig, body: Body, pose: Pose, side: Int, curls: List<FloatArray>, spread: Float, across: Float) {
        val n = body.palm[side] ?: return
        val thumbWay = thumbSide(rig, body, side)
        for ((b, d) in body.digits) {
            if (d.side != side || b !in pose.joints.indices) continue
            val c = (curls.getOrNull(d.finger) ?: continue).getOrElse(d.depth) { 0f }
            var r = M3.axis(d.axis, c)
            if (d.depth == 0) {
                val bn = rig.bones[b]; val dir = (bn.tail - bn.head).let { if (it.length() > 1e-6f) it.normal() else V3(0f, 0f, 1f) }
                // fanning: the first finger towards the thumb, the little finger away; the thumb across the palm
                val fan = when (d.finger) { 0 -> -across; 1 -> spread; 2 -> spread * 0.2f; 3 -> -spread * 0.6f; else -> -spread * 1.2f }
                if (fan != 0f && thumbWay != null) {
                    val sign = if (n.cross(dir).dot(thumbWay) >= 0f) 1f else -1f
                    r = M3.axis(n, fan * sign) * r
                }
            }
            pose.joints[b].setRotation(r.orthonormal())
        }
    }

    /** The last bone of a finger (0 the thumb) of a hand, or -1. */
    fun tipBone(body: Body, side: Int, finger: Int): Int =
        body.digits.entries.filter { it.value.side == side && it.value.finger == finger }.maxByOrNull { it.value.depth }?.key ?: -1

    /**
     * Bends the thumb (more or less, and further across or less) and finger `f` (more or less) until
     * the thumb's tip meets that finger's: tips a little apart, as two fingertips are when they touch.
     */
    private fun meet(rig: Rig, body: Body, pose: Pose, side: Int, curls: List<FloatArray>, spread: Float, across: Float, f: Int) {
        val tb = tipBone(body, side, 0); val fb = tipBone(body, side, f)
        if (tb < 0 || fb < 0) return
        val gap = rig.bones[fb].length * 0.35f
        fun at(kt: Float, kf: Float, ac: Float): Float {
            val c2 = curls.mapIndexed { i, c -> when (i) { 0 -> FloatArray(3) { c[it] * kt }; f -> FloatArray(3) { c[it] * kf }; else -> c } }
            put(rig, body, pose, side, c2, spread, ac)
            val sv = RigSolver.solve(rig, pose)
            val a = sv.posed(tb, rig.bones[tb].tail); val b = sv.posed(fb, rig.bones[fb].tail)
            return abs((a - b).length() - gap)
        }
        var kt = 1f; var kf = 1f; var ac = across
        var best = at(kt, kf, ac); var sk = 0.25f; var sa = 12f
        for (it in 0 until 60) {
            var moved = false
            for ((dt, df, da) in listOf(Triple(sk, 0f, 0f), Triple(-sk, 0f, 0f), Triple(0f, sk, 0f), Triple(0f, -sk, 0f), Triple(0f, 0f, sa), Triple(0f, 0f, -sa))) {
                val nt = (kt + dt).coerceIn(0.2f, 2.2f); val nf = (kf + df).coerceIn(0.4f, 1.8f); val na = (ac + da).coerceIn(across - 40f, across + 50f)
                val c = at(nt, nf, na)
                if (c < best - 1e-6f) { best = c; kt = nt; kf = nf; ac = na; moved = true }
            }
            if (!moved) { sk *= 0.5f; sa *= 0.5f; if (sa < 0.5f) break }
        }
        at(kt, kf, ac)
    }

    /** Across the hand towards the thumb, at rest (from where the thumb and fingers start). */
    fun thumbSide(rig: Rig, body: Body, side: Int): V3? {
        val base = HashMap<Int, V3>()
        for ((b, d) in body.digits) if (d.side == side && d.depth == 0) base[d.finger] = rig.bones[b].head
        val hb = rig.bones.getOrNull(body.hand[side]) ?: return null
        val hd = (hb.tail - hb.head).normal()
        val v = when {
            base[0] != null && (base[2] ?: base[1]) != null -> base[0]!! - (base[2] ?: base[1])!!
            base[1] != null && (base[4] ?: base[3]) != null -> base[1]!! - (base[4] ?: base[3])!!
            else -> return null
        }
        val p = v - hd * hd.dot(v)
        return if (p.length() < 1e-6f) null else p.normal()
    }

    @Suppress("unused") private fun clamp(x: Float) = max(-1f, min(1f, x))
    @Suppress("unused") private fun len(v: V3) = sqrt(v.dot(v))
}
