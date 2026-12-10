package com.maxwai.nclientv3.utility;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.documentfile.provider.DocumentFile;

import com.bumptech.glide.Glide;
import com.maxwai.nclientv3.settings.SavedImageConfig;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Asynchronous single-page image saver that preserves original raw bytes from local storage
 * or Glide's disk cache and writes to the user's configured destination (MediaStore Public Gallery,
 * custom SAF DocumentFile tree, or app-private NClientV3/Screen).
 */
public final class PageImageSaver {
    private static final int IO_BUFFER_SIZE = 8192;
    private static final ExecutorService SAVE_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    public interface SaveCallback {
        void onComplete(boolean success, @Nullable String destinationLabel, boolean safFallbackUsed);
    }

    private PageImageSaver() {
    }

    @NonNull
    public static String resolveExtension(@Nullable Uri pageUrl, @Nullable File localFile) {
        String candidate = null;
        if (localFile != null) {
            candidate = localFile.getName();
        } else if (pageUrl != null) {
            candidate = pageUrl.getLastPathSegment();
        }
        return SavedImageConfig.normalizeExtension(candidate);
    }

    public static void savePageAsync(
        @NonNull Context context,
        @NonNull File privateFallbackDir,
        @NonNull String baseName,
        @Nullable File localSourceFile,
        @Nullable Uri pageUrl,
        @Nullable Drawable fallbackDrawable,
        @Nullable SaveCallback callback
    ) {
        final Context appContext = context.getApplicationContext();
        final Bitmap fallbackBitmap = extractBitmap(fallbackDrawable);
        final SavedImageConfig.Destination configuredDest = SavedImageConfig.getDestination(appContext);

        SAVE_EXECUTOR.execute(() -> {
            boolean ok = false;
            boolean safFallbackUsed = false;
            String label = null;
            try {
                File sourceFile = resolveSourceFile(appContext, localSourceFile, pageUrl);
                String ext = sourceFile != null
                    ? resolveExtension(pageUrl, localSourceFile != null ? localSourceFile : sourceFile)
                    : "jpg";
                if (sourceFile == null && (fallbackBitmap == null || fallbackBitmap.isRecycled())) {
                    postCallback(callback, false, null, false);
                    return;
                }

                String fileName = SavedImageConfig.buildFileName(baseName, ext);
                String mimeType = SavedImageConfig.mimeTypeForExtension(ext);

                if (configuredDest == SavedImageConfig.Destination.CUSTOM_SAF) {
                    Uri treeUri = SavedImageConfig.getTreeUri(appContext);
                    if (treeUri != null && writeToSafFolder(appContext, treeUri, fileName, mimeType, sourceFile, fallbackBitmap)) {
                        ok = true;
                        label = SavedImageConfig.getTreeLabel(appContext);
                    } else {
                        safFallbackUsed = true;
                        SavedImageConfig.Destination fallbackDest = SavedImageConfig.defaultDestinationForApi(Build.VERSION.SDK_INT);
                        if (fallbackDest == SavedImageConfig.Destination.PUBLIC_GALLERY) {
                            ok = writeToPublicGallery(appContext, fileName, mimeType, sourceFile, fallbackBitmap);
                            label = SavedImageConfig.PUBLIC_DISPLAY_LABEL;
                        } else {
                            ok = writeToPrivateDir(privateFallbackDir, fileName, sourceFile, fallbackBitmap);
                            label = SavedImageConfig.PRIVATE_DISPLAY_LABEL;
                        }
                    }
                } else if (configuredDest == SavedImageConfig.Destination.PUBLIC_GALLERY) {
                    ok = writeToPublicGallery(appContext, fileName, mimeType, sourceFile, fallbackBitmap);
                    label = SavedImageConfig.PUBLIC_DISPLAY_LABEL;
                } else {
                    ok = writeToPrivateDir(privateFallbackDir, fileName, sourceFile, fallbackBitmap);
                    label = SavedImageConfig.PRIVATE_DISPLAY_LABEL;
                }
            } catch (Exception e) {
                LogUtility.e("Failed to save page image", e);
                ok = false;
            }
            postCallback(callback, ok, label, safFallbackUsed);
        });
    }

    private static void postCallback(
        @Nullable SaveCallback callback,
        boolean success,
        @Nullable String label,
        boolean safFallbackUsed
    ) {
        if (callback != null) {
            MAIN_HANDLER.post(() -> callback.onComplete(success, label, safFallbackUsed));
        }
    }

    @Nullable
    private static File resolveSourceFile(
        @NonNull Context appContext,
        @Nullable File localSourceFile,
        @Nullable Uri pageUrl
    ) {
        if (localSourceFile != null && localSourceFile.exists()) {
            return localSourceFile;
        }
        if (pageUrl != null) {
            File cached = fetchCachedFile(appContext, pageUrl);
            if (cached != null && cached.exists()) {
                return cached;
            }
        }
        return null;
    }

    private static boolean writeToPublicGallery(
        @NonNull Context appContext,
        @NonNull String fileName,
        @NonNull String mimeType,
        @Nullable File sourceFile,
        @Nullable Bitmap fallbackBitmap
    ) throws IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = appContext.getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
            values.put(MediaStore.Images.Media.MIME_TYPE, mimeType);
            values.put(MediaStore.Images.Media.RELATIVE_PATH,
                Environment.DIRECTORY_PICTURES + File.separator + SavedImageConfig.PUBLIC_SUBFOLDER);
            values.put(MediaStore.Images.Media.IS_PENDING, 1);

            Uri itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (itemUri == null) return false;

            try (OutputStream out = resolver.openOutputStream(itemUri)) {
                if (out == null) {
                    resolver.delete(itemUri, null, null);
                    return false;
                }
                writeContentToStream(sourceFile, fallbackBitmap, out);
            } catch (IOException | RuntimeException e) {
                resolver.delete(itemUri, null, null);
                throw e;
            }

            ContentValues ready = new ContentValues();
            ready.put(MediaStore.Images.Media.IS_PENDING, 0);
            resolver.update(itemUri, ready, null, null);
            return true;
        }

        File picturesRoot = getLegacyPicturesDir();
        File metaDir = new File(picturesRoot, SavedImageConfig.PUBLIC_SUBFOLDER);
        boolean written = writeToPrivateDir(metaDir, fileName, sourceFile, fallbackBitmap);
        if (written) {
            File finalFile = new File(metaDir, fileName);
            MediaScannerConnection.scanFile(
                appContext,
                new String[]{finalFile.getAbsolutePath()},
                new String[]{mimeType},
                null
            );
        }
        return written;
    }

    @SuppressWarnings("deprecation")
    private static File getLegacyPicturesDir() {
        return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
    }

    private static boolean writeToSafFolder(
        @NonNull Context appContext,
        @NonNull Uri treeUri,
        @NonNull String fileName,
        @NonNull String mimeType,
        @Nullable File sourceFile,
        @Nullable Bitmap fallbackBitmap
    ) {
        try {
            DocumentFile root = DocumentFile.fromTreeUri(appContext, treeUri);
            if (root == null || !root.exists() || !root.canWrite()) {
                return false;
            }
            DocumentFile existing = root.findFile(fileName);
            if (existing != null && existing.exists()) {
                existing.delete();
            }
            DocumentFile created = root.createFile(mimeType, fileName);
            if (created == null) return false;
            try (OutputStream out = appContext.getContentResolver().openOutputStream(created.getUri())) {
                if (out == null) {
                    created.delete();
                    return false;
                }
                writeContentToStream(sourceFile, fallbackBitmap, out);
                return true;
            }
        } catch (Exception e) {
            LogUtility.w("SAF folder save failed; will fall back", e);
            return false;
        }
    }

    private static boolean writeToPrivateDir(
        @NonNull File targetDir,
        @NonNull String fileName,
        @Nullable File sourceFile,
        @Nullable Bitmap fallbackBitmap
    ) throws IOException {
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            LogUtility.w("Could not create private save directory: " + targetDir);
        }
        File destination = new File(targetDir, fileName);
        if (sourceFile != null) {
            copyFileAtomically(sourceFile, destination);
            return true;
        }
        if (fallbackBitmap != null && !fallbackBitmap.isRecycled()) {
            writeBitmapAtomically(fallbackBitmap, destination);
            return true;
        }
        return false;
    }

    private static void writeContentToStream(
        @Nullable File sourceFile,
        @Nullable Bitmap fallbackBitmap,
        @NonNull OutputStream out
    ) throws IOException {
        if (sourceFile != null) {
            try (InputStream in = new FileInputStream(sourceFile)) {
                copyStream(in, out);
            }
        } else if (fallbackBitmap != null && !fallbackBitmap.isRecycled()) {
            fallbackBitmap.compress(Bitmap.CompressFormat.JPEG, 95, out);
            out.flush();
        } else {
            throw new IOException("No image source available");
        }
    }

    @Nullable
    private static File fetchCachedFile(@NonNull Context appContext, @NonNull Uri pageUrl) {
        try {
            return Glide.with(appContext)
                .downloadOnly()
                .load(pageUrl)
                .submit()
                .get();
        } catch (Exception e) {
            LogUtility.w("Glide cache fetch fallback during page save", e);
            return null;
        }
    }

    @Nullable
    private static Bitmap extractBitmap(@Nullable Drawable drawable) {
        if (drawable instanceof BitmapDrawable) {
            return ((BitmapDrawable) drawable).getBitmap();
        }
        return null;
    }

    public static void copyStream(@NonNull InputStream in, @NonNull OutputStream out) throws IOException {
        byte[] buffer = new byte[IO_BUFFER_SIZE];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        out.flush();
    }

    private static void copyFileAtomically(@NonNull File source, @NonNull File destination) throws IOException {
        File tmp = new File(destination.getParentFile(), destination.getName() + ".part");
        try (InputStream in = new FileInputStream(source);
             OutputStream out = new FileOutputStream(tmp)) {
            copyStream(in, out);
        }
        commitTempFile(tmp, destination);
    }

    private static void writeBitmapAtomically(@NonNull Bitmap bitmap, @NonNull File destination) throws IOException {
        File tmp = new File(destination.getParentFile(), destination.getName() + ".part");
        try (OutputStream out = new FileOutputStream(tmp)) {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out);
            out.flush();
        }
        commitTempFile(tmp, destination);
    }

    private static void commitTempFile(@NonNull File tmp, @NonNull File destination) throws IOException {
        if (destination.exists() && !destination.delete()) {
            LogUtility.w("Could not delete existing destination before rename: " + destination);
        }
        if (!tmp.renameTo(destination)) {
            try (InputStream in = new FileInputStream(tmp);
                 OutputStream out = new FileOutputStream(destination)) {
                copyStream(in, out);
            } finally {
                tmp.delete();
            }
        }
    }
}
