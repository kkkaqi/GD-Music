package org.gdmusic.android;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.EditText;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class LibraryTools {
    static final int EXPORT = 411;
    static final int SYNC = 412;
    private final MainActivity host;
    private final SharedPreferences prefs;
    private final ExecutorService executor;
    private final LibraryBackups backups;

    LibraryTools(MainActivity host, ExecutorService executor, LibraryBackups backups) {
        this.host = host;
        this.prefs = host.getPreferences(0);
        this.executor = executor;
        this.backups = backups;
    }

    void settings(SettingsScreen screen) {
        screen.action("我的歌单", "管理歌单，长按歌曲可以添加到歌单", () -> lists(null));
        screen.action("创建同步文件", "仅导出在线收藏和歌单，不包含音频与本机路径", () -> pick(true));
        screen.action("选择文件同步", "合并另一端的歌单，确认后可回写同一个文件", () -> pick(false));
        screen.action("重复歌曲检测", "分别检查收藏、每张歌单和本地音乐，不自动删除", this::duplicates);
    }

    private void pick(boolean export) {
        Intent intent = new Intent(export ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(export ? "application/json" : "*/*");
        if (export) intent.putExtra(Intent.EXTRA_TITLE, "GD-Music-Library.json");
        else intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"});
        try { host.startActivityForResult(intent, export ? EXPORT : SYNC); }
        catch (android.content.ActivityNotFoundException error) { host.notifyUser("系统没有可用的文件选择器"); }
    }

    @FunctionalInterface private interface Job { void run() throws IOException, JSONException; }
    private void background(Job job) {
        executor.execute(() -> {
            try { job.run(); }
            catch (JSONException error) { host.notifyUser("歌单数据无效，请选择 GD Music 同步文件"); }
            catch (IOException | SecurityException error) { host.notifyUser("文件操作失败，请检查文件权限、大小或是否已被修改"); }
        });
    }

    private void ui(Runnable action) {
        host.runOnUiThread(() -> { if (!host.isDestroyed() && !host.isFinishing()) action.run(); });
    }

    private JSONArray playlists() throws JSONException {
        Object value = prefs.getAll().get("playlists");
        if (value == null) return new JSONArray();
        if (!(value instanceof String text)) throw new JSONException("歌单数据异常");
        return new JSONArray(text);
    }

    private JSONObject current() throws JSONException {
        JSONArray liked = new JSONArray();
        for (var entry : FavoriteLibrary.list(host)) liked.put(LibrarySync.row(entry));
        return LibrarySync.document(liked, playlists());
    }

    private String read(Uri uri) throws IOException {
        try (var input = host.getContentResolver().openInputStream(uri);
             var data = new ByteArrayOutputStream()) {
            if (input == null) throw new IOException("读取文件失败");
            byte[] buf = new byte[8192];
            int n;
            while ((n = input.read(buf)) != -1) {
                if (data.size() + n > LibrarySync.MAX_BYTES) throw new IOException("文件过大");
                data.write(buf, 0, n);
            }
            return data.toString("UTF-8").replaceFirst("^\uFEFF", "");
        }
    }

    private void write(Uri uri, JSONObject data) throws IOException, JSONException {
        byte[] bytes = LibrarySync.portable(data, false).toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > LibrarySync.MAX_BYTES) throw new IOException("文件过大");
        try (var out = host.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("写入文件失败");
            out.write(bytes);
        }
    }

    void document(int request, Uri uri) {
        if (!"content".equals(uri.getScheme())) { host.notifyUser("请从系统文件选择器打开"); return; }
        background(() -> {
            JSONObject original = current();
            if (request == EXPORT) {
                write(uri, original);
                host.notifyUser("同步文件已创建");
                return;
            }
            String raw = read(uri);
            var change = LibrarySync.merge(original, new JSONObject(raw));
            String summary = "新增 " + change.newFavorites() + " 首收藏、" + change.newLists() + " 张歌单、"
                    + (change.added() - change.newFavorites()) + " 条歌单曲目。原有歌曲会保留，新增收藏沿用本机下载设置。";
            ui(() -> new AlertDialog.Builder(host).setTitle("合并歌单").setMessage(summary)
                    .setNegativeButton("取消", null)
                    .setNeutralButton("仅导入", (d, i) -> commit(uri, raw, original, change, false))
                    .setPositiveButton("合并并回写", (d, i) -> commit(uri, raw, original, change, true)).show());
        });
    }

    private void commit(Uri uri, String raw, JSONObject original, LibrarySync.Change change, boolean update) {
        background(() -> {
            if (!raw.equals(read(uri)) || !original.toString().equals(current().toString())) {
                host.notifyUser("资料已变更，请重新同步");
                return;
            }
            backups.merge(change);
            ui(() -> host.refreshFavorites(true));
            if (update) {
                try { write(uri, change.data()); }
                catch (IOException | SecurityException error) {
                    host.notifyUser("本机已合并，回写失败，请重新创建同步文件");
                    return;
                }
            }
            host.notifyUser(update ? "歌单已合并，同步文件已更新" : "已合并到本机");
        });
    }

    private void duplicates() {
        background(() -> {
            var data = current();
            List<String> labels = new ArrayList<>();
            List<String> subtitles = new ArrayList<>();
            JSONArray sets = data.getJSONArray("playlists");
            sets.put(new JSONObject().put("name", "我的喜欢").put("tracks", data.getJSONArray("favorites")));
            JSONArray local = new JSONArray();
            for (var track : LocalDocuments.list(host)) local.put(LibrarySync.row(track));
            sets.put(new JSONObject().put("name", "本地音乐").put("tracks", local));
            for (int i = 0; i < sets.length(); i++) {
                var list = sets.getJSONObject(i);
                for (var group : LibrarySync.duplicates(list.getJSONArray("tracks"))) {
                    labels.add(group.get(0).title() + " · " + group.size() + " 首");
                    List<String> platforms = new ArrayList<>();
                    for (var t : group) platforms.add(t.source().label);
                    subtitles.add(list.getString("name") + " · " + String.join(" / ", platforms));
                }
            }
            if (labels.isEmpty()) host.notifyUser("没有发现重复歌曲");
            else ui(() -> host.showOptionSheet("可能重复的歌曲", labels.toArray(new String[0]),
                    subtitles.toArray(new String[0]), -1, i -> host.notifyUser(subtitles.get(i))));
        });
    }

    void lists(MusicApi.Track add) {
        background(() -> {
            var lists = playlists();
            String[] labels = new String[lists.length() + 1];
            labels[0] = "＋ 新建歌单";
            for (int i = 0; i < lists.length(); i++) {
                JSONObject list = lists.getJSONObject(i);
                labels[i + 1] = list.getString("name") + " · " + list.getJSONArray("tracks").length() + " 首";
            }
            ui(() -> host.showOptionSheet(add == null ? "我的歌单" : "加入歌单", labels, null, -1, i -> {
                if (i == 0) name(null, add);
                else {
                    var id = lists.optJSONObject(i - 1).optString("id");
                    if (add != null) edit(id, null, add, false);
                    else open(id);
                }
            }));
        });
    }

    private void name(String id, MusicApi.Track add) {
        EditText field = new EditText(host);
        field.setSingleLine();
        field.setHint("歌单名称");
        new AlertDialog.Builder(host).setTitle(id == null ? "新建歌单" : "重命名").setView(field)
                .setNegativeButton("取消", null).setPositiveButton("保存", (d, i) -> {
                    String name = field.getText().toString().trim();
                    if (name.isEmpty() || name.length() > 128) host.notifyUser("请输入 1 到 128 个字符");
                    else edit(id, name, add, false);
                }).show();
    }

    private void edit(String id, String name, MusicApi.Track add, boolean remove) {
        background(() -> {
            var lists = playlists();
            JSONObject item = null;
            if (id == null) {
                item = new JSONObject().put("id", "android-" + UUID.randomUUID()).put("tracks", new JSONArray());
                lists.put(item);
            } else for (int i = 0; i < lists.length(); i++) {
                if (id.equals(lists.getJSONObject(i).getString("id"))) {
                    item = lists.getJSONObject(i);
                    if (remove && add == null) lists.remove(i);
                    break;
                }
            }
            if (item == null) { host.notifyUser("歌单已被修改"); return; }
            if (name != null) item.put("name", name);
            if (add != null) {
                JSONArray rows = item.getJSONArray("tracks");
                int match = -1;
                for (int i = 0; i < rows.length(); i++) {
                    var existing = LibrarySync.track(rows.getJSONObject(i));
                    if (existing.source() == add.source() && existing.id().equals(add.id())) { match = i; break; }
                }
                if (remove) { if (match >= 0) rows.remove(match); }
                else if (match < 0) rows.put(LibrarySync.row(add));
                else { host.notifyUser("歌单已有这首歌"); return; }
            }
            if (!prefs.edit().putString("playlists", lists.toString()).commit()) throw new IOException();
            host.notifyUser(remove ? "已移除，音频文件保留" : "歌单已保存");
        });
    }

    private void open(String id) {
        background(() -> {
            var lists = playlists();
            for (int i = 0; i < lists.length(); i++) {
                var item = lists.getJSONObject(i);
                if (!id.equals(item.getString("id"))) continue;
                var rows = item.getJSONArray("tracks");
                List<MusicApi.Track> tracks = new ArrayList<>();
                String[] titles = new String[rows.length() + 2];
                titles[0] = "重命名";
                titles[1] = "删除歌单";
                for (int j = 0; j < rows.length(); j++) {
                    var t = LibrarySync.track(rows.getJSONObject(j));
                    tracks.add(t);
                    titles[j + 2] = t.title() + " · " + t.artist();
                }
                ui(() -> host.showOptionSheet(item.optString("name"), titles, null, -1, index -> {
                    if (index == 0) name(id, null);
                    else if (index == 1) new AlertDialog.Builder(host).setTitle("删除此歌单？")
                            .setMessage("保留收藏和本地文件。").setNegativeButton("取消", null)
                            .setPositiveButton("删除", (d, n) -> edit(id, null, null, true)).show();
                    else host.showOptionSheet(tracks.get(index - 2).title(), new String[]{"从此处播放", "从歌单移除"},
                            null, -1, action -> {
                                if (action == 0) host.playQueue(tracks, index - 2, false);
                                else edit(id, null, tracks.get(index - 2), true);
                            });
                }));
                return;
            }
        });
    }
}
