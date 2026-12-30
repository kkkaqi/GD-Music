package org.gdmusic.android;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

public class FavoriteQualityTest {
    private FavoriteLibrary.Entry entry(MusicSource source, boolean highest) {
        var track = new MusicApi.Track(source, "1", "1", "1", "测试", "歌手", "");
        return FavoriteLibrary.decode(FavoriteLibrary.encode(track, Quality.HIGHER, 1L, "", highest));
    }

    @Test public void stopsAtFirstAvailableTier() throws Exception {
        var requested = new ArrayList<String>();
        FavoriteQuality.download(entry(MusicSource.NETEASE, true), q -> {
            requested.add(q.code);
            if (q != Quality.PREMIUM) throw new MusicApi.NoAudio();
        });
        assertEquals(List.of("999", "740", "320"), requested);
    }

    @Test public void explicitlySelectedHighResDoesNotImplyAutomaticFallback() {
        var requested = new ArrayList<String>();
        var track = entry(MusicSource.NETEASE, false).track();
        var selected = FavoriteLibrary.decode(FavoriteLibrary.encode(track, Quality.HI_RES, 1L, "", false));
        assertThrows(MusicApi.NoAudio.class, () -> FavoriteQuality.download(selected, q -> {
            requested.add(q.code);
            throw new MusicApi.NoAudio();
        }));
        assertEquals(List.of("999"), requested);
    }

    @Test public void allTiersUnavailableReportFailure() {
        var requested = new ArrayList<String>();
        assertThrows(MusicApi.NoAudio.class, () -> FavoriteQuality.download(entry(MusicSource.NETEASE, true), q -> {
            requested.add(q.code);
            throw new MusicApi.NoAudio();
        }));
        assertEquals(List.of("999", "740", "320", "192", "128"), requested);
    }

    @Test public void disabledAndLegacyFavoritesKeepOriginalPlaybackQuality() throws Exception {
        var current = entry(MusicSource.NETEASE, false);
        var old = new JSONObject(FavoriteLibrary.encode(current.track(), current.quality(), current.added(), "", true));
        old.remove("autoDownloadHighest");
        for (var favorite : List.of(current, FavoriteLibrary.decode(old.toString()))) {
            var requested = new ArrayList<String>();
            FavoriteQuality.download(favorite, q -> requested.add(q.code));
            assertEquals(List.of("192"), requested);
        }
    }

    @Test public void singleTierSourcesAndHttpErrorsNeverCascade() {
        var requested = new ArrayList<String>();
        assertThrows(MusicApi.NoAudio.class, () -> FavoriteQuality.download(entry(MusicSource.MIGU, true), q -> {
            requested.add(q.code);
            throw new MusicApi.NoAudio();
        }));
        assertEquals(List.of("999"), requested);
        for (int status : new int[]{403, 429, 503}) {
            requested.clear();
            assertThrows(AudioTransfer.HttpError.class, () -> FavoriteQuality.download(entry(MusicSource.NETEASE, true), q -> {
                requested.add(q.code);
                throw new AudioTransfer.HttpError(status);
            }));
            assertEquals(List.of("999"), requested);
        }
    }

    @Test public void findsExistingFileAfterFallbackOrReliking() {
        assertEquals(Quality.PREMIUM, FavoriteQuality.existing(Quality.HI_RES, q -> q == Quality.PREMIUM));
        assertEquals(Quality.LOSSLESS, FavoriteQuality.existing(Quality.HIGHER, q -> q == Quality.LOSSLESS));
        assertNull(FavoriteQuality.existing(Quality.PREMIUM, q -> false));
    }
}
