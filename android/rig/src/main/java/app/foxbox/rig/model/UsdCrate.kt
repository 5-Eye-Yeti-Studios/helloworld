package app.foxbox.rig.model

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A USD layer as plain data: every spec (prim, attribute, relationship) by path, with its fields
 * (name → value). Values are Kotlin types: Boolean, Int, Long, Float, Double, String (tokens, strings
 * and asset paths), FloatArray / DoubleArray / IntArray / LongArray for numeric arrays and vectors and
 * matrices (flattened), List<String> for token and path lists, [UsdLayer.Samples] for time samples.
 */
class UsdLayer {
    class Spec(val path: String, val type: Int, val fields: HashMap<String, Any?> = HashMap())
    /** Values over time (time codes and one value each). */
    class Samples(val times: DoubleArray, val values: List<Any?>)
    val specs = LinkedHashMap<String, Spec>()
    /** The layer's own settings (upAxis, metersPerUnit, timeCodesPerSecond…). */
    val meta: Map<String, Any?> get() = specs["/"]?.fields ?: emptyMap()

    companion object {
        const val ATTRIBUTE = 1; const val PRIM = 6; const val PSEUDO_ROOT = 7; const val RELATIONSHIP = 8
    }
}

/** LZ4 blocks, and USD's two packings on top of them (chunked LZ4, and delta-coded integers). */
object Lz4 {
    /** Decompresses one LZ4 block (src[off until off+len]) into dst from dOff; returns bytes written. */
    fun block(src: ByteArray, off: Int, len: Int, dst: ByteArray, dOff: Int): Int {
        var s = off; val end = off + len; var d = dOff
        while (s < end) {
            val token = src[s++].toInt() and 255
            var lit = token ushr 4
            if (lit == 15) while (true) { val b = src[s++].toInt() and 255; lit += b; if (b != 255) break }
            System.arraycopy(src, s, dst, d, lit); s += lit; d += lit
            if (s >= end) break
            val back = (src[s].toInt() and 255) or ((src[s + 1].toInt() and 255) shl 8); s += 2
            var ml = token and 15
            if (ml == 15) while (true) { val b = src[s++].toInt() and 255; ml += b; if (b != 255) break }
            ml += 4
            var m = d - back
            if (back >= ml) { System.arraycopy(dst, m, dst, d, ml); d += ml }
            else repeat(ml) { dst[d++] = dst[m++] }
        }
        return d - dOff
    }

    /** USD's "fast compression": a chunk count byte, then one block (0) or that many size-prefixed blocks. */
    fun usd(src: ByteArray, off: Int, len: Int, outSize: Int): ByteArray {
        val out = ByteArray(outSize)
        val n = src[off].toInt()
        if (n == 0) block(src, off + 1, len - 1, out, 0)
        else {
            var s = off + 1; var d = 0
            repeat(n) {
                val cs = (src[s].toInt() and 255) or ((src[s + 1].toInt() and 255) shl 8) or ((src[s + 2].toInt() and 255) shl 16) or ((src[s + 3].toInt() and 255) shl 24)
                s += 4; d += block(src, s, cs, out, d); s += cs
            }
        }
        return out
    }

    /** USD's integer coding: a common delta, 2-bit codes, then small/medium/large deltas; values are running sums. */
    fun ints(enc: ByteArray, n: Int, wide: Boolean): LongArray {
        val b = ByteBuffer.wrap(enc).order(ByteOrder.LITTLE_ENDIAN)
        val common = if (wide) b.getLong(0) else b.getInt(0).toLong()
        val codes = if (wide) 8 else 4
        var v = codes + (n * 2 + 7) / 8
        val out = LongArray(n); var prev = 0L
        for (i in 0 until n) {
            val code = (enc[codes + i / 4].toInt() ushr (2 * (i % 4))) and 3
            prev += when (code) {
                0 -> common
                1 -> if (wide) b.getShort(v).toLong().also { v += 2 } else enc[v].toLong().also { v += 1 }
                2 -> if (wide) b.getInt(v).toLong().also { v += 4 } else b.getShort(v).toLong().also { v += 2 }
                else -> if (wide) b.getLong(v).also { v += 8 } else b.getInt(v).toLong().also { v += 4 }
            }
            out[i] = prev
        }
        return out
    }

    /** Worst-case size of n coded integers (to size the decompression buffer). */
    fun intsBound(n: Int, wide: Boolean) = (if (wide) 8 else 4) + (n * 2 + 7) / 8 + n * (if (wide) 8 else 4)
}

/**
 * Reads USD's binary "crate" files (.usdc, and the layer inside a .usdz): the token, string, field,
 * field-set, path and spec tables, and every value they refer to. Written from the published file
 * layout; supports the 0.4–0.12 versions current tools write.
 */
class UsdCrate(private val data: ByteArray) {
    private val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    private var major = 0; private var minor = 0
    private lateinit var tokens: Array<String>
    private var strings = IntArray(0)
    private var fieldTok = IntArray(0); private var fieldRep = LongArray(0)
    private var fieldSets = IntArray(0)
    private lateinit var paths: Array<String?>
    private var specPath = IntArray(0); private var specSet = IntArray(0); private var specType = IntArray(0)

    private fun ver(a: Int, b: Int) = major > a || (major == a && minor >= b)

    fun read(): UsdLayer {
        if (String(data, 0, 8, Charsets.US_ASCII) != "PXR-USDC") throw IllegalArgumentException("not a binary USD file")
        major = data[8].toInt(); minor = data[9].toInt()
        if (!ver(0, 4)) throw IllegalArgumentException("this USD file is from an old version (${major}.${minor}); save it again with a newer tool")
        val toc = b.getLong(16).toInt()
        val n = b.getLong(toc).toInt()
        val sections = HashMap<String, Int>()
        for (i in 0 until n) {
            val at = toc + 8 + i * 32
            val name = String(data, at, 16, Charsets.US_ASCII).trimEnd('\u0000')
            sections[name] = b.getLong(at + 16).toInt()
        }
        readTokens(sections["TOKENS"] ?: throw IllegalArgumentException("no tokens"))
        sections["STRINGS"]?.let { p -> val c = b.getLong(p).toInt(); strings = IntArray(c) { b.getInt(p + 8 + it * 4) } }
        readFields(sections["FIELDS"]!!)
        readFieldSets(sections["FIELDSETS"]!!)
        readPaths(sections["PATHS"]!!)
        readSpecs(sections["SPECS"]!!)

        val layer = UsdLayer()
        for (i in specPath.indices) {
            val path = paths.getOrNull(specPath[i]) ?: continue
            val spec = UsdLayer.Spec(path, specType[i])
            var f = specSet[i]
            while (f in fieldSets.indices && fieldSets[f] >= 0) {
                val fi = fieldSets[f]
                val name = tokens.getOrNull(fieldTok[fi]) ?: ""
                spec.fields[name] = runCatching { value(fieldRep[fi]) }.getOrNull()
                f++
            }
            layer.specs[path] = spec
        }
        return layer
    }

    // ---------------------------------------------------------------- the tables
    private var pos = 0
    private fun u64(): Long { val v = b.getLong(pos); pos += 8; return v }

    /** A compressed integer array (size, then the compressed bytes). */
    private fun cints(n: Int, wide: Boolean = false): LongArray {
        val size = u64().toInt()
        val enc = Lz4.usd(data, pos, size, Lz4.intsBound(n, wide)); pos += size
        return Lz4.ints(enc, n, wide)
    }

    private fun readTokens(at: Int) {
        pos = at
        val n = u64().toInt(); val raw = u64().toInt(); val comp = u64().toInt()
        val chars = Lz4.usd(data, pos, comp, raw)
        val out = ArrayList<String>(n); var s = 0
        while (out.size < n && s < chars.size) { var e = s; while (e < chars.size && chars[e] != 0.toByte()) e++; out += String(chars, s, e - s, Charsets.UTF_8); s = e + 1 }
        while (out.size < n) out += ""
        tokens = out.toTypedArray()
    }

    private fun readFields(at: Int) {
        pos = at
        val n = u64().toInt()
        fieldTok = cints(n).let { a -> IntArray(n) { a[it].toInt() } }
        val size = u64().toInt()
        val reps = Lz4.usd(data, pos, size, n * 8)
        val rb = ByteBuffer.wrap(reps).order(ByteOrder.LITTLE_ENDIAN)
        fieldRep = LongArray(n) { rb.getLong(it * 8) }
    }

    private fun readFieldSets(at: Int) {
        pos = at
        val n = u64().toInt()
        fieldSets = cints(n).let { a -> IntArray(n) { a[it].toInt() } }   // ~0 (−1) ends each set
    }

    private fun readPaths(at: Int) {
        pos = at
        val total = u64().toInt()
        paths = arrayOfNulls(total)
        val n = u64().toInt()
        val idx = cints(n); val tok = cints(n); val jump = cints(n)
        // depth-first: each entry has a child (next), a sibling (by jump), both, or neither
        val stack = ArrayDeque<Pair<Int, String?>>()
        stack.addLast(0 to null)
        while (stack.isNotEmpty()) {
            var (cur, parent) = stack.removeLast()
            while (cur < n) {
                val i = cur++
                val path = if (parent == null) "/" else {
                    val t = tok[i].toInt(); val name = tokens.getOrNull(kotlin.math.abs(t)) ?: ""
                    if (t < 0) "$parent.$name" else if (parent == "/") "/$name" else "$parent/$name"
                }
                idx[i].toInt().let { if (it in paths.indices) paths[it] = path }
                val j = jump[i].toInt()
                val child = j > 0 || j == -1; val sibling = j >= 0
                if (child) { if (sibling) stack.addLast((i + j) to parent); parent = path }
                if (!child && !sibling) break
            }
        }
    }

    private fun readSpecs(at: Int) {
        pos = at
        val n = u64().toInt()
        specPath = cints(n).let { a -> IntArray(n) { a[it].toInt() } }
        specSet = cints(n).let { a -> IntArray(n) { a[it].toInt() } }
        specType = cints(n).let { a -> IntArray(n) { a[it].toInt() } }
    }

    // ---------------------------------------------------------------- values
    private fun token(i: Int) = tokens.getOrElse(i) { "" }
    private fun string(i: Int) = token(strings.getOrElse(i) { -1 })

    private fun value(rep: Long): Any? {
        val isArray = (rep ushr 63) != 0L; val inlined = ((rep ushr 62) and 1L) != 0L; val compressed = ((rep ushr 61) and 1L) != 0L
        val type = ((rep ushr 48) and 0xFF).toInt()
        val payload = rep and 0xFFFFFFFFFFFFL
        if (isArray) return array(type, payload.toInt(), compressed)
        if (inlined) return inline(type, payload.toInt())
        return scalarAt(type, payload.toInt())
    }

    private fun inline(type: Int, v: Int): Any? = when (type) {
        1 -> v != 0
        2 -> v and 255
        3, 4 -> v
        5, 6 -> v.toLong()
        7 -> half(v and 0xFFFF)
        8 -> Float.fromBits(v)
        9 -> Float.fromBits(v).toDouble()
        10 -> string(v)
        11, 12 -> token(v)
        // vectors whose parts are small whole numbers, and matrices that are only a diagonal
        19, 20, 21, 22 -> FloatArray(2) { ((v shr (8 * it)) and 255).toByte().toFloat() }
        23, 24, 25, 26 -> FloatArray(3) { ((v shr (8 * it)) and 255).toByte().toFloat() }
        27, 28, 29, 30 -> FloatArray(4) { ((v shr (8 * it)) and 255).toByte().toFloat() }
        13, 14, 15 -> { val d = when (type) { 13 -> 2; 14 -> 3; else -> 4 }; DoubleArray(d * d) { k -> if (k % (d + 1) == 0) ((v shr (8 * (k / (d + 1)))) and 255).toByte().toDouble() else 0.0 } }
        42, 43, 44 -> v
        31 -> null
        else -> v
    }

    private fun scalarAt(type: Int, at: Int): Any? {
        pos = at
        return when (type) {
            5, 6 -> b.getLong(at)
            9 -> b.getDouble(at)
            13, 14, 15 -> { val d = when (type) { 13 -> 2; 14 -> 3; else -> 4 }; DoubleArray(d * d) { b.getDouble(at + it * 8) } }
            16 -> DoubleArray(4) { b.getDouble(at + it * 8) }
            17 -> FloatArray(4) { b.getFloat(at + it * 4) }
            18 -> FloatArray(4) { half(b.getShort(at + it * 2).toInt() and 0xFFFF) }
            19 -> FloatArray(2) { b.getDouble(at + it * 8).toFloat() }
            20 -> FloatArray(2) { b.getFloat(at + it * 4) }
            21 -> FloatArray(2) { half(b.getShort(at + it * 2).toInt() and 0xFFFF) }
            22 -> FloatArray(2) { b.getInt(at + it * 4).toFloat() }
            23 -> FloatArray(3) { b.getDouble(at + it * 8).toFloat() }
            24 -> FloatArray(3) { b.getFloat(at + it * 4) }
            25 -> FloatArray(3) { half(b.getShort(at + it * 2).toInt() and 0xFFFF) }
            26 -> FloatArray(3) { b.getInt(at + it * 4).toFloat() }
            27 -> FloatArray(4) { b.getDouble(at + it * 8).toFloat() }
            28 -> FloatArray(4) { b.getFloat(at + it * 4) }
            29 -> FloatArray(4) { half(b.getShort(at + it * 2).toInt() and 0xFFFF) }
            30 -> FloatArray(4) { b.getInt(at + it * 4).toFloat() }
            // lists of tokens, paths and strings
            41 -> { val n = b.getLong(at).toInt(); List(n) { token(b.getInt(at + 8 + it * 4)) } }
            40 -> { val n = b.getLong(at).toInt(); List(n) { paths.getOrNull(b.getInt(at + 8 + it * 4)) ?: "" } }
            50 -> { val n = b.getLong(at).toInt(); List(n) { string(b.getInt(at + 8 + it * 4)) } }
            48 -> { val n = b.getLong(at).toInt(); DoubleArray(n) { b.getDouble(at + 8 + it * 8) } }
            32 -> listOp(at) { token(it) }
            34 -> listOp(at) { paths.getOrNull(it) ?: "" }
            33 -> listOp(at) { string(it) }
            46 -> timeSamples(at)
            52 -> { pos = at; val jump = b.getLong(at); value(b.getLong((at + jump).toInt())) }
            else -> null
        }
    }

    /** A list op (prepended, appended… items): all its items, in order. */
    private fun listOp(at: Int, item: (Int) -> String): List<String> {
        val h = data[at].toInt(); var p = at + 1
        val out = ArrayList<String>()
        // explicit, added, prepended, appended, deleted (skipped), ordered (skipped)
        for (bit in intArrayOf(2, 4, 32, 64, 8, 16)) {
            if (h and bit == 0) continue
            val n = b.getLong(p).toInt(); p += 8
            if (bit != 8 && bit != 16) for (k in 0 until n) out += item(b.getInt(p + k * 4))
            p += n * 4
        }
        return out
    }

    private fun timeSamples(at: Int): UsdLayer.Samples {
        var p = at
        p += b.getLong(p).toInt()                  // jump to the times
        val times = (value(b.getLong(p)) as? DoubleArray) ?: DoubleArray(0)
        p += 8
        p += b.getLong(p).toInt()                  // jump to the values
        val n = b.getLong(p).toInt(); p += 8
        val vals = List(n) { k -> runCatching { value(b.getLong(p + k * 8)) }.getOrNull() }
        return UsdLayer.Samples(times, vals)
    }

    private fun array(type: Int, at: Int, compressed: Boolean): Any? {
        if (at == 0) return emptyArray(type)
        var p = at
        val n = if (ver(0, 7)) b.getLong(p).toInt().also { p += 8 } else b.getInt(p).also { p += 4 }
        if (n < 0 || n > 200_000_000) return null
        fun cintsAt(count: Int, wide: Boolean): LongArray { pos = p; val r = cints(count, wide); p = pos; return r }
        when (type) {
            3, 4 -> return if (compressed && n >= 16) IntArray(n).also { o -> val a = cintsAt(n, false); for (i in 0 until n) o[i] = a[i].toInt() }
                           else IntArray(n) { b.getInt(p + it * 4) }
            5, 6 -> return if (compressed && n >= 16) cintsAt(n, true) else LongArray(n) { b.getLong(p + it * 8) }
            7, 8, 9 -> {
                if (compressed && n >= 16) {
                    val code = data[p].toInt().toChar(); p += 1
                    return if (code == 'i') { val a = cintsAt(n, false); if (type == 9) DoubleArray(n) { a[it].toDouble() } else FloatArray(n) { a[it].toFloat() } }
                    else {
                        val lut = b.getInt(p); p += 4
                        val sz = when (type) { 7 -> 2; 8 -> 4; else -> 8 }
                        val table = DoubleArray(lut) { k -> when (type) { 7 -> half(b.getShort(p + k * 2).toInt() and 0xFFFF).toDouble(); 8 -> b.getFloat(p + k * 4).toDouble(); else -> b.getDouble(p + k * 8) } }
                        p += lut * sz
                        val ix = cintsAt(n, false)
                        if (type == 9) DoubleArray(n) { table[ix[it].toInt()] } else FloatArray(n) { table[ix[it].toInt()].toFloat() }
                    }
                }
                return when (type) { 7 -> FloatArray(n) { half(b.getShort(p + it * 2).toInt() and 0xFFFF) }; 8 -> FloatArray(n) { b.getFloat(p + it * 4) }; else -> DoubleArray(n) { b.getDouble(p + it * 8) } }
            }
            1 -> return BooleanArray(n) { data[p + it] != 0.toByte() }
            2 -> return IntArray(n) { data[p + it].toInt() and 255 }
            10 -> return List(n) { string(b.getInt(p + it * 4)) }
            11, 12 -> return List(n) { token(b.getInt(p + it * 4)) }
        }
        // vectors, quaternions and matrices: their parts, one after another
        val (parts, size) = when (type) {
            13 -> 4 to 8; 14 -> 9 to 8; 15 -> 16 to 8
            16 -> 4 to 8; 17 -> 4 to 4; 18 -> 4 to 2
            19 -> 2 to 8; 20 -> 2 to 4; 21 -> 2 to 2; 22 -> 2 to -4
            23 -> 3 to 8; 24 -> 3 to 4; 25 -> 3 to 2; 26 -> 3 to -4
            27 -> 4 to 8; 28 -> 4 to 4; 29 -> 4 to 2; 30 -> 4 to -4
            else -> return null
        }
        val m = n * parts
        if (type in 13..15) return DoubleArray(m) { b.getDouble(p + it * 8) }
        return FloatArray(m) { k ->
            when (size) { 8 -> b.getDouble(p + k * 8).toFloat(); 4 -> b.getFloat(p + k * 4); 2 -> half(b.getShort(p + k * 2).toInt() and 0xFFFF); else -> b.getInt(p + k * 4).toFloat() }
        }
    }

    private fun emptyArray(type: Int): Any = when (type) { 3, 4, 2 -> IntArray(0); 5, 6 -> LongArray(0); 9, 13, 14, 15 -> DoubleArray(0); 10, 11, 12 -> emptyList<String>(); else -> FloatArray(0) }

    companion object {
        /** A 16-bit float. */
        fun half(h: Int): Float {
            val s = (h ushr 15) and 1; val e = (h ushr 10) and 31; val f = h and 1023
            val v = when (e) { 0 -> f / 1024f * (1f / 16384f); 31 -> if (f == 0) Float.POSITIVE_INFINITY else Float.NaN; else -> (1f + f / 1024f) * Math.pow(2.0, (e - 15).toDouble()).toFloat() }
            return if (s == 1) -v else v
        }
    }
}
