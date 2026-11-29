package com.mihir.tvhome;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.function.BooleanSupplier;

/** The bit of HTTP Home does: update checks, background lists and downloads. It blocks, so never on the main thread. */
final class Net {
    private Net() { }

    interface Progress { void at(int percent); }

    static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(30_000);
        c.setRequestProperty("User-Agent", "tv-home-launcher (github.com/Jitterzz/tv-home)");
        if (url.startsWith("https://api.github.com/")) c.setRequestProperty("Accept", "application/vnd.github+json");
        int status = c.getResponseCode();
        if (status != HttpURLConnection.HTTP_OK) {
            c.disconnect();
            if (status == HttpURLConnection.HTTP_NOT_FOUND) throw new FileNotFoundException(url);
            throw new IOException("HTTP " + status + " for " + url);
        }
        return c;
    }

    static String text(String url, int maxBytes) throws IOException {
        HttpURLConnection c = open(url);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > maxBytes) throw new IOException("Bigger than expected: " + url);
            }
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    /** Saves url to the file. Gives up (IOException) as soon as cancelled says so; progress and cancelled may be null. */
    static void download(String url, File to, Progress progress, BooleanSupplier cancelled) throws IOException {
        download(url, to, progress, cancelled, Long.MAX_VALUE);
    }

    /** The same, giving up on anything bigger than maxBytes. */
    static void download(String url, File to, Progress progress, BooleanSupplier cancelled, long maxBytes) throws IOException {
        HttpURLConnection c = open(url);
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(to)) {
            long total = c.getContentLengthLong(), done = 0;
            if (total > maxBytes) throw new IOException("Bigger than expected: " + url);
            int last = -1, n;
            byte[] buf = new byte[64 * 1024];
            while ((n = in.read(buf)) > 0) {
                if (cancelled != null && cancelled.getAsBoolean()) throw new IOException("Cancelled");
                out.write(buf, 0, n);
                done += n;
                if (done > maxBytes) throw new IOException("Bigger than expected: " + url);
                int pct = total > 0 ? (int) (done * 100 / total) : -1;
                if (progress != null && pct >= 0 && pct != last) {
                    last = pct;
                    progress.at(pct);
                }
            }
        } finally {
            c.disconnect();
        }
    }
}
