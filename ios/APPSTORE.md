# Putting 5 Eye Yeti on the App Store

Everything the app needs is in this repository; this is what you do in Apple's websites, in order.
The listing text itself is in the store-listing mockup (one place for both stores), so edit it there.

## 1. Accounts (once)

1. **Apple Developer Program:** https://developer.apple.com/programs/ (US$99 a year). Enrol as an
   individual (your name shows as the seller) or as an organisation (needs a D-U-N-S number; the
   company name shows). Approval takes a day to a couple of weeks.
2. **Agreements, Tax and Banking** in App Store Connect: accept the Free Apps agreement (and the Paid
   Apps one, with bank and tax details, if you'll charge).

## 2. The app record

1. App Store Connect › Apps › **+ New App**: platform iOS, name **5 Eye Yeti** (must be unique on the
   store), language English, bundle ID **app.foxbox.fiveeyeyeti** (register it first under
   Certificates, Identifiers & Profiles › Identifiers), SKU anything (e.g. `5IY-1`).
2. **Pricing and availability:** free or a price tier; choose countries.

## 3. Builds from GitHub (the `testflight` job in `.github/workflows/ios.yml`)

1. App Store Connect › Users and Access › Integrations › **App Store Connect API** › generate a key with
   the **App Manager** role. Download the `.p8` (only offered once).
2. GitHub › repository › Settings › Secrets and variables › Actions, add:
   - `APPSTORE_API_KEY_P8_BASE64`: the .p8 file, base64-encoded (`base64 -i AuthKey_XXXX.p8 | pbcopy` on a Mac)
   - `APPSTORE_API_KEY_ID`: the key's ID
   - `APPSTORE_ISSUER_ID`: the issuer ID shown above the keys
   - `APPLE_TEAM_ID`: your team ID (Membership details)
3. Actions › **iOS apps** › Run workflow. The `testflight` job signs and uploads the build. Each upload
   needs a higher build number (`CURRENT_PROJECT_VERSION` in `ios/project.yml`); the version people see
   is `MARKETING_VERSION`.
4. In TestFlight, add yourself as an internal tester, install the TestFlight app on your iPhone and test.

## 4. The listing (App Store Connect › the app › the version)

| Field | Where it comes from |
|---|---|
| Name (30), subtitle (30), promotional text (170), description (4000), keywords (100) | the listing mockup |
| Category | Primary **Music**, secondary **Entertainment** (optional) |
| Support URL | host `docs/support.md` (e.g. GitHub Pages) |
| Privacy policy URL | host `docs/privacy-policy.md` |
| Copyright | `2026 <your name or company>` |
| Age rating | the questionnaire: no violence, no mature themes; **user-generated content / communication: Jam** (invite-only audio between two people). Expect 4+ or 12+. Gambling, web browser: no. |
| App Privacy | **Data Not Collected** (no analytics, no accounts; jam audio passes through the relay without being stored, and Apple counts data only if it's kept or used beyond delivering the feature). |
| Export compliance | already answered in the app (`ITSAppUsesNonExemptEncryption = NO`: only standard HTTPS). |
| Content rights | "Does not contain third-party content" is wrong if users can play radio: answer **yes, I have the rights or it's user-supplied** (stations are found by the user). |

### Review notes (paste into App Review Information › Notes)

> No login is needed. Open any project (or create one) and the tutorial runs once; it's in ☰ at the
> top right afterwards. The microphone is only used when recording. Jam over the internet pairs exactly
> two devices with a one-time code (invite-only, no strangers, no text chat; either side can leave
> at once). To try it, use two devices: one taps Start, the other enters the code. Radio stations come
> from the public Radio Browser directory; none are built in. Amp captures are imported by the user
> (none ship with the app).

If Jam's relay isn't deployed and built in by then, hide Jam for this release (see LEGAL.md §10):
reviewers reject features they can't use.

## 5. Screenshots and the preview video

- **Required sets:** iPhone **6.9"** (1320×2868 portrait or 2868×1320 landscape) and, because the app runs
  on iPad, iPad **13"** (2064×2752 / 2752×2064). Apple scales these down for smaller devices. 3 to 10 each.
  The CI simulator shots are a starting point; take final ones on an iPhone 16/17 Pro Max simulator
  (`xcrun simctl io booted screenshot`) so they're the right size.
- **App previews (the marketing video):** up to **3 per device size**, **15 to 30 seconds**, H.264 or
  HEVC, 30 fps, at the device's preview resolution (iPhone 6.9": 886×1920 or 1920×886). Must be footage of
  the app itself (screen recordings), with your own music or the app's sound, and no hands/devices around
  the screen. Record with the simulator (`xcrun simctl io booted recordVideo`) or the iPhone's screen
  recorder, then cut it in iMovie/Final Cut. You can add the video in any later version.

## 6. Submit

Add the build to the version, answer the questions, **Add for Review › Submit**. Reviews usually take
one to two days. If rejected, the message says which guideline; fix, upload a new build, reply and resubmit.

## Changing the listing after you're live

- **Promotional text:** change any time, live within minutes, no review.
- **Screenshots, preview videos, description, keywords, what's new:** change them with the next
  version you submit (a new build isn't strictly needed for some metadata, but everything except
  promotional text goes through review). So yes: publish now, add the marketing video later.
- **Name and subtitle:** also with a new version.
- On **Google Play** the whole store listing (including a YouTube promo video) can be edited any time and
  goes live after a short review, without a new app version.
