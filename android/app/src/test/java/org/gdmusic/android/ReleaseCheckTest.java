package org.gdmusic.android;

import org.junit.Test;
import static org.junit.Assert.*;

public class ReleaseCheckTest {
    @Test public void ordersStableVersionComponentsAndRejectsUntrustedTags() throws Exception {
        var update = ReleaseCheck.parse("1.2.9", "{\"tag_name\":\"v1.2.10\",\"html_url\":\"http://example.org\"}");
        assertTrue(update.available());
        assertEquals("https://github.com/kkkaqi/GD-Music/releases/tag/v1.2.10", update.url());
        assertFalse(ReleaseCheck.parse("1.2.10", "{\"tag_name\":\"1.2.9\"}").available());
        assertFalse(ReleaseCheck.parse("1.2.10", "{\"tag_name\":\"v1.2.10\"}").available());
        for (String raw : new String[]{"{}", "{\"tag_name\":\"v9.9.9-rc\"}", "{\"tag_name\":\"v3.0.0\",\"draft\":true}",
                "{\"tag_name\":\"v3.0.0\",\"prerelease\":true}", "{\"tag_name\":\"v1.2.3/..\"}"})
            assertThrows(org.json.JSONException.class, () -> ReleaseCheck.parse("1.0.0", raw));
    }

    @Test public void automaticChecksAreAtMostDaily() {
        assertFalse(ReleaseCheck.due(10000, 20000));
        assertTrue(ReleaseCheck.due(10000, 86410000));
        assertTrue(ReleaseCheck.due(20000, 10000));
    }
}
