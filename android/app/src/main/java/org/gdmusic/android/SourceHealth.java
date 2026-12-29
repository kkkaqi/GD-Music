package org.gdmusic.android;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.function.LongSupplier;

final class SourceHealth {
    static final class HttpFailure extends IOException {
        final int status;
        final long retryMs;
        HttpFailure(int status, String message, long retryMs) {
            super(message);
            this.status = status;
            this.retryMs = retryMs;
        }
    }

    private record Result(String state, long latency, long last, int failures, long until) {}
    private final EnumMap<MusicSource, Result> playback = new EnumMap<>(MusicSource.class);
    private final EnumMap<MusicSource, Result> search = new EnumMap<>(MusicSource.class);
    private final List<MusicSource> order = new ArrayList<>();
    private final LongSupplier clock;

    SourceHealth(LongSupplier clock) { this.clock = clock; }

    synchronized void setOrder(String ids) {
        order.clear();
        for (String id : ids.split(",")) {
            var source = MusicSource.fromId(id, null);
            if (source != null && MusicSource.ONLINE.contains(source) && !order.contains(source)) order.add(source);
        }
    }

    synchronized List<MusicSource> all() {
        var result = new ArrayList<>(order);
        for (var source : MusicSource.ONLINE) if (!result.contains(source)) result.add(source);
        return result;
    }

    private Result current(MusicSource source, boolean play, long now) {
        Result result = (play ? playback : search).get(source);
        if (result == null || result.until > now) return result;
        return result.until > result.last || now - result.last > 900000 ? null : result;
    }

    synchronized void success(MusicSource source, boolean play, long ms) {
        long now = clock.getAsLong();
        Result previous = current(source, play, now);
        long latency = previous == null || previous.failures > 0 ? ms : Math.round(previous.latency * .35 + ms * .65);
        (play ? playback : search).put(source, new Result("正常", latency, now, 0, 0));
    }

    synchronized void failure(MusicSource source, boolean play, IOException error) {
        if (error instanceof MusicApi.NoAudio || Thread.currentThread().isInterrupted()) return;
        // 同平台备用目录失败时，MusicApi 将原请求错误保留在 suppressed 中。
        if (!play) {
            for (var cause : error.getSuppressed()) {
                if (cause instanceof HttpFailure || cause instanceof WebsiteApi.Unavailable) {
                    error = (IOException) cause;
                    break;
                }
            }
        }
        long now = clock.getAsLong();
        Result previous = current(source, play, now);
        int failures = previous == null ? 1 : previous.failures + 1;
        boolean limited = error instanceof HttpFailure http && http.status == 429;
        long delay = error instanceof HttpFailure http ? http.retryMs : 0;
        if (limited && delay <= 0) delay = 60000;
        if (failures >= 2 || error instanceof WebsiteApi.Unavailable) delay = Math.max(30000, delay);
        String state = limited ? "限流" : delay > 0 ? "暂不可用" : "异常";
        (play ? playback : search).put(source, new Result(state, 0, now, failures, now + delay));
    }

    synchronized String label(MusicSource source, boolean play) {
        long now = clock.getAsLong();
        Result r = current(source, play, now);
        if (r == null) return "未检测";
        if (r.until > now) return r.state + " " + ((r.until - now + 999) / 1000) + "秒";
        return r.failures == 0 ? "正常 " + r.latency + "ms" : r.state;
    }

    synchronized List<MusicSource> rank(List<MusicSource> candidates, boolean play) {
        long now = clock.getAsLong();
        List<MusicSource> sorted = new ArrayList<>();
        EnumMap<MusicSource, Long> scores = new EnumMap<>(MusicSource.class);
        for (MusicSource source : candidates) {
            Result result = current(source, play, now);
            Result lookup = current(source, false, now);
            if ((result != null && result.until > now) || (lookup != null && lookup.until > now)) continue;
            sorted.add(source);
            long score = result == null ? 70000 : result.failures > 0 ? 90000
                    : Math.min(60000, result.latency) + (now - result.last) / 1000;
            if (!order.isEmpty()) score = order.contains(source) ? order.indexOf(source) : order.size();
            scores.put(source, score);
        }
        sorted.sort(Comparator.comparingLong(scores::get));
        return sorted;
    }
}
