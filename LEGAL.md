# Before going to market: rights, licences and store rules

A review of the 5IY apps (5 Eye Yeti, 5IY Pocket, 5IY Builder, Little Eye Yeti, and the game)
for copyright, licence and policy issues, and what to square away before anything is sold.
This is a checklist, not legal advice: have an IP lawyer look over the items marked **lawyer**.

## What's already in order

| Item | Status |
|---|---|
| App code | Written for these apps. Nothing copied from other projects; no unattributed snippets found. |
| Libraries | Kotlin, AndroidX Media3/ExoPlayer, AndroidX Annotation, OkHttp: Apache 2.0. Notices are in every app (Menu › Open-source licences), with the full licence text. |
| ML Kit Digital Ink (notebook handwriting) | Google's ML Kit terms. Runs on the phone; only the language model is downloaded. Listed in the notices. |
| Fonts | Press Start 2P, Pixelify Sans, Covered By Your Grace: SIL Open Font License. The two modified fonts were renamed (as the OFL requires for Reserved Font Names) and their licence files ship with the apps. |
| Amp-model player | Follows the published design of Neural Amp Modeler (MIT licence, Steven Atkinson). Now credited in the code and the notices. |
| Cabinet impulses | Original (designed from a speaker model, not captured). |
| Starter sprites, sounds, music, the mannequin, the props (baseball, sword, pencil) and the face parts (eyes, brows, mouths, teeth) | Original to 5IY, made in code. |
| 3D → 2D rigs | glTF is a royalty-free Khronos standard. The test models used while building this (Khronos samples) are **not** in the apps or the repository. |
| 3D model files (GLB, FBX, USDZ) | Read by code written for these apps: no Autodesk FBX SDK, no OpenUSD and no other library is included. glTF and USD are open formats; FBX is Autodesk's (reading FBX files is widely done by independent tools). "FBX", "USD/USDZ" and "Meshy" are named only to say which files work, which is nominative use. |
| Faces, lip sync and rigging | Eye finding, mouth and eye drawing, English letter-to-sound rules, lip-sync timing, automatic skin weights and the fitted skeleton are all written for these apps. The realistic test characters used while building them (Mixamo and Ready Player Me models from the three.js examples) are **not** in the apps or the repository. |
| Whisper (lip sync) | whisper.cpp (MIT, © the ggml authors) is built into Pocket from `android/pocket/src/main/cpp/whisper.cpp` (its LICENSE is there; keep it with the app and in its notices). The Whisper model weights (MIT, OpenAI) are not included: the person downloads one in the app (whisper.cpp's own files on Hugging Face, checked by SHA-256) or chooses a file they have. Speech never leaves the phone. The older Termux route (openai-whisper or faster-whisper, both MIT, installed by the person) still works through `tools/pocket-whisper/pocket_whisper.py`. "Whisper" and "Termux" are named only to say what works with it. |
| Voice-overs | Recorded only when the person taps Record (Android asks for the microphone first), kept in the drawing's own folder, and shared only by the person's own export. |
| Screen and feature names | No third-party brands in what users read (the Clibbins/Fire Escape names are gone; "Bass Station" and similar were removed earlier). |
| Crash reports | Only shared if the person chooses to; nothing is sent automatically. |
| Jam relay | Stores nothing; codes expire. |

## To square away before selling

1. **Amp captures are GPL v3** (5 Eye Yeti). *Medium risk.*
   - **Android:** bundling them as separate data files beside a closed-source app is generally accepted. Keep COPYING.txt and the credits shipped, and offer the files on request.
   - **iOS (when there is an iOS version; on hold for now):** GPL v3 conflicts with the App Store's terms (the same problem that removed VLC from the store in 2011). Don't ship these captures in the iOS app. Instead do one of these:
     1. Get written permission (a different licence) from each capture's author.
     2. Make your own captures of amps you own; captures of an amp's sound are yours.
     3. Ship without bundled captures and let users import their own `.nam` files.
   - The capture names name real gear: JCM2000, AC15, 5150, TS9, Twin. A trademark disclaimer is already in the credits. Many commercial modellers rename their models ("Brit 2000", "Class A 15") to stay clearly clear. **lawyer**: decide whether to rename.

2. **Internet radio** (all apps with the radio). *Medium risk.*
   - **Preset stations:** the four preset SomaFM stations are listener-supported broadcasters. Ask SomaFM for permission to list them in a paid app, or remove the presets and rely on search.
   - **Station search:** this uses the community Radio Browser directory. Keep its descriptive User-Agent and follow its fair-use guidance.
   - **Recording:** REC and sampling from the radio record copyrighted broadcasts. Personal use is the user's responsibility; the notices now say so. Also add a one-line reminder where REC is offered, and a clause in your terms of use.

3. **Brand clearance**: 5 Eye Yeti, 5IY, Little Eye Yeti, Wildwood Hall. *Must do.*
   - **lawyer**: run trademark searches in the US (USPTO) and EU (EUIPO), plus any other markets you'll sell in, for software (class 9) and games (classes 9 and 41).
   - Register the names you keep, and get the matching domain and store names.

4. **Store listing vs. in-app purchases.** The Play listing says "In-app purchases: No", but the main app has a store framework with add-ons (Lantern block, Winter look, Field Recordings pack).
   - Before selling any add-on, wire it through Google Play Billing (and StoreKit on iOS) and update the listing.
   - Today they show as "coming soon" and take no payment, which the store allows. Keep it that way
     until billing is in.

5. **Privacy policy (required).** The apps use the microphone (Noodler, tuner, recording), the internet (radio, jam, the handwriting model) and Bluetooth (MIDI).
   - Write a short policy saying:
     - what's used and why;
     - that recordings and drawings stay on the phone;
     - that the jam relay passes audio between two phones and keeps nothing;
     - that crash reports are only shared by the user.
   - Link it in each store listing and in the apps.
   - Fill in Google Play's Data safety form to match.

6. **Little Eye Yeti (ages 5–10).**
   - Enrol it in Google Play's Families programme and follow the Families Policy:
     - no ads;
     - no data collection;
     - no external links without a parental gate.
   - In the US it falls under COPPA. It has no radio or internet features, and its internet permission is now removed in its manifest; keep it that way, or add a parental gate.
   - Beta-test with parents, not with children directly.

7. **User-made content.**
   - **3D models:** people bring in models from Mixamo, Sketchfab and elsewhere. The Builder tells them to use only models they have rights to, and the rig keeps the model's credit.
     - Mixamo characters and animations are royalty-free inside your own games and films, but not as raw files.
     - Many Sketchfab models are CC-BY (credit needed) or "non-commercial".
   - **Your own game's art:** if the game will ship rigs made from third-party models, keep a list of each model, its licence and its credit, and show the credits in the game.

8. **Beta testers.** Use a beta NDA and terms of use that cover feedback ownership, confidentiality and that the apps are pre-release. (Plain-English templates, or one round of review by a lawyer, is enough.)

9. **Open-source notices: keep them current.** When a library is added, add it to `kit/src/main/assets/licenses/NOTICES.txt` (and the Builder's copy).

## Suggested order

1. Brand searches (they decide whether names change).
2. Privacy policy and Data safety form.
3. A decision on the amp captures: permission, your own captures, or import-only on iOS.
4. Radio presets.
5. Billing, before any add-on is sold.
