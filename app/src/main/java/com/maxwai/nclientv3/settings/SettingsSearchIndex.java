package com.maxwai.nclientv3.settings;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java pre-indexed catalog and O(n) multi-token matcher for Settings Hub and XML preferences.
 */
public final class SettingsSearchIndex {

    public enum TargetScreen {
        ACCOUNT_LOGIN,
        ACCOUNT_API_KEY,
        MAIN_PREFERENCE,
        COLUMN_SCREEN,
        DATA_SCREEN
    }

    public static final class Entry {
        @NonNull
        public final String key;
        @NonNull
        public final String title;
        @NonNull
        public final String summary;
        @NonNull
        public final String section;
        @NonNull
        public final TargetScreen target;
        private final String lowerTitle;
        private final String compactTitle;
        private final String lowerSummary;
        private final String lowerSection;
        private final String lowerKeywords;
        private final String haystack;

        public Entry(
            @NonNull String key,
            @NonNull String title,
            @NonNull String summary,
            @NonNull String section,
            @NonNull String keywords,
            @NonNull TargetScreen target
        ) {
            this.key = key;
            this.title = title;
            this.summary = summary;
            this.section = section;
            this.target = target;
            this.lowerTitle = title.toLowerCase(Locale.ROOT);
            this.compactTitle = this.lowerTitle.replace("-", "");
            this.lowerSummary = summary.toLowerCase(Locale.ROOT);
            this.lowerSection = section.toLowerCase(Locale.ROOT);
            this.lowerKeywords = keywords.toLowerCase(Locale.ROOT);
            this.haystack = this.lowerTitle + " " + this.compactTitle + " " + this.lowerSummary + " "
                + this.lowerSection + " " + this.lowerKeywords + " " + key.toLowerCase(Locale.ROOT);
        }
    }

    private static final class ScoredEntry {
        final Entry entry;
        final int score;
        final int order;

        ScoredEntry(Entry entry, int score, int order) {
            this.entry = entry;
            this.score = score;
            this.order = order;
        }
    }

    private static volatile List<Entry> defaultEntries;

    private SettingsSearchIndex() {
    }

    @NonNull
    public static List<Entry> getDefaultEntries() {
        List<Entry> cached = defaultEntries;
        if (cached == null) {
            cached = Collections.unmodifiableList(buildDefaultEntries());
            defaultEntries = cached;
        }
        return cached;
    }

    @NonNull
    public static List<Entry> search(@Nullable String rawQuery) {
        return search(getDefaultEntries(), rawQuery);
    }

    @NonNull
    public static List<Entry> search(@NonNull List<Entry> entries, @Nullable String rawQuery) {
        if (rawQuery == null) {
            return new ArrayList<>(entries);
        }
        String trimmed = rawQuery.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            return new ArrayList<>(entries);
        }

        String[] tokens = trimmed.split("\\s+");
        List<ScoredEntry> matches = new ArrayList<>();

        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            int score = scoreEntry(entry, trimmed, tokens);
            if (score > 0) {
                matches.add(new ScoredEntry(entry, score, i));
            }
        }

        matches.sort(Comparator
            .comparingInt((ScoredEntry s) -> -s.score)
            .thenComparingInt(s -> s.order));

        List<Entry> result = new ArrayList<>(matches.size());
        for (ScoredEntry s : matches) {
            result.add(s.entry);
        }
        return result;
    }

    private static int scoreEntry(@NonNull Entry entry, @NonNull String fullQuery, @NonNull String[] tokens) {
        int score = 0;
        String compactQuery = fullQuery.replace("-", "");
        for (String token : tokens) {
            if (token.isEmpty()) continue;
            String compactToken = token.replace("-", "");
            if (!entry.haystack.contains(token) && !entry.haystack.contains(compactToken)) {
                return 0;
            }
            if (entry.lowerTitle.startsWith(token) || entry.compactTitle.startsWith(compactToken)) {
                score += 60;
            } else if (entry.lowerTitle.contains(token) || entry.compactTitle.contains(compactToken)) {
                score += 40;
            } else if (entry.lowerSummary.contains(token)) {
                score += 20;
            } else if (entry.lowerSection.contains(token)) {
                score += 15;
            } else if (entry.lowerKeywords.contains(token)) {
                score += 12;
            } else {
                score += 5;
            }
        }
        if (entry.lowerTitle.equals(fullQuery) || entry.compactTitle.equals(compactQuery)) {
            score += 100;
        } else if (entry.lowerTitle.startsWith(fullQuery) || entry.compactTitle.startsWith(compactQuery)) {
            score += 50;
        } else if (entry.lowerTitle.contains(fullQuery) || entry.compactTitle.contains(compactQuery)) {
            score += 25;
        }
        return score;
    }

    @NonNull
    private static List<Entry> buildDefaultEntries() {
        List<Entry> list = new ArrayList<>(64);

        list.add(new Entry(
            "meta_account_login",
            "Account & Profile",
            "Sign in with WebView, view profile, or log out of nhentai",
            "Account",
            "login signin sign in logout profile user sync favorites nhentai",
            TargetScreen.ACCOUNT_LOGIN
        ));
        list.add(new Entry(
            "api_key",
            "API key",
            "Configure nhentai v2 API key for authenticated sync",
            "Account",
            "token auth authentication login key sync",
            TargetScreen.ACCOUNT_API_KEY
        ));

        list.add(new Entry(
            "meta_hub_tags",
            "Manage tags",
            "Global include and blacklist tag filters",
            "Library & Discovery",
            "blacklist whitelist avoided accepted filter block hide tags",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "meta_hub_status_viewer",
            "Status viewer",
            "Browse Reading, Completed, and custom gallery statuses",
            "Library & Discovery",
            "collections lists reading completed dropped plan to read",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "meta_hub_history",
            "History",
            "Recently opened galleries",
            "Library & Discovery",
            "recent viewed log reading history",
            TargetScreen.MAIN_PREFERENCE
        ));

        list.add(new Entry(
            "default_sort_type",
            "Default home feed sort",
            "Choose Recent, Popular, Weekly, Daily, or Monthly sort on launch",
            "Browsing & Feed",
            "sort order popular weekly daily monthly recent home feed startup",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "meta_feed_language",
            "Feed language filter",
            "Filter galleries shown on the Home feed (All, English, Japanese, Chinese)",
            "Browsing & Feed",
            "english japanese chinese language filter home feed only",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "meta_run_onboarding",
            "Run setup wizard",
            "Reconfigure account, feed defaults, tags, grid density, and reading style",
            "Browsing & Feed",
            "onboarding start page tutorial first launch wizard setup",
            TargetScreen.MAIN_PREFERENCE
        ));

        list.add(new Entry(
            "key_language",
            "Change language",
            "Select the app interface display language",
            "Global Settings",
            "locale translation ui language app language",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "theme_select",
            "Change theme",
            "Switch between Light, Dark, and True Black (OLED) themes",
            "Global Settings",
            "dark light black oled amoled night mode appearance colors monet",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "fake_icon",
            "Disguise app in launcher",
            "Replace Meta launcher icon and name with a Calculator disguise",
            "Global Settings",
            "calculator hide icon stealth privacy launcher disguise",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "status_screen",
            "Manage statuses",
            "Create, rename, recolor, or delete custom gallery statuses",
            "Global Settings",
            "status color categories collections edit",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "title_type_str",
            "Gallery title language",
            "Display Pretty, English, or Japanese gallery titles",
            "Global Settings",
            "title pretty english japanese display name",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "hide_multitasking",
            "Hide in multitasking",
            "Hides app preview in recents and blocks screenshots",
            "Global Settings",
            "screenshot screen capture recents secure flag_secure privacy blur",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "save_path",
            "Folder location",
            "Choose storage root directory for downloaded manga libraries",
            "Global Settings",
            "storage directory sd card path download folder legacy nclientv3",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "meta_saved_image_folder",
            "Saved images folder",
            "Choose Pictures/Meta public gallery, custom SAF folder, or app-private storage for saved pages",
            "Global Settings",
            "pictures gallery messenger discord photos saf folder save image page export",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "has_credentials",
            "Use device credentials",
            "Lock Meta with fingerprint, face unlock, or device PIN",
            "Global Settings",
            "biometric fingerprint pin password security lock protect",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "maximum_notification",
            "Maximum notification count",
            "Limit simultaneous download progress notifications",
            "Global Settings",
            "notifications downloads alert count",
            TargetScreen.MAIN_PREFERENCE
        ));

        list.add(new Entry(
            "change_page_buttons",
            "Show page navigation buttons",
            "Display page switcher bar controls for pagination",
            "Navigation",
            "pagination page switcher arrows buttons",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "max_history_size",
            "History size",
            "Maximum number of recently opened galleries stored in history",
            "Navigation",
            "history limit count recent",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "col_screen",
            "Columns & infinite scroll per screen",
            "Configure portrait/landscape grid columns and infinite scroll",
            "Navigation",
            "grid column count portrait landscape layout density infinite scroll",
            TargetScreen.COLUMN_SCREEN
        ));
        list.add(new Entry(
            "column_port_main",
            "Home columns (Portrait / Landscape)",
            "Adjust column count on the Home feed",
            "Navigation · Columns",
            "home grid columns cards portrait landscape",
            TargetScreen.COLUMN_SCREEN
        ));
        list.add(new Entry(
            "key_infinite_scroll",
            "Home infinite scroll",
            "Automatically load next pages when scrolling the Home feed",
            "Navigation · Columns",
            "endless scroll auto load next page pagination home",
            TargetScreen.COLUMN_SCREEN
        ));
        list.add(new Entry(
            "column_port_down",
            "Downloaded columns",
            "Adjust column count on the Downloaded library",
            "Navigation · Columns",
            "downloaded offline grid columns",
            TargetScreen.COLUMN_SCREEN
        ));
        list.add(new Entry(
            "column_port_favo",
            "Favorite columns & infinite scroll",
            "Adjust column count and infinite scroll on Favorites",
            "Navigation · Columns",
            "favorite grid columns infinite scroll",
            TargetScreen.COLUMN_SCREEN
        ));
        list.add(new Entry(
            "column_port_hist",
            "History columns",
            "Adjust column count on the History screen",
            "Navigation · Columns",
            "history grid columns",
            TargetScreen.COLUMN_SCREEN
        ));
        list.add(new Entry(
            "column_port_stat",
            "Status viewer columns",
            "Adjust column count on the Status Viewer screen",
            "Navigation · Columns",
            "status grid columns",
            TargetScreen.COLUMN_SCREEN
        ));
        list.add(new Entry(
            "offscreen_limit",
            "Offscreen page preload limit",
            "Number of upcoming manga pages prefetched in the reader",
            "Navigation",
            "preload prefetch buffer cache speed reader pages",
            TargetScreen.MAIN_PREFERENCE
        ));

        list.add(new Entry(
            "data_screen",
            "Data usage settings",
            "Control image quality on Wi-Fi and mobile data",
            "Reader & Images",
            "bandwidth cellular mobile wifi thumbnail full image quality",
            TargetScreen.DATA_SCREEN
        ));
        list.add(new Entry(
            "wifi_usage",
            "Wi-Fi data usage",
            "Choose full images, thumbnails, or none while on Wi-Fi",
            "Reader & Images · Data Usage",
            "wifi quality images bandwidth",
            TargetScreen.DATA_SCREEN
        ));
        list.add(new Entry(
            "mobile_usage",
            "Mobile data usage",
            "Choose full images, thumbnails, or none while on cellular data",
            "Reader & Images · Data Usage",
            "mobile cellular 4g 5g bandwidth saver data",
            TargetScreen.DATA_SCREEN
        ));
        list.add(new Entry(
            "meta_zoom_scroll_type",
            "Reading mode",
            "Choose Paged, Vertical, or Webtoon continuous reading mode",
            "Reader & Images",
            "reader horizontal vertical webtoon paged scroll mode",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "use_rtl",
            "Enable right-to-left (RTL)",
            "Read paged manga from right to left instead of left to right",
            "Reader & Images",
            "rtl ltr direction manga reading order",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "show_titles",
            "Show gallery titles",
            "Display titles on gallery cards in feeds",
            "Reader & Images",
            "cards title hide cover only",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "zoom_one_column",
            "Zoom in single-column gallery preview",
            "Enable pinch-to-zoom directly on 1-column gallery previews",
            "Reader & Images",
            "preview pinch zoom column gallery detail",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "default_zoom",
            "Default zoom",
            "Initial magnification scale when opening pages in the reader",
            "Reader & Images",
            "magnify scale zoom percentage reader",
            TargetScreen.MAIN_PREFERENCE
        ));

        list.add(new Entry(
            "keep_history",
            "Keep search history",
            "Remember recent search queries inside the Search screen",
            "Search",
            "search history recent queries clear",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "precise_tag",
            "Exact tag match only",
            "Hide galleries missing any searched tag",
            "Search",
            "strict exact tag search filter",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "remove_ignored",
            "Remove ignored galleries",
            "Completely hide blacklisted galleries instead of dimming them",
            "Search",
            "blacklist hide remove avoided tags",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "ignore_tags",
            "Ignore other tags on tag click",
            "Bypass global tag filters when tapping a single tag from a gallery",
            "Search",
            "tag click filter override global",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "use_account_tags",
            "Use tags from account",
            "Include your nhentai account blacklist in search queries",
            "Search",
            "online blacklist account sync tags",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "favorite_limit",
            "Popular tag count",
            "Maximum number of popular tags shown in tag suggestions",
            "Search",
            "suggestions tag limit count",
            TargetScreen.MAIN_PREFERENCE
        ));

        list.add(new Entry(
            "fetch_metadata",
            "Fetch missing offline metadata",
            "Download missing .nomedia metadata for local manga folders",
            "Miscellaneous",
            "offline downloaded metadata repair scrape",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "disable_lock",
            "Keep screen awake in reader",
            "Prevent the screen from sleeping while reading manga",
            "Miscellaneous",
            "wake lock screen timeout sleep dim reader",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "volume_override",
            "Volume button page turning",
            "Use hardware volume keys to turn pages in the reader",
            "Miscellaneous",
            "volume keys hardware buttons turn page reader",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "copy_settings",
            "Copy settings to clipboard",
            "Copy current settings JSON for debugging",
            "Miscellaneous",
            "debug json clipboard share settings",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "export",
            "Export backup data",
            "Create a ZIP backup of favorites, tags, statuses, history, and settings",
            "Backup & Restore",
            "backup zip export save transfer migrate",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "import",
            "Import backup data",
            "Restore a Meta or legacy NClientV3 ZIP backup file",
            "Backup & Restore",
            "restore zip import migrate legacy nclientv3",
            TargetScreen.MAIN_PREFERENCE
        ));

        list.add(new Entry(
            "check_update",
            "Check for update on startup",
            "Toggle automatic startup version check",
            "Updates & Diagnostics",
            "update startup version",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "enable_beta",
            "Check beta releases",
            "Include pre-release builds when checking updates",
            "Updates & Diagnostics",
            "beta preview channel",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "update",
            "Check for updates",
            "Manually inspect update status",
            "Updates & Diagnostics",
            "version release update",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "cache",
            "Clear cache",
            "Delete cached thumbnails and temporary image files",
            "Updates & Diagnostics",
            "storage free space clear thumbnails glide cache",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "cookie",
            "Clear cookies",
            "Reset browser and Cloudflare session cookies",
            "Updates & Diagnostics",
            "cloudflare cookies session webview reset",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "bug",
            "Report a bug on GitHub",
            "Open the issue tracker in your browser",
            "Updates & Diagnostics",
            "github issue bug report feedback",
            TargetScreen.MAIN_PREFERENCE
        ));
        list.add(new Entry(
            "key_copy_logs",
            "Copy logs to file",
            "Export diagnostic logcat output to a file",
            "Updates & Diagnostics",
            "logcat diagnostics crash logs export",
            TargetScreen.MAIN_PREFERENCE
        ));

        return list;
    }
}
