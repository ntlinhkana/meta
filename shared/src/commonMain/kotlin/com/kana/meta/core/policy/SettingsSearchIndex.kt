package com.kana.meta.core.policy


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
        BACKUP_ABOUT
    }

    data class Entry(
        val key: String,
        val title: String,
        val summary: String,
        val section: String,
        val keywords: String,
        val target: TargetSection,
        val category: SettingsCategory = resolveCategory(section, key)
    ) {
        val lowerTitle: String = title.lowercase()
        val compactTitle: String = lowerTitle.replace("-", "")
        val lowerSummary: String = summary.lowercase()
        val lowerSection: String = section.lowercase()
        val lowerKeywords: String = keywords.lowercase()
        val haystack: String = "$lowerTitle $compactTitle $lowerSummary $lowerSection $lowerKeywords ${key.lowercase()}"
    }

    val defaultEntries: List<Entry> by lazy { buildEntries() }

    fun resolveCategory(section: String, key: String): SettingsCategory {
        val sec = section.lowercase()
        val k = key.lowercase()
        return when {
            sec.startsWith("account") -> SettingsCategory.ACCOUNT_ROOT
            sec.startsWith("library") -> SettingsCategory.LIBRARY_SHORTCUTS
            k == "theme_select" || k == "meta_reduce_motion" || k == "meta_app_font" || k == "meta_launcher_icon_preset" -> SettingsCategory.APPEARANCE
            sec.startsWith("browsing") -> SettingsCategory.BROWSING
            sec.startsWith("reader") -> SettingsCategory.READER
            sec.startsWith("network") || sec.startsWith("data usage") -> SettingsCategory.NETWORK
            k == "export" || k == "import" -> SettingsCategory.BACKUP_ABOUT
            sec.startsWith("storage") -> SettingsCategory.STORAGE
            sec.startsWith("privacy") || sec.startsWith("security") -> SettingsCategory.PRIVACY
            else -> SettingsCategory.BACKUP_ABOUT
        }
    }

    fun search(rawQuery: String?, entries: List<Entry> = defaultEntries): List<Entry> {
        val trimmed = rawQuery?.trim()?.lowercase().orEmpty()
        if (trimmed.isEmpty()) return entries
        val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        data class Scored(val entry: Entry, val score: Int, val order: Int)
        val matches = mutableListOf<Scored>()
        for (i in entries.indices) {
            val e = entries[i]
            val score = scoreEntry(e, trimmed, tokens)
            if (score > 0) matches.add(Scored(e, score, i))
        }
        matches.sortWith(compareByDescending<Scored> { it.score }.thenBy { it.order })
        return matches.map { it.entry }
    }

    private fun scoreEntry(entry: Entry, fullQuery: String, tokens: List<String>): Int {
        var score = 0
        val compactQuery = fullQuery.replace("-", "")
        for (token in tokens) {
            val compactToken = token.replace("-", "")
            if (!entry.haystack.contains(token) && !entry.haystack.contains(compactToken)) return 0
            score += when {
                entry.lowerTitle.startsWith(token) || entry.compactTitle.startsWith(compactToken) -> 60
                entry.lowerTitle.contains(token) || entry.compactTitle.contains(compactToken) -> 40
                entry.lowerSummary.contains(token) -> 20
                entry.lowerSection.contains(token) -> 15
                entry.lowerKeywords.contains(token) -> 12
                else -> 5
            }
        }
        score += when {
            entry.lowerTitle == fullQuery || entry.compactTitle == compactQuery -> 100
            entry.lowerTitle.startsWith(fullQuery) || entry.compactTitle.startsWith(compactQuery) -> 50
            entry.lowerTitle.contains(fullQuery) || entry.compactTitle.contains(compactQuery) -> 25
            else -> 0
        }
        return score
    }

    private fun buildEntries(): List<Entry> = listOf(
        Entry("meta_account_login", "Account & Profile", "Sign in with WebView, view profile, or log out of nhentai", "Account & Sync", "login signin logout profile user sync favorites nhentai", TargetSection.ACCOUNT_LOGIN),
        Entry("api_key", "API key", "Configure nhentai v2 API key for authenticated sync", "Account & Sync", "token auth authentication login key sync", TargetSection.ACCOUNT_API_KEY),
        Entry("use_account_tags", "Use tags from account", "Include your nhentai account blacklist in search queries", "Account & Sync", "online blacklist account sync tags", TargetSection.MAIN_SETTING),
        Entry("meta_hub_tags", "Manage tags", "Global include and blacklist tag filters", "Library & Discovery", "blacklist whitelist avoided accepted filter block hide tags", TargetSection.MAIN_SETTING),
        Entry("meta_hub_status_viewer", "Status viewer", "Browse Reading, Completed, and custom gallery statuses", "Library & Discovery", "collections lists reading completed dropped plan to read", TargetSection.MAIN_SETTING),
        Entry("status_screen", "Manage statuses", "Create, rename, recolor, or delete custom gallery statuses", "Library & Discovery", "status color categories collections edit", TargetSection.MAIN_SETTING),
        Entry("meta_hub_history", "History", "Recently opened galleries", "Library & Discovery", "recent viewed log reading history", TargetSection.MAIN_SETTING),
        Entry("default_sort_type", "Default home feed sort", "Choose Recent, Popular, Weekly, Daily, or Monthly sort on launch", "Browsing & Feed", "sort order popular weekly daily monthly recent home feed startup", TargetSection.MAIN_SETTING),
        Entry("meta_feed_language", "Feed language filter", "Filter galleries shown on the Home feed (All, English, Japanese, Chinese)", "Browsing & Feed", "english japanese chinese language filter home feed only", TargetSection.MAIN_SETTING),
        Entry("title_type_str", "Gallery title language", "Display Pretty, English, or Japanese gallery titles", "Browsing & Feed", "title pretty english japanese display name", TargetSection.MAIN_SETTING),
        Entry("col_screen", "Columns & infinite scroll per screen", "Configure portrait/landscape grid columns and infinite scroll", "Browsing & Feed", "grid column count portrait landscape layout density infinite scroll", TargetSection.COLUMNS_SHEET),
        Entry("column_port_main", "Home columns (Portrait / Landscape)", "Adjust column count on the Home feed", "Browsing & Feed · Columns", "home grid columns cards portrait landscape", TargetSection.COLUMNS_SHEET),
        Entry("key_infinite_scroll", "Home infinite scroll", "Automatically load next pages when scrolling the Home feed", "Browsing & Feed · Columns", "endless scroll auto load next page pagination home", TargetSection.COLUMNS_SHEET),
        Entry("column_port_down", "Downloaded columns", "Adjust column count on the Downloaded library", "Browsing & Feed · Columns", "downloaded offline grid columns", TargetSection.COLUMNS_SHEET),
        Entry("column_port_favo", "Favorite columns & infinite scroll", "Adjust column count and infinite scroll on Favorites", "Browsing & Feed · Columns", "favorite grid columns infinite scroll", TargetSection.COLUMNS_SHEET),
        Entry("column_port_hist", "History columns", "Adjust column count on the History screen", "Browsing & Feed · Columns", "history grid columns", TargetSection.COLUMNS_SHEET),
        Entry("column_port_stat", "Status viewer columns", "Adjust column count on the Status Viewer screen", "Browsing & Feed · Columns", "status grid columns", TargetSection.COLUMNS_SHEET),
        Entry("show_titles", "Show gallery titles", "Display titles on gallery cards in feeds", "Browsing & Feed", "cards title hide cover only", TargetSection.MAIN_SETTING),
        Entry("change_page_buttons", "Reader edge tap zones", "Tap left/right 20% screen edges to turn pages", "Browsing & Feed", "tap zones buttons page turn", TargetSection.MAIN_SETTING),
        Entry("keep_history", "Keep search history", "Remember recent search queries inside the Search screen", "Browsing & Feed", "search history recent queries clear", TargetSection.MAIN_SETTING),
        Entry("precise_tag", "Exact tag match only", "Hide galleries missing any searched tag", "Browsing & Feed", "strict exact tag search filter", TargetSection.MAIN_SETTING),
        Entry("remove_ignored", "Remove ignored galleries", "Completely hide blacklisted galleries instead of dimming them", "Browsing & Feed", "blacklist hide remove avoided tags", TargetSection.MAIN_SETTING),
        Entry("ignore_tags", "Ignore other tags on tag click", "Bypass global tag filters when tapping a single tag from a gallery", "Browsing & Feed", "tag click filter override global", TargetSection.MAIN_SETTING),
        Entry("favorite_limit", "Popular tag count", "Maximum number of popular tags shown in tag suggestions", "Browsing & Feed", "suggestions tag limit count", TargetSection.MAIN_SETTING),
        Entry("max_history_size", "History size", "Maximum recently opened galleries stored in history (0 = Unlimited)", "Browsing & Feed", "history limit count recent unlimited", TargetSection.MAIN_SETTING),
        Entry("meta_remember_last_tab_on_launch", "Remember last active tab on launch", "Reopen Home, Favorite, Downloaded, or Settings where you left off", "Browsing & Feed", "last tab launch startup resume downloaded home favorite", TargetSection.MAIN_SETTING),
        Entry("meta_session_incognito", "Session Incognito Mode", "Browse and read privately with zero history, search, or analytics traces", "Privacy & Security", "incognito private history tracking disabled secret mode", TargetSection.MAIN_SETTING),
        Entry("theme_select", "Appearance", "Switch instantly between Light, Dark, and True Black (AMOLED)", "Reader & Display", "dark light black oled amoled night mode appearance colors monet", TargetSection.MAIN_SETTING),
        Entry("meta_reduce_motion", "Reduce Motion", "Minimize transitions, shared covers, and continuous idle animations", "Reader & Display", "reduce motion accessibility animation disable transitions", TargetSection.MAIN_SETTING),
        Entry("meta_app_font", "App Font & Typography", "Choose Sans, Editorial Serif, Monospace, or import a custom .ttf / .otf font", "Reader & Display", "font typography serif monospace custom ttf otf typeface", TargetSection.MAIN_SETTING),
        Entry("meta_zoom_scroll_type", "Reading mode", "Choose Paged, Vertical, or Webtoon continuous reading mode", "Reader & Display", "reader horizontal vertical webtoon paged scroll mode", TargetSection.MAIN_SETTING),
        Entry("use_rtl", "Enable right-to-left (RTL)", "Read paged manga from right to left instead of left to right", "Reader & Display", "rtl ltr direction manga reading order", TargetSection.MAIN_SETTING),
        Entry("column_count", "Gallery preview grid columns", "Number of page thumbnails per row on Gallery Detail", "Reader & Display", "preview columns thumbnails gallery detail", TargetSection.MAIN_SETTING),
        Entry("default_zoom", "Default zoom", "Initial magnification scale when opening pages in the reader", "Reader & Display", "magnify scale zoom percentage reader", TargetSection.MAIN_SETTING),
        Entry("offscreen_limit", "Offscreen page preload limit", "Number of upcoming manga pages prefetched in the reader", "Reader & Display", "preload prefetch buffer cache speed reader pages", TargetSection.MAIN_SETTING),
        Entry("zoom_one_column", "Zoom in single-column gallery preview", "Enable pinch-to-zoom directly on 1-column gallery previews", "Reader & Display", "preview pinch zoom column gallery detail", TargetSection.MAIN_SETTING),
        Entry("disable_lock", "Keep screen awake in reader", "Prevent the screen from sleeping while reading manga", "Reader & Display", "wake lock screen timeout sleep dim reader", TargetSection.MAIN_SETTING),
        Entry("meta_reader_tap_zone_layout", "Reader tap zone layout", "Choose Right & Left, L-Shaped, Kindle, Edges, or Disabled tap zones", "Reader & Display", "tap zones l shaped kindle edges reader layout", TargetSection.MAIN_SETTING),
        Entry("meta_reader_tap_invert_mode", "Invert reader tap zones", "Flip horizontal or vertical reader tap zones", "Reader & Display", "invert tap zones flip left right reader", TargetSection.MAIN_SETTING),
        Entry("meta_reader_navigate_to_pan", "Tap-to-pan when zoomed", "Pan smoothly across zoomed pages before turning the page", "Reader & Display", "navigate to pan zoomed edge tap reader", TargetSection.MAIN_SETTING),
        Entry("meta_reader_left_handed_controls", "Left-handed reader controls", "Move the reader corner readout pill and steppers to the left edge", "Reader & Display", "left handed controls corner pill stepper dock reader", TargetSection.MAIN_SETTING),
        Entry("meta_reader_confirm_exit_on_back", "Confirm back press to exit", "Require a second back swipe within 1.8s before exiting the reader", "Reader & Display", "confirm back exit reader accidental close", TargetSection.MAIN_SETTING),
        Entry("meta_reader_spread_mode", "Double spreads & wide gutter split", "Choose Single Page, Double Spread, Auto Landscape, or Split Wide", "Reader & Display", "double spread two page wide gutter split reader", TargetSection.MAIN_SETTING),
        Entry("meta_reader_auto_crop", "Auto-crop blank borders", "Automatically trim whitespace margins around manga scans", "Reader & Display", "auto crop borders trim margin scan reader", TargetSection.MAIN_SETTING),
        Entry("meta_reader_color_preset", "Page color filter & Scan Rescue", "Apply Scan Rescue contrast, Warm Paper, Night Amber, Sepia, Grayscale, Invert, or Custom Tint", "Reader & Display", "scan rescue color filter warm paper amber sepia grayscale invert tint reader contrast saturation warmth display studio before after", TargetSection.MAIN_SETTING),
        Entry("meta_reader_brightness_level", "Reader brightness & sub-zero night dimming", "Override screen brightness or dim below minimum for late-night reading", "Reader & Display", "brightness sub zero oled dark veil night dimming reader", TargetSection.MAIN_SETTING),
        Entry("meta_reader_bg_mode", "Reader canvas background", "Match theme, Smart Paper adaptive paper tone, OLED Black, or Warm Cream", "Reader & Display", "smart paper background oled warm cream canvas reader", TargetSection.MAIN_SETTING),
        Entry("meta_reader_autoscroll_speed", "Hands-free auto-scroll", "Toggle hands-free reading and adjust dp/s scrolling speed", "Reader & Display", "auto scroll speed hands free webtoon reader", TargetSection.MAIN_SETTING),
        Entry("save_path", "Download storage folder", "Browse downloaded manga in Files app (On My iPhone -> Meta -> NClientV3)", "Storage & Downloads", "storage directory files app path download folder legacy nclientv3", TargetSection.MAIN_SETTING),
        Entry("meta_saved_image_folder", "Saved images destination", "Choose Photos Library or Files app (NClientV3/Screen) for saved pages", "Storage & Downloads", "photos library gallery messenger discord files folder save image page export", TargetSection.MAIN_SETTING),
        Entry("cache", "Clear image cache", "Delete cached thumbnails and temporary image files", "Storage & Downloads", "storage free space clear thumbnails coil cache", TargetSection.MAIN_SETTING),
        Entry("meta_image_cache_ttl_hours", "Auto-Clear Image Cache After", "Automatically clear idle cached manga pages after a set period", "Storage & Downloads", "cache ttl auto clear expire coil image hygiene", TargetSection.MAIN_SETTING),
        Entry("meta_max_image_cache_mb", "Max Image Cache Size", "Maximum disk budget for Coil cached thumbnails and preloaded pages", "Storage & Downloads", "cache size limit max coil image storage mb gb", TargetSection.MAIN_SETTING),
        Entry("export", "Export backup data", "Create a ZIP backup of favorites, tags, statuses, history, and settings", "Storage & Downloads", "backup zip export save transfer migrate files", TargetSection.MAIN_SETTING),
        Entry("import", "Import backup data", "Restore a Meta or legacy NClientV3 ZIP backup file", "Storage & Downloads", "restore zip import migrate legacy nclientv3 files", TargetSection.MAIN_SETTING),
        Entry("wifi_usage", "Wi-Fi data usage", "Choose full images, thumbnails, or none while on Wi-Fi", "Network & Notifications", "wifi quality images bandwidth data usage", TargetSection.MAIN_SETTING),
        Entry("mobile_usage", "Mobile data usage", "Choose full images, thumbnails, or none while on cellular data", "Network & Notifications", "mobile cellular 4g 5g bandwidth saver data usage", TargetSection.MAIN_SETTING),
        Entry("meta_isp_bypass_enabled", "Built-in ISP Bypass (DoH + DPI)", "Bypass ISP DNS poisoning and SNI blocks without a VPN", "Network & Notifications", "isp bypass dpi desync sni split doh tls cloudflare block", TargetSection.MAIN_SETTING),
        Entry("meta_doh_provider", "Encrypted DNS (DoH)", "Choose Cloudflare, AdGuard, Quad9, Google, AliDNS, or DNSPod over HTTPS", "Network & Notifications", "dns over https doh cloudflare google quad9 adguard alidns dnspod", TargetSection.MAIN_SETTING),
        Entry("meta_custom_proxy_type", "Custom Proxy (HTTP / SOCKS5)", "Route nhentai and challenge hosts through a custom upstream HTTP or SOCKS5 proxy", "Network & Notifications", "proxy http socks5 upstream custom tunnel auth", TargetSection.MAIN_SETTING),
        Entry("cookie", "Clear cookies", "Reset browser and Cloudflare session cookies", "Network & Notifications", "cloudflare cookies session webview reset", TargetSection.MAIN_SETTING),
        Entry("has_credentials", "Face ID / Touch ID / Passcode Lock", "Lock Meta with Face ID, Touch ID, or device passcode", "Privacy & Security", "biometric face id touch id faceid touchid passcode pin password security lock protect", TargetSection.MAIN_SETTING),
        Entry("meta_pin_lock_grace_period", "PIN Lock Grace Period", "Configure how long Meta stays unlocked after leaving or on screen off", "Privacy & Security", "pin grace timeout background relock screen off security", TargetSection.MAIN_SETTING),
        Entry("meta_slide_to_unlock", "Slide to Unlock", "Require sliding the lock track before triggering Face ID, Touch ID, or device passcode", "Privacy & Security", "slide unlock gesture biometric face id touch id passcode lock screen", TargetSection.MAIN_SETTING),
        Entry("hide_multitasking", "Hide in App Switcher", "Cover Meta with an opaque privacy veil in iOS multitasking", "Privacy & Security", "app switcher recents multitasking privacy veil hide blur", TargetSection.MAIN_SETTING),
        Entry("meta_launcher_icon_preset", "App Icon Theme", "Choose between 6 curated Meta app icons including OLED Noir, Crimson, Cobalt, Warm Paper, and Calculator", "Privacy & Security", "launcher app icon preset theme oled crimson cobalt paper calculator", TargetSection.MAIN_SETTING),
        Entry("fake_icon", "Calculator app icon disguise", "Switch home screen icon to Calculator (iOS alternate icon)", "Privacy & Security", "calculator hide icon stealth privacy alternate icon disguise", TargetSection.MAIN_SETTING),
        Entry("meta_run_onboarding", "Run setup wizard", "Reconfigure account, feed defaults, tags, grid density, theme, and reading style", "Setup & About", "onboarding start page tutorial first launch wizard setup", TargetSection.MAIN_SETTING),
        Entry("key_language", "App language", "Select the app interface display language", "Setup & About", "locale translation ui language app language", TargetSection.MAIN_SETTING),
        Entry("check_update", "Check for iOS updates", "Check release manifest and download or share the latest .ipa package", "Setup & About", "update ipa ota sidestore altstore beta release version", TargetSection.MAIN_SETTING),
        Entry("copy_settings", "Copy diagnostic info", "Copy version, theme, storage path, and Free Pascal engine diagnostics", "Setup & About", "debug diagnostics clipboard share info pascal version", TargetSection.MAIN_SETTING),
        Entry("meta_last_crash_log", "Last Crash Log", "Inspect, copy, or clear the most recent crash report captured on launch", "Setup & About", "crash log stack trace diagnostics exception report", TargetSection.MAIN_SETTING),
        Entry("bug", "Report a bug on GitHub", "Open the issue tracker in your browser", "Setup & About", "github issue bug report feedback", TargetSection.MAIN_SETTING)
    )
}
