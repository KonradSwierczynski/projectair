# Publishing ProjectAIR on Google Play

How to get ProjectAIR into the Play Store for Android TV and Google TV. The rules below were
read from Google's own pages in November 2026 and change about once a year; the links at the
end are the pages to re-check.

## What it costs and how long it takes

- **Money:** a one-time registration fee of 25 USD. No yearly fee, no fee per app.
- **Identity:** Google verifies your name, address and an identity document. Your developer
  name, country and a contact e-mail are shown on the store page.
- **Time:** a personal account created after 13 November 2023 must first run a closed test
  with at least 12 testers who stay opted in for 14 days in a row. After that you apply for
  production access (usually answered within 7 days), and the TV version gets its own review.
  As a rough estimate, allow a month from registration to a public listing.

## Risks to weigh first

- **Apple's trademark.** "AirPlay" belongs to Apple. Keep it out of the app's name and icon,
  and only say in the description that the app works with AirPlay. Apple can still ask Google
  to remove the app.
- **The protocol code.** UxPlay includes code for Apple's pairing and encryption handshake.
  Other AirPlay receivers are on the Play Store, but that is no guarantee, and a removed app
  can count against the developer account. This is not legal advice.
- **Finding testers.** The 12 testers need an Android TV or Google TV device to try the app.

The GPL-3.0 licence is not an obstacle: link to the source repository from the listing.

## 1. Changes the app needs first

Checked against the Android TV quality rules ("Tier 3 - TV Ready" is what a submission must
meet) and the Play requirements for TV apps.

| Rule | Today | To do |
|---|---|---|
| App bundle instead of an APK (TV-G1) | done: `./gradlew bundleRelease` writes `app/build/outputs/bundle/release/ProjectAIR-<version>-release.aab`, signed like the APK | nothing |
| Media controls in the system while audio plays in the background (TV-NP) | done: while music plays, a media session shows a Now Playing card (title, artist, cover, progress) that leads back to the app, and media keys reach the sending device (`service/MusicSession.kt`) | nothing |
| Offered to TV devices only | done: `android.software.leanback` is required | nothing |
| Privacy policy on a public web page | written: [`docs/PRIVACY.md`](PRIVACY.md) | publish it at a public address (the repository is private; a public repository's file view, GitHub Pages or any web page will do) |
| Target API level 34 or higher for TV apps | 34 | nothing |
| Minimum API level 31 or lower (TV-PS) | 28 | nothing |
| 32-bit and 64-bit, 16 KB page sizes (TV-G6) | both ABIs; the 64-bit libraries are 16 KB-aligned (checked on 2.0.1) | nothing |
| Launcher entry, 320 × 180 banner with the app's name (TV-ML, TV-LB, TV-BN) | present | nothing |
| D-pad navigation, Back leads to the home screen (TV-DP, TV-DB) | present | nothing |
| Nothing cut off at the screen edges (TV-OV) | present | nothing |

One rule is a judgement call: OK on the remote should pause playing media (TV-PC). On the Now
Playing screen OK is on the play/pause button, which only works when the sending device can be
controlled; during mirroring OK shows the stream's details. A reviewer may or may not object.

Every upload needs a higher `versionCode` than the one before.

## 2. Create the developer account

1. Go to the [Play Console](https://play.google.com/console/signup) and choose a personal
   account (an organisation account needs a registered business and a D-U-N-S number, but is
   exempt from the 12-tester rule).
2. Pay the 25 USD fee and complete the identity verification.

## 3. Create the app and decide on signing

1. In the Play Console choose **Create app**: name *ProjectAIR*, type *App*, *Free*.
2. Decide on the signing key **before the first release goes to open testing or production**.
   Google re-signs what users download. If it uses a key of its own, an install from the Play
   Store and the APK from GitHub have different signatures and cannot update each other.
   To keep one key everywhere, open **Protected with Play → Play Store protection → Manage
   Play app signing**, choose **Change key** and upload a copy of the key from
   `~/projectair-release.jks`. You can then keep signing uploads with the same key.

## 4. Store listing

| Asset | Size | Note |
|---|---|---|
| App icon | 512 × 512 PNG | render `docs/images/icon.svg` |
| Feature graphic | 1024 × 500 PNG or JPEG | shown at the top of the listing |
| Android TV banner | 1280 × 720 PNG or JPEG | render `docs/images/banner.svg` |
| Android TV screenshots | at least 1, best 1920 × 1080 | unaltered pictures of the current version |
| Other screenshots | at least 2 | the listing needs two even for a TV-only app; TV pictures do |

The description must mention "Android TV". Say what the app does, that it works with AirPlay,
that DRM video cannot be mirrored, and where the source code is.

## 5. App content declarations

On the Play Console's **App content** page fill in:

- **Privacy policy:** the public address of `docs/PRIVACY.md` (step 1).
- **Data safety:** no data collected, no data shared.
- **Ads:** none. **App access:** no sign-in needed.
- **Content rating** questionnaire and **target audience** (not aimed at children).
- **Foreground service:** the app runs a foreground service of type `connectedDevice` so that
  devices on the network can connect while the app is closed. Play asks you to describe
  this, and can ask for a video that shows it.

## 6. Opt in to Android TV

1. Upload the app bundle to a testing track.
2. **Setup → Advanced settings → Form factors → Add release type → Android TV**, and accept
   the review policy.

Without the TV entries in the manifest (already present) Google does not treat the app as a TV
app at all.

## 7. Closed test, then production

1. Create a **closed testing** release and invite at least 12 testers by e-mail address or a
   Google Group. They must opt in through the link and stay opted in for 14 days in a row.
2. When the Play Console dashboard offers it, choose **Apply for production**. The form asks
   how you found testers, what they reported and what you changed.
3. After approval, create a **production** release. The TV review shows up as *Pending*,
   *Approved* or *Not approved* under **Android TV**; a rejection comes by e-mail with the
   reasons, and a new upload starts another review.

## 8. Afterwards

- **Updates:** raise the version, build the bundle, create a new release. The GitHub APK keeps
  working alongside the store version if both use the same key (step 3).
- **Developer verification:** Google is introducing a rule that apps on certified Android
  devices must come from a verified developer, also when installed from outside the Play
  Store. It starts on 30 September 2026 in Brazil, Indonesia, Singapore and Thailand and is
  planned worldwide for 2027. A Play Console account covers it; a limited account for
  students and hobby projects is planned as well. Whether TVs are included was not clear from
  the sources.

## Sources

- [Distribute to Android TV](https://developer.android.com/training/tv/publishing/distribute)
- [Android TV app quality](https://developer.android.com/docs/quality-guidelines/tv-app-quality)
- [Target API level requirements](https://support.google.com/googleplay/android-developer/answer/11926878)
- [Testing requirements for new personal accounts](https://support.google.com/googleplay/android-developer/answer/14151465)
- [Preview assets for the store listing](https://support.google.com/googleplay/android-developer/answer/9866151)
- [Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756)
- [Android developer verification](https://support.google.com/android-developer-console/answer/16561738)
