# Meta (NClientV3 Fork) Codebase Architecture & Ground-Truth Technical Audit

> **Audit Scope:** Full live-source audit of the **Meta** Android repository (`https://github.com/ntlinhkana/meta`, forked from `ILFforever/NClientV3` / `maxwai/NClientV3`), covering **515** tracked repository files, all **173** main Java files across **29** packages (`37,211` LOC), **22** JUnit 4 pure-JVM test suites across **8** test packages (`1,763` LOC, **101 / 101 passing**), Gradle Kotlin DSL build scripts, `AndroidManifest.xml`, **71** XML layouts, **11** menus, **6** XML configs, **3** Fluent switch color selectors, `scripts/` Python tooling, `data/` tag datasets, `.github/` CI workflows, and `docs/openapi.json`.
> **Code Style Invariant:** Zero `//` line comments exist anywhere under `app/src/`, `build.gradle.kts`, or `app/build.gradle.kts` (`VERIFY_TOTAL_REMAINING=0`).

---

## 1. System Overview & Tech Stack

### 1.1 Architectural Summary
**Meta** is a complete, app-wide Fluent UI + Android 12+ Monet (Material 3 Dynamic Color) Android manga/doujinshi client for `nhentai.net`, evolved directly on top of the legacy **NClientV3** Java 11 framework while preserving **100% backward compatibility** with copied-over `NClientV3/Download/` libraries, SQLite `Entries.db` (v15) schemas, and ZIP backup files. It supports side-by-side installation next to NClientV3 via its distinct `applicationId` (`com.meta.reader`).

Core architectural pillars:
- **Single-Activity Fragment Host Outer Shell + Dedicated Content Screens:** `MainActivity` hosts the 4 primary tabs (`HomeTabFragment`, `FavoriteTabFragment`, `DownloadedTabFragment`, `SettingsTabFragment`) via `FragmentManager` lazy `add()` + `hide()`/`show()` with synchronous `commitNowAllowingStateLoss()` restore, stationary `MetaCurvedBottomBarView` + Monet-gradient docked **Random** button + contextual floating **Search** FAB (`MetaBottomNavController`), and session state preserved across Dark/Light/True OLED Black switches in `MainHostViewModel` (Host Mode) and `MainSubScreenViewModel` (Search/Tag Sub-Screen Mode) with zero network re-fetch. **ONLY** root `MainActivity` (in Host Mode) includes `view_meta_bottom_bar.xml`; all child/secondary Activities (`GalleryActivity`, `ZoomActivity`, `CommentActivity`, `UserProfileActivity`, `RelatedGalleriesActivity`, `TagFilterActivity`, `StatusViewerActivity`, `StatusManagerActivity`, `HistoryActivity`, `SearchActivity`, `SettingsActivity`, `OnboardingActivity`, `LoginActivity`, `ApiKeyActivity`, `PINActivity`) strictly omit the bottom navigation bar.
- **App-Wide Fluent UI + Monet Component System:** Shared `FluentDialogs` (modal confirmation bottom sheets + curated status color swatches), `FluentEmptyStateView` (animated empty/offline/error state component), ergonomic `PageSwitcher` (`48dp × 48dp` vector icon touch targets with `syncPages` vs user-driven `setActualPage` separation across Host tabs and Search/Tag Sub-Screens), `FluentPreferenceCardDecoration` (seamless grouped Fluent surface cards across `PreferenceFragmentCompat` without `@RestrictedApi`), unified `Widget.Meta.Switch` (`MaterialSwitch` with crisp OFF hairline border and Monet `colorPrimary` ON fill across Light, Dark, and OLED Settings via `@style/PreferenceThemeOverlay.Meta`), and choreographed `FluentMotion` transitions.
- **Global Static Service Locators + Pure-JVM Policy Modules:** Process-wide state lives in `Global`, `Database`, `Login`, `StatusManager`, `DownloadQueue`, `FavoriteSyncManager`, `RandomGalleryPool`, and `NotificationSettings`, while complex UI/algorithmic policies are isolated into zero-Android-dependency pure-JVM classes (`SettingsSearchIndex`, `RelatedQueryPlanner`, `SavedImageConfig`, `DownloadConcurrencyPolicy`, `LocalSortComparators`, `GalleryTagClassifier`, `GalleryDownloadTileState`, `TagFilterPolicy`, `FluentDialogs#computeQuickJumpValues`, `FluentPreferenceCardDecoration#computeRowKinds`, `OnboardingDefaults`, `ScrollFabVisibilityController`, `ReaderHudScrollStateMachine`, `ThemeHelper#resolveSwitchAction` / `resolveToggleTarget`, `PageSwitcher#shouldShow`, `InspectorV3#computePageCount`).
- **Direct SQLite Persistence:** Raw `SQLiteOpenHelper` (`DatabaseHelper`, `Entries.db` v15, 11 tables + 4 `IF NOT EXISTS` `Tags` indices created in `onCreate`/`onOpen` for sub-5ms tag filtering) accessed via nested static DAO classes in `Queries`, with zero Room/ORM overhead.
- **Dual OkHttp3 Networking + Dedicated High-Concurrency Glide Pool:**
  - `Global.client` (`maxRequests = 25/host`) with `CustomCookieJar`, `CustomInterceptor` (Cloudflare 503/403 WebView challenge recovery via Fluent `CFTokenView`), and `ApiAuthInterceptor` (`Authorization: User <jwt>` > `Authorization: Key <key>` for `/api/v2/`).
  - `MetaGlideModule` (`@GlideModule`) registers a dedicated HTTP/2 `OkHttpClient` (`maxRequests = 96`, `maxRequestsPerHost = 32`, `ConnectionPool(24, 5m)`) backed by `CustomCookieJar` (without Cloudflare WebView mutex stalls) for rapid concurrent thumbnail, cover, avatar, and reader page loading.
- **Image, Reader & Storage Pipelines:** Glide 5 (`GlideX`, `ImageDownloadUtility`, `ReaderImageOptions`, `ReaderPagePrefetcher`) + vendored `PhotoView` inside `ZoomActivity` (`ViewPager2` Paged/Vertical + `RecyclerView` Webtoon with static measured Page 1 top spacer and scroll-coupled `ReaderHudScrollStateMachine`). Single-page image exports (`PageImageSaver`) stream raw cached bytes off the main thread into MediaStore Public Gallery (`Pictures/Meta`), custom SAF folders (`DocumentFile`), or App-Private (`NClientV3/Screen/`).
- **Concurrent Background Execution:** Bounded 4-worker concurrent page downloads in `GalleryDownloaderV2` (driven by WorkManager `DownloadGalleryV2`) with global `DownloadQueue` observer fan-out to live progress rings in `GalleryActivity`, parallel directory scanning in `FakeInspector`, lazy single-threaded multi-tier related pagination in `RelatedGalleryPager`, bounded circuit-breaker random prefetching in `RandomGalleryPool`, and WorkManager workers `CreatePdfOrZip` and `ScrapeTags`.

### 1.2 Build Matrix

| Dimension | Configuration (Source Citation) |
| :--- | :--- |
| **Gradle Wrapper** | `9.9.4` (`gradle/wrapper/gradle-wrapper.properties`, SHA-256 verified) |
| **Android Gradle Plugin (AGP)** | `9.5.3` (`build.gradle.kts`) |
| **Java Source / Target** | `JavaVersion.VERSION_11` (`app/build.gradle.kts:82-85`); CI runs Temurin JDK 21 (`.github/workflows/android.yml`) |
| **Java Compiler Flags** | `-Xlint:unchecked`, `-Werror` (`build.gradle.kts`) |
| **Repositories** | `google()`, `mavenCentral()`, `https://jitpack.io` (`build.gradle.kts`) |
| **Namespace / Application ID** | `namespace = "com.maxwai.nclientv3"` (`app/build.gradle.kts:97`); `applicationId = "com.meta.reader"` (`app/build.gradle.kts:38`) |
| **Version** | `versionName = "4.5.0"`, `versionCode = 450000` (`"%d%d%02d%02d".format(4, 5, 0, 0)`) (`app/build.gradle.kts:19-23, 39-41`) |
| **SDK Targets (`compileSdk`)** | `compileSdk = 36` (`app/build.gradle.kts:36`) |
| **Product Flavor: `post28`** | Dimension `sdk`: `minSdk = 28`, `targetSdk = 36` (`app/build.gradle.kts:47-51`) |
| **Product Flavor: `pre28`** | Dimension `sdk`: `minSdk = 26`, `targetSdk = 28` (`app/build.gradle.kts:52-56`) |
| **Build Type: `release`** | `isMinifyEnabled = true`, `isShrinkResources = true`, `proguard-android-optimize.txt` + `app/proguard-rules.pro`, `versionNameSuffix = "-release"`, `resValue("string", "app_name", "Meta")`, conditionally signed via root `keystore.properties` if present (`app/build.gradle.kts:11-17, 26-35, 59-68`) |
| **Build Type: `debug`** | `applicationIdSuffix = ".debug"` (`com.meta.reader.debug`), `versionNameSuffix = "-debug"`, `resValue("string", "app_name", "Meta Debug")` (`app/build.gradle.kts:69-73`) |
| **Build Type: `RelWithDebInfo`** | `initWith(release)`, `versionNameSuffix = "-relwithdebinfo"`, `isDebuggable = true`, `isMinifyEnabled = false`, `isShrinkResources = false` (`app/build.gradle.kts:74-80`) |
| **BuildConfig & Features** | `buildConfig = true`, `resValues = true`; standard AGP fields (`BuildConfig.VERSION_NAME`, `APPLICATION_ID`, `FLAVOR`, `BUILD_TYPE`, `DEBUG`, `VERSION_CODE`) (`app/build.gradle.kts:98-101`) |
| **Gradle Properties** | `android.nonTransitiveRClass=false`, `android.useAndroidX=true`, `org.gradle.jvmargs=-Xmx1536m`, `org.gradle.warning.mode=all` (`gradle.properties`) |
| **Vector Drawables** | `vectorDrawables.useSupportLibrary = true` (`app/build.gradle.kts:42`) |
| **ProGuard / R8 Rules** | `app/proguard-rules.pro`: `-keepnames class ** { *; }`, `-keepattributes SourceFile,LineNumberTable`, `-ignorewarnings`, Glide `GlideModule`/`AppGlideModule`/`ImageHeaderParser$**` keep rules, `-dontwarn VideoDecoder` |
| **Lint & Testing** | `lint { abortOnError = false; checkReleaseBuilds = false; disable += "RestrictedApi" }`; `enableAndroidTest = false`; `unitTests.isReturnDefaultValues = true` (`app/build.gradle.kts:86-90, 106-110, 150-152`) |
| **Custom APK Renaming Task** | `CreateRenamedApk` copies variant APK to `Meta_<version>[_pre28][_debug|_relwithdebinfo].apk` and mirrors non-debug APKs into `app/build/outputs/apk/release/` (`app/build.gradle.kts:122-149, 187-213`) |

### 1.3 Complete Dependency Table

| Artifact | Version | Scope | Exact Role in Codebase |
| :--- | :--- | :--- | :--- |
| `com.android.tools.build:gradle` | `9.5.3` | `classpath` | Android Gradle Plugin (`build.gradle.kts`) |
| `androidx.appcompat:appcompat` | `1.8.0` | `implementation` | `AppCompatActivity`, `Toolbar`, `PopupMenu`, `AppCompatDelegate` (night mode & per-app locales), `AlertDialog` |
| `androidx.cardview:cardview` | `1.0.0` | `implementation` | Legacy compatibility `CardView` style baseline (`BlackCardView` / `MetaCardViewDefault`) |
| `androidx.constraintlayout:constraintlayout` | `2.2.2` | `implementation` | Deterministic aspect-ratio card framing (`100:140`), `ZoomActivity`, `CommentActivity`, `MultichoiceAdapter`, `content_main` |
| `androidx.documentfile:documentfile` | `1.1.0` | `implementation` | SAF tree persistence (`DocumentFile.fromTreeUri`) for configurable custom saved-image folder (`PageImageSaver`, `OnboardingActivity`, `SettingsTabFragment`, `SettingsActivity`) |
| `androidx.fragment:fragment` | `1.9.1` | `implementation` | Single-Activity tab fragments (`HomeTabFragment`, `FavoriteTabFragment`, `DownloadedTabFragment`, `SettingsTabFragment`), `ZoomFragment`, `TagTypePage`, `PlaceholderFragment`, `GeneralPreferenceFragment`, transitive `ViewModel`/`ViewModelProvider` |
| `androidx.preference:preference` | `1.2.1` | `implementation` | `PreferenceFragmentCompat`, `ListPreference`, `SwitchPreferenceCompat` (using `preference_meta_switch.xml`), `SeekBarPreference` (`preference_meta_seekbar.xml`), `PreferencePositionCallback` (`res/xml/settings*.xml`) |
| `androidx.viewpager2:viewpager2` | `1.1.0` | `implementation` | `ViewPager2` + `FragmentStateAdapter` in `ZoomActivity`, `OnboardingActivity` (7-step wizard), `TagFilterActivity`, `StatusViewerActivity` |
| `androidx.recyclerview:recyclerview` | `1.4.0` | `implementation` | All feeds/grids, `DiffUtil` in `FavoriteAdapter`, `CustomGridLayoutManager`, `CustomLinearLayoutManager`, `WebtoonAdapter`, `FluentPreferenceCardDecoration`, `SettingsTabFragment` search results |
| `androidx.work:work-runtime` | `2.12.0` | `implementation` | `WorkManager` / `OneTimeWorkRequest` / `Worker` for `DownloadGalleryV2`, `CreatePdfOrZip`, `ScrapeTags` |
| `androidx.core:core-splashscreen` | `1.2.0` | `implementation` | Declared in `app/build.gradle.kts:166`; platform `android:windowSplashScreenBackground` configured in `styles.xml` |
| `androidx.swiperefreshlayout:swiperefreshlayout` | `1.2.0` | `implementation` | Pull-to-refresh across `HomeTabFragment`, `FavoriteTabFragment`, `DownloadedTabFragment`, `RelatedGalleriesActivity`, `CommentActivity`, `BaseActivity`, `PlaceholderFragment` |
| `androidx.biometric:biometric` | `1.1.0` | `implementation` | `BiometricPrompt` + `BiometricManager` (`BIOMETRIC_WEAK \| DEVICE_CREDENTIAL`) in `PINActivity` and `GeneralPreferenceFragment` |
| `com.google.android.material:material` | `1.14.0` | `implementation` | `Theme.Material3.DayNight.NoActionBar`, `DynamicColors.applyToActivitiesIfAvailable`, `BottomSheetDialog`, `MaterialCardView`, `MaterialButton`, `MaterialAlertDialogBuilder`, `MaterialSwitch` (`Widget.Meta.Switch`), `CircularProgressIndicator`, `TextInputLayout`, `Snackbar`, `TabLayout`, `Chip`/`ChipGroup` |
| `com.github.bumptech.glide:glide` | `5.0.7` | `implementation` | Image loading, disk/memory caching, `Rotate`, `GifDrawable`, `.circleCrop()`, `.fitCenter()`, `.preload()`, `.downloadOnly()` (`GlideX`, `ImageDownloadUtility`, `ReaderImageOptions`, `ReaderPagePrefetcher`, `PageImageSaver`) |
| `com.github.bumptech.glide:okhttp3-integration` | `5.0.7@aar` | `implementation` | `OkHttpUrlLoader.Factory` registered inside `MetaGlideModule` with custom high-concurrency `OkHttpClient` |
| `com.github.bumptech.glide:compiler` | `5.0.7` | `annotationProcessor` | Generates `GeneratedAppGlideModuleImpl` binding `MetaGlideModule` at compile time |
| `com.squareup.okhttp3:okhttp-urlconnection` | `5.4.0` | `implementation` | OkHttp3 HTTP/2 transport (`OkHttpClient`, `ConnectionPool`, `Dispatcher`, `Request`, `Response`, `Cookie`, `Interceptor`, `HttpUrl`) |
| `com.github.franmontiel:PersistentCookieJar` | `v1.0.1` | `implementation` | `ClearableCookieJar`, `SetCookieCache`, `SharedPrefsCookiePersistor` wrapped by `CustomCookieJar` (via JitPack) |
| `org.jsoup:jsoup` | `1.24.1` | `implementation` | HTML DOM parsing solely in `loginapi.User#createUser` (`span.username`, `img.nav-avatar`) |
| `com.github.yukuku:ambilwarna` | `2.0.1` | `implementation` | HSV color picker (`AmbilWarnaDialog`) paired with `FluentDialogs#populateColorSwatches` for custom reading statuses (`GalleryActivity`, `StatusManagerAdapter`) |
| `me.zhanghai.android.fastscroll:library` | `1.3.0` | `implementation` | Fluent-styled `FastScrollerBuilder` applied once per `RecyclerView` via `Global#applyFastScroller` (`R.id.meta_fast_scroller_applied` guard) |
| `junit:junit` | `4.13.2` | `testImplementation` | 22 pure-JVM JUnit 4 unit test suites (**101 tests**) |

### 1.4 Localization & Resource Pipeline
- **Crowdin Integration (`crowdin.yml`):** Maps `/app/src/main/res/values/strings.xml` to `/app/src/main/res/values-%android_code%/%original_file_name%` with `translate_attributes: 0`.
- **Fork-Safe String Isolation:**
  - `res/values/meta_ui.xml`: All Meta-specific strings (bottom nav labels, 8-section Settings Hub, Onboarding wizard, Gallery Detail & live download ring states, Reader HUD, Contextual Search, Related Galleries engine, Saved-Image folder, Random flow, Fluent sheets/empty states, Auth/Security chrome, and `R.id.meta_fast_scroller_applied`), isolated from Crowdin-managed `strings.xml`.
  - `res/values/favorite_sync.xml` & `res/values/favorites_toolbar.xml`: Fork-specific strings translated across all 13 locale directories.
- **Per-App Locale Configuration:**
  - `app/src/main/res/resources.properties` sets `unqualifiedResLocale=en-US`.
  - `generateLocaleConfig = true` generates `_generated_res_locale_config.xml`; `bundle.language.enableSplit = false` bundles all locales in every APK/AAB.
  - `AppLocalesMetadataHolderService` (`autoStoreLocales=true`) handles Android <13 locale storage.
  - `GeneralPreferenceFragment#getLocaleListFromXml` populates the language `ListPreference` and applies changes via `AppCompatDelegate.setApplicationLocales(...)`; `MainActivity#onResume` syncs back to `Settings["key_language"]`.
- **Resource Qualifiers:** 13 locale directories (`values/`, `ar-rSA`, `de-rDE`, `es-rES`, `fr-rFR`, `it-rIT`, `ja-rJP`, `pt-rBR`, `ru-rRU`, `tr-rTR`, `uk-rUA`, `zh-rCN`, `zh-rTW`), plus `values-night/` (`colors.xml`, `styles.xml`), `values-w820dp/dimens.xml`, `res/color/` (3 Fluent switch state lists), `drawable-night/`, `anim/` (Fluent tab/child/gallery animations), and `layout-land/`.

---

## 2. Repository Layout & Complete Package Map

### 2.1 Annotated Repository Tree

```text
F:\NClientV3
├── .editorconfig                          # UTF-8, 4-space indent, LF
├── .gitignore                             # Excludes .gradle, build, local.properties, keystore.properties, *.jks, *.keystore
├── .github/
│   ├── dependabot.yml                     # Weekly updates for gradle (/), pip (/scripts), github-actions (/)
│   ├── ISSUE_TEMPLATE/                    # bug_report.yaml, feature_request.yaml, config.yml
│   ├── PULL_REQUEST_TEMPLATE.md
│   └── workflows/
│       ├── android.yml                    # CI: JDK 21, testPost28DebugUnitTest, assembleDebug, bundleDebug, lintPost28Debug
│       ├── dependencies.yml               # Checks Dependency Graph SBOM API (HTTP 200) before gradle/actions/dependency-submission@v6
│       └── update_data.yml                # Weekly cron (Sun 01:42 UTC) running scripts/update_tags.py -> PR (reviewer: ntlinhkana)
├── CODEBASE_ARCHITECTURE.md               # This ground-truth architecture reference
├── DCO / LICENSE / README.md / SECURITY.md
├── build.gradle.kts                       # Root Gradle buildscript (AGP 9.5.3), repos, -Xlint:unchecked -Werror
├── settings.gradle.kts                    # Single module: include(":app")
├── gradle.properties                      # AndroidX, nonTransitiveRClass=false, heap 1536m
├── crowdin.yml                            # Crowdin translation mapping for strings.xml
├── gradlew / gradlew.bat                  # Gradle wrapper scripts
├── gradle/wrapper/
│   ├── gradle-wrapper.jar
│   └── gradle-wrapper.properties          # Gradle 9.9.4 + SHA-256
├── data/
│   ├── tags.json                          # Minified JSON array of tags [id, name, count, category]
│   ├── tagsPretty.json                    # 4-space indented mirror of tags.json
│   └── tagsVersion                        # Monotonic integer version string
├── docs/
│   ├── openapi.json                       # Vendored nhentai API v2 OpenAPI 3.1.0 spec (v2.0.0+71a8966, 89 paths, 117 schemas)
│   └── images/phoneScreenshots/           # README screenshots
├── scripts/
│   ├── apiref.py                          # Stdlib CLI to search/inspect/refresh docs/openapi.json
│   ├── update_tags.py                     # Rate-limited scraper updating data/tags*.json & data/tagsVersion
│   └── requirements.txt                   # ratelimit~=2.2.1, requests~=2.34.2
└── app/
    ├── .gitignore                         # /build
    ├── build.gradle.kts                   # Meta applicationId, flavors (post28/pre28), buildTypes, deps, CreateRenamedApk
    ├── proguard-rules.pro                 # R8 keep rules for stack traces and Glide/MetaGlideModule
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml        # Permissions, CrashApplication, 22 Activities, 2 aliases, FileProvider, locale service
        │   ├── java/com/maxwai/nclientv3/ # 173 Java source files across 29 packages (37,211 LOC)
        │   └── res/                       # anim, 3 color selectors, drawables, 71 layouts, 11 menus, 13 locales, 6 xml configs
        └── test/java/com/maxwai/nclientv3/ # 22 JUnit 4 pure-JVM test suites (1,763 LOC, 101 tests)
```

### 2.2 Exhaustive Java Package Map (All 29 Main Packages + 8 Test Packages)

| Package | Files | Responsibility | Complete Class Inventory | Inbound Dependencies (Callers) | Outbound Dependencies (Callees) |
| :--- | :---: | :--- | :--- | :--- | :--- |
| `com.maxwai.nclientv3` | 22 | All Android `Activity` screens, Single-Activity Tab Host (`MainActivity`), 7-step `OnboardingActivity`, `RelatedGalleriesActivity`, and thin `/random` & Random Favorite trampolines | `ApiKeyActivity`, `BookmarkActivity`, `CommentActivity`, `CopyToClipboardActivity`, `FavoriteActivity`, `GalleryActivity`, `HistoryActivity`, `LocalActivity`, `LoginActivity`, `MainActivity`, `OnboardingActivity`, `PINActivity`, `RandomActivity`, `RandomFavoriteActivity`, `RelatedGalleriesActivity`, `SearchActivity`, `SettingsActivity`, `StatusManagerActivity`, `StatusViewerActivity`, `TagFilterActivity`, `UserProfileActivity`, `ZoomActivity` | `AndroidManifest`, `adapters`, `api.comments`, `api.local`, `async.database.export`, `async.downloader`, `components.fragments`, `components.views`, `ui.main`, `settings` | `adapters`, `api.*`, `async.*`, `components.*`, `files`, `loginapi`, `settings`, `ui.main`, `utility` |
| `com.maxwai.nclientv3.adapters` | 15 | `RecyclerView` adapters, shared `GalleryCardBinder`, ViewHolders for lists, detail (with live download ring payloads), comments (avatars + Staff badge), downloads (grid cards + active-download gallery link), tags (2-column tri-state cards), statuses, profile carousels, and webtoon reader | `BookmarkAdapter`, `CommentAdapter`, `FavoriteAdapter`, `GalleryAdapter`, `GalleryCardBinder`, `GenericAdapter`, `HistoryAdapter`, `ListAdapter`, `LocalAdapter`, `RecentCommentAdapter`, `RecentFavoriteAdapter`, `StatusManagerAdapter`, `StatusViewerAdapter`, `TagsAdapter`, `WebtoonAdapter` | Root Activities, `components.fragments.*`, `api.comments.CommentsFetcher`, `api.local.FakeInspector`, `components.widgets.TagTypePage`, `ui.main.PlaceholderFragment` | Root Activities, `api.*`, `async.*`, `components.*`, `files`, `github.chrisbanes.photoview`, `settings`, `utility` |
| `com.maxwai.nclientv3.api` | 5 | Primary REST API v2 fetcher (`InspectorV3`), bounded random prefetch pool (`RandomGalleryPool`), tag-weighted related planner & lazy pager (`RelatedQueryPlanner`, `RelatedGalleryPager` with online seed + tag fallback), and lightweight list entity | `InspectorV3`, `RandomGalleryPool`, `RelatedGalleryPager`, `RelatedQueryPlanner`, `SimpleGallery` | Root Activities, `components.fragments.HomeTabFragment`, `adapters`, `api.components`, `async`, `async.downloader`, `async.database`, `components.classes` | `api.components`, `api.enums`, `api.local`, `async.database`, `components.classes`, `files`, `settings`, `utility`, OkHttp3 |
| `com.maxwai.nclientv3.api.comments` | 4 | Gallery comment & poster models (with `isStaff`/`isSuperuser`), paginated comment fetcher (with failure propagation), and comment count fetcher | `Comment`, `CommentCountFetcher`, `CommentsFetcher`, `User` | `CommentActivity`, `adapters.CommentAdapter` | `CommentActivity`, `adapters.CommentAdapter`, `settings.Global`, `utility`, OkHttp3 |
| `com.maxwai.nclientv3.api.components` | 7 | Core domain models (`Gallery`, `GalleryData`, `GenericGallery`, `Page`, `Ranges`, `Tag`, `TagList`) and serialization/URL helpers | `Gallery`, `GalleryData`, `GenericGallery`, `Page`, `Ranges`, `Tag`, `TagList` | Virtually every package across UI, adapters, API, database, downloader, settings | `api.SimpleGallery`, `api.enums`, `async.database`, `components.classes.Size`, `files`, `settings.Global`, `utility`, OkHttp3 |
| `com.maxwai.nclientv3.api.enums` | 8 | Typed constants/enums for API requests, image roles, languages, sort orders (`SortType` with preference serialization & fixed substring match), tag metadata, and title preferences | `ApiRequestType`, `ImageType`, `Language`, `SortType`, `SpecialTagIds`, `TagStatus`, `TagType`, `TitleType` | All layers (`api`, `adapters`, `async`, `components`, `files`, `loginapi`, `settings`, root Activities) | `R.string` only (leaf layer) |
| `com.maxwai.nclientv3.api.local` | 4 | Parallel offline scanner (`FakeInspector`), disk-backed gallery model with precomputed sort keys (`LocalGallery`), `O(1)` sort comparators (`LocalSortComparators`), and bitmask sort type | `FakeInspector`, `LocalGallery`, `LocalSortComparators`, `LocalSortType` | `LocalActivity`, `components.fragments.DownloadedTabFragment`, `adapters.GalleryAdapter`, `adapters.LocalAdapter`, `api.InspectorV3`, `async.MetadataFetcher`, `async.converters.CreatePdfOrZip`, `async.downloader.GalleryDownloaderV2`, `settings.Global` | `LocalActivity`, `adapters.LocalAdapter`, `api.components`, `api.enums`, `components.ThreadAsyncTask`, `components.classes.Size`, `files`, `utility` |
| `com.maxwai.nclientv3.api.users` | 2 | Public user profile model (`RecentFavorite`, `RecentComment`) and HTTP fetcher | `UserProfile`, `UserProfileFetcher` | `UserProfileActivity`, `adapters.RecentCommentAdapter`, `adapters.RecentFavoriteAdapter` | `settings.Global`, `utility`, OkHttp3 |
| `com.maxwai.nclientv3.async` | 3 | Background maintenance jobs: legacy metadata backfill (`MetadataFetcher`), GitHub tag catalog sync (`ScrapeTags`), and guarded upstream update checker (`VersionChecker`) | `MetadataFetcher`, `ScrapeTags`, `VersionChecker` | `MainActivity`, `OnboardingActivity`, `components.views.GeneralPreferenceFragment`, `components.widgets.TagTypePage` | `api.InspectorV3`, `api.components`, `api.enums`, `api.local`, `async.database`, `settings.Global`, `utility`, WorkManager, OkHttp3 |
| `com.maxwai.nclientv3.async.converters` | 1 | WorkManager `Worker` exporting a `LocalGallery` to `.pdf` or `.zip` (`FLAG_IMMUTABLE` safe, ensures `ZIPFOLDER.mkdirs()`) | `CreatePdfOrZip` | `LocalActivity`, `components.fragments.DownloadedTabFragment`, `adapters.LocalAdapter` | `api.local.LocalGallery`, `settings.Global`, `settings.NotificationSettings`, `utility.LogUtility`, WorkManager, `FileProvider` |
| `com.maxwai.nclientv3.async.database` | 2 | `SQLiteOpenHelper` schema/migrations (`DatabaseHelper`, v15) and all SQLite table queries (`Queries`, 12 nested classes including `DownloadTable#isDownloading`) | `DatabaseHelper`, `Queries` | `CrashApplication`, `settings.*`, `api.*`, `adapters.*`, `async.*`, `components.*`, root Activities | `api.InspectorV3`, `api.SimpleGallery`, `api.components`, `api.enums`, `async.downloader`, `components.classes.Bookmark`, `components.status`, `settings`, `utility` |
| `com.maxwai.nclientv3.async.database.export` | 3 | Full DB + SharedPreferences ZIP backup exporter, ZIP importer with legacy-format detector, and worker `Thread` | `Exporter`, `Importer`, `Manager` | `SettingsActivity` | `SettingsActivity`, `async.database.Queries`, `settings.Database`, `utility.LogUtility` |
| `com.maxwai.nclientv3.async.downloader` | 7 | Concurrent 4-worker gallery download engine with bounded exponential backoff, atomic `.part` writes, and global observer propagation via `DownloadQueue` | `DownloadConcurrencyPolicy`, `DownloadGalleryV2`, `DownloadObserver`, `DownloadQueue`, `GalleryDownloaderManager`, `GalleryDownloaderV2`, `PageChecker` | `CrashApplication`, `FavoriteActivity`, `components.fragments.FavoriteTabFragment`, `GalleryActivity`, `LocalActivity`, `adapters.LocalAdapter`, `async.database.Queries`, `components.views.RangeSelector` | `GalleryActivity`, `api.InspectorV3`, `api.SimpleGallery`, `api.components`, `api.local`, `async.database`, `settings`, `utility`, WorkManager, OkHttp3 |
| `com.maxwai.nclientv3.components` | 5 | Cross-cutting infra: Cloudflare cookie poller, host-filtered cookie jar, safe Glide wrapper, `@GlideModule` high-concurrency HTTP/2 image pool (`MetaGlideModule`), thread-based AsyncTask | `CookieInterceptor`, `CustomCookieJar`, `GlideX`, `MetaGlideModule`, `ThreadAsyncTask` | `settings.CustomInterceptor`, `settings.Global`, `settings.Login`, `api.local.FakeInspector`, `adapters.*`, `components.views.*`, `utility.*`, Glide generated module | `components.activities.GeneralActivity`, `components.views.CFTokenView`, `settings.Global`, `utility`, Glide, OkHttp3, PersistentCookieJar |
| `com.maxwai.nclientv3.components.activities` | 3 | Custom `Application` (`CrashApplication` with Monet `DynamicColors` & canvas-matched insets) and base Activities (`GeneralActivity`, `BaseActivity`) | `CrashApplication`, `GeneralActivity`, `BaseActivity` | `AndroidManifest`, all 22 root Activities, `components.CookieInterceptor`, `adapters.ListAdapter`, `components.views.GeneralPreferenceFragment` | `async.database`, `async.downloader`, `components.views.CFTokenView`, `components.widgets.CustomGridLayoutManager`, `settings`, `utility.ThemeHelper`, `utility.network` |
| `com.maxwai.nclientv3.components.classes` | 4 | Value objects & generic multichoice adapter: `Bookmark`, `History`, `Size`, `MultichoiceAdapter` | `Bookmark`, `History`, `MultichoiceAdapter`, `Size` | `adapters.BookmarkAdapter`, `adapters.HistoryAdapter`, `adapters.LocalAdapter`, `api.components.*`, `api.local.LocalGallery`, `async.database.Queries`, `LocalActivity`, `components.fragments.DownloadedTabFragment` | `api.InspectorV3`, `api.components.Tag`, `api.enums`, `async.database.Queries`, `utility.LogUtility` |
| `com.maxwai.nclientv3.components.fragments` | 4 | Primary tab fragments hosted via `hide()`/`show()` inside `MainActivity` Single-Activity shell | `DownloadedTabFragment`, `FavoriteTabFragment`, `HomeTabFragment`, `SettingsTabFragment` | `MainActivity` | Root Activities, `adapters.*`, `api.*`, `async.*`, `components.viewmodel`, `components.views`, `components.widgets`, `loginapi.User`, `settings.*`, `utility.*` |
| `com.maxwai.nclientv3.components.launcher` | 2 | Empty marker classes for `<activity-alias>` real vs Calculator disguise icons | `LauncherCalculator`, `LauncherReal` | `AndroidManifest`, `components.views.GeneralPreferenceFragment` | None (empty marker classes) |
| `com.maxwai.nclientv3.components.status` | 2 | Custom reading-status model and in-memory registry synced with SQLite | `Status`, `StatusManager` | `GalleryActivity`, `adapters.GalleryAdapter`, `adapters.StatusManagerAdapter`, `StatusViewerActivity`, `async.database.*`, `ui.main.SectionsPagerAdapter` | `async.database.Queries` |
| `com.maxwai.nclientv3.components.viewmodel` | 2 | Retained session `ViewModel`s: `MainHostViewModel` (active tab, Home feed/sort/pagination/scroll, Favorite filter/page, Local scan cache) and `MainSubScreenViewModel` (Search/Tag Sub-Screen dataset, sort, pagination, query/tags/ranges, scroll offset, request generation) preserving state across Dark/Light/OLED switches with zero network re-fetch | `MainHostViewModel`, `MainSubScreenViewModel` | `MainActivity`, `components.fragments.*` | `api.SimpleGallery`, `api.components.*`, `api.enums.SortType`, `api.local.LocalGallery`, `components.views.MetaBottomNavController` |
| `com.maxwai.nclientv3.components.views` | 9 | Compound views, fragments & decorators: Fluent Cloudflare WebView chrome (`CFTokenView`), reusable `FluentEmptyStateView`, grouped settings `FluentPreferenceCardDecoration`, `GeneralPreferenceFragment`, stationary bottom-nav (`MetaBottomNavController`, `MetaCurvedBottomBarView`), ergonomic `PageSwitcher`, Fluent `RangeSelector` sheet, `ZoomFragment` | `CFTokenView`, `FluentEmptyStateView`, `FluentPreferenceCardDecoration`, `GeneralPreferenceFragment`, `MetaBottomNavController`, `MetaCurvedBottomBarView`, `PageSwitcher`, `RangeSelector`, `ZoomFragment` | `MainActivity`, `GeneralActivity`, `SettingsActivity`, `FavoriteActivity`, `CommentActivity`, `GalleryActivity`, `UserProfileActivity`, `HistoryActivity`, `StatusViewerActivity`, `StatusManagerActivity`, `ZoomActivity`, `components.fragments.*`, `components.CookieInterceptor` | Root Activities, `api.components`, `async`, `async.downloader`, `components.*`, `files`, `github.chrisbanes.photoview`, `settings`, `utility` |
| `com.maxwai.nclientv3.components.widgets` | 7 | Custom widgets & layout managers (`ChipTag`, `CustomGridLayoutManager`, `CustomLinearLayoutManager`, `CustomSearchView`, `TagTypePage`, unused `CustomImageView`, `CustomSwipe`) | `ChipTag`, `CustomGridLayoutManager`, `CustomImageView`, `CustomLinearLayoutManager`, `CustomSearchView`, `CustomSwipe`, `TagTypePage` | Root Activities, `components.fragments.*`, `adapters`, `components.activities.BaseActivity`, `ui.main.PlaceholderFragment` | `TagFilterActivity`, `adapters.TagsAdapter`, `api.components.Tag`, `api.enums`, `async.ScrapeTags`, `settings`, `utility.LogUtility` |
| `com.maxwai.nclientv3.files` | 2 | On-disk downloaded gallery directory scanner (`GalleryFolder`, widened `^\.(\d+)$` ID pattern) and `Parcelable` `PageFile` | `GalleryFolder`, `PageFile` | `ZoomActivity`, `adapters.GalleryAdapter`, `adapters.WebtoonAdapter`, `api.components.*`, `api.local.LocalGallery`, `components.views.ZoomFragment` | `api.enums.SpecialTagIds`, `settings.Global` |
| `com.maxwai.nclientv3.github.chrisbanes.photoview` | 13 | Vendored Chris Banes `PhotoView` pinch-zoom/pan/fling library | `Compat`, `CustomGestureDetector`, `OnGestureListener`, `OnMatrixChangedListener`, `OnOutsidePhotoTapListener`, `OnPhotoTapListener`, `OnScaleChangedListener`, `OnSingleFlingListener`, `OnViewDragListener`, `OnViewTapListener`, `PhotoView`, `PhotoViewAttacher`, `Util` | `adapters.GalleryAdapter`, `adapters.WebtoonAdapter`, `components.views.ZoomFragment`, XML layouts | Android framework & `AppCompatImageView` only |
| `com.maxwai.nclientv3.loginapi` | 2 | Logged-in account session helpers: Jsoup-scraped `User` (with closed responses & non-200 guard) and `/api/v2/blacklist` tag sync `LoadTags` | `LoadTags`, `User` | `LoginActivity`, `settings.Login`, `components.fragments.SettingsTabFragment`, `UserProfileActivity`, `OnboardingActivity` | `api.components.Tag`, `api.enums.TagType`, `settings.Global`, `settings.Login`, `utility`, Jsoup, OkHttp3 |
| `com.maxwai.nclientv3.settings` | 15 | Global config/state hub (`Global`), auth/interceptors, throttled login lifecycle, unified favorites (with offline remove fallback) & 2-way sync, configurable saved-image folder policy (`SavedImageConfig`), pre-indexed 8-section Settings search (`SettingsSearchIndex`), tag prefs, notifications, Fluent `DefaultDialogs` sheets | `ApiAuthInterceptor`, `AuthCredentials`, `AuthRequest`, `AuthStore`, `CustomInterceptor`, `Database`, `DefaultDialogs`, `Favorites`, `FavoriteSyncManager`, `Global`, `Login`, `NotificationSettings`, `SavedImageConfig`, `SettingsSearchIndex`, `TagV2` | Virtually all packages across the application | `CopyToClipboardActivity`, `FavoriteActivity`, `api.*`, `async.database.Queries`, `components.*`, `loginapi.*`, `utility.*`, OkHttp3, PersistentCookieJar, FastScroller |
| `com.maxwai.nclientv3.ui.main` | 2 | `StatusViewerActivity` `ViewPager2` adapter (with dynamic refresh & status count titles) and per-status gallery grid fragment (`FluentEmptyStateView` + cursor cleanup) | `PlaceholderFragment`, `SectionsPagerAdapter` | `StatusViewerActivity` | `StatusViewerActivity`, `adapters.StatusViewerAdapter`, `async.database.Queries`, `components.status.StatusManager`, `components.views.FluentEmptyStateView`, `components.widgets.CustomGridLayoutManager`, `settings.Global` |
| `com.maxwai.nclientv3.utility` | 17 | Fluent modal sheets (`FluentDialogs`), motion & unified theme controller (`ThemeHelper`), 5-state live download ring resolver (`GalleryDownloadTileState`), `O(1)` tag classifier/creator resolver, deduplicated tag-filter policy (`TagFilterPolicy`), concurrent Glide image loader & avatar monogram builder, reader cache-key & sliding-window prefetcher, async MediaStore/SAF/private page saver, scroll-aware FAB & reader HUD state machines, onboarding defaults, URL/host/file helpers | `CSRFGet`, `FluentDialogs`, `FluentMotion`, `GalleryDownloadTileState`, `GalleryTagClassifier`, `ImageDownloadUtility`, `IntentUtility`, `LogUtility`, `OnboardingDefaults`, `PageImageSaver`, `ReaderHudScrollStateMachine`, `ReaderImageOptions`, `ReaderPagePrefetcher`, `ScrollFabVisibilityController`, `TagFilterPolicy`, `ThemeHelper`, `Utility` | Virtually all packages | `api.components.*`, `components.GlideX`, `settings.*`, Glide, OkHttp3, `DocumentFile`, `FileProvider` |
| `com.maxwai.nclientv3.utility.network` | 1 | Live Wi-Fi vs Cellular transport tracker & `isOnline(Context)` check via `ConnectivityManager` | `NetworkUtil` | `CrashApplication`, `GalleryActivity`, `settings.Global`, `settings.Favorites` | `utility.LogUtility` |
| **Unit Tests** *(8 packages under `app/src/test/java`)* | 22 | Pure-JVM JUnit 4 verification (**101 tests**) | `OnboardingLogicTest`, `RandomFlowTest`, `ReaderHudBehaviorTest`, `RelatedGalleriesContractTest`, `SearchActivityTagSelectionTest`, `Task3PerformanceTest`, `api.RelatedQueryPlannerTest`, `api.enums.SortTypeTest`, `components.viewmodel.MainHostViewModelTest`, `components.viewmodel.MainSubScreenViewModelTest`, `components.views.SubScreenPaginationPolicyTest`, `files.IdFilePatternTest`, `settings.FavoriteSyncManagerTest`, `settings.SavedImageConfigTest`, `settings.SettingsSearchIndexTest`, `utility.FluentDialogsTest`, `utility.GalleryDownloadTileStateTest`, `utility.GalleryTagClassifierTest`, `utility.ReaderHudScrollStateMachineTest`, `utility.TagFilterPolicyTest`, `utility.ThemeSwitchPolicyTest`, `utility.UtilityHostTest` | Gradle `testPost28DebugUnitTest` | Tested main classes |

---

## 3. High-Level Architecture & Concurrency Model

### 3.1 System Architecture Diagram

```mermaid
flowchart TB
    subgraph OuterShell["Single-Activity Outer Shell (MainActivity + MainHostViewModel)"]
        NavBar["MetaBottomNavController + MetaCurvedBottomBarView (Docked Random + Contextual Search FAB)"]
        HomeF["HomeTabFragment (Sort Chips + Feed + Ergonomic PageSwitcher)"]
        FavF["FavoriteTabFragment (2-Way Sync + Inline Filter + Unified Random Favorite)"]
        DownF["DownloadedTabFragment (Grid Cards + Active-Download Gallery Link + Quick Pills)"]
        SetF["SettingsTabFragment (Account Card + Inline Search + 8-Section Fluent Grouped Cards)"]
    end

    subgraph ContentScreens["Dedicated Child & Setup Screens (Bottom Bar Strictly Hidden)"]
        Onb["OnboardingActivity (7-Step Skippable Wizard)"]
        Search["SearchActivity (Fluent Bar + Pre-Populated Refine + Tri-State '+' Panel)"]
        Detail["GalleryActivity (1-Icon Toolbar + 5-Tile Bar w/ Live Download Ring + Random Shuffle)"]
        Rel["RelatedGalleriesActivity (Infinite Scroll 4+ Pages w/ Online Seed Fallback)"]
        Reader["ZoomActivity (Fluent Top Header + Scroll-Coupled HUD + ViewPager2 / Webtoon)"]
        Community["CommentActivity (Avatars + Staff Pill + FluentEmptyState) / UserProfileActivity (Hero Card + Uncropped Carousels)"]
        Discovery["TagFilterActivity (Frameless Header + Floating Search FAB + Indexed 2-Col Tabs) / StatusViewerActivity / StatusManagerActivity / HistoryActivity"]
        AuthUI["LoginActivity (HTTPS Pill Chrome) / ApiKeyActivity (2-Step Masked Card) / PINActivity / CFTokenView"]
    end

    subgraph Domain["Domain Managers, Policies & Shared Fluent Chrome"]
        VM["MainHostViewModel + MainSubScreenViewModel (Zero-Refetch Host & Sub-Screen Retention)"]
        Global["Global + ThemeHelper + FluentMotion + FluentDialogs + FluentEmptyStateView"]
        Login["Login (Throttled) + AuthStore + Favorites (Offline-Safe) + FavoriteSyncManager"]
        Policies["RelatedQueryPlanner / SettingsSearchIndex / SavedImageConfig / GalleryTagClassifier / GalleryDownloadTileState / TagFilterPolicy / ScrollFabVisibilityController / ReaderHudScrollStateMachine"]
    end

    subgraph Network["Dual OkHttp3 Networking & Discovery Layer"]
        ApiHttp["Global.client (25/host, CustomCookieJar, CustomInterceptor -> CFTokenView, ApiAuthInterceptor)"]
        ImgHttp["MetaGlideModule OkHttpClient (96 max / 32 per host, HTTP/2 ConnectionPool, CustomCookieJar)"]
        Fetchers["InspectorV3 / RandomGalleryPool (3-item buffer) / RelatedGalleryPager / CommentsFetcher / UserProfileFetcher / LoadTags"]
    end

    subgraph Media["Image & Reader Engine"]
        Glide["Glide 5 + GlideX + ImageDownloadUtility (fitCenter uncropped covers + circular avatars)"]
        Prefetch["ReaderImageOptions + ReaderPagePrefetcher (Sliding Window)"]
        Saver["PageImageSaver (Raw-Byte Copy -> MediaStore / SAF DocumentFile / Private)"]
        Photo["Vendored PhotoView / PhotoViewAttacher"]
    end

    subgraph Storage["Storage, Database & Workers"]
        DB["Database -> DatabaseHelper -> Queries (Entries.db v15, 11 SQLite Tables)"]
        Prefs["SharedPreferences (Settings, ScrapedTags, History, Auth, UserToken, Login)"]
        Disk["NClientV3/{Download,Screen,PDF,ZIP,Update,Torrents,Backup} + Pictures/Meta + SAF"]
        Workers["DownloadGalleryV2 (4-worker concurrent pool + Global DownloadObserver) / CreatePdfOrZip / ScrapeTags / FakeInspector (4-thread parallel scan)"]
    end

    OuterShell --> VM
    OuterShell --> ContentScreens
    OuterShell --> Domain
    ContentScreens --> Domain
    ContentScreens --> Fetchers
    Reader --> Photo
    Reader --> Prefetch --> Glide
    Reader --> Saver --> Disk
    Glide --> ImgHttp
    Fetchers --> ApiHttp
    Domain --> DB
    Domain --> Prefs
    Login --> ApiHttp
    Workers --> ApiHttp
    Workers --> DB
    Workers --> Disk
```

### 3.2 Threading & Asynchronous Execution Model

1. **Bounded `ExecutorService` Pools:**
   - `GalleryDownloaderV2`: Bounded `Executors.newFixedThreadPool(workerCount)` (up to `4` workers via `DownloadConcurrencyPolicy`) draining a `ConcurrentLinkedQueue<Integer>` of page numbers with bounded exponential backoff (`250ms..4000ms`, max 4 retries) and atomic `.part` -> `renameTo` writes.
   - `FakeInspector`: Bounded `Executors.newFixedThreadPool(min(4, dirs.length))` scanning `NClientV3/Download/` subdirectories in parallel and precomputing sort keys inside `LocalGallery`.
   - `PageImageSaver`: Dedicated single-thread `SAVE_EXECUTOR` performing raw-byte copies from local `PageFile` or `Glide.with(appContext).downloadOnly().submit().get()` off the main thread.
   - `RelatedGalleriesActivity` (`pagerExecutor`): Single-thread executor driving `RelatedGalleryPager#loadNextPage()` sequentially (max 2 HTTP requests per logical page, `150ms` spacing) to avoid nhentai rate-limit bursts.
   - `GalleryActivity` / `ZoomActivity` / `OnboardingActivity` (`ioExecutor` / `dbExecutor`): Dedicated single-thread executors for SQLite reads/writes (`ResumeTable`, `StatusMangaTable`, `HistoryTable`, `TagTable`, `FavoriteTable`), guarded by atomic generation counters (`metadataGeneration`) to discard stale callbacks on rapid swaps.
   - `LocalAdapter#startGallery`: Runs `LocalGallery#calculateSizes()` off the main thread before launching `GalleryActivity`.
2. **Process-Scoped Async Pools & Cancellable Threads:**
   - `RandomGalleryPool`: Thread-safe singleton buffer (`TARGET_BUFFER_SIZE = 3`) fetching via `InspectorV3.randomInspector(..., false)` with bounded retry (`MAX_RETRIES = 2`), exponential backoff (`400ms..2400ms`), and circuit breaker (`circuitOpen`) so offline states never spin threads forever.
   - `InspectorV3`: `Thread` subclass with `volatile Call activeCall` and `volatile boolean cancelled`; `cancel()` immediately aborts active OkHttp calls and suppresses callbacks.
   - Legacy one-shot `Thread` subclasses: `CommentsFetcher`, `CommentCountFetcher`, `UserProfileFetcher`, `LoadTags`, `AuthRequest`, `CSRFGet`, `PageChecker`, `Manager` (backup/restore), `LoginActivity.CookieWaiter`.
3. **OkHttp Async Dispatchers:**
   - `Global.client`: `maxRequests = 25`, `maxRequestsPerHost = 25`.
   - `MetaGlideModule`: `maxRequests = 96`, `maxRequestsPerHost = 32`, `ConnectionPool(24, 5m)` powering all Glide thumbnail, cover, avatar, and reader page requests concurrently.
4. **WorkManager (`androidx.work.Worker`):**
   - `DownloadGalleryV2`: Serialized across galleries via static `ReentrantLock`; propagates live progress events via `DownloadQueue` global observer registry to `GalleryActivity` and `LocalAdapter`.
   - `CreatePdfOrZip`: Uses `PendingIntent.FLAG_IMMUTABLE` (API 36 safe) and ensures `Global.ZIPFOLDER.mkdirs()`.
   - `ScrapeTags`: Returns `Result.success()` (not `Result.retry()`) when `< 7` days have elapsed since `lastSync`.
   - `TagsAdapter` (`QUERY_EXECUTOR`): Dedicated single-thread daemon `ExecutorService` serializing SQLite `Tags` cursor queries (`120ms` typing debounce via `TagFilterPolicy.QuerySignature` deduplication) and tag status writes (`Queries.TagTable.updateTag`, `resetAllStatus`, `getFilteredStatusCounts`) completely off the main thread with atomic generation cancellation.
5. **Android `Filter` Thread:** `FavoriteAdapter`, `LocalAdapter` (`O(1)` precomputed key comparisons via `LocalSortComparators`), and `GenericAdapter`.
6. **UI Marshalling:** `Activity#runOnUiThread`, `Handler(Looper.getMainLooper())`, `View#post`, and `ContextCompat.getMainExecutor`.

### 3.3 State Management & Inter-Component Communication

- **Lifecycle-Aware Retained State (`MainHostViewModel` & `MainSubScreenViewModel`):**
  - `MainHostViewModel` retains active tab (`Tab`), Home feed `List<GenericGallery>`, active `SortType`, page/pageCount, scroll position/offset, request generation counter, Favorite page/sort/query, and `DownloadedTabFragment`'s cached `LocalGallery` list across Dark/Light/OLED Black theme switches and orientation changes with **zero network re-fetch**.
  - `MainSubScreenViewModel` retains `MainActivity` Sub-Screen Mode (`SEARCH`, `TAG`, `BOOKMARK`) loaded galleries, active `SortType`, current page, `pageCount`, query/tags/ranges/single tag, scroll position/offset, and `requestGeneration` across theme switches with **zero network re-fetch**.
- **Process-Wide Static State:** `Global`, `Database.database`, `Login` (with `AtomicBoolean userFetchInFlight` and 30s cooldown), `ThemeHelper` (`themeRecreationUntilMs` suppression window), `StatusManager.statusMap`, `DownloadQueue.downloadQueue` + global `observers` set, `RandomGalleryPool`, `FavoriteSyncManager` (`RUNNING`, `progress`), `GalleryData.queuedForRefresh`, `GeneralActivity.lastActivity` (`WeakReference`), `CreatePdfOrZip.galleryMap`, `MainActivity.firstTime`.
- **Observer / Callback Interfaces:** `MetaBottomNavController.OnTabSelectListener`, `Login.UserListener`, `FavoriteSyncManager.Listener`, `DownloadObserver`, `RandomGalleryPool.Callback`, `PageImageSaver.SaveCallback`, `InspectorV3.InspectorResponse`, `Favorites.UpdateCallback`, `UserProfileFetcher.Response`, `Manager.MigrationListener`, `MultichoiceAdapter.MultichoiceListener`, `PageSwitcher.PageChanger`, `ZoomFragment.OnZoomChangeListener`, `DefaultDialogs.DialogResults`, `LocalAdapter.LocalHost`, `FavoriteAdapter.FavoriteHost`, `TagsAdapter.CountListener`, `TagsAdapter.StatusMutationListener`, `StatusViewerAdapter.CountListener`, `StatusManagerAdapter.CountListener`.
- **Intent Extra Conventions:**
  - Legacy/core extras: dynamically prefixed with `context.getPackageName() + "."` (`com.meta.reader.*` or `com.meta.reader.debug.*`).
  - Meta-added extras: namespaced under `"com.meta.reader.*"` (`EXTRA_INITIAL_TAB`, `EXTRA_RANDOM_MODE`, `EXTRA_RANDOM_FAVORITE_MODE`, `EXTRA_FROM_SETTINGS`, `EXTRA_RELATED`, `EXTRA_SOURCE_TITLE`, `EXTRA_SOURCE_ID`, `EXTRA_SOURCE_TAGS`, `EXTRA_SOURCE_LANGUAGE`, `EXTRA_REFINE_QUERY`, `EXTRA_REFINE_TAGS`, `EXTRA_REFINE_RANGES`) and `SettingsActivity` extras (`EXTRA_AUTO_IMPORT`, `EXTRA_AUTO_EXPORT`, `EXTRA_HIGHLIGHT_KEY`).

---

## 4. Application Lifecycle & Android Manifest Map

### 4.1 Startup Initialization Sequence (`Application#onCreate` -> Launcher -> Wizard/Host)

1. **`CrashApplication#onCreate()`** (`components/activities/CrashApplication.java:46-68`):
   - `DynamicColors.applyToActivitiesIfAvailable(this)` (enables Android 12+ Monet Dynamic Color across all Activities while preserving Fluent surface tokens).
   - `AppCompatDelegate.setCompatVectorFromResourcesEnabled(true)`.
   - `Global.initStorage(this)` -> builds `NClientV3/{Download,Screen,PDF,Update,ZIP,Torrents,Backup}` and `.nomedia`.
   - `Database.setDatabase(new DatabaseHelper(getApplicationContext()).getWritableDatabase())` -> creates/upgrades v15 schema, loads `StatusManager`, prunes orphaned `Gallery` rows in `onOpen`.
   - `afterUpdateChecks`: compares `BuildConfig.VERSION_NAME` vs `Settings["last_version"]`.
   - `Global.initFromShared(this)` -> reads preferences (including `default_sort_type`, `only_language`, `hide_multitasking = false`), initializes `Login`, builds `Global.client` (`reloadHttpClient`), sets notification channels, initializes `NotificationSettings`, re-initializes storage.
   - `NetworkUtil.initConnectivity(this)`, `TagV2.initMinCount`, `TagV2.initSortByName`, `DownloadGalleryV2.loadDownloads(this)`.
   - `registerActivityLifecycleCallbacks(new CustomActivityLifecycleCallback())`: for every Activity **except `ZoomActivity`**, paints `decor.setBackgroundColor(metaCanvas)` and applies `systemBars() | displayCutout()` + `ime()` bottom insets cleanly to `rootView`.
   - `ThemeHelper.syncStartupTheme(this)` aligns `UiModeManager` (API 31+) / `AppCompatDelegate` (API < 31) with saved `theme_select` on process start across all API levels.
2. **Launcher Alias -> `PINActivity`** (`PINActivity.java:25-92`):
   - `LauncherReal` (enabled by default, label `Meta`) or `LauncherCalculator` (disguise alias, label `Calculator`) launches `PINActivity` (styled with centered Fluent biometric lock card).
   - `GeneralActivity#getTheme()` overlays `R.style.AppTheme_Black` strictly when `ThemeHelper.isDarkThemeActive(this)` AND `black_theme == true` AND `theme_select == available[2]`. `GeneralActivity#onCreate()` attaches `FLAG_SECURE` only when `Global.hideMultitask()` is explicitly enabled (`false` by default).
   - If `has_credentials == false` (or after biometric/PIN unlock succeeds), `PINActivity#finish()` routes to `OnboardingActivity` (if `onboarding_completed == false`) or `MainActivity`.
3. **`MainActivity#onCreate()`** (`MainActivity.java`):
   - Runs `ScrapeTags.startWork(this)` once per process (`firstTime`).
   - **Host Mode:** inflates `activity_main_host.xml`, binds `MainHostViewModel` + stationary `MetaBottomNavController`, and synchronously hides all inactive restored fragments via `commitNowAllowingStateLoss()`.
   - **Sub-Screen Mode** (`SEARCHMODE`, `ISBYTAG`, `BYBOOKMARK`, or deep links): inflates `activity_main.xml` (no bottom bar!) backed by `MainSubScreenViewModel` (restoring feed, sort, floating `PageSwitcher`, and scroll offset without network refetch across theme toggles), with clickable Fluent Search Query Pill in the top bar + scroll-aware Monet floating Search FAB opening pre-populated `SearchActivity.createRefineIntent(...)` and ergonomic floating `PageSwitcher` anchored cleanly beside/above bottom controls.
   - On `onResume()`: skips `Login.initLogin` / `Login.ensureUserLoaded` completely if `ThemeHelper.isThemeRecreationWindowActive()`.

### 4.2 Registered Android Components (`app/src/main/AndroidManifest.xml`)

| Type | Component Name | Exported | Config Changes / Parent | Intent Filters & Deep Links (`nhentai.net`, `http`/`https`, `autoVerify="true"`) |
| :--- | :--- | :---: | :--- | :--- |
| `application` | `.components.activities.CrashApplication` | — | `allowBackup=true`, `requestLegacyExternalStorage=true`, `enableOnBackInvokedCallback=true`, `supportsRtl=true`, `theme=@style/AppTheme` | `fullBackupContent=@xml/backup_content`, `dataExtractionRules=@xml/data_extraction_rules` |
| `activity` | `.OnboardingActivity` | `false`* | `orientation\|screenSize`, `windowSoftInputMode=adjustResize` | None (first-launch 7-step setup wizard; re-launchable from Settings) |
| `activity` | `.PINActivity` | `true` | `orientation\|screenSize` | `<category LAUNCHER>` (targeted by aliases below) |
| `activity-alias` | `.components.launcher.LauncherReal` | `true` | `enabled=true`, `targetActivity=.PINActivity`, label `@string/app_name` (`Meta` / `Meta Debug`) | `ACTION_MAIN` + `CATEGORY_LAUNCHER` |
| `activity-alias` | `.components.launcher.LauncherCalculator` | `true` | `enabled=false`, `targetActivity=.PINActivity`, label `"Calculator"` | `ACTION_MAIN` + `CATEGORY_LAUNCHER` |
| `activity` | `.MainActivity` | `true` | `orientation\|screenSize`, `hardwareAccelerated=true`, parent `.PINActivity` | `ACTION_VIEW` (`DEFAULT`, `BROWSABLE`): `/`, `/search/`, `/parody/`, `/character/`, `/tag/`, `/artist/`, `/favorites/`, `/group/`, `/language/`, `/category/` |
| `activity` | `.GalleryActivity` | `true` | parent `.MainActivity` (+ `PARENT_ACTIVITY` meta-data) | `ACTION_VIEW` (`DEFAULT`, `BROWSABLE`): `pathPattern="/g/.*"` (also hosts Random & Random Favorite in-place shuffle modes) |
| `activity` | `.RelatedGalleriesActivity` | `false`* | `orientation\|screenSize`, parent `.GalleryActivity` | None |
| `activity` | `.ZoomActivity` | `false`* | `orientation\|screenSize`, parent `.GalleryActivity` | None |
| `activity` | `.TagFilterActivity` | `true` | `orientation\|screenSize`, parent `.MainActivity` | `ACTION_VIEW` (`DEFAULT`, `BROWSABLE`): `/tags`, `/artists`, `/characters`, `/parodies`, `/groups` |
| `activity` | `.RandomActivity` | `true` | — | `ACTION_VIEW` (`DEFAULT`, `BROWSABLE`): `/random` (thin trampoline -> `GalleryActivity` Random Mode) |
| `activity` | `.LocalActivity` | `false`* | `orientation\|screenSize`, parent `.MainActivity` | None (standalone fallback; primary UI is `DownloadedTabFragment`) |
| `activity` | `.FavoriteActivity` | `false`* | `orientation\|screenSize`, parent `.MainActivity` | None (standalone fallback; primary UI is `FavoriteTabFragment`) |
| `activity` | `.RandomFavoriteActivity` | `false`* | parent `.FavoriteActivity` | None (15-line trampoline -> `GalleryActivity.createRandomFavoriteIntent`) |
| `activity` | `.StatusManagerActivity` | `false`* | — | None |
| `activity` | `.StatusViewerActivity` | `false`* | — | None |
| `activity` | `.HistoryActivity` | `false`* | — | None |
| `activity` | `.BookmarkActivity` | `false`* | — | None (hidden from UI; DB/backup schemas preserved) |
| `activity` | `.CommentActivity` | `false`* | — | None (dedicated layout `activity_comment.xml`, zero bottom bar) |
| `activity` | `.UserProfileActivity` | `false`* | — | None (falls back to signed-in `Login.getUser()` when launched from Settings) |
| `activity` | `.SearchActivity` | `false`* | — | None |
| `activity` | `.SettingsActivity` | `false`* | — | None (handles `COLUMN`/`DATA` sub-screens & ZIP import/export SAF contracts) |
| `activity` | `.CopyToClipboardActivity` | `false`* | icon `ic_content_copy`, label `"Copy URL"` | None (launched via `EXTRA_INITIAL_INTENTS` in `Global#shareURL`) |
| `activity` | `.ApiKeyActivity` | `false`* | — | None |
| `activity` | `.LoginActivity` | `false`* | — | None |
| `provider` | `androidx.core.content.FileProvider` | `false` | `authorities="${applicationId}.provider"` (`com.meta.reader[.debug].provider`), `grantUriPermissions=true` | `FILE_PROVIDER_PATHS=@xml/provider_paths` |
| `service` | `androidx.appcompat.app.AppLocalesMetadataHolderService` | `false` | `enabled=false` | `meta-data autoStoreLocales=true` |

*\*`android:exported` omitted; defaults to `false`. Manifest `<queries>` declares `ACTION_VIEW` `application/pdf`.*

### 4.3 Permissions & Backup Exclusion Map

| Permission (`AndroidManifest.xml:5-16`) | Runtime Request / Usage |
| :--- | :--- |
| `INTERNET` | All OkHttp3, Glide (`MetaGlideModule`), and WebView traffic |
| `ACCESS_NETWORK_STATE` | `NetworkUtil#initConnectivity` and `NetworkUtil#isOnline` |
| `POST_NOTIFICATIONS` | Checked in `NotificationSettings#notify`; requested on API 33+ during `FavoriteTabFragment#syncFavorites` / `FavoriteActivity` |
| `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` | Requested on API < 31 for downloads & legacy storage; **bypassed automatically on Android 10+ (API 29+)** for saving single pages to `PUBLIC_GALLERY` (`Pictures/Meta`) or `CUSTOM_SAF` (`SavedImageConfig#requiresLegacyWritePermission`) |
| `MANAGE_EXTERNAL_STORAGE` | Requested via `Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` in `SettingsTabFragment` / `SettingsActivity` only when choosing a custom download root path |
| `REQUEST_INSTALL_PACKAGES` | Legacy `VersionChecker` (auto-updates disabled for standalone Meta builds) |
| `WAKE_LOCK` | Declared in manifest; `SettingsActivity` / `GalleryActivity` / `ZoomActivity` use `WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON` |

**Auto Backup & Device Transfer Exclusions (`backup_content.xml`, `data_extraction_rules.xml`):** Explicitly exclude `Auth.xml`, `UserToken.xml`, and `Login.xml`.

---

## 5. Data Layer: Models, Database, Preferences & Static Data

### 5.1 Core Domain Models & Relationships

```mermaid
classDiagram
    class GenericGallery {
        <<abstract, Parcelable>>
        +getId() int
        +getType() Type
        +getPageCount() int
        +getTitle() String
        +getGalleryFolder() GalleryFolder
        +getGalleryData() GalleryData
    }
    class Gallery {
        -GalleryData galleryData
        -GalleryFolder folder
        -boolean onlineFavorite
        -List~SimpleGallery~ related
        -Language language
        +getPageUrl(int) Uri
        +getHighPage(int) Uri
        +getLowPage(int) Uri
        +jsonWrite(Writer)
    }
    class SimpleGallery {
        -String title
        -Uri thumbnail
        -int id, mediaId, pageCount
        -Language language
        -TagList tags
        +fromV2ListItem(Context, JSONObject) SimpleGallery
        +fromLegacyFavoriteCursor(Cursor) SimpleGallery
    }
    class LocalGallery {
        -GalleryFolder folder
        -GalleryData galleryData
        -String sortTitle, sortArtist, sortGroup
        -long sortDateMillis
        -int sortPageCount
        +calculateSizes()
        +getPage(int) File
    }
    class GalleryData {
        -int id, mediaId, pageCount, favoriteCount
        -Date uploadDate
        -String[3] titles
        -TagList tags
        -Page cover, thumbnail
        -ArrayList~Page~ pages
    }
    class TagList {
        -Tags[8] tagList
    }
    class Tag {
        -int id, count
        -String name
        -TagType type
        -TagStatus status
        +toQueryTag() String
    }
    class GalleryFolder {
        -File folder, nomedia
        -int id, min, max
        -SparseArrayCompat~PageFile~ pageArray
    }
    class Comment {
        -int id, galleryId
        -User poster
        -Date postDate
        -String body
        +isStaff() boolean
    }

    GenericGallery <|-- Gallery
    GenericGallery <|-- SimpleGallery
    GenericGallery <|-- LocalGallery
    Gallery *-- GalleryData
    Gallery o-- GalleryFolder
    Gallery o-- SimpleGallery : related
    LocalGallery *-- GalleryData
    LocalGallery *-- GalleryFolder
    GalleryData *-- TagList
    SimpleGallery o-- TagList
    TagList *-- Tag
```

Key model upgrades in Meta:
- `SimpleGallery` Parcelable preserves `pageCount` and `TagList tags` alongside `title`, `id`, `mediaId`, `thumbnail`, and `language`.
- `LocalGallery` precomputes normalized `sortTitle`, `sortDateMillis`, `sortArtist`, `sortGroup`, and `sortPageCount` once at scan time for `O(1)` key comparisons in `LocalSortComparators`.
- `GalleryFolder.IDFILE_PATTERN` and `GalleryDownloaderV2.ID_FILE` widened from `^\.(\d{1,6})$` to `^\.(\d+)$` (100% backward-compatible with legacy 1–6 digit folders while supporting 7+ digit IDs).
- `SortType` fixes `findFromAddition` ordering so `"popular-week"`, `"popular-today"`, and `"popular-month"` are matched before `"popular"`, and adds `getPreferenceValue()` / `fromPreferenceValue()`.
- `api.comments.User` and `Comment` expose `isStaff()` / `isSuperuser()` so `CommentAdapter` renders crisp Staff badges.

### 5.2 SQLite Database Architecture (`Entries.db`, Version `15`)

Schema remains **100% identical to NClientV3 v15** so legacy databases and ZIP backups import without errors (`DatabaseHelper` + `Queries`, 11 tables):

| Table Name | Primary Key | Declared Foreign Keys | Columns & Exact Role |
| :--- | :--- | :--- | :--- |
| `Gallery` | `idGallery` | None | `idGallery`, `title_eng`, `title_jp`, `title_pretty`, `favorite_count`, `mediaId`, `pages` (4 formats: v2 relative, legacy absolute, `favorite-summary:<JSON>`, pre-v2 compact marker), `upload`, `maxW/H`, `minW/H` |
| `Tags` | `idTag` | None | `idTag`, `name`, `type`, `count`, `status` (`0=DEFAULT, 1=AVOIDED, 2=ACCEPTED`), `online` (`1` = account blacklist). Indexed via 4 `IF NOT EXISTS` indices (`idx_tags_type_count_name`, `idx_tags_type_name`, `idx_tags_status`, `idx_tags_online`) created in `DatabaseHelper#onCreate`/`onOpen` (v15 backup-compatible). |
| `GalleryTags` | `(id_gallery, id_tag)` | `Gallery`, `Tags` | Gallery-to-Tag join table |
| `Bookmark` | *(UNIQUE `url`)* | None | Preserved in schema & `Exporter`/`Importer` for legacy ZIP compatibility (UI removed) |
| `Downloads` | `id_gallery` | `Gallery` | Persisted active/paused download queue (`range_start`, `range_end`), queried via `DownloadTable#isDownloading(id)` |
| `History` | `id` | None | Recently opened online galleries (`id`, `mediaId`, `title`, `thumbType` [stores thumb URL], `time`) |
| `Favorite` | `id_gallery` | `Gallery` | Unified device/account favorites (`id_gallery`, `time`) |
| `FavoriteSyncBaseline` | `id_gallery` | None | Last reconciled favorite ID snapshot for 3-way sync (excluded from ZIP export) |
| `Resume` | `id_gallery` | None | Manual 1-based page reading bookmark per gallery ID |
| `Status` | `name` | None | Custom reading statuses (`Reading`, `Completed`, `On Hold`, `Dropped`, `Plan to read`, `None`, + user-defined) |
| `StatusManga` | `gallery` | `Gallery`, `Status` | Single status assignment per gallery (`gallery`, `name`, `time`) |

### 5.3 Complete `SharedPreferences` Inventory

#### A. `"Settings"` (`Settings.xml` — exported by `Exporter`)

Organized in `res/xml/settings.xml` into **8 core functional sections** (1. Account & Sync, 2. Library & Discovery, 3. Browsing & Feed, 4. Reader & Display, 5. Storage & Downloads, 6. Network & Notifications, 7. Privacy & Security, 8. Setup & About) — **zero 3-tab strip**, preserving **100% of preference keys**:

| Key | Type | Default | Runtime Effect |
| :--- | :--- | :--- | :--- |
| `onboarding_completed` | `boolean` | `false` | Gates `OnboardingActivity` first-launch 7-step setup wizard |
| `default_sort_type` | `String` | `"recent"` (falls back to legacy `is_by_popular`) | Default Home feed sort applied on cold launch (`recent`, `popular`, `popular-week`, `popular-today`, `popular-month`) |
| `meta_feed_language` / `only_language` | `String` / `int` | `"ALL"` / `3` | Home feed language filter synced via Settings Hub & Onboarding Step 3 |
| `saved_image_mode` | `String` | `"public_gallery"` (API 29+) / `"app_private"` (<29) | Single-page save destination (`public_gallery`, `custom_saf`, `app_private`) |
| `saved_image_tree_uri` / `saved_image_tree_label` | `String` | `null` | Persisted SAF `OpenDocumentTree` URI & display label for custom saved-image folder |
| `meta_last_dark_theme` | `String` | `"dark"` | Remembers Dark vs True OLED Black when toggling via Home top-bar Sun/Moon button |
| `theme_select` / `black_theme` | `String` / `boolean` | `"light"` / `false` | Light / Dark / True OLED Black mode (`ThemeHelper#applyThemeSwitch`) |
| `hide_multitasking` | `boolean` | **`false`** *(opt-in)* | Opt-in `FLAG_SECURE` hiding recents preview and blocking screenshots |
| `zoomScrollType` | `int` | `0` (`HORIZONTAL`) | Reading mode (`0=Paged`, `1=Vertical`, `2=Webtoon`), configurable in Onboarding Step 6 & Settings (`meta_zoom_scroll_type`) |
| `use_rtl` | `boolean` | `false` | Right-to-Left paged reading direction (Onboarding Step 6 conditional reveal & Settings) |
| `column_count` | `int` | `2` (1–4) | Gallery Detail page preview grid columns (Onboarding Step 5 & inline `1\|2\|3\|4` switcher) |
| `wifi_usage` / `mobile_usage` | `int` | `2` (`FULL`) | Integrated directly in Settings -> **Network & Notifications** (single-choice picker storing exact `int` `0..2` for `DataUsageType`, with `settings_data.xml` fallback retained) |
| `key_language` | `String` | `"default_value"` | App UI locale tag synced with `AppCompatDelegate.getApplicationLocales()` |
| `site_mirror` | `String` | `"nhentai.net"` | Base host (hidden preference) |
| `fake_icon` | `boolean` | `false` | Toggles `LauncherReal` vs `LauncherCalculator` alias |
| `title_type_str` | `String` | `"pretty"` | `"pretty"`, `"english"`, or `"japanese"` |
| `save_path` | `String` | `getExternalFilesDir(null)` (API 30+) | Parent root of `NClientV3/` folder tree |
| `has_credentials` | `boolean` | `false` | Enables biometric/PIN lock in `PINActivity` |
| `maximum_notification` | `int` | `25` | FIFO notification cap in `NotificationSettings` |
| `change_page_buttons` | `boolean` | `true` | Left/right 20% tap zones in `ZoomFragment` |
| `max_history_size` | `int` | `25` (XML) / `2` (`Global` fallback) | Max rows kept in `History` table |
| `offscreen_limit` | `int` | `5` (1–20) | `ViewPager2` offscreen limit & `ReaderPagePrefetcher` sliding window |
| `show_titles` | `boolean` | `true` | Visibility alpha of card metadata footer |
| `zoom_one_column` | `boolean` | `false` | Pinch-zoom in 1-column `GalleryActivity` preview |
| `default_zoom` | `int` | `100` (100–400) | Initial `PhotoView` scale (`defaultZoom / 100f`) |
| `keep_history` / `precise_tag` / `remove_ignored` / `ignore_tags` / `use_account_tags` / `favorite_limit` | mixed | `true`/`false`/`true`/`true`/`false`/`10` | Search history, exact tag post-filter, hide vs dim blacklist, single-tag click behavior, account tag sync, suggestion cap |
| `disable_lock` / `volume_override` / `volumeSide` | `boolean` | `false` / `true` / `true` | Reader `FLAG_KEEP_SCREEN_ON`, hardware volume page turning, volume direction |
| `column_port_*` / `column_land_*` / `key_infinite_scroll` / `infinite_scroll_favo` | `int` / `boolean` | `2`/`4` / `false` | Per-screen grid columns & infinite scroll (`settings_column.xml`) |
| `local_sort_type` / `is_by_popular` / `max_id` / `last_version` / `lastSync` / `lastTagsVersion` / `favorite_sync_baseline_ready` | mixed | various | Internal persisted state |

#### B. Other `SharedPreferences` Files
`ScrapedTags` (`min_count`, `sort_by_name` — exported), `History` (search history string set), and backup-excluded credential files `Auth` (API key), `UserToken` (JWT `access_token` + expiry), and `Login` (OkHttp cookies).

### 5.4 Role & Runtime Consumption of `data/` Files
- `data/tags.json` & `data/tagsVersion` are fetched over HTTPS by `ScrapeTags` (not bundled in APK) on a 7-day schedule (`Result.success()` when fresh).
- `OnboardingActivity` Step 4 provides curated starter tags (`OnboardingDefaults#createStarterTags`) so fresh installs work immediately before `ScrapeTags` completes.

---

## 6. Networking, API Contracts & Parsing Architecture

### 6.1 Dual HTTP Stack, Auth, Cookies & Cloudflare Recovery
- **API & Scraping Client (`Global.client`):**
  - `Dispatcher`: `maxRequests = 25`, `maxRequestsPerHost = 25`.
  - `CustomCookieJar`: Host-filtered via `Utility#isSiteHost` (prevents cookie leakage to GitHub endpoints).
  - `CustomInterceptor`: Attaches `User-Agent`, intercepts HTTP `503` (or non-`/api/v2/` `403`) via `CookieInterceptor` + Fluent `CFTokenView` WebView overlay (header bar + reload + hide button) until `csrftoken` appears, reloads client, and retries once.
  - `ApiAuthInterceptor`: Attaches `Authorization: User <jwt>` (priority 1) or `Authorization: Key <secret>` (priority 2) on `/api/v2/*`; clears expired sessions via `Login#onSessionExpired` on `401`/`403`.
  - **Throttled Session Fetch (`Login#ensureUserLoaded` + `loginapi.User#createUser`):** Guarded by `AtomicBoolean userFetchInFlight`, 30-second cooldown, and `ThemeHelper#isThemeRecreationWindowActive()` so theme switching NEVER triggers network auth probes.
- **Dedicated High-Concurrency Image Client (`MetaGlideModule`):**
  - Annotated `@GlideModule` (`components/MetaGlideModule.java`), replacing Glide's default 5-req/host client with `OkHttpUrlLoader.Factory` backed by `maxRequests = 96`, `maxRequestsPerHost = 32`, `ConnectionPool(24, 5m)`, `15s` connect / `30s` read timeouts, `User-Agent`, and `CustomCookieJar` (without `CustomInterceptor` WebView blocking).
- **CDN Normalization (`Utility.java`):** All full images target `i.<host>` and thumbnails/covers target `t.<host>`, normalizing legacy `i1-i4`/`t1-t4` URLs.

### 6.2 Endpoint & Parser Catalog

| Endpoint URL Pattern | Method | Auth | Parser / Consumer | Notes |
| :--- | :---: | :--- | :--- | :--- |
| `/api/v2/galleries?page={p}` | `GET` | Optional | `InspectorV3#doSearchV2` -> `SimpleGallery#fromV2ListItem` | Home feed (`BYALL`) |
| `/api/v2/search?query={q}[+{tag}...][+{ranges}]&page={p}[&sort={s}]` | `GET` | Optional | `InspectorV3#doSearchV2` & `RelatedGalleryPager#fetchTierPage` -> `SimpleGallery#fromV2ListItem` | Search, tag browsing, sorted feeds (`-nclientv3`), and 4-tier Related Galleries cascade (`sort=popular`) |
| `/api/v2/galleries/{id}?include=related,favorite` | `GET` | Optional | `InspectorV3#doSingleV2` -> `Gallery` + `GalleryData` (`JsonReader`), `RelatedGalleryPager#fetchOnlineRelatedAndTags` | Gallery detail, `GalleryDownloaderV2`, `MetadataFetcher`, `RandomGalleryPool`, offline-to-online related seed hydration |
| `/api/v2/galleries/random` | `GET` | Optional | `InspectorV3#doSingleV2` (`{"id": N}` -> detail fetch) | `RandomGalleryPool` (bounded 3-item buffer, max 2 retries) |
| `/api/v2/favorites[?page={p}[&q={q}]]` | `GET` | `User`/`Key` | `FavoriteSyncManager`, `ApiKeyActivity` | 2-way favorite sync & API key validation |
| `/api/v2/galleries/{id}/favorite` | `POST`/`DELETE` | `User`/`Key` | `Favorites#setFavorite`, `Favorites#removeFavoriteOnlineOrLocal`, `FavoriteSyncManager` | Online favorite write & offline-safe local unfavorite |
| `/api/v2/galleries/{id}/comments?page={p}&per_page=50` | `GET` | Optional | `CommentsFetcher` (`JsonReader`) -> `Comment` + `api.comments.User` (avatar + `isStaff`) | Paginated comments (`CommentActivity`) |
| `/api/v2/galleries/{id}/comments/count` | `GET` | Public | `CommentCountFetcher` | Total comment count for pagination |
| `/api/v2/blacklist` | `GET`/`POST` | `User`/`Key` | `LoadTags`, `TagsAdapter#onlineTagUpdate` | Online tag blacklist sync |
| `/api/v2/users/{id}/{slug}` | `GET` | Optional | `UserProfileFetcher` -> `UserProfile` | Public profile (`UserProfileActivity`, with signed-in self-profile fallback) |
| `GET /` & `GET /login/` | `GET` | Cookies / WebView | `loginapi.User#createUser` (Jsoup) / `LoginActivity` | Account identity & Fluent WebView login |
| `/api/v2/galleries/{id}/comments/submit` & `/api/v2/comments/{id}/delete` | `POST` | Legacy CSRF | `CommentActivity` / `CommentAdapter` (`AuthRequest`) | Legacy upstream routes |
| `https://i.<host>/galleries/{mediaId}/{file}` & `https://t.<host>/...` | `GET` | Cookies (pool) | `MetaGlideModule` / `GalleryDownloaderV2` | Full pages, uncropped covers, circular avatars |
| `https://raw.githubusercontent.com/maxwai/NClientV3/main/data/{tagsVersion,tags.json}` | `GET` | None | `ScrapeTags` | Background tag DB synchronization |

---

## 7. Core Business Logic & End-to-End Data Flows

### 7.1 App Startup, Onboarding & Zero-Refetch Theme Switching

```mermaid
sequenceDiagram
    participant OS as Android OS
    participant App as CrashApplication
    participant Pin as PINActivity
    participant Onb as OnboardingActivity
    participant Main as MainActivity (Host)
    participant VM as MainHostViewModel
    participant Home as HomeTabFragment
    participant TH as ThemeHelper

    OS->>App: onCreate() -> DynamicColors, Storage, DB v15, Global, OkHttp, Downloads
    OS->>Pin: onCreate() (Fluent Lock Card)
    alt onboarding_completed == false
        Pin->>Onb: 7-step skippable wizard (Account, Sort, Lang, Tags, Grid, Reader+Dir, SaveFolder)
        Onb->>Main: finishOnboarding() -> MainActivity
    else onboarding_completed == true
        Pin->>Main: MainActivity (Host Mode)
    end
    Main->>Main: switchTab(activeTab, sync=true -> commitNowAllowingStateLoss)
    Main->>Home: onViewCreated()
    alt VM.isHomeLoaded() && !dirty
        Home->>VM: restoreFeedFromMemory() (0 network calls, restores scroll offset)
    else Cold Launch / Dirty Settings
        Home->>Home: loadFromNetwork(page=1) -> InspectorV3 -> VM.setHomeFeed()
    end
    Note over Home,TH: User taps Sun/Moon Theme Toggle
    Home->>Home: saveScrollPosition(), inspector.cancel(), VM.invalidateHomeRequests()
    Home->>TH: toggleDarkLightMode() -> commit prefs -> markThemeRecreationWindow()
    alt Light <-> Dark
        TH->>OS: setApplicationNightMode() / setDefaultNightMode() (single native recreate)
    else Dark <-> True OLED Black
        TH->>Main: activity.recreate() (single manual recreate)
    end
    OS->>Main: onCreate(savedInstanceState) -> sync hide inactive tabs -> Home rebinds from VM
```

### 7.2 Contextual Floating Search, Sub-Screen Refine & Settings Search
- **Home Tab:** Floating gradient Search FAB -> `SearchActivity` (Fluent search field, numeric `#ID` jump, removable recent searches, animated `+` filter panel with 7 tri-state tag categories passing **both `ACCEPTED` and `AVOIDED`** chips, plus page/date `Ranges`) -> `MainActivity` sub-screen mode.
- **Search Results Sub-Screen (`MainActivity`):** Top clickable Fluent Search Query Pill + bottom-right scroll-aware Monet Search FAB launch `SearchActivity.createRefineIntent(...)`, pre-populating the exact query, selected tags, and ranges for zero-friction refinement without pressing Back.
- **Favorite & Downloaded Tabs:** Floating Search FAB smoothly toggles a `TransitionManager`-animated inline Fluent search bar right beneath the toolbar (`FavoriteTabFragment#toggleInlineSearch`, `DownloadedTabFragment#toggleInlineSearch`).
- **Settings Tab:** Floating Search FAB opens an animated inline search bar + cross-fading results overlay powered by `SettingsSearchIndex` (`O(n)` multi-token hyphen-insensitive scoring across all 8 sections, including integrated `wifi_usage` / `mobile_usage` and Column sub-screen keys). Selecting a result jumps directly or scrolls & pulse-highlights the exact preference row in `GeneralPreferenceFragment#focusPreference`.

### 7.3 Gallery Detail, Live Download Progress Ring, Related Galleries & Unified Random Flow
- **Gallery Detail (`GalleryActivity` + `GalleryAdapter`):**
  - Clean 1-icon top-right toolbar (**Favorite heart** only — zero overflow menu, Share moved into the 5-tile action bar). Local offline galleries expose a clickable **"Go online"** pill (`GalleryActivity#openOnlineVersion`) and guard offline-only actions cleanly via `NetworkUtil#isOnline` (allowing offline unfavoriting via `Favorites#removeFavoriteOnlineOrLocal` and letting offline galleries open Comments/Related when online).
  - **5-Tile Action Bar (`Download | Related | Comments | Bookmark | Share`):**
    - **Live Download Progress Ring (`GalleryDownloadTileState` + `DownloadQueue` global `DownloadObserver`):** targeted payload updates render 5 accurate states (`IDLE`, `QUEUED` indeterminate ring, `DOWNLOADING` live determinate percentage ring, `PAUSED` ring, and `SAVED` only when valid on disk with no active/incomplete queue or DB entry). Tapping an active download pauses/resumes or opens a Fluent manage sheet instead of double-enqueueing.
  - Hero header renders uncropped cover, full untruncated multi-line title, precomputed Creator (`Artist -> Group -> "Jane Doe"`), `#ID` copy pill, interactive `Status` pill (curated Fluent swatches + custom HSV picker), 3-cell stats card, gradient Start/Resume CTA, `GalleryTagClassifier` semantic pills, and live `1|2|3|4` preview grid with scroll-ahead prefetching.
- **Tag-Weighted Multi-Tier Related Galleries (`RelatedQueryPlanner` + `RelatedGalleryPager` + `RelatedGalleriesActivity`):**
  - Strips `O(1)` boilerplate stop-list tags and weights remaining tags by type multiplier × inverse log-frequency.
  - When opened from a `LocalGallery` (which lacks cached official related items or may lack tags), `RelatedGalleryPager` hydrates official related seeds and tags from `/api/v2/galleries/{id}?include=related` before cascading lazily across 4 `popular`-sorted tiers (`Exact match` -> `Same parody/character/artist/group` -> `Shared themes` -> `Broad discovery`) across 4+ infinite-scroll pages.
- **Unified Random & Random Favorite Flows (`GalleryActivity` + `RandomGalleryPool`):**
  - Center docked Random button (and `/random` via `RandomActivity`) launch `GalleryActivity` in `EXTRA_RANDOM_MODE`; Favorite tab's Random action (and `RandomFavoriteActivity` trampoline) launch `GalleryActivity.createRandomFavoriteIntent(...)` (`EXTRA_RANDOM_FAVORITE_MODE`), shuffling in-place via the floating Monet Shuffle FAB with zero back-stack growth and `ScrollFabVisibilityController` auto-hide.

### 7.4 Manga Reader Engine & Scroll-Coupled HUD (`ZoomActivity`)

```mermaid
sequenceDiagram
    participant GA as GalleryActivity / GalleryAdapter
    participant ZA as ZoomActivity
    participant SM as ReaderHudScrollStateMachine
    participant PF as ReaderPagePrefetcher
    participant SV as PageImageSaver / SavedImageConfig

    GA->>ZA: startActivity(GALLERY, DIRECTORY, PAGE)
    ZA->>ZA: setupFluentTopHeader() (Back, Title+Creator, Bookmark, More[Save/Share])
    ZA->>ZA: topOverlay OnLayoutChange -> applyStaticWebtoonTopSpacer(measuredHeight)
    ZA->>SM: reset(isWebtoon, page == 0) -> top=true, bottom=true, pill=false
    ZA->>PF: updateWindow(page, offscreenLimit) [matched ReaderImageOptions keys]
    Note over ZA,SM: Webtoon scroll inside Page 1 top spacer
    ZA->>SM: onWebtoonDragPastThreshold() -> top=true (pinned), bottom=false
    Note over ZA,SM: Webtoon scrolls past top spacer (topOffset >= measuredHeight)
    ZA->>SM: onSpacerZoneChanged(false) -> top=false, bottom=false, pill=true, immersive=true
    Note over ZA,SM: User scrolls back into Page 1 top spacer
    ZA->>SM: onSpacerZoneChanged(true) -> top=true (no black void), bottom=false
    Note over ZA,SM: User taps center of manga image
    ZA->>SM: onCenterImageTapped() -> restores top+bottom (or hides bottom only if in spacer)
    Note over ZA,SV: User selects More -> Save Page
    ZA->>SV: savePageAsync() -> raw cached bytes -> MediaStore Pictures/Meta | SAF | App-Private
```

### 7.5 Concurrent Downloading, Offline Reading & Active-Download Gallery Link
- **4-Worker Concurrent Downloader (`GalleryDownloaderV2` + `DownloadConcurrencyPolicy`):** Downloads up to 4 pages concurrently per gallery using `ConcurrentLinkedQueue`, bounded exponential backoff (`250ms..4000ms`, max 4 retries), corruption verification, and atomic `.part` -> `renameTo` writes.
- **Downloaded Tab (`DownloadedTabFragment` + `LocalAdapter`):**
  - Strictly vertical Fluent grid cards (`entry_layout.xml` + `GalleryCardBinder` uncropped `fitCenter`) across both normal browsing and multichoice selection (legacy `entry_layout_single.xml` and `entry_download_layout_compact.xml` retired).
  - Active download progress cards (`entry_download_layout.xml`, full-span at top via `SpanSizeLookup`) provide **3 ergonomic 40dp actions**: **Open Original Gallery** (`ic_open_in_new` -> opens `GalleryActivity` immediately via loaded `Gallery` or `InspectorV3.galleryInspector(id)` without interrupting the download), **Pause/Resume**, and **Cancel**.
- **100% Legacy Storage Continuity:** Folder layout remains strictly `<save_path>/NClientV3/Download/<sanitizedTitle>[.DUP<n>]/` with `.<id>`, `.nomedia` UTF-8 JSON, and `001.<ext>..NNN.<ext>` pages.
- **Offline Exports (`CreatePdfOrZip`):** Exports `LocalGallery` to `NClientV3/PDF/<title>.pdf` or `NClientV3/ZIP/<title>.zip` with `PendingIntent.FLAG_IMMUTABLE` notification open intents.

### 7.6 Unified Two-Way Favorites Sync, Discovery Screens & ZIP Backup/Restore
- `FavoriteTabFragment` & `FavoriteSyncManager` perform rate-limited 3-way favorite reconciliation against `/api/v2/favorites` + `FavoriteSyncBaseline` with Fluent confirmation sheets (`FluentDialogs`).
- Discovery screens (`TagFilterActivity` with frameless Fluent header, live `included · avoided` subtitle, Sort/Min-Count/Reset header controls, non-smooth `TabLayoutMediator(..., smoothScroll = false)` + `130ms` reveal fade, indexed single-thread async `TagsAdapter` with `TagFilterPolicy.QuerySignature` deduplication & `setHasStableIds(true)`, and scroll-aware Floating Monet-Gradient Search FAB toggling a `TransitionManager`-animated inline search bar; `StatusViewerActivity` color-dot scrollable tabs + jump-to-manager action; `StatusManagerActivity` swatch cards + bottom `+ Create New Status` CTA; `HistoryActivity` count subtitle + confirmed clear) share `FluentEmptyStateView` and `FluentDialogs`.
- `Exporter`/`Importer`/`Manager` export/import full 10-table SQLite + `Settings.json` + `ScrapedTags.json` ZIP backups (100% compatible with legacy NClientV3 backups).

---

## 8. UI Architecture & Navigation Graph

### 8.1 Screen-to-Screen Navigation Map

```mermaid
flowchart LR
    Launcher["LauncherReal (Meta) / LauncherCalculator"] --> PIN["PINActivity (Fluent Lock Card)"]
    PIN -->|First launch| Onb["OnboardingActivity (7 Steps)"]
    Onb --> Main["MainActivity (Single-Activity Tab Host)"]
    PIN -->|Returning| Main
    DeepMain["Deep Link: /, /search/, /tag/, /favorites/, ..."] --> Main
    DeepGal["Deep Link: /g/{id}[/{page}]"] --> Gal["GalleryActivity"]
    DeepRand["Deep Link: /random"] --> RandT["RandomActivity (Trampoline)"] --> Gal

    Main -.->|Stationary Tab 1| HomeT["HomeTabFragment"]
    Main -.->|Stationary Tab 2| FavT["FavoriteTabFragment"]
    Main -.->|Stationary Tab 3| DownT["DownloadedTabFragment"]
    Main -.->|Stationary Tab 4| SetT["SettingsTabFragment"]

    Main -->|Docked Random Button| Gal
    HomeT -->|Floating Search FAB| Search["SearchActivity"]
    Search -->|Submit / Refine| MainSub["MainActivity (Sub-Screen, Query Pill + Search FAB, No Bottom Bar)"]
    MainSub -->|Query Pill / Search FAB| Search
    MainSub -->|Card tap| Gal
    HomeT -->|Card tap| Gal
    FavT -->|Card tap / Random Favorite| Gal
    DownT -->|Card tap / Active Download Open Gallery| Gal

    Gal -->|Read / Resume / Page tap| Zoom["ZoomActivity (No Bottom Bar)"]
    Gal -->|Related / More Gallery| Rel["RelatedGalleriesActivity (4+ Pages)"] --> Gal
    Gal -->|Comments| Comm["CommentActivity (No Bottom Bar)"] --> Prof["UserProfileActivity"] --> Gal
    Gal -->|Tap tag chip| MainSub
    Gal -->|Floating Shuffle FAB (Random / Random Favorite)| Gal

    SetT -->|Account / Login / Profile| LoginA["LoginActivity / UserProfileActivity"]
    SetT -->|API Key| ApiKey["ApiKeyActivity"]
    SetT -->|Manage Tags| TagF["TagFilterActivity"]
    SetT -->|Status Viewer / Manage| Stat["StatusViewerActivity <-> StatusManagerActivity"]
    SetT -->|History| Hist["HistoryActivity"]
    SetT -->|Run Setup Wizard| Onb
    SetT -->|Columns / Backup| SetAct["SettingsActivity"]
```

### 8.2 Fluent UI + Monet Theming, Grouped Controls & Motion Architecture
- **Theme System (`styles.xml`, `values-night/styles.xml`, `colors.xml`, `values-night/colors.xml`, `attrs.xml`, `res/color/selector_meta_switch_*.xml`):**
  - Base `AppTheme` inherits `Theme.Material3.DayNight.NoActionBar` with Android 12+ `DynamicColors`, Cobalt Fluent fallback on API 26–30, and `@style/PreferenceThemeOverlay.Meta` in BOTH `values/styles.xml` and `values-night/styles.xml`.
  - Semantic Fluent tokens (`metaCanvas`, `metaSurface`, `metaSurfaceElevated`, `metaSunken`, `metaChrome`, `metaBorder`, `metaBorderStrong`, `metaTextPrimary`, `metaTextSecondary`, `metaTextMuted`, `metaIcon`, `metaIconMuted`, `metaDanger`, `metaDangerSoft`) across Light, Dark, and True OLED Black (`AppTheme.Black`, `#000000` canvas).
  - Deterministic single-recreate switching (`ThemeHelper#resolveSwitchAction` / `resolveToggleTarget` / `applyThemeSwitch`): inspects the Activity's actual rendered `uiMode & UI_MODE_NIGHT_MASK` to choose `APPLY_NIGHT_MODE` (native single recreate when night mask flips) vs `MANUAL_RECREATE` (single manual `recreate()` when night mask stays unchanged, e.g., Dark ↔ OLED Black or OS-matched night mode), preventing stuck themes and double-flashes across Light, Dark, and OLED Black on Home, Settings, and Sub-Screens.
- **Unified Modern Fluent Controls:**
  - **Toggle Switches (`Widget.Meta.Switch` + `preference_meta_switch.xml`):** Applied globally via `switchPreferenceCompatStyle` and on `local_sort_type.xml` — crisp pill track with hairline `metaBorderStrong` OFF stroke, Monet `colorPrimary` ON fill, high-contrast thumb, and muted disabled state.
  - **Grouped Settings Cards (`FluentPreferenceCardDecoration` + `preference_meta_*.xml`):** Draws seamless `14dp` rounded `metaSurface` cards with `1dp` `metaBorder` strokes and inset hairline row dividers across all 8 functional Settings categories plus SeekBar live Monet value pills.
  - **Ergonomic Pagination (`page_switcher.xml` + `PageSwitcher`):** 4 crisp `24dp` vector icon buttons (`ic_first_page`, `ic_keyboard_arrow_left`, `ic_keyboard_arrow_right`, `ic_last_page`) in `48dp × 48dp` minimum touch targets flanking a compact Monet `current / total` pill opening the Fluent `BottomSheetDialog` page jumper (`DefaultDialogs#pageChangerDialog`). Uses `syncPages(...)` for passive state binding vs `setActualPage(...)` for user navigation, `PageSwitcher.shouldShow(totalPage, infiniteScroll)` visibility policy, and `InspectorV3.computePageCount(...)` fallback across Host tabs and Search/Tag Sub-Screens.
  - **Full-Frame Uncropped Gallery Cards (`entry_layout.xml`, `GalleryCardBinder`, `item_recent_favorite.xml`):** Deterministic `H,100:140` portrait covers with `fitCenter` + `.dontAnimate()` on `?attr/metaSunken`, collapsible Author, 2-line Title, vector UK/JP/CN flag, ellipsized Parody pill, and zero long-press blanking.
- **Choreographed Motion (`FluentMotion`, `res/anim/meta_*.xml`):**
  - Tactile press-scale (`attachPressScale`), animated tab pill/icon spring (`animateTabSelected`), 120–150ms tab cross-fade (`meta_tab_fade_*`), gallery open/close elevation-scale-fade (`meta_gallery_*`), `TransitionManager` inline search & conditional RTL reveal, animated `FluentEmptyStateView`, and independent generation-guarded Reader HUD animators.

---

## 9. Python Scripts, CI/CD & Docs Tooling

### 9.1 `scripts/` Breakdown
- **`scripts/apiref.py` (301 LOC, stdlib-only):** CLI to query/inspect/refresh `docs/openapi.json` (`find`, `list`, `show`, `schema`, `refresh`).
- **`scripts/update_tags.py` (135 LOC; `requests~=2.34.2`, `ratelimit~=2.2.1`):** Scrapes all 7 nhentai tag categories at 30 calls/60s, merges into `data/tags.json` + `data/tagsPretty.json` (10% count-change threshold), and increments `data/tagsVersion`.
- **`scripts/requirements.txt`:** Pins `ratelimit~=2.2.1` and `requests~=2.34.2`.

### 9.2 GitHub Actions (`.github/workflows/`)
- **`android.yml`:** Temurin JDK 21 on `ubuntu-latest`; runs `testPost28DebugUnitTest`, `assembleDebug`, `bundleDebug`, `lintPost28Debug` (conditional keystore loading in `app/build.gradle.kts`).
- **`dependencies.yml`:** Probes `GET /repos/{repo}/dependency-graph/sbom` first; submits via `gradle/actions/dependency-submission@v6` only if Dependency Graph is enabled, otherwise emits a clean `::notice::` and succeeds green.
- **`update_data.yml`:** Weekly Sunday `01:42 UTC` Python 3.13 tag refresh PR targeting `ntlinhkana`.

### 9.3 `docs/`
- **`docs/openapi.json`:** Vendored nhentai API v2 OpenAPI 3.1.0 spec (`v2.0.0+71a8966`, 89 paths, 117 schemas) detailing auth tiers and per-endpoint rate limits.

---

## 10. Coupling Hotspots, Remaining Technical Debt & Change Impact Guide

### 10.1 Remaining Structural Hotspots & Upstream-Fragile Points

| Hotspot | Status / Residual Risk |
| :--- | :--- |
| `Queries.java` (`1,235` LOC) & `Global.java` (`781` LOC) | Static singleton hubs; non-trivial to unit-test directly (mitigated by extracting pure-JVM policy classes for all new features). |
| `SettingsActivity.java` (`846` LOC) | Still embeds legacy pre-v2 ZIP import batch migration + retry dialogs inline. |
| Comment POST/DELETE (`CommentActivity`, `CommentAdapter`) | Still targets upstream's legacy CSRF routes (`/comments/submit`, `/comments/{id}/delete`) because nhentai v2 requires Proof-of-Work + captcha for posting comments. |
| `loginapi.User#createUser` | Still scrapes `span.username` / `img.nav-avatar` from `GET /` via Jsoup (safely closes responses, ignores non-200s, throttled + disabled during theme toggles). |
| `ScrapeTags.DATA_FOLDER` | References `maxwai/NClientV3` for upstream tag JSON catalog updates (bug tracker link in Settings now points to `ntlinhkana/meta/issues/new`). |
| Compatibility-Retained Legacy Classes | `BookmarkActivity`/`BookmarkAdapter` (hidden from UI; kept for DB/backup schema safety), `RandomActivity` & `RandomFavoriteActivity` (thin trampolines), `CustomImageView`, `CustomSwipe`, `GenericAdapter` (used only for its `ViewHolder`). Dead legacy XML layouts (`nav_header_main.xml`, `info_layout.xml`, `sub_tag_layout.xml`, `entry_layout_single.xml`, `entry_download_layout_compact.xml`, `activity_random.xml`) have been removed. |

### 10.2 Practical Change Impact Guide

| Area to Modify | Primary Files to Touch | Invariants & Side Effects to Watch |
| :--- | :--- | :--- |
| **Outer Navigation / Tabs / Search FAB** | `MainActivity`, `MetaBottomNavController`, `MainHostViewModel`, `MainSubScreenViewModel`, `components/fragments/*TabFragment` | Only `activity_main_host.xml` may include `view_meta_bottom_bar.xml`; preserve `hide()`/`show()` + synchronous `commitNowAllowingStateLoss()` restore on recreate; keep `MainSubScreenViewModel` synced before Sub-Screen theme toggles. |
| **Theming, Switches & Dark/Light/OLED** | `ThemeHelper`, `styles.xml`, `values-night/styles.xml`, `res/color/selector_meta_switch_*.xml`, `CrashApplication`, `GeneralActivity` | Route all Light/Dark/OLED transitions through `ThemeHelper#resolveSwitchAction`; keep `@style/PreferenceThemeOverlay.Meta` in BOTH `values/styles.xml` and `values-night/styles.xml`; never run network/auth probes inside `isThemeRecreationWindowActive()`. |
| **Manage Tags & Tag Filtering** | `TagFilterActivity`, `TagTypePage`, `TagsAdapter`, `TagFilterPolicy`, `DatabaseHelper`, `Queries.TagTable` | Keep `TabLayoutMediator` `smoothScroll = false` + `TagFilterPolicy.QuerySignature` deduplication + `Tags` SQLite indices + `setHasStableIds(true)`; never run `Tags` DB reads/writes on UI thread; keep Search via bottom-right Floating Monet Search FAB + inline bar. |
| **Card Layout & Thumbnails** | `entry_layout.xml`, `GalleryCardBinder`, `ImageDownloadUtility`, `MetaGlideModule` | Keep `fitCenter` + `H,100:140` + `dontAnimate()` so covers remain uncropped and snap-free; never reintroduce card long-press title blanking. |
| **Gallery Detail, Live Ring & Random Flow** | `GalleryActivity`, `GalleryAdapter`, `GalleryDownloadTileState`, `DownloadQueue`, `tags_layout.xml`, `RandomGalleryPool` | Keep bottom nav hidden, keep top-right toolbar to 1 icon (Favorite heart), unregister `DownloadObserver` on `onDestroy`/`swapToGallery`, use targeted payload updates for download ticks. |
| **Related Galleries Recommender** | `RelatedQueryPlanner`, `RelatedGalleryPager`, `RelatedGalleriesActivity` | Keep `RelatedQueryPlanner` pure-JVM; keep pager sequential/lazy (<=2 requests per page) and retain online seed/tag hydration fallback for offline `LocalGallery` sources. |
| **Manga Reader & HUD** | `ZoomActivity`, `ReaderHudScrollStateMachine`, `ReaderImageOptions`, `ReaderPagePrefetcher`, `ZoomFragment`, `WebtoonAdapter` | Keep `ReaderImageOptions` identical between prefetcher & renderers; never mutate Webtoon `paddingTop` during scroll/HUD toggles. |
| **Single-Page Image Saving** | `SavedImageConfig`, `PageImageSaver`, `OnboardingActivity` (Step 7), `GeneralPreferenceFragment` | Never request `WRITE_EXTERNAL_STORAGE` on API 29+ for `PUBLIC_GALLERY`/`CUSTOM_SAF`; preserve raw bytes and SAF revoked-access fallback. |
| **Downloads & Legacy Compatibility** | `GalleryDownloaderV2`, `DownloadConcurrencyPolicy`, `FakeInspector`, `LocalGallery`, `LocalAdapter`, `GalleryFolder`, `Exporter`/`Importer` | Never alter `NClientV3/Download/<title>/`, `.<id>`, `.nomedia` JSON, or `Entries.db` v15 table formats; keep `^\.(\d+)$` ID matching and Downloaded grid-only cards + active-download Open Gallery action intact. |
| **Settings, Grouped Cards & Search** | `res/xml/settings*.xml`, `GeneralPreferenceFragment`, `FluentPreferenceCardDecoration`, `SettingsSearchIndex` | Keep `wifi_usage`/`mobile_usage` stored as exact `int` (`0..2`) in `"Settings"`; update `SettingsSearchIndex` + `SettingsSearchIndexTest` whenever adding/moving preference keys. |
| **Shared Sheets, Pager & Empty States** | `FluentDialogs`, `FluentEmptyStateView`, `PageSwitcher`, `DefaultDialogs`, `RangeSelector` | Keep `PageSwitcher` arrows at `48dp × 48dp` minimum touch targets; use `ProgressBar` (not `LinearProgressIndicator`) where `setIndeterminate` flips while visible. |
