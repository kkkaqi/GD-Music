package org.gdmusic.android;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.util.function.Consumer;

final class SettingsScreen {
    private final Activity host;
    private final Dialog dialog;
    private final LinearLayout body;

    SettingsScreen(Activity host) {
        this.host = host;
        dialog = new Dialog(host, R.style.AppTheme);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        var scroll = new ScrollView(host);
        body = column();
        body.setPadding(dp(20), dp(12), dp(20), dp(32));
        scroll.addView(body);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        dialog.setContentView(scroll);
        var header = new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(text("设置", 24, R.color.primary_text, true), new LinearLayout.LayoutParams(0, -2, 1));
        var close = text("完成", 16, R.color.accent_light, true);
        close.setGravity(Gravity.CENTER);
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close, dp(64), dp(48));
        body.addView(header);
    }

    void show() {
        dialog.show();
        dialog.getWindow().setLayout(-1, -1);
    }

    void section(String label) {
        TextView title = text(label, 14, R.color.accent_light, true);
        title.setPadding(dp(4), dp(22), 0, dp(6));
        body.addView(title);
    }

    void action(String name, String detail, Runnable action) {
        var row = row(name, detail);
        row.addView(text("›", 24, R.color.secondary_text, false));
        row.setOnClickListener(v -> { dialog.dismiss(); action.run(); });
    }

    void toggle(String name, String detail, boolean checked, Consumer<Boolean> changed) {
        var row = row(name, detail);
        Switch toggle = new Switch(host);
        toggle.setChecked(checked);
        toggle.setContentDescription(name);
        toggle.setOnCheckedChangeListener((v, value) -> changed.accept(value));
        row.addView(toggle);
        row.setOnClickListener(v -> toggle.toggle());
    }

    private LinearLayout row(String name, String detail) {
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(host.getColor(R.color.panel_background));
        background.setCornerRadius(dp(14));
        row.setBackground(background);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        var content = column();
        content.setPadding(0, 0, dp(12), 0);
        content.addView(text(name, 16, R.color.primary_text, false));
        if (!detail.isEmpty()) {
            TextView subtitle = text(detail, 13, R.color.secondary_text, false);
            subtitle.setPadding(0, dp(4), 0, 0);
            content.addView(subtitle);
        }
        row.addView(content, new LinearLayout.LayoutParams(0, -2, 1));
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(6);
        body.addView(row, params);
        return row;
    }

    private TextView text(String value, float size, int color, boolean bold) {
        var text = new TextView(host);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(host.getColor(color));
        if (bold) text.setTypeface(Typeface.DEFAULT_BOLD);
        return text;
    }

    private LinearLayout column() {
        var column = new LinearLayout(host);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private int dp(int n) { return Math.round(host.getResources().getDisplayMetrics().density * n); }
}
