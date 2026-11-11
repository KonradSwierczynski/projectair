# Third-party software

ProjectAIR is built on the following projects.

| Project | Used for | Licence | Source |
|---|---|---|---|
| UxPlay | AirPlay / RAOP protocol library (`lib/`), pinned at v1.73.7 | GPL-3.0 | https://github.com/FDH2/UxPlay |
| playfair (bundled in UxPlay) | FairPlay handshake | GPL-3.0 | https://github.com/FDH2/UxPlay/tree/master/lib/playfair |
| llhttp (bundled in UxPlay) | HTTP parsing | MIT | https://github.com/nodejs/llhttp |
| libplist | Property list encoding | LGPL-2.1 | https://github.com/libimobiledevice/libplist |
| Apple Lossless Audio Codec (ALAC) | Decoding music streamed from Apple devices (decoder only, `codec/`) | Apache-2.0 | https://github.com/macosforge/alac |
| OpenSSL 3.4 | Cryptography (libcrypto) | Apache-2.0 | https://www.openssl.org |
| openssl-cmake | OpenSSL build scripts | MIT | https://github.com/viaduck/openssl-cmake |
| AndroidX, Jetpack Compose, Compose for TV | App framework and UI | Apache-2.0 | https://developer.android.com/jetpack |
| Kotlin, kotlinx.coroutines | Language and concurrency | Apache-2.0 | https://kotlinlang.org |

## Changes to UxPlay and ALAC

The submodules are not edited. The build compiles copies of UxPlay's `lib/` and of the ALAC
`codec/` directory with the patches in `app/src/main/cpp/patches/uxplay/` and
`app/src/main/cpp/patches/alac/` applied; each patch file begins with what it changes and why.

## Acknowledgement

The way UxPlay is embedded in an Android app here — compiling its library with the NDK,
replacing its service discovery with a shim that hands the records to Android's `NsdManager`,
and forwarding its callbacks through JNI — follows
[jqssun/android-airplay-server](https://github.com/jqssun/android-airplay-server) (GPL-3.0).
