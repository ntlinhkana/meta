# NClientV3 Codebase Architecture & Ground-Truth Technical Audit

> **Audit Scope:** Full static inspection of all 410 workspace files (excluding `.git/`, `build/`, `.gradle/`, `.idea/`), including all **141** main Java files across **27** packages (`22,753` LOC), **2** JUnit 4 test files (`252` LOC), Gradle Kotlin DSL build scripts, `AndroidManifest.xml`, XML resources/menus/preferences, `scripts/` Python tooling, `data/` datasets, `.github/` CI workflows, and `docs/openapi.json`.

---

## 1. System Overview & Tech Stack

### 1.1 Architectural Summary
**NClientV3** is an unofficial Android manga/doujinshi client for `nhentai.net` (historically forked from `Dar9586/NClientV2` to `maxwai/NClientV3` and released under `ILFforever/NClientV3`). It provides browsing, tag/range search, local and account-synced blacklists, unified two-way favorite syncing, reading-status collections, offline downloading, PDF/ZIP export, comments viewing, public user profiles, biometric app locking, and a launcher-icon disguise.

The architecture is an **Activity-centric monolith** without dependency injection, ViewModels, Room, or reactive streams:
- **Global Static Service Locators:** Process-wide state and singletons live on static fields in `Global`, `Database`, `Login`, `StatusManager`, `DownloadQueue`, `FavoriteSyncManager`, and `NotificationSettings`.
- **Direct SQLite Persistence:** A raw `SQLiteOpenHelper` (`DatabaseHelper`, DB `Entries.db` v15, 11 tables) accessed via nested static DAO-like classes inside `Queries`.
- **Hybrid HTTP + WebView Networking:** Shared `OkHttpClient` (`Global.client`) using `PersistentCookieJar` (`CustomCookieJar`), `CustomInterceptor` (Cloudflare 503/403 WebView challenge interception), and `ApiAuthInterceptor` (`Authorization: User <token>` / `Authorization: Key <key>` for `/api/v2/`). Most read paths target the nhentai REST API v2 (`/api/v2/*`); login, Cloudflare clearance, user profile scraping (`loginapi.User`), and legacy CSRF-based actions (`AuthRequest`/`CSRFGet`) interact with HTML pages or WebView cookies.
- **Image & Reader Pipeline:** Glide 5 (`GlideX`, `ImageDownloadUtility`) backed by a vendored copy of Chris Banes' `PhotoView` inside `ViewPager2` (`ZoomFragment`) and `RecyclerView` (`WebtoonAdapter`).
- **Background Execution:** Mix of `androidx.work.Worker` (`DownloadGalleryV2`, `CreatePdfOrZip`, `ScrapeTags`), raw `Thread` subclasses (`InspectorV3`, `CommentsFetcher`, `CommentCountFetcher`, `UserProfileFetcher`, `LoadTags`, `AuthRequest`, `CSRFGet`, `Manager`, `PageChecker`), custom `ThreadAsyncTask` (`FakeInspector`), and OkHttp async callbacks.

### 1.2 Build Matrix

| Dimension | Configuration (Source Citation) |
| :--- | :--- |
| **Gradle Wrapper** | `9.5.1` (`gradle/wrapper/gradle-wrapper.properties`, SHA-256 verified) |
| **Android Gradle Plugin (AGP)** | `9.2.1` (`build.gradle.kts:12`) |
| **Java Source / Target** | `JavaVersion.VERSION_11` (`app/build.gradle.kts:77-78`); CI builds with Temurin JDK 17 (`.github/workflows/android.yml:18-23`) |
| **Java Compiler Flags** | `-Xlint:unchecked`, `-Werror` (`build.gradle.kts:28-32`); `-Xlint:deprecation` commented out |
| **Repositories** | `google()`, `mavenCentral()`, `https://jitpack.io` (`build.gradle.kts:4-9, 20-25`) |
| **Namespace / Application ID** | `namespace = "com.maxwai.nclientv3"` (`app/build.gradle.kts:95`); `applicationId = "com.IlFforever.nclientv3"` (`app/build.gradle.kts:33`) |
| **Version** | `versionName = "4.5.0"`, `versionCode = 450000` (`"%d%d%02d%02d".format(4, 5, 0, 0)`) (`app/build.gradle.kts:16-20, 36-39`) |
| **SDK Targets (`compileSdk`)** | `compileSdk = 36` (`app/build.gradle.kts:31`) |
| **Product Flavor: `post28`** | Dimension `sdk`: `minSdk = 28`, `targetSdk = 36` (`app/build.gradle.kts:45-49`) |
| **Product Flavor: `pre28`** | Dimension `sdk`: `minSdk = 26`, `targetSdk = 28` (`app/build.gradle.kts:50-54`) |
| **Build Type: `release`** | `isMinifyEnabled = true`, `isShrinkResources = true`, `proguard-android-optimize.txt` + `app/proguard-rules.pro`, `versionNameSuffix = "-release"`, `resValue("string", "app_name", "NClientV3")`, signed via root `keystore.properties` (`app/build.gradle.kts:11-14, 24-29, 57-64`) |
| **Build Type: `debug`** | `applicationIdSuffix = ".debug"`, `versionNameSuffix = "-debug"`, `resValue("string", "app_name", "NClientV3 Debug")` (`app/build.gradle.kts:65-69`) |
| **Build Type: `RelWithDebInfo`** | `initWith(release)`, `versionNameSuffix = "-relwithdebinfo"`, `isDebuggable = true` (`app/build.gradle.kts:70-74`) |
| **BuildConfig & Features** | `buildConfig = true`, `resValues = true`; standard AGP fields only (`BuildConfig.VERSION_NAME`, `BuildConfig.FLAVOR`, `BuildConfig.APPLICATION_ID`, `BuildConfig.DEBUG`, `BuildConfig.BUILD_TYPE`, `BuildConfig.VERSION_CODE`); no custom `buildConfigField` entries (`app/build.gradle.kts:96-99`) |
| **Gradle Properties** | `android.nonTransitiveRClass=false`, `android.useAndroidX=true`, `org.gradle.jvmargs=-Xmx1536m`, `org.gradle.warning.mode=all` (`gradle.properties:9-12`) |
| **MultiDex / Vector Drawables** | `multiDexEnabled = true`, `vectorDrawables.useSupportLibrary = true` (`app/build.gradle.kts:38, 40`) |
| **ProGuard / R8 Rules** | `app/proguard-rules.pro`: `-keepnames class ** { *; }`, `-keepattributes SourceFile,LineNumberTable`, `-ignorewarnings`, Glide `GlideModule`/`AppGlideModule`/`ImageHeaderParser$**` keep rules, `-dontwarn VideoDecoder` |
| **Lint & Testing** | `lint { abortOnError = false; checkReleaseBuilds = false; disable += "RestrictedApi" }`; `beforeVariants { it.enableAndroidTest = false }`; `testOptions.unitTests.isReturnDefaultValues = true` (`app/build.gradle.kts:80-84, 104-111, 151-153`) |
| **Custom APK Renaming Task** | `CreateRenamedApk` copies single variant APK to `NClientV3_<version>[_pre28][_debug|_relwithdebinfo].apk` and mirrors non-debug builds into `app/build/outputs/apk/release/` (`app/build.gradle.kts:115-150, 197-223`) |

### 1.3 Complete Dependency Table

| Artifact | Version | Scope | Exact Role in Codebase |
| :--- | :--- | :--- | :--- |
| `com.android.tools.build:gradle` | `9.2.1` | `classpath` | Android Gradle Plugin (`build.gradle.kts:12`) |
| `androidx.appcompat:appcompat` | `1.7.1` | `implementation` | `AppCompatActivity`, `Toolbar`, `SearchView`, `AppCompatDelegate` (night mode & per-app locales), `AlertDialog` |
| `androidx.cardview:cardview` | `1.0.0` | `implementation` | `CardView` base for `PageSwitcher` and gallery grid/list item cards (`entry_layout.xml`, `BlackCardView` style) |
| `androidx.constraintlayout:constraintlayout` | `2.2.1` | `implementation` | Primary layout container across Activities, `MultichoiceAdapter`, `CFTokenView`, `ZoomActivity` |
| `androidx.fragment:fragment` | `1.8.9` | `implementation` | `Fragment` subclasses (`ZoomFragment`, `TagTypePage`, `PlaceholderFragment`, `GeneralPreferenceFragment`) |
| `androidx.preference:preference` | `1.2.1` | `implementation` | `PreferenceFragmentCompat`, `ListPreference`, `SwitchPreferenceCompat`, `SeekBarPreference` (`res/xml/settings*.xml`) |
| `androidx.viewpager2:viewpager2` | `1.1.0` | `implementation` | `ViewPager2` + `FragmentStateAdapter` in `ZoomActivity`, `TagFilterActivity`, `StatusViewerActivity` |
| `androidx.recyclerview:recyclerview` | `1.4.0` | `implementation` | All list/grid screens, `DiffUtil` in `FavoriteAdapter`, `CustomGridLayoutManager`, `CustomLinearLayoutManager`, `WebtoonAdapter` |
| `androidx.work:work-runtime` | `2.11.2` | `implementation` | `WorkManager` / `OneTimeWorkRequest` / `Worker` for `DownloadGalleryV2`, `CreatePdfOrZip`, `ScrapeTags` |
| `androidx.core:core-splashscreen` | `1.2.0` | `implementation` | Declared in `app/build.gradle.kts:167`; **not called in Java** (only platform `android:windowSplashScreenBackground` in `styles.xml:8`) |
| `androidx.swiperefreshlayout:swiperefreshlayout` | `1.2.0` | `implementation` | Pull-to-refresh (`BaseActivity#refresher`, `PlaceholderFragment`, unused `CustomSwipe`) |
| `androidx.biometric:biometric` | `1.1.0` | `implementation` | `BiometricPrompt` + `BiometricManager` (`BIOMETRIC_WEAK \| DEVICE_CREDENTIAL`) in `PINActivity` and `GeneralPreferenceFragment` |
| `com.google.android.material:material` | `1.14.0` | `implementation` | `Theme.MaterialComponents.DayNight.NoActionBar`, `MaterialAlertDialogBuilder`, `Snackbar`, `NavigationView`, `TabLayout`, `TabLayoutMediator`, `Chip`/`ChipGroup`, `CollapsingToolbarLayout`, `FloatingActionButton`, `MaterialButton`, `SwitchMaterial` |
| `com.github.bumptech.glide:glide` | `5.0.7` | `implementation` | Image loading, disk/memory caching, `Rotate` transformation, `GifDrawable`, `.preload()` (`GlideX`, `ImageDownloadUtility`, `ZoomFragment`, `WebtoonAdapter`). Excludes `com.android.support`. |
| `com.github.bumptech.glide:okhttp3-integration` | `5.0.7@aar` | `implementation` | Registers Glide's default `OkHttpLibraryGlideModule` (creates its own default `OkHttpClient`, **not** `Global.client`) |
| `com.github.bumptech.glide:compiler` | `5.0.7` | `annotationProcessor` | Glide annotation processor; currently processes zero `@GlideModule` classes because no `AppGlideModule` exists in source |
| `com.squareup.okhttp3:okhttp-urlconnection` | `5.4.0` | `implementation` | Transitive core OkHttp3 (`OkHttpClient`, `Request`, `Response`, `Cookie`, `Interceptor`, `HttpUrl`, `FormBody`) used for all network traffic |
| `com.github.franmontiel:PersistentCookieJar` | `v1.0.1` | `implementation` | `ClearableCookieJar`, `SetCookieCache`, `SharedPrefsCookiePersistor` wrapped by `CustomCookieJar` (via JitPack) |
| `org.jsoup:jsoup` | `1.22.2` | `implementation` | HTML DOM parsing solely in `loginapi.User#createUser` (`span.username`, `img.nav-avatar`) |
| `com.github.yukuku:ambilwarna` | `2.0.1` | `implementation` | HSV color picker (`AmbilWarnaDialog`) for custom reading statuses (`GalleryActivity`, `StatusManagerAdapter`) |
| `me.zhanghai.android.fastscroll:library` | `1.3.0` | `implementation` | `FastScrollerBuilder` applied via `Global#applyFastScroller` in `GeneralActivity`, `GalleryAdapter`, `PlaceholderFragment`, `TagTypePage` (`<uses-sdk tools:overrideLibrary>` in Manifest) |
| `junit:junit` | `4.13.2` | `testImplementation` | Local JVM unit tests (`FavoriteSyncManagerTest`, `UtilityHostTest`) |

### 1.4 Localization & Resource Pipeline
- **Crowdin Integration (`crowdin.yml`):** Maps `/app/src/main/res/values/strings.xml` to `/app/src/main/res/values-%android_code%/%original_file_name%` with `translate_attributes: 0`.
- **Fork-Specific String Separation:** `res/values/favorite_sync.xml` and `res/values/favorites_toolbar.xml` are intentionally separated from `strings.xml` and translated in-repo across all locale directories so upstream Crowdin syncs do not overwrite or ignore fork-only keys (`favorite_sync.xml:2-6`).
- **Per-App Locale Configuration:**
  - `app/src/main/res/resources.properties` sets `unqualifiedResLocale=en-US`.
  - `app/build.gradle.kts:100-103` sets `androidResources { generateLocaleConfig = true }`, generating `res/xml/_generated_res_locale_config.xml` at build time.
  - `app/build.gradle.kts:85-94` sets `bundle.language.enableSplit = false` so all language resources stay inside every APK/AAB.
  - `AndroidManifest.xml:205-212` registers `androidx.appcompat.app.AppLocalesMetadataHolderService` (`autoStoreLocales=true`) for Android <13 locale storage.
  - At runtime, `GeneralPreferenceFragment#getLocaleListFromXml` reads `_generated_res_locale_config` via `XmlPullParser` to populate the language `ListPreference`, and switching calls `AppCompatDelegate.setApplicationLocales(newLocale)` (`GeneralPreferenceFragment.java:115-165, 268-278`). `MainActivity#onResume` syncs `AppCompatDelegate.getApplicationLocales()` back into `Settings` pref `key_language` (`MainActivity.java:515-519`).
- **Supported Locale Resource Directories (13 total including default):**
  - Default (`en-US`): `res/values/`
  - Localized (`12` locales, each containing `strings.xml`, `favorite_sync.xml`, `favorites_toolbar.xml`): `values-ar-rSA`, `values-de-rDE`, `values-es-rES`, `values-fr-rFR`, `values-it-rIT`, `values-ja-rJP`, `values-pt-rBR`, `values-ru-rRU`, `values-tr-rTR`, `values-uk-rUA`, `values-zh-rCN`, `values-zh-rTW`.
  - Qualifier overrides: `values-night/colors.xml`, `values-w820dp/dimens.xml`, `drawable-night/`, `layout-land/activity_random.xml`.

---

## 2. Repository Layout & Complete Package Map

### 2.1 Annotated Repository Tree

```text
F:\NClientV3
├── .editorconfig                          # UTF-8, 4-space indent, LF line endings
├── .gitignore                             # Excludes .gradle, build, keystore.properties, *.jks, crowdin.properties
├── .github/
│   ├── dependabot.yml                     # Weekly updates for gradle (/), pip (/scripts), github-actions (/)
│   ├── ISSUE_TEMPLATE/                    # bug_report.yaml, feature_request.yaml, config.yml
│   ├── PULL_REQUEST_TEMPLATE.md           # PR submission template
│   └── workflows/
│       ├── android.yml                    # CI: JDK 17, dummy keystore, testPost28DebugUnitTest, assembleDebug, bundleDebug, lintPost28Debug
│       ├── dependencies.yml               # GitHub dependency graph submission on push to main
│       └── update_data.yml                # Weekly cron (Sun 01:42 UTC) running scripts/update_tags.py -> PR to ci/update-tags
├── DCO / LICENSE / README.md / SECURITY.md
├── build.gradle.kts                       # Root Gradle buildscript (AGP 9.2.1), repos, -Xlint:unchecked -Werror
├── settings.gradle.kts                    # Single module: include(":app")
├── gradle.properties                      # AndroidX, nonTransitiveRClass=false, heap 1536m
├── crowdin.yml                            # Crowdin translation mapping for strings.xml
├── gradlew / gradlew.bat                  # Gradle wrapper scripts
├── gradle/wrapper/
│   ├── gradle-wrapper.jar                 # Wrapper runtime binary
│   └── gradle-wrapper.properties          # Gradle 9.5.1 + SHA-256
├── data/
│   ├── tags.json                          # 2.28 MB minified JSON array of 85,051 tags [id, name, count, category]
│   ├── tagsPretty.json                    # 6.71 MB 4-space indented mirror of tags.json
│   └── tagsVersion                        # Monotonic integer version string (currently "34")
├── docs/
│   ├── openapi.json                       # 305 KB vendored nhentai API v2 OpenAPI 3.1.0 spec (v2.0.0+71a8966, 89 paths, 117 schemas)
│   └── images/phoneScreenshots/           # img1.png, img2.png, img3.png, img4.jpg (README screenshots)
├── scripts/
│   ├── apiref.py                          # Stdlib CLI to search/inspect/refresh docs/openapi.json
│   ├── update_tags.py                     # Scraper updating data/tags.json, data/tagsPretty.json, data/tagsVersion from /api/v2/tags/*
│   └── requirements.txt                   # ratelimit~=2.2.1, requests~=2.34.2
└── app/
    ├── .gitignore                         # /build
    ├── build.gradle.kts                   # Application config, flavors (post28/pre28), buildTypes, dependencies, CreateRenamedApk
    ├── proguard-rules.pro                 # R8 keep rules for stack traces and Glide
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml        # Permissions, CrashApplication, 20 Activities, 2 aliases, FileProvider, locale service
        │   ├── ic_launcher-web.png / ic_launcher_calculator-playstore.png
        │   ├── java/com/maxwai/nclientv3/ # 141 Java source files across 27 packages
        │   └── res/                       # drawables, 56 layouts, 10 menus, mipmaps, 13 locale values dirs, 6 xml configs
        └── test/java/com/maxwai/nclientv3/
            ├── settings/FavoriteSyncManagerTest.java  # 17 JUnit 4 tests for 3-way sync plan & write tally
            └── utility/UtilityHostTest.java           # 6 JUnit 4 tests for host-matching security predicate
```

### 2.2 Exhaustive Java Package Map (All 27 Main Packages + 2 Test Packages)

| Package | Files | Responsibility | Complete Class Inventory | Inbound Dependencies (Callers) | Outbound Dependencies (Callees) |
| :--- | :---: | :--- | :--- | :--- | :--- |
| `com.maxwai.nclientv3` | 20 | All Android `Activity` screens and top-level UI orchestration | `ApiKeyActivity`, `BookmarkActivity`, `CommentActivity`, `CopyToClipboardActivity`, `FavoriteActivity`, `GalleryActivity`, `HistoryActivity`, `LocalActivity`, `LoginActivity`, `MainActivity`, `PINActivity`, `RandomActivity`, `RandomFavoriteActivity`, `SearchActivity`, `SettingsActivity`, `StatusManagerActivity`, `StatusViewerActivity`, `TagFilterActivity`, `UserProfileActivity`, `ZoomActivity` | `AndroidManifest`, `adapters`, `api.comments`, `api.local`, `async.database.export`, `async.downloader`, `components.views`, `ui.main`, `settings` | `adapters`, `api.*`, `async.*`, `components.*`, `files`, `loginapi`, `settings`, `ui.main`, `utility` |
| `com.maxwai.nclientv3.adapters` | 14 | `RecyclerView` adapters and ViewHolders for lists, grids, tags, comments, statuses, local downloads, and webtoon reader | `BookmarkAdapter`, `CommentAdapter`, `FavoriteAdapter`, `GalleryAdapter`, `GenericAdapter`, `HistoryAdapter`, `ListAdapter`, `LocalAdapter`, `RecentCommentAdapter`, `RecentFavoriteAdapter`, `StatusManagerAdapter`, `StatusViewerAdapter`, `TagsAdapter`, `WebtoonAdapter` | Root Activities, `api.comments.CommentsFetcher`, `api.local.FakeInspector`, `components.widgets.TagTypePage`, `ui.main.PlaceholderFragment` | Root Activities, `api.*`, `async.*`, `components.*`, `files`, `github.chrisbanes.photoview`, `settings`, `utility` |
| `com.maxwai.nclientv3.api` | 3 | Primary REST API v2 gallery fetcher (`InspectorV3`), random gallery prefetcher, and lightweight gallery list entity | `InspectorV3`, `RandomLoader`, `SimpleGallery` | Root Activities, `adapters`, `api.components`, `async`, `async.downloader`, `async.database`, `components.classes` | `api.components`, `api.enums`, `api.local`, `async.database`, `components.classes`, `files`, `settings`, `utility`, OkHttp3 |
| `com.maxwai.nclientv3.api.comments` | 4 | Gallery comment & poster models, comment list fetcher (paginated), and comment count fetcher | `Comment`, `CommentCountFetcher`, `CommentsFetcher`, `User` | `CommentActivity`, `adapters.CommentAdapter` | `CommentActivity`, `adapters.CommentAdapter`, `settings.Global`, `utility`, OkHttp3 |
| `com.maxwai.nclientv3.api.components` | 7 | Core domain models (`Gallery`, `GalleryData`, `GenericGallery`, `Page`, `Ranges`, `Tag`, `TagList`) and serialization/URL helpers | `Gallery`, `GalleryData`, `GenericGallery`, `Page`, `Ranges`, `Tag`, `TagList` | Almost every package across UI, adapters, API, database, downloader, settings | `api.SimpleGallery`, `api.enums`, `async.database`, `components.classes.Size`, `files`, `settings.Global`, `utility`, OkHttp3 |
| `com.maxwai.nclientv3.api.enums` | 8 | Typed constants/enums for API requests, image roles, languages, sort orders, tag metadata, and title preferences | `ApiRequestType`, `ImageType`, `Language`, `SortType`, `SpecialTagIds`, `TagStatus`, `TagType`, `TitleType` | All layers (`api`, `adapters`, `async`, `components`, `files`, `loginapi`, `settings`, root Activities) | `R.string` only (leaf layer) |
| `com.maxwai.nclientv3.api.local` | 3 | Offline gallery scanning (`FakeInspector`), disk-backed gallery model (`LocalGallery`), and local sort bitmask | `FakeInspector`, `LocalGallery`, `LocalSortType` | `LocalActivity`, `adapters.GalleryAdapter`, `adapters.LocalAdapter`, `api.InspectorV3`, `async.MetadataFetcher`, `async.converters.CreatePdfOrZip`, `async.downloader.GalleryDownloaderV2`, `settings.Global` | `LocalActivity`, `adapters.LocalAdapter`, `api.components`, `api.enums`, `components.ThreadAsyncTask`, `components.classes.Size`, `files`, `utility` |
| `com.maxwai.nclientv3.api.users` | 2 | Public user profile model (with nested `RecentFavorite` & `RecentComment`) and profile HTTP fetcher | `UserProfile`, `UserProfileFetcher` | `UserProfileActivity`, `adapters.RecentCommentAdapter`, `adapters.RecentFavoriteAdapter` | `settings.Global`, `utility`, OkHttp3 |
| `com.maxwai.nclientv3.async` | 3 | Standalone background workers/jobs: old-download metadata backfill, GitHub tag DB sync (`Worker`), and GitHub release updater | `MetadataFetcher`, `ScrapeTags`, `VersionChecker` | `MainActivity`, `components.views.GeneralPreferenceFragment`, `components.widgets.TagTypePage` | `api.InspectorV3`, `api.components`, `api.enums`, `api.local`, `async.database`, `settings.Global`, `utility`, WorkManager, OkHttp3 |
| `com.maxwai.nclientv3.async.converters` | 1 | WorkManager `Worker` exporting a `LocalGallery` to `.pdf` (`PdfDocument`) or `.zip` (`ZipOutputStream`) | `CreatePdfOrZip` | `LocalActivity`, `adapters.LocalAdapter` | `api.local.LocalGallery`, `settings.Global`, `settings.NotificationSettings`, `utility.LogUtility`, WorkManager, `FileProvider` |
| `com.maxwai.nclientv3.async.database` | 2 | `SQLiteOpenHelper` schema/migrations (`DatabaseHelper`) and all SQLite table queries (`Queries` with 12 nested classes) | `DatabaseHelper`, `Queries` | `CrashApplication`, `settings.*`, `api.*`, `adapters.*`, `async.*`, `components.*`, root Activities | `api.InspectorV3`, `api.SimpleGallery`, `api.components`, `api.enums`, `async.downloader`, `components.classes.Bookmark`, `components.status`, `settings`, `utility` |
| `com.maxwai.nclientv3.async.database.export` | 3 | Full DB + SharedPreferences ZIP backup exporter, ZIP importer with legacy-format detector, and worker `Thread` | `Exporter`, `Importer`, `Manager` | `SettingsActivity` | `SettingsActivity`, `async.database.Queries`, `settings.Database`, `utility.LogUtility` |
| `com.maxwai.nclientv3.async.downloader` | 6 | Sequential gallery download engine: WorkManager worker, in-memory queue, notification manager, per-gallery state machine, startup page verifier | `DownloadGalleryV2`, `DownloadObserver`, `DownloadQueue`, `GalleryDownloaderManager`, `GalleryDownloaderV2`, `PageChecker` | `CrashApplication`, `FavoriteActivity`, `MainActivity`, `LocalActivity`, `adapters.LocalAdapter`, `async.database.Queries`, `components.views.RangeSelector` | `GalleryActivity`, `api.InspectorV3`, `api.SimpleGallery`, `api.components`, `api.local`, `async.database`, `settings`, `utility`, WorkManager, OkHttp3 |
| `com.maxwai.nclientv3.components` | 4 | Cross-cutting infrastructure: Cloudflare WebView cookie poller, host-filtered persistent cookie jar, safe Glide wrapper, thread-based AsyncTask replacement | `CookieInterceptor`, `CustomCookieJar`, `GlideX`, `ThreadAsyncTask` | `settings.CustomInterceptor`, `settings.Global`, `settings.Login`, `api.local.FakeInspector`, `adapters.WebtoonAdapter`, `components.views.*`, `utility.ImageDownloadUtility` | `components.activities.GeneralActivity`, `components.views.CFTokenView`, `settings.Global`, `utility`, Glide, PersistentCookieJar |
| `com.maxwai.nclientv3.components.activities` | 3 | Custom `Application` (`CrashApplication`) and shared Activity base classes (`GeneralActivity`, `BaseActivity`) | `CrashApplication`, `GeneralActivity`, `BaseActivity` | `AndroidManifest`, all 20 root Activities, `components.CookieInterceptor`, `adapters.ListAdapter`, `components.views.GeneralPreferenceFragment` | `async.database`, `async.downloader`, `components.views.CFTokenView`, `components.widgets.CustomGridLayoutManager`, `settings`, `utility.network` |
| `com.maxwai.nclientv3.components.classes` | 4 | Value objects and generic UI helper: saved page `Bookmark`, search `History`, `Size`, and `MultichoiceAdapter` base | `Bookmark`, `History`, `MultichoiceAdapter`, `Size` | `adapters.BookmarkAdapter`, `adapters.HistoryAdapter`, `adapters.LocalAdapter`, `api.components.*`, `api.local.LocalGallery`, `async.database.Queries`, `LocalActivity` | `api.InspectorV3`, `api.components.Tag`, `api.enums`, `async.database.Queries`, `utility.LogUtility` |
| `com.maxwai.nclientv3.components.launcher` | 2 | Empty marker classes corresponding to `<activity-alias>` components for toggling real vs calculator app icon | `LauncherCalculator`, `LauncherReal` | `AndroidManifest`, `components.views.GeneralPreferenceFragment` | None (empty classes) |
| `com.maxwai.nclientv3.components.status` | 2 | Custom reading-status model (semi-transparent ARGB color + name) and in-memory registry synced with SQLite | `Status`, `StatusManager` | `GalleryActivity`, `adapters.StatusManagerAdapter`, `async.database.DatabaseHelper`, `async.database.Queries`, `ui.main.SectionsPagerAdapter` | `async.database.Queries` |
| `com.maxwai.nclientv3.components.views` | 5 | Complex compound views, fragments, and dialogs: Cloudflare WebView overlay, settings fragment, pagination bar, download range dialog, reader zoom fragment | `CFTokenView`, `GeneralPreferenceFragment`, `PageSwitcher`, `RangeSelector`, `ZoomFragment` | `GeneralActivity`, `SettingsActivity`, `MainActivity`, `FavoriteActivity`, `CommentActivity`, `GalleryActivity`, `ZoomActivity`, `components.CookieInterceptor` | `ZoomActivity`, `SettingsActivity`, `ApiKeyActivity`, `StatusManagerActivity`, `api.components`, `async`, `async.downloader`, `components.*`, `files`, `github.chrisbanes.photoview`, `settings`, `utility` |
| `com.maxwai.nclientv3.components.widgets` | 7 | Custom widgets & layout managers (`ChipTag`, `CustomGridLayoutManager`, `CustomLinearLayoutManager`, `CustomSearchView`, `TagTypePage`, plus unused `CustomImageView`, `CustomSwipe`) | `ChipTag`, `CustomGridLayoutManager`, `CustomImageView`, `CustomLinearLayoutManager`, `CustomSearchView`, `CustomSwipe`, `TagTypePage` | Root Activities, `adapters`, `components.activities.BaseActivity`, `ui.main.PlaceholderFragment`, `res/layout/activity_search.xml` | `TagFilterActivity`, `adapters.TagsAdapter`, `api.components.Tag`, `api.enums`, `async.ScrapeTags`, `settings`, `utility.LogUtility` |
| `com.maxwai.nclientv3.files` | 2 | On-disk downloaded gallery directory scanner (`GalleryFolder`) and `Parcelable` page `File` wrapper (`PageFile`) | `GalleryFolder`, `PageFile` | `ZoomActivity`, `adapters.GalleryAdapter`, `adapters.WebtoonAdapter`, `api.components.*`, `api.local.LocalGallery`, `components.views.ZoomFragment` | `api.enums.SpecialTagIds`, `settings.Global` |
| `com.maxwai.nclientv3.github.chrisbanes.photoview` | 13 | Vendored Chris Banes `PhotoView` pinch-zoom/pan/fling library with one documented fix in `PhotoViewAttacher#update` | `Compat`, `CustomGestureDetector`, `OnGestureListener`, `OnMatrixChangedListener`, `OnOutsidePhotoTapListener`, `OnPhotoTapListener`, `OnScaleChangedListener`, `OnSingleFlingListener`, `OnViewDragListener`, `OnViewTapListener`, `PhotoView`, `PhotoViewAttacher`, `Util` | `adapters.GalleryAdapter`, `adapters.WebtoonAdapter`, `components.views.ZoomFragment`, XML layouts (`fragment_zoom.xml`, `item_webtoon_page.xml`, `image_void_full.xml`) | Android framework & `androidx.appcompat.widget.AppCompatImageView` only |
| `com.maxwai.nclientv3.loginapi` | 2 | Logged-in account session helpers: HTML-scraped current `User` identity and `/api/v2/blacklist` tag sync `Thread` | `LoadTags`, `User` | `LoginActivity`, `MainActivity`, `settings.Login` | `api.components.Tag`, `api.enums.TagType`, `settings.Global`, `settings.Login`, `utility`, Jsoup, OkHttp3 |
| `com.maxwai.nclientv3.settings` | 13 | Process-wide config/state hub (`Global`), auth/interceptors, cookie/login lifecycle, unified favorites & two-way sync, tag prefs, notification throttling, page-jump dialog | `ApiAuthInterceptor`, `AuthCredentials`, `AuthRequest`, `AuthStore`, `CustomInterceptor`, `Database`, `DefaultDialogs`, `Favorites`, `FavoriteSyncManager`, `Global`, `Login`, `NotificationSettings`, `TagV2` | Virtually all packages across the application | `CopyToClipboardActivity`, `FavoriteActivity`, `api.*`, `async.database.Queries`, `components.*`, `loginapi.*`, `utility.*`, OkHttp3, PersistentCookieJar, FastScroller |
| `com.maxwai.nclientv3.ui.main` | 2 | `StatusViewerActivity` `ViewPager2` adapter and per-status gallery grid fragment | `PlaceholderFragment`, `SectionsPagerAdapter` | `StatusViewerActivity` | `StatusViewerActivity`, `adapters.StatusViewerAdapter`, `async.database.Queries`, `components.status.StatusManager`, `components.widgets.CustomGridLayoutManager`, `settings.Global` |
| `com.maxwai.nclientv3.utility` | 5 | Low-level utilities: HTML CSRF scraper, queued Glide image loader, UI-thread intent helper, logging wrapper, host/URL/file/share helpers | `CSRFGet`, `ImageDownloadUtility`, `IntentUtility`, `LogUtility`, `Utility` | Virtually all packages | `api.components.Gallery`, `components.GlideX`, `settings.Global`, Glide, OkHttp3, `FileProvider` |
| `com.maxwai.nclientv3.utility.network` | 1 | Live Wi-Fi vs Cellular transport tracker via `ConnectivityManager.NetworkCallback` | `NetworkUtil` | `CrashApplication`, `settings.Global` | `utility.LogUtility` |
| `com.maxwai.nclientv3.settings` *(test)* | 1 | Pure-JVM unit tests for `FavoriteSyncManager#plan` and `FavoriteSyncManager.Tally` | `FavoriteSyncManagerTest` | Gradle `testPost28DebugUnitTest` | `settings.FavoriteSyncManager` |
| `com.maxwai.nclientv3.utility` *(test)* | 1 | Pure-JVM unit tests for `Utility#belongsToSite` host-suffix cookie/auth guard | `UtilityHostTest` | Gradle `testPost28DebugUnitTest` | `utility.Utility` |

---

## 3. High-Level Architecture & Concurrency Model

### 3.1 System Architecture Diagram

```mermaid
flowchart TB
    subgraph UI["UI Layer (Activities, Fragments, Adapters, Custom Views)"]
        Launch["PINActivity / MainActivity"]
        Browse["SearchActivity / TagFilterActivity / BookmarkActivity / HistoryActivity"]
        Detail["GalleryActivity / CommentActivity / UserProfileActivity"]
        Reader["ZoomActivity -> ZoomFragment (ViewPager2) & WebtoonAdapter (RecyclerView)"]
        Library["FavoriteActivity / LocalActivity / StatusViewerActivity / StatusManagerActivity"]
        Account["LoginActivity (WebView) / ApiKeyActivity / SettingsActivity"]
    end

    subgraph Domain["Global Singletons & Domain Managers (com.maxwai.nclientv3.settings & components)"]
        Global["Global (Prefs, Paths, OkHttpClient, Layout Metrics)"]
        Login["Login + AuthStore (Cookies, JWT User Token, API Key, UserListener)"]
        FavMgr["Favorites + FavoriteSyncManager (2-Way Sync Engine)"]
        TagStat["TagV2 + StatusManager + NotificationSettings"]
        NetUtil["NetworkUtil (ConnectivityManager Callback)"]
    end

    subgraph Network["Networking, Auth & Scraping Layer"]
        OkHttp["Shared OkHttpClient (maxReq=25/host)"]
        CookieJar["CustomCookieJar (SetCookieCache + SharedPrefs 'Login')"]
        CFInt["CustomInterceptor -> CookieInterceptor -> CFTokenView (WebView)"]
        AuthInt["ApiAuthInterceptor (User Token > API Key for /api/v2/)"]
        Fetchers["InspectorV3 / CommentsFetcher / CommentCountFetcher / UserProfileFetcher / LoadTags / loginapi.User / AuthRequest+CSRFGet"]
    end

    subgraph Image["Reader & Image Pipeline"]
        Glide["Glide 5 (Own default OkHttpClient via okhttp3-integration)"]
        ImgUtil["ImageDownloadUtility (Per-Gallery Probe Queue) + GlideX"]
        Photo["Vendored PhotoView / PhotoViewAttacher"]
    end

    subgraph Storage["Local Storage & Persistence"]
        DB["Database -> DatabaseHelper -> Queries (Entries.db v15, 11 SQLite Tables)"]
        Prefs["SharedPreferences (Settings, ScrapedTags, History, Auth, UserToken, Login)"]
        Disk["External Storage / App-External NClientV3/{Download,Screen,PDF,ZIP,Update,Torrents,Backup}"]
        Backup["Exporter / Importer / Manager (ZIP JSON Backup)"]
    end

    subgraph Workers["Background Workers & Services"]
        DLWorker["DownloadGalleryV2 (WorkManager) + DownloadQueue + GalleryDownloaderV2"]
        ConvWorker["CreatePdfOrZip (WorkManager)"]
        TagWorker["ScrapeTags (WorkManager -> GitHub raw data/tags.json)"]
        MiscBg["VersionChecker / MetadataFetcher / FakeInspector (ThreadAsyncTask)"]
    end

    UI --> Domain
    UI --> Fetchers
    UI --> DB
    Reader --> Photo
    Reader --> Glide
    UI --> ImgUtil --> Glide
    Domain --> DB
    Domain --> Prefs
    Domain --> OkHttp
    FavMgr --> OkHttp
    FavMgr --> DB
    Fetchers --> OkHttp
    OkHttp --> CookieJar
    OkHttp --> CFInt
    OkHttp --> AuthInt
    AuthInt --> Login
    CFInt --> Login
    Workers --> OkHttp
    Workers --> DB
    Workers --> Disk
    Backup --> DB
    Backup --> Prefs
    Library --> Workers
    Detail --> Workers
    Account --> Backup
```

### 3.2 Threading & Asynchronous Execution Model

The codebase uses **seven** distinct concurrency mechanisms with minimal structured cancellation:

1. **Raw `Thread` Subclasses (One-Shot Per Request):**
   - `InspectorV3`, `CommentsFetcher`, `CommentCountFetcher`, `UserProfileFetcher`, `LoadTags`, `AuthRequest`, `CSRFGet`, `PageChecker`, `Manager` (backup/restore), and `LoginActivity.CookieWaiter` all extend `java.lang.Thread` and execute synchronous OkHttp `.execute()` calls or file I/O in `run()`.
   - Because Java `Thread` instances cannot be restarted, `MainActivity` clones `InspectorV3` via `InspectorV3#cloneInspector` before every refresh, page turn, sort change, or infinite-scroll append.
   - Only `LoginActivity.CookieWaiter` attempts `interrupt()` in `onDestroy()`, and even that is broken because `Utility#threadSleep` swallows `InterruptedException` without re-setting the interrupt flag (`Utility.java:153-159`, `LoginActivity.java:60-64`).
2. **Anonymous Fire-and-Forget `new Thread(...)`:**
   - Used in `FavoriteSyncManager#sync` (named `"favorite-sync"`), `GalleryData#readPagePath` (legacy row auto-refresh), `RandomFavoriteActivity#loadRandomGallery`, `SettingsActivity#refreshOldFormatGalleriesInBatches`, `SettingsActivity#retryFailedFetches`, `GeneralPreferenceFragment` (`MetadataFetcher`), `GalleryActivity#checkBookmark`, and `LocalAdapter#startGallery`.
3. **Custom `ThreadAsyncTask<Param, Progress, Result>` (`components/ThreadAsyncTask.java`):**
   - Minimal replacement for deprecated `android.os.AsyncTask` spawning an untracked `AsyncThread` and posting `onPreExecute`, `onProgressUpdate`, and `onPostExecute` via `activity.runOnUiThread(...)` guarded by `!Global.isDestroyed(activity)`. Used solely by `FakeInspector` (`LocalActivity`).
4. **OkHttp Asynchronous `Call#enqueue(Callback)`:**
   - Runs on OkHttp's internal `Dispatcher` thread pool (configured in `Global#reloadHttpClient` to `maxRequests = 25`, `maxRequestsPerHost = 25`). Used by `Favorites#setFavorite`, `ApiKeyActivity#validateAndSaveApiKey`, `VersionChecker`, `loginapi.User#createUser`, `TagsAdapter#onlineTagUpdate`, `CommentAdapter`, `CommentActivity`, `GalleryActivity#downloadTorrent`.
5. **WorkManager (`androidx.work.Worker`):**
   - `DownloadGalleryV2`: Enqueued as non-unique `OneTimeWorkRequest`s; serialized across concurrent workers via a static `ReentrantLock` (`DownloadGalleryV2.java:28, 84`). Each `doWork()` fetches metadata for all uninitialized entries in `DownloadQueue` (`obtainData()`), then downloads **one** gallery entry sequentially page-by-page.
   - `CreatePdfOrZip`: Enqueued as `OneTimeWorkRequest`; passes `LocalGallery` through a process-local `Collections.synchronizedMap(new HashMap<>())` keyed by a random int (`CreatePdfOrZip.java:45, 55-66`).
   - `ScrapeTags`: Enqueued once per process start from `MainActivity#checkUpdate`; downloads and batch-inserts `tags.json` in 5,000-tag SQLite transactions.
6. **Android `Filter` Worker Thread (`android.widget.Filter`):**
   - `FavoriteAdapter`, `TagsAdapter`, `LocalAdapter`, and `GenericAdapter` execute SQLite queries, `DiffUtil.calculateDiff`, or collection sorting inside `performFiltering(...)` on Android's `Filter` handler thread, publishing results on the main thread in `publishResults(...)`.
7. **UI Thread Marshalling:**
   - `Activity#runOnUiThread(...)`, `new Handler(Looper.getMainLooper()).post(...)` (`Favorites`, `ImageDownloadUtility`, `SettingsActivity`), `View#post(...)` (`CookieInterceptor`, `ZoomActivity`), and `ContextCompat.getMainExecutor(ctx).execute(...)` (`CrashApplication`, `GeneralPreferenceFragment`).

### 3.3 State Management & Inter-Component Communication

There is **no** EventBus, `LocalBroadcastManager`, `BroadcastReceiver`, `LiveData`, `StateFlow`, or `ViewModel`. Components communicate exclusively via:
- **Process-Wide Static State:**
  - `Global` (all parsed preferences, directory `File` handles, `OkHttpClient`, cached screen/gallery dimensions).
  - `Database.database` (`SQLiteDatabase` singleton mirrored into `Queries.db`).
  - `Login.user`, `Login.BASE_HTTP_URL`, `Login.applicationContext`, `Login.accountTag`.
  - `StatusManager.statusMap` (`HashMap<String, Status>`).
  - `DownloadQueue.downloadQueue` (`CopyOnWriteArrayList<GalleryDownloaderManager>`).
  - `FavoriteSyncManager.RUNNING` (`AtomicBoolean`), `FavoriteSyncManager.progress` (`volatile Progress`).
  - `GalleryData.queuedForRefresh` (`ConcurrentHashMap`-backed `Set<Integer>` preventing duplicate refreshes between `RandomFavoriteActivity` and `GalleryData#readPagePath`).
  - `ImageDownloadUtility.imageDownloadQueue` (`static HashMap<Gallery, List<Runnable>>` gating parallel image loads until first-page probe finishes).
  - `GeneralActivity.lastActivity` (`WeakReference<GeneralActivity>` used by `CookieInterceptor` to locate and attach `CFTokenView`).
  - `RandomActivity.loadedGallery` (static `Gallery` surviving config changes/re-entry until Back is pressed).
  - `CreatePdfOrZip.galleryMap` (static in-memory handoff map for WorkManager).
  - `MainActivity.firstTime` (boolean ensuring `VersionChecker` and `ScrapeTags` run once per process lifetime).
  - `VersionChecker.latest` (static string holding pending version across runtime permission prompt).
- **Observer / Callback Interfaces:**
  - `Login.UserListener` (`CopyOnWriteArrayList` in `Login`; subscribed by `MainActivity`).
  - `FavoriteSyncManager.Listener` (`CopyOnWriteArrayList` in `FavoriteSyncManager`; subscribed by `FavoriteActivity`).
  - `DownloadObserver` (`CopyOnWriteArraySet` per `GalleryDownloaderV2`; subscribed by `GalleryDownloaderManager` and `LocalAdapter`).
  - `InspectorV3.InspectorResponse`, `Favorites.UpdateCallback`, `UserProfileFetcher.Response`, `Manager.MigrationListener`, `MultichoiceAdapter.MultichoiceListener`, `PageSwitcher.PageChanger`, `ZoomFragment.OnZoomChangeListener`, `DefaultDialogs.DialogResults`, `RecentFavoriteAdapter.OnGalleryClick`, `CookieInterceptor.Manager`, `CSRFGet.Response`, `loginapi.User.CreateUser`.
- **Intent Extras:** All custom extras are prefixed with `context.getPackageName() + "."` (e.g., `com.IlFforever.nclientv3.GALLERY` or `.debug.GALLERY`). `Parcelable` models (`Gallery`, `SimpleGallery`, `LocalGallery`, `GalleryFolder`, `InspectorV3`, `Tag`, `Ranges`) are passed directly across Activities.

---

## 4. Application Lifecycle & Android Manifest Map

### 4.1 Startup Initialization Sequence (`Application#onCreate` -> Launcher -> `MainActivity`)

1. **`CrashApplication#onCreate()`** (`components/activities/CrashApplication.java:44-65`):
   - `AppCompatDelegate.setCompatVectorFromResourcesEnabled(true)`
   - `Global.initStorage(this)`: if `Global.hasStoragePermission(this)` is true (`SDK >= 31` always true; `< 31` checks `WRITE_EXTERNAL_STORAGE`), computes `MAINFOLDER` (`<save_path>/NClientV3`) and subdirectories (`Download`, `Screen`, `PDF`, `Update`, `ZIP`, `Torrents`, `Backup`), calls `mkdirs()`/`mkdir()`, and creates `<MAINFOLDER>/.nomedia`.
   - `Database.setDatabase(new DatabaseHelper(getApplicationContext()).getWritableDatabase())`:
     - On fresh install: `DatabaseHelper#onCreate` creates all 11 tables, calls `Database.setDatabase(db)`, seeds 3 language tags (`english`, `japanese`, `chinese`), 6 category tags (`doujinshi`, `manga`, `misc`, `western`, `non-h`, `artistcg`), and 6 default statuses (`Reading`, `Completed`, `On Hold`, `Dropped`, `Plan to read`, `None`).
     - On upgrade: `DatabaseHelper#onUpgrade` runs incremental migrations from `oldVersion` to `15`.
     - On every open: `DatabaseHelper#onOpen` sets DB reference, calls `Queries.StatusTable.initStatuses()` (loading `Status` rows into `StatusManager.statusMap`), and executes `Queries.GalleryTable.clearGalleries()` to prune unreferenced galleries/orphaned rows.
   - Version-upgrade check: compares `BuildConfig.VERSION_NAME` against `Settings["last_version"]` (default `"0.0.0"`). On mismatch, `afterUpdateChecks` deletes and recreates `Global.UPDATEFOLDER`, sets `check_update = true` on fresh install (`"0.0.0"`), and writes `last_version = BuildConfig.VERSION_NAME`.
   - `Global.initFromShared(this)`: reads all `Settings` preferences into static fields, removes legacy `"local_sort"` key, then calls:
     1. `Login.initLogin(context)` (sets `applicationContext`, `accountTag`, `BASE_HTTP_URL`)
     2. `Global.initHttpClient(context)` -> `Global.reloadHttpClient(context)` (builds `OkHttpClient` with `CustomCookieJar`, `CustomInterceptor`, `ApiAuthInterceptor`; imports WebView cookies; restores persisted `UserToken` into cookie jar; sets dispatcher 25/25; calls `Login.isLogged(context)` which triggers async `User.createUser` -> `LoadTags` if logged in, or `Login.logout()` if not)
     3. `Global.initTitleType(context)`
     4. `Global.loadNotificationChannel(context)` (registers channels `download_gallery`, `create_pdf`, `create_zip`, `favorite_sync`)
     5. `NotificationSettings.initializeNotificationManager(context)`
     6. `Global.initStorage(context)` (second call, now with configured `save_path`)
   - `NetworkUtil.initConnectivity(this)`: registers `ConnectivityManager.NetworkCallback` for `NET_CAPABILITY_INTERNET` across Wi-Fi/Cellular/Ethernet and reads initial transport type.
   - `TagV2.initMinCount(this)` and `TagV2.initSortByName(this)` (from `ScrapedTags` prefs).
   - `DownloadGalleryV2.loadDownloads(this)`: loads pending rows from `Downloads` joined with `Gallery`, sets each to `PAUSED`, adds to `DownloadQueue`, starts `PageChecker` thread (which calls `initDownload()` on each), and enqueues `DownloadGalleryV2` WorkRequest.
   - `registerActivityLifecycleCallbacks(new CustomActivityLifecycleCallback())`: attaches `ViewCompat.setOnApplyWindowInsetsListener` to every Activity's decor root view to apply `WindowInsetsCompat.Type.systemBars()` padding and return `CONSUMED`.
   - If `Build.VERSION.SDK_INT < Build.VERSION_CODES.S` (API < 31): reads `Settings["theme_select"]` and calls `AppCompatDelegate.setDefaultNightMode(...)`.
2. **Launcher Alias -> `PINActivity`** (`AndroidManifest.xml:35-69`, `PINActivity.java:25-87`):
   - `LauncherReal` (enabled by default) or `LauncherCalculator` (enabled when `fake_icon` pref is toggled) launches `PINActivity` (`MAIN`/`LAUNCHER`).
   - `GeneralActivity#getTheme` overlays `R.style.AppTheme_Black` if `Settings["black_theme"]` is true; `GeneralActivity#onCreate` applies `FLAG_SECURE` if `Global.hideMultitask()` is true and computes `Global.screenSize`/`galleryWidth`/`galleryHeight`.
   - If `Settings["has_credentials"]` is `false`, `PINActivity#onCreate` immediately calls `finish()`, whose override launches `MainActivity` and exits `PINActivity`.
   - If `true`, `PINActivity` triggers `BiometricPrompt` (`BIOMETRIC_WEAK | DEVICE_CREDENTIAL`), launching `MainActivity` only on `onAuthenticationSucceeded`.
3. **`MainActivity#onCreate()`** (`MainActivity.java:132-177`):
   - Checks `opensUnifiedFavorites(getIntent())` (redirects `/favorites/` deep links or favorite bookmarks straight to `FavoriteActivity`).
   - `selectStartMode()` resolves intent extras or deep link URI into an `InspectorV3` (default `ModeType.NORMAL` -> `InspectorV3.basicInspector(this, 1, resetDataset)`).
   - Subscribes `Login.UserListener`, sets up `Toolbar`, `NavigationView` drawer, `RecyclerView` (`ListAdapter`), `PageSwitcher`, `SwipeRefreshLayout`.
   - On first launch in process (`firstTime == true`): `checkUpdate()` triggers silent `VersionChecker(this, true)` (if `check_update` is true) and `ScrapeTags.startWork(this)`.
   - Starts `inspector.start()` to load page 1 of the gallery feed.

### 4.2 Registered Android Components (`app/src/main/AndroidManifest.xml`)

| Type | Component Name | Exported | Config Changes / Parent | Intent Filters & Deep Links (`nhentai.net`, `http`/`https`, `autoVerify="true"`) |
| :--- | :--- | :---: | :--- | :--- |
| `application` | `.components.activities.CrashApplication` | — | `allowBackup=true`, `requestLegacyExternalStorage=true`, `enableOnBackInvokedCallback=true`, `supportsRtl=true`, `theme=@style/AppTheme` | `fullBackupContent=@xml/backup_content`, `dataExtractionRules=@xml/data_extraction_rules` |
| `activity` | `.PINActivity` | `true` | `orientation\|screenSize` | `<category LAUNCHER>` (no `ACTION_MAIN`; targeted by aliases below) |
| `activity-alias` | `.components.launcher.LauncherReal` | `true` | `enabled=true`, `targetActivity=.PINActivity`, icon `ic_launcher` | `ACTION_MAIN` + `CATEGORY_LAUNCHER` |
| `activity-alias` | `.components.launcher.LauncherCalculator` | `true` | `enabled=false`, `targetActivity=.PINActivity`, icon `ic_launcher_calculator`, label `"Calculator"` | `ACTION_MAIN` + `CATEGORY_LAUNCHER` |
| `activity` | `.MainActivity` | `true` | `orientation\|screenSize`, `hardwareAccelerated=true`, parent `.PINActivity` | `ACTION_VIEW` (`DEFAULT`, `BROWSABLE`): `/`, `/search/`, `/parody/`, `/character/`, `/tag/`, `/artist/`, `/favorites/`, `/group/`, `/language/`, `/category/` |
| `activity` | `.GalleryActivity` | `true` | parent `.MainActivity` (+ `PARENT_ACTIVITY` meta-data) | `ACTION_VIEW` (`DEFAULT`, `BROWSABLE`): `pathPattern="/g/.*"` |
| `activity` | `.TagFilterActivity` | `true` | `orientation\|screenSize`, parent `.MainActivity` (+ meta-data) | `ACTION_VIEW` (`DEFAULT`, `BROWSABLE`): `/tags`, `/artists`, `/characters`, `/parodies`, `/groups` |
| `activity` | `.RandomActivity` | `true` | — | `ACTION_VIEW` (`DEFAULT`, `BROWSABLE`): `/random` |
| `activity` | `.ZoomActivity` | `false`* | `orientation\|screenSize`, parent `.GalleryActivity` | None |
| `activity` | `.LocalActivity` | `false`* | `orientation\|screenSize`, parent `.MainActivity` | None |
| `activity` | `.FavoriteActivity` | `false`* | `orientation\|screenSize`, parent `.MainActivity` | None |
| `activity` | `.RandomFavoriteActivity` | `false`* | parent `.FavoriteActivity` | None |
| `activity` | `.StatusManagerActivity` | `false`* | — | None |
| `activity` | `.StatusViewerActivity` | `false`* | — | None |
| `activity` | `.HistoryActivity` | `false`* | — | None |
| `activity` | `.BookmarkActivity` | `false`* | — | None |
| `activity` | `.CommentActivity` | `false`* | — | None |
| `activity` | `.UserProfileActivity` | `false`* | — | None |
| `activity` | `.SearchActivity` | `false`* | — | None |
| `activity` | `.SettingsActivity` | `false`* | — | None |
| `activity` | `.CopyToClipboardActivity` | `false`* | icon `ic_content_copy`, label `"Copy URL"` | None (launched explicitly via `Intent.EXTRA_INITIAL_INTENTS` in `Global#shareURL`) |
| `activity` | `.ApiKeyActivity` | `false`* | — | None |
| `activity` | `.LoginActivity` | `false`* | — | None |
| `provider` | `androidx.core.content.FileProvider` | `false` | `authorities="${applicationId}.provider"`, `grantUriPermissions=true` | `FILE_PROVIDER_PATHS=@xml/provider_paths` (exposes `.` and `/` for `external`, `external-files`, `cache`, `external-cache`, `files`, `external-media`) |
| `service` | `androidx.appcompat.app.AppLocalesMetadataHolderService` | `false` | `enabled=false` | `meta-data autoStoreLocales=true` |

*\*`android:exported` omitted; defaults to `false` when no intent filter is present. No custom `Service`, `BroadcastReceiver`, or `ContentProvider` classes exist in the codebase.*

**Manifest `<queries>`:** Declares `<intent>` for `ACTION_VIEW` with `mimeType="application/pdf"` (`AndroidManifest.xml:215-220`) for `CreatePdfOrZip` PDF opening.

### 4.3 Permissions & Backup Exclusion Map

| Permission (`AndroidManifest.xml:5-16`) | Runtime Request / Usage |
| :--- | :--- |
| `INTERNET` | All OkHttp3, Glide, and WebView traffic |
| `ACCESS_NETWORK_STATE` | `NetworkUtil#initConnectivity` (`ConnectivityManager.registerNetworkCallback`) |
| `POST_NOTIFICATIONS` | Checked in `NotificationSettings#notify`; requested **only** in `FavoriteActivity#requestNotificationPermission` (API 33+, requestCode `2`). Never requested before downloads or PDF/ZIP exports. |
| `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` | Requested on API < 31 (`MainActivity`, `GalleryActivity`, `ZoomActivity`, `VersionChecker`). `Global#hasStoragePermission` unconditionally returns `true` on `SDK_INT >= 31` (`Build.VERSION_CODES.S`). |
| `MANAGE_EXTERNAL_STORAGE` | Requested via `Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` in `SettingsActivity#requestStorageManager` (API 30+) only when the user selects `"Custom path"` for storage location. |
| `REQUEST_INSTALL_PACKAGES` | Used by `VersionChecker#installApp` via `Intent.ACTION_INSTALL_PACKAGE` + `FileProvider` URI for self-updating APKs. |
| `WAKE_LOCK` | Declared in manifest, **not** acquired via `PowerManager`; `SettingsActivity#acquireWakeLock` instead uses `WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON`. |

**Android Auto Backup & Device Transfer Rules (`res/xml/backup_content.xml`, `res/xml/data_extraction_rules.xml`):**
- Both files explicitly exclude credential preference files `Auth.xml`, `UserToken.xml`, and `Login.xml` from cloud backup and device-to-device transfer so API keys, JWT user tokens, and device-bound cookies are never copied off-device.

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
        +getMaxSize() Size
        +getMinSize() Size
        +getGalleryFolder() GalleryFolder
        +getGalleryData() GalleryData
    }
    class Gallery {
        -GalleryData galleryData
        -GalleryFolder folder
        -boolean onlineFavorite
        -List~SimpleGallery~ related
        -Language language
        -Size maxSize, minSize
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
        -String title, trueTitle
        -boolean valid, hasAdvancedData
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
        +createPagePath() String
    }
    class Page {
        -int page
        -ImageType imageType
        -Uri path, thumbPath
        -Size size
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
    class PageFile {
        -int page
        +toUri() Uri
    }
    class Comment {
        -int id, galleryId
        -User poster
        -Date postDate
        -String body
    }
    class UserProfile {
        -int id
        -String username, slug, avatarUrl, about, favoriteTags
        -Date dateJoined
        -List~RecentFavorite~ recentFavorites
        -List~RecentComment~ recentComments
    }

    GenericGallery <|-- Gallery
    GenericGallery <|-- SimpleGallery
    GenericGallery <|-- LocalGallery
    Gallery *-- GalleryData
    Gallery o-- GalleryFolder
    Gallery o-- SimpleGallery : related
    LocalGallery *-- GalleryData
    LocalGallery *-- GalleryFolder
    GalleryData *-- Page : cover, thumbnail, pages
    GalleryData *-- TagList
    SimpleGallery o-- TagList
    TagList *-- Tag
    GalleryFolder *-- PageFile
    Comment *-- User : api.comments.User
```

**Other Value Models & Enums:**
- `Ranges` (`api/components/Ranges.java`): Holds `fromPage`, `toPage`, `fromDate`, `toDate`, `fromDateUnit`, `toDateUnit` (`TimeUnit`: `HOUR('h')`, `DAY('d')`, `WEEK('w')`, `MONTH('m')`, `YEAR('y')`); `toQuery()` emits `pages:>=X pages:<=Y uploaded:>=Nu uploaded:<=Mu`.
- `Bookmark` (`components/classes/Bookmark.java`): Holds `url`, `page`, `ApiRequestType`, `tag` ID; reconstructs an `InspectorV3` via `createInspector`.
- `History` (`components/classes/History.java`): Search query string + `Date` serialized into `SharedPreferences` string set as `"<epochMs>|<query>"`.
- `Status` (`components/status/Status.java`): Custom status `name` + translucent `color` (`0x7fRRGGBB`); `opaqueColor()` restores alpha `0xff`.
- `loginapi.User`: Logged-in account `username`, `id`, `codename` (slug), `avatarUrl` (normalized via `Utility#normalizeImageHost`).
- `AuthCredentials`: Immutable `(Type.API_KEY, secret)` producing `"Key " + secret`.
- `LocalSortType`: Bit-packed sort `(Type{TITLE, DATE, PAGE_COUNT, ARTIST, GROUP, RANDOM} | descending<<7)` persisted via `hashCode()`.
- `api.enums`: `ApiRequestType` (pseudo-enum: `BYALL=0`, `BYTAG=1`, `BYSEARCH=2`, `BYSINGLE=3`, `RELATED=4`, `FAVORITE=5`, `RANDOM=6`, `RANDOM_FAVORITE=7`), `ImageType` (`PAGE`, `COVER`, `THUMBNAIL`), `Language` (`ENGLISH`, `CHINESE`, `JAPANESE`, `ALL`, `UNKNOWN`), `SortType` (`RECENT_ALL_TIME`, `POPULAR_ALL_TIME`, `POPULAR_WEEKLY`, `POPULAR_DAILY`, `POPULAR_MONTH`), `SpecialTagIds` (`JAPANESE=6346`, `ENGLISH=12227`, `CHINESE=29963`, `INVALID_ID=-1`), `TagStatus` (`DEFAULT=0`, `AVOIDED=1`, `ACCEPTED=2`), `TagType` (`UNKNOWN=0`, `PARODY=1`, `CHARACTER=2`, `TAG=3`, `ARTIST=4`, `GROUP=5`, `LANGUAGE=6`, `CATEGORY=7`), `TitleType` (`JAPANESE`, `PRETTY`, `ENGLISH`).

### 5.2 SQLite Database Architecture (`Entries.db`, Version `15`)

Managed by `DatabaseHelper` (`async/database/DatabaseHelper.java`) and queried exclusively via `Queries` (`async/database/Queries.java`). **Note:** `PRAGMA foreign_keys = ON` is never executed; all `FOREIGN KEY` constraints below exist in DDL only and are not enforced by SQLite at runtime. No explicit secondary `CREATE INDEX` statements exist—only implicit primary-key and `UNIQUE` indexes.

| Table Name | Primary Key | Declared Foreign Keys | Columns & Exact DDL Types | Role & Encoding Notes |
| :--- | :--- | :--- | :--- | :--- |
| `Gallery` | `idGallery` | None | `idGallery INT NOT NULL`, `title_eng TINYTEXT NOT NULL`, `title_jp TINYTEXT NOT NULL`, `title_pretty TINYTEXT NOT NULL`, `favorite_count INT NOT NULL`, `mediaId INT NOT NULL`, `pages TEXT NOT NULL`, `upload UNSIGNED BIG INT NOT NULL`, `maxW INT NOT NULL`, `maxH INT NOT NULL`, `minW INT NOT NULL`, `minH INT NOT NULL` | Cached full or summary gallery metadata referenced by `Favorite`, `Downloads`, and `StatusManga`. `pages` uses 4 formats: (1) Current v2 relative: `"<count>;</cover.ext>;</thumb.ext>;</1.ext>;</N.ext>;"`; (2) Legacy absolute URLs (`http...`); (3) Compact favorite sync summary: `"favorite-summary:" + <raw v2 list item JSON>`; (4) Pre-v2 legacy marker without `/` (e.g. `"37;webp;webp;37;webp;"`) triggering background API refresh. |
| `Tags` | `idTag` | None | `idTag INT NOT NULL`, `name TEXT NOT NULL`, `type TINYINT(1) NOT NULL`, `count INT NOT NULL`, `status TINYINT(1) NOT NULL`, `online TINYINT(1) NOT NULL DEFAULT 0` | Local tag catalog populated by `ScrapeTags` (`data/tags.json`), gallery fetches, and `DatabaseHelper#onCreate`. `status` = `TagStatus.ordinal()` (`0=DEFAULT, 1=AVOIDED, 2=ACCEPTED`); `online=1` flags server-blacklisted tags (`LoadTags`). |
| `GalleryTags` | `(id_gallery, id_tag)` | `id_gallery -> Gallery(idGallery)` CASCADE; `id_tag -> Tags(idTag)` RESTRICT | `id_gallery INT NOT NULL`, `id_tag INT NOT NULL` | Many-to-many join between cached galleries and tags. |
| `Bookmark` | *(None; `url` is `UNIQUE`)* | None | `url TEXT NOT NULL UNIQUE`, `page INT NOT NULL`, `type INT NOT NULL`, `tagId INT NOT NULL` | Saved feed/search/tag pages. `type` stores `ApiRequestType.ordinal()`. |
| `Downloads` | `id_gallery` | `id_gallery -> Gallery(idGallery)` CASCADE | `id_gallery INT NOT NULL`, `range_start INT NOT NULL`, `range_end INT NOT NULL` | Persists active/paused download queue entries across restarts (`range_start`/`range_end` are 0-based inclusive page bounds). Deleted upon download completion or cancel. |
| `History` | `id` | None | `id INT NOT NULL`, `mediaId INT NOT NULL`, `title TEXT NOT NULL`, `thumbType TINYINT(1) NOT NULL`, `time INT NOT NULL` | Recently viewed online galleries. **Note:** `thumbType` is declared `TINYINT(1)` but `HistoryTable#addGallery` stores `gallery.getThumbnail().toString()` (a full URL string; SQLite dynamic typing allows this). Trimmed to `Global.getMaxHistory()` via loop delete in `cleanHistory()`. |
| `Favorite` | `id_gallery` | `id_gallery -> Gallery(idGallery)` CASCADE | `id_gallery INT NOT NULL`, `time INT NOT NULL` | Unified device/account favorites ordered by `time DESC` or title. |
| `FavoriteSyncBaseline` | `id_gallery` | None | `id_gallery INT NOT NULL` | Snapshot of reconciled favorite IDs written atomically after a fully successful two-way sync (`FavoriteSyncManager`). Excluded from `Exporter` ZIP backups. |
| `Resume` | `id_gallery` | None | `id_gallery INT NOT NULL`, `page INT NOT NULL` | Manual reading-progress page bookmark (1-based page number) per gallery ID. |
| `Status` | `name` | None | `name TINYTEXT NOT NULL`, `color INT NOT NULL` | User-defined reading-status categories (`Reading`, `Completed`, `On Hold`, `Dropped`, `Plan to read`, `None`, plus custom). |
| `StatusManga` | `gallery` | `gallery -> Gallery(idGallery)` CASCADE; `name -> Status(name)` CASCADE | `gallery INT NOT NULL`, `name TINYTEXT NOT NULL`, `time INT NOT NULL` | Assigns at most one reading `Status` per gallery ID, ordered by `time DESC` or title. |

**Garbage Collection on DB Open (`DatabaseHelper#onOpen` -> `Queries.GalleryTable#clearGalleries`):**
Every process launch deletes all rows from `Gallery` whose `idGallery` is not in `Downloads`, `Favorite`, or `StatusManga`, then deletes rows from `GalleryTags`, `Favorite`, and `Downloads` whose `id_gallery` is missing from `Gallery`.

**Database Migration History (`DatabaseHelper#onUpgrade`, `DatabaseHelper.java:84-101`):**
- `v2`: `insertLanguageTags()` (only when `oldVersion == 2`).
- `v<=3`: `insertCategoryTags()`.
- `v<=4`: Create `Bookmark` table.
- `v<=5`: `ALTER TABLE Gallery ADD COLUMN maxW/maxH/minW/minH INT NOT NULL DEFAULT 0`.
- `v<=6`: Create `Downloads` table.
- `v<=7`: Create `History` table.
- `v<=8`: Create `Favorite` table; extract `favorite = 1 OR favorite = 3` IDs from `Gallery`; drop & recreate `Gallery` without `favorite` column; reinsert galleries & favorites.
- `v<=9`: `ALTER TABLE Downloads ADD COLUMN range_start/range_end INT NOT NULL DEFAULT -1`.
- `v<=10`: Create `Resume` table.
- `v<=11`: `ALTER TABLE Favorite ADD COLUMN time INT NOT NULL DEFAULT <now>`.
- `v<=12`: Create `Status` and `StatusManga` tables + `insertDefaultStatus()`.
- `v13 -> v14`: No-op (no migration guard for `oldVersion <= 13`).
- `v<=14`: Create `FavoriteSyncBaseline` table (left empty so first sync performs additive union).
- `onDowngrade`: Logs downgrade and calls `onCreate(db)` without dropping existing tables (safe only because DDL uses `CREATE TABLE IF NOT EXISTS`).

### 5.3 Complete `SharedPreferences` Inventory

The app uses **6** distinct `SharedPreferences` files (`Context.MODE_PRIVATE` / `0`):

#### A. `"Settings"` (`Settings.xml` — exported by `Exporter`, included in Android Auto Backup)

| Key | String Resource | Type | XML Default (`res/xml/settings*.xml`) | Code Default (`Global` / Caller) | Runtime Effect |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `key_language` | `preference_key_language` | `String` | `"default_value"` | Synced from `AppCompatDelegate` | App locale tag or `"default_value"` (system default) |
| `theme_select` | `preference_key_theme_select` | `String` | `"light"` | `""` (`CrashApplication`) | `"light"`, `"dark"`, or `"black"` |
| `black_theme` | `preference_key_black_theme` | `boolean` | *(derived)* | `false` (`GeneralActivity#getTheme`) | Applies `R.style.AppTheme_Black` overlay for true OLED black |
| `site_mirror` | `preference_key_site_mirror` | `String` | `"nhentai.net"` (hidden in UI) | `"nhentai.net"` (`Utility.ORIGINAL_URL`) | Base host for `Utility#getHost`, `getImageHost`, `getThumbHost` |
| `fake_icon` | `preference_key_fake_icon` | `boolean` | `false` | — | Toggles `LauncherReal` vs `LauncherCalculator` via `PackageManager` |
| `title_type_str` | `preference_key_title_type` | `String` | `"pretty"` | `"pretty"` | Preferred gallery title (`"english"`, `"japanese"`, `"pretty"`) |
| `hide_multitasking` | `preference_key_hide_multitasking` | `boolean` | `true` | `true` | Adds `WindowManager.LayoutParams.FLAG_SECURE` in `GeneralActivity#onCreate` |
| `save_path` | `preference_key_save_path` | `String` | *(runtime)* | `getExternalFilesDir(null)` (API 30+) or `getExternalStorageDirectory()` (<30) | Root parent for `NClientV3/` folder tree |
| `has_credentials` | `preference_key_has_credentials` | `boolean` | `false` | `false` (`PINActivity`) | Enables biometric/device-credential lock in `PINActivity` (API 30+) |
| `maximum_notification` | `preference_key_maximum_notification` | `int` | `25` (0–50) | `25` (`NotificationSettings`) | Max active notifications before FIFO cancellation (`0` suppresses all) |
| `change_page_buttons` | `preference_key_change_page_buttons` | `boolean` | `true` | `true` | Enables left/right 20% edge tap zones in `ZoomFragment` |
| `max_history_size` | `preference_key_max_history_size` | `int` | `25` (0–100) | **`2`** *(mismatch! `Global.java:269`)* | Max rows retained in SQLite `History` table until user opens Settings |
| `offscreen_limit` | `preference_key_offscreen_limit` | `int` | `5` (1–20) | `5` (clamped `>= 1`) | `ViewPager2#setOffscreenPageLimit` and ±N preload radius in `ZoomActivity` |
| `use_rtl` | `preference_key_use_rtl` | `boolean` | `false` | `false` | Reverses reading direction in `ZoomActivity`, `GalleryActivity`, `SeekBar` |
| `show_titles` | `preference_key_show_titles` | `boolean` | `true` | `true` | Initial alpha (1 vs 0) of titles/flags in `ListAdapter` |
| `zoom_one_column` | `preference_key_zoom_one_column` | `boolean` | `false` | `false` | Enables `PhotoView` pinch-zoom inside 1-column `GalleryActivity` |
| `default_zoom` | `preference_key_default_zoom` | `int` | `100` (100–400, step 10) | `100` (`1.0f`) | Default scale factor (`defaultZoom / 100f`) in `ZoomFragment` |
| `keep_history` | `preference_key_keep_history` | `boolean` | `true` | `true` | Retains or clears `"History"` search-query SharedPreferences |
| `precise_tag` | `preference_key_exact_title_match` | `boolean` | `false` | `false` | Client-side post-filters `InspectorV3` search results to contain all queried tags |
| `remove_ignored` | `preference_key_remove_ignored` | `boolean` | `true` | `true` | `true`: appends `AVOIDED` tags as negative query terms; `false`: blurs matching cards with dark overlay |
| `ignore_tags` | `key_ignore_tags` | `boolean` | `true` | `true` | When clicking a tag in `GalleryActivity`, ignores other global filtered tags (except language) |
| `use_account_tags` | `preference_key_use_account_tag` | `boolean` | `false` | `false` (`Login#initLogin`) | Controls loading online blacklisted tags into `SearchActivity` chips (Note: `InspectorV3#getDefaultTags` always includes online blacklisted tags regardless of this flag!) |
| `favorite_limit` | `preference_key_favorite_limit` | `int` | `10` (0–20) | `10` | Number of top tags per category pre-populated in `SearchActivity` |
| `disable_lock` | `preference_key_disable_lock` | `boolean` | `false` | `false` | Adds `FLAG_KEEP_SCREEN_ON` in `GalleryActivity` and `ZoomActivity` |
| `volume_override` | `preference_key_override_volume` | `boolean` | `true` | `true` | Volume Up/Down keys flip pages in `ZoomActivity` (both pressed together swaps direction) |
| `check_update` | `preference_key_check_update` | `boolean` | `true` | `true` | Auto-runs `VersionChecker` on app startup |
| `enable_beta` | `preference_key_enable_beta` | `boolean` | `false` | **`true`** *(mismatch! `Global.java:258`)* | Includes GitHub prereleases in `VersionChecker` until toggled |
| `column_port_main` / `column_land_main` | `key_column_port_main` / `key_column_land_main` | `int` | `2` / `4` (1–4) | `2` / `4` | Grid span counts in `MainActivity` |
| `column_port_down` / `column_land_down` | `key_column_port_down` / `key_column_land_down` | `int` | `2` / `4` (1–4) | `2` / `4` | Grid span counts in `LocalActivity` |
| `column_port_favo` / `column_land_favo` | `key_column_port_favo` / `key_column_land_favo` | `int` | `2` / `4` (1–4) | `2` / `4` | Grid span counts in `FavoriteActivity` |
| `column_port_hist` / `column_land_hist` | `key_column_port_hist` / `key_column_land_hist` | `int` | `2` / `4` (1–4) | `2` / `4` | Grid span counts in `HistoryActivity` |
| `column_port_stat` / `column_land_stat` | `key_column_port_stat` / `key_column_land_stat` | `int` | `2` / `4` (1–4) | `2` / `4` | Grid span counts in `StatusViewerActivity` (`PlaceholderFragment`) |
| `key_infinite_scroll` | `key_infinite_scroll_main` | `boolean` | `false` | `false` | Infinite scrolling vs `PageSwitcher` in `MainActivity` |
| `infinite_scroll_favo` | `key_infinite_scroll_favo` | `boolean` | `false` | `false` | Loads all favorites at once (`Integer.MAX_VALUE` limit) vs 24/page in `FavoriteActivity` |
| `wifi_usage` / `mobile_usage` | `key_wifi_usage` / `key_mobile_usage` | `int` | `2` / `2` (0–2) | `2` (`FULL`) | `DataUsageType`: `0=NONE`, `1=THUMBNAIL`, `2=FULL` per transport |
| `local_sort_type` | `key_local_sort` | `int` | *(code only)* | `0` (`TITLE` asc) | Bit-packed `LocalSortType#hashCode()` (`Global.java:250` also removes obsolete `"local_sort"` key) |
| `is_by_popular` | `key_by_popular` | `int` | *(code only)* | `0` (`RECENT_ALL_TIME`) | `SortType.ordinal()` in `MainActivity` |
| `column_count` | `key_column_count` | `int` | *(code only)* | `2` | Column count (1–4) inside `GalleryActivity` |
| `only_language` | `key_only_language` | `int` | *(code only)* | `3` (`Language.ALL`) | Language filter ordinal in `MainActivity` |
| `max_id` | `key_max_id` | `int` | *(code only)* | `300000` | Tracks highest seen gallery ID (`SimpleGallery#fromV2ListItem`) |
| `last_version` | *(literal)* | `String` | *(code only)* | `"0.0.0"` | Last launched `BuildConfig.VERSION_NAME` (`CrashApplication`) |
| `downloaded` | *(literal)* | `boolean` | *(code only)* | `false` | Tracks whether cached update APK in `UPDATEFOLDER` finished downloading (`VersionChecker`) |
| `lastSync` | *(literal)* | `long` | *(code only)* | `now` (`ScrapeTags`) | Timestamp (epoch ms) of last completed `ScrapeTags` run |
| `lastTagsVersion` | *(literal)* | `int` | *(code only)* | `-1` | Last imported integer from `data/tagsVersion` (`ScrapeTags`) |
| `volumeSide` | *(literal)* | `boolean` | *(code only)* | `true` | `ZoomActivity`: `true` = Vol Up is next page; `false` = Vol Down is next page |
| `zoomScrollType` | *(literal)* | `int` | *(code only)* | `0` (`HORIZONTAL`) | `ZoomActivity.ScrollType`: `0=HORIZONTAL`, `1=VERTICAL`, `2=WEBTOON` |
| `favorite_sync_baseline_ready` | *(literal)* | `boolean` | *(code only)* | `false` | Whether `FavoriteSyncBaseline` table represents a valid baseline for 3-way deletion sync |

#### B. Other `SharedPreferences` Files

| File Name | Keys & Types | Exported by `Exporter`? | Excluded from Auto Backup? | Owner & Purpose |
| :--- | :--- | :---: | :---: | :--- |
| `"ScrapedTags"` | `min_count` (`int`, default `25`); `sort_by_name` (`boolean`, default `false`) | Yes | No | `TagV2`: minimum tag count filter & sort toggle in `TagFilterActivity` |
| `"History"` | `history` (`Set<String>`, entries `"<epochMs>|<query>"`) | **No** | No | `HistoryAdapter`: text search history in `SearchActivity` |
| `"Auth"` | `type` (`"API_KEY"`), `secret` (`String`), `valid` (`boolean`) | **No** | **Yes** (`Auth.xml`) | `AuthStore`: validated nhentai API v2 key |
| `"UserToken"` | `token` (`String`), `expires_at` (`long` epoch ms) | **No** | **Yes** (`UserToken.xml`) | `AuthStore`: persisted `access_token` JWT extracted from WebView login |
| `"Login"` | Dynamic cookie keys written by `SharedPrefsCookiePersistor` | **No** | **Yes** (`Login.xml`) | `CustomCookieJar` (`Global#reloadHttpClient`): persistent HTTP cookies (`access_token`, `csrftoken`, `cf_clearance`) |

### 5.4 Role & Runtime Consumption of `data/` Files
- **Files in `data/`:**
  - `data/tags.json` (`2,282,612` bytes): Minified JSON array of **85,051** 4-element arrays `[id, name, count, categoryId]`, e.g. `[16, "girls bravo", 21, 1]`. Distribution by `TagType` ID: `1` (parody): `4,363`; `2` (character): `17,737`; `3` (tag): `4,711`; `4` (artist): `32,987`; `5` (group): `25,232`; `6` (language): `14`; `7` (category): `7`.
  - `data/tagsPretty.json` (`6,705,266` bytes): Human-readable 4-space indented copy of `tags.json` for PR diffs; never fetched by the app.
  - `data/tagsVersion` (`4` bytes): Plain-text integer version (`34`) incremented by `scripts/update_tags.py` whenever `tags.json` changes.
- **Runtime Consumption (NOT bundled in APK):**
  - Neither `tags.json` nor `tagsVersion` is packaged into `app/src/main/assets/`.
  - Instead, `ScrapeTags` (`async/ScrapeTags.java:33-138`) fetches them over HTTPS from `https://raw.githubusercontent.com/maxwai/NClientV3/main/data/tagsVersion` and `.../tags.json`.
  - Triggered once per app start via `MainActivity#checkUpdate()` (and manually on tag tabs in `TagTypePage#reset()`).
  - Checks if `> 7` days passed since `Settings["lastSync"]` (or first run when `lastSync` is absent); if not, returns `Result.retry()`.
  - Compares remote `tagsVersion` against `Settings["lastTagsVersion"]`. If newer, snapshots all user-filtered tags (`Queries.TagTable.getAllFiltered()`), parses the full `tags.json` into a `JSONArray`, bulk-upserts in batches of 5,000 via `Queries.TagTable.insertScrape(tags, true)` (`CONFLICT_REPLACE`, which resets `status` and `online`), and then restores user `TagStatus` for each previously filtered tag (`Queries.TagTable.updateStatus`). **Side effect:** `online` blacklist flags on replaced rows are reset to `0` until `LoadTags` re-runs!

---

## 6. Networking, API Contracts & Parsing Architecture

### 6.1 HTTP Stack, Auth, Cookies & Cloudflare Bypass

#### OkHttpClient Configuration (`Global#reloadHttpClient`, `settings/Global.java:340-357`)
- **Single Shared Instance:** `Global.client` serves nhentai API v2, nhentai HTML pages, CDN downloads (in `GalleryDownloaderV2`), GitHub Releases API (`VersionChecker`), and GitHub raw tag dumps (`ScrapeTags`).
- **Timeouts / TLS / DNS / Proxy:** All default OkHttp3 settings (`10s` connect/read/write, system DNS, system trust store, no DoH or custom proxy).
- **Concurrency:** `client.dispatcher().setMaxRequests(25)` and `setMaxRequestsPerHost(25)`.
- **Cookie Jar (`CustomCookieJar`, `components/CustomCookieJar.java`):**
  - Wraps `SetCookieCache` + `SharedPrefsCookiePersistor` backed by `"Login"` SharedPreferences.
  - **Host-Matching Override:** Unlike standard `PersistentCookieJar`, `loadForRequest(HttpUrl)` ignores individual cookie domain/path restrictions and attaches **all** non-expired cookies whenever `Utility#isSiteHost(url.host())` is `true` (exact match or `.`-prefixed subdomain of configured mirror or `nhentai.net`). This lets sessions survive mirror switches and subdomains while preventing cookie leakage to `api.github.com` or `raw.githubusercontent.com`.
- **Interceptor Chain (in execution order):**
  1. **`CustomInterceptor(appContext, true)` (`settings/CustomInterceptor.java`):**
     - Logs every URL via `LogUtility.d`.
     - Strips internal `"rec"` header and appends (`addHeader`) `User-Agent: NClient/<VERSION_NAME> (https://github.com/ILFforever/NClientV3)`.
     - Executes `chain.proceed(...)`.
     - **Cloudflare Challenge Recovery:** If response code is `503` OR (`403` and path does NOT start with `/api/v2/`), AND (`!rec` or `!MANAGER.endInterceptor()`):
       1. Wipes all WebView cookies (`CookieManager.getInstance().removeAllCookies(null)`).
       2. Instantiates `CookieInterceptor(MANAGER)` and blocks the OkHttp thread in `interceptor.intercept()`.
       3. `CookieInterceptor` obtains `GeneralActivity#getLastCFView()` (inflating `res/layout/cftoken_layout.xml` into the foreground Activity's root view), loads `Utility.getBaseUrl()` in `CFTokenView.CFTokenWebView` (JS + DOM storage + 3rd-party cookies enabled), unhides the overlay unless `webViewHidden` was tapped, and busy-polls `CookieManager.getCookie(Utility.getBaseUrl())` every `100ms`, copying each cookie into `Global.client.cookieJar()` with `Max-Age=31449600; Path=/; SameSite=Lax` until `"csrftoken"` appears.
       4. Calls `Global.reloadHttpClient(context)` and retries the request once synchronously via `Global.client.newCall(request.newBuilder().addHeader("rec", "1").build()).execute()`.
  2. **`ApiAuthInterceptor(appContext, false)` (`settings/ApiAuthInterceptor.java`):**
     - Guard: skips immediately if `Authorization` header is already set (e.g., `ApiKeyActivity` validation probe), OR `!Utility.isSiteHost(host)`, OR path does not start with `/api/v2/`.
     - Replaces (`header(...)`) `User-Agent` with `NClient/<VERSION_NAME> (https://github.com/ILFforever/NClientV3)`.
     - **Credential Precedence:**
       1. User Token (`Login#getUserTokenAuthorizationHeader()` -> `Authorization: User <jwt>` from `access_token` cookie or `AuthStore` `"UserToken"` prefs).
       2. Validated API Key (`AuthStore#hasValidApiKey` -> `Authorization: Key <secret>` from `AuthStore` `"Auth"` prefs).
     - **Response Rejection Handling:** On HTTP `401` or `403`:
       - If API Key was used: marks `AuthStore.setApiKeyValidation(context, false)` (on `2xx`, marks `true`).
       - If User Token was used: calls `Login.onSessionExpired(context)` which removes `access_token` cookie, reloads surviving cookies (`cf_clearance`, `csrftoken`), clears `UserToken` prefs, clears `Login.user` (notifying `UserListener`), and resets `FavoriteSyncManager` baseline.

#### Login & Token Lifecycle (`LoginActivity`, `settings/Login.java`, `settings/AuthStore.java`)
- **WebView Login:** `LoginActivity` loads `https://<mirror>/login/` in `CFTokenWebView`. `CookieWaiter` polls `CookieManager` every `100ms` for `"access_token"`. Once found, `Login#importCookieHeader` parses cookies, decodes the JWT payload (`parts[1]`, URL-safe Base64) for its `"exp"` claim (falling back to `now + 30 days`), persists `(token, expiresAt)` synchronously via `.commit()` into `UserToken.xml`, saves a persistent cookie into `CustomCookieJar`, and kicks off `loginapi.User#createUser` (scraping `span.username` and `img.nav-avatar` from `GET https://<mirror>/`).
- **API Key Flow:** `ApiKeyActivity` opens `https://<mirror>/user/settings#apikeys` in external browser; user pastes key, which is validated via `GET /api/v2/favorites` with explicit `Authorization: Key <apiKey>` and stored in `Auth.xml`.
- **Image CDN Aliasing (`Utility.java:86-110`):** Full images use `i.<host>` and thumbnails/covers use `t.<host>` (avoiding ISP-sinkholed numbered `i1-i4`/`t1-t4` servers). `Utility#normalizeImageHost` rewrites any absolute `://i[1-4].<host>` or `://t[1-4].<host>` strings from HTML scraping or legacy DB rows.
- **Glide Separate HTTP Stack:** Because no `@GlideModule` registers `Global.client`, `glide:okhttp3-integration` creates its own default `OkHttpClient` without `CustomCookieJar`, `CustomInterceptor`, or `ApiAuthInterceptor`. Image requests therefore succeed only as long as `i.nhentai.net` / `t.nhentai.net` do not require cookies or Cloudflare clearance.

### 6.2 Complete Endpoint & Parser Catalog

| Endpoint URL Pattern | Method | Auth Sent | Pagination / Request Params | Response Format & Parser | Callers | Notes / OpenAPI v2 Alignment |
| :--- | :---: | :--- | :--- | :--- | :--- | :--- |
| `https://<host>/api/v2/galleries?page={p}` | `GET` | Optional (`User` / `Key`) | `page` (1-based) | JSON envelope `{"result":[GalleryListItem], "num_pages", "per_page", "total"}` -> `InspectorV3#doSearchV2` -> `SimpleGallery#fromV2ListItem` | `InspectorV3.basicInspector` (`BYALL`) | Aligned with `docs/openapi.json` (15/min anon, 30/min auth) |
| `https://<host>/api/v2/search?query={q}[+{tag}...][+{ranges}]&page={p}[&sort={s}]` | `GET` | Optional (`User` / `Key`) | `query`, `page`, optional `sort` (`popular`, `popular-week`, `popular-today`, `popular-month`) | JSON envelope `{"result":[GalleryListItem], "num_pages"}` -> `InspectorV3#doSearchV2` -> `SimpleGallery#fromV2ListItem` | `InspectorV3.searchInspector`, `tagInspector` (`BYSEARCH`, `BYTAG`, popular `BYALL` with `query=-nclientv3`) | Aligned (10/min anon, 20/min auth) |
| `https://<host>/api/v2/galleries/{id}?include=related,favorite` | `GET` | Optional (`User` / `Key`) | `include=related,favorite` | JSON `Gallery` detail object (`title`, `cover`, `thumbnail`, `pages`, `tags`, `related`, `is_favorited`, `num_favorites`, `upload_date`) -> `InspectorV3#doSingleV2` -> `Gallery` -> `GalleryData` (`JsonReader`) | `InspectorV3.galleryInspector` (`BYSINGLE`), `ListAdapter`, `FavoriteAdapter`, `GalleryActivity`, `UserProfileActivity`, `GalleryDownloaderV2`, `MetadataFetcher` | Aligned (20/min anon, 45/min auth) |
| `https://<host>/api/v2/galleries/{id}` | `GET` | Optional (`User` / `Key`) | None | Same detail JSON (without `related`/`is_favorited`) -> `Gallery` | `GalleryData#readPagePath`, `RandomFavoriteActivity`, `SettingsActivity#refreshOldFormatGalleriesInBatches`, `retryFailedFetches` | Aligned |
| `https://<host>/api/v2/galleries/random` | `GET` | Optional (`User` / `Key`) | None | JSON `{"id": N}` -> `InspectorV3#doSingleV2` performs 2nd `GET /api/v2/galleries/{N}?include=related,favorite` | `InspectorV3.randomInspector(..., false)` (`RandomLoader`) | Aligned (20/min anon, 30/min auth) |
| `https://<host>/api/v2/favorites/random` | `GET` | `User` or `Key` | None | JSON `{"id": N}` -> 2nd `GET /api/v2/galleries/{N}?include=related,favorite` | `InspectorV3.randomInspector(..., true)` (dead `ModeType.FAVORITE` branch in `MainActivity`) | Aligned (15/min) |
| `https://<host>/api/v2/favorites[?page={p}[&q={q}]]` | `GET` | `User` or `Key` | `page` (fixed 25/page), optional `q` | JSON envelope `{"result":[GalleryListItem], "num_pages", "total"}` -> `FavoriteSyncManager#fetchRemoteFavorites` (`JSONObject`) / `ApiKeyActivity` (status check only) / `InspectorV3` | `FavoriteSyncManager`, `ApiKeyActivity`, `InspectorV3.favoriteInspector` | Aligned (15/min) |
| `https://<host>/api/v2/galleries/{id}/favorite` | `POST` / `DELETE` | `User` or `Key` | Empty body (`RequestBody.EMPTY`) | JSON `{"favorited": bool, "num_favorites": int}` -> `JSONObject#getBoolean("favorited")` | `Favorites#setFavorite`, `FavoriteSyncManager#write` | Aligned (15/min) |
| `https://<host>/api/v2/galleries/{id}/comments?page={p}&per_page=50` | `GET` | Optional (`User` / `Key`) | `page` (1-based), `per_page=50` | JSON envelope `{"result":[Comment], "num_pages", "per_page", "total"}` -> `CommentsFetcher#readPage` (`JsonReader`) -> `Comment` -> `api.comments.User` | `CommentsFetcher` (`CommentActivity`) | Aligned (30/min anon, 60/min auth) |
| `https://<host>/api/v2/galleries/{id}/comments/count` | `GET` | None (Public) | None | Plain integer body (`Integer.parseInt(value.trim())`) -> `CommentCountFetcher#fetchCount` | `CommentCountFetcher` (`CommentActivity`) | Aligned (`200 -> integer`, 12/min anon, 20/min auth) |
| `https://<host>/api/v2/galleries/{id}/comments/submit` | `POST` | Legacy Cookie + `X-CSRFToken` (`AuthRequest`) | JSON `{"body": "..."}`, `Referer`, `X-Requested-With` | Expects `{"comment": {...}}` (`JsonReader`) | `CommentActivity` (`sendButton`) | **BROKEN / MISMATCH:** OpenAPI v2 is `POST /api/v2/galleries/{id}/comments` with `User` token + `pow_challenge`, `pow_nonce`, `captcha_response` (`CommentActivity.java:166` notes PoW/captcha are unimplemented) |
| `https://<host>/api/v2/comments/{comment_id}/delete` | `POST` | Legacy Cookie + `X-CSRFToken` (`AuthRequest`) | Empty form body (`AuthRequest.EMPTY_BODY`) | Checks `body.contains("true")` | `CommentAdapter` (`close` button) | **BROKEN / MISMATCH:** OpenAPI v2 is `DELETE /api/v2/comments/{comment_id}` with `User` token |
| `https://<host>/api/v2/blacklist` | `GET` | `User` or `Key` | None | JSON `{"count": int, "tags": [Tag]}` -> `LoadTags#readTags` (`JsonReader`) | `LoadTags` (started from `Login#ensureUserLoaded`) | Aligned (15/min) |
| `https://<host>/api/v2/blacklist` | `POST` | `User` or `Key` | JSON `{"added":[id], "removed":[id]}` | Checks `body.contains("true")` (`{"success": true, "count": N}`) | `TagsAdapter#onlineTagUpdate` | Aligned (20/15min); brittle substring check `"true"` |
| `https://<host>/api/v2/users/{user_id}/{slug}` | `GET` | Optional (`User` / `Key`) | Path params `user_id`, URL-encoded `slug` | JSON `UserProfile` (`recent_favorites`, `recent_comments`, `about`, `favorite_tags`, `date_joined`) -> `UserProfile` (`JsonReader`) | `UserProfileFetcher` (`UserProfileActivity`) | Aligned (5/min anon, 10/min auth) |
| `https://<host>/` | `GET` | Cookies (`CustomCookieJar`) | None | HTML parsed via **Jsoup**: `span.username`, parent `a[href]` (`/users/{id}/{slug}`), `img.nav-avatar[src]` | `loginapi.User#createUser` | HTML scraping; fragile to DOM changes |
| `https://<host>/login/` | `GET` (WebView) | WebView cookies | Interactive login form | Polled for `access_token` cookie via `CookieManager` | `LoginActivity` | WebView interactive flow |
| `https://<host>/g/{id}/download` | `GET` | Legacy Cookie + `X-CSRFToken` (`AuthRequest`) | `Referer: https://<host>/g/{id}/` | Raw `.torrent` binary written to `Global.TORRENTFOLDER/{id}.torrent` | `GalleryActivity#downloadTorrent` | **LEGACY / MISMATCH:** OpenAPI v2 provides `POST /api/v2/galleries/{id}/download?format=torrent` returning `{"url", "expires_at"}` |
| `https://<host>/g/{id}/` (any `referer`) | `GET` | Cookies | None | Raw HTML substring search (`lastIndexOf("csrf_token")`) | `CSRFGet` (invoked by `AuthRequest`) | Legacy HTML CSRF token scrape |
| `https://i.<host>/galleries/{mediaId}/{file}` & `https://t.<host>/galleries/{mediaId}/{file}` | `GET` | None (Glide) / Cookies (`GalleryDownloaderV2`) | Image/thumb/avatar binary | Binary JPEG/PNG/WebP/GIF -> Glide or `Utility#writeStreamToFile` | `Page`, `SimpleGallery`, `User`, `UserProfile`, `GalleryDownloaderV2`, `ImageDownloadUtility`, `ZoomFragment`, `WebtoonAdapter` | Unnumbered alias hosts avoid ISP DNS sinkholing |
| `https://api.github.com/repos/ILFforever/NClientV3/releases` | `GET` | None (`isSiteHost=false`) | None | JSON array of GitHub releases (`tag_name`, `body`, `prerelease`, `assets[].browser_download_url`) -> `VersionChecker#parseVersionJson` (`JsonReader`) | `VersionChecker` | Flavor-filters asset URL by `pre28` substring |
| `https://raw.githubusercontent.com/maxwai/NClientV3/main/data/{tagsVersion,tags.json}` | `GET` | None (`isSiteHost=false`) | None | Plain int (`tagsVersion`), `JSONArray` of `[id, name, count, cat]` (`tags.json`) -> `ScrapeTags` | `ScrapeTags` (`Worker`) | Points to upstream `maxwai/NClientV3` repo |

### 6.3 Rate Limiting, Retry Logic & Offline Fallback
- **`FavoriteSyncManager` Pacing (`settings/FavoriteSyncManager.java:67-73, 378-449`):**
  - Read pacing: bursts first `14` pages (`READ_BURST_PAGES = 14`), then sleeps `4,100ms` between subsequent pages if `num_pages > 14`.
  - Write pacing: always sleeps `4,100ms` (`WRITE_SPACING_MS`) in `finally` after every `POST`/`DELETE` favorite call (staying inside 15/min).
  - HTTP `429` retry: up to `MAX_ATTEMPTS = 4`; respects `Retry-After` header clamped to `[1s, 60s]`, defaulting to `60s`.
  - Aborts entire write loop immediately on `503` (server-side favorites disabled) or `401`/`403` (expired session). Drops `404` local favorites so they do not block baseline advancement.
- **`SettingsActivity` Legacy Migration Pacing (`SettingsActivity.java:262-519`):**
  - Sleeps `200ms` per gallery fetch and `1,000ms` every batch of `10` (initial pass) or `5` (retry pass).
  - On HTTP `429` or body containing `"Rate limit exceeded"`: parses `Retry-After` (default `30s`), sleeps, and decrements loop index `j--` to retry the same gallery indefinitely. Deletes `404`/`410` galleries from SQLite.
- **`GalleryDownloaderV2` Page Retry (`async/downloader/GalleryDownloaderV2.java:225-286`):**
  - Validates `HTTP 200`, `Content-Length == body.contentLength() >= 0`, and `written == len`; deletes partial file on mismatch.
  - On failure, leaves page at `urls.get(0)` and retries every `50ms` with no retry cap until paused/canceled.
- **Offline & Data-Usage Fallbacks:**
  - `Global#getDownloadPolicy()` maps live `NetworkUtil.getType()` (`WIFI` vs `CELLULAR`) to `DataUsageType` (`NONE`, `THUMBNAIL`, `FULL`).
  - `NONE`: `ImageDownloadUtility` displays app logo instead of fetching; `GalleryAdapter#startGallery` blocks opening `ZoomActivity` for online galleries.
  - `THUMBNAIL`: `Gallery#getPageUrl` and `Gallery#getCover` downgrade to `t.<host>` thumbnails (unless a local `PageFile` exists).
  - `ListAdapter#downloadGallery#onFailure`: if online gallery detail fetch fails, checks `Global.findGalleryFolder(context, ent.getId())` and falls back to opening the local download via `LocalAdapter.startGallery(...)`.
  - `Gallery#getPageUrl` / `Gallery#getLowPage` / `GalleryAdapter` / `ZoomFragment` / `WebtoonAdapter`: always prefer on-disk `GalleryFolder#getPage(page + 1)` over network URLs when already downloaded.
  - `Favorites#setFavorite`: offline/logged-out writes save directly to SQLite (`Outcome.LOCAL_ONLY`); `401`/`403` during toggle saves locally (`Outcome.SESSION_EXPIRED`) and clears dead credentials.

---

## 7. Core Business Logic & End-to-End Data Flows

### 7.1 App Startup & Home Feed Loading

```mermaid
sequenceDiagram
    participant OS as Android OS
    participant App as CrashApplication
    participant DB as DatabaseHelper / Queries
    participant Glb as Global / Login
    participant Pin as PINActivity
    participant Main as MainActivity
    participant Insp as InspectorV3 (Thread)
    participant Net as OkHttp + Interceptors
    participant UI as ListAdapter / RecyclerView

    OS->>App: onCreate()
    App->>Glb: Global.initStorage()
    App->>DB: new DatabaseHelper().getWritableDatabase()
    DB->>DB: onCreate/onUpgrade -> onOpen -> StatusTable.initStatuses() -> GalleryTable.clearGalleries()
    App->>Glb: Global.initFromShared() -> Login.initLogin() -> reloadHttpClient()
    Glb->>Net: OkHttpClient (CustomCookieJar, CustomInterceptor, ApiAuthInterceptor)
    Glb->>Glb: importWebViewCookies() & restorePersistedAccessToken() & Login.isLogged()
    App->>App: NetworkUtil.initConnectivity(), TagV2.init*(), DownloadGalleryV2.loadDownloads()
    OS->>Pin: onCreate() (via LauncherReal / LauncherCalculator)
    alt has_credentials == true
        Pin->>Pin: BiometricPrompt.authenticate()
    end
    Pin->>Main: finish() -> startActivity(MainActivity)
    Main->>Main: selectStartMode() -> InspectorV3.basicInspector(this, 1, resetDataset)
    Main->>Main: checkUpdate() -> VersionChecker + ScrapeTags.startWork()
    Main->>Insp: inspector.start()
    Insp->>Main: response.onStart() -> refresher.setRefreshing(true)
    Insp->>Net: GET /api/v2/galleries?page=1 (or /api/v2/search if tags/lang/popular)
    Net-->>Insp: HTTP 200 JSON {result[], num_pages}
    Insp->>Insp: doSearchV2() -> SimpleGallery.fromV2ListItem() + Queries.TagTable.getTagsFromListOfInt()
    Insp->>Main: resetDataset.onSuccess(galleries)
    Main->>UI: adapter.restartDataset(galleries) & showPageSwitcher(1, num_pages)
    Insp->>Main: response.onEnd() -> refresher.setRefreshing(false)
```

**Exact Call Trace:**
1. `CrashApplication#onCreate` -> `Global#initStorage` -> `Database#setDatabase` (`DatabaseHelper#getWritableDatabase` -> `DatabaseHelper#onOpen` -> `Queries.GalleryTable#clearGalleries`) -> `Global#initFromShared` -> `Global#reloadHttpClient` -> `Login#isLogged` -> `Login#ensureUserLoaded` -> `loginapi.User#createUser` -> `LoadTags#start`.
2. `PINActivity#onCreate` -> `PINActivity#finish` -> `MainActivity#onCreate` -> `MainActivity#selectStartMode` -> `MainActivity#useNormalMode` -> `InspectorV3#basicInspector` -> `InspectorV3#searchInspector`.
3. `MainActivity#checkUpdate` -> `new VersionChecker(this, true)` + `ScrapeTags#startWork`.
4. `InspectorV3#start` -> `InspectorV3#run` -> `InspectorV3#createDocument` (OkHttp `CustomInterceptor#intercept` -> `ApiAuthInterceptor#intercept`) -> `InspectorV3#parseDocument` -> `InspectorV3#doSearchV2` -> `SimpleGallery#fromV2ListItem` -> `MainActivity.resetDataset#onSuccess` -> `ListAdapter#restartDataset` + `MainActivity#showPageSwitcher`.

---

### 7.2 Search, Tag Filtering & Blacklist Exclusion

```mermaid
sequenceDiagram
    participant U as User
    participant SA as SearchActivity
    participant DB as Queries.TagTable
    participant MA as MainActivity
    participant Insp as InspectorV3
    participant API as GET /api/v2/search
    participant LA as ListAdapter

    U->>SA: Open SearchActivity
    SA->>DB: populateGroup(): getTopTags, getAllFiltered, getTrueAllType, getAllOnlineBlacklisted
    U->>SA: Type query, toggle ChipTags, set Ranges, Submit
    SA->>SA: HistoryAdapter.addHistory(query) -> SharedPrefs("History")
    SA->>MA: startActivity(SEARCHMODE=true, QUERY, ADVANCED, TAGS[ACCEPTED only!], RANGES)
    MA->>MA: useSearchMode() -> tryOpenId(query)?
    alt Numeric Gallery ID
        MA->>Insp: galleryInspector(id, startGallery) -> GalleryActivity
    else Text/Tag/Range Search
        MA->>Insp: searchInspector(query, tags, page=1, sortType, ranges)
        Insp->>Insp: createUrl(): /api/v2/search?query=<q>+<tags>+<ranges>&page=1[&sort=...]
        Insp->>API: HTTP GET
        API-->>Insp: JSON {result[], num_pages}
        Insp->>Insp: doSearchV2(): SimpleGallery.fromV2ListItem()
        opt Global.isExactTagMatch() == true
            Insp->>Insp: filterDocumentTags() (client-side subset check)
        end
        Insp->>MA: resetDataset.onSuccess(galleries)
        MA->>LA: restartDataset()
        LA->>LA: onBindViewHolder(): ent.hasIgnoredTags(TagV2.getAvoidedTags()) -> show/hide dark overlay
    end
```

**Key Mechanics & Edge Cases:**
- **Global Tag Filter & Blacklist Injection:** When `tags == null` (`custom == false`, i.e., Home feed or simple text search), `InspectorV3#getDefaultTags()` merges: (1) `TagStatus.ACCEPTED` from `Tags`, (2) selected `Global.getOnlyLanguage()` tag, (3) `TagStatus.AVOIDED` if `Global.removeAvoidedGalleries()` is `true`, and (4) **all** `online = 1` rows from `Tags` (`Queries.TagTable.getAllOnlineBlacklisted()`), appending each as `+<type>:"<name>"` or `+-<type>:"<name>"`.
- **Blur vs Hide Mode:** When `remove_ignored` is `false`, `AVOIDED` tags are omitted from the API search query, and `ListAdapter` instead overlays `R.id.overlay` (`@color/color_overlay`) on any `SimpleGallery` matching `TagV2#getAvoidedTags()` (tap overlay to reveal).
- **Advanced Search Caveat (`SearchActivity.java:124-130`):** When `advanced == true`, `SearchActivity` passes `tags` (`ArrayList<Tag>`) containing **only** chips with `TagStatus.ACCEPTED`; chips toggled to `AVOIDED` are omitted, and because `custom = (tags != null)` is `true` in `InspectorV3`, `getDefaultTags()` is bypassed—dropping both local and online avoided tags for that query.
- **Tag Filter Management (`TagFilterActivity` -> `TagTypePage` -> `TagsAdapter`):**
  - 6 tabs (`Applied filters`, `Tags`, `Artists`, `Characters`, `Parodies`, `Groups`) + 7th tab (`Online tags`) when `Login.isLogged()`.
  - Tapping a tag in tabs 0–5 cycles `DEFAULT -> ACCEPTED -> AVOIDED -> DEFAULT` via `TagV2#updateStatus` (capped at `TagV2.MAXTAGS = 100`).
  - Long-pressing a tag in tabs 0–5 when logged in (or tapping in tab 6) sends `POST /api/v2/blacklist` with `{"added":[id],"removed":[]}` (or vice versa) and updates `Tags.online` via `Login#addOnlineTag` / `Login#removeOnlineTag`.

---

### 7.3 Opening a Gallery Detail Screen & Loading Paginated Comments

```mermaid
sequenceDiagram
    participant LA as ListAdapter
    participant Insp as InspectorV3 (BYSINGLE)
    participant GA as GalleryActivity
    participant DB as Queries (History/Resume/Favorite)
    participant CA as CommentActivity
    participant CCF as CommentCountFetcher
    participant CF as CommentsFetcher
    participant UP as UserProfileActivity

    LA->>Insp: galleryInspector(id).start()
    Insp->>Insp: GET /api/v2/galleries/{id}?include=related,favorite
    Insp-->>LA: onSuccess([Gallery])
    LA->>GA: startActivity(GALLERY=Gallery)
    GA->>DB: HistoryTable.addGallery(gallery.toSimpleGallery())
    GA->>GA: loadGallery() -> new GalleryAdapter(this, gallery, colCount)
    GA->>DB: checkBookmark() -> ResumeTable.pageFromId(id) -> Snackbar("Resume from page N")
    GA->>DB: onCreateOptionsMenu() -> Favorites.isFavorite(gallery)
    Note over GA,CA: User taps Comments icon
    GA->>CA: startActivity(GALLERYID=id)
    par Concurrent startup threads
        CA->>CCF: new CommentCountFetcher(CA, id).start()
        CCF->>CCF: GET /api/v2/galleries/{id}/comments/count -> int count
        CCF->>CA: runOnUiThread -> updatePagination(ceil(count / 50.0))
    and
        CA->>CF: new CommentsFetcher(CA, id, page=1).start()
        CF->>CF: GET /api/v2/galleries/{id}/comments?page=1&per_page=50
        CF->>CF: readPage(JsonReader) -> {result[], num_pages}
        CF->>CA: setComments() + new CommentAdapter() + updatePagination(numPages)
    end
    Note over CA,UP: User taps PageSwitcher next/prev/jump
    CA->>CF: new CommentsFetcher(CA, id, targetPage).start()
    Note over CA,UP: User taps poster username/avatar or long-presses comment
    CA->>UP: UserProfileActivity.start(posterId, posterSlug, username)
    UP->>UP: UserProfileFetcher -> GET /api/v2/users/{userId}/{slug} -> bind()
```

**Detail Screen Composition (`GalleryAdapter`):**
- Item `0` (`Type.TAG`): `tags_layout.xml` — ID chip (tap copies ID), 7 `ChipGroup` rows (tap launches `MainActivity` in `ModeType.TAG`, long-press copies tag name), plus page count, upload date, favorite count (`addInfoLayout`).
- Items `1..N` (`Type.PAGE`): `image_void_static.xml` (2–4 cols, `Policy.PROPORTION`, loads low-res thumbs via `ImageDownloadUtility#downloadPage`) or `image_void_full.xml` (1 col, `Policy.FULL`, `PhotoView` with optional zoom, full-res via `ImageDownloadUtility#loadImageOp`, long-press dialog for Share/Rotate/Bookmark/Save).
- Item `N+1` (`Type.RELATED`): horizontal `RecyclerView` with `ListAdapter` populated from `gallery.getRelated()` (hidden for `LocalGallery`).

---

### 7.4 Manga Reader Engine & Image Pipeline (`ZoomActivity`)

```mermaid
sequenceDiagram
    participant GA as GalleryAdapter / GalleryActivity
    participant ZA as ZoomActivity
    participant VP as ViewPager2 / ZoomFragment
    participant WT as RecyclerView / WebtoonAdapter
    participant Gal as Gallery / GalleryFolder
    participant Glide as GlideX / Glide 5
    participant DB as Queries.ResumeTable

    GA->>ZA: startActivity(GALLERY, DIRECTORY, PAGE=1-based)
    ZA->>ZA: onCreate(): directory = gallery.getGalleryFolder()
    ZA->>ZA: Read Settings["zoomScrollType"] (0=HORIZ, 1=VERT, 2=WEBTOON) & Global.useRtl()
    alt HORIZONTAL or VERTICAL mode
        ZA->>VP: ViewPager2.setAdapter(SectionsPagerAdapter), setOffscreenPageLimit(offscreenLimit)
        VP->>VP: ZoomFragment.newInstance(gallery, pos, directory)
        VP->>Gal: gallery.getPageUrl(pos) & directory.getPage(pos+1)
        VP->>Glide: load(pageFile or url).override(SIZE_ORIGINAL).transform(Rotate).priority(IMMEDIATE/NORMAL).into(ImageViewTarget)
        Glide-->>VP: onResourceReady -> PhotoView.setScale(calculateScaleFactor(w, h)) + start GifDrawable
        Note over ZA,VP: On page swipe (onPageSelected)
        ZA->>VP: clearFarRequests(oldPage, newPage) & makeNearRequests(newPage)
    else WEBTOON mode
        ZA->>WT: RecyclerView.setAdapter(WebtoonAdapter), setItemViewCacheSize(10), initialPrefetch=4
        WT->>Gal: directory.getPage(pos+1) or gallery.getPageUrl(pos)
        WT->>Glide: load(...).override(SIZE_ORIGINAL).fitCenter().into(PhotoView)
        Note over ZA,WT: On scroll (webtoonScrollListener)
        ZA->>WT: makeNearRequestsWebtoon(firstVisible) -> preloadPage(i) with Priority.LOW
    end
    Note over ZA,DB: User taps Bookmark menu icon
    ZA->>DB: Queries.ResumeTable.insert(gallery.getId(), actualPage + 1)
```

**Reader Engine Technical Details:**
- **Page URL Resolution Precedence:**
  1. In `ZoomFragment#loadPage` and `WebtoonAdapter#loadPage`: checks local `PageFile` (`directory.getPage(page + 1)`) first; if absent, falls back to `Gallery#getPageUrl(page)`.
  2. `Gallery#getPageUrl(page)` (`api/components/Gallery.java:174-189`): if `DataUsageType == THUMBNAIL`, calls `getLowPage(page)` (local file else `t.<host>` thumb); otherwise checks local `folder.getPage(page + 1)` else `i.<host>` full image (`getHighPage`).
- **Decoding, Scaling & Memory:**
  - Both `ZoomFragment` and `WebtoonAdapter` pass `.override(Target.SIZE_ORIGINAL)` to Glide (no subsampling or downsampling; full bitmap decoded into RAM).
  - `PhotoView` max zoom is `8.0f`. In `ZoomFragment#calculateScaleFactor(w, h)`, images with aspect ratio `height >= 2 * width` (tall strips) auto-scale to `floor(clamp(deviceWidth * h / (deviceHeight * w), defaultZoom, 8f))`; normal pages start at `Global.getDefaultZoom()` (`1.0f–4.0f`).
  - `SectionsPagerAdapter` attaches `OnZoomChangeListener` to lock `ViewPager2#setUserInputEnabled(false)` when `zoomLevel >= 1.1f`, preventing swipe conflicts while panning.
  - `WebtoonAdapter#onViewRecycled` calls `GlideX.with(context).clear(holder.photoView)` to release recycled bitmaps.
  - `ImageDownloadUtility` (used in `GalleryAdapter`, `ListAdapter`, `FavoriteAdapter`, `LocalAdapter`, `RandomActivity`) gates parallel requests per `Gallery` in a static `imageDownloadQueue` until the first request completes or fails (`drainQueue`) before releasing remaining page loads.
- **Navigation & Modes:**
  - Supports **Horizontal** (`ViewPager2.ORIENTATION_HORIZONTAL`, RTL flips `View.LAYOUT_DIRECTION_RTL` + SeekBar `rotationY=180`), **Vertical** (`ViewPager2.ORIENTATION_VERTICAL`), and **Webtoon** (`RecyclerView` vertical continuous scroll).
  - Page turning via: swipe/scroll, left/right 20% tap zones (`CHANGE_PAGE_THRESHOLD = 0.2f`, if `change_page_buttons` enabled), volume keys (`volumeOverride`; pressing both Volume Up + Down simultaneously flips `volumeSide`), bottom SeekBar, Prev/Next buttons, or page-number dialog (`DefaultDialogs.pageChangerDialog`).
  - Fullscreen toggle on center tap hides system bars (`WindowInsetsController` on API 30+, deprecated `SYSTEM_UI_FLAG_IMMERSIVE_STICKY` below) and cross-fades toolbar/controls (`150ms`) to show `cornerPageViewer`.
- **Progress Persistence & Exports:**
  - Progress is **only** saved manually (`R.id.bookmark` -> `Queries.ResumeTable.insert(id, actualPage + 1)`), surfaced as a `"Resume from page N"` `Snackbar` on next `GalleryActivity` open.
  - Save Page writes JPEG (`quality=95`) to `Global.SCREENFOLDER/<id>-<page>.jpg`; Share writes temp JPEG and launches `ACTION_SEND` via `FileProvider`.

---

### 7.5 Downloading a Gallery, Offline Reading, Deleting & Exporting (PDF / ZIP)

```mermaid
sequenceDiagram
    participant UI as GalleryActivity / RangeSelector / MainActivity
    participant DG as DownloadGalleryV2 (WorkManager)
    participant DQ as DownloadQueue (Static)
    participant DB as Queries.DownloadTable / GalleryTable
    participant GD as GalleryDownloaderV2
    participant Disk as Storage (NClientV3/Download/<title>)
    participant LA as LocalActivity / FakeInspector / LocalAdapter
    participant Exp as CreatePdfOrZip (WorkManager)

    UI->>DG: downloadRange(gallery, start, end) / downloadGallery(gallery)
    DG->>GD: new GalleryDownloaderManager -> GalleryDownloaderV2 -> Queries.DownloadTable.addGallery()
    DG->>DQ: DownloadQueue.add(manager)
    DG->>DG: WorkManager.enqueue(OneTimeWorkRequest(DownloadGalleryV2))
    DG->>DG: doWork(): lock.lock() -> obtainData() -> DownloadQueue.fetch()
    DG->>GD: downloadGalleryData() -> download()
    GD->>Disk: findFolder() (appends .DUP<n> on title collision), mkdirs(), write .nomedia (JSON) & .<id>
    loop For each page in [start..end]
        GD->>GD: savePage(): skip if exists & !isCorrupted(); GET highPageUrl
        GD->>Disk: write <001..NNN>.<ext> (verify Content-Length == written)
        GD->>GD: onUpdate() -> GalleryDownloaderManager (Notification) & LocalAdapter (UI)
        alt status == PAUSED or CANCELED
            GD-->>DG: return early (onCancel deletes folder & DB row)
        end
    end
    GD->>DB: onEnd(): DownloadQueue.remove() & Queries.DownloadTable.removeGallery(id)
    Note over LA,Disk: Offline Browsing & Reading
    LA->>LA: new FakeInspector(LocalActivity, folder).execute() (ThreadAsyncTask)
    LA->>Disk: Scan Download/* dirs -> new LocalGallery(dir) -> GalleryFolder + .nomedia JSON
    LA->>LA: LocalAdapter.startGallery() -> GalleryActivity(ISLOCAL=true) -> ZoomActivity
    Note over LA,Exp: Multichoice Delete / Export PDF / Export ZIP
    LA->>Exp: CreatePdfOrZip.startWork(ctx, localGallery, pdf=true/false)
    Exp->>Exp: Store localGallery in static galleryMap[randId], enqueue Worker
    Exp->>Disk: PDF: BitmapFactory -> PdfDocument -> NClientV3/PDF/<title>.pdf
    Exp->>Disk: ZIP: ZipOutputStream(BEST_COMPRESSION) -> NClientV3/ZIP/<title>.zip
    Exp->>Exp: Notification with FileProvider ACTION_VIEW PendingIntent
```

**Storage & Offline Path Conventions:**
- Root parent: `Settings["save_path"]` (default `context.getExternalFilesDir(null)` on API 30+, `Environment.getExternalStorageDirectory()` on API <30; verified against `Global.getUsableFolders()` unless `isExternalStorageManager()`).
- Subdirectories under `<root>/NClientV3/`: `Download/`, `Screen/`, `PDF/`, `ZIP/`, `Update/`, `Torrents/`, `Backup/`, plus `<MAINFOLDER>/.nomedia`.
- Each downloaded gallery folder: `<DOWNLOADFOLDER>/<sanitizedTitle>[.DUP<n>]/` containing:
  - `.<id>` (0-byte marker file matched by `^\.(\d{1,6})$` in `GalleryFolder` and `GalleryDownloaderV2`)
  - `.nomedia` (repurposed to store UTF-8 JSON written by `Gallery#jsonWrite`: `id`, `media_id`, `upload_date`, `num_favorites`, `title`, `tags`)
  - `001.<ext>`, `002.<ext>`, ... (matched by `^0*(\d{1,9})\.(gif|png|jpg|webp)$`)
- Corruption checks during download/resume (`GalleryDownloaderV2#isCorrupted`): JPEGs verify EOI trailer `0xFF 0xD9` (`Global#isJPEGCorrupted`); PNG/WebP/GIF decode at `inSampleSize = 256` via `BitmapFactory`.

---

### 7.6 Unified Favorites, Two-Way Sync, History, Status Collections & Backup/Restore

```mermaid
sequenceDiagram
    participant FA as FavoriteActivity
    participant FSM as FavoriteSyncManager ("favorite-sync" Thread)
    participant API as nhentai API v2
    participant DB as Queries (Favorite / Gallery / FavoriteSyncBaseline)
    participant Notif as NotificationSettings (CHANNEL_ID4)

    FA->>FSM: FavoriteSyncManager.sync(context) [AtomicBoolean RUNNING guard]
    FSM->>Notif: Post ongoing indeterminate progress notification
    loop page = 1..num_pages (burst 14, then 4.1s sleep)
        FSM->>API: GET /api/v2/favorites?page={page} (429 Retry-After up to 4x)
        API-->>FSM: {result[], num_pages}
        FSM->>FA: Listener.onProgress(writing=false, page, num_pages)
    end
    FSM->>DB: getFavoriteIdsOldestFirst() & getBaselineIds()
    FSM->>FSM: plan(remoteIds, localIdsOldestFirst, baseline, hasBaseline)
    FSM->>DB: For remote items not deletingRemote: refreshFavoriteListItem() or addFavoriteListItem(item, now - pos)
    loop Each id in plan.toUpload (4.1s spacing)
        FSM->>API: POST /api/v2/galleries/{id}/favorite
        Note right of FSM: 404 -> drop locally; 503/401/403 -> abort sync
    end
    loop Each id in plan.toDeleteRemote (4.1s spacing)
        FSM->>API: DELETE /api/v2/galleries/{id}/favorite
    end
    FSM->>DB: For id in plan.toDeleteLocal: removeFavorite(id)
    opt tally.failed == 0
        FSM->>DB: FavoriteSyncBaselineTable.replaceBaseline(reconciled) + markBaselineReady()
    end
    FSM->>Notif: Update notification to completion/failure summary
    FSM->>FA: Listener.onComplete(Result) -> FavoriteAdapter.forceReload()
```

**Three-Way Merge Truth Table (`FavoriteSyncManager#plan`, verified by `FavoriteSyncManagerTest`):**
- **No baseline (`firstSync` or after logout/session expiry):** Pure union—downloads remote-only, uploads local-only oldest-first, deletes nothing.
- **With baseline (`favorite_sync_baseline_ready == true`):**
  - `(-, local, remote)` -> none; `(-, local, -)` -> upload; `(-, -, remote)` -> download.
  - `(base, local, remote)` -> none; `(base, local, -)` -> delete locally; `(base, -, remote)` -> delete remotely; `(base, -, -)` -> none.
- **Lazy Hydration of Synced Favorites:** Sync stores compact `favorite-summary:<raw JSON>` in `Gallery.pages` (zero extra detail requests during sync). `FavoriteAdapter#galleryFromPosition` renders these as `SimpleGallery`; first tap (`FavoriteAdapter#openGallery`) fetches full detail via `InspectorV3.galleryInspector`, persists full `Gallery` via `Queries.FavoriteTable.addFavorite(gallery)`, and opens `GalleryActivity`.
- **Reading History & Status Collections:**
  - `HistoryActivity` reads `Queries.HistoryTable.getHistory()` (most recent `Global.getMaxHistory()` rows) into `ListAdapter`; menu `cancelAll` empties the table.
  - `StatusManagerActivity` CRUDs custom statuses in `StatusManager` + `Status` table; `GalleryActivity#updateStatus` assigns a status in `StatusManga`; `StatusViewerActivity` displays one `PlaceholderFragment` (`StatusViewerAdapter`) tab per status with search & title/time sort.
- **Backup & Restore (`Exporter`, `Importer`, `Manager`, `SettingsActivity`):**
  - **Export (`SettingsActivity#exportSettings` -> `Manager` -> `Exporter#exportData`):** Uses SAF `CreateDocument("application/zip")` to write `Backup_<date>_<time>.zip` containing `Database.json` (10 tables—omits `FavoriteSyncBaseline`), `Settings.json`, and `ScrapedTags.json` (typed JSON objects for `STRING`, `INT`, `FLOAT`, `LONG`, `BOOLEAN`, `STRING_SET`).
  - **Import (`SettingsActivity#importSettings` -> `Manager` -> `Importer#importData`):** Uses SAF `GetContent("application/zip")` (with legacy `Global.BACKUPFOLDER` picker fallback). Imports preferences and replaces every table in `Database.json` inside a single SQLite transaction.
  - **Legacy Backup Migration:** During `Importer#importDB`, any `Gallery` row whose `pages` has `;` without `/` is collected, intersected with `Favorite` IDs, and reported via `MigrationListener#onOldFormatGalleriesDetected`. `SettingsActivity` prompts `"Process now"` vs `"Later"` and runs `refreshOldFormatGalleriesInBatches` + optional `retryFailedFetches` with `FLAG_KEEP_SCREEN_ON`, rate-limit backoff, and summary dialogs.

---

## 8. UI Architecture & Navigation Graph

### 8.1 Screen-to-Screen Navigation Map

```mermaid
flowchart LR
    Launcher["LauncherReal / LauncherCalculator"] --> PIN["PINActivity"]
    PIN --> Main["MainActivity"]
    DeepMain["Deep Link: /, /search/, /parody/, /character/, /tag/, /artist/, /favorites/, /group/, /language/, /category/"] --> Main
    DeepGal["Deep Link: /g/{id}[/{page}]"] --> Gal["GalleryActivity"]
    DeepTag["Deep Link: /tags, /artists, /characters, /parodies, /groups"] --> TagF["TagFilterActivity"]
    DeepRand["Deep Link: /random"] --> Rand["RandomActivity"]

    Main -->|Drawer: Downloaded| Local["LocalActivity"]
    Main -->|Drawer: Random| Rand
    Main -->|Drawer: Favorites / /favorites/ link| Fav["FavoriteActivity"]
    Main -->|Drawer: Tags| TagF
    Main -->|Drawer: Statuses| StatV["StatusViewerActivity"]
    Main -->|Drawer: Bookmarks| Book["BookmarkActivity"]
    Main -->|Drawer: History| Hist["HistoryActivity"]
    Main -->|Drawer: Settings| Set["SettingsActivity (MAIN)"]
    Main -->|Drawer: Login| LoginA["LoginActivity"]
    Main -->|Toolbar: Search| Search["SearchActivity"]
    Main -->|Card click / Numeric ID| Gal

    Search -->|Submit query/tags/ranges| Main
    Book -->|Tap bookmark| Main
    Hist -->|Card click| Gal
    StatV -->|Card click| Gal
    Fav -->|Card click| Gal
    Fav -->|Toolbar: Shuffle| RandF["RandomFavoriteActivity"]
    Rand -->|Tap cover| Gal
    RandF -->|Tap cover| Gal
    Local -->|Tap gallery| Gal

    Gal -->|Tap page / ZOOM extra| Zoom["ZoomActivity"]
    Gal -->|Tap tag chip| Main
    Gal -->|Toolbar: Comments| Comm["CommentActivity"]
    Gal -->|Menu: Go online| Gal
    Gal -->|Share chooser| Copy["CopyToClipboardActivity"]
    Comm -->|Tap username/avatar| Prof["UserProfileActivity"]
    Prof -->|Tap recent fav/comment| Gal

    Set -->|API Key pref| ApiKey["ApiKeyActivity"]
    Set -->|Manage statuses pref| StatM["StatusManagerActivity"]
    Set -->|Column settings pref| SetCol["SettingsActivity (COLUMN)"]
    Set -->|Data usage pref| SetData["SettingsActivity (DATA)"]
```

### 8.2 Complete Activity, Fragment & Dialog Contract Table

| Component | Base Class | Layout XML | Intent / Bundle Inputs (All prefixed with `getPackageName()`) | Key Dialogs / Child Fragments |
| :--- | :--- | :--- | :--- | :--- |
| `PINActivity` | `GeneralActivity` | `activity_pin.xml` | None | System `BiometricPrompt` |
| `MainActivity` | `BaseActivity` | `activity_main.xml` (`app_bar_main` + `content_main` + `nav_header_main`) | `.ISBYTAG` + `.TAG` (`Tag`); `.SEARCHMODE` + `.QUERY` + `.ADVANCED` + `.TAGS` (`ArrayList<Tag>`) + `.RANGES` (`Ranges`); `.BYBOOKMARK` + `.INSPECTOR` (`InspectorV3`); `.FAVORITE` (redirects to `FavoriteActivity`); deep link `Uri` | Sort dialog, Language dialog, Download-all dialog, Logout confirm, `VersionChecker` update dialog, `PageSwitcher` -> `DefaultDialogs#pageChangerDialog` |
| `GalleryActivity` | `BaseActivity` | `activity_gallery.xml` (`app_bar_gallery` + `content_gallery`) | `.GALLERY` (`GenericGallery`), `.ISLOCAL` (`boolean`), `.ZOOM` (`int`, 1-based page), `.UNKNOWN` (`boolean`, unread), or deep link `/g/{id}[/{page}]` | `RangeSelector`, Status picker + Create-status dialog (`AmbilWarnaDialog`), 1-col page option dialog, Send-image-with-URL confirm |
| `ZoomActivity` | `GeneralActivity` | `activity_zoom.xml` (`zoom_manager.xml`) | `.GALLERY` (`GenericGallery`), `.PAGE` (`int`, 1-based), `.DIRECTORY` (`GalleryFolder`, passed by caller but ignored; read from `gallery.getGalleryFolder()`) | Hosts `ZoomFragment` (in `ViewPager2`) & `WebtoonAdapter` (in `RecyclerView`); `DefaultDialogs#pageChangerDialog`, Scroll-type picker, Send-with-title confirm |
| `SearchActivity` | `GeneralActivity` | `activity_search.xml` (`search_options.xml`, `search_range.xml`) | None | Tag autocomplete `AlertDialog`, `DefaultDialogs#pageChangerDialog` (page/time ranges), Time-unit picker |
| `FavoriteActivity` | `BaseActivity` | `app_bar_main.xml` | None | Sync confirmation dialog, Sync progress polling dialog (`dialog_sync_progress.xml`), Download-all dialog, `PageSwitcher` |
| `RandomActivity` | `GeneralActivity` | `activity_random.xml` (+ `layout-land/`) | Deep link `/random` | None (uses `RandomLoader` prefetch buffer of 5) |
| `RandomFavoriteActivity` | `GeneralActivity` | `activity_random.xml` | None | None |
| `LocalActivity` | `BaseActivity` | `app_bar_main.xml` | None | Folder chooser, Sort-type dialog (`local_sort_type.xml`), Delete / PDF / ZIP multichoice confirmation dialogs |
| `TagFilterActivity` | `GeneralActivity` | `activity_tag_filter.xml` | Deep link `/tags`, `/artists`, `/characters`, `/parodies`, `/groups` | Hosts 6–7 `TagTypePage` fragments (`ViewPager2`); Reset confirmation dialog, Min-count `DefaultDialogs#pageChangerDialog`, Online blacklist confirm |
| `CommentActivity` | `BaseActivity` | `activity_comment.xml` | `.GALLERYID` (`int`) | `PageSwitcher` |
| `UserProfileActivity` | `GeneralActivity` | `activity_user_profile.xml` | `.USERID` (`int`), `.SLUG` (`String`), `.USERNAME` (`String`) | None |
| `StatusViewerActivity` | `GeneralActivity` | `activity_status_viewer.xml` | None | Hosts `PlaceholderFragment` per status via `SectionsPagerAdapter` (`ViewPager2` + `TabLayout`) |
| `StatusManagerActivity` | `GeneralActivity` | `activity_bookmark.xml` | None | Add/Edit status dialog (`dialog_add_status.xml` + `AmbilWarnaDialog`) |
| `BookmarkActivity` | `GeneralActivity` | `activity_bookmark.xml` | None | None |
| `HistoryActivity` | `BaseActivity` | `activity_bookmark.xml` | None | None |
| `SettingsActivity` | `GeneralActivity` | `activity_settings.xml` | `.TYPE` (`int`: `0=MAIN`, `1=COLUMN`, `2=DATA`) | Hosts `GeneralPreferenceFragment`; Migration progress (`dialog_migration_progress.xml`), Old-format confirm, Import/Retry summary (`dialog_import_summary.xml`), Legacy backup picker, Storage manager permission dialog |
| `ApiKeyActivity` | `GeneralActivity` | `activity_api_key.xml` | None | None |
| `LoginActivity` | `GeneralActivity` | `activity_login.xml` | None | Embeds `CFTokenView.CFTokenWebView` |
| `CopyToClipboardActivity` | `GeneralActivity` | *(No layout; finishes immediately)* | `Intent#getData()` (`Uri`) | None |
| `GeneralPreferenceFragment` *(Fragment)* | `PreferenceFragmentCompat` | `res/xml/settings{,_column,_data}.xml` | Configured via `setAct()` and `setType()` | Clear-cache confirm, Custom save path `AlertDialog` |
| `ZoomFragment` *(Fragment)* | `Fragment` | `fragment_zoom.xml` | Args: `"URL"` (`String`), `"FOLDER"` (`PageFile`) | None |
| `TagTypePage` *(Fragment)* | `Fragment` | `fragment_tag_filter.xml` | Args: `"TAGTYPE"` (`int` `TagType` ID) | None |
| `PlaceholderFragment` *(Fragment)* | `Fragment` | `fragment_status_viewer.xml` | Args: `"STATUS_NAME"` (`String`) | None |

### 8.3 Adapters, Custom Views & Theming Architecture

- **Complete `RecyclerView.Adapter` Inventory (14 Adapters):**
  1. `ListAdapter` (`GenericAdapter.ViewHolder`, `entry_layout.xml`): Main feed, Search, History, Related galleries; status-color title background, avoided-tag blur overlay, local-folder offline fallback.
  2. `FavoriteAdapter` (`GenericAdapter.ViewHolder`, `entry_layout.xml`): `Filterable` SQLite-cursor adapter with background `DiffUtil` via `RowSnapshot`, lazy API detail hydration for synced `favorite-summary:` entries.
  3. `GalleryAdapter` (`GalleryAdapter.ViewHolder`, `tags_layout.xml`, `image_void_static.xml`, `image_void_full.xml`, `related_recycler.xml`): Multi-view-type gallery detail adapter (`TAG`, `PAGE`, `RELATED`) with 1-col `PhotoView` + per-page rotation `SparseIntArray`.
  4. `WebtoonAdapter` (`WebtoonAdapter.ViewHolder`, `item_webtoon_page.xml`): Continuous vertical `PhotoView` reader with per-page retry button, rotation, and `Priority.LOW` cache preloading.
  5. `LocalAdapter` (`MultichoiceAdapter<Object, LocalAdapter.ViewHolder>`, `entry_layout{,_single}.xml`, `entry_download_layout{,_compact}.xml`): Mixed list of on-disk `LocalGallery` and active `GalleryDownloaderV2` items with multichoice batch actions (delete, pause, start, PDF, ZIP), live `DownloadObserver`, and 6 sort comparators.
  6. `TagsAdapter` (`TagsAdapter.ViewHolder`, `entry_tag_layout.xml`): `Filterable` SQLite-cursor adapter for local/typed/online-blacklisted tags.
  7. `CommentAdapter` (`CommentAdapter.ViewHolder`, `comment_layout.xml`): Gallery comments with expand/collapse body (7 vs 999 lines), profile click, and own-comment delete button.
  8. `RecentFavoriteAdapter` (`item_recent_favorite.xml`) & `RecentCommentAdapter` (`item_recent_comment.xml`): Horizontal favorites and vertical comments lists on `UserProfileActivity`.
  9. `StatusViewerAdapter` (`GenericAdapter.ViewHolder`, `entry_layout.xml`): SQLite-cursor grid of galleries assigned to one `Status`.
  10. `StatusManagerAdapter` (`entry_status.xml`): Editable status list + trailing `"Add"` footer item (`viewType == 1`).
  11. `BookmarkAdapter` (`bookmark_layout.xml`): Saved `Bookmark` list with delete button and `MainActivity` relaunch.
  12. `HistoryAdapter` (`entry_history.xml`): Search-query history backed by `"History"` `SharedPreferences`; long-press edit icon toggles delete mode.
  13. `GenericAdapter<T>` *(abstract, never subclassed)*: Only its `GenericAdapter.ViewHolder` is used by `ListAdapter`, `FavoriteAdapter`, and `StatusViewerAdapter`.
  - Plus `MultichoiceAdapter<D, T>` (`components/classes/`): Abstract wrapper injecting `multichoice_adapter.xml` selection overlay/checkmark and tracking selected IDs in a custom `HashMap<Long, D>`.
- **Custom Views & Widgets:**
  - Active: `CFTokenView` (+ `CFTokenWebView`), `PageSwitcher` (`CardView`), `RangeSelector` (`MaterialAlertDialogBuilder`), `ChipTag` (`Chip`), `CustomGridLayoutManager` (disables predictive animations, clamps `spanCount >= 1`), `CustomLinearLayoutManager` (disables predictive animations, catches `IndexOutOfBoundsException` in `onLayoutChildren`), `CustomSearchView` (wires IME editor action to `onQueryTextSubmit`), vendored `PhotoView` / `PhotoViewAttacher`.
  - **Unused / Dead:** `CustomImageView` (unreferenced anywhere) and `CustomSwipe` (unreferenced anywhere; overrides `setEnabled` to log a synthetic exception stack trace and call `super.setRefreshing`).
- **Theming, Insets & Disguise:**
  - Base theme: `AppTheme` (`Theme.MaterialComponents.DayNight.NoActionBar`, `styles.xml:2-10`) using `colors.xml` and `values-night/colors.xml` (`tint_dark`/`tint_light` swap black/white; `Utility#tintMenu` and `Global#setTint` tint icons with `R.color.tint_dark`).
  - **True Black OLED Mode:** Selecting `"black"` writes `Settings["black_theme"] = true` AND sets night mode (`UiModeManager#setApplicationNightMode(MODE_NIGHT_YES)` on API 31+, `AppCompatDelegate.setDefaultNightMode(MODE_NIGHT_YES)` on API <31). `GeneralActivity#getTheme()` overlays `R.style.AppTheme_Black` (`#000000` background/surface/card, `elevationOverlayEnabled=false`).
  - **Global Edge-to-Edge Padding:** `CrashApplication.CustomActivityLifecycleCallback` applies system bar insets as padding onto every Activity's decor root view (`CrashApplication.java:87-99`).
  - **Privacy Controls:** `FLAG_SECURE` when `hide_multitasking` is enabled; `LauncherCalculator` alias disguise toggled via `PackageManager#setComponentEnabledSetting(..., DONT_KILL_APP)`.

---

## 9. Python Scripts, Docs & Auxiliary Tooling

### 9.1 File-by-File Breakdown of `scripts/`

| File | Purpose & Behavior | Inputs / Outputs | External Dependencies | Invocation |
| :--- | :--- | :--- | :--- | :--- |
| `scripts/apiref.py` (301 LOC) | Stdlib-only CLI utility for querying and refreshing the vendored nhentai API v2 OpenAPI 3.1.0 spec (`docs/openapi.json`). Implements 5 subcommands: `find <terms...>` (AND keyword search over path/method/summary/description/tags), `list [--auth] [--path]` (lists operations with prose-parsed `**Auth:**` levels), `show [METHOD] <path> [--depth N]` (renders auth, both grouped and flat rate-limit formats, params, request body, and responses; includes `normalize_path()` to undo Git Bash MSYS leading-slash rewriting), `schema <name> [--depth N]` (renders component schema tree with `$ref` cycle guard and OpenAPI 3.1 `anyOf [T, null]` collapsing), and `refresh` (GETs `https://nhentai.net/api/v2/openapi.json` with `User-Agent: NClient/apiref (https://github.com/maxwai/NClientV3)` and writes sorted indented JSON). | **Reads:** `docs/openapi.json` (or network on `refresh`). **Writes:** `docs/openapi.json` (only on `refresh`). | None (Python 3 stdlib only: `argparse`, `json`, `re`, `sys`, `urllib.request`, `os.path`, `typing`) | Manual developer/AI-agent CLI lookup (`python scripts/apiref.py show GET /api/v2/galleries`) |
| `scripts/update_tags.py` (135 LOC) | Scrapes all 7 nhentai tag taxonomies (`parody=1`, `character=2`, `tag=3`, `artist=4`, `group=5`, `language=6`, `category=7`) from `https://nhentai.net/api/v2/tags/{name}?page={p}&per_page=100` using `User-Agent: NClient/tag-update-ci (https://github.com/maxwai/NClientV3)`. Enforces a client-side rate limit of **30 calls / 60s** (`@sleep_and_retry` + `@limits(calls=30, period=60)`) plus recursive 1s sleep retry on HTTP `429`. Merges online tags into `data/tags.json`: adds new IDs, aborts with `exit(-1)` if an existing tag ID changed `title`, updates `amount` only when the count shifts by more than `AMOUNT_CHANGE_TRESHHOLD = 10` (10%) to reduce git churn, sorts by `(category, id_)`, and if anything changed, writes minified `data/tags.json`, 4-space indented `data/tagsPretty.json`, and increments integer `data/tagsVersion`. | **Reads:** `data/tags.json`, `data/tagsVersion`, nhentai API v2. **Writes:** `data/tags.json`, `data/tagsPretty.json`, `data/tagsVersion`. | `requests~=2.34.2`, `ratelimit~=2.2.1` | Automated weekly via `.github/workflows/update_data.yml` (cron `42 1 * * 0` UTC & `workflow_dispatch`), opening PR on branch `ci/update-tags` |
| `scripts/requirements.txt` (2 lines) | Pins pip dependencies for `scripts/update_tags.py` (monitored weekly by `.github/dependabot.yml`). | N/A | `ratelimit~=2.2.1`, `requests~=2.34.2` | Installed by `.github/workflows/update_data.yml` (`pip install -r scripts/requirements.txt`) |

### 9.2 GitHub Actions CI/CD Workflows (`.github/workflows/`)
- **`android.yml`:** Runs on push to `main` and all PRs on `ubuntu-latest` with Temurin JDK 17. Synthesizes a dummy `keystore.properties` (required at Gradle configuration time by `app/build.gradle.kts:11-14`), executes `./gradlew testPost28DebugUnitTest`, `./gradlew assembleDebug`, `./gradlew bundleDebug`, and `./gradlew lintPost28Debug` (lint errors reported via artifact upload, not blocking), uploading test reports, debug APKs, and lint HTML reports for 30 days.
- **`dependencies.yml`:** Runs on push to `main`; creates dummy `keystore.properties` and submits the Gradle dependency graph via `gradle/actions/dependency-submission@v6` excluding test/lint configurations.
- **`update_data.yml`:** Runs weekly Sunday `01:42 UTC` (and `workflow_dispatch`) on Python 3.13; installs `scripts/requirements.txt`, executes `python scripts/update_tags.py`, and creates a PR (`ci/update-tags`, reviewer `maxwai`) via `peter-evans/create-pull-request@v8`.
- **`dependabot.yml`:** Weekly dependency PRs for `gradle` (`/`), `pip` (`/scripts`), and `github-actions` (`/`).

### 9.3 Engineering Context in `docs/`
- **`docs/openapi.json` (`305,306` bytes):** Vendored OpenAPI `3.1.0` specification for `nhentai API` version `2.0.0+71a8966`, documenting **89** paths and **117** component schemas across public, authenticated user/API-key, taxonomy/GTS, and staff/superuser moderation endpoints. Key architectural notes from the spec:
  - Auth requirements live in operation prose (`**Auth:** ...`) rather than OpenAPI `security` (FastAPI emits optional security on public routes).
  - Rate limits are strictly enforced per-IP / per-user / per-API-key (e.g., `/api/v2/galleries`: 15/min anon, 30/min auth; `/api/v2/search`: 10/min anon, 20/min auth; `/api/v2/favorites` & `/favorite`: 15/min; `/api/v2/users/{id}/{slug}`: 5/min anon, 10/min auth; `/api/v2/galleries/{id}/comments` POST: 5/15min + requires `pow_challenge` + `pow_nonce` + optional `captcha_response`).
  - CDN servers are discoverable via `GET /api/v2/config` and `GET /api/v2/cdn`, though the app hardcodes `i.<host>` and `t.<host>` instead to bypass ISP DNS sinkholing of numbered subdomains.
- **`docs/images/phoneScreenshots/`:** Four static UI screenshots (`img1.png`, `img2.png`, `img3.png`, `img4.jpg`) embedded in `README.md`.

---

## 10. Coupling Hotspots, Fragile Points & Technical Debt

### 10.1 Tightly Coupled Singletons & God Objects

| Class / File | LOC | Structural Problem |
| :--- | :---: | :--- |
| `settings/Global.java` | 662 | Monolithic static god object owning 35+ mutable preferences, all filesystem paths, shared `OkHttpClient`, notification channel creation, screen/gallery metrics, storage permissions, JPEG validation, directory scanning, sharing intents, and `FastScroller` setup. Impossible to unit-test without Android framework (`UtilityHostTest` explicitly works around it). |
| `async/database/Queries.java` | 1,210 | Single file with 12 nested static classes accessing a global unsynchronized static `SQLiteDatabase db`, mixing SQL queries, JSON parsing (`insertFavoriteListItem`), `Gallery` construction, and `GalleryDownloaderManager` instantiation. |
| `MainActivity.java` | 854 | Handles 7 start modes (`ModeType`), deep-link parsing, drawer/auth state, language/sort dialogs, pagination + infinite scroll, update checks, and runtime permissions in one class. Retains dead `ModeType.FAVORITE` code shadowed by `opensUnifiedFavorites()`. |
| `SettingsActivity.java` | 716 | Embeds a ~350-line legacy database migration & API retry engine (`refreshOldFormatGalleriesInBatches` + `retryFailedFetches` + two summary dialogs) directly inside the Activity, coupled to `AlertDialog` widgets and raw `Thread`s. |
| `ZoomActivity.java` | 708 | Manages two parallel reader view hierarchies (`ViewPager2`/`ZoomFragment` and `RecyclerView`/`WebtoonAdapter`), immersive flags, volume-key flipping, RTL transforms, seekbar, sharing, bookmarking, and image saving in one Activity. |
| `adapters/LocalAdapter.java` | 554 | Combines `MultichoiceAdapter`, live `DownloadObserver`, 6 comparators, disk-deletion dialogs, PDF/ZIP export triggers, random picker, and Activity navigation. |
| `components/views/GeneralPreferenceFragment.java` | 536 | Directly mutates `PackageManager` launcher aliases, `UiModeManager`, `AppCompatDelegate` locales, biometric enrollment intents, cache deletion, cookie wiping, and JSON settings export. |

### 10.2 Upstream-Fragile Logic & Fork Drift

1. **Broken / Legacy Server Endpoints (`CommentActivity.java:91,166`, `CommentAdapter.java:76`, `GalleryActivity.java:300`):**
   - Comment submission calls legacy `POST /api/v2/galleries/{id}/comments/submit` via `AuthRequest`/`CSRFGet` without PoW/captcha (OpenAPI v2 specifies `POST /api/v2/galleries/{id}/comments` with `User` token + `pow_challenge`/`pow_nonce`).
   - Comment deletion calls legacy `POST /api/v2/comments/{id}/delete` via `AuthRequest` (OpenAPI v2 specifies `DELETE /api/v2/comments/{comment_id}` with `User` token).
   - Torrent download calls legacy HTML route `GET /g/{id}/download` via `AuthRequest` (OpenAPI v2 specifies `POST /api/v2/galleries/{id}/download?format=torrent` returning a signed URL).
2. **Fork Repository Split Across Hardcoded URLs:**
   - `VersionChecker` (`RELEASE_API_URL`, `LATEST_RELEASE_URL`) and `CustomInterceptor`/`ApiAuthInterceptor` (`User-Agent`) point to `ILFforever/NClientV3`.
   - `ScrapeTags.DATA_FOLDER` (`raw.githubusercontent.com/maxwai/NClientV3/main/data/`), `GeneralPreferenceFragment` bug-report URL (`github.com/maxwai/NClientV3/issues/new`), `scripts/apiref.py`, and `scripts/update_tags.py` still point to `maxwai/NClientV3`.
3. **6-Digit Gallery ID Regex Ceiling:**
   - Both `GalleryFolder.IDFILE_PATTERN` (`files/GalleryFolder.java:35`) and `GalleryDownloaderV2.ID_FILE` (`async/downloader/GalleryDownloaderV2.java:35`) match `^\.(\d{1,6})$`. Any gallery ID `>= 1,000,000` (7 digits) will fail ID recognition on local downloads!
4. **HTML DOM Scraping & Fragile Substring Checks:**
   - `loginapi.User#createUser` scrapes `span.username`, `href.split("/")` indices `[2]`/`[3]`, and `img.nav-avatar` from `GET /` using Jsoup.
   - `CSRFGet` parses `csrf_token` via raw `lastIndexOf` / `indexOf('"')` string slicing.
   - `TagsAdapter#onlineTagUpdate` and `CommentAdapter` check `response.body().string().contains("true")` rather than parsing JSON `success`.
   - `InspectorV3#tryByAllPopular` uses the synthetic exclusion query `"-nclientv3"` against `/api/v2/search` to emulate sorted `/api/v2/galleries`.
5. **Mirror-Pinned Static Endpoint Strings:**
   - `CommentCountFetcher.COUNT_API_URL`, `CommentsFetcher.COMMENT_API_URL`, and `UserProfileFetcher.PROFILE_API_URL` capture `Utility.getBaseUrl()` in `static final` initializers; changing mirrors at runtime will not update them.
6. **Glide Uses Isolated `OkHttpClient`:**
   - No `AppGlideModule` binds `Global.client` to Glide; if image CDNs (`i.`/`t.`) ever require Cloudflare clearance cookies or custom `User-Agent`, Glide image loading will fail even when OkHttp API calls succeed.

### 10.3 Verified Bugs, Race Conditions, Memory Leaks & Deprecated APIs

| Category | Exact Location | Verified Defect / Risk |
| :--- | :--- | :--- |
| **Logic Bug** | `SearchActivity.java:124-130` | Advanced search copies **only** `TagStatus.ACCEPTED` chips into `.TAGS`, silently dropping all `AVOIDED` chips (and bypassing `InspectorV3#getDefaultTags()` global blacklists because `tags != null`). |
| **Logic Bug** | `api/enums/SortType.java:25-37` | `findFromAddition()` iterates `SortType.values()` in declaration order using `addition.contains(url)`. Since `"popular"` (`POPULAR_ALL_TIME`) precedes `"popular-week"`, `"popular-today"`, and `"popular-month"`, all popular variants match `POPULAR_ALL_TIME` first. |
| **Logic Bug** | `components/views/ZoomFragment.java:193-194, 249-252` | `rotate()` -> `updateDegree()` calls `loadImage()`, which immediately returns if `completedDownload == true`—making page rotation in `ViewPager2` paged mode a no-op once the page has loaded. |
| **Logic Bug** | `ZoomActivity.java:200-213` | Clicking `pageManagerLabel` opens `pageChangerDialog` whose positive handler calls `changePage(actual - 1)` (only moves `mViewPager`) instead of `goToPage(actual - 1)`, so jumping pages fails in Webtoon mode. |
| **Logic Bug** | `adapters/ListAdapter.java:137` | `updateColor(int id)` sets `position = id` (the gallery ID!) instead of loop index `i`, then calls `notifyItemChanged(position)`. |
| **Logic Bug** | `async/database/Queries.java:518-529` | `TagTable#getStatus(Tag)` runs `SELECT status FROM Tags WHERE idTag = ?` and passes the 1-column cursor to `cursorToTag(c)` which reads 5 columns (`name`, `count`, `idTag`, `type`, `status`) -> `CursorIndexOutOfBoundsException` if invoked. Also `TagTable#getAllFilteredByType(TagType)` ignores its `type` parameter (`Queries.java:414-417`). |
| **Logic Bug** | `async/downloader/DownloadGalleryV2.java:34-43` | Missing `return;` after `downloadGallery(context, (Gallery) gallery)`, causing valid `Gallery` downloads to enqueue twice (second call with `id` only). |
| **Logic Bug** | `async/ScrapeTags.java:69` | Returns `Result.retry()` when `< 7` days have elapsed since `lastSync`, causing WorkManager to repeatedly reschedule with exponential backoff instead of finishing with `Result.success()`. |
| **Logic Bug** | `settings/Global.java:258, 269` | Default mismatch vs `res/xml/settings.xml`: `Global` defaults `enableBeta = true` (XML: `false`) and `maxHistory = 2` (XML: `25`). |
| **Logic Bug** | `components/views/GeneralPreferenceFragment.java:326-330, 344, 485-488` | `mainMenu()` overwrites `savePath`'s `OnPreferenceChangeListener` set in `initStoragePaths()`, preventing summary updates; cache-cleared size divides by `(2 << 20)` instead of `(1 << 20)`. |
| **Logic Bug** | `MainActivity.java:642-646` | "Open in browser" opens `inspector.getUrl()`, which is an `/api/v2/...` raw JSON endpoint instead of the HTML webpage. |
| **Logic Bug** | `adapters/GenericAdapter.java:75-80` | `publishResults` fires a duplicate `notifyItemRangeRemoved(filter.size(), results.count)` and off-by-one `notifyItemRangeChanged(0, filter.size() - 1)` (currently dormant because `GenericAdapter` has no subclasses). |
| **Race Condition / Hang** | `components/activities/GeneralActivity.java:27-35` & `components/CookieInterceptor.java:36-94` | `getLastCFView()` schedules `inflateWebView()` asynchronously via `runOnUiThread` and returns `activity.tokenView` (`null` on first call), forcing `CookieInterceptor` into a `100ms` busy-spin loop; `CustomInterceptor.MANAGER.tokenFound` never resets to `false` once `csrftoken` is seen; `intercepting` is a non-atomic `volatile boolean` check-then-set outside `synchronized`. |
| **Infinite Loop / Resource Leak** | `async/downloader/GalleryDownloaderV2.java:225-236` & `api/RandomLoader.java:19-21` | `GalleryDownloaderV2#download` retries failed pages forever every `50ms` with no failure limit; `RandomLoader#onFailure` recursively spawns `InspectorV3` threads indefinitely when offline. |
| **Thread Leak** | `LoginActivity.java:55-67` | `CookieWaiter` calls `Utility.threadSleep(100)`, which catches and drops `InterruptedException` without restoring the interrupt flag, so `onDestroy()`'s `waiter.interrupt()` cannot stop the polling thread while sleeping. |
| **Thread Safety** | `CommentActivity.java:101-122` | OkHttp background callback mutates `comments` and calls `pageSwitcher.setActualPage(1)` (which triggers `recycler.scrollToPosition(0)`) off the UI thread, and does not close `okhttp3.Response`. |
| **Crash Risk (API 34+ / OOM)** | `async/converters/CreatePdfOrZip.java:45, 107, 152, 212` | Passes `LocalGallery` via static in-memory `galleryMap` (lost on process death); decodes full-res `Bitmap` per page sequentially; lacks `Global.ZIPFOLDER.mkdirs()`; uses `PendingIntent.FLAG_MUTABLE` on an implicit `ACTION_VIEW` intent (throws `IllegalArgumentException` on `targetSdk >= 34`, which `post28` targets at `36`!). |
| **Crash Risk (NPE / Cast)** | `components/views/ZoomFragment.java:170-178, 182-187` | `onLoadCleared(null)` calls `applyDrawable` -> `scalePhoto(null)` (NPE on `drawable.getIntrinsicWidth()`); `if (resource instanceof Animatable) ((GifDrawable) resource).start()` will throw `ClassCastException` on animated WebP (`AnimatedImageDrawable`). |
| **Crash Risk / Data Integrity** | `async/database/DatabaseHelper.java` & `Queries.java:543-554` | `PRAGMA foreign_keys = ON` is never enabled; `TagTable#getTagsFromListOfInt` interpolates string directly into SQL `IN (...)`; `GalleryData#readPagePath` unconditionally sets `changedInfo = true` on line 416 even after rate-limit/IO failure. |
| **Memory & Performance** | `ZoomFragment`, `WebtoonAdapter`, `ScrapeTags`, `LocalAdapter`, `SettingsActivity` | `.override(Target.SIZE_ORIGINAL)` in reader decodes un-downsampled full bitmaps (OOM / GL texture limit risk on long webtoons); `ScrapeTags` loads the entire 2.28 MB `tags.json` string into a DOM `JSONArray`; `LocalAdapter#startGallery` calls `calculateSizes()` (decoding bounds of all files on disk) on the UI thread; `SettingsActivity` `COPY_LOGS` runs `logcat -d` on the UI thread. |
| **Storage / Notification Permissions** | `settings/Global.java:561-567`, `settings/NotificationSettings.java:44-54` | `hasStoragePermission` checks `SDK_INT >= S (31)` while comment says Android 13 (33), skipping `WRITE_EXTERNAL_STORAGE` on Android 12 (API 31–32); `POST_NOTIFICATIONS` is only requested on `FavoriteActivity` sync, so download & PDF/ZIP notifications are silently dropped on Android 13+ until user triggers favorite sync. |
| **Deprecated APIs** | Multiple files | `Display#getSize`/`getMetrics` (`Global.java:192, 245`), `ConnectivityManager#getAllNetworks` (`NetworkUtil.java:55`), `View#setSystemUiVisibility` (`ZoomActivity.java:652`), `Intent.ACTION_INSTALL_PACKAGE` (`VersionChecker.java:237`), `AsyncTask`-style `ThreadAsyncTask`, `PreferenceThemeOverlay.v14.Material`, `android:requestLegacyExternalStorage="true"`. |

### 10.4 Practical Change Impact Guide

| Area to Modify | Files to Touch | Downstream Contracts & What Can Silently Break |
| :--- | :--- | :--- |
| **API v2 Endpoints, Parsers, or Auth** | `api/InspectorV3.java`, `api/SimpleGallery.java`, `api/components/{Gallery,GalleryData,Page,Tag}.java`, `api/comments/*`, `api/users/*`, `settings/{ApiAuthInterceptor,CustomInterceptor,Login,AuthStore}.java`, `utility/Utility.java` | 1. Run `python scripts/apiref.py show <METHOD> <path>` against `docs/openapi.json` first.<br>2. Adding/changing `GalleryData` fields affects `Parcelable` round-trip, `Gallery#jsonWrite` (`.nomedia`), AND `GalleryTable` SQLite serialization (`createPagePath`/`readPagePath`).<br>3. Changing `Utility#isSiteHost` directly impacts cookie/token leakage across GitHub vs nhentai (`run ./gradlew testPost28DebugUnitTest` -> `UtilityHostTest`).<br>4. Mirror changes will NOT propagate to `CommentCountFetcher`, `CommentsFetcher`, or `UserProfileFetcher` unless their `static final` URL constants are made dynamic.<br>5. Any new `/api/v2/` auth endpoint must avoid sending `Authorization` if `ApiAuthInterceptor` should manage token/key precedence and 401/403 expiry. |
| **Reader Engine & Image Pipeline** | `ZoomActivity.java`, `components/views/ZoomFragment.java`, `adapters/WebtoonAdapter.java`, `adapters/GalleryAdapter.java`, `utility/ImageDownloadUtility.java`, `components/GlideX.java`, `github/chrisbanes/photoview/*` | 1. `ZoomActivity` maintains **two** completely separate engines (`ViewPager2`/`ZoomFragment` vs `RecyclerView`/`WebtoonAdapter`)—every feature (page jump, rotate, bookmark, share, save, RTL, volume keys, preload) must be updated in **both** paths.<br>2. `WebtoonAdapter#preloadPage` `RequestOptions` must exactly match `loadImage` or Glide cache keys miss.<br>3. `ImageDownloadUtility.imageDownloadQueue` MUST call `drainQueue` on both success and failure or all remaining pages of a gallery stall permanently.<br>4. If CDN images ever need cookies/headers, an `@GlideModule` (`AppGlideModule`) must be added to bind `Global.client` into Glide. |
| **Storage, Downloads & SQLite Schema** | `async/database/{DatabaseHelper,Queries}.java`, `async/database/export/{Exporter,Importer}.java`, `async/downloader/*`, `files/{GalleryFolder,PageFile}.java`, `api/local/*`, `settings/Global.java` | 1. Incrementing `DatabaseHelper.DATABASE_VERSION` (currently `15`) requires an `if (oldVersion <= N)` migration step, updating `DatabaseHelper#createAllTables`, and updating `Exporter.SCHEMAS` if the new table should survive backup/restore.<br>2. `Queries.GalleryTable#clearGalleries()` runs on **every app launch** (`DatabaseHelper#onOpen`)—any new table referencing `Gallery(idGallery)` MUST be added to its `NOT IN` exclusion clause or rows will be silently deleted on restart!<br>3. Because `PRAGMA foreign_keys` is off, deletions must manually clean up child tables.<br>4. Modifying download folder naming or `.<id>` marker affects `Global#findGalleryFolder`, `GalleryFolder.IDFILE_PATTERN`, `GalleryDownloaderV2.ID_FILE`, `LocalGallery`, and `MetadataFetcher`. |
| **Search, Tagging & Blacklists** | `SearchActivity.java`, `TagFilterActivity.java`, `components/widgets/{TagTypePage,ChipTag}.java`, `adapters/TagsAdapter.java`, `settings/TagV2.java`, `api/InspectorV3.java`, `loginapi/LoadTags.java`, `async/ScrapeTags.java`, `scripts/update_tags.py` | 1. `TagType` IDs (`0–7`) are hardcoded across SQLite `Tags.type`, `data/tags.json`, `scripts/update_tags.py`, `TagList` array indexing, `GalleryAdapter.TAG_NAMES`, and `SearchActivity.groups`. Never reorder `TagType.values`.<br>2. `ScrapeTags` upserts with `CONFLICT_REPLACE` and only restores `status` (not `online` blacklist flags).<br>3. `InspectorV3#getDefaultTags()` vs `SearchActivity` advanced search have diverging tag-inclusion logic—test both simple and advanced queries with local avoided and online blacklisted tags. |
| **Favorites & Two-Way Sync** | `FavoriteActivity.java`, `adapters/FavoriteAdapter.java`, `RandomFavoriteActivity.java`, `settings/{Favorites,FavoriteSyncManager}.java`, `async/database/Queries.java` (`FavoriteTable`, `FavoriteSyncBaselineTable`), `app/src/test/java/com/maxwai/nclientv3/settings/FavoriteSyncManagerTest.java` | 1. Never advance `FavoriteSyncBaseline` if `tally.failed > 0`, and always reset baseline on logout/account switch/session expiry (`FavoriteSyncManager#resetBaseline`) or the next sync will interpret mismatches as deletions.<br>2. Keep `FavoriteSyncManager#plan` and `Tally` pure Java and verify all changes with `./gradlew testPost28DebugUnitTest`.<br>3. `Gallery.pages` `favorite-summary:` rows are handled specially in `FavoriteAdapter`, `RandomFavoriteActivity`, and `Queries.GalleryTable#insertFavoriteListItem`—changing the prefix breaks lazy hydration. |
| **UI, Settings, Themes & Localization** | `res/xml/settings*.xml`, `components/views/GeneralPreferenceFragment.java`, `settings/Global.java`, `components/activities/{CrashApplication,GeneralActivity}.java`, `res/values*/{strings,favorite_sync,favorites_toolbar}.xml` | 1. Adding a preference in `res/xml/settings*.xml` requires matching keys in `res/values/strings.xml`, identical defaults in `Global#initFromShared`, and checking whether it belongs in `Exporter.SHARED_FILES` or backup exclusions (`backup_content.xml` + `data_extraction_rules.xml`).<br>2. Keep fork-only UI strings in `favorite_sync.xml` / `favorites_toolbar.xml` (or a new non-Crowdin XML file) so Crowdin syncs of `strings.xml` do not strip them.<br>3. Remember `GeneralActivity` enforces `FLAG_SECURE`, `AppTheme.Black`, `CFTokenView` host tracking, and `FastScroller` automatically for all subclass Activities. |
