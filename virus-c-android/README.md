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

## Audio quality and latency

**SETUP → Audio output → Quality & latency**:

| Control | |
| --- | --- |
| Presets | Lowest latency / Balanced / Best quality |
| Rate | Auto (device native: lowest latency) or 44.1 – 192 kHz. The Virus runs at its own internal rate and is resampled. |
| Block | Frames per audio callback: Auto (the device burst) or 64 – 1024 |
| Buffer | Output buffer in bursts, 1 (tightest) – 8 (safest) |
| Bit depth | 32-bit float (recommended), 16-bit (with optional TPDF dither), 24/32-bit (Android 12+) |
| Mode / Exclusive | AAudio low-latency fast path, exclusive access to the output |
| Auto-fix crackles | Adds a burst of buffer each time the output runs dry |
| DSP speed | 50 – 200 % of the real DSP clock: lower saves CPU (fewer voices), higher allows more voices |

The **NOW** line shows the real rate, format, buffer, output latency, DSP load and glitch count.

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
