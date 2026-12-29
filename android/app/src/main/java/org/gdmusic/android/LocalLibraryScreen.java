package org.gdmusic.android;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import org.json.JSONException;

final class LocalLibraryScreen {
    static final int SCAN = 413;
    static final int STORE = 414;
    private final MainActivity host;
    private final ExecutorService executor;

    LocalLibraryScreen(MainActivity host, ExecutorService executor) {
        this.host = host;
        this.executor = executor;
    }

    void settings(SettingsScreen screen) {
        screen.action("本地曲库", "从已导入的文件播放或添加到歌单", this::browse);
        screen.action("扫描音乐目录", "包含子文件夹，重复扫描更新索引，不复制原文件", () -> pick(SCAN));
        String folder = MusicSettings.text(host.getPreferences(0), "musicFolder", "");
        String label = folder.isEmpty() ? "应用默认目录" : Uri.parse(folder).getLastPathSegment();
        screen.action("音乐存储目录", label + " · 仅影响后续保存，原文件保留在原处",
                () -> host.showOptionSheet("音乐存储目录", new String[]{"选择文件夹", "恢复应用默认目录"},
                        null, -1, i -> {
                            if (i == 0) pick(STORE);
                            else {
                                host.getPreferences(0).edit().remove("musicFolder").apply();
                                host.notifyUser("已恢复默认目录");
                            }
                        }));
    }

    private void pick(int action) {
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;
        if (action == STORE) flags |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        try { host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(flags), action); }
        catch (android.content.ActivityNotFoundException error) { host.notifyUser("系统没有可用的目录选择器"); }
    }

    @FunctionalInterface private interface Job { void run() throws IOException, JSONException; }
    private void background(Job job) {
        executor.execute(() -> {
            try { job.run(); }
            catch (IOException error) { host.notifyUser(error.getMessage()); }
            catch (JSONException | IllegalArgumentException | SecurityException error) {
                host.notifyUser("文件夹权限或索引无效，请重新选择目录");
            }
        });
    }

    void result(int action, Uri tree) {
        if (!"content".equals(tree.getScheme()) || !DocumentsContract.isTreeUri(tree)) {
            host.notifyUser("请选择音乐文件夹");
            return;
        }
        background(() -> {
            int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION;
            if (action == STORE) flags |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
            host.getContentResolver().takePersistableUriPermission(tree, flags);
            if (action == STORE) {
                if (!host.getPreferences(0).edit().putString("musicFolder", tree.toString()).commit())
                    throw new IOException("保存目录设置失败");
                host.notifyUser("已设置新目录，已有音乐位置不变");
                host.runOnUiThread(() -> { if (!host.isDestroyed()) host.refreshFavorites(false); });
            } else {
                host.notifyUser("正在扫描本地音乐…");
                int count = LocalDocuments.scan(host, tree);
                host.notifyUser("目录中找到 " + count + " 首音乐");
                if (count != 0) display(LocalDocuments.list(host));
            }
        });
    }

    private void browse() {
        background(() -> display(LocalDocuments.list(host)));
    }

    private void display(List<MusicApi.Track> tracks) {
        String[] labels = new String[tracks.size() + 1];
        labels[0] = "＋ 扫描音乐目录";
        for (int i = 0; i < tracks.size(); i++) {
            var t = tracks.get(i);
            labels[i + 1] = t.title() + (t.artist().isEmpty() ? "" : " · " + t.artist());
        }
        host.runOnUiThread(() -> {
            if (host.isDestroyed() || host.isFinishing()) return;
            new AlertDialog.Builder(host).setTitle("本地音乐 · " + tracks.size() + " 首")
                    .setItems(labels, (dialog, position) -> {
                        if (position == 0) { pick(SCAN); return; }
                        var t = tracks.get(position - 1);
                        host.showOptionSheet(t.title(), new String[]{"从这里播放", "收藏或加入歌单", "移出曲库（保留文件）"},
                                null, -1, action -> {
                                    if (action == 0) host.playQueue(tracks, position - 1, false);
                                    else if (action == 1) host.showSongActions(t);
                                    else new AlertDialog.Builder(host).setTitle("从本地曲库移除？")
                                            .setMessage("已收藏或加入歌单的引用需重新扫描才可播放。保留原文件。")
                                            .setNegativeButton("取消", null)
                                            .setPositiveButton("移除", (d, i) -> background(() -> {
                                                LocalDocuments.forget(host, t.id());
                                                display(LocalDocuments.list(host));
                                            })).show();
                                });
                    }).show();
        });
    }
}
