package org.gdmusic.android;

import org.junit.Test;
import static org.junit.Assert.*;

public class PlaybackOptionsTest {
    @Test public void fadeIsBoundedAndShortTracksGetFullVolumeAtMidpoint() {
        assertEquals(1f, PlaybackOptions.gain(0, 10000, 0), .001f);
        assertEquals(0f, PlaybackOptions.gain(0, 10000, 3), .001f);
        assertEquals(1f, PlaybackOptions.gain(1500, 3000, 5), .001f);
        assertEquals(1f, PlaybackOptions.gain(80000, -1, 3), .001f);
        assertEquals(.5f, PlaybackOptions.gain(9000, 10000, 2), .001f);
        assertEquals(0f, PlaybackOptions.gain(10100, 10000, 2), .001f);
    }

    @Test public void settingsAreBoundedAndMalformedDataFallsBackToNeutral() {
        assertArrayEquals(new int[]{10, -10, 0, 1, 3}, PlaybackOptions.bands("90,-16,0,1,3"));
        assertArrayEquals(new int[5], PlaybackOptions.bands("1,not-a-number,1,1,1"));
        assertArrayEquals(new int[5], PlaybackOptions.bands("0,0"));
        assertFalse(PlaybackOptions.expired(0, 10000));
        assertFalse(PlaybackOptions.expired(10001, 10000));
        assertTrue(PlaybackOptions.expired(10000, 10000));
    }

    @Test public void equalizerSeparatesChannelsPreservesNeutralAndDoesNotWrap() {
        var flat = new ToneFilter(44100, 2, new int[5]);
        assertEquals((short)-32768, flat.sample((short)-32768, 0));
        var eq = new ToneFilter(44100, 2, new int[]{0,0,-10,0,0});
        double rms = 0, input = 0;
        for (int n = 0; n < 4410; n++) {
            short raw = (short)(Math.sin(n * 2 * Math.PI * 1000 / 44100) * 22000);
            short filtered = eq.sample(raw, 0);
            assertEquals(0, eq.sample((short)0, 1));
            input += (double)raw * raw;
            rms += (double)filtered * filtered;
        }
        assertTrue(rms / input < .2);
        var boost = new ToneFilter(8000, 1, new int[]{10,10,10,10,10});
        assertTrue(boost.sample(Short.MAX_VALUE, 0) > 0);
    }
}
