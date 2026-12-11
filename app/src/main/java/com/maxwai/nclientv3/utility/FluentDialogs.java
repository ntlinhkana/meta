package com.maxwai.nclientv3.utility;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.maxwai.nclientv3.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared Fluent UI + Monet bottom sheet, confirmation, and color-swatch utilities.
 */
public final class FluentDialogs {
    public static final int[] CURATED_STATUS_SWATCHES = new int[]{
        0xFF3B82F6,
        0xFF22C55E,
        0xFFF59E0B,
        0xFFEC4899,
        0xFF8B5CF6,
        0xFF06B6D4,
        0xFFEF4444
    };

    public interface OnColorPicked {
        void onColorPicked(@ColorInt int color);
    }

    private FluentDialogs() {
    }

    @NonNull
    public static BottomSheetDialog createFluentSheet(@NonNull Context context, @NonNull View contentView) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        dialog.setContentView(contentView);
        dialog.setOnShowListener(d -> {
            FrameLayout bottomSheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bottomSheet != null) {
                bottomSheet.setBackground(new ColorDrawable(Color.TRANSPARENT));
                BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setSkipCollapsed(true);
            }
        });
        final int baseBottom = contentView.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(contentView, (v, insets) -> {
            Insets nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), baseBottom + nav.bottom);
            return insets;
        });
        return dialog;
    }

    public static void showConfirmSheet(
        @NonNull Context context,
        @DrawableRes int iconRes,
        @StringRes int titleRes,
        @Nullable CharSequence message,
        @Nullable CharSequence detailPreview,
        @StringRes int confirmLabelRes,
        boolean destructive,
        @NonNull Runnable onConfirm
    ) {
        View root = LayoutInflater.from(context).inflate(R.layout.sheet_meta_confirm, null);
        BottomSheetDialog dialog = createFluentSheet(context, root);

        View iconHolder = root.findViewById(R.id.sheet_confirm_icon_bg);
        ImageView iconView = root.findViewById(R.id.sheet_confirm_icon);
        TextView titleView = root.findViewById(R.id.sheet_confirm_title);
        TextView messageView = root.findViewById(R.id.sheet_confirm_message);
        View detailCard = root.findViewById(R.id.sheet_confirm_detail_card);
        TextView detailText = root.findViewById(R.id.sheet_confirm_detail_text);
        MaterialButton cancelBtn = root.findViewById(R.id.sheet_confirm_cancel);
        MaterialButton okBtn = root.findViewById(R.id.sheet_confirm_ok);

        int tint = destructive
            ? ThemeHelper.resolveColor(context, R.attr.metaDanger, context.getColor(R.color.meta_danger))
            : ThemeHelper.resolveColor(context, androidx.appcompat.R.attr.colorPrimary, context.getColor(R.color.colorPrimary));
        boolean dark = ThemeHelper.isDarkThemeActive(context);

        if (iconHolder != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(ThemeHelper.dp(context, 12));
            bg.setColor(ColorUtils.setAlphaComponent(tint, dark ? 44 : 28));
            iconHolder.setBackground(bg);
        }
        if (iconView != null) {
            iconView.setImageResource(iconRes != 0 ? iconRes : R.drawable.ic_help);
            iconView.setColorFilter(tint);
        }
        if (titleView != null) {
            titleView.setText(titleRes);
        }
        if (messageView != null) {
            boolean hasMsg = message != null && message.length() > 0;
            messageView.setText(hasMsg ? message : "");
            messageView.setVisibility(hasMsg ? View.VISIBLE : View.GONE);
        }
        if (detailCard != null && detailText != null) {
            boolean hasDetail = detailPreview != null && detailPreview.length() > 0;
            detailCard.setVisibility(hasDetail ? View.VISIBLE : View.GONE);
            if (hasDetail) detailText.setText(detailPreview);
        }
        if (cancelBtn != null) {
            cancelBtn.setOnClickListener(v -> dialog.dismiss());
            FluentMotion.attachPressScale(cancelBtn, 0.96f);
        }
        if (okBtn != null) {
            okBtn.setText(confirmLabelRes);
            if (destructive) {
                okBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(tint));
                okBtn.setTextColor(Color.WHITE);
            }
            okBtn.setOnClickListener(v -> {
                dialog.dismiss();
                onConfirm.run();
            });
            FluentMotion.attachPressScale(okBtn, 0.96f);
        }
        dialog.show();
    }

    public static void populateColorSwatches(
        @NonNull Context context,
        @Nullable LinearLayout container,
        @ColorInt int selectedColor,
        @NonNull OnColorPicked listener
    ) {
        if (container == null) return;
        container.removeAllViews();
        int size = ThemeHelper.dp(context, 34);
        int gap = ThemeHelper.dp(context, 8);
        int ringColor = ThemeHelper.resolveColor(context, R.attr.metaTextPrimary, Color.WHITE);
        int strokePx = Math.max(2, ThemeHelper.dp(context, 2));

        for (int i = 0; i < CURATED_STATUS_SWATCHES.length; i++) {
            final int color = CURATED_STATUS_SWATCHES[i];
            FrameLayout dot = new FrameLayout(context);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            if (i < CURATED_STATUS_SWATCHES.length - 1) lp.setMarginEnd(gap);
            dot.setLayoutParams(lp);
            dot.setClickable(true);
            dot.setFocusable(true);

            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(color);
            if ((color & 0x00FFFFFF) == (selectedColor & 0x00FFFFFF)) {
                circle.setStroke(strokePx, ringColor);
                ImageView check = new ImageView(context);
                FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                    ThemeHelper.dp(context, 16), ThemeHelper.dp(context, 16), Gravity.CENTER);
                check.setLayoutParams(clp);
                check.setImageResource(R.drawable.ic_check);
                check.setColorFilter(Color.WHITE);
                dot.addView(check);
            }
            dot.setBackground(circle);
            FluentMotion.attachPressScale(dot, 0.92f);
            dot.setOnClickListener(v -> {
                listener.onColorPicked(color);
                populateColorSwatches(context, container, color, listener);
            });
            container.addView(dot);
        }
    }

    /**
     * Pure-JVM helper computing up to 4 sensible quick-jump page milestones
     * between min and max inclusive (First, ~1/3, ~2/3 or Mid, Last), deduplicated and sorted.
     */
    @NonNull
    public static List<Integer> computeQuickJumpValues(int min, int max) {
        List<Integer> out = new ArrayList<>(4);
        if (max < min) return out;
        if (max == min) {
            out.add(min);
            return out;
        }
        out.add(min);
        int span = max - min;
        if (span >= 8) {
            int q1 = min + Math.round(span / 3f);
            int q2 = min + Math.round((span * 2f) / 3f);
            if (!out.contains(q1) && q1 < max) out.add(q1);
            if (!out.contains(q2) && q2 < max) out.add(q2);
        } else if (span >= 3) {
            int mid = min + span / 2;
            if (!out.contains(mid) && mid < max) out.add(mid);
        }
        if (!out.contains(max)) out.add(max);
        return out;
    }
}
