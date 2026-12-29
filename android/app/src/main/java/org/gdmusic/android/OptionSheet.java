package org.gdmusic.android;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.function.IntConsumer;

final class OptionSheet {
    private final MainActivity host;
    private final MusicViews views;

    OptionSheet(MusicViews views) {
        this.views = views;
        host = views.host;
    }

    void show(String heading, String[] labels, String[] subtitles, int selectedIndex, IntConsumer onSelect) {
        Dialog dialog = new Dialog(host);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);

        LinearLayout sheet = views.column();
        GradientDrawable bg = views.shaped(views.panelColor, 0);
        float topRadius = views.dp(26);
        bg.setCornerRadii(new float[]{topRadius, topRadius, topRadius, topRadius, 0, 0, 0, 0});
        sheet.setBackground(bg);
        sheet.setPadding(0, views.dp(10), 0, views.dp(24));

        View handle = new View(host);
        handle.setBackground(views.shaped(views.borderSubtle, 999));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(views.dp(38), views.dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = views.dp(12);
        sheet.addView(handle, handleParams);

        LinearLayout header = new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(views.dp(20), 0, views.dp(16), views.dp(12));
        TextView headingView = views.label(heading, 17.5f, views.primaryText, true);
        headingView.setSingleLine(true);
        headingView.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(headingView, new LinearLayout.LayoutParams(0, -2, 1));
        Button close = views.textButton("关闭", 13);
        close.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.media_collapse, 0, 0, 0);
        close.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(views.secondaryText));
        close.setTextColor(views.secondaryText);
        close.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        close.setPadding(views.dp(12), 0, views.dp(12), 0);
        close.setBackground(views.touchSurface(views.controlColor, 18));
        close.setOnClickListener(view -> dialog.dismiss());
        header.addView(close, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, views.dp(32)));
        sheet.addView(header);

        View divider = new View(host);
        divider.setBackgroundColor(views.borderSubtle);
        sheet.addView(divider, new LinearLayout.LayoutParams(-1, Math.max(1, views.dp(1))));

        ListView optionList = new ListView(host);
        optionList.setDivider(new ColorDrawable(Color.TRANSPARENT));
        optionList.setDividerHeight(views.dp(4));
        optionList.setSelector(new ColorDrawable(Color.TRANSPARENT));
        optionList.setClipToPadding(false);
        optionList.setPadding(views.dp(14), views.dp(10), views.dp(14), views.dp(4));
        optionList.setAdapter(new ArrayAdapter<String>(host, android.R.layout.simple_list_item_1, labels) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                LinearLayout row = new LinearLayout(host);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(views.dp(50));
                row.setPadding(views.dp(14), views.dp(10), views.dp(14), views.dp(10));
                boolean selected = position == selectedIndex;
                row.setBackground(selected
                        ? views.touchSurface(views.outlined(views.accentSoft, views.borderAccent, 14))
                        : views.touchSurface(14));

                LinearLayout texts = views.column();
                TextView primary = views.label(labels[position], 15.5f, selected ? views.accentLight : views.primaryText, selected);
                primary.setSingleLine(true);
                primary.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(primary);
                if (subtitles != null && position < subtitles.length && !TextUtils.isEmpty(subtitles[position])) {
                    TextView sub = views.label(subtitles[position], 12f, selected ? views.accentLight : views.secondaryText, false);
                    sub.setSingleLine(true);
                    sub.setEllipsize(TextUtils.TruncateAt.END);
                    texts.addView(sub);
                }
                row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

                if (selected) {
                    TextView check = views.label("✓", 13f, Color.WHITE, true);
                    check.setGravity(Gravity.CENTER);
                    check.setBackground(views.accentGradient(999));
                    LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(views.dp(22), views.dp(22));
                    checkParams.setMarginStart(views.dp(10));
                    row.addView(check, checkParams);
                }
                return row;
            }
        });
        optionList.setOnItemClickListener((parent, view, position, id) -> {
            dialog.dismiss();
            onSelect.accept(position);
        });

        int maxHeight = Math.round(host.getResources().getDisplayMetrics().heightPixels * 0.58f);
        int estimatedHeight = labels.length * views.dp(56) + views.dp(18);
        sheet.addView(optionList, new LinearLayout.LayoutParams(-1, Math.min(maxHeight, estimatedHeight)));

        dialog.setContentView(sheet);
        Window window = dialog.getWindow();
        if (window != null) {
            window.getDecorView().setPadding(0, 0, 0, 0);
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.62f);
        }
        dialog.show();
        if (selectedIndex > 4) optionList.setSelectionFromTop(selectedIndex, views.dp(96));
    }
}
