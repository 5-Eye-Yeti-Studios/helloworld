package app.foxbox.rig.model

/**
 * Reads USD's text form (.usda) into the same [UsdLayer] the binary reader makes: prims, their
 * attributes (defaults and time samples, with interpolation and element size), relationships and
 * connections, and the layer's settings. Values take the same shapes as in [UsdCrate].
 */
class UsdText(private val src: String) {
    private var i = 0
    private val layer = UsdLayer()

    fun read(): UsdLayer {
        layer.specs["/"] = UsdLayer.Spec("/", UsdLayer.PSEUDO_ROOT)
        skipWs()
        if (src.startsWith("#usda", i)) { while (i < src.length && src[i] != '\n') i++ }
        skipWs()
        if (peek() == '(') metadata(layer.specs["/"]!!.fields)
        while (true) { skipWs(); if (i >= src.length) break; if (!prim("/")) i++ }
        return layer
    }

    // ---------------------------------------------------------------- characters
    private fun peek(): Char = if (i < src.length) src[i] else '\u0000'
    private fun skipWs() {
        while (i < src.length) {
            val c = src[i]
            if (c == '#') { while (i < src.length && src[i] != '\n') i++ }
            else if (c.isWhitespace() || c == ';') i++
            else break
        }
    }
    private fun word(): String {
        skipWs(); val s = i
        while (i < src.length && (src[i].isLetterOrDigit() || src[i] == '_' || src[i] == ':' || src[i] == '.' || src[i] == '[' && i + 1 < src.length && src[i + 1] == ']' || src[i] == ']' && i > s && src[i - 1] == '[')) i++
        return src.substring(s, i)
    }
    private fun quoted(): String {
        skipWs()
        val q = src[i]
        if (src.startsWith("\"\"\"", i) || src.startsWith("'''", i)) {
            val end = src.indexOf(src.substring(i, i + 3), i + 3).let { if (it < 0) src.length else it }
            val s = src.substring(i + 3, end); i = end + 3; return s
        }
        i++
        val sb = StringBuilder()
        while (i < src.length && src[i] != q) { if (src[i] == '\\' && i + 1 < src.length) { i++; sb.append(when (src[i]) { 'n' -> '\n'; 't' -> '\t'; else -> src[i] }) } else sb.append(src[i]); i++ }
        i++
        return sb.toString()
    }

    // ---------------------------------------------------------------- values as nested lists of numbers, strings and paths
    private sealed class V {
        class Num(val d: Double) : V()
        class Str(val s: String) : V()
        class Path(val p: String) : V()
        class Asset(val a: String) : V()
        class Tuple(val items: List<V>) : V()
        class Arr(val items: List<V>) : V()
        class Dict(val items: List<Pair<String, V>>) : V()
        object None : V()
    }

    private fun value(): V {
        skipWs()
        return when (val c = peek()) {
            '(' -> { i++; V.Tuple(items(')')) }
            '[' -> { i++; V.Arr(items(']')) }
            '{' -> { i++; dict() }
            '"', '\'' -> V.Str(quoted())
            '@' -> {
                val triple = src.startsWith("@@@", i)
                val start = i + if (triple) 3 else 1
                val end = src.indexOf(if (triple) "@@@" else "@", start).let { if (it < 0) src.length else it }
                i = end + if (triple) 3 else 1
                V.Asset(src.substring(start, end))
            }
            '<' -> { val end = src.indexOf('>', i); val p = src.substring(i + 1, end); i = end + 1; V.Path(p) }
            else -> {
                if (c == '-' || c == '+' || c == '.' || c.isDigit()) {
                    val s = i; i++
                    while (i < src.length && (src[i].isLetterOrDigit() || src[i] == '.' || src[i] == '-' || src[i] == '+')) i++
                    V.Num(src.substring(s, i).toDoubleOrNull() ?: 0.0)
                } else {
                    val w = word()
                    when (w) { "None" -> V.None; "true" -> V.Num(1.0); "false" -> V.Num(0.0); "inf" -> V.Num(Double.POSITIVE_INFINITY); "nan" -> V.Num(Double.NaN); "" -> { i++; V.None }; else -> V.Str(w) }
                }
            }
        }
    }
    private fun items(close: Char): List<V> {
        val out = ArrayList<V>()
        while (true) {
            skipWs()
            if (i >= src.length) break
            if (peek() == close) { i++; break }
            if (peek() == ',') { i++; continue }
            out += value()
        }
        return out
    }
    private fun dict(): V {
        val out = ArrayList<Pair<String, V>>()
        while (true) {
            skipWs()
            if (i >= src.length) break
            if (peek() == '}') { i++; break }
            if (peek() == ',') { i++; continue }
            // "key: value" (time samples) or "type name = value" (dictionaries)
            val s = i
            val k = if (peek() == '"') quoted() else { while (i < src.length && src[i] != ':' && src[i] != '=' && src[i] != '\n' && src[i] != '}') i++; src.substring(s, i).trim() }
            skipWs()
            if (peek() == ':' || peek() == '=') i++
            out += k.substringAfterLast(' ') to value()
        }
        return V.Dict(out)
    }

    private fun flat(v: V, out: ArrayList<Double>) { when (v) { is V.Num -> out += v.d; is V.Tuple -> v.items.forEach { flat(it, out) }; is V.Arr -> v.items.forEach { flat(it, out) }; else -> {} } }

    /** A parsed value in the shape the binary reader gives, by the attribute's declared type. */
    private fun convert(type: String, v: V): Any? {
        if (v is V.None) return null
        val base = type.removeSuffix("[]"); val array = type.endsWith("[]")
        when (v) {
            is V.Str -> return v.s
            is V.Asset -> return v.a
            is V.Path -> return v.p
            else -> {}
        }
        if (base == "token" || base == "string" || base == "asset") return (v as? V.Arr)?.items?.map { (it as? V.Str)?.s ?: (it as? V.Asset)?.a ?: "" } ?: emptyList<String>()
        val nums = ArrayList<Double>(); flat(v, nums)
        val quat = base.startsWith("quat")
        if (quat) {
            // written (real, i, j, k); kept as (i, j, k, real)
            for (k in 0 until nums.size / 4) { val w = nums[k * 4]; nums[k * 4] = nums[k * 4 + 1]; nums[k * 4 + 1] = nums[k * 4 + 2]; nums[k * 4 + 2] = nums[k * 4 + 3]; nums[k * 4 + 3] = w }
        }
        val isMatrix = base.startsWith("matrix")
        val isInt = base == "int" || base == "uint" || base == "int64" || base == "uint64" || base == "uchar"
        val isVec = base.any { it.isDigit() } && !isMatrix
        return when {
            isMatrix -> DoubleArray(nums.size) { nums[it] }
            base == "bool" -> if (array) BooleanArray(nums.size) { nums[it] != 0.0 } else nums.firstOrNull()?.let { it != 0.0 }
            isInt -> if (array) IntArray(nums.size) { nums[it].toInt() } else nums.firstOrNull()?.toInt()
            base == "double" && array -> DoubleArray(nums.size) { nums[it] }
            base == "double" || base == "timecode" -> nums.firstOrNull()
            isVec || array || quat -> FloatArray(nums.size) { nums[it].toFloat() }
            else -> nums.firstOrNull()?.toFloat()
        }
    }

    // ---------------------------------------------------------------- structure
    private fun metadata(into: HashMap<String, Any?>) {
        i++ // (
        while (true) {
            skipWs()
            if (i >= src.length) break
            if (peek() == ')') { i++; break }
            if (peek() == '"') { into["doc"] = quoted(); continue }
            var key = word()
            if (key in setOf("prepend", "append", "add", "delete", "reorder")) key = word()
            if (key.isEmpty()) { i++; continue }
            skipWs()
            if (peek() == '=') {
                i++
                val v = value()
                into[key] = when (v) {
                    is V.Num -> if (key == "elementSize") v.d.toInt() else v.d
                    is V.Str -> v.s
                    else -> null
                }
            }
        }
    }

    private fun prim(parent: String): Boolean {
        skipWs()
        val save = i
        val spec = word()
        if (spec != "def" && spec != "over" && spec != "class") { i = save; return false }
        skipWs()
        var typeName = ""
        if (peek() != '"') typeName = word()
        val name = quoted()
        val path = if (parent == "/") "/$name" else "$parent/$name"
        val s = UsdLayer.Spec(path, UsdLayer.PRIM)
        if (typeName.isNotEmpty()) s.fields["typeName"] = typeName
        layer.specs[path] = s
        skipWs()
        if (peek() == '(') metadata(HashMap())
        skipWs()
        if (peek() != '{') return true
        i++
        while (true) {
            skipWs()
            if (i >= src.length) break
            if (peek() == '}') { i++; break }
            if (prim(path)) continue
            if (!property(path)) { while (i < src.length && src[i] != '\n' && src[i] != '}') i++ }
        }
        return true
    }

    /** One property line: [custom] [uniform|varying] type name[.timeSamples|.connect] [= value] [(metadata)], or rel name [= targets]. */
    private fun property(prim: String): Boolean {
        val save = i
        var w = word()
        if (w == "variantSet" || w.isEmpty()) { i = save; return false }
        while (w == "custom" || w == "uniform" || w == "varying" || w == "config") w = word()
        if (w == "rel") {
            val name = word()
            val s = layer.specs.getOrPut("$prim.$name") { UsdLayer.Spec("$prim.$name", UsdLayer.RELATIONSHIP) }
            skipWs()
            if (peek() == '=') { i++; s.fields["targetPaths"] = paths(value()) }
            skipWs(); if (peek() == '(') metadata(HashMap())
            return true
        }
        val type = w
        val full = word()
        if (full.isEmpty()) { i = save; return false }
        val name = full.removeSuffix(".timeSamples").removeSuffix(".connect")
        val s = layer.specs.getOrPut("$prim.$name") { UsdLayer.Spec("$prim.$name", UsdLayer.ATTRIBUTE) }
        s.fields["typeName"] = type
        skipWs()
        if (peek() == '=') {
            i++
            val v = value()
            when {
                full.endsWith(".timeSamples") && v is V.Dict -> {
                    val pairs = v.items.mapNotNull { (k, x) -> k.toDoubleOrNull()?.let { it to convert(type, x) } }.sortedBy { it.first }
                    s.fields["timeSamples"] = UsdLayer.Samples(DoubleArray(pairs.size) { pairs[it].first }, pairs.map { it.second })
                }
                full.endsWith(".connect") -> s.fields["connectionPaths"] = paths(v)
                else -> s.fields["default"] = convert(type, v)
            }
        }
        skipWs()
        if (peek() == '(') metadata(s.fields)
        return true
    }

    private fun paths(v: V): List<String> = when (v) { is V.Path -> listOf(v.p); is V.Arr -> v.items.mapNotNull { (it as? V.Path)?.p }; else -> emptyList() }
}
