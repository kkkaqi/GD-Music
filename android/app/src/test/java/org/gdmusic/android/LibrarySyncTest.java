package org.gdmusic.android;

import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

public class LibrarySyncTest {
    private JSONObject sample() throws Exception {
        try (var in = getClass().getResourceAsStream("/library-v1.json")) {
            return new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
    @Test public void sharedFormatAndIdempotentMerge() throws Exception {
        var data = sample();
        var alt = sample().getJSONArray("favorites").getJSONObject(0).put("source", "kugou").put("id", "alt")
                .put("artist", new JSONArray().put("乙").put("甲"));
        var current = LibrarySync.document(new JSONArray().put(alt), new JSONArray());
        var result = LibrarySync.merge(current, data);
        assertEquals(2, result.added());
        assertEquals(2, result.data().getJSONArray("favorites").length());
        assertTrue(LibrarySync.track(result.data().getJSONArray("favorites").getJSONObject(1)).restricted());
        assertEquals(0, LibrarySync.merge(result.data(), data).added());
        assertEquals(1, current.getJSONArray("favorites").length());
        assertEquals(1, LibrarySync.duplicates(data.getJSONArray("favorites").put(alt)).size());
    }
    @Test public void rejectMalformedOrNonportableRecords() throws Exception {
        var bad = sample();
        bad.put("version", 2);
        assertThrows(JSONException.class, () -> LibrarySync.merge(sample(), bad));
        var local = sample();
        local.getJSONArray("favorites").getJSONObject(0).put("source", "local");
        assertThrows(JSONException.class, () -> LibrarySync.merge(sample(), local));
    }
    @Test public void mergeKeepsAlbumWhenAndroidAlreadyHasSongWithoutAlbum() throws Exception {
        var inbound = sample();
        inbound.getJSONArray("favorites").getJSONObject(0).put("album", "专辑名");
        var first = LibrarySync.track(inbound.getJSONArray("favorites").getJSONObject(0));
        var current = LibrarySync.document(new JSONArray().put(LibrarySync.row(first)), new JSONArray());
        var change = LibrarySync.merge(current, inbound);
        assertEquals("专辑名", change.data().getJSONArray("favorites").getJSONObject(0).optString("album"));
        assertEquals(1, change.newFavorites());
        assertEquals("", current.getJSONArray("favorites").getJSONObject(0).optString("album"));
    }
    @Test public void optionalFieldsAreAlsoValidatedBeforeWriteBack() throws Exception {
        var inbound = sample();
        inbound.getJSONArray("favorites").getJSONObject(0).put("access", new JSONObject());
        assertThrows(JSONException.class, () -> LibrarySync.portable(inbound, true));
    }
}
