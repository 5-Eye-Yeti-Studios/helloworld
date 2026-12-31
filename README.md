# 5 Eye Yeti (5IY)

5 Eye Yeti is a music app for Android, built to be played sideways (landscape).
You **write** loops with up to six **5IY Blocks** (instruments), record
audio takes from a class-compliant interface, then **perform** it all in the
Clip Launcher.

The same repository holds the rest of the 5IY family: **5IY Pocket** (notebook, radio and a
drawing and animation board), **5IY Builder** (worlds, sprites, a pixel lab, cut & stitch, a
game maker, and 3D models turned into 2D rigs), **Little Eye Yeti** (for ages 5–10) and the game. See **[ANIMATION.md](ANIMATION.md)** for
rigs, faces, hands and props, animation and measuring, **[GAMES.md](GAMES.md)** for the pixel lab,
cut & stitch and the game maker (with its script language and file format), and **[LEGAL.md](LEGAL.md)** for what to square away before selling.

## How it works

1. **Projects:** 5 Eye Yeti opens on your projects. Tap **＋ New project** or
   open one. Long-press a project to rename, duplicate or delete it.
2. **Blocks:** a session holds up to **6 blocks**. New projects start with
   **Gusts** and **Minds**.
   - Tap **＋** on the left rail (it's the size of a block icon) to add a
     block. It disappears when the session is full.
   - To remove a block, hold its icon until it clicks, then drag it onto the
     **R.I.P.** tombstone. Its clips are kept and come back if you add the
     block again.
   - **Flowers** (effects) and the **Clip Launcher** are always on the rail.
   - **Clips in the Studio:** the bottom bar lists the block's clips. Tap one to
     **highlight** it (◆, one per block; another tap on the same block moves the
     highlight, a tap on the highlighted clip lets it go). **▶** starts every
     highlighted clip on every block together, and **● Record clip** starts them
     after the count-in, as the recording begins, so you can play along. Hold a
     clip for Play/Stop, length, rename, MIDI and delete.
   - **Mon** on an audio track (Red, Yellow, Blue) lets you hear its input live,
     playing or stopped, recording or not. It's off to begin with. It's on the
     Clip Launcher strips, the track's effects window, and the Arrangement view's
     mixer strips and track window. Use headphones so the speaker doesn't feed back.
3. **Melodic blocks** (Gusts, Reflections, Leaves, Bumble) have:
   - an **XY pad**. Tap **X ▾ / Y ▾** to choose what each axis controls. Tap
     **STAY / HOME** to switch modes. **Stay** keeps the values where you
     let go. **Home** springs back to the home position, which you set by
     double-tapping the crosshair while in stay mode. The Amount knob there
     shows what the axis sweeps in the setting's own units (say "200–3.1k Hz").
     Root note and semitones aren't offered (they'd knock a sample out of tune).
     **Presets…** in that menu sets both axes at once: **Bend + Filter** (the
     standard on every melodic factory sound: X bends pitch ±2 semitones and
     springs back in tune, Y opens and closes the filter around its knob), plus
     Filter Sweep, Dive Bomb, Squeaky Toy, Underwater, Seasick, Gravel Gargle,
     Wide Eyes and Scrub (only the ones the instrument can play).
   - the **note selector** (chords, key, scale, octave, 7th). At its foot,
     **Seq ON/OFF** starts the block's **step sequencer** (16, 32, 48 or 64 steps, every step a 16th note, a bar of 16 on screen; ◀ ▶ under Steps take away or add a bar, which is another page; ◀ ▶ under Bar turn the page, tapping its middle follows the playhead; new bars start as a copy of the last; the first step of every bar has a band of the block's colour; in sequence mode the chord buttons step aside; its rows are single notes of the key and scale) and
     **Steps / Strum** swaps the right column between the sequencer and the
     strum pad. Steps are single notes of the key and scale; the chord buttons play separately over them.
   - the **strum pad**. Hold a chord and swipe: the chord keeps ringing
     while you strum over it.
   - **chord palettes** (the same system as PHAGE). The 7 chord keys are a
     palette that follows Key and Scale. **♫** loads one of 18 genre palettes
     (each sets the scale it was written for) or one you saved, saves the
     current one, or starts editing: tap a chord key to change that slot's
     root degree, where it comes from (home, or borrowed from a parallel scale
     such as Minor or Mixolydian), its chord type (in-key or colour shapes)
     and its voicing. Every choice plays as you tap it. Borrowed chords show
     their numeral in gold. Palettes are saved with the project and as JSON
     files in *Chord Palettes*, the same format on Android and iPhone.
4. **The notebook** (top right on every screen) has the same drawing board as
   5IY Pocket, without rigs or 3D models: brushes, shapes, fill, colour picker,
   lasso and magic select, move/turn/resize, layers, pictures from the phone,
   canvas sizes and 4K presets, the measuring tool, frame-by-frame animation
   with onion skin and playback, and export (MP4, GIF, PNG frames, sprite
   sheet). From the memo-book menu: *Insert a picture on this page…* and
   *New drawing board…*. Animations play on the page.
5. **The top bar:**
   - the project name (back to your projects)
   - the transport: **▶ play, ■ stop** and **● Song** (song record: everything
     played on every block, plus the armed audio tracks, for as long as you
     play, laid straight onto the Arrangement view after what's already there;
     also on the Clip Launcher's top row). **● Record clip**, under the block,
     records a loop of the block in front into the Clip Launcher.
   - **☰ Menu › User manual:** every feature, chapter by chapter (`session/Manual.kt`).
   - **audio rec**, which records audio takes (see below)
   - the bar.beat counter, **BPM** and **Click** (the metronome)
   - **File:** undo/redo, duplicate project, where your 5iY folder lives
     (Documents, Download or any folder you pick), sample packs, blocks &
     add-ons, and preset import (songs are exported from the Master strip)
   - **Audio:** output and input device (USB interfaces, headsets, built-in
     mic), sample rate, bit depth and buffer size (defaults 48 kHz, 24-bit,
     128 frames), which input each audio channel records, recording offset, an
     **audio test** that suggests the best buffer for your phone, and a
     **troubleshooting wizard**
   - **MIDI:** controllers and roles, Bluetooth pairing, and **mapping with
     MIDI learn**
6. **Presets:** every block has **Presets**: factory sounds, your own, and
   import/share. Presets are `.foxpreset` files. Sampler presets
   (Reflections, Leaves, Pickup) include their samples, so a shared preset
   sounds the same on another phone. **Share this sound** sends the current
   sound without saving it first; **Share all my presets** puts every one of a
   block's presets in one `.foxpresets` bundle; **Import** takes several files at
   once (single presets, bundles, or plain JSON with `name`, `block` and
   `params`) and files each preset under its own block.
   The arpeggiator is how you play a block, not part of its sound, so presets leave it as it is.
7. **Flowers** are effects you design:
   - **Pitch** shift
   - **Resonators:** three tuned combs playing a chord
   - **Modulation:** chorus/flanger, phaser, ring mod, decimator, tremolo,

   - **Delay & Reverb** (with shimmer)
   - **Pan:** position, stereo width, Haas spread, and auto-pan with
     depth, rate and shape (sine, triangle, square, random)
   - **Stutter:** slice repeats with rate, length, chance and fade
   - **Gate:** a 16-step pattern with depth, rate, length, swing and smoothing
   - a **Mod Matrix:** 6 slots

   **Audition** hears the flower on everything. **Plant in garden** puts it
   to work in the Clip Launcher.
8. The **Clip Launcher** is where you perform (the button under Flowers on
   the rail):
   - Plain black boxes with white text over detailed, retro-game-style
     grass.
   - MIDI clips, planted flowers and a mossy poetry stone are spread out
     at random over the grass. Each keeps its place until you tap
     **⤨ Shuffle**, which deals everything out to new spots. A small
     coloured square shows which block a clip belongs to.
   - Tap the **poetry stone** for a line of Romantic poetry across the top
     of the screen.
   - **Audio takes** become clip boxes too, drawn as their waveform in
     their track's colour, and lie on the grass with the other clips.
   - **The mixer** (bottom left, kept clear) has a vertical strip for each
     audio track (**Red, Yellow, Blue**): a dB meter, **● Arm**, and the
     input it records (In 1, In 2 or In 1+2). **● Rec** counts in two bars
     and records the armed tracks. Takes are rounded to whole bars, and each
     track holds up to **6 minutes**.
   - **Master** strip: a dB meter, the **master fader** (the level of
     everything 5 Eye Yeti plays) and **● Tape**. Exporting a song works like
     mixing down to tape: arm the master, press play, and 5 Eye Yeti records the
     mix; stopping offers a name and saves the song to `5iY/Audio/Songs`. Any Red,
     Yellow or Blue track that is armed at the same time is mixed down too:
     its live input goes onto the tape (and its meter), but not out of the
     speakers, so a microphone can't feed back.
   - **Tap** a clip or take to queue it and select it. A **volume** fader, a
     horizontal **pan** slider and **✎ Rename** appear. **Double-tap** to
     mute.
   - The top row: **▶ Play** starts the queued clips (when the current loop
     comes round), **■ Stop** stops, **● Rec** records audio, and
     **⤨ Shuffle** moves everything to new spots.
   - Latency is compensated automatically; fine-tune it with **Recording
     offset**.
   - **Daisy chains:** planted flowers grow in the grass. Drag a line
     from one through any boxes: they all go through that flower's effects.
     Up to 3 chains, traced in red, yellow and blue (they redraw
     themselves when you shuffle). Double-tap a flower to undo its chain;
     select it for a **bloom** fader.
   - Hold a box until it clicks and drag it to **R.I.P.** to lay it to rest.
   - Moving between the studio and the Clip Launcher stops whatever was playing.
   - Every so often, something in the grass looks back at you.

## The blocks

Every block has an **amp envelope** and a **filter with its own envelope**.

| Block | What it is | Highlights |
| --- | --- | --- |
| 🌬 **Gusts** | Virtual analog synth | 2 oscillators, sub, noise, LFO, glide, step sequencer |
| 💧 **Reflections** | Sampler | Time stretch, start/end/loop/reverse, de-click ramps, step sequencer |
| 🍃 **Leaves** | Granular synth | Its built-in source is one sustained note whose colour changes along it (flute, bowed string, glass, a voice going "ah" to "oo", reed), so every grain is in tune and Position picks the colour; **Focus** lines grains up into one clear note (0 = the classic shimmering cloud); spray, scan, grain size, density, Pitch Match, grain shape, motion, drone, an optional oscillator (Gusts' waves) with its own envelope; **Lock**, **Glitch**, **8** and **4** under the XY pad |
| 🍄 **Minds** | Generative drums | Starts on a plain kick, snare and hat beat; Generative 0–100%, density, swing, mutation, chaos, glitch, crush |
| 🐝 **Bumble** | Mono wavetable bass synth with harmonic distortion and patch cords | See below |
| 🛻 **Pickup** | 16-pad sampler with chops and banks | See below |
| 🥁 **Hollows** | Physically modelled drums and percussion | See below |
| 🏄 **Surf** | Tapped strings on a fretboard | 8 vertical strings, 5 frets on a rosewood board filling the page (no chord buttons, and no Arp, Seq or Latch: it's played by hand; Key, Octave and Scale sit in a slim column on the left, over the bend wheel); in key, each fret up is the next note of the key, strings two scale notes apart (low on the left); **Chromatic** makes it a real instrument to learn: each fret a semitone and each string a perfect fourth above the last (all-fourths, a regular tuning, so one chord shape plays the same chord anywhere), and with five frets each string starts where the last ends, one unbroken run from E2 to G5 (the Octave stepper moves it), the key's notes bright and the rest dimmed; **Chords** opens a chord chart of the key's palette chords with shapes to tap (tap again for another), and Show on board rings a shape's frets to practise; each string is one voice, like a real fretboard: it sounds the highest fret held on it (a lower fret struck under a higher one does nothing), tapping another fret while it still rings is legato (a soft hammer-on, or going down, Legato Tap; fuller the more it has rung out), sliding is legato up or down (the pitch steps fret by fret as your finger crosses each wire, smoothed by Fret Glide, and your fingertip squeaks on the string with your finger's own speed, mostly on the wound low strings: Finger Squeak), lifting the higher finger pulls off to a lower one still held, and the same fret again is a fresh strike (Tap Hardness, Thump, Click); Ring and Release shape every string, and it's warm by default (soft fingertip taps, darker strings and a gentle two-pole Tone); a **Drive** section adds Bumble's Harmonics as an overdrive on each string (Drive, Drive Gain, Even, Odd, Height, Focus: exact overtones of the note pushed into a clipper and levelled back to the string's loudness, from a warm glow to a full fuzz; presets Sun Glow and Hot Sand); an optional **oscillator** under the strings (Saw, Square, Triangle or Sine, semitones, detune, its own filter and ADSR envelope) follows each string's pitch, legato and all, on the strings you tick (Osc Strings); a **bend wheel** (springs back; Bend Wheel Range) set into the wood; no XY pad, so the fretboard gets the room |

Every melodic block but Surf (Gusts, Reflections, Leaves, Bumble) has an **Arp** key beside Seq and Latch under the chord buttons. Tap it and the notes you hold (a chord, strings, note tiles, MIDI keys) play one at a time on the beat; hold it to choose the pattern (Up, Down, Up & Down, Random, As Played, Chord), rate (1/4 to 1/32, with triplets), octaves (1–4), gate and **Hold** (the last chord keeps going until you play another). It follows the tempo, keeps time on its own when the transport is stopped, and what it plays records into clips. On Bumble it spells out a tapped chord. Beside 7th and ♫ sits **Strum** (on to start with): holding a chord (or its strings tab) turns the note pad into that chord's strings to strum. Switch it off and holding a chord keeps the note pad, so you can play a tune over the chord, and the chord buttons lose their strings tabs. Each block remembers its own Arp and Strum settings and its own **Octave** (the Octave stepper beside Key and Scale moves only the instrument in front, so a bass and a lead can sit apart; key and scale stay shared). Hold **Strum** for its settings: **Re-pluck** (*Retrigger* starts a string that's still ringing again with a fresh pluck; *Legato* lets it ring on with no new attack, so only strings that have died away sound again) and **Strings** (fitted to each chord, up to 12, or a set 4 to 12).

**Note names.** Every note on screen has one name at a time: notes of the key take the key's letters (B♭ in F, A♯ in F♯), and a note outside the key takes the name most of the palette's chords give it (the borrowed ♭VII in C makes it B♭ on the chord, the strings, the note pad and the tuner alike).

**Stop** lets every instrument's notes go as if you'd lifted your fingers, so releases and tails ring out instead of being cut.

**Recording timing** is as you play it: nothing is snapped to a grid, so swing and feel stay. Only the first note of a take gets help: one played a little before the downbeat (up to a dotted 16th) or a little after it (up to a 32nd) goes right on it. Every note is also moved back by the phone's audio delay, because you play along to what you hear, so takes sit where you meant them.

**Changing key** takes the melodic clips with it: everything in the Clip Launcher, on the blocks and on the Arrangement view moves to the new key (by the nearest way, so parts stay in their register), and a change of scale moves each scale note to the same degree of the new one. Drum clips and recorded audio stay as they are. While the music plays, the change waits for the next bar line, so you can modulate in time.

**Ringing chords and Macros.** Hold a chord (or notes) and move to another instrument: with no Follow on, it just keeps ringing until you lift the finger that's holding it, and the instrument you moved to plays on its own without stopping it. The **Macros** key on the top bar (fixed beside ☰ Menu where there's room, in the scrolling part on narrow phones) sets up to 5 one-press macros per project (saved in the project file), which appear on the scrolling top bar labelled with their type, each in its own colour:
- **Follow** (a state you switch on; pressing it sounds nothing) is something you grow: with it on, hold a note or chord on an instrument and change instrument, and that instrument joins the Follow and answers what you play next. Set up: **Notes** (a number of steps up or down, in the scale or in semitones), **Chords** (the same chord, or a complementary one: relative, a third, fourth or fifth up, inversion, shell or power voicing; its root sits in the following instrument's own octave) or both; **Hold last**, **Harmony** or **Call & response**; then who can join (none chosen: any instrument) and, for each, its own style (picking an instrument's note and chord style moves on to the next; after the last one it's saved and the menu closes): notes **Staccato** (a quick strike on and off), **Mirror** (plays while you hold, lets go with you) or **Drone** (rings until you play another note, or it's dropped), **Strum off** (it ignores the strum pad), and chords **First only** (plays when a chord first comes, rings until it changes) or **Every strike** (plays again on every press). Follows for different instruments can be on together; switching one on turns off any other covering the same instruments, and switching it off lets its followers go.
- **Pick-up** is set up like a Follow, with a roster of instruments: pressing it makes the whole roster follow the instrument you're playing at once, from your next note or chord. Press again to let them go.
- **Shift** moves everything to a new way of following in one press, and can change key. Set up: **Pick-up style** (its whole roster follows at once) or **Follow style** (instruments join as you hold and leave them; none chosen: any instrument); **a key change** (any root, keeping the scale or choosing one; it lands on the next bar while playing and takes the melodic clips with it) or none; then the same notes, chords, motion, roster and per-instrument styles as a Follow. On a press, any follower it doesn't cover is let go, the rest follow its way, and every other Follow switches off. Press again to let its followers go (the key stays). Queues can fire Shifts too.
- **Drop** (an action) stops every clip and sequencer and lets go of what's ringing, except the instrument you have open and the clips and sequencers you tick.
- **Queue** (a scheduled event) waits for the next bar, or for the longest playing clip to come back round, then runs its Drops, launches its clips, starts its sequencers, switches its Follows on, takes up its Pick-ups and changes a flower (mute, bloom, grow). It blinks while it waits; tap it again to cancel. Follows and Drops are only queued from a Queue.
- **Melt** (experimental) melts whatever scene is playing (any clips, any instruments) into a scene of clips you tick, over 1 to 8 bars. You stay in charge, one press at a time: the first press listens to the scene and works the melt out (its key blinks; it takes a split second); when the key **flickers violet, teal and sky** it's ready, and the next press melts at the next bar. The scene stops, each instrument plays made-up bars that start like the old scene, come apart in the middle and land on the new one, then your clips take over (press while it melts to cut it short; if the scene changed since it listened, a press listens again). An instrument with nothing to become ghosts out, one with nothing playing grows in. Notes pair up by where they fall and slide in time, pitch and loudness, always in key and keeping beats 1 and 3 (drum clips keep their pads); at the peak come set pieces: a bar flickering between old and new every sixteenth (Glitch), one flipped upside down (Fracture), an explosion across octaves and a beat of silence (Balloon), a bar squeezed into three beats (Leak, Glitch), ghost echoes (Evaporate, Whimper), and notes hopping between instruments. Twelve knobs set how it comes apart: **Whimper** (quieter, a softer sob a step below), **Glitch** (stutters, skipping repeats), **Fizzle** (notes crackle into tiny bits), **Leak** (notes drip late and smear), **Multiply** (echoes, copies a fifth up), **Evaporate** (notes vanish, the rest drift up and thin), **Cascade** (notes spill down in quick runs), **Balloon** (intervals swell, louder, then pop), **Fracture** (chords crack apart, bits flip octaves), **Fall** (everything sinks and lands late), **Grow** (more, longer, louder, reaching up) and **Shrivel** (shorter, huddled, fading). **Shake up** rolls new settings. More set pieces are musical illusions: a bar played **backwards** (Fracture, Evaporate), a **3-against-4** cell (Leak), an endless **Shepard fall or rise** across three octaves (Fall and Cascade, Grow and Balloon), a **Risset rhythm** that seems to speed up forever (Glitch, Grow), and a line **split into two** by fast leaps (Fracture, Multiply). Then choose how it's **paced**: **Swell** (comes apart towards the middle, gathers itself, lands gently), **Crescendo** (more and more to the very end, then snaps to the new scene), **Fizzle out** (thins to nothing; the new scene steps out of the silence) or **Build & skip** (builds, sticks like a skipping record, cuts dead, and the new scene starts from its top). The melt has its own sound on that same shape over the whole mix: a reverb that keeps growing, an octave ghost sliding down (Fall) or up with shimmer (Grow), a slow flanger (Leak), a breathing phaser (Whimper), a ring mod on the key's root and grit (Glitch, Fizzle), a trembling, choked tremolo (Shrivel), random pans, widening and a Haas pull (Fracture, Multiply), piling echoes (Multiply, Cascade) and stutters (Glitch), while the melting instruments' pitch sags or lifts and wows like a warped record. It's back to dry when the new scene lands. Last, **where the effects land**: skip, or pick one of your flowers and drag the cross on its colour-inverted XY pad. As the melt plays, that flower climbs from nothing (dry) to the spot, and stays on afterwards: the Melt key stays lit, and a press fades the flower out over a bar. Auditioning a flower yourself takes over from it.
Hold a macro key to change, rename, move or delete it.

Every sampler (Reflections, Leaves and each Pickup pad) has a **Bars / Free** switch beside its record button: **Bars** cuts the mic take from bar line to bar line so a loop fits the music; **Free** keeps it exactly as long as you recorded. Each instrument remembers its own choice (Reflections starts in Bars). Reflections also has a **Delay** like Gusts' (in time with the tempo or in ms, with feedback and tone). On a narrow phone the Tuner key steps out of that row to make room (it is always in the ☰ menu). **Reflections and Leaves** each have a **sample tuner** in Sound Design, beside the Sample settings: it shows the note the sample plays at (with Semitones and Fine Tune) and whether Root Note matches it; slide its switch to turn it off. Leaves playing Reflections' sample is tuned from that sample.

**Bumble** (a mono wavetable bass synth with a hive of its own):
- two **wavetable oscillators**: eight tables of its own (Basic, Honeycomb, Wingbeat, Nectar, Pollen, Hum,
  Stinger, Hive Voice), each scanned by **Position** and bent by **Warp** (pulse width on a square, a new
  tone on anything else), with sync; band-limited per octave so high notes don't alias
- **imported wavetables**: eight slots for your own WAV tables (2048-sample frames, up to 64 frames), under
  **Tables…** in the sound panel
- sub oscillator (-1/-2 octaves, sine, square or narrow pulse), noise and ring mod
- **Harmonics**: between a harmonic exciter and an octave fuzz. Overtones (2nd to 8th) locked to the played note's
  own pitch are grown, then driven with the note into a clipper: **Harm Drive** goes from a warm glow to a full fuzz,
  **Even** feeds an octave fuzz's rectifier (the octave up), **Odd** pushes the symmetric clipper, **Height** tilts the
  overtones and the fuzz's tone, **Focus** picks the clean fundamental or the whole wave; before or after the filter
- **Chord** (in Harmonics): grows the chord you last tapped out of every note in it, as just-tuned tones driven
  into the fuzz with the note; a note outside the chord (or before you tap one) grows its fifth and octave instead
- five filters with their own voices: **Velvet 12** (soft, blooming resonance), **Thorn 18** (three poles,
  uneven clipping in the feedback), **Hive Formant** (vowels u-o-a-e-i along the cutoff), **Comb** (tuned
  echo, plucked and metallic) and **Twin Peak** (two resonant peaks over the body)
- **patch cords** as on Gusts: LFO 1, LFO 2 (five shapes), a full mod envelope and the amp envelope each plug
  into any setting with a hole under it, or the reverb send
- glide, accent, and the step sequencer; sounds from before the wavetables move over on load

**Hollows** (the little ghost: drums and percussion by physical modelling and
drum synthesis; nothing is recorded):
- eight instruments, each one of eight models: **drum skin** (kick, toms,
  timpani), **snare drum** (the skin plus buzzing wires), **hand drum** (conga,
  bongo, tabla), **wood** (marimba bar with its tube, or a wood block), **metal
  bar** (glockenspiel, vibes), **bell** (a bell's partials or a cowbell's
  clank), **cymbal** (hats, ride, crash, china, splash) and **shaker** (beads
  in a shell)
- **cymbals** are built from a dozen bands of noise, each with its own
  ring and shimmer, over a few low modes, so they sound like metal rather
  than a bell with hiss under it (tuned by measuring spectra; a careful
  listen and tweak with a spectrogram is still worthwhile)
- **choke groups** (in Ring): instruments in the same group (1 to 4) cut
  each other off, like an open hat closed by the pedal
- **copy sound to…** copies every setting of one instrument onto another
- kits: **Driftwood, Glasshouse, Scrapyard, Night Swamp, Circuit, Moon Garden**
  (abstract percussion: thumps, clanks, drips, fizz, ghost gongs, moth wings…)
- the page is black, white and yellow, with a swamp XY pad (a bare tree,
  ripples where each instrument lands, fireflies)
- **every hit lands on what is still ringing.** Each instrument is a body that
  keeps vibrating, and a new strike pushes into that motion instead of
  starting fresh. Play a ride fast and its low ringing spreads into a roaring
  **wash** that builds hit after hit, so the next stroke sounds different from
  the first; strike a ringing tom and it reinforces or fights what's there
- the settings come in four groups, each explained on screen:
  - **Strike**: what hits it (**stick, felt mallet, brush, hand, rods**), how
    hard (harder is brighter too), where (a skin's middle is deep and short,
    towards the edge rings with more overtones, worked out from the real mode
    shapes), **variation** from hit to hit, and the **second hit**
  - **Body**: pitch and character, a skin's **bottom head** and its tuning
    (lower than the top and the drum bends and sings), how much the **shell**
    rings, and for cymbals the number of overtones, **thickness** and
    **hammered or cast**
  - **Ring**: ring time, how long the highs last, **muffling**, pitch that
    falls as a loud hit settles, **wash**, **hi-hat pairs** (two hats sharing
    one pair of cymbals, with how **open** each is, so a closed hit chokes an
    open one) and **sympathy** (it rings along with the rest of the kit: snare
    wires buzz when the kick plays)
  - **Heard**: level, pan, stereo width and **close mic to room**
- **effects** on the whole kit: a **filter** (low-pass left of centre,
  high-pass right) with resonance, a tempo-synced ping-pong **echo**, a
  **crusher**, **stutter** (repeats a slice of the beat), **ring mod**,
  **wobble** (volume and pan in time with the song), **squash** and stereo
  **width**. The XY pad plays the filter and echo by default and offers only
  the whole kit's settings and effects
- the page: the grid, pads (● Rec counts in four clicks when nothing is
  playing), Latch, Clear, volume, swing and human feel, and the chosen
  instrument: play it, **Sound design…** (its own settings, with a drop-down
  to switch instrument, and what it is / make it a…), **Copy to…** and
  **Rename…**. The top bar's **Sound** holds the whole kit and the effects
- the whole kit: tuning, damping, drive, and a **room** (size and level of the
  early reflections)
- **second hits**: rimshot, cross-stick, the **bell** of a ride, the **edge**
  of a crash, **choke** (a hand grabs the cymbal), flam and buzz roll. Hold a
  step in the grid to switch it to the second hit (a dot marks it); keys
  G#2–D#3 play them
- **any pad can be any sound** (like a drum synth): each instrument also has
  two **tone layers**, each a sine, triangle, saw, square, noise or metallic
  cluster at its own pitch, with the pitch **falling** (a kick's boom),
  **rising**, **wobbling** or jumping at **random** (how far and how fast),
  attack, decay and **colour** (darker or thinner). The **Mix** sets how much
  of the struck body you hear (all the way down for a pure drum synth), how
  much the tones **play the body** (so it rings at its own pitches, like a
  tube or a string), **grit** (wavefolding) and **crush** (lo-fi)
- **velocity on every hit**: drag a step up or down for its exact velocity;
  **Velocity Feel** sets how much softer soft hits are (and softer is
  darker too)
- **pads**: GRID/PADS switches to eight pads for finger drumming, several at
  once. Hit near the top of a pad for loud, near the bottom for soft; **2nd
  hit** plays the second hits; **● Rec** writes what you play into the grid
  (at the nearest step, at the velocity you hit) while it plays. A MIDI pad
  controller plays them with its own velocity (pads 9–16: the second hits)
- the eight are **Sound 1–8** until you name them (**Rename…**): what each one is, is yours to say. **Body**
  (in its sound design) picks what's struck. **Sounds…** keeps your library: save a sound, put a saved one on
  any of the eight, export it as a `.hollows` file to share, import one, or delete it. Presets load whole
  kits (Driftwood, Glasshouse, Scrapyard, Night Swamp, Circuit, Moon Garden)
- a step grid of 16, 32, 48 or 64 steps, a bar at a time (tap a step for soft, medium, loud, off), swing and **Human
  feel** (a player's small timing, strength and position changes)
- keys C2–G2 play the eight, any other key plays the chosen instrument at that
  pitch (marimba, bells and tabla are melodic)

**Pickup** (a 16-pad sampler):
- **Load to pad** and **● Rec** to pad
- per-pad sound design on a grey slab: tune and **Fine** (cents) with a pad
  **tuner** under them (slide its switch to turn it on or off), level, decay,
  start, end, pan, reverse and **One-shot / Held** (Held plays only while the
  pad is held)
- plays **Clean** by default; **Vintage** adds a lower sample rate, bit
  depth and saturation for grit
- the **Studio Kit** (realistic synthesized drums) by default; the original
  lo-fi kit is the **Classic Box** bank
- **Banks…**: save the pads as a bank, load, share (`.foxbank`) and import
  banks or a zip of WAVs, or put several audio files onto pads at once
- **Chop…**: cut the selected pad's sound across the pads (equal slices, at
  each hit, or by beat / half beat / bar)
- the **Chop** tab (rhythm chop): load a sample, drag **S** and **E** to trim
  it, press **● Chop**, and after a 2-bar count-in tap pads in time to place
  chops; it ends when the sample does, when you press **■ Done**, or once
  all 16 pads hold a chop
- **Find BPM** (in the Chop tab): listens to the rhythm of the sample between S and E and tells you its tempo.
  It leaves out the dead air either side (S and E move in to where the sound starts and ends), finds where the
  beats fall, and when the sample is a loop, uses its length in whole bars to pin the tempo exactly. It says
  whether the beat was clear or a best guess, offers **½×** and **2×** for half or double time, sets the
  **song tempo** to it, or **chops it onto all 16 pads** from its first beat (a slice every 1, 2, 4 or 8 beats,
  as few as fit)
- **Stretch to song** (in the tempo box) and **Match BPM** (in a pad's Sample Edit): stretch the sample to the
  song's tempo without changing its pitch. Match BPM listens for the pad's tempo first and offers the reading
  nearest the song's (half or double time when that's closer); Undo puts the pad back, and **Original tempo**
  puts the chop sample back
- **Find key** (in a pad's Sample Edit): tells you the pad's key, sets the song to it, or **tunes the pad into the
  song's key** with its Tune knob (major to major, minor to minor, the shortest way). The chop tab's tempo box shows
  the key of the chop sample too, with **Set song key**
- **Sample Edit** (on the page; the top bar's Sound Design is the whole sampler) opens the selected pad's sound in a pop-up, with **Hit it**
- **Seq**: the pad sequencer takes the pads' place, big enough to play on: a scrolling grid with a row for every pad, 16, 32, 48 or 64 steps
  (tap off → hit → accent, drag along a row to paint), plus a
  **Sequencer ON/OFF** switch and **Latch**
- its XY pad is a 1990s truck dashboard with the ignition key as the
  cursor

**Low latency:** 5 Eye Yeti plays through AAudio (MMAP/exclusive where
supported) with the buffer you choose, or "Automatic". The audio thread
allocates no memory, so garbage collection can't cause dropouts.

## Songbook: sheet music to keep and share

**Menu → Songbook…** prints your idea as a PDF to save, print or send:
* **What:** the whole song from the Arrangement view (in order, each clip repeated as laid out) or one clip.
* **As:** a **Fake book** (the tune with chord symbols worked out from the other parts; pick which part has the
  melody), **Sheet music** (every chosen instrument on its own staff, together, chord symbols on top) or
  **Separate parts** (each instrument on its own pages, to hand to each player).
* **Instruments:** tick the melodic instruments to include (the Songbook prints melodic parts; drums and Pickup pads are left out).
* **Tab:** each chosen part as **guitar, bass, ukulele or mandolin** tab, the notes on a staff above (guitar and bass
  in their octave-down clefs). Any part can go to tab, even one played on a synth or sung: it's moved by octaves to
  where it sits best on the instrument, and **Octave** moves it further up or down. A string and fret is chosen for
  every note over the whole part, staying in one hand position where it can and using open strings. **Tuning:**
  standard or an alternate one (guitar: Drop D, half-step down, D standard, Drop C, DADGAD, Open G, D, E and C;
  bass: Drop D, half-step down, 5-string; ukulele: low G, baritone, D tuning; mandolin: GDGD), or your own (type
  the open strings' note names); a tuning other than standard is printed under the title.
* **Chord chart:** the song's bars four to a line with the chords in each (a repeat sign where a chord carries on),
  under **diagrams** of every chord used.
* **Chord diagrams** can top any of the others too, for **guitar, ukulele, mandolin** (fingering grids worked out
  for the chosen tuning: muted and open strings, barres, the starting fret up the neck) or **piano** (the chord's
  keys shaded on a keyboard, named underneath).
* **Words:** lyrics printed under a part's notes, one syllable per note (`hap-py` splits a word over two notes,
  `_` holds a syllable over another note, `to~the` puts two words on one note; **Split** hyphenates the words for
  you). Kept with the song (per instrument) or the clip. For a clip Noodler caught from singing, **Hear…** listens
  to the take with whisper.cpp on the phone (a one-time voice model download, English, 60 or 190 MB, checked by
  SHA-256; 64-bit phones) and fills in the words, laid onto the notes they were sung on, ready to correct.
* **Chords from playing:** set the Noodler (hold NOODLE) to **Chords**, then strum or play through your chords,
  a bar or two each. It measures how your instrument is tuned (detuned guitars are fine), hears the chords, and
  makes a chord clip on the beat, ready for a chord chart or tab here. **To palette** puts them on the chord
  palette (in key where they fit, borrowed where not). Measured on strummed guitar and piano in every key, in
  tune and up to half a semitone out: about 85–93% of the time on the right chord root and major/minor for guitar,
  98% for piano.
* **MusicXML:** the same choices as a `.musicxml` file instead of a PDF, to open and edit in MuseScore, Sibelius,
  Finale or Dorico: every part, chord symbols, lyrics, and tab as a second staff with its tuning.

The notes are tidied to sixteenths and written the way people read them: key signature from the song's key, notes
spelled as the app names them, accidentals only where the bar needs them, beams within each beat, dots and ties
across beats and bar lines, rests, treble or bass clef (with 8va/8vb when a part sits very high or low), and chord
symbols (C, Am7, G/B...) placed only where the harmony changes. Music is set in the Bravura font (SIL OFL).
Paper is Letter in the Americas, A4 elsewhere. PDFs go to the matching `5iY/Sheet music/` folder; MusicXML goes to `Sheet music/Staff`.

## Where your files go

Your work is saved inside the app as you go. Recordings, takes, clips and
samples stay there until you choose to save one as a file, so nothing piles up
in your storage that you didn't ask for. Every save first offers a name that
says what it is, which song it came from and the date
(`Audio take - My Song - Vocal 1 - 2026-12-20 1432`).

Files go into a `5iY` folder, in Documents by default (**File** → where your
5iY folder lives: Documents, Download or any folder you pick):

```
5iY/
  Audio/
    Songs/           tape mixdowns
    Audio takes/     takes you save from the Studio (long-press → Save take)
    Samples/
      User/          your own recordings (the radio too); "Load sample" opens here
      Reflections/   Leaves/   Pickup/   sounds saved from each sampler
  Sheet music/
    Chord charts/   Fake books/   Staff/ (sheet music, parts, MusicXML)   Tablature/
  Drawings/          sketches and drawing-board exports
  Notes/             notebook exports
  MIDI files/        clips as .mid
  Presets & sounds/  presets, Pickup banks, Hollows sounds
```

The app remembers which files came from which song:
* deleting a take asks whether to delete its saved copy too;
* deleting a song asks whether to delete the files saved from it;
* renaming a song renames those files to match.

Files saved before the app was reinstalled can't be renamed or deleted by it
(Android hands them back to you), and files that were already on your phone
are never touched.

## Controllers and audio interfaces

* **Class-compliant USB audio interfaces and MIDI controllers** work with a
  USB-C / OTG adapter. Bus-powered interfaces may need a powered hub.
* **Bluetooth MIDI:** MIDI → Pair a Bluetooth MIDI controller.
* **ROLI Seaboard M** is detected as *MPE keys*, the **Synido TempoPad C16**
  as *Pads*.
* **Standard mapping:**
  - CC1 → XY Y, CC74 → XY X
  - CC7 → block volume, CC91 → reverb
  - CC115/116/117 → play/stop/record
  - MIDI Start/Stop messages run the transport

  Use **MIDI → Mapping & MIDI learn** to map anything else, including any
  block parameter.

**MIDI keys** play chromatically: every key sounds its own pitch, in the scale or not. In ☰ → MIDI you can switch to *snap to the scale*, where a key outside the scale plays the nearest scale note.

## Add-ons

`data/Store.kt` has the add-on hooks:
- extra blocks (each block type carries an optional product id)
- app looks
- sample packs

Sample packs can already be imported from a `.zip` of WAVs. To sell add-ons
on Google Play:
1. Add the Play Billing Library.
2. Create in-app products with the catalog ids.
3. Implement `Store.purchase` / `refreshPurchases`.

## Publishing on Google Play

Everything for the store is in `android/play/`: the listing text
(`listing.md`), a privacy policy (https://5-eye-yeti-studios.github.io/5-Eye-Yeti-Music-App/privacy-policy; terms and support pages beside it, all published from the `5-Eye-Yeti-Music-App` repository), the 512 px icon, the
feature graphic, the script that draws the icon (`make_art.py`), and a
step-by-step `release-checklist.md` covering the upload key, GitHub secrets,
App Bundle and Play Console. The app targets Android 16 (API 36), is shrunk
with R8, has 16 KB-aligned native code, collects no data, and saves a local
crash log it offers to share on the next launch.

## Getting the app

GitHub builds the app whenever it changes. Open the **Actions** tab, click
the latest **Android app** run, and download **5IY-android** (an APK to
install) or **5IY-play-bundle** (the `.aab` for Google Play). Unzip
it, copy `5IY.apk` to your phone and open it to install.

To build it yourself, open `android/` in Android Studio, or run
`./gradlew assembleRelease` in `android/`.

## Code layout (`android/app/src/main/java/app/foxbox`)

```
MainActivity.kt   screens, dialogs (File, Audio settings/test/wizard, MIDI mapping, presets), files, permissions
Studio.kt         the controller: project, blocks, routing, chords, recording, audio takes, Clibbins, undo, MIDI map
audio/            DSP blocks, parameters, XY pad state, shared envelopes/filter, the audio engine
                  (AAudio via cpp/foxbox_audio.c, AudioTrack fallback)
blocks/           the block registry (a block HAS an engine; max 6 per session)
engines/          Gusts, Sampler (Reflections + Leaves), Minds, Bumble, Pickup, Hollows
fx/               Flowers: effects + modulation matrix, the rack and the daisy chains
seq/              Transport, clips + MIDI files, audio takes, the shared step sequencer, music theory
score/            (shared) the Songbook: notation, spelling, chord symbols, tab, lyrics, page layout, MusicXML
lyrics/           Whisper (whisper.cpp, built from pocket/'s copy) and the sung takes kept for it
data/             projects, presets, add-ons/packs, WAV files, decoding, audio input, recording
midi/             USB and Bluetooth MIDI input, CC mapping and MIDI learn
ui/               pixel art, close-up grass, Clibbins, XY pad, chords & strum, block pages, studio, projects
```

The pixel fonts (Press Start 2P and Pixelify Sans, SIL Open Font License)
are in `assets/fonts`. The included `foxbox-debug.keystore` signs test
builds so new versions install over old ones. Make your own private key
before publishing to the Play Store.
