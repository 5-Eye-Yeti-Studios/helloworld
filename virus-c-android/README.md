# PHAGE C

A **Virus A/B/C synthesizer for Android**. The synth runs inside the phone: no hardware needed.

The sound engine is [gearmulator](https://github.com/dsp56300/gearmulator) by dsp56300 and contributors
(GPLv3), which emulates the Virus's DSP56300 chip and runs the real Virus operating system. PHAGE C wraps
it in the PHAGE interface: the knob editor, the 5 Eye Yeti style Play screen (XY pad, chord buttons with
strings tabs, strum pad, 64-step sequencer), the phage folder, MIDI learn and Bluetooth MIDI.

Virus is a trademark of Access Music Electronics GmbH. PHAGE C is not made or endorsed by Access.

## Install and first start

1. Copy `release/PhageC.apk` to the phone and install it. You need a **64-bit ARM** phone or tablet with
   Android 10 or newer. A recent flagship is recommended: the emulation is demanding.
2. PHAGE C needs the Virus's own operating system, which Access owns and which cannot be included. On first
   start, tap **Load ROM…** (or **SETUP → Virus ROM**) and pick either:
   * a Virus C ROM dump (`.bin`, 512 KB) from your own Virus, or
   * a Virus A, B or C OS update file (`.mid`).
3. PHAGE C keeps the ROM and boots the Virus every time it starts. The SOUNDS screen lists the ROM's banks
   (◆ ROM A, ◆ ROM B, ...). Tap a sound to play it.

## What's where

| Screen | |
| --- | --- |
| **EDIT** | All the Virus C parameters, grouped (OSC, FILTER, ENV, LFO, MOD, FX, ARP, VOICE, MULTI), at most 12 knobs a page. |
| **PLAY** | XY pad · VU meter · chord column · strum pad (or the step sequencer). **Knobs** slides a knob drawer over the top half. |
| **SOUNDS** | ROM banks, your library (save, rename, folders, import/export `.syx`), the sound generator and mutator. |
| **SETUP** | Virus ROM, MIDI controllers (USB and Bluetooth), controller mapping and MIDI learn, audio output. |

Long-press any knob and drag it to the phage at the bottom of the screen to add it to the current sound's XY
pad folder. The XY pad has 2-parameter, 4-quadrant and 4-quadrant + X/Y modes with amount and bleed settings,
and goes full screen with **⛶** (MIDI controllers keep working there).

## XY pad matrix
**How the pad maps to sound:** the pad is a fixed grid of 129 × 129 points, with one exactly at the centre.
Each point holds one value for every parameter on the pad, worked out from the parameter's rest value,
amount and bleed. That is about MIDI's own resolution: next-door points are a step apart, a few at most
where two quadrants meet. Quadrants always fade into each other over at least a quarter of the half-pad,
even with Bleed at 0, so there is no cliff at their edges. Playing
the pad only looks values up, so the same spot always gives the same sound. Values the synth echoes back
never move the rest values, so a parameter can't creep, lock or get stuck at its maximum. Only turning that
parameter's knob (on screen or a mapped controller knob) moves its rest value. Sounds are saved with their
rest values, not with wherever the pad was left.

## XY presets
**Presets** under the XY pad lists six setups made for the Virus C:

* **Saturated Sweep**
* **Hoover Lungs** (spring)
* **Ring & Noise Garden**
* **FM Mutation**
* **Phaser Drift**
* **Delay Throw** (spring)

**＋ Save the pad as a preset** keeps your own in `XY Presets`. Hold one of
your own to rename, overwrite or delete it.

## Chord palettes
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

## Audio quality and latency

**SETUP → Audio output → Quality & latency**:

| Control | |
| --- | --- |
| Presets | Lowest latency / Balanced (default) / Best quality / Safest. All run at the device's native rate and burst, in 32-bit float, so Android never resamples or re-blocks the audio. |
| Rate | Auto (device native: lowest latency) or 44.1 – 192 kHz. The Virus runs at its own internal rate and is resampled. |
| Block | Frames per audio callback: Auto (the device burst) or 64 – 1024 |
| Buffer | Output buffer in bursts, 1 (tightest) – 8 (safest) |
| Bit depth | 32-bit float (recommended), 16-bit (with optional TPDF dither), 24/32-bit (Android 12+) |
| Mode / Exclusive | AAudio low-latency fast path, exclusive access to the output |
| Auto-fix crackles | Adds a burst of buffer each time the output runs dry |
| Headroom | 0 – 8 blocks the emulated DSP runs ahead of the audio callback (shown in ms). More headroom absorbs CPU spikes: it is the main fix for crackling. |
| Resampler | Standard, HQ (Best quality) or Lo-fi, from the Virus's internal rate to the device rate |
| Fast cores | Pins the DSP and audio threads to the phone's fastest CPU cores, raises their priority and asks Android for CPU boost (performance hints) |
| DSP speed | 50 – 200 % of the real DSP clock: lower saves CPU (fewer voices), higher allows more voices |

The **NOW** line shows the real rate, format, buffer, headroom, total latency, how busy the DSP thread is,
whether fast cores and CPU boost took effect, and the glitch count. If the DSP is over 90 % busy it warns
you: raise Headroom, pick Safest, or lower DSP speed.

## Look

A more grown-up cyberpunk palette (graphite, aqua, rust, amber, rose, moss), chamfered HUD panels, and a
circuit-board backdrop with bits of aqua-green light travelling slowly along its traces.

## Building

```
git submodule update --init virus-c-android/third_party/gearmulator
cd virus-c-android/third_party/gearmulator && git submodule update --init --depth 1 source/cpu/dsp56300 \
  && (cd source/cpu/dsp56300 && git submodule update --init --depth 1 source/asmjit) && cd ../..
./gradlew assembleRelease      # needs the Android NDK 27.2 and CMake 3.22.1
./gradlew testReleaseUnitTest  # Robolectric UI tests (the native engine is not loaded there)
```

`tools/gen_params.py` builds `app/src/main/assets/virus_c.json` from gearmulator's
`parameterDescriptions_C.json`.

## License

GPLv3 (see `LICENSE.md`), because PHAGE C includes gearmulator.
