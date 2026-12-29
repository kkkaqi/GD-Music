package org.gdmusic.android;

final class PlaybackOptions {
    static final int[] FREQUENCIES = {60, 250, 1000, 4000, 12000};
    static final String NEUTRAL = "0,0,0,0,0";

    static int[] bands(String setting) {
        int[] result = new int[FREQUENCIES.length];
        if (setting == null) return result;
        String[] values = setting.split(",", -1);
        if (values.length != result.length) return result;
        try {
            for (int i = 0; i < result.length; i++)
                result[i] = Math.max(-10, Math.min(10, Integer.parseInt(values[i])));
            return result;
        } catch (NumberFormatException invalid) {
            return new int[result.length];
        }
    }

    static String encode(int[] bands) {
        var out = new StringBuilder();
        for (int band : bands) {
            if (out.length() > 0) out.append(',');
            out.append(band);
        }
        return out.toString();
    }

    static float gain(long positionMs, long durationMs, int fadeSeconds) {
        if (fadeSeconds <= 0) return 1;
        long edge = Math.min(10, fadeSeconds) * 1000L;
        if (durationMs > 0) {
            edge = Math.min(edge, Math.max(1, durationMs / 2));
            positionMs = Math.min(positionMs, durationMs - positionMs);
        }
        return Math.min(1, Math.max(0, positionMs / (float) edge));
    }

    static boolean expired(long deadline, long now) { return deadline > 0 && deadline <= now; }
}
