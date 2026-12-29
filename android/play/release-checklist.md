# Publishing Leshy Groove Studio on Google Play

1. **Create an upload key** (once, on your computer, and keep it safe and private):
   `keytool -genkeypair -v -keystore foxbox-upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000`
2. **Give CI the key:** in GitHub → Settings → Secrets and variables → Actions, add:
   * `FOXBOX_UPLOAD_KEYSTORE_BASE64`: the output of `base64 -w0 foxbox-upload.jks`
   * `FOXBOX_UPLOAD_STORE_PASSWORD`, `FOXBOX_UPLOAD_KEY_ALIAS` (`upload`), `FOXBOX_UPLOAD_KEY_PASSWORD`
   (On Windows, `certutil -encode foxbox-upload.jks k.txt` then paste k.txt without its BEGIN/END lines.)
   Never commit the .jks or its passwords: the repo's .gitignore blocks key files.
   Once these are set, the sideload `5IY.apk` is signed with the upload key too, so uninstall a
   copy signed with the test key once before installing the new one.
   Without these, builds are signed with the public test key. That's fine for
   trying the app, but those builds can't be uploaded to Play.
3. **Package name:** `com.FiveEyeYetiStudios.Leshy_groove_studio` (`applicationId` in `app/build.gradle.kts`), the
   name Play Console has for the app. It can never change after the first upload. (The code's own package stays `app.foxbox`.)
4. **Build:** push to GitHub. The *Android app* workflow produces
   `5IY-release.aab` (upload this to Play) and `5IY.apk` (for sideloading).
5. **Play Console:** create the app, turn on *Play App Signing*, fill in the
   listing from `listing.md`, the privacy policy URL from `listing.md` and the
   data-safety answers, then upload the `.aab` to *Internal testing* first.
6. **Each update:** raise `versionCode` (and `versionName`) in `app/build.gradle.kts`.
7. **Closed test, then production.** `CLOSED_TEST = true` at the top of `app/build.gradle.kts` unlocks the full
   version for everyone (testers never see the paywall; the version ends in "-beta"). For the production release:
   set it to `false`, raise `versionCode`, push, and upload the new `5IY-release.aab` to Production.
