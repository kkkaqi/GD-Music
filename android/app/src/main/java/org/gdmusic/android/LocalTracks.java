package org.gdmusic.android;

import java.util.regex.Pattern;

final class LocalTracks {
    private static final Pattern AUDIO = Pattern.compile("(?i)^(.+)\\.(mp3|m4a|aac|flac|wav|ogg|opus|webm|oga|mp4)$");

    static MusicApi.Track fromDocument(String authority, String documentId, String name) {
        if (name == null || authority == null || documentId == null || documentId.isEmpty()) return null;
        var match = AUDIO.matcher(name.trim());
        if (!match.matches()) return null;
        String[] fields = match.group(1).split(" - ", 2);
        String title = fields[0].trim();
        if (title.isEmpty()) return null;
        String id = FavoriteLibrary.key(MusicSource.LOCAL, authority + "\n" + documentId);
        return new MusicApi.Track(MusicSource.LOCAL, id, id, id, title, fields.length > 1 ? fields[1].trim() : "",
                "", "", "");
    }
}
