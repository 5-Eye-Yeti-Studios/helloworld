package app.foxbox.session

/**
 * The in-app tour, shared so the Android and iPhone apps say the same thing: a page per part of the
 * studio: what each instrument is, the workflow, the special features and the extras. Each page has its text
 * and, where the two phones differ, a line for each. It opens by itself the first time the studio opens, and
 * again from ☰ › Tutorial. [icon] is a block id (or "" for the
 * yeti) whose picture the page shows. [screen] is the screen shown behind the page where the app
 * can show it ("studio", "clips", "arrange", or "forge:<step>" for Noodle Forge's ready, count, idea and
 * result steps; "" leaves the screen as it is).
 */
object Tutorial {
    class Step(val title: String, val body: String, val android: String = "", val ios: String = "", val icon: String = "", val screen: String = "")

    val STEPS = listOf(
        Step("A quick guide",
            "Leshy Groove Studio is a pocket studio: up to six instruments (blocks) playing together in time, in your song's key, so " +
                "chords and notes always fit. This guide covers what each instrument is, how a song comes together, the special " +
                "features and the handy extras. Skip what you know; it's in ☰ › Tutorial any time.", screen = "studio"),

        // ---- who the instruments are
        Step("The melodic blocks",
            "Gusts: a warm analog-style synth (two oscillators, super saw, binaural, patch cords). " +
                "Reflections: a sampler that plays any sound across the keys, loaded or recorded, with time stretch. " +
                "Leaves: a granular synth that scatters a sustained tone into grains; Focus pulls them into one clear note. " +
                "Bumble: a mono wavetable bass with a harmonic fuzz that can grow the chord you tapped. " +
                "Surf: tapped strings on a fretboard. Strike a string to hammer on, slide to glide note to note; Chromatic " +
                "turns it into a real instrument, with a chord chart of the shapes.",
            ios = "Surf is on Android for now.", icon = "gusts"),
        Step("The drum and pad blocks",
            "Minds: generative drums. Start from a plain beat and turn up Generative, mutation and chaos to let it evolve. " +
                "Hollows: modelled drums and percussion where every hit lands on what's still ringing, so fast rides build into a wash. " +
                "Any pad can be any sound. " +
                "Pickup: a vintage 16-pad sampler. Load or record into pads, chop one long sample across all 16 (it finds the tempo and key for you, and can stretch it to the song's tempo), " +
                "and sequence them in its grid.", icon = "hollows"),

        // ---- the workflow
        Step("Start from an idea: Noodle Forge",
            "Don't know the tempo or key? Noodle Forge works them out. Tap four steady beats on the phone or the table (that's the tempo), " +
                "then sing, hum or play your idea one note at a time and tap Done. It lists the scales your idea fits, best first; " +
                "Keep it sets the song's tempo and key and saves the idea as a clip. Nothing changes until you tap Keep it. " +
                "Keep it short and simple: a few bars of clear notes (a hook, not the whole song) gives the best result.",
            android = "It's offered when you start a new song, and from your song's name (top left) › ⚒ Set up this song with Noodle Forge.",
            screen = "forge:ready"),
        Step("The workflow",
            "Studio → clips → Clip Launcher → Arrangement view. In the Studio, play a block and tap ● Record clip: after a count-in, " +
                "what you play becomes a clip (nothing is snapped to a grid, so your feel stays). Record a part on a second block the same way, " +
                "and tap clips in the bottom bar to highlight them (one per instrument; tap again to let go): ▶ plays every highlighted clip together, " +
                "and ● Record clip starts them after the count-in, so you can play along. Every clip goes straight into the Clip Launcher, which plays clips as scenes, " +
                "and the Arrangement view lays scenes out into a whole song.", screen = "studio"),
        Step("Two ways to record: clips or the song",
            "● Record clip makes a loop: a few bars on one instrument (and any armed audio track) that goes into the Clip Launcher, " +
                "to repeat, mix and match in scenes. Use it to build up parts. " +
                "● Song records a performance: everything you play on every instrument, plus the armed audio tracks, for as long as you like, " +
                "laid straight onto the Arrangement view at the end of the song. Nothing loops and nothing goes in the Clip Launcher. " +
                "Use it to play a whole verse or the whole song in one go. Highlighted clips play along with both (from a stop they start " +
                "after the one-bar count-in), but only what you play live is recorded. Tap ■ Song (or ■) to stop.",
            android = "● Song is in the top bar of the Studio and the Clip Launcher. Arm an audio track (Arm on its strip) to record it too.",
            screen = "studio"),
        Step("Sequencers and Latch",
            "Seq swaps the strum pad for a step grid (single notes in your scale, up to 64 steps) while the chord keys play over it. " +
                "Going to the Clip Launcher switches every block sequencer off so patterns don't play over your scenes, unless you Latch it: " +
                "a latched drum loop or bass line keeps running as a bed under every scene.", icon = "bumble", screen = "studio"),
        Step("Clip Launcher and Flowers",
            "Tap a clip to mute it, double-tap to queue it (it flickers), then ▶ plays the queued scene; the countdown shows on the poetry stone. " +
                "Hold a clip or flower to move it; let go and its mixer opens. Flowers are effects you grow: drag a line from a flower " +
                "through clips and only those clips get its effect. Audition plays everything through a flower while you shape it.",
            android = "Under the blocks: the flower key opens Flowers and the green key opens the Clip Launcher.",
            ios = "➜ (on the left, or ☰) opens the Clip Launcher and ✿ opens Flowers.", screen = "clips"),
        Step("Arrangement view",
            "Arrange and mix the whole song. Lanes for each block, three audio tracks for your voice or guitar (with your own .nam amp " +
                "captures through the cabs), and a mixer.",
            android = "The brick key at the bottom of the blocks opens it. Scene → Song in the Clip Launcher lays a scene at the end of the song. " +
                "In the Mixer, put any lane on a flower's bus (✿ on its strip); Automate Flower counts in four, plays the song and records " +
                "your flower moves. ↶ and ↷ undo and redo.",
            ios = "Mixer and Arrange are in ☰.", screen = "arrange"),

        // ---- special features
        Step("Chords that become strings",
            "Hold a chord and the pad beside it turns into that chord's strings: strum across them or pluck one. Hold a chord's small " +
                "strings tab to get the strings without sounding the chord. 7th adds sevenths; ♫ loads chord palettes. " +
                "On the XY pad, tap the X or Y tag to choose what each direction controls.", icon = "leaves"),
        Step("Ringing chords and Macros",
            "Hold a chord and switch instrument: it keeps ringing until you lift your finger. Macros (top bar) are one-press moves, up to five a song: " +
                "Follow and Pick-up make other instruments answer what you play, Shift changes how they follow (and can change key on the next bar), " +
                "Drop clears the stage, Queue waits for the bar line to launch a change, and Melt blends one scene into another. " +
                "Hold a macro key to change it.",
            ios = "Macros are on Android for now.", icon = "minds"),
        Step("The Noodler",
            "Tap the Noodler and hum, sing or play; tap again and it writes down the notes as a clip on the block in front, " +
                "vibrato and all handled for you. Its Chords mode listens to a guitar or piano and turns what you strum into a chord palette. " +
                "Hold it for its settings (Bare melody or Runs & flourishes, and more). Headphones help.",
            android = "It's the key at the top right, beside the radio and notebook.", screen = "studio"),
        Step("Songbook",
            "Turn your song into paper: sheet music, a fake book, tablature for guitar, bass, ukulele or mandolin, and chord charts, " +
                "with any tuning. Type lyrics, or let it hear the words from a sung take. Export MusicXML for other notation apps.",
            android = "☰ Menu › Songbook…", ios = "The Songbook is on Android for now.", icon = "pickup"),

        // ---- the notebook's drawing board and animations
        Step("Draw and animate in the notebook",
            "The notebook is a memo pad for lyrics and ideas, and it hides a drawing board for pictures and little animations. " +
                "Open the notebook and draw a box on a page: it becomes a sketch window (wide, square or tall). Tap it to open the drawing board, " +
                "with brushes, fill, shapes, layers, pictures and a lasso. Add frames to animate: onion skin shows the frame before, ▶ plays it back, " +
                "and you can export it as a video, a PNG sequence or a sprite sheet. Back in the notebook, the sketch plays on the page as you scroll.",
            android = "The notebook key is at the top right of every screen, beside the radio. In the notebook, the memo-book menu (top left) also has " +
                "New drawing board… and Insert a picture on this page….", screen = "studio"),

        // ---- the extras
        Step("Handy extras",
            "Tuner (in ☰) for your guitar or voice; Reflections, Leaves and every Pickup pad have one built in too. " +
                "Radio plays internet stations (and can record into a sampler, for your own use). The notebook holds lyrics and sketches. " +
                "Presets, banks, Minds and Hollows sounds all import and export to share. Plug in a MIDI keyboard or pad controller and it just plays. " +
                "Changing key moves every melodic clip with it. " +
                "Nothing lands in your storage unless you save it: takes, songs, samples and sheet music go to a 5iY folder (Documents, unless you pick another place in File), each named for you first.", screen = "studio"),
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
