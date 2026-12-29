package org.gdmusic.android;

import static org.junit.Assert.*;
import org.junit.Test;

public class PlaybackPassTest {
    @Test public void queueFailuresStopAtFirstRepeatedItem() {
        PlaybackPass pass = new PlaybackPass();
        assertFalse(pass.advance("only", "only"));
        pass.reset();
        assertTrue(pass.advance("first", "second"));
        assertTrue(pass.advance("second", "third"));
        assertFalse(pass.advance("third", "first"));
        pass.reset();
        assertTrue(pass.advance("third", "first"));
        assertFalse(pass.advance("first", null));
    }
}
