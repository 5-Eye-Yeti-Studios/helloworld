package app.foxbox.session

/**
 * The in-app tour, shared so the Android and iPhone apps say the same thing: a page per part of the
 * studio. Each page has its text and, where the two phones differ, a line for each. It opens by itself
 * the first time the studio opens, and again from ☰ › Tutorial. [icon] is a block id (or "" for the
 * yeti) whose picture the page shows.
 */
object Tutorial {
    class Step(val title: String, val body: String, val android: String = "", val ios: String = "", val icon: String = "")

    val STEPS = listOf(
        Step("Welcome to 5 Eye Yeti",
            "A pocket studio: up to six blocks (instruments and drum machines) playing together in time. " +
                "This short tour shows where everything is. Open it again any time from ☰ › Tutorial."),
        Step("Your blocks",
            "Each picture down the left is a block. Tap one to bring it to the front and play it. " +
                "+ adds a block (up to six).",
            android = "Drag a block onto the tombstone that appears to take it out.",
            ios = "Hold a block to move it or take it out.", icon = "gusts"),
        Step("Play, stop and tempo",
            "Along the top: ▶ plays, ■ stops, the display shows the bar and beat (or the count-in and REC), " +
                "and the BPM arrows set the tempo. Everything saves as you go.",
            android = "Tap your project's name (top left) to go back to your projects. Hold BPM for tap tempo and the metronome.",
            ios = "◀ (top left) takes you back to your projects."),
        Step("The XY pad",
            "On Gusts, Reflections, Leaves and Bumble, drag across the picture to play and shape the sound. " +
                "Tap the X or Y tag to choose what each direction controls; its value shows while you move.", icon = "reflections"),
        Step("Chords and strings",
            "The chord keys play chords in the project's key and scale (set them with the arrows above the keys). " +
                "Hold a chord and the keyboard beside it becomes that chord's strings: strum across them or pluck one. " +
                "Hold a chord's small strings tab to get its strings without sounding the chord. " +
                "7th adds sevenths and ♫ loads chord palettes.", icon = "leaves"),
        Step("Steps",
            "Seq turns on the step sequencer: it plays single notes, one per step, never chords. Its rows are the notes of your key and scale, " +
                "and the chord buttons play on their own over it. Latch keeps it going after you let go. " +
                "While Seq is on its grid takes the strum pad's place: tap steps on and off (or drag along to draw them) and page through loops of up to 64 steps.", icon = "bumble"),
        Step("Drums and pads",
            "Hollows and Minds are drum machines: play their pads or build patterns in their grids. " +
                "Pickup is a 16-pad sampler: load or record a sound into a pad, chop it across the pads, " +
                "and build beats in its Seq grid, a row for every pad.", icon = "hollows"),
        Step("Sound and presets",
            "Sound Design opens the block in front: all of its knobs, and Presets with over 20 ready-made sounds for " +
                "each instrument. Save your own sounds as presets too.", icon = "minds"),
        Step("Clips",
            "Under the block: choose the clip length, then ● records what you play " +
                "into a clip after a count-in. Every clip goes straight into the Clip Launcher; delete one and it's gone everywhere.", icon = "pickup"),
        Step("Clip Launcher and Flowers",
            "The Clip Launcher has a column for each block: tap clips to queue a scene, then ▶ plays it. " +
                "Flowers are effects you grow, and each one is planted in the garden. In the Clip Launcher, drag a line from a " +
                "flower through clips to make a daisy chain: only those clips get its effects. Audition plays everything through a flower while you shape it.",
            android = "Under the blocks: the flower key opens Flowers and the green key opens the Clip Launcher.",
            ios = "➜ (on the left, or ☰) opens the Clip Launcher and ✿ opens Flowers."),
        Step("Mixer, arranging and tracks",
            "The Mixer sets each block's level and effects. Arrange lays your scenes out into a song. " +
                "Three audio tracks record your voice or a guitar; a track's amp plays your own .nam captures " +
                "through one of the cabs.",
            android = "The Fire Escape (the brick key at the bottom of the blocks) is where you arrange and mix. Daisy chains rest there (each lane has its own FX) and come back in the Clip Launcher.",
            ios = "Mixer and Arrange are in ☰."),
        Step("Radio, notes and Noodle",
            "Radio finds internet stations to listen to (and to record into a sampler, for your own use). " +
                "Notes is a notebook for lyrics and sketches. Noodle listens while you sing or hum and plays " +
                "it on the block in front (headphones help)."),
        Step("Have fun",
            "That's the tour. Pick a block, pick a preset and make some noise. " +
                "Credits & licences and this tutorial are in ☰ whenever you want them."),
    )

    fun count() = STEPS.size
    fun title(i: Int) = STEPS[i].title
    fun icon(i: Int) = STEPS[i].icon
    /** The page's text, with the line for this phone. */
    fun body(i: Int, ios: Boolean): String {
        val s = STEPS[i]; val extra = if (ios) s.ios else s.android
        return if (extra.isEmpty()) s.body else s.body + "\n\n" + extra
    }
}
