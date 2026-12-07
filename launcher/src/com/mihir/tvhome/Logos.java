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
 * across the banner (a Coons patch), so a plain colour and a gradient both come out clean. Then a soft change inside
 * the banner that the edges don't show, like a gloss across a dark banner, is added to it from the pixels round the
 * logo. At the logo's edge, how much is logo is measured against the logo's own colour close by, so no rim of the old
 * background is left round it (a pink ring round a red button). A banner with busy edges (a photo), or one whose
 * "logo" fills it, is a picture: the tile shows the banner smaller instead (Art).
 * Dark greys in a logo turn light, so a black wordmark from a white banner can be read on dark glass; but what's
 * inside a solid shape stays as the banner has it, a cat's dark eyes or YouTube's white play sign (keepInside).
 * The numbers were tried by running this class on a computer over the banners from David's TVs (and a glossy dark
 * one rebuilt from a photo of his TV).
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
    private static final float SURE = 90f;            // this far from the patch is logo for sure, gloss or not
    private static final int GLOSS = 10;              // how far round (in pixels, twice over) a gloss is gathered from
    private static final int RIM = 2;                 // pixels this near a sure part of the logo aren't gloss
    private static final int EDGE_REACH = 3;          // how far from an edge pixel the logo's inside colour is looked for
    private static final int HOLE_SHAPE = 300;        // a shape this big (pixels) or bigger can have holes filled...
    private static final float HOLE_THICK = 12f;      // ...if it's this thick somewhere (a head or a button, not a
    private static final float HOLE_SQUARE = 1.6f;    // letter's stroke), about as wide as tall (not a word)...
    private static final float HOLE_MAX = 0.15f;      // ...and the hole is at most this much of it, like a cat's eyes
    private static final int SPECK_GAP = 4;           // parts of a logo this close (pixels each way) are one group
    private static final float SPECK_MAX = 0.08f;     // a group under this much of the biggest is a stray bit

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
        float[] r = new float[n], g = new float[n], b = new float[n], key = new float[n], alpha = key;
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
            float[] c00 = new float[3], c10 = new float[3], c01 = new float[3], c11 = new float[3];
            for (int k = 0; k < 3; k++) { // the corners, where two edges meet
                c00[k] = (t[0][k] + l[0][k]) / 2;
                c10[k] = (t[w - 1][k] + ri[0][k]) / 2;
                c01[k] = (bo[0][k] + l[h - 1][k]) / 2;
                c11[k] = (bo[w - 1][k] + ri[h - 1][k]) / 2;
            }
            float[][] bg = new float[3][n];
            for (int y = 0; y < h; y++) {
                float v = y / (float) (h - 1);
                for (int x = 0; x < w; x++) {
                    float u = x / (float) (w - 1);
                    for (int k = 0; k < 3; k++) {
                        bg[k][y * w + x] = (1 - v) * t[x][k] + v * bo[x][k] + (1 - u) * l[y][k] + u * ri[y][k]
                                - ((1 - u) * (1 - v) * c00[k] + u * (1 - v) * c10[k] + (1 - u) * v * c01[k] + u * v * c11[k]);
                    }
                }
            }
            float[][] rgb = {r, g, b};
            gloss(rgb, bg, w, h);
            gloss(rgb, bg, w, h); // again, with the logo now told apart from the gloss better
            float[] d = new float[n], around = new float[2];
            alpha = new float[n];
            for (int i = 0; i < n; i++) d[i] = distance(rgb, bg, i);
            // The logo's inside: pixels that, with all those touching them, are logo for sure.
            boolean[] inside = new boolean[n];
            for (int i = 0; i < n; i++) {
                around(d, i, w, h, 1, around);
                inside[i] = around[0] > KEY_LO + KEY_SPAN;
            }
            float[] fill = new float[3];
            for (int i = 0; i < n; i++) {
                float seen = (px[i] >>> 24) / 255f;
                float a = Math.max(0f, Math.min(1f, (d[i] - KEY_LO) / KEY_SPAN));
                key[i] = a * seen; // what the tests below go by
                float part = a, shown = a;
                if (a > 0f && !inside[i] && insideColour(rgb, inside, i, w, h, fill)) {
                    // The edge of a solid part of the logo: how much of the pixel is logo, measured against the
                    // colour inside it, not a fixed step. A blend half way to a red button is half red, not a solid
                    // pink, so no rim of the old background is left round it. Shown a little fuller, so it keeps its
                    // weight. (Thin lines, with no inside, stay as they were.)
                    float fr = fill[0] - bg[0][i], fg = fill[1] - bg[1][i], fb = fill[2] - bg[2][i];
                    float len = fr * fr + fg * fg + fb * fb;
                    if (len > (KEY_LO + KEY_SPAN) * (KEY_LO + KEY_SPAN)) {
                        float along = ((r[i] - bg[0][i]) * fr + (g[i] - bg[1][i]) * fg + (b[i] - bg[2][i]) * fb) / len;
                        part = Math.max(0f, Math.min(1f, along));
                        shown = 1f - (1f - part) * (1f - part);
                    }
                }
                alpha[i] = shown * seen;
                // Part logo, part background: take the background's share out of its colour.
                float safe = Math.max(part, 0.001f);
                r[i] = clamp((r[i] - bg[0][i] * (1 - part)) / safe);
                g[i] = clamp((g[i] - bg[1][i] * (1 - part)) / safe);
                b[i] = clamp((b[i] - bg[2][i] * (1 - part)) / safe);
            }
        }

        int[] box = box(key, w, h);
        if (box == null) return null;
        int x0 = box[0], y0 = box[1], x1 = box[2], y1 = box[3];
        int bw = x1 - x0, bh = y1 - y0;
        double total = 0;
        for (int i = 0; i < n; i++) total += key[i];
        if (bw * bh < MIN_AREA * n) return null;                 // nothing much there
        if (total / n > MAX_FILL) return null;                   // it fills the banner
        if (bw >= BOX_W * w && bh >= BOX_H * h) return null;     // it spreads edge to edge: a picture
        int solid = 0, soft = 0;
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
            float a = key[y * w + x];
            if (a > 0.08f) { solid++; if (a < 0.92f) soft++; }
        }
        if (soft > MAX_SOFT * Math.max(1, solid)) return null;   // mostly half-see-through: a picture too

        // A logo: without the stray bits round it, in the box of what's left, so it sits in the middle of its tile.
        dropSpecks(key, alpha, w, h);
        box = box(key, w, h);
        if (box == null) return null;
        x0 = box[0];
        y0 = box[1];
        x1 = box[2];
        y1 = box[3];
        bw = x1 - x0;
        bh = y1 - y0;
        boolean[] kept = keepInside(px, alpha, r, g, b, w, h);
        int[] out = new int[bw * bh];
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
            int i = y * w + x;
            float cr = r[i], cg = g[i], cb = b[i];
            float mx = Math.max(cr, Math.max(cg, cb)), mn = Math.min(cr, Math.min(cg, cb));
            float sat = mx > 0 ? (mx - mn) / Math.max(mx, 1f) : 0f;
            float lum = 0.2126f * cr + 0.7152f * cg + 0.0722f * cb;
            if (!kept[i] && sat < 0.3f && lum < 150f) cr = cg = cb = 255f - lum * 0.35f; // dark greys turn light
            int a = Math.round(alpha[i] * 255f);
            out[(y - y0) * bw + (x - x0)] = a << 24 | Math.round(cr) << 16 | Math.round(cg) << 8 | Math.round(cb);
        }
        size[0] = bw;
        size[1] = bh;
        return out;
    }

    /**
     * Keeps the insides of shapes as the banner has them. A hole the background's colour left inside a solid shape
     * (a cat's dark eyes, the white play sign in YouTube's red button) is filled again with the banner's own colours,
     * its edge too: a hole is a see-through part the banner's edge can't be reached from, and it's only filled when
     * the shape round it is big, thick somewhere and about as wide as tall (a head or a button, not a word, so the
     * insides of letters stay see-through) and much bigger than the hole. And dark details that sit inside a lighter
     * shape (eyes drawn in black, "PRO" on a yellow badge) stay dark instead of turning light like a black wordmark.
     * Returns which pixels keep the banner's own colours.
     */
    private static boolean[] keepInside(int[] px, float[] alpha, float[] r, float[] g, float[] b, int w, int h) {
        int n = w * h;
        boolean[] kept = new boolean[n];
        // The see-through pixels reachable from the banner's edge are outside; any others are in holes.
        byte[] kind = new byte[n]; // 0 solid, 1 see-through, 2 outside
        for (int i = 0; i < n; i++) if (alpha[i] < 0.5f) kind[i] = 1;
        int[] queue = new int[n];
        int head = 0, tail = 0;
        for (int i = 0; i < n; i++) {
            int x = i % w, y = i / w;
            if ((x == 0 || y == 0 || x == w - 1 || y == h - 1) && kind[i] == 1) { kind[i] = 2; queue[tail++] = i; }
        }
        while (head < tail) {
            int i = queue[head++], x = i % w, y = i / w;
            if (x > 0 && kind[i - 1] == 1) { kind[i - 1] = 2; queue[tail++] = i - 1; }
            if (x < w - 1 && kind[i + 1] == 1) { kind[i + 1] = 2; queue[tail++] = i + 1; }
            if (y > 0 && kind[i - w] == 1) { kind[i - w] = 2; queue[tail++] = i - w; }
            if (y < h - 1 && kind[i + w] == 1) { kind[i + w] = 2; queue[tail++] = i + w; }
        }
        // The solid shapes (8-connected), how big each is, and how far each pixel is from its edge (chamfer 3-4).
        int[] shape = new int[n];
        java.util.Arrays.fill(shape, -1);
        int shapes = 0;
        int[] area = new int[n], wide = new int[n], tall = new int[n];
        for (int i = 0; i < n; i++) {
            if (kind[i] != 0 || shape[i] >= 0) continue;
            head = 0;
            tail = 0;
            queue[tail++] = i;
            shape[i] = shapes;
            while (head < tail) {
                int j = queue[head++], x = j % w, y = j / w;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int xx = x + dx, yy = y + dy;
                    if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue;
                    int k = yy * w + xx;
                    if (kind[k] == 0 && shape[k] < 0) { shape[k] = shapes; queue[tail++] = k; }
                }
            }
            int left = w, right = 0, top = h, bottom = 0;
            for (int q = 0; q < tail; q++) {
                int x = queue[q] % w, y = queue[q] / w;
                left = Math.min(left, x);
                right = Math.max(right, x);
                top = Math.min(top, y);
                bottom = Math.max(bottom, y);
            }
            wide[shapes] = right - left + 1;
            tall[shapes] = bottom - top + 1;
            area[shapes++] = tail;
        }
        float[] depth = new float[n];
        float far = 1e9f;
        for (int i = 0; i < n; i++) depth[i] = kind[i] == 0 ? far : 0f;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = y * w + x;
            if (depth[i] == 0f) continue;
            float d = Math.min(x > 0 ? depth[i - 1] + 3 : 3, y > 0 ? depth[i - w] + 3 : 3);
            if (x > 0 && y > 0) d = Math.min(d, depth[i - w - 1] + 4);
            if (x < w - 1 && y > 0) d = Math.min(d, depth[i - w + 1] + 4);
            depth[i] = Math.min(depth[i], d);
        }
        for (int y = h - 1; y >= 0; y--) for (int x = w - 1; x >= 0; x--) {
            int i = y * w + x;
            if (depth[i] == 0f) continue;
            float d = Math.min(x < w - 1 ? depth[i + 1] + 3 : 3, y < h - 1 ? depth[i + w] + 3 : 3);
            if (x < w - 1 && y < h - 1) d = Math.min(d, depth[i + w + 1] + 4);
            if (x > 0 && y < h - 1) d = Math.min(d, depth[i + w - 1] + 4);
            depth[i] = Math.min(depth[i], d);
        }
        float[] thick = new float[shapes];
        for (int i = 0; i < n; i++) if (shape[i] >= 0) thick[shape[i]] = Math.max(thick[shape[i]], depth[i] / 3f);
        // Each hole: the shape round it (the one it touches most), and whether to fill it.
        boolean[] seen = new boolean[n];
        int[] touch = new int[Math.max(1, shapes)];
        for (int i = 0; i < n; i++) {
            if (kind[i] != 1 || seen[i]) continue;
            head = 0;
            tail = 0;
            queue[tail++] = i;
            seen[i] = true;
            while (head < tail) {
                int j = queue[head++], x = j % w, y = j / w;
                int[] next = {x > 0 ? j - 1 : -1, x < w - 1 ? j + 1 : -1, y > 0 ? j - w : -1, y < h - 1 ? j + w : -1};
                for (int k : next) {
                    if (k < 0) continue;
                    if (kind[k] == 1 && !seen[k]) { seen[k] = true; queue[tail++] = k; }
                    else if (kind[k] == 0) touch[shape[k]]++;
                }
            }
            int best = -1;
            for (int sIdx = 0; sIdx < shapes; sIdx++) {
                if (touch[sIdx] > 0 && (best < 0 || touch[sIdx] > touch[best])) best = sIdx;
                touch[sIdx] = 0;
            }
            if (best < 0 || area[best] < HOLE_SHAPE || thick[best] < HOLE_THICK || tail > HOLE_MAX * area[best]
                    || wide[best] > HOLE_SQUARE * tall[best] || tall[best] > HOLE_SQUARE * wide[best]) continue;
            // Fill it, and its soft edge (not where it also meets the outside), with the banner's own colours.
            for (int q = 0; q < tail; q++) {
                int j = queue[q], x = j % w, y = j / w;
                for (int dy = -2; dy <= 2; dy++) for (int dx = -2; dx <= 2; dx++) {
                    int xx = x + dx, yy = y + dy;
                    if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue;
                    int k = yy * w + xx;
                    if (kept[k] || (kind[k] == 0 && alpha[k] >= 0.999f) || nearOutside(kind, xx, yy, w, h)) continue;
                    int c = px[k];
                    alpha[k] = (c >>> 24) / 255f;
                    r[k] = (c >> 16) & 255;
                    g[k] = (c >> 8) & 255;
                    b[k] = c & 255;
                    kept[k] = true;
                }
            }
        }
        // Dark details: each patch of solid dark grey (what would turn light) that touches nothing see-through.
        java.util.Arrays.fill(seen, false);
        for (int i = 0; i < n; i++) {
            if (seen[i] || !darkGrey(alpha, r, g, b, kept, i)) continue;
            head = 0;
            tail = 0;
            queue[tail++] = i;
            seen[i] = true;
            boolean outside = false;
            while (head < tail) {
                int j = queue[head++], x = j % w, y = j / w;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int xx = x + dx, yy = y + dy;
                    if (xx < 0 || yy < 0 || xx >= w || yy >= h) { outside = true; continue; }
                    int k = yy * w + xx;
                    if (kind[k] != 0 && !kept[k]) outside = true; // at the logo's edge, or a letter's inside
                    else if (!seen[k] && darkGrey(alpha, r, g, b, kept, k)) { seen[k] = true; queue[tail++] = k; }
                }
            }
            if (!outside) for (int q = 0; q < tail; q++) kept[queue[q]] = true;
        }
        return kept;
    }

    /** A pixel of the logo that would turn light: solid enough, grey and dark (see the end of cutPixels). */
    private static boolean darkGrey(float[] alpha, float[] r, float[] g, float[] b, boolean[] kept, int i) {
        if (kept[i] || alpha[i] < 0.5f) return false;
        float mx = Math.max(r[i], Math.max(g[i], b[i])), mn = Math.min(r[i], Math.min(g[i], b[i]));
        float sat = mx > 0 ? (mx - mn) / Math.max(mx, 1f) : 0f;
        return sat < 0.3f && 0.2126f * r[i] + 0.7152f * g[i] + 0.0722f * b[i] < 150f;
    }

    private static boolean nearOutside(byte[] kind, int x, int y, int w, int h) {
        for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
            int xx = x + dx, yy = y + dy;
            if (xx >= 0 && yy >= 0 && xx < w && yy < h && kind[yy * w + xx] == 2) return true;
        }
        return false;
    }

    /** The logo's box, {left, top, right, bottom}: rows and columns with at least two solid pixels; null if none. */
    private static int[] box(float[] key, int w, int h) {
        int y0 = -1, y1 = -1, x0 = -1, x1 = -1;
        int[] perCol = new int[w];
        for (int y = 0; y < h; y++) {
            int inRow = 0;
            for (int x = 0; x < w; x++) {
                if (key[y * w + x] > 0.4f) { inRow++; perCol[x]++; }
            }
            if (inRow >= 2) { if (y0 < 0) y0 = y; y1 = y + 1; }
        }
        for (int x = 0; x < w; x++) if (perCol[x] >= 2) { if (x0 < 0) x0 = x; x1 = x + 1; }
        return y0 < 0 || x0 < 0 ? null : new int[]{x0, y0, x1, y1};
    }

    /**
     * Drops stray bits the background left far from the logo, a sparkle or the bright edge of a gloss, so they don't
     * show and don't push the logo off the middle of its tile. Parts within SPECK_GAP of each other are one group (the
     * letters of a word, an icon and its name, the dot on an i); a group under SPECK_MAX of the biggest goes.
     */
    private static void dropSpecks(float[] key, float[] alpha, int w, int h) {
        int n = w * h;
        boolean[] near = new boolean[n];
        for (int i = 0; i < n; i++) {
            if (key[i] < 0.15f) continue;
            int x = i % w, y = i / w;
            for (int yy = Math.max(0, y - SPECK_GAP); yy <= Math.min(h - 1, y + SPECK_GAP); yy++) {
                for (int xx = Math.max(0, x - SPECK_GAP); xx <= Math.min(w - 1, x + SPECK_GAP); xx++) near[yy * w + xx] = true;
            }
        }
        int[] group = new int[n], queue = new int[n];
        java.util.Arrays.fill(group, -1);
        float[] mass = new float[n];
        int groups = 0;
        for (int i = 0; i < n; i++) {
            if (!near[i] || group[i] >= 0) continue;
            int head = 0, tail = 0;
            queue[tail++] = i;
            group[i] = groups;
            float m = 0f;
            while (head < tail) {
                int j = queue[head++], x = j % w, y = j / w;
                m += key[j];
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int xx = x + dx, yy = y + dy;
                    if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue;
                    int k = yy * w + xx;
                    if (near[k] && group[k] < 0) { group[k] = groups; queue[tail++] = k; }
                }
            }
            mass[groups++] = m;
        }
        float biggest = 0f;
        for (int g = 0; g < groups; g++) biggest = Math.max(biggest, mass[g]);
        for (int i = 0; i < n; i++) {
            if (group[i] >= 0 && mass[group[i]] < SPECK_MAX * biggest) {
                key[i] = 0f;
                alpha[i] = 0f;
            }
        }
    }

    /** How far pixel i is from the background, in RGB. */
    private static float distance(float[][] rgb, float[][] bg, int i) {
        float dr = rgb[0][i] - bg[0][i], dg = rgb[1][i] - bg[1][i], db = rgb[2][i] - bg[2][i];
        return (float) Math.sqrt(dr * dr + dg * dg + db * db);
    }

    /**
     * Adds to the background what the edges can't show: a soft change inside the banner, like a gloss or a glow across
     * it. The pixels that aren't logo for sure (nor next to it) give how far they are from the background; that's
     * smoothed and filled in under the logo from round it. Where there's little background round, as in the middle of
     * a big logo, the patch stays as it was.
     */
    private static void gloss(float[][] rgb, float[][] bg, int w, int h) {
        int n = w * h;
        boolean[] sure = new boolean[n];
        for (int i = 0; i < n; i++) sure[i] = distance(rgb, bg, i) > SURE;
        float[] weight = new float[n], tmp = new float[n];
        float[][] diff = new float[3][n];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                boolean near = false;
                for (int dy = -RIM; dy <= RIM && !near; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= h) continue;
                    for (int dx = -RIM; dx <= RIM; dx++) {
                        int xx = x + dx;
                        if (xx >= 0 && xx < w && sure[yy * w + xx]) { near = true; break; }
                    }
                }
                if (near) continue;
                int i = y * w + x;
                weight[i] = 1f;
                for (int k = 0; k < 3; k++) diff[k][i] = rgb[k][i] - bg[k][i];
            }
        }
        for (int pass = 0; pass < 2; pass++) {
            blur(weight, tmp, w, h);
            for (int k = 0; k < 3; k++) blur(diff[k], tmp, w, h);
        }
        for (int i = 0; i < n; i++) {
            float wt = weight[i];
            if (wt < 0.001f) continue;
            float trust = Math.min(1f, wt / 0.25f);
            for (int k = 0; k < 3; k++) bg[k][i] += diff[k][i] / wt * trust;
        }
    }

    /** A box blur GLOSS pixels each way, along rows and then columns; outside the banner counts as nothing. */
    private static void blur(float[] v, float[] tmp, int w, int h) {
        float scale = 1f / (2 * GLOSS + 1);
        for (int y = 0; y < h; y++) {
            int row = y * w;
            float sum = 0;
            for (int x = -GLOSS; x < w; x++) {
                if (x + GLOSS < w) sum += v[row + x + GLOSS];
                if (x >= 0) tmp[row + x] = sum * scale;
                if (x - GLOSS >= 0) sum -= v[row + x - GLOSS];
            }
        }
        for (int x = 0; x < w; x++) {
            float sum = 0;
            for (int y = -GLOSS; y < h; y++) {
                if (y + GLOSS < h) sum += tmp[(y + GLOSS) * w + x];
                if (y >= 0) v[y * w + x] = sum * scale;
                if (y - GLOSS >= 0) sum -= tmp[(y - GLOSS) * w + x];
            }
        }
    }

    /** The nearest and farthest from the background within reach of pixel i, into out[0] and out[1]. */
    private static void around(float[] d, int i, int w, int h, int reach, float[] out) {
        int x = i % w, y = i / w;
        float lo = Float.MAX_VALUE, hi = 0f;
        for (int dy = -reach; dy <= reach; dy++) {
            int yy = y + dy;
            if (yy < 0 || yy >= h) continue;
            for (int dx = -reach; dx <= reach; dx++) {
                int xx = x + dx;
                if (xx < 0 || xx >= w) continue;
                float v = d[yy * w + xx];
                if (v < lo) lo = v;
                if (v > hi) hi = v;
            }
        }
        out[0] = lo;
        out[1] = hi;
    }

    /** The logo's colour inside, within EDGE_REACH of pixel i (averaged), into out; false if there's no inside near. */
    private static boolean insideColour(float[][] rgb, boolean[] inside, int i, int w, int h, float[] out) {
        int x = i % w, y = i / w, count = 0;
        out[0] = out[1] = out[2] = 0f;
        for (int dy = -EDGE_REACH; dy <= EDGE_REACH; dy++) {
            int yy = y + dy;
            if (yy < 0 || yy >= h) continue;
            for (int dx = -EDGE_REACH; dx <= EDGE_REACH; dx++) {
                int xx = x + dx;
                if (xx < 0 || xx >= w || !inside[yy * w + xx]) continue;
                int j = yy * w + xx;
                out[0] += rgb[0][j];
                out[1] += rgb[1][j];
                out[2] += rgb[2][j];
                count++;
            }
        }
        if (count == 0) return false;
        for (int k = 0; k < 3; k++) out[k] /= count;
        return true;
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
