package com.maxwai.nclientv3.utility;

import android.content.Context;
import android.util.DisplayMetrics;

import androidx.annotation.NonNull;

import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy;
import com.bumptech.glide.load.resource.bitmap.Rotate;
import com.bumptech.glide.request.RequestOptions;

/**
 * Unified Glide RequestOptions shared identically between ReaderPagePrefetcher,
 * ZoomFragment, and WebtoonAdapter so every preloaded page hits memory and disk cache.
 */
public final class ReaderImageOptions {
    private static final int MIN_DECODE_CAP = 2048;
    private static final int MAX_DECODE_CAP = 4096;

    private ReaderImageOptions() {
    }

    public static int computeSafeMaxDimension(@NonNull Context context) {
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        int longest = Math.max(dm.widthPixels, dm.heightPixels);
        int target = longest * 2;
        return Math.max(MIN_DECODE_CAP, Math.min(MAX_DECODE_CAP, target));
    }

    @NonNull
    public static RequestOptions buildReaderPageOptions(@NonNull Context context, int rotationDegrees) {
        int maxDim = computeSafeMaxDimension(context);
        RequestOptions opts = new RequestOptions()
            .diskCacheStrategy(DiskCacheStrategy.ALL)
            .downsample(DownsampleStrategy.AT_MOST)
            .override(maxDim, maxDim)
            .fitCenter();
        int normalized = ((rotationDegrees % 360) + 360) % 360;
        if (normalized != 0) {
            opts = opts.transform(new Rotate(normalized));
        }
        return opts;
    }
}
