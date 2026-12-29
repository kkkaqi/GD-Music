package org.gdmusic.android;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import java.util.Locale;

final class StreamInfo {
    @OptIn(markerClass = UnstableApi.class)
    static String describe(Player player) {
        var track = TrackMedia.read(player.getCurrentMediaItem());
        if (track == null) return "";
        StringBuilder label = new StringBuilder(track.source().label);
        for (var group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != C.TRACK_TYPE_AUDIO || !group.isSelected()) continue;
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSelected(i)) continue;
                var format = group.getTrackFormat(i);
                String mime = format.sampleMimeType;
                if (mime != null) {
                    String codec = switch (mime) {
                        case "audio/mpeg" -> "MP3";
                        case "audio/mp4a-latm" -> "AAC";
                        case "audio/flac" -> "FLAC 无损";
                        default -> mime.replace("audio/", "").toUpperCase(Locale.ROOT);
                    };
                    label.append(" · ").append(codec);
                }
                if (format.averageBitrate > 0) label.append(" · ").append(Math.round(format.averageBitrate / 1000f)).append(" kbps");
                if (format.sampleRate > 0) label.append(" · ").append(format.sampleRate / 1000f).append(" kHz");
                return label.toString();
            }
        }
        return label.toString();
    }
}
