# ProjectAIR

An AirPlay receiver for Android TV / Google TV projectors, written for the XGIMI MoGo 2 Pro.
It makes the projector show up under *Screen Mirroring* on iPhones, iPads and Macs.

The AirPlay protocol is handled by [UxPlay](https://github.com/FDH2/UxPlay); ProjectAIR wraps its
library in an Android TV app.

## Status

| Milestone | State |
|---|---|
| M0 – toolchain, project scaffold | done |
| M1 – native core, projector visible on Apple devices | done, verified on the projector |
| M2 – mirroring with sound | picture and sound confirmed from an iPhone; rotation, reconnects and lip-sync not yet checked |
| M3 – settings UI (device name, on/off, start on boot) | not started |

Tested on an XGIMI MoGo 2 Pro (model XK10T, Android 14, 32-bit userspace, hardware decoder
`OMX.MS.AVC.Decoder`).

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

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Installing on the projector

1. On the projector: Settings → System → About → press *Android TV OS build* seven times,
   then enable *USB debugging* under Developer options.
2. Find the projector's IP address under Settings → Network & Internet.
3. From the computer:

```bash
adb connect <projector-ip>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -s ProjectAIR
```

## Layout

```
app/src/main/cpp/            native code
  third_party/               UxPlay, libplist, openssl-cmake (git submodules)
  dnssd_android.c            builds the service records UxPlay normally registers itself
  raop_callbacks.c           UxPlay callbacks → Kotlin
  native_bridge.c            JNI entry points
app/src/main/kotlin/com/projectair/tv/
  core/                      JNI bridge and event interface
  service/                   foreground service, server controller, state model
  discovery/                 network announcement (NsdManager)
  data/                      settings and device identity
  ui/                        Compose for TV screens
```

## Licence

GPL-3.0, as required by UxPlay. See [LICENSE](LICENSE) and [THIRD_PARTY.md](THIRD_PARTY.md).

"AirPlay" is a trademark of Apple Inc. This project is not affiliated with or endorsed by Apple.
