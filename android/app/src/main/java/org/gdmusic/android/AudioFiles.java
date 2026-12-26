package org.gdmusic.android;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

final class AudioFiles {
    private static String clean(String text, int maxChars) {
        String safe = text.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        if (safe.length() > maxChars) {
            int end = Character.isHighSurrogate(safe.charAt(maxChars - 1)) ? maxChars - 1 : maxChars;
            safe = safe.substring(0, end);
        }
        return safe.replaceAll("[ .]+$", "");
    }

    static String baseName(MusicApi.Track track) {
        String title = clean(track.title(), 48);
        String artist = clean(track.artist().replace(" / ", "、"), 28);
        if (title.isEmpty()) title = "未知歌曲";
        return artist.isEmpty() ? title : title + " - " + artist;
    }

    static String extension(File file) throws IOException {
        byte[] bytes = new byte[12];
        try (var in = new FileInputStream(file)) {
            if (in.read(bytes) < 4) return "audio";
        }
        String header = new String(bytes, StandardCharsets.ISO_8859_1);
        if (header.startsWith("fLaC")) return "flac";
        if (header.startsWith("OggS")) return "ogg";
        if (header.startsWith("RIFF")) return "wav";
        if (header.startsWith("MAC ")) return "ape";
        if (header.startsWith("ftyp", 4)) return "m4a";
        if (header.startsWith("\u001a\u0045\u00df\u00a3")) return "webm";
        if (header.startsWith("ID3")) return "mp3";
        if ((bytes[0] & 255) == 255 && (bytes[1] & 224) == 224) {
            return (bytes[1] & 6) == 0 ? "aac" : "mp3";
        }
        return "audio";
    }

    private static File directory(Context context) {
        return new File(context.getFilesDir(), "liked-audio");
    }

    static File lookup(Context context, String key, Quality quality) {
        String id = key + "-" + quality.code;
        String name = context.getSharedPreferences("audio-files", Context.MODE_PRIVATE).getString(id, "");
        if (!name.isEmpty() && name.equals(new File(name).getName())) {
            File named = new File(directory(context), name);
            if (named.isFile() && named.length() > 0) return named;
        }
        return new File(directory(context), id + ".audio");
    }

    static synchronized boolean remove(Context context, String key) {
        var index = context.getSharedPreferences("audio-files", Context.MODE_PRIVATE);
        var editor = index.edit();
        boolean success = true;
        for (Quality quality : Quality.values()) {
            String id = key + "-" + quality.code;
            try {
                removeFiles(directory(context), id, index.getString(id, ""));
                editor.remove(id);
            } catch (IOException | SecurityException error) {
                success = false;
                android.util.Log.w("GDMusicDownload", "删除本地音频失败", error);
            }
        }
        editor.apply();
        return success;
    }

    static void removeFiles(File dir, String id, String name) throws IOException {
        if (!name.isEmpty()) {
            if (!name.equals(new File(name).getName()) ||
                    !name.matches(".+\\.(mp3|flac|ogg|wav|ape|m4a|webm|aac|audio)")) {
                throw new IOException("音频索引无效");
            }
            Files.deleteIfExists(new File(dir, name).toPath());
        }
        Files.deleteIfExists(new File(dir, id + ".audio").toPath());
    }

    // 先持久化索引。若进程在移动前退出，lookup 仍能找到原文件。
    static synchronized void organize(Context context, String key, Quality quality, MusicApi.Track track) {
        String id = key + "-" + quality.code;
        File original = new File(directory(context), id + ".audio");
        if (!original.isFile() || original.length() == 0 || !lookup(context, key, quality).equals(original)) return;
        try {
            String base = baseName(track);
            String suffix = "." + extension(original);
            File target = new File(directory(context), base + suffix);
            for (int n = 2; target.exists(); n++) {
                target = new File(directory(context), base + " (" + n + ")" + suffix);
            }
            boolean saved = context.getSharedPreferences("audio-files", Context.MODE_PRIVATE)
                    .edit().putString(id, target.getName()).commit();
            if (saved) Files.move(original.toPath(), target.toPath());
        } catch (IOException error) {
            android.util.Log.w("GDMusicDownload", "保留原音频文件名", error);
        }
    }
}
