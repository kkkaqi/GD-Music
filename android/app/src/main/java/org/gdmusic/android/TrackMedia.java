package org.gdmusic.android;

import android.net.Uri;
import android.os.Bundle;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;

final class TrackMedia {
    static Quality quality(MediaItem item, Quality fallback) {
        if (item == null) return fallback;
        String code = Uri.parse(item.mediaId).getQueryParameter("br");
        return code == null ? fallback : Quality.fromCode(code);
    }

    static MediaItem create(MusicApi.Track track, Quality quality, boolean preferLocal) {
        return create(track, quality, preferLocal, track);
    }

    static MediaItem create(MusicApi.Track track, Quality quality, boolean preferLocal, MusicApi.Track original) {
        var uri = new Uri.Builder().scheme("gdtrack").authority(track.source().id)
                .appendPath(track.playbackId()).appendQueryParameter("id", track.id())
                .appendQueryParameter("br", quality.code);
        if (preferLocal) uri.appendQueryParameter("local", "1");
        if (track.restricted()) uri.appendQueryParameter("access", track.access());
        var extras = new Bundle();
        extras.putString("lyricId", track.lyricId());
        extras.putString("coverId", track.coverId());
        extras.putString("catalog", track.catalog());
        if (!track.equals(original)) {
            extras.putStringArray("original", new String[]{original.source().id, original.id(), original.playbackId(),
                    original.lyricId(), original.title(), original.artist(), original.coverId(), original.access(), original.catalog()});
        }
        Uri mediaUri = uri.build();
        var metadata = new MediaMetadata.Builder().setTitle(track.title()).setArtist(track.artist())
                .setExtras(extras).build();
        var item = new MediaItem.Builder().setMediaId(mediaUri.toString()).setUri(mediaUri).setMediaMetadata(metadata);
        if (track.source() == MusicSource.STREETVOICE) item.setMimeType("application/x-mpegURL");
        return item.build();
    }

    static MusicApi.Track original(MediaItem item) {
        if (item != null && item.mediaMetadata.extras != null) {
            String[] fields = item.mediaMetadata.extras.getStringArray("original");
            if (fields != null && fields.length == 9) {
                MusicSource source = MusicSource.fromId(fields[0], null);
                if (source != null) return new MusicApi.Track(source, fields[1], fields[2], fields[3],
                        fields[4], fields[5], fields[6], fields[7], fields[8]);
            }
        }
        return read(item);
    }

    static String libraryId(MediaItem item) {
        var track = original(item);
        return track == null ? item.mediaId : track.source().id + ":" + track.id();
    }

    static MusicApi.Track read(MediaItem item) {
        if (item == null) return null;
        Uri uri = Uri.parse(item.mediaId);
        MusicSource source = MusicSource.fromId(uri.getAuthority(), null);
        String playbackId = uri.getLastPathSegment();
        if (!"gdtrack".equals(uri.getScheme()) || source == null || playbackId == null) return null;
        String id = uri.getQueryParameter("id");
        if (id == null) id = playbackId;
        MediaMetadata metadata = item.mediaMetadata;
        String lyricId = metadata.extras == null ? id : metadata.extras.getString("lyricId", id);
        String coverId = metadata.extras == null ? "" : metadata.extras.getString("coverId", "");
        return new MusicApi.Track(source, id, playbackId, lyricId,
                metadata.title == null ? "" : metadata.title.toString(),
                metadata.artist == null ? "" : metadata.artist.toString(), coverId,
                uri.getQueryParameter("access") == null ? "" : uri.getQueryParameter("access"),
                metadata.extras == null ? "" : metadata.extras.getString("catalog", ""));
    }
}
