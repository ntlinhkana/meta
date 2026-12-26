package com.kana.meta.core.policy

import java.util.Locale

object SettingsSearchIndex {

    enum class TargetSection {
        ACCOUNT_LOGIN,
        ACCOUNT_API_KEY,
        MAIN_SETTING,
        COLUMNS_SHEET
    }

    enum class SettingsCategory {
        ACCOUNT_ROOT,
        LIBRARY_SHORTCUTS,
        APPEARANCE,
        BROWSING,
        READER,
        NETWORK,
        STORAGE,
        PRIVACY,
        SYSTEM_ROOT,
        BACKUP_ABOUT
    }

    data class Entry(
        val key: String,
        val title: String,
        val summary: String,
        val section: String,
        val keywords: String,
        val target: TargetSection,
        val category: SettingsCategory = SettingsCategory.APPEARANCE
    ) {
        val lowerTitle: String = title.lowercase(Locale.ROOT)
        val compactTitle: String = lowerTitle.replace("-", "")
        val hasHyphenTitle: Boolean = compactTitle != lowerTitle
        val lowerSummary: String = summary.lowercase(Locale.ROOT)
        val lowerSection: String = section.lowercase(Locale.ROOT)
        val lowerKeywords: String = keywords.lowercase(Locale.ROOT)
        val haystack: String = "$lowerTitle $compactTitle $lowerSummary $lowerSection $lowerKeywords ${key.lowercase(Locale.ROOT)}"
    }

    val defaultEntries: List<Entry> by lazy { buildEntries() }

    private fun tokenizeWhitespace(text: String): List<String> {
        val tokens = ArrayList<String>(4)
        var start = -1
        for (i in text.indices) {
            if (text[i].isWhitespace()) {
                if (start >= 0) {
                    tokens.add(text.substring(start, i))
                    start = -1
                }
            } else if (start < 0) {
                start = i
            }
        }
        if (start >= 0) {
            tokens.add(text.substring(start))
        }
        return tokens
    }

    fun search(rawQuery: String?, entries: List<Entry> = defaultEntries): List<Entry> {
        val trimmed = rawQuery?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (trimmed.isEmpty()) return entries
        val tokens = tokenizeWhitespace(trimmed)
        if (tokens.isEmpty()) return entries
        val compactQuery = if ('-' in trimmed) trimmed.replace("-", "") else trimmed
        val compactTokens = Array(tokens.size) { idx ->
            val t = tokens[idx]
            if ('-' in t) t.replace("-", "") else t
        }
        class Scored(val entry: Entry, val score: Int, val order: Int)
        val matches = ArrayList<Scored>(16)
        for (i in entries.indices) {
            val e = entries[i]
            val score = scoreEntry(e, trimmed, compactQuery, tokens, compactTokens)
            if (score > 0) matches.add(Scored(e, score, i))
        }
        if (matches.size > 1) {
            matches.sortWith { a, b ->
                val cmp = b.score.compareTo(a.score)
                if (cmp != 0) cmp else a.order.compareTo(b.order)
            }
        }
        val out = ArrayList<Entry>(matches.size)
        for (i in matches.indices) {
            out.add(matches[i].entry)
        }
        return out
    }

    private fun scoreEntry(
        entry: Entry,
        fullQuery: String,
        compactQuery: String,
        tokens: List<String>,
        compactTokens: Array<String>
    ): Int {
        var score = 0
        val queryHasHyphen = compactQuery !== fullQuery
        for (i in tokens.indices) {
            val token = tokens[i]
            val compactToken = compactTokens[i]
            val tokenHasHyphen = compactToken !== token
            if (!entry.haystack.contains(token) && (!tokenHasHyphen || !entry.haystack.contains(compactToken))) {
                return 0
            }
            val checkCompact = tokenHasHyphen || entry.hasHyphenTitle
            score += when {
                entry.lowerTitle.startsWith(token) || (checkCompact && entry.compactTitle.startsWith(compactToken)) -> 60
                entry.lowerTitle.contains(token) || (checkCompact && entry.compactTitle.contains(compactToken)) -> 40
                entry.lowerSummary.contains(token) -> 20
                entry.lowerSection.contains(token) -> 15
                entry.lowerKeywords.contains(token) -> 12
                else -> 5
            }
        }
        val checkFullCompact = queryHasHyphen || entry.hasHyphenTitle
        score += when {
            entry.lowerTitle == fullQuery || (checkFullCompact && entry.compactTitle == compactQuery) -> 100
            entry.lowerTitle.startsWith(fullQuery) || (checkFullCompact && entry.compactTitle.startsWith(compactQuery)) -> 50
            entry.lowerTitle.contains(fullQuery) || (checkFullCompact && entry.compactTitle.contains(compactQuery)) -> 25
            else -> 0
        }
        return score
    }

    private fun buildEntries(): List<Entry> = listOf(
        Entry("meta_account_login", "Account & Profile", "Sign in with WebView, view profile, or log out of nhentai", "Account & Sync", "login signin logout profile user sync favorites nhentai", TargetSection.ACCOUNT_LOGIN, SettingsCategory.ACCOUNT_ROOT),
        Entry("api_key", "API key", "Configure nhentai v2 API key for authenticated sync", "Account & Sync", "token auth authentication login key sync", TargetSection.ACCOUNT_API_KEY, SettingsCategory.ACCOUNT_ROOT),
        Entry("use_account_tags", "Use tags from account", "Include your nhentai account blacklist in search queries", "Browsing & Feed", "online blacklist account sync tags", TargetSection.MAIN_SETTING, SettingsCategory.BROWSING),
        Entry("meta_hub_tags", "Manage tags", "Global include and blacklist tag filters", "Library & Shortcuts", "blacklist whitelist avoided accepted filter block hide tags", TargetSection.MAIN_SETTING, SettingsCategory.LIBRARY_SHORTCUTS),
        Entry("meta_hub_status_viewer", "Status viewer", "Browse Reading, Completed, and custom gallery statuses", "Library & Shortcuts", "collections lists reading completed dropped plan to read", TargetSection.MAIN_SETTING, SettingsCategory.LIBRARY_SHORTCUTS),
        Entry("status_screen", "Manage statuses", "Create, rename, recolor, or delete custom gallery statuses", "Library & Shortcuts", "status color categories collections edit", TargetSection.MAIN_SETTING, SettingsCategory.LIBRARY_SHORTCUTS),
        Entry("meta_hub_history", "History", "Recently opened galleries", "Library & Shortcuts", "recent viewed log reading history", TargetSection.MAIN_SETTING, SettingsCategory.LIBRARY_SHORTCUTS),
        Entry("meta_reading_insights", "Reading insights & library stats", "View daily reading streak, active reading hours, pages turned, and top artists, parodies, characters, and tags", "Library & Shortcuts", "stats analytics insights streak hours pages top artists parodies tags chart", TargetSection.MAIN_SETTING, SettingsCategory.LIBRARY_SHORTCUTS),
        Entry("default_sort_type", "Default home feed sort", "Choose Recent, Popular, Weekly, Daily, or Monthly sort on launch", "Browsing & Feed", "sort order popular weekly daily monthly recent home feed startup", TargetSection.MAIN_SETTING, SettingsCategory.BROWSING),
        Entry("meta_feed_language", "Feed language filter", "Filter galleries shown on the Home feed (All, English, Japanese, Chinese)", "Browsing & Feed", "english japanese chinese language filter home feed only", TargetSection.MAIN_SETTING, SettingsCategory.BROWSING),
        Entry("title_type_str", "Gallery title language", "Display Pretty, English, or Japanese gallery titles", "Appearance & Theme", "title pretty english japanese display name preferred title", TargetSection.MAIN_SETTING, SettingsCategory.APPEARANCE),
        Entry("col_screen", "Columns & infinite scroll per screen", "Configure portrait/landscape grid columns and infinite scroll", "Browsing & Feed", "grid column count portrait landscape layout density infinite scroll", TargetSection.COLUMNS_SHEET, SettingsCategory.BROWSING),
        Entry("column_port_main", "Home columns (Portrait / Landscape)", "Adjust column count on the Home feed", "Browsing & Feed · Columns", "home grid columns cards portrait landscape", TargetSection.COLUMNS_SHEET, SettingsCategory.BROWSING),
        Entry("key_infinite_scroll", "Home infinite scroll", "Automatically load next pages when scrolling the Home feed", "Browsing & Feed", "endless scroll auto load next page pagination home", TargetSection.MAIN_SETTING, SettingsCategory.BROWSING),
        Entry("column_port_down", "Downloaded columns", "Adjust column count on the Downloaded library", "Browsing & Feed · Columns", "downloaded offline grid columns", TargetSection.COLUMNS_SHEET, SettingsCategory.BROWSING),
        Entry("column_port_favo", "Favorite columns & infinite scroll", "Adjust column count and infinite scroll on Favorites", "Browsing & Feed · Columns", "favorite grid columns infinite scroll", TargetSection.COLUMNS_SHEET, SettingsCategory.BROWSING),
        Entry("column_port_hist", "History columns", "Adjust column count on the History screen", "Browsing & Feed · Columns", "history grid columns", TargetSection.COLUMNS_SHEET, SettingsCategory.BROWSING),
        Entry("column_port_stat", "Status viewer columns", "Adjust column count on the Status Viewer screen", "Browsing & Feed · Columns", "status grid columns", TargetSection.COLUMNS_SHEET, SettingsCategory.BROWSING),
        Entry("show_titles", "Show gallery titles", "Display titles on gallery cards in feeds", "Browsing & Feed", "cards title hide cover only", TargetSection.MAIN_SETTING, SettingsCategory.BROWSING),
        Entry("meta_remember_last_tab", "Remember last active tab on launch", "Reopen your last viewed bottom tab instead of always starting on Home", "Browsing & Feed", "startup launch tab remember downloaded favorites home", TargetSection.MAIN_SETTING, SettingsCategory.BROWSING),
        Entry("change_page_buttons", "Reader edge tap zones", "Tap left/right 20% screen edges to turn pages", "Reader & Display", "tap zones buttons page turn", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("keep_history", "Keep search history", "Remember recent search queries inside the Search screen", "Browsing & Feed", "search history recent queries clear", TargetSection.MAIN_SETTING, SettingsCategory.BROWSING),
        Entry("precise_tag", "Exact tag match only", "Hide galleries missing any searched tag", "Browsing & Feed", "strict exact tag search filter", TargetSection.MAIN_SETTING, SettingsCategory.BROWSING),
        Entry("remove_ignored", "Remove ignored galleries", "Completely hide blacklisted galleries instead of dimming them", "Browsing & Feed", "blacklist hide remove avoided tags", TargetSection.MAIN_SETTING, SettingsCategory.BROWSING),
        Entry("ignore_tags", "Ignore other tags on tag click", "Bypass global tag filters when tapping a single tag from a gallery", "Browsing & Feed", "tag click filter override global", TargetSection.MAIN_SETTING, SettingsCategory.BROWSING),
        Entry("favorite_limit", "Popular tag count", "Maximum number of popular tags shown in tag suggestions", "Browsing & Feed", "suggestions tag limit count", TargetSection.MAIN_SETTING, SettingsCategory.BROWSING),
        Entry("meta_record_detail_in_history", "Record Gallery Detail views in history", "Log galleries on Detail open instead of waiting until Reader opens", "Browsing & Feed", "reading history detail views peek log reader", TargetSection.MAIN_SETTING, SettingsCategory.BROWSING),
        Entry("max_history_size", "History size", "Maximum recently opened galleries stored in history (0 = Unlimited)", "Browsing & Feed", "history limit count recent unlimited", TargetSection.MAIN_SETTING, SettingsCategory.BROWSING),
        Entry("theme_select", "Appearance", "Switch instantly between Light, Dark, and True Black (AMOLED)", "Appearance & Theme", "dark light black oled amoled night mode appearance colors monet dynamic color", TargetSection.MAIN_SETTING, SettingsCategory.APPEARANCE),
        Entry("meta_reduce_motion", "Reduce motion", "Disable 3D page-turn tilt, random roll spin, and zoom transitions for instant snappiness", "Appearance & Theme", "reduce motion animation animations instant fast accessibility zero lag tilt spin zoom", TargetSection.MAIN_SETTING, SettingsCategory.APPEARANCE),
        Entry("meta_app_font_choice", "App font & custom typography (.ttf / .otf)", "Choose Default Sans, Editorial Serif, Monospace, or import any custom .ttf / .otf font file", "Appearance & Theme", "font typography typeface ttf otf custom serif monospace sans", TargetSection.MAIN_SETTING, SettingsCategory.APPEARANCE),
        Entry("meta_launcher_icon_preset", "App icon & custom home shortcut", "Choose Violet, OLED Black, Crimson, Cobalt, Manga Paper, Calculator Disguise, or pin a custom image shortcut", "Appearance & Theme", "app icon launcher preset custom image photo shortcut home screen oled crimson cobalt paper", TargetSection.MAIN_SETTING, SettingsCategory.APPEARANCE),
        Entry("key_language", "App language", "Select the app interface display language", "Appearance & Theme", "locale translation ui language app language", TargetSection.MAIN_SETTING, SettingsCategory.APPEARANCE),
        Entry("meta_zoom_scroll_type", "Reading mode", "Choose Paged, Vertical, or Webtoon continuous reading mode", "Reader & Display", "reader horizontal vertical webtoon paged scroll mode", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("use_rtl", "Enable right-to-left (RTL)", "Read paged manga from right to left instead of left to right", "Reader & Display", "rtl ltr direction manga reading order", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("column_count", "Gallery preview grid columns", "Number of page thumbnails per row on Gallery Detail", "Reader & Display", "preview columns thumbnails gallery detail", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("default_zoom", "Default zoom", "Initial magnification scale when opening pages in the reader", "Reader & Display", "magnify scale zoom percentage reader", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("offscreen_limit", "Offscreen page preload limit", "Number of upcoming manga pages prefetched in the reader", "Reader & Display", "preload prefetch buffer cache speed reader pages", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("meta_reader_color_preset", "Page color filter & Scan Rescue", "Warm Paper, Night Amber, Scan Rescue contrast boost, Sepia, Grayscale, or Invert", "Reader & Display", "color filter scan rescue warm night blue light sepia grayscale invert oled contrast saturation warmth display studio before after", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("meta_reader_auto_crop", "Auto-crop page borders", "Trim empty white or dark scan margins automatically without re-encoding", "Reader & Display", "crop margins borders trim whitespace reader", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("meta_reader_auto_webtoon", "Auto-detect long-strip webtoons", "Automatically open tall vertical strip chapters in Webtoon mode", "Reader & Display", "webtoon long strip vertical auto detect reader", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("meta_reader_spread_mode", "Double-page spreads & wide page split", "Single, Double Spread, Auto Landscape, or Split Wide double scans at gutter", "Reader & Display", "double page spread split wide gutter landscape two page", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("meta_reader_tap_zone_layout", "Reader tap zone layout & custom zones", "Configure Left & Right, L-Shaped, Kindle, Slim Edges, or Custom left/right tap percentages (Paged mode)", "Reader & Display", "tap zones custom tap left right l-shaped kindle edges navigation pan paged", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("meta_reader_enable_zoom", "Enable Image Zoom", "Allow pinch and double-tap zoom while reading (off by default for faster page taps)", "Reader & Display", "zoom pinch double tap magnify scale reader fast tap", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("meta_reader_center_tap_hud", "Center-Tap to Show Controls", "Tap the center of the page to open top and bottom bars (off by default)", "Reader & Display", "center tap hud controls bars overlay corner pill reader", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("meta_reader_left_handed", "Left-handed reader controls", "Mirror reader floating dock and quick controls to the bottom-left for left-thumb reading", "Reader & Display", "left handed thumb dock scrubber controls ergonomic", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("meta_reader_confirm_exit_back", "Confirm exit on back in reader", "Require a second back swipe within 1.8s before exiting the reader", "Reader & Display", "confirm exit back swipe accidental reader", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("volume_override", "Volume button page turning", "Use hardware volume keys to turn pages in the reader", "Reader & Display", "volume keys hardware buttons turn page reader invert", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("meta_volume_yield_media", "Allow volume keys for playing media", "Let volume buttons adjust headphone/music volume whenever background audio is playing", "Reader & Display", "volume music spotify headphones audio media keys", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("disable_lock", "Keep screen awake in reader", "Prevent the screen from sleeping while reading manga", "Reader & Display", "wake lock screen timeout sleep dim reader", TargetSection.MAIN_SETTING, SettingsCategory.READER),
        Entry("save_path", "Download storage folder", "Choose storage root directory for downloaded manga libraries", "Storage & Downloads", "storage directory sd card path download folder legacy nclientv3", TargetSection.MAIN_SETTING, SettingsCategory.STORAGE),
        Entry("meta_download_format", "Download container format (Folder / CBZ / ZIP)", "Save offline downloads as NClientV3 folders, CBZ comic archives, or ZIP archives", "Storage & Downloads", "cbz zip folder comicinfo archive download format container", TargetSection.MAIN_SETTING, SettingsCategory.STORAGE),
        Entry("meta_external_archives_path", "External local archives folder (.cbz / .zip / .pdf)", "Read local CBZ, ZIP, and PDF manga files from an external folder without altering NClientV3/Download", "Storage & Downloads", "cbz zip pdf external local comic reader archives folder", TargetSection.MAIN_SETTING, SettingsCategory.STORAGE),
        Entry("meta_saved_image_folder", "Saved images folder", "Choose Pictures/Meta public gallery, custom SAF folder, or app-private storage", "Storage & Downloads", "pictures gallery messenger discord photos saf folder save image page export", TargetSection.MAIN_SETTING, SettingsCategory.STORAGE),
        Entry("cache", "Clear cache & free storage", "View Meta total size, device free space, and clear cached images and metadata in 1 tap", "Storage & Downloads", "storage free space clear thumbnails coil cache gigabytes", TargetSection.MAIN_SETTING, SettingsCategory.STORAGE),
        Entry("meta_image_cache_ttl", "Auto-clear image cache", "Expire cached gallery pages after 1h, 2h, 6h, 24h, or never", "Storage & Downloads", "cache ttl expire auto clear overnight hours storage", TargetSection.MAIN_SETTING, SettingsCategory.STORAGE),
        Entry("meta_max_image_cache_size", "Max image cache size", "Cap disk image cache at 200 MB, 400 MB, 640 MB, or 1 GB", "Storage & Downloads", "cache size limit coil disk megabytes storage", TargetSection.MAIN_SETTING, SettingsCategory.STORAGE),
        Entry("wifi_usage", "Wi-Fi data usage", "Choose full images, thumbnails, or none while on Wi-Fi", "Network & ISP Bypass", "wifi quality images bandwidth data usage", TargetSection.MAIN_SETTING, SettingsCategory.NETWORK),
        Entry("mobile_usage", "Mobile data usage", "Choose full images, thumbnails, or none while on cellular data", "Network & ISP Bypass", "mobile cellular 4g 5g bandwidth saver data usage", TargetSection.MAIN_SETTING, SettingsCategory.NETWORK),
        Entry("meta_isp_bypass", "Built-in ISP bypass (DoH + DPI)", "Bypass ISP DNS poisoning and SNI blocks without a VPN using DNS-over-HTTPS and TLS/TCP desync", "Network & ISP Bypass", "isp bypass doh dns over https dpi desync tlsrec split oob cloudflare google quad9 vpn unblock", TargetSection.MAIN_SETTING, SettingsCategory.NETWORK),
        Entry("meta_custom_proxy", "Custom Proxy (HTTP / SOCKS5)", "Route nhentai & challenge traffic through your own HTTP or SOCKS5 upstream proxy with optional auth", "Network & ISP Bypass", "proxy http socks5 upstream custom ip port username password tor shadowsocks 429", TargetSection.MAIN_SETTING, SettingsCategory.NETWORK),
        Entry("meta_preload_full_cellular", "Preload full chapter on mobile data", "Cache all pages on 4G/5G while viewing Gallery Detail instead of capping at 3 pages", "Network & ISP Bypass", "mobile cellular 4g 5g preload prefetch chapter detail data guard", TargetSection.MAIN_SETTING, SettingsCategory.NETWORK),
        Entry("maximum_notification", "Maximum notification count", "Limit simultaneous download progress notifications", "Network & ISP Bypass", "notifications downloads alert count", TargetSection.MAIN_SETTING, SettingsCategory.NETWORK),
        Entry("meta_refresh_tags", "Refresh tag database", "Sync latest nhentai tag index for autocomplete and filters", "Network & ISP Bypass", "refresh tags database sync autocomplete index", TargetSection.MAIN_SETTING, SettingsCategory.NETWORK),
        Entry("meta_incognito_session", "Incognito session (RAM-only)", "Pause reading history, search history, random roll history, and analytics until exited or process restart", "Privacy & Security", "incognito private zero history ghost ram pause history", TargetSection.MAIN_SETTING, SettingsCategory.PRIVACY),
        Entry("has_credentials", "Screen Lock / Biometric", "Require your device fingerprint, face unlock, PIN, or pattern when Meta opens", "Privacy & Security", "biometric fingerprint face screen lock pin password pattern security lock protect app lock", TargetSection.MAIN_SETTING, SettingsCategory.PRIVACY),
        Entry("meta_pin_lock_grace_period", "Lock grace period", "Keep Meta unlocked during brief app switches (Immediately, 30s, 1m, 5m, or On screen off)", "Privacy & Security", "pin biometric screen lock timeout grace delay copy paste screen off", TargetSection.MAIN_SETTING, SettingsCategory.PRIVACY),
        Entry("meta_slide_to_unlock", "Slide to unlock", "Swipe an interactive track on the lock screen before Screen Lock / Biometric unlock", "Privacy & Security", "slide swipe confirm unlock lock screen biometric pin", TargetSection.MAIN_SETTING, SettingsCategory.PRIVACY),
        Entry("hide_multitasking", "Hide in multitasking", "Hides app preview in recents and blocks screenshots", "Privacy & Security", "screenshot screen capture recents secure flag_secure privacy blur", TargetSection.MAIN_SETTING, SettingsCategory.PRIVACY),
        Entry("fake_icon", "Disguise app in launcher", "Replace Meta launcher icon and name with a Calculator disguise", "Privacy & Security", "calculator hide icon stealth privacy launcher disguise", TargetSection.MAIN_SETTING, SettingsCategory.PRIVACY),
        Entry("export", "Export backup data", "Create a ZIP backup of favorites, tags, statuses, history, and settings", "Backup & About", "backup zip export save transfer migrate", TargetSection.MAIN_SETTING, SettingsCategory.BACKUP_ABOUT),
        Entry("import", "Import backup data", "Restore a Meta or legacy NClientV3 ZIP backup file", "Backup & About", "restore zip import migrate legacy nclientv3", TargetSection.MAIN_SETTING, SettingsCategory.BACKUP_ABOUT),
        Entry("meta_ota_updates", "OTA updates & beta channel", "Check for updates, toggle startup checks, or follow commit beta builds", "Backup & About", "ota update beta channel version release changelog", TargetSection.MAIN_SETTING, SettingsCategory.BACKUP_ABOUT),
        Entry("meta_run_onboarding", "Run setup wizard", "Reconfigure account, feed defaults, tags, grid density, and reading style", "Backup & About", "onboarding start page tutorial first launch wizard setup", TargetSection.MAIN_SETTING, SettingsCategory.BACKUP_ABOUT),
        Entry("meta_diagnostics_sheet", "Diagnostics & debug info", "Inspect storage root paths, candidate folders, cache breakdown, native Free Pascal engine, and copy debug report", "Backup & About", "diagnostics debug paths native engine lz4 sweep temp orphan ota report crash log", TargetSection.MAIN_SETTING, SettingsCategory.BACKUP_ABOUT),
        Entry("meta_root_master_enabled", "System & Root Power Engine", "Opt-in Root (uid=0) or Shizuku (uid=2000) FUSE bypass, ART compile, silent OTA, tmpfs, and NFQUEUE DPI", "System & Root", "root shizuku sui magisk kernelsu apatch rootd fuse bypass scm_rights ioprio art compile silent ota tmpfs mlock f2fs fstrim nfqueue 120hz refresh rate legacy nclientv3", TargetSection.MAIN_SETTING, SettingsCategory.SYSTEM_ROOT),
        Entry("meta_root_nfqueue", "Kernel NFQUEUE DPI bypass", "Zero-loopback kernel ClientHello desync via META_DPI_OUT chain", "System & Root", "nfqueue kernel dpi bypass iptables desync quic bbr tcp root", TargetSection.MAIN_SETTING, SettingsCategory.SYSTEM_ROOT),
        Entry("meta_root_art", "Optimize App (ART speed-profile)", "Compile Meta bytecode ahead-of-time via Shizuku or Root", "System & Root", "art compile speed-profile aot optimize shizuku root", TargetSection.MAIN_SETTING, SettingsCategory.SYSTEM_ROOT),
        Entry("meta_root_legacy_import", "Import directly from NClientV3 (/data/data)", "Read-only legacy NClientV3 database & prefs migration via root daemon", "System & Root", "legacy nclientv3 migrate direct data import root", TargetSection.MAIN_SETTING, SettingsCategory.SYSTEM_ROOT),
        Entry("copy_settings", "Copy settings & debug report", "Open Diagnostics to copy current settings and device info to clipboard", "Backup & About", "debug json clipboard share settings report diagnostics", TargetSection.MAIN_SETTING, SettingsCategory.BACKUP_ABOUT),
        Entry("key_copy_logs", "Copy crash & diagnostic logs", "Open Diagnostics to view or copy the saved crash log", "Backup & About", "logcat diagnostics crash logs export copy", TargetSection.MAIN_SETTING, SettingsCategory.BACKUP_ABOUT)
    )
}
