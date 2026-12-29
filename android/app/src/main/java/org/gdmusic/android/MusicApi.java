package org.gdmusic.android;

import android.content.Context;
import android.icu.text.Transliterator;
import android.os.Build;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.UnaryOperator;

final class MusicApi {
    static final MusicApi INSTANCE = new MusicApi();
    private static final String API = "https://music-api.gdstudio.xyz/api.php";
    private static final long RATE_WINDOW = 5 * 60_000L;
    private record Cached(String body, long expiresAt) {}
    record Track(MusicSource source, String id, String playbackId, String lyricId, String title, String artist,
                 String coverId, String access, String catalog) {
        Track(MusicSource source, String id, String playbackId, String lyricId, String title, String artist, String coverId) {
            this(source, id, playbackId, lyricId, title, artist, coverId, "", "");
        }
        boolean restricted() { return !access.isEmpty(); }
    }
    static final class NoAudio extends IOException {
        NoAudio() { super("这首歌暂时没有可用的播放地址"); }
    }

    interface Transport {
        WebsiteApi.Response request(Context context, String query, String value, boolean usePublic) throws IOException;
    }
    private final LongSupplier clock;
    final SourceHealth health;
    private final Transport transport;

    private MusicApi() {
        this(android.os.SystemClock::elapsedRealtime, (context, query, value, usePublic) -> usePublic
                ? get(API + "?" + query, java.util.Collections.emptyMap())
                : ((MusicApplication) context.getApplicationContext()).website().request(context, query, value));
    }

    MusicApi(LongSupplier clock, Transport transport) {
        this.clock = clock;
        this.health = new SourceHealth(clock);
        this.transport = transport;
    }
    private final Map<String, Cached> cache = new LinkedHashMap<>();
    private final ArrayDeque<Long> requests = new ArrayDeque<>();
    private final ArrayDeque<Long> publicRequests = new ArrayDeque<>();
    private long blockedUntil;

    List<Track> search(Context context, MusicSource source, String name) throws IOException {
        IOException failure = null;
        try {
            List<Track> tracks = search(context, source, name, 20);
            if (!tracks.isEmpty()) return tracks;
        } catch (IOException error) {
            if (Thread.currentThread().isInterrupted()) throw error;
            failure = error;
        }
        List<Track> matches = new ArrayList<>();
        String[] terms = name.trim().toLowerCase(java.util.Locale.ROOT).split("\\s+");
        for (var entry : FavoriteLibrary.list(context)) {
            Track t = entry.track();
            if (t.source() != source) continue;
            String text = (t.title() + " " + t.artist()).toLowerCase(java.util.Locale.ROOT);
            if (java.util.Arrays.stream(terms).allMatch(text::contains)) {
                matches.add(new Track(source, t.id(), t.playbackId(), t.lyricId(), t.title(), t.artist(),
                        t.coverId(), t.access(), "仅本地收藏"));
            }
        }
        if (!matches.isEmpty()) return matches;
        if (Thread.currentThread().isInterrupted()) throw new IOException("搜索已取消");
        // 只为界面查询其他平台，保留其真实音源和 ID，不改变自动匹配的候选范围。
        List<Track> restricted = java.util.Collections.emptyList();
        for (MusicSource other : health.rank(source.searchBackups(), false)) {
            if (other == source) continue;
            if (Thread.currentThread().isInterrupted()) throw new IOException("搜索已取消");
            try {
                var alternatives = search(context, other, name, 20);
                for (var track : alternatives) if (!track.restricted()) return alternatives;
                if (restricted.isEmpty()) restricted = alternatives;
            } catch (IOException alternateFailure) {
                if (failure == null) failure = alternateFailure;
                else failure.addSuppressed(alternateFailure);
            }
        }
        if (!restricted.isEmpty()) return restricted;
        if (failure != null) throw failure;
        return java.util.Collections.emptyList();
    }

    private List<Track> search(Context context, MusicSource source, String name, int count) throws IOException {
        long start = clock.getAsLong();
        try {
            var tracks = sourceSearch(context, source, name, count);
            if (!tracks.isEmpty()) health.success(source, false, clock.getAsLong() - start);
            return tracks;
        } catch (IOException error) {
            health.failure(source, false, error);
            throw error;
        }
    }

    private List<Track> sourceSearch(Context context, MusicSource source, String name, int count) throws IOException {
        if (source.direct()) return DirectMusic.search(source, name, count);
        String query = "types=search&source=" + source.id + "&count=" + count + "&pages=1&name=" + encode(name);
        try {
            var tracks = parseTracks(source, request(context, source, query, name, RATE_WINDOW));
            if (!tracks.isEmpty() || !PlatformCatalog.supports(source)) return tracks;
        } catch (IOException error) {
            if (!PlatformCatalog.supports(source) || Thread.currentThread().isInterrupted()) throw error;
            try {
                return PlatformCatalog.search(source, name, count);
            } catch (IOException fallback) {
                fallback.addSuppressed(error);
                throw fallback;
            }
        }
        return PlatformCatalog.search(source, name, count);
    }

    Track findMatch(Context context, Track original, MusicSource source, int count) throws IOException {
        if (original.artist().trim().isEmpty()) return null;
        UnaryOperator<String> simplify = Build.VERSION.SDK_INT >= 29
                ? Transliterator.getInstance("Traditional-Simplified")::transliterate : UnaryOperator.identity();
        String title = Normalizer.normalize(original.title(), Normalizer.Form.NFKC);
        int qualifier = title.indexOf('(');
        String name = qualifier > 0 ? title.substring(0, qualifier).trim() : title;
        String query = simplify.apply(name + " " + original.artist().split(" / ", 2)[0]);
        List<Track> candidates = search(context, source, query, count);
        return TrackMatch.find(original, candidates.subList(0, Math.min(count, candidates.size())), source, simplify);
    }

    String audioUrl(Context context, MusicSource source, String id, String originalId, Quality quality) throws IOException {
        // 收藏下载继续使用原通道和原来的 ID 顺序。
        return audioUrl(context, source, id, originalId, quality, source == MusicSource.NETEASE);
    }

    String playbackUrl(Context context, MusicSource source, String playbackId, String trackId, Quality quality) throws IOException {
        long start = clock.getAsLong();
        try {
            String url = source.publicApi() && trackId != null && !trackId.isEmpty()
                    ? audioUrl(context, source, trackId, playbackId, quality, true)
                    : audioUrl(context, source, playbackId, trackId, quality, source.publicApi());
            health.success(source, true, clock.getAsLong() - start);
            return url;
        } catch (IOException error) {
            health.failure(source, true, error);
            throw error;
        }
    }

    private String audioUrl(Context context, MusicSource source, String id, String originalId,
                            Quality quality, boolean usePublic) throws IOException {
        if (source.direct()) return DirectMusic.audio(source, id);
        try {
            return resolveAudio(context, source, id, quality, usePublic);
        } catch (NoAudio error) {
            if (originalId == null || originalId.isEmpty() || originalId.equals(id)) throw error;
            return resolveAudio(context, source, originalId, quality, usePublic);
        }
    }

    List<Lyrics.Line> lyrics(Context context, Track track) throws IOException {
        if (track.source.direct()) return Lyrics.parse(DirectMusic.lyrics(track), "");
        String query = "types=lyric&source=" + track.source.id + "&id=" + encode(track.lyricId);
        String response = request(context, track.source, query, track.lyricId, 6 * RATE_WINDOW);
        try {
            JSONObject data = new JSONObject(response);
            return Lyrics.parse(data.optString("lyric", ""), data.optString("tlyric", ""));
        } catch (JSONException error) {
            throw new IOException("歌词读取失败", error);
        }
    }

    URI coverUrl(Context context, Track track) throws IOException {
        if (track.coverId.isEmpty()) return null;
        if (track.source.direct()) return DirectMusic.mediaUri(track.coverId, track.source);
        String query = "types=pic&source=" + track.source.id + "&id=" + encode(track.coverId) + "&size=500";
        try {
            String raw = new JSONObject(request(context, track.source, query, track.coverId, 6 * RATE_WINDOW))
                    .optString("url", "").trim();
            if (raw.isEmpty()) return null;
            URI url = URI.create(WebsiteApi.ORIGIN + "/").resolve(raw);
            return "https".equals(url.getScheme()) && url.getHost() != null && url.getUserInfo() == null ? url : null;
        } catch (JSONException | IllegalArgumentException error) {
            return null;
        }
    }

    private String resolveAudio(Context context, MusicSource source, String id, Quality quality, boolean usePublic) throws IOException {
        String query = audioQuery(source, id, quality);
        try {
            return parseAudioUrl(request(context, query, id, 10 * 60_000L, usePublic));
        } catch (IOException error) {
            invalidateAudio(source, id, quality);
            throw error;
        }
    }

    synchronized void invalidateAudio(MusicSource source, String id, Quality quality) {
        String query = audioQuery(source, id, quality);
        cache.remove("public:" + query);
        cache.remove("website:" + query);
    }

    private static String audioQuery(MusicSource source, String id, Quality quality) {
        return "types=url&source=" + source.id + "&br=" + quality.code + "&id=" + encode(id);
    }

    static List<Track> parseTracks(MusicSource source, String body) throws IOException {
        try {
            JSONArray rows = new JSONArray(body);
            List<Track> tracks = new ArrayList<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                String id = row.optString("id", "").trim();
                String playbackId = row.optString("url_id", "").trim();
                String title = row.optString("name", "").trim();
                if (id.isEmpty()) id = playbackId;
                if (id.isEmpty() || title.isEmpty()) continue;
                if (playbackId.isEmpty()) playbackId = id;
                String lyricId = row.optString("lyric_id", "").trim();
                if (lyricId.isEmpty()) lyricId = id;
                List<String> artists = new ArrayList<>();
                JSONArray names = row.optJSONArray("artist");
                for (int j = 0; names != null && j < names.length(); j++) {
                    String name = names.optString(j, "").trim();
                    if (!name.isEmpty()) artists.add(name);
                }
                String artist = names == null ? row.optString("artist", "").trim() : String.join(" / ", artists);
                tracks.add(new Track(MusicSource.fromId(row.optString("source"), source), id, playbackId, lyricId,
                        title, artist, row.optString("pic_id", "").trim(), access(source, row), ""));
            }
            return tracks;
        } catch (JSONException error) {
            throw new IOException("搜索结果读取失败，请稍后重试", error);
        }
    }

    static String parseAudioUrl(String body) throws IOException {
        try {
            JSONObject response = new JSONObject(body);
            String url = response.optString("url", "").trim();
            if (url.isEmpty() || response.optDouble("br", 0) < 0) throw new NoAudio();
            if (url.startsWith("/")) url = URI.create(WebsiteApi.ORIGIN + "/").resolve(url).toString();
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (host != null && uri.getUserInfo() == null) {
                if ("music-proxy.gdstudio.org".equalsIgnoreCase(host) && "/".equals(uri.getPath())) throw new NoAudio();
                if ("https".equalsIgnoreCase(uri.getScheme())) return url;
                if ("http".equalsIgnoreCase(uri.getScheme()) && host.toLowerCase(java.util.Locale.ROOT).endsWith(".music.126.net")) {
                    return "https:" + url.substring(url.indexOf(':') + 1);
                }
            }
        } catch (JSONException | IllegalArgumentException error) {
            throw new IOException("播放地址读取失败", error);
        }
        throw new NoAudio();
    }

    private String request(Context context, MusicSource source, String query, String value, long ttl) throws IOException {
        return request(context, query, value, ttl, source.publicApi());
    }

    private static long publicWait(ArrayDeque<Long> times, long now, boolean metadata) {
        while (!times.isEmpty() && times.peekFirst() <= now - 60_000L) times.removeFirst();
        // 给快速切歌保留最后一个公共 API 名额，缓存命中不计入限额。
        int shortLimit = metadata ? 4 : 5;
        int minuteLimit = metadata ? 9 : 10;
        long wait = 0;
        int count = times.size();
        for (long stamp : times) {
            if (count == shortLimit) wait = Math.max(wait, stamp + 10_000L - now);
            if (count == minuteLimit) wait = Math.max(wait, stamp + 60_000L - now);
            count--;
        }
        return wait;
    }

    private static final class MetadataWait extends IOException {
        final long delay;
        MetadataWait(long delay) { super("等待歌词或封面额度"); this.delay = delay; }
    }

    interface Metadata<T> { T load() throws IOException; }

    // 只在歌词/封面的独立工作线程等待一次。切歌会取消任务，等待期间不持有 API 锁。
    static <T> T loadMetadata(Metadata<T> job) throws IOException {
        try { return job.load(); }
        catch (MetadataWait wait) {
            try { Thread.sleep(wait.delay); }
            catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException("已切换歌曲");
            }
            return job.load();
        }
    }

    private String request(Context context, String query, String value, long ttl, boolean usePublic) throws IOException {
        String key = (usePublic ? "public:" : "website:") + query;
        synchronized (this) {
            long now = clock.getAsLong();
            Cached hit = cache.get(key);
            if (hit != null && hit.expiresAt() > now) return hit.body();
            while (!requests.isEmpty() && requests.peekFirst() <= now - RATE_WINDOW) requests.removeFirst();
            if (now < blockedUntil || requests.size() >= 48) {
                throw new SourceHealth.HttpFailure(429, "音源请求过于频繁，请稍后重试", Math.max(10000, blockedUntil - now));
            }
            if (usePublic) {
                boolean metadata = query.startsWith("types=lyric&") || query.startsWith("types=pic&");
                long wait = publicWait(publicRequests, now, metadata);
                if (wait > 0 && metadata) throw new MetadataWait(wait);
                if (wait > 0) throw new SourceHealth.HttpFailure(429, "音源请求过于频繁，请稍后重试", wait);
            }
            requests.addLast(now);
            if (usePublic) publicRequests.addLast(now);
        }
        WebsiteApi.Response response = transport.request(context, query, value, usePublic);
        int status = response.status();
        String body = response.body();
        if (usePublic && status == 200 && body.trim().startsWith("{")) {
            try {
                int code = new JSONObject(body).optInt("code", 200);
                if (code >= 400) status = code;
            } catch (JSONException error) {
                throw new IOException("GD 接口返回内容无法解析", error);
            }
        }
        if (status == 429) {
            synchronized (this) {
                blockedUntil = clock.getAsLong() + RATE_WINDOW;
            }
            throw new SourceHealth.HttpFailure(429, "音源暂时限流，请稍后重试", RATE_WINDOW);
        }
        if (status == 503) throw new SourceHealth.HttpFailure(status, "GD 服务器繁忙（503），请稍后重试", 30000);
        if (status == 521) throw new SourceHealth.HttpFailure(status, "GD 服务器过载（521），请稍后重试", 30000);
        if (status != 200) throw new SourceHealth.HttpFailure(status, "音源暂不可用（" + status + "）", status == 403 ? 30000 : 0);
        synchronized (this) {
            if (cache.size() >= 100) cache.remove(cache.keySet().iterator().next());
            cache.put(key, new Cached(body, clock.getAsLong() + ttl));
        }
        return body;
    }

    static String access(MusicSource source, JSONObject row) {
        if (row.optInt("vip") == 1 || row.optInt("isVip") == 1 || row.optBoolean("vip") || row.optBoolean("isVip")) return "VIP";
        if (source != MusicSource.NETEASE) return "";
        return switch (row.optInt("fee")) { case 1 -> "VIP"; case 4 -> "付费"; default -> ""; };
    }

    static WebsiteApi.Response get(String url, Map<String, String> headers) throws IOException {
        return requestUrl(url, headers, "GET");
    }

    static WebsiteApi.Response requestUrl(String url, Map<String, String> headers, String method) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(12_000);
        connection.setReadTimeout(12_000);
        connection.setRequestProperty("Accept", "application/json");
        headers.forEach(connection::setRequestProperty);
        int limit = "text/html".equals(headers.get("Accept")) ? 4 * 1024 * 1024 : 1024 * 1024;
        try {
            int status = connection.getResponseCode();
            if (status != 200) return new WebsiteApi.Response(status, "");
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                for (int count; (count = input.read(buffer)) != -1; ) {
                    if (bytes.size() + count > limit) throw new IOException("音源返回的数据过大");
                    bytes.write(buffer, 0, count);
                }
                return new WebsiteApi.Response(status, new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }

    static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException error) {
            throw new AssertionError(error);
        }
    }
}
