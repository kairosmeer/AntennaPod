package de.danoeh.antennapod.playback.service.skip;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.storage.database.DBReader;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class SkipAnalysisWorker extends Worker {
    public static final String WORK_DATA_MEDIA_ID = "media_id";
    public static final String WORK_DATA_FEED_ID = "feed_id";
    private static final long RUN_BUDGET_MS = TimeUnit.MINUTES.toMillis(4);
    private static final int MAX_RETRIES = 3;
    private static final String RETRY_PREFERENCES = "audio_skip_analysis_retries";
    private static final String ERROR_RETRY_PREFIX = "error:";
    private static final String INPUT_RETRY_PREFIX = "input:";

    private volatile SkipTask task;

    private enum EpisodeOutcome {
        COMPLETED,
        ERROR,
        CANCELLED,
        BUDGET_OR_STOPPED
    }

    public SkipAnalysisWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        long feedId = getInputData().getLong(WORK_DATA_FEED_ID, 0);
        if (feedId > 0) {
            return analyzeFeed(feedId);
        }
        long mediaId = getInputData().getLong(WORK_DATA_MEDIA_ID, 0);
        return analyzeMedia(mediaId);
    }

    private Result analyzeMedia(long mediaId) {
        FeedMedia media = DBReader.getFeedMedia(mediaId);
        if (media == null) {
            return Result.success();
        }
        SkipManager manager = SkipManager.getInstance(getApplicationContext());
        if (media.getItem() != null && media.getItem().getFeed() != null
                && !manager.hasEnabledRules(String.valueOf(media.getItem().getFeed().getId()))) {
            clearRetryCounts(getApplicationContext(), mediaId);
            return Result.success();
        }
        if (!media.localFileAvailable() || media.getItem() == null || media.getItem().getFeed() == null) {
            return retryWithCount(INPUT_RETRY_PREFIX, mediaId) ? Result.retry() : Result.failure();
        }
        Uri audioUri = Uri.parse(media.getLocalFileUrl());
        long durationMs = media.getDuration();
        if (durationMs <= 0) {
            durationMs = SkipAudioDecoder.probeDurationMs(getApplicationContext(), audioUri);
        }
        if (durationMs <= 0) {
            return retryWithCount(INPUT_RETRY_PREFIX, mediaId) ? Result.retry() : Result.failure();
        }

        String feedId = String.valueOf(media.getItem().getFeed().getId());
        String episodeId = String.valueOf(media.getItem().getId());
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RUN_BUDGET_MS);
        EpisodeOutcome outcome = runEpisode(manager, feedId, episodeId, audioUri, durationMs, deadline);
        if (outcome == EpisodeOutcome.BUDGET_OR_STOPPED || outcome == EpisodeOutcome.CANCELLED) {
            return Result.retry();
        }
        if (outcome == EpisodeOutcome.COMPLETED) {
            clearRetryCounts(getApplicationContext(), mediaId);
            return Result.success();
        }
        return retryWithCount(ERROR_RETRY_PREFIX, mediaId) ? Result.retry() : Result.failure();
    }

    private Result analyzeFeed(long feedId) {
        SkipManager manager = SkipManager.getInstance(getApplicationContext());
        String feedKey = String.valueOf(feedId);
        if (!manager.hasEnabledRules(feedKey)) {
            return Result.success();
        }
        Feed feed = DBReader.getFeed(feedId, false, 0, 0);
        if (feed == null) {
            return Result.success();
        }
        List<FeedItem> downloaded = DBReader.getFeedItemList(feed,
                new FeedItemFilter(FeedItemFilter.DOWNLOADED), SortOrder.DATE_NEW_OLD, 0, Integer.MAX_VALUE);
        if (getRunAttemptCount() == 0) {
            for (FeedItem item : downloaded) {
                if (item.getMedia() != null) {
                    clearRetryCounts(getApplicationContext(), item.getMedia().getId());
                }
            }
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RUN_BUDGET_MS);
        boolean shouldRetry = false;
        for (FeedItem item : downloaded) {
            if (isStopped() || System.nanoTime() >= deadline) {
                return Result.retry();
            }
            if (!manager.hasEnabledRules(feedKey)) {
                return Result.success();
            }
            FeedMedia media = item.getMedia();
            if (media == null || !media.localFileAvailable()) {
                continue;
            }
            long mediaId = media.getId();
            String episodeId = String.valueOf(item.getId());
            Uri audioUri = Uri.parse(media.getLocalFileUrl());
            if (manager.hasCompletedAnalysis(feedKey, episodeId, audioUri)) {
                clearRetryCounts(getApplicationContext(), mediaId);
                continue;
            }
            if (hasExhaustedRetries(ERROR_RETRY_PREFIX, mediaId)
                    || hasExhaustedRetries(INPUT_RETRY_PREFIX, mediaId)) {
                continue;
            }
            long durationMs = media.getDuration();
            if (durationMs <= 0) {
                durationMs = SkipAudioDecoder.probeDurationMs(getApplicationContext(), audioUri);
            }
            if (durationMs <= 0) {
                if (retryWithCount(INPUT_RETRY_PREFIX, mediaId)) {
                    shouldRetry = true;
                }
                continue;
            }
            EpisodeOutcome outcome = runEpisode(manager, feedKey, episodeId, audioUri, durationMs, deadline);
            if (outcome == EpisodeOutcome.BUDGET_OR_STOPPED) {
                return Result.retry();
            }
            if (outcome == EpisodeOutcome.COMPLETED) {
                clearRetryCounts(getApplicationContext(), mediaId);
            } else if (outcome == EpisodeOutcome.ERROR) {
                if (retryWithCount(ERROR_RETRY_PREFIX, mediaId)) {
                    shouldRetry = true;
                }
            } else if (outcome == EpisodeOutcome.CANCELLED) {
                if (isStopped()) {
                    return Result.retry();
                }
                FeedMedia fresh = DBReader.getFeedMedia(mediaId);
                if (fresh != null && fresh.localFileAvailable() && manager.hasEnabledRules(feedKey)) {
                    shouldRetry = true;
                }
            }
        }
        return shouldRetry ? Result.retry() : Result.success();
    }

    private EpisodeOutcome runEpisode(SkipManager manager, String feedId, String episodeId,
                                      Uri audioUri, long durationMs, long deadline) {
        CountDownLatch completion = new CountDownLatch(1);
        AtomicReference<SkipAnalysisStatus> status = new AtomicReference<>();
        SkipTask currentTask = manager.analyze(feedId, episodeId, audioUri, durationMs, 0,
                SkipPriority.BACKGROUND);
        task = currentTask;
        if (isStopped()) {
            currentTask.cancel();
            task = null;
            return EpisodeOutcome.BUDGET_OR_STOPPED;
        }
        SkipSubscription subscription = manager.observe(feedId, episodeId, snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.READY
                    || snapshot.status == SkipAnalysisStatus.NO_MATCHES
                    || snapshot.status == SkipAnalysisStatus.ERROR
                    || snapshot.status == SkipAnalysisStatus.DOWNLOAD_REQUIRED
                    || snapshot.status == SkipAnalysisStatus.NOT_ANALYZED) {
                status.set(snapshot.status);
                completion.countDown();
            }
        });
        try {
            while (!completion.await(1, TimeUnit.SECONDS)) {
                if (isStopped() || System.nanoTime() >= deadline) {
                    currentTask.cancel();
                    return EpisodeOutcome.BUDGET_OR_STOPPED;
                }
                if (currentTask.isCancelled()) {
                    return EpisodeOutcome.CANCELLED;
                }
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            currentTask.cancel();
            return EpisodeOutcome.BUDGET_OR_STOPPED;
        } finally {
            subscription.close();
            task = null;
        }

        if (isStopped()) {
            return EpisodeOutcome.BUDGET_OR_STOPPED;
        }
        if (currentTask.isCancelled() || status.get() == SkipAnalysisStatus.NOT_ANALYZED) {
            return EpisodeOutcome.CANCELLED;
        }
        return status.get() == SkipAnalysisStatus.ERROR ? EpisodeOutcome.ERROR : EpisodeOutcome.COMPLETED;
    }

    static void clearRetryCounts(Context context, long mediaId) {
        context.getSharedPreferences(RETRY_PREFERENCES, Context.MODE_PRIVATE)
                .edit()
                .remove(ERROR_RETRY_PREFIX + mediaId)
                .remove(INPUT_RETRY_PREFIX + mediaId)
                .apply();
    }

    private boolean hasExhaustedRetries(String prefix, long mediaId) {
        SharedPreferences preferences = getApplicationContext()
                .getSharedPreferences(RETRY_PREFERENCES, Context.MODE_PRIVATE);
        return preferences.getInt(prefix + mediaId, 0) > MAX_RETRIES;
    }

    private boolean retryWithCount(String prefix, long mediaId) {
        String key = prefix + mediaId;
        SharedPreferences preferences = getApplicationContext()
                .getSharedPreferences(RETRY_PREFERENCES, Context.MODE_PRIVATE);
        int retries = preferences.getInt(key, 0);
        if (retries >= MAX_RETRIES) {
            preferences.edit().putInt(key, MAX_RETRIES + 1).apply();
            return false;
        }
        preferences.edit().putInt(key, retries + 1).apply();
        return true;
    }

    @Override
    public void onStopped() {
        SkipTask current = task;
        if (current != null) {
            current.cancel();
        }
        super.onStopped();
    }
}
