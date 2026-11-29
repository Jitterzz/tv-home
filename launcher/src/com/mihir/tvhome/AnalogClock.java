package com.mihir.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.util.Calendar;

/** Settings > Clock > Style: Analog. A thin ring with hour marks, two hands, and a second hand when Seconds is on. */
final class AnalogClock extends View {
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG), mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hand = new Paint(Paint.ANTI_ALIAS_FLAG), second = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float hours, minutes, seconds;
    private boolean showSeconds;

    AnalogClock(Context c) {
        super(c);
        float d = c.getResources().getDisplayMetrics().density;
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(1.5f * d);
        ring.setColor(0x80FFFFFF);
        mark.setStrokeCap(Paint.Cap.ROUND);
        mark.setColor(0xB3FFFFFF);
        hand.setStrokeCap(Paint.Cap.ROUND);
        hand.setColor(0xFFFFFFFF);
        second.setStrokeCap(Paint.Cap.ROUND);
        second.setStrokeWidth(1.2f * d);
        second.setColor(0xFFFFFFFF);
        for (Paint p : new Paint[]{ring, mark, hand, second}) p.setShadowLayer(3 * d, 0, d / 2, 0x80000000);
    }

    /** The second hand's colour: the focus outline's, so the two match. */
    void setAccent(int color) {
        second.setColor(color | 0xFF000000);
        invalidate();
    }

    void setTime(Calendar now, boolean withSeconds) {
        showSeconds = withSeconds;
        seconds = now.get(Calendar.SECOND);
        minutes = now.get(Calendar.MINUTE) + seconds / 60f;
        hours = now.get(Calendar.HOUR) + minutes / 60f;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density;
        float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy) - 3 * d;
        c.drawCircle(cx, cy, r, ring);
        for (int i = 0; i < 12; i++) {
            mark.setStrokeWidth((i % 3 == 0 ? 2.2f : 1.2f) * d);
            float in = i % 3 == 0 ? 0.78f : 0.84f;
            line(c, cx, cy, i * 30f, r * in, r * 0.92f, mark);
        }
        hand.setStrokeWidth(3.2f * d);
        line(c, cx, cy, hours * 30f, -r * 0.08f, r * 0.5f, hand);
        hand.setStrokeWidth(2.2f * d);
        line(c, cx, cy, minutes * 6f, -r * 0.08f, r * 0.74f, hand);
        if (showSeconds) line(c, cx, cy, seconds * 6f, -r * 0.16f, r * 0.82f, second);
        c.drawCircle(cx, cy, 2.6f * d, showSeconds ? second : hand);
    }

    /** A stroke along the hour-hand direction deg (0 is 12 o'clock), from radius a to radius b. */
    private static void line(Canvas c, float cx, float cy, float deg, float a, float b, Paint p) {
        double t = Math.toRadians(deg);
        float sx = (float) Math.sin(t), sy = (float) -Math.cos(t);
        c.drawLine(cx + sx * a, cy + sy * a, cx + sx * b, cy + sy * b, p);
    }
}
