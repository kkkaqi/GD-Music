package org.gdmusic.android;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import androidx.media3.common.Player;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

final class LyricsDialog {
    private final Activity owner;
    private final Player player;
    private final Dialog dialog;
    private final TextView heading;
    private final ListView list;
    private final TextView message;
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private Future<?> loading;
    private String trackKey;
    private List<Lyrics.Line> lines = Collections.emptyList();
    private int active = -1;
    private long resumeAt;

    LyricsDialog(Activity owner, Player player, Runnable dismissed) {
        this.owner = owner;
        this.player = player;

        dialog = new Dialog(owner);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);

        LinearLayout sheet = new LinearLayout(owner);
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(owner.getColor(R.color.panel_background));
        float topRadius = dp(26);
        bg.setCornerRadii(new float[]{topRadius, topRadius, topRadius, topRadius, 0, 0, 0, 0});
        sheet.setBackground(bg);
        sheet.setPadding(0, dp(10), 0, dp(24));

        View handle = new View(owner);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(owner.getColor(R.color.border_subtle));
        handleBg.setCornerRadius(dp(999));
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(38), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(12);
        sheet.addView(handle, handleParams);

        LinearLayout header = new LinearLayout(owner);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), 0, dp(16), dp(12));
        heading = new TextView(owner);
        heading.setText("歌词");
        heading.setTextSize(17.5f);
        heading.setTextColor(owner.getColor(R.color.primary_text));
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setSingleLine(true);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));

        Button close = new Button(owner);
        close.setText("关闭");
        close.setAllCaps(false);
        close.setTextSize(13f);
        close.setTextColor(owner.getColor(R.color.secondary_text));
        close.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        close.setPadding(dp(12), 0, dp(12), 0);
        GradientDrawable closeFill = new GradientDrawable();
        closeFill.setColor(owner.getColor(R.color.control_background));
        closeFill.setCornerRadius(dp(18));
        close.setBackground(new RippleDrawable(
                ColorStateList.valueOf(owner.getColor(R.color.touch_ripple)), closeFill, null));
        close.setOnClickListener(view -> dialog.dismiss());
        header.addView(close, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        sheet.addView(header);

        View divider = new View(owner);
        divider.setBackgroundColor(owner.getColor(R.color.border_subtle));
        sheet.addView(divider, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));

        FrameLayout body = new FrameLayout(owner);
        list = new ListView(owner);
        list.setDivider(new ColorDrawable(Color.TRANSPARENT));
        list.setDividerHeight(dp(4));
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setClipToPadding(false);
        list.setPadding(dp(16), dp(12), dp(16), dp(16));
        int listHeight = Math.round(owner.getResources().getDisplayMetrics().heightPixels * 0.56f);
        body.addView(list, new FrameLayout.LayoutParams(-1, listHeight));
        message = new TextView(owner);
        message.setTextSize(15);
        message.setTextColor(owner.getColor(R.color.secondary_text));
        message.setGravity(Gravity.CENTER);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(message, new FrameLayout.LayoutParams(-1, -1));
        sheet.addView(body);

        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL) resumeAt = Long.MAX_VALUE;
                else if (state == SCROLL_STATE_IDLE && resumeAt == Long.MAX_VALUE) {
                    resumeAt = SystemClock.elapsedRealtime() + 3_000;
                }
            }
            @Override public void onScroll(AbsListView view, int first, int visible, int total) {}
        });
        list.setOnItemClickListener((adapter, view, index, id) -> {
            long time = lines.get(index).at();
            if (time >= 0 && player.isCurrentMediaItemSeekable()) {
                resumeAt = 0;
                player.seekTo(time);
            }
        });

        dialog.setContentView(sheet);
        Window window = dialog.getWindow();
        if (window != null) {
            window.getDecorView().setPadding(0, 0, 0, 0);
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.42f);
        }
        dialog.setOnDismissListener(ignored -> {
            loader.shutdownNow();
            dismissed.run();
        });
        dialog.show();
        update();
    }

    void dismiss() { dialog.dismiss(); }

    void update() {
        MusicApi.Track track = TrackMedia.read(player.getCurrentMediaItem());
        String key = track == null ? "" : track.source().id + ":" + track.lyricId();
        if (!Objects.equals(trackKey, key)) {
            trackKey = key;
            if (loading != null) loading.cancel(true);
            lines = Collections.emptyList();
            active = -1;
            resumeAt = 0;
            list.setAdapter(null);
            message.setVisibility(View.VISIBLE);
            message.setText(track == null ? "未在播放" : "正在加载歌词…");
            heading.setText(track == null ? "歌词" : track.title());
            if (track != null) {
                loading = loader.submit(() -> {
                    try {
                        var result = MusicApi.INSTANCE.lyrics(owner, track);
                        owner.runOnUiThread(() -> {
                            if (dialog.isShowing() && key.equals(trackKey)) showLines(result);
                        });
                    } catch (IOException error) {
                        owner.runOnUiThread(() -> {
                            if (dialog.isShowing() && key.equals(trackKey)) message.setText("歌词加载失败，请重试");
                        });
                    }
                });
            }
        }
        int index = Lyrics.active(lines, player.getCurrentPosition());
        if (index != active) {
            active = index;
            for (int i = 0; i < list.getChildCount(); i++) {
                paint((TextView) list.getChildAt(i), list.getFirstVisiblePosition() + i);
            }
            if (resumeAt == 0 && active >= 0) follow();
        }
        if (resumeAt != 0 && SystemClock.elapsedRealtime() >= resumeAt) {
            resumeAt = 0;
            if (active >= 0) follow();
        }
    }

    private void showLines(List<Lyrics.Line> result) {
        lines = result;
        if (result.isEmpty()) {
            message.setText("暂无歌词");
            return;
        }
        message.setVisibility(View.GONE);
        list.setAdapter(new ArrayAdapter<Lyrics.Line>(owner, android.R.layout.simple_list_item_1, result) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView line = convertView == null ? new TextView(owner) : (TextView) convertView;
                line.setText(getItem(position).text());
                line.setPadding(dp(14), dp(10), dp(14), dp(10));
                paint(line, position);
                return line;
            }
        });
        update();
    }

    private void follow() {
        list.setSelectionFromTop(active, list.getHeight() / 3);
    }

    private void paint(TextView line, int index) {
        boolean isActive = index == active;
        line.setTextSize(isActive ? 18.5f : 16f);
        line.setTypeface(Typeface.DEFAULT, isActive ? Typeface.BOLD : Typeface.NORMAL);
        line.setTextColor(owner.getColor(isActive ? R.color.accent_light : R.color.secondary_text));
        if (isActive) {
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(owner.getColor(R.color.accent_soft));
            pill.setCornerRadius(dp(12));
            line.setBackground(pill);
        } else {
            line.setBackground(null);
        }
    }

    private int dp(int value) { return Math.round(value * owner.getResources().getDisplayMetrics().density); }
}
