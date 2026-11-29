package com.mihir.tvhome;

import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.DisplayMetrics;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Pictures made to fill the screen, for Home's background and the screensaver: the built-in photos, the pictures on
 * the TV, and downloaded ones. Everything here but screenSize and canSeeMine blocks, so call it off the main thread.
 */
final class Pictures {
    private Pictures() { }

    /** The screen's long and short side, in pixels. */
    static int[] screenSize(Context c) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        return new int[]{Math.max(dm.widthPixels, dm.heightPixels), Math.min(dm.widthPixels, dm.heightPixels)};
    }

    /** One of the photos that come with Home (assets/wallpapers), at 1/sampleSize of its size. */
    static Bitmap builtIn(Context c, String name, int sampleSize) {
        try (InputStream in = c.getAssets().open("wallpapers/" + name)) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            o.inSampleSize = sampleSize;
            return BitmapFactory.decodeStream(in, null, o);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** A downloaded picture made to fill the screen; null if it's too small to look good on a TV. */
    static Bitmap file(Context c, File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        int w = o.outWidth, h = o.outHeight;
        if (w <= 0 || h <= 0 || Math.max(w, h) < 1000) return null;
        int[] screen = screenSize(c);
        o.inJustDecodeBounds = false;
        o.inSampleSize = sampleFor(w, h, screen[1]);
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
        return b == null ? null : fitToScreen(b, screen[0], screen[1]);
    }

    /** True once Home may read the pictures on the TV (TV-Kit grants it, or Settings > Background asks). */
    static boolean canSeeMine(Context c) {
        return c.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    static Uri mineUri(long id) {
        return ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), id);
    }

    /**
     * The pictures on this TV, newest first: sent with Send Files to TV, saved from a phone, or on a USB drive.
     * Small ones (icons and the like) and screenshots are left out.
     */
    static List<MainActivity.MyPhoto> listMine(Context c) {
        List<MainActivity.MyPhoto> list = new ArrayList<>();
        if (!canSeeMine(c)) return list;
        String[] cols = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_ADDED};
        String where = "(" + MediaStore.MediaColumns.WIDTH + " >= 1000 OR " + MediaStore.MediaColumns.HEIGHT + " >= 1000)"
                + " AND (" + MediaStore.MediaColumns.RELATIVE_PATH + " IS NULL OR "
                + MediaStore.MediaColumns.RELATIVE_PATH + " NOT LIKE '%Screenshots%')";
        try (Cursor cur = c.getContentResolver().query(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
                cols, where, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
            while (cur != null && cur.moveToNext() && list.size() < 500) {
                long taken = cur.getLong(1);
                list.add(new MainActivity.MyPhoto(cur.getLong(0), taken > 0 ? taken : cur.getLong(2) * 1000L));
            }
        } catch (RuntimeException ignored) {
            // No pictures Home can see.
        }
        return list;
    }

    /** One of your pictures, turned the right way up (ImageDecoder reads the camera's rotation, and HEIC too). */
    static Bitmap mine(Context c, long id) throws IOException {
        int[] screen = screenSize(c);
        Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.getContentResolver(), mineUri(id)),
                (decoder, info, src) -> {
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    decoder.setTargetSampleSize(sampleFor(info.getSize().getWidth(), info.getSize().getHeight(), screen[1]));
                });
        return fitToScreen(b, screen[0], screen[1]);
    }

    static int sampleFor(int w, int h, int screenShort) {
        int sample = 1;
        while (Math.min(w, h) / (sample * 2) >= screenShort) sample *= 2;
        return sample;
    }

    /** Fills the screen: cropped if the picture's shape is near the screen's, or whole over a soft, dim copy of itself. */
    static Bitmap fitToScreen(Bitmap photo, int sw, int sh) {
        Bitmap out = Bitmap.createBitmap(sw, sh, Bitmap.Config.RGB_565);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        Rect all = new Rect(0, 0, sw, sh);
        float shape = (float) photo.getWidth() / photo.getHeight(), screen = (float) sw / sh;
        if (Math.abs(shape - screen) / screen < 0.2f) {
            c.drawBitmap(photo, cropRect(photo.getWidth(), photo.getHeight(), screen), all, p);
        } else {
            // Halving again and again averages it out, so the blown-up copy is soft rather than blocky.
            Bitmap soft = photo;
            while (soft.getWidth() > 48 && soft.getHeight() > 48) {
                Bitmap half = Bitmap.createScaledBitmap(soft, soft.getWidth() / 2, soft.getHeight() / 2, true);
                if (soft != photo) soft.recycle();
                soft = half;
            }
            c.drawBitmap(soft, cropRect(soft.getWidth(), soft.getHeight(), screen), all, p);
            if (soft != photo) soft.recycle();
            c.drawColor(0x73000000);
            float s = Math.min((float) sw / photo.getWidth(), (float) sh / photo.getHeight());
            int w = Math.round(photo.getWidth() * s), h = Math.round(photo.getHeight() * s);
            c.drawBitmap(photo, null, new Rect((sw - w) / 2, (sh - h) / 2, (sw + w) / 2, (sh + h) / 2), p);
        }
        photo.recycle();
        return out;
    }

    static Rect cropRect(int w, int h, float shape) {
        if ((float) w / h > shape) {
            int cw = Math.round(h * shape), x = (w - cw) / 2;
            return new Rect(x, 0, x + cw, h);
        }
        int ch = Math.round(w / shape), y = (h - ch) / 2;
        return new Rect(0, y, w, y + ch);
    }

    /** A built-in photo's name from res/values/wallpapers.xml ("01.jpg = Lake Louise, Canada"), or null. */
    static String builtInName(Context c, String file) {
        for (String line : c.getResources().getStringArray(R.array.wallpaper_names)) {
            int eq = line.indexOf('=');
            if (eq > 0 && line.substring(0, eq).trim().equals(file)) return line.substring(eq + 1).trim();
        }
        return null;
    }

    /** Drops credits ("(© Getty Images)") and the odd "(Video)" from a picture's name, and starts it with a capital. */
    static String cleanCaption(String t) {
        if (t == null) return null;
        t = t.replaceAll("\\s*\\([^)]*[©@][^)]*\\)", "").replaceAll("\\s*,?\\s*©.*$", "")
                .replaceAll("(?i)\\s*\\(video\\)", "").replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) return null;
        return Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }
}
