package org.gdmusic.android;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.text.DateFormat;
import java.util.Date;

final class PlaybackOptionsScreen {
    private final MainActivity host;
    private final SharedPreferences prefs;

    PlaybackOptionsScreen(MainActivity host) {
        this.host = host;
        this.prefs = host.getPreferences(0);
    }

    void settings(SettingsScreen screen) {
        long at = MusicSettings.deadline(prefs);
        String info = at > System.currentTimeMillis() ? time(at) + " 暂停播放" : "未开启";
        screen.action("定时暂停", info + " · 保留播放进度", this::timer);
        screen.toggle("无缝播放", "提前缓冲下一首，实际衔接取决于网络和格式", MusicSettings.flag(prefs, "gapless", false),
                enabled -> prefs.edit().putBoolean("gapless", enabled).apply());
        int fade = MusicSettings.fade(prefs);
        screen.action("淡入淡出", fade == 0 ? "关闭" : fade + " 秒", () -> {
            String[] labels = new String[11];
            labels[0] = "关闭";
            for (int i = 1; i <= 10; i++) labels[i] = i + " 秒";
            host.showOptionSheet("淡入淡出", labels, null, fade, value -> {
                prefs.edit().putInt("fadeSeconds", value).apply();
                host.notifyUser(value == 0 ? "已关闭淡入淡出" : "淡入淡出 " + value + " 秒");
            });
        });
        screen.action("均衡器", "五段均衡 · 原声、人声、低音、明亮和自定义", this::equalizer);
    }

    private String time(long value) {
        return DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(value));
    }

    private void timer() {
        String[] labels = {"取消计时", "15 分钟", "30 分钟", "45 分钟", "60 分钟", "90 分钟", "自定义…"};
        int[] durations = {0, 15, 30, 45, 60, 90};
        host.showOptionSheet("定时暂停", labels, null, -1, i -> {
            if (i < durations.length) { schedule(durations[i]); return; }
            var field = new EditText(host);
            field.setHint("1 到 720 分钟");
            field.setInputType(InputType.TYPE_CLASS_NUMBER);
            new AlertDialog.Builder(host).setTitle("定时暂停").setView(field).setNegativeButton("取消", null)
                    .setPositiveButton("开始计时", (d, n) -> {
                        String raw = field.getText().toString();
                        if (!raw.matches("[0-9]{1,3}") || Integer.parseInt(raw) < 1 || Integer.parseInt(raw) > 720)
                            host.notifyUser("请输入 1 到 720 之间的整数分钟");
                        else schedule(Integer.parseInt(raw));
                    }).show();
        });
    }

    private void schedule(int minutes) {
        long at = minutes == 0 ? 0 : System.currentTimeMillis() + minutes * 60000L;
        prefs.edit().putLong("sleepAt", at).apply();
        host.notifyUser(at == 0 ? "计时已取消" : "将在 " + time(at) + " 暂停播放");
    }

    private void equalizer() {
        String[] values = {PlaybackOptions.NEUTRAL, "-2,-1,3,2,0", "5,3,0,-1,0", "-1,0,1,3,4"};
        String[] labels = {"原声", "人声", "低音", "明亮", "自定义…"};
        var selected = MusicSettings.text(prefs, "equalizer", PlaybackOptions.NEUTRAL);
        int active = 4;
        for (int i = 0; i < values.length; i++) if (selected.equals(values[i])) active = i;
        host.showOptionSheet("均衡器", labels, null, active, index -> {
            if (index == 4) { adjust(selected); return; }
            prefs.edit().putString("equalizer", values[index]).apply();
            host.notifyUser("已切换到" + labels[index]);
        });
    }

    private void adjust(String original) {
        int[] values = PlaybackOptions.bands(original);
        var scroll = new ScrollView(host);
        var body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(host.getResources().getDisplayMetrics().density * 20);
        body.setPadding(pad, pad, pad, 0);
        scroll.addView(body);
        for (int i = 0; i < values.length; i++) {
            final int index = i;
            var label = new TextView(host);
            var slider = new SeekBar(host);
            slider.setMax(20);
            slider.setProgress(values[i] + 10);
            int frequency = PlaybackOptions.FREQUENCIES[i];
            label.setText(host.getString(R.string.eq_frequency_gain, frequency, values[i]));
            slider.setContentDescription(label.getText());
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int value, boolean user) {
                    values[index] = value - 10;
                    label.setText(host.getString(R.string.eq_frequency_gain, frequency, values[index]));
                    bar.setContentDescription(label.getText());
                    prefs.edit().putString("equalizer", PlaybackOptions.encode(values)).apply();
                }
                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {}
            });
            body.addView(label);
            body.addView(slider, -1, pad * 2);
        }
        new AlertDialog.Builder(host).setTitle("五段均衡器").setView(scroll)
                .setNegativeButton("取消", (d, i) -> prefs.edit().putString("equalizer", original).apply())
                .setOnCancelListener(d -> prefs.edit().putString("equalizer", original).apply())
                .setPositiveButton("完成", null).show();
    }
}
