package org.gdmusic.android;

import android.app.Application;

/** 界面和后台播放共享网页会话，首次用到网页音源时才创建。 */
public final class MusicApplication extends Application {
    private WebsiteApi website;

    synchronized WebsiteApi website() {
        if (website == null) website = new WebsiteApi();
        return website;
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN) releaseIdleBrowser();
    }

    private synchronized void releaseIdleBrowser() {
        if (website != null) website.closeIfIdle();
    }
}
