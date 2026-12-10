package com.maxwai.nclientv3.utility;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Asynchronous single-page image saver that copies raw cached bytes directly from local storage
 * or Glide's disk cache off the main thread, avoiding unnecessary bitmap decode and JPEG re-encoding.
 */
public final class PageImageSaver {
    private static final int IO_BUFFER_SIZE = 8192;
    private static final ExecutorService SAVE_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    public interface SaveCallback {
        void onComplete(boolean success, @Nullable String destinationLabel);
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
        if (candidate != null) {
            int dot = candidate.lastIndexOf('.');
            if (dot >= 0 && dot < candidate.length() - 1) {
                String ext = candidate.substring(dot + 1).toLowerCase(Locale.US);
                if (ext.equals("jpg") || ext.equals("jpeg") || ext.equals("png")
                    || ext.equals("webp") || ext.equals("gif")) {
                    return ext;
                }
            }
        }
        return "jpg";
    }

    public static void savePageAsync(
        @NonNull Context context,
        @NonNull File targetDir,
        @NonNull String baseName,
        @Nullable File localSourceFile,
        @Nullable Uri pageUrl,
        @Nullable Drawable fallbackDrawable,
        @Nullable SaveCallback callback
    ) {
        final Context appContext = context.getApplicationContext();
        final Bitmap fallbackBitmap = extractBitmap(fallbackDrawable);
        SAVE_EXECUTOR.execute(() -> {
            boolean ok = false;
            String savedName = null;
            try {
                if (!targetDir.exists()) {
                    targetDir.mkdirs();
                }
                String ext = resolveExtension(pageUrl, localSourceFile);
                File destination = new File(targetDir, baseName + "." + ext);

                if (localSourceFile != null && localSourceFile.exists()) {
                    copyFileAtomically(localSourceFile, destination);
                    ok = true;
                    savedName = destination.getName();
                } else if (pageUrl != null) {
                    File cached = fetchCachedFile(appContext, pageUrl);
                    if (cached != null && cached.exists()) {
                        copyFileAtomically(cached, destination);
                        ok = true;
                        savedName = destination.getName();
                    }
                }

                if (!ok && fallbackBitmap != null && !fallbackBitmap.isRecycled()) {
                    File jpgDest = new File(targetDir, baseName + ".jpg");
                    writeBitmapAtomically(fallbackBitmap, jpgDest);
                    ok = true;
                    savedName = jpgDest.getName();
                }
            } catch (Exception e) {
                LogUtility.e("Failed to save page image", e);
                ok = false;
            }
            final boolean finalOk = ok;
            final String finalLabel = savedName;
            if (callback != null) {
                MAIN_HANDLER.post(() -> callback.onComplete(finalOk, finalLabel));
            }
        });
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
