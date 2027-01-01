# TorrShelf

A lightweight Android TV client for an existing [TorrServer](https://github.com/YouROK/TorrServer) (MatriX API).
It shows your TorrServer library as a poster shelf, groups duplicate torrents of the same title, and hands
playback to the video player you already use (Vimu, MX Player, VLC…).

TorrShelf hosts, indexes and distributes no content. Out of the box it only displays what you have already added
to your own TorrServer. A catalogue and a release search are optional and need your own accounts and services.

The interface is in Russian for now. This document quotes the on-screen labels as they appear, with a translation
where it helps.

## Contents

- [How it works](#how-it-works)
- [What you need](#what-you-need)
- [Install](#install)
- [First start: connect to TorrServer](#first-start-connect-to-torrserver)
- [Using the app with the remote](#using-the-app-with-the-remote)
- [How the library is built](#how-the-library-is-built)
- [Playback](#playback)
- [Optional: download to disk with qBittorrent](#optional-download-to-disk-with-qbittorrent)
- [Optional: play from disk with Jellyfin](#optional-play-from-disk-with-jellyfin)
- [Optional: catalogue and search](#optional-catalogue-and-search)
- [Updates](#updates)
- [Offline mode and server status](#offline-mode-and-server-status)
- [Privacy and security](#privacy-and-security)
- [Pros and cons](#pros-and-cons)
- [Troubleshooting](#troubleshooting)
- [Build](#build)
- [Releases (maintainers)](#releases-maintainers)

## How it works

```
                 ┌──────────────────────── your network ────────────────────────┐
                 │                                                               │
  ┌──────────┐   │  list, files, watched marks   ┌─────────────┐   BitTorrent    │
  │ TorrShelf│───┼──────────────────────────────▶│ TorrServer  │◀──────────────▶ peers
  │ (TV)     │   │                               └──────┬──────┘                 │
  └────┬─────┘   │                                      │ HTTP stream           │
       │ intent  │                                      ▼                        │
       ▼         │                               ┌─────────────┐                 │
  ┌──────────┐   │◀──────────── video ───────────│ the player  │                 │
  │  Vimu /  │───┼──────────────────────────────▶│ reads the   │                 │
  │  player  │   │                               │ stream URL  │                 │
  └──────────┘   │                               └─────────────┘                 │
                 │  optional:  qBittorrent (download to disk)                    │
                 │             Jellyfin    (play the downloaded file)            │
                 └───────────────────────────────────────────────────────────────┘
```

1. TorrShelf asks TorrServer for its torrent list (`POST /torrents`, action `list`).
2. It groups the torrents into films and series, and shows them as posters. Posters, backdrops, descriptions and
   ratings come from the TMDB metadata that Lampa stores with each torrent. Images are loaded from `image.tmdb.org`.
3. When you open a version, TorrServer activates the torrent and returns its files (`GET /stream?…&stat`).
4. When you pick a file, TorrShelf builds a stream URL (`/stream/<name>?link=<hash>&index=<n>&play`) and opens it
   in the external player. TorrShelf has no player of its own: the player reads the video straight from TorrServer,
   and TorrServer downloads the needed pieces from peers while you watch.
5. Watched marks are stored in TorrServer (`/viewed`), so every client that uses the same server sees them.

TorrShelf never deletes torrents on TorrServer. It adds one only when you pick a release found by the optional search.

## What you need

| | Required | Notes |
|---|---|---|
| Android TV / Google TV / Android box | yes | Android 7.0+ (API 24). Works with a D-pad remote only. |
| TorrServer MatriX | yes | On the same TV, on a PC, NAS or home server in the same network. Tested with MatriX.150. |
| A video player | yes | [Vimu](https://play.google.com/store/apps/details?id=net.gtvbox.videoplayer) is used first when installed. Otherwise Android asks which player to use (MX Player, VLC, Kodi…). |
| A way to add torrents to TorrServer | yes | TorrServer's own web page, Lampa, any other client, or the optional search below. |
| TMDB API key | no | Only for the catalogue (new films, filters, film pages). Free, from themoviedb.org. |
| Jackett | no | Only for searching releases. With your own indexers. |
| qBittorrent with WebUI | no | Only for "download to disk". |
| Jellyfin with Quick Connect enabled | no | Only for "play from disk". |

## Install

1. Download `TorrShelf-x.y.z.apk` from [Releases](https://github.com/qipkiller/torrshelf/releases).
2. Install it in any of these ways:
   - over ADB from a computer: `adb connect <tv-ip>:5555`, then `adb install -r TorrShelf-x.y.z.apk`;
   - with a file manager on the TV (copy the APK to a USB stick or download it with a browser);
   - with "Send files to TV" or a similar app.
3. The app appears in the launcher as **TorrShelf**.

Later updates are installed from inside the app, see [Updates](#updates).

## First start: connect to TorrServer

On first start the app opens the **TorrServer** screen and starts a search by itself.

### Automatic search

- It checks this TV (`127.0.0.1`), then every address of the local /24 network (for example `192.168.1.1–254`),
  on the port in the **Порт** (port) field. The default is `8090`, which is TorrServer's default.
- A host counts as TorrServer when `GET /echo` answers with a short version string such as `MatriX.150`.
- Found servers appear in the list as they answer:
  - green dot: ready, OK connects;
  - amber dot, "нужен логин и пароль" (login and password required): OK copies the address into the manual form below,
    so you only type the login and password.
- If your TorrServer uses another port, type it into **Порт** and press **Искать** (search). The button
  `8090` next to it resets the port.

The search only covers /24 networks of this TV. If TorrServer is in another subnet or behind a VPN, use the manual form.

### Manual connection

Section **Вручную** (manual):

| Field | What to enter |
|---|---|
| **IP-адрес** | The server's IP or host name. It is prefilled with this TV's network, such as `192.168.1.`, so usually you only type the last number. If you type `192.168.1.5:8091`, the port moves to the port field by itself. |
| **Порт** | TorrServer's port, `8090` by default. |
| **Логин (если есть)** / **Пароль** | Only if TorrServer runs with basic auth (`--httpauth`). Leave empty otherwise. |

Press **Подключить** (connect). The app checks `/echo` and saves the server. If the server asks for a password,
the form says so.

How text fields work on a TV: a field is a button while idle, and the D-pad moves between fields without opening
the keyboard. Press OK to edit: the keyboard opens with the cursor at the end. **Done** or **Back** finishes editing.

### Several servers

Every server you connect to is saved in **Сохранённые** (saved), with its live status. OK switches to it.
A long press on OK deletes it from the list. The library of each server is cached separately.

To come back to this screen later, open the side menu (◀ from the posters) and choose the server item at the
bottom, or press OK on the status pill in the top right corner of the home screen.

### TorrServer on the same TV

If TorrServer runs as an app on this TV (TorrServe, `ru.yourok.torrserve`), the search finds it as
**Этот телевизор** (this TV). When the server is down, the error screen has a **Запустить TorrServe** button that starts it.

## Using the app with the remote

Everything works with the D-pad: arrows, OK, Back. Hints for the current screen are shown at the bottom.

### Home screen

- Rows: **Недавние** (recently added, 15 titles), **Сериалы** (series), **Фильмы** (films). Empty rows are hidden.
- The header shows the backdrop, name, year and rating of the focused poster.
- Poster badges:
  - `×N` (amber): N versions (torrents) of this title;
  - `💾`: the title is on disk (finished qBittorrent download or found in Jellyfin). Only shown when one of them is set up.
- Top right: the server status pill, and an amber **⬆ Обновление x.y.z** pill when an update exists.
- OK opens the film page. Back from a film page returns to the same poster in the same row.

### Side menu

Press ◀ on the first poster of a row to open it. Items:

| Item | What it does |
|---|---|
| 🏠 Главная / 📺 Сериалы / 🎬 Фильмы | Home rows, or a grid with all series or all films. |
| ⬆ Обновление | Only when a newer version exists. |
| ⬇ Загрузки | Only when qBittorrent is connected. All qBittorrent torrents with progress. |
| ⚙ qBittorrent · Jellyfin | Setup of the optional integrations. The second line says what is connected. |
| Server (bottom) | The current server with its status; opens the TorrServer screen. |

### Film page

The poster in the middle, the neighbour films of the same row on the sides, versions in a list.

| Key | Action |
|---|---|
| ▲ ▼ | Choose a version (when there are several). Versions are sorted from the best picture down. |
| OK | Film: play. Series: open the episode list. |
| ◀ ▶ | Previous / next film of the same row (`3 из 15` in the hint). |
| ▲ to the button | **⬇ Скачать на диск** (download to disk), only when qBittorrent is connected. |
| Back | Back to the list. |

Each version shows quality tags: `4K` / `1080p` / `720p`, `HDR` or `DV`, `Remux` / `WEB-DL` / `BDRip` / `Rip`,
season range, and size. With qBittorrent connected, a version that is downloading or downloaded shows `⬇ 37%`,
`⏸ 37%`, `💾 на диске` or `⚠ ошибка`.

### Episode list

Opens for series, and for any version with more than one video file.

- Each row: `Сезон 1 · Серия 2` (parsed from `S01E02`, `1-002.`, `серия 5`, `episode 5`), the file name, size.
- `✓` green: watched; `▶` amber: not yet. A bar at the top shows `5 из 10` watched.
- Focus starts on the first unwatched episode.
- OK marks the episode as watched on the server and starts it.

A version with a single video file does not show this list: it starts playing at once and is marked as watched.

## How the library is built

### Grouping

Torrents become one poster when they are the same title:

1. Same TMDB id. Lampa stores the TMDB movie / series data in the torrent, so this is exact.
2. Torrents without TMDB data (added from TorrServer's page or other clients) are attached to a TMDB group when
   one of their names and the year match. Names are taken from the release title: the `A / B / C` part before `(`
   or `[`, with season words dropped, compared case-insensitively with `ё` = `е` and punctuation ignored. The year
   may differ by one. If more than one group matches, the torrent is not attached.
3. Otherwise, torrents are grouped by the normalised first name of the title.

Groups are sorted by the most recently added torrent. Versions inside a group are sorted by quality rank:
4K > 1080p > 720p > unknown, then Remux > WEB-DL > BDRip; equal ranks put the smaller file first.

### Series or film

A group is a series when any of these is true: TorrServer category `tv`, TMDB data for a series
(`first_air_date`, `number_of_seasons`), or `сезон` / `серии` / `S01` in a title.

### Posters and descriptions

Posters, backdrops, overview and rating come from the TMDB data inside the torrent (Lampa adds it). A torrent added
without Lampa shows its own `poster` field if TorrServer has one, and no backdrop, description or rating.
Without a TMDB key TorrShelf queries no metadata service itself.

## Playback

- The player is Vimu when installed (`net.gtvbox.videoplayer`), with the title and file name passed to it.
  Otherwise Android shows its chooser, and you can pick any player and make it the default.
- The stream goes straight from TorrServer to the player. TorrShelf is not in the video path, so it adds no
  delay and does not re-encode anything.
- Resume positions are kept by the player, not by TorrShelf or TorrServer.
- **4K, HDR, Dolby Vision**: TorrShelf passes the original file. Whether it plays depends on the player, the TV's
  decoder (HEVC, AV1, DV profile), the network and how fast TorrServer gets the pieces from peers.
  A 4K Remux needs about 80–100 Mbit/s for the whole chain. If it stutters, try a WEB-DL version of the same title.
- If TorrServer has basic auth, the login and password are put into the stream URL (`http://user:pass@host:port/…`),
  because external players cannot ask for them.
- With Jellyfin connected and the file on disk, the same OK plays the file from Jellyfin instead. See below.

## Optional: download to disk with qBittorrent

Use this when TorrServer streams too slowly for a release (for example a big 4K Remux), or to keep a film.
qBittorrent downloads the same torrent (same infohash) to your server's disk.

### Setup

Side menu → **⚙ qBittorrent · Jellyfin** → section qBittorrent.

1. Enter the host where qBittorrent runs (prefilled with the TorrServer host) and the WebUI port.
2. If the WebUI asks for a login, fill in **Логин (если есть)** and **Пароль**. If you whitelisted your network in
   qBittorrent (Options → WebUI → "Bypass authentication for clients in whitelisted IP subnets"), leave them empty.
3. **Подключить** (connect) checks `/api/v2/app/version`. **Найти порт** (find port) tries the entered port and then
   8080, 8081, 8082, 9090 on that host.
4. Optional: choose categories. **Фильмы → …** and **Сериалы → …** cycle through your qBittorrent categories with OK.
   A category decides the download folder. "папка по умолчанию" means qBittorrent's default folder.

qBittorrent requirements: WebUI enabled, reachable from the TV. TorrShelf sends `Referer` and `Origin` headers, so
the default CSRF protection works. DHT should be on, because the torrent is added by magnet link (infohash only).

**Отключить** (disconnect) removes the settings. Downloads stay in qBittorrent.

### Downloading

1. On a film page, press ▲ to **⬇ Скачать на диск**.
2. If there are several versions, pick one. Versions that are already in qBittorrent show their state.
3. The confirmation shows the folder (category), size and free space on the qBittorrent disk.
   If less than 10 GB would stay free after the download, the download is blocked.
4. **⬇ Скачать** adds `magnet:?xt=urn:btih:<hash>` with the tag `torrshelf`, so you can find TV downloads in qBittorrent.

### Downloads screen

Side menu → **⬇ Загрузки**: all torrents in qBittorrent (not only those from the TV), newest first, refreshed every 2 seconds.
Each row shows state, `done of total`, speed, time left, quality and a progress bar. The header shows the total
speed and free space.

OK on a row opens a panel:

| Button | Action |
|---|---|
| ▶ Смотреть | Opens the film / episodes (TorrShelf library torrents). For a finished torrent from elsewhere, plays its first video through Jellyfin when Jellyfin has it. |
| ⏸ Пауза / ▶ Продолжить | Pause or resume (qBittorrent 5 `stop` / `start`, older versions `pause` / `resume`). |
| 🗑 Удалить | Asks again: **Только из списка** (remove from qBittorrent, keep files) or **🗑 С файлами** (delete files too). |

TorrShelf never pauses or deletes anything on its own. TorrServer torrents are never deleted.

## Optional: play from disk with Jellyfin

When a file is on disk and Jellyfin has it in a library, playing from Jellyfin is faster and more reliable than
streaming the torrent: no peers, no buffering.

### Setup

Side menu → **⚙ qBittorrent · Jellyfin** → section Jellyfin.

1. **Найти** (find) looks for Jellyfin with its LAN discovery (UDP broadcast on port 7359) and on the entered
   address (port 8096 by default). Or type the address and port yourself.
2. **Войти через Quick Connect** (log in with Quick Connect) shows a code in large digits.
3. On a phone or in a browser, open Jellyfin → your profile → **Quick Connect**, enter the code and approve.
   The TV waits up to 5 minutes.
4. After approval the status shows the server, user name and version.

Quick Connect must be enabled on the server (Dashboard → General → "Enable Quick Connect"). Password login is not
supported, so the password is never typed on the TV.

### How a file is matched

When you press OK on a film or episode:

1. TorrShelf looks up the torrent's file name in the Jellyfin library (movies, series, episodes, with paths).
   Mount paths differ between setups, so only the file name is compared. When several items have the same name
   (`01.mkv` in many series), the parent folders decide. Still ambiguous = no match.
2. Single-file films are also matched by TMDB id.
3. Match: the player gets `/Videos/<id>/stream?static=true&api_key=…` (the original file, no transcoding), and a
   toast says "С диска (Jellyfin)".
4. No match: it plays from TorrServer as before. If qBittorrent says the download is finished but Jellyfin does not
   have the file, a toast says that the download folder is probably not in a Jellyfin library.

The library index is cached for one minute. Right after a download finishes, it is refreshed once more before
falling back to the torrent.

### qBittorrent + Jellyfin together

The usual setup: qBittorrent downloads into a folder, and that folder is part of a Jellyfin library
(for example qBittorrent category `movies` → `/data/movies`, Jellyfin library "Films" → `/data/movies`).
Make sure Jellyfin scans the folder (real-time monitoring or a scheduled scan). Then:

download from the film page → wait for `💾 на диске` → OK on the same film plays it from disk.

Each integration also works alone: Jellyfin alone plays anything your Jellyfin already has; qBittorrent alone only downloads.

## Optional: catalogue and search

Side menu → **⚙ Подключения**. Both parts are independent and can be removed there.

- **TMDB** (your API key): the home screen shows new releases, the **Фильмы** / **Сериалы** sections get a catalogue with
  filters (genre, year, country, rating, sort) next to your own shelf, and every title has a page with its cast and
  similar titles.
- **Jackett** (address and API key): releases are searched in the indexers you set up. On a film page **Смотреть** takes
  the best release (seeded, Russian audio first, then your preferred quality, 4K HDR or 1080p), adds it to TorrServer and
  plays it; **Все раздачи** lists them all with filters.
  Cinema copies (`CAMRip`, `TS`, `TC`, read from the release title) get a red badge, go to the bottom of the list and are
  never picked by **Смотреть**.

The catalogue uses the TMDB API but is not endorsed or certified by TMDB.

## Updates

- The app checks GitHub Releases (`api.github.com/repos/qipkiller/torrshelf/releases/latest`) on start, at most every
  6 hours, and on demand from **TorrServer screen → Приложение → Проверить обновления**.
- When a newer version exists, an amber **⬆ Обновление x.y.z** pill appears on the home screen and in the side menu.
  It shows what's new, downloads the APK with a progress bar and opens the system installer.
- The first time, Android asks to allow "install unknown apps" for TorrShelf. Turn the switch on and come back with
  Back. On some TVs with a second user profile (Xiaomi) the app is listed twice; turn on both entries.
- Updates only work between builds signed with the same key. A build you made yourself with the debug key cannot
  update a release build, and the other way round: uninstall first.

## Offline mode and server status

- The last library of each server is saved on the TV. On start it is shown at once, then replaced by the live list.
- If the server is down, the home screen still shows the saved list with a red "Нет связи с сервером — показан
  сохранённый список" (no connection, showing the saved list). Playback needs the server, of course.
- The status pill pings `/echo` every 15 seconds: green with version and latency, amber when a password is needed,
  red with the reason when the server is down. When the server comes back, the library reloads by itself.
- If there is no saved list and no server, the error screen offers **Повторить** (retry), **Выбрать сервер** (choose server)
  and, for a local TorrServe app, **Запустить TorrServe**.

## Privacy and security

- **Network calls**: your TorrServer; `image.tmdb.org` for posters; `api.github.com` and GitHub's download CDN for
  updates; your qBittorrent, Jellyfin and Jackett if you set them up; `api.themoviedb.org`
  if you enter a TMDB key. Nothing else. No analytics, no ads, no accounts.
- **Stored on the TV** (app-private settings): server addresses, TorrServer and qBittorrent logins and passwords,
  the Jellyfin access token, the library cache. Passwords are stored as plain text in app storage, like most TV apps
  do; uninstalling the app removes them.
- **Plain HTTP**: TorrServer, qBittorrent and Jellyfin are usually plain HTTP in a home network, so the app allows
  cleartext traffic. Do not expose these services to the internet without HTTPS.
- **Basic auth in the stream URL**: the player receives the TorrServer login and password inside the URL. A player
  that logs or shares URLs could reveal them.
- **Jellyfin**: the token belongs to the Quick Connect session for this device ("TorrShelf / Android TV"). You can
  revoke it in Jellyfin → Dashboard → Devices.

## Pros and cons

### Pros

- **Small and fast**: about 2 MB, starts instantly from the saved library, no web view, no heavy framework.
- **Made for the remote**: every screen works with arrows, OK and Back; focus returns to where you were.
- **Clean library**: duplicates of the same film become one poster with versions sorted by quality.
- **Uses your player**: Vimu, MX Player, VLC or Kodi with all their codecs, audio track and subtitle handling.
  4K, HDR and DV play as well as your player and TV can play them.
- **Shared watched marks**: stored in TorrServer, so they match other clients of the same server.
- **Finds the server by itself**, also on the same TV; several servers can be saved.
- **Works offline** with the saved library; shows clearly when the server is down.
- **Optional extras that stay out of the way**: qBittorrent downloads and Jellyfin playback appear only when set up.
- **Safe by design**: never deletes TorrServer torrents; qBittorrent deletion only on an explicit, confirmed action.
- **Self-updating** from GitHub Releases. Open source (MIT), no tracking.

### Cons and limits

- **Not a standalone app**: you need a running TorrServer and an external player. Searching needs your own
  Jackett.
- **Metadata depends on Lampa**: torrents added without Lampa have no TMDB data, so they may have no poster,
  backdrop, description or rating, and grouping relies on name matching, which can occasionally miss or merge wrong.
- **Resume position is per player and per device**: TorrShelf does not sync playback position, only watched marks.
- **Opening a single-file film starts it at once** and marks it watched, even if you only wanted to look.
- **Torrent streaming limits**: start can take tens of seconds without peers; big 4K releases may stutter if peers are slow.
  The qBittorrent + Jellyfin path is the workaround.
- **Discovery only in /24 networks** of the TV, only HTTP, only basic auth.
- **Jellyfin login is Quick Connect only**, and matching is by file name, so renamed files are not found.
- **Russian interface only** for now.
- **Early stage**: tested on one Xiaomi Mi TV (Android 11) with TorrServer MatriX.150. Unit tests cover release ranking only.

## Troubleshooting

| Problem | What to check |
|---|---|
| Search finds nothing | TorrServer is running; the port is right (`8090` by default); the TV and the server are in the same /24 network. Try the manual form. Check `http://<server>:8090/echo` in a browser. |
| "нужен пароль" | TorrServer runs with basic auth. Enter login and password in the manual form. |
| "это не TorrServer" | Something else answers on that port (a web page). Check the port. |
| Empty library | TorrServer has no torrents. Add them on its web page or with Lampa. |
| No posters | The torrent was added without Lampa (no TMDB data), or the TV cannot reach `image.tmdb.org`. |
| "Подключаюсь к раздаче…" for a long time | TorrServer is looking for peers. With no peers it ends with "Видеофайлы не найдены (нет пиров?)". |
| "Нет плеера" | No app can open video. Install Vimu or another player. |
| A different player opens than expected | Vimu is preferred when installed. Otherwise clear the default in Android settings → Apps → the player → Open by default. |
| 4K stutters | Try a WEB-DL version, check the TV's network (wired is better), or download it with qBittorrent first. |
| qBittorrent: "просит логин и пароль" | The WebUI needs a login, or the whitelist does not include the TV's subnet. |
| qBittorrent: download added but stuck at 0% | DHT is off in qBittorrent, or no peers. The torrent is added by infohash only. |
| "Jellyfin пока не видит скачанный файл" | The download folder is not in a Jellyfin library, or Jellyfin has not scanned it yet. Scan the library. |
| Quick Connect code is not accepted | Quick Connect is disabled on the server, or the code expired (5 minutes). Press the login button again. |
| Update downloads but does not install | Allow "install unknown apps" for TorrShelf (both entries if listed twice). A self-built debug APK cannot be updated by a release: uninstall it first. |
| New name or icon not shown after an update | Some launchers cache icons. Restart the TV. |

## Build

Requirements: JDK 17, Android SDK (platform 35, build-tools 35). `local.properties` (not committed) holds `sdk.dir`.

```sh
export JAVA_HOME=/path/to/jdk-17          # e.g. $(brew --prefix openjdk@17)
./gradlew assembleRelease                  # minified release build
adb install -r app/build/outputs/apk/release/app-release.apk
```

Without the release key, the build is signed with the debug key. Such a build cannot update a released install.
`VERSION_NAME=x.y.z ./gradlew assembleRelease` builds a specific version name locally.

The launcher banner and icon are PNGs drawn by `tools/banner.swift` (macOS, CoreGraphics). Its header lists the
commands that regenerate every density.

Architecture notes, the TV UI rules and the TorrServer / qBittorrent / Jellyfin API details are in
[AGENTS.md](AGENTS.md).

## Releases (maintainers)

1. Bump `appVersion` in `gradle.properties`.
2. Push a tag `vX.Y.Z`. The `build` workflow signs the APK with the release key and publishes a GitHub Release with
   `TorrShelf-X.Y.Z.apk`. Release notes are made from commit subjects.
3. Installed apps see the update on their next check.

`versionCode` is derived from the tag (`X*10000 + Y*100 + Z`).

These repository secrets are required: `KEYSTORE_BASE64` (the base64 of the `.jks`), `KEYSTORE_PASSWORD`,
`KEY_ALIAS`, `KEY_PASSWORD`. Without them the tag build fails, so it never publishes a debug-signed release.
Locally, the release key is read from `~/.android-keys/torrshelf-local.properties`
(`TS_KEYSTORE`, `TS_KEYSTORE_PASSWORD`, `TS_KEY_ALIAS`, `TS_KEY_PASSWORD`).

Never change the signing key: installed apps can only update to an APK signed with the same key.

## License

MIT
