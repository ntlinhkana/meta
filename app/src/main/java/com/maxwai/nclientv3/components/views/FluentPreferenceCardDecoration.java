package com.maxwai.nclientv3.components.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceScreen;
import androidx.recyclerview.widget.RecyclerView;

import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.utility.ThemeHelper;

import java.util.ArrayList;
import java.util.List;

public class FluentPreferenceCardDecoration extends RecyclerView.ItemDecoration {
    public static final byte KIND_HEADER = 0;
    public static final byte KIND_SINGLE = 1;
    public static final byte KIND_TOP = 2;
    public static final byte KIND_MIDDLE = 3;
    public static final byte KIND_BOTTOM = 4;

    private final PreferenceScreenSupplier screenSupplier;
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cardRect = new RectF();
    private final RectF strokeRect = new RectF();
    private final float cornerRadius;
    private final float strokeWidth;
    private final float dividerInset;
    private byte[] cachedKinds = new byte[0];

    public interface PreferenceScreenSupplier {
        PreferenceScreen getScreen();
    }

    public FluentPreferenceCardDecoration(@NonNull Context context, @NonNull PreferenceScreenSupplier supplier) {
        this.screenSupplier = supplier;
        int surface = ThemeHelper.resolveColor(context, R.attr.metaSurface, context.getColor(R.color.meta_surface));
        int border = ThemeHelper.resolveColor(context, R.attr.metaBorder, context.getColor(R.color.meta_border));
        this.cornerRadius = ThemeHelper.dp(context, 14);
        this.strokeWidth = Math.max(1f, ThemeHelper.dp(context, 1));
        this.dividerInset = ThemeHelper.dp(context, 14);

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(surface);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setColor(border);
        strokePaint.setStrokeWidth(strokeWidth);

        dividerPaint.setStyle(Paint.Style.STROKE);
        dividerPaint.setColor(border);
        dividerPaint.setStrokeWidth(strokeWidth);
    }

    public void invalidateCache() {
        cachedKinds = new byte[0];
    }

    @NonNull
    public static byte[] computeRowKinds(@NonNull boolean[] isCategory) {
        int n = isCategory.length;
        byte[] kinds = new byte[n];
        for (int i = 0; i < n; i++) {
            if (isCategory[i]) {
                kinds[i] = KIND_HEADER;
                continue;
            }
            boolean prevIsItem = i > 0 && !isCategory[i - 1];
            boolean nextIsItem = i + 1 < n && !isCategory[i + 1];
            if (!prevIsItem && !nextIsItem) {
                kinds[i] = KIND_SINGLE;
            } else if (!prevIsItem) {
                kinds[i] = KIND_TOP;
            } else if (!nextIsItem) {
                kinds[i] = KIND_BOTTOM;
            } else {
                kinds[i] = KIND_MIDDLE;
            }
        }
        return kinds;
    }

    private void ensureKindsUpToDate(int adapterCount) {
        if (cachedKinds.length == adapterCount && adapterCount > 0) return;
        PreferenceScreen screen = screenSupplier.getScreen();
        if (screen == null) {
            cachedKinds = new byte[0];
            return;
        }
        List<Boolean> flags = new ArrayList<>(Math.max(16, adapterCount));
        collectVisibleFlags(screen, flags);
        boolean[] arr = new boolean[flags.size()];
        for (int i = 0; i < flags.size(); i++) {
            arr[i] = flags.get(i);
        }
        cachedKinds = computeRowKinds(arr);
    }

    private void collectVisibleFlags(@NonNull PreferenceGroup group, @NonNull List<Boolean> out) {
        int count = group.getPreferenceCount();
        for (int i = 0; i < count; i++) {
            Preference pref = group.getPreference(i);
            if (!pref.isVisible()) continue;
            if (pref instanceof PreferenceCategory) {
                out.add(Boolean.TRUE);
                collectVisibleFlags((PreferenceCategory) pref, out);
            } else if (pref instanceof PreferenceGroup) {
                out.add(Boolean.FALSE);
                collectVisibleFlags((PreferenceGroup) pref, out);
            } else {
                out.add(Boolean.FALSE);
            }
        }
    }

    private byte kindAt(int pos) {
        if (pos < 0 || pos >= cachedKinds.length) return KIND_SINGLE;
        return cachedKinds[pos];
    }

    @Override
    public void onDraw(@NonNull Canvas canvas, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
        RecyclerView.Adapter<?> adapter = parent.getAdapter();
        if (adapter == null) return;
        ensureKindsUpToDate(adapter.getItemCount());

        int childCount = parent.getChildCount();
        if (childCount == 0) return;

        float left = parent.getPaddingLeft();
        float right = parent.getWidth() - parent.getPaddingRight();
        if (right <= left) return;

        float halfStroke = strokeWidth / 2f;
        int i = 0;
        while (i < childCount) {
            View child = parent.getChildAt(i);
            int pos = parent.getChildAdapterPosition(child);
            if (pos == RecyclerView.NO_POSITION || kindAt(pos) == KIND_HEADER) {
                i++;
                continue;
            }

            int groupStart = i;
            int groupEnd = i;
            while (groupEnd + 1 < childCount) {
                View next = parent.getChildAt(groupEnd + 1);
                int nextPos = parent.getChildAdapterPosition(next);
                if (nextPos == RecyclerView.NO_POSITION || kindAt(nextPos) == KIND_HEADER) break;
                byte nextKind = kindAt(nextPos);
                if (nextKind == KIND_SINGLE || nextKind == KIND_TOP) break;
                groupEnd++;
            }

            View firstChild = parent.getChildAt(groupStart);
            View lastChild = parent.getChildAt(groupEnd);
            int firstPos = parent.getChildAdapterPosition(firstChild);
            int lastPos = parent.getChildAdapterPosition(lastChild);

            float top = firstChild.getTop() + firstChild.getTranslationY();
            float bottom = lastChild.getBottom() + lastChild.getTranslationY();

            byte firstKind = kindAt(firstPos);
            byte lastKind = kindAt(lastPos);
            if (firstKind == KIND_MIDDLE || firstKind == KIND_BOTTOM) {
                top -= (cornerRadius + strokeWidth * 2f);
            }
            if (lastKind == KIND_TOP || lastKind == KIND_MIDDLE) {
                bottom += (cornerRadius + strokeWidth * 2f);
            }

            cardRect.set(left, top, right, bottom);
            strokeRect.set(left + halfStroke, top + halfStroke, right - halfStroke, bottom - halfStroke);
            canvas.drawRoundRect(cardRect, cornerRadius, cornerRadius, fillPaint);
            canvas.drawRoundRect(strokeRect, cornerRadius, cornerRadius, strokePaint);

            for (int d = groupStart; d < groupEnd; d++) {
                View row = parent.getChildAt(d);
                float y = row.getBottom() + row.getTranslationY() - halfStroke;
                canvas.drawLine(left + dividerInset, y, right - dividerInset, y, dividerPaint);
            }

            i = groupEnd + 1;
        }
    }
}
