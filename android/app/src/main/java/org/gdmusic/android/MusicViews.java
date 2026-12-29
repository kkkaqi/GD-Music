package org.gdmusic.android;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.text.TextUtils;

final class MusicViews {
    static void setTextIfChanged(TextView view, String text) {
        if (!TextUtils.equals(text, view.getText())) view.setText(text);
    }

    final MainActivity host;
    final int pageColor;
    final int panelColor;
    final int controlColor;
    final int primaryText;
    final int secondaryText;
    final int accentPrimary;
    final int accentSecondary;
    final int accentLight;
    final int accentSoft;
    final int heartActive;
    final int borderSubtle;
    final int borderAccent;

    MusicViews(MainActivity host) {
        this.host = host;
        pageColor = host.getColor(R.color.page_background);
        panelColor = host.getColor(R.color.panel_background);
        controlColor = host.getColor(R.color.control_background);
        primaryText = host.getColor(R.color.primary_text);
        secondaryText = host.getColor(R.color.secondary_text);
        accentPrimary = host.getColor(R.color.accent_primary);
        accentSecondary = host.getColor(R.color.accent_secondary);
        accentLight = host.getColor(R.color.accent_light);
        accentSoft = host.getColor(R.color.accent_soft);
        heartActive = host.getColor(R.color.heart_active);
        borderSubtle = host.getColor(R.color.border_subtle);
        borderAccent = host.getColor(R.color.border_accent);
    }

    Button textButton(String text, float size) {
        Button button = new Button(host);
        button.setText(text);
        button.setTextSize(size);
        button.setTextColor(primaryText);
        button.setAllCaps(false);
        button.setSingleLine(true);
        button.setPadding(0, 0, 0, 0);
        button.setBackground(touchSurface(10));
        return button;
    }

    Button navigationButton(String text, int icon) {
        Button button = textButton(text, 11f);
        button.setGravity(Gravity.CENTER);
        button.setPadding(0, dp(4), 0, dp(2));
        button.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0);
        button.setCompoundDrawablePadding(dp(1));
        return button;
    }

    ImageButton iconButton(int icon, String description) {
        ImageButton button = new ImageButton(host);
        button.setImageResource(icon);
        button.setContentDescription(description);
        button.setImageTintList(ColorStateList.valueOf(primaryText));
        button.setBackground(touchSurface(12));
        return button;
    }

    ImageButton stageIconButton(int icon, String description) {
        ImageButton button = new ImageButton(host);
        button.setImageResource(icon);
        button.setContentDescription(description);
        button.setImageTintList(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{host.getColor(R.color.disabled_content), primaryText}));
        button.setBackground(touchSurface(999));
        return button;
    }

    ImageButton darkIconButton(int icon, String description) {
        ImageButton button = new ImageButton(host);
        button.setImageResource(icon);
        button.setContentDescription(description);
        button.setImageTintList(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{0x42FFFFFF, 0xE6FFFFFF}));
        button.setBackground(darkTouchSurface(shaped(Color.TRANSPARENT, 999)));
        return button;
    }

    RippleDrawable darkTouchSurface(GradientDrawable content) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, shaped(Color.WHITE, 999));
    }

    RippleDrawable touchSurface(int radius) {
        return new RippleDrawable(ColorStateList.valueOf(host.getColor(R.color.touch_ripple)), null, shaped(panelColor, radius));
    }

    RippleDrawable touchSurface(int fill, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(host.getColor(R.color.touch_ripple)), shaped(fill, radius), null);
    }

    RippleDrawable touchSurface(GradientDrawable content) {
        return new RippleDrawable(ColorStateList.valueOf(host.getColor(R.color.touch_ripple)), content, null);
    }

    ImageButton control(int icon, String description, boolean primary) {
        ImageButton button = new ImageButton(host);
        button.setImageResource(icon);
        button.setContentDescription(description);
        button.setImageTintList(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{host.getColor(R.color.disabled_content), primary ? Color.WHITE : primaryText}));
        button.setBackground(touchSurface(primary ? accentGradient(30) : outlined(panelColor, borderSubtle, 26)));
        button.setElevation(dp(primary ? 5 : 2));
        return button;
    }

    TextView label(String text, float sp, int color, boolean bold) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    LinearLayout column() {
        LinearLayout view = new LinearLayout(host);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    GradientDrawable accentGradient(int radius) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{accentPrimary, accentSecondary});
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    GradientDrawable outlined(int fill, int stroke, int radius) {
        GradientDrawable drawable = shaped(fill, radius);
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    GradientDrawable shaped(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    int dp(int value) { return Math.round(value * host.getResources().getDisplayMetrics().density); }
}
