package app.foxbox.session

/**
 * The user manual: every feature and how to use it, chapter by chapter, opened from ☰ Menu › User manual.
 * Plain text so Android and iPhone show the same words: paragraphs are separated by a blank line, and a line
 * starting "• " is a bullet. Keep it in step with the app (the Tutorial is the short tour; this is the reference).
 */
object Manual {
    class Chapter(val title: String, val body: String)

    val chapters: List<Chapter> = listOf(
        Chapter("Getting started", """
Leshy Groove Studio is a music studio for your phone or tablet, played sideways. You play instruments called blocks, record what you play as clips, perform the clips as scenes in the Clip Launcher, and lay out the whole song on the Arrangement view.

• Projects: the app opens on your songs. Tap ＋ New project, or tap a song to open it. Hold a song to rename, duplicate or delete it.
• Noodle Forge is offered when you start a new song: tap four steady beats for the tempo, then sing or play your idea one note at a time. It finds the key and saves the idea as a clip. Skip it if you already know your tempo and key.
• The tour: ☰ Menu › Tutorial walks through the studio a page at a time. This manual is the full reference.

Your work saves itself as you go. Nothing is written to your phone's storage until you choose to save or export something.

Headphones are best when you record from the microphone, so the speaker doesn't leak into the take.
""".trim()),

        Chapter("The Studio screen", """
The Studio is where you play and record. Down the left is the rail of blocks; the instrument you tapped fills the middle; the bottom bar holds that block's clips.

The top bar, left to right:
• Your song's name: back to your songs. Its menu also offers Noodle Forge for this song.
• ▶ Play and ■ Stop.
• ● Song: song record (see Recording). It records everything you play straight onto the Arrangement view.
• Macros: one-press performance moves (see Macros).
• The bar.beat counter, BPM (tap the middle to type a tempo, hold for the tempo and metronome tools) and Click, the metronome. On narrow phones Click lives in the BPM's hold menu.
• ☰ Menu: File, Songbook, Audio settings, MIDI, Tuner, Tutorial, User manual, Report a problem and more.

Top right on every screen are the Noodler key, the radio and the notebook.

The rail:
• Tap a block's icon to play it. Tap ＋ to add a block (up to six). To remove one, hold its icon until it clicks and drag it onto the R.I.P. tombstone. Its clips are kept and come back if you add the block again.
• Under the blocks: the flower key opens Flowers, the green key opens the Clip Launcher, and the brick key opens the Arrangement view.
""".trim()),

        Chapter("Playing the blocks", """
Melodic blocks (Gusts, Reflections, Leaves and Bumble) share one layout:

• Chord keys: seven chords that follow the song's Key and Scale. Tap one to play it. Beside them: Key, Scale, Octave and 7th. Octave only moves the instrument in front, so a bass and a lead can sit apart.
• ♫ Chord palettes: load one of 18 genre palettes, save your own, or edit: tap a chord key to change its root, borrow it from another scale, its chord type and its voicing. Borrowed chords show their numeral in gold.
• Strum pad: hold a chord and swipe across the strings. With Strum switched off, holding a chord keeps the note pad, so you can play a tune over it. Hold Strum for Re-pluck (Retrigger or Legato) and the number of strings (4 to 12).
• XY pad: drag to bend the sound. Tap X ▾ or Y ▾ to choose what each axis controls, or Presets… for both at once (Bend + Filter is the standard). STAY keeps the values where you let go; HOME springs back to the home position (double-tap the crosshair in Stay to set it).
• Seq: a step sequencer of 16 to 64 steps, single notes in your scale. ◀ ▶ under Steps add or remove bars; ◀ ▶ under Bar turn the page.
• Latch: keeps a sequencer running when you go to the Clip Launcher, as a bed under every scene.
• Arp: plays held notes one at a time in time with the song. Hold Arp for pattern, rate, octaves, gate and Hold.

Notes are named the way the key spells them, everywhere: on the chords, the strings, the note pad and the tuner.

Stop lets every note go as if you lifted your fingers, so tails ring out instead of being cut.
""".trim()),

        Chapter("The instruments", """
• Gusts (wind): a virtual analog synth. Two oscillators with coarse and fine tune, sub, noise, super saw, binaural spread, ring mod, grit, two LFOs and a mod envelope on patch cords, delay and reverb.
• Reflections (water): a sampler. Record from the mic (● Rec, with Bars or Free length) or load a sample, then set start, end, loop, reverse and time stretch. It has a delay and a sample tuner that shows the note the sample plays.
• Leaves: a granular synth. Its source is one sustained note whose colour changes along it; Position picks the colour and Focus lines the grains up into one clear note. Lock, Glitch, 8 and 4 sit under the XY pad. It has its own tuner.
• Minds (mushroom): generative drums. Starts on a plain beat; Generative, density, swing, mutation, chaos, glitch and crush let it grow. Sounds are numbered; name, save, import and export your own.
• Bumble (bee): a mono wavetable bass synth. Eight tables of its own plus eight slots for your own WAV tables (Tables…), Harmonics distortion (from a warm glow to fuzz) whose Chord setting follows the chord you tapped, five filters, and patch cords.
• Pickup (truck): a 16-pad sampler. Load or record a sound to each pad, chop a sample across the pads, play with the Chop tab in time, Find BPM, Stretch to song, Find key, banks to save and share, and a pad sequencer (Seq).
• Hollows (ghost): physically modelled drums and percussion. Eight instruments, each a drum skin, snare, hand drum, wood, metal bar, bell, cymbal or shaker. Every hit lands on what is still ringing. Grid or Pads, second hits, choke groups, tone layers, kit effects, and a library of sounds (Sounds…).
• Surf: tapped strings on a fretboard, played by hand. In key, every fret is the next scale note; Chromatic makes it a real all-fourths fretboard to learn on. Chords shows shapes to tap. It has a bend wheel, Drive and an optional oscillator under the strings.

Every block has Presets: factory sounds, your own, Share this sound, Share all my presets and Import. Sampler presets carry their samples, so they sound the same on another phone.
""".trim()),

        Chapter("Recording: clips and songs", """
There are two record buttons, for two different jobs.

● Record clip makes a loop.
• It is in the Studio, under the block in front. After a count-in, what you play on that block becomes a clip of a few bars.
• The clip goes into the Clip Launcher, ready to repeat, mix and match in scenes. It also appears in the Studio's bottom bar.
• Use it to build up parts one at a time: a beat, then a bass line, then chords.
• Audio tracks: in the Clip Launcher, ● Arm a track's strip (Red, Yellow or Blue) and tap ● Rec. It counts in two bars and records your voice or guitar as a take, rounded to whole bars.

● Song records a performance.
• It is in the top bar of the Studio and the Clip Launcher.
• It records everything you play on every instrument, plus any armed audio tracks, for as long as you play. Nothing is rounded to bars and nothing loops.
• When you stop, it is laid straight onto the Arrangement view, after everything already in the song (the message tells you which bar). Nothing goes into the Clip Launcher.
• From a stop it counts in one bar. If the music is already playing, it starts recording at once.
• Tap ■ Song (or ■ Stop) to finish.
• Use it to play a whole verse, a solo or the whole song in one go.

In the Studio, the clips you highlighted in the bottom bar play along with both (from a stop they start after the count-in). In the Clip Launcher, start a scene with ▶ Play, then tap ● Song to record over it. Only what you play live is recorded.

Timing is kept as you play it: nothing is snapped to a grid, so swing and feel stay. Only the first note of a take gets a little help onto the beat. The phone's audio delay is taken out automatically; fine-tune it with Audio settings › Recording offset.

On the Arrangement view itself, ● Rec records the lanes you armed there (tap a lane's name, then Arm).
""".trim()),

        Chapter("Clips in the Studio", """
The bottom bar lists the clips of the block in front.

• Tap a clip to highlight it (◆). One clip per block can be highlighted; tapping another on the same block moves the highlight, and tapping the highlighted one lets it go.
• ▶ plays every highlighted clip on every block together.
• ● Record clip starts the highlighted clips after the count-in, so you can play along to them.
• Hold a clip for Play/Stop, length, rename, MIDI export and delete.

Changing key takes the melodic clips with it, everywhere in the song (drums and recorded audio stay as they are). While the music plays, the change waits for the next bar line.
""".trim()),

        Chapter("Clip Launcher", """
The Clip Launcher is where you perform. Clips, audio takes, planted flowers and a mossy poetry stone lie over the grass.

The top row: ◀ Studio, Arranger ▶, ▶ Play, ■ Stop, Click, ● Rec (records the armed audio tracks as clips), ● Song (song record onto the Arrangement view), ⤨ Shuffle (deals everything out to new spots) and Scene → Song (lays the scene that's playing at the end of the song on the Arrangement view).

• Double-tap a clip to queue it (it flickers). ▶ Play starts the queued scene when the current loop comes round; the countdown shows on the poetry stone.
• Tap a clip to mute or unmute it.
• Hold a clip or flower until it clicks to move it; let go and its mixer opens (volume, pan, ✎ Rename). Drag it onto R.I.P. to lay it to rest.
• The mixer, bottom left: a strip for each audio track (Red, Yellow, Blue) with a meter, ● Arm, its input and Mon (hear the input live; use headphones). Each track holds up to 6 minutes.
• The Master strip: a meter, the master fader and ● Tape. Arm the tape, play, and stop: the mix is saved as a song file in 5iY/Audio/Songs.
• Tap the poetry stone for a line of poetry.

Going between the Studio and the Clip Launcher stops what was playing. Block sequencers switch off unless you Latch them.
""".trim()),

        Chapter("Flowers (effects)", """
Flowers are effects you design and grow.

• Open Flowers from the flower key on the rail. Each flower can have Pitch shift, Resonators (three tuned combs playing a chord), Modulation (chorus, flanger, phaser, ring mod, decimator, tremolo), Delay and Reverb (with shimmer), Pan (with auto-pan), Stutter, a 16-step Gate and a six-slot Mod Matrix.
• Audition plays everything through the flower while you shape it.
• Plant in garden puts it in the Clip Launcher.

Daisy chains: in the Clip Launcher, drag a line from a flower through any clips. Only those clips go through its effects. Up to three chains, traced in red, yellow and blue. Double-tap a flower to undo its chain; tap it for its bloom (wet) and grow (volume) faders.

On the Arrangement view, put any lane on a flower's bus (✿ on its mixer strip). Automate Flower counts in four, plays the song and records your flower moves.
""".trim()),

        Chapter("Arrangement view", """
The Arrangement view lays out the whole song from left to right, with a lane for each block and three audio tracks.

• Open it from the brick key on the rail, or Arranger ▶ in the Clip Launcher.
• The top bar plays, records and loops; the bottom bar edits. ↶ and ↷ undo and redo.
• Fill it with ● Song from the Studio or Clip Launcher, Scene → Song from the Clip Launcher, or ● Rec here.
• Tap a lane's name for its options: Arm (so ● Rec records it), the play surface (play the block full screen over the lanes and record a performance), and the clips you can drop in.
• Drag a block to move it; drag its edges to trim. Tap the ruler to move the playhead; set a loop to repeat a section.
• Audio tracks record from their input. Each can run your own .nam amp captures through the cabs.
• The Mixer: a strip per lane with level, pan, mute, solo, Mon and its flower bus.
""".trim()),

        Chapter("Macros", """
The Macros key on the top bar sets up to five one-press macros per song. Each appears on the top bar in its own colour. Hold a macro key to change, rename, move or delete it.

• Follow: switch it on, hold a note or chord, and change instrument. The new instrument joins and answers what you play next, with notes, chords or both, and the style you choose for each instrument (Staccato, Mirror, Drone; First only or Every strike).
• Pick-up: set up like a Follow with a roster. Press it and the whole roster follows the instrument you're playing at once. Press again to let them go.
• Shift: moves everything to a new way of following in one press, and can change key on the next bar.
• Drop: stops every clip and sequencer except the instrument you have open and the ones you tick.
• Queue: waits for the next bar (or the longest clip to come round), then runs its drops, clips, sequencers, follows and flower changes. Tap again to cancel.
• Melt (experimental): melts the scene that's playing into a scene of clips you tick, over 1 to 8 bars. The first press listens; when the key flickers violet, teal and sky, the next press melts.

With no Follow on, a held chord simply keeps ringing until you lift your finger, even when you move to another instrument.
""".trim()),

        Chapter("Noodler and Noodle Forge", """
The Noodler (top right) listens to you through the microphone. Hold NOODLE to choose what it does:

• Capture: sing or hum a tune, then stop. It becomes a clip on the block you chose.
• Live: the block plays along as you sing. Headphones are needed, or it hears itself.
• Chords: strum or play through your chords, a bar or two each. It works out your tuning, hears the chords and makes a chord clip. To palette puts them on your chord keys.

Noodle Forge sets a song up from an idea: tap four steady beats for the tempo, then sing or play the idea one note at a time and tap Done. It lists the scales your idea fits, best first. Keep it sets the tempo and key and saves the idea as a clip. A short hook of clear notes works best.

If the metronome can be heard by the mic, its clicks can creep into the notes: use headphones.
""".trim()),

        Chapter("Songbook (sheet music)", """
☰ Menu › Songbook… prints your music as a PDF to save, print or send, or as MusicXML to open in notation programs.

• What: the whole song from the Arrangement view, or one clip.
• As: a Fake book (the tune with chord symbols), Sheet music (every chosen instrument on its own staff) or Separate parts.
• Tab: any part as guitar, bass, ukulele or mandolin tab, in standard or an alternate tuning, or your own.
• Chord chart: the song's bars with their chords, under diagrams of every chord used. Chord diagrams can top any of the others, for guitar, ukulele, mandolin or piano.
• Words: type lyrics under a part, one syllable per note (hap-py splits a word over two notes). Split hyphenates for you. Hear… can listen to a sung take and fill in the words (a one-time voice download).

Drums and Pickup pads are left out; the Songbook prints melodic parts. PDFs go to 5iY/Sheet music.
""".trim()),

        Chapter("The notebook and drawing board", """
The notebook (top right on every screen) is for lyrics, ideas and drawings.

• Type notes and lyrics on its pages. From the memo-book menu: Insert a picture on this page… and New drawing board….
• The drawing board has brushes, shapes, fill, a colour picker, lasso and magic select, move, turn and resize, layers, pictures from your phone, canvas sizes, and a measuring tool.
• Animate frame by frame with onion skin and playback, then export as MP4, GIF, PNG frames or a sprite sheet. Animations play on the page.

The radio key beside it can record what it plays into your samples (5iY/Audio/Samples/User).
""".trim()),

        Chapter("Files, settings and controllers", """
Files go into a 5iY folder, in Documents unless you choose another (☰ › File). Inside: Audio (Songs, Audio takes, Samples), Sheet music, Drawings, Notes, MIDI files, and Presets & sounds. Every save offers a name that says what it is, which song and the date. Renaming or deleting a song offers to do the same to its saved files.

Recordings, takes and samples stay inside the app, in your song, until you save a copy. To save one:
• A sample (Reflections, Leaves): Save sample in its sound panel. A Pickup pad: Save to files in Sample Edit. Samples go in 5iY/Audio/Samples, in the instrument's own folder (or User: the name box can switch).
• An audio take: hold it › Save take to files…. A clip as MIDI: hold it › Save MIDI file….
• A song: ● Tape on the Master strip in the Clip Launcher.
After every save, a message says exactly where the file went.

☰ › File › Open my 5iY folder… opens the phone's file picker on your 5iY folder, to see everything you've saved; tap a file to share it. Load sample… opens in 5iY/Audio/Samples, with each instrument's folder inside.

If you choose your own folder and Android later takes the app's access to it away, saves go to Documents/5iY instead and the app tells you; choose the folder again to go back to it.

☰ › File: undo and redo, duplicate the song, where the 5iY folder lives, sample packs and preset import. Songs are exported from the Master strip (● Tape) in the Clip Launcher.

☰ › Audio settings: output and input device (USB interfaces, headsets, the built-in mic), sample rate, bit depth, buffer size, which input each track records, Recording offset, an audio test that suggests the best buffer, and a troubleshooting wizard.

☰ › MIDI: class-compliant USB controllers work with a USB-C adapter, and Bluetooth MIDI pairs from here. They connect by themselves; MIDI from other apps, or ports your phone lists on its own, appear here as Connect … to choose. Tap a connected device to set how it plays or to disconnect it. Mapping & MIDI learn maps any control to any setting. Standard mapping: CC1 and CC74 move the XY pad, CC7 is volume, CC91 reverb, CC115 to 117 play, stop and record. MIDI keys play every note; you can switch to snap to the scale.

☰ › Tuner: a tuner for your instrument or voice.
""".trim()),

        Chapter("Help and troubleshooting", """
• No sound: check the phone isn't muted, then ☰ › Audio settings › audio test. The troubleshooting wizard walks through the usual causes.
• Crackles: choose a bigger buffer in Audio settings, or close other apps.
• Takes are late or early: set Audio settings › Recording offset.
• Feedback when recording: use headphones, and turn Mon off when you don't need to hear the input.
• If the app closes unexpectedly, it offers to send a crash report the next time it opens. You can also send one any time from ☰ › Report a problem…. Reports go to 5iyetistudios@gmail.com, and only when you choose to send them.
• ☰ › Support has contact details, and ☰ › Privacy policy and Terms of use explain how your data is handled. Your songs stay on your phone.

The full version: every instrument and feature. Beta testers have it free for life, with every future upgrade, as a thank-you for testing.
""".trim()),
    )

    fun count() = chapters.size
    fun title(i: Int) = chapters[i].title
    fun body(i: Int) = chapters[i].body
}
