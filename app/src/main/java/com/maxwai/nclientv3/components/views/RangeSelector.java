package com.maxwai.nclientv3.components.views;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.async.downloader.DownloadGalleryV2;
import com.maxwai.nclientv3.utility.FluentDialogs;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ThemeHelper;

import java.util.Locale;

public class RangeSelector {
    private final Context context;
    private final Gallery gallery;
    @Nullable
    private final Runnable onQueued;
    private SeekBar s1, s2;
    private TextView summaryView;
    private TextView badgeView;

    public RangeSelector(@NonNull Context context, Gallery gallery) {
        this(context, gallery, null);
    }

    public RangeSelector(@NonNull Context context, Gallery gallery, @Nullable Runnable onQueued) {
        this.context = context;
        this.gallery = gallery;
        this.onQueued = onQueued;
    }

    public void show() {
        int totalPages = Math.max(1, gallery.getPageCount());
        View v = LayoutInflater.from(context).inflate(R.layout.range_selector, null);
        BottomSheetDialog dialog = FluentDialogs.createFluentSheet(context, v);

        summaryView = v.findViewById(R.id.range_summary);
        badgeView = v.findViewById(R.id.range_badge);
        int accent = ThemeHelper.resolveColor(context,
            androidx.appcompat.R.attr.colorPrimary, context.getColor(R.color.colorPrimary));
        boolean dark = ThemeHelper.isDarkThemeActive(context);
        if (badgeView != null) {
            GradientDrawable pill = new GradientDrawable();
            pill.setShape(GradientDrawable.RECTANGLE);
            pill.setCornerRadius(ThemeHelper.dp(context, 14));
            pill.setColor(ColorUtils.setAlphaComponent(accent, dark ? 44 : 26));
            pill.setStroke(Math.max(1, ThemeHelper.dp(context, 1)),
                ColorUtils.setAlphaComponent(accent, dark ? 115 : 85));
            badgeView.setBackground(pill);
            badgeView.setTextColor(accent);
        }

        LinearLayout l1 = v.findViewById(R.id.layout1);
        LinearLayout l2 = v.findViewById(R.id.layout2);
        applyLogic(l1, true, totalPages);
        applyLogic(l2, false, totalPages);
        updateSummary(totalPages);

        TextView preset10 = v.findViewById(R.id.preset_first_10);
        TextView presetHalf = v.findViewById(R.id.preset_half);
        TextView presetAll = v.findViewById(R.id.preset_all);
        if (preset10 != null) {
            FluentMotion.attachPressScale(preset10, 0.95f);
            preset10.setOnClickListener(btn -> {
                s1.setProgress(0);
                s2.setProgress(Math.min(totalPages - 1, 9));
            });
        }
        if (presetHalf != null) {
            FluentMotion.attachPressScale(presetHalf, 0.95f);
            presetHalf.setOnClickListener(btn -> {
                s1.setProgress(0);
                s2.setProgress(Math.max(0, (totalPages / 2) - 1));
            });
        }
        if (presetAll != null) {
            presetAll.setText(context.getString(R.string.meta_sheet_preset_all, totalPages));
            FluentMotion.attachPressScale(presetAll, 0.95f);
            presetAll.setOnClickListener(btn -> {
                s1.setProgress(0);
                s2.setProgress(totalPages - 1);
            });
        }

        MaterialButton cancelBtn = v.findViewById(R.id.range_cancel);
        MaterialButton confirmBtn = v.findViewById(R.id.range_confirm);
        if (cancelBtn != null) {
            FluentMotion.attachPressScale(cancelBtn, 0.96f);
            cancelBtn.setOnClickListener(btn -> dialog.dismiss());
        }
        if (confirmBtn != null) {
            FluentMotion.attachPressScale(confirmBtn, 0.96f);
            confirmBtn.setOnClickListener(btn -> {
                if (s1.getProgress() <= s2.getProgress()) {
                    DownloadGalleryV2.downloadRange(context, gallery, s1.getProgress(), s2.getProgress());
                    if (onQueued != null) onQueued.run();
                    dialog.dismiss();
                } else {
                    Toast.makeText(context, R.string.invalid_range_selected, Toast.LENGTH_SHORT).show();
                }
            });
        }

        dialog.setCancelable(true);
        dialog.show();
    }

    private void updateSummary(int totalPages) {
        if (s1 == null || s2 == null) return;
        int start = s1.getProgress() + 1;
        int end = s2.getProgress() + 1;
        int selected = Math.max(0, end - start + 1);
        if (summaryView != null) {
            summaryView.setText(context.getString(R.string.meta_sheet_range_summary, selected, totalPages));
        }
        if (badgeView != null) {
            badgeView.setText(String.format(Locale.US, "P.%d–%d", start, end));
        }
    }

    private void applyLogic(LinearLayout layout, boolean start, int totalPages) {
        ImageButton prev = layout.findViewById(R.id.prev);
        ImageButton next = layout.findViewById(R.id.next);
        TextView pages = layout.findViewById(R.id.pages);
        SeekBar seekBar = layout.findViewById(R.id.seekBar);
        FluentMotion.attachPressScale(prev, 0.92f);
        FluentMotion.attachPressScale(next, 0.92f);
        prev.setOnClickListener(v -> seekBar.setProgress(Math.max(0, seekBar.getProgress() - 1)));
        next.setOnClickListener(v -> seekBar.setProgress(Math.min(totalPages - 1, seekBar.getProgress() + 1)));
        seekBar.setMax(totalPages - 1);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                pages.setText(context.getString(R.string.page_format, progress + 1, totalPages));
                if (start && s2 != null && progress > s2.getProgress()) {
                    s2.setProgress(progress);
                } else if (!start && s1 != null && progress < s1.getProgress()) {
                    s1.setProgress(progress);
                }
                updateSummary(totalPages);
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
            }
        });
        if (start) {
            s1 = seekBar;
            seekBar.setProgress(0);
            pages.setText(context.getString(R.string.page_format, 1, totalPages));
        } else {
            s2 = seekBar;
            seekBar.setProgress(totalPages - 1);
            pages.setText(context.getString(R.string.page_format, totalPages, totalPages));
        }
    }
}
