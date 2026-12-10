package com.maxwai.nclientv3.utility;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.widget.ImageView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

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
        if (Global.getDownloadPolicy() == Global.DataUsageType.NONE || url == null) return;
        RequestManager manager = GlideX.with(context);
        LogUtility.d("Requested url glide: " + url);
        if (manager != null) {
            manager.load(url)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .preload();
        }
    }

    public static void preloadPreview(@Nullable Context context, @Nullable Uri url) {
        if (context == null || url == null) return;
        if (Global.getDownloadPolicy() == Global.DataUsageType.NONE) return;
        RequestManager manager = GlideX.with(context.getApplicationContext());
        if (manager != null) {
            manager.load(url)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .centerCrop()
                .preload();
        }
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
        if (activity == null || imageView == null || gallery == null) return;
        if (Global.getDownloadPolicy() == Global.DataUsageType.NONE) {
            loadLogo(imageView);
            return;
        }
        boolean useFull = gallery.getHighPage(page).toString().endsWith("gif") || shouldFull;
        Uri url = getUrlForGallery(gallery, page, useFull);
        loadImage((Context) activity, url, imageView);
    }

    public static void loadImageOp(Context context, ImageView imageView, Gallery gallery, int page, int angle, boolean shouldFull) {
        if (context == null || imageView == null || gallery == null) return;
        if (Global.getDownloadPolicy() == Global.DataUsageType.NONE) {
            loadLogo(imageView);
            return;
        }
        RequestManager glide = GlideX.with(imageView);
        if (glide == null) glide = GlideX.with(context);
        if (glide == null) return;
        Uri url = getUrlForGallery(gallery, page, shouldFull);
        Drawable placeholder = createNeutralPlaceholder(context);
        Drawable logo = Global.getLogo(context.getResources());
        RequestBuilder<Drawable> request = glide.load(url)
            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
            .dontAnimate()
            .placeholder(placeholder)
            .error(logo);
        if (angle != 0) {
            request = request.transform(new Rotate(angle));
        }
        request.into(imageView);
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
            imageDownloadQueue.get(gallery).remove(0).run();
        } else if (priority) {
            imageDownloadQueue.get(gallery).remove(imageDownloadQueue.get(gallery).size() - 1).run();
        } else if (gallery == null || gallery.getGalleryData().getCheckedExt()) {
            while (!imageDownloadQueue.get(gallery).isEmpty())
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
        if (imageView.getScaleType() == ImageView.ScaleType.FIT_CENTER) {
            request = request.fitCenter();
        } else if (imageView.getScaleType() == ImageView.ScaleType.CENTER_CROP) {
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
        if (imageView.getScaleType() == ImageView.ScaleType.FIT_CENTER) {
            request = request.fitCenter();
        } else if (imageView.getScaleType() == ImageView.ScaleType.CENTER_CROP) {
            request = request.centerCrop();
        }
        request.into(imageView);
    }

    public static void loadImage(Activity activity, @Nullable File file, ImageView imageView) {
        loadImage((Context) activity, file, imageView);
    }

    /**
     * Loads a circular user avatar via Glide (.circleCrop()) with a Monet-tinted initial monogram
     * fallback. Loads under both FULL and THUMBNAIL policies (only skipped on NONE).
     */
    public static void loadAvatar(
        @Nullable Context context,
        @Nullable Uri url,
        @Nullable String username,
        @Nullable ImageView imageView
    ) {
        if (context == null || imageView == null) return;
        Drawable monogram = createMonogramDrawable(context, username);
        if (url == null || Global.getDownloadPolicy() == Global.DataUsageType.NONE) {
            imageView.setImageDrawable(monogram);
            return;
        }
        RequestManager glide = GlideX.with(imageView);
        if (glide == null) glide = GlideX.with(context);
        if (glide == null) {
            imageView.setImageDrawable(monogram);
            return;
        }
        glide.load(url)
            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
            .circleCrop()
            .dontAnimate()
            .placeholder(monogram)
            .error(monogram)
            .into(imageView);
    }

    @NonNull
    public static Drawable createMonogramDrawable(@NonNull Context context, @Nullable String username) {
        String initial = "?";
        if (username != null) {
            String trimmed = username.trim();
            if (!trimmed.isEmpty()) {
                initial = trimmed.substring(0, 1).toUpperCase(java.util.Locale.US);
            }
        }
        int accent = ThemeHelper.resolveColor(context,
            androidx.appcompat.R.attr.colorPrimary, context.getColor(R.color.colorPrimary));
        boolean dark = ThemeHelper.isDarkThemeActive(context);
        int bgColor = ColorUtils.setAlphaComponent(accent, dark ? 52 : 34);
        int borderColor = ColorUtils.setAlphaComponent(accent, dark ? 115 : 85);
        int textColor = accent;
        final String letter = initial;

        return new Drawable() {
            private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

            {
                bgPaint.setColor(bgColor);
                bgPaint.setStyle(Paint.Style.FILL);
                borderPaint.setColor(borderColor);
                borderPaint.setStyle(Paint.Style.STROKE);
                borderPaint.setStrokeWidth(Math.max(1f, context.getResources().getDisplayMetrics().density));
                textPaint.setColor(textColor);
                textPaint.setTypeface(Typeface.DEFAULT_BOLD);
                textPaint.setTextAlign(Paint.Align.CENTER);
            }

            @Override
            public void draw(@NonNull Canvas canvas) {
                Rect b = getBounds();
                if (b.isEmpty()) return;
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float r = Math.min(b.width(), b.height()) / 2f;
                canvas.drawCircle(cx, cy, r, bgPaint);
                canvas.drawCircle(cx, cy, Math.max(0f, r - borderPaint.getStrokeWidth() / 2f), borderPaint);
                textPaint.setTextSize(r * 0.92f);
                Paint.FontMetrics fm = textPaint.getFontMetrics();
                float baseline = cy - (fm.ascent + fm.descent) / 2f;
                canvas.drawText(letter, cx, baseline, textPaint);
            }

            @Override
            public void setAlpha(int alpha) {
                bgPaint.setAlpha(alpha);
                borderPaint.setAlpha(alpha);
                textPaint.setAlpha(alpha);
            }

            @Override
            public void setColorFilter(@Nullable ColorFilter colorFilter) {
                textPaint.setColorFilter(colorFilter);
            }

            @Override
            @SuppressWarnings("deprecation")
            public int getOpacity() {
                return PixelFormat.TRANSLUCENT;
            }
        };
    }

    /**
     * Load Resource using id
     */
    public static void loadImage(@DrawableRes int resource, ImageView imageView) {
        imageView.setImageResource(resource);
    }
}
