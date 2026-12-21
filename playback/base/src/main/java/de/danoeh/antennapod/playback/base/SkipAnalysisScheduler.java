package de.danoeh.antennapod.playback.base;

import android.content.Context;

public abstract class SkipAnalysisScheduler {
    private static SkipAnalysisScheduler instance;

    public static SkipAnalysisScheduler get() {
        return instance;
    }

    public static void setImpl(SkipAnalysisScheduler scheduler) {
        instance = scheduler;
    }

    public abstract void enqueue(Context context, long mediaId);

    public abstract void remove(Context context, long mediaId, String feedId, String episodeId);

    public boolean hasEnabledRules(Context context, String feedId) {
        return true;
    }

    public void removeFeed(Context context, String feedId) {
    }

    public void enqueueFeed(Context context, long feedId) {
    }
}
