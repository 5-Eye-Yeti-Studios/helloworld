# Before going to market: rights, licences and store rules

A review of the 5IY apps (5 Eye Yeti, 5IY Pocket, 5IY Builder, Little Eye Yeti, and the game)
for copyright, licence and policy issues, and what to square away before anything is sold.
This is a checklist, not legal advice: have an IP lawyer look over the items marked **lawyer**.

## What's already in order

| Item | Status |
|---|---|
| App code | Written for these apps. Nothing copied from other projects; no unattributed snippets found. |
| Libraries | Kotlin, AndroidX Media3/ExoPlayer, AndroidX Annotation, OkHttp: Apache 2.0. Notices are in every app (☰ › Credits & licences on 5 Eye Yeti, Android and iPhone), with the full Apache and OFL texts. |
| Sound algorithms | All instruments and effects are 5IY's own code using published textbook methods (Simper's SVF, polyBLEP, Freeverb-style and FDN reverbs, RBJ biquads, YIN, modal synthesis). Acknowledged in the notices (December 2026 review). |
| Brand names in the apps | December 2026 sweep: no third-party product names in anything users read. "PHAGE" (your own app) appears only in code comments. |
| ML Kit Digital Ink (notebook handwriting) | Google's ML Kit terms. Runs on the phone; only the language model is downloaded. Listed in the notices. |
| Fonts | Press Start 2P, Pixelify Sans, Covered By Your Grace: SIL Open Font License. The two modified fonts were renamed (as the OFL requires for Reserved Font Names) and their licence files ship with the apps. |
| Amp-model player | Follows the published design of Neural Amp Modeler (MIT licence, Steven Atkinson). Now credited in the code and the notices. |
| Cabinet impulses | Original (designed from a speaker model, not captured). |
| Starter sprites, sounds, music, the mannequin, the props (baseball, sword, pencil) and the face parts (eyes, brows, mouths, teeth) | Original to 5IY, made in code. |
| 3D → 2D rigs | glTF is a royalty-free Khronos standard. The test models used while building this (Khronos samples) are **not** in the apps or the repository. |
| 3D model files (GLB, FBX, USDZ) | Read by code written for these apps: no Autodesk FBX SDK, no OpenUSD and no other library is included. glTF and USD are open formats; FBX is Autodesk's (reading FBX files is widely done by independent tools). "FBX", "USD/USDZ" and "Meshy" are named only to say which files work, which is nominative use. |
| Faces, lip sync and rigging | Eye finding, mouth and eye drawing, English letter-to-sound rules, lip-sync timing, automatic skin weights and the fitted skeleton are all written for these apps. The realistic test characters used while building them (Mixamo and Ready Player Me models from the three.js examples) are **not** in the apps or the repository. |
| Whisper (lip sync) | whisper.cpp (MIT, © the ggml authors) is built into Pocket from `android/pocket/src/main/cpp/whisper.cpp` (its LICENSE is there; keep it with the app and in its notices). The Whisper model weights (MIT, OpenAI) are not included: the person downloads one in the app (whisper.cpp's own files on Hugging Face, checked by SHA-256) or chooses a file they have. Speech never leaves the phone. The older Termux route (openai-whisper or faster-whisper, both MIT, installed by the person) still works through `tools/pocket-whisper/pocket_whisper.py`. "Whisper" and "Termux" are named only to say what works with it. |
| Whisper (Songbook lyrics, 5 Eye Yeti) | Built from the same whisper.cpp source as Pocket (`android/pocket/src/main/cpp/whisper.cpp`; no second copy), 64-bit phones only. The person downloads ggml-base.en-q5_1 or ggml-small.en-q5_1 (MIT) in the Songbook, checked by size and SHA-256. Sung takes are kept on the phone (app storage, newest 40) only so the words can be heard later. Listed in the notices and the privacy policy (December 2026). |
| Voice-overs | Recorded only when the person taps Record (Android asks for the microphone first), kept in the drawing's own folder, and shared only by the person's own export. |
| Screen and feature names | No third-party brands in what users read (the Clibbins/Fire Escape names are gone; "Bass Station" and similar were removed earlier). |
| Crash reports | Only shared if the person chooses to; nothing is sent automatically. |
| Jam relay | Stores nothing; codes expire. See "Jam over the internet" below. |

## To square away before selling

1. **Amp captures are GPL v3** (5 Eye Yeti). **Done (December 2026):** removed from both apps.
   They now live in `extras/amp-captures/` (with COPYING and CREDITS) and CI uploads them as the
   `5IY-amp-captures` artifact for your own use. The apps ship with no capture; people import their own
   `.nam` files (several at once) and can save a copy back out. The notes below are kept for reference.
   - **Android:** bundling them as separate data files beside a closed-source app is generally accepted. Keep COPYING.txt and the credits shipped, and offer the files on request.
   - **iOS (when there is an iOS version; on hold for now):** GPL v3 conflicts with the App Store's terms (the same problem that removed VLC from the store in 2011). Don't ship these captures in the iOS app. Instead do one of these:
     1. Get written permission (a different licence) from each capture's author.
     2. Make your own captures of amps you own; captures of an amp's sound are yours.
     3. Ship without bundled captures and let users import their own `.nam` files.
   - The capture names name real gear: JCM2000, AC15, 5150, TS9, Twin. A trademark disclaimer is already in the credits. Many commercial modellers rename their models ("Brit 2000", "Class A 15") to stay clearly clear. **lawyer**: decide whether to rename.

2. **Internet radio** (all apps with the radio). *Medium risk.*
   - **Preset stations: done (December 2026), removed on both platforms.** The four preset SomaFM stations are listener-supported broadcasters. Ask SomaFM for permission to list them in a paid app, or remove the presets and rely on search.
   - **Station search:** this uses the community Radio Browser directory. Keep its descriptive User-Agent and follow its fair-use guidance.
   - **Recording:** REC and sampling from the radio record copyrighted broadcasts. Personal use is the user's responsibility; the notices now say so. Also add a one-line reminder where REC is offered, and a clause in your terms of use.

3. **Brand clearance**: 5 Eye Yeti, 5IY, Little Eye Yeti, Wildwood Hall. *Must do.*
   - **lawyer**: run trademark searches in the US (USPTO) and EU (EUIPO), plus any other markets you'll sell in, for software (class 9) and games (classes 9 and 41).
   - Register the names you keep, and get the matching domain and store names.

4. **Store listing vs. in-app purchases.** **Done (December 2026):** the add-on store is removed from the Android app (Lantern, Winter look and Field Recordings are gone; the block lists end with "More to come"). The app is paid (US$2.99) with no in-app purchases. Notes kept for reference: The Play listing says "In-app purchases: No", but the main app has a store framework with add-ons (Lantern block, Winter look, Field Recordings pack).
   - Before selling any add-on, wire it through Google Play Billing (and StoreKit on iOS) and update the listing.
   - Today they show as "coming soon" and take no payment, which the store allows. Keep it that way
     until billing is in.

5. **Privacy policy (required).** **Done (December 2026):** published at https://5-eye-yeti-studios.github.io/5-Eye-Yeti-Music-App/privacy-policy (from the `5-Eye-Yeti-Music-App` repository; `docs/privacy-policy.md` and `android/play/` are copies to keep in step), with the support email, and linked in the Android app (☰ › Privacy policy, and Support). The apps use the microphone (Noodler, tuner, recording), the internet (radio, jam, the handwriting model, the Songbook's voice model) and Bluetooth (MIDI).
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

10. **Jam over the internet.** **Deferred (December 2026):** removed from the first Android release (menu, store listing, privacy policy and support page); the code stays in `app.foxbox.jam` for a later free update. Before it returns, settle the items below and add it back to the privacy policy. *Medium risk; reviewed December 2026.*
    - **What it is:** two devices pair at your Cloudflare relay with a one-time 8-character code
      (about 10^12 possibilities, single use, expires in 10 minutes). The leader's mix streams to the
      follower; the follower can only send two fixed phrases and role swaps. No free text, no
      discovery of strangers, nothing stored.
    - **Fixed now:** the relay address must be https (encrypted in transit); a garbled message from the
      relay can no longer crash the Android app; the iOS packet reader already bounds-checks.
    - **Still open:**
      1. **Who runs the relay.** Today each user pastes a relay address, so store reviewers (and most
         users) can't jam. Either deploy the relay on your own Cloudflare account and build its address
         into the apps, or hide Jam in store builds until you do. As operator you're responsible for it:
         set a spending cap and Cloudflare's rate limiting on `/code` so it can't be abused.
      2. **Not end-to-end encrypted.** The relay could in principle hear the audio. That's disclosed
         in the privacy policy. End-to-end encryption would need a key exchange both apps share; not
         needed for launch.
      3. **App Store guideline 1.2 (user-generated content).** Jam lets users send audio to each other.
         Apple asks such apps for a way to report and block. Because pairing is invite-only, one-to-one
         and leaves instantly, a "Report a problem" contact in the jam panel plus the terms of use is
         usually enough; say so in the review notes.
      4. **Copyright.** The leader can stream anything in their mix, including radio recordings or
         samples. Private one-to-one streaming is low risk, but the terms of use should say users must
         have the rights to what they stream, and you (the operator) don't monitor it. Keep the relay
         storing nothing.
      5. **Age rating.** Answer "yes" to unrestricted user communication only if Apple's questionnaire
         counts invite-only audio; at worst it raises the rating to 12+ (fine for this app).
    - **Terms of use: drafted (December 2026)** at https://5-eye-yeti-studios.github.io/5-Eye-Yeti-Music-App/terms (copy in `docs/terms.md`), linked in the app. Governed by Ohio and US law, with Ohio courts (non-US customers keep their local consumer rights). **lawyer**: review it, and add Jam to it when Jam returns. Apple's
      standard EULA can be used, with a note on Jam.

11. **"Coming soon" add-ons.** Apple rejects apps that show things you can't use (guidelines 2.1 and
    2.3.1). If the iPhone app shows any add-on store, hide it until StoreKit is wired up. (Android's
    "coming soon" packs: same advice for Play.)

## Suggested order

1. Brand searches (they decide whether names change).
2. Privacy policy and Data safety form.
3. ~~A decision on the amp captures~~ (done: import-only on both).
4. ~~Radio presets~~ (done: removed).
5. Jam: deploy the relay and build its address in, or hide Jam for the first release.
6. Billing, before any add-on is sold.
