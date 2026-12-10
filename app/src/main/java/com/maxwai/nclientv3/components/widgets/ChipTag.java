package com.maxwai.nclientv3.components.widgets;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.drawable.DrawableCompat;

import com.google.android.material.chip.Chip;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.utility.ThemeHelper;

public class ChipTag extends Chip {
    private Tag tag;
    private boolean canBeAvoided = true;

    public ChipTag(Context context) {
        super(context);
    }

    public ChipTag(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public ChipTag(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void init(Tag t, boolean close, boolean canBeAvoided) {
        setTag(t);
        setCloseIconVisible(close);
        setCanBeAvoided(canBeAvoided);
    }

    private void setCanBeAvoided(boolean canBeAvoided) {
        this.canBeAvoided = canBeAvoided;
    }

    @Override
    public Tag getTag() {
        return tag;
    }

    private void setTag(Tag tag) {
        this.tag = tag;
        setText(tag.getName());
        loadStatusIcon();
    }

    public void changeStatus(TagStatus status) {
        tag.setStatus(status);
        loadStatusIcon();
    }

    public void updateStatus() {
        switch (tag.getStatus()) {
            case DEFAULT:
                changeStatus(TagStatus.ACCEPTED);
                break;
            case ACCEPTED:
                changeStatus(canBeAvoided ? TagStatus.AVOIDED : TagStatus.DEFAULT);
                break;
            case AVOIDED:
                changeStatus(TagStatus.DEFAULT);
                break;
        }
    }

    private void loadStatusIcon() {
        Context ctx = getContext();
        TagStatus status = tag.getStatus();
        boolean dark = ThemeHelper.isDarkThemeActive(ctx);
        int accent = ThemeHelper.resolveColor(ctx, androidx.appcompat.R.attr.colorPrimary,
            ctx.getColor(R.color.colorPrimary));
        int danger = ThemeHelper.resolveColor(ctx, R.attr.metaDanger, ctx.getColor(R.color.meta_danger));
        int dangerSoft = ThemeHelper.resolveColor(ctx, R.attr.metaDangerSoft, ctx.getColor(R.color.meta_danger_soft));
        int sunken = ThemeHelper.resolveColor(ctx, R.attr.metaSunken, ctx.getColor(R.color.meta_sunken));
        int border = ThemeHelper.resolveColor(ctx, R.attr.metaBorder, ctx.getColor(R.color.meta_border));
        int textSec = ThemeHelper.resolveColor(ctx, R.attr.metaTextSecondary, ctx.getColor(R.color.meta_text_secondary));

        setChipStrokeWidth(ThemeHelper.dp(ctx, 1));
        setChipCornerRadius(ThemeHelper.dp(ctx, 9));

        int iconRes;
        int iconColor;
        if (status == TagStatus.ACCEPTED) {
            iconRes = R.drawable.ic_check;
            iconColor = accent;
            setChipBackgroundColor(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, dark ? 46 : 32)));
            setChipStrokeColor(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, dark ? 130 : 102)));
            setTextColor(accent);
            setPaintFlags(getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
            setChipIconVisible(true);
        } else if (status == TagStatus.AVOIDED) {
            iconRes = R.drawable.ic_close;
            iconColor = danger;
            setChipBackgroundColor(ColorStateList.valueOf(dangerSoft));
            setChipStrokeColor(ColorStateList.valueOf(ColorUtils.setAlphaComponent(danger, dark ? 140 : 110)));
            setTextColor(danger);
            setPaintFlags(getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
            setChipIconVisible(true);
        } else {
            iconRes = R.drawable.ic_void;
            iconColor = textSec;
            setChipBackgroundColor(ColorStateList.valueOf(sunken));
            setChipStrokeColor(ColorStateList.valueOf(border));
            setTextColor(textSec);
            setPaintFlags(getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
            setChipIconVisible(false);
        }

        if (status != TagStatus.DEFAULT) {
            Drawable drawable = ContextCompat.getDrawable(ctx, iconRes);
            if (drawable != null) {
                Drawable wrapped = DrawableCompat.wrap(drawable.mutate());
                DrawableCompat.setTint(wrapped, iconColor);
                setChipIcon(wrapped);
            } else {
                setChipIconResource(iconRes);
            }
        }
        setCloseIconTint(ColorStateList.valueOf(iconColor));
    }
}
