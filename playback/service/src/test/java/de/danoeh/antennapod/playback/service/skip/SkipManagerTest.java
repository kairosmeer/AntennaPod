package de.danoeh.antennapod.playback.service.skip;

import android.content.Context;
import android.net.Uri;
import androidx.test.core.app.ApplicationProvider;
import androidx.work.Configuration;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.storage.database.PodDBAdapter;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class SkipManagerTest {
    @Test
    public void draftDoesNotPersistInvalidPlaceholder() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.getInstance(context);
        String feedId = UUID.randomUUID().toString();
        SkipRule draft = manager.createRule(feedId, "Intro", SkipRule.Type.FIXED);
        assertEquals("Intro", draft.name);
        assertTrue(manager.getRulesOrThrow(feedId).isEmpty());
    }

    @Test
    public void ruleInvalidationNotifiesObserverAndAllowsSynchronousRestart() throws Exception {
        assertInvalidationRestart(Uri.parse("/missing-but-unused-for-disabled-rules.mp3"));
    }

    @Test
    public void contentRuleInvalidationRestartsWithoutStartupInvalidationLoop() throws Exception {
        assertInvalidationRestart(Uri.parse("content://skip-tests/disabled-episode"));
    }

    @Test
    public void streamingRuleInvalidationRestartsWithoutSourceIdentity() throws Exception {
        assertInvalidationRestart(Uri.parse("skip-cache://skip-tests-disabled-episode"));
    }

    private static void assertInvalidationRestart(Uri source) throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.getInstance(context);
        String feedId = UUID.randomUUID().toString();
        SkipRule rule = disabledRule();
        manager.saveRule(feedId, rule);
        CountDownLatch firstReady = new CountDownLatch(1);
        CountDownLatch restartedReady = new CountDownLatch(1);
        CountDownLatch deletedReady = new CountDownLatch(1);
        AtomicInteger invalidations = new AtomicInteger();
        AtomicReference<SkipTask> restarted = new AtomicReference<>();
        try (SkipSubscription subscription = manager.observe(feedId, "episode", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.NOT_ANALYZED) {
                invalidations.incrementAndGet();
                SkipTask previous = restarted.get();
                if (previous != null) {
                    previous.cancel();
                }
                restarted.set(manager.analyze(feedId, "episode", source, 60_000, 0, SkipPriority.HIGH));
            } else if (snapshot.status == SkipAnalysisStatus.NO_MATCHES) {
                if (snapshot.rulesRevision == 1) {
                    firstReady.countDown();
                } else if (snapshot.rulesRevision == 2) {
                    restartedReady.countDown();
                } else if (snapshot.rulesRevision == 3) {
                    deletedReady.countDown();
                }
            }
        })) {
            SkipTask first = manager.analyze(feedId, "episode", source, 60_000, 0, SkipPriority.HIGH);
            assertTrue(firstReady.await(5, TimeUnit.SECONDS));
            assertEquals(0, invalidations.get());
            assertSame(first, manager.analyze(feedId, "episode", source, 60_000, 20_000, SkipPriority.HIGH));
            manager.saveRule(feedId, rule);
            assertTrue(first.isCancelled());
            assertNotSame(first, restarted.get());
            assertTrue(restartedReady.await(5, TimeUnit.SECONDS));
            assertEquals(2, manager.getSnapshot(feedId, "episode").rulesRevision);
            assertEquals(1, invalidations.get());
            manager.deleteRule(feedId, rule.id);
            assertTrue(deletedReady.await(5, TimeUnit.SECONDS));
            assertEquals(2, invalidations.get());
            assertSame(restarted.get(), manager.analyze(feedId, "episode", source, 60_000, 40_000,
                    SkipPriority.CURRENT_PLAYBACK));
        }
    }

    @Test
    public void contentReplacementFromCallbackDoesNotInterruptReplacementOrPublishOldCompletion() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.getInstance(context);
        String feedId = UUID.randomUUID().toString();
        manager.saveRule(feedId, disabledRule());
        Uri source = Uri.parse("content://skip-tests/replacement");
        AtomicBoolean replace = new AtomicBoolean(true);
        AtomicBoolean interrupted = new AtomicBoolean();
        AtomicInteger completions = new AtomicInteger();
        AtomicReference<SkipTask> replacement = new AtomicReference<>();
        CountDownLatch ready = new CountDownLatch(1);
        try (SkipSubscription subscription = manager.observe(feedId, "episode", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.ANALYZING && replace.compareAndSet(true, false)) {
                replacement.set(manager.analyze(feedId, "episode", source, 60_000, 0, SkipPriority.HIGH));
                interrupted.set(Thread.currentThread().isInterrupted());
            } else if (snapshot.status == SkipAnalysisStatus.NO_MATCHES) {
                completions.incrementAndGet();
                ready.countDown();
            }
        })) {
            SkipTask first = manager.analyze(feedId, "episode", source, 60_000, 0, SkipPriority.HIGH);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            assertTrue(first.isCancelled());
            assertNotSame(first, replacement.get());
            assertFalse(interrupted.get());
            assertFalse(replacement.get().isCancelled());
            assertTrue(replacement.get().isDone());
            assertEquals(1, completions.get());
            first.cancel();
            assertFalse(replacement.get().isCancelled());
        }
    }

    @Test
    public void cancellationDuringPublicationStopsRemainingCallbacks() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.getInstance(context);
        String feedId = UUID.randomUUID().toString();
        AtomicReference<SkipTask> task = new AtomicReference<>();
        AtomicInteger laterCallbacks = new AtomicInteger();
        CountDownLatch cancelled = new CountDownLatch(1);
        try (SkipSubscription first = manager.observe(feedId, "episode", snapshot -> {
            task.get().cancel();
            cancelled.countDown();
        }); SkipSubscription second = manager.observe(feedId, "episode", snapshot -> {
            laterCallbacks.incrementAndGet();
        })) {
            synchronized (manager) {
                task.set(manager.analyze(feedId, "episode", Uri.parse("content://skip-tests/cancelled"),
                        60_000, 0, SkipPriority.HIGH));
                assertEquals(SkipAnalysisStatus.ANALYZING, manager.getSnapshot(feedId, "episode").status);
            }
            assertTrue(cancelled.await(5, TimeUnit.SECONDS));
            synchronized (manager) {
                assertEquals(0, laterCallbacks.get());
                assertTrue(task.get().isCancelled());
            }
        }
    }

    @Test
    public void activeFileRequestsShareTaskWithoutReentrantStartupCallback() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.getInstance(context);
        String feedId = UUID.randomUUID().toString();
        Uri source = Uri.parse("/skip-tests/shared.mp3");
        CountDownLatch ready = new CountDownLatch(1);
        try (SkipSubscription subscription = manager.observe(feedId, "episode", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.NO_MATCHES) {
                ready.countDown();
            }
        })) {
            SkipTask first;
            synchronized (manager) {
                first = manager.analyze(feedId, "episode", source, 60_000, 0, SkipPriority.HIGH);
                assertSame(first, manager.analyze(feedId, "episode", source, 60_000, 25_000,
                        SkipPriority.CURRENT_PLAYBACK));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            assertSame(first, manager.analyze(feedId, "episode", source, 60_000, 40_000,
                    SkipPriority.CURRENT_PLAYBACK));
        }
    }

    @Test
    public void completedBackgroundFileAnalysisIsReusedByPlayback() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.getInstance(context);
        String feedId = UUID.randomUUID().toString();
        Uri source = Uri.parse("/skip-tests/background-analysis.mp3");
        CountDownLatch ready = new CountDownLatch(1);
        AtomicInteger analyzingCount = new AtomicInteger();
        try (SkipSubscription subscription = manager.observe(feedId, "episode", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.ANALYZING) {
                analyzingCount.incrementAndGet();
            } else if (snapshot.status == SkipAnalysisStatus.NO_MATCHES) {
                ready.countDown();
            }
        })) {
            SkipTask background = manager.analyze(feedId, "episode", source, 60_000, 0,
                    SkipPriority.BACKGROUND);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            assertTrue(background.isDone());
            SkipTask playback = manager.analyzeForPlayback(feedId, "episode", source, 60_000, 0,
                    SkipPriority.CURRENT_PLAYBACK);
            assertTrue(playback.isDone());
            assertFalse(playback.isCancelled());
            assertSame(playback, manager.analyzeForPlayback(feedId, "episode", source, 60_000, 0,
                    SkipPriority.CURRENT_PLAYBACK));
            assertEquals(1, analyzingCount.get());
        }
    }

    @Test
    public void backgroundCancelDoesNotCancelPromotedOrOwnedPlaybackTask() {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.getInstance(context);
        String feedId = UUID.randomUUID().toString();
        Uri source = Uri.parse("/skip-tests/background-promoted.mp3");
        synchronized (manager) {
            SkipTask background = manager.analyze(feedId, "episode", source, 60_000, 0,
                    SkipPriority.BACKGROUND);
            SkipTask playback = manager.analyzeForPlayback(feedId, "episode", source, 60_000, 0,
                    SkipPriority.CURRENT_PLAYBACK);
            assertFalse(background.cancel());
            assertFalse(playback.isCancelled());
            assertTrue(background.isCancelled());

            SkipTask secondBackground = manager.analyze(feedId, "episode", source, 60_000, 0,
                    SkipPriority.BACKGROUND);
            assertFalse(secondBackground.cancel());
            assertFalse(playback.isCancelled());
            playback.cancel();
            assertTrue(playback.isCancelled());
        }
    }

    @Test
    public void backgroundCancelStillCancelsUnpromotedBackgroundTask() {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.getInstance(context);
        String feedId = UUID.randomUUID().toString();
        Uri source = Uri.parse("/skip-tests/background-unpromoted.mp3");
        synchronized (manager) {
            SkipTask background = manager.analyze(feedId, "episode", source, 60_000, 0,
                    SkipPriority.BACKGROUND);
            assertTrue(background.cancel());
            assertTrue(background.isCancelled());
        }
    }

    @Test
    public void hasEnabledRulesTracksEnabledState() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.getInstance(context);
        String feedId = UUID.randomUUID().toString();
        assertFalse(manager.hasEnabledRules(feedId));
        SkipRule rule = disabledRule();
        manager.saveRule(feedId, rule);
        assertFalse(manager.hasEnabledRules(feedId));
        manager.saveRule(feedId, rule.withEnabled(true));
        assertTrue(manager.hasEnabledRules(feedId));
        manager.deleteRule(feedId, rule.id);
        assertFalse(manager.hasEnabledRules(feedId));
    }

    @Test
    public void getRulesUsesInMemoryCacheAndDeleteRulesForFeedClearsDiskAndCache() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.createForTest(context);
        String feedId = UUID.randomUUID().toString();
        SkipRule rule = disabledRule().withEnabled(true);
        manager.saveRule(feedId, rule);

        File storeFile = new File(new File(context.getFilesDir(), "skip-rules"),
                SkipStorageKey.digest(feedId) + ".json");
        assertTrue(storeFile.exists());
        assertTrue(storeFile.delete());
        assertEquals(1, manager.getRules(feedId).size());

        manager.saveRule(feedId, rule);
        assertTrue(storeFile.exists());
        manager.deleteRulesForFeed(feedId);
        assertTrue(manager.getRules(feedId).isEmpty());
        assertFalse(storeFile.exists());
        assertTrue(new SkipRuleStore(context).read(feedId).rules.isEmpty());
    }

    @Test
    public void saveAndDeleteRuleRecoverFromCorruptAndUnsupportedStoreFiles() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.createForTest(context);
        File rulesDir = new File(context.getFilesDir(), "skip-rules");

        String corruptFeedId = UUID.randomUUID().toString();
        File corruptFile = new File(rulesDir, SkipStorageKey.digest(corruptFeedId) + ".json");
        try (FileOutputStream output = new FileOutputStream(corruptFile)) {
            output.write("{corrupt json".getBytes(StandardCharsets.UTF_8));
        }
        SkipRule rule = disabledRule().withEnabled(true);
        manager.saveRule(corruptFeedId, rule);
        assertEquals(1, manager.getRulesOrThrow(corruptFeedId).size());
        assertEquals(rule.id, new SkipRuleStore(context).read(corruptFeedId).rules.get(0).id);

        String legacyFeedId = UUID.randomUUID().toString();
        File legacyFile = new File(rulesDir, SkipStorageKey.digest(legacyFeedId) + ".json");
        try (FileOutputStream output = new FileOutputStream(legacyFile)) {
            output.write("{\"version\":1,\"rules\":[]}".getBytes(StandardCharsets.UTF_8));
        }
        manager.deleteRule(legacyFeedId, "missing");
        assertTrue(manager.getRulesOrThrow(legacyFeedId).isEmpty());
        assertTrue(new SkipRuleStore(context).read(legacyFeedId).rules.isEmpty());
    }

    @Test
    public void schedulerSkipsEnqueueWithoutEnabledRulesAndDeletesRulesOnRemoveFeed() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        UserPreferences.init(context);
        PodDBAdapter.init(context);
        PodDBAdapter.deleteDatabase();
        Feed feed = new Feed("https://example.com/feed.xml", null, "Test Feed");
        FeedItem item = new FeedItem(0, "Episode", "guid-1", "https://example.com/ep1",
                new Date(), FeedItem.UNPLAYED, feed);
        FeedMedia media = new FeedMedia(item, "https://example.com/ep1.mp3", 1024, "audio/mpeg");
        item.setMedia(media);
        feed.setItems(new ArrayList<>(Collections.singletonList(item)));
        PodDBAdapter adapter = PodDBAdapter.getInstance();
        adapter.open();
        adapter.setCompleteFeed(feed);
        adapter.close();

        SkipAnalysisSchedulerImpl scheduler = new SkipAnalysisSchedulerImpl();
        String feedId = String.valueOf(feed.getId());
        assertFalse(scheduler.hasEnabledRules(context, feedId));
        scheduler.enqueue(context, media.getId());

        SkipManager manager = SkipManager.getInstance(context);
        manager.saveRule(feedId, disabledRule().withEnabled(true));
        assertTrue(scheduler.hasEnabledRules(context, feedId));
        scheduler.removeFeed(context, feedId);
        assertFalse(scheduler.hasEnabledRules(context, feedId));
    }

    @Test
    public void schedulerEnqueuesDownloadedEpisodesAndFeedEpisodesWithWorkManager() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        UserPreferences.init(context);
        PodDBAdapter.init(context);
        PodDBAdapter.deleteDatabase();
        try {
            WorkManager.initialize(context, new Configuration.Builder().build());
        } catch (IllegalStateException alreadyInitialized) {
        }
        File downloadedFile = new File(context.getCacheDir(), "sched-" + UUID.randomUUID() + ".mp3");
        assertTrue(downloadedFile.createNewFile());
        try {
            Feed feed = new Feed("https://example.com/sched-feed.xml", null, "Sched Feed");
            FeedItem downloadedItem = new FeedItem(0, "Downloaded", "sched-1", "https://example.com/ep1",
                    new Date(), FeedItem.UNPLAYED, feed);
            FeedMedia downloadedMedia = new FeedMedia(downloadedItem, "https://example.com/ep1.mp3",
                    1024, "audio/mpeg");
            downloadedMedia.setDownloaded(true, System.currentTimeMillis());
            downloadedMedia.setLocalFileUrl(downloadedFile.getAbsolutePath());
            downloadedItem.setMedia(downloadedMedia);

            FeedItem streamedItem = new FeedItem(0, "Streamed", "sched-2", "https://example.com/ep2",
                    new Date(), FeedItem.UNPLAYED, feed);
            FeedMedia streamedMedia = new FeedMedia(streamedItem, "https://example.com/ep2.mp3",
                    1024, "audio/mpeg");
            streamedItem.setMedia(streamedMedia);

            feed.setItems(new ArrayList<>(Arrays.asList(downloadedItem, streamedItem)));
            PodDBAdapter adapter = PodDBAdapter.getInstance();
            adapter.open();
            adapter.setCompleteFeed(feed);
            adapter.close();

            String feedId = String.valueOf(feed.getId());
            SkipManager manager = SkipManager.getInstance(context);
            manager.saveRule(feedId, disabledRule().withEnabled(true));

            SkipAnalysisSchedulerImpl scheduler = new SkipAnalysisSchedulerImpl();
            scheduler.enqueueFeed(context, feed.getId());

            WorkManager workManager = WorkManager.getInstance(context);
            assertEquals(1, workManager.getWorkInfosForUniqueWork(
                    "audioSkipAnalysisFeed:" + feed.getId()).get(5, TimeUnit.SECONDS).size());
            assertTrue(workManager.getWorkInfosForUniqueWork(
                    "audioSkipAnalysis:" + downloadedMedia.getId()).get(5, TimeUnit.SECONDS).isEmpty());
            assertTrue(workManager.getWorkInfosForUniqueWork(
                    "audioSkipAnalysis:" + streamedMedia.getId()).get(5, TimeUnit.SECONDS).isEmpty());

            scheduler.enqueue(context, downloadedMedia.getId());
            assertEquals(1, workManager.getWorkInfosForUniqueWork(
                    "audioSkipAnalysis:" + downloadedMedia.getId()).get(5, TimeUnit.SECONDS).size());
            scheduler.remove(context, downloadedMedia.getId(), feedId, String.valueOf(downloadedItem.getId()));
            assertEquals(WorkInfo.State.CANCELLED, workManager.getWorkInfosForUniqueWork(
                    "audioSkipAnalysis:" + downloadedMedia.getId()).get(5, TimeUnit.SECONDS).get(0).getState());

            scheduler.removeFeed(context, feedId);
            assertEquals(WorkInfo.State.CANCELLED, workManager.getWorkInfosForUniqueWork(
                    "audioSkipAnalysisFeed:" + feed.getId()).get(5, TimeUnit.SECONDS).get(0).getState());
        } finally {
            assertTrue(downloadedFile.delete());
        }
    }

    @Test
    public void durableAnalysisFilesAreCleanedOnRemoveAnalysisRuleUpdateAndFeedDelete() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.createForTest(context);
        SkipAnalysisCache durable = SkipAnalysisCache.durable(context.getFilesDir());
        String feedId = UUID.randomUUID().toString();
        SkipRule rule = disabledRule().withEnabled(true);
        manager.saveRule(feedId, rule);

        SkipAnalysisCache.Entry rev1Entry = new SkipAnalysisCache.Entry("source:1:1", 1, 60_000,
                Collections.singletonList(new SkipCoverage(0, 60_000)), Collections.emptyList());
        durable.write(feedId, "ep1", rev1Entry);
        durable.write(feedId, "ep2", rev1Entry);
        assertTrue(durable.read(feedId, "ep1") != null);
        assertTrue(durable.read(feedId, "ep2") != null);

        manager.removeAnalysis(feedId, "ep1");
        assertTrue(durable.read(feedId, "ep1") == null);
        assertTrue(durable.read(feedId, "ep2") != null);

        manager.saveRule(feedId, rule);
        assertTrue(durable.read(feedId, "ep2") == null);

        SkipAnalysisCache.Entry rev2Entry = new SkipAnalysisCache.Entry("source:1:1", 2, 60_000,
                Collections.singletonList(new SkipCoverage(0, 60_000)), Collections.emptyList());
        durable.write(feedId, "ep2", rev2Entry);
        assertTrue(durable.read(feedId, "ep2") != null);

        manager.deleteRulesForFeed(feedId);
        assertTrue(durable.read(feedId, "ep2") == null);
    }

    @Test
    public void queuedContentReplacementDropsOldJobCallbacks() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.getInstance(context);
        String feedId = UUID.randomUUID().toString();
        Uri source = Uri.parse("content://skip-tests/queued-replacement");
        CountDownLatch ready = new CountDownLatch(1);
        AtomicInteger analyzing = new AtomicInteger();
        AtomicInteger completed = new AtomicInteger();
        try (SkipSubscription subscription = manager.observe(feedId, "episode", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.ANALYZING) {
                analyzing.incrementAndGet();
            } else if (snapshot.status == SkipAnalysisStatus.NO_MATCHES) {
                completed.incrementAndGet();
                ready.countDown();
            }
        })) {
            SkipTask replacement;
            synchronized (manager) {
                SkipTask original = manager.analyze(feedId, "episode", source, 60_000, 0, SkipPriority.HIGH);
                replacement = manager.analyze(feedId, "episode", source, 60_000, 0, SkipPriority.HIGH);
                assertNotSame(original, replacement);
                assertTrue(original.isCancelled());
                original.cancel();
                assertFalse(replacement.isCancelled());
                assertEquals(0, analyzing.get());
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            assertEquals(1, analyzing.get());
            assertEquals(1, completed.get());
            assertTrue(replacement.isDone());
        }
    }

    private static SkipRule disabledRule() {
        int[] hashes = new int[61];
        Arrays.fill(hashes, 0x456789ab);
        SkipSample sample = new SkipSample("sample", SkipMarker.START, 2_000, 0,
                new AudioFingerprint(8_000, 64, 32, hashes));
        return new SkipRule("rule", "Intro", false, SkipRule.Type.FIXED, 0, 0,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 5_000, 0, 0, Collections.singletonList(sample));
    }
}
