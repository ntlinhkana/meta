package com.maxwai.nclientv3.settings;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.utility.FluentDialogs;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ThemeHelper;

import java.util.List;
import java.util.Locale;

public class DefaultDialogs {
    public static void pageChangerDialog(final Builder builder) {
        final Context context = builder.context;
        final int minVal = builder.min;
        final int maxVal = Math.max(minVal, builder.max);
        final int initialVal = Math.max(minVal, Math.min(maxVal, builder.actual));

        View v = LayoutInflater.from(context).inflate(R.layout.page_changer, null);
        BottomSheetDialog dialog = FluentDialogs.createFluentSheet(context, v);

        TextView titleView = v.findViewById(R.id.sheet_title);
        TextView subtitleView = v.findViewById(R.id.sheet_subtitle);
        final TextView badgeView = v.findViewById(R.id.page);
        final SeekBar seekBar = v.findViewById(R.id.seekBar);
        final EditText actualPage = v.findViewById(R.id.edit_page);
        final View prevBtn = v.findViewById(R.id.prev);
        final View nextBtn = v.findViewById(R.id.next);
        final LinearLayout quickRow = v.findViewById(R.id.quick_jump_row);
        final MaterialButton neutralBtn = v.findViewById(R.id.btn_neutral);
        final MaterialButton cancelBtn = v.findViewById(R.id.btn_cancel);
        final MaterialButton confirmBtn = v.findViewById(R.id.btn_confirm);

        if (builder.title != 0 && titleView != null) {
            titleView.setText(builder.title);
        }
        if (subtitleView != null) {
            subtitleView.setText(String.format(Locale.US, "%d – %d", minVal, maxVal));
        }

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

        if (Global.useRtl()) seekBar.setRotationY(180);
        seekBar.setMax(Math.max(0, maxVal - minVal));

        final boolean[] programmatic = {false};

        Runnable syncBadge = () -> {
            int cur = seekBar.getProgress() + minVal;
            if (badgeView != null) {
                badgeView.setText(String.format(Locale.US, "%d / %d", cur, maxVal));
            }
            if (prevBtn != null) {
                boolean canDec = cur > minVal;
                prevBtn.setEnabled(canDec);
                prevBtn.setAlpha(canDec ? 1f : 0.35f);
            }
            if (nextBtn != null) {
                boolean canInc = cur < maxVal;
                nextBtn.setEnabled(canInc);
                nextBtn.setAlpha(canInc ? 1f : 0.35f);
            }
        };

        java.util.function.IntConsumer applyValue = value -> {
            int clamped = Math.max(minVal, Math.min(maxVal, value));
            programmatic[0] = true;
            seekBar.setProgress(clamped - minVal);
            actualPage.setText(String.format(Locale.US, "%d", clamped));
            actualPage.setSelection(actualPage.getText().length());
            programmatic[0] = false;
            syncBadge.run();
        };

        if (prevBtn != null) {
            FluentMotion.attachPressScale(prevBtn, 0.92f);
            prevBtn.setOnClickListener(v12 -> applyValue.accept(seekBar.getProgress() + minVal - 1));
        }
        if (nextBtn != null) {
            FluentMotion.attachPressScale(nextBtn, 0.92f);
            nextBtn.setOnClickListener(v1 -> applyValue.accept(seekBar.getProgress() + minVal + 1));
        }

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) {
                    programmatic[0] = true;
                    actualPage.setText(String.format(Locale.US, "%d", progress + minVal));
                    actualPage.setSelection(actualPage.getText().length());
                    programmatic[0] = false;
                }
                syncBadge.run();
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
            }
        });

        int maxDigits = Math.max(1, Integer.toString(maxVal).length());
        actualPage.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxDigits)});
        actualPage.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (programmatic[0]) return;
                int x;
                try {
                    x = Integer.parseInt(s.toString());
                } catch (NumberFormatException e) {
                    x = minVal;
                }
                int clamped = Math.max(minVal, Math.min(maxVal, x));
                seekBar.setProgress(clamped - minVal);
                syncBadge.run();
            }
        });

        Runnable submit = () -> {
            int chosen = seekBar.getProgress() + minVal;
            dialog.dismiss();
            if (builder.dialogs != null) {
                builder.dialogs.positive(chosen);
            }
        };

        actualPage.setOnEditorActionListener((tv, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit.run();
                return true;
            }
            return false;
        });

        if (quickRow != null) {
            List<Integer> jumps = FluentDialogs.computeQuickJumpValues(minVal, maxVal);
            if (jumps.size() >= 2) {
                quickRow.setVisibility(View.VISIBLE);
                int surface = ThemeHelper.resolveColor(context, R.attr.metaSunken, context.getColor(R.color.meta_sunken));
                int border = ThemeHelper.resolveColor(context, R.attr.metaBorderStrong, context.getColor(R.color.meta_border_strong));
                int textSec = ThemeHelper.resolveColor(context, R.attr.metaTextSecondary, context.getColor(R.color.meta_text_secondary));
                int h = ThemeHelper.dp(context, 34);
                int gap = ThemeHelper.dp(context, 6);
                for (int i = 0; i < jumps.size(); i++) {
                    final int target = jumps.get(i);
                    TextView chip = new TextView(context);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, h, 1f);
                    if (i < jumps.size() - 1) lp.setMarginEnd(gap);
                    chip.setLayoutParams(lp);
                    chip.setGravity(Gravity.CENTER);
                    chip.setSingleLine(true);
                    chip.setTextSize(12f);
                    chip.setTypeface(null, Typeface.BOLD);
                    chip.setTextColor(textSec);
                    if (target == minVal) {
                        chip.setText(String.format(Locale.US, "%s (%d)", context.getString(R.string.meta_sheet_first_short), target));
                    } else if (target == maxVal) {
                        chip.setText(String.format(Locale.US, "%s (%d)", context.getString(R.string.meta_sheet_last_short), target));
                    } else {
                        chip.setText(String.valueOf(target));
                    }
                    GradientDrawable bg = new GradientDrawable();
                    bg.setShape(GradientDrawable.RECTANGLE);
                    bg.setCornerRadius(ThemeHelper.dp(context, 9));
                    bg.setColor(surface);
                    bg.setStroke(Math.max(1, ThemeHelper.dp(context, 1)), border);
                    chip.setBackground(bg);
                    chip.setClickable(true);
                    chip.setFocusable(true);
                    FluentMotion.attachPressScale(chip, 0.95f);
                    chip.setOnClickListener(c -> applyValue.accept(target));
                    quickRow.addView(chip);
                }
            } else {
                quickRow.setVisibility(View.GONE);
            }
        }

        if (confirmBtn != null) {
            if (builder.yesbtn != 0) confirmBtn.setText(builder.yesbtn);
            FluentMotion.attachPressScale(confirmBtn, 0.96f);
            confirmBtn.setOnClickListener(b -> submit.run());
        }
        if (cancelBtn != null) {
            if (builder.nobtn != 0) cancelBtn.setText(builder.nobtn);
            FluentMotion.attachPressScale(cancelBtn, 0.96f);
            cancelBtn.setOnClickListener(b -> {
                dialog.dismiss();
                if (builder.dialogs != null) builder.dialogs.negative();
            });
        }
        if (neutralBtn != null) {
            if (builder.maybebtn != 0) {
                neutralBtn.setVisibility(View.VISIBLE);
                neutralBtn.setText(builder.maybebtn);
                neutralBtn.setOnClickListener(b -> {
                    dialog.dismiss();
                    if (builder.dialogs != null) builder.dialogs.neutral();
                });
            } else {
                neutralBtn.setVisibility(View.GONE);
            }
        }

        applyValue.accept(initialVal);
        dialog.setCancelable(true);
        dialog.show();
    }

    public interface DialogResults {
        void positive(int actual);

        void negative();

        void neutral();
    }

    public static class CustomDialogResults implements DialogResults {
        @Override
        public void positive(int actual) {
        }

        @Override
        public void negative() {
        }

        @Override
        public void neutral() {
        }
    }

    @SuppressWarnings("UnusedReturnValue")
    public static class Builder {
        private final Context context;
        DialogResults dialogs;
        private @StringRes
        int title, yesbtn, nobtn, maybebtn;
        private @DrawableRes
        int drawable;
        private int max, actual, min;

        public Builder(Context context) {
            this.context = context;
            title = drawable = 0;
            yesbtn = R.string.ok;
            nobtn = R.string.cancel;
            maybebtn = 0;
            max = actual = 1;
            min = 0;
            dialogs = null;
        }

        public Builder setMin(int min) {
            this.min = min;
            return this;
        }

        public Builder setTitle(int title) {
            this.title = title;
            return this;
        }

        public Builder setYesbtn(int yesbtn) {
            this.yesbtn = yesbtn;
            return this;
        }

        public Builder setNobtn(int nobtn) {
            this.nobtn = nobtn;
            return this;
        }

        public Builder setDrawable(int drawable) {
            this.drawable = drawable;
            return this;
        }

        public Builder setMax(int max) {
            this.max = max;
            return this;
        }

        public Builder setMaybebtn(int maybebtn) {
            this.maybebtn = maybebtn;
            return this;
        }

        public Builder setActual(int actual) {
            this.actual = actual;
            return this;
        }

        public Builder setDialogs(DialogResults dialogs) {
            this.dialogs = dialogs;
            return this;
        }
    }
}
