# Meta for iOS — Architecture, Sideloading & Migration Guide

Meta for iOS (`com.kana.meta`) is a native **Kotlin Multiplatform (KMP) + Compose Multiplatform** port of Meta Android `1.0(12)` on the isolated `ios` branch. It targets **iOS 16.0+** (`arm64` iPhone & iPad) with full **120Hz ProMotion** support and **100% bidirectional data compatibility** with Meta Android and legacy NClientV3.

---

## 1. Architecture Summary

- **Shared Core & UI (`:shared` `commonMain`)**:
  - **25 Policy Engines** (`ApiCachePolicy`, `ApiErrorParser`, `AuthRefreshCoordinator`, `ChapterPreloadPlanner`, `DeepLinkParser`, `FavoriteSyncPlanner`, `GalleryPagesCodec`, `HistoryPruningPolicy`, `HostSecurityPolicy`, `OtaUpdatePolicy`, `ReaderHudScrollStateMachine`, `ResumeProgressPolicy`, `ThemePolicy`, etc.) with zero JVM/Android dependencies.
  - **All 16 Screens & 12 Fluent Components** built in Compose Multiplatform (`1.10.3`) using the solid matte **Editorial Manga Screentone** design system (Light / Dark Slate / True OLED `#000000` AMOLED, zero gradients, global tap-outside IME dismissal).
  - **8-Step Onboarding**: Account Login → Default Sort → Feed Language → Favorite & Avoided Tags → Detail Preview Density → Appearance & Theme (live preview) → Reading Mode & Direction → Saved Page Destination.
- **Native Apple Platform Layer (`:shared` `iosMain` + `iosApp/`)**:
  - **SQLite (`Entries.db` v15)**: Direct Apple `libsqlite3.tbd` C-interop (`11` canonical tables + `4` `Tags` indices, `journal_mode=DELETE`, `busy_timeout=5000`, `foreign_keys=OFF`, `SQL_IN_CHUNK_SIZE=400`).
  - **Networking & Cloudflare**: Ktor 3 `Darwin` (`NSURLSession`) with 3 isolated clients (`apiClient`, `authRefreshClient`, `imageClient`), dynamic WebKit Safari `User-Agent`, bidirectional `WKHTTPCookieStore` cookie sync, `401`-only single-flight token rotation, `WKWebView` Turnstile & Cloudflare challenge bridges, and `Network.framework` (`nw_path_monitor_t`).
  - **Image Pipeline & Jetsam Protection**: Coil 3 KMP with `NoOpDiskOnlyDecoder`, dynamic RAM budget (`96 / 144 / 192 MiB`), `512 MiB` disk cache in `<NSCachesDirectory>/coil_image_cache/`, `didReceiveMemoryWarningNotification` flush, `RLIMIT_NOFILE` bump to `2048`, and Apple `ImageIO` + `CoreGraphics` tall-strip tile slicing (`<= 2048px`) for Webtoons.
  - **Native Engine Performance**: Kotlin/Native compiles directly to `arm64` LLVM `-O3` machine code for flat-RAM fuzzy tag search (`TagFuzzyScorer`) and calls Apple Silicon hardware `CommonCrypto` `CC_SHA256` for Proof-of-Work (`PoWSolver`).
  - **Apple Integrations**: Face ID / Touch ID / Device Passcode lock (`LAContext`), App Switcher privacy veil (`hide_multitasking`), Calculator alternate home-screen icon (`CalculatorIcon`), Photos Library saving (`PHPhotoLibrary`), `UIGraphicsPDFRenderer` PDF export, `zlib` streaming ZIP backups & Level-0 manga ZIP export, `UIDocumentPickerViewController`, `UIActivityViewController`, `UNUserNotificationCenter`, and `meta://` deep links.
- **Static Framework Packaging**: `:shared` produces a **static** `ComposeApp.framework` (`isStatic = true`) linked directly into `Meta.app/Meta` with zero embedded dynamic frameworks, ensuring clean re-signing across all iOS sideloaders.

---

## 2. Installing the `.ipa` (Sideloading Guide)

Download `Meta_iOS_<version>_<build>.ipa` from the **GitHub Actions `Meta-iOS-IPA` artifact** (or Pre-release on branch `ios`), then install using any of the following methods:

| Sideloader | Steps |
| --- | --- |
| **SideStore / AltStore** | AirDrop or save the `.ipa` to the iOS **Files** app → open **SideStore / AltStore** → **My Apps** → tap **`+`** → select `Meta_iOS_*.ipa`. Because `ComposeApp.framework` is statically linked, only the main app binary needs signing. |
| **Sideloadly** | Connect iPhone/iPad via USB (or Wi-Fi) → drag `Meta_iOS_*.ipa` into Sideloadly → enter Apple ID → click **Start**. Enable Developer Mode in *Settings → Privacy & Security → Developer Mode* and trust your profile in *Settings → General → VPN & Device Management*. |
| **TrollStore** | Open `Meta_iOS_*.ipa` in the **Files** app → Share → **TrollStore** → Install (permanent signing, no 7-day refresh). |
| **LiveContainer** | Import `Meta_iOS_*.ipa` inside LiveContainer. Meta automatically detects missing Keychain entitlements (`errSecMissingEntitlement / -34018`) and falls back transparently to app-sandboxed `NSUserDefaults` so login sessions stay intact without crashes. |

---

## 3. Migrating Data Between Meta Android (or NClientV3) and Meta iOS

### A. Database, Favorites, Reading History, Statuses & Settings (ZIP Backup)
1. On **Meta Android** (or **NClientV3**): open **Settings → Storage & Downloads → Backup & Restore (ZIP) → Export Backup**.
2. Transfer the `.zip` file (`Database.json`, `Settings.json`, `ScrapedTags.json`) to your iPhone/iPad via AirDrop, iCloud Drive, or USB.
3. On **Meta iOS**: open **Settings → Storage, Files & Backups → Backup & Restore (ZIP) → Import Backup** and pick the `.zip` file.
4. Exporting a `.zip` from **Meta iOS** restores cleanly back onto **Meta Android** with full 10-table & `Settings.json` parity.

### B. Offline Downloaded Library (Zero Re-Downloading)
1. Meta iOS exposes its Documents directory directly in the Apple **Files** app (`UIFileSharingEnabled = YES`).
2. Copy your existing `NClientV3/Download/` gallery folders (`<sanitizedTitle>/` containing `.<id>`, `.nomedia`, and `001.<ext>..NNN.<ext>`) into:
   - **iOS Files app**: `On My iPhone → Meta → NClientV3 → Download/`
   - **macOS Finder / iTunes File Sharing**: Connect device → **Files** tab → **Meta** → drag `NClientV3` folder in.
3. Pull to refresh on the **Downloaded** tab in Meta iOS — all galleries, metadata, and page files appear immediately.
