package org.gdmusic.android;

import static org.junit.Assert.*;
import static org.gdmusic.android.MusicSource.*;
import java.io.IOException;
import java.util.Arrays;
import org.junit.Test;

public class SourceHealthTest {
    @Test public void cooldownAndManualOrder() {
        long[] clock = {0};
        SourceHealth state = new SourceHealth(() -> clock[0]);
        var candidates = Arrays.asList(NETEASE, KUGOU, MIGU);
        state.success(MIGU, true, 30);
        state.success(KUGOU, true, 300);
        assertEquals(MIGU, state.rank(candidates, true).get(0));
        state.setOrder("kugou,unknown,migu,kugou");
        assertEquals(KUGOU, state.rank(candidates, true).get(0));
        state.failure(KUGOU, true, new IOException("offline"));
        state.failure(KUGOU, true, new IOException("offline"));
        state.success(KUGOU, false, 20);
        assertFalse(state.rank(candidates, true).contains(KUGOU));
        assertTrue(state.rank(candidates, false).contains(KUGOU));
        state.failure(MIGU, false, new SourceHealth.HttpFailure(429, "限流", 300000));
        assertEquals(Arrays.asList(NETEASE), state.rank(candidates, true));
        assertTrue(state.label(MIGU, false).startsWith("限流"));
        clock[0] += 120000;
        assertEquals(KUGOU, state.rank(candidates, true).get(0));
        assertFalse(state.rank(candidates, true).contains(MIGU));
        clock[0] += 190000;
        assertTrue(state.rank(candidates, true).contains(MIGU));
        state.setOrder("");
        assertEquals(NETEASE, state.rank(candidates, false).get(1));
    }

    @Test public void oneUnavailableTrackDoesNotBlockSource() {
        SourceHealth state = new SourceHealth(() -> 0);
        state.failure(NETEASE, true, new MusicApi.NoAudio());
        assertEquals("未检测", state.label(NETEASE, true));
    }
    @Test public void catalogFailureKeepsRateLimitFromPrimaryRequest() {
        SourceHealth state = new SourceHealth(() -> 1000);
        IOException fallback = new IOException("没有可用的备用目录");
        fallback.addSuppressed(new SourceHealth.HttpFailure(429, "限流", 420000));
        state.failure(NETEASE, false, fallback);
        assertEquals("限流 420秒", state.label(NETEASE, false));
        assertTrue(state.rank(Arrays.asList(NETEASE), true).isEmpty());
    }

    @Test public void noRetryHeaderStillCoolsDownRateLimitedSource() {
        SourceHealth state = new SourceHealth(() -> 0);
        state.failure(JOOX, true, new SourceHealth.HttpFailure(429, "限流", 0));
        assertTrue(state.rank(Arrays.asList(JOOX), true).isEmpty());
    }
}
