package org.gdmusic.android;

import android.content.SharedPreferences;

/** 后台备份验证结束前，界面与播放服务先使用安全的默认值，不向原配置写入。 */
final class MusicSettings {
    private MusicSettings() {}

    static String text(SharedPreferences prefs, String key, String fallback) {
        try { return prefs.getString(key, fallback); }
        catch (ClassCastException invalid) { return fallback; }
    }

    static boolean flag(SharedPreferences prefs, String key, boolean fallback) {
        try { return prefs.getBoolean(key, fallback); }
        catch (ClassCastException invalid) { return fallback; }
    }

    static int fade(SharedPreferences prefs) {
        try {
            int value = prefs.getInt("fadeSeconds", 0);
            return value >= 0 && value <= 10 ? value : 0;
        } catch (ClassCastException invalid) { return 0; }
    }

    static long deadline(SharedPreferences prefs) {
        try { return prefs.getLong("sleepAt", 0); }
        catch (ClassCastException invalid) { return 0; }
    }
}
