# AGENTS.md

Guidance for coding agents (Claude Code, Codex, etc.) working on TorrShelf.

## What this is

TorrShelf is an Android TV client for an existing TorrServer (MatriX API). It shows the library as a poster
shelf, groups duplicate torrents of the same title, and launches playback in an external player (Vimu first).
It never searches, indexes or distributes content. Keep it that way: no trackers, no search providers,
no wording like "free movies" in code, UI or docs.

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

There are no unit tests yet. Verify on a real TV (or an Android TV emulator) by driving the remote over ADB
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
- The app only uses list / get / add / stat / viewed. It must not delete torrents.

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
