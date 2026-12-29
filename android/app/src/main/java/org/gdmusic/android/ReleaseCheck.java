package org.gdmusic.android;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.Executors;
import org.json.JSONException;
import org.json.JSONObject;

final class ReleaseCheck {
    private static final String REPO = "kkkaqi/GD-Music";
    record Release(String latest, String url, boolean available) {}

    private final MainActivity host;
    private final SharedPreferences prefs;
    private final SharedPreferences cache;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable automatic = () -> check(false);
    private boolean busy;
    private boolean visible;
    private final String current;

    ReleaseCheck(MainActivity host) {
        this.host = host;
        prefs = host.getPreferences(0);
        cache = host.getSharedPreferences("release-check", 0);
        try {
            current = host.getPackageManager().getPackageInfo(host.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException missing) {
            throw new IllegalStateException(missing);
        }
    }

    static boolean due(long last, long now) {
        return last == 0 || now < last || now - last >= 86_400_000L;
    }

    static Release parse(String current, String json) throws JSONException {
        var data = new JSONObject(json);
        String tag = data.getString("tag_name");
        String pattern = "v?\\d{1,8}\\.\\d{1,8}\\.\\d{1,8}";
        if (data.optBoolean("draft") || data.optBoolean("prerelease")
                || !tag.matches(pattern) || !current.matches(pattern)) throw new JSONException("无效正式版本号");
        String latest = tag.replaceFirst("^v", "");
        String[] a = latest.split("\\.");
        String[] b = current.replaceFirst("^v", "").split("\\.");
        int comparison = 0;
        for (int i = 0; i < 3 && comparison == 0; i++)
            comparison = Integer.compare(Integer.parseInt(a[i]), Integer.parseInt(b[i]));
        return new Release(latest, "https://github.com/" + REPO + "/releases/tag/" + tag, comparison > 0);
    }

    void start() {
        visible = true;
        if (MusicSettings.flag(prefs, "autoUpdate", true)) main.postDelayed(automatic, 15000);
    }

    void stop() {
        visible = false;
        main.removeCallbacks(automatic);
    }

    void close() {
        stop();
        worker.shutdownNow();
    }

    void settings(SettingsScreen screen) {
        screen.section("版本更新");
        screen.toggle("自动检查更新", "每天最多查询一次 GitHub 正式版，仅提醒", MusicSettings.flag(prefs, "autoUpdate", true),
                enabled -> prefs.edit().putBoolean("autoUpdate", enabled).apply());
        screen.action("检查更新", "当前版本 " + current, () -> check(true));
    }

    private void check(boolean manual) {
        long now = System.currentTimeMillis();
        if (!manual && (!MusicSettings.flag(prefs, "autoUpdate", true) || !due(cache.getLong("last", 0), now))) return;
        if (busy) { if (manual) host.notifyUser("正在检查更新…"); return; }
        busy = true;
        cache.edit().putLong("last", now).apply();
        if (manual) host.notifyUser("正在检查更新…");
        worker.execute(() -> {
            try {
                Release release = fetch();
                main.post(() -> {
                    busy = false;
                    if (!visible || host.isDestroyed() || host.isFinishing()) return;
                    if (release.available()) {
                        if (manual) show(release);
                        else if (MusicSettings.flag(prefs, "autoUpdate", true))
                            host.notifyUser("发现新版本 " + release.latest() + "，可在设置中查看");
                    } else if (manual) host.notifyUser("当前已是最新正式版");
                });
            } catch (IOException | JSONException error) {
                main.post(() -> {
                    busy = false;
                    if (manual && visible) host.notifyUser("检查更新失败，请稍后重试");
                });
            }
        });
    }

    private Release fetch() throws IOException, JSONException {
        var connection = (HttpURLConnection) new URL("https://api.github.com/repos/" + REPO + "/releases/latest").openConnection();
        try {
            connection.setConnectTimeout(6000);
            connection.setReadTimeout(8000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "GD-Music-Android");
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            if (connection.getResponseCode() != 200) throw new IOException("未能查询版本");
            try (var in = connection.getInputStream(); var buffer = new ByteArrayOutputStream()) {
                byte[] bytes = new byte[8192];
                int n;
                while ((n = in.read(bytes)) != -1) {
                    if (buffer.size() + n > 1048576 || Thread.currentThread().isInterrupted()) throw new IOException();
                    buffer.write(bytes, 0, n);
                }
                return parse(current, buffer.toString("UTF-8"));
            }
        } finally {
            connection.disconnect();
        }
    }

    private void show(Release release) {
        new AlertDialog.Builder(host).setTitle("发现新版 " + release.latest())
                .setMessage("当前版本 " + current + "，可前往 GitHub 查看新版。")
                .setNegativeButton("稍后", null).setPositiveButton("查看新版", (dialog, index) -> {
                    try { host.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(release.url()))); }
                    catch (ActivityNotFoundException error) { host.notifyUser("未找到浏览器"); }
                }).show();
    }
}
