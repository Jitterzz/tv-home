package com.mihir.tvhome;

import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Locale;

/**
 * The weather by the clock (Settings > Clock > Weather). Roughly where the TV is comes from its internet address
 * (GeoJS), at most once a day; the weather there now from Open-Meteo, every 30 minutes while Home is open. Both are
 * free and need no account or key. They're kept in Home's settings, so the screensaver shows them too.
 */
final class Weather {
    private Weather() { }

    static final long EVERY_MS = 30 * 60_000L, RETRY_MS = 5 * 60_000L;
    static final long PLACE_MAX_AGE_MS = 24 * 60 * 60_000L, SHOW_FOR_MS = 3 * 60 * 60_000L;

    /** Fahrenheit where people use it, Celsius elsewhere: the default for Weather. */
    static String defaultUnit() {
        String country = Locale.getDefault().getCountry();
        return country.equals("US") || country.equals("LR") || country.equals("MM") ? "f" : "c";
    }

    /** Fetches the weather now into prefs (weather_temp, weather_code, weather_day, weather_at). Blocks. */
    static void update(SharedPreferences p, boolean fahrenheit) throws IOException, JSONException {
        long now = System.currentTimeMillis();
        if (!p.contains("weather_lat") || now - p.getLong("weather_place_at", 0) > PLACE_MAX_AGE_MS) {
            try {
                JSONObject geo = new JSONObject(Net.text("https://get.geojs.io/v1/ip/geo.json", 65536));
                double lat = number(geo, "latitude"), lon = number(geo, "longitude");
                p.edit().putFloat("weather_lat", (float) lat).putFloat("weather_lon", (float) lon)
                        .putLong("weather_place_at", now).apply();
            } catch (IOException | JSONException e) {
                if (!p.contains("weather_lat")) throw e; // GeoJS didn't answer: yesterday's place will do meanwhile
            }
        }
        String url = String.format(Locale.ROOT, "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f"
                        + "&current=temperature_2m,weather_code,is_day&temperature_unit=%s",
                p.getFloat("weather_lat", 0), p.getFloat("weather_lon", 0), fahrenheit ? "fahrenheit" : "celsius");
        JSONObject current = new JSONObject(Net.text(url, 65536)).getJSONObject("current");
        p.edit().putInt("weather_temp", (int) Math.round(current.getDouble("temperature_2m")))
                .putInt("weather_code", current.getInt("weather_code"))
                .putBoolean("weather_day", current.optInt("is_day", 1) == 1)
                .putString("weather_unit", fahrenheit ? "f" : "c")
                .putLong("weather_at", now).apply();
    }

    /** GeoJS gives its numbers as strings; take either. */
    private static double number(JSONObject o, String key) throws JSONException {
        Object v = o.get(key);
        try {
            return v instanceof Number ? ((Number) v).doubleValue() : Double.parseDouble(String.valueOf(v));
        } catch (NumberFormatException e) {
            throw new JSONException("No " + key);
        }
    }

    /** "72°" if there's recent weather in the unit asked for, else null. */
    static String temperature(SharedPreferences p, String unit) {
        if (!fresh(p, unit)) return null;
        return p.getInt("weather_temp", 0) + "°";
    }

    static boolean fresh(SharedPreferences p, String unit) {
        return !unit.equals("off") && unit.equals(p.getString("weather_unit", ""))
                && System.currentTimeMillis() - p.getLong("weather_at", 0) < SHOW_FOR_MS;
    }

    // ---------------------------------------------------------------- the icon

    static final int CLEAR = 0, PARTLY = 1, CLOUDY = 2, FOG = 3, RAIN = 4, SNOW = 5, STORM = 6;

    /** Open-Meteo's weather codes (WMO), as one of the icons. */
    static int kind(int code) {
        if (code == 0) return CLEAR;
        if (code <= 2) return PARTLY;
        if (code == 3) return CLOUDY;
        if (code == 45 || code == 48) return FOG;
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return SNOW;
        if (code >= 95) return STORM;
        if (code >= 51) return RAIN;
        return CLOUDY;
    }

    /** A plain white weather icon, drawn on a 24-unit grid: sun or moon, cloud, rain, snow, storm or fog. */
    static final class Icon extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int kind = CLEAR;
        private boolean day = true;

        Icon() {
            fill.setColor(0xF2FFFFFF);
            stroke.setColor(0xF2FFFFFF);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeWidth(1.6f);
            fill.setShadowLayer(1.2f, 0, 0.4f, 0x80000000);
            stroke.setShadowLayer(1.2f, 0, 0.4f, 0x80000000);
        }

        void set(int code, boolean isDay) {
            kind = kind(code);
            day = isDay;
            invalidateSelf();
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height()) / 24f;
            c.save();
            c.translate(b.exactCenterX() - 12 * s, b.exactCenterY() - 12 * s);
            c.scale(s, s);
            switch (kind) {
                case CLEAR:
                    if (day) sun(c, 12, 12, 4.6f, null); else c.drawPath(moon(12, 12, 7.5f), fill);
                    break;
                case PARTLY: {
                    Path cloud = cloud(14, 16.5f, 0.85f);
                    if (day) sun(c, 9, 8.5f, 3.6f, cloud(14, 16.5f, 1.08f));
                    else {
                        Path m = moon(9.5f, 9, 5.6f);
                        m.op(cloud(14, 16.5f, 1.08f), Path.Op.DIFFERENCE);
                        c.drawPath(m, fill);
                    }
                    c.drawPath(cloud, fill);
                    break;
                }
                case CLOUDY:
                    c.drawPath(cloud(12, 14.5f, 1.05f), fill);
                    break;
                case FOG:
                    for (int i = 0; i < 4; i++) c.drawLine(4 + (i % 2) * 2, 7 + i * 3.6f, 20 - ((i + 1) % 2) * 2, 7 + i * 3.6f, stroke);
                    break;
                case RAIN:
                    c.drawPath(cloud(12, 11.5f, 0.95f), fill);
                    for (int i = 0; i < 3; i++) c.drawLine(8.5f + i * 3.5f, 17.5f, 7.5f + i * 3.5f, 21, stroke);
                    break;
                case SNOW:
                    c.drawPath(cloud(12, 11.5f, 0.95f), fill);
                    for (int i = 0; i < 3; i++) c.drawCircle(8.5f + i * 3.5f, 19 + (i % 2) * 1.6f, 1.1f, fill);
                    break;
                default: { // storm
                    c.drawPath(cloud(12, 11, 0.95f), fill);
                    Path bolt = new Path();
                    bolt.moveTo(12.5f, 15.5f);
                    bolt.lineTo(9.5f, 19.5f);
                    bolt.lineTo(12, 19.5f);
                    bolt.lineTo(10.5f, 23);
                    bolt.lineTo(15, 18);
                    bolt.lineTo(12.5f, 18);
                    bolt.lineTo(14, 15.5f);
                    bolt.close();
                    c.drawPath(bolt, fill);
                }
            }
            c.restore();
        }

        /** A sun: a disc with eight rays, minus whatever's in front of it (a cloud, with a little gap). */
        private void sun(Canvas c, float x, float y, float r, Path front) {
            Path disc = new Path();
            disc.addCircle(x, y, r, Path.Direction.CW);
            Path rays = new Path();
            for (int i = 0; i < 8; i++) {
                double t = Math.toRadians(i * 45);
                float sx = (float) Math.sin(t), sy = (float) Math.cos(t);
                rays.moveTo(x + sx * (r + 2), y + sy * (r + 2));
                rays.lineTo(x + sx * (r + 4.2f), y + sy * (r + 4.2f));
            }
            if (front != null) {
                disc.op(front, Path.Op.DIFFERENCE);
                c.save();
                c.clipOutPath(front);
                c.drawPath(rays, stroke);
                c.restore();
            } else {
                c.drawPath(rays, stroke);
            }
            c.drawPath(disc, fill);
        }

        /** A crescent moon. */
        private static Path moon(float x, float y, float r) {
            Path m = new Path();
            m.addCircle(x, y, r, Path.Direction.CW);
            Path bite = new Path();
            bite.addCircle(x + r * 0.55f, y - r * 0.35f, r * 0.82f, Path.Direction.CW);
            m.op(bite, Path.Op.DIFFERENCE);
            return m;
        }

        /** A cloud centred on x, y: three bumps on a rounded base, one shape so it draws evenly. */
        private static Path cloud(float x, float y, float k) {
            Path p = new Path();
            p.addRoundRect(new RectF(-8, -1, 8, 5), 3, 3, Path.Direction.CW);
            Path bump = new Path();
            bump.addCircle(-4, 0, 4, Path.Direction.CW);
            p.op(bump, Path.Op.UNION);
            bump.reset();
            bump.addCircle(1.5f, -2.5f, 5.5f, Path.Direction.CW);
            p.op(bump, Path.Op.UNION);
            bump.reset();
            bump.addCircle(5.5f, 0.5f, 3.6f, Path.Direction.CW);
            p.op(bump, Path.Op.UNION);
            Matrix m = new Matrix();
            m.setScale(k, k);
            m.postTranslate(x, y);
            p.transform(m);
            return p;
        }

        @Override public void setAlpha(int alpha) {
            fill.setAlpha(alpha);
            stroke.setAlpha(alpha);
        }

        @Override public void setColorFilter(ColorFilter cf) { }

        @Override @SuppressWarnings("deprecation") public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
