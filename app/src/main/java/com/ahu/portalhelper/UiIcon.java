package com.ahu.portalhelper;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Small decorative line icons. The containing control supplies its accessible label. */
public final class UiIcon extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final String kind;
    private int color;

    public UiIcon(Context context) {
        this(context, "wifi", android.graphics.Color.rgb(79, 70, 229));
    }

    public UiIcon(Context context, String kind, int color) {
        super(context);
        this.kind = kind;
        this.color = color;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setFocusable(false);
    }

    public void setColor(int color) {
        this.color = color;
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int size = Math.round(24 * getResources().getDisplayMetrics().density);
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
        canvas.scale(side / 24f, side / 24f);
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.75f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        path.reset();
        switch (kind) {
            case "account":
                canvas.drawCircle(12, 7.5f, 3.5f, paint);
                path.moveTo(4.5f, 21);
                path.lineTo(4.5f, 19);
                path.cubicTo(4.5f, 12.5f, 19.5f, 12.5f, 19.5f, 19);
                path.lineTo(19.5f, 21);
                break;
            case "history":
                canvas.drawArc(3.5f, 3.5f, 20.5f, 20.5f, -135, 315, false, paint);
                path.moveTo(3.5f, 4);
                path.lineTo(3.5f, 8);
                path.lineTo(7.5f, 8);
                path.moveTo(12, 7);
                path.lineTo(12, 12);
                path.lineTo(15.5f, 14);
                break;
            case "settings":
                for (int angle = 0; angle < 360; angle += 45) {
                    double radians = Math.toRadians(angle);
                    float x = (float) Math.cos(radians), y = (float) Math.sin(radians);
                    canvas.drawLine(12 + x * 7, 12 + y * 7,
                            12 + x * 9.5f, 12 + y * 9.5f, paint);
                }
                canvas.drawCircle(12, 12, 6.7f, paint);
                canvas.drawCircle(12, 12, 2.5f, paint);
                break;
            case "shield":
                path.moveTo(12, 2.5f);
                path.lineTo(20, 5.5f);
                path.lineTo(20, 11);
                path.cubicTo(20, 16, 16.5f, 19.5f, 12, 21.5f);
                path.cubicTo(7.5f, 19.5f, 4, 16, 4, 11);
                path.lineTo(4, 5.5f);
                path.close();
                path.moveTo(8.5f, 11.5f);
                path.lineTo(11, 14);
                path.lineTo(15.5f, 9.5f);
                break;
            case "arrow":
                path.moveTo(9, 5.5f);
                path.lineTo(15.5f, 12);
                path.lineTo(9, 18.5f);
                break;
            case "check":
                path.moveTo(5, 12);
                path.lineTo(10, 17);
                path.lineTo(20, 7);
                break;
            case "wifi":
            default:
                path.moveTo(3, 8.5f);
                path.quadTo(12, 1, 21, 8.5f);
                path.moveTo(6.5f, 12);
                path.quadTo(12, 7, 17.5f, 12);
                path.moveTo(10, 15.5f);
                path.quadTo(12, 13.5f, 14, 15.5f);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12, 19, 1.1f, paint);
                paint.setStyle(Paint.Style.STROKE);
                break;
        }
        canvas.drawPath(path, paint);
        canvas.restore();
    }
}
