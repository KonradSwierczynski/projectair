<img src="docs/images/banner.svg" alt="ProjectAIR" width="640">

# ProjectAIR

An AirPlay receiver for Android TV / Google TV projectors, written for the XGIMI MoGo 2 Pro.
It makes the projector show up under *Screen Mirroring* on iPhones, iPads and Macs.

The AirPlay protocol is handled by [UxPlay](https://github.com/FDH2/UxPlay); ProjectAIR wraps its
library in an Android TV app.

## What it does

- Screen mirroring from iPhone, iPad and Mac, with sound
- Device name editable in the app; the new name is announced within seconds
- AirPlay on/off switch: off means invisible on the network and nothing running
- Status screen: state, announced name, network address, connected device, stream details
- Starts with the projector and restarts itself after an app update
- Comes to the front by itself when mirroring starts, and steps back afterwards. It asks for
  the permission this needs (appearing on top of other apps) when it is opened
- Back during mirroring asks whether to disconnect the device
- Picture settings: resolution (automatic / 1080p / 720p), 30 or 60 frames per second, fit or
  fill the screen
- Lip-sync adjustment for speakers that play the sound late, also while watching
- OK during mirroring shows the stream's details (frame rates, bitrate, dropped frames)
- Diagnostics screen with device and decoder details and the recent log; saves a report file
- AirPlay code, on unless switched off: a new device must enter a code shown on the projector
  once; devices that paired are remembered
- Optional question before a device connects (allow once, always allow, block), and a list of
  known devices under Settings → Devices to forget, block or unblock them
- Music streaming: audio-only AirPlay (Apple Music, Spotify, podcasts …) played smoothly, with
  a Now Playing screen (cover art, title, artist, album, progress); play/pause, next and
  previous from the projector remote when the sender allows it. Music does not bring the app to
  the front
- English, Polish, German, French, Spanish, Italian and Dutch: follows the system language, or
  choose one under Settings → Language (Android 13 and newer)

## Status

| Milestone | State |
|---|---|
| M0 – toolchain, project scaffold | done |
| M1 – native core, projector visible on Apple devices | done, verified on the projector |
| M2 – mirroring with sound | picture and sound confirmed from an iPhone; rotation, reconnects and lip-sync not yet checked |
| M3 – settings UI | renaming, on/off, language choice and restart after an update verified on the projector |
| v2 phase 1 – picture settings, lip-sync, stats overlay, diagnostics | picture settings, the lip-sync row and diagnostics verified on the projector; tested from an iPhone and reported working |
| v2 phase 2 – AirPlay code, question before connecting, known devices | switches and screens verified on the projector; tested from an iPhone and reported working. The code used to vanish 5 s after the device closed its connection, which an iPhone does while its user types; fixed, and an iPhone has since paired with the code 14 s after it appeared |
| v2 phase 3 – music streaming | playback with cover, track details and progress confirmed from an iPhone; the Now Playing layout was fixed afterwards and checked on the projector with sample data |
| Release build and own artwork | signed with the release key and installed on the projector, where an iPhone paired with the code and mirrored; icon, banner and notification icon checked there as Android draws them. The question about appearing on top was checked with the permission pretended missing; the code being on by default was not checked on a fresh install |

Also not yet verified on the projector: starting at boot (needs a projector restart), opening
automatically when mirroring starts, and the stop-mirroring dialog.

The translations were written together with the code and have not been reviewed by native
speakers.

Tested on an XGIMI MoGo 2 Pro (model XK10T, Android 14, 32-bit userspace, hardware decoder
`OMX.MS.AVC.Decoder`).

## Install on an Android TV

Download `ProjectAIR-<version>-release.apk` from the
[releases page](https://github.com/KonradSwierczynski/projectair/releases) and install it in one
of these ways. Android asks once whether the app doing the installing may install unknown apps;
allow it (Settings → Apps → Security & restrictions on most TVs; the place differs between
makers).

- **Downloader app.** Install *Downloader* from the Play Store on the TV, enter the APK's address
  and install it when the download finishes.
- **USB stick.** Copy the APK onto a stick, plug it into the TV and open it with a file manager.
- **From a computer** with `adb` (see *Installing on the projector* below for turning on USB
  debugging):

  ```bash
  adb connect <tv-ip>:5555
  adb install ProjectAIR-<version>-release.apk
  ```

Then open ProjectAIR once. It asks to be allowed to appear on top of other apps and leads to
the system setting for it (see below). Updates install over the old version and keep its
settings. A build that was signed with a different
key (a debug build made on another computer, for example) must be uninstalled first; that
clears its settings and paired devices.

## Opening automatically when mirroring starts

Android only lets a background service open a screen for apps that may appear on top of
others. Mirroring, the AirPlay code and the question before a device connects all depend on
it, unless the app is already open. Android has no dialog for this permission, so while it is
missing and one of those settings is on, the app explains it when it is opened and leads to
the system screen; *Not now* holds until the app is opened afresh. The same screen is under
Settings → *Allow appearing on top* in the app. If a projector has no such system screen,
grant it from a computer instead:

```bash
adb shell appops set com.projectair.tv SYSTEM_ALERT_WINDOW allow
```

## Limits

- DRM-protected video (Netflix, Apple TV+, Disney+ …) cannot be mirrored.
- No AirPlay 2 multi-room audio.
- The protocol is reverse engineered; an iOS update can break it until UxPlay catches up.

## Building

Requirements: JDK 17 or newer, the Android SDK with platform `android-37.0`, build-tools `37.0.0`,
NDK `27.0.12077973` and CMake `3.22.1`, plus `make`, `perl`, `python3` and `patch` on the host
(OpenSSL is built from source on the first build, which takes a few minutes).

```bash
git clone --recurse-submodules git@github.com:KonradSwierczynski/projectair.git
cd projectair
echo "sdk.dir=/path/to/android/sdk" > local.properties
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/ProjectAIR-<version>-debug.apk`.

## Building a release

Release APKs are signed with a key that is kept outside the repository. It was made once with

```bash
keytool -genkeypair -keystore ~/projectair-release.jks -alias projectair \
    -keyalg RSA -keysize 4096 -validity 10000
```

Keep a copy of it somewhere safe: an update signed with another key does not install over the
released app.

1. Copy `keystore.properties.example` to `keystore.properties` and fill in the password. Git
   ignores that file. On a build server the environment variables named in the example can be
   used instead.
2. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
3. Build and check the signature:

   ```bash
   ./gradlew assembleRelease
   apksigner verify --print-certs app/build/outputs/apk/release/ProjectAIR-<version>-release.apk
   ```

   `apksigner` is in the SDK's `build-tools/<version>/`. The certificate it prints must be the
   release key's. Without `keystore.properties` the build still succeeds, but writes
   `ProjectAIR-<version>-release-unsigned.apk` and says why; that file cannot be installed.
4. Tag the commit `v<version>` and attach the APK to a GitHub release:
   `gh release create v<version> app/build/outputs/apk/release/ProjectAIR-<version>-release.apk`.

When the key is configured, debug builds are signed with it as well, so a debug build installs
over a released one on the development projector. Debug APKs are never published.

## Installing on the projector

1. On the projector: Settings → System → About → press *Android TV OS build* seven times,
   then enable *USB debugging* under Developer options.
2. Find the projector's IP address under Settings → Network & Internet.
3. From the computer:

```bash
adb connect <projector-ip>:5555
adb install -r app/build/outputs/apk/debug/ProjectAIR-*-debug.apk
adb logcat -s ProjectAIR
```

## Layout

```
app/src/main/cpp/            native code
  third_party/               UxPlay, libplist, openssl-cmake, alac (git submodules)
  patches/                   fixes applied to a copy of UxPlay's lib/ at build time
  dnssd_android.c            builds the service records UxPlay normally registers itself
  raop_callbacks.c           UxPlay callbacks → Kotlin
  native_bridge.c            JNI entry points
  alac_wrapper.cpp, alac_jni.c  Apple's ALAC decoder for music → Kotlin
app/src/main/kotlin/com/projectair/tv/
  core/                      JNI bridge and event interface
  service/                   foreground service, server controller, state model
  discovery/                 network announcement (NsdManager)
  diagnostics/               log ring buffer and diagnostics report
  media/                     video decoder and audio player
  data/                      settings and device identity
  ui/                        Compose for TV screens
app/src/main/res/values-*/   translations
```

## Licence

GPL-3.0, as required by UxPlay. See [LICENSE](LICENSE) and [THIRD_PARTY.md](THIRD_PARTY.md).

"AirPlay" is a trademark of Apple Inc. This project is not affiliated with or endorsed by Apple.
