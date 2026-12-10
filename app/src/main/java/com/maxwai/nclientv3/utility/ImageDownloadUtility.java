package com.maxwai.nclientv3.utility;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.widget.ImageView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.RequestManager;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.load.resource.bitmap.Rotate;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.ImageViewTarget;
import com.bumptech.glide.request.target.Target;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.components.GlideX;
import com.maxwai.nclientv3.settings.Global;

import java.io.File;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public class ImageDownloadUtility {

    private static final Map<Gallery, List<Runnable>> imageDownloadQueue = new HashMap<>();

    public static void preloadImage(Context context, Uri url) {
        if (Global.getDownloadPolicy() == Global.DataUsageType.NONE) return;
        RequestManager manager = GlideX.with(context);
        LogUtility.d("Requested url glide: " + url);
        if (manager != null) manager.load(url).preload();
    }

    public static void loadImageOp(Context context, ImageView view, File file, int angle) {
        RequestManager glide = GlideX.with(context);
        if (glide == null) return;
        Drawable logo = Global.getLogo(context.getResources());
        glide.load(file).transform(new Rotate(angle)).error(logo).placeholder(logo).into(view);
        LogUtility.d("Requested file glide: " + file);
    }

    public static void loadImageOp(Context context, ImageView view, Gallery gallery, int page, int angle) {
        loadImageOp(context, view, gallery, page, angle, true);
    }

    public static void downloadPage(Activity activity, ImageView imageView, Gallery gallery, int page, boolean shouldFull) {
        shouldFull = gallery.getHighPage(page).toString().endsWith("gif") || shouldFull;
        loadImageOp(activity, imageView, gallery, page, 0, shouldFull);
    }

    public static void loadImageOp(Context context, ImageView imageView, Gallery gallery, int page, int angle, boolean shouldFull) {
        loadImageOp(context, imageView, gallery, () -> getUrlForGallery(gallery, page, shouldFull), angle, false);
    }

    private static void loadImageOp(Context context, ImageView view, @Nullable Gallery gallery, Supplier<Uri> url, int angle, boolean priority) {
        if (Global.getDownloadPolicy() == Global.DataUsageType.NONE) {
            loadLogo(view);
            return;
        }
        boolean newGallery = false;
        if (!imageDownloadQueue.containsKey(gallery)) {
            imageDownloadQueue.put(gallery, new LinkedList<>());
            newGallery = true;
        }
        //noinspection DataFlowIssue
        imageDownloadQueue.get(gallery).add(() -> {
            LogUtility.d("Requested url glide: " + url.get());
            RequestManager glide = GlideX.with(context);
            if (glide == null) return;
            Drawable logo = Global.getLogo(context.getResources());
            RequestBuilder<Drawable> dra = glide.load(url.get());
            if (angle != 0)
                dra = dra.transform(new Rotate(angle));
            dra.error(logo)
                .addListener(new RequestListener<>() {
                    @Override
                    public boolean onLoadFailed(@Nullable GlideException e, @Nullable Object model, @NonNull Target<Drawable> target, boolean isFirstResource) {
                        // Must drain too. The queue is held back until the first request for a
                        // gallery reports its extension, and a failure never reports one - so
                        // without this a single bad first image leaves every later page of that
                        // gallery queued forever, with nothing to retry or time it out.
                        drainQueue(context, gallery);
                        return false;
                    }

                    @Override
                    public boolean onResourceReady(@NonNull Drawable resource, @NonNull Object model, Target<Drawable> target, @NonNull DataSource dataSource, boolean isFirstResource) {
                        if (gallery != null && !gallery.getGalleryData().getCheckedExt())
                            gallery.getGalleryData().setCheckedExt();
                        drainQueue(context, gallery);
                        return false;
                    }
                })
                .placeholder(logo)
                .into(new ImageViewTarget<Drawable>(view) {
                    @Override
                    protected void setResource(@Nullable Drawable resource) {
                        new Handler(context.getMainLooper()).post(() -> this.view.setImageDrawable(resource));
                    }
                });
        });
        if (newGallery) {
            //noinspection DataFlowIssue
            imageDownloadQueue.get(gallery).remove(0).run();
        } else if (priority) {
            //noinspection DataFlowIssue
            imageDownloadQueue.get(gallery).remove(imageDownloadQueue.get(gallery).size() - 1).run();
        } else if (gallery == null || gallery.getGalleryData().getCheckedExt()) {
            //noinspection DataFlowIssue
            while (!imageDownloadQueue.get(gallery).isEmpty())
                //noinspection DataFlowIssue
                imageDownloadQueue.get(gallery).remove(0).run();
        }
    }

    /**
     * Runs everything waiting on a gallery's first request and then forgets the gallery.
     * <p>
     * Dropping the entry matters twice over: {@code imageDownloadQueue} is static, so a retained
     * key keeps a whole {@link Gallery} alive for the life of the process, and an absent key is
     * also how the next request for that gallery gets to start immediately instead of queueing
     * behind a probe that has already finished.
     */
    private static void drainQueue(Context context, @Nullable Gallery gallery) {
        new Handler(context.getMainLooper()).post(() -> {
            List<Runnable> queue = imageDownloadQueue.get(gallery);
            if (queue == null) return;
            while (!queue.isEmpty()) queue.remove(0).run();
            // Two-argument remove: a drained runnable may have queued fresh work under a new list
            // for this same key, and that must not be dropped along with the old one.
            imageDownloadQueue.remove(gallery, queue);
        });
    }

    private static Uri getUrlForGallery(Gallery gallery, int page, boolean shouldFull) {
        return shouldFull ? gallery.getPageUrl(page) : gallery.getLowPage(page);
    }

    private static void loadLogo(ImageView imageView) {
        imageView.setImageDrawable(Global.getLogo(imageView.getResources()));
    }

    private static Drawable createNeutralPlaceholder(@NonNull Context context) {
        int color = ThemeHelper.resolveColor(context, R.attr.metaSunken, context.getColor(R.color.meta_sunken));
        return new ColorDrawable(color);
    }

    public static void loadImage(Context context, @Nullable Uri url, ImageView imageView) {
        if (context == null || imageView == null) return;
        if (url == null) {
            loadLogo(imageView);
            return;
        }
        boolean isLocal = "file".equalsIgnoreCase(url.getScheme()) || "content".equalsIgnoreCase(url.getScheme());
        if (!isLocal && Global.getDownloadPolicy() == Global.DataUsageType.NONE) {
            loadLogo(imageView);
            return;
        }
        RequestManager glide = GlideX.with(imageView);
        if (glide == null) glide = GlideX.with(context);
        if (glide == null) return;
        Drawable placeholder = createNeutralPlaceholder(context);
        Drawable logo = Global.getLogo(context.getResources());
        RequestBuilder<Drawable> request = glide.load(url)
            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
            .dontAnimate()
            .placeholder(placeholder)
            .error(logo);
        if (imageView.getScaleType() == ImageView.ScaleType.CENTER_CROP) {
            request = request.centerCrop();
        }
        request.into(imageView);
    }

    public static void loadImage(Activity activity, @Nullable Uri url, ImageView imageView) {
        loadImage((Context) activity, url, imageView);
    }

    public static void loadImage(Context context, @Nullable File file, ImageView imageView) {
        if (context == null || imageView == null) return;
        if (file == null || !file.exists()) {
            loadLogo(imageView);
            return;
        }
        RequestManager glide = GlideX.with(imageView);
        if (glide == null) glide = GlideX.with(context);
        if (glide == null) return;
        Drawable placeholder = createNeutralPlaceholder(context);
        Drawable logo = Global.getLogo(context.getResources());
        RequestBuilder<Drawable> request = glide.load(file)
            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
            .dontAnimate()
            .placeholder(placeholder)
            .error(logo);
        if (imageView.getScaleType() == ImageView.ScaleType.CENTER_CROP) {
            request = request.centerCrop();
        }
        request.into(imageView);
    }

    public static void loadImage(Activity activity, @Nullable File file, ImageView imageView) {
        loadImage((Context) activity, file, imageView);
    }

    /**
     * Load Resource using id
     */
    public static void loadImage(@DrawableRes int resource, ImageView imageView) {
        imageView.setImageResource(resource);
    }
}
