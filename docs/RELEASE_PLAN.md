# ProjectAIR release plan

Goal: a signed APK that can be downloaded from the GitHub repository and installed on any
Android TV, carrying artwork of its own. Until now the project only produced debug builds for
one projector, and its icon and banner are Apple's AirPlay symbol (a screen with a triangle
rising into it), which must not ship.

The work is in three parts. Parts 1 and 2 are code and artwork; part 3 needs the owner (the
signing password, the projector, and the decision to publish).

## Part 1 — signed release build

**Where the key comes from.** The signing key was made with `keytool` and lives outside the
repository (`~/projectair-release.jks`, alias `projectair`). The build learns about it from a
file `keystore.properties` in the repository root, which git ignores:

```properties
storeFile=~/projectair-release.jks
storePassword=…
keyAlias=projectair
keyPassword=…
```

- `storeFile` may start with `~/`. `keyAlias` defaults to `projectair`; `keyPassword` defaults
  to `storePassword` (keytool writes PKCS12 stores, where the two are the same).
- Each value can also come from an environment variable (`PROJECTAIR_KEYSTORE`,
  `PROJECTAIR_KEYSTORE_PASSWORD`, `PROJECTAIR_KEY_ALIAS`, `PROJECTAIR_KEY_PASSWORD`), for a
  build server later. The file wins.
- `keystore.properties.example` is committed and explains the fields; `keystore.properties`
  goes into `.gitignore`.

**Build behaviour.**

| | key configured | no key |
|---|---|---|
| `assembleRelease` | APK signed with the release key | unsigned APK and one clear line saying why |
| `assembleDebug` | signed with the release key too | Android's debug key, as today |

- Building must never fail just because the key is missing: anyone must be able to build the
  project from source.
- Debug builds use the release key when it is there, so that a debug build installs over a
  released build on the development projector without uninstalling. This is a deliberate
  choice for a one-developer project; debug APKs are never published.
- The release build is not minified. The native library looks Kotlin methods up by name
  (`raop_callbacks.c`), so shrinking would need keep rules for little gain.
- The APK is named `ProjectAIR-<versionName>-release.apk`.
- `./gradlew assembleRelease` runs lint's release checks. Fix what they report; disable a
  check only with a comment that says why it does not apply.

**README.** Two new sections: *Install on an Android TV* for users (download the APK from the
releases page; the Downloader app or a USB stick; allowing an app to install unknown apps;
`adb install` as the alternative) and *Building a release* for maintainers (the key file, the
build command, checking the signature with `apksigner verify --print-certs`, version and tag).

## Part 2 — icon, banner and notification icon

**What must go.** `drawable/ic_launcher_foreground.xml`, `drawable/banner.xml` and
`drawable/ic_notification.xml` all draw a screen with a triangle rising into its lower edge.

**What the new artwork must not resemble.** Apple's AirPlay symbols (a screen with a triangle
below; rings with a triangle below), the Google Cast symbol (a screen with arcs in its corner),
or any other product's logo. No Apple-style wordmark.

**Concept: the beam.** A projector seen from the side, reduced to three things: a lens (a
dot), light travelling through the air (two or three separate bands that widen away from the
lens), and the screen the light lands on (a straight upright bar). The straight bar is what
separates it from the sideways Wi-Fi fan. White on the brand blue (`#3DA9FC`); the app's dark
background colour is `#0B1016`. Variations of this idea are welcome if they look better when
rendered; the constraints above are not negotiable.

**Files.**

| File | What |
|---|---|
| `res/drawable/ic_launcher_foreground.xml` | adaptive icon foreground, 108 × 108 viewport, everything inside the centred circle of diameter 66 (Google TV shows icons as circles) |
| `res/drawable/ic_launcher_monochrome.xml` | the same glyph in one colour, for themed icons |
| `res/mipmap-anydpi-v26/ic_launcher.xml` | background, foreground, monochrome |
| `res/drawable/banner.xml` | TV launcher banner, 320 × 180: glyph and the word "ProjectAIR" |
| `res/drawable/ic_notification.xml` | 24 × 24, white only, the glyph simplified |
| `docs/images/icon.svg`, `docs/images/banner.svg` | SVG twins with the same path data, shown at the top of the README |

- Everything is a vector drawable, so it stays sharp on 4K panels. Vector drawables have no
  text, filters or masks; strokes with round caps and gradients are available.
- The wordmark is drawn as paths made for this banner (single-line letterforms built from
  strokes), not outlines taken from a font, so no font licence is involved. It must be easy to
  read from across a room at the size a launcher shows it.
- Work by looking: render the SVG twins with ImageMagick, view the PNGs, and iterate. Check
  the icon inside a circle and at 48 px, and the banner at 160 × 90.

## Part 3 — testing and publishing (owner and reviewer, after parts 1 and 2)

1. The owner creates `keystore.properties` with the password.
2. Build the release APK and check its signature.
3. On the projector the debug-signed app must be uninstalled once (this clears its settings
   and paired devices), then the release build is installed, "appear on top" is granted
   again and an iPhone pairs again.
4. Version 2.0.1 (code 3), merge into `main`, tag `v2.0.1`.
5. `gh release create v2.0.1 ProjectAIR-2.0.1-release.apk` with release notes. The repository
   is private for now; the release becomes downloadable for everyone when the owner makes the
   repository public.

## Left out on purpose

An About screen with licence texts, minification, a Play Store listing, automatic builds on
GitHub, and a review of the translations by native speakers.

## Rules

- No change to what the app does. No new user-visible texts are expected; if one is needed it
  goes into all seven `values*/strings.xml` files.
- `./gradlew testDebugUnitTest assembleDebug` must pass before each commit, and
  `./gradlew assembleRelease` at the end.
- Small commits on the `release-build` branch. Nothing is pushed, and the projector is not
  touched, by whoever implements parts 1 and 2.
- Never read, create or print a file that holds the signing password.
