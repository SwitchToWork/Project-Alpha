# PebbleFetch

A downloader for the pages that do not want to be downloaded from: sketchy, ad-filled, tracker-laden
sites whose real file is buried under three pop-unders and a cookie wall.

Paste a link — or share one into PebbleFetch from any app — and it reads the page, drops the ad and
tracker links, and lists the actual files underneath: video, audio, images, HLS streams and plain
files. Tap the one you want; it downloads into `Downloads/PebbleFetch`.

Built on the Pebble design system, the same one Uplixa and PebbleTube are drawn in: the palettes,
the type scale and the components are shared, so PebbleFetch looks like the rest of the family.

## What it does

- **Reads a page once.** The HTML is fetched as a browser would fetch it, then searched for files:
  `<video>`, `<audio>` and `<source>` tags, Open Graph and Twitter cards, every `src`/`href`/`data-*`
  attribute, and the escaped URLs inside the page's own inline scripts.
- **Leaves the adverts out.** Known ad, tracker and analytics hosts, and ad-shaped paths
  (`/ads/`, `pagead`, `prebid`, `popunder`, pixels and beacons) are dropped while the page is read,
  before anything is offered. The page card says how many were ignored.
- **Downloads properly.** Resumable (`Range: bytes=N-`), pausable, cancellable, retryable, up to
  four at once, with a foreground-service notification while anything is moving.
- **Links with spaces in them work.** A file host names the file after the app — `OneUI 9.5 Icons
  v1.1 (Patched).apk` — and the spaces go into the link. Every request URL is percent-encoded before
  it is sent, so a ranged or resumed request on such a link is a request the server can read.
- **Gets through sites that refuse apps.** A request carries a browser's headers and the cookies
  the browser tab already holds; a site that still answers 403/503 (some check the engine, not the
  headers) is asked again through the system WebView, which passes for a real browser.
- **Refreshes an expired link.** A file host signs its links with a token that runs out; when a task
  comes back to a 403/404, the page it was found on is read once more and the task carries on with
  the fresh address.
- **Queue tools.** Search the queue, filter it by All / Active / Done / Failed, and pause or resume
  everything at once.
- **Unpacks zips.** A finished `.zip` is extracted into a folder named after it, beside the archive
  (`Downloads/PebbleFetch/<archive>/…`), with the archive's own folder structure kept. Entries that
  climb out of the folder are skipped.
- **Tries the other address.** When the same file was offered at more than one link on the page, a
  failed download is restarted from the next one instead of stopping at the error.
- **Queue a whole shelf.** Each shelf has a **Get all** pill, and the filter row has **Queue all**.
- **Found files are sorted into shelves.** Video, Streams, Audio, Images, APK, Archives, Documents and
  Other files — each with its own heading and a filter pill at the top of the list, so a page with a
  video, a poster, a thumbnail, an APK and a zip is read at a glance.
- **One-handed.** The Scan field and its buttons sit at the foot of the page, above the nav bar; the
  Browser's address field and its back / forward / reload / go buttons do the same, and the files a
  page holds open in a sheet from the bottom.
- **Wears the phone's own browser string.** The User-Agent is read from the device's WebView at
  start-up, so the app claims the Chrome it really is and the cookie a challenge sets is valid for
  the same string everywhere.
- **A browser tab that takes the adverts out.** A WebView with the same blocklist the scanner uses:
  every ad, tracker and analytics request is answered with an empty reply, so the advert's script
  never runs, and the boxes it would have filled are hidden afterwards by a stylesheet rule set. The
  files the page links to are collected underneath and can be queued straight from there. A page that
  breaks with blocking on has a shield button to turn it off for that visit.
- **Segmented downloads.** A file is split across up to 16 connections when the server answers
  `Range`, each writing its own slice of one preallocated `.part` file; a server that refuses ranges
  falls back to a single stream. Speed ceiling in KB/s, a download window (HH:MM-HH:MM), and a batch
  paste that queues every file link at once.
- **Torrents.** Magnet links go to a libtorrent session (libtorrent4j): metadata from the swarm,
  peers, progress, pause/resume/remove. Files land in
  `Android/data/com.pebblefetch/files/Download/PebbleFetch/Torrents`.
- **Reads known sites from the source.** Where a site has an API of its own, the app asks it instead
  of the page: the file's real address, in two requests, with no countdown, no "please wait" screen
  and no adverts in between. Wired in today: **liteapks.com** (versions list, each link signed with a
  fresh token when the download starts), **github.com** (a repository link answers with its latest
  releases and assets) and **f-droid.org** (a package link answers with every build). Pages that lead
  on through a meta refresh or a script redirect are followed for up to two hops.
- **Handles HLS.** A `.m3u8` playlist is fetched segment by segment into one `.ts` file. Encrypted
  playlists (AES-128 keys) are refused — PebbleFetch does not break DRM.
- **Publishes only finished files.** A download is written to a `.part` file in the app's cache and
  moved into `Downloads/PebbleFetch` through MediaStore when it is complete, so nothing half-written
  ever shows up in the gallery or a file manager.
- **Looks like Pebble.** Twenty palettes (light, dark and true-black variants), an accent override,
  the OneGit Sans type scale, and the same cards, pills, sheets and floating nav bar.

## What it does not do

- It does not sign in to anything, pay for anything, or remove copy protection.
- It downloads only what the page serves to anyone who opens it in a browser.

## Building

Requires JDK 17 and the Android SDK (compile SDK 37, min SDK 26).

```
./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`. The `Build APK` GitHub Actions workflow
does the same on every push and uploads both the debug and the unsigned release APK as artifacts.

## Layout

```
app/src/main/java/com/pebblefetch/
  PebbleFetchApp.kt        wires Prefs, the queue and the service
  MainActivity.kt          one activity; shares and opened links go to LinkInbox
  core/Prefs.kt            settings store (look, fetching rules)
  core/Fmt.kt              sizes, speeds, times, percentages
  net/Http.kt              HttpURLConnection wrapper: UA, timeouts, URL resolving
  net/LinkKind.kt          video / stream / audio / image / file
  net/AdBlock.kt           the ad, tracker and analytics blocklist
  net/Sites.kt             site resolvers: liteapks.com, github.com, f-droid.org
  net/Torrents.kt          BitTorrent over libtorrent4j: magnets, peers, progress
  net/Scanner.kt           reads a page and lists the files it is hiding
  net/Downloads.kt         the queue and the download engine (Range resume, HLS)
  net/Notifier.kt          notifications
  service/FetchService.kt  foreground service that keeps the process alive
  ui/App.kt                root: tabs, nav bar, toasts, About overlay
  ui/screens/              Scan, Browser, Downloads, Settings, About
  ui/theme/                the Pebble palette, type scale and shapes
  ui/pebble/               the Pebble components and icons
```

## Credits

The Pebble design system (palettes, type scale, components, icons) comes from Uplixa and PebbleTube
by the same author. PebbleFetch (C) 2026, GPL-3.0.
