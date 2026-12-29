package org.gdmusic.android;

import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import android.content.Context;
import java.util.function.BiConsumer;

/** 仅允许最后一次搜索更新页面。切换查询或关闭页面时停止旧任务。 */
final class TrackSearch {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final BlockingQueue<Runnable> searchQueue = new LinkedBlockingQueue<>();
    private final ThreadPoolExecutor searchExecutor =
            new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, searchQueue);
    private Future<?> searchTask;
    private int searchGeneration;

    void cancel() {
        searchGeneration++;
        if (searchTask != null) searchTask.cancel(true);
        searchQueue.clear();
    }

    void close() {
        cancel();
        main.removeCallbacksAndMessages(null);
        searchExecutor.shutdownNow();
    }

    void start(Context context, MusicSource source, String query, BiConsumer<List<MusicApi.Track>, String> callback) {
        cancel();
        int generation = searchGeneration;
        var app = context.getApplicationContext();
        searchTask = searchExecutor.submit(() -> {
            try {
                var found = MusicApi.INSTANCE.search(app, source, query);
                main.post(() -> {
                    if (generation == searchGeneration) callback.accept(found, summary(source, found));
                });
            } catch (IOException error) {
                main.post(() -> {
                    if (generation == searchGeneration) callback.accept(Collections.emptyList(),
                            error.getMessage() == null ? "搜索失败，请重试" : error.getMessage());
                });
            }
        });
    }

    static String summary(MusicSource selected, List<MusicApi.Track> found) {
        if (found.isEmpty()) return selected.label + " · 没有找到歌曲";
        var first = found.get(0);
        if (first.source() != selected)
            return selected.label + " 未返回歌曲 · 以下来自" + first.source().label + " · " + found.size() + " 首";
        String route = selected.direct() ? "平台直连" : "GD";
        return selected.label + " · " + found.size() + " 首 · " + (first.catalog().isEmpty() ? route : first.catalog());
    }
}
