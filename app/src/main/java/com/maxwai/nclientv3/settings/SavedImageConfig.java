package com.maxwai.nclientv3.settings;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Pure-JVM testable configuration and preference helpers for where single saved manga pages are written.
 */
public final class SavedImageConfig {
    public static final String PREF_KEY_MODE = "saved_image_mode";
    public static final String PREF_KEY_TREE_URI = "saved_image_tree_uri";
    public static final String PREF_KEY_TREE_LABEL = "saved_image_tree_label";
    public static final String PUBLIC_SUBFOLDER = "Meta";
    public static final String PUBLIC_DISPLAY_LABEL = "Pictures/Meta";
    public static final String PRIVATE_DISPLAY_LABEL = "NClientV3/Screen";

    public enum Destination {
        PUBLIC_GALLERY("public_gallery"),
        CUSTOM_SAF("custom_saf"),
        APP_PRIVATE("app_private");

        @NonNull
        public final String prefValue;

        Destination(@NonNull String prefValue) {
            this.prefValue = prefValue;
        }
    }

    private SavedImageConfig() {
    }

    @NonNull
    public static Destination defaultDestinationForApi(int sdkInt) {
        return sdkInt >= Build.VERSION_CODES.Q ? Destination.PUBLIC_GALLERY : Destination.APP_PRIVATE;
    }

    @NonNull
    public static Destination parseDestination(@Nullable String raw, int sdkInt) {
        if (raw != null) {
            for (Destination d : Destination.values()) {
                if (d.prefValue.equals(raw)) {
                    return d;
                }
            }
        }
        return defaultDestinationForApi(sdkInt);
    }

    @NonNull
    public static Destination resolveEffectiveDestination(
        @NonNull Destination configured,
        @Nullable String treeUri,
        int sdkInt
    ) {
        if (configured == Destination.CUSTOM_SAF && (treeUri == null || treeUri.trim().isEmpty())) {
            return defaultDestinationForApi(sdkInt);
        }
        return configured;
    }

    public static boolean requiresLegacyWritePermission(@NonNull Destination destination, int sdkInt) {
        if (sdkInt >= Build.VERSION_CODES.Q) {
            return false;
        }
        return destination != Destination.CUSTOM_SAF;
    }

    @NonNull
    public static String normalizeExtension(@Nullable String fileNameOrExt) {
        if (fileNameOrExt == null || fileNameOrExt.trim().isEmpty()) {
            return "jpg";
        }
        String value = fileNameOrExt.trim();
        int dot = value.lastIndexOf('.');
        String candidate = dot >= 0 && dot < value.length() - 1
            ? value.substring(dot + 1)
            : value;
        String lower = candidate.toLowerCase(Locale.ROOT);
        if ("jpg".equals(lower) || "jpeg".equals(lower) || "png".equals(lower)
            || "webp".equals(lower) || "gif".equals(lower)) {
            return lower;
        }
        return "jpg";
    }

    @NonNull
    public static String mimeTypeForExtension(@Nullable String ext) {
        String normalized = normalizeExtension(ext);
        switch (normalized) {
            case "png":
                return "image/png";
            case "webp":
                return "image/webp";
            case "gif":
                return "image/gif";
            case "jpeg":
            case "jpg":
            default:
                return "image/jpeg";
        }
    }

    @NonNull
    public static String buildFileName(@NonNull String baseName, @Nullable String ext) {
        return baseName + "." + normalizeExtension(ext);
    }

    @NonNull
    public static String extractDisplayLabelFromTreeUri(@Nullable String treeUriStr) {
        if (treeUriStr == null || treeUriStr.trim().isEmpty()) {
            return "Custom folder";
        }
        String decoded;
        try {
            decoded = URLDecoder.decode(treeUriStr, StandardCharsets.UTF_8.name());
        } catch (Exception ignored) {
            decoded = treeUriStr;
        }
        int treeIdx = decoded.indexOf("/tree/");
        if (treeIdx >= 0) {
            decoded = decoded.substring(treeIdx + "/tree/".length());
        }
        int colon = decoded.lastIndexOf(':');
        if (colon >= 0 && colon < decoded.length() - 1) {
            String path = decoded.substring(colon + 1).trim();
            if (!path.isEmpty()) {
                return path;
            }
        }
        int slash = decoded.lastIndexOf('/');
        if (slash >= 0 && slash < decoded.length() - 1) {
            String tail = decoded.substring(slash + 1).trim();
            if (!tail.isEmpty()) {
                return tail;
            }
        }
        return "Custom folder";
    }

    @NonNull
    public static Destination getDestination(@NonNull Context context) {
        SharedPreferences prefs = context.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        Destination configured = parseDestination(prefs.getString(PREF_KEY_MODE, null), Build.VERSION.SDK_INT);
        return resolveEffectiveDestination(configured, prefs.getString(PREF_KEY_TREE_URI, null), Build.VERSION.SDK_INT);
    }

    public static void setDestination(@NonNull Context context, @NonNull Destination destination) {
        context.getSharedPreferences("Settings", Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_KEY_MODE, destination.prefValue)
            .apply();
    }

    @Nullable
    public static Uri getTreeUri(@NonNull Context context) {
        String raw = context.getSharedPreferences("Settings", Context.MODE_PRIVATE)
            .getString(PREF_KEY_TREE_URI, null);
        if (raw == null || raw.trim().isEmpty()) return null;
        return Uri.parse(raw);
    }

    @NonNull
    public static String getTreeLabel(@NonNull Context context) {
        SharedPreferences prefs = context.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        String saved = prefs.getString(PREF_KEY_TREE_LABEL, null);
        if (saved != null && !saved.trim().isEmpty()) {
            return saved.trim();
        }
        return extractDisplayLabelFromTreeUri(prefs.getString(PREF_KEY_TREE_URI, null));
    }

    public static void setCustomSafFolder(
        @NonNull Context context,
        @NonNull Uri treeUri,
        @Nullable String explicitLabel
    ) {
        String rawUri = treeUri.toString();
        String label = (explicitLabel != null && !explicitLabel.trim().isEmpty())
            ? explicitLabel.trim()
            : extractDisplayLabelFromTreeUri(rawUri);
        context.getSharedPreferences("Settings", Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_KEY_MODE, Destination.CUSTOM_SAF.prefValue)
            .putString(PREF_KEY_TREE_URI, rawUri)
            .putString(PREF_KEY_TREE_LABEL, label)
            .apply();
    }

    @NonNull
    public static String describeCurrentDestination(@NonNull Context context) {
        Destination dest = getDestination(context);
        switch (dest) {
            case CUSTOM_SAF:
                return getTreeLabel(context);
            case APP_PRIVATE:
                return PRIVATE_DISPLAY_LABEL;
            case PUBLIC_GALLERY:
            default:
                return PUBLIC_DISPLAY_LABEL;
        }
    }
}
