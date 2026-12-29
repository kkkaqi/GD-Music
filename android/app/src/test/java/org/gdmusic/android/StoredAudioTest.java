package org.gdmusic.android;

import java.io.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class StoredAudioTest {
    @Test public void verifiesContentNotJustFileSizeBeforeRemoval() throws Exception {
        byte[] data = {1, 3, 4, 6};
        var output = new ByteArrayOutputStream();
        String mark = StoredAudio.copy(new ByteArrayInputStream(data), output);
        assertArrayEquals(data, output.toByteArray());
        assertEquals(mark, StoredAudio.copy(new ByteArrayInputStream(data), null));
        assertNotEquals(mark, StoredAudio.copy(new ByteArrayInputStream(new byte[]{1, 3, 4, 4}), null));
        assertThrows(IOException.class, () -> StoredAudio.copy(new ByteArrayInputStream(new byte[0]), output));
        assertThrows(IOException.class, () -> StoredAudio.copy(null, output));
    }
}
