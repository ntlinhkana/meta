package com.maxwai.nclientv3.components.views;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatEditText;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.cardview.widget.CardView;
import androidx.core.graphics.ColorUtils;

import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.settings.DefaultDialogs;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ThemeHelper;

import java.util.Locale;

public class PageSwitcher extends CardView {

    private AppCompatImageButton first, prev, next, last;
    private AppCompatEditText text;
    @Nullable
    private PageChanger changer;
    @Nullable
    private Runnable onVisibilityChangedListener;
    private int totalPage;
    private int actualPage;

    public PageSwitcher(@NonNull Context context) {
        super(context);
        init(context);
    }

    public PageSwitcher(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
        syncPages(0, 0);
    }

    public PageSwitcher(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    public static boolean shouldShow(int totalPage, boolean infiniteScroll) {
        return totalPage > 1 && !infiniteScroll;
    }

    public void setChanger(@Nullable PageChanger changer) {
        this.changer = changer;
    }

    public void setOnVisibilityChangedListener(@Nullable Runnable listener) {
        this.onVisibilityChangedListener = listener;
    }

    @Override
    public void setVisibility(int visibility) {
        int previous = getVisibility();
        super.setVisibility(visibility);
        if (previous != visibility && onVisibilityChangedListener != null) {
            onVisibilityChangedListener.run();
        }
    }

    public void syncPages(int totalPage, int actualPage) {
        int clampedTotal = Math.max(0, totalPage);
        int clampedActual = clampedTotal <= 0 ? 0 : Math.min(clampedTotal, Math.max(actualPage, 1));
        this.totalPage = clampedTotal;
        this.actualPage = clampedActual;
        updateViews();
    }

    public void setPages(int totalPage, int actualPage) {
        int clampedTotal = Math.max(0, totalPage);
        int clampedActual = clampedTotal <= 0 ? 0 : Math.min(clampedTotal, Math.max(actualPage, 1));
        int previousActual = this.actualPage;
        boolean pageChanged = previousActual != clampedActual;
        if (this.totalPage == clampedTotal && !pageChanged) return;
        this.totalPage = clampedTotal;
        this.actualPage = clampedActual;
        updateViews();
        if (previousActual > 0 && pageChanged && changer != null) {
            changer.pageChanged();
        }
    }

    public void setTotalPage(int totalPage) {
        setPages(totalPage, actualPage);
    }

    private void updateViews() {
        Runnable apply = () -> {
            setVisibility(totalPage <= 1 ? View.GONE : View.VISIBLE);
            boolean canPrev = actualPage > 1;
            boolean canNext = actualPage < totalPage;
            applyButtonState(first, canPrev);
            applyButtonState(prev, canPrev);
            applyButtonState(next, canNext);
            applyButtonState(last, canNext);
            text.setText(String.format(Locale.US, "%d / %d", actualPage, totalPage));
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply.run();
        } else if (getContext() instanceof Activity) {
            ((Activity) getContext()).runOnUiThread(apply);
        } else {
            post(apply);
        }
    }

    private static void applyButtonState(@Nullable AppCompatImageButton btn, boolean enabled) {
        if (btn == null) return;
        btn.setEnabled(enabled);
        btn.setAlpha(enabled ? 1f : 0.32f);
    }

    private void init(@NonNull Context context) {
        setCardElevation(0f);
        setCardBackgroundColor(Color.TRANSPARENT);
        LinearLayout master = LayoutInflater.from(context).inflate(R.layout.page_switcher, this, true).findViewById(R.id.master_layout);
        first = master.findViewById(R.id.first);
        prev = master.findViewById(R.id.prev);
        next = master.findViewById(R.id.next);
        last = master.findViewById(R.id.last);
        text = master.findViewById(R.id.page_index);
        styleCenterPill(context);
        addViewListeners();
    }

    private void styleCenterPill(@NonNull Context context) {
        if (text == null) return;
        int accent = ThemeHelper.resolveColor(context,
            androidx.appcompat.R.attr.colorPrimary, context.getColor(R.color.colorPrimary));
        boolean dark = ThemeHelper.isDarkThemeActive(context);
        GradientDrawable pill = new GradientDrawable();
        pill.setShape(GradientDrawable.RECTANGLE);
        pill.setCornerRadius(ThemeHelper.dp(context, 10));
        pill.setColor(ColorUtils.setAlphaComponent(accent, dark ? 40 : 24));
        pill.setStroke(Math.max(1, ThemeHelper.dp(context, 1)), ColorUtils.setAlphaComponent(accent, dark ? 110 : 80));
        text.setBackground(pill);
        text.setTextColor(accent);
    }

    private void addViewListeners() {
        if (first != null) {
            FluentMotion.attachPressScale(first, 0.92f);
            first.setOnClickListener(v -> {
                if (actualPage > 1) setActualPage(1);
            });
        }
        FluentMotion.attachPressScale(prev, 0.92f);
        prev.setOnClickListener(v -> {
            if (changer != null) changer.onPrevClicked(this);
        });
        FluentMotion.attachPressScale(next, 0.92f);
        next.setOnClickListener(v -> {
            if (changer != null) changer.onNextClicked(this);
        });
        if (last != null) {
            FluentMotion.attachPressScale(last, 0.92f);
            last.setOnClickListener(v -> {
                if (actualPage < totalPage) setActualPage(totalPage);
            });
        }
        FluentMotion.attachPressScale(text, 0.96f);
        text.setOnClickListener(v -> loadDialog());
    }

    public int getActualPage() {
        return actualPage;
    }

    public int getTotalPage() {
        return totalPage;
    }

    public void setActualPage(int actualPage) {
        int clamped = totalPage <= 0 ? Math.max(1, actualPage) : Math.min(totalPage, Math.max(actualPage, 1));
        if (this.actualPage == clamped) return;
        this.actualPage = clamped;
        updateViews();
        if (changer != null) {
            changer.pageChanged();
        }
    }

    public boolean lastPageReached() {
        return totalPage > 0 && actualPage >= totalPage;
    }

    private void loadDialog() {
        DefaultDialogs.pageChangerDialog(
            new DefaultDialogs.Builder(getContext())
                .setActual(actualPage)
                .setMin(1)
                .setMax(totalPage)
                .setTitle(R.string.change_page)
                .setDrawable(R.drawable.ic_find_in_page)
                .setDialogs(new DefaultDialogs.CustomDialogResults() {
                    @Override
                    public void positive(int actual) {
                        setActualPage(actual);
                    }
                })
        );
    }

    public interface PageChanger {
        void pageChanged();

        void onPrevClicked(PageSwitcher switcher);

        void onNextClicked(PageSwitcher switcher);
    }

    public static class DefaultPageChanger implements PageChanger {

        @Override
        public void pageChanged() {
        }

        @Override
        public void onPrevClicked(PageSwitcher switcher) {
            switcher.setActualPage(switcher.getActualPage() - 1);
        }

        @Override
        public void onNextClicked(PageSwitcher switcher) {
            switcher.setActualPage(switcher.getActualPage() + 1);
        }
    }
}
