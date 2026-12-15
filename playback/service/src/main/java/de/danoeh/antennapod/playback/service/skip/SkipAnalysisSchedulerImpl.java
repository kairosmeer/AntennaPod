package de.danoeh.antennapod.playback.service.skip;

import android.content.Context;

import androidx.work.BackoffPolicy;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;

import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.playback.base.SkipAnalysisScheduler;
import de.danoeh.antennapod.storage.database.DBReader;

import java.util.concurrent.TimeUnit;

public class SkipAnalysisSchedulerImpl extends SkipAnalysisScheduler {
    private static final String WORK_NAME_PREFIX = "audioSkipAnalysis:";

    @Override
    public void enqueue(Context context, long mediaId) {
        FeedMedia media = DBReader.getFeedMedia(mediaId);
        if (media != null && media.getItem() != null && media.getItem().getFeed() != null
                && !hasEnabledRules(context, String.valueOf(media.getItem().getFeed().getId()))) {
            return;
        }
        SkipAnalysisWorker.clearRetryCounts(context, mediaId);
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(SkipAnalysisWorker.class)
                .setInputData(new Data.Builder()
                        .putLong(SkipAnalysisWorker.WORK_DATA_MEDIA_ID, mediaId)
                        .build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build();
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME_PREFIX + mediaId,
                ExistingWorkPolicy.REPLACE, request);
    }

    @Override
    public void remove(Context context, long mediaId, String feedId, String episodeId) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME_PREFIX + mediaId);
        SkipAnalysisWorker.clearRetryCounts(context, mediaId);
        SkipManager.getInstance(context).removeAnalysis(feedId, episodeId);
    }

    @Override
    public boolean hasEnabledRules(Context context, String feedId) {
        return SkipManager.getInstance(context).hasEnabledRules(feedId);
    }

    @Override
    public void removeFeed(Context context, String feedId) {
        SkipManager.getInstance(context).deleteRulesForFeed(feedId);
    }
}
