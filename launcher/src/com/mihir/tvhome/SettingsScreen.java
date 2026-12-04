package com.mihir.tvhome;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Settings, full screen. MainActivity shrinks Home into a live preview on the left; this is the glass panel on the
 * right: the sections, then a section's settings, then one setting's choices. Moving onto a choice shows it on the
 * preview straight away; OK keeps it, and Back (or Left) leaves Home as it was. Nothing is saved until OK.
 */
final class SettingsScreen extends FrameLayout {

    /** A setting: where it's kept, its choices ({id, name} or {id, name, a line about it}) and its default. */
    static final class Item {
        final String name, key, def;
        final String[][] options;
        Runnable action;                          // a row that does something instead of having choices
        Supplier<String> value;                   // what an action row shows on its right
        Map<String, Map<String, String>> looks;   // Look: each choice sets several settings at once
        boolean fonts;                            // the choices are fonts, each shown in itself
        boolean swatches;                         // the choices are colours, each with a dot
        String hint;                              // a line under the title on the choices page
        boolean plain;                            // an action row with no › (Reset everything, Cancel)

        Item(String name, String key, String[][] options, String def) {
            this.name = name;
            this.key = key;
            this.options = options;
            this.def = def;
        }

        static final String[][] ON_OFF = {{"true", "On"}, {"false", "Off"}};

        static Item onOff(String name, String key, boolean def) {
            return new Item(name, key, ON_OFF, String.valueOf(def));
        }

        static Item action(String name, Supplier<String> value, Runnable action) {
            Item it = new Item(name, null, null, null);
            it.value = value;
            it.action = action;
            return it;
        }

        String choiceName(String id) {
            if (options != null) for (String[] o : options) if (o[0].equals(id)) return o[1];
            return id;
        }
    }

    /** A section of the first page: its glyph, name and a line saying how it's set now. */
    static final class Section {
        final String name, glyph;
        final Supplier<String> summary;
        final List<Item> items = new ArrayList<>();
        Runnable open;   // a section that's its own screen (Background)
        Item direct;     // a section that's a single setting (Look): its choices open straight away
        String note;     // a line under the section's title

        Section(String name, String glyph, Supplier<String> summary) {
            this.name = name;
            this.glyph = glyph;
            this.summary = summary;
        }
    }

    /** What Settings needs from Home. */
    interface Host {
        String saved(Item item);                    // the kept choice's id
        void preview(Map<String, String> values);   // show these on the preview, keeping nothing
        void keep(Map<String, String> values);      // keep them
        void leave();                               // back to what's kept, after any preview
        void close();                               // Back on the first page
        Typeface font(String font, int weight);     // a font choice in its own font
        int swatch(String color);                   // a colour choice's colour
    }

    private final Host host;
    private final List<Section> sections;
    private final LinearLayout list;
    private final ScrollView scroller;
    private final TextView crumb, title, hint, footer;
    private final List<View> rows = new ArrayList<>();
    private Section section;     // the open section, or null on the first page
    private Item item;           // the setting whose choices are showing, or null

    SettingsScreen(Context c, Host host, List<Section> sections, float previewLeft, float previewTop) {
        super(c);
        this.host = host;
        this.sections = sections;
        setClipChildren(false);

        // Over the preview's top left corner: what it is.
        TextView label = text(10, "sans-serif-medium", 0x99FFFFFF);
        label.setText("LIVE PREVIEW");
        label.setLetterSpacing(0.22f);
        LayoutParams lp = new LayoutParams(-2, -2, Gravity.START | Gravity.TOP);
        lp.leftMargin = Math.round(previewLeft) + dp(4);
        lp.topMargin = Math.max(dp(12), Math.round(previewTop) - dp(26));
        addView(label, lp);

        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(26), dp(18), dp(20));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(26));
        bg.setColor(0xEB141418);
        bg.setStroke(dp(1), 0x1FFFFFFF);
        panel.setBackground(bg);
        panel.setElevation(dp(20));
        LayoutParams pp = new LayoutParams(dp(PANEL_DP), -1, Gravity.END);
        pp.setMargins(0, dp(28), dp(28), dp(28));
        addView(panel, pp);

        crumb = text(10, "sans-serif-medium", 0x80FFFFFF);
        crumb.setLetterSpacing(0.2f);
        crumb.setSingleLine(true);
        crumb.setEllipsize(TextUtils.TruncateAt.END);
        crumb.setPadding(dp(10), 0, dp(10), 0);
        panel.addView(crumb);
        title = text(26, "sans-serif-light", 0xFFFFFFFF);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(10), dp(2), dp(10), 0);
        panel.addView(title);
        hint = text(12, "sans-serif", 0x99FFFFFF);
        hint.setPadding(dp(10), dp(6), dp(10), 0);
        hint.setLineSpacing(dp(2), 1f);
        panel.addView(hint);

        scroller = new ScrollView(c);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroller.setClipToPadding(false);
        scroller.setPadding(0, dp(8), 0, dp(8));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, 0, 1f);
        sp.topMargin = dp(12);
        panel.addView(scroller, sp);
        list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        scroller.addView(list, new LayoutParams(-1, -2));

        footer = text(11, "sans-serif-medium", 0x73FFFFFF);
        footer.setLetterSpacing(0.08f);
        footer.setPadding(dp(10), dp(10), dp(10), 0);
        panel.addView(footer);
    }

    static final int PANEL_DP = 330;

    /** The first page, on section number focus. */
    void open(int focus) {
        showSections(focus);
    }

    /** The page that's showing, drawn again (after Your name, say), with focus where it was. */
    void refresh() {
        int at = Math.max(0, rows.indexOf(findFocus()));
        if (item != null) showChoices(section, item, at);
        else if (section != null) showSection(section, at);
        else showSections(at);
    }

    /** Back: from choices to their section (Home left as it was), from a section to the first page, then closed. */
    boolean back() {
        if (item != null) {
            Item was = item;
            Section from = section;
            host.leave();
            if (from.direct != null) showSections(sections.indexOf(from));
            else showSection(from, from.items.indexOf(was));
        } else if (section != null) {
            showSections(sections.indexOf(section));
        } else {
            host.close();
        }
        return true;
    }

    // ---------------------------------------------------------------- pages

    private void showSections(int focus) {
        section = null;
        item = null;
        page("HOME", "Settings", "Changes show on Home before you keep them.", "OK  OPEN      BACK  CLOSE");
        for (Section s : sections) {
            View r = row(s.glyph, s.name, s.summary == null ? null : s.summary.get(), null, true, false, 54);
            r.setOnClickListener(v -> {
                if (s.open != null) s.open.run();
                else if (s.direct != null) showChoices(s, s.direct, -1);
                else showSection(s, 0);
            });
            add(r);
        }
        finish(focus);
    }

    private void showSection(Section s, int focus) {
        section = s;
        item = null;
        page("SETTINGS", s.name, s.note, "OK  OPEN      BACK  SETTINGS");
        for (Item it : s.items) {
            String value = it.action != null ? (it.value == null ? null : it.value.get()) : it.choiceName(host.saved(it));
            View r = row(null, it.name, null, value, !it.plain, false, 52);
            r.setOnClickListener(v -> {
                if (it.action != null) it.action.run();
                else showChoices(s, it, -1);
            });
            add(r);
        }
        finish(focus);
    }

    /** One setting's choices; focus -1 starts on the kept one. Moving onto a choice previews it. */
    private void showChoices(Section s, Item it, int focus) {
        section = s;
        item = it;
        String kept = host.saved(it);
        String crumbs = s.direct != null ? "SETTINGS" : "SETTINGS  ·  " + s.name.toUpperCase(Locale.getDefault());
        page(crumbs, it.name, it.hint != null ? it.hint : "Move onto one to see it on Home.", "OK  KEEP      BACK  LEAVE AS IT WAS");
        int start = 0;
        for (int i = 0; i < it.options.length; i++) {
            String[] o = it.options[i];
            boolean isKept = o[0].equals(kept);
            if (isKept) start = i;
            View r = row(null, o[1], o.length > 2 ? o[2] : null, null, false, isKept, o.length > 2 ? 58 : 48);
            if (it.fonts) ((TextView) r.findViewWithTag("name")).setTypeface(host.font(o[0], 500));
            if (it.swatches) swatch((LinearLayout) r, host.swatch(o[0]));
            Map<String, String> values = values(it, o[0]);
            OnFocusChangeListener look = r.getOnFocusChangeListener();
            r.setOnFocusChangeListener((v, has) -> {
                look.onFocusChange(v, has);
                if (has) host.preview(values);
            });
            r.setOnClickListener(v -> {
                host.keep(values);
                if (s.direct != null) showSections(sections.indexOf(s));
                else showSection(s, s.items.indexOf(it));
            });
            add(r);
        }
        finish(focus >= 0 ? focus : start);
    }

    private static Map<String, String> values(Item it, String choice) {
        if (it.looks != null) {
            Map<String, String> look = it.looks.get(choice);
            return look != null ? look : Collections.emptyMap();
        }
        return Collections.singletonMap(it.key, choice);
    }

    // ---------------------------------------------------------------- parts

    private void page(String crumbText, String titleText, String hintText, String footerText) {
        list.removeAllViews();
        rows.clear();
        crumb.setText(crumbText);
        title.setText(titleText);
        hint.setText(hintText == null ? "" : hintText);
        hint.setVisibility(hintText == null || hintText.isEmpty() ? View.GONE : View.VISIBLE);
        footer.setText(footerText);
    }

    private void add(View r) {
        list.addView(r, new LinearLayout.LayoutParams(-1, r.getLayoutParams().height));
        rows.add(r);
    }

    private void finish(int focus) {
        for (int i = 0; i < rows.size(); i++) {
            View r = rows.get(i);
            r.setNextFocusUpId(rows.get(Math.max(0, i - 1)).getId());
            r.setNextFocusDownId(rows.get(Math.min(rows.size() - 1, i + 1)).getId());
        }
        scroller.scrollTo(0, 0);
        list.setAlpha(0f);
        list.setTranslationX(dp(10));
        list.animate().alpha(1f).translationX(0).setInterpolator(new DecelerateInterpolator(2f)).setDuration(180).start();
        if (!rows.isEmpty()) rows.get(Math.max(0, Math.min(focus, rows.size() - 1))).requestFocus();
    }

    /**
     * A row: an optional glyph, a name with an optional line under it, an optional value on the right, then › for
     * rows that open something or ✓ for the kept choice. Focused, it turns white with dark words, like the pills.
     */
    private View row(String glyph, String name, String sub, String value, boolean opens, boolean kept, int heightDp) {
        Context c = getContext();
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(12), 0, dp(14), 0);
        r.setFocusable(true);
        r.setClickable(true);
        r.setId(View.generateViewId());
        r.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(heightDp)));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(0x00FFFFFF);
        r.setBackground(bg);

        GradientDrawable chip = null;
        TextView glyphView = null;
        if (glyph != null) {
            glyphView = text(15, "sans-serif-medium", 0xF2FFFFFF);
            glyphView.setText(glyph);
            glyphView.setGravity(Gravity.CENTER);
            chip = new GradientDrawable();
            chip.setCornerRadius(dp(10));
            chip.setColor(0x17FFFFFF);
            glyphView.setBackground(chip);
            LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(34), dp(34));
            gp.rightMargin = dp(12);
            r.addView(glyphView, gp);
        }

        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView nameView = text(15, "sans-serif-medium", 0xF2FFFFFF);
        nameView.setTag("name");
        nameView.setText(name);
        nameView.setSingleLine(true);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(nameView);
        TextView subView = null;
        if (sub != null && !sub.isEmpty()) {
            subView = text(11.5f, "sans-serif", 0x99FFFFFF);
            subView.setText(sub);
            subView.setSingleLine(true);
            subView.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(subView);
        }
        r.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView valueView = null;
        if (value != null && !value.isEmpty()) {
            valueView = text(13, "sans-serif", 0x99FFFFFF);
            valueView.setText(value);
            valueView.setSingleLine(true);
            valueView.setEllipsize(TextUtils.TruncateAt.END);
            valueView.setMaxWidth(dp(130));
            LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-2, -2);
            vp.leftMargin = dp(10);
            r.addView(valueView, vp);
        }
        TextView end = null;
        if (opens || kept) {
            end = text(opens ? 20 : 15, "sans-serif", opens ? 0x80FFFFFF : 0xF2FFFFFF);
            end.setText(opens ? "›" : "✓");
            LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(-2, -2);
            ep.leftMargin = dp(10);
            r.addView(end, ep);
        }

        final GradientDrawable chipBg = chip;
        final TextView g = glyphView, s = subView, val = valueView, e = end;
        r.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? 0xF2FFFFFF : 0x00FFFFFF);
            nameView.setTextColor(has ? 0xFF111114 : 0xF2FFFFFF);
            if (g != null) g.setTextColor(has ? 0xFF111114 : 0xF2FFFFFF);
            if (chipBg != null) chipBg.setColor(has ? 0x1A000000 : 0x17FFFFFF);
            if (s != null) s.setTextColor(has ? 0xFF55555C : 0x99FFFFFF);
            if (val != null) val.setTextColor(has ? 0xFF55555C : 0x99FFFFFF);
            if (e != null) e.setTextColor(has ? 0xFF111114 : opens ? 0x80FFFFFF : 0xF2FFFFFF);
        });
        // Left goes back a page; Right opens a row that opens something, like OK.
        r.setOnKeyListener((v, code, ev) -> {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT && section != null) {
                if (ev.getAction() == KeyEvent.ACTION_UP) back();
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT && opens) {
                if (ev.getAction() == KeyEvent.ACTION_UP) v.performClick();
                return true;
            }
            return false;
        });
        return r;
    }

    /** A colour choice's dot, before its name. */
    private void swatch(LinearLayout r, int color) {
        View dot = new View(getContext());
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        d.setStroke(dp(1), 0x40FFFFFF);
        dot.setBackground(d);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(14), dp(14));
        lp.rightMargin = dp(12);
        r.addView(dot, 0, lp);
    }

    private TextView text(float sp, String family, int color) {
        TextView t = new TextView(getContext());
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(Typeface.create(family, Typeface.NORMAL));
        t.setTextColor(color);
        t.setIncludeFontPadding(true);
        return t;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
