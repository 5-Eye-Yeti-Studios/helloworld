package app.foxbox.rig.model

import java.util.zip.ZipInputStream

/**
 * Any 3D model file the apps take: GLB/glTF, FBX, USDZ/USDC/USDA (the three Meshy exports a rigged,
 * animated character in, and what Blender, Mixamo, Sketchfab and most tools write), or a zip of one
 * with its pictures beside it (as an FBX often comes). Told apart by what's inside, not the name.
 */
object ModelFiles {
    /** File endings worth offering in a file picker. */
    val ENDINGS = listOf("glb", "gltf", "fbx", "usdz", "usdc", "usda", "zip")

    fun isModel(bytes: ByteArray): Boolean = kind(bytes) != null || isZip(bytes)

    private fun kind(b: ByteArray): String? = when {
        b.size >= 4 && b[0] == 'g'.code.toByte() && b[1] == 'l'.code.toByte() && b[2] == 'T'.code.toByte() && b[3] == 'F'.code.toByte() -> "glb"
        b.size >= 18 && String(b, 0, 18, Charsets.US_ASCII) == "Kaydara FBX Binary" -> "fbx"
        b.size >= 8 && String(b, 0, 8, Charsets.US_ASCII) == "PXR-USDC" -> "usd"
        b.size >= 5 && String(b, 0, 5, Charsets.US_ASCII) == "#usda" -> "usd"
        b.size > 1 && b[0] == '{'.code.toByte() && String(b, 0, minOf(b.size, 4000), Charsets.UTF_8).contains("\"asset\"") -> "gltf"
        else -> null
    }
    private fun isZip(b: ByteArray) = b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()

    /** Reads the model; `fileName` names it, `sibling` finds files beside it (pictures, a .gltf's .bin). */
    fun read(bytes: ByteArray, fileName: String = "Model", sibling: (String) -> ByteArray? = { null }): Scene3D {
        val name = fileName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "Model" }
            .replace(Regex("[_-]+"), " ").trim().ifEmpty { "Model" }
        when (kind(bytes)) {
            "glb", "gltf" -> return FromGltf.read(bytes, name, sibling)
            "fbx" -> return FromFbx.read(bytes, name, sibling)
            "usd" -> return FromUsd.read(bytes, name)
        }
        if (!isZip(bytes)) throw IllegalArgumentException("not a 3D model this can read: use GLB, FBX or USDZ (Meshy, Blender, Mixamo… all export them)")
        // a zip: a USDZ (its first file is the scene), or a model with its pictures beside it
        val files = LinkedHashMap<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory || e.name.contains("__MACOSX")) continue
                files[e.name.replace('\\', '/')] = z.readBytes()
            }
        }
        val first = files.keys.firstOrNull()
        if (first != null && (first.endsWith(".usdc", true) || first.endsWith(".usda", true) || first.endsWith(".usd", true))) return FromUsd.read(bytes, name)
        val pictures = files.keys.filter { k -> listOf(".png", ".jpg", ".jpeg", ".webp").any { k.endsWith(it, true) } }
        fun beside(n: String): ByteArray? {
            val p = n.replace('\\', '/').removePrefix("./")
            files[p]?.let { return it }
            val base = p.substringAfterLast('/')
            files.entries.firstOrNull { it.key.substringAfterLast('/').equals(base, true) }?.let { return it.value }
            // the same name with another ending (tools often drop or change it)
            val stem = base.substringBeforeLast('.')
            files.entries.firstOrNull { it.key.substringAfterLast('/').substringBeforeLast('.').equals(stem, true) }?.let { return it.value }
            sibling(n)?.let { return it }
            // a picture asked for and not found by name: the model's base colour picture in the zip, if it has one
            val looksLikePicture = listOf(".png", ".jpg", ".jpeg", ".webp", ".tga", ".bmp").any { base.endsWith(it, true) } || !base.contains('.')
            if (!looksLikePicture || pictures.isEmpty()) return null
            val notColour = listOf("normal", "rough", "metal", "_ao", "occlusion", "emiss", "height", "displace", "spec", "opacity", "mask")
            val best = pictures.filter { k -> notColour.none { k.lowercase().contains(it) } }.maxByOrNull { k ->
                val l = k.lowercase(); listOf("basecolor", "base_color", "albedo", "diffuse", "color", "texture").indexOfFirst { l.contains(it) }.let { if (it < 0) 0 else 10 - it }
            } ?: return null
            return files[best]
        }
        // the model in it: GLB first, then glTF, FBX, USD
        for (ext in listOf("glb", "gltf", "fbx", "usdz", "usdc", "usda")) {
            val e = files.entries.firstOrNull { it.key.endsWith(".$ext", true) } ?: continue
            val inner = e.key.substringAfterLast('/').substringBeforeLast('.')
            return when (ext) {
                "glb", "gltf" -> FromGltf.read(e.value, inner, ::beside)
                "fbx" -> FromFbx.read(e.value, inner, ::beside)
                else -> FromUsd.read(e.value, inner)
            }
        }
        throw IllegalArgumentException("no 3D model (GLB, FBX or USDZ) inside this zip")
    }
}
