<div align="center">

<img src="assets/branding/icon.png" alt="Meta unofficial nhentai Android client launcher icon" width="96" />

<br />

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/branding/wordmark-on-dark.png" />
  <source media="(prefers-color-scheme: light)" srcset="assets/branding/wordmark-on-light.png" />
  <img src="assets/branding/wordmark-on-light.png" alt="Meta unofficial nhentai Android client wordmark" width="240" />
</picture>

<p>
  <strong>An unofficial nhentai Android client and offline doujinshi reader.</strong><br />
  A community remake of <a href="https://github.com/ILFforever/NClientV3">NClientV3</a> and <a href="https://github.com/Dar9586/NClientV2">NClientV2</a>, rebuilt with Kotlin, Jetpack Compose, Free Pascal 3.2.4, and an optional Android 14+ Scala 3.9 LTS core edition (<code>Celebi</code>) for Android 8 through Android 16+.
</p>

<p>
  <a href="https://github.com/ntlinhkana/meta/releases/latest"><img src="https://img.shields.io/github/v/release/ntlinhkana/meta?style=flat-square&label=Release&color=6D4AFF" alt="Latest Meta Release" /></a>
  <img src="https://img.shields.io/badge/Android-8.0%E2%80%9316%2B%20%7C%20API%2026%E2%80%9336-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0 through 16+ API 26 to 36" />
  <img src="https://img.shields.io/badge/Stack-Kotlin%202.2%20%2B%20Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 2.2 and Jetpack Compose" />
  <img src="https://img.shields.io/badge/Native%20Core-Free%20Pascal%203.2.4%20JNI%20%7C%2016%20KB%20Aligned-2B5B84?style=flat-square" alt="Free Pascal 3.2.4 JNI 16 KB Page Aligned" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-555555?style=flat-square" alt="Apache 2.0 License" /></a>
</p>

<p>
  <a href="#why-meta-exists">Comparison</a> &middot;
  <a href="#search-and-interaction-ergonomics">Search &amp; Gestures</a> &middot;
  <a href="#caching-preloading-and-offline-first-architecture">Caching &amp; Offline</a> &middot;
  <a href="#why-free-pascal-inside-a-kotlin-app">Free Pascal Core</a> &middot;
  <a href="#screenshots">Screenshots</a> &middot;
  <a href="#download-and-drop-in-migration">Migration</a> &middot;
  <a href="#lineage-and-credits">Credits</a>
</p>

</div>

---

## Why Meta Exists

**Meta** (`com.kana.meta`) is a community fork and ground-up remake descending from **NClientV2** ([@Dar9586](https://github.com/Dar9586/NClientV2)), **NClientV3** ([@maxwai](https://github.com/maxwai/NClientV3)), and the **NClientV3** continuation fork by [@ILFforever](https://github.com/ILFforever/NClientV3). It is not an unrelated original app: it preserves exact schema, preference, and download-folder parity with upstream NClientV3 while replacing the entire Android runtime—**0 `.java` files**, **0 XML screen layouts**, and **0 Jsoup HTML scrapers**—with a single-activity Jetpack Compose interface, pure `/api/v2/*` JSON networking, and a lightweight dual-ABI Free Pascal native core.

### Meta vs. Legacy NClientV3

| Area | Meta (Kotlin + Compose + Free Pascal) | Legacy NClientV3 (Java + XML Views) |
| --- | --- | --- |
| **UI, Motion &amp; Theming** | Single-activity Compose shell with Fluent UI, Android 12+ Monet, Editorial Screentone accents, deterministic Motion DSA sub-pixel overlays (reverse pop-in peek menus, center-collapsing 5s Undo pill, symmetric Favorite &amp; Download flying arcs, tactile 3-card Random shuffle, pixel-frozen circular theme reveal, invariant Search FAB anchor, and global `Reduce Motion`); single-frame `Light / Dark / AMOLED` switching, live `TitleType` feed remapping, custom `.ttf` / `.otf` typography, curated launcher `<activity-alias>` icon presets (including leak-proof Calculator disguise with neutral notifications + `FLAG_SECURE`), OS Screen Lock / Biometric credential gating with lock-safe modals and grace periods, and frame-0 `SharedTransitionLayout` cover zoom. | Separate Activity per tab, full `Activity.recreate()` flashes on theme changes, and non-shared navigation transitions. |
| **Search, Discovery &amp; History** | Swipeable 3-page `Online | Offline | Favorites` search with live vertical autocomplete across 86,411 tags and precision-hardened 8-field local libraries, universal `#ID` / `#ID/page` and `nhentai.net/g/<id>/<page>/` direct jumping recorded into Search History, cross-language `Other Versions & Translations` (JP raw, CN, EN, uncensored), 1-RTT concurrent streaming `Related` with prologue-to-finale `Series (Parts 0..N)` detection, removable 0-hit filter chips, chained `"Previous"` return pill, clickable comment codes, and automatic detail-view + monthly-grouped history with RAM-only session Incognito mode. | SQLite `LIKE` substring matching, unquoted manual query syntax, flat ungrouped history, and no cross-language edition or sequel detection. |
| **Caching &amp; Preloading** | 2-hour L1 RAM + dictionary-assisted LZ4 (`MLZ5`) L2 atomic disk JSON cache preserving all 3 title variants with warm-resume persistence, stale-while-offline and Dead-`404` rescue, journal-safe Coil 3 auto-expiring image cache TTL (`2h` default) with inline Storage Folder dropdown and live storage meter, plus a metered-aware 2-tier chapter preloader (`X/N cached` vs `N/N offline`, 3-page cellular detail cap) and clean unified `Jump to Page` pagination. | Repeated network fetches on page turns and sort switches without structured persistent response caching or two-tier chapter prefetching. |
| **Offline Library &amp; Archives** | Versioned binary snapshot (`< 15 ms` startup hydration) + native POSIX `mtime` diff scanner across legacy folders and `.cbz` / `.zip` / `.pdf` archives; dynamic 8-field grouping, Smart Shelves, demand-prioritized (`P..P+5`) HTTP `206` resumable downloads, exact missing-page `Download Missing (N)` repair, `Completed & Largest` `Free Up Space` sheet, and streaming pre-restore backup diff previews. | Full folder rescans on open, folder-only playback restricted mainly to the Downloaded tab, and manual unverified ZIP backups. |
| **Reader &amp; Gestures** | Pure-Compose `1x`–`8x` pinch/double-tap zoom with `24dp` palm-bezel exclusion, narrowed edge tap zones, `35%` swipe snap threshold, and post-scroll tap cooldown; `BitmapRegionDecoder` vertical tile slicing (`<= 2048px`) for sharp tall Webtoon strips, real manga WebP live page color filter preview, non-destructive native border auto-crop, zero-drift 2-up spread &amp; gutter split, left-handed dock mode, `-1`/`+1` + `1/2x`/`1/4x` vertical fine scrubbing, HUD-isolated `Retry Page X`, media-safe volume paging, and accidental back-exit guard. | Legacy PhotoView reader without vertical Webtoon tiling, live page color filters, or gesture-arbitrated page action sheets. |
| **ISP Bypass, Auth &amp; OTA** | Built-in zero-root ISP Bypass (China-safe Onboarding auto-setup, uncensored-first RFC 8484 DoH + 3-way TLS split / multi-fragment loopback desync proxy with VPN coexistence, 1-tap rescue, collapsible `HTTP`/`SOCKS5` custom proxy, and self-healing circuit breaker), zero-config GCRA rate-limit pacing with 45% foreground reserve and stale-while-rate-limited fallback, pure `/api/v2/*` JSON auth with single-flight `401` token rotation, foreground-only Cloudflare challenge guard, offline 2-way favorite sync queue, sticky bottom comment composer with on-demand Turnstile + parallel PoW, native Compose Sign-In/Registration, and an isolated cookie-free OTA updater with `"Later"` dismissal memory (Stable + opt-in rolling Beta). | Required external VPNs, HTML scraping fallbacks, full-page WebView login flows, and manual release downloads. |

---

## Search and Interaction Ergonomics

Meta pairs local native ranking with a live-verified nhentai `/api/v2/search` query compiler. Type naturally with typos, combine field qualifiers and `-` exclusions, or paste a gallery code directly:

```text
# Combine field qualifiers, automatic quoting, and exclusions
a:shumoo ch:"hatsune miku" cat:doujinshi l:english -netorare

# Typo-tolerant matching across 86,411 tags and 8-field offline libraries
miku hatsune re zero fullcolor        -> resolves canonical tags and titles

# Direct gallery ID or page URL jump (works in Search, Comments, Favorites, and Downloaded)
https://nhentai.net/g/177013/12/      -> jumps straight to #177013 at Page 12
```

Supported qualifiers: `a:` (artist), `g:` (group), `p:` (parody), `ch:` (character), `cat:` (category), `l:` (language), and `t:` (tag). When an online query returns zero results, Meta synthesizes a single 1-tap `"Did you mean..."` combined suggestion using its native tag index. On any gallery detail page, **Other Versions &amp; Translations** surfaces verified JP raw, CN, EN, and uncensored editions even across differing titles (with saved offline fallback and signed page deltas), while **Series (Parts 0..N)** and 1-RTT concurrent streaming **Related** feeds link prologues and multi-part sequels directly into the reader's end-of-chapter Continuity Card.

### Gestures and Shortcuts

| Surface | Gesture / Input | Action |
| --- | --- | --- |
| **Feed &amp; Library Cards** | <kbd>Long-press</kbd> any gallery card | Open blurred anchored peek menu (`Continue / Read`, `Save`, `Fav`, `Export (CBZ/ZIP/PDF)`, `Status`, `Find Similar`, `More by Artist`, `Select Multiple`, `Copy`, and contextual 1-tap `Delete / Remove`) |
| **Floating Search FAB** | <kbd>Long-press</kbd> floating Search button | Open equidistant 3-icon Gooey thumb menu (`Filter Tags`, `History`, `Jump #ID` with clipboard auto-prefill) |
| **Bottom Bar &amp; Random** | <kbd>Re-tap</kbd> active tab / <kbd>Long-press</kbd> Random | Smoothly animate active tab to top (re-tap at top to refresh current page in place); long-press Random to open `RandomHistorySheet` |
| **Pagination Bar** | <kbd>Tap</kbd> `…` or active page number | Open clean unified `Jump to Page` sheet with editable stepper and slider |
| **Manga Reader** | <kbd>Long-press</kbd> any page (`24dp` edge palm guard) | Open `ReaderPageActionSheet` (`Page X / N`, offline/online badge) to Save or Share with exact sniffed MIME format |
| **Manga Reader** | <kbd>Drag</kbd> scrubber vertically / `-1` `+1` | Scale scrubber sensitivity down to `1/2x` and `1/4x` for exact page targeting in 500-page tankobon volumes |
| **Manga Reader** | <kbd>Double-tap</kbd> / <kbd>Pinch</kbd> | Smooth `1x`–`8x` spring zoom with boundary-releasing pan handoff to the pager |
| **Manga Reader** | <kbd>Volume Up</kbd> / <kbd>Volume Down</kbd> | Flip previous / next page while automatically yielding to active headphone or background music playback |
| **Detail Tag Chips** | <kbd>Long-press</kbd> any tag chip | Open anchored menu to `Search`, `Exclude (-)`, `Search Offline Library`, or `Copy` raw tag name |
| **Search History** | <kbd>Long-press</kbd> + <kbd>Drag vertically</kbd> | Sweep-select contiguous rows across date headers with edge auto-scroll and batch delete |
| **Chained Searches** | <kbd>Back</kbd> (single swipe) | Return straight from any search result feed to Home without unwinding intermediate searches |

> [!TIP]
> Tapping a Suggested Entity chip on the Search screen executes the search immediately in one tap, while tapping the trailing diagonal arrow on any Recent Search pastes it back into the search box for quick editing.

---

## Caching, Preloading, and Offline-First Architecture

Every gallery open follows a four-stage resolution pipeline designed to eliminate redundant network traffic, keep page turns instantaneous, and protect storage from duplicate image caching:

```mermaid
flowchart LR
    OPEN["Open Gallery or Feed"]
    SNAP["1. LocalLibraryIndex + Binary Snapshot"]
    API["2. MetaApiCache (2h L1 RAM + L2 Disk)"]
    PRE["3. 2-Tier Chapter Preloader (Coil 3)"]
    NET["4. Live nhentai API v2 (OkHttp 5)"]
    RENDER["Instant Compose Render"]

    OPEN -->|"Downloaded or Partial"| SNAP
    SNAP -->|"Local File (0 Net, No Disk Copy)"| RENDER
    OPEN -->|"Online Request"| API
    API -->|"Fresh Hit (0 ms) or Stale Offline"| RENDER
    API -->|"Cache Miss"| NET
    NET -->|"Populate L1 + L2"| API
    RENDER -->|"Gallery Detail Open"| PRE
    PRE -->|"Tier-1 Hot Window then Tier-2 Disk Sweep"| NET
```

- **Instant 600+ Gallery Startup &amp; Multi-Container Playback (`~19 GB` libraries):** A compact versioned binary snapshot (`filesDir/meta_local_library_snapshot.bin`) hydrates `LocalLibraryIndex`, offline card badges, `DownloadedTab` (including dynamic 8-field grouping and Smart Shelves), and local search corpora at Frame 0 (`< 15 ms`) before touching external storage, while `Entries.db` v15 stays untouched. Meta reads and exports legacy NClientV3 folders, `ZipEntry.STORED` `.cbz` / `.zip` comic archives with `ComicInfo.xml`, and `.pdf` documents directly without rewriting `NClientV3/Download/`.
- **Zero Duplicate Local Caching &amp; Dictionary LZ4 Disk Cache:** Downloaded pages load directly from disk with `CachePolicy.DISABLED` on Coil's `640 MiB` disk cache so multi-gigabyte libraries are never duplicated into app cache, while `MetaApiCache` keys entries with zero-allocation 128-bit `WyHash`, compresses L2 JSON payloads natively with 4 KB manga-JSON dictionary LZ4 (`MLZ5` magic framing, maintaining transparent backward read support for `MLZ4` and plain JSON), and rescues upstream `HTTP 404` removals across RAM/disk cache, local folders/archives, and `Entries.db`.
- **Two-Tier Chapter Preloading &amp; Cellular Guard:** Opening Gallery Detail on Wi-Fi immediately warms the first 10 reader pages at highest priority (Tier 1), then sweeps the remaining chapter into Coil's disk cache using a zero-decode `NoOpDiskOnlyDecoder` bounded at `Semaphore(6)` on Wi-Fi and `Semaphore(3)` on Cellular—updating the live `X/N cached` badge (kept distinct from permanent `N/N offline` downloads) without decoding bitmaps onto the heap. On metered cellular data, Detail preloading caps automatically at 3 pages until the Reader opens (or the user opts in via Settings).
- **Built-In Zero-Root ISP Bypass &amp; Self-Healing Network Layer:** Opt-in RFC 8484 DNS-over-HTTPS (`MetaDohDns`) paired with a non-blocking NIO loopback TLS/DPI desync proxy (`MetaDpiBypassManager`) lets Meta bypass SNI/DPI blocks without root, `VpnService`, or external VPN apps. It automatically pauses into direct passthrough whenever an external Android VPN is active and resumes seamlessly on disconnect, offers 1-tap `Enable ISP Bypass` rescue directly on network error banners, and attaches an innermost `DpiCircuitBreakerInterceptor` that silently recovers from mid-session TLS/RST stalls under `Auto`.

---

## Why Free Pascal Inside a Kotlin App?

Meta embeds a custom dual-ABI JNI library (`libmeta_pascal.so`) compiled directly from Free Pascal `3.2.4` (`-O3`, `ld.lld -O2 --icf=safe`) rather than bundling a multi-megabyte C++ STL runtime or absorbing JVM allocation and GC overhead inside tight search, compression, similarity, image-inspection, and filesystem loops. The resulting native binaries are **138.9 KB** (`arm64-v8a`, **16 KB `PT_LOAD` aligned** for Android 15/16+) and **135.5 KB** (`armeabi-v7a`, ARMv7-A + VFPv3-D16), linked cleanly against Android NDK r27c API 26 using Bionic `libc` `malloc`/`free` only—with zero `TEXTREL`, zero banned Seccomp syscalls, zero FPC thread-local storage on JVM threads, automated NDK `<jni.h>` vtable, clang `dirent`/`stat` ABI, and `llvm-nm` zero-FPC-heap/IO/AnsiString/exception symbol checks on every build, plus a 1:1 Kotlin JVM fallback whenever JNI is unavailable.

| Native Capability | Algorithm &amp; Native Implementation | Measured Role in Meta |
| --- | --- | --- |
| **86,411-Tag Fuzzy Autocomplete** | Hybrid `jhawthorn/fzy` DP subsequence scorer + `RapidFuzz` Hyyro `UInt64` bit-parallel OSA + Tiskin seaweed `partial_ratio`, 64-bit distinct-char bitmask prefilter, dynamic Top-K min-heap cutoff, and $O(1)$ open-addressing global-count hash lookup. | **`1.34 ms/query`** average across all 86,411 nhentai tags for live Search autocomplete, Manage Tags filtering, and global-IDF lookup. |
| **8-Field Offline Library Search** | Four isolated corpora (Downloaded, Favorites, Reading History, Random History) indexed across `Title`, `Artist`, `Group`, `Parody`, `Character`, `Category`, `Language`, and `Tag` with interned string pooling and `-` exclusions. | **`1.05 ms/query`** average on 1,200 metadata-heavy galleries across English, Japanese, and pretty titles. |
| **Offline Similarity &amp; Insights** | Global-IDF log-squared cosine similarity with `>45k`/`>90k` mega-tag damping, title-stem sequel detection, and corpus entity histograms (`meta_similarity.pas`, `meta_library_stats.pas`). | Powers sub-millisecond `Series in Your Library`, `Similar in Your Library`, blended Related feeds, and local Reading Insights. |
| **Border Auto-Crop &amp; Gutter Split** | Direct `AndroidBitmap_lockPixels` Sobel gradient projection for non-destructive margin detection and center-band seam energy analysis (`meta_image_crop.pas`) plus zero-decode JPEG/PNG/WebP/GIF header/tail probing (`meta_img_probe.pas`). | Trims scan margins at render time without re-encoding files, splits wide double-page scans cleanly, and drives 1-tap `Verify & Repair`. |
| **Native Dictionary LZ4 Codec** | Unrolled 64-bit hash-table LZ4 compressor (`MLZ5`, 4 KB manga-JSON dictionary) and bounds-checked decompressor (`meta_lz4.pas`). | Shrinks `MetaApiCache` L2 JSON cache payloads on disk while keeping sub-millisecond load latency and `MLZ4` read parity. |
| **Incremental POSIX Library Scanner** | Direct Bionic `libc` `opendir`/`readdir`/`fstatat`/`openat`/`read` root `mtime` fingerprinting and single-pass `d_type == DT_REG` batch folder scanning. | Skips unchanged folders with `0` inner `readdir` and `0` per-page `stat()` calls; streams 48-folder batches on first install. |
| **Native SHA-256 Hashing Core** | Rolled 64-round sliding 16-word SHA-256 message schedule compiled directly for ARM64 and ARMv7-A (`meta_sha256.pas`). | Compact zero-allocation native SHA-256 hashing; interactive Proof-of-Work challenge loops delegate to multi-core `DefaultPoWSolver`. |

---

## Screenshots

### Browsing and Reading

<div align="center">
<table>
  <tr>
    <td align="center" valign="top" width="50%">
      <img src="assets/screenshots/home.png" alt="Meta Home Feed showing theme-aware wordmark, sort chips, and curved bottom bar" width="260" /><br />
      <strong>Home Feed</strong><br />
      <sub>Adaptive wordmark, sort chips, and curved bar</sub>
    </td>
    <td align="center" valign="top" width="50%">
      <img src="assets/screenshots/gallery-detail.png" alt="Meta Gallery Detail showing chapter preload progress badge and tag breakdown" width="260" /><br />
      <strong>Gallery Detail &amp; Preload</strong><br />
      <sub>Screentone Start button and live preload badge</sub>
    </td>
  </tr>
  <tr>
    <td align="center" valign="top" width="50%">
      <img src="assets/screenshots/reader-hud.png" alt="Meta Manga Reader HUD with creator header, reading mode switcher, and RTL scrubber" width="260" /><br />
      <strong>Reader Controls</strong><br />
      <sub>Creator header, mode switcher, and RTL scrubber</sub>
    </td>
    <td align="center" valign="top" width="50%">
      <img src="assets/screenshots/reader-immersive.png" alt="Meta Immersive Manga Reader hiding top and bottom bars on scroll" width="260" /><br />
      <strong>Immersive Reader</strong><br />
      <sub>Auto-hidden chrome keeping only page counter</sub>
    </td>
  </tr>
</table>
</div>

### Search and Offline Library

<div align="center">
<table>
  <tr>
    <td align="center" valign="top" width="50%">
      <img src="assets/screenshots/search.png" alt="Meta Smart Search screen with 1-tap typed entity suggestions and date-grouped history" width="260" /><br />
      <strong>Smart Search &amp; History</strong><br />
      <sub>1-tap entity suggestions and date-grouped history</sub>
    </td>
    <td align="center" valign="top" width="50%">
      <img src="assets/screenshots/advanced-search.png" alt="Meta Advanced Search filters with 7 tri-state tag categories and page or date ranges" width="260" /><br />
      <strong>Advanced Filters</strong><br />
      <sub>Tri-state entity filters plus page/date ranges</sub>
    </td>
  </tr>
  <tr>
    <td align="center" valign="top" width="50%">
      <img src="assets/screenshots/pager.png" alt="Meta floating ergonomic page switcher and jump-to-page modal sheet" width="260" /><br />
      <strong>Ergonomic Pager</strong><br />
      <sub>Floating page capsule with quick jump sheet</sub>
    </td>
    <td align="center" valign="top" width="50%">
      <img src="assets/screenshots/downloaded.png" alt="Meta Offline Downloaded Library loading legacy NClientV3 folders instantly" width="260" /><br />
      <strong>Offline Library</strong><br />
      <sub>Instant snapshot hydration and 8-field search</sub>
    </td>
  </tr>
</table>
</div>

<details>
<summary><strong>More Screenshots: Favorites, Native Sign-In, and Settings</strong></summary>
<br />
<div align="center">
<table>
  <tr>
    <td align="center" valign="top" width="50%">
      <img src="assets/screenshots/favorites.png" alt="Meta Favorites screen with two-way account sync and offline badges" width="260" /><br />
      <strong>Favorites &amp; Sync</strong><br />
      <sub>Two-way account sync and local search</sub>
    </td>
    <td align="center" valign="top" width="50%">
      <img src="assets/screenshots/login.png" alt="Meta native Jetpack Compose Sign-In screen with embedded Turnstile widget" width="260" /><br />
      <strong>Native Sign-In</strong><br />
      <sub>Pure Compose API v2 sign-in with Turnstile</sub>
    </td>
  </tr>
  <tr>
    <td align="center" valign="top" colspan="2">
      <img src="assets/screenshots/settings.png" alt="Meta Settings Hub with Light, Dark, and AMOLED themes and in-app OTA updater" width="260" /><br />
      <strong>Settings Hub</strong><br />
      <sub>Consolidated preferences, AMOLED theme, and OTA</sub>
    </td>
  </tr>
</table>
</div>
</details>

---

## Download and Drop-In Migration

Download the latest signed APK from [GitHub Releases](https://github.com/ntlinhkana/meta/releases/latest).

> [!IMPORTANT]
> Meta preserves **100% bidirectional compatibility** with legacy `com.IlFforever.nclientv3` data—`Entries.db` (v15, 11 tables, `journal_mode=delete`, `PRAGMA foreign_keys=OFF`), `shared_prefs` XML keys, streaming ZIP backups, and multi-gigabyte `NClientV3/Download/` chapters (`001.<ext>..NNN.<ext>`, `.<id>`, `.nomedia`). Existing users can transfer data in either direction without database migrations or re-downloading.

### Release Variants &amp; Channels

| Artifact / Channel | Target Android Versions | Delivery |
| --- | --- | --- |
| **`Meta_<ver>.apk` (`post28`, Base Kotlin + Pascal)** | Android 9–16+ (`API 28–36`, 16 KB aligned, 0 Scala bytes) | Official Stable &amp; Beta OTA via `Settings -> Check for Updates` |
| **`Meta_<ver>_Celebi.apk` (`celebi`, Android 14+ Scala 3.9 LTS)** | Android 14–16+ (`API 34–36`, `:core-scala` + Free Pascal) | Same `com.kana.meta` package ID for drop-in upgrade; flavor-aware OTA keeps Celebi on Celebi |
| **`pre28` APK (Legacy Android 8)** | Android 8.0 / 8.1 (`API 26–27`) | Built from source or CI when Android 8 support is required |
| **Opt-in Beta Channel** | Android 9–16+ (`post28`) &amp; Android 14–16+ (`celebi`) | Enable `Beta Updates` in Settings for signed per-commit `beta-latest` builds |

### Drop-In Storage Paths

| Data Store | Legacy `com.IlFforever.nclientv3` | Meta `com.kana.meta` |
| --- | --- | --- |
| **SQLite Database** | `/data/data/com.IlFforever.nclientv3/databases/Entries.db` | `/data/data/com.kana.meta/databases/Entries.db` |
| **Preferences &amp; History** | `/data/data/.../shared_prefs/{Settings,History,Auth,UserToken,ScrapedTags}.xml` | `/data/data/com.kana.meta/shared_prefs/...` |
| **Downloaded Manga** | `/Android/data/.../files/NClientV3/Download/` (or custom folder) | `/Android/data/com.kana.meta/files/NClientV3/Download/` (or custom folder) |
| **ZIP Backup / Restore** | Built-in ZIP archive export | `Settings -> Backup & Restore` (constant-memory streaming) |

---

<details>
<summary><strong>Repository Layout &amp; Building From Source</strong></summary>

### Repository Structure

```text
meta/
├── app/
│   ├── build.gradle.kts              # Gradle 9.9.4 / AGP 9.5.3 / Kotlin 2.2.10 dual-APK build + strict 0/0 Lint gate
│   ├── proguard-rules.pro            # R8 keep rules for Compose, Coil 3, WorkManager, PascalEngine JNI & Scala 3.9
│   └── src/
│       ├── main/kotlin/com/kana/meta/  # Shared Android UI, data, storage & contracts (Kotlin + Compose)
│       ├── kotlinCore/kotlin/          # Base post28/pre28 pure-Kotlin policy & discovery engines (0 Scala bytes)
│       ├── celebi/kotlin/              # Android 14+ Celebi thin adapters delegating to :core-scala
│       └── main/res/                   # Adaptive + monochrome icons, wordmark vectors, 12 locale translations
├── core-scala/
│   ├── build.gradle.kts              # Pure-JVM Scala 3.9.0 LTS (-release:17, -Werror) module linked only into celebi
│   └── src/main/scala/com/kana/meta/scalacore/ # 4 engines (discovery, query, network, reader) + common opaque types
├── native/pascal/
│   ├── src/                          # Free Pascal 3.2.4 native JNI library sources (14 files, 21 JNI exports)
│   ├── tools/                        # NDK <jni.h> vtable, Bionic dirent/stat ABI, llvm-nm RTL & 16 KB ELF verifiers
│   └── build_android_native.{ps1,sh} # Reproducible dual-ABI Android cross-compilation scripts
├── assets/
│   ├── branding/                     # App icon and light/dark README wordmarks
│   └── screenshots/                  # 11 app screenshots
├── docs/openapi.json                 # nhentai API v2 schema reference
├── data/ & scripts/                  # Bundled 86,411-tag dataset and weekly update scripts
├── .github/                          # Android CI and Dual-APK Stable/Beta OTA release workflows + scripts
├── update.json                       # Flavor-aware in-app OTA manifest (Base + Celebi across stable & beta)
└── CHANGELOG.md                      # Permanent append-only behavioral history
```

### Prerequisites &amp; Commands

- **Required:** JDK 21 (Temurin or equivalent) and Android SDK `compileSdk 36` configured in `local.properties`.
- **Optional (native rebuild):** Free Pascal `3.2.4` and Android NDK `r27c` (`27.2.12479018`). If omitted, Gradle skips native compilation and Meta runs cleanly on its Kotlin JVM fallback.

```bash
# 1. (Optional) Recompile dual-ABI Free Pascal 3.2.4 .so libraries + run NDK ABI & 16 KB ELF checks
bash native/pascal/build_android_native.sh
# Windows PowerShell:
# powershell -ExecutionPolicy Bypass -File native/pascal/build_android_native.ps1

# 2. Build installable Debug APK (post28, Android 9-16+)
./gradlew assemblePost28Debug --no-daemon

# 3. Build R8-minified Release APK (requires keystore.properties or META_KEYSTORE_* env vars)
./gradlew assemblePost28Release --no-daemon

# 4. Run Android Lint verification
./gradlew lintPost28Debug --no-daemon
```

</details>

---

## Lineage and Credits

Meta stands on the shoulders of the open-source NClient community. All credit for the original concept, database format, offline chapter specification, and multi-language translation work belongs to the upstream authors and contributors:

| Project | Maintainer | Role in Meta's Lineage |
| --- | --- | --- |
| **[NClientV2](https://github.com/Dar9586/NClientV2)** | [@Dar9586](https://github.com/Dar9586) | Original project creator; established core client design, `Entries.db`, and offline folder format. |
| **[NClientV3](https://github.com/maxwai/NClientV3)** | [@maxwai](https://github.com/maxwai) | Upstream NClientV3 maintainer; long-term maintenance, SDK upgrades, and translation ecosystem. |
| **[NClientV3 (ILFforever Fork)](https://github.com/ILFforever/NClientV3)** | [@ILFforever](https://github.com/ILFforever) | Direct fork base preserved in git history; two-way favorites sync, profiles, and v2 API groundwork. |
| **[Meta](https://github.com/ntlinhkana/meta)** | [@ntlinhkana](https://github.com/ntlinhkana) | Ground-up Kotlin, Jetpack Compose, Coil 3, and Free Pascal `3.2.4` remake keeping drop-in parity. |

<details>
<summary><strong>Upstream Contributors (NClientV2 &amp; NClientV3)</strong></summary>

### NClientV3 Contributors
- [shirokun20](https://github.com/shirokun20) — initial bug fixes
- [w0x8m](https://github.com/w0x8m) — language picker, Simplified and Traditional Chinese translations
- [ananas7](https://github.com/ananas7) — Arabic translation
- [raymi7066](https://github.com/raymi7066) — Simplified Chinese translation
- Худі Таджик (`tadzikhudi`) — Ukrainian translation
- [PegadaDLancha](https://github.com/PegadaDLancha) — Brazilian Portuguese translation
- Ivan Lost (`dovakin1886`) — Ukrainian translation
- `crorcetn` — Japanese translation
- [Inori333](https://github.com/inori-3333) — initial implementation of the new API
- [Kronos2308](https://github.com/kronos2308) — Spanish translation
- [Locked_Fog](https://github.com/locked-fog) — Simplified Chinese translation
- [zhongshen6](https://github.com/zhongshen6) — bug fixes

### Original NClientV2 Contributors
- [Still34](https://github.com/Still34) — code cleanup and Traditional Chinese translation
- [TacoTheDank](https://github.com/TacoTheDank) — XML and Gradle cleanup
- [hmaltr](https://github.com/hmaltr) — Turkish translation and issue moderation
- [ZerOri](https://github.com/ZerOri) and [linsui](https://github.com/linsui) — Chinese translation
- [herrsunchess](https://github.com/herrsunchess) — German translation
- [eme22](https://github.com/eme22) — Spanish translation
- [velosipedistufa](https://github.com/velosipedistufa) — Russian translation
- [bottomtextboy](https://github.com/bottomtextboy) — Arabic translation
- [MaticBabnik](https://github.com/MaticBabnik) — bug fixes
- [DontPayAttention](https://github.com/DontPayAttention) — French translation
- [kuragehimekurara1](https://github.com/kuragehimekurara1) — Japanese translation
- [chayleaf](https://github.com/chayleaf) — Cloudflare bypass research
- [Atmosphelen](https://github.com/Atmosphelen) — Ukrainian translation

</details>

### Libraries and Algorithmic Credits

| Component | Usage in Meta | License |
| --- | --- | --- |
| **[Jetpack Compose &amp; Material 3](https://developer.android.com/jetpack/compose)** | Declarative UI, shared-element transitions, and Android 12+ Monet theming | Apache 2.0 |
| **[Kotlin Coroutines &amp; Immutable Collections](https://github.com/Kotlin/kotlinx.coroutines)** | Structured concurrency, reactive `StateFlow`, and stable Compose collections | Apache 2.0 |
| **[OkHttp 5](https://github.com/square/okhttp)** | HTTP/2 API, image, auth-refresh, and isolated OTA networking | Apache 2.0 |
| **[PersistentCookieJar](https://github.com/franmontiel/PersistentCookieJar)** | Legacy-compatible cookie persistence | Apache 2.0 |
| **[Coil 3](https://github.com/coil-kt/coil)** | Memory/disk image caching, GIF playback, and `NoOpDiskOnlyDecoder` preloading | Apache 2.0 |
| **[AndroidX WorkManager &amp; Navigation Compose](https://developer.android.com/jetpack/androidx)** | Background downloads/exports/tag scraping and single-activity navigation | Apache 2.0 |
| **[Lottie Compose](https://github.com/airbnb/lottie-android)** | Selective lightweight vector state animations | Apache 2.0 |
| **[Free Pascal 3.2.4](https://www.freepascal.org/)** | Dual-ABI (`arm64-v8a` + `armeabi-v7a`) native JNI core | LGPL / Modified LGPL RTL |
| **[jhawthorn/fzy](https://github.com/jhawthorn/fzy)** &amp; **[rapidfuzz/RapidFuzz](https://github.com/rapidfuzz/RapidFuzz)** | Algorithmic reference for DP subsequence scoring, Hyyro bit-parallel OSA, and Tiskin seaweed `partial_ratio` | MIT |

---

## Star History

<a href="https://www.star-history.com/#ntlinhkana/meta&type=date&legend=top-left">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=ntlinhkana/meta&type=date&theme=dark&legend=top-left" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/svg?repos=ntlinhkana/meta&type=date&legend=top-left" />
    <img alt="Meta GitHub Star History Chart for ntlinhkana/meta" src="https://api.star-history.com/svg?repos=ntlinhkana/meta&type=date&legend=top-left" />
  </picture>
</a>

---

## License

```text
Copyright Dar9586 (NClientV2)
Copyright 2024 maxwai (NClientV3)
Copyright ILFforever (NClientV3 Fork)
Copyright 2026 ntlinhkana (Meta)

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```
