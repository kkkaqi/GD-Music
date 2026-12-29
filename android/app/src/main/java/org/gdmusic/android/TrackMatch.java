package org.gdmusic.android;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;

final class TrackMatch {
    // 只用于播放换源，原始视频标题、收藏和下载匹配保持原样。
    static MusicApi.Track forPlayback(MusicApi.Track track) {
        if (track.source() != MusicSource.YTMUSIC || track.artist().isEmpty()) return track;
        String artist = track.artist().replaceFirst("(?i)\\s+-\\s+Topic$", "").trim();
        String title = track.title().replaceFirst(
                "(?i)\\s*[(\\[](?:official (?:music )?(?:video|audio)|official mv)[)\\]]$", "").trim();
        String[] pair = title.split("\\s+[-–—]\\s+", 2);
        if (pair.length == 2 && pair[0].equalsIgnoreCase(artist)) title = pair[1];
        return new MusicApi.Track(track.source(), track.id(), track.playbackId(), track.lyricId(), title,
                artist, track.coverId(), track.access(), track.catalog());
    }

    static MusicApi.Track find(MusicApi.Track original, List<MusicApi.Track> candidates, MusicSource source,
                               UnaryOperator<String> simplify) {
        String title = normalize(original.title(), simplify);
        var artists = new HashSet<String>();
        for (String artist : original.artist().split(" / ")) {
            String normalized = normalize(artist, simplify);
            if (!normalized.isEmpty()) artists.add(normalized);
        }
        if (title.isEmpty() || artists.isEmpty()) return null;
        for (MusicApi.Track track : candidates) {
            if (track.restricted()) continue;
            if (track.source() != source || !title.equals(normalize(track.title(), simplify))) continue;
            for (String artist : track.artist().split(" / ")) {
                if (artists.contains(normalize(artist, simplify))) return track;
            }
        }
        return null;
    }

    private static String normalize(String text, UnaryOperator<String> simplify) {
        return simplify.apply(Normalizer.normalize(text, Normalizer.Form.NFKC))
                .trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
