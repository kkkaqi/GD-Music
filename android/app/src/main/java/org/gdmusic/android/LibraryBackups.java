package org.gdmusic.android;

import android.content.SharedPreferences;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONException;
import org.json.JSONObject;

final class LibraryBackups implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final Set<String> KEYS = new HashSet<>(Arrays.asList(
            "quality", "musicSource", "sourceOrder", "deleteOnUnlike", "autoDownloadHighest", "playlists",
            "autoUpdate", "equalizer", "fadeSeconds", "gapless", "musicFolder"));
    private final SharedPreferences favorites;
    private final SharedPreferences preferences;
    private final BackupFiles files;
    private final File root;
    private final Runnable changed;
    private String last = "";

    LibraryBackups(File dir, SharedPreferences favorites, SharedPreferences preferences, Runnable changed) {
        this.root = dir;
        this.favorites = favorites;
        this.preferences = preferences;
        this.changed = changed;
        files = new BackupFiles(new File(dir, "backups"));
        favorites.registerOnSharedPreferenceChangeListener(this);
        preferences.registerOnSharedPreferenceChangeListener(this);
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (prefs == favorites || key == null || KEYS.contains(key)) changed.run();
    }

    void close() {
        preferences.unregisterOnSharedPreferenceChangeListener(this);
        favorites.unregisterOnSharedPreferenceChangeListener(this);
    }

    private JSONObject capture() throws JSONException {
        JSONObject settings = new JSONObject();
        for (var entry : preferences.getAll().entrySet()) {
            if (KEYS.contains(entry.getKey())) settings.put(entry.getKey(), entry.getValue());
        }
        return new JSONObject().put("settings", settings).put("favorites", new JSONObject(favorites.getAll()));
    }

    List<String> available() { return files.list(); }

    boolean initialize() throws IOException, JSONException {
        JSONObject current = capture();
        try { BackupFiles.validate(current); }
        catch (JSONException broken) {
            var ids = available();
            if (ids.isEmpty()) throw broken;
            restore(ids.get(0));
            return true;
        }
        // 启动只比较最近一份有效快照，弥补上次被系统终止、延迟备份还没执行的情况。
        var recent = files.latest();
        if (recent != null) recent.remove("version");
        last = current.toString();
        if ((recent != null && !last.equals(recent.toString())) || (recent == null &&
                (current.getJSONObject("favorites").length() > 0 || current.getJSONObject("settings").length() > 0)))
            files.save(current);
        return false;
    }

    void backup(boolean force) throws IOException, JSONException {
        JSONObject data = capture();
        String signature = data.toString();
        if (!force && signature.equals(last)) return;
        files.save(data);
        last = signature;
    }

    void restore(String id) throws IOException, JSONException {
        var snapshot = files.read(id);
        var before = capture();
        try {
            files.save(before);
        } catch (JSONException damaged) {
            File original = File.createTempFile("damaged-", ".json", root);
            Files.write(original.toPath(), before.toString().getBytes(StandardCharsets.UTF_8));
        }
        replace(before, snapshot);
    }

    void merge(LibrarySync.Change change) throws IOException, JSONException {
        var before = capture();
        files.save(before);
        var after = capture();
        var prefs = after.getJSONObject("settings");
        prefs.put("playlists", change.data().getJSONArray("playlists").toString());
        var quality = Quality.fromCode(prefs.optString("quality"));
        boolean highest = prefs.optBoolean("autoDownloadHighest", true);
        var liked = after.getJSONObject("favorites");
        var rows = change.data().getJSONArray("favorites");
        long added = System.currentTimeMillis();
        for (int i = 0; i < rows.length(); i++) {
            var t = LibrarySync.track(rows.getJSONObject(i));
            String key = FavoriteLibrary.key(t.source(), t.id());
            var album = rows.getJSONObject(i).optString("album", "");
            if (!liked.has(key)) {
                liked.put(key, FavoriteLibrary.encode(t, quality, added - i, album, highest));
            } else if (!album.isEmpty()) {
                // 仅补全同一首歌曲的专辑，保留已收藏的音质、时间和本机字段。
                var existing = new JSONObject(liked.getString(key));
                if (existing.optString("album").isEmpty()) liked.put(key, existing.put("album", album).toString());
            }
        }
        replace(before, after);
    }

    private void replace(JSONObject before, JSONObject snapshot) throws IOException, JSONException {
        BackupFiles.validate(snapshot);
        try {
            apply(snapshot);
            files.save(snapshot);
        } catch (IOException | JSONException error) {
            try { apply(before); }
            catch (IOException | JSONException rollback) { error.addSuppressed(rollback); }
            throw error;
        }
        last = capture().toString();
    }

    private void apply(JSONObject data) throws IOException, JSONException {
        var liked = favorites.edit().clear();
        var tracks = data.getJSONObject("favorites");
        var ids = tracks.keys();
        while (ids.hasNext()) {
            String key = ids.next();
            liked.putString(key, tracks.getString(key));
        }
        var settings = data.getJSONObject("settings");
        var editor = preferences.edit();
        for (String key : KEYS) {
            if (!settings.has(key)) editor.remove(key);
            else {
                Object value = settings.get(key);
                if (value instanceof Boolean flag) editor.putBoolean(key, flag);
                else if (value instanceof Integer number) editor.putInt(key, number);
                else if (value instanceof String text) editor.putString(key, text);
                else throw new JSONException("不支持的设置格式");
            }
        }
        if (!liked.commit() || !editor.commit()) throw new IOException("写入本地资料失败");
    }
}
