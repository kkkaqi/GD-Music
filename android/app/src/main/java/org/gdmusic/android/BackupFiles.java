package org.gdmusic.android;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

/** 仅写入应用私有目录，先验证内容，再原子发布完整快照。 */
final class BackupFiles {
    private static final int KEEP = 16;
    private static final String ID = "gd-[0-9]{13}-[a-f0-9-]{36}\\.json";
    private final File directory;
    BackupFiles(File directory) { this.directory = directory; }

    static void validate(JSONObject data) throws JSONException {
        JSONObject favorites = data.getJSONObject("favorites");
        var settings = data.getJSONObject("settings");
        for (String key : new String[]{"quality", "musicSource", "sourceOrder", "equalizer", "musicFolder", "playlists"})
            if (settings.has(key) && !(settings.get(key) instanceof String)) throw new JSONException("配置类型异常 " + key);
        for (String key : new String[]{"autoUpdate", "deleteOnUnlike", "autoDownloadHighest", "gapless"})
            if (settings.has(key) && !(settings.get(key) instanceof Boolean)) throw new JSONException("开关类型异常 " + key);
        if (settings.has("fadeSeconds") && (!(settings.get("fadeSeconds") instanceof Integer seconds)
                || seconds < 0 || seconds > 10)) throw new JSONException("淡入淡出时长无效");
        if (settings.has("playlists")) LibrarySync.validatePlaylists(new org.json.JSONArray(settings.getString("playlists")));
        var keys = favorites.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (!(favorites.get(key) instanceof String text)) throw new JSONException("收藏类型异常");
            var entry = FavoriteLibrary.decode(text);
            if (entry == null || !key.equals(FavoriteLibrary.key(entry.track().source(), entry.track().id())))
                throw new JSONException("收藏记录损坏");
        }
    }

    private List<String> files() {
        String[] ids = directory.list((dir, id) -> id.matches(ID));
        List<String> list = new ArrayList<>();
        if (ids != null) list.addAll(Arrays.asList(ids));
        list.sort(Collections.reverseOrder());
        return list;
    }

    JSONObject latest() {
        for (String id : files()) {
            try { return read(id); }
            catch (IOException | JSONException invalid) { /* 单份损坏时继续查找上一个可用版本。 */ }
        }
        return null;
    }

    List<String> list() {
        var items = files();
        items.removeIf(id -> {
            try { read(id); return false; }
            catch (IOException | JSONException invalid) { return true; }
        });
        return items;
    }

    JSONObject read(String id) throws IOException, JSONException {
        File file = new File(directory, id);
        if (!id.matches(ID) || Files.isSymbolicLink(file.toPath())) throw new IOException("备份路径无效");
        JSONObject data = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        if (data.getInt("version") != 1) throw new IOException("备份版本不支持");
        validate(data);
        return data;
    }

    static long date(String id) { return Long.parseLong(id.substring(3, 16)); }

    synchronized void save(JSONObject data) throws IOException, JSONException {
        validate(data);
        Files.createDirectories(directory.toPath());
        var previous = files();
        long now = System.currentTimeMillis();
        if (!previous.isEmpty()) now = Math.max(now, date(previous.get(0)) + 1);
        File target = new File(directory, "gd-" + now + "-" + UUID.randomUUID() + ".json");
        File tmp = File.createTempFile("gd-", ".part", directory);
        try {
            data.put("version", 1);
            Files.write(tmp.toPath(), data.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp.toPath());
        }
        for (int i = KEEP - 1; i < previous.size(); i++)
            Files.deleteIfExists(new File(directory, previous.get(i)).toPath());
    }
}
