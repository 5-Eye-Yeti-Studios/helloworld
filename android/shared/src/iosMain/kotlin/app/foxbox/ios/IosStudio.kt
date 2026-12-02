package app.foxbox.ios

import app.foxbox.audio.Core
import app.foxbox.audio.Engine
import app.foxbox.audio.Param
import app.foxbox.blocks.Blocks
import app.foxbox.engines.Hollows
import app.foxbox.engines.Minds
import app.foxbox.json.JSONArray
import app.foxbox.json.JSONObject

/**
 * More of the studio for the iPhone: every block's sound (its parameters, section by section), the
 * drum grids (Minds and Hollows) and the melodic blocks' step sequencer, Hollows' kits and recipes,
 * the blocks in the session, and projects (saved as JSON by the app).
 */
object IosStudio {
    private fun e(id: String): Engine = Core.engine(id)
    private fun p(id: String, pid: String): Param? = e(id).p.all[pid]

    // ------------------------------------------------------------------ blocks in the session
    /** Every kind of block (id), and its name and one-line description. */
    fun blockTypes(): List<String> = Blocks.types.map { it.id }
    fun blockBlurb(id: String): String = Blocks.type(id)?.blurb ?: ""
    const val MAX_BLOCKS = Blocks.MAX

    // ------------------------------------------------------------------ the sound, section by section
    fun sections(id: String): List<String> = e(id).p.sections.keys.toList()
    fun params(id: String, section: String): List<String> = e(id).p.sections[section]?.map { it.id } ?: emptyList()
    fun paramName(id: String, pid: String): String = p(id, pid)?.name ?: pid
    fun paramText(id: String, pid: String): String = p(id, pid)?.text() ?: ""
    fun paramNorm(id: String, pid: String): Float = p(id, pid)?.norm?.coerceIn(0f, 1f) ?: 0f
    fun setParamNorm(id: String, pid: String, n: Float) { p(id, pid)?.norm = n }
    fun paramChoices(id: String, pid: String): List<String> = p(id, pid)?.choices ?: emptyList()
    fun paramIndex(id: String, pid: String): Int = p(id, pid)?.index ?: 0
    fun setParamIndex(id: String, pid: String, i: Int) { p(id, pid)?.set(i.toFloat()) }
    fun resetParam(id: String, pid: String) { p(id, pid)?.let { it.set(it.def) } }

    // ------------------------------------------------------------------ drum grids (Minds, Hollows)
    fun isDrums(id: String) = id == "minds" || id == "hollows"
    fun rows(id: String): Int = if (id == "hollows") Hollows.SLOTS else Minds.DRUMS.size
    fun rowName(id: String, r: Int): String = if (id == "hollows") Core.hollows.names.getOrElse(r) { "" } else Minds.DRUMS.getOrElse(r) { "" }
    fun step(id: String, r: Int, s: Int): Float = if (id == "hollows") Core.hollows.pattern[r][s] else Core.minds.pattern[r][s]
    /** Minds: on/off. Hollows: soft, medium, loud, off. */
    fun tapStep(id: String, r: Int, s: Int) { if (id == "hollows") Core.hollows.cycleStep(r, s) else Core.minds.toggleStep(r, s) }
    fun clearGrid(id: String) { if (id == "hollows") Core.hollows.clear() else Core.minds.clear() }
    fun playStep(id: String): Int = if (!Core.transport.playing) -1 else if (id == "hollows") Core.hollows.currentStep else Core.minds.currentStep
    /** The generative layer (Minds only): how much is mixed in, a new one, keep it. */
    fun mindsNewLayer() = Core.minds.generate((1..99999).random())
    fun mindsKeep() = Core.minds.keepGenerated()
    fun mindsGenerated(r: Int, s: Int): Boolean = Core.minds.generated[r][s] > 0f

    // the block's sequencer switch (drums, and melodic blocks' step sequencers)
    fun hasSeq(id: String): Boolean = e(id).seqSwitch != null
    fun seqOn(id: String): Boolean = e(id).seqSwitch?.on ?: false
    fun setSeqOn(id: String, on: Boolean) { e(id).seqSwitch?.set(if (on) 1f else 0f) }

    // ------------------------------------------------------------------ the melodic step sequencer
    fun hasNoteSeq(id: String): Boolean = e(id).seq != null
    /** Step s: -1 if off, else its scale degree (0 = the root). */
    fun noteStep(id: String, s: Int): Int = e(id).seq?.steps?.getOrNull(s)?.let { if (it.on) it.degree else -1 } ?: -1
    fun noteAccent(id: String, s: Int): Boolean = e(id).seq?.steps?.getOrNull(s)?.accent ?: false
    /** Taps degree d on step s: on (or moved there), or off if it was already that. */
    fun tapNote(id: String, s: Int, d: Int) {
        val st = e(id).seq?.steps?.getOrNull(s) ?: return
        if (st.on && st.degree == d) st.on = false else { st.on = true; st.degree = d }
    }
    fun toggleAccent(id: String, s: Int) { e(id).seq?.steps?.getOrNull(s)?.let { it.accent = !it.accent } }
    fun notePlayStep(id: String): Int = if (!Core.transport.playing) -1 else e(id).seq?.playStep ?: -1
    fun noteSteps(id: String): Int = e(id).seq?.length?.value?.toInt() ?: 16
    fun clearNotes(id: String) { e(id).seq?.steps?.forEach { it.on = false; it.accent = false; it.slide = false } }

    // ------------------------------------------------------------------ Hollows
    fun hollowsKits(): List<String> = Hollows.KITS.map { it.first }
    fun hollowsApplyKit(k: Int) = Core.hollows.applyKit(k)
    fun hollowsRecipes(): List<String> = Hollows.RECIPES.map { it.name + " · " + Hollows.MODELS[it.model].lowercase() }
    fun hollowsApplyRecipe(slot: Int, r: Int) = Core.hollows.applyRecipe(slot, Hollows.RECIPES[r])
    /** Hollows' params for one instrument (s0…s7) and what Character means for its model. */
    fun hollowsSlotParams(slot: Int): List<String> = Core.hollows.slots[slot].all.map { it.id }
    fun hollowsCharacter(slot: Int): String = Hollows.CHARACTER[Core.hollows.slots[slot].model.index]
    var hollowsChosen: Int get() = Core.hollows.chosen; set(v) { Core.hollows.chosen = v.coerceIn(0, Hollows.SLOTS - 1) }

    // ------------------------------------------------------------------ projects
    /** The whole studio as JSON: the blocks, the tempo, and every engine's sound and patterns. */
    fun saveProject(name: String, blocks: List<String>): String {
        val engines = JSONObject()
        for (en in Core.engines) { val o = JSONObject(); o.put("params", en.p.save()); en.saveExtra(o); engines.put(en.id, o) }
        return JSONObject().put("format", "5iy-ios-project").put("version", 1).put("name", name)
            .put("bpm", Core.transport.bpm.toDouble()).put("blocks", JSONArray(blocks)).put("engines", engines).toString()
    }
    /** Reads a project: sets every engine; returns its blocks (empty if it can't be read). */
    fun loadProject(json: String): List<String> = runCatching {
        val o = org.json.JSONObject(json)   // the iOS JSON (common code has no parser)
        val engines = o.optJSONObject("engines")
        for (en in Core.engines) {
            val eo = engines?.optJSONObject(en.id) ?: continue
            en.p.load(eo.optJSONObject("params"))
            IosAudio.post { en.loadExtra(eo) }
        }
        Core.transport.bpm = o.optDouble("bpm", 120.0).toFloat().coerceIn(40f, 220f)
        val a = o.optJSONArray("blocks")
        val list = ArrayList<String>()
        if (a != null) for (i in 0 until a.length()) { val id = a.getString(i); if (Blocks.type(id) != null) list += id }
        list
    }.getOrDefault(emptyList())
    /** Puts every engine back as it starts (for a new project). */
    fun resetAll() {
        for (en in Core.engines) { en.p.all.values.forEach { it.set(it.def) }; IosAudio.post { en.allOff() } }
        Core.transport.bpm = 120f
    }
}
