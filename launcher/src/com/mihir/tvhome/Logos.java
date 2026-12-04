package com.mihir.tvhome;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

import java.util.Arrays;

/**
 * Settings > App tiles > Picture: Logos on glass. An app's banner with its background taken out, so only the logo sits
 * on the glass tile. The background is worked out from the banner's four edges, each smoothed, joined into a patch
 * across the banner (a Coons patch), so a plain colour and a gradient both come out clean. A banner with busy edges
 * (a photo), or one whose "logo" fills it, is a picture: the tile shows the banner smaller instead (Art).
 * Dark greys in a logo turn light, so a black wordmark from a white banner can be read on dark glass.
 * The numbers were tried on the banners from David's TVs with a Python copy of these same steps.
 */
final class Logos {
    static final int W = 320, H = 180;                // a banner is 16:9; a tile never needs more than this
    private static final int EDGE = 2;                // rows and columns along each edge that are sampled
    private static final float NEAR = 30f;            // an edge pixel this close to its smoothed edge is background
    private static final float FLAT = 0.85f;          // share of edge pixels that must be
    private static final float KEY_LO = 20f, KEY_SPAN = 45f; // how far from the background a pixel is fully logo
    private static final float MIN_AREA = 0.015f;     // the logo's box, at least this share of the banner
    private static final float MAX_FILL = 0.62f;      // the logo, at most this much of the banner
    private static final float BOX_W = 0.96f, BOX_H = 0.88f; // a "logo" reaching both of these is a picture
    private static final float MAX_SOFT = 0.5f;       // a "logo" mostly half-see-through is a picture too

    private Logos() { }

    /** The banner's pixels at W x H. Drawn on the main thread: a Drawable isn't safe to draw from two at once. */
    static int[] pixels(Drawable banner) {
        Bitmap bm = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Rect old = banner.copyBounds();
        banner.setBounds(0, 0, W, H);
        banner.draw(new Canvas(bm));
        banner.setBounds(old);
        int[] px = new int[W * H];
        bm.getPixels(px, 0, W, 0, 0, W, H);
        bm.recycle();
        return px;
    }

    /** The logo cut out of pixels() and cropped to it, or null if the banner is a picture. Any thread. */
    static Bitmap cut(int[] px) {
        int[] size = new int[2];
        int[] out = cutPixels(px, size);
        if (out == null) return null;
        Bitmap logo = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
        logo.setPixels(out, 0, size[0], 0, 0, size[0], size[1]);
        return logo;
    }

    /** The same on plain pixels (ARGB, W x H): the logo's pixels, with its width and height put in size. */
    static int[] cutPixels(int[] px, int[] size) {
        int w = W, h = H, n = w * h;
        float[] r = new float[n], g = new float[n], b = new float[n], key = new float[n];
        int edgeCount = 0, clear = 0;
        for (int i = 0; i < n; i++) {
            int c = px[i];
            r[i] = (c >> 16) & 255;
            g[i] = (c >> 8) & 255;
            b[i] = c & 255;
            int x = i % w, y = i / w;
            if (x < EDGE || x >= w - EDGE || y < EDGE || y >= h - EDGE) {
                edgeCount++;
                if ((c >>> 24) < 16) clear++;
            }
        }
        if (clear >= 0.85f * edgeCount) {
            // See-through edges: the banner is a logo already.
            for (int i = 0; i < n; i++) key[i] = (px[i] >>> 24) / 255f;
        } else {
            float[][] top = edge(r, g, b, w, h, true, 0), bottom = edge(r, g, b, w, h, true, h - EDGE);
            float[][] left = edge(r, g, b, w, h, false, 0), right = edge(r, g, b, w, h, false, w - EDGE);
            float[][] t = smooth(top), bo = smooth(bottom), l = smooth(left), ri = smooth(right);
            int good = near(top, t) + near(bottom, bo) + near(left, l) + near(right, ri);
            if (good < FLAT * (2 * w + 2 * h)) return null;
            float[] bg = new float[3], c00 = new float[3], c10 = new float[3], c01 = new float[3], c11 = new float[3];
            for (int k = 0; k < 3; k++) { // the corners, where two edges meet
                c00[k] = (t[0][k] + l[0][k]) / 2;
                c10[k] = (t[w - 1][k] + ri[0][k]) / 2;
                c01[k] = (bo[0][k] + l[h - 1][k]) / 2;
                c11[k] = (bo[w - 1][k] + ri[h - 1][k]) / 2;
            }
            for (int y = 0; y < h; y++) {
                float v = y / (float) (h - 1);
                for (int x = 0; x < w; x++) {
                    float u = x / (float) (w - 1);
                    for (int k = 0; k < 3; k++) {
                        bg[k] = (1 - v) * t[x][k] + v * bo[x][k] + (1 - u) * l[y][k] + u * ri[y][k]
                                - ((1 - u) * (1 - v) * c00[k] + u * (1 - v) * c10[k] + (1 - u) * v * c01[k] + u * v * c11[k]);
                    }
                    int i = y * w + x;
                    float dr = r[i] - bg[0], dg = g[i] - bg[1], db = b[i] - bg[2];
                    float d = (float) Math.sqrt(dr * dr + dg * dg + db * db);
                    float a = Math.max(0f, Math.min(1f, (d - KEY_LO) / KEY_SPAN)) * ((px[i] >>> 24) / 255f);
                    key[i] = a;
                    // A soft edge is part logo, part background: take the background's share out of its colour.
                    float safe = Math.max(a, 0.001f);
                    r[i] = clamp((r[i] - bg[0] * (1 - a)) / safe);
                    g[i] = clamp((g[i] - bg[1] * (1 - a)) / safe);
                    b[i] = clamp((b[i] - bg[2] * (1 - a)) / safe);
                }
            }
        }

        // The logo's box: rows and columns with at least two solid pixels.
        int y0 = -1, y1 = -1, x0 = -1, x1 = -1;
        int[] perCol = new int[w];
        double total = 0;
        for (int y = 0; y < h; y++) {
            int inRow = 0;
            for (int x = 0; x < w; x++) {
                float a = key[y * w + x];
                total += a;
                if (a > 0.4f) { inRow++; perCol[x]++; }
            }
            if (inRow >= 2) { if (y0 < 0) y0 = y; y1 = y + 1; }
        }
        for (int x = 0; x < w; x++) if (perCol[x] >= 2) { if (x0 < 0) x0 = x; x1 = x + 1; }
        if (y0 < 0 || x0 < 0) return null;
        int bw = x1 - x0, bh = y1 - y0;
        if (bw * bh < MIN_AREA * n) return null;                 // nothing much there
        if (total / n > MAX_FILL) return null;                   // it fills the banner
        if (bw >= BOX_W * w && bh >= BOX_H * h) return null;     // it spreads edge to edge: a picture
        int solid = 0, soft = 0;
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
            float a = key[y * w + x];
            if (a > 0.08f) { solid++; if (a < 0.92f) soft++; }
        }
        if (soft > MAX_SOFT * Math.max(1, solid)) return null;   // mostly half-see-through: a picture too

        int[] out = new int[bw * bh];
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
            int i = y * w + x;
            float cr = r[i], cg = g[i], cb = b[i];
            float mx = Math.max(cr, Math.max(cg, cb)), mn = Math.min(cr, Math.min(cg, cb));
            float sat = mx > 0 ? (mx - mn) / Math.max(mx, 1f) : 0f;
            float lum = 0.2126f * cr + 0.7152f * cg + 0.0722f * cb;
            if (sat < 0.3f && lum < 150f) cr = cg = cb = 255f - lum * 0.35f; // dark greys turn light; colours stay
            int a = Math.round(key[i] * 255f);
            out[(y - y0) * bw + (x - x0)] = a << 24 | Math.round(cr) << 16 | Math.round(cg) << 8 | Math.round(cb);
        }
        size[0] = bw;
        size[1] = bh;
        return out;
    }

    /** One edge's colours along its length: the top or bottom EDGE rows (rows) or left or right columns, averaged. */
    private static float[][] edge(float[] r, float[] g, float[] b, int w, int h, boolean rows, int from) {
        int len = rows ? w : h;
        float[][] e = new float[len][3];
        for (int i = 0; i < len; i++) {
            for (int j = from; j < from + EDGE; j++) {
                int p = rows ? j * w + i : i * w + j;
                e[i][0] += r[p];
                e[i][1] += g[p];
                e[i][2] += b[p];
            }
            for (int k = 0; k < 3; k++) e[i][k] /= EDGE;
        }
        return e;
    }

    /** A running median (15 wide: a thin logo stroke touching the edge drops out), then a running mean (9 wide). */
    private static float[][] smooth(float[][] s) {
        return running(running(s, 15, true), 9, false);
    }

    private static float[][] running(float[][] s, int width, boolean median) {
        int len = s.length, half = width / 2;
        float[][] out = new float[len][3];
        float[] window = new float[width];
        for (int i = 0; i < len; i++) {
            for (int k = 0; k < 3; k++) {
                float sum = 0;
                for (int j = 0; j < width; j++) {
                    float v = s[Math.max(0, Math.min(len - 1, i - half + j))][k];
                    window[j] = v;
                    sum += v;
                }
                if (median) {
                    Arrays.sort(window);
                    out[i][k] = window[half];
                } else {
                    out[i][k] = sum / width;
                }
            }
        }
        return out;
    }

    /** How many places along an edge are within NEAR of its smoothed self. */
    private static int near(float[][] raw, float[][] smooth) {
        int count = 0;
        for (int i = 0; i < raw.length; i++) {
            float dr = raw[i][0] - smooth[i][0], dg = raw[i][1] - smooth[i][1], db = raw[i][2] - smooth[i][2];
            if (dr * dr + dg * dg + db * db <= NEAR * NEAR) count++;
        }
        return count;
    }

    private static float clamp(float v) {
        return v < 0 ? 0 : v > 255 ? 255 : v;
    }

    /**
     * What a glass tile shows: the logo, fitted in the middle (up to 64% of the tile's width and 52% of its height);
     * or, for a banner that's a picture, the banner itself, smaller and rounded; or, for an app with no banner, its
     * icon, a little under half the tile's height.
     */
    static final class Art extends Drawable {
        private final Bitmap logo;
        private final Drawable picture;
        private final boolean icon;
        private final float corner;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final RectF dst = new RectF();
        private final Rect bounds = new Rect();
        private final Path clip = new Path();

        Art(Bitmap logo) {
            this.logo = logo;
            this.picture = null;
            this.icon = false;
            this.corner = 0;
        }

        Art(Drawable picture, boolean icon, float corner) {
            this.logo = null;
            this.picture = picture;
            this.icon = icon;
            this.corner = corner;
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float cx = b.exactCenterX(), cy = b.exactCenterY();
            if (logo != null) {
                float k = Math.min(b.width() * 0.64f / logo.getWidth(), b.height() * 0.52f / logo.getHeight());
                float lw = logo.getWidth() * k, lh = logo.getHeight() * k;
                dst.set(cx - lw / 2, cy - lh / 2, cx + lw / 2, cy + lh / 2);
                c.drawBitmap(logo, null, dst, paint);
            } else if (icon) {
                int s = Math.round(b.height() * 0.46f);
                bounds.set(Math.round(cx - s / 2f), Math.round(cy - s / 2f), Math.round(cx + s / 2f), Math.round(cy + s / 2f));
                picture.setBounds(bounds);
                picture.draw(c);
            } else {
                float pw = b.width() * 0.72f, ph = b.height() * 0.72f;
                dst.set(cx - pw / 2, cy - ph / 2, cx + pw / 2, cy + ph / 2);
                dst.round(bounds);
                clip.reset();
                clip.addRoundRect(dst, corner, corner, Path.Direction.CW);
                c.save();
                c.clipPath(clip);
                picture.setBounds(bounds);
                picture.draw(c);
                c.restore();
            }
        }

        @Override public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            if (picture != null) picture.setAlpha(alpha);
        }

        @Override public void setColorFilter(ColorFilter cf) { }

        @Override @SuppressWarnings("deprecation") public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
