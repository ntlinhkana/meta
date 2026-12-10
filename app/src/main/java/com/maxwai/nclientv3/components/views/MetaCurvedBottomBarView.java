package com.maxwai.nclientv3.components.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.utility.ThemeHelper;

/**
 * Draws the compact Fluent bottom navigation bar chrome with a smooth
 * symmetric cubic-Bezier center cradle around the docked circular Random button.
 */
public class MetaCurvedBottomBarView extends View {
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path fillPath = new Path();
    private final Path strokePath = new Path();
    private float density;

    public MetaCurvedBottomBarView(Context context) {
        super(context);
        init(context);
    }

    public MetaCurvedBottomBarView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public MetaCurvedBottomBarView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        density = context.getResources().getDisplayMetrics().density;
        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Math.max(1f, density));
        refreshColors();
    }

    public void refreshColors() {
        Context ctx = getContext();
        fillPaint.setColor(ThemeHelper.resolveColor(ctx, R.attr.metaChrome, ctx.getColor(R.color.meta_chrome)));
        strokePaint.setColor(ThemeHelper.resolveColor(ctx, R.attr.metaBorderStrong, ctx.getColor(R.color.meta_border_strong)));
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildPaths(w, h);
    }

    private void rebuildPaths(int w, int h) {
        fillPath.reset();
        strokePath.reset();
        if (w <= 0 || h <= 0) return;

        float cx = w / 2f;
        float topY = strokePaint.getStrokeWidth() * 0.5f;
        // Cradle dimensions tuned for a 52dp circular button protruding cleanly into a 58dp bar
        float shoulderHalf = 52f * density;
        float curveStartOffset = 40f * density;
        float innerOffset = 29f * density;
        float cradleDepth = 30f * density;
        float midSlopeY = 12f * density;

        strokePath.moveTo(0f, topY);
        strokePath.lineTo(cx - shoulderHalf, topY);
        strokePath.cubicTo(
            cx - curveStartOffset, topY,
            cx - innerOffset - 5f * density, topY + 4f * density,
            cx - innerOffset, topY + midSlopeY
        );
        strokePath.cubicTo(
            cx - 22f * density, topY + cradleDepth - 4f * density,
            cx - 12f * density, topY + cradleDepth,
            cx, topY + cradleDepth
        );
        strokePath.cubicTo(
            cx + 12f * density, topY + cradleDepth,
            cx + 22f * density, topY + cradleDepth - 4f * density,
            cx + innerOffset, topY + midSlopeY
        );
        strokePath.cubicTo(
            cx + innerOffset + 5f * density, topY + 4f * density,
            cx + curveStartOffset, topY,
            cx + shoulderHalf, topY
        );
        strokePath.lineTo(w, topY);

        fillPath.set(strokePath);
        fillPath.lineTo(w, h);
        fillPath.lineTo(0f, h);
        fillPath.close();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawPath(fillPath, fillPaint);
        canvas.drawPath(strokePath, strokePaint);
    }
}
