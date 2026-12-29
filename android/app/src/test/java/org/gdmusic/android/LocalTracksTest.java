package org.gdmusic.android;

import org.json.JSONArray;
import org.junit.Test;
import static org.junit.Assert.*;

public class LocalTracksTest {
    @Test public void importedFilesKeepTheirOwnIdentityAndNeverBecomeOnlineSources() throws Exception {
        var t = LocalTracks.fromDocument("provider","d/1","夜雨 - 甲、乙.FLAC");
        assertEquals("夜雨", t.title());
        assertEquals("甲、乙", t.artist());
        assertEquals("local", t.source().id);
        assertFalse(MusicSource.ONLINE.contains(t.source()));
        assertTrue(t.source().streamOnly());
        assertTrue(t.source().playbackBackups().isEmpty());
        assertEquals(t.id(), LocalTracks.fromDocument("provider","d/1","新名字.mp3").id());
        assertNotEquals(t.id(), LocalTracks.fromDocument("else","d/1","夜雨 - 甲、乙.FLAC").id());
        assertNotEquals(t.id(), LocalTracks.fromDocument("provider","d/2","夜雨 - 甲、乙.FLAC").id());
        assertFalse(t.id().contains("/"));
        var data = LibrarySync.document(new JSONArray().put(LibrarySync.row(t)), new JSONArray());
        assertEquals(0, LibrarySync.portable(data, false).getJSONArray("favorites").length());
        assertThrows(org.json.JSONException.class, () -> LibrarySync.portable(data, true));
    }

    @Test public void scanSkipsOtherFilesAndKeepsVersionAndPunctuation() {
        assertNull(LocalTracks.fromDocument("provider","one","cover.jpeg"));
        assertNull(LocalTracks.fromDocument("provider","two","voice.mp3.part"));
        assertNull(LocalTracks.fromDocument("provider","three",".flac"));
        assertEquals("A.B (Live)", LocalTracks.fromDocument("provider","four","A.B (Live).M4A").title());
        assertEquals("", LocalTracks.fromDocument("provider","five","music.wav").artist());
    }
}
