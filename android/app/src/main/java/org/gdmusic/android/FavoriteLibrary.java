package org.gdmusic.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.json.JSONException;
import org.json.JSONObject;

final class FavoriteLibrary {
    static final String WORK_TAG = "favorite-audio";
    static final String SONG_TAG = "favorite:";
    // 记录点喜欢时的选择，后续切换偏好不应改变已有下载任务。
    record Entry(MusicApi.Track track, Quality quality, long added, String album, boolean autoDownloadHighest) {
        Quality downloadQuality() { return autoDownloadHighest ? Quality.HI_RES : quality; }
    }

    static String key(MusicSource source, String id) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((source.id + ":" + id).getBytes(StandardCharsets.UTF_8));
            return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException error) {
            throw new AssertionError(error);
        }
    }

    static List<Entry> list(Context context) {
        List<Entry> entries = new ArrayList<>();
        for (Object value : prefs(context).getAll().values()) {
            Entry entry = value instanceof String text ? decode(text) : null;
            if (entry != null) entries.add(entry);
        }
        entries.sort(Comparator.comparingLong(Entry::added).reversed());
        return entries;
    }

    static Entry get(Context context, String key) {
        return decode(MusicSettings.text(prefs(context), key, null));
    }

    static Entry decode(String data) {
        if (data == null) return null;
        try {
            JSONObject json = new JSONObject(data);
            MusicSource source = MusicSource.fromId(json.getString("source"), null);
            if (source == null) return null;
            String id = json.getString("id");
            var track = new MusicApi.Track(source, id, json.getString("playbackId"), json.optString("lyricId", id),
                    json.getString("title"), json.optString("artist"), json.optString("coverId"),
                    json.optString("access"), json.optString("catalog"));
            // 旧版条目只有 quality，保留当时的下载档位。
            return new Entry(track, Quality.fromCode(json.getString("quality")), json.getLong("added"),
                    json.optString("album", ""), json.optBoolean("autoDownloadHighest", false));
        } catch (JSONException error) {
            return null;
        }
    }

    static String encode(MusicApi.Track track, Quality quality, long added, String album, boolean highest) {
        try {
            JSONObject json = new JSONObject()
                    .put("source", track.source().id)
                    .put("id", track.id())
                    .put("playbackId", track.playbackId())
                    .put("lyricId", track.lyricId())
                    .put("title", track.title())
                    .put("artist", track.artist())
                    .put("album", album)
                    .put("coverId", track.coverId())
                    .put("access", track.access())
                    .put("catalog", track.catalog())
                    .put("quality", quality.code)
                    .put("autoDownloadHighest", highest)
                    .put("added", added);
            return json.toString();
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    static void add(Context context, MusicApi.Track track, Quality quality, boolean highest) {
        String key = key(track.source(), track.id());
        prefs(context).edit().putString(key, encode(track, quality, System.currentTimeMillis(), "", highest)).apply();
        enqueue(context, track, highest ? Quality.HI_RES : quality);
    }

    static boolean remove(Context context, MusicApi.Track track, boolean deleteAudio) {
        String key = key(track.source(), track.id());
        prefs(context).edit().remove(key).apply();
        if (track.source() == MusicSource.LOCAL) return true;
        WorkManager.getInstance(context).cancelUniqueWork(SONG_TAG + key);
        return !deleteAudio || AudioFiles.remove(context, key);
    }

    static void enqueue(Context context, MusicApi.Track track, Quality quality) {
        enqueue(context, track, quality, ExistingWorkPolicy.KEEP);
    }

    static void retry(Context context, MusicApi.Track track, Quality quality) {
        enqueue(context, track, quality, ExistingWorkPolicy.REPLACE);
    }

    private static void enqueue(Context context, MusicApi.Track track, Quality quality, ExistingWorkPolicy policy) {
        String key = key(track.source(), track.id());
        if (track.restricted() || track.source().streamOnly() || StoredAudio.existing(context, key, quality) != null) return;
        var constraints = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED);
        if (Build.VERSION.SDK_INT >= 28) {
            var network = new NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build();
            constraints.setRequiredNetworkRequest(network, NetworkType.CONNECTED);
        }
        var request = new OneTimeWorkRequest.Builder(FavoriteDownload.class).setConstraints(constraints.build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 3, TimeUnit.MINUTES)
                .setInputData(new Data.Builder().putString("key", key).build())
                .addTag(WORK_TAG).addTag(SONG_TAG + key).build();
        WorkManager.getInstance(context).enqueueUniqueWork(SONG_TAG + key, policy, request);
    }

    static File localFile(Context context, String key, Quality quality) {
        return AudioFiles.lookup(context, key, quality);
    }

    static android.net.Uri otherLocalFile(Context context, String key, Quality quality) {
        Entry entry = get(context, key);
        if (entry == null) return null;
        Quality saved = StoredAudio.existing(context, key, entry.downloadQuality());
        return saved != null && saved != quality ? StoredAudio.find(context, key, saved) : null;
    }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("liked", Context.MODE_PRIVATE);
    }
}
