package app.foxbox.ios

import app.foxbox.audio.Core
import app.foxbox.audio.Engine
import app.foxbox.audio.Param
import app.foxbox.blocks.Blocks
import app.foxbox.engines.Hollows
import app.foxbox.engines.Minds

/**
 * More of the studio for the iPhone: every block's sound (its parameters, section by section), the
 * drum grids (Minds and Hollows) and the melodic blocks' step sequencer, Hollows' kits and recipes,
 * the blocks in the session, and projects (saved as JSON by the app).
 */
object IosStudio {
    private fun e(id: String): Engine = Core.engine(id)
    /**
     * Whose settings: a block ("gusts"), a lane's inserts ("lane:gusts", "lane:track0"), its Wraith
     * ("wraith:gusts"), its flower effects ("laneflower:gusts"), a track's strip ("strip:0"), the master
     * strip ("master"), a track's amp ("amp:0"), or a flower ("flower:<id>").
     */
    private fun params(target: String): app.foxbox.audio.Params? {
        val mx = IosAudio.mixer
        val k = target.substringAfter(':')
        return when {
            target.startsWith("lane:") -> mx.laneFx(k).p
            target.startsWith("wraith:") -> mx.laneFx(k).wraith.p
            target.startsWith("laneflower:") -> mx.laneFx(k).flower.p
            target.startsWith("strip:") -> mx.stripFx.getOrNull(k.toIntOrNull() ?: -1)?.p
            target == "master" -> mx.masterFx.p
            target.startsWith("amp:") -> mx.amps.getOrNull(k.toIntOrNull() ?: -1)?.p
            target.startsWith("flower:") -> IosSession.session.flowerById(k)?.p
            else -> runCatching { e(target).p }.getOrNull()
        }
    }
    private fun p(id: String, pid: String): Param? = params(id)?.all?.get(pid)
    /** The lanes (each block type, then the three tracks) and their names. */
    fun laneIds(): List<String> = IosAudio.mixer.laneIds
    fun laneName(i: Int): String = IosAudio.mixer.laneNames.getOrElse(i) { "" }
    fun laneActive(id: String): Boolean = IosAudio.mixer.laneFx(id).active
    fun laneReduction(id: String): Float = IosAudio.mixer.laneFx(id).compReduction

    // ------------------------------------------------------------------ blocks in the session
    /** Every kind of block (id), and its name and one-line description. */
    fun blockTypes(): List<String> = Blocks.types.map { it.id }
    fun blockBlurb(id: String): String = Blocks.type(id)?.blurb ?: ""
    const val MAX_BLOCKS = Blocks.MAX

    // ------------------------------------------------------------------ the sound, section by section
    fun sections(id: String): List<String> = params(id)?.sections?.keys?.toList() ?: emptyList()
    fun params(id: String, section: String): List<String> = params(id)?.sections?.get(section)?.map { it.id } ?: emptyList()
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
    /** Hollows: is this step the instrument's second hit (a rimshot, the bell, a choke…)? Holding a step switches it. */
    fun stepAlt(id: String, r: Int, s: Int): Boolean = id == "hollows" && Core.hollows.alt[r][s]
    fun holdStep(id: String, r: Int, s: Int) { if (id == "hollows") Core.hollows.toggleAlt(r, s) }
    fun hollowsAltName(slot: Int): String = Hollows.ALTS[Core.hollows.slots[slot].alt.index]
    /** Hollows: a step's exact velocity (drag a step up or down). */
    fun setStepVel(id: String, r: Int, s: Int, v: Float) { if (id == "hollows") Core.hollows.setStep(r, s, v) }
    /** Hollows: pads write into the grid while playing. */
    var hollowsPadRec: Boolean get() = Core.hollows.padRec; set(v) { Core.hollows.padRec = v }
    fun hollowsRecordPad(slot: Int, vel: Float, second: Boolean): Int = Core.hollows.recordPad(slot, vel, second)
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
    /** A drum grid's loop length (1 to 64 steps; Minds, Hollows, Pickup). */
    fun loopLength(id: String): Int = when (id) { "hollows" -> Core.hollows.length.value.toInt(); "pickup" -> Core.pickup.length.value.toInt(); else -> Core.minds.length.value.toInt() }
    /** Sets it; bars that come into the loop empty start as a copy of the bar before. */
    fun setLoopLength(id: String, n: Int) { when (id) { "hollows" -> Core.hollows.setLength(n); "pickup" -> Core.pickup.setLength(n); else -> Core.minds.setLength(n) } }
    /** A melodic block's sequencer length (1 to 64). */
    fun setNoteSteps(id: String, n: Int) { e(id).seq?.setLength(n) }
    /** Hollows: copy every setting of one instrument onto another. */
    fun hollowsCopy(from: Int, to: Int) = Core.hollows.copySlot(from, to)
    fun hollowsKits(): List<String> = Hollows.KITS.map { it.first }
    fun hollowsApplyKit(k: Int) = Core.hollows.applyKit(k)
    fun hollowsRecipes(): List<String> = Hollows.RECIPES.map { it.name + " · " + Hollows.MODELS[it.model].lowercase() }
    fun hollowsApplyRecipe(slot: Int, r: Int) = Core.hollows.applyRecipe(slot, Hollows.RECIPES[r])
    /** Hollows' params for one instrument (s0…s7) and what Character means for its model. */
    fun hollowsSlotParams(slot: Int): List<String> = Core.hollows.slots[slot].all.map { it.id }
    fun hollowsCharacter(slot: Int): String = Hollows.CHARACTER[Core.hollows.slots[slot].model.index]
    var hollowsChosen: Int get() = Core.hollows.chosen; set(v) { Core.hollows.chosen = v.coerceIn(0, Hollows.SLOTS - 1) }

}
