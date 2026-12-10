package com.maxwai.nclientv3.utility;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.SparseArray;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Priority;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.RequestManager;
import com.bumptech.glide.request.RequestOptions;
import com.bumptech.glide.request.target.Target;
import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.components.GlideX;
import com.maxwai.nclientv3.files.GalleryFolder;
import com.maxwai.nclientv3.files.PageFile;

/**
 * Sliding-window concurrent page prefetcher for both Paged and Webtoon reader modes.
 * Shares exact Glide RequestOptions with ZoomFragment and WebtoonAdapter for 100% cache hits
 * and cancels far-away targets immediately when jumping via SeekBar.
 */
public final class ReaderPagePrefetcher {
    private final Context appContext;
    private final GenericGallery gallery;
    @Nullable
    private final GalleryFolder directory;
    private final RequestOptions baseOptions;
    private final SparseArray<Target<Drawable>> activeTargets = new SparseArray<>();

    public ReaderPagePrefetcher(
        @NonNull Context context,
        @NonNull GenericGallery gallery,
        @Nullable GalleryFolder directory
    ) {
        this.appContext = context.getApplicationContext();
        this.gallery = gallery;
        this.directory = directory;
        this.baseOptions = ReaderImageOptions.buildReaderPageOptions(this.appContext, 0);
    }

    public void updateWindow(int currentPage, int lookahead) {
        int total = gallery.getPageCount();
        if (total <= 0) return;
        int windowStart = Math.max(0, currentPage - 1);
        int windowEnd = Math.min(total - 1, currentPage + Math.max(1, lookahead));

        RequestManager manager = GlideX.with(appContext);
        if (manager == null) return;

        for (int i = activeTargets.size() - 1; i >= 0; i--) {
            int pageIdx = activeTargets.keyAt(i);
            if (pageIdx < windowStart || pageIdx > windowEnd) {
                Target<Drawable> stale = activeTargets.valueAt(i);
                activeTargets.removeAt(i);
                if (stale != null) {
                    manager.clear(stale);
                }
            }
        }

        for (int p = currentPage + 1; p <= windowEnd; p++) {
            Priority prio = (p == currentPage + 1) ? Priority.HIGH : Priority.NORMAL;
            enqueuePage(manager, p, prio);
        }
        if (windowStart < currentPage) {
            enqueuePage(manager, windowStart, Priority.LOW);
        }
    }

    private void enqueuePage(@NonNull RequestManager manager, int pageIndex, @NonNull Priority priority) {
        if (activeTargets.get(pageIndex) != null) return;
        RequestBuilder<Drawable> builder = buildLoadRequest(manager, pageIndex);
        if (builder == null) return;
        Target<Drawable> target = builder
            .apply(baseOptions)
            .priority(priority)
            .preload();
        activeTargets.put(pageIndex, target);
    }

    @Nullable
    private RequestBuilder<Drawable> buildLoadRequest(@NonNull RequestManager manager, int pageIndex) {
        if (directory != null) {
            PageFile localFile = directory.getPage(pageIndex + 1);
            if (localFile != null && localFile.exists()) {
                return manager.load(localFile);
            }
        }
        if (gallery instanceof Gallery) {
            Uri pageUrl = ((Gallery) gallery).getPageUrl(pageIndex);
            if (pageUrl != null) {
                return manager.load(pageUrl);
            }
        }
        return null;
    }

    public void clearAll() {
        RequestManager manager = GlideX.with(appContext);
        if (manager != null) {
            for (int i = 0; i < activeTargets.size(); i++) {
                Target<Drawable> target = activeTargets.valueAt(i);
                if (target != null) manager.clear(target);
            }
        }
        activeTargets.clear();
    }
}
