package app.foxbox.session

/**
 * The in-app tour, shared so the Android and iPhone apps say the same thing: a page per part of the
 * studio. Each page has its text and, where the two phones differ, a line for each. It opens by itself
 * the first time the studio opens, and again from ☰ › Tutorial. [icon] is a block id (or "" for the
 * yeti) whose picture the page shows. [screen] is the screen shown behind the page where the app
 * can show it ("studio", "clips", "arrange", or "forge:<step>" for Noodle Forge's ready, count, idea and
 * result steps; "" leaves the screen as it is).
 */
object Tutorial {
    class Step(val title: String, val body: String, val android: String = "", val ios: String = "", val icon: String = "", val screen: String = "")

    val STEPS = listOf(
        Step("Welcome to 5 Eye Yeti",
            "A pocket studio: up to six blocks (instruments and drum machines) playing together in time. " +
                "This short tour shows where everything is. Open it again any time from ☰ › Tutorial.", screen = "studio"),
        Step("Noodle Forge",
            "This is Noodle Forge: it sets up a new song from a quick idea, so you start in the right tempo and key without " +
                "knowing either. Everything else waits while you're here, and nothing in your song changes until you tap Keep it. " +
                "Here's the whole thing in three steps.",
            android = "It's offered when you start a new song, and from your song's name (top left) › ⚒ Set up this song with Noodle Forge.",
            screen = "forge:ready"),
        Step("Forge 1: the beat",
            "Tap Start, then knock or tap four steady beats on the phone or the table. The lights count them in. " +
                "Those four beats set the song's tempo.", screen = "forge:count"),
        Step("Forge 2: the idea",
            "Straight after the beats, sing, hum or play your idea, one note at a time. The note you're on shows as you go. " +
                "Tap Done when you've finished (Start over if it went wrong).", screen = "forge:idea"),
        Step("Forge 3: the scale",
            "Noodle Forge lists the scales your idea fits, best first. Tap one to hear its notes, ▶ My idea plays back what you sang, " +
                "and Keep it sets the tempo and key and saves your idea as a clip on the block in front. Then you're in the Studio, ready to build on it.",
            screen = "forge:result"),
        Step("The Studio",
            "This is the Studio, where songs are written. Its purpose: play and shape sounds, and catch the good parts as clips. " +
                "The workflow: pick a block on the left, pick a preset, play it (or build a pattern in its sequencer), then record a clip. " +
                "Clips are the building blocks of everything after: the Clip Launcher plays them together as scenes, " +
                "and the Fire Escape lays scenes out into a whole song.", screen = "studio"),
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
                "into a clip after a count-in. Every clip goes straight into the Clip Launcher; delete one and it's gone everywhere.", icon = "pickup", screen = "studio"),
        Step("Latch: from the Studio to the Clip Launcher",
            "When you go to the Clip Launcher, the music keeps playing but every block sequencer switches off, so your " +
                "patterns don't play over the scenes. Latch a sequencer first and it keeps running there: a drum loop or bass line " +
                "you latch in the Studio becomes a bed under every scene you launch. The pipeline: write in the Studio, " +
                "record clips (and latch what should keep going), then launch them in the Clip Launcher.", icon = "hollows", screen = "studio"),
        Step("Clip Launcher and Flowers",
            "Your clips lie in the grass. Tap a clip to mute it, double-tap it to queue it (it flickers), then ▶ plays the queued scene; " +
                "the countdown to the next scene shows on the poetry stone, and playing clips sparkle. Hold a clip or flower to move it; let go and its mixer opens. " +
                "Flowers are effects you grow. Drag a line from a flower through clips to put them on its bus: only those clips get its effects. " +
                "Audition plays everything through a flower while you shape it.",
            android = "Under the blocks: the flower key opens Flowers and the green key opens the Clip Launcher.",
            ios = "➜ (on the left, or ☰) opens the Clip Launcher and ✿ opens Flowers.", screen = "clips"),
        Step("Mixer, arranging and tracks",
            "The Mixer sets each block's level and effects. Arrange lays your scenes out into a song. " +
                "Three audio tracks record your voice or a guitar; a track's amp plays your own .nam captures " +
                "through one of the cabs.",
            android = "The Fire Escape (the brick key at the bottom of the blocks) is where you arrange and mix. Scene → Song in the Clip Launcher lays a whole scene at the end of the song. " +
                "In its Mixer, put any lane on one flower's bus (✿ on its strip); each flower has bloom (its effect), grow (its volume), M and S. " +
                "Automate Flower counts in four, plays the song and records your flower moves; ↶ and ↷ undo and redo.",
            ios = "Mixer and Arrange are in ☰.", screen = "arrange"),
        Step("Radio, notes and Noodle",
            "Radio finds internet stations to listen to (and to record into a sampler, for your own use). " +
                "Notes is a notebook for lyrics and sketches. Noodle listens while you sing or hum and plays " +
                "it on the block in front (headphones help).", screen = "studio"),
        Step("Have fun",
            "That's the tour. Pick a block, pick a preset and make some noise. " +
                "Credits & licences and this tutorial are in ☰ whenever you want them."),
    )

    fun count() = STEPS.size
    fun title(i: Int) = STEPS[i].title
    fun icon(i: Int) = STEPS[i].icon
    fun screen(i: Int) = STEPS[i].screen
    /** The page's text, with the line for this phone. */
    fun body(i: Int, ios: Boolean): String {
        val s = STEPS[i]; val extra = if (ios) s.ios else s.android
        return if (extra.isEmpty()) s.body else s.body + "\n\n" + extra
    }
}
