package org.gdmusic.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;
import android.webkit.MimeTypeMap;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/** 将新生成的完整文件放入用户指定的文档目录。目录变更不迁移历史文件。 */
final class StoredAudio {
    private static final String TAG = "GDMusicFiles";
    private static SharedPreferences index(Context context) {
        return context.getSharedPreferences("stored-audio", Context.MODE_PRIVATE);
    }

    static String copy(InputStream input, OutputStream output) throws IOException {
        if (input == null) throw new IOException("文件打开失败");
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        byte[] data = new byte[65536];
        long total = 0;
        int n;
        while ((n = input.read(data)) >= 0) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("已取消写入");
            if (output != null) output.write(data, 0, n);
            digest.update(data, 0, n);
            total += n;
        }
        if (total == 0) throw new IOException("文件为空");
        return Base64.getEncoder().encodeToString(digest.digest());
    }

    static boolean recorded(Context context, String key, Quality quality) {
        return index(context).contains(key + "-" + quality.code);
    }

    // 同一首歌降档保存或再次收藏时沿用原文件。自定义目录离线时也保留原索引。
    static Quality existing(Context context, String key, Quality preferred) {
        return FavoriteQuality.existing(preferred, quality -> recorded(context, key, quality)
                || AudioFiles.lookup(context, key, quality).length() > 0);
    }

    static Quality readable(Context context, String key, Quality preferred) {
        return FavoriteQuality.existing(preferred, quality -> find(context, key, quality) != null);
    }

    private static Uri document(Context context, String id) {
        String value = index(context).getString(id, "");
        if (value.isEmpty()) return null;
        var uri = Uri.parse(value);
        return "content".equals(uri.getScheme()) && DocumentsContract.isTreeUri(uri) ? uri : null;
    }

    static Uri find(Context context, String key, Quality quality) {
        File local = AudioFiles.lookup(context, key, quality);
        if (local.length() > 0) return Uri.fromFile(local);
        var uri = document(context, key + "-" + quality.code);
        if (uri == null) return null;
        try (var fd = context.getContentResolver().openAssetFileDescriptor(uri, "r")) {
            if (fd != null && fd.getLength() != 0) return uri;
        } catch (IOException | SecurityException | IllegalArgumentException error) {
            Log.w(TAG, "自定义目录暂不可访问");
        }
        return null;
    }

    static void place(Context context, String key, Quality quality, FavoriteLibrary.Entry favorite) {
        String folder = MusicSettings.text(context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE), "musicFolder", "");
        if (folder.isEmpty() || recorded(context, key, quality)) return;
        String id = key + "-" + quality.code;
        var resolver = context.getContentResolver();
        Uri created = null;
        boolean committed = false;
        try {
            File original = AudioFiles.lookup(context, key, quality);
            if (original.length() <= 0) return;
            Uri tree = Uri.parse(folder);
            if (!"content".equals(tree.getScheme()) || !DocumentsContract.isTreeUri(tree)) throw new IOException("目录无效");
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(AudioFiles.extension(original));
            created = DocumentsContract.createDocument(resolver, parent,
                    mime == null ? "application/octet-stream" : mime, original.getName());
            if (created == null || !DocumentsContract.isTreeUri(created)) throw new IOException("无法创建音频文件");
            String hash;
            try (var in = Files.newInputStream(original.toPath()); var out = resolver.openOutputStream(created, "w")) {
                if (out == null) throw new IOException("无法写入目录");
                hash = copy(in, out);
            }
            try (var check = resolver.openInputStream(created)) {
                if (!copy(check, null).equals(hash)) throw new IOException("文件校验失败");
            }
            synchronized (AudioFiles.class) {
                var liked = FavoriteLibrary.get(context, key);
                if (!favorite.equals(liked) || !original.isFile() || recorded(context, key, quality)) return;
                committed = index(context).edit().putString(id, created.toString()).putString("hash-" + id, hash).commit();
                if (!committed) throw new IOException("未保存音乐索引");
                // 目录外的文件不占用内部文件名，否则日后同名歌曲可能被误认。
                var names = context.getSharedPreferences("audio-files", Context.MODE_PRIVATE);
                if (!names.edit().remove(id).commit()) throw new IOException("未能更新目录索引");
                Files.deleteIfExists(original.toPath());
            }
        } catch (IOException | RuntimeException error) {
            Log.w(TAG, "未能完成目录整理，保留已保存的音频");
            new android.os.Handler(context.getMainLooper()).post(() -> android.widget.Toast.makeText(context,
                    "自定义目录写入失败，已保留应用内文件，请检查目录权限", android.widget.Toast.LENGTH_LONG).show());
        } finally {
            if (!committed && created != null) {
                try { DocumentsContract.deleteDocument(resolver, created); }
                catch (IOException | RuntimeException cleanup) { Log.w(TAG, "未完成的副本未能移除"); }
            }
        }
    }

    // 仅删除 GD 创建且内容未被替换的文档。导入文件使用独立的只读索引。
    static boolean remove(Context context, String key) {
        boolean success = true;
        var resolver = context.getContentResolver();
        var prefs = index(context);
        for (Quality q : Quality.values()) {
            String id = key + "-" + q.code;
            Uri uri = document(context, id);
            if (uri == null) continue;
            try {
                try (var in = resolver.openInputStream(uri)) {
                    if (!copy(in, null).equals(prefs.getString("hash-" + id, ""))) {
                        success = false;
                        continue;
                    }
                }
                if (FavoriteLibrary.get(context, key) != null) return success;
                if (DocumentsContract.deleteDocument(resolver, uri))
                    prefs.edit().remove(id).remove("hash-" + id).apply();
                else success = false;
            } catch (IOException | RuntimeException error) {
                success = false;
                Log.w(TAG, "未删除无法验证的文件");
            }
        }
        return success;
    }
}
