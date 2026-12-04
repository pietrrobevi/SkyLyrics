package org.jackeyy.skylyrics.net;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Map;
import java.util.StringJoiner;

/** Minimal HTTP helper. Only used on demand, always off the render thread. No analytics, no tracking. */
public final class Http {
    public static final String USER_AGENT = "SkyLyrics/1.0 (Minecraft mod; https://modrinth.com/mod/skylyrics)";
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private Http() {}

    public record Response(int status, String body, Map<String, java.util.List<String>> headers, long rttNanos) {
        public boolean ok() { return status >= 200 && status < 300; }
        public String header(String name) {
            for (var e : headers.entrySet()) if (e.getKey() != null && e.getKey().equalsIgnoreCase(name) && !e.getValue().isEmpty()) return e.getValue().get(0);
            return null;
        }
    }

    public static Response get(String url, Map<String, String> headers) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).GET()
                .header("User-Agent", USER_AGENT);
        if (headers != null) headers.forEach(b::header);
        return send(b.build());
    }

    public static Response send(String method, String url, Map<String, String> headers, String body) throws IOException, InterruptedException {
        HttpRequest.BodyPublisher pub = body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body);
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).method(method, pub)
                .header("User-Agent", USER_AGENT);
        if (headers != null) headers.forEach(b::header);
        return send(b.build());
    }

    private static Response send(HttpRequest req) throws IOException, InterruptedException {
        long t0 = System.nanoTime();
        HttpResponse<String> r = CLIENT.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Response(r.statusCode(), r.body(), r.headers().map(), System.nanoTime() - t0);
    }

    /** Downloads to a temp file, then moves into place, so a failed download never leaves a broken cache file. */
    public static void download(String url, Path target, long maxBytes) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60)).GET()
                .header("User-Agent", USER_AGENT).build();
        HttpResponse<InputStream> r = CLIENT.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (r.statusCode() / 100 != 2) throw new IOException("HTTP " + r.statusCode());
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(target.getFileName() + ".part");
        try (InputStream in = r.body(); var out = Files.newOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) throw new IOException("file too large");
                out.write(buf, 0, n);
            }
        } catch (IOException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
    }

    public static String query(Map<String, String> params) {
        StringJoiner j = new StringJoiner("&");
        params.forEach((k, v) -> { if (v != null) j.add(enc(k) + "=" + enc(v)); });
        return j.toString();
    }

    public static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
