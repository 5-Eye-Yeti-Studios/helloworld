package com.phage.ti2

import java.io.ByteArrayOutputStream

/** Who changed a value. Used so MIDI echoes are not sent back to where they came from. */
enum class Source { UI, MIDI_CONTROLLER, VIRUS, XY, LOAD, SEQ }

/**
 * The current single patch (edit buffer) plus global/multi values.
 * Values for pages 110..127 are kept: the Virus's six sysex pages, and the drum parts' pages.
 */
class Patch {
    val values = IntArray(18 * 128) // pages 110..127 (the volca drum uses 120..126)
    /** Name of a sound on a CC profile (the Virus keeps its name inside the patch data). */
    private var plainName = "Init"

    init { reset() }

    fun reset() {
        for (d in Params.all) values[slot(d.key)] = d.default
        name = "Init"
    }

    private fun slot(key: Int): Int = key - Page.D6E * 128

    operator fun get(key: Int): Int {
        val s = slot(key)
        return if (s in values.indices) values[s] else 0
    }

    operator fun set(key: Int, v: Int) {
        val s = slot(key)
        if (s in values.indices) values[s] = v and 0x7f
    }

    var name: String
        get() {
            if (!Profiles.current.virus) return plainName
            val sb = StringBuilder()
            for (i in 0 until 10) {
                val c = this[Page.B * 128 + 112 + i]
                sb.append(if (c in 32..126) c.toChar() else ' ')
            }
            return sb.toString().trimEnd()
        }
        set(v) {
            if (!Profiles.current.virus) { plainName = v.take(24); return }
            val padded = v.take(10).padEnd(10, ' ')
            for (i in 0 until 10) {
                var c = padded[i].code
                if (c !in 32..126) c = ' '.code
                this[Page.B * 128 + 112 + i] = c
            }
        }

    var category: Int
        get() = this[Page.B * 128 + 123]
        set(v) { this[Page.B * 128 + 123] = v }

    fun copyFrom(o: Patch) { System.arraycopy(o.values, 0, values, 0, values.size); plainName = o.plainName }

    /** A sound on a CC profile, as JSON: {"profile", "name", "v": {"Param name": value}}. Names keep it readable and robust. */
    fun toJson(): org.json.JSONObject {
        val v = org.json.JSONObject()
        for (d in Params.all) v.put(d.name, this[d.key])
        return org.json.JSONObject().put("profile", Profiles.current.id).put("name", name).put("v", v)
    }

    fun copy(): Patch = Patch().also { it.copyFrom(this) }

    /** The 512 bytes of a TI single: page A, page B, page 6E, page 6F. */
    fun singleData(): ByteArray {
        val out = ByteArray(512)
        val pages = intArrayOf(Page.A, Page.B, Page.D6E, Page.D6F)
        for ((n, p) in pages.withIndex())
            for (i in 0 until 128) out[n * 128 + i] = this[p * 128 + i].toByte()
        return out
    }

    fun setSingleData(data: ByteArray, len: Int = data.size) {
        val pages = intArrayOf(Page.A, Page.B, Page.D6E, Page.D6F)
        for ((n, p) in pages.withIndex())
            for (i in 0 until 128) {
                val at = n * 128 + i
                if (at < len) this[p * 128 + i] = data[at].toInt() and 0x7f
            }
    }

    companion object {
        /** Read a CC-profile sound written by [toJson]. Unknown names are ignored, missing ones keep their default. */
        fun fromJson(o: org.json.JSONObject): Patch? {
            val v = o.optJSONObject("v") ?: return null
            val p = Patch()
            for (d in Params.all) if (v.has(d.name)) p[d.key] = d.clamp(v.optInt(d.name, d.default))
            p.name = o.optString("name", "Untitled")
            return p
        }

        const val EDIT_BANK = 0x00
        const val EDIT_PROGRAM = 0x40

        /** Build a TI single dump (524 bytes). Bank 0 / program 0x40 is the single edit buffer. */
        fun singleDump(p: Patch, deviceId: Int, bank: Int = EDIT_BANK, program: Int = EDIT_PROGRAM): ByteArray {
            val out = ByteArrayOutputStream(530)
            out.write(byteArrayOf(0xF0.toByte(), 0x00, 0x20, 0x33, 0x01))
            out.write(deviceId and 0x7f)
            out.write(0x10)
            out.write(bank and 0x7f)
            out.write(program and 0x7f)
            val d = p.singleData()
            out.write(d, 0, 256)
            out.write(checksum(out.toByteArray()))
            out.write(d, 256, 256)
            out.write(checksum(out.toByteArray()))
            out.write(0xF7)
            return out.toByteArray()
        }

        /** Sum of bytes from the device id onwards, masked to 7 bits. */
        fun checksum(b: ByteArray): Int {
            var cs = 0
            for (i in 5 until b.size) cs += b[i].toInt() and 0xff
            return cs and 0x7f
        }

        fun isVirusSysex(m: ByteArray): Boolean =
            m.size >= 8 && (m[0].toInt() and 0xff) == 0xF0 && m[1].toInt() == 0x00 &&
                m[2].toInt() == 0x20 && m[3].toInt() == 0x33 && m[4].toInt() == 0x01

        /** Parse a single dump. Accepts TI (524 bytes) and A/B/C (267 bytes) dumps. */
        fun parseSingleDump(m: ByteArray): Patch? {
            if (!isVirusSysex(m) || (m[6].toInt() and 0xff) != 0x10) return null
            val p = Patch()
            val data = ByteArray(512)
            when {
                m.size >= 524 -> {
                    System.arraycopy(m, 9, data, 0, 256)
                    System.arraycopy(m, 9 + 256 + 1, data, 256, 256)
                    p.setSingleData(data)
                }
                m.size >= 267 -> {
                    System.arraycopy(m, 9, data, 0, 256)
                    p.setSingleData(data, 256)
                }
                else -> return null
            }
            return p
        }

        fun requestSingle(deviceId: Int, bank: Int = EDIT_BANK, program: Int = EDIT_PROGRAM): ByteArray =
            byteArrayOf(0xF0.toByte(), 0x00, 0x20, 0x33, 0x01, deviceId.toByte(), 0x30, bank.toByte(), program.toByte(), 0xF7.toByte())

        /** Split a .syx file into individual sysex messages. */
        fun splitSysex(bytes: ByteArray): List<ByteArray> {
            val res = ArrayList<ByteArray>()
            var start = -1
            for (i in bytes.indices) {
                val b = bytes[i].toInt() and 0xff
                if (b == 0xF0) start = i
                else if (b == 0xF7 && start >= 0) {
                    res.add(bytes.copyOfRange(start, i + 1)); start = -1
                }
            }
            return res
        }
    }
}
