package org.gdmusic.android;

import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

final class SongAdapter extends ArrayAdapter<MusicApi.Track> {
    private final MusicViews views;
    private final FavoriteMonitor favorites;
    private final Supplier<String> playing;

    SongAdapter(MusicViews views, List<MusicApi.Track> tracks, FavoriteMonitor favorites, Supplier<String> playing) {
        super(views.host, android.R.layout.simple_list_item_1, tracks);
        this.views = views;
        this.favorites = favorites;
        this.playing = playing;
    }

    @Override public View getView(int position, View convertView, ViewGroup parent) {
        MusicApi.Track track = getItem(position);
        SongRow row = convertView == null ? new SongRow() : (SongRow) convertView;
        row.index.setText(String.format(Locale.ROOT, "%02d", position + 1));
        row.title.setText(track.title());
        String artist = track.artist().isEmpty() ? "未知歌手" : track.artist();
        row.subtitle.setText(favorites != null ? artist + " · " + favorites.downloadLabel(track)
                : track.restricted() ? track.access() + " · " + artist : artist);
        boolean active = playing.get().equals(trackKey(track));
        row.index.setTextColor(active ? views.accentLight : views.secondaryText);
        row.title.setTextColor(active ? views.accentLight : views.primaryText);
        row.title.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        row.subtitle.setTextColor(active ? views.accentLight : views.secondaryText);
        row.setBackground(active
                ? views.touchSurface(views.outlined(views.accentSoft, views.borderAccent, 14))
                : views.touchSurface(14));
        return row;
    }

    private static String trackKey(MusicApi.Track track) {
        return track.source().id + ":" + track.id();
    }

    private final class SongRow extends LinearLayout {
        final TextView index;
        final TextView title;
        final TextView subtitle;

        SongRow() {
            super(views.host);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(views.dp(62));
            setPadding(views.dp(12), views.dp(10), views.dp(14), views.dp(10));
            index = views.label("", 12.5f, views.secondaryText, false);
            index.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams idxParams = new LinearLayout.LayoutParams(views.dp(28), -2);
            idxParams.setMarginEnd(views.dp(10));
            addView(index, idxParams);
            LinearLayout names = views.column();
            title = views.label("", 15.5f, views.primaryText, false);
            subtitle = views.label("", 12.5f, views.secondaryText, false);
            for (TextView item : new TextView[]{title, subtitle}) {
                item.setSingleLine(true);
                item.setEllipsize(TextUtils.TruncateAt.END);
                names.addView(item);
            }
            addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }
}
