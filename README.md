# Nocturne

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

Nocturne is an Android music app: it plays music from YouTube Music, with synced lyrics from several sources, music
recognition, an equaliser, downloads, a widget, a poster maker and listening stats. The app speaks Indonesian and English.

## Where this code comes from

This is a fork of **Auvalys 5.0.0** by **DAPZ.DEV** (https://auvalys.id), released under the GNU General Public License
version 3. The application id, package names, resources and user-facing text have been renamed from Auvalys to Nocturne.
The original work remains the copyright of DAPZ.DEV; see [`NOTICE.md`](NOTICE.md) for the full attribution.

## Licence

This program is free software: you can redistribute it and/or modify it under the terms of the GNU General Public
License version 3, as published by the Free Software Foundation. See [`LICENSE`](LICENSE) for the full text. It comes
with ABSOLUTELY NO WARRANTY.

The third-party libraries, fonts, icons and models inside the app keep their own licences. They are listed in
[`NOTICE.md`](NOTICE.md) and in `app/licenses/` (the build writes the same list into the APK, shown in the app under
Tentang > Lisensi sumber terbuka).

## Building

You need a JDK 17 or newer (5.0.0 was built with JDK 21) and the Android SDK with the platform for API 37.

1. Tell Gradle where the Android SDK is: set `ANDROID_HOME`, or create `local.properties` in this folder with
   `sdk.dir=/path/to/Android/Sdk`.
2. Build a debug APK:
   - Linux / macOS: `./gradlew :app:assembleDebug`
   - Windows: `gradlew.bat :app:assembleDebug`
3. The APK is in `app/build/outputs/apk/debug/`. A debug build has the application id `com.nocturne.music.preview`, so it
   installs next to the release app instead of replacing it.

Every build checks the licences of all libraries (`app.cash.licensee`) and writes the in-app notices; it fails when a
component has no licence entry in `app/licenses/components.json`.

### Optional build properties

These are read from `~/.gradle/gradle.properties` or `-P...` on the command line. None of them is in this repository and
none is needed for a debug build.

| Property | What it does | Without it |
|---|---|---|
| `nocturneReleaseStoreFile`, `nocturneReleaseKeyAlias`, `nocturneReleaseStorePassword` | the release signing key (PKCS12) | the release build is not signed |

`gradle.properties` holds the public preview build counter. No upstream API key, OAuth client id or sealed-string
configuration is needed.

## The upstream server

The upstream app talks to a separate server run by DAPZ.DEV (Akun, Dengar Bersama, Titik Temu, chat, shared playlists,
update checks, crash reports and the Hi-Fi streaming API). That server is closed, is not part of this release and is not
covered by this licence.

This fork removes the features that depend on that service: upstream accounts/cloud backup, public profiles,
Dengar Bersama/chat, Titik Temu, hosted playlist sharing, the Hi-Fi API, automatic updates and crash uploads.
Their routes, background jobs, deep links and the sealed-string gate have also been removed. Crash details can still
be shared manually through Android's share sheet. APK updates are installed manually from GitHub Actions artifacts.

YouTube Music account login, local backups, PC sync, ordinary playlist sharing, Spotify integration and local audio
features remain. The app still contacts independent services such as YouTube, Spotify, Wikidata and lyrics providers;
removing the upstream backend does not make streaming an offline feature.

## Credits

Upstream, without which this fork would not exist:

- **Auvalys** by **DAPZ.DEV** (GPL-3.0, https://auvalys.id): the base of this repository.
- **Metrolist** (GPL-3.0, https://github.com/MetrolistGroup/Metrolist): some translations and constant values that came
  into Auvalys through the old Auralys app.
- **SongRec** (GPL-3.0, https://github.com/marin-m/SongRec): the audio fingerprint method used by music recognition.
- **yt-dlp** (Unlicense): reference for YouTube client names and versions.
- AndroidX (Jetpack Compose, Media3, CameraX, Room, DataStore), Kotlin and kotlinx, OkHttp and Okio, Coil, ZXing,
  Backdrop and Shapes by Kyant0, MaterialKolor, Concentus, Kuromoji with the IPADIC dictionary, ONNX Runtime, the MODNet
  portrait matting model, the Real-ESRGAN super-resolution model, Lucide icons, Ionicons, Material Icons and 17 fonts
  from Google Fonts (SIL Open Font License). Details, versions and licence texts: [`NOTICE.md`](NOTICE.md) and
  `app/licenses/`.

## Trademarks

"Nocturne" is the name of this fork. "Auvalys", the Auvalys logo and the DAPZ.DEV marks belong to DAPZ.DEV; the GPL-3.0
licence covers the code, not those marks. This fork is a derivative work, not an official Auvalys release, and it must
not present itself as one.

YouTube and YouTube Music are trademarks of Google LLC. Spotify is a trademark of Spotify AB. Apple Music and Shazam are
trademarks of Apple Inc. This app is not affiliated with, sponsored or endorsed by any of them.
