package org.gdmusic.android;

import static org.junit.Assert.*;

import java.io.IOException;
import java.util.List;
import org.junit.Test;

public class PlatformCatalogTest {
    @Test public void vipMetadataIsSearchableButNotEligibleForAutoMatch() throws Exception {
        var gd = MusicApi.parseTracks(MusicSource.NETEASE, """
                [{"id":"42","url_id":"stream","name":"单曲","artist":["甲"],"fee":1}]
                """).get(0);
        assertEquals("VIP", gd.access());
        assertEquals("stream", gd.playbackId());
        var rows = PlatformCatalog.parse(MusicSource.NETEASE, """
                {"code":200,"result":{"songs":[
                {"id":1,"name":"单曲","artists":[{"name":"甲"}],"fee":4},
                {"id":2,"name":"单曲","artists":[{"name":"甲"}],"fee":8}]}}
                """, 20);
        assertEquals(2, rows.size());
        assertEquals("付费", rows.get(0).access());
        assertFalse(rows.get(1).restricted());
        assertNull(TrackMatch.find(gd, List.of(rows.get(0)), MusicSource.NETEASE, v -> v));
        assertEquals("2", TrackMatch.find(gd, rows, MusicSource.NETEASE, v -> v).id());
    }

    @Test public void catalogsKeepNativeIdsAndSkipBadItems() throws Exception {
        var apple = PlatformCatalog.parse(MusicSource.APPLE, """
                {"results":[{"trackName":"无 ID"},{"trackName":"甲","trackId":51,"previewUrl":"ignored"},
                            {"trackName":"乙","trackId":52}]}
                """, 1);
        assertEquals(1, apple.size());
        assertEquals("51", apple.get(0).playbackId());
        var bili = PlatformCatalog.parse(MusicSource.BILIBILI, """
                {"code":0,"data":{"result":[{"bvid":"BV1","title":"<em>标题</em>","is_pay":1}]}}
                """, 20).get(0);
        assertEquals("标题", bili.title());
        assertTrue(bili.restricted());
        var qobuz = PlatformCatalog.parse(MusicSource.QOBUZ, """
                <div class="ListItem"><span class="ListItem__title">单曲</span>
                <div class="ListItem__artists">甲 • 专辑</div>
                <a data-eqho--modules--purchase-modal-launcher-url-value="/track/123"></a></div>
                """, 20).get(0);
        assertEquals("123", qobuz.id());
        assertEquals("甲", qobuz.artist());
        var youtube = PlatformCatalog.parse(MusicSource.YTMUSIC, """
                <script>var ytInitialData = {"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{
                "sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[{},{"videoRenderer":{
                "videoId":"video","title":{"runs":[{"text":"标题"}]}}}]}}]}}}}};</script>
                """, 20).get(0);
        assertEquals("video", youtube.id());
        assertEquals("YouTube 视频", youtube.catalog());
        assertThrows(IOException.class, () -> PlatformCatalog.parse(MusicSource.YTMUSIC, "<html>error</html>", 20));
        assertThrows(IOException.class, () -> PlatformCatalog.parse(MusicSource.BILIBILI, "{\"code\":-412}", 20));
    }
}
