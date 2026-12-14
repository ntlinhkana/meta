# Changelog

This file is a permanent, **append-only** engineering and behavioral history of **Meta** (`com.kana.meta`) starting from commit `8fa2927`. Historical entries are never trimmed, collapsed, or rewritten; every new commit appends a dated behavioral section at the bottom describing what problem was solved, which part of the app or delivery pipeline was affected, and how behavior changed from before to after.

---

## 2026-12-13 — `8fa2927` — Trigger CI Pipeline Verification

- **What was built or fixed:** Re-triggered the continuous integration pipeline on `main` without altering application runtime behavior.
- **Affected part of the app or pipeline:** Automated build and pure-JVM unit test verification pipeline on GitHub Actions.
- **How it works (before vs. after):** No functional change to the Android application or test assertions; a trailing newline in the API error parser test suite kicked off a clean CI run after the native Free Pascal JNI stability fixes landed.

---

## 2026-12-13 — `8f7692d` — Cross-Layer Performance & 120Hz Optimization Pass, Onboarding Theme Picker, and `1.0(13)` Beta Bump

- **What was built or fixed:** Eliminated frame drops, cold-start stalls, redundant parsing/database queries, and excessive memory churn across the native Free Pascal core, SQLite storage, multi-tier caching, networking/downloads, and Jetpack Compose UI—while adding a live Light / Dark / AMOLED theme selection step directly into the first-launch Onboarding wizard.
- **Affected parts of the app and pipeline:** Native SHA-256 and 86,411-tag fuzzy search engine, page-list decoding and URL normalization, SQLite database startup and badge hydration, offline folder scanning, ZIP backup/restore, multi-tier API caching, chapter preloading, Cloudflare challenge handling, downloads/exports, proof-of-work solving, 120Hz reader/shell/detail/tag UI rendering, and the Onboarding setup wizard.
- **How it works (before vs. after):**
  - *Native Free Pascal core:* Previously expanded full 64-word SHA-256 schedules with per-block zeroing and scanned all 86,411 tags linearly using insertion sorting and per-call heap allocations. Now runs with `-O3`, a sliding 16-word SHA-256 schedule (1.60× faster on 64 MB), a 32-bit ASCII character-bitmask prefilter, category-bucketed scans, a binary min-heap top-K selector, and reusable buffers—cutting 86,411-tag fuzzy search latency by 3.22× down to ~0.80 ms/query while keeping dual-ABI (`arm64-v8a` 16 KB aligned + `armeabi-v7a`) safety intact.
  - *Core codecs, database, and startup:* Previously decoded full page lists just to compute gallery counts, executed regexes on every image URL, ran synchronous orphan gallery cleanup during database open, issued five separate database queries when opening a gallery detail screen, and queried reading statuses one card at a time. Now decodes only gallery headers for feed summaries (55× faster), normalizes URLs without regex allocation, defers orphan cleanup cleanly under the serialized write lock, fetches all gallery detail badges in a single I/O hop, fuses gallery upsert + reading history into one transaction, batches status lookups for entire feeds, and uses an index-seeking query (`status IN (1, 2)`) for the Applied tags tab.
  - *Storage, backup, caching, and preloading:* Previously built entire backup archives as giant strings in RAM, called `listFiles()` and `setLastModified()` on every API cache access, and delayed Tier-1 reader page preloading behind upfront disk checks. Now streams ZIP backup export/import directly with constant memory, caches directory indices and mtime-validated offline folder parses with explicit invalidation on write/delete, uses a sequence-fenced asynchronous disk writer for the API cache so UI threads never block while keeping read-your-writes and invalidation consistency, starts Tier-1 reader pages immediately on fixed worker pools, and prunes temporary shared page files.
  - *Networking, downloads, sync, and Proof-of-Work:* Previously constructed OkHttp and Coil clients eagerly at startup, allowed concurrent Cloudflare requests to open duplicate challenge prompts, ran unbounded per-page file checks during downloads, and solved fallback Proof-of-Work on a single thread. Now initializes HTTP/image clients lazily with shared connection pooling, coalesces concurrent Cloudflare challenges into a single-flight session with a 5-second post-solve grace window, throttles download progress notifications with immediate cancellation of in-flight calls, streams 5,000-tag chunks during remote tag updates, and parallelizes the Kotlin fallback PoW solver across bounded background workers so the UI stays responsive.
  - *120Hz Compose rendering:* Previously launched coroutines on every pinch-zoom frame, allocated `Pair` objects inside scroll listeners, rebuilt Canvas paths and strokes on every animation frame, and let preload/download/OTA progress updates recompose entire screens and adjacent pager tabs. Now uses direct float state for pinch zoom, primitive packed scroll signals, `drawWithCache` and draw-phase state reads across custom loaders/scrubber/bottom bar/shimmer, active-ID shared-element gating, isolated sub-composables for download/preload/OTA indicators, and independent per-tab state flows in Manage Tags.
  - *Onboarding wizard:* Expanded the first-launch wizard from 7 to 8 steps by inserting an Appearance & Theme step immediately after Gallery Detail Preview Density (step 5 of 8) with flat Fluent mini-palette cards for Light, Dark, and True OLED Black that preview live in a single frame without recreating the activity, and upgraded Onboarding's tag search step to use the fuzzy tag index.

---

## 2026-12-13 — `657cf6d` — Repair OTA `HTTP 404` Manifest URLs, Enforce CI HTTP 200 Gate, and Isolate OTA HTTP Client

- **What was built or fixed:** Resolved the on-device `Download failed (HTTP 404)` error when tapping **Download & Install** for `1.0(11) -> 1.0(12)` and `1.0(12) -> 1.0(13)`, eliminated the silent CI gap that allowed unreachable OTA URLs to sit in `update.json`, and decoupled OTA downloading from the nhentai networking client.
- **Affected parts of the app and pipeline:** In-app OTA update checker and downloader, OTA security/validation policy, root `update.json` manifest, and the GitHub Actions OTA release workflow.
- **How it works (before vs. after):**
  - *Before:* Actual signed APKs were manually published under GitHub Release tags `1.0.13`, `1.0.12`, and `1.0`, while `update.json` pointed to nonexistent `beta-1.0-13`, `beta-1.0-12`, and `v1.0-10` URLs with empty SHA-256 checksums. Because repository signing secrets were not configured on GitHub, the OTA workflow skipped steps 3–15 and reported green without verifying `update.json`. On the client side, the updater also inherited the nhentai auth-refresh OkHttp client and did not reject HTML error bodies or non-ZIP payloads.
  - *After:* Both `beta` (`1.0(13)` -> `1.0.13/Meta_1.0_13.apk`) and `stable` (`1.0(11)` -> `1.0/Meta_1.0_11.apk`) in `update.json` now point exclusively to live `HTTP 200` GitHub Release assets with verified SHA-256 digests and exact byte sizes. The OTA workflow enforces an anonymous `curl -fsIL` HTTP 200 + non-HTML + `Content-Length` reachability gate strictly before modifying `update.json`, validates existing `update.json` URLs even when CI signing secrets are absent, publishes non-draft releases, recognizes dotted tags alongside `beta-`/`v-` tags, and automatically syncs `update.json` whenever a manual release is published or edited on GitHub. On Android, the updater now uses its own dedicated cookie-free OkHttp client (`CookieJar.NO_COOKIES`, redirects enabled, explicit `User-Agent` and `Accept: application/octet-stream`), validates trusted HTTPS URLs and ASCII filenames, rejects non-APK content types, and verifies ZIP `PK\x03\x04` magic bytes before installing.

---

## 2026-12-13 — `9004e14` — Refresh Bundled Tag Dataset to Version 45

- **What was built or fixed:** Brought the repository's bundled nhentai tag dataset (`data/tags.json`, `data/tagsPretty.json`, and `data/tagsVersion`) up to date with upstream version 45.
- **Affected parts of the app and pipeline:** Offline tag corpus metadata hosted in the repository and consumed by tag database sync/reference scripts.
- **How it works (before vs. after):** Upgraded the repository tag index from version 34 (`85,051` tags) to version 45 (`86,411` tags, adding `1,360` newer tags with refreshed counts) while keeping compact and pretty-printed JSON representations strictly equivalent.

---

## 2026-12-13 — `88f15eb` — Fix Redirect Header Line-Ending Normalization in OTA Reachability Gate

- **What was built or fixed:** Fixed a false-positive failure in the GitHub Actions live `update.json` HTTP 200 reachability check on Ubuntu runners.
- **Affected part of the app or pipeline:** GitHub Actions `Meta OTA Release` workflow (`Verify existing update.json URLs return HTTP 200` step).
- **How it works (before vs. after):** GitHub Release downloads redirect (`302 Found`, whose redirect response carries `content-type: text/html; charset=utf-8`) to `release-assets.githubusercontent.com` (`200 OK`, `application/vnd.android.package-archive`). Because Python's `subprocess.run(..., text=True)` converts `\r\n` to `\n`, splitting on `\r\n\r\n` failed to separate the redirect block from the final response block and falsely triggered the HTML rejection guard. Normalizing line endings and splitting on `\n\n` inspects strictly the final `200 OK` header block, turning the live CI reachability gate green.

---

## 2026-12-14 — Establish Append-Only Behavioral `CHANGELOG.md` Policy

- **What was built or fixed:** Created the tracked, append-only root `CHANGELOG.md` backfilling every commit from `8fa2927` onward and formalized detailed behavioral release notes as a permanent repository discipline.
- **Affected part of the app or pipeline:** Project documentation, commit history transparency, and release communication workflow.
- **How it works (before vs. after):** Previously, changes lived only in terse git log summaries or untracked local scratch notes, making it difficult to review user-facing behavioral changes over time. From this commit forward, every commit appends a complete behavioral entry to `CHANGELOG.md` (covering what changed, which user flow or subsystem is affected, and how behavior works before vs. after) and mirrors that narrative in the git commit body without ever trimming prior history.

---

## 2026-12-14 — Long-Press Tag, Artist & Creator Copy Across All Relevant Surfaces

- **What was built or fixed:** Added consistent long-press-to-copy support for tags, artists, groups, creators, and feed titles across the entire application so users can grab exact raw names into their clipboard without manually typing or triggering unintended navigation or filter toggles.
- **Affected parts of the app:** Gallery Detail (all 7 tag categories plus standalone title and creator lines), Manga Reader (the 2-line top title and creator header), Manage Tags (2-column tag grid across every category tab), Search (active included/excluded tag filter chips and fuzzy autocomplete suggestions), Tag/Search Feed headers, and User Profile favorite tag chips.
- **How it works (before vs. after):**
  - *Before:* Only the Gallery Detail title supported long-press copying (showing a generic `"Title copied"` message without haptic feedback), while tapping tags or creators elsewhere offered no copy interaction at all.
  - *After:* A shared clipboard normalization and feedback path trims whitespace, strips trailing numeric count decorations while keeping legitimate parenthetical tag names intact, refuses to copy blank values or the `"Jane Doe"` fallback creator label, triggers a subtle `LongPress` haptic pulse, writes the exact raw name (`tag.name` or artist/group/title) to the system clipboard, and shows a single-slot non-blocking `Copied "..."` confirmation pill. Replacing plain click modifiers with shape-clipped `combinedClickable` isolates long-press completely from short-tap navigation, filter removal, and Manage Tags status cycling while remaining compatible with vertical scrolling and wrapping rows.

---

## 2026-12-14 — Long-Press Manga Page in Reader to Save or Share and Dedicated Reading Mode Switcher

- **What was built or fixed:** Replaced the awkward top-right 3-dot overflow menu workflow for saving and sharing pages with direct press-and-hold actions on any manga page inside the reader, and converted the top-right control into a dedicated Reading Mode switcher.
- **Affected parts of the app:** Manga Reader gesture handling across Paged, Vertical, and Webtoon tiled modes, Reader top bar chrome, page image saving and sharing pipeline, and FileProvider path configuration.
- **How it works (before vs. after):**
  - *Before:* Saving or sharing a page required toggling the reader HUD on, tapping a generic 3-dot overflow button, and choosing from a mixed menu; sharing always passed a wildcard `"image/*"` MIME type instead of the real format.
  - *After:* Pressing and holding a single finger on any manga page (including any vertical `BitmapRegionDecoder` tile slice in Webtoon mode, which resolves to the full parent page rather than a cropped slice) triggers a `LongPress` haptic pulse and opens a Fluent `ReaderPageActionSheet` showing `Page X / N` and whether the page is backed by an `Offline file` or `Cached / Online` source. Gesture arbitration immediately cancels any armed long-press when a second finger touches down for pinch-zoom, when movement exceeds `touchSlop` in any direction, or while panning a zoomed image; opening and dismissing the sheet preserves zoom, pan offset, scroll position, and HUD state without falsely toggling the HUD. If a page is still loading or failed to load, Save and Share stay disabled with a clear hint instead of saving 0-byte files. Saving and sharing resolve from local downloaded files first, then Coil's disk cache, and sniff real image magic bytes (`.jpg`, `.png`, `.webp`, `.gif`) to emit exact MIME types over an explicitly declared `shared_pages/` FileProvider cache path. The reader top bar now displays a dedicated Reading Mode icon exclusively for switching between Paged, Vertical, and Webtoon modes.


---

## 2026-12-14 — Global Offline-First Downloaded Library Resolution & Zero Double-Caching

- **What was built or fixed:** Eliminated redundant network fetches, re-downloads, and duplicate image cache writes whenever a gallery that already exists in the user's downloaded library is opened from Homepage, Search, Favorites, History, Related Galleries, Reading Statuses, or Deep Links—covering both complete downloads and partial/range downloads.
- **Affected parts of the app:** Downloaded library indexing and startup warm-up, Gallery Detail loading and status/download badges, Manga Reader page loading across Paged/Vertical/Webtoon tiled modes, chapter preloading, feed cover prefetching, page save/share source resolution, and gallery cards across all tabs and sub-screens.
- **How it works (before vs. after):**
  - *Before:* Offline resolution depended almost entirely on whether the caller explicitly passed a `localPath` navigation argument (which only happened when tapping a card inside the Downloaded tab). Opening the exact same downloaded gallery from Homepage, Search, Favorites, History, or Related Galleries fetched remote metadata and streamed cover thumbnails and manga pages over the network (or duplicated local files into Coil's disk cache), even while the files were already sitting on disk.
  - *After:* A single reactive `LocalLibraryIndex` warms up asynchronously on startup, stays updated in O(1) as individual pages finish downloading, rescans cleanly when downloads finish or the storage root changes, and invalidates immediately when local galleries are deleted. Every gallery detail load, reader open, page load (including Webtoon tall-strip `BitmapRegionDecoder` tiling), and Save/Share action probes `LocalLibraryIndex` first by gallery ID—even when an online response is already present in the API cache—and falls back to an on-demand disk probe if tapped before initial startup indexing completes. Complete downloaded galleries render instantly from disk with an `N/N offline` badge, zero full-gallery network calls, and zero chapter preload traffic; partial/range downloads serve locally present pages straight from disk, display `X/N` progress on the Download tile, and only stream or preload the missing pages. Whenever any cover, preview thumbnail, or reader page loads from a local downloaded `File`, Coil disables disk caching (`CachePolicy.DISABLED`) while keeping in-memory decoding enabled so local library files are never duplicated inside the 640 MiB image cache, and feed cover prefetching skips downloaded galleries entirely. Cards across Homepage, Favorites, Search, History, Related, and Status screens display a subtle offline check indicator and read covers straight from local storage when downloaded.


---

## 2026-12-14 — Multi-Root Defensive Offline Library Discovery & Transparent Storage Diagnostics

- **What was built or fixed:** Hardened downloaded library folder discovery against common manual copy path mismatches (including flat `files/Download`, sibling `<package>/NClientV3/Download`, and direct `Download` storage selections), deduplicated galleries copied across multiple roots, and added live offline storage diagnostics to Settings.
- **Affected parts of the app:** Storage root and download directory resolution, multi-directory offline library scanning, All Files Access permission refresh, and the Settings Storage & Diagnostics section.
- **How it works (before vs. after):**
  - *Before:* Multi-root resolution only checked `<root>/NClientV3/Download`, so galleries manually copied into `/Android/data/<pkg>/files/Download`, `/Android/data/<pkg>/NClientV3/Download`, or a directly selected `Download` folder went completely undetected—and Settings offered no direct visibility into which `applicationId` (`com.kana.meta` vs `com.kana.meta.debug`), write path, or scanned directories the active installation was inspecting.
  - *After:* While keeping `<activeRoot>/NClientV3/Download` frozen as the canonical write path for 100% legacy NClientV3 compatibility, multi-root resolution now also discovers readable `<root>/Download`, sibling `<pkg>/NClientV3/Download` / `<pkg>/Download`, and direct `Download` directories without throwing on missing or unreadable roots, and cross-root scanning deduplicates identical gallery IDs by keeping the copy with the most pages and metadata. Granting All Files Access immediately refreshes `LocalLibraryIndex`, and Settings now displays an Offline Library Diagnostics card (and appends the same data to Copy Diagnostic Info) listing the exact active package ID, indexed offline gallery count, canonical write folder, and every active scanned download folder.


---

## 2026-12-14 — Upgrade Dual-ABI Free Pascal Native Core Toolchain to FPC 3.2.4

- **What was built or fixed:** Upgraded both the local Windows native build pipeline and the Linux GitHub Actions CI toolchain from Free Pascal `3.2.2` to Free Pascal `3.2.4`, producing dual-ABI (`arm64-v8a` and `armeabi-v7a`) Android shared libraries compiled with identical FPC `3.2.4` cross-compilers and verified mechanically for version banner, JNI vtable layout, 16 KB alignment, and Android Seccomp/TLS safety.
- **Affected parts of the app and pipeline:** Local Windows and Linux Free Pascal Android cross-compilation scripts, Android RTL safety patching, JNI/ELF verification harness, and GitHub Actions CI native toolchain caching.
- **How it works (before vs. after):**
  - *Before:* Local Windows builds preferred Lazarus's bundled FPC `3.2.2` (`ppcx64.exe` only), downloaded the `release_3_2_2` source archive into `native/pascal/toolchain/install`, and GitHub Actions cached and compiled `libmeta_pascal.so` under FPC `3.2.2` without verifying the embedded compiler version banner in the resulting ELF binaries.
  - *After:* Local Windows auto-detection now prefers `C:\FPC\3.2.4` (handling both `bin\x86_64-win64` and `bin\i386-win32` installations without ever modifying the installed compiler directory), bootstraps isolated `3.2.4` `ppcrossa64` and `ppcrossarm` cross-compilers plus Seccomp/libsigchain/MTE-safe Android API 26 RTLs from the official `release_3_2_4` archive inside `native/pascal/toolchain/fpc-3.2.4/`, and executes host core tests in both 64-bit (`x86_64-win64`) and 32-bit (`i386-win32`) modes to prove 32-bit `UInt64` safety before cross-compiling. Linux CI mirrors the exact same `release_3_2_4` source bootstrap and versioned `actions/cache@v4` key, while `verify_jni_vtable.py` now asserts the embedded `FPC 3.2.4` engine banner (reported in Settings Diagnostics) alongside all NDK `<jni.h>` vtable slots, `PT_LOAD` 16 KB alignment on `arm64-v8a`, zero `TEXTREL`, zero banned Seccomp syscalls, and zero FPC TLS.


---

## 2026-12-14 — Port Hybrid `fzy` + `RapidFuzz` Fuzzy Engine to Free Pascal (`meta_fuzzy_core.pas`) & Upgrade 86,411-Tag Search

- **What was built or fixed:** Replaced the basic tag-matching heuristics with a shared, allocation-free hybrid `fzy` + `RapidFuzz` scoring engine (`meta_fuzzy_core.pas` in Free Pascal `3.2.4` and an identical pure-Kotlin fallback `HybridFuzzyCore`) powering all 86,411 nhentai tags.
- **Affected parts of the app:** Native Free Pascal tag search library (`arm64-v8a` and `armeabi-v7a`), Kotlin JVM fallback tag index, Search tag autocomplete, Manage Tags search, and Onboarding tag search.
- **How it works (before vs. after):**
  - *Before:* Tag search relied on ad-hoc prefix/substring checks and a narrow single-edit helper that could not reliably handle swapped multi-word queries (`"color full"`, `"female sole"`), multi-edit typos (`"full collor"`), or nuanced word-boundary subsequence ranking, and did not expose reusable primitives for long gallery titles.
  - *After:* A shared native core faithfully combines `fzy`'s rolling-row dynamic programming (`-0.005`/`-0.01` gap penalties and word-boundary bonuses extended for doujin brackets) with `RapidFuzz`'s Hyyrö 2003 `UInt64` bit-parallel Optimal String Alignment (handling insertions, deletions, substitutions, and adjacent transpositions like `"shindlo"` -> `"shindol"` and `"fmeale"` -> `"female"` in O(n) bit operations, with a banded fallback above 64 characters), Tiskin seaweed `partial_ratio` for long titles, and order-independent multi-token matching (`UNBASE_SCALE = 0.95`). A strict distinct-character 64-bit bitmask prefilter (`<= 3` distinct chars allowing 0 missing or 1 missing only when `|candLen - queryLen| <= 1`, `4..6` allowing `<= 1`, `>= 7` allowing `<= 2`) pairs with dynamic Top-K min-heap `score_cutoff` pruning and explicit non-clashing score tiers so acronyms (`"fc"` -> `"full color"`, `"sf"` -> `"sole female"`) always outrank higher-count coincidences (`"face"`, `"safe"`) while worst-case 86,411-tag queries average `1.24 ms/query` on 64-bit (`2.18 ms/query` on 32-bit) with zero heap allocations or FPC TLS across foreign JVM threads.

### Native Multi-Corpus Story & Gallery Search, History Inline Search, and Online Zero-Result Recovery
- **Extended Native Pascal Hybrid Search to Multi-Corpus Gallery Collections:** Added a four-slot flat-RAM native gallery search store (`Downloaded`, `Favorites`, `Reading History`, and `Random History`) reusing the shared hybrid `fzy` + `RapidFuzz` core with the `LONG_GALLERY` scoring profile and exact numeric `#ID` fast-path, exposed over three new JNI entry points (`nativeLoadGalleryCorpus`, `nativeSearchGalleryCorpus`, `nativeClearGalleryCorpus`) with a locked Kotlin fallback and automatic synchronization whenever the offline library scans, downloads, or deletes folders.
  - *Before:* Downloaded galleries used linear case-insensitive substring checks, Favorites used SQLite `LIKE '%...%'` over titles only (unable to match typos, reordered words, artists, parodies, tags, or `#ID`), and Reading/Random History had no search bar at all.
  - *After:* Typing typo-ridden or reordered queries like `"shindlo metamorposis"`, `"rem re zro"`, `"color full english kana"`, or `"#691551"` across Downloaded, Favorites, or the new collapsible inline search bar in Reading/Random History returns relevance-ranked results in ~`0.62 ms/query` across 1,200 long doujin titles (including bare legacy folders without numeric IDs), with full multi-corpus isolation across all four slots.
- **Live Free-Text Tag Suggestions & Online Zero-Result Recovery:** Wired debounced fuzzy tag suggestions into the main search bar and added `"Did you mean..."` canonical tag recovery plus matching offline downloaded galleries whenever an online search returns zero hits or fails offline.
  - *Before:* Misspelling a tag or artist in online search sent the raw typo directly to `nhentai.net`'s strict search endpoint, dead-ending on a blank "No matching galleries" screen even when canonical tags or local downloaded matches existed on-device.
  - *After:* Typing free text in `SearchScreen` surfaces live tappable canonical tag chips (stripping the matched typo phrase and promoting the canonical tag filter on tap), and empty or offline `FeedSubScreen` states display tappable `"Did you mean..."` tag chips that re-run the search in place alongside matching downloaded galleries that open immediately offline.

### Direct 5-Digit and 6-Digit Gallery Code Detection & Instant Jump
- **Strict Direct Gallery Code Policy (`GalleryCodeJumpPolicy`):** Added a unified code-detection policy recognizing bare 5-digit or 6-digit gallery codes (`^\d{5,6}$`, e.g., `12345`, `177013`, `691551`) and explicit `#`-prefixed codes (`^#\d{1,7}$`, e.g., `#42`, `#177013`) while rejecting zero-only inputs (`00000`, `000000`, `#0`), 4-digit years (`2024`, `2025`, `2026`), bare 7+ digit numbers, and mixed queries (`177013 english`, `pages:>50`).
  - *Before:* Submitting a 6-digit code like `177013` in `SearchScreen` still fired an `/api/v2/search` keyword query unless the user tapped the secondary card, 4-digit years like `2026` falsely triggered a direct gallery banner, and inline search bars on Downloaded, Favorites, and History offered no direct jump shortcut when typing a numeric code.
  - *After:* Submitting a bare 5/6-digit code or `#<id>` in `SearchScreen` with no active advanced filters now clears the keyboard and navigates straight to `GalleryDetailScreen` (bypassing `/api/v2/search` completely, with the primary CTA relabeling to `"Open Gallery #<id>"`), while typing a gallery code into the inline search bars of Downloaded, Favorites, or Reading/Random History keeps filtering locally and reveals a compact animated `"Open #<id> directly"` banner underneath.
