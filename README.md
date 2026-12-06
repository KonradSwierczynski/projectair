<img src="docs/images/header.svg" alt="ProjectAIR" width="640">

# ProjectAIR

ProjectAIR turns an Android TV or Google TV device (a TV, a projector or a streaming box) into
an AirPlay receiver. Once it is installed, the device shows up under *Screen Mirroring* and in
the AirPlay speaker list on iPhones, iPads and Macs.

It is built on [UxPlay](https://github.com/FDH2/UxPlay), which handles the AirPlay protocol.
ProjectAIR wraps it in an app made for a TV remote.

## Features

### Mirroring and music

- **Screen mirroring** from an iPhone, iPad or Mac, with sound.
- **Music streaming** from Apple Music, Spotify, podcast apps and other audio apps, with a
  Now Playing screen that shows the cover, title, artist, album and progress.
- **Remote control.** While music plays, play/pause, next and previous work from the TV remote
  when the sending device allows it.
- **Opens by itself.** When mirroring starts, the picture comes to the front from whatever is
  on screen, and the app steps back when mirroring ends. Music plays in the background and does
  not interrupt what you are watching.
- **Always ready.** The receiver starts with the device; the app does not need to be opened.

### Who can connect

- **AirPlay code.** A new device must enter a four-digit code shown on the TV, once. After
  that it is remembered. This is on unless you switch it off. After three wrong codes in a
  row, the next code appears only after a pause, from 30 seconds up to 15 minutes.
- **Ask before connecting** (optional). The TV asks whether a device may connect: allow once,
  always allow, or block.
- **Devices.** A list of the devices that have connected, to forget, block or unblock them.
- **AirPlay on/off.** Off means the device is invisible on the network and nothing runs.

### Picture and sound

- **Resolution:** automatic, 1080p or 720p.
- **Frame rate:** 30 or 60 frames per second.
- **Size on screen:** fit the whole picture, or fill the screen.
- **Lip sync:** an adjustment for sound that arrives late, for example through a Bluetooth
  speaker. It can be changed while watching.
- **While mirroring:** OK shows the stream's details (frame rates, bitrate, dropped frames);
  Back asks whether to disconnect the device.

### The app

- **Device name:** the name Apple devices see; a change is announced within seconds.
- **Status screen:** the state, the announced name, the network address and the connected
  device.
- **Diagnostics:** device and decoder details and the recent log, with a report file to save.
- **Languages:** English, Polish, German, French, Spanish, Italian and Dutch. The app follows
  the system language, or you choose one in its settings (Android 13 and newer).

## Install

ProjectAIR needs Android 9 or newer on an ARM device, which covers nearly all TVs, projectors
and streaming boxes.

Download `ProjectAIR-<version>-release.apk` from the
[releases page](https://github.com/KonradSwierczynski/projectair/releases) and install it in
one of these ways. Android asks once whether the app doing the installing may install unknown
apps; allow it.

- **Downloader app.** Install *Downloader* from the Play Store on the TV, enter the APK's
  address and install it when the download finishes.
- **USB stick.** Copy the APK onto a stick, plug it into the TV and open it with a file manager.
- **From a computer,** with debugging switched on in the TV's developer options:

  ```bash
  adb connect <tv-ip>:5555
  adb install ProjectAIR-<version>-release.apk
  ```

Updates install over the old version and keep its settings.

## First start

Open ProjectAIR once. It asks to be allowed to appear on top of other apps. Android has no
pop-up for this permission, so the app leads to the system setting: find ProjectAIR there and
switch it on. Without it, mirroring and the AirPlay code only show while the app is open.

If your device has no such setting, grant the permission from a computer instead:

```bash
adb shell appops set com.projectair.tv SYSTEM_ALERT_WINDOW allow
```

## Using it

- **Mirror the screen:** on the iPhone, iPad or Mac open Control Centre, choose
  *Screen Mirroring* and pick the device's name.
- **Play music:** start a song, tap the AirPlay icon in the player and pick the device's name.
- **The first time,** the TV shows a four-digit code. Type it on the Apple device.

## Limits

- DRM-protected video (Netflix, Apple TV+, Disney+ and similar) cannot be mirrored.
- No AirPlay 2 multi-room audio.
- Support for new iOS and macOS versions depends on UxPlay.
- Developed and tested on an XGIMI MoGo 2 Pro projector (Android 14).

## Building from source

Requirements: JDK 17 or newer, the Android SDK with platform `android-37.0`, build-tools
`37.0.0`, NDK `27.0.12077973` and CMake `3.22.1`, plus `make`, `perl`, `python3` and `patch` on
the host. OpenSSL is built from source on the first build, which takes a few minutes.

```bash
git clone --recurse-submodules https://github.com/KonradSwierczynski/projectair.git
cd projectair
echo "sdk.dir=/path/to/android/sdk" > local.properties
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/ProjectAIR-<version>-debug.apk`. Install it
with `adb install -r` and follow the app's log with `adb logcat -s ProjectAIR`.

### Release builds

Release APKs are signed with a key kept outside the repository.

1. Copy `keystore.properties.example` to `keystore.properties` and fill in the key's location
   and password. Git ignores that file.
2. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
3. Build and check the signature:

   ```bash
   ./gradlew assembleRelease
   apksigner verify --print-certs app/build/outputs/apk/release/ProjectAIR-<version>-release.apk
   ```

4. Tag the commit `v<version>` and attach the APK to a GitHub release.
5. For Google Play, build the app bundle with `./gradlew bundleRelease` and upload
   `app/build/outputs/bundle/release/ProjectAIR-<version>-release.aab`. See
   [docs/GOOGLE_PLAY.md](docs/GOOGLE_PLAY.md).

Without `keystore.properties` the build still works, but the release APK is unsigned and cannot
be installed. With it, debug builds are signed with the same key, so they install over a
released version. An app signed with a different key must be uninstalled first, which clears
its settings and paired devices.

### Source layout

```
app/src/main/cpp/            native code
  third_party/               UxPlay, libplist, openssl-cmake, alac (git submodules)
  patches/uxplay/, alac/     fixes applied at build time to copies of UxPlay's lib/ and
                             Apple's ALAC decoder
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
