package org.gdmusic.android;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;
import java.nio.ByteBuffer;

@OptIn(markerClass = UnstableApi.class)
final class ToneProcessor extends BaseAudioProcessor {
    private volatile String requested = PlaybackOptions.NEUTRAL;
    private String active;
    private ToneFilter filter;
    private int channel;

    void change(String value) { requested = value; }

    @Override protected AudioFormat onConfigure(AudioFormat input) {
        return input.encoding == C.ENCODING_PCM_16BIT ? input : AudioFormat.NOT_SET;
    }

    @Override protected void onFlush() {
        filter = null;
        channel = 0;
    }

    @Override public void queueInput(ByteBuffer input) {
        String setting = requested;
        if (filter == null || !setting.equals(active)) {
            filter = new ToneFilter(inputAudioFormat.sampleRate, inputAudioFormat.channelCount,
                    PlaybackOptions.bands(setting));
            active = setting;
        }
        ByteBuffer output = replaceOutputBuffer(input.remaining());
        if (filter.neutral()) {
            output.put(input);
        } else {
            while (input.remaining() >= 2) {
                output.putShort(filter.sample(input.getShort(), channel));
                if (++channel == inputAudioFormat.channelCount) channel = 0;
            }
        }
        output.flip();
    }
}
