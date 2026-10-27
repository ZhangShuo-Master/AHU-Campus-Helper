package com.ahu.portalhelper;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** A local vector illustration; state is also conveyed by the adjacent status text. */
public final class SignalView extends View {
    private static final int INDIGO = Color.rgb(79, 70, 229);
    private static final int GREEN = Color.rgb(21, 151, 117);
    private static final int AMBER = Color.rgb(183, 116, 30);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private int state;

    public SignalView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setFocusable(false);
    }

    /** 0: ready, 1: authenticating, 2: authenticated, 3: attention required. */
    public void setState(int state) {
        this.state = Math.max(0, Math.min(3, state));
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int size = Math.round(108 * getResources().getDisplayMetrics().density);
        setMeasuredDimension(resolveSize(size + getPaddingLeft() + getPaddingRight(), widthSpec),
                resolveSize(size + getPaddingTop() + getPaddingBottom(), heightSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth() - getPaddingLeft() - getPaddingRight();
        float height = getHeight() - getPaddingTop() - getPaddingBottom();
        float side = Math.min(width, height);
        if (side <= 0) return;
        canvas.save();
        canvas.translate(getPaddingLeft() + (width - side) / 2,
                getPaddingTop() + (height - side) / 2);
        canvas.scale(side / 108f, side / 108f);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.rgb(246, 245, 255));
        canvas.drawCircle(54, 52, 50, paint);
        paint.setColor(Color.rgb(237, 235, 255));
        canvas.drawCircle(54, 52, 40, paint);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(54, 52, 31, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        paint.setColor(Color.rgb(228, 224, 255));
        canvas.drawCircle(54, 52, 40, paint);
        if (state == 1) {
            paint.setColor(INDIGO);
            paint.setStrokeWidth(2);
            paint.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawArc(14, 12, 94, 92, -75, 70, false, paint);
        }

        paint.setColor(state == 3 ? AMBER : INDIGO);
        paint.setStrokeWidth(3.2f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        path.reset();
        path.moveTo(37, 46);
        path.quadTo(54, 32, 71, 46);
        path.moveTo(43, 52.5f);
        path.quadTo(54, 43, 65, 52.5f);
        path.moveTo(49, 59);
        path.quadTo(54, 54.5f, 59, 59);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(54, 65.5f, 2, paint);

        // White rim separates the status badge from both the inner disc and halo.
        paint.setColor(Color.WHITE);
        canvas.drawCircle(78, 76, 10, paint);
        paint.setColor(state == 3 ? AMBER : state == 1 ? INDIGO : GREEN);
        canvas.drawCircle(78, 76, 7.2f, paint);
        paint.setColor(Color.WHITE);
        if (state == 2) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f);
            path.reset();
            path.moveTo(74.5f, 76);
            path.lineTo(77, 78.5f);
            path.lineTo(81.5f, 73.8f);
            canvas.drawPath(path, paint);
        } else if (state == 3) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.7f);
            canvas.drawLine(78, 72.5f, 78, 76.2f, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(78, 79.2f, 0.85f, paint);
        } else if (state == 1) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f);
            canvas.drawArc(74.5f, 72.5f, 81.5f, 79.5f, -90, 250, false, paint);
        } else {
            canvas.drawCircle(78, 76, 2, paint);
        }
        canvas.restore();
    }
}
