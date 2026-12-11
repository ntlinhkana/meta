package com.maxwai.nclientv3.adapters;

import android.content.Context;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.api.SimpleGallery;
import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.components.TagList;
import com.maxwai.nclientv3.api.enums.Language;
import com.maxwai.nclientv3.api.enums.TagType;
import com.maxwai.nclientv3.api.local.LocalGallery;
import com.maxwai.nclientv3.settings.Global;

import java.util.List;
import java.util.Locale;

/**
 * Shared Fluent card metadata binder across Home (ListAdapter), Favorite (FavoriteAdapter),
 * Downloaded (LocalAdapter), and Status Viewer (StatusViewerAdapter).
 *
 * Enforces exact fallback rules:
 * - Author: ARTIST -> GROUP fallback; collapsed (GONE) when missing.
 * - Parody: "Original" when parody is original; primary parody name ellipsized; GONE when tag metadata absent.
 * - Flag: UK Union Jack (English), Japan, China vector flags; GONE when unknown.
 * - Page count: "51P" badge; GONE when pageCount <= 0.
 * - Status: subtle 3dp top bar on cover (never smears text background).
 */
public final class GalleryCardBinder {

    private GalleryCardBinder() {
    }

    @Nullable
    public static TagList extractTags(@Nullable GenericGallery gallery) {
        if (gallery instanceof Gallery) {
            return ((Gallery) gallery).getGalleryData().getTags();
        }
        if (gallery instanceof SimpleGallery) {
            return ((SimpleGallery) gallery).getTags();
        }
        if (gallery instanceof LocalGallery) {
            LocalGallery local = (LocalGallery) gallery;
            if (local.hasAdvancedData()) {
                return local.getGalleryData().getTags();
            }
        }
        return null;
    }

    @NonNull
    public static Language extractLanguage(@Nullable GenericGallery gallery, @Nullable TagList tags) {
        if (gallery instanceof Gallery) {
            return ((Gallery) gallery).getLanguage();
        }
        if (gallery instanceof SimpleGallery) {
            return ((SimpleGallery) gallery).getLanguage();
        }
        if (tags != null) {
            return Gallery.loadLanguage(tags);
        }
        return Language.UNKNOWN;
    }

    @Nullable
    public static String resolveAuthor(@Nullable TagList tags) {
        if (tags == null) return null;
        List<Tag> artists = tags.retrieveForType(TagType.ARTIST);
        if (artists != null && !artists.isEmpty()) {
            String name = artists.get(0).getName();
            if (name != null && !name.trim().isEmpty()) {
                return formatTagName(name);
            }
        }
        List<Tag> groups = tags.retrieveForType(TagType.GROUP);
        if (groups != null && !groups.isEmpty()) {
            String name = groups.get(0).getName();
            if (name != null && !name.trim().isEmpty()) {
                return formatTagName(name);
            }
        }
        return null;
    }

    @Nullable
    public static String resolveParody(@NonNull Context context, @Nullable TagList tags) {
        if (tags == null) return null;
        List<Tag> parodies = tags.retrieveForType(TagType.PARODY);
        if (parodies == null || parodies.isEmpty()) {
            return null;
        }
        for (Tag t : parodies) {
            String name = t.getName();
            if (name == null || name.trim().isEmpty()) continue;
            if ("original".equalsIgnoreCase(name.trim())) {
                return context.getString(R.string.meta_parody_original);
            }
            return formatTagName(name);
        }
        return null;
    }

    @DrawableRes
    public static int resolveFlagDrawable(@Nullable Language language) {
        if (language == null) return 0;
        switch (language) {
            case ENGLISH:
                return R.drawable.ic_flag_gb;
            case JAPANESE:
                return R.drawable.ic_flag_jp;
            case CHINESE:
                return R.drawable.ic_flag_cn;
            default:
                return 0;
        }
    }

    public static void resetCardState(@NonNull View itemView, @Nullable ImageView coverView) {
        itemView.animate().cancel();
        itemView.setScaleX(1f);
        itemView.setScaleY(1f);
        itemView.setAlpha(1f);
        if (coverView != null) {
            coverView.animate().cancel();
            coverView.setScaleX(1f);
            coverView.setScaleY(1f);
            coverView.setAlpha(1f);
        }
    }

    public static void bindMetadata(
        @NonNull Context context,
        @NonNull GenericGallery gallery,
        @Nullable TextView authorView,
        @Nullable TextView titleView,
        @Nullable TextView pagesView,
        @Nullable ImageView flagIconView,
        @Nullable TextView legacyFlagView,
        @Nullable TextView parodyPillView,
        @Nullable View metaRowView,
        @Nullable View statusBarView,
        @Nullable View metaBodyView,
        int statusColor,
        boolean showPagesBadge
    ) {
        TagList tags = extractTags(gallery);
        Language language = extractLanguage(gallery, tags);

        if (titleView != null) {
            titleView.setText(gallery.getTitle());
            titleView.setMaxLines(2);
        }

        if (pagesView != null) {
            pagesView.animate().cancel();
            pagesView.setAlpha(1f);
            int pages = gallery.getPageCount();
            if (showPagesBadge && pages > 0) {
                pagesView.setText(context.getString(R.string.meta_pages_short, pages));
                pagesView.setVisibility(View.VISIBLE);
            } else {
                pagesView.setVisibility(View.GONE);
            }
        }

        if (authorView != null) {
            String author = resolveAuthor(tags);
            if (author != null) {
                authorView.setText(author);
                authorView.setVisibility(View.VISIBLE);
            } else {
                authorView.setVisibility(View.GONE);
            }
        }

        if (legacyFlagView != null) {
            legacyFlagView.setVisibility(View.GONE);
        }

        boolean hasFlag = false;
        if (flagIconView != null) {
            int flagRes = resolveFlagDrawable(language);
            if (flagRes != 0) {
                flagIconView.setImageResource(flagRes);
                flagIconView.setVisibility(View.VISIBLE);
                hasFlag = true;
            } else {
                flagIconView.setVisibility(View.GONE);
            }
        }

        boolean hasParody = false;
        if (parodyPillView != null) {
            String parody = resolveParody(context, tags);
            if (parody != null) {
                parodyPillView.setText(parody);
                parodyPillView.setVisibility(View.VISIBLE);
                hasParody = true;
            } else {
                parodyPillView.setVisibility(View.GONE);
            }
        }

        if (metaRowView != null) {
            metaRowView.setVisibility((hasFlag || hasParody) ? View.VISIBLE : View.GONE);
        }

        if (statusBarView != null) {
            if (statusColor != 0) {
                statusBarView.setBackgroundColor(statusColor);
                statusBarView.setVisibility(View.VISIBLE);
            } else {
                statusBarView.setVisibility(View.GONE);
            }
        }

        float textAlpha = Global.showTitles() ? 1f : 0f;
        if (metaBodyView != null) {
            metaBodyView.animate().cancel();
            metaBodyView.setAlpha(textAlpha);
        } else if (titleView != null) {
            titleView.animate().cancel();
            titleView.setAlpha(textAlpha);
        }
    }

    @NonNull
    private static String formatTagName(@NonNull String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return trimmed;
        StringBuilder out = new StringBuilder(trimmed.length());
        boolean capitalizeNext = true;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (capitalizeNext && Character.isLetter(c)) {
                out.append(Character.toUpperCase(c));
                capitalizeNext = false;
            } else {
                out.append(c);
                capitalizeNext = (c == ' ' || c == '-' || c == '/');
            }
        }
        return out.toString();
    }
}
