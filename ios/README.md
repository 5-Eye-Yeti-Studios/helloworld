# 5 Eye Yeti and Little Eye Yeti for iOS

The iOS app shares its sound core with the Android app: the engines, the
sequencer, the transport and the flowers live in the Kotlin Multiplatform module
`android/shared`, built into `Shared.xcframework`. The screens are native SwiftUI
(`Sources/`), drawn in the same 16-bit console style.

## Building

On a Mac with Xcode 16 and JDK 17:

```sh
cd android && ./gradlew :shared:assembleSharedDebugXCFramework
cd ../ios && brew install xcodegen && xcodegen generate
open FiveEyeYeti.xcodeproj
```

Pick a simulator and run. To run on your own iPhone, choose your team under
Signing & Capabilities (a free Apple ID works for 7-day installs; TestFlight and
the App Store need a paid Apple Developer account).

CI (the *iOS app* workflow, started by hand) builds both apps for the simulator and
uploads the app plus screenshots.

## Installing on your own iPhone with Sideloadly (no developer account)

1. On GitHub: **Actions › iOS app › Run workflow** (on this branch). When it finishes,
   download the **5IY-ipa** artifact and unzip it: `FiveEyeYeti.ipa` and
   `LittleEyeYeti.ipa` (unsigned; Sideloadly signs them).
2. In Sideloadly (Windows or Mac), plug in the iPhone, drop in the .ipa, enter your
   Apple ID and press Start.
3. On the iPhone: **Settings › General › VPN & Device Management**, trust your Apple ID.
   On iOS 16 and later also turn on **Settings › Privacy & Security › Developer Mode**
   (the phone restarts).

With a free Apple ID an installed app runs for 7 days, then needs installing again
(Sideloadly can refresh it), and up to 3 sideloaded apps at a time.

## TestFlight beta

The *iOS app* workflow has a `testflight` job that archives a signed Release build and
uploads it to App Store Connect. It runs only when you start the workflow by hand
(GitHub → Actions → iOS app → Run workflow) and these repository secrets are set
(Settings → Secrets and variables → Actions):

| Secret | Where it comes from |
| --- | --- |
| `APPLE_TEAM_ID` | developer.apple.com → Membership (10 characters) |
| `APPSTORE_API_KEY_ID` | App Store Connect → Users and Access → Integrations → App Store Connect API: create a key with the **Admin** role (needed so Xcode can create the signing certificate and profile) |
| `APPSTORE_ISSUER_ID` | the same page, above the keys list |
| `APPSTORE_API_KEY_P8_BASE64` | the downloaded `AuthKey_XXXX.p8`, as `base64 -i AuthKey_XXXX.p8` |

Once: create the app in App Store Connect (My Apps → +) with the bundle ID
`app.foxbox.fiveeyeyeti`, then add yourself and your testers under TestFlight. Each run
uploads a new build numbered with the run number; it shows up in TestFlight after Apple
processes it (usually 10 to 30 minutes). External testers need a one-time beta review.

The app declares no tracking and no data collection (`Resources/PrivacyInfo.xcprivacy`)
and no non-exempt encryption, so uploads don't stop at export-compliance questions.

## What's in 5 Eye Yeti on the iPhone

The studio runs on the same shared code as Android. The mixer (`Mixer`) and the
studio's logic (`Session`) are in `android/shared/.../session`, so the sound and
the behaviour match. Projects use the same `project.json` as Android.

- **Projects:** new, open, rename, duplicate and delete. They save on their own
  to Documents/Projects, which shows in the Files app.
- **Blocks:** up to six in a session: Gusts, Reflections, Leaves, Minds, Bumble,
  Pickup and Hollows. Hold a block to move it or take it out.
- **Pages:** laid out like the Android app's, on the same wood cabinet. A melodic block
  has the XY pad (tap an axis name to choose what it plays; the tag shows its value),
  each block with its own picture as on Android (sky, pond, tree, bee meadow, truck
  dashboard, swamp), key, octave, scale and the chord buttons, and the strum pad (a
  keyboard of the scale; hold a chord and it becomes that chord's strings; hold a
  chord's strings tab, its left end, for the strings without sounding the chord).
  ♫ loads, saves and edits chord palettes, as on Android. Seq, Latch and Steps sit
  under the chords; Steps swaps the chords and strum pad for the step sequencer (16, 32,
  48 or 64 steps, a bar on screen; the chord it's built on, octave, gate, accents and
  slides). Hollows: the swamp XY pad with its ghost cursor, the grid or eight pads,
  Latch, Clear, 2nd hit, ● Rec (four clicks of count-in when nothing is playing),
  volume, swing and human feel, and the chosen instrument: play it, Sound design…
  (its groups explained, Instrument ▾, Is a…, Make it a…), Copy to… and Rename….
  Minds: the grid, the sequencer, Latch, the generative layer, volume and swing, and
  each drum's Sound design…. Pickup: the 16 pads and, beside them, Sequencer and
  Latch, Sound / Pattern, Clean / Vintage, and the chosen pad's sound (Load, ● Rec,
  Chop…, Banks… and its knobs) or its pattern (16 steps a bar: off, hit, accent).
  MIDI keyboards over USB, Bluetooth or network play the block in front.
- **SOUND:** the block's settings section by section as knobs, and its factory
  presets (the same list as Android's: over 20 for each melodic block). For
  Minds and Hollows: the whole kit's settings and the effects.
- **Clip bar:** Jam loops or Clips, the loop length, and ● to record. Each clip can
  be played, sent to the Clip Launcher, set to a length, renamed or deleted.
- **LAUNCHER:** a column per block and per track. Tap to queue, then ▶ plays the
  scene (on the next loop if already playing). Hold an item for its volume, pan,
  mute or to lay it to rest. Planted flowers colour clips through daisy chains.
- **FLOWERS:** the effect flowers. Shape every setting, audition one on everything,
  set its bloom, and plant it in the launcher.
- **MIXER:**
  - every block's level, mute and inserts: pitch correct, filter, compressor and
    multiband with sidechain, Wraith and flower effects;
  - the three audio tracks: arm, monitor, input, level, inserts and strip, and
    ● to record takes after a two-bar count-in;
  - the master strip and the metronome;
  - **RECORD SONG**, which records the whole mix while playing and offers to
    share it (it's saved in Documents/Songs).
- **Samples:** Reflections and Leaves load a sound from Files (any audio iOS
  reads) or record one from the microphone. Hold a Pickup pad to load a sound,
  record one, chop it across the pads (equal, at each hit, by beat, half beat or
  bar) or go back to the kit.

Also on iPhone: the Fire Escape arrangement (ARRANGE), the tuner (TUNER), the
radio (RADIO: stations, search, REC off the air into a sampler), Noodler and
Noodle Forge (NOODLE: sing an idea into a clip, or set tempo and scale from it), and
Pickup's banks (Banks… beside the pads: save, load, import and share .foxbank
files, which are the same files the Android app makes).

Amp models on the tracks (AMP on each track in the mixer): the same Neural Amp
Modeler runner as Android (`android/app/src/main/cpp/nam_core.h`, built into the
shared framework through cinterop), the same bundled captures and cabs, and your
own .nam and .wav files.

Jamming over the internet (JAM): the same relay and the same AAC packets as
Android, so an iPhone and an Android phone can jam together.

The notebook (NOTES in the top bar) is the same pocket memo pad as on Android: write on a line with a finger or an Apple Pencil and it's set in a handwritten font (read on the phone by Apple's text recognition, nothing leaves it). Tap to place the cursor, TYPE for the keyboard, the eraser takes out whole words, a line through words crosses them out and a tick becomes a ✓. Draw a box over empty lines for a sketch window, or use DRAW for a new drawing or a photo, and tap it to open the drawing board: PencilKit's pens, eraser, ruler and lasso (move, resize, turn, copy), a picture from Photos underneath, a still layer that shows on every frame, and frame-by-frame animation (add, copy and delete frames, onion skin, play at 4–30 fps). It exports as a GIF, an MP4, numbered PNG frames or a sprite sheet, and animations play on the page. Swipe up or down in the margin, or with two fingers, to turn pages. Memo books, bookmarks, search across books, and export as PDF, Markdown or text. Books are kept in Files → 5 Eye Yeti → Notebooks.

Everything in the Android studio is now on iPhone too.

## Little Eye Yeti (ages 5–10)

The second app in the project (scheme `LittleEyeYeti`). It has the same synth,
drums, sampler and silly effects as on Android, now in the shared code
(`android/shared/.../kids`):

- three tabs;
- the TV effects pad (it springs back home);
- the filter and pitch sliders and the envelope;
- eight big keys or pads you can play with several fingers at once;
- the root note;
- recording for the sampler: a count-in, then it stops after 3 quiet seconds or
  at 10 seconds, and the take is trimmed and evened out.

Its settings and the last recording are kept between launches. It asks for the
microphone only when ● is tapped.

For TestFlight, create a second app in App Store Connect with the bundle ID
`app.foxbox.littleeyeyeti`. The same workflow uploads both apps.
