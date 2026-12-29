package org.gdmusic.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/** 仅保存系统选择器授予的引用。播放和歌单只使用本机 ID。 */
final class LocalDocuments {
    private static SharedPreferences index(Context context) {
        return context.getSharedPreferences("local-documents", Context.MODE_PRIVATE);
    }

    private static Uri checked(String id, JSONObject data) throws JSONException {
        Uri uri = Uri.parse(data.getString("uri"));
        if (!"content".equals(uri.getScheme()) || !DocumentsContract.isTreeUri(uri)) throw new JSONException("授权无效");
        var track = LocalTracks.fromDocument(uri.getAuthority(), DocumentsContract.getDocumentId(uri), data.getString("name"));
        if (track == null || !track.id().equals(id)) throw new JSONException("本地索引无效");
        return uri;
    }

    static Uri resolve(Context context, String id) throws IOException {
        try {
            return checked(id, new JSONObject(index(context).getString(id, "{}")));
        } catch (JSONException | IllegalArgumentException error) {
            throw new IOException("本地文件不可用，请重新扫描音乐目录", error);
        }
    }

    static List<MusicApi.Track> list(Context context) throws JSONException {
        List<MusicApi.Track> tracks = new ArrayList<>();
        for (var entry : index(context).getAll().entrySet()) {
            var data = new JSONObject((String) entry.getValue());
            var uri = checked(entry.getKey(), data);
            tracks.add(LocalTracks.fromDocument(uri.getAuthority(), DocumentsContract.getDocumentId(uri), data.getString("name")));
        }
        tracks.sort(Comparator.comparing(MusicApi.Track::title, java.text.Collator.getInstance()));
        return tracks;
    }

    static void forget(Context context, String id) throws IOException {
        if (!index(context).edit().remove(id).commit()) throw new IOException("未能更新音乐索引");
    }

    static int scan(Context context, Uri tree) throws IOException, JSONException {
        String root = DocumentsContract.getTreeDocumentId(tree);
        var pending = new ArrayDeque<String>();
        pending.add(root);
        var seen = new HashSet<String>();
        var songs = new LinkedHashMap<String, String>();
        String[] fields = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE};
        while (!pending.isEmpty()) {
            String folder = pending.removeFirst();
            if (!seen.add(folder)) continue;
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder);
            try (var cursor = context.getContentResolver().query(children, fields, null, null, null)) {
                if (cursor == null) throw new IOException("目录暂时不可用");
                while (cursor.moveToNext()) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("扫描已取消");
                    if (songs.size() + seen.size() + pending.size() >= 20000)
                        throw new IOException("目录过大，请选择子目录");
                    String id = cursor.getString(0);
                    if (Document.MIME_TYPE_DIR.equals(cursor.getString(2))) {
                        if (id != null) pending.add(id);
                        continue;
                    }
                    if (!cursor.isNull(3) && cursor.getLong(3) == 0) continue;
                    String name = cursor.getString(1);
                    var t = LocalTracks.fromDocument(tree.getAuthority(), id, name);
                    if (t == null) continue;
                    var uri = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                    songs.put(t.id(), new JSONObject().put("uri", uri.toString()).put("name", name).toString());
                }
            }
        }
        // 整次扫描成功后才提交，权限中断不清空上次索引。
        var prefs = index(context);
        var editor = prefs.edit();
        for (var entry : prefs.getAll().entrySet()) {
            Uri uri = Uri.parse(new JSONObject((String) entry.getValue()).getString("uri"));
            if (tree.getAuthority().equals(uri.getAuthority()) && root.equals(DocumentsContract.getTreeDocumentId(uri))
                    && !songs.containsKey(entry.getKey())) editor.remove(entry.getKey());
        }
        songs.forEach(editor::putString);
        if (!editor.commit()) throw new IOException("无法保存本地音乐索引");
        return songs.size();
    }
}
