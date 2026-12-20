# Monetization, onboarding and the next blocks (plan, December 2026)

Goal: people can try 5 Eye Yeti properly for free, then buy the whole app once, for **$5.99**, with no ads,
no subscription and no catches. A later **$9.99** tier adds a sample library. Anyone can upgrade at any time.

## What the research says

- **Paywall timing matters more than paywall design.** A paywall shown after the person has felt the app's value
  converts several times better than one shown at first launch. Vendor estimates: roughly 4–8% after the "aha"
  moment against 1–3% at onboarding. Music apps convert harder than utilities, because making sounds is already
  satisfying for free. The gate belongs where the value is highest: keeping, finishing and sharing a song. Not
  making sound.
- **Freemium is a product design, not a price screen.** The free tier must be genuinely good, and its limits must
  sit on the "finish and keep" side. Freemium converts worse than a hard paywall (about 2% against 12% at day 35
  in subscription apps). In return it brings far more installs and word of mouth, which suits a new app with no
  marketing budget.
- **Play Billing:** Google Play Billing Library 9.x (9.1.0, June 2026) is current. Since 8.0 a one-time product can
  have **several purchase options and offers**, so a launch discount or a "loyal user" price needs no second product.
  Use non-consumable one-time products, acknowledged after purchase, checked on every launch with
  `queryPurchasesAsync`, and cached so the app works offline.

## Recommended tiers

| | Free | Full, $5.99 once | Full + Library, $9.99 once |
|---|---|---|---|
| Every instrument block, played live, all presets | ✓ | ✓ | ✓ |
| Blocks in a song | 2 | 5 | 5 |
| Saved songs | 3 | unlimited | unlimited |
| Clips, Fire Escape arrangement, undo | ✓ | ✓ | ✓ |
| Flowers (effects) | 1 per song | all | all |
| Macros (Follow, Pick-up, Shift, Melt) | 1 per song | ✓ | ✓ |
| Noodler capture and Noodle Forge | ✓ | ✓ | ✓ |
| Noodler Chords, Songbook lyrics with Whisper | 3 tries | ✓ | ✓ |
| Songbook PDFs | fake book of one clip | every format, whole song, MusicXML | ✓ |
| Exports (WAV, MIDI) | 16-bit WAV, MIDI | every format and bit depth | ✓ |
| Sample library (your packs) | a few samples | a few samples | every pack, and new ones |

- **Never on day one:** the first upgrade prompt comes at a limit (a 3rd block, a 4th song, a whole-song Songbook),
  with a one-line reason and a "Not now". No count-downs, no nags.
- **Upgrades:** sell two products, `full` ($5.99) and `library` ($3.99, an add-on for people who own Full). Also
  sell `full_library`, a bundle at $9.99 for new buyers. Each product unlocks what it says. Play has no upgrade
  pricing for one-time products, so the add-on is how a Full owner reaches the $9.99 tier without paying twice.
- **Launch offer:** a 30% launch discount as an offer on `full` (Play Console, no code change).
- **Family Library and refunds:** turn on Family Library for the products. Treat refunded or revoked purchases
  as not owned.

## Built (December 2026)

`data/Entitlements.kt` (Play Billing 8.0.0: owned products checked on start and resume, cached for offline,
purchases acknowledged, refunds drop the unlock), `ui/UpgradeDialog.kt` (the one upgrade screen: Buy, Restore,
Not now; also ☰ › Get the full version), and the limits: blocks (Studio.addBlock and the + menu), songs (new and
duplicate), Flowers, macros, Noodler Chords and Hear… (3 free tries each), the Songbook (free: a fake book of one
clip) and 16-bit files for free. The beta check builds with `-PbetaCheck`, which unlocks Full for its screenshots;
store builds never do. Only `full` is offered until the sample library exists (`UpgradeDialog.LIBRARY_READY`).

## The original build steps

1. Add `com.android.billingclient:billing-ktx:9.1.0` to the app.
2. Write `Entitlements`: connect, `queryPurchasesAsync(INAPP)` on start and resume, acknowledge purchases, cache
   the result in preferences (so it works offline), and expose `full` and `library` flags.
3. Add one `Upgrade` screen in the app's own style: what Full adds, the price from `ProductDetails`, Buy, and
   Restore (a re-query).
4. Add the limits listed above, each with a small "Full version" note at the point you reach it.
5. Testing: Play Console license testers and test cards. Check that a refund takes the unlock away.
6. Paperwork: privacy policy (Google Play handles payment, and the app stores only "owned: yes/no") and the store
   listing ("free to try, one purchase unlocks everything").

You do these in Play Console: create the products `full`, `library` and `full_library`, set the prices, and add
licence testers.

## Guided onboarding

A two-minute first song, done by actually doing it: a coach mark points at each control in turn, and every step is
skippable.
1. Pick an instrument (Surf or Gusts first: instantly musical).
2. Tap chords on the palette, then turn on Latch.
3. Record a clip.
4. Add a second block and record over it.
5. Hum a tune into the Noodler.
6. Open the Songbook and see your song as sheet music. This is the "aha", shown before any limit is reached.

It extends the existing tutorial dialogs. It runs once on first launch and is replayable from the menu.

**Built (December 2026), Android:** `ui/FirstSong.kt`. The first time a song opens, a welcome offers *First song*,
*Tour* or *Explore*; both walkthroughs are in ☰ › Tutorial afterwards. A pulsing ring marks the control and a
bubble says what to do, while every touch outside the bubble reaches the real studio. Steps: play Gusts (chords,
then the pad); record a clip (moves on when a clip appears); record a second part on the other block (Minds in a
new song, so the free 2-block limit is never hit); hum into the Noodler (moves on when it catches notes); open the
Songbook; a closing note on the Clip Launcher and Fire Escape. Latch was dropped from step 2: it keeps the step
sequencer running, which isn't what a first clip needs. Each step has Skip step and End tour. Still to do: the
same walkthrough on iPhone.

## New block ideas (not yet covered)

- **Bowed strings:** a physical bow model (cello and violin, with bow pressure on the XY pad). This is the
  biggest gap.
- **Keys:** an electric piano and FM bells (tine and reed models). Many people want a piano sound to write on.
- **Acid bass:** a mono bass synth with slides and accents, sequenced.
- **Choir:** formant voices singing vowels, with chords from the palette.
- **Handpan and kalimba:** struck modal models, in key, with a round play surface (a natural fit for 16-bit art).
- **Drone:** a hurdy-gurdy or tanpura-style drone that follows the key, for practice and ambient work.
- **Looper:** a live audio looper with overdub, tied to the transport.

Sources: [Play Billing release notes](https://developer.android.com/google/play/billing/release-notes),
[RevenueCat: hard paywall vs freemium](https://www.revenuecat.com/blog/growth/hard-paywall-vs-freemium),
[RevenueCat: freemium tier design](https://www.revenuecat.com/blog/growth/freemium-tier-design),
[Appalize: freemium conversion](https://www.appalize.com/blog/monetization/freemium-to-premium-conversion-optimization-strategies),
[Music app pricing 2026](https://appsops.store/blog/music-creation-audio-tools-app-subscription-pricing-2026).
