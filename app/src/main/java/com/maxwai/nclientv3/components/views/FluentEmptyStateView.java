package com.maxwai.nclientv3.components.views;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.graphics.ColorUtils;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;

import com.google.android.material.button.MaterialButton;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ThemeHelper;

public class FluentEmptyStateView extends FrameLayout {
    private static final FastOutSlowInInterpolator EASE = new FastOutSlowInInterpolator();

    private View iconContainer;
    private ImageView iconView;
    private TextView titleView;
    private TextView subtitleView;
    private View actionsRow;
    private MaterialButton primaryBtn;
    private MaterialButton secondaryBtn;

    public FluentEmptyStateView(@NonNull Context context) {
        super(context);
        init(context);
    }

    public FluentEmptyStateView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public FluentEmptyStateView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(@NonNull Context context) {
        LayoutInflater.from(context).inflate(R.layout.view_meta_empty_state, this, true);
        iconContainer = findViewById(R.id.meta_empty_icon_container);
        iconView = findViewById(R.id.meta_empty_icon);
        titleView = findViewById(R.id.meta_empty_title);
        subtitleView = findViewById(R.id.meta_empty_subtitle);
        actionsRow = findViewById(R.id.meta_empty_actions);
        primaryBtn = findViewById(R.id.meta_empty_primary_btn);
        secondaryBtn = findViewById(R.id.meta_empty_secondary_btn);

        int accent = ThemeHelper.resolveColor(context,
            androidx.appcompat.R.attr.colorPrimary, context.getColor(R.color.colorPrimary));
        boolean dark = ThemeHelper.isDarkThemeActive(context);
        if (iconContainer != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(ThemeHelper.dp(context, 15));
            bg.setColor(ColorUtils.setAlphaComponent(accent, dark ? 44 : 28));
            iconContainer.setBackground(bg);
        }
        if (iconView != null) {
            iconView.setColorFilter(accent);
        }
    }

    public void configure(
        @DrawableRes int iconRes,
        @StringRes int titleRes,
        @StringRes int subtitleRes,
        @StringRes int primaryLabelRes,
        @Nullable OnClickListener primaryClick
    ) {
        configure(
            iconRes,
            getContext().getString(titleRes),
            getContext().getString(subtitleRes),
            primaryLabelRes != 0 ? getContext().getString(primaryLabelRes) : null,
            primaryClick,
            null,
            null
        );
    }

    public void configure(
        @DrawableRes int iconRes,
        @NonNull CharSequence title,
        @Nullable CharSequence subtitle,
        @Nullable CharSequence primaryLabel,
        @Nullable OnClickListener primaryClick,
        @Nullable CharSequence secondaryLabel,
        @Nullable OnClickListener secondaryClick
    ) {
        if (iconView != null && iconRes != 0) {
            iconView.setImageResource(iconRes);
        }
        if (titleView != null) {
            titleView.setText(title);
        }
        if (subtitleView != null) {
            boolean hasSub = subtitle != null && subtitle.length() > 0;
            subtitleView.setText(hasSub ? subtitle : "");
            subtitleView.setVisibility(hasSub ? VISIBLE : GONE);
        }
        boolean hasPrimary = primaryLabel != null && primaryLabel.length() > 0 && primaryClick != null;
        boolean hasSecondary = secondaryLabel != null && secondaryLabel.length() > 0 && secondaryClick != null;
        if (primaryBtn != null) {
            primaryBtn.setVisibility(hasPrimary ? VISIBLE : GONE);
            if (hasPrimary) {
                primaryBtn.setText(primaryLabel);
                primaryBtn.setOnClickListener(primaryClick);
                FluentMotion.attachPressScale(primaryBtn, 0.96f);
            } else {
                primaryBtn.setOnClickListener(null);
            }
        }
        if (secondaryBtn != null) {
            secondaryBtn.setVisibility(hasSecondary ? VISIBLE : GONE);
            if (hasSecondary) {
                secondaryBtn.setText(secondaryLabel);
                secondaryBtn.setOnClickListener(secondaryClick);
                FluentMotion.attachPressScale(secondaryBtn, 0.96f);
            } else {
                secondaryBtn.setOnClickListener(null);
            }
        }
        if (actionsRow != null) {
            actionsRow.setVisibility((hasPrimary || hasSecondary) ? VISIBLE : GONE);
        }
    }

    public void setVisibleAnimated(boolean show) {
        animate().cancel();
        if (!FluentMotion.animatorsEnabled()) {
            setAlpha(show ? 1f : 0f);
            setVisibility(show ? VISIBLE : GONE);
            return;
        }
        if (show) {
            if (getVisibility() != VISIBLE) {
                setAlpha(0f);
                setTranslationY(ThemeHelper.dp(getContext(), 8));
                setVisibility(VISIBLE);
            }
            animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(190L)
                .setInterpolator(EASE)
                .start();
        } else {
            if (getVisibility() != VISIBLE) return;
            animate()
                .alpha(0f)
                .setDuration(130L)
                .setInterpolator(EASE)
                .withEndAction(() -> setVisibility(GONE))
                .start();
        }
    }
}
