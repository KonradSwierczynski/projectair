# ProjectAIR v2 plan

v1 (tag `v1`) mirrors an iPhone, iPad or Mac to the projector with sound, and has settings for
the device name, AirPlay on/off, start with the projector, open on mirroring, and language.
v2 adds control over who may connect, control over the picture and sound, insight into what
the receiver is doing, and music streaming.

## Features

| # | Feature | What the user gets |
|---|---|---|
| 1 | Picture settings | Resolution (auto / 1080p / 720p), frame rate (30 / 60), fit or fill the screen |
| 2 | Lip-sync adjustment | Shift picture against sound, adjustable while watching (for Bluetooth speakers) |
| 3 | Stats overlay | OK during mirroring shows codec, resolution, fps, bitrate, dropped frames |
| 4 | Diagnostics screen | Device and decoder facts, recent log, save a report file |
| 5 | PIN protection | A 4-digit code on the projector the first time a device connects |
| 6 | Ask before connecting | Allow / always allow / block prompt for unknown devices, and a list of known devices |
| 7 | Music streaming | Audio-only AirPlay (Apple Music, Spotify …) with a Now Playing screen and remote control |

**Left out: H.265.** UxPlay's README (`-h265`) states that senders only use H.265 when a
resolution above 1080p is requested. The projector is 1080p, so it would mean receiving 4K and
scaling it down: more load, no gain.

## Phases

Each phase is built, unit-tested and committed on branch `v2` before the next starts, and is
then checked on the projector.

### Phase 1 — picture, lip-sync, stats, diagnostics (features 1–4)

No protocol risk; everything is on the app side.

- **Server configuration.** Name is no longer the only thing that requires a restart. Introduce
  one value (`ServerConfig`: name, width, height, max fps, later PIN mode) that
  `ServerController.start()` takes. A different config restarts the server; while a device is
  connected the restart waits until it has left (this exists today for the name as
  `pendingName` — generalise it, and keep `ServerState.pendingDeviceName` working).
- **Picture settings.** Resolution and frame rate go to `NativeBridge.nativeSetDisplay` before
  start (today hard-wired in `ServerController.displayMode()` and `MAX_FPS`). "Auto" keeps the
  current behaviour: panel size capped at 1920×1080. Fit / fill is a layout choice in
  `MirrorScreen` and applies immediately.
- **Lip-sync.** One signed value in milliseconds: positive delays the picture (sound arrives
  late), negative delays the sound. Implement as a delay line in front of each decoder
  (`VideoDecoder.submit`, `AudioPlayer.submit`), adjustable while a stream is running.
- **Stats overlay.** OK (DPAD_CENTER) during mirroring toggles a panel over the picture. While
  it shows, left / right change the lip-sync value in 25 ms steps — it has to be adjustable
  while watching, and the settings screen is not reachable during mirroring. Needs per-second
  rates (fps, bitrate) in `StreamInfo`; today only running totals are published.
- **Diagnostics.** Settings → Diagnostics: versions, Android version, model, ABI, decoder names
  in use, network, port, device ID, permission states, and the most recent log lines. Keep a
  ring buffer of app events plus UxPlay's log lines (forward them from the native
  `log_callback` through a new `AirPlayEvents.onLog`; leave out the two-second `/feedback`
  lines). "Save report" writes a text file to the app's external files directory and shows the
  path.

### Phase 2 — PIN and device approval (features 5–6)

- **Patching UxPlay.** PIN pairing in v1.73.7 rejects valid proofs. The fix is small
  (`raop_handler_pairsetup_pin` in `lib/raop_handlers.h`: accept `client_proof_len <=
  sizeof(proof)` and copy `client_proof_len` bytes; see patch `0008` in
  jqssun/android-airplay-server). Do not edit the submodule. Add `app/src/main/cpp/patches/`
  and have CMake build UxPlay from a patched copy in the build directory, so the submodule
  stays clean.
- **PIN.** Setting "Require a PIN", off by default. When on: `dnssd_init(..., pin_pw = 1)` and
  `raop_set_plist(raop, "pin", …)` as `uxplay.cpp` does, and the PIN from the `display_pin`
  callback is shown large on the projector until pairing finishes, the connection closes, or a
  timeout. Devices that paired are remembered (`register_client` / `check_register` callbacks,
  currently stubs in `raop_callbacks.c`) so they are not asked again. Read how `uxplay.cpp`
  uses `-pin` and `-reg` before designing this.
- **Ask before connecting.** Setting, off by default. `onClientRequest` already returns
  allow / deny. For an unknown device show a prompt (allow once, always allow, block) and hold
  the callback until answered or a timeout, then deny. Check UxPlay's `httpd.c` first: if one
  thread serves all connections, holding the callback stalls the whole server, so keep the
  timeout short and say so in the report.
- **Known devices.** Persist device ID, name, model, trusted / blocked, last seen. Settings →
  Devices lists them and lets the user forget or unblock one. Blocked devices are refused
  without a prompt.
- **Showing the prompt and the PIN.** Both must be visible when another app is on screen.
  Reuse the mechanism in `AirPlayService.openMirrorScreen()` (needs the appear-on-top
  permission). If the app cannot come to the front, refuse the connection rather than leave
  the sender waiting, and make the settings rows say that the permission is needed.

### Phase 3 — music streaming (feature 7)

- **Decoding.** Audio-only sessions arrive as ALAC (`ct = 2`, 352 samples per frame, 44.1 kHz
  stereo); Android has no guaranteed ALAC decoder. Add Apple's open-source decoder
  (github.com/macosforge/alac, Apache-2.0) as a submodule and decode in native code. Also
  handle AAC-LC (`ct = 4`) through `MediaCodec`. `AudioPlayer` currently ignores everything
  but AAC-ELD.
- **Buffering.** Music does not need to track a picture: prefer smooth playback over low
  latency (today's player drops the oldest frames to stay close to the video).
- **State.** New phase for "a device is playing audio only", with title, artist, album, cover
  art, position and duration. Metadata arrives as DMAP (`onMetadata`: `minm` title, `asar`
  artist, `asal` album), cover art as image bytes (`onCoverArt`), progress as RTP timestamps at
  44100 per second (`onProgress`: start, current, end).
- **Now Playing screen.** Shown instead of the home screen while music plays and the app is
  open. Music must not pull the app to the front — only mirroring does that.
- **Remote control.** Play / pause, next, previous from the projector remote through DACP: an
  HTTP request to the sender carrying the `Active-Remote` value from `onRemoteControlId`; the
  sender's port is found by browsing `_dacp._tcp`. Best effort — report honestly if it cannot
  be made to work without a device to test against.

## Rules for every phase

- **Languages.** Every text shown to the user is a string resource, present in all seven
  `values*/strings.xml` files (en, pl, de, fr, es, it, nl) with the same placeholders. Add a
  unit test that fails when a key or placeholder is missing in any language.
- **Tests.** Pure logic gets unit tests (DMAP parsing, config comparison, known-device rules,
  rate calculation). `./gradlew testDebugUnitTest assembleDebug` must pass before each commit.
- **TV first.** Everything is operated with a D-pad: every control focusable, a sensible
  initial focus, Back always leads somewhere.
- **Existing behaviour stays.** Defaults must leave v1 behaviour unchanged: no PIN, no prompt,
  auto resolution, 30 fps, fit, no lip-sync shift.
- **Style.** Follow the existing code: Kotlin + Compose for TV, no DI framework, state through
  `StateFlow`, native calls only on the controller's thread, comments that explain why.

## Not verified by building alone

These need the projector and a real Apple device, and are checked after each phase: the PIN
handshake, the approval prompt's timing, ALAC playback, DACP remote control, lip-sync values,
and 60 fps on this hardware.
