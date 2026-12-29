package org.gdmusic.android;

import java.util.ArrayList;

/** 五段峰值均衡器。每声道独立保存二阶滤波状态，跳转后由播放器重置。 */
final class ToneFilter {
    private final Band[] filters;
    private final double preamp;

    ToneFilter(int sampleRate, int channels, int[] gains) {
        var selected = new ArrayList<Band>();
        int headroom = 0;
        for (int i = 0; i < gains.length; i++) {
            double center = PlaybackOptions.FREQUENCIES[i];
            if (gains[i] == 0 || center >= sampleRate * 0.49) continue;
            headroom = Math.max(headroom, gains[i]);
            selected.add(new Band(2 * Math.PI * center / sampleRate, gains[i], channels));
        }
        filters = selected.toArray(new Band[0]);
        preamp = Math.pow(10, -headroom / 20.0);
    }

    boolean neutral() { return filters.length == 0; }

    short sample(short input, int channel) {
        double value = input * preamp;
        for (var filter : filters) value = filter.process(value, channel);
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(value)));
    }

    private static final class Band {
        final double b0, b1, b2, a2;
        final double[] z1, z2;

        Band(double w, int gainDb, int channels) {
            // 与桌面 Web Audio 的 peaking 滤波器保持 Q = 1。
            double a = Math.pow(10, gainDb / 40.0);
            double alpha = Math.sin(w) / 2;
            double scale = 1 / (1 + alpha / a);
            b0 = (1 + alpha * a) * scale;
            b1 = -2 * Math.cos(w) * scale;
            b2 = (1 - alpha * a) * scale;
            a2 = (1 - alpha / a) * scale;
            z1 = new double[channels];
            z2 = new double[channels];
        }

        double process(double input, int c) {
            double out = input * b0 + z1[c];
            z1[c] = b1 * (input - out) + z2[c];
            z2[c] = input * b2 - out * a2;
            return out;
        }
    }
}
