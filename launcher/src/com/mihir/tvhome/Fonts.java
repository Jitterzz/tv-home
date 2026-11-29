package com.mihir.tvhome;

import android.content.Context;
import android.graphics.Typeface;

import java.util.HashMap;
import java.util.Map;

/**
 * Settings > Clock > Font and Screen & text > Text font: a few free Google Fonts that come with Home (assets/fonts, each
 * with its SIL Open Font License), or Android's own. Most of them come in every weight from one file.
 */
final class Fonts {
    private Fonts() { }

    static final String[][] CHOICES = {{"system", "Standard"}, {"outfit", "Outfit"}, {"montserrat", "Montserrat"},
            {"quicksand", "Quicksand"}, {"raleway", "Raleway"}, {"playfair", "Playfair"}, {"orbitron", "Orbitron"},
            {"bebas", "Bebas Neue"}};

    private static final Map<String, Typeface> made = new HashMap<>();

    /** A font at a weight from 100 (thin) to 900 (black); Android's own for "system", or if one won't load. */
    static synchronized Typeface get(Context c, String name, int weight) {
        String key = name + "@" + weight;
        Typeface t = made.get(key);
        if (t != null) return t;
        if (!name.equals("system")) {
            try {
                // The thinnest weights of these fonts are too faint from across a room.
                t = new Typeface.Builder(c.getAssets(), "fonts/" + name + ".ttf")
                        .setFontVariationSettings("'wght' " + Math.max(200, weight)).build();
            } catch (RuntimeException ignored) {
                t = null;
            }
        }
        if (t == null) {
            t = Typeface.create(weight <= 150 ? "sans-serif-thin" : weight <= 350 ? "sans-serif-light"
                    : weight >= 500 ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL);
        }
        made.put(key, t);
        return t;
    }
}
