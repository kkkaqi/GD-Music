package org.gdmusic.android;

import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import android.content.Context;
import java.util.Set;
import java.util.HashSet;

final class FavoriteMonitor {
    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker;
    private final Runnable onLibrary;
    private final Runnable onStatus;
    private final LiveData<List<WorkInfo>> work;
    private final Observer<List<WorkInfo>> observer = this::updateDownloads;

    private List<FavoriteLibrary.Entry> entries = Collections.emptyList();
    private Map<String, Quality> savedFiles = new HashMap<>();
    private Set<String> offlineFiles = new HashSet<>();
    private Map<String, WorkInfo> downloads = Collections.emptyMap();
    // 下列映射仅由串行的资料线程访问。
    private Map<String, WorkInfo> previous = Collections.emptyMap();
    private volatile boolean closed;
    private boolean loaded;
    private int generation;

    FavoriteMonitor(Context context, ExecutorService worker, Runnable onLibrary, Runnable onStatus) {
        this.app = context.getApplicationContext();
        this.worker = worker;
        this.onLibrary = onLibrary;
        this.onStatus = onStatus;
        work = WorkManager.getInstance(app).getWorkInfosByTagLiveData(FavoriteLibrary.WORK_TAG);
    }

    void start() { work.observeForever(observer); }
    void stop() { work.removeObserver(observer); }
    void close() {
        closed = true;
        stop();
        main.removeCallbacksAndMessages(null);
    }

    boolean loaded() { return loaded; }
    List<FavoriteLibrary.Entry> entries() { return entries; }
    Quality quality(String key, Quality fallback) { return savedFiles.getOrDefault(key, fallback); }

    boolean canRetry(String key, FavoriteLibrary.Entry entry) {
        if (entry == null || entry.track().restricted() || entry.track().source().streamOnly()) return false;
        WorkInfo job = downloads.get(key);
        return !savedFiles.containsKey(key) && !offlineFiles.contains(key)
                && (job == null || job.getState() != WorkInfo.State.RUNNING);
    }

    void refresh(boolean resume) {
        if (closed) return;
        int request = ++generation;
        worker.execute(() -> {
            var snapshot = FavoriteLibrary.list(app);
            Map<String, Quality> files = new HashMap<>();
            Set<String> unavailable = new HashSet<>();
            for (var entry : snapshot) {
                if (closed || Thread.currentThread().isInterrupted()) return;
                var track = entry.track();
                if (track.source() == MusicSource.LOCAL) continue;
                String key = FavoriteLibrary.key(track.source(), track.id());
                Quality saved = StoredAudio.readable(app, key, entry.downloadQuality());
                if (saved != null) {
                    if (resume) AudioFiles.organize(app, key, saved, track);
                    files.put(key, saved);
                } else if (FavoriteQuality.existing(entry.downloadQuality(), q -> StoredAudio.recorded(app, key, q)) != null) {
                    unavailable.add(key);
                } else if (resume && entry.equals(FavoriteLibrary.get(app, key))) {
                    FavoriteLibrary.enqueue(app, track, entry.downloadQuality());
                }
            }
            main.post(() -> {
                if (closed || request != generation) return;
                entries = snapshot;
                savedFiles = files;
                offlineFiles = unavailable;
                loaded = true;
                onLibrary.run();
            });
        });
    }

    private void updateDownloads(List<WorkInfo> jobs) {
        if (closed) return;
        worker.execute(() -> {
            if (closed) return;
            Map<String, WorkInfo> next = new HashMap<>();
            for (WorkInfo job : jobs) {
                for (String tag : job.getTags()) {
                    if (!tag.startsWith(FavoriteLibrary.SONG_TAG)) continue;
                    String key = tag.substring(FavoriteLibrary.SONG_TAG.length());
                    if (!next.containsKey(key) || !job.getState().isFinished()) next.put(key, job);
                }
            }
            // 任务完成只核对该文件，避免批量保存时每首都触发全量目录扫描。
            Map<String, Quality> ready = new HashMap<>();
            for (var item : next.entrySet()) {
                String key = item.getKey();
                var job = item.getValue();
                if (job.getState() != WorkInfo.State.SUCCEEDED || job.equals(previous.get(key))) continue;
                var entry = FavoriteLibrary.get(app, key);
                if (entry == null) continue;
                Quality saved = StoredAudio.readable(app, key, entry.downloadQuality());
                if (saved != null) ready.put(key, saved);
            }
            previous = next;
            main.post(() -> {
                if (closed) return;
                downloads = next;
                savedFiles.putAll(ready);
                offlineFiles.removeAll(ready.keySet());
                onStatus.run();
            });
        });
    }

    String downloadLabel(MusicApi.Track track) {
        if (track.restricted()) return track.access() + " · 不自动下载";
        if (track.source() == MusicSource.LOCAL) return "本地音乐";
        if (track.source().streamOnly()) return "仅在线播放";
        String key = FavoriteLibrary.key(track.source(), track.id());
        if (savedFiles.containsKey(key)) return "已下载";
        if (offlineFiles.contains(key)) return "文件不可用，请检查存储目录";
        WorkInfo job = downloads.get(key);
        if (job != null && job.getState() == WorkInfo.State.RUNNING) return "下载中";
        if (job != null && job.getState() == WorkInfo.State.FAILED) {
            String reason = job.getOutputData().getString(FavoriteDownload.FAILURE_REASON);
            return (reason == null ? "下载失败" : reason) + "，可长按重试";
        }
        if (job != null && job.getRunAttemptCount() > 0) return "下载中断，等待重试";
        return "等待下载";
    }
}
