package org.gdmusic.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import androidx.annotation.OptIn;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;

/** 计时和音量属于后台播放服务，不依赖 Activity 是否可见。 */
@OptIn(markerClass = UnstableApi.class)
final class PlaybackEffects implements Player.Listener, SharedPreferences.OnSharedPreferenceChangeListener {
    private final ExoPlayer player;
    private final ToneProcessor processor;
    private final SharedPreferences prefs;
    private final Handler handler;
    private final Runnable timer = this::sleep;
    private final Runnable envelope = this::adjust;
    private int fade;
    private boolean closed;

    PlaybackEffects(Context context, ExoPlayer player, ToneProcessor processor) {
        this.player = player;
        this.processor = processor;
        this.prefs = context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE);
        this.handler = new Handler(player.getApplicationLooper());
        player.addListener(this);
        prefs.registerOnSharedPreferenceChangeListener(this);
        onSharedPreferenceChanged(prefs, null);
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences settings, String key) {
        if (closed) return;
        if (key == null || key.equals("equalizer"))
            processor.change(MusicSettings.text(prefs, "equalizer", PlaybackOptions.NEUTRAL));
        if (key == null || key.equals("gapless")) {
            player.setPreloadConfiguration(MusicSettings.flag(prefs, "gapless", false)
                    ? new ExoPlayer.PreloadConfiguration(4_000_000L) : ExoPlayer.PreloadConfiguration.DEFAULT);
        }
        if (key == null || key.equals("sleepAt")) sleep();
        if (key == null || key.equals("fadeSeconds")) {
            fade = MusicSettings.fade(prefs);
            adjust();
        }
    }

    private void sleep() {
        handler.removeCallbacks(timer);
        long deadline = MusicSettings.deadline(prefs);
        if (deadline <= 0) return;
        long now = System.currentTimeMillis();
        if (PlaybackOptions.expired(deadline, now)) {
            player.pause();
            prefs.edit().remove("sleepAt").apply();
        } else handler.postDelayed(timer, deadline - now);
    }

    private void adjust() {
        handler.removeCallbacks(envelope);
        long pos = player.getCurrentPosition();
        long duration = player.getDuration();
        float gain = PlaybackOptions.gain(pos, duration, fade);
        if (Math.abs(gain - player.getVolume()) > 0.0001f) player.setVolume(gain);
        if (fade <= 0 || !player.isPlaying()) return;
        long untilEnd = duration <= 0 ? Long.MAX_VALUE : duration - pos - fade * 1000L;
        // 只在两端密集更新音量。中段无须轮询，跳转会触发 onPositionDiscontinuity。
        if (gain < 1 || untilEnd <= 40) handler.postDelayed(envelope, 30);
        else if (duration > 0) handler.postDelayed(envelope,
                Math.max(30, (long) (untilEnd / player.getPlaybackParameters().speed)));
    }

    @Override public void onIsPlayingChanged(boolean playing) { adjust(); }
    @Override public void onMediaItemTransition(MediaItem item, int reason) { adjust(); }
    @Override public void onPositionDiscontinuity(Player.PositionInfo oldPosition,
            Player.PositionInfo newPosition, int reason) { adjust(); }
    @Override public void onTimelineChanged(androidx.media3.common.Timeline timeline, int reason) { adjust(); }

    void close() {
        closed = true;
        prefs.unregisterOnSharedPreferenceChangeListener(this);
        player.removeListener(this);
        handler.removeCallbacksAndMessages(null);
    }
}
