# 🦠 PHAGE

An Android performance controller and editor for **hardware synths**, with a
profile for each one. PHAGE does not make sound itself: it plays the synth and
moves its parameters over MIDI (USB or Bluetooth), and saves and generates
sounds for it.

**Install:** copy `release/Phage.apk` to the phone or tablet, open it and
allow installing from that source. Android 10 or newer. The app is made for
landscape tablets but works on phones too. It installs over the earlier
PHAGE TI2 build and keeps its Virus sounds and settings.

## Hardware profiles

Pick the synth on first launch, in **SETUP → Hardware profile**, or by tapping
the small title at the top left. Each profile has its own parameter sheet,
look, preset library, controller mappings, MIDI channel, synth port and XY
pad setups. Switching saves where you were and comes back to it.

| Profile | Look | Talks to the synth with |
| --- | --- | --- |
| **Novation UltraNova** | Deep space: UltraNova blue, clean white, touches of gold. Drifting, twinkling stars, gold satellites on orbit rings, a ringed planet and the odd shooting star. | 138 parameters over CC and NRPN, from Novation's *UltraNova MIDI parameters* chart and user guide |
| **Arturia MicroFreak** | Black, greys, orange and warm white, rounded panels. Line drawings of ferns with fiddlehead curls, mushrooms, seed heads, hanging vines and cells. Fronds sway, spores drift up and seed heads glow. | The 21 CCs from Arturia's manual |
| **Access Virus TI** | The original neon HUD | Sysex, single dumps, bank backup (details below) |
| **KORG volca keys** | Black brushed panel, gold print, a breathing red LED | Its 16 CCs from KORG's MIDI implementation |
| **Roland AIRA Compact S-1** | Black body with a fine green grid and running step LEDs | 53 CCs from Roland's MIDI implementation |
| **KORG volca drum** | Black and gold with the volca drum's printed lattice of triangles and circles | All six parts and the waveguide (166 parameters), each part on its own channel |
| **Any synth (CC)** | Neon HUD | Every CC 0–127 on knobs, named after the General MIDI sound controllers |

### UltraNova
* Connect it by USB (it is class compliant) or through its MIDI ports. A port
  named like the UltraNova is used automatically. Set the MIDI channel in
  SETUP to match the UltraNova's (Global menu).
* **EDIT** has 8 pages:

  | Page | Contents |
  | --- | --- |
  | OSC | 3 oscillators: wave, with all 72 waves and wavetables named; PW/index, virtual sync, hardness, density, detune, semitone and cents. Also unison, drift, poly mode and glide. |
  | MIX | Osc, ring-mod and noise levels, pan, FX dry/wet, width |
  | FILTER | Both filters with their 14 types, 7 drive types, env-2 amount and Q normalise; routing and balance |
  | ENV | Amp, filter and env 3 |
  | LFO | 3 LFOs with their 37 shapes, plus vibrato |
  | FX | Slot levels, delay, reverb, chorus, distortion, EQ |
  | ARP | Arpeggiator |
  | MOD | Mod-matrix slots 1–4 |

* Parameters past CC are sent as NRPN, the way the UltraNova expects (CC 99,
  then CC 98, then CC 6). Turning the UltraNova's own encoders moves the
  knobs on screen, for both CC and NRPN parameters.
* **Send** puts every parameter of the current sound into the UltraNova, paced
  so 5-pin and Bluetooth MIDI keep up. It takes about half a second. The
  UltraNova can't send its whole sound over CC, so PHAGE learns it as you
  move knobs on either side.
* Sounds are saved as small `.json` files, with parameter names in them, in
  `Presets-UltraNova`. The generator styles (Bass, Lead, Pad, Pluck, Acid,
  Keys, FX, Random) and Mutate work here too.

### MicroFreak
* Connect it by USB. Turn on **Knobs send CCs** in its Utility menu so the
  screen follows its knobs.
* **EDIT** covers everything the MicroFreak accepts over MIDI:
  * the oscillator type, with all 22 types named (firmware 5), plus wave,
    timbre and shape
  * cutoff, resonance and filter amount
  * the envelope and the cycling envelope
  * LFO and arp/seq rate, both free and synced
  * glide, spice and hold

  Its matrix, filter type and paraphony aren't reachable over MIDI, so set
  those on the synth.
* Sounds are saved in `Presets-MicroFreak`. The XY pad starts on Cutoff and
  Timbre.

### Any synth (CC)
* Every CC on knobs, with the General MIDI names where there is one (74
  Cutoff, 71 Resonance, 73 Attack…). Use MIDI learn, the XY pad, the strum pad
  and the sequencer with anything that listens to CCs. In SETUP, press **Use as
  Any synth (CC)** on the synth's port.

### volca keys
* Connect a MIDI interface to its 5-pin MIDI IN. It doesn't send its knobs
  out, so the screen shows what PHAGE last sent. PHAGE starts on channel 1;
  the volca keys' channel is set while powering it on (see KORG's manual).
* Knobs: voicing (poly, unison, octave, fifth, unison ring, poly ring),
  octave, detune, VCO EG, cutoff, VCF EG, LFO rate and its pitch and cutoff
  amounts, attack, decay/release, sustain, delay time and feedback,
  portamento and expression.

### AIRA Compact S-1
* Class compliant over USB-C. It listens on **channel 3** out of the box,
  which is PHAGE's default for it. Its knobs send CCs, so the screen follows
  them.
* Knobs: oscillator (range, fine tune, square, saw, sub, noise, pulse width
  and PWM), DRAW and CHOP, filter, envelope, LFO, portamento, poly and chord
  voices, transpose, pan, reverb, delay and chorus.

### volca drum
* Put the volca drum in its **split-channel** MIDI mode, so parts 1–6 listen
  on six channels in a row (1–6, with PHAGE's channel at 1). Any note then
  hits its part.
* EDIT has a tab for each part: both layers (or each layer on its own)
  select, level, attack, release, pitch, mod amount and mod rate, plus pan,
  bit reduction, fold, drive, dry gain and send. A WAVEGUIDE tab has its
  model, decay, body and tune.
* Its PLAY page is a step sequencer instead of chords (see below).

## The instrument rail

PHAGE plays several instruments at once. The rail down the left edge has a
tab for each instrument in its own colours:

* UltraNova: blue with a white ringed planet
* MicroFreak: orange with a grey plant
* AIRA S-1: black with the green AIRA mark
* volca keys: gold with "volca" in black
* volca drum: black with its gold geometric print
* Virus: the phage
* Any synth (CC): a MIDI socket

Tap a tab to bring that instrument to the front. Its screens, sounds and
knobs come up, and the others keep playing their clips and patterns.
**＋** adds an instrument. To remove one, hold its tab until it clicks, then
drag it onto the **R.I.P.** stone; drop it between other tabs to reorder
instead. Removing an instrument keeps its clips and sounds for when you add
it again. **CLIPS** at the foot of the rail opens the clip launcher.

**SETUP → Instruments, channels & clock** gives each instrument its own MIDI
port (automatic or picked), its own channel, and a **Clock** switch.

## Transport, tempo and clock

The top bar holds:

* ▶ / ■ to start and stop
* ● to record
* bar.beat
* the tempo: tap it to type a value, or hold it on each beat to tap it in
* **Click** for the metronome
* **Loop** for the length of the next recording

PHAGE counts 96 ticks per beat on its own high-priority thread and
timestamps everything about 40 ms ahead. The step sequencer, drum sequencer,
clips and MIDI clock therefore stay in time even if the phone is busy.
Instruments with **Clock** on get MIDI clock, start and stop. An interface
shared by several instruments gets the clock only once.

## Recording loops and the clip launcher

1. Bring an instrument to the front.
2. Pick a loop length: 1, 2, 4, 8 or 16 bars.
3. Press **●**. From stop you get a bar of count-in. While playing, recording
   starts on the next bar.

Everything you play on that instrument is recorded: keys and chords, strums,
the step sequencer, the XY pad, knob moves, bends. Notes played up to a 16th
before the bar land on the one. When the loop is full it goes to the clip
launcher and plays straight away, so you can switch instruments and record
the next part over it. Press **●** again while recording to stop early,
rounded up to whole bars.

**CLIPS** shows a column for each instrument:

* Tap a clip to start it on the next bar. It replaces that instrument's
  playing clip.
* Tap it again, or **■ Stop**, to stop it on the next bar.
* Hold a clip to rename, duplicate or delete it.
* **■ Stop all** stops every clip.

Clips are saved on the phone and play on each instrument's own port and
channel.

## volca drum page

The PLAY page of the volca drum is a Hollows-style step sequencer:

* **The XY pad** is on the left, with its presets.
* **The grid** is on the right: 6 parts by 32 steps per page, up to **128 steps
  over 4 pages**. Tap a step to cycle soft → medium → loud → off. Drag up or
  down on a step for an exact velocity. The red LEDs show the playing step.
* **Bar controls:** length, swing, Clear, and saved patterns (the ▾ menu,
  kept in `Drum Patterns`).
* **GRID / PADS** swaps the grid for six pads to play by hand. You hit
  harder near the top of a pad.
* **M** mutes a part.
* **✎** opens that part's knobs in the drawer.
* **♪** makes a part melodic, so it follows the keys. A note sets the part's
  pitch (CC 28, both layers) and then hits it. Controller CCs and bends go to
  that part too, and PADS adds an octave of keys for it. Parts are not
  melodic until you switch them on. Controller notes 36–41 always hit parts
  1–6.

## Virus TI profile

### Hooking it up

* **MIDI:** connect a class-compliant USB MIDI interface (or an audio
  interface with MIDI ports) to the Virus's 5-pin **MIDI IN and OUT**. The
  TI2's own USB port needs Access's computer driver, so Android can't use it.
  Plug in any USB controllers too (use a hub if you need one).
* **Bluetooth MIDI:** in **SETUP → Bluetooth MIDI…**, allow Bluetooth when
  asked, put the controller (or a Bluetooth MIDI adapter such as a WIDI on the
  Virus's MIDI ports) into pairing mode, and tap it in the list. The scan
  stops after 30 seconds. PHAGE remembers the device: it reconnects on its own
  when the app starts and keeps retrying if the connection drops. Remembered
  devices are listed in SETUP with **Reconnect** and **Forget** buttons.
* Everything connects by itself. PHAGE asks the Virus for its current sound,
  and the port that answers becomes "the Virus". You can also pick it by hand
  in SETUP.
* **Audio interface:** plug the Virus outputs into the interface. In
  **SETUP → Audio interface**, choose it as the input. The level then shows on
  the VU meter and the scope. Turn on **Monitor** to hear it through the
  phone, headphones or the interface's outputs.

### Audio quality and latency
**SETUP → Audio interface → Quality & latency** lets you tune the audio input
and monitoring for your device:

| Control | What it does |
| --- | --- |
| **Lowest latency / Balanced / Best quality** | One-tap starting points. |
| **Rate** | Auto (the device's native rate, which is usually fastest), or 22.05 to 192 kHz. ✓ marks rates your interface says it supports. |
| **Block** | Frames handled at a time: Auto (the device's burst size), or 32 to 2048. Each choice shows its delay in ms. |
| **Safety buffer** | 1× to 8× the system minimum. Lower means less delay, higher means fewer dropouts. |
| **Bit depth** | 16-bit, 24-bit or 32-bit integer (Android 12 or newer), or 32-bit float. |
| **Mode** | Low latency (the fast audio path), Normal, or Power saving. |
| **Auto-fix crackles** | Grows the output buffer a little each time it runs dry. |
| **16-bit dither** | Adds TPDF dither when the output is 16-bit. |

The **NOW** line shows what the device actually gave you: rate, bit depth,
block, buffer, estimated round-trip latency, the glitch count, and whether the
fast path is active. If the device refuses a setting, PHAGE falls back to the
nearest one that works and tells you what it's using.

## Screens

| Screen | What's there |
| --- | --- |
| **EDIT** | Every TI2 parameter, grouped: OSC, FILTER, ENV, LFO, MOD (the 6 mod-matrix slots), FX (chorus, phaser, distortion, EQ, character, delay/tape delay, reverb, filter bank, atomizer), ARP (with a drawable 32-step user pattern), VOICE (amp, common, input, vocoder, input follower, soft knobs) and GLOBAL. Each section shows 12 knobs at most. |
| **PLAY** | The 5 Eye Yeti melodic layout: **XY pad · VU meter · chord column · strum pad**. It fills the screen below the top bar. **Knobs** slides a knob drawer over the top half when you want to tweak or drag parameters. |
| **SOUNDS** | Preset library, the generator, import/export, and getting sounds from and sending them to the Virus. |
| **SETUP** | MIDI devices, the Virus channel and device ID, controller mappings and MIDI learn, audio interface. |

### XY pad matrix
**How the pad maps to sound:** the pad is a fixed grid of 129 × 129 points, with one exactly at the centre.
Each point holds one value for every parameter on the pad, worked out from the parameter's rest value,
amount and bleed. That is about MIDI's own resolution: next-door points are a step apart, a few at most
where two quadrants meet. Quadrants always fade into each other over at least a quarter of the half-pad,
even with Bleed at 0, so there is no cliff at their edges. Playing
the pad only looks values up, so the same spot always gives the same sound. Values the synth echoes back
never move the rest values, so a parameter can't creep, lock or get stuck at its maximum. Only turning that
parameter's knob (on screen or a mapped controller knob) moves its rest value. Sounds are saved with their
rest values, not with wherever the pad was left.

### XY presets
**Presets** under the XY pad (and on the full-screen pad) lists setups made
for the instrument in front, and only that instrument. Some examples:

* Virus: **Wobble Throttle**, **Space Throw** (a spring pad for delay and
  reverb throws)
* UltraNova: **Wavetable Scrub**
* MicroFreak: **Spice Jar**
* S-1: **Draw Scrubber**, **Dub Siren**
* volca keys: **Tape Echo Throw**
* volca drum: **Crusher**, **Release Bloom**

Some presets also set where the sound rests (for example, the cutoff starts
low). **＋ Save the pad as a preset** keeps your own, per instrument, in `XY
Presets`. Hold one of your own to rename, overwrite or delete it.

### Knobs
Drag up or down to turn a knob. Double-tap a knob to reset it. Tap a list
parameter (wave, filter mode, mod destination…) to pick its value from a list.

### PLAY
* **Chord column:** Key, Octave and Scale steppers, then one button for each
  chord in the scale. Tap a chord to play it. Hold a chord and the strum pad
  turns into strings that you swipe to strum. Holding the strings tab at the
  left end of a chord button brings up the strings without playing the chord.
  The **7th** and **Seq** switches are at the foot of the column.
* **Strum pad:** a 3-row grid of the scale's notes (not a piano). Notes from
  your controller and the sequencer light up on it.
* **Step sequencer:** tap **Seq**. The chords step aside and the sequencer
  takes their place. The **Sequences** menu opens so you can load a sequence
  or save this one.
  * The rows are 8 scale degrees plus **Acc** (accent) and **Slide**. Drag
    along a row to draw several steps at once.
  * **Steps ◀ ▶** switches between 16, 32, 48 and 64 steps. The longer lengths
    continue on more pages, which you move through with **◀ Pg ▶**.
  * You can also set Chord (the chord the line is built on), Rate, Octave,
    Gate and BPM. **Clock out** sends MIDI clock to the Virus, so its
    arpeggiator, LFOs and delays follow the sequencer.
  * Sequences have names and are saved in your folder
    (`Android/data/com.phage.ti2/files/Sequences`). They are not tied to any
    sound.
* **Phage folder:** long-press any knob (in PLAY's knob drawer or in EDIT) and
  drag it. A neon bacteriophage rises from the bottom of the screen, about a
  sixth of its height. Drop the knob on the phage to add that parameter to the
  **XY folder of the current sound**. Tap the small phage next to the XY
  buttons to see what's in the folder or remove things.
* **XY pad:**
  * **Modes:** 2 params (X/Y), 4 quadrants, and 4 quadrants + X/Y (two more
    parameters that run across all four quadrants).
  * **Setup:** choose each parameter from a drop-down that lists your
    folder. Set an **Amount** for each one (−100…+100%). In the quadrant
    modes, **Bleed** sets how far each quadrant reaches into its neighbours.
  * **Spring** makes the pad return to its rest point when you let go.
  * **The pad is alive:** the whole pad is covered in a field of neon
    polygons that react to your finger (or to the cursor, when a controller
    knob moves it). Near the finger they swell, turn to point at it, get
    pushed aside and change from hexagons to squares to triangles, with lines
    linking them to the finger. Behind them a lattice bends toward your
    finger, hexagonal
    shock rings go out when you touch it and with every note played (from
    the chords, the strum pad, the sequencer or your controller), and the
    reticle spins faster the faster you move. Each quadrant holds a spinning
    wireframe solid that grows with that quadrant's weight. With an audio
    input selected, the lattice also pulses with the Virus's level.
  * **⛶** opens the pad full screen. MIDI keeps working there: notes from
    your controller still play, mapped knobs still move parameters, and knobs
    learned to **XY X / XY Y** move the pad itself.

### Chord palettes
The 7 chord buttons are a **palette**. Tap **♫** at the foot of the chord column to load one, save the one you have or start editing.
Palettes follow the key: change the Key or Scale and every chord moves with it.

* **Genre palettes:** Diatonic, Diatonic 7ths, Pop, Rock, Metal, Punk / Grunge, Country, Blues, Jazz,
  Bossa Nova, Neo-Soul / R&B, Gospel, Funk, Synthwave, House, Cinematic, Ambient and Flamenco. Loading
  one also sets the scale it was written for, for example Phrygian for Metal or Dorian for Funk.
* **Editing:** choose **✎ Edit chords**, then tap a slot. The editor is "on the rails": every choice is
  built from the current key, and you hear it as soon as you tap it.
  * **Root:** which scale degree the chord sits on.
  * **From:** keep the home scale, or borrow the chord from a parallel scale on the same key (Minor, Dorian,
    Mixolydian, Harm. Minor and so on). Borrowed chords show a yellow numeral, such as ♭VII, and the tag
    *borrowed*.
  * **In key:** chords built only from the scale's own notes: triad, 7, 9, 11, 13, add9, 6, 6/9, sus2,
    sus4, 7sus4, power and quartal.
  * **Colour:** fixed shapes on that root, such as maj9, m11, 13, 7♯9, 7♭9, 7♯11, m7♭5, °7, aug and 9sus4.
    A ● marks a shape with notes outside the scale.
  * **Voicing:** close, inversion 1 or 2, drop 2, or spread.
  * **Done** keeps the change and **Cancel** puts the slot back. Tap **✓ Done** in the column to stop
    editing.
* **Saving:** use **💾 Save this palette as…**. Palettes are stored as JSON in `Chord Palettes` in the
  app's folder.
* The **7th** switch still works: it turns triads into 7ths, sus4 into 7sus4 and add9 into 9.
* **Names you can trust:** every chord is named from what each note *is* (3rd, 5th, 7th, 9th…), so the
  name always spells exactly the notes that sound. An in-key "sus2" in Phrygian is C–D♭–G, so it reads
  **Csus♭2**, not C. Notes are spelled the way the key writes them (E♭ major, not D♯; G♯ in E major;
  B♭♭ in C°7). A test checks every chord the app can make, about 800,000 of them, against an independent
  chord-symbol reader.

The app runs full screen and stays in landscape. Swipe in from the edge of the screen to bring back the Android bars for a moment.

### MIDI learn and plug-and-play
* Out of the box, controller knobs that send the common CC numbers already do
  something useful:

  | CC numbers | Control |
  | --- | --- |
  | 74, 71 | Cutoff, resonance |
  | 70–79 (the rest) | Envelopes and LFOs |
  | 91, 93, 94, 95 | Reverb, chorus, delay, phaser |
  | 21–28 and 102–109 | Cutoff, Reso, Env Amt, Filter Attack, Filter Decay, Amp Release, LFO1 Rate, Delay Send |

* Mod wheel, pitch bend, aftertouch, the sustain pedal and notes pass straight
  through to the Virus. Other CCs also pass through, because the Virus has its
  own CC map (you can turn this off in SETUP).
* **To learn a knob:** press **LEARN**, tap a knob on screen, then turn the
  knob on your controller. It also works the other way round: turn the
  controller knob first, then tap. To learn the pad's axes, use **Setup → MIDI-learn X / Y**.

### SOUNDS
* Get the sound that's loaded on the Virus, or send this one to it. You can
  also back up RAM bank A or B (128 sounds each) and send program changes.
* Save, rename, overwrite and delete sounds, and sort them into folders.
  Import `.syx` files (single sounds or whole banks). Export one sound, or a
  whole folder as a bank.
* **Generate** new sounds in the Bass, Lead, Pad, Pluck, Acid, Keys, FX or
  Random styles. **Mutate** the current sound by 10, 25 or 50%. **Undo**
  goes back, and **Init** gives you a clean starting sound.
* Sounds are standard TI single dumps (524 bytes). They load on the Virus and
  in other editors.

## Building

```
./gradlew assembleRelease      # → app/build/outputs/apk/release/app-release.apk
./gradlew testReleaseUnitTest  # Robolectric: sysex, CC/NRPN, generator, MIDI mapping, every profile's screens
```

The UltraNova, MicroFreak and generic sheets (`ultranova.json`,
`microfreak.json`, `generic_cc.json`) are made by `tools/gen_profiles.py` from
the manufacturers' published MIDI charts. The Virus table `virus_ti2.json` is made by
`tools/gen_params.py` from the open-source
[gearmulator](https://github.com/dsp56300/gearmulator) project's TI
parameter descriptions. The APK is signed with a sideload key that is checked
in (`app/sideload.keystore`), so new builds install over old ones. It is not a
Play Store key.

Access, Virus, Novation, UltraNova, Arturia and MicroFreak are trademarks of
their owners. PHAGE is an independent project and isn't affiliated with them.
