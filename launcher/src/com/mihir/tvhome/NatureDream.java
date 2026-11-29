package com.mihir.tvhome;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.service.dreams.DreamService;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The TV's screensaver, like Apple TV's aerials: what Settings > Background has Home show (the built-in photos, the
 * pictures on the TV, an online category, pictures or moving scenes, or Your mix), a new one every 20 seconds (a moving scene
 * plays for 40), drifting slowly, with the time, the weather and the picture's name in the corner. The next one loads
 * while this one shows. It keeps the name NatureDream because that's how TV-Kit sets it as the screensaver.
 */
public class NatureDream extends DreamService {
    static final long PICTURE_MS = 20_000, VIDEO_MS = 40_000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final Random random = new Random();
    private final ArrayDeque<String> recent = new ArrayDeque<>();
    private SharedPreferences prefs;
    private Backgrounds online;
    private Backgrounds.Category cat;
    private String[] photos = new String[0];
    private List<MainActivity.MyPhoto> mine;
    private List<String> items, mix;
    private final java.util.Map<String, List<String>> mixLists = new java.util.HashMap<>();
    private int index, mixIndex;
    private boolean running, mineMode, due, loading;
    private AnimatorSet drift;

    private FrameLayout pictures;
    private ImageView back, front, weatherIcon;
    private Weather.Icon icon;
    private TextureView video;
    private Surface surface;
    private MediaPlayer player;
    private File waitingVideo; // due before the video layer was ready
    private TextView clock, temp, caption;

    // The next one, ready before it's due: a picture, or a video file.
    private Bitmap readyPicture;
    private File readyVideo;
    private String readyName;

    private final Runnable next = () -> {
        if (readyPicture != null || readyVideo != null) present();
        else due = true; // shows as soon as it's ready
    };
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            String hours = prefs.getString("clock_24", "system");
            boolean is24 = hours.equals("24") || (hours.equals("system") && DateFormat.is24HourFormat(NatureDream.this));
            clock.setText(new SimpleDateFormat(is24 ? "H:mm" : "h:mm", Locale.getDefault()).format(new Date()));
            String unit = prefs.getString("weather", Weather.defaultUnit()), t = Weather.temperature(prefs, unit);
            temp.setText(t == null ? "" : t);
            weatherIcon.setVisibility(t == null ? View.GONE : View.VISIBLE);
            if (t != null) icon.set(prefs.getInt("weather_code", 0), prefs.getBoolean("weather_day", true));
            long now = System.currentTimeMillis();
            handler.postDelayed(this, 60_000 - now % 60_000 + 200);
        }
    };

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        prefs = MainActivity.prefs(this);
        online = new Backgrounds(this);
        float d = getResources().getDisplayMetrics().density;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        pictures = new FrameLayout(this); // two layers, so a new picture can fade in over the last
        back = layer();
        front = layer();
        pictures.addView(back, new FrameLayout.LayoutParams(-1, -1));
        pictures.addView(front, new FrameLayout.LayoutParams(-1, -1));
        root.addView(pictures, new FrameLayout.LayoutParams(-1, -1));
        video = new TextureView(this);
        video.setAlpha(0f);
        video.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                surface = new Surface(st);
                if (waitingVideo != null) playVideo(waitingVideo);
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { fitVideo(); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                releasePlayer();
                if (surface != null) surface.release();
                surface = null;
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });
        root.addView(video, new FrameLayout.LayoutParams(-1, -1));
        View shade = new View(this); // keeps the corner's words readable on a bright picture
        shade.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0x8C000000, 0x00000000}));
        root.addView(shade, new FrameLayout.LayoutParams(-1, Math.round(220 * d), Gravity.BOTTOM));

        // The corner: the time and the weather, and under them the picture's name.
        String face = prefs.getString("clock_face", "system");
        LinearLayout corner = new LinearLayout(this);
        corner.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        clock = words(30, Fonts.get(this, face, 200), 0xF2FFFFFF);
        row.addView(clock);
        icon = new Weather.Icon();
        weatherIcon = new ImageView(this);
        weatherIcon.setImageDrawable(icon);
        weatherIcon.setVisibility(View.GONE);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(Math.round(26 * d), Math.round(26 * d));
        ip.setMargins(Math.round(18 * d), 0, Math.round(6 * d), 0);
        row.addView(weatherIcon, ip);
        temp = words(22, Fonts.get(this, face, 300), 0xE6FFFFFF);
        row.addView(temp);
        corner.addView(row);
        caption = words(14, Fonts.get(this, prefs.getString("text_face", "system"), 300), 0xCCFFFFFF);
        caption.setMaxLines(2);
        caption.setMaxWidth(Math.round(520 * d));
        caption.setAlpha(0f);
        corner.addView(caption);
        int m = Math.round(44 * d);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        lp.setMargins(m, 0, m, Math.round(36 * d));
        root.addView(corner, lp);
        setContentView(root);

        try {
            String[] list = getAssets().list("wallpapers");
            if (list != null) photos = list;
        } catch (IOException ignored) { }
        if (photos.length > 0) index = (int) ((System.currentTimeMillis() / PICTURE_MS) % photos.length);
        String bg = prefs.getString("background", "all");
        if (bg.startsWith("cat:")) cat = online.find(bg.substring(4));
        if (bg.equals("mix")) { // Your mix: its categories and pictures in turn
            mix = new ArrayList<>();
            for (String line : prefs.getString("mix", "").split("\n")) if (!line.isEmpty()) mix.add(line);
        }
        mineMode = (bg.equals("mine") || bg.startsWith("my:")) && Pictures.canSeeMine(this);
    }

    private TextView words(float sp, android.graphics.Typeface face, int color) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(face);
        t.setTextColor(color);
        t.setShadowLayer(16, 0, 2, 0x99000000);
        return t;
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        running = true;
        tick.run();
        due = true;
        prepare();
    }

    @Override
    public void onDreamingStopped() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (drift != null) drift.cancel();
        releasePlayer();
        super.onDreamingStopped();
    }

    @Override
    public void onDetachedFromWindow() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        work.shutdownNow();
        releasePlayer();
        super.onDetachedFromWindow();
    }

    private ImageView layer() {
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        return v;
    }

    /** Loads the next one off the main thread: from the online category, your pictures, or the built-in photos. */
    private void prepare() {
        if (loading || !running) return;
        loading = true;
        work.execute(() -> {
            Bitmap picture = null;
            File file = null;
            String name = null;
            try {
                if (cat != null) {
                    if (items == null) items = new ArrayList<>(online.list(cat));
                    for (int tries = 0; tries < 3 && picture == null && file == null && !items.isEmpty(); tries++) {
                        String url = pick(items);
                        try {
                            File f = online.fetch(url, () -> !running);
                            if (cat.video) file = f; else picture = Pictures.file(this, f);
                            name = Pictures.cleanCaption(online.title(url));
                        } catch (IOException e) {
                            items.remove(url); // gone: try another
                        }
                    }
                } else if (mix != null && !mix.isEmpty()) {
                    for (int tries = 0; tries < 3 && picture == null && file == null; tries++) {
                        String entry = mix.get(mixIndex++ % mix.size()), key = MainActivity.mixKey(entry);
                        int tab = entry.indexOf('\t');
                        try {
                            if (key.startsWith("cat:")) {
                                Backgrounds.Category c = online.find(key.substring(4));
                                if (c == null) continue;
                                List<String> list = mixLists.get(c.id);
                                if (list == null) mixLists.put(c.id, list = new ArrayList<>(online.list(c)));
                                if (list.isEmpty()) continue;
                                String url = pick(list);
                                File f = online.fetch(url, () -> !running);
                                if (c.video) file = f; else picture = Pictures.file(this, f);
                                name = Pictures.cleanCaption(online.title(url));
                            } else if (key.startsWith("u:") || key.startsWith("v:")) {
                                File f = online.fetch(key.substring(2), () -> !running);
                                if (key.startsWith("v:")) file = f; else picture = Pictures.file(this, f);
                                name = Pictures.cleanCaption(tab > 0 ? entry.substring(tab + 1) : online.title(key.substring(2)));
                            } else if (key.startsWith("a:")) {
                                picture = Pictures.builtIn(this, key.substring(2), 1);
                                name = Pictures.builtInName(this, key.substring(2));
                            } else if (key.startsWith("m:") && Pictures.canSeeMine(this)) {
                                picture = Pictures.mine(this, Long.parseLong(key.substring(2)));
                            }
                        } catch (IOException | RuntimeException e) {
                            // Gone or offline: the next thing in the mix.
                        }
                    }
                } else if (mineMode) {
                    if (mine == null) mine = Pictures.listMine(this);
                    if (!mine.isEmpty()) picture = Pictures.mine(this, mine.get(index++ % mine.size()).id);
                }
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                // Offline, or the list couldn't be read: a built-in photo this time.
            }
            if (picture == null && file == null && photos.length > 0) {
                String photo = photos[index++ % photos.length];
                picture = Pictures.builtIn(this, photo, 1);
                name = Pictures.builtInName(this, photo);
            }
            Bitmap gotPicture = picture;
            File gotFile = file;
            String gotName = name;
            handler.post(() -> {
                loading = false;
                if (!running) return;
                readyPicture = gotPicture;
                readyVideo = gotFile;
                readyName = gotName;
                if (due) present();
            });
        });
    }

    /** A random one that hasn't shown lately. */
    private String pick(List<String> list) {
        String p = list.get(random.nextInt(list.size()));
        for (int tries = 0; tries < 10 && recent.contains(p); tries++) p = list.get(random.nextInt(list.size()));
        recent.addLast(p);
        while (recent.size() > Math.min(30, list.size() / 2)) recent.removeFirst();
        return p;
    }

    /** Shows what's ready, sets the timer for the one after, and starts loading it. */
    private void present() {
        due = false;
        Bitmap picture = readyPicture;
        File file = readyVideo;
        String name = readyName;
        readyPicture = null;
        readyVideo = null;
        handler.removeCallbacks(next);
        if (file != null) playVideo(file);
        else if (picture != null) showPicture(picture);
        setCaption(name);
        handler.postDelayed(next, file != null ? VIDEO_MS : PICTURE_MS);
        prepare();
    }

    private void showPicture(Bitmap bm) {
        ImageView old = front;
        front = back;
        back = old;
        front.bringToFront();
        if (drift != null) drift.cancel();
        front.setScaleX(1f);
        front.setScaleY(1f);
        front.setImageBitmap(bm);
        front.setAlpha(0f);
        ImageView fading = back;
        front.animate().alpha(1f).setDuration(2000).withEndAction(() -> fading.setImageDrawable(null)).start();
        drift = new AnimatorSet();
        drift.playTogether(
                ObjectAnimator.ofFloat(front, View.SCALE_X, 1f, 1.06f),
                ObjectAnimator.ofFloat(front, View.SCALE_Y, 1f, 1.06f));
        drift.setDuration(PICTURE_MS + 2500);
        drift.setInterpolator(new LinearInterpolator());
        drift.start();
        if (player != null) {
            MediaPlayer p = player;
            video.animate().alpha(0f).setDuration(1000).withEndAction(() -> { if (player == p) releasePlayer(); }).start();
        }
    }

    /** Plays a moving scene, silent and looping, cropped to fill the screen. */
    private void playVideo(File f) {
        waitingVideo = surface == null ? f : null;
        if (surface == null) return;
        releasePlayer();
        MediaPlayer mp = new MediaPlayer();
        player = mp;
        try {
            mp.setDataSource(f.getPath());
            mp.setSurface(surface);
            mp.setLooping(true);
            mp.setVolume(0f, 0f);
            mp.setOnVideoSizeChangedListener((p, w, h) -> fitVideo());
            mp.setOnPreparedListener(p -> {
                if (player != p || !running) return;
                fitVideo();
                p.start();
                video.animate().cancel();
                video.animate().alpha(1f).setDuration(1200).start();
            });
            mp.setOnErrorListener((p, what, extra) -> {
                if (player == p) releasePlayer();
                return true;
            });
            mp.prepareAsync();
        } catch (IOException | RuntimeException e) {
            releasePlayer();
        }
    }

    private void fitVideo() {
        MediaPlayer p = player;
        if (p == null) return;
        int vw, vh;
        try {
            vw = p.getVideoWidth();
            vh = p.getVideoHeight();
        } catch (IllegalStateException e) {
            return;
        }
        int w = video.getWidth(), h = video.getHeight();
        if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) return;
        float s = Math.max((float) w / vw, (float) h / vh);
        Matrix m = new Matrix();
        m.setScale(vw * s / w, vh * s / h, w / 2f, h / 2f);
        video.setTransform(m);
    }

    private void releasePlayer() {
        MediaPlayer p = player;
        player = null;
        if (p != null) {
            try {
                p.release();
            } catch (RuntimeException ignored) { }
        }
    }

    /** The picture's name under the time, if Settings > Screen & text > Picture names is on. */
    private void setCaption(String name) {
        boolean on = name != null && prefs.getBoolean("captions", true);
        caption.animate().cancel();
        caption.animate().alpha(0f).setDuration(caption.getAlpha() > 0 ? 400 : 0).withEndAction(() -> {
            caption.setText(on ? name : "");
            if (on) caption.animate().alpha(1f).setDuration(900).start();
        }).start();
    }
}
