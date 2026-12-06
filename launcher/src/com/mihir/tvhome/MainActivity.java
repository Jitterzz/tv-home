package com.mihir.tvhome;

import android.animation.ArgbEvaluator;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * Apple TV style home screen: clock top-left, pills top-right, the focused dock app's name over an
 * ambient glow, a dock of pinned apps, and every other app in a grid that scrolls up on Down.
 * Hold OK on an app (or press Menu) to put it in the dock, move it or take it out. Settings has the rest: Background
 * (the built-in photos, the pictures on the TV, online categories from Bing's photo-of-the-day archive, Wikimedia
 * Commons, NASA and public GitHub repos (Backgrounds), moving scenes, or black), Dock, App tiles, Outlines & focus,
 * Clock, Screen & text, Reset Home (which puts all of that back) and shortcuts into the TV's settings. On a TV with
 * inputs, the Inputs pill switches to HDMI and the like. The screensaver (NatureDream) shows the same backgrounds.
 * Plain framework views only (no AndroidX), no background work. Network use: this fork's latest release, checked for a
 * newer version when Home opens (at most every 2 minutes) and every 6 hours while it stays open, and downloaded when
 * Update is pressed; the online backgrounds, listed once a day (the others every 3 days) and downloaded when one is
 * about to show; and the weather (Weather), every 30 minutes while Home is open, unless it's turned off.
 */
public class MainActivity extends Activity {

    // Dock, hidden apps, Live TV and grid width come from res/values/config.xml.
    private String[] dockApps;
    private final Set<String> hidden = new HashSet<>();
    private String liveTvPkg, inputPickerPkg;
    private int cols, configCols; // apps per row in the grid: Settings > App tiles, else config.xml's

    static final class App {
        String pkg, label;
        ComponentName component;
        Drawable art, icon;
        boolean isBanner;
        int color;
        long installed, updated;
    }

    private final Map<String, Integer> colorCache = new HashMap<>();
    private final List<View> dockCards = new ArrayList<>();
    private final List<View> gridCards = new ArrayList<>();
    private final List<View> pills = new ArrayList<>();

    private HomeScrollView scroll;
    private LinearLayout content, dockRow;
    private FrameLayout hero;
    private LinearLayout grid;
    private View glow;
    private ImageView wallBack, wallFront;
    private View gridShade;
    private String[] wallpapers = new String[0];
    private int wallIndex = -1;
    private long wallChangedAt;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable rotateWallpaper = () -> {
        String t = turnsNow();
        if (t != null) nextWallpaper(t);
    };
    private String wantedPhoto = "";        // the photo asked for last: null for black, "" before the first one
    private volatile int photoSeq;          // the newest one asked for wins
    private String turnFor, turnKey;        // what's up from taking turns, and which kind of turns it came from
    private int mineIndex = -1, failures, onlineAsk;
    private long quickFadeUntil;
    private FrameLayout root;
    private TextView greeting, clock, ampm, date, title, wifiPill, settingsPill, appsLabel;
    private int glowColor = 0xFF3A3A3A;
    private ValueAnimator glowAnim;
    private int lastFocusedId = View.NO_ID;
    private boolean firstShow = true;
    private int packageSeq;
    private PopupWindow menuPopup;
    private TextView inputsPill;
    private TvInputManager.TvInputCallback inputWatch;
    // Settings menus: Back in one goes to the menu it came from (unless closed quietly), and while one that changes
    // how tiles look is open, the first dock app shows the focus look.
    private boolean quietDismiss, previewFocus;
    // How many apps the dock holds: Settings > Dock size. Past 8 the banners get too small to read.
    static final int[] DOCK_SIZES = {3, 4, 5, 6, 7, 8};
    static final int DEFAULT_DOCK_SIZE = 6;

    // Updates from the TV: the pill shows once this fork's latest release has a higher versionCode.
    static final long UPDATE_CHECK_EVERY_MS = 2 * 60 * 1000;
    static final long UPDATE_CHECK_IDLE_MS = 6 * 60 * 60 * 1000;
    private TextView updatePill;
    private String updateUrl, updateName;
    private boolean updating;
    private long lastUpdateCheck;
    private volatile boolean lastCheckFailed;
    private final UpdateReceiver.Listener updateListener = (why, cancelled) -> {
        updating = false;
        if (updateUrl != null) updatePill.setText(cancelled ? "↑  Update to " + updateName : "↑  Update failed, try again");
    };

    // Settings > Background: the picker while it's open, and small copies of the photos for its cards.
    private FrameLayout picker;
    private TextView pickerTitle, pickerNote, intervalPill;
    private String cardNote = " ", savedTurnFor, savedTurnKey;
    private long savedChangedAt;
    private final Map<String, Bitmap> thumbs = new HashMap<>();
    static final int PHOTOS_REQUEST = 7, MY_PHOTO_CARDS = 48, MIX_MAX = 100;
    private int mixIndex = -1;
    private final Map<String, View> mixBadges = new HashMap<>(); // the picker's cards that can be in Your mix

    // Your photos, and the online categories (Backgrounds: public GitHub repos, assets/backgrounds.json).
    private volatile List<MyPhoto> myPhotos = Collections.emptyList();
    private Backgrounds online;
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private final ExecutorService coverWork = Executors.newSingleThreadExecutor();
    private final Map<String, List<String>> catItems = new HashMap<>();
    private final ArrayDeque<String> recent = new ArrayDeque<>();
    private final Random random = new Random();

    // Animated backgrounds: a silent, looping video on a TextureView above the photos.
    private TextureView videoView;
    private Surface videoSurface;
    private MediaPlayer player;
    private boolean playerReady, resumed;
    private File videoFile;
    private String videoKey;
    private GradientDrawable dockBand;
    private boolean bandTint;              // Dock > Band: App's color, which follows the glow
    private FrameLayout wallBox;           // both photo layers, so Photo motion can move them together
    private ObjectAnimator motionAnim;
    private View scrimView, dimView;
    private TextView caption;              // what the picture is (Screen & text > Picture names)
    private String captionText;
    // The clock (Settings > Clock): digits or an analog face, seconds, and the weather beside it.
    private LinearLayout clockBlock, clockRow, pillSide;
    private TextView secs, temp;
    private ImageView weatherIcon;
    private final Weather.Icon weatherArt = new Weather.Icon();
    private AnalogClock analog;
    private long weatherTried;
    private boolean weatherBusy;
    private Glass glass;                   // Dock > Band: Glass
    private boolean bandGlass;
    private boolean accentFromApp;         // the analog clock's second hand follows the focused app's color
    private final Runnable everySecond = new Runnable() {
        @Override public void run() {
            updateClock();
            handler.postDelayed(this, 1000 - System.currentTimeMillis() % 1000 + 20);
        }
    };
    // Band: Glass over a moving scene: a fresh blurred frame every second.
    private final Runnable videoGlass = new Runnable() {
        @Override public void run() {
            if (!bandGlass || player == null || !playerReady || !resumed || videoKey == null) return;
            int[] screen = Pictures.screenSize(MainActivity.this);
            Bitmap frame = videoView.getBitmap(screen[0] / 8, screen[1] / 8);
            if (frame != null) {
                glass.show(Glass.blurSmall(frame), 0, false); // the video doesn't move with Photo motion
                frame.recycle();
            }
            handler.postDelayed(this, 1000);
        }
    };
    private List<App> apps = new ArrayList<>();
    private TileStyle style;
    // Logos on glass: each app's logo cut from its banner (Logos), once per version of the app, kept on disk too.
    private static final Object NO_LOGO = new Object();
    private final Map<String, Object> logos = new HashMap<>();      // logoId: the logo, or NO_LOGO for a picture
    private final Map<String, List<View>> logoWaiting = new HashMap<>(); // tiles waiting for one
    private final Set<String> logoBusy = new HashSet<>();
    // Settings: Home shrinks into a live preview beside it; what it's showing there that isn't kept yet is in trial.
    private FrameLayout homeLayer;
    private ImageView settingsBackdrop;
    private SettingsScreen settings;
    private boolean pickerFromSettings;
    private final Map<String, String> trial = new HashMap<>();
    static final long[] INTERVALS_MIN = {1, 5, 10, 30, 60, 24 * 60};

    private final BroadcastReceiver tick = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { updateClock(); updateWifi(); recheckForUpdate(); updateWeather(); }
    };
    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { buildApps(); }
    };

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dockApps = getResources().getStringArray(R.array.dock_apps);
        takeDock(getIntent());
        hidden.addAll(Arrays.asList(getResources().getStringArray(R.array.hidden_apps)));
        hidden.add(getPackageName());
        liveTvPkg = getString(R.string.live_tv_package);
        inputPickerPkg = getString(R.string.input_picker_package);
        configCols = getResources().getInteger(R.integer.columns);
        cols = configCols;
        online = new Backgrounds(this);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        setContentView(buildUi());
        loadApps();
        leaveMinimal();
        applyLook(); // every look from Settings, then the apps
        watchInputs();

        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_CHANGED);
        pf.addDataScheme("package");
        registerReceiver(packages, pf);
        UpdateReceiver.listener = updateListener;
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter tf = new IntentFilter(Intent.ACTION_TIME_TICK);
        tf.addAction(Intent.ACTION_TIME_CHANGED);
        tf.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        tf.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        registerReceiver(tick, tf);
        updateClock();
        updateWifi();
        updateInputsPill();
        updateWeather();
        View last = lastFocusedId == View.NO_ID ? null : findViewById(lastFocusedId);
        if (last == null && !dockCards.isEmpty()) last = dockCards.get(0);
        if (last != null) last.requestFocus();
        // Catch installs/removals that happened while another app was in front.
        if (getPackageManager().getChangedPackages(packageSeq) != null) buildApps();
        if (firstShow) { firstShow = false; playEntrance(); }
        checkForUpdate();
        resumed = true;
        if (player != null && playerReady) player.start();
        if (motionAnim != null) motionAnim.resume();
        tickSeconds();
        handler.removeCallbacks(videoGlass);
        handler.post(videoGlass);
        // Your photos need their list first; anything else can show straight away.
        String bg = background();
        if (bg.equals("mine") || bg.startsWith("my:")) loadMyPhotos(this::refreshBackground);
        else refreshBackground();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        pickerFromSettings = false;
        closePicker(null);
        closeSettings(false);
        if (player != null && playerReady) {
            try {
                player.pause();
            } catch (IllegalStateException ignored) { }
        }
        handler.removeCallbacks(rotateWallpaper);
        handler.removeCallbacks(everySecond);
        handler.removeCallbacks(videoGlass);
        unregisterReceiver(tick);
        closeMenus();
        if (motionAnim != null) motionAnim.pause();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(packages);
        if (UpdateReceiver.listener == updateListener) UpdateReceiver.listener = null;
        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        if (inputWatch != null && tim != null) tim.unregisterCallback(inputWatch);
        if (motionAnim != null) motionAnim.cancel();
        releasePlayer();
        net.shutdownNow();
        coverWork.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home pressed while already home: jump back to the first dock app.
        closeMenus();
        pickerFromSettings = false;
        closePicker(null);
        closeSettings(false);
        if (takeDock(intent)) layoutApps();
        if (!dockCards.isEmpty()) dockCards.get(0).requestFocus();
        scroll.smoothScrollTo(0, 0);
    }

    @Override
    public void onBackPressed() {
        // Back in Settings > Background leaves the background as it was.
        if (picker != null) {
            closePicker(null);
            return;
        }
        // In Settings: back a page, leaving what was only previewed.
        if (settings != null) {
            settings.back();
            return;
        }
        // Home has nowhere to go back to; Back from the grid returns to the dock.
        if (scroll.getScrollY() > 0 && !dockCards.isEmpty()) dockCards.get(0).requestFocus();
    }

    /**
     * TV-Kit sets the dock without a rebuild: am start -n com.mihir.tvhome/.MainActivity --es tvkit.dock "pkg1,pkg2".
     * The list is kept until it sends another or the dock is changed with the remote (saveDock, same place);
     * config.xml's dock_apps is used until then. True if a list came in.
     */
    private boolean takeDock(Intent intent) {
        android.content.SharedPreferences prefs = getSharedPreferences("tvkit", MODE_PRIVATE);
        String given = intent == null ? null : intent.getStringExtra("tvkit.dock");
        if (given != null) {
            prefs.edit().putString("dock", given.trim()).apply();
            intent.removeExtra("tvkit.dock");
            prefs.edit().putString("dock_original", given.trim()).apply(); // what Reset Home goes back to
            // A longer list than the dock holds makes the dock bigger, so all of it shows.
            int n = 0;
            for (String p : given.split(",")) if (!p.trim().isEmpty()) n++;
            if (n > dockSize()) prefs.edit().putInt("dock_size", n).apply();
        }
        String saved = prefs.getString("dock", "");
        if (saved != null && !saved.trim().isEmpty()) {
            List<String> list = new ArrayList<>();
            for (String p : saved.split(",")) if (!p.trim().isEmpty()) list.add(p.trim());
            if (!list.isEmpty()) dockApps = list.toArray(new String[0]);
        }
        return given != null;
    }

    // ---------------------------------------------------------------- layout

    private View buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        // Settings' backdrop, behind Home while Settings shrinks it into its preview: the background, blurred and dark.
        settingsBackdrop = new ImageView(this);
        settingsBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        settingsBackdrop.setColorFilter(0xB3000000, android.graphics.PorterDuff.Mode.SRC_ATOP);
        settingsBackdrop.setAlpha(0f);
        root.addView(settingsBackdrop, new FrameLayout.LayoutParams(-1, -1));
        // Everything Home draws, in one layer Settings can shrink.
        homeLayer = new FrameLayout(this);
        homeLayer.setBackgroundColor(Color.BLACK);
        root.addView(homeLayer, new FrameLayout.LayoutParams(-1, -1));

        // Wallpaper: two stacked layers so a new photo can crossfade in over the old one, in a box Photo motion moves.
        wallBox = new FrameLayout(this);
        wallBack = wallpaperLayer();
        wallFront = wallpaperLayer();
        wallBox.addView(wallBack, new FrameLayout.LayoutParams(-1, -1));
        wallBox.addView(wallFront, new FrameLayout.LayoutParams(-1, -1));
        homeLayer.addView(wallBox, new FrameLayout.LayoutParams(-1, -1));
        // Animated backgrounds play here, above both photo layers and under everything else.
        videoView = videoLayer();
        homeLayer.addView(videoView, new FrameLayout.LayoutParams(-1, -1));
        // Scrim: darker at the top (clock, pills) and bottom (dock) so text stays readable.
        scrimView = new View(this);
        scrimView.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, Glass.SCRIM));
        homeLayer.addView(scrimView, new FrameLayout.LayoutParams(-1, -1));
        // Clock & screen > Dimming: Strong darkens the whole picture a little more (Light lightens the scrim).
        dimView = new View(this);
        dimView.setBackgroundColor(Color.BLACK);
        dimView.setAlpha(0f);
        homeLayer.addView(dimView, new FrameLayout.LayoutParams(-1, -1));
        gridShade = new View(this);
        gridShade.setBackgroundColor(0xB3000000);
        gridShade.setAlpha(0f);
        homeLayer.addView(gridShade, new FrameLayout.LayoutParams(-1, -1));
        try {
            wallpapers = getAssets().list("wallpapers");
        } catch (java.io.IOException ignored) { }

        glow = new View(this);
        homeLayer.addView(glow, new FrameLayout.LayoutParams(-1, -1));
        setGlow(glowColor);

        scroll = new HomeScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setFillViewport(true);
        homeLayer.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        scroll.addView(content, new FrameLayout.LayoutParams(-1, -2));

        // Hero: exactly one screen tall, header on top, title + dock at the bottom.
        hero = new FrameLayout(this);
        hero.setClipChildren(false);
        int screenH = getResources().getDisplayMetrics().heightPixels;
        content.addView(hero, new LinearLayout.LayoutParams(-1, screenH));

        hero.addView(buildHeader(), lp(-1, -2, Gravity.TOP, dp(48), dp(36), dp(48), 0));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setClipChildren(false);
        bottom.setClipToPadding(false);
        hero.addView(bottom, lp(-1, -2, Gravity.BOTTOM, dp(48), 0, dp(48), dp(30)));

        title = text(34, "sans-serif-light", Color.WHITE);
        title.setShadowLayer(dp(18), 0, 0, 0x66000000);
        title.setSingleLine(true);
        bottom.addView(title, new LinearLayout.LayoutParams(-2, -2));
        ((LinearLayout.LayoutParams) title.getLayoutParams()).setMargins(dp(8), 0, 0, dp(14));

        dockRow = new LinearLayout(this);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setGravity(Gravity.CENTER);
        dockRow.setClipChildren(false);
        dockRow.setClipToPadding(false);
        dockRow.setPadding(dp(20), dp(22), dp(20), dp(22));
        dockBand = new GradientDrawable(); // its colours: Settings > Dock > Band (applyLook)
        dockBand.setCornerRadius(dp(26));
        dockRow.setBackground(dockBand);
        glass = new Glass(dockRow, homeLayer, wallBox, dp(1));
        // Glass shows what's behind the band, so it's redrawn as the band scrolls.
        scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> { if (bandGlass) dockRow.invalidate(); });
        bottom.addView(dockRow, new LinearLayout.LayoutParams(-1, -2));

        appsLabel = text(11, "sans-serif-medium", 0x99FFFFFF);
        appsLabel.setText("ALL APPS");
        appsLabel.setLetterSpacing(0.22f);
        content.addView(appsLabel, llp(-2, -2, dp(68), dp(8), 0, dp(18)));

        grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        content.addView(grid, llp(-1, -2, dp(68), 0, dp(68), dp(160)));
        return root;
    }

    private View buildHeader() {
        FrameLayout header = new FrameLayout(this);
        header.setClipChildren(false);

        // The clock: top left, or big in the middle, digits or an analog face (Settings > Clock, applyClock).
        clockBlock = new LinearLayout(this);
        clockBlock.setOrientation(LinearLayout.VERTICAL);
        clockBlock.setClipChildren(false);
        greeting = text(10, "sans-serif-medium", 0xB3FFFFFF);
        greeting.setLetterSpacing(0.25f);
        greeting.setSingleLine(true);
        greeting.setPadding(0, 0, dp(16), 0);
        clockBlock.addView(greeting);

        clockRow = new LinearLayout(this);
        clockRow.setGravity(Gravity.BOTTOM);
        clockRow.setClipChildren(false);
        analog = new AnalogClock(this);
        analog.setVisibility(View.GONE);
        clockRow.addView(analog, llp(dp(78), dp(78), 0, dp(4), dp(4), dp(2)));
        clock = text(54, "sans-serif-thin", Color.WHITE);
        clock.setIncludeFontPadding(false);
        clockRow.addView(clock);
        secs = text(22, "sans-serif-light", 0xCCFFFFFF);
        secs.setVisibility(View.GONE);
        clockRow.addView(secs, llp(-2, -2, dp(1), 0, 0, dp(5)));
        ampm = text(12, "sans-serif-light", 0xCCFFFFFF);
        clockRow.addView(ampm, llp(-2, -2, dp(6), 0, 0, dp(8)));
        // The weather beside it (Settings > Clock > Weather), once Home has heard it.
        weatherIcon = new ImageView(this);
        weatherIcon.setImageDrawable(weatherArt);
        weatherIcon.setVisibility(View.GONE);
        clockRow.addView(weatherIcon, llp(dp(24), dp(24), dp(20), 0, dp(6), dp(8)));
        temp = text(22, "sans-serif-light", 0xE6FFFFFF);
        temp.setVisibility(View.GONE);
        clockRow.addView(temp, llp(-2, -2, 0, 0, 0, dp(4)));
        clockBlock.addView(clockRow, llp(-2, -2, 0, dp(2), 0, dp(2)));

        date = text(10, "sans-serif-medium", 0x99FFFFFF);
        date.setSingleLine(true);
        date.setPadding(0, 0, dp(16), 0); // letterSpacing is not counted in the measured width
        date.setLetterSpacing(0.22f);
        clockBlock.addView(date);
        for (TextView t : new TextView[]{greeting, clock, secs, ampm, temp, date}) t.setShadowLayer(dp(10), 0, dp(1), 0xB3000000);
        header.addView(clockBlock, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.TOP));

        LinearLayout right = new LinearLayout(this);
        right.setGravity(Gravity.CENTER_VERTICAL);
        right.setClipChildren(false);
        // Hidden until a newer version is out (showUpdate).
        updatePill = pill("Update", "↑");
        updatePill.setOnClickListener(v -> startUpdate());
        updatePill.setVisibility(View.GONE);
        // Switches to HDMI and the like: on a TV that has inputs (updateInputsPill), not on a streaming box.
        inputsPill = pill("Inputs", "⇥");
        inputsPill.setOnClickListener(v -> showInputs(v));
        inputsPill.setVisibility(View.GONE);
        wifiPill = pill("Wi-Fi", "◉");
        wifiPill.setOnClickListener(v -> launch(new Intent(Settings.ACTION_WIFI_SETTINGS)));
        // Home's own settings and the TV's.
        settingsPill = pill("Settings", "⚙");
        settingsPill.setOnClickListener(v -> openSettings(0));
        for (TextView p : new TextView[]{updatePill, inputsPill, wifiPill, settingsPill}) {
            right.addView(p, llp(-2, dp(30), dp(10), 0, 0, 0));
        }
        updatePills();

        // Under the pills: what the picture is, for the ones that have a name (Clock & screen > Picture names).
        LinearLayout side = new LinearLayout(this);
        pillSide = side;
        side.setOrientation(LinearLayout.VERTICAL);
        side.setGravity(Gravity.END);
        side.setClipChildren(false);
        side.addView(right, new LinearLayout.LayoutParams(-2, -2));
        caption = text(11, "sans-serif-light", 0xD9FFFFFF);
        caption.setGravity(Gravity.END);
        caption.setMaxWidth(dp(360));
        caption.setMaxLines(2);
        caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
        caption.setShadowLayer(dp(10), 0, dp(1), 0xB3000000);
        caption.setAlpha(0f);
        side.addView(caption, llp(-2, -2, 0, dp(14), 0, 0));
        header.addView(side, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.TOP));
        return header;
    }

    private TextView pill(String label, String glyph) {
        return pill(label, glyph, true);
    }

    /** The pills that are showing, left to right, for the D-pad: Update and Inputs come and go. */
    private void updatePills() {
        pills.clear();
        for (TextView p : new TextView[]{updatePill, inputsPill, wifiPill, settingsPill}) {
            if (p != null && p.getVisibility() == View.VISIBLE) pills.add(p);
        }
        if (dockRow != null) wireFocus();
    }

    /** A frosted pill. On Home (onHome) focusing one also scrolls back to the top and brings the glow back. */
    private TextView pill(String label, String glyph, boolean onHome) {
        TextView p = text(11, "sans-serif-medium", 0xE6FFFFFF);
        p.setText(glyph + "  " + label);
        p.setGravity(Gravity.CENTER);
        p.setPadding(dp(14), 0, dp(14), 0);
        p.setFocusable(true);
        p.setId(View.generateViewId());
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(15));
        bg.setColor(0x66000000);
        bg.setStroke(dp(1), 0x33FFFFFF);
        p.setBackground(bg);
        p.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? 0xF2FFFFFF : 0x66000000);
            ((TextView) v).setTextColor(has ? 0xFF111111 : 0xE6FFFFFF);
            v.animate().scaleX(has ? 1.08f : 1f).scaleY(has ? 1.08f : 1f)
                    .setInterpolator(new OvershootInterpolator(2f)).setDuration(220).start();
            if (has && onHome) { lastFocusedId = v.getId(); scroll.smoothScrollTo(0, 0); fadeGlow(1f); }
        });
        return p;
    }

    // ---------------------------------------------------------------- apps

    /** Lists the apps again (after an install or removal), then lays them out. */
    private void buildApps() {
        loadApps();
        layoutApps();
    }

    private void loadApps() {
        PackageManager pm = getPackageManager();
        android.content.pm.ChangedPackages changed = pm.getChangedPackages(packageSeq);
        if (changed != null) packageSeq = changed.getSequenceNumber();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        Map<String, App> byPkg = new HashMap<>();
        for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
            ActivityInfo ai = ri.activityInfo;
            if (hidden.contains(ai.packageName) || byPkg.containsKey(ai.packageName)) continue;
            App a = new App();
            a.pkg = ai.packageName;
            a.label = String.valueOf(ri.loadLabel(pm));
            a.component = new ComponentName(ai.packageName, ai.name);
            Drawable banner = ai.loadBanner(pm);
            if (banner == null) banner = ai.applicationInfo.loadBanner(pm);
            a.isBanner = banner != null;
            a.icon = ri.loadIcon(pm);
            a.art = banner != null ? banner : a.icon;
            a.color = sampleColor(a.pkg, a.art);
            try {
                android.content.pm.PackageInfo info = pm.getPackageInfo(a.pkg, 0);
                a.installed = info.firstInstallTime;
                a.updated = info.lastUpdateTime;
            } catch (PackageManager.NameNotFoundException ignored) { }
            byPkg.put(a.pkg, a);
        }
        apps = new ArrayList<>(byPkg.values());
    }

    /** The dock and the grid, in the looks Settings has (App tiles, Outlines & focus, Dock). */
    private void layoutApps() {
        style = new TileStyle();
        Map<String, App> byPkg = new HashMap<>();
        for (App a : apps) byPkg.put(a.pkg, a);
        List<App> dock = new ArrayList<>();
        int size = dockSize();
        for (String p : dockApps) if (dock.size() < size && byPkg.containsKey(p)) dock.add(byPkg.remove(p));
        List<App> rest = new ArrayList<>(byPkg.values());
        if (look("grid_order", "az").equals("new")) Collections.sort(rest, (x, y) -> Long.compare(y.installed, x.installed));
        else Collections.sort(rest, (x, y) -> x.label.compareToIgnoreCase(y.label));

        dockRow.removeAllViews();
        grid.removeAllViews();
        dockCards.clear();
        gridCards.clear();
        logoWaiting.clear();

        // The dock's apps share its width; with fewer than four they stop growing at a quarter of it.
        int gap = style.gap;
        int inner = getResources().getDisplayMetrics().widthPixels - dp(48) * 2 - dp(20) * 2;
        int quarter = (inner - gap * 2 * 3) / 4;
        for (int i = 0; i < dock.size(); i++) {
            View tile = tile(dock.get(i), true);
            LinearLayout.LayoutParams p = dock.size() < 4
                    ? new LinearLayout.LayoutParams(quarter, -2)
                    : new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(i == 0 ? 0 : gap, 0, i == dock.size() - 1 ? 0 : gap, 0);
            dockRow.addView(tile, p);
        }

        LinearLayout row = null;
        for (int i = 0; i < rest.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                grid.addView(row, llp(-1, -2, 0, 0, 0, dp(26)));
            }
            View tile = tile(rest.get(i), false);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(i % cols == 0 ? 0 : gap, 0, i % cols == cols - 1 ? 0 : gap, 0);
            row.addView(tile, p);
        }
        // Pad the last row so tiles keep their width.
        if (row != null) for (int i = rest.size() % cols; i != 0 && i < cols; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, 1, 1f);
            p.setMargins(gap, 0, i == cols - 1 ? 0 : gap, 0);
            row.addView(new View(this), p);
        }
        appsLabel.setVisibility(rest.isEmpty() ? View.GONE : View.VISIBLE);
        wireFocus();

        if (!dock.isEmpty()) { title.setText(dock.get(0).label); setGlow(dock.get(0).color); }
        View last = lastFocusedId == View.NO_ID ? null : findViewById(lastFocusedId);
        if (last != null) last.requestFocus();
        else if (!dockCards.isEmpty()) dockCards.get(0).requestFocus();
        if (previewFocus) showPreview(true);
    }

    /** Settings > App tiles and Outlines & focus, read once for each layout. */
    private final class TileStyle {
        final int corner, gap, ringWidth, color;
        final boolean appColor, ring, glow, resting, icons, logos, soft;
        final float zoomDock, zoomGrid;
        final String names;
        final Typeface nameFace = textFace(500);

        TileStyle() {
            corner = cornerRadius();
            String g = look("tile_gap", "normal");
            gap = dp(g.equals("tight") ? 5 : g.equals("wide") ? 16 : 10);
            String outline = look("outline", "soft");
            soft = outline.equals("soft"); // a soft light over the tile and a thin bright edge, like the glass
            ring = outline.equals("ring") || outline.equals("both") || soft;
            glow = outline.equals("glow") || outline.equals("both");
            resting = lookOn("outline_all", false);
            String w = look("outline_width", "normal");
            ringWidth = dp(w.equals("thin") ? 1 : w.equals("thick") ? 4 : 2);
            String c = look("outline_color", "white");
            appColor = c.equals("app");
            color = outlineColor(c);
            String z = look("zoom", "small");
            zoomDock = z.equals("off") ? 1f : z.equals("small") ? 1.06f : z.equals("big") ? 1.18f : 1.12f;
            zoomGrid = z.equals("off") ? 1f : z.equals("small") ? 1.05f : z.equals("big") ? 1.15f : 1.1f;
            names = look("grid_names", "focus");
            String art = look("tile_art", "logos");
            icons = art.equals("icons");
            logos = art.equals("logos");
        }
    }

    /** A 16:9 card with the app's banner (or icon), its outline and glow, and its name under it. */
    private View tile(App app, boolean inDock) {
        TileStyle st = style;
        int accent = st.appColor ? app.color : st.color;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setClipChildren(false);
        box.setClipToPadding(false);

        // The card, over a soft glow (Outline: Glow) that shows past its edges while it's focused.
        FrameLayout frame = new FrameLayout(this);
        frame.setClipChildren(false);
        View halo = new Halo(this, accent, st.corner, dp(18));
        halo.setAlpha(0f);
        frame.addView(halo, new FrameLayout.LayoutParams(-1, -1));

        FrameLayout card = new AspectFrame(this);
        card.setId(View.generateViewId());
        card.setFocusable(true);
        card.setClickable(true);
        card.setTag(app);
        card.setClipToOutline(true);
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), st.corner);
            }
        });
        boolean banner = app.isBanner && !st.icons && !st.logos;
        GradientDrawable bg = new GradientDrawable();
        if (st.logos) { // a pane of glass: a frost and a thin bright edge over the band, a step lighter than it
            bg.setCornerRadius(st.corner);
            bg.setColor(0x21FFFFFF);
            bg.setStroke(dp(1), 0x26FFFFFF);
        } else {
            bg.setColor(banner ? 0xFF1C1C1E : darken(app.color, 0.45f));
        }
        card.setBackground(bg);

        if (st.logos) {
            View art = new View(this);
            card.addView(art, new FrameLayout.LayoutParams(-1, -1));
            showLogo(app, art, st.corner);
        } else {
            ImageView img = new ImageView(this);
            img.setImageDrawable(banner ? app.art : app.icon);
            if (banner) {
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                card.addView(img, new FrameLayout.LayoutParams(-1, -1));
            } else {
                img.setScaleType(ImageView.ScaleType.FIT_CENTER);
                card.addView(img, new FrameLayout.LayoutParams(-1, -1));
                img.setPadding(dp(22), dp(14), dp(22), dp(14));
            }
        }

        // Focus sheen and outline, drawn above the art.
        GradientDrawable sheenBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{st.soft ? 0x14FFFFFF : 0x26FFFFFF, 0x00FFFFFF, 0x00FFFFFF});
        sheenBg.setCornerRadius(st.corner);
        View sheen = new View(this);
        sheen.setBackground(sheenBg);
        sheen.setAlpha(0f);
        card.addView(sheen, new FrameLayout.LayoutParams(-1, -1));
        GradientDrawable ringBg = new GradientDrawable();
        ringBg.setCornerRadius(st.corner);
        if (st.soft) { // a step lighter again and a light edge, so its logo still stands out
            ringBg.setColor(withAlpha(accent, 0.06f));
            ringBg.setStroke(Math.max(1, st.ringWidth * 3 / 4), withAlpha(accent, 0.5f));
        } else {
            ringBg.setStroke(st.ringWidth, withAlpha(accent, 0.9f));
        }
        View ring = new View(this);
        ring.setBackground(ringBg);
        ring.setAlpha(st.resting ? 0.45f : 0f);
        card.addView(ring, new FrameLayout.LayoutParams(-1, -1));

        frame.addView(card, new FrameLayout.LayoutParams(-1, -2));
        box.addView(frame, new LinearLayout.LayoutParams(-1, -2));

        // Names: under every dock app if Dock > App names is on; in the grid, as App tiles > Names says.
        boolean named = inDock ? lookOn("dock_names", false) : !st.names.equals("never");
        float restingName = inDock || st.names.equals("always") ? 0.85f : 0f;
        TextView label = null;
        if (named) {
            label = text(11, "sans-serif-medium", Color.WHITE);
            label.setTypeface(st.nameFace);
            label.setText(app.label);
            label.setSingleLine(true);
            label.setGravity(Gravity.CENTER);
            label.setAlpha(restingName);
            box.addView(label, llp(-1, -2, 0, dp(restingName > 0 ? 12 : 10), 0, 0));
        }

        card.setOnClickListener(v -> launch(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                .setComponent(app.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)));
        // Hold OK for the app's menu: add it to the dock, move it, take it out, app info.
        card.setOnLongClickListener(v -> { showAppMenu(v, app); return true; });
        card.setOnFocusChangeListener(new TileFocus(app, inDock, st, box, frame, card, sheen, ring, halo, label, restingName));

        (inDock ? dockCards : gridCards).add(card);
        return box;
    }

    /** How a tile shows focus (zoom, outline, glow, name); on real focus, the title, glow and scroll follow it. */
    private final class TileFocus implements View.OnFocusChangeListener {
        final App app;
        final boolean inDock;
        final TileStyle st;
        final View box, frame, card, sheen, ring, halo;
        final TextView label;
        final float restingName;

        TileFocus(App app, boolean inDock, TileStyle st, View box, View frame, View card, View sheen, View ring,
                  View halo, TextView label, float restingName) {
            this.app = app;
            this.inDock = inDock;
            this.st = st;
            this.box = box;
            this.frame = frame;
            this.card = card;
            this.sheen = sheen;
            this.ring = ring;
            this.halo = halo;
            this.label = label;
            this.restingName = restingName;
        }

        @Override public void onFocusChange(View v, boolean has) {
            look(has);
            if (!has) return;
            lastFocusedId = v.getId();
            if (inDock) {
                title.setText(app.label);
                title.animate().alpha(1f).setDuration(200).start();
                animateGlow(app.color);
                fadeGlow(1f);
                scroll.smoothScrollTo(0, 0);
            } else {
                fadeGlow(0.35f);
                title.animate().alpha(0f).setDuration(200).start();
                scrollToRow(box);
            }
        }

        void look(boolean has) {
            float s = has ? (inDock ? st.zoomDock : st.zoomGrid) : 1f;
            box.setTranslationZ(has ? 1f : 0f); // drawn over its neighbours while it's bigger
            frame.animate().scaleX(s).scaleY(s)
                    .setInterpolator(has ? new OvershootInterpolator(1.8f) : new DecelerateInterpolator())
                    .setDuration(has ? 320 : 200).start();
            card.animate().translationZ(has && !st.logos ? dp(14) : 0).setDuration(has ? 320 : 200).start();
            sheen.animate().alpha(has ? 1f : 0f).setDuration(160).start();
            ring.animate().alpha(has && st.ring ? 1f : st.resting ? 0.45f : 0f).setDuration(160).start();
            halo.animate().alpha(has && st.glow ? 1f : 0f).setDuration(has ? 260 : 160).start();
            if (label != null) label.animate().alpha(has ? 1f : restingName).translationY(has ? dp(4) : 0).setDuration(200).start();
        }
    }

    /** While a menu that changes how tiles look is open, the first dock app shows its focus look (without focus). */
    private void showPreview(boolean on) {
        if (dockCards.isEmpty()) return;
        View c = dockCards.get(0);
        if (c.isFocused()) return;
        View.OnFocusChangeListener l = c.getOnFocusChangeListener();
        if (l instanceof TileFocus) ((TileFocus) l).look(on);
    }

    // ---------------------------------------------------------------- logos on glass

    private static String logoId(App app) {
        return app.pkg + "@" + app.updated;
    }

    /** A glass tile's picture: the app's logo once it's known (cut now or earlier), the banner framed if that's a
     *  picture, or the icon for an app with no banner. */
    private void showLogo(App app, View art, int corner) {
        if (!app.isBanner) {
            art.setBackground(new Logos.Art(app.icon, true, 0));
            return;
        }
        Object known = logos.get(logoId(app));
        if (known != null) {
            art.setBackground(known == NO_LOGO ? new Logos.Art(app.art, false, corner * 0.7f) : new Logos.Art((Bitmap) known));
            return;
        }
        art.setTag(corner);
        List<View> waiting = logoWaiting.get(logoId(app));
        if (waiting == null) logoWaiting.put(logoId(app), waiting = new ArrayList<>());
        waiting.add(art);
        cutLogo(app);
    }

    /**
     * Cuts the logo out of app's banner on a worker thread, or reads it from the last time (the cache folder, by app
     * and version), then fills the tiles waiting for it, fading it in.
     */
    private void cutLogo(App app) {
        String id = logoId(app);
        if (!logoBusy.add(id)) return;
        File dir = new File(getCacheDir(), "logos");
        String name = id.replaceAll("[^A-Za-z0-9._-]", "_") + "-v3"; // v3: 1.7 keeps eyes and play signs inside shapes
        File png = new File(dir, name + ".png"), none = new File(dir, name + ".none");
        // The banner is drawn here, on the main thread: drawing it on another could clash with a tile drawing it.
        int[] px = png.exists() || none.exists() ? null : Logos.pixels(app.art);
        try {
            coverWork.execute(() -> {
                Bitmap logo = null;
                try {
                    if (png.exists()) {
                        logo = BitmapFactory.decodeFile(png.getPath());
                        if (logo == null && !png.delete()) Log.w("tvhome", "couldn't remove " + png); // spoilt: cut again
                    } else if (px != null) {
                        logo = Logos.cut(px);
                        if (dir.isDirectory() || dir.mkdirs()) {
                            if (logo == null) {
                                if (!none.createNewFile()) Log.w("tvhome", "couldn't note " + none);
                            } else {
                                try (OutputStream out = new FileOutputStream(png)) {
                                    logo.compress(Bitmap.CompressFormat.PNG, 100, out);
                                }
                            }
                        }
                    }
                } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
                    // Shown as the framed banner.
                }
                Bitmap got = logo;
                runOnUiThread(() -> {
                    logoBusy.remove(id);
                    logos.put(id, got != null ? got : NO_LOGO);
                    List<View> views = logoWaiting.remove(id);
                    if (views == null) return;
                    for (View v : views) {
                        int corner = v.getTag() instanceof Integer ? (Integer) v.getTag() : dp(10);
                        v.setBackground(got != null ? new Logos.Art(got) : new Logos.Art(app.art, false, corner * 0.7f));
                        v.setAlpha(0f);
                        v.animate().alpha(1f).setDuration(220).start();
                    }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            logoBusy.remove(id); // Home is closing
        }
    }

    static final String[][] OUTLINE_COLORS = {{"white", "White"}, {"app", "App's color"}, {"purple", "Purple"},
            {"blue", "Blue"}, {"teal", "Teal"}, {"green", "Green"}, {"gold", "Gold"}, {"orange", "Orange"},
            {"pink", "Pink"}, {"red", "Red"}};

    private static int outlineColor(String name) {
        switch (name) {
            case "purple": return 0xFFB388FF;
            case "blue": return 0xFF64B5F6;
            case "teal": return 0xFF4DD0E1;
            case "green": return 0xFF81C784;
            case "gold": return 0xFFFFD54F;
            case "orange": return 0xFFFFB74D;
            case "pink": return 0xFFF48FB1;
            case "red": return 0xFFE57373;
            default: return 0xFFFFFFFF;
        }
    }

    /** Explicit D-pad targets: one row per press, ends of rows and of the top bar don't wrap. */
    private void wireFocus() {
        int d = dockCards.size(), g = gridCards.size();
        for (int i = 0; i < pills.size(); i++) {
            View p = pills.get(i);
            p.setNextFocusLeftId(i == 0 ? p.getId() : pills.get(i - 1).getId());
            p.setNextFocusRightId(i == pills.size() - 1 ? p.getId() : pills.get(i + 1).getId());
            p.setNextFocusUpId(p.getId());
            p.setNextFocusDownId(d > 0 ? dockCards.get(Math.min(d - 1, d / 2)).getId() : p.getId());
        }
        int topId = pills.get(0).getId();
        for (int i = 0; i < d; i++) {
            View c = dockCards.get(i);
            c.setNextFocusUpId(topId);
            c.setNextFocusLeftId(i == 0 ? c.getId() : dockCards.get(i - 1).getId());
            c.setNextFocusRightId(i == d - 1 ? c.getId() : dockCards.get(i + 1).getId());
            c.setNextFocusDownId(g > 0 ? gridCards.get(Math.min(i, g - 1)).getId() : c.getId());
        }
        int lastRow = (g - 1) / cols;
        for (int j = 0; j < g; j++) {
            View c = gridCards.get(j);
            int r = j / cols, col = j % cols;
            c.setNextFocusUpId(r == 0
                    ? (d > 0 ? dockCards.get(Math.min(col, d - 1)).getId() : topId)
                    : gridCards.get(j - cols).getId());
            c.setNextFocusDownId(j + cols < g ? gridCards.get(j + cols).getId()
                    : r < lastRow ? gridCards.get(g - 1).getId() : c.getId());
            c.setNextFocusLeftId(col == 0 ? c.getId() : gridCards.get(j - 1).getId());
            c.setNextFocusRightId(col == cols - 1 || j == g - 1 ? c.getId() : gridCards.get(j + 1).getId());
        }
    }

    private void scrollToRow(View tileBox) {
        View row = (View) tileBox.getParent();
        int y = grid.getTop() + row.getTop();
        int screenH = getResources().getDisplayMetrics().heightPixels;
        // First grid row: slide the dock band up to the top edge; later rows centre on screen.
        View band = (View) dockRow.getParent();
        int target = grid.indexOfChild(row) == 0
                ? hero.getTop() + band.getTop() + dockRow.getTop() - dp(22)
                : y - (int) (screenH * 0.42f);
        int max = Math.max(0, content.getHeight() - scroll.getHeight());
        scroll.smoothScrollTo(0, Math.max(0, Math.min(target, max)));
    }

    // ---------------------------------------------------------------- inputs

    /** The Inputs pill: the TV's HDMI (and other) inputs, its Live TV app, or its maker's own source picker. */
    private void showInputs(View anchor) {
        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        List<TvInputInfo> ports = new ArrayList<>();
        Map<String, String> devices = new HashMap<>(); // a port's id -> the HDMI-CEC device plugged into it, by name
        if (tim != null) {
            try {
                for (TvInputInfo t : tim.getTvInputList()) {
                    if (!t.isPassthroughInput() || t.isHidden(this)) continue;
                    if (t.getParentId() == null) ports.add(t);
                    else devices.putIfAbsent(t.getParentId(), inputLabel(t));
                }
            } catch (RuntimeException ignored) { }
        }
        // HDMI first, then the rest, each in port order (HDMI 2 before HDMI 10) whatever they've been renamed to.
        Collections.sort(ports, (x, y) -> {
            int kx = x.getType() == TvInputInfo.TYPE_HDMI ? 0 : 1, ky = y.getType() == TvInputInfo.TYPE_HDMI ? 0 : 1;
            return kx != ky ? kx - ky : natural(String.valueOf(x.loadLabel(this)), String.valueOf(y.loadLabel(this)));
        });
        // Ports with nothing plugged in are greyed, unless the TV says that of every port (some don't keep track).
        boolean anyConnected = false;
        for (TvInputInfo t : ports) anyConnected |= inputState(tim, t.getId()) != TvInputManager.INPUT_STATE_DISCONNECTED;
        List<TextView> rows = new ArrayList<>();
        for (TvInputInfo t : ports) {
            String name = inputLabel(t), device = devices.get(t.getId());
            if (device != null && !device.equalsIgnoreCase(name)) name += "  ·  " + device;
            TextView r = menuRow(name, () -> switchInput(t.getId()));
            if (anyConnected && inputState(tim, t.getId()) == TvInputManager.INPUT_STATE_DISCONNECTED) dimRow(r);
            rows.add(r);
        }
        if (isInstalled(liveTvPkg)) rows.add(menuRow("Live TV", () -> openPackage(liveTvPkg)));
        if (ports.isEmpty() && isInstalled(inputPickerPkg)) rows.add(menuRow("All sources…", () -> openPackage(inputPickerPkg)));
        if (rows.isEmpty()) rows.add(menuRow("TV settings", () -> launch(new Intent(Settings.ACTION_SETTINGS))));
        showMenu(anchor, rows, "Inputs");
    }

    /** Switches the TV to an input: through its own Live TV app when that can (so Android doesn't ask which app). */
    private void switchInput(String id) {
        Intent i = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(id));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (isInstalled(liveTvPkg)) {
            Intent own = new Intent(i).setPackage(liveTvPkg);
            if (getPackageManager().resolveActivity(own, 0) != null && launch(own)) return;
        }
        if (!launch(i)) openPackage(inputPickerPkg);
    }

    private static int inputState(TvInputManager tim, String id) {
        try {
            return tim == null ? TvInputManager.INPUT_STATE_CONNECTED : tim.getInputState(id);
        } catch (RuntimeException e) {
            return TvInputManager.INPUT_STATE_CONNECTED;
        }
    }

    private String inputLabel(TvInputInfo t) {
        CharSequence c = t.loadCustomLabel(this);
        if (c == null || c.length() == 0) c = t.loadLabel(this);
        return String.valueOf(c);
    }

    /** Compares names with numbers in them the way people count: "HDMI 2" before "HDMI 10". */
    static int natural(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char x = a.charAt(i), y = b.charAt(j);
            if (Character.isDigit(x) && Character.isDigit(y)) {
                int si = i, sj = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                String na = a.substring(si, i).replaceFirst("^0+(?=\\d)", ""), nb = b.substring(sj, j).replaceFirst("^0+(?=\\d)", "");
                if (na.length() != nb.length()) return na.length() - nb.length();
                int c = na.compareTo(nb);
                if (c != 0) return c;
            } else {
                int c = Character.compare(Character.toLowerCase(x), Character.toLowerCase(y));
                if (c != 0) return c;
                i++;
                j++;
            }
        }
        return (a.length() - i) - (b.length() - j);
    }

    private TextView menuRow(String label, Runnable action) {
        TextView r = text(13, "sans-serif", Color.WHITE);
        r.setText(label);
        r.setTag(action);
        r.setId(View.generateViewId());
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), 0, dp(14), 0);
        r.setFocusable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(Color.TRANSPARENT);
        r.setBackground(bg);
        r.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? 0xF2FFFFFF : Color.TRANSPARENT);
            r.setTextColor(has ? 0xFF111111 : Color.WHITE);
        });
        return r;
    }

    /** A menu row for something that isn't there right now (an input with nothing plugged in): grey until focused. */
    private void dimRow(TextView r) {
        GradientDrawable bg = (GradientDrawable) r.getBackground();
        r.setTextColor(0x73FFFFFF);
        r.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? 0xF2FFFFFF : Color.TRANSPARENT);
            r.setTextColor(has ? 0xFF111111 : 0x73FFFFFF);
        });
    }

    /** True on a TV with inputs to switch to (HDMI and the like). */
    private boolean hasTvInputs() {
        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        if (tim == null) return false;
        try {
            for (TvInputInfo t : tim.getTvInputList()) if (t.isPassthroughInput() && !t.isHidden(this)) return true;
        } catch (RuntimeException ignored) { }
        return false;
    }

    /**
     * Clock & screen > Inputs button: Auto shows it on a TV with inputs (or with its maker's Live TV or source app),
     * Always and Off do what they say. A TV lists its inputs a little after it starts, so this runs again whenever
     * they change (watchInputs) and whenever Home comes back.
     */
    private void updateInputsPill() {
        if (inputsPill == null) return;
        String mode = look("inputs_button", "auto");
        boolean show = mode.equals("always")
                || (mode.equals("auto") && (hasTvInputs() || isInstalled(liveTvPkg) || isInstalled(inputPickerPkg)));
        int vis = show ? View.VISIBLE : View.GONE;
        if (inputsPill.getVisibility() == vis) return;
        if (!show && inputsPill.isFocused()) wifiPill.requestFocus();
        inputsPill.setVisibility(vis);
        updatePills();
    }

    private void watchInputs() {
        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        if (tim == null) return;
        inputWatch = new TvInputManager.TvInputCallback() {
            @Override public void onInputAdded(String id) { updateInputsPill(); }
            @Override public void onInputRemoved(String id) { updateInputsPill(); }
            @Override public void onInputUpdated(String id) { updateInputsPill(); }
        };
        try {
            tim.registerCallback(inputWatch, handler);
        } catch (RuntimeException e) {
            inputWatch = null;
        }
    }

    // ---------------------------------------------------------------- app menu and dock

    /** Hold OK (or press Menu) on an app: add it to the dock, move it, take it out, or open its app info. */
    private void showAppMenu(View card, App app) {
        List<String> dock = dockPackages();
        int at = dock.indexOf(app.pkg);
        List<TextView> rows = new ArrayList<>();
        if (at >= 0) {
            if (at > 0) rows.add(menuRow("Move left", () -> {
                dock.remove(at);
                dock.add(at - 1, app.pkg);
                saveDock(dock, at - 1);
            }));
            if (at < dock.size() - 1) rows.add(menuRow("Move right", () -> {
                dock.remove(at);
                dock.add(at + 1, app.pkg);
                saveDock(dock, at + 1);
            }));
            // The dock always keeps one app; its name is the big title over the dock.
            if (dock.size() > 1) rows.add(menuRow("Remove from dock", () -> {
                dock.remove(at);
                saveDock(dock, Math.min(at, dock.size() - 1));
            }));
        } else if (dock.size() < dockSize()) {
            rows.add(menuRow("Add to dock", () -> {
                dock.add(app.pkg);
                saveDock(dock, dock.size() - 1);
            }));
        } else {
            rows.add(menuRow("Dock is full: change its size", () -> showDockSizeMenu(card, app.pkg, null)));
        }
        rows.add(menuRow("App info", () -> launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", app.pkg, null)))));
        showMenu(card, rows, app.label);
    }

    private List<String> dockPackages() {
        List<String> list = new ArrayList<>();
        for (View c : dockCards) list.add(((App) c.getTag()).pkg);
        return list;
    }

    /** Saves the dock where TV-Kit's list is kept, rebuilds, and focuses the dock app at focusIndex (-1: stay put). */
    private void saveDock(List<String> dock, int focusIndex) {
        dockApps = dock.toArray(new String[0]);
        getSharedPreferences("tvkit", MODE_PRIVATE).edit().putString("dock", String.join(",", dock)).apply();
        layoutApps();
        if (focusIndex >= 0 && !dockCards.isEmpty()) {
            dockCards.get(Math.min(focusIndex, dockCards.size() - 1)).requestFocus();
        }
    }

    /** How many apps the dock holds: Settings > Dock size, 6 unless changed there. */
    /** How many apps the dock holds: what Settings is previewing, else what's kept (where TV-Kit keeps it). */
    private int dockSize() {
        String t = trial.get("dock_size");
        if (t != null) {
            try {
                return Math.max(1, Integer.parseInt(t));
            } catch (NumberFormatException ignored) { }
        }
        return Math.max(1, getSharedPreferences("tvkit", MODE_PRIVATE).getInt("dock_size", DEFAULT_DOCK_SIZE));
    }

    /**
     * Settings > Dock size. Opened from a full dock's app menu (addPkg), the app goes into the dock when the new
     * size has room for it.
     */
    private void showDockSizeMenu(View anchor, String addPkg, Runnable back) {
        int now = dockSize();
        List<TextView> rows = new ArrayList<>();
        int focus = 0;
        for (int n : DOCK_SIZES) {
            if (n == now) focus = rows.size();
            rows.add(menuRow(n + " apps" + (n == now ? "  ✓" : ""), () -> setDockSize(n, addPkg)));
        }
        showMenu(anchor, rows, "Dock size", focus, back, false);
    }

    private void setDockSize(int n, String addPkg) {
        getSharedPreferences("tvkit", MODE_PRIVATE).edit().putInt("dock_size", n).apply();
        List<String> dock = dockPackages();
        if (addPkg != null && dock.size() < n && !dock.contains(addPkg)) {
            dock.add(addPkg);
            saveDock(dock, dock.size() - 1);
        } else if (dock.size() > n) {
            // Smaller than the dock is now: the apps past the end go back to all apps.
            saveDock(new ArrayList<>(dock.subList(0, n)), -1);
        } else {
            layoutApps(); // bigger: any listed apps that didn't fit before show now
        }
    }

    private void showMenu(View anchor, List<TextView> rows, String heading) {
        showMenu(anchor, rows, heading, 0, null, false);
    }

    /**
     * A small dark menu over the anchor (an app's menu, Inputs, the dock's size): above it if there's room, otherwise
     * below. Opens on rows[focus]. Back runs back (to open the menu this one came from) if given.
     */
    private void showMenu(View anchor, List<TextView> rows, String heading, int focus, Runnable back, boolean preview) {
        closeMenus();
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(0xF02A2A2E);
        bg.setStroke(dp(1), 0x26FFFFFF);
        list.setBackground(bg);
        TextView h = text(10, "sans-serif-medium", 0x99FFFFFF);
        h.setText(heading.toUpperCase(Locale.getDefault()));
        h.setLetterSpacing(0.18f);
        h.setSingleLine(true);
        h.setEllipsize(android.text.TextUtils.TruncateAt.END);
        h.setPadding(dp(14), dp(6), dp(14), dp(8));
        list.addView(h);

        int w = dp(230);
        PopupWindow pw = new PopupWindow(list, w, -2, true);
        for (TextView r : rows) {
            r.setOnClickListener(v -> {
                quietDismiss = true;
                pw.dismiss();
                quietDismiss = false;
                ((Runnable) v.getTag()).run();
            });
            list.addView(r, new LinearLayout.LayoutParams(-1, dp(36)));
        }
        for (int i = 0; i < rows.size(); i++) {
            TextView r = rows.get(i);
            r.setNextFocusUpId(rows.get(Math.max(0, i - 1)).getId());
            r.setNextFocusDownId(rows.get(Math.min(rows.size() - 1, i + 1)).getId());
            r.setNextFocusLeftId(r.getId());
            r.setNextFocusRightId(r.getId());
        }
        pw.setOutsideTouchable(true);
        pw.setElevation(dp(16));
        previewFocus = preview;
        if (preview) showPreview(true);
        pw.setOnDismissListener(() -> {
            if (menuPopup == pw) menuPopup = null;
            if (preview) {
                previewFocus = false;
                showPreview(false);
            }
            if (anchor.isAttachedToWindow()) anchor.requestFocus();
            if (back != null && !quietDismiss && !isFinishing()) handler.post(back);
        });
        menuPopup = pw;

        list.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int[] at = new int[2];
        anchor.getLocationOnScreen(at);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int x = Math.max(dp(24), Math.min(at[0] + anchor.getWidth() / 2 - w / 2, screenW - w - dp(24)));
        int y = at[1] - list.getMeasuredHeight() - dp(16);
        if (y < dp(24)) y = at[1] + anchor.getHeight() + dp(16);
        pw.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y);
        rows.get(Math.max(0, Math.min(focus, rows.size() - 1))).requestFocus();
    }

    /** Closes the open menu without going back to the one it came from: Home pressed, another app in front. */
    private void closeMenus() {
        PopupWindow pw = menuPopup;
        if (pw == null) return;
        quietDismiss = true;
        pw.dismiss();
        quietDismiss = false;
    }

    // ---------------------------------------------------------------- updates from the TV

    /**
     * Reads update.json from this fork's latest release (config.xml's update_repo; build-apk.yml publishes it with
     * every build signed with the launcher's own key). A higher versionCode than this one shows the Update pill.
     */
    private void checkForUpdate() {
        String repo = getString(R.string.update_repo).trim();
        if (repo.isEmpty() || updating) return;
        long now = SystemClock.elapsedRealtime();
        if (lastUpdateCheck != 0 && now - lastUpdateCheck < UPDATE_CHECK_EVERY_MS) return;
        lastUpdateCheck = now;
        new Thread(() -> {
            try {
                String base = "https://github.com/" + repo + "/releases/latest/download/";
                org.json.JSONObject o = new org.json.JSONObject(Net.text(base + "update.json", 65536));
                long code = o.getLong("versionCode");
                String name = o.optString("versionName", "");
                String apk = o.optString("apk", "tvhome.apk");
                long mine = getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode();
                lastCheckFailed = false;
                if (code > mine && apk.matches("[A-Za-z0-9._-]+\\.apk")) runOnUiThread(() -> showUpdate(name, base + apk));
            } catch (java.io.FileNotFoundException e) {
                lastCheckFailed = false; // the latest release has no update.json: nothing to offer
            } catch (Exception e) {
                lastCheckFailed = true;  // offline (say, just after the TV started) or GitHub didn't answer
            }
        }).start();
    }

    /** While Home stays in front (each clock tick): retry a check that failed, otherwise check every 6 hours. */
    private void recheckForUpdate() {
        if (lastCheckFailed || SystemClock.elapsedRealtime() - lastUpdateCheck >= UPDATE_CHECK_IDLE_MS) checkForUpdate();
    }

    private void showUpdate(String versionName, String url) {
        if (isDestroyed()) return;
        updateUrl = url;
        updateName = versionName;
        if (!updating) updatePill.setText("\u2191  Update to " + versionName);
        if (updatePill.getVisibility() != View.VISIBLE) {
            updatePill.setVisibility(View.VISIBLE);
            updatePills();
        }
    }

    private void startUpdate() {
        if (updating || updateUrl == null) return;
        updating = true;
        String url = updateUrl;
        updatePill.setText("\u2191  Downloading");
        new Thread(() -> {
            File apk = new File(getCacheDir(), "update.apk");
            try {
                Net.download(url, apk, pct -> runOnUiThread(() -> updatePill.setText("\u2191  Downloading " + pct + "%")), null);
                runOnUiThread(() -> updatePill.setText("\u2191  Installing"));
                install(apk);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    updating = false;
                    updatePill.setText("\u2191  Update failed, try again");
                });
            } finally {
                apk.delete();
            }
        }).start();
    }

    /**
     * Installs over itself through Android's own installer session (never by opening the APK file). Android asks
     * on screen first unless it allows this app to update itself silently; UpdateReceiver hears how it went.
     */
    private void install(File apk) throws IOException {
        PackageInstaller pi = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(getPackageName());
        params.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = pi.createSession(params);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (OutputStream out = s.openWrite("tvhome.apk", 0, apk.length());
                 InputStream in = new FileInputStream(apk)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                s.fsync(out);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent done = PendingIntent.getBroadcast(this, id, new Intent(this, UpdateReceiver.class), flags);
            s.commit(done.getIntentSender());
        } catch (IOException | RuntimeException e) {
            try { pi.abandonSession(id); } catch (RuntimeException ignored) { }
            throw e;
        }
    }

    // ---------------------------------------------------------------- status

    private void updateClock() {
        Calendar now = Calendar.getInstance();
        int h = now.get(Calendar.HOUR_OF_DAY);
        String hello = h < 5 ? "GOOD NIGHT" : h < 12 ? "GOOD MORNING" : h < 17 ? "GOOD AFTERNOON" : "GOOD EVENING";
        String name = look("greeting_name", "").trim(); // Settings > Clock > Your name
        greeting.setText(name.isEmpty() ? hello : hello + ", " + name.toUpperCase(Locale.getDefault()));
        String hours = look("clock_24", "system"); // Clock & screen > Time
        boolean is24 = hours.equals("24") || (hours.equals("system") && android.text.format.DateFormat.is24HourFormat(this));
        clock.setText(new SimpleDateFormat(is24 ? "H:mm" : "h:mm", Locale.getDefault()).format(now.getTime()));
        ampm.setText(is24 ? "" : (h < 12 ? "AM" : "PM"));
        boolean withSeconds = lookOn("clock_seconds", false);
        secs.setText(String.format(Locale.getDefault(), ":%02d", now.get(Calendar.SECOND)));
        secs.setVisibility(withSeconds && analog.getVisibility() != View.VISIBLE ? View.VISIBLE : View.GONE);
        if (analog.getVisibility() == View.VISIBLE) analog.setTime(now, withSeconds);
        date.setText(new SimpleDateFormat("EEEE  d MMMM", Locale.getDefault()).format(now.getTime()).toUpperCase(Locale.getDefault()));
    }

    private void updateWifi() {
        String name = "Wi-Fi";
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wm != null && wm.getConnectionInfo() != null) {
                String s = wm.getConnectionInfo().getSSID();
                if (s != null && !s.contains("unknown ssid")) name = s.replace("\"", "");
                if (wm.getConnectionInfo().getNetworkId() == -1) name = "Offline";
            }
        } catch (SecurityException ignored) { }
        // On a cable the TV isn't on Wi-Fi at all, so say Ethernet rather than Offline.
        if (onEthernet()) name = "Ethernet";
        wifiPill.setText("◉  " + name);
    }

    private boolean onEthernet() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return caps != null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET);
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- glow

    private void setGlow(int color) {
        glowColor = color;
        GradientDrawable g = new GradientDrawable();
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientCenter(0.5f, 0.78f);
        g.setGradientRadius(getResources().getDisplayMetrics().widthPixels * 0.62f);
        g.setColors(new int[]{withAlpha(color, 0.5f), withAlpha(color, 0.14f), Color.TRANSPARENT});
        glow.setBackground(g);
        if (bandTint) tintBand(color);
        if (accentFromApp && analog != null) analog.setAccent(color);
    }

    private void animateGlow(int to) {
        if (glowAnim != null) glowAnim.cancel();
        glowAnim = ValueAnimator.ofObject(new ArgbEvaluator(), glowColor, to);
        glowAnim.setDuration(450);
        glowAnim.addUpdateListener(a -> setGlow((int) a.getAnimatedValue()));
        glowAnim.start();
    }

    private void fadeGlow(float alpha) {
        glow.animate().alpha(alpha).setDuration(300).start();
        // The grid sits over the photo's busiest middle part, so dim it while browsing apps.
        gridShade.animate().alpha(alpha < 1f ? 1f : 0f).setDuration(300).start();
    }

    // ---------------------------------------------------------------- background

    private ImageView wallpaperLayer() {
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        return v;
    }

    /**
     * Settings > Background: "all" (the built-in photos taking turns), "photo:<file>" (one of them), "mine" (the
     * pictures on this TV taking turns), "my:<id>" (one of those), "cat:<id>" (an online category from
     * assets/backgrounds.json, taking turns) or "black".
     */
    private String background() {
        return getPreferences(MODE_PRIVATE).getString("background", "all");
    }

    /** How long each one stays up while they take turns: a minute unless changed in Settings > Background. */
    private long wallInterval() {
        return Math.max(1, getPreferences(MODE_PRIVATE).getLong("interval_min", 1)) * 60_000L;
    }

    /** What takes turns now: "all", "mine" or "cat:<id>"; null while Settings > Background has one picture, or black. */
    private String turnsNow() {
        String bg = background();
        if (bg.equals("black") || bg.startsWith("my:")) return null;
        if (bg.startsWith("photo:")) return Arrays.asList(wallpapers).contains(bg.substring(6)) ? null : "all";
        if (bg.equals("mine")) return "mine";
        if (bg.equals("mix")) return mix().isEmpty() ? "all" : "mix";
        if (bg.startsWith("cat:") && online.find(bg.substring(4)) != null) return bg;
        return "all";
    }

    /** Shows what Settings > Background says: on return to Home, and when the picker closes. */
    private void refreshBackground() {
        handler.removeCallbacks(rotateWallpaper);
        String bg = background(), turns = turnsNow();
        if (turns == null) {
            showBackground(bg.equals("black") ? null : bg.startsWith("my:") ? "m:" + bg.substring(3) : "a:" + bg.substring(6));
            return;
        }
        // Taking turns: a new one if the last came from something else or has been up for the full interval.
        long up = SystemClock.elapsedRealtime() - wallChangedAt;
        if (!turns.equals(turnFor) || turnKey == null || up >= wallInterval()) {
            nextWallpaper(turns);
        } else {
            showBackground(turnKey); // puts it back if the picker was showing something else
            scheduleWallpaper(wallInterval() - up);
        }
    }

    /** The next one in turn, on the timer. */
    private void nextWallpaper(String turns) {
        handler.removeCallbacks(rotateWallpaper);
        if (picker != null) {
            scheduleWallpaper(60_000); // not while a background is being picked
            return;
        }
        scheduleWallpaper(wallInterval());
        advance(turns);
    }

    /** Moves the turns on by one: the built-in photos in order, yours in order, an online category at random. */
    private void advance(String turns) {
        if (turns.startsWith("cat:")) {
            nextOnline(turns);
            return;
        }
        if (turns.equals("mix")) {
            // Your mix: each thing in it in turn; a category's turn is a fresh picture from it.
            List<String> mix = mix();
            if (!mix.isEmpty()) {
                mixIndex = Math.floorMod(mixIndex + 1, mix.size());
                String key = mixKey(mix.get(mixIndex));
                if (key.startsWith("cat:")) nextOnline("mix", key);
                else setTurn("mix", key);
                return;
            }
        }
        if (turns.equals("mine") && !myPhotos.isEmpty()) {
            List<MyPhoto> mine = myPhotos;
            mineIndex = Math.floorMod(mineIndex + 1, mine.size());
            setTurn("mine", "m:" + mine.get(mineIndex).id);
            return;
        }
        // The built-in photos (also while none of yours are on the TV yet).
        if (wallpapers.length == 0) return;
        if (wallIndex < 0) wallIndex = getPreferences(MODE_PRIVATE).getInt("wallpaper", -1);
        wallIndex = Math.floorMod(wallIndex + 1, wallpapers.length);
        getPreferences(MODE_PRIVATE).edit().putInt("wallpaper", wallIndex).apply();
        setTurn(turns.equals("mine") ? "mine" : "all", "a:" + wallpapers[wallIndex]);
    }

    private void setTurn(String from, String key) {
        turnFor = from;
        turnKey = key;
        wallChangedAt = SystemClock.elapsedRealtime();
        showBackground(key);
    }

    /** An online category's next one: a random picture (or video) that hasn't shown lately. */
    private void nextOnline(String turns) {
        nextOnline(turns, turns);
    }

    /** The same for one category ("cat:forests") while turns are taken for something else (Your mix). */
    private void nextOnline(String turns, String catSpec) {
        Backgrounds.Category cat = online.find(catSpec.substring(4));
        if (cat == null) return;
        if (picker != null) note("Loading " + cat.name.toLowerCase(Locale.getDefault()) + "…");
        // The list may take a moment the first time; by then something else may have been asked for.
        int ask = ++onlineAsk, seq = photoSeq;
        withItems(cat, items -> {
            if (ask != onlineAsk || seq != photoSeq) return;
            if (!items.isEmpty()) {
                setTurn(turns, (cat.video ? "v:" : "u:") + pickFresh(items));
                return;
            }
            if (picker != null) note("Couldn't load these. Check the TV's internet connection, then try again.");
            // Probably just started and not online yet: show a built-in photo meanwhile and try again soon.
            if (turnKey == null && wallpapers.length > 0) showBackground("a:" + wallpapers[Math.max(0, wallIndex) % wallpapers.length]);
            if (picker == null) scheduleWallpaper(30_000);
        });
    }

    /** The category's list: from memory, or listed off the main thread (then runs then on the main thread). */
    private void withItems(Backgrounds.Category cat, Consumer<List<String>> then) {
        List<String> have = catItems.get(cat.id);
        if (have != null && !have.isEmpty()) {
            then.accept(have);
            return;
        }
        net.execute(() -> {
            List<String> items;
            try {
                items = online.list(cat);
            } catch (IOException | RuntimeException e) {
                items = Collections.emptyList();
            }
            List<String> got = items;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (!got.isEmpty()) catItems.put(cat.id, new ArrayList<>(got));
                then.accept(got);
            });
        });
    }

    private String pickFresh(List<String> items) {
        String pick = items.get(random.nextInt(items.size()));
        for (int tries = 0; tries < 10 && recent.contains(pick); tries++) pick = items.get(random.nextInt(items.size()));
        recent.addLast(pick);
        while (recent.size() > Math.min(40, items.size() / 2)) recent.removeFirst();
        return pick;
    }

    /**
     * Fades in a background over what's showing: "a:<file>" a built-in photo, "m:<id>" one of yours, "u:<url>" an
     * online picture, "v:<url>" an online video; null fades to black. Pictures load off the main thread, and the
     * newest one asked for wins.
     */
    private void showBackground(String key) {
        if (java.util.Objects.equals(key, wantedPhoto)) return;
        wantedPhoto = key;
        int seq = ++photoSeq;
        if (key == null) {
            crossfade(null);
            hideVideo();
            setCaption(null);
            return;
        }
        if (key.startsWith("v:")) {
            playVideo(key, seq);
            return;
        }
        Runnable job = () -> {
            if (seq != photoSeq) return; // something newer was asked for meanwhile
            Bitmap bm = loadPicture(key, () -> seq != photoSeq);
            runOnUiThread(() -> {
                if (seq != photoSeq || isDestroyed()) return;
                if (bm == null) {
                    failed(key);
                    return;
                }
                crossfade(bm);
                hideVideo();
                shown();
                setCaption(captionFor(key));
            });
        };
        if (key.startsWith("u:")) net.execute(job); else new Thread(job).start();
    }

    private Bitmap loadPicture(String key, BooleanSupplier cancelled) {
        try {
            if (key.startsWith("a:")) return decodePhoto(key.substring(2), 1);
            if (key.startsWith("m:")) return decodeMine(Long.parseLong(key.substring(2)));
            if (key.startsWith("u:")) {
                File f = online.fetch(key.substring(2), cancelled);
                return cancelled.getAsBoolean() ? null : decodeFile(f);
            }
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            // Gone, offline, or not a picture Android can read.
        }
        return null;
    }

    /** It's up: the picker's note can say what the card is again. */
    private void shown() {
        failures = 0;
        if (picker != null) note(cardNote);
    }

    /** Something didn't load. An online one is dropped for this session, and its category tries another. */
    private void failed(String key) {
        wantedPhoto = ""; // so it can be asked for again
        if ("mix".equals(turnFor) && key.equals(turnKey)) { // Your mix: on to the next thing in it
            if (key.startsWith("u:") || key.startsWith("v:")) for (List<String> l : catItems.values()) l.remove(key.substring(2));
            if (++failures <= 3) {
                advance("mix");
                return;
            }
        }
        if ((key.startsWith("u:") || key.startsWith("v:")) && turnFor != null && turnFor.startsWith("cat:")) {
            String url = key.substring(2);
            for (List<String> l : catItems.values()) l.remove(url);
            if (key.equals(turnKey) && ++failures <= 3) {
                nextOnline(turnFor);
                return;
            }
        }
        failures = 0;
        if (picker != null) note("That one didn't load. Try again, or pick another.");
    }

    private Bitmap decodePhoto(String name, int sampleSize) {
        return Pictures.builtIn(this, name, sampleSize);
    }

    private Bitmap decodeFile(File f) {
        return Pictures.file(this, f);
    }

    private Bitmap decodeMine(long id) throws IOException {
        return Pictures.mine(this, id);
    }

    private void crossfade(Bitmap bm) {
        if (isDestroyed()) return;
        // Swap roles: the old front becomes the back, the new photo (or black) fades in on top.
        ImageView old = wallFront;
        wallFront = wallBack;
        wallBack = old;
        wallBack.animate().cancel();
        wallBack.setAlpha(1f);
        wallBox.removeView(wallFront);
        wallBox.addView(wallFront, 1, new FrameLayout.LayoutParams(-1, -1));
        wallFront.animate().cancel();
        if (bm != null) wallFront.setImageBitmap(bm);
        else wallFront.setImageDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));
        wallFront.setAlpha(0f);
        boolean quick = picker != null || SystemClock.elapsedRealtime() < quickFadeUntil;
        long fade = firstWallpaper ? 600 : quick ? 300 : 2000;
        glass.show(bm == null ? null : Glass.blurred(bm), fade); // ready for Band: Glass, whether it's on or not
        wallFront.animate().alpha(1f).setDuration(fade).withEndAction(() -> {
            wallBack.setImageDrawable(null); // release the previous photo
        }).start();
        firstWallpaper = false;
    }

    private boolean firstWallpaper = true;

    private void scheduleWallpaper(long delay) {
        handler.removeCallbacks(rotateWallpaper);
        handler.postDelayed(rotateWallpaper, Math.max(1000, delay));
    }

    // ---------------------------------------------------------------- animated backgrounds

    /** The video layer sits just above the two photo layers; it fades in once a video is playing. */
    private TextureView videoLayer() {
        TextureView v = new TextureView(this);
        v.setAlpha(0f);
        v.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                videoSurface = new Surface(st);
                if (videoFile != null && player == null) startPlayer(videoFile);
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                fitVideo();
            }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                releasePlayer();
                if (videoSurface != null) videoSurface.release();
                videoSurface = null;
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });
        return v;
    }

    private void playVideo(String key, int seq) {
        if (picker != null) note("Loading…");
        net.execute(() -> {
            File f = null;
            try {
                if (seq == photoSeq) f = online.fetch(key.substring(2), () -> seq != photoSeq);
            } catch (IOException | RuntimeException ignored) {
                // Offline or gone: failed() below.
            }
            File got = f;
            runOnUiThread(() -> {
                if (seq != photoSeq || isDestroyed()) return;
                if (got == null) {
                    failed(key);
                    return;
                }
                videoKey = key;
                videoFile = got;
                releasePlayer();
                if (videoSurface != null) startPlayer(got);
            });
        });
    }

    /** Plays the file over and over, silent, cropped to fill the screen. */
    private void startPlayer(File f) {
        MediaPlayer mp = new MediaPlayer();
        player = mp;
        playerReady = false;
        String key = videoKey;
        try {
            mp.setDataSource(f.getPath());
            mp.setSurface(videoSurface);
            mp.setLooping(true);
            mp.setVolume(0f, 0f);
            mp.setOnVideoSizeChangedListener((p, w, h) -> fitVideo());
            mp.setOnPreparedListener(p -> {
                if (player != p) return;
                playerReady = true;
                fitVideo();
                if (resumed) p.start();
                handler.removeCallbacks(videoGlass);
                handler.postDelayed(videoGlass, 500);
                videoView.animate().cancel();
                videoView.animate().alpha(1f).setDuration(900).start();
                shown();
                setCaption(captionFor(key));
            });
            mp.setOnErrorListener((p, what, extra) -> {
                if (player == p) {
                    releasePlayer();
                    videoFile = null;
                    if (key != null) failed(key);
                }
                return true;
            });
            mp.prepareAsync();
        } catch (IOException | RuntimeException e) {
            releasePlayer();
            videoFile = null;
            if (key != null) failed(key);
        }
    }

    /** TextureView stretches a video to its own shape, so scale it back and crop the edges, like the photos. */
    private void fitVideo() {
        MediaPlayer p = player;
        if (p == null || !playerReady) return;
        int vw = p.getVideoWidth(), vh = p.getVideoHeight(), w = videoView.getWidth(), h = videoView.getHeight();
        if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) return;
        float s = Math.max((float) w / vw, (float) h / vh);
        Matrix m = new Matrix();
        m.setScale(vw * s / w, vh * s / h, w / 2f, h / 2f);
        videoView.setTransform(m);
    }

    /** A photo (or black) is up underneath now: fade the video out and let it go. */
    private void hideVideo() {
        videoFile = null;
        videoKey = null;
        handler.removeCallbacks(videoGlass); // the glass shows the new photo now, not the video fading out
        MediaPlayer p = player;
        if (p == null) return;
        videoView.animate().cancel();
        videoView.animate().alpha(0f).setDuration(1000).withEndAction(() -> {
            if (player == p) releasePlayer();
        }).start();
    }

    private void releasePlayer() {
        MediaPlayer p = player;
        player = null;
        playerReady = false;
        if (p != null) {
            try {
                p.release();
            } catch (RuntimeException ignored) { }
        }
    }

    // ---------------------------------------------------------------- your photos

    static final class MyPhoto {
        final long id, when;

        MyPhoto(long id, long when) {
            this.id = id;
            this.when = when;
        }
    }

    private boolean canSeePhotos() {
        return Pictures.canSeeMine(this);
    }

    private static Uri myPhotoUri(long id) {
        return Pictures.mineUri(id);
    }

    /** The pictures on this TV (Pictures.listMine), listed off the main thread; then runs on the main thread. */
    private void loadMyPhotos(Runnable then) {
        new Thread(() -> {
            List<MyPhoto> list = Pictures.listMine(this);
            runOnUiThread(() -> {
                myPhotos = list;
                if (then != null && !isDestroyed()) then.run();
            });
        }).start();
    }

    private void askForPhotos() {
        requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE}, PHOTOS_REQUEST);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != PHOTOS_REQUEST) return;
        if (canSeePhotos()) {
            loadMyPhotos(() -> openBackgroundPicker("mine"));
        } else {
            Toast.makeText(this, "Home can't show your pictures without that. You can allow it later in "
                    + "Settings > Apps > Home > Permissions.", Toast.LENGTH_LONG).show();
        }
    }

    // ---------------------------------------------------------------- Settings

    /**
     * Opens Settings: Home shrinks into a live preview on the left, rounded and lifted, over a dark, blurred copy of
     * the background, and the settings come in on a panel on the right (SettingsScreen). focus: the section to start on.
     */
    private void openSettings(int focus) {
        if (settings != null || picker != null) return;
        int w = root.getWidth(), h = root.getHeight();
        if (w == 0 || h == 0) return;
        closeMenus();
        scroll.scrollTo(0, 0);
        float s = (w - dp(40) - dp(28) - dp(SettingsScreen.PANEL_DP) - dp(32)) / (float) w;
        float left = dp(40), top = (h - h * s) / 2f;
        homeLayer.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        homeLayer.setPivotX(0f);
        homeLayer.setPivotY(h / 2f);
        float corner = dp(16) / s; // 16dp once it's shrunk
        homeLayer.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), corner);
            }
        });
        homeLayer.setClipToOutline(true);
        // A thin bright edge round the preview, like the glass's (no shadow: lifting it would put it over Settings).
        GradientDrawable edge = new GradientDrawable();
        edge.setCornerRadius(corner);
        edge.setStroke(Math.round(dp(1.5f) / s), 0x40FFFFFF);
        homeLayer.setForeground(edge);
        homeLayer.animate().cancel();
        homeLayer.animate().scaleX(s).scaleY(s).translationX(left)
                .setInterpolator(new DecelerateInterpolator(2f)).setDuration(360).start();
        settingsBackdrop.setImageBitmap(glass.current());
        settingsBackdrop.animate().cancel();
        settingsBackdrop.animate().alpha(1f).setDuration(360).start();
        previewFocus = true; // the first dock app shows the focus look, so changes to it can be seen
        showPreview(true);
        settings = new SettingsScreen(this, settingsHost, settingsSections(), left, top);
        settings.setAlpha(0f);
        root.addView(settings, new FrameLayout.LayoutParams(-1, -1));
        settings.animate().alpha(1f).setDuration(260).start();
        settings.open(focus);
    }

    /** Closes Settings: anything only previewed goes back, and Home grows back to the whole screen. */
    private void closeSettings(boolean focusPill) {
        SettingsScreen s = settings;
        if (s == null) return;
        settings = null;
        if (!trial.isEmpty()) {
            trial.clear();
            applyLook();
        }
        previewFocus = false;
        showPreview(false);
        s.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        s.animate().alpha(0f).setDuration(200).withEndAction(() -> root.removeView(s)).start();
        homeLayer.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        homeLayer.animate().cancel();
        homeLayer.setForeground(null);
        homeLayer.animate().scaleX(1f).scaleY(1f).translationX(0f)
                .setInterpolator(new DecelerateInterpolator(2f)).setDuration(320)
                .withEndAction(() -> { if (settings == null) homeLayer.setClipToOutline(false); }).start();
        settingsBackdrop.animate().cancel();
        settingsBackdrop.animate().alpha(0f).setDuration(320).start();
        if (focusPill) settingsPill.requestFocus();
    }

    private final SettingsScreen.Host settingsHost = new SettingsScreen.Host() {
        @Override public String saved(SettingsScreen.Item it) {
            return it.looks != null ? currentLook() : kept(it.key, it.def);
        }

        @Override public void preview(Map<String, String> values) {
            if (trial.equals(values)) return;
            boolean same = true; // the kept choice itself: nothing to show
            for (Map.Entry<String, String> v : values.entrySet()) same &= kept(v.getKey(), def(v.getKey())).equals(v.getValue());
            if (same && trial.isEmpty()) return;
            trial.clear();
            if (!same) trial.putAll(values);
            applyLook();
        }

        @Override public void keep(Map<String, String> values) {
            trial.clear();
            keepValues(values);
            applyLook();
        }

        @Override public void leave() {
            if (trial.isEmpty()) return;
            trial.clear();
            applyLook();
        }

        @Override public void close() {
            closeSettings(true);
        }

        @Override public Typeface font(String font, int weight) {
            return Fonts.get(MainActivity.this, font, weight);
        }

        @Override public int swatch(String color) {
            return color.equals("app") ? glowColor : outlineColor(color);
        }
    };

    /** Settings' sections and what's in them. Every setting's default is def(key). */
    private List<SettingsScreen.Section> settingsSections() {
        List<SettingsScreen.Section> list = new ArrayList<>();

        SettingsScreen.Section look = new SettingsScreen.Section("Look", "◐", () -> lookTitle(currentLook()));
        SettingsScreen.Item looks = new SettingsScreen.Item("Look", null, LOOK_CHOICES, "glass");
        looks.looks = LOOKS;
        looks.hint = "The dock and apps in one go. Move onto one to see it on Home.";
        look.direct = looks;
        list.add(look);

        SettingsScreen.Section bg = new SettingsScreen.Section("Background", "▣", this::backgroundSummary);
        bg.open = () -> {
            pickerFromSettings = true;
            closeSettings(false);
            loadMyPhotos(() -> openBackgroundPicker(null));
        };
        list.add(bg);

        SettingsScreen.Section dock = new SettingsScreen.Section("Dock", "▭",
                () -> choiceName(BANDS, look("dock_band", def("dock_band"))) + " band  ·  " + dockSize() + " apps");
        dock.items.add(item("Size", "dock_size", DOCK_SIZE_CHOICES));
        dock.items.add(item("Band", "dock_band", BANDS));
        dock.items.add(item("Band shape", "band_shape", BAND_SHAPES));
        dock.items.add(onOff("App names", "dock_names"));
        dock.items.add(onOff("Big title", "dock_title"));
        list.add(dock);

        SettingsScreen.Section tiles = new SettingsScreen.Section("App tiles", "▦",
                () -> choiceName(TILE_ART, look("tile_art", def("tile_art"))) + "  ·  " + cols + " per row");
        tiles.items.add(item("Picture", "tile_art", TILE_ART));
        tiles.items.add(item("Corners", "corners", CORNERS));
        tiles.items.add(item("Spacing", "tile_gap", GAPS));
        tiles.items.add(item("Apps per row", "grid_cols", COLUMNS));
        tiles.items.add(item("Names in All apps", "grid_names", GRID_NAMES));
        tiles.items.add(item("Order", "grid_order", ORDERS));
        list.add(tiles);

        SettingsScreen.Section focus = new SettingsScreen.Section("Outlines & focus", "◎",
                () -> choiceName(OUTLINES, look("outline", def("outline"))) + "  ·  "
                        + choiceName(ZOOMS, look("zoom", def("zoom"))) + " zoom");
        focus.items.add(item("Outline", "outline", OUTLINES));
        SettingsScreen.Item colors = item("Color", "outline_color", OUTLINE_COLORS);
        colors.swatches = true;
        focus.items.add(colors);
        focus.items.add(item("Width", "outline_width", WIDTHS));
        focus.items.add(onOff("Outline every app", "outline_all"));
        focus.items.add(item("Zoom", "zoom", ZOOMS));
        SettingsScreen.Item glowItem = onOff("Color glow", "glow");
        glowItem.hint = "Tints the picture behind Home the focused app's color.";
        focus.items.add(glowItem);
        list.add(focus);

        SettingsScreen.Section clockSection = new SettingsScreen.Section("Clock", "◷",
                () -> choiceName(CLOCK_STYLES, look("clock_style", def("clock_style"))) + "  ·  "
                        + choiceName(Fonts.CHOICES, look("clock_face", def("clock_face"))));
        clockSection.items.add(item("Style", "clock_style", CLOCK_STYLES));
        SettingsScreen.Item clockFont = item("Font", "clock_face", Fonts.CHOICES);
        clockFont.fonts = true;
        clockSection.items.add(clockFont);
        clockSection.items.add(item("Weight", "clock_weight", CLOCK_WEIGHTS));
        clockSection.items.add(onOff("Seconds", "clock_seconds"));
        clockSection.items.add(item("Time", "clock_24", CLOCK_HOURS));
        clockSection.items.add(onOff("Greeting & date", "clock_extra"));
        clockSection.items.add(SettingsScreen.Item.action("Your name", () -> {
            String name = look("greeting_name", "").trim();
            return name.isEmpty() ? "Not set" : name;
        }, this::askName));
        clockSection.items.add(item("Weather", "weather", WEATHER_UNITS));
        list.add(clockSection);

        SettingsScreen.Section screen = new SettingsScreen.Section("Screen & text", "Aa",
                () -> choiceName(Fonts.CHOICES, look("text_face", def("text_face"))) + " text  ·  "
                        + choiceName(DIMMING, look("dim", def("dim"))) + " dimming");
        SettingsScreen.Item textFont = item("Text font", "text_face", Fonts.CHOICES);
        textFont.fonts = true;
        screen.items.add(textFont);
        screen.items.add(onOff("Picture names", "captions"));
        screen.items.add(onOff("Photo motion", "motion"));
        screen.items.add(item("Dimming", "dim", DIMMING));
        screen.items.add(item("Inputs button", "inputs_button", INPUTS_BUTTON));
        list.add(screen);

        SettingsScreen.Section tv = new SettingsScreen.Section("TV settings", "⚙", () -> "Wi-Fi, picture and sound, apps and more");
        String[][] pages = {
                {"Wi-Fi & network", Settings.ACTION_WIFI_SETTINGS},
                {"Bluetooth & remotes", Settings.ACTION_BLUETOOTH_SETTINGS},
                {"Picture & sound", Settings.ACTION_DISPLAY_SETTINGS},
                {"Screensaver", Settings.ACTION_DREAM_SETTINGS},
                {"Storage", Settings.ACTION_INTERNAL_STORAGE_SETTINGS},
                {"Apps", Settings.ACTION_APPLICATION_SETTINGS},
                {"Date & time", Settings.ACTION_DATE_SETTINGS},
                {"Developer options", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS},
                {"All settings", Settings.ACTION_SETTINGS}};
        for (String[] page : pages) {
            // A page this TV doesn't have opens its settings instead.
            tv.items.add(SettingsScreen.Item.action(page[0], null, () -> {
                if (!launch(new Intent(page[1]))) launch(new Intent(Settings.ACTION_SETTINGS));
            }));
        }
        list.add(tv);

        SettingsScreen.Section reset = new SettingsScreen.Section("Reset Home", "↺", () -> "Back to how Home started");
        reset.note = "Every look, the dock and the background go back to how Home started. Nothing on the TV changes.";
        SettingsScreen.Item resetAll = SettingsScreen.Item.action("Reset everything", null, () -> {
            resetHome();
            if (settings != null) settings.back();
        });
        SettingsScreen.Item cancel = SettingsScreen.Item.action("Cancel", null, () -> { if (settings != null) settings.back(); });
        resetAll.plain = true;
        cancel.plain = true;
        reset.items.add(resetAll);
        reset.items.add(cancel);
        list.add(reset);
        return list;
    }

    private SettingsScreen.Item item(String name, String key, String[][] options) {
        return new SettingsScreen.Item(name, key, options, def(key));
    }

    private SettingsScreen.Item onOff(String name, String key) {
        return SettingsScreen.Item.onOff(name, key, Boolean.parseBoolean(def(key)));
    }

    private static String choiceName(String[][] options, String id) {
        for (String[] o : options) if (o[0].equals(id)) return o[1];
        return id;
    }

    /** Settings' line for Background: what it shows, and how often it changes if it takes turns. */
    private String backgroundSummary() {
        String bg = background(), what;
        if (bg.equals("all")) what = "Built-in photos";
        else if (bg.equals("mine")) what = "Your pictures";
        else if (bg.equals("mix")) what = "Your mix";
        else if (bg.equals("black")) what = "Black";
        else if (bg.startsWith("cat:")) what = categoryName(bg.substring(4));
        else if (bg.startsWith("photo:")) what = photoName(bg.substring(6));
        else what = "One of your pictures";
        return turnsNow() != null ? what + "  ·  " + intervalWord() : what;
    }

    private String categoryName(String id) {
        for (Backgrounds.Category c : online.categories) if (c.id.equals(id)) return c.name;
        return id;
    }

    /** The settings a look sets, the same for every look, so switching between them always lands the same. */
    static final String[] LOOK_KEYS = {"dock_band", "band_shape", "tile_art", "corners", "tile_gap", "outline",
            "outline_color", "outline_width", "outline_all", "zoom", "glow", "dock_names"};
    static final String[][] LOOK_CHOICES = {
            {"glass", "Glass", "Logos on glass tiles and a soft light"},
            {"classic", "Classic", "The apps' full banners and a white ring"},
            {"bold", "Bold", "Each app's own color, a little bigger"}};
    static final Map<String, Map<String, String>> LOOKS = new HashMap<>();
    static {
        addLook("glass", "glass", "rounded", "logos", "rounded", "normal", "soft", "white", "normal", "false", "small", "false", "false");
        addLook("classic", "frosted", "rounded", "banners", "rounded", "normal", "ring", "white", "normal", "false", "normal", "false", "false");
        addLook("bold", "tint", "rounded", "banners", "round", "wide", "both", "app", "thick", "false", "big", "false", "false");
    }

    /** The Minimal look 1.5 and 1.6 had (no band, logos with their names), taken out in 1.7 at David's ask. */
    private static final String[] MINIMAL = {"clear", "rounded", "logos", "rounded", "wide", "soft", "white", "thin",
            "false", "small", "false", "true"};

    /** A Home kept in the Minimal look moves to Glass, once, so taking it out doesn't leave Home looking like it. */
    private void leaveMinimal() {
        android.content.SharedPreferences p = getPreferences(MODE_PRIVATE);
        if (p.getBoolean("minimal_gone", false)) return;
        boolean minimal = true;
        for (int i = 0; i < LOOK_KEYS.length; i++) minimal &= kept(LOOK_KEYS[i], def(LOOK_KEYS[i])).equals(MINIMAL[i]);
        if (minimal) keepValues(LOOKS.get("glass"));
        p.edit().putBoolean("minimal_gone", true).apply();
    }

    private static void addLook(String id, String... values) {
        Map<String, String> look = new HashMap<>();
        for (int i = 0; i < LOOK_KEYS.length; i++) look.put(LOOK_KEYS[i], values[i]);
        LOOKS.put(id, Collections.unmodifiableMap(look));
    }

    /** The look Home is in now (as kept), or "" if its settings have been changed from all of them. */
    private String currentLook() {
        for (String[] l : LOOK_CHOICES) {
            boolean all = true;
            for (Map.Entry<String, String> e : LOOKS.get(l[0]).entrySet()) {
                all &= kept(e.getKey(), def(e.getKey())).equals(e.getValue());
            }
            if (all) return l[0];
        }
        return "";
    }

    private static String lookTitle(String id) {
        for (String[] l : LOOK_CHOICES) if (l[0].equals(id)) return l[1];
        return "Your own";
    }

    static final String[][] DOCK_SIZE_CHOICES = {{"3", "3 apps"}, {"4", "4 apps"}, {"5", "5 apps"}, {"6", "6 apps"},
            {"7", "7 apps"}, {"8", "8 apps"}};
    static final Set<String> BOOL_KEYS = new HashSet<>(Arrays.asList("dock_names", "dock_title", "outline_all", "glow",
            "clock_seconds", "clock_extra", "captions", "motion"));

    /** How Home starts: each setting's default (the Glass look). */
    private String def(String key) {
        switch (key) {
            case "dock_band": return "glass";
            case "tile_art": return "logos";
            case "outline": return "soft";
            case "zoom": return "small";
            case "band_shape": case "corners": return "rounded";
            case "tile_gap": case "outline_width": case "dim": return "normal";
            case "outline_color": return "white";
            case "outline_all": case "glow": case "dock_names": case "clock_seconds": case "motion": return "false";
            case "dock_title": case "clock_extra": case "captions": return "true";
            case "grid_cols": return String.valueOf(configCols);
            case "grid_names": return "focus";
            case "grid_order": return "az";
            case "clock_style": return "left";
            case "clock_face": case "text_face": case "clock_24": return "system";
            case "clock_weight": return "thin";
            case "weather": return Weather.defaultUnit();
            case "inputs_button": return "auto";
            case "dock_size": return String.valueOf(DEFAULT_DOCK_SIZE);
            default: return "";
        }
    }

    /** A setting as it's kept, whatever the preview is showing. */
    private String kept(String key, String def) {
        if (key.equals("dock_size")) {
            return String.valueOf(Math.max(1, getSharedPreferences("tvkit", MODE_PRIVATE).getInt("dock_size", DEFAULT_DOCK_SIZE)));
        }
        android.content.SharedPreferences p = getPreferences(MODE_PRIVATE);
        if (BOOL_KEYS.contains(key)) return String.valueOf(p.getBoolean(key, Boolean.parseBoolean(def)));
        return p.getString(key, def);
    }

    /** Keeps what Settings chose: on/off settings as such, the dock's size where TV-Kit keeps it. */
    private void keepValues(Map<String, String> values) {
        android.content.SharedPreferences.Editor e = getPreferences(MODE_PRIVATE).edit();
        String size = null;
        for (Map.Entry<String, String> v : values.entrySet()) {
            if (v.getKey().equals("dock_size")) size = v.getValue();
            else if (BOOL_KEYS.contains(v.getKey())) e.putBoolean(v.getKey(), Boolean.parseBoolean(v.getValue()));
            else e.putString(v.getKey(), v.getValue());
        }
        e.apply();
        if (size != null) {
            try {
                setDockSize(Integer.parseInt(size), null);
            } catch (NumberFormatException ignored) { }
        }
    }

    /** Settings > Clock > Your name: typed with the TV's keyboard, for "GOOD EVENING, DAVID". Empty leaves it out. */
    private void askName() {
        android.widget.EditText field = new android.widget.EditText(this);
        field.setSingleLine(true);
        field.setText(look("greeting_name", ""));
        field.setSelection(field.getText().length());
        field.setHint("Your first name");
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(20)});
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(field);
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Your name, for the greeting")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    getPreferences(MODE_PRIVATE).edit().putString("greeting_name", field.getText().toString().trim()).apply();
                    applyLook();
                })
                .setNegativeButton("Cancel", null)
                .setOnDismissListener(d -> { if (settings != null && !isFinishing() && !isDestroyed()) settings.refresh(); })
                .show();
    }

    /**
     * Background (the built-in photos, every minute), dock apps (the ones TV-Kit set, or config.xml's), dock size
     * and every look in Settings go back to how Home started. Downloads stay cached; nothing on the TV changes.
     */
    private void resetHome() {
        getPreferences(MODE_PRIVATE).edit().clear().apply();
        android.content.SharedPreferences tvkit = getSharedPreferences("tvkit", MODE_PRIVATE);
        String first = tvkit.getString("dock_original", "");
        android.content.SharedPreferences.Editor e = tvkit.edit().remove("dock_size");
        if (first.isEmpty()) e.remove("dock"); else e.putString("dock", first);
        e.apply();
        dockApps = getResources().getStringArray(R.array.dock_apps);
        takeDock(null);
        int n = dockApps.length;
        if (n > DEFAULT_DOCK_SIZE) tvkit.edit().putInt("dock_size", n).apply();
        turnFor = null;
        turnKey = null;
        wallIndex = -1;
        applyLook();
        refreshBackground();
        Toast.makeText(this, "Home is back to how it started", Toast.LENGTH_SHORT).show();
    }

    static final String[][] BANDS = {{"glass", "Glass"}, {"frosted", "Frosted"}, {"dark", "Dark"}, {"tint", "App's color"},
            {"clear", "None"}};
    static final String[][] BAND_SHAPES = {{"rounded", "Rounded"}, {"square", "Square"}, {"pill", "Pill"}};
    static final String[][] CORNERS = {{"rounded", "Rounded"}, {"square", "Square"}, {"round", "Round"}};
    static final String[][] TILE_ART = {{"logos", "Logos on glass"}, {"banners", "Banners"}, {"icons", "Icons"}};
    static final String[][] GAPS = {{"normal", "Normal"}, {"tight", "Tight"}, {"wide", "Wide"}};
    static final String[][] COLUMNS = {{"4", "4"}, {"5", "5"}, {"6", "6"}, {"7", "7"}};
    static final String[][] GRID_NAMES = {{"focus", "When focused"}, {"always", "Always"}, {"never", "Never"}};
    static final String[][] ORDERS = {{"az", "A to Z"}, {"new", "Newest first"}};
    static final String[][] OUTLINES = {{"soft", "Soft light"}, {"ring", "Ring"}, {"glow", "Glow"}, {"both", "Ring + glow"},
            {"none", "None"}};
    static final String[][] WIDTHS = {{"normal", "Normal"}, {"thin", "Thin"}, {"thick", "Thick"}};
    static final String[][] ZOOMS = {{"small", "Small"}, {"normal", "Normal"}, {"big", "Big"}, {"off", "Off"}};
    static final String[][] CLOCK_STYLES = {{"left", "Top left"}, {"center", "Big, centered"}, {"analog", "Analog"}};
    static final String[][] CLOCK_WEIGHTS = {{"thin", "Thin"}, {"light", "Light"}, {"bold", "Bold"}};
    static final String[][] WEATHER_UNITS = {{"f", "°F"}, {"c", "°C"}, {"off", "Off"}};
    static final String[][] CLOCK_HOURS = {{"system", "TV's setting"}, {"12", "12-hour"}, {"24", "24-hour"}};
    static final String[][] DIMMING = {{"normal", "Normal"}, {"light", "Light"}, {"strong", "Strong"}};
    static final String[][] INPUTS_BUTTON = {{"auto", "Auto"}, {"always", "Always"}, {"off", "Off"}};

    /** A setting: what Settings is previewing if it's this one, else what's kept. */
    private String look(String key, String def) {
        String t = trial.get(key);
        return t != null ? t : getPreferences(MODE_PRIVATE).getString(key, def);
    }

    private boolean lookOn(String key, boolean def) {
        String t = trial.get(key);
        return t != null ? Boolean.parseBoolean(t) : getPreferences(MODE_PRIVATE).getBoolean(key, def);
    }

    /** Every look from Settings: the dock's band and title, the clock, the screen, the Inputs pill, then the tiles. */
    private void applyLook() {
        try {
            cols = Math.max(1, Integer.parseInt(look("grid_cols", String.valueOf(configCols))));
        } catch (NumberFormatException e) {
            cols = configCols;
        }
        applyBand();
        title.setVisibility(lookOn("dock_title", true) ? View.VISIBLE : View.GONE);
        glow.setVisibility(lookOn("glow", false) ? View.VISIBLE : View.INVISIBLE);

        applyClock();
        // Screen & text > Text font: the greeting, date, big title, the picture's name and the apps' names.
        greeting.setTypeface(textFace(500));
        date.setTypeface(textFace(500));
        appsLabel.setTypeface(textFace(500));
        title.setTypeface(textFace(300));
        caption.setTypeface(textFace(300));

        String dim = look("dim", "normal");
        scrimView.setAlpha(dim.equals("light") ? 0.55f : 1f);
        dimView.setAlpha(dim.equals("strong") ? 0.3f : 0f);
        glass.setShade(scrimView.getAlpha(), dimView.getAlpha()); // the glass as dark as the screen round it
        applyMotion();
        setCaption(captionText);
        updateInputsPill();
        updateWeather();
        layoutApps();
        handler.removeCallbacks(videoGlass);
        handler.post(videoGlass);
    }

    /** Home's own settings, where the screensaver reads them too (the file getPreferences uses for MainActivity). */
    static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("MainActivity", MODE_PRIVATE);
    }

    private Typeface textFace(int weight) {
        return Fonts.get(this, look("text_face", "system"), weight);
    }

    /** Settings > Clock: top left or big and centered, digits or analog, its font and weight, seconds, greeting. */
    private void applyClock() {
        String style = look("clock_style", "left");
        boolean center = style.equals("center"), isAnalog = style.equals("analog");
        String face = look("clock_face", "system"), w = look("clock_weight", "thin");
        int weight = w.equals("bold") ? 600 : w.equals("light") ? 300 : 100;
        clock.setTypeface(Fonts.get(this, face, weight));
        secs.setTypeface(Fonts.get(this, face, Math.max(300, weight)));
        ampm.setTypeface(Fonts.get(this, face, 300));
        temp.setTypeface(Fonts.get(this, face, Math.max(300, weight)));
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, center ? 96 : 54);
        secs.setTextSize(TypedValue.COMPLEX_UNIT_SP, center ? 36 : 22);
        ampm.setTextSize(TypedValue.COMPLEX_UNIT_SP, center ? 18 : 12);
        temp.setTextSize(TypedValue.COMPLEX_UNIT_SP, center ? 36 : 22);
        int iconSize = dp(center ? 36 : 24);
        LinearLayout.LayoutParams ip = (LinearLayout.LayoutParams) weatherIcon.getLayoutParams();
        ip.width = iconSize;
        ip.height = iconSize;
        ip.setMargins(dp(center ? 28 : 20), 0, dp(center ? 8 : 6), dp(center ? 16 : 8));
        weatherIcon.setLayoutParams(ip);
        ((LinearLayout.LayoutParams) temp.getLayoutParams()).bottomMargin = dp(center ? 10 : 4);
        ((LinearLayout.LayoutParams) ampm.getLayoutParams()).bottomMargin = dp(center ? 16 : 8);
        clock.setVisibility(isAnalog ? View.GONE : View.VISIBLE);
        ampm.setVisibility(isAnalog ? View.GONE : View.VISIBLE);
        analog.setVisibility(isAnalog ? View.VISIBLE : View.GONE);
        String accent = look("outline_color", "white"); // the second hand matches the focus outline
        accentFromApp = accent.equals("app");
        analog.setAccent(accentFromApp ? glowColor : outlineColor(accent));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) clockBlock.getLayoutParams();
        lp.gravity = (center ? Gravity.CENTER_HORIZONTAL : Gravity.START) | Gravity.TOP;
        lp.topMargin = center ? dp(30) : 0;
        clockBlock.setLayoutParams(lp);
        clockBlock.setGravity(center ? Gravity.CENTER_HORIZONTAL : Gravity.START);
        clockRow.setGravity((center ? Gravity.CENTER_HORIZONTAL : Gravity.START) | Gravity.BOTTOM);
        // Letter spacing isn't measured, so the right padding that makes room for it would push centered words left.
        for (TextView t : new TextView[]{greeting, date}) t.setPadding(center ? dp(16) : 0, 0, dp(16), 0);
        // The picture's name goes under a centred clock, and under the pills otherwise.
        ViewGroup home = center ? clockBlock : pillSide;
        if (caption.getParent() != home) {
            ((ViewGroup) caption.getParent()).removeView(caption);
            home.addView(caption, llp(-2, -2, 0, dp(center ? 12 : 14), 0, 0));
        }
        caption.setGravity(center ? Gravity.CENTER_HORIZONTAL : Gravity.END);
        caption.setMaxWidth(dp(center ? 560 : 360));
        int extra = lookOn("clock_extra", true) ? View.VISIBLE : View.GONE;
        greeting.setVisibility(extra);
        date.setVisibility(extra);
        updateClock();
        tickSeconds();
    }

    /** Seconds (or an analog face with a second hand) need the clock updated every second while Home is in front. */
    private void tickSeconds() {
        handler.removeCallbacks(everySecond);
        if (resumed && lookOn("clock_seconds", false)) handler.post(everySecond);
    }

    /** The weather beside the clock, if Settings > Clock > Weather is on and Home has heard it lately. */
    private void showWeather() {
        android.content.SharedPreferences p = getPreferences(MODE_PRIVATE);
        String t = Weather.temperature(p, look("weather", Weather.defaultUnit()));
        int vis = t == null ? View.GONE : View.VISIBLE;
        temp.setVisibility(vis);
        weatherIcon.setVisibility(vis);
        if (t == null) return;
        temp.setText(t);
        weatherArt.set(p.getInt("weather_code", 0), p.getBoolean("weather_day", true));
    }

    /** Asks for the weather when it's due: every 30 minutes, 5 after a failure, or straight away for a new unit. */
    private void updateWeather() {
        String unit = look("weather", Weather.defaultUnit());
        android.content.SharedPreferences p = getPreferences(MODE_PRIVATE);
        long now = System.currentTimeMillis();
        boolean changed = !unit.equals(p.getString("weather_unit", ""));
        boolean due = changed || now - p.getLong("weather_at", 0) >= Weather.EVERY_MS;
        if (unit.equals("off") || weatherBusy || !due || (!changed && now - weatherTried < Weather.RETRY_MS)) {
            showWeather();
            return;
        }
        weatherTried = now;
        weatherBusy = true;
        new Thread(() -> {
            try {
                Weather.update(p, unit.equals("f"));
            } catch (IOException | org.json.JSONException | RuntimeException ignored) {
                // Offline for now: tried again in 5 minutes.
            }
            runOnUiThread(() -> {
                weatherBusy = false;
                if (!isDestroyed()) showWeather();
            });
        }).start();
    }

    /** Dock > Band and Band shape. */
    private void applyBand() {
        String shape = look("band_shape", "rounded");
        dockBand.setCornerRadius(dp(shape.equals("square") ? 6 : shape.equals("pill") ? 200 : 26)); // a pill is clamped to half its height
        String band = look("dock_band", "glass");
        bandTint = band.equals("tint");
        bandGlass = band.equals("glass");
        float radius = dp(shape.equals("square") ? 6 : shape.equals("pill") ? 200 : 26);
        glass.setRadius(radius);
        dockRow.setBackground(bandGlass ? glass : dockBand);
        switch (band) {
            case "dark":
                dockBand.setColor(0x8C000000);
                dockBand.setStroke(dp(1), 0x1AFFFFFF);
                break;
            case "tint":
                tintBand(glowColor);
                break;
            case "clear":
                dockBand.setColor(Color.TRANSPARENT);
                dockBand.setStroke(0, Color.TRANSPARENT);
                break;
            default:
                dockBand.setColor(0x1FFFFFFF);
                dockBand.setStroke(dp(1), 0x14FFFFFF);
        }
    }

    /** Band: App's color is a deep shade of the focused dock app's color, changing with the glow. */
    private void tintBand(int color) {
        dockBand.setColor(withAlpha(darken(color, 0.5f), 0.55f));
        dockBand.setStroke(dp(1), withAlpha(color, 0.35f));
    }

    private int cornerRadius() {
        switch (look("corners", "rounded")) {
            case "square":
                return dp(3);
            case "round":
                return dp(22);
            default:
                return dp(10);
        }
    }

    /** Clock & screen > Photo motion: the photos drift and zoom very slowly, back and forth, while Home is in front. */
    private void applyMotion() {
        if (!lookOn("motion", false)) {
            if (motionAnim != null) motionAnim.cancel();
            motionAnim = null;
            wallBox.setScaleX(1f);
            wallBox.setScaleY(1f);
            wallBox.setTranslationX(0f);
            return;
        }
        if (motionAnim != null) return;
        motionAnim = ObjectAnimator.ofPropertyValuesHolder(wallBox,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.08f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.08f),
                PropertyValuesHolder.ofFloat(View.TRANSLATION_X, 0f, -dp(16)));
        motionAnim.setDuration(45_000);
        motionAnim.setRepeatCount(ValueAnimator.INFINITE);
        motionAnim.setRepeatMode(ValueAnimator.REVERSE);
        motionAnim.setInterpolator(new AccelerateDecelerateInterpolator());
        motionAnim.addUpdateListener(a -> { if (bandGlass) dockRow.invalidate(); });
        motionAnim.start();
        if (!resumed) motionAnim.pause();
    }

    /** Clock & screen > Picture names: what the picture is, under the pills, for the ones that have a name. */
    private void setCaption(String text) {
        captionText = text;
        if (caption == null) return;
        caption.animate().cancel();
        if (text == null || !lookOn("captions", true)) {
            caption.animate().alpha(0f).setDuration(400).start();
            return;
        }
        if (text.contentEquals(caption.getText()) && caption.getAlpha() > 0f) {
            caption.animate().alpha(1f).setDuration(400).start();
            return;
        }
        caption.animate().alpha(0f).setDuration(caption.getAlpha() > 0f ? 250 : 0).withEndAction(() -> {
            caption.setText(text);
            caption.animate().alpha(1f).setDuration(700).start();
        }).start();
    }

    /** A background's name: a built-in photo's from wallpapers.xml, an online one's from its list (Bing's say where). */
    private String captionFor(String key) {
        if (key == null) return null;
        if (key.startsWith("a:")) return Pictures.builtInName(this, key.substring(2));
        if (key.startsWith("u:") || key.startsWith("v:")) {
            String name = online.title(key.substring(2));
            return Pictures.cleanCaption(name != null ? name : mixName(key));
        }
        return null;
    }

    // ---------------------------------------------------------------- Settings > Background

    /**
     * Settings > Background. Home's apps fade away and a row of choices runs along the bottom: the built-in photos,
     * yours, the online categories (taking turns), then each photo on its own, and black. The background shows each
     * one as it's focused; OK keeps it, Back puts back what was there. Under the row: how often they change.
     */
    private void openBackgroundPicker(String focusOn) {
        if (picker != null) return;
        String inUse = background(), focusValue = focusOn != null ? focusOn : inUse;
        savedTurnFor = turnFor;
        savedTurnKey = turnKey;
        savedChangedAt = wallChangedAt;

        picker = new FrameLayout(this);
        picker.setClipChildren(false);
        scroll.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        scroll.animate().alpha(0f).setDuration(250).start();
        glow.animate().alpha(0f).setDuration(250).start();
        gridShade.animate().alpha(0f).setDuration(250).start();

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        TextView heading = text(10, "sans-serif-medium", 0xB3FFFFFF);
        heading.setText("BACKGROUND");
        heading.setLetterSpacing(0.25f);
        top.addView(heading);
        TextView hint = text(12, "sans-serif-light", 0x99FFFFFF);
        hint.setText("OK to choose  ·  Hold OK to add to Your mix  ·  Back to leave it as it was");
        top.addView(hint, llp(-2, -2, 0, dp(6), 0, 0));
        for (TextView t : new TextView[]{heading, hint}) t.setShadowLayer(dp(10), 0, dp(1), 0xB3000000);
        picker.addView(top, lp(-2, -2, Gravity.TOP | Gravity.START, dp(48), dp(36), dp(48), 0));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setClipChildren(false);
        bottom.setClipToPadding(false);
        pickerTitle = text(34, "sans-serif-light", Color.WHITE);
        pickerTitle.setShadowLayer(dp(18), 0, 0, 0x66000000);
        pickerTitle.setSingleLine(true);
        bottom.addView(pickerTitle, llp(-2, -2, dp(56), 0, dp(48), 0));
        pickerNote = text(13, "sans-serif-light", 0xCCFFFFFF);
        pickerNote.setShadowLayer(dp(10), 0, dp(1), 0xB3000000);
        pickerNote.setSingleLine(true);
        pickerNote.setText(" ");
        bottom.addView(pickerNote, llp(-2, -2, dp(57), dp(2), dp(48), 0));

        HorizontalScrollView strip = new CardStrip(this, dp(48));
        strip.setHorizontalScrollBarEnabled(false);
        strip.setOverScrollMode(View.OVER_SCROLL_NEVER);
        strip.setClipChildren(false);
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(dp(48), dp(16), dp(28), dp(16));
        strip.addView(row);
        bottom.addView(strip, new LinearLayout.LayoutParams(-1, -2));

        intervalPill = pill("", "↻", false);
        intervalPill.setText("↻  " + intervalText());
        intervalPill.setOnClickListener(v -> {
            long now = wallInterval() / 60_000L;
            int at = INTERVALS_MIN.length - 1; // one that isn't listed goes to the first
            for (int k = 0; k < INTERVALS_MIN.length; k++) if (INTERVALS_MIN[k] == now) at = k;
            getPreferences(MODE_PRIVATE).edit().putLong("interval_min", INTERVALS_MIN[(at + 1) % INTERVALS_MIN.length]).apply();
            intervalPill.setText("↻  " + intervalText());
        });
        bottom.addView(intervalPill, llp(-2, dp(30), dp(48), dp(2), 0, 0));
        picker.addView(bottom, lp(-1, -2, Gravity.BOTTOM, 0, 0, 0, dp(30)));

        // The choices. Small copies of the photos load off the main thread (want: which views get which picture).
        Map<String, List<ImageView>> want = new HashMap<>();
        List<View> cards = new ArrayList<>();
        List<String> builtIn = new ArrayList<>();
        for (String f : wallpapers) builtIn.add("a:" + f);
        cards.add(pickerCard("Built-in photos", "The " + wallpapers.length + " nature photos that come with Home, taking turns",
                mosaic(want, builtIn), "all", inUse, () -> previewTurns("all"), null));

        String mineNote;
        View mineArt;
        Runnable minePick = null;
        if (!canSeePhotos()) {
            mineNote = "Press OK to let Home see the pictures on this TV";
            mineArt = cardText("Allow access");
            minePick = this::askForPhotos;
        } else if (myPhotos.isEmpty()) {
            mineNote = "None yet. Send pictures to the TV with Send Files to TV, then come back here.";
            mineArt = cardText("No pictures yet");
            minePick = () -> { };
        } else {
            List<String> mine = new ArrayList<>();
            for (MyPhoto p : myPhotos) mine.add("m:" + p.id);
            mineNote = myPhotos.size() + (myPhotos.size() == 1 ? " picture" : " pictures") + " on this TV, taking turns";
            mineArt = mosaic(want, mine);
        }
        cards.add(pickerCard("Your photos", mineNote, mineArt, "mine", inUse, () -> previewTurns("mine"), minePick));

        // Your mix: the categories and pictures added to it (hold OK on them), taking turns.
        List<String> mixKeys = new ArrayList<>();
        for (String entry : mix()) {
            String key = mixKey(entry);
            mixKeys.add(key.startsWith("cat:") ? "c:" + key.substring(4) : key);
        }
        View mixArt = mixKeys.isEmpty() ? cardText("Hold OK to add") : mosaic(want, mixKeys);
        cards.add(pickerCard("Your mix", this::mixNote, mixArt, "mix", inUse, () -> previewTurns("mix"), () -> {
            if (mix().isEmpty()) note("Hold OK on categories or pictures to add them to Your mix first.");
            else closePicker("mix");
        }));

        for (Backgrounds.Category cat : online.categories) {
            ImageView art = thumbView();
            loadCover(cat, art);
            String note = !cat.note.isEmpty() ? cat.note : cat.video ? "Moving scenes from public GitHub collections, taking turns"
                    : "From public GitHub wallpaper collections, taking turns";
            cards.add(pickerCard(cat.name, note, cat.video ? withPlayMark(art) : art, "cat:" + cat.id, inUse,
                    () -> previewTurns("cat:" + cat.id), null));
        }

        java.text.DateFormat dates = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM);
        for (int i = 0; i < Math.min(MY_PHOTO_CARDS, myPhotos.size()); i++) {
            MyPhoto p = myPhotos.get(i);
            ImageView iv = thumbView();
            want.computeIfAbsent("m:" + p.id, k -> new ArrayList<>()).add(iv);
            cards.add(pickerCard("Your photo, " + dates.format(new java.util.Date(p.when)), "", iv, "my:" + p.id, inUse,
                    () -> showBackground("m:" + p.id), null));
        }
        for (String f : wallpapers) {
            ImageView iv = thumbView();
            want.computeIfAbsent("a:" + f, k -> new ArrayList<>()).add(iv);
            cards.add(pickerCard(photoName(f), "", iv, "photo:" + f, inUse, () -> showBackground("a:" + f), null));
        }
        TextView black = cardText("Black");
        black.setBackgroundColor(Color.BLACK);
        cards.add(pickerCard("Black", "", black, "black", inUse, () -> showBackground(null), null));
        loadThumbs(want);

        int focus = 0;
        for (int i = 0; i < cards.size(); i++) {
            View c = cards.get(i);
            c.setNextFocusLeftId(i == 0 ? c.getId() : cards.get(i - 1).getId());
            c.setNextFocusRightId(i == cards.size() - 1 ? c.getId() : cards.get(i + 1).getId());
            c.setNextFocusUpId(c.getId());
            c.setNextFocusDownId(intervalPill.getId());
            row.addView(c, llp(dp(168), -2, 0, 0, dp(20), 0));
            if (focusValue.equals(c.getTag())) focus = i;
        }
        intervalPill.setNextFocusLeftId(intervalPill.getId());
        intervalPill.setNextFocusRightId(intervalPill.getId());
        intervalPill.setNextFocusDownId(intervalPill.getId());

        picker.setAlpha(0f);
        root.addView(picker, new FrameLayout.LayoutParams(-1, -1));
        picker.animate().alpha(1f).setDuration(250).start();
        cards.get(focus).requestFocus();
    }

    // ---------------------------------------------------------------- Settings > Background > Your mix

    /**
     * Your mix: categories ("cat:forests") and single pictures ("a:<file>", "m:<id>", or an online one "u:<url>" with
     * its name after a tab), added by holding OK on them in Settings > Background. Kept with Home's settings.
     */
    private List<String> mix() {
        List<String> out = new ArrayList<>();
        for (String line : getPreferences(MODE_PRIVATE).getString("mix", "").split("\n")) if (!line.isEmpty()) out.add(line);
        return out;
    }

    static String mixKey(String entry) {
        int tab = entry.indexOf('\t');
        return tab < 0 ? entry : entry.substring(0, tab);
    }

    private boolean inMix(String key) {
        for (String e : mix()) if (mixKey(e).equals(key)) return true;
        return false;
    }

    /** The name kept with an online picture in Your mix, for when its category's list isn't loaded. */
    private String mixName(String key) {
        for (String e : mix()) {
            int tab = e.indexOf('\t');
            if (tab > 0 && e.substring(0, tab).equals(key)) return e.substring(tab + 1);
        }
        return null;
    }

    /** Adds to Your mix, or takes out if it's there already. True if it went in. */
    private boolean toggleMix(String key, String name) {
        List<String> mix = mix();
        for (int i = 0; i < mix.size(); i++) {
            if (mixKey(mix.get(i)).equals(key)) {
                mix.remove(i);
                saveMix(mix);
                return false;
            }
        }
        while (mix.size() >= MIX_MAX) mix.remove(0);
        mix.add(name == null || name.isEmpty() ? key : key + "\t" + name.replaceAll("[\\t\\n]", " "));
        saveMix(mix);
        return true;
    }

    private void saveMix(List<String> mix) {
        getPreferences(MODE_PRIVATE).edit().putString("mix", String.join("\n", mix)).apply();
    }

    /** What a picker card puts in Your mix: a category, or one picture; null for the rest. */
    private static String mixKeyFor(String value) {
        if (value.startsWith("cat:")) return value;
        if (value.startsWith("my:")) return "m:" + value.substring(3);
        if (value.startsWith("photo:")) return "a:" + value.substring(6);
        return null;
    }

    private String mixNote() {
        int cats = 0, pictures = 0;
        for (String e : mix()) if (e.startsWith("cat:")) cats++; else pictures++;
        if (cats + pictures == 0) return "Hold OK on categories or pictures to add them here";
        String c = cats == 0 ? "" : cats + (cats == 1 ? " category" : " categories");
        String p = pictures == 0 ? "" : pictures + (pictures == 1 ? " picture" : " pictures");
        return c + (cats > 0 && pictures > 0 ? " and " : "") + p + ", taking turns";
    }

    /**
     * Hold OK on a card in Settings > Background: put it in Your mix or take it out. On a category it can also keep
     * just the picture showing behind, and on Your mix itself empty it.
     */
    private void holdCard(View card, String value, String name) {
        List<TextView> rows = new ArrayList<>();
        String key = mixKeyFor(value);
        if (value.equals("mix")) {
            if (!mix().isEmpty()) rows.add(menuRow("Empty Your mix", () -> {
                saveMix(new ArrayList<>());
                refreshMixBadges();
                note("Your mix is empty now.");
            }));
        } else if (key != null) {
            boolean in = inMix(key);
            rows.add(menuRow(in ? "Remove from Your mix" : "Add to Your mix", () -> {
                toggleMix(key, null);
                refreshMixBadges();
                note(in ? name + " is out of Your mix." : name + " is in Your mix. Pick Your mix to see it all taking turns.");
            }));
            String shown = wantedPhoto;
            if (value.startsWith("cat:") && value.equals(turnFor) && shown != null
                    && (shown.startsWith("u:") || shown.startsWith("v:"))) {
                boolean kept = inMix(shown);
                rows.add(menuRow(kept ? "Remove this picture" : "Add this picture only", () -> {
                    toggleMix(shown, captionFor(shown));
                    note(kept ? "That picture is out of Your mix." : "That picture is in Your mix.");
                }));
            }
        }
        if (rows.isEmpty()) {
            note("Hold OK on a category or a picture to add it to Your mix.");
            return;
        }
        showMenu(card, rows, name);
    }

    private void refreshMixBadges() {
        for (Map.Entry<String, View> e : mixBadges.entrySet()) {
            String key = mixKeyFor(e.getKey());
            e.getValue().setVisibility(key != null && inMix(key) ? View.VISIBLE : View.GONE);
        }
    }

    /** A small white heart on a dark disc: in Your mix. */
    static final class HeartBadge extends android.graphics.drawable.Drawable {
        private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG), heart = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path shape = new android.graphics.Path();

        HeartBadge() {
            disc.setColor(0x99000000);
            heart.setColor(0xFFFFFFFF);
            shape.moveTo(12, 19.2f);
            shape.cubicTo(6.2f, 15, 4.5f, 12.2f, 4.5f, 9.6f);
            shape.cubicTo(4.5f, 7.3f, 6.3f, 5.7f, 8.3f, 5.7f);
            shape.cubicTo(9.8f, 5.7f, 11.1f, 6.5f, 12, 7.9f);
            shape.cubicTo(12.9f, 6.5f, 14.2f, 5.7f, 15.7f, 5.7f);
            shape.cubicTo(17.7f, 5.7f, 19.5f, 7.3f, 19.5f, 9.6f);
            shape.cubicTo(19.5f, 12.2f, 17.8f, 15, 12, 19.2f);
            shape.close();
        }

        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            float s = Math.min(b.width(), b.height()) / 24f;
            c.save();
            c.translate(b.exactCenterX() - 12 * s, b.exactCenterY() - 12 * s);
            c.scale(s, s);
            c.drawCircle(12, 12, 12, disc);
            c.drawPath(shape, heart);
            c.restore();
        }

        @Override public void setAlpha(int alpha) { }

        @Override public void setColorFilter(android.graphics.ColorFilter cf) { }

        @Override @SuppressWarnings("deprecation") public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    /** Focus on a "taking turns" card: what's up from it now, or its next one. */
    private void previewTurns(String turns) {
        if (turns.equals(turnFor) && turnKey != null) showBackground(turnKey);
        else if ((!turns.equals("mine") || !myPhotos.isEmpty()) && (!turns.equals("mix") || !mix().isEmpty())) advance(turns);
    }

    /**
     * One choice: 16:9 art, a tick on the one in use, and its name and note over the row while it's focused.
     * OK keeps it (pick, when given, does something else instead).
     */
    private View pickerCard(String name, String note, View art, String value, String inUse, Runnable preview, Runnable pick) {
        return pickerCard(name, () -> note, art, value, inUse, preview, pick);
    }

    private View pickerCard(String name, Supplier<String> note, View art, String value, String inUse, Runnable preview,
                            Runnable pick) {
        FrameLayout card = new AspectFrame(this);
        card.setId(View.generateViewId());
        card.setTag(value);
        card.setFocusable(true);
        card.setClickable(true);
        card.setClipToOutline(true);
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(10));
            }
        });
        card.setBackgroundColor(0xFF1C1C1E);
        card.addView(art, new FrameLayout.LayoutParams(-1, -1));

        GradientDrawable ring = new GradientDrawable();
        ring.setCornerRadius(dp(10));
        ring.setStroke(dp(2), 0xE6FFFFFF);
        ring.setOrientation(GradientDrawable.Orientation.TL_BR);
        ring.setColors(new int[]{0x26FFFFFF, 0x00FFFFFF, 0x00FFFFFF});
        View shine = new View(this);
        shine.setBackground(ring);
        shine.setAlpha(0f);
        card.addView(shine, new FrameLayout.LayoutParams(-1, -1));

        if (value.equals(inUse)) {
            TextView tick = text(12, "sans-serif-medium", 0xFF111111);
            tick.setText("✓");
            tick.setGravity(Gravity.CENTER);
            tick.setIncludeFontPadding(false);
            GradientDrawable disc = new GradientDrawable();
            disc.setShape(GradientDrawable.OVAL);
            disc.setColor(0xF2FFFFFF);
            tick.setBackground(disc);
            card.addView(tick, lp(dp(22), dp(22), Gravity.TOP | Gravity.END, 0, dp(7), dp(7), 0));
        }

        card.setOnFocusChangeListener((v, has) -> {
            float s = has ? 1.1f : 1f;
            v.animate().scaleX(s).scaleY(s).translationZ(has ? dp(14) : 0)
                    .setInterpolator(has ? new OvershootInterpolator(1.8f) : new DecelerateInterpolator())
                    .setDuration(has ? 320 : 200).start();
            shine.animate().alpha(has ? 1f : 0f).setDuration(160).start();
            if (!has || picker == null) return;
            pickerTitle.setText(name);
            String n = note.get();
            cardNote = n.isEmpty() ? " " : n;
            note(cardNote);
            intervalPill.setNextFocusUpId(v.getId());
            preview.run();
        });
        card.setOnClickListener(v -> {
            if (pick != null) pick.run();
            else closePicker(value);
        });
        // In Your mix: a small heart in the corner. Hold OK to add it or take it out.
        String key = mixKeyFor(value);
        if (key != null) {
            ImageView heart = new ImageView(this);
            heart.setImageDrawable(new HeartBadge());
            heart.setVisibility(inMix(key) ? View.VISIBLE : View.GONE);
            card.addView(heart, lp(dp(22), dp(22), Gravity.TOP | Gravity.START, dp(7), dp(7), 0, 0));
            mixBadges.put(value, heart);
        }
        card.setOnLongClickListener(v -> {
            holdCard(v, value, name);
            return true;
        });
        return card;
    }

    private void note(String text) {
        if (pickerNote != null) pickerNote.setText(text);
    }

    private ImageView thumbView() {
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        return iv;
    }

    /** Four small pictures in a square: a card for a set that takes turns. */
    private View mosaic(Map<String, List<ImageView>> want, List<String> keys) {
        LinearLayout m = new LinearLayout(this);
        m.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < 2; r++) {
            LinearLayout line = new LinearLayout(this);
            for (int c = 0; c < 2; c++) {
                ImageView iv = thumbView();
                if (!keys.isEmpty()) want.computeIfAbsent(keys.get((r * 2 + c) % keys.size()), k -> new ArrayList<>()).add(iv);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1f);
                p.setMargins(dp(1), dp(1), dp(1), dp(1));
                line.addView(iv, p);
            }
            m.addView(line, new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        return m;
    }

    private TextView cardText(String s) {
        TextView t = text(12, "sans-serif-medium", 0x99FFFFFF);
        t.setText(s);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    /** The Animated card: its picture with a small play mark. */
    private View withPlayMark(ImageView art) {
        FrameLayout f = new FrameLayout(this);
        f.addView(art, new FrameLayout.LayoutParams(-1, -1));
        TextView mark = text(10, "sans-serif-medium", Color.WHITE);
        mark.setText("▶");
        mark.setGravity(Gravity.CENTER);
        mark.setIncludeFontPadding(false);
        GradientDrawable disc = new GradientDrawable();
        disc.setShape(GradientDrawable.OVAL);
        disc.setColor(0x99000000);
        mark.setBackground(disc);
        f.addView(mark, lp(dp(24), dp(24), Gravity.BOTTOM | Gravity.START, dp(8), 0, 0, dp(8)));
        return f;
    }

    /** Fills the cards with small copies of the photos, made once and kept while Home runs. */
    private void loadThumbs(Map<String, List<ImageView>> want) {
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, List<ImageView>> e : want.entrySet()) {
            Bitmap b = thumbs.get(e.getKey());
            if (b == null) missing.add(e.getKey());
            else for (ImageView v : e.getValue()) v.setImageBitmap(b);
        }
        if (missing.isEmpty()) return;
        new Thread(() -> {
            for (String key : missing) {
                Bitmap b = null;
                try {
                    if (key.startsWith("a:")) {
                        b = decodePhoto(key.substring(2), 8);
                    } else if (key.startsWith("c:")) { // a category's card picture
                        Backgrounds.Category cat = online.find(key.substring(2));
                        File kept = cat == null ? null : online.coverFile(cat);
                        if (kept != null && kept.length() > 0) b = BitmapFactory.decodeFile(kept.getPath());
                        else if (cat != null && Backgrounds.coverUrl(cat) != null) b = coverFrom(Backgrounds.coverUrl(cat));
                    } else if (key.startsWith("u:") || key.startsWith("v:")) {
                        b = coverFrom(key.substring(2));
                    } else if (key.startsWith("m:")) {
                        Bitmap t = getContentResolver().loadThumbnail(myPhotoUri(Long.parseLong(key.substring(2))),
                                new Size(320, 180), null);
                        b = t.copy(Bitmap.Config.RGB_565, false);
                        t.recycle();
                    }
                } catch (IOException | RuntimeException ignored) {
                    // Leave that card plain.
                }
                Bitmap got = b;
                if (got != null) runOnUiThread(() -> {
                    thumbs.put(key, got);
                    for (ImageView v : want.get(key)) v.setImageBitmap(got);
                });
            }
        }).start();
    }

    /** An online category's card picture: made once from its cover (a still from it, for videos) and kept. */
    private void loadCover(Backgrounds.Category cat, ImageView into) {
        Bitmap have = thumbs.get("c:" + cat.id);
        if (have != null) {
            into.setImageBitmap(have);
            return;
        }
        coverWork.execute(() -> {
            Bitmap b = null;
            File kept = online.coverFile(cat);
            try {
                if (kept.length() > 0) b = BitmapFactory.decodeFile(kept.getPath());
                String url = Backgrounds.coverUrl(cat);
                if (b == null && url != null) b = coverFrom(url);
                if (b == null) { // no cover, or it's gone: one of the category's own, the same one each time
                    List<String> items = online.list(cat);
                    if (!items.isEmpty()) b = coverFrom(items.get(Math.floorMod(cat.id.hashCode(), items.size())));
                }
                if (b != null && kept.length() == 0) {
                    try (OutputStream out = new FileOutputStream(kept)) {
                        b.compress(Bitmap.CompressFormat.JPEG, 85, out);
                    }
                }
            } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
                // Offline: the card stays plain until the picker opens again.
            }
            Bitmap got = b;
            if (got != null) runOnUiThread(() -> {
                thumbs.put("c:" + cat.id, got);
                into.setImageBitmap(got);
            });
        });
    }

    /** A small copy of a picture (or a still from a video) for a card; null if it couldn't be had. */
    private Bitmap coverFrom(String url) {
        try {
            File f = online.fetch(url, null);
            return url.matches("(?i).*\\.(mp4|webm)$") ? videoStill(f) : decodeSmall(f, 480);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static Bitmap decodeSmall(File f, int width) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0) return null;
        int sample = 1;
        while (o.outWidth / (sample * 2) >= width) sample *= 2;
        o.inJustDecodeBounds = false;
        o.inSampleSize = sample;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    private static Bitmap videoStill(File f) throws IOException {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getPath());
            Bitmap frame = r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (frame == null) return null;
            Bitmap small = Bitmap.createScaledBitmap(frame, 480, Math.max(1, 480 * frame.getHeight() / frame.getWidth()), true);
            if (small != frame) frame.recycle();
            return small;
        } finally {
            r.release();
        }
    }

    /** A photo's name from res/values/wallpapers.xml ("01.jpg = Lake Louise, Canada"), else "Photo 3". */
    private String photoName(String file) {
        String name = Pictures.builtInName(this, file);
        return name != null ? name : "Photo " + (Arrays.asList(wallpapers).indexOf(file) + 1);
    }

    private String intervalText() {
        return "Background changes " + intervalWord();
    }

    private String intervalWord() {
        long m = wallInterval() / 60_000L;
        return m == 1 ? "every minute" : m == 60 ? "every hour" : m == 24 * 60 ? "once a day"
                : m % 60 == 0 ? "every " + m / 60 + " hours" : "every " + m + " minutes";
    }

    /** Closes Settings > Background, keeping value ("all", "cat:landscapes"…), or with null putting back what was there. */
    private void closePicker(String value) {
        if (picker == null) return;
        if (value != null) {
            getPreferences(MODE_PRIVATE).edit().putString("background", value).apply();
        } else {
            turnFor = savedTurnFor;
            turnKey = savedTurnKey;
            wallChangedAt = savedChangedAt;
        }
        FrameLayout p = picker;
        picker = null;
        mixBadges.clear();
        p.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        scroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        scroll.animate().alpha(1f).setDuration(250).start();
        settingsPill.requestFocus(); // back where it was opened; brings the glow back too
        p.animate().alpha(0f).setDuration(200).withEndAction(() -> root.removeView(p)).start();
        pickerNote = null;
        quickFadeUntil = SystemClock.elapsedRealtime() + 1500;
        refreshBackground();
        if (pickerFromSettings) {
            pickerFromSettings = false;
            handler.post(() -> { if (resumed) openSettings(1); }); // back on Settings' Background row
        }
    }

    /** Average the banner's vivid pixels, then push saturation so the glow reads as a colour. */
    private int sampleColor(String pkg, Drawable d) {
        Integer cached = colorCache.get(pkg);
        if (cached != null) return cached;
        int color = 0xFF3A3A3A;
        try {
            Bitmap bm = Bitmap.createBitmap(24, 14, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bm);
            d.setBounds(0, 0, 24, 14);
            d.draw(c);
            float[] hsv = new float[3];
            double r = 0, g = 0, b = 0, w = 0;
            for (int y = 0; y < 14; y++) for (int x = 0; x < 24; x++) {
                int p = bm.getPixel(x, y);
                if (Color.alpha(p) < 128) continue;
                Color.colorToHSV(p, hsv);
                double weight = 0.05 + hsv[1] * hsv[2];
                r += Color.red(p) * weight; g += Color.green(p) * weight; b += Color.blue(p) * weight; w += weight;
            }
            bm.recycle();
            if (w > 0) {
                Color.colorToHSV(Color.rgb((int) (r / w), (int) (g / w), (int) (b / w)), hsv);
                if (hsv[1] > 0.12f) { hsv[1] = Math.max(hsv[1], 0.75f); hsv[2] = 0.85f; }
                else { hsv[1] = 0f; hsv[2] = 0.45f; }
                color = Color.HSVToColor(hsv);
            }
        } catch (RuntimeException ignored) { }
        colorCache.put(pkg, color);
        return color;
    }

    // ---------------------------------------------------------------- entrance

    private void playEntrance() {
        View header = hero.getChildAt(0);
        header.setAlpha(0f);
        header.setTranslationY(-dp(12));
        header.animate().alpha(1f).translationY(0).setDuration(500).setStartDelay(80).start();
        title.setAlpha(0f);
        title.animate().alpha(1f).setDuration(500).setStartDelay(200).start();
        for (int i = 0; i < dockRow.getChildCount(); i++) {
            View t = dockRow.getChildAt(i);
            t.setAlpha(0f);
            t.setTranslationY(dp(24));
            t.animate().alpha(1f).translationY(0).setInterpolator(new DecelerateInterpolator(2f))
                    .setDuration(450).setStartDelay(160 + i * 60L).start();
        }
    }

    // ---------------------------------------------------------------- helpers

    private boolean launch(Intent i) {
        try {
            if (!i.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean isInstalled(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void openPackage(String pkg) {
        Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) launch(i);
    }

    private TextView text(float sp, String family, int color) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(Typeface.create(family, Typeface.NORMAL));
        t.setTextColor(color);
        return t;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static FrameLayout.LayoutParams lp(int w, int h, int gravity, int l, int t, int r, int b) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h, gravity);
        p.setMargins(l, t, r, b);
        return p;
    }

    private static LinearLayout.LayoutParams llp(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(l, t, r, b);
        return p;
    }

    private static int withAlpha(int c, float a) {
        return Color.argb(Math.round(a * 255), Color.red(c), Color.green(c), Color.blue(c));
    }

    private static int darken(int c, float f) {
        return Color.rgb((int) (Color.red(c) * f), (int) (Color.green(c) * f), (int) (Color.blue(c) * f));
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        // Menu key on the remote: the focused app's menu, or the Inputs dropdown on a TV that has inputs.
        if (e.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            if (e.getAction() == KeyEvent.ACTION_UP && picker == null && settings == null) {
                View f = getCurrentFocus();
                if (f != null && f.getTag() instanceof App) showAppMenu(f, (App) f.getTag());
                else if (inputsPill != null && inputsPill.getVisibility() == View.VISIBLE) showInputs(inputsPill);
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    /** A soft glow just past a tile's edges, in its outline's color (Settings > Outlines & focus > Outline: Glow). */
    static final class Halo extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF shape = new RectF();
        private final float corner, edge;

        Halo(Context c, int color, float corner, float spread) {
            super(c);
            this.corner = corner;
            edge = spread / 9f; // a thin line of solid colour just past the card, so the glow reads as light
            paint.setColor(color | 0xFF000000);
            paint.setShadowLayer(spread, 0, 0, color | 0xFF000000);
        }

        // It takes the card's size and never asks for room of its own. Left to View's default, it claimed all the
        // height the dock had, which stretched the band over the whole screen and put the dock at the top.
        // (The frame measures it again at the card's size, since the card fills the frame's width too.)
        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getMode(w) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(w) : 0,
                    MeasureSpec.getMode(h) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(h) : 0);
        }

        @Override protected void onDraw(Canvas canvas) {
            shape.set(-edge, -edge, getWidth() + edge, getHeight() + edge);
            canvas.drawRoundRect(shape, corner + edge, corner + edge, paint);
        }

        // Fading it in mustn't draw it into a layer its own size, which would cut off the glow past its edges.
        @Override public boolean hasOverlappingRendering() {
            return false;
        }
    }

    /** 16:9 container. */
    static final class AspectFrame extends FrameLayout {
        AspectFrame(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(width * 9 / 16, MeasureSpec.EXACTLY));
        }
    }

    /** The background picker's row: scrolls so the focused card, which grows, stays clear of the screen's edges. */
    static final class CardStrip extends HorizontalScrollView {
        private final int margin;
        CardStrip(Context c, int margin) { super(c); this.margin = margin; }
        @Override protected int computeScrollDeltaToGetChildRectOnScreen(android.graphics.Rect r) {
            android.graphics.Rect wide = new android.graphics.Rect(r);
            wide.inset(-margin, 0);
            return super.computeScrollDeltaToGetChildRectOnScreen(wide);
        }
    }

    /** ScrollView that never auto-scrolls to the focused child; the activity scrolls it by row. */
    static final class HomeScrollView extends android.widget.ScrollView {
        HomeScrollView(Context c) { super(c); }
        @Override protected int computeScrollDeltaToGetChildRectOnScreen(android.graphics.Rect r) { return 0; }
    }
}
