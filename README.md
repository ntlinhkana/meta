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
  A community remake of <a href="https://github.com/ILFforever/NClientV3">NClientV3</a> and <a href="https://github.com/Dar9586/NClientV2">NClientV2</a>, rebuilt in 100% Kotlin, Jetpack Compose, and Free Pascal for Android 8 through Android 16+.
</p>

<p>
  <a href="https://github.com/ntlinhkana/meta/releases/latest"><img src="https://img.shields.io/github/v/release/ntlinhkana/meta?style=flat-square&label=Release&color=6D4AFF" alt="Latest Meta Release" /></a>
  <img src="https://img.shields.io/badge/Android-8.0%E2%80%9316%2B%20%7C%20API%2026%E2%80%9336-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0 through 16+ API 26 to 36" />
  <img src="https://img.shields.io/badge/Stack-Kotlin%202.2%20%2B%20Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 2.2 and Jetpack Compose" />
  <img src="https://img.shields.io/badge/Native%20Core-Free%20Pascal%203.2.4%20JNI%20%7C%2016%20KB%20Aligned-2B5B84?style=flat-square" alt="Free Pascal 3.2.4 JNI 16 KB Page Aligned" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-555555?style=flat-square" alt="Apache 2.0 License" /></a>
</p>

<p>
  <a href="#what-sets-meta-apart">What Sets Meta Apart</a> &middot;
  <a href="#native-free-pascal-engine">Free Pascal Core</a> &middot;
  <a href="#screenshots">Screenshots</a> &middot;
  <a href="#drop-in-migration-from-nclientv3">Migration</a> &middot;
  <a href="#building-from-source">Build</a> &middot;
  <a href="#lineage-and-credits">Credits</a>
</p>

</div>

---

## Overview

**Meta** (`com.kana.meta`) is a community fork and ground-up remake built upon the lineage of **NClientV2** (created by [@Dar9586](https://github.com/Dar9586/NClientV2)), **NClientV3** (maintained by [@maxwai](https://github.com/maxwai/NClientV3)), and the **NClientV3** continuation fork by [@ILFforever](https://github.com/ILFforever/NClientV3). Meta is not an unrelated original app; it inherits and respects the database schema, offline storage layout, settings keys, and community translations pioneered by those upstream projects while replacing the entire runtime with modern Android engineering: **0 `.java` files**, **0 XML screen layouts**, **0 Jsoup HTML scraping**, **100% Jetpack Compose**, and a **dual-ABI Free Pascal `3.2.4` JNI native core**.

Every existing NClientV3 database (`Entries.db` v15), `shared_prefs` file, and multi-gigabyte `NClientV3/Download/` folder remains **100% drop-in compatible** in both directions without database migration or re-downloading.

| Specification | Detail |
| --- | --- |
| **Application ID** | `com.kana.meta` (Release) / `com.kana.meta.debug` (Debug) |
| **Android Compatibility** | `post28` primary APK (`minSdk 28` / `targetSdk 36`, Android 9–16+); `pre28` flavor (`minSdk 26`, Android 8) |
| **UI & Theming** | 100% Jetpack Compose (Material 3 + Fluent UI + Android 12+ Monet) with single-frame Light, Dark, and True AMOLED themes |
| **Network & Auth** | Pure nhentai `/api/v2/*` JSON client over OkHttp 5, single-flight `401` token refresh rotation, native Sign-In / Registration |
| **Native Acceleration** | Dual-ABI `libmeta_pascal.so` (`arm64-v8a` 16 KB page aligned + `armeabi-v7a` ARMv7-A VFPv3-D16) with automatic Kotlin JVM fallback |
| **Data Compatibility** | 100% bidirectional `/data/data` (`Entries.db` v15 + `shared_prefs`) and zero-copy `NClientV3/Download/` library compatibility |

---

## What Sets Meta Apart

Meta re-architects every performance, search, caching, and interaction layer compared to legacy Java/View-based NClientV3:

| Dimension | Meta (Kotlin + Compose + Free Pascal) | Legacy NClientV3 (Java + XML Views) |
| --- | --- | --- |
| **UI, Motion & Theming** | 100% Jetpack Compose with Fluent UI, Android 12+ Monet, and calibrated Editorial Manga Screentone accents; single-frame reactive `Light / Dark / AMOLED` switching with zero `Activity.recreate()`; frame-0 `SharedTransitionLayout` cover zoom with opaque top-bar and bottom-bar overlay z-ordering. | Separate Activity windows per tab (`Activity.recreate()` on theme switch causing flashes and layout glitches), XML View themes, and non-shared navigation transitions. |
| **Search Engine (Native + Online)** | Dual-ABI Free Pascal `3.2.4` hybrid `fzy` DP + RapidFuzz Hyyro `UInt64` bit-parallel OSA + Tiskin seaweed `partial_ratio` + 64-token set across **86,411 tags (`1.34 ms/query`)** and **8-field interned-pool local galleries (`1.05 ms/query`)**; live-verified `/api/v2/search` typed query compiler (`a:/g:/p:/ch:/cat:/l:/t:`, `-` exclusions, auto-quoting, 1-tap combined zero-result recovery); direct 5/6-digit gallery code jump; date-grouped search history with edit-to-box and long-press drag multi-select delete. | SQLite `LIKE` / substring tag matching with no typo tolerance, unquoted manual search syntax, flat ungrouped search history without timestamps or batch selection, and multi-swipe chained search stacks. |
| **Multi-Tier API Caching** | 2-hour TTL L1 RAM LRU (`120` feeds, `128` details, `60` comments, `60` related) + L2 persistent atomic disk JSON cache (`32 MiB`) serving page switches, sort changes, and cold reopens in `0 ms` with automatic stale-while-offline fallback. | Network refetch on page jumps, sort changes, and reopen; no persistent structured API response cache. |
| **Image Pipeline & Full-Chapter Preloading** | Coil 3 (`40%` heap RAM + `640 MiB` disk) + zero-decode `NoOpDiskOnlyDecoder` running a 2-tier chapter preloader (Tier-1 hot reader window first, then Tier-2 disk-only sweep at `Semaphore(6)` Wi-Fi / `Semaphore(3)` Cellular) with a live `X/N ready` badge on gallery detail. | On-demand per-page Glide loading without deterministic two-tier chapter disk prefetching or live readiness telemetry. |
| **Global Offline-First Resolution** | Reactive `LocalLibraryIndex` intercepts every `galleryId` opened from Home, Search, Favorites, History, Related, or Deep Links, serving local downloaded pages (including partial/range downloads) with `0` network bytes and `CachePolicy.DISABLED` on Coil disk cache to prevent duplicating multi-GB libraries. | Downloaded galleries only treated as offline when opened from the Downloaded tab; opening the same ID from Search, Favorites, or History re-fetched images over the network. |
| **Reader Ergonomics** | Pure-Compose `ZoomableMangaPage` (`1x`–`8x` pinch zoom, double-tap spring zoom, boundary-releasing pan handoff), `BitmapRegionDecoder` vertical tile slicing (`<= 2048px` tiles for razor-sharp tall Webtoon strips), auto-hiding immersive HUD, gesture-arbitrated long-press page Save/Share with magic-byte MIME sniffing, long-press copy on all tags/artists/creators, RTL Canvas scrubber, and hardware volume-key navigation. | Legacy PhotoView / RecyclerView reader without vertical bitmap tiling for ultra-tall strips, without gesture-arbitrated long-press page actions, and without unified creator/tag copy feedback. |
| **Native API v2 & Auth** | Pure `/api/v2/*` JSON API (zero Jsoup HTML scraping), dedicated refresh client with single-flight `401` token rotation (never clearing sessions on `403`), and native Compose Sign-In / Registration with embedded Turnstile and native Proof-of-Work solver. | HTML scraping fallback paths, legacy cookie-based session checks, and full-page WebView login flows. |
| **In-App OTA Delivery** | Isolated cookie-free OkHttp OTA client, trusted-host HTTPS validation, ZIP magic + SHA-256 checksum verification, pinned `AppUpdateSheet` controls, official Stable releases plus an opt-in per-commit rolling Beta channel. | Manual APK downloads from GitHub Releases or legacy updater coupled to upstream endpoints. |

---

## Native Free Pascal Engine

Meta ships a custom native JNI library (`libmeta_pascal.so`) compiled directly from Free Pascal `3.2.4` sources instead of pulling in a multi-megabyte C++ STL runtime or accepting JVM allocation overhead on hot search and hashing loops. Free Pascal compiles tight, predictable machine code with manual flat-memory arena layout, zero garbage-collection pauses, and under `91 KB` per ABI while preserving an automatic 1:1 Kotlin JVM fallback if native loading is ever unavailable.

### Native Runtime Specifications

| Property | Value |
| --- | --- |
| **Compiler & Optimization** | Free Pascal `3.2.4` (`-O3`), cross-compiled for Android NDK r27c (API 26) |
| **Shipped ABIs & Binary Size** | `arm64-v8a` (`~90 KB`, **16 KB `PT_LOAD` aligned** for Android 15/16+) and `armeabi-v7a` (`~86 KB`, ARMv7-A + VFPv3-D16) |
| **Packaging & Security Hygiene** | Uncompressed aligned `.so` (`useLegacyPackaging = false`), zero C++ STL, zero `TEXTREL`, zero banned Android Seccomp syscalls, zero FPC thread-local storage on JVM threads, `libc` `malloc`/`free` only |
| **JNI Safety** | Automated NDK `<jni.h>` vtable slot verifier (`9/9` slots checked on every build), `ReentrantReadWriteLock` synchronization, R8 keep rules on `PascalEngine` |

### Native Workloads (`native/pascal/src/`)

| Module | Algorithm & Data Structure | Measured Role |
| --- | --- | --- |
| `meta_fuzzy_core.pas` | Hybrid `jhawthorn/fzy` dynamic-programming subsequence scorer + `RapidFuzz` Hyyro `UInt64` bit-parallel Optimal String Alignment + Tiskin seaweed `partial_ratio` + 64-token multi-token set with distinct-character 64-bit bitmask prefiltering and dynamic Top-K min-heap cutoff pruning. | Shared deterministic fuzzy ranking engine across both tag search and local library search. |
| `meta_fuzzy_tags.pas` | Category-bucketed flat-RAM index holding all **86,411 nhentai tags** in contiguous native memory with zero per-query heap allocation. | **`1.34 ms/query`** average across 86,411 distinct tags for instant autocomplete and Manage Tags filtering. |
| `meta_fuzzy_galleries.pas` | Four isolated corpora (Downloaded, Favorites, Reading History, Random History) indexed across **8 fixed fields** (`Title`, `Artist`, `Group`, `Parody`, `Character`, `Category`, `Language`, `Tag`) with per-field 64-bit masks, interned string pooling, per-clause score cache slots, `-` exclusions, and field qualifiers (`a:`, `g:`, `p:`, `ch:`, `cat:`, `l:`, `t:`). | **`1.05 ms/query`** average on 1,200 metadata-heavy galleries (`45+` tags each) across English, Japanese, and pretty titles. |
| `meta_sha256.pas` & `meta_pow.pas` | Unrolled sliding 16-word SHA-256 schedule and chunked leading-zero-bit Proof-of-Work solver. | **`1.60x`** throughput uplift over standard 64-word schedules for native sign-in, registration, and comment PoW challenges. |

### Architecture Overview

```mermaid
flowchart LR
    UI["Jetpack Compose UI<br/>Fluent UI + Monet + 120Hz Motion"]
    CORE["Pure-JVM Policies<br/>OnlineQueryCompiler, OtaUpdatePolicy,<br/>SearchHistoryGroupingPolicy"]
    JNI["PascalEngine JNI<br/>libmeta_pascal.so (FPC 3.2.4)<br/>arm64-v8a 16 KB + armeabi-v7a"]
    CACHE["MetaApiCache (2h L1+L2)<br/>Coil 3 + NoOpDiskOnlyDecoder<br/>2-Tier ChapterPreloadManager"]
    LOCAL["LocalLibraryIndex + StorageTree<br/>Entries.db v15 + NClientV3/Download"]
    NET["OkHttp 5 + nhentai /api/v2/*<br/>401 Single-Flight Refresh + Isolated OTA"]

    UI --> CORE
    UI --> JNI
    UI --> CACHE
    UI --> LOCAL
    CACHE --> NET
    LOCAL --> JNI
```

---

## Screenshots

### Browsing & Reading

<div align="center">
<table>
  <tr>
    <td align="center" valign="top">
      <img src="assets/screenshots/home.png" alt="Meta Home Feed with theme-aware wordmark, sort chips, and bottom navigation" width="210" /><br />
      <strong>Home Feed</strong><br />
      <sub>Theme-aware wordmark, 5 sort modes, and curved bottom bar</sub>
    </td>
    <td align="center" valign="top">
      <img src="assets/screenshots/gallery-detail.png" alt="Meta Gallery Detail screen with full-chapter preload progress badge and tag breakdown" width="210" /><br />
      <strong>Gallery Detail &amp; Preload</strong><br />
      <sub>Screentone Start CTA, 5-tile bar, and live preload counter</sub>
    </td>
    <td align="center" valign="top">
      <img src="assets/screenshots/reader-hud.png" alt="Meta Manga Reader HUD with 2-line creator header, RTL scrubber, and morphing dock" width="210" /><br />
      <strong>Reader Controls</strong><br />
      <sub>2-line header, reading mode switcher, and RTL scrubber</sub>
    </td>
    <td align="center" valign="top">
      <img src="assets/screenshots/reader-immersive.png" alt="Meta Immersive Manga Reader hiding top and bottom bars on scroll" width="210" /><br />
      <strong>Immersive Reader</strong><br />
      <sub>Auto-hidden top and bottom bars on scroll, keeping only the page counter</sub>
    </td>
  </tr>
</table>
</div>

### Search & Offline Library

<div align="center">
<table>
  <tr>
    <td align="center" valign="top">
      <img src="assets/screenshots/search.png" alt="Meta Smart Search screen with live typed entity suggestions and date-grouped history" width="210" /><br />
      <strong>Smart Search &amp; History</strong><br />
      <sub>1-tap typed entity chips, edit-to-box, and date-grouped history</sub>
    </td>
    <td align="center" valign="top">
      <img src="assets/screenshots/advanced-search.png" alt="Meta Advanced Search filters with 7 tri-state tag categories and page or date ranges" width="210" /><br />
      <strong>Advanced Filters</strong><br />
      <sub>7 tri-state entity categories plus page and upload date ranges</sub>
    </td>
    <td align="center" valign="top">
      <img src="assets/screenshots/pager.png" alt="Meta floating ergonomic page switcher and jump-to-page sheet" width="210" /><br />
      <strong>Ergonomic Pager</strong><br />
      <sub>Floating page capsule with quick jump-to-page modal sheet</sub>
    </td>
    <td align="center" valign="top">
      <img src="assets/screenshots/downloaded.png" alt="Meta Offline Downloaded Library supporting legacy NClientV3 folders" width="210" /><br />
      <strong>Offline Library</strong><br />
      <sub>Zero-copy NClientV3/Download scanner with 8-field fuzzy search</sub>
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
    <td align="center" valign="top">
      <img src="assets/screenshots/favorites.png" alt="Meta Favorites screen with two-way account sync and offline-first indicators" width="210" /><br />
      <strong>Favorites &amp; Sync</strong><br />
      <sub>Two-way nhentai account favorites sync and local search</sub>
    </td>
    <td align="center" valign="top">
      <img src="assets/screenshots/login.png" alt="Meta 100 percent native Jetpack Compose Sign-In screen with embedded Turnstile widget" width="210" /><br />
      <strong>Native Sign-In</strong><br />
      <sub>Pure Compose API v2 authentication with Turnstile and PoW</sub>
    </td>
    <td align="center" valign="top">
      <img src="assets/screenshots/settings.png" alt="Meta Settings Hub with Light, Dark, and AMOLED theming and OTA update controls" width="210" /><br />
      <strong>Settings Hub</strong><br />
      <sub>Consolidated preferences, AMOLED theme, and in-app OTA</sub>
    </td>
  </tr>
</table>
</div>
</details>

---

## Installation, Variants, and Drop-In Migration

Download the latest signed APK from [GitHub Releases](https://github.com/ntlinhkana/meta/releases/latest).

| Build Variant | Target Devices | Update Channel |
| --- | --- | --- |
| **`Meta_1.1.apk` (`post28`, Recommended)** | Android 9 through Android 16+ (`API 28–36`, 16 KB page aligned) | Official Stable releases in `Settings -> Check for Updates` |
| **`pre28` APK (Legacy Android 8)** | Android 8.0 / 8.1 (`API 26–27`) | Built from source or CI artifacts when Android 8 support is required |
| **Opt-in Beta OTA Channel** | Android 9 through Android 16+ (`post28`) | Enable `Beta Updates` in Settings to receive signed per-commit builds from `beta-latest` |

### Drop-In Migration From NClientV3

Meta preserves exact schema and storage parity with legacy `com.IlFforever.nclientv3` so users who back up via ZIP export or copy `/data/data` and external folders directly lose zero history, favorites, statuses, or downloaded manga:

| Data Location | Legacy NClientV3 (`com.IlFforever.nclientv3`) | Meta (`com.kana.meta`) | Compatibility Guarantee |
| --- | --- | --- | --- |
| **SQLite Database** | `/data/data/com.IlFforever.nclientv3/databases/Entries.db` | `/data/data/com.kana.meta/databases/Entries.db` | Exact v15 schema (11 tables, `journal_mode=delete`, `PRAGMA foreign_keys=OFF`); zero destructive migrations. |
| **Preferences & History** | `/data/data/.../shared_prefs/{Settings,History,Auth,UserToken,ScrapedTags}.xml` | `/data/data/com.kana.meta/shared_prefs/...` | Direct XML key parity; legacy multiline `History.xml` entries and timestamps are parsed and deduplicated cleanly. |
| **Downloaded Library** | `/Android/data/.../files/NClientV3/Download/` (or custom folder) | `/Android/data/com.kana.meta/files/NClientV3/Download/` (or custom folder) | Zero-copy compatibility for `.<id>`, `.nomedia` JSON, and `001.<ext>..NNN.<ext>` chapters, including partial downloads. |
| **ZIP Backup / Restore** | Built-in ZIP export archive | `Settings -> Backup & Restore` | Streaming constant-memory export and import compatible with legacy backup archives. |

---

<details>
<summary><strong>Project Structure &amp; Building From Source</strong></summary>

### Repository Layout

```text
meta/
├── app/
│   ├── build.gradle.kts              # Gradle 9.9.4 / AGP 9.5.3 / Kotlin 2.2.10 build config
│   ├── proguard-rules.pro            # R8 keep rules for Compose, Coil 3, WorkManager, PascalEngine JNI
│   └── src/main/
│       ├── AndroidManifest.xml       # Single-Activity host, deep links, LauncherReal + LauncherCalculator
│       ├── kotlin/com/kana/meta/     # 100% Kotlin source tree (core, data, ui)
│       └── res/                      # Adaptive + monochrome icons, wordmark vectors, 12 locale translations
├── native/pascal/
│   ├── src/                          # Free Pascal 3.2.4 SHA-256, PoW, and hybrid fuzzy search engines
│   ├── tools/                        # NDK <jni.h> vtable verifier, ELF alignment checker, RTL patcher
│   └── build_android_native.{ps1,sh} # Reproducible dual-ABI Android cross-compilation scripts
├── assets/
│   ├── branding/                     # App icon and light/dark README wordmarks
│   └── screenshots/                  # 11 app screenshots
├── docs/openapi.json                 # nhentai API v2 schema reference
├── data/ & scripts/                  # Bundled 86,411-tag dataset and weekly update scripts
├── .github/                          # Android CI, per-commit Beta & Stable OTA release workflows + scripts
├── update.json                       # In-app OTA manifest (stable + beta channels)
└── CHANGELOG.md                      # Permanent append-only behavioral history
```

### Prerequisites

- **JDK 21** (Temurin or equivalent) and **Android SDK `compileSdk 36`** (`local.properties` pointing to your SDK).
- **Optional (to recompile `libmeta_pascal.so` locally):** Free Pascal `3.2.4` and Android NDK `r27c` (`27.2.12479018`). If omitted, Gradle automatically skips native compilation and Meta runs on its identical Kotlin JVM engine.

### Build Commands

```bash
# 1. (Optional) Recompile dual-ABI Free Pascal 3.2.4 native libraries + verify NDK JNI vtable & 16 KB ELF alignment
bash native/pascal/build_android_native.sh
# Windows PowerShell:
# powershell -ExecutionPolicy Bypass -File native/pascal/build_android_native.ps1

# 2. Build installable Debug APK (post28, Android 9-16+)
./gradlew assemblePost28Debug --no-daemon

# 3. Build R8-minified Release APK (requires keystore.properties or META_KEYSTORE_* env vars for signing)
./gradlew assemblePost28Release --no-daemon

# 4. Run Android Lint verification
./gradlew lintPost28Debug --no-daemon
```

</details>

---

## Lineage and Credits

Meta stands on the shoulders of the open-source NClient community. It is a **fork and ground-up remake** descending directly from the following upstream projects—all credit for the original concept, database format, offline download specification, and multi-language translation work belongs to the upstream authors and contributors:

| Project | Maintainer | Role in Meta's Lineage |
| --- | --- | --- |
| **[NClientV2](https://github.com/Dar9586/NClientV2)** | [@Dar9586](https://github.com/Dar9586) | Original project creator; established core Android client architecture, `Entries.db`, and offline folder format. |
| **[NClientV3](https://github.com/maxwai/NClientV3)** | [@maxwai](https://github.com/maxwai) | Upstream NClientV3 maintainer; continued maintenance, Android SDK updates, and community translation ecosystem. |
| **[NClientV3 (ILFforever Fork)](https://github.com/ILFforever/NClientV3)** | [@ILFforever](https://github.com/ILFforever) | Direct fork base preserved in this repository's git history; added unified two-way favorites sync, profiles, and v2 API groundwork. |
| **[Meta](https://github.com/ntlinhkana/meta)** | [@ntlinhkana](https://github.com/ntlinhkana) | Complete 100% Kotlin, Jetpack Compose, Coil 3, and Free Pascal `3.2.4` JNI architectural remake preserving drop-in compatibility. |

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
| **[Jetpack Compose &amp; Material 3](https://developer.android.com/jetpack/compose)** | 100% declarative UI, shared-element transitions, and Android 12+ Monet theming | Apache 2.0 |
| **[Kotlin Coroutines &amp; Immutable Collections](https://github.com/Kotlin/kotlinx.coroutines)** | Structured concurrency, reactive `StateFlow`, and stable Compose collections | Apache 2.0 |
| **[OkHttp 5](https://github.com/square/okhttp)** | HTTP/2 API, image, auth-refresh, and isolated OTA networking | Apache 2.0 |
| **[PersistentCookieJar](https://github.com/franmontiel/PersistentCookieJar)** | Legacy-compatible cookie persistence | Apache 2.0 |
| **[Coil 3](https://github.com/coil-kt/coil)** | Memory/disk image caching, GIF playback, and custom `NoOpDiskOnlyDecoder` preloading | Apache 2.0 |
| **[AndroidX WorkManager &amp; Navigation Compose](https://developer.android.com/jetpack/androidx)** | Background downloads/exports/tag scraping and Single-Activity navigation | Apache 2.0 |
| **[Lottie Compose](https://github.com/airbnb/lottie-android)** | Selective lightweight vector state animations | Apache 2.0 |
| **[Free Pascal 3.2.4](https://www.freepascal.org/)** | Dual-ABI (`arm64-v8a` + `armeabi-v7a`) native JNI core | LGPL / Modified LGPL RTL |
| **[jhawthorn/fzy](https://github.com/jhawthorn/fzy)** &amp; **[rapidfuzz/RapidFuzz](https://github.com/rapidfuzz/RapidFuzz)** | Algorithmic reference for dynamic-programming subsequence scoring, Hyyro bit-parallel OSA, and Tiskin seaweed `partial_ratio` | MIT |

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
