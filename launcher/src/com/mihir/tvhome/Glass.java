package com.mihir.tvhome;

import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * Settings > Dock > Band: Glass. A soft, blurred copy of the background behind the dock, cut to the band's shape, like
 * smoked glass: as dark as the screen round it (the scrim over the photos, and Dimming) and a little darker again, its
 * colours a little muted, with a faint sheen along the top and a thin bright edge. Home hands it a small blurred copy
 * of each new background; it lines that up with wherever the band is on screen, Photo motion included.
 */
final class Glass extends Drawable {
    private final View host, screen, moving;   // the dock's row, the screen it's on, and the photos' box
    private final Paint picture = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint(), sheen = new Paint(), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path();
    private final RectF box = new RectF();
    private final Rect src = new Rect();
    private float hostX, hostY;                // where the band is on the screen, in the screen's own coordinates
    private Bitmap now, before;
    private boolean nowMoves, beforeMoves;     // a photo moves with Photo motion; a video's frame doesn't
    private float mix = 1f, radius;
    private ValueAnimator fade;
    private int sheenTop = Integer.MIN_VALUE, sheenHeight = -1;
    private float shadeTop = Float.NaN, shadeHeight = -1, shadeScreen = -1, scrimAlpha = 1f, dimAlpha = 0f;

    /** The scrim over the photos, top to bottom (Home draws it with these), so the glass is as dark as round it. */
    static final int[] SCRIM = {0xB3000000, 0x40000000, 0x26000000, 0x8C000000, 0xE6000000};
    /** And this much darker again, like smoked glass, so the logos on it stand out. */
    private static final float SMOKE = 0.25f;

    Glass(View host, View screen, View moving, float edgeWidth) {
        this.host = host;
        this.screen = screen;
        this.moving = moving;
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(edgeWidth);
        edge.setColor(0x2EFFFFFF);
    }

    /** How the screen round the band is darkened: the scrim's alpha (Dimming: Light lightens it) and Dimming's own. */
    void setShade(float scrim, float dim) {
        if (scrim == scrimAlpha && dim == dimAlpha) return;
        scrimAlpha = scrim;
        dimAlpha = dim;
        shadeHeight = -1;
        invalidateSelf();
    }

    void setRadius(float r) {
        radius = r;
        invalidateSelf();
    }

    /** What's behind it now: a small, blurred copy of the whole screen (or null for black), faded over in fadeMs. */
    void show(Bitmap blurred, long fadeMs) {
        show(blurred, fadeMs, true);
    }

    /** The same; moves says whether the picture is one Photo motion moves (a photo) or not (a video's frame). */
    void show(Bitmap blurred, long fadeMs, boolean moves) {
        if (fade != null) fade.cancel();
        before = fadeMs > 0 ? now : null;
        beforeMoves = nowMoves;
        now = blurred;
        nowMoves = moves;
        if (before == null) {
            mix = 1f;
            invalidateSelf();
            return;
        }
        mix = 0f;
        fade = ValueAnimator.ofFloat(0f, 1f);
        fade.setDuration(fadeMs);
        fade.addUpdateListener(a -> {
            mix = (float) a.getAnimatedValue();
            invalidateSelf();
        });
        fade.start();
    }

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        float r = Math.min(radius, Math.min(b.width(), b.height()) / 2f);
        box.set(b);
        shape.reset();
        shape.addRoundRect(box, r, r, Path.Direction.CW);
        c.save();
        c.clipPath(shape);
        place();
        if (before != null && mix < 1f) drawBehind(c, before, 255, beforeMoves);
        if (now != null) drawBehind(c, now, before != null && mix < 1f ? Math.round(255 * mix) : 255, nowMoves);
        updateShade(b);
        c.drawRect(box, shade);
        if (sheenTop != b.top || sheenHeight != b.height()) { // made again only when the band changes size
            sheenTop = b.top;
            sheenHeight = b.height();
            sheen.setShader(new LinearGradient(0, b.top, 0, b.top + b.height() * 0.6f, 0x1AFFFFFF, 0x00FFFFFF,
                    Shader.TileMode.CLAMP));
        }
        c.drawRect(box, sheen);
        c.restore();
        float half = edge.getStrokeWidth() / 2f;
        box.inset(half, half);
        c.drawRoundRect(box, r - half, r - half, edge);
    }

    /** The darkening over the band, top to bottom: the scrim and Dimming where the band is on screen, then SMOKE. */
    private void updateShade(Rect b) {
        float sh = screen.getHeight();
        if (shadeTop == hostY && shadeHeight == b.height() && shadeScreen == sh) return;
        shadeTop = hostY;
        shadeHeight = b.height();
        shadeScreen = sh;
        int n = 6;
        int[] colors = new int[n];
        float[] at = new float[n];
        for (int i = 0; i < n; i++) {
            at[i] = i / (float) (n - 1);
            float scrim = scrimAt(sh > 0 ? (hostY + at[i] * b.height()) / sh : 1f) * scrimAlpha;
            float dark = 1f - (1f - scrim) * (1f - dimAlpha) * (1f - SMOKE);
            colors[i] = Math.round(dark * 255f) << 24;
        }
        shade.setShader(new LinearGradient(0, b.top, 0, b.bottom, colors, at, Shader.TileMode.CLAMP));
    }

    /** The scrim's darkness (0 to 1) a fraction f of the way down the screen, as its gradient spreads SCRIM evenly. */
    private static float scrimAt(float f) {
        f = Math.max(0f, Math.min(1f, f)) * (SCRIM.length - 1);
        int i = Math.min((int) f, SCRIM.length - 2);
        float a = (SCRIM[i] >>> 24) / 255f, z = (SCRIM[i + 1] >>> 24) / 255f;
        return a + (z - a) * (f - i);
    }

    /** The part of the screen copy that's behind the band, undoing Photo motion's zoom (about the centre) and drift. */
    private void drawBehind(Canvas c, Bitmap bm, int alpha, boolean moves) {
        float sw = screen.getWidth(), sh = screen.getHeight();
        Rect b = getBounds();
        if (sw <= 0 || sh <= 0) return;
        float s = moves ? Math.max(0.01f, moving.getScaleX()) : 1f;
        float tx = moves ? moving.getTranslationX() : 0f, ty = moves ? moving.getTranslationY() : 0f;
        float cx = sw / 2f, cy = sh / 2f, left = hostX, top = hostY;
        float kx = bm.getWidth() / sw, ky = bm.getHeight() / sh;
        src.set(Math.round(((left - cx - tx) / s + cx) * kx), Math.round(((top - cy - ty) / s + cy) * ky),
                Math.round(((left + b.width() - cx - tx) / s + cx) * kx), Math.round(((top + b.height() - cy - ty) / s + cy) * ky));
        picture.setAlpha(alpha);
        c.drawBitmap(bm, src, b, picture);
    }

    /**
     * Where the band is in the screen's own coordinates: its place in each parent, moved by any translation and the
     * parents' scrolling, up to the screen. Unlike its place in the window, this stays right when Settings shrinks
     * the whole Home (screen included) into its preview.
     */
    private void place() {
        float x = 0, y = 0;
        View v = host;
        while (v != null && v != screen) {
            x += v.getLeft() + v.getTranslationX();
            y += v.getTop() + v.getTranslationY();
            if (!(v.getParent() instanceof View)) break;
            View parent = (View) v.getParent();
            x -= parent.getScrollX();
            y -= parent.getScrollY();
            v = parent;
        }
        hostX = x;
        hostY = y;
    }

    /** The blurred picture it's showing now (for Settings' backdrop), or null for black. */
    Bitmap current() {
        return now;
    }

    @Override public void setAlpha(int alpha) { }

    @Override public void setColorFilter(ColorFilter cf) { }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    // ---------------------------------------------------------------- the blur

    /** A screen-filling picture as a small (1/8 size), soft copy, for the glass. */
    static Bitmap blurred(Bitmap screenPicture) {
        Bitmap small = screenPicture;
        // Halving averages the pixels, which a single big shrink wouldn't: no sparkle in the result.
        for (int i = 0; i < 3 && small.getWidth() >= 32 && small.getHeight() >= 32; i++) {
            Bitmap half = Bitmap.createScaledBitmap(small, small.getWidth() / 2, small.getHeight() / 2, true);
            if (small != screenPicture) small.recycle();
            small = half;
        }
        Bitmap out = blurSmall(small);
        if (small != screenPicture) small.recycle();
        return out;
    }

    /** Blurs an already small picture (three box blurs, about a Gaussian's worth) and mutes the colour a little. */
    static Bitmap blurSmall(Bitmap small) {
        int w = small.getWidth(), h = small.getHeight();
        int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        int r = Math.max(2, w / 40);
        for (int i = 0; i < 3; i++) boxBlur(px, w, h, r);
        for (int i = 0; i < px.length; i++) px[i] = lift(px[i]);
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    /** A little less colour, the way frosted glass mutes a bright picture behind it. */
    private static int lift(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        int grey = (r * 30 + g * 59 + b * 11) / 100;
        r = clamp(grey + (r - grey) * 85 / 100);
        g = clamp(grey + (g - grey) * 85 / 100);
        b = clamp(grey + (b - grey) * 85 / 100);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : Math.min(255, v);
    }

    /** One horizontal then one vertical running-sum box blur of radius r, edges held. */
    private static void boxBlur(int[] px, int w, int h, int r) {
        int[] line = new int[Math.max(w, h)];
        int div = r * 2 + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) line[x] = px[row + x];
            int sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++) {
                int c = line[Math.max(0, Math.min(w - 1, i))];
                sr += (c >> 16) & 255;
                sg += (c >> 8) & 255;
                sb += c & 255;
            }
            for (int x = 0; x < w; x++) {
                px[row + x] = 0xFF000000 | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
                int out = line[Math.max(0, x - r)], in = line[Math.min(w - 1, x + r + 1)];
                sr += ((in >> 16) & 255) - ((out >> 16) & 255);
                sg += ((in >> 8) & 255) - ((out >> 8) & 255);
                sb += (in & 255) - (out & 255);
            }
        }
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) line[y] = px[y * w + x];
            int sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++) {
                int c = line[Math.max(0, Math.min(h - 1, i))];
                sr += (c >> 16) & 255;
                sg += (c >> 8) & 255;
                sb += c & 255;
            }
            for (int y = 0; y < h; y++) {
                px[y * w + x] = 0xFF000000 | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
                int out = line[Math.max(0, y - r)], in = line[Math.min(h - 1, y + r + 1)];
                sr += ((in >> 16) & 255) - ((out >> 16) & 255);
                sg += ((in >> 8) & 255) - ((out >> 8) & 255);
                sb += (in & 255) - (out & 255);
            }
        }
    }
}
