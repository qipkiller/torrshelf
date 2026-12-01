# TorrShelf

A lightweight Android TV client for an existing [TorrServer](https://github.com/YouROK/TorrServer) (MatriX API).
It shows your TorrServer library as a poster shelf, groups duplicate torrents of the same title, and hands
playback to the video player you already use (Vimu, MX Player, VLC…).

TorrShelf does not search, index or distribute any content. It only displays what you have already added
to your own TorrServer.

## Features

- **Grouping**: torrents of the same film or series (same TMDB id, or same title) become one poster with
  an `×N` badge; inside, versions are listed with quality tags (4K / HDR / DV / 1080p / Remux / WEB-DL, size).
- **Shelf UI for the remote**: rows "Recent", "Series", "Films"; on a film page ◀ ▶ walk through the row,
  the neighbours are visible on the sides; key hints at the bottom.
- **Episodes**: season / episode labels, watched marks and progress from TorrServer's `/viewed`, focus on the
  next unwatched episode.
- **External player**: Vimu if installed, otherwise the system chooser. Resume positions stay with the player.
- **Server discovery**: on first start it checks this TV (`127.0.0.1`) and scans the local /24 network on the
  chosen port (default `8090`); manual entry with separate IP / port fields and optional basic auth.
- **Status**: a pill in the corner shows the server, version and latency, re-checked every 15 s.
- **Offline start**: the last library is cached and shown immediately; a banner says when the server is down.
- **Download to disk (optional)**: if you run qBittorrent, connect it in **⬇ Загрузка на диск** (address, port,
  WebUI login if it asks for one, optional categories for films and series). On a film page, **⬇ Скачать на диск**
  sends the chosen version (same torrent, by infohash) to qBittorrent; the button and the version show `⬇ 37%`,
  then `💾 на диске`. **Загрузки** in the side menu lists all qBittorrent torrents with speed, time left, seeds and
  folder; OK opens a panel to watch, pause / resume or delete (from the list only, or with files).
- **Play from disk (optional)**: connect Jellyfin there too (login with Quick Connect: a code you approve in any
  Jellyfin client). When Jellyfin has the file, OK plays it from Jellyfin (direct stream, no transcoding) in the
  same player instead of the torrent. Works with or without qBittorrent; for downloads to show up, the download
  folder has to be part of a Jellyfin library.

## Install and updates

Download `TorrShelf-x.y.z.apk` from [Releases](https://github.com/qipkiller/torrshelf/releases) and install it
(for example with `adb install`, or with a file manager on the TV).

The app checks GitHub Releases on start (at most every 6 hours) and from **TorrServer → Приложение →
Проверить обновления**. When a newer version exists, an amber "⬆ Обновление" pill appears on the home screen;
it downloads the APK and opens the system installer. The first time, Android asks you to allow
"install unknown apps" for TorrShelf.

## Releases (maintainers)

Push a tag `vX.Y.Z`. The `build` workflow signs the APK with the release key and publishes a GitHub Release.
`versionCode` is derived from the tag (`X*10000 + Y*100 + Z`).

These repository secrets are required: `KEYSTORE_BASE64` (the base64 of the `.jks`), `KEYSTORE_PASSWORD`,
`KEY_ALIAS`, `KEY_PASSWORD`. Without them the tag build fails, so it never publishes a debug-signed release.
Locally, the release key is read from `~/.android-keys/torrshelf-local.properties`
(`TS_KEYSTORE`, `TS_KEYSTORE_PASSWORD`, `TS_KEY_ALIAS`, `TS_KEY_PASSWORD`).

## Build

Requirements: JDK 17, Android SDK (platform 35, build-tools 35).

```sh
export JAVA_HOME=/path/to/jdk-17
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Without the release key, the build is signed with the debug key. Such a build cannot update a released install.

## Status

Early. Tested on a Xiaomi Mi TV (Android 11) with TorrServer MatriX.150.

## License

MIT
