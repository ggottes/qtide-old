# Qtide — Qobuz, Tidal and Deezer in Mochy

Three [Mochy](https://realidkroo.github.io/Mochy-Music/wiki/) modules that play songs from your own
accounts. Each service is its own zip with its own switch and its own sign-in, so you take only the
ones you need.

| zip | module | signing in | what you get |
| --- | --- | --- | --- |
| `qtide-pool.mochyymodule.zip` | **Qtide Pool** | a Qtide server link ([`server/`](server)) | your own Tidal/Qobuz through that server; the phone never holds a key |
| `qtide-tidal.mochyymodule.zip` | **Qtide Tidal** | **Sign in** → link.tidal.com (or a pasted refresh token) | FLAC 16/44.1 and, where the master allows, **hi-res up to 24-bit** (as DASH); AAC 320 / 96 on the High chip |
| `qtide-qobuz.mochyymodule.zip` | **Qtide Qobuz** | **Sign in** → qobuz.com login, copy the token it shows into the field | FLAC 16/44.1, up to 24/192 on Studio accounts; CDN links, so downloads work |
| `qtide-deezer.mochyymodule.zip` | **Qtide Deezer** | **Sign in** with Deezer email and password (or a pasted `arl`) | **FLAC** on a HiFi account, MP3 320 otherwise — the file is decrypted in the module |

Install any combination. Mochy asks players in the order you drag them on the modules page, so put
whichever you trust first; a module below YouTube Music is only asked after YouTube has nothing.
Quality is a chip on each module's page, and it is a ceiling with a floor: **Hi-Res** falls to CD
when the track has no hi-res master, **High** falls to AAC 96. The label on the player always says
what actually played.

> This is a third-party module. It is not made or supported by Mochy's author.

## Install

1. Take the zips you want from the newest release (`…-debug.mochyymodule.zip` for a debug Mochy).
2. Send it to the phone.
3. Mochy → settings → modules → **add a module** → **add from a file** → pick the zip → **add**.
4. Open each module's page and tap **Sign in** (see [docs/TOKENS.md](docs/TOKENS.md)). Mochy turns
   the module on by itself once the account is in.
5. On the modules page, drag them above YouTube Music so they are asked first.

A debug build of Mochy only accepts a zip signed with the **debug** key, a release build one signed
with the **release** key. Take the zips that match your app: `qtide-<service>-debug.mochyymodule.zip`
or `qtide-<service>.mochyymodule.zip`.

## Tokens

Each module has one field:

| field | where it comes from |
| --- | --- |
| **Tidal refresh token** | sign in at tidal.com, or reuse one from streamrip/tiddl. The module renews its access token itself. |
| **Qobuz user token** | the Qtide sign-in page logs in on Qobuz's own page and shows the token to copy; paste it into the field (if Qobuz's login page asks for a 1024-pixel-wide screen in Mochy, do it in your phone's own browser). |
| **Qobuz app id and secret** (optional, Qobuz module) | `appId:secret` if you have your own pair; left empty the fixed built-in pair is used. |
| **Deezer ARL** | **Sign in** with your Deezer email and password fills it; or paste `arl` from deezer.com → developer tools → Application → Cookies. |

Tokens live on the phone only, in that module's own storage; nothing is sent anywhere else.

## How a song is played

```
play → search the services in order (first artist + title, matched by recording)
     → Tidal / Qobuz: a signed link to the file
     → Tidal hi-res: a DASH manifest (2 KB) handed over as a data: uri;
                     the player fetches its segments as it plays
     → Deezer: the file is downloaded, de-striped (Blowfish-CBC), saved, and played as one file
```

## Building

### The quick way (no Gradle daemon)

```sh
./build.sh              # -> build/qtide-<service>-debug.mochyymodule.zip (debug key)
RELEASE=1 KEYSTORE=… KS_PASS=… KEY_ALIAS=… ./build.sh
                        # -> build/qtide-<service>.mochyymodule.zip        (your release key)
```

`build.sh` compiles with the Kotlin compiler, dexes with `d8`, packs with `aapt2`, signs with
`apksigner` and zips the manifest next to the apk. `toolchain.sh` points at the jars; override
`ANDROID_SDK` if your SDK is not at `/c/Android/Sdk`.

### The ordinary way (Gradle, Android Studio)

`./gradlew build` compiles the same sources into a jar. It is a **JVM** project, not an Android app:
the apk is a thin shell around the jar's classes, and `build.sh` makes that shell. Docs:
[build](docs/BUILD.md) · [module format](docs/MODULE.md) · [signing](docs/SIGNING.md).

## Layout

```
api/                      mochy's own module api + bridge, copied in (see api/README.md)
module/src/com/qtide/
├── QtideTidal.kt         the Tidal module: its token field, its quality chips
├── QtideQobuz.kt         the Qobuz module
├── QtideDeezer.kt        the Deezer module
├── Sources.kt            the song flow they share: search, match, open, hand over
├── Tidal.kt              session, search, stream (link + hi-res DASH)
├── Qobuz.kt              session (fixed app pair or given), search, signed stream
├── Deezer.kt             ARL session, search, licence stream
├── Blowfish.kt           Deezer's striped files are decrypted with this
├── Ladder.kt             one quality chip's steps, best first
├── SignIn.kt             what the sign-in browser's headers become
├── QtidePool.kt          the pool module: asks a Qtide server, holds no keys
├── AccountLabel.kt       the one line on the page: who is signed in, on what plan
├── Art.kt                the icon and banner, as links mochy can load
└── Json.kt               a small json reader/writer: no dependencies but kotlin
assets/                    icons/icon-<service>.png (512²) and banner/banner.png (1200×600)
server/                    the pool: Next.js on Vercel, see server/README.md
tools/AndroidManifest.xml  the apk's shell; build.sh swaps the entry class into it
build.sh, toolchain.sh     one zip per service
```

Each zip carries the same classes and differs only in the entry class its manifest names, so a
fix to the shared code reaches all three at once.

## Limits

- **Tidal hi-res** is DASH. Mochy's player takes it; the module's **test button** plays without
  labelling the item as DASH, so it can report `Play` as failed for that tier while real playback
  works. Pick Lossless if you want the test to be green. On a track Tidal has no hi-res master for,
  Hi-Res plays in CD and says so.
- **Dolby Atmos** is not reachable through the public Tidal api: the atmos row answers with the
  stereo rendition on every quality and parameter we tried (2026-11-20).
- **Deezer** streams FLAC on a HiFi account and MP3 otherwise, and never plays Deezer's 30-second
  preview: an account that can't be given a full file (Free has no streaming) gets a line saying
  which call refused. The file is decrypted here — a 5-minute FLAC is about 39 MB and takes under a
  second to unwind.
- **Signing in to Deezer** runs through `connect.deezer.com`'s own login endpoints, with the fixed
  web-login app pair built into the module (nothing scraped from the player). Deezer's newer
  account.deezer.com login sits behind a browser challenge that can't be solved from a module, so
  the Qtide page takes the email and password and the module does that sign-in call itself.
- **The icon and banner are links**, served from this repo through jsDelivr. Mochy asks a code
  module for its pictures once, before it can give it a folder, so a file path can't work; a link
  needs nothing from the app. They are cached after the first load.
