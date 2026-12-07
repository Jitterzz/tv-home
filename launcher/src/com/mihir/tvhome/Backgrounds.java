package com.mihir.tvhome;

import android.content.Context;
import android.util.JsonReader;
import android.util.JsonToken;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/**
 * Settings > Background's online categories, as assets/backgrounds.json lists them. A source is a folder of a public
 * GitHub repo (its file list comes from GitHub's API at most once a day), a JSON list of pictures such as Bing's
 * photo-of-the-day archive, a search of NASA's image library, or a category or search of Wikimedia Commons
 * (each fetched every 3 days); every list is kept on the TV. Each picture or video downloads when it's about to
 * show, into a cache that keeps the newest 400 MB. None of it is bundled with Home.
 * Everything but the constructor and title() blocks, so call it off the main thread.
 */
final class Backgrounds {
    static final long TREE_MAX_AGE_MS = 24L * 60 * 60 * 1000;
    static final long LIST_MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000;
    static final long CACHE_BYTES = 400L * 1024 * 1024;
    static final long MAX_IMAGE_BYTES = 30L * 1024 * 1024;
    static final long MAX_VIDEO_BYTES = 60L * 1024 * 1024;
    static final long MAX_LIST_BYTES = 32L * 1024 * 1024;

    /** One folder of one repo, one JSON list, one NASA search or one Commons category, with optional word filters. */
    static final class Source {
        final String repo, branch, path;           // a repo folder...
        final String list, urlField, titleField;   // ...a list: where it is, and which fields hold the URL and name
        final String nasa;                         // ...a search of NASA's library ("q=aurora&media_type=image")
        final String commons;                      // ...or Wikimedia Commons: a category ("Category:Black cats") or a
                                                   // search of its files ("deepcat:\"Black cats\" filew:>3839")
        final int pages, minWidth;                 // pages of results; Commons pictures at least this wide
        final Pattern only, skip;

        Source(JSONObject o, JSONObject named) throws JSONException {
            list = o.optString("list", "");
            urlField = o.optString("url", "url");
            titleField = o.optString("title", "title");
            nasa = o.optString("nasa", "");
            commons = o.optString("commons", "");
            pages = Math.max(1, Math.min(5, o.optInt("pages", 2)));
            minWidth = Math.max(1600, o.optInt("min_width", 1600));
            repo = o.optString("repo", "");
            branch = o.optString("branch", "main");
            path = o.optString("path", "").replaceAll("^/+|/+$", "");
            only = words(expand(o.optString("only", ""), named));
            skip = words(expand(o.optString("skip", ""), named));
            if (list.isEmpty() && repo.isEmpty() && nasa.isEmpty() && commons.isEmpty()) {
                throw new JSONException("A source needs a repo, a list, a NASA search or Commons");
            }
        }

        boolean listed() {
            return !list.isEmpty() || !nasa.isEmpty() || !commons.isEmpty();
        }
    }

    static final class Category {
        final String id, name, cover, note;
        final boolean video;
        final List<Source> sources = new ArrayList<>();

        Category(JSONObject o, JSONObject named) throws JSONException {
            id = o.getString("id");
            name = o.getString("name");
            cover = o.optString("cover", "");
            note = o.optString("note", "");
            video = o.optBoolean("video", false);
            JSONArray s = o.getJSONArray("sources");
            for (int i = 0; i < s.length(); i++) sources.add(new Source(s.getJSONObject(i), named));
        }
    }

    final List<Category> categories = new ArrayList<>();
    private final Pattern skipAll;
    private final File lists, covers, files;
    /** Names of the pictures from lists that have them (Bing's say where each photo was taken), by URL. */
    private final Map<String, String> titles = new ConcurrentHashMap<>();

    Backgrounds(Context c) {
        Pattern all = null;
        try (InputStream in = c.getAssets().open("backgrounds.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            JSONObject o = new JSONObject(out.toString("UTF-8"));
            JSONObject named = o.optJSONObject("words");
            if (named == null) named = new JSONObject();
            all = words(expand(o.optString("skip_all", ""), named));
            JSONArray cats = o.getJSONArray("categories");
            for (int i = 0; i < cats.length(); i++) {
                try {
                    categories.add(new Category(cats.getJSONObject(i), named));
                } catch (JSONException e) {
                    // Leave out a category Home can't read; the rest still work.
                }
            }
        } catch (IOException | JSONException e) {
            categories.clear(); // no online categories without a list Home can read
        }
        skipAll = all;
        lists = dir(new File(c.getFilesDir(), "backgrounds"));
        covers = dir(new File(lists, "covers"));
        files = dir(new File(c.getCacheDir(), "backgrounds"));
    }

    Category find(String id) {
        for (Category k : categories) if (k.id.equals(id)) return k;
        return null;
    }

    /** "@name" parts of a word list stand for the list of that name in backgrounds.json's "words". */
    private static String expand(String alternatives, JSONObject named) {
        if (alternatives.indexOf('@') < 0) return alternatives;
        StringBuilder sb = new StringBuilder();
        for (String part : alternatives.split("\\|")) {
            String w = part.startsWith("@") ? named.optString(part.substring(1), "") : part;
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append('|');
            sb.append(w);
        }
        return sb.toString();
    }

    /** Whole words in a lower-case name, where anything but a letter separates words: "a_girl_in" has "girl". */
    static Pattern words(String alternatives) {
        return alternatives.isEmpty() ? null : Pattern.compile("(^|[^a-z])(" + alternatives + ")([^a-z]|$)");
    }

    /** The category's pictures (or videos) as download URLs. Fails only if none of its sources could be listed. */
    List<String> list(Category cat) throws IOException {
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>(); // two sources can list the same picture: it goes in once
        IOException failed = null;
        for (Source s : cat.sources) {
            try {
                if (s.listed()) {
                    for (String[] item : items(s)) {
                        if (!wantedItem(s, item[0], item[1], cat.video) || !seen.add(item[0])) continue;
                        out.add(item[0]);
                        titles.put(item[0], item[1]);
                    }
                    continue;
                }
                String prefix = s.path.isEmpty() ? "" : s.path + "/";
                for (String[] e : tree(s.repo, s.branch)) {
                    if (e[1].startsWith(prefix) && wanted(s, e[1], parse(e[0]), cat.video)) {
                        String url = rawUrl(s.repo, s.branch, e[1]);
                        if (seen.add(url)) out.add(url);
                    }
                }
            } catch (IOException e) {
                failed = e;
            }
        }
        if (out.isEmpty() && failed != null) throw failed;
        return out;
    }

    /** What a picture from a list is called ("Moraine Lake in Banff National Park"), or null. */
    String title(String url) {
        return url == null ? null : titles.get(url);
    }

    private boolean wanted(Source s, String path, long size, boolean video) {
        String name = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || !rightKind(name.substring(dot + 1), video)) return false;
        if (size <= 0 || size > (video ? MAX_VIDEO_BYTES : MAX_IMAGE_BYTES)) return false;
        return passes(s, name.substring(0, dot));
    }

    /**
     * A listed picture: judged by its name, since its URL may be just a date. One without a name is only kept when
     * the source doesn't need words to pick from; names in other scripts are left out.
     */
    private boolean wantedItem(Source s, String url, String title, boolean video) {
        String path = url.replaceAll("[?#].*$", "").toLowerCase(Locale.ROOT);
        int dot = path.lastIndexOf('.');
        if (dot < 0 || path.lastIndexOf('/') > dot || !rightKind(path.substring(dot + 1), video)) return false;
        String t = title.toLowerCase(Locale.ROOT);
        if (t.isEmpty()) return s.only == null && s.list.isEmpty(); // a Commons picture named only by a code
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if ((ch >= '\u3000' && ch <= '\u9fff') || (ch >= '\uac00' && ch <= '\ud7af')) return false; // CJK, Hangul
        }
        return passes(s, t);
    }

    private static boolean rightKind(String ext, boolean video) {
        return video ? ext.equals("mp4") || ext.equals("webm")
                : ext.equals("jpg") || ext.equals("jpeg") || ext.equals("png") || ext.equals("webp");
    }

    private boolean passes(Source s, String text) {
        if (skipAll != null && skipAll.matcher(text).find()) return false;
        if (s.skip != null && s.skip.matcher(text).find()) return false;
        return s.only == null || s.only.matcher(text).find();
    }

    /** A repo's files as {size, path}: kept on the TV and listed again by GitHub's API once a day old. */
    private synchronized List<String[]> tree(String repo, String branch) throws IOException {
        File f = new File(lists, repo.replace('/', '_') + "@" + branch + ".txt");
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > TREE_MAX_AGE_MS) {
            try {
                String json = Net.text("https://api.github.com/repos/" + repo + "/git/trees/" + branch + "?recursive=1",
                        32 << 20);
                JSONArray items = new JSONObject(json).getJSONArray("tree");
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < items.length(); i++) {
                    JSONObject e = items.getJSONObject(i);
                    if ("blob".equals(e.optString("type"))) {
                        sb.append(e.optLong("size")).append('\t').append(e.getString("path")).append('\n');
                    }
                }
                save(f, sb);
            } catch (IOException | JSONException e) {
                // Offline, or GitHub said no (it lists 60 times an hour per home network): use the last list if any.
                if (!f.exists()) throw e instanceof IOException ? (IOException) e : new IOException(e);
            }
        }
        return readPairs(f);
    }

    /**
     * A listed source's pictures as {url, title}: kept on the TV and fetched again once 3 days old. A list is a JSON
     * array of objects, and the source says which fields hold the URL and the name ("a|b": the first one that's set).
     */
    private synchronized List<String[]> items(Source s) throws IOException {
        String what = !s.nasa.isEmpty() ? "nasa|" + s.nasa + "|" + s.pages
                : !s.commons.isEmpty() ? "commons2|" + s.commons + (s.minWidth != 1600 ? "|" + s.minWidth : "") // 2: 1.9
                : s.list + "|" + s.urlField + "|" + s.titleField;
        File f = new File(lists, "list-" + sha1(what) + ".txt");
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > LIST_MAX_AGE_MS) {
            File json = null;
            try {
                if (!s.nasa.isEmpty()) {
                    save(f, nasa(s));
                } else if (!s.commons.isEmpty()) {
                    StringBuilder found = commons(s);
                    // Nothing found isn't kept for 3 days: Commons is asked again next time.
                    if (found.length() == 0) throw new IOException("Nothing on Commons for " + s.commons);
                    save(f, found);
                } else {
                    // Its own file: Home and the screensaver may both be fetching the list.
                    json = File.createTempFile(f.getName(), ".json", lists);
                    Net.download(listUrl(s.list), json, null, null, MAX_LIST_BYTES);
                    save(f, readList(json, s.urlField, s.titleField));
                }
            } catch (IOException | JSONException | IllegalStateException | NumberFormatException e) {
                // Offline, or not a list Home can read: use the last copy if any.
                if (!f.exists()) throw e instanceof IOException ? (IOException) e : new IOException(e);
            } finally {
                if (json != null) json.delete();
            }
        }
        return readPairs(f);
    }

    /**
     * A search of NASA's Image and Video Library (images-api.nasa.gov, no key needed; everything in it is public
     * domain): its pictures at their 1920-wide size where there is one, landscape-shaped ones only, each named by the
     * first sentence of its description ("An aurora crowns the Earth beneath a starry sky…").
     */
    private static StringBuilder nasa(Source s) throws IOException, JSONException {
        StringBuilder sb = new StringBuilder();
        for (int page = 1; page <= s.pages; page++) {
            JSONObject collection = new JSONObject(Net.text("https://images-api.nasa.gov/search?" + s.nasa
                    + "&page_size=100&page=" + page, 8 << 20)).getJSONObject("collection");
            JSONArray items = collection.optJSONArray("items");
            if (items == null || items.length() == 0) break;
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.getJSONObject(i);
                JSONArray data = item.optJSONArray("data"), links = item.optJSONArray("links");
                if (data == null || data.length() == 0 || links == null) continue;
                JSONObject d = data.getJSONObject(0);
                if (!"image".equals(d.optString("media_type"))) continue;
                String url = null;
                int w = 0, h = 0;
                for (int k = 0; k < links.length(); k++) {
                    JSONObject l = links.getJSONObject(k);
                    String href = l.optString("href");
                    boolean large = href.contains("~large."), orig = "canonical".equals(l.optString("rel"));
                    if ((large || (orig && url == null)) && href.startsWith("https://")) {
                        url = href.replace(" ", "%20");
                        w = l.optInt("width");
                        h = l.optInt("height");
                    }
                }
                if (url == null || url.contains("\t") || w < 1200 || h <= 0 || (float) w / h < 1.25f) continue;
                sb.append(url).append('\t').append(nasaName(d)).append('\n');
            }
            if (items.length() < 100) break;
        }
        return sb;
    }

    /** "iss067e253797 (Aug. 17, 2022) --- An aurora crowns the Earth…" becomes "An aurora crowns the Earth…". */
    private static String nasaName(JSONObject d) {
        String text = d.optString("description", "");
        int dashes = text.indexOf("---");
        if (dashes >= 0) text = text.substring(dashes + 3);
        text = text.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
        int stop = text.indexOf(". ");
        if (stop > 20) text = text.substring(0, stop);
        if (text.length() > 140 || text.length() < 12) text = d.optString("title", "");
        return text.replaceAll("[\\t\\n]", " ").trim();
    }

    /**
     * Wikimedia Commons, through its API (no key needed): a category's files, such as its featured pictures (the ones
     * its picture of the day is chosen from), or a search of its files ("deepcat:" takes in a category's
     * subcategories too, "filew:>3839" only files at least 4K wide). Their 1920-wide copies, landscape-shaped JPEGs at
     * least min_width wide only, named by their file names.
     */
    private static StringBuilder commons(Source s) throws IOException, JSONException {
        StringBuilder sb = new StringBuilder();
        String next = "";
        boolean category = s.commons.startsWith("Category:");
        for (int page = 0; page < s.pages; page++) {
            String url = "https://commons.wikimedia.org/w/api.php?action=query&format=json&formatversion=2"
                    + "&prop=imageinfo&iiprop=url%7Csize%7Cmime"
                    + (category ? "&generator=categorymembers&gcmtype=file&gcmlimit=500&gcmtitle="
                               : "&generator=search&gsrnamespace=6&gsrlimit=100&gsrsearch=")
                    + URLEncoder.encode(s.commons, "UTF-8") + next;
            JSONObject o = new JSONObject(Net.text(url, 8 << 20));
            JSONObject query = o.optJSONObject("query");
            JSONArray files = query == null ? null : query.optJSONArray("pages");
            if (files == null) break;
            for (int i = 0; i < files.length(); i++) {
                JSONObject file = files.getJSONObject(i);
                JSONArray info = file.optJSONArray("imageinfo");
                if (info == null || info.length() == 0) continue;
                JSONObject ii = info.getJSONObject(0);
                int w = ii.optInt("width"), h = ii.optInt("height");
                // Commons now adds "?utm_source=…" to these addresses. It comes off: the 1920-wide copy's address
                // built with it in is wrong, and Commons answers it with an error.
                String original = ii.optString("url").replaceAll("[?#].*$", "");
                if (!"image/jpeg".equals(ii.optString("mime")) || w < s.minWidth || h <= 0) continue;
                float shape = (float) w / h;
                if (shape < 1.25f || shape > 2.1f || !original.startsWith("https://") || original.contains("\t")) continue;
                sb.append(w > 1920 ? commonsThumb(original) : original).append('\t')
                        .append(commonsName(file.optString("title"))).append('\n');
            }
            // More to come (more of the category, or the rest of this part's details): the API says how to ask for
            // it, every part of "continue" passed back as it is.
            JSONObject more = o.optJSONObject("continue");
            if (more == null || more.length() == 0) break;
            StringBuilder again = new StringBuilder();
            for (java.util.Iterator<String> keys = more.keys(); keys.hasNext(); ) {
                String key = keys.next();
                again.append('&').append(URLEncoder.encode(key, "UTF-8")).append('=')
                        .append(URLEncoder.encode(more.optString(key), "UTF-8"));
            }
            next = again.toString();
        }
        return sb;
    }

    /** ".../commons/a/ab/Name.jpg" as its 1920-wide copy, ".../commons/thumb/a/ab/Name.jpg/1920px-Name.jpg". */
    static String commonsThumb(String original) {
        String marker = "/wikipedia/commons/";
        int at = original.indexOf(marker);
        if (at < 0) return original;
        String rest = original.substring(at + marker.length());
        return original.substring(0, at) + marker + "thumb/" + rest + "/1920px-" + rest.substring(rest.lastIndexOf('/') + 1);
    }

    /** "File:Moraine_Lake_at_dawn_2019 (3).jpg" becomes "Moraine Lake at dawn"; empty when it's only a code. */
    static String commonsName(String title) {
        String t = title.replaceFirst("^File:", "").replaceFirst("\\.[A-Za-z]+$", "").replace('_', ' ')
                .replaceAll("\\([^)]*\\)", " ")                   // (3), (cropped), (actm.)
                .replaceAll("\\b\\d{1,4}([-./]\\d{1,4}){1,2}\\b", " ")  // dates
                .replaceAll("\\b(DSC|IMG|DJI|P|_?MG)[ _-]?\\d+\\b", " ")  // camera file numbers
                .replaceAll("\\s+", " ").trim()
                .replaceAll("^\\W*\\d+\\W+", "")                    // leading numbers
                .replaceAll("[\\s-]+\\d+$", "")                       // trailing numbers
                .replaceAll("[\\s.,;:_-]+$", "").trim();
        int letters = 0;
        for (int i = 0; i < t.length(); i++) if (Character.isLetter(t.charAt(i))) letters++;
        return letters < 6 ? "" : t;
    }

    /** Reads a JSON list a little at a time (Bing's archive is several MB) into "url\ttitle" lines. */
    private static StringBuilder readList(File json, String urlField, String titleField) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (JsonReader r = new JsonReader(new InputStreamReader(new FileInputStream(json), StandardCharsets.UTF_8))) {
            r.beginArray();
            Map<String, String> fields = new HashMap<>();
            while (r.hasNext()) {
                if (r.peek() != JsonToken.BEGIN_OBJECT) {
                    r.skipValue();
                    continue;
                }
                fields.clear();
                r.beginObject();
                while (r.hasNext()) {
                    String name = r.nextName();
                    if (r.peek() == JsonToken.STRING) fields.put(name, r.nextString());
                    else r.skipValue();
                }
                r.endObject();
                String url = first(fields, urlField), title = first(fields, titleField);
                if (url == null || !url.startsWith("https://") || url.contains("\t")) continue;
                sb.append(url).append('\t').append(title == null ? "" : title.replaceAll("\\s+", " ").trim()).append('\n');
            }
            r.endArray();
        }
        return sb;
    }

    private static String first(Map<String, String> fields, String names) {
        for (String n : names.split("\\|")) {
            String v = fields.get(n);
            if (v != null && !v.trim().isEmpty()) return v;
        }
        return null;
    }

    private void save(File f, StringBuilder sb) throws IOException {
        File part = File.createTempFile(f.getName(), ".part", lists);
        try {
            try (OutputStream out = new FileOutputStream(part)) {
                out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!part.renameTo(f)) throw new IOException("Couldn't save " + f);
        } finally {
            part.delete();
        }
    }

    /** Lines of "first\tsecond", as pairs. */
    private static List<String[]> readPairs(File f) throws IOException {
        List<String[]> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                int tab = line.indexOf('\t');
                if (tab > 0) out.add(new String[]{line.substring(0, tab), line.substring(tab + 1)});
            }
        }
        return out;
    }

    static String rawUrl(String repo, String branch, String path) {
        StringBuilder sb = new StringBuilder("https://raw.githubusercontent.com/").append(repo).append('/').append(branch);
        try {
            for (String seg : path.split("/")) sb.append('/').append(URLEncoder.encode(seg, "UTF-8").replace("+", "%20"));
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
        return sb.toString();
    }

    /** "owner/repo@branch:path" (a file in a GitHub repo) or an https URL, as a URL; null if it's neither. */
    private static String fileUrl(String spec) {
        if (spec.startsWith("https://")) return spec;
        int at = spec.indexOf('@');
        int colon = at < 0 ? -1 : spec.indexOf(':', at);
        if (at <= 0 || colon < 0) return null;
        return rawUrl(spec.substring(0, at), spec.substring(at + 1, colon), spec.substring(colon + 1));
    }

    private static String listUrl(String spec) throws IOException {
        String url = fileUrl(spec);
        if (url == null) throw new IOException("Not a list: " + spec);
        return url;
    }

    /** The URL of a category's card picture, or null if it has none. */
    static String coverUrl(Category cat) {
        return fileUrl(cat.cover);
    }

    /** Where a category's card picture is kept once it's made. */
    File coverFile(Category cat) {
        return new File(covers, cat.id + ".jpg");
    }

    /** Downloads url into the cache, or reuses the copy there, and returns the file. */
    File fetch(String url, BooleanSupplier cancelled) throws IOException {
        File f = new File(files, fileName(url));
        if (f.length() > 0) {
            f.setLastModified(System.currentTimeMillis());
            return f;
        }
        // Its own part file, so two downloads of the same picture at once (a card and the background) can't mix.
        File part = File.createTempFile(f.getName(), ".part", files);
        boolean video = f.getName().endsWith(".mp4") || f.getName().endsWith(".webm");
        try {
            Net.download(url, part, null, cancelled, video ? MAX_VIDEO_BYTES : MAX_IMAGE_BYTES);
            if (!part.renameTo(f)) throw new IOException("Couldn't save " + f);
        } finally {
            part.delete();
        }
        trim(f);
        return f;
    }

    /**
     * Keeps the cache under CACHE_BYTES by dropping what was used longest ago. Downloads still going are left alone,
     * and ones an hour old (cut off when Home closed) are cleared away.
     */
    private void trim(File keep) {
        File[] all = files.listFiles();
        if (all == null) return;
        long now = System.currentTimeMillis();
        // Each file's time read once: another download touching one mid-sort would break the sort.
        Map<File, Long> used = new HashMap<>();
        List<File> kept = new ArrayList<>();
        for (File x : all) {
            long t = x.lastModified();
            if (x.getName().endsWith(".part")) {
                if (now - t > 60L * 60 * 1000) x.delete();
                continue;
            }
            used.put(x, t);
            kept.add(x);
        }
        kept.sort((a, b) -> Long.compare(used.get(b), used.get(a)));
        long total = 0;
        for (File x : kept) {
            total += x.length();
            if (total > CACHE_BYTES && !x.equals(keep)) x.delete();
        }
    }

    private static String fileName(String url) {
        String path = url.replaceAll("[?#].*$", "");
        String ext = path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (ext.length() > 5 || ext.contains("/") || ext.contains("%")) ext = "bin";
        return sha1(url) + "." + ext;
    }

    private static String sha1(String s) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 12; i++) sb.append(String.format(Locale.ROOT, "%02x", h[i]));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    private static long parse(String n) {
        try {
            return Long.parseLong(n);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static File dir(File d) {
        d.mkdirs();
        return d;
    }
}
