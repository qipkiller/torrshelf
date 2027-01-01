# AGENTS.md

Guidance for coding agents (Claude Code, Codex, etc.) working on TorrShelf.

## What this is

TorrShelf is an Android TV client for an existing TorrServer (MatriX API). It shows the library as a poster
shelf, groups duplicate torrents of the same title, and launches playback in an external player (Vimu first).
It ships no trackers, search providers or content; optional search goes through the user's own Jackett,
and an optional catalogue comes from TMDB with the user's own API key.
Keep it that way: no built-in trackers or addresses, no wording like "free movies" in code, UI or docs.

## Layout

Single module `app`, package `house.kino`, Kotlin + Jetpack Compose for TV (`androidx.tv:tv-material`), Coil for images.
No DI, no navigation library, no ViewModels: state lives in composables, navigation is a `stack` of `Screen` in `App()`.

| File | Contents |
|---|---|
| `Ts.kt` | TorrServer API client (`object Ts` holds base URL + basic auth), models `Group` / `Version` / `VFile`, grouping (`parseGroups`), quality label parsing, `/viewed`, stream URLs |
| `Net.kt` | `Server` profiles, `Prefs` (SharedPreferences: servers, current, scan port, library cache), `probe()` on `/echo`, LAN scan |
| `Servers.kt` | Server screen (saved servers, LAN search with port, manual IP/port/login), `StatusChip`, TV text `Field` |
| `MainActivity.kt` | `App()` state and navigation, Home rows, Details carousel, Files (episodes), `play()` |
| `Updater.kt`, `UpdateScreen.kt` | GitHub Releases check, APK download, install permission, system installer |
| `Menu.kt` | Side menu (`NavigationDrawer`: sections, server status, update) and the Series / Films poster grid |
| `Qbt.kt` | Optional qBittorrent WebUI client (`QbtClient`: SID login, add by infohash, states, categories, free space), `object Qbt` holds the configured one, `probeQbt` |
| `Jf.kt` | Optional Jellyfin: Quick Connect login, library index (`JfLib.find` by file name, `JfLib.match` by TMDB id or name + year), episodes, images, direct stream URL, UDP discovery, `probeJf` |
| `Downloads.kt` | Downloads screen (all qBittorrent torrents, live progress), `TorrentPanel` (details, watch, pause/resume, delete), `DiskDialog` behind the "⬇ Скачать на диск" button on a film page, `launchPlayer` |
| `Jk.kt`, `Search.kt` | Optional Jackett search; the search screen with its own remote keyboard and voice input |
| `Tmdb.kt` | Optional TMDB v3 client (`object Tmdb`, 6 h disk cache), `Film`, `FilmInfo`, `Filters` |
| `Home.kt`, `Catalog.kt`, `Title.kt` | With a TMDB key: home with a featured banner, film / series catalogue with filters, film page and releases list |
| `Pick.kt` | Release title parsing, filtering and ranking (pure functions, unit tested) |
| `Ui.kt` | Shared parts: focus memory (`Focus`, `Modifier.remembered`), `FilmCard`, `Chip`, `PickPanel`, `PageScroll`, `RAIL` |
| `Extras.kt` | "Загрузка на диск" screen: set up / remove qBittorrent and Jellyfin independently |
| `Style.kt` | Colours, quality `Badge`s, list row colours/borders, `HintBar` / `KeyHint`, `RowTitle` |

## Build and run

Requirements: JDK 17 and Android SDK (platform 35, build-tools 35). `local.properties` (not committed) holds `sdk.dir`.

```sh
export JAVA_HOME=/path/to/jdk-17          # e.g. $(brew --prefix openjdk@17)
./gradlew assembleRelease                  # minified; release key from ~/.android-keys/torrshelf-local.properties, else debug key
adb connect <tv-ip>:5555
adb -s <tv-ip>:5555 install -r app/build/outputs/apk/release/app-release.apk
adb -s <tv-ip>:5555 shell am start -n house.kino/.MainActivity
```

`./gradlew testReleaseUnitTest` runs the tests of `Pick.kt`. Screens are verified on a real TV (or an Android TV emulator) by driving the remote over ADB
and looking at screenshots:

```sh
adb -s <tv> shell input keyevent DPAD_DOWN | DPAD_CENTER | BACK
adb -s <tv> exec-out screencap -p > shot.png
adb -s <tv> logcat -d -b crash            # crashes
```

Before driving the TV, check what is in the foreground (`dumpsys activity activities | grep mResumedActivity`).
If a player is running, someone is watching: do not reinstall or send keys. Remember that opening a
single-file film starts playback and marks it watched on the server.

## TV UI rules (learned the hard way)

- Everything must work with a D-pad only. After any change, walk the screen with arrow keys and Back.
- Text fields: never put a bare `BasicTextField` in the focus path. It eats the arrow keys and pops the keyboard
  on focus. Use `Field` from `Servers.kt`: it is a button while idle, and OK opens edit mode with the cursor at
  the end. Done or Back returns to idle.
- The Android TV keyboard cannot move the cursor into the middle. Prefill what you can (for example the TV's
  subnet `192.168.x.`). Keep IP and port in separate fields. Use the numeric keypad (`KeyboardType.Decimal`)
  for IPs.
- Every screen requests initial focus explicitly (`FocusRequester` + `LaunchedEffect`). Returning to Home
  restores focus to the last opened film (`lastKey`).
- Sizes are in dp for a 960×540 dp screen (1080p TV at density 2). Keep fonts at 10–26 sp and posters about
  108 dp wide on Home.
- Focused items use an amber outline (`rowBorder()`, card `focusedBorder`), not the default white slab.
  Check contrast of focused content (`focusedContentColor`).
- Show remote hints (`HintBar`) on screens with non-obvious keys.
- Screens with the side menu start at `RAIL`; the collapsed menu takes its own 76 dp.
- The TV default scroll keeps focus at 30% of the height and cuts the top of a page. Wrap vertical pages of rows in
  `PageScroll` and their rows in `SideScroll`.
- `ModalNavigationDrawer` loses focus on ▶ (content under the menu is not found): keep `NavigationDrawer`.
- `Surface` can miss focus requested as a screen opens and stay unhighlighted: `Chip` colours follow `onFocusChanged`.
- Focus growth: `Chip` 1.04, list rows 1.0 (`rowScale()`), so nothing is clipped or leaves its column.

## TorrServer API notes

- `GET /echo` returns the version (`MatriX.150`). It is used for discovery and the status chip. A 401 means
  basic auth is required.
- `POST /torrents {"action":"list"}` returns the library. `data` is a JSON string. Torrents added from Lampa
  carry `movie` (TMDB id, title/name, poster_path, backdrop_path, overview, vote_average). Group by TMDB id,
  else by the normalised first title.
- `GET /stream?link=<hash>&stat` activates a torrent and returns `file_stats`. It can take tens of seconds
  with no peers.
- `POST /viewed {"action":"list"|"set","hash":..,"file_index":..}` holds watched marks shared by all clients.
- Stream URL: `/stream/<file name>?link=<hash>&index=<id>&play`. External players cannot ask for a password,
  so basic auth goes into the URL (`http://user:pass@host:port`).
- The app only uses list / get / add / stat / viewed (add: only a search result the user picked). It must not delete TorrServer torrents.

## qBittorrent / Jellyfin (optional)

Rule: both integrations are optional and independent, and the app is public. Never assume the author's setup
(hosts, ports, categories, folder layout, Docker mounts). With nothing configured, the app must look and behave
as without them: no badges, no long-press hint.

- Link between a TorrServer version and a qBittorrent download is the infohash (same hash in both, compare lower-case).
- Download = `POST /api/v2/torrents/add` with `magnet:?xt=urn:btih:<hash>` (peers via DHT), tag `torrshelf`,
  category only if the user picked one. Login is optional (WebUI may whitelist the subnet); send `Referer`/`Origin`
  for CSRF. Free-space guard: keep 10 GB after the download. Pause / resume (`stop`/`start` on qBittorrent 5, `pause`/`resume`
  before) and delete only from an explicit action on the downloads panel; delete asks again and offers "only from the list"
  or "with files". TorrServer torrents are never deleted.
- Jellyfin login is Quick Connect only (`POST /QuickConnect/Initiate`, poll `/QuickConnect/Connect`,
  `POST /Users/AuthenticateWithQuickConnect`). Header `Authorization: MediaBrowser Client=…, DeviceId=…, Token=…`.
- Matching a file to a Jellyfin item: by file name (mount paths differ per setup), ambiguous names narrowed by
  parent folders; single-file films also by TMDB id. No match = play from TorrServer as before.
- Playback from disk: `/Videos/<id>/stream?static=true&api_key=<token>` to the same external player.
- Film / series level match (`JfLib.match`): TMDB id, else one of the release names (`altNames`) plus year ±1 against
  Jellyfin `Name` / `OriginalTitle` / `ProductionYear`; ambiguous = no match. It drives the 💾 badge and single-file films.
- Home row "На диске" (only with Jellyfin set up): Jellyfin films and series newest first (`DateCreated`), shown as their
  TorrServer group when matched, else as a Jellyfin-only group (key `jf:<id>`, one synthetic version `jf:<id>`). Those
  have no TorrServer torrent: no download button; a film plays straight from disk, a series lists `/Shows/<id>/Episodes`.

## Releases

- Version lives in `gradle.properties` (`appVersion`). CI overrides it from the tag. `versionCode = X*10000 + Y*100 + Z`.
- Releasing means pushing a tag `vX.Y.Z`. `.github/workflows/build.yml` signs with the release key from secrets
  and creates the GitHub Release that the in-app updater reads (`RELEASES_API` in `Updater.kt`).
- Never change the signing key. Installed apps can only update to an APK signed with the same key.

## Conventions

- Strings shown to the user are Russian for now (an `en` locale is planned). Code, comments and commits are in English.
- Small focused commits with imperative subjects. Do not add AI attribution trailers to commits.
- No new dependencies without a reason. The APK is around 1.2 MB and should stay small.
- Do not commit `local.properties`, keystores or real server addresses and credentials.
