package org.gdmusic.android;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** 两端共用的歌单文件。只交换曲目元数据，不传文件、设备目录或播放地址。 */
final class LibrarySync {
    static final int MAX_BYTES = 16 * 1024 * 1024;
    record Change(JSONObject data, int added, int newFavorites, int newLists) {}

    static JSONObject document(JSONArray favorites, JSONArray playlists) throws JSONException {
        return new JSONObject().put("app", "gd-music").put("type", "library").put("version", 1)
                .put("favorites", favorites).put("playlists", playlists);
    }

    static JSONObject row(FavoriteLibrary.Entry entry) throws JSONException {
        return row(entry.track()).put("album", entry.album());
    }

    static JSONObject row(MusicApi.Track t) throws JSONException {
        JSONArray names = new JSONArray();
        for (String name : t.artist().split(" / ")) if (!name.trim().isEmpty()) names.put(name.trim());
        return new JSONObject().put("source", t.source().id).put("id", t.id()).put("name", t.title())
                .put("artist", names).put("url_id", t.playbackId()).put("lyric_id", t.lyricId())
                .put("pic_id", t.coverId()).put("access", t.access()).put("catalog", t.catalog());
    }

    private static String required(JSONObject row, String key) throws JSONException {
        Object value = row.get(key);
        if (!(value instanceof String s) || s.trim().isEmpty() || s.length() > 4096) throw new JSONException("字段无效 " + key);
        return s.trim();
    }

    private static String optional(JSONObject row, String key, String fallback) throws JSONException {
        if (!row.has(key) || row.isNull(key)) return fallback;
        if (!(row.get(key) instanceof String text) || text.length() > 4096) throw new JSONException("字段无效 " + key);
        return text.trim();
    }

    static MusicApi.Track track(JSONObject row) throws JSONException {
        var source = MusicSource.fromId(required(row, "source"), null);
        if (source == null) throw new JSONException("不支持的音源");
        String id = required(row, "id");
        JSONArray artists = row.getJSONArray("artist");
        List<String> names = new ArrayList<>();
        if (artists.length() > 100) throw new JSONException("歌手数量过多");
        for (int i = 0; i < artists.length(); i++) {
            if (!(artists.get(i) instanceof String artist) || artist.length() > 4096) throw new JSONException("歌手字段无效");
            if (!artist.trim().isEmpty()) names.add(artist.trim());
        }
        return new MusicApi.Track(source, id, optional(row, "url_id", id), optional(row, "lyric_id", id),
                required(row, "name"), String.join(" / ", names), optional(row, "pic_id", ""),
                optional(row, "access", ""), optional(row, "catalog", ""));
    }

    private static String clean(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
    }

    private static String recording(MusicApi.Track t) {
        if (t.artist().isEmpty()) return t.source().id + ":" + t.id();
        List<String> artists = new ArrayList<>();
        for (String name : t.artist().split(" / ")) artists.add(clean(name));
        Collections.sort(artists);
        return clean(t.title()) + "\n" + String.join("\n", artists);
    }

    static List<List<MusicApi.Track>> duplicates(JSONArray list) throws JSONException {
        var groups = new LinkedHashMap<String, List<MusicApi.Track>>();
        for (int i = 0; i < list.length(); i++) {
            var t = track(list.getJSONObject(i));
            groups.computeIfAbsent(recording(t), k -> new ArrayList<>()).add(t);
        }
        var result = new ArrayList<>(groups.values());
        result.removeIf(g -> g.size() < 2);
        return result;
    }

    private static String token(String id) {
        return id.matches("(?i)^(https?|file|content|app):.*") ? "" : id;
    }

    private static JSONArray cleanRows(JSONArray rows, boolean importing) throws JSONException {
        JSONArray result = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject input = rows.getJSONObject(i);
            if ("local".equals(input.optString("source"))) {
                if (importing) throw new JSONException("同步文件包含设备路径");
                continue;
            }
            var t = track(input);
            var output = row(t);
            for (String key : new String[]{"url_id", "lyric_id", "pic_id"}) {
                String value = token(output.getString(key));
                output.put(key, value.isEmpty() && !key.equals("pic_id") ? t.id() : value);
            }
            result.put(output.put("album", optional(input, "album", "")));
        }
        return result;
    }

    static JSONObject portable(JSONObject data, boolean importing) throws JSONException {
        if (!"gd-music".equals(data.optString("app")) || !"library".equals(data.optString("type"))
                || data.optInt("version") != 1) throw new JSONException("同步文件版本无效");
        var favorites = data.getJSONArray("favorites");
        var lists = data.getJSONArray("playlists");
        int total = favorites.length();
        if (lists.length() > 1000 || total > 50000) throw new JSONException("同步文件过大");
        var cleaned = new JSONArray();
        for (int i = 0; i < lists.length(); i++) {
            var list = lists.getJSONObject(i);
            var tracks = list.getJSONArray("tracks");
            total += tracks.length();
            if (total > 50000) throw new JSONException("同步文件过大");
            cleaned.put(new JSONObject().put("id", required(list, "id")).put("name", required(list, "name"))
                    .put("tracks", cleanRows(tracks, importing)));
        }
        return document(cleanRows(favorites, importing), cleaned);
    }

    static void validatePlaylists(JSONArray lists) throws JSONException {
        for (int i = 0; i < lists.length(); i++) {
            var list = lists.getJSONObject(i);
            required(list, "id");
            required(list, "name");
            var tracks = list.getJSONArray("tracks");
            for (int j = 0; j < tracks.length(); j++) track(tracks.getJSONObject(j));
        }
    }

    private static int addMissing(JSONArray base, JSONArray more) throws JSONException {
        var versions = new HashSet<String>();
        var ids = new LinkedHashMap<String, JSONObject>();
        int before = base.length();
        for (int i = 0; i < before; i++) {
            var t = track(base.getJSONObject(i));
            if ("local".equals(t.source().id)) continue;
            ids.put(t.source().id + ":" + t.id(), base.getJSONObject(i));
            versions.add(recording(t));
        }
        for (int i = 0; i < more.length(); i++) {
            var t = track(more.getJSONObject(i));
            String key = t.source().id + ":" + t.id();
            String version = recording(t);
            var existing = ids.get(key);
            if (existing != null) {
                // 安卓播放记录不一定含专辑名。回写时仅为同源同编号的曲目补全已有元数据。
                if (existing.optString("album").isEmpty()) existing.put("album", more.getJSONObject(i).optString("album"));
                continue;
            }
            if (versions.contains(version)) continue;
            ids.put(key, more.getJSONObject(i));
            versions.add(version);
            base.put(more.getJSONObject(i));
        }
        return base.length() - before;
    }

    static Change merge(JSONObject current, JSONObject incoming) throws JSONException {
        var data = portable(incoming, true);
        var result = new JSONObject(current.toString());
        int favorites = addMissing(result.getJSONArray("favorites"), data.getJSONArray("favorites"));
        int added = favorites;
        var lists = result.getJSONArray("playlists");
        var index = new LinkedHashMap<String, JSONObject>();
        for (int i = 0; i < lists.length(); i++) {
            var list = lists.getJSONObject(i);
            index.put(list.getString("id"), list);
        }
        int before = lists.length();
        var receive = data.getJSONArray("playlists");
        for (int i = 0; i < receive.length(); i++) {
            var list = receive.getJSONObject(i);
            String id = list.getString("id");
            var item = index.get(id);
            if (item == null) {
                item = new JSONObject().put("id", id).put("name", list.getString("name")).put("tracks", new JSONArray());
                index.put(id, item);
                lists.put(item);
            }
            added += addMissing(item.getJSONArray("tracks"), list.getJSONArray("tracks"));
        }
        return new Change(result, added, favorites, lists.length() - before);
    }
}
