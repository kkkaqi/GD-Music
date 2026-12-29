package org.gdmusic.android;

import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import androidx.media3.session.MediaController;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class LyricsPane {
    private final MusicViews views;
    private final MainActivity host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService lyricExecutor = Executors.newSingleThreadExecutor();
    private final Supplier<MediaController> controller;
    private final Consumer<MusicApi.Track> artwork;
    private final TextView stageLyricCurrent;
    private final TextView stageLyricNext;
    private ListView detailLyricsList;
    private TextView detailLyricsMessage;
    private String lyricTrackKey = "";
    private Future<?> lyricTask;
    private List<Lyrics.Line> detailLyrics = Collections.emptyList();
    private int activeLyricIndex = -1;
    private long resumeLyricFollowAt;

    LyricsPane(MusicViews views, TextView current, TextView next, Supplier<MediaController> controller,
               Consumer<MusicApi.Track> artwork) {
        this.views = views;
        this.host = views.host;
        this.controller = controller;
        this.artwork = artwork;
        stageLyricCurrent = current;
        stageLyricNext = next;
    }

    FrameLayout build() {
        FrameLayout lyricsArea = new FrameLayout(host);
        detailLyricsList = new ListView(host);
        detailLyricsList.setDivider(new ColorDrawable(Color.TRANSPARENT));
        detailLyricsList.setDividerHeight(views.dp(4));
        detailLyricsList.setSelector(new ColorDrawable(Color.TRANSPARENT));
        detailLyricsList.setVerticalScrollBarEnabled(false);
        detailLyricsList.setVerticalFadingEdgeEnabled(true);
        detailLyricsList.setFadingEdgeLength(views.dp(44));
        detailLyricsList.setClipToPadding(false);
        detailLyricsList.setPadding(views.dp(24), views.dp(48), views.dp(24), views.dp(120));
        detailLyricsList.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL) {
                    resumeLyricFollowAt = Long.MAX_VALUE;
                } else if (state == SCROLL_STATE_IDLE && resumeLyricFollowAt == Long.MAX_VALUE) {
                    resumeLyricFollowAt = SystemClock.elapsedRealtime() + 3_000;
                }
            }
            @Override public void onScroll(AbsListView view, int first, int visible, int total) {}
        });
        detailLyricsList.setOnItemClickListener((parent, view, position, id) -> {
            var player = controller.get();
            if (position < 0 || position >= detailLyrics.size() || player == null) return;
            long at = detailLyrics.get(position).at();
            if (at >= 0 && player.isCurrentMediaItemSeekable()) {
                resumeLyricFollowAt = 0;
                player.seekTo(at);
            }
        });
        lyricsArea.addView(detailLyricsList, new FrameLayout.LayoutParams(-1, -1));

        detailLyricsMessage = views.label("暂无歌词", 15f, 0x80FFFFFF, false);
        detailLyricsMessage.setGravity(Gravity.CENTER);
        detailLyricsMessage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        lyricsArea.addView(detailLyricsMessage, new FrameLayout.LayoutParams(-1, -1));
        return lyricsArea;
    }

    void show() {
        resumeLyricFollowAt = 0;
        if (activeLyricIndex >= 0) scrollDetailLyricsToActive(false);
    }

    void close() {
        lyricExecutor.shutdownNow();
        main.removeCallbacksAndMessages(null);
    }

    void bind(MusicApi.Track track, boolean ready) {
        String lyricKey = track == null ? "" : track.source().id + ":" + track.lyricId();
        if (ready) {
            updateDetailLyrics(track);
            if (lyricTask == null || lyricTask.isDone()) artwork.accept(track);
        } else if (track == null || !lyricKey.equals(lyricTrackKey)) {
            updateDetailLyrics(null);
            artwork.accept(null);
        }
    }

    private void updateDetailLyrics(MusicApi.Track track) {
        String key = track == null ? "" : track.source().id + ":" + track.lyricId();
        if (Objects.equals(lyricTrackKey, key)) return;
        lyricTrackKey = key;
        if (lyricTask != null) lyricTask.cancel(true);
        detailLyrics = Collections.emptyList();
        activeLyricIndex = -1;
        resumeLyricFollowAt = 0;
        detailLyricsList.setAdapter(null);
        detailLyricsMessage.setVisibility(View.VISIBLE);
        detailLyricsMessage.setText(track == null ? "未在播放" : "正在加载歌词…");
        MusicViews.setTextIfChanged(stageLyricCurrent, track == null ? "点击进入全屏歌词" : "正在加载歌词…");
        MusicViews.setTextIfChanged(stageLyricNext, "");
        if (track == null) return;
        if (track.source() == MusicSource.LOCAL) {
            detailLyricsMessage.setText("本地音乐暂无歌词");
            MusicViews.setTextIfChanged(stageLyricCurrent, "本地音乐");
            return;
        }
        lyricTask = lyricExecutor.submit(() -> {
            try {
                List<Lyrics.Line> parsed = MusicApi.loadMetadata(() -> MusicApi.INSTANCE.lyrics(host, track));
                main.post(() -> {
                    if (!host.isDestroyed() && key.equals(lyricTrackKey)) showDetailLyrics(parsed);
                });
            } catch (IOException error) {
                main.post(() -> {
                    if (!host.isDestroyed() && key.equals(lyricTrackKey)) {
                        detailLyricsMessage.setText("歌词加载失败，请重试");
                        MusicViews.setTextIfChanged(stageLyricCurrent, "歌词加载失败");
                        MusicViews.setTextIfChanged(stageLyricNext, "");
                    }
                });
            } finally {
                main.post(() -> {
                    if (!host.isDestroyed() && key.equals(lyricTrackKey)) artwork.accept(track);
                });
            }
        });
    }

    private void showDetailLyrics(List<Lyrics.Line> parsed) {
        detailLyrics = parsed;
        activeLyricIndex = -1;
        if (parsed.isEmpty()) {
            detailLyricsList.setAdapter(null);
            detailLyricsMessage.setVisibility(View.VISIBLE);
            detailLyricsMessage.setText("暂无歌词");
            MusicViews.setTextIfChanged(stageLyricCurrent, "暂无歌词");
            MusicViews.setTextIfChanged(stageLyricNext, "点击封面查看详情");
            return;
        }
        detailLyricsMessage.setVisibility(View.GONE);
        detailLyricsList.setAdapter(new ArrayAdapter<Lyrics.Line>(host, android.R.layout.simple_list_item_1, parsed) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                LyricRow row = convertView == null ? new LyricRow() : (LyricRow) convertView;
                row.bind(getItem(position), position);
                return row;
            }
        });
        var player = controller.get();
        syncDetailLyricProgress(player == null ? 0 : player.getCurrentPosition());
        updateStageLyricPreview();
    }

    void syncDetailLyricProgress(long position) {
        if (detailLyrics.isEmpty()) return;
        int nextIndex = Lyrics.active(detailLyrics, position);
        if (nextIndex != activeLyricIndex) {
            activeLyricIndex = nextIndex;
            updateStageLyricPreview();
            for (int i = 0; i < detailLyricsList.getChildCount(); i++) {
                View child = detailLyricsList.getChildAt(i);
                if (child instanceof LyricRow row) {
                    row.paint(detailLyricsList.getFirstVisiblePosition() + i);
                }
            }
            if (resumeLyricFollowAt == 0 && activeLyricIndex >= 0 && detailLyricsList.isShown()) {
                scrollDetailLyricsToActive(true);
            }
        }
        if (resumeLyricFollowAt != 0 && SystemClock.elapsedRealtime() >= resumeLyricFollowAt) {
            resumeLyricFollowAt = 0;
            if (activeLyricIndex >= 0 && detailLyricsList.isShown()) {
                scrollDetailLyricsToActive(true);
            }
        }
    }

    private void updateStageLyricPreview() {
        if (stageLyricCurrent == null || stageLyricNext == null || detailLyrics.isEmpty()) return;
        int idx = activeLyricIndex >= 0 ? activeLyricIndex : 0;
        String[] parts = detailLyrics.get(idx).text().split("\n", 2);
        String line1 = parts[0].trim();
        String line2 = "";
        if (parts.length > 1 && !parts[1].trim().isEmpty()) {
            line2 = parts[1].trim();
        } else if (idx + 1 < detailLyrics.size()) {
            line2 = detailLyrics.get(idx + 1).text().split("\n", 2)[0].trim();
        }
        MusicViews.setTextIfChanged(stageLyricCurrent, line1.isEmpty() ? "♪" : line1);
        MusicViews.setTextIfChanged(stageLyricNext, line2);
    }

    private void scrollDetailLyricsToActive(boolean smooth) {
        int offset = Math.max(views.dp(48), detailLyricsList.getHeight() / 4);
        if (smooth) detailLyricsList.smoothScrollToPositionFromTop(activeLyricIndex, offset, 260);
        else detailLyricsList.setSelectionFromTop(activeLyricIndex, offset);
    }

    private final class LyricRow extends LinearLayout {
        final TextView primary;
        final TextView translation;

        LyricRow() {
            super(host);
            setOrientation(VERTICAL);
            setPadding(0, views.dp(11), 0, views.dp(11));
            primary = new TextView(host);
            primary.setLineSpacing(views.dp(2), 1.05f);
            addView(primary, new LayoutParams(-1, -2));
            translation = new TextView(host);
            translation.setLineSpacing(views.dp(1), 1.05f);
            LayoutParams trParams = new LayoutParams(-1, -2);
            trParams.topMargin = views.dp(4);
            addView(translation, trParams);
        }

        void bind(Lyrics.Line line, int position) {
            String[] parts = line.text().split("\n", 2);
            primary.setText(parts[0]);
            if (parts.length > 1 && !parts[1].trim().isEmpty()) {
                translation.setText(parts[1]);
                translation.setVisibility(View.VISIBLE);
            } else {
                translation.setVisibility(View.GONE);
            }
            paint(position);
        }

        void paint(int position) {
            boolean isActive = position == activeLyricIndex;
            boolean isPast = activeLyricIndex >= 0 && position < activeLyricIndex;
            primary.setTextSize(isActive ? 23f : 18.5f);
            primary.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            primary.setTextColor(isActive ? Color.WHITE : (isPast ? 0x4DFFFFFF : 0x73FFFFFF));
            translation.setTextSize(isActive ? 15.5f : 13.5f);
            translation.setTypeface(Typeface.DEFAULT, isActive ? Typeface.BOLD : Typeface.NORMAL);
            translation.setTextColor(isActive ? 0xE0FFFFFF : (isPast ? 0x42FFFFFF : 0x5CFFFFFF));
        }
    }
}
