package de.danoeh.antennapod.playback.service.skip;

import android.content.Context;
import android.net.Uri;
import androidx.test.core.app.ApplicationProvider;
import androidx.work.Data;
import androidx.work.ListenableWorker;
import androidx.work.WorkerParameters;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.storage.database.PodDBAdapter;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@RunWith(RobolectricTestRunner.class)
@Config(shadows = SkipAnalysisContinuationTest.AudioDecoderShadow.class)
public class SkipAnalysisContinuationTest {
    private SkipManager manager;
    private SkipRule rule;
    private float[] sampleAudio;
    private final Uri source = Uri.parse("content://skip-tests/repeated-markers");

    @Before
    public void setUp() {
        manager = SkipManager.getInstance(ApplicationProvider.getApplicationContext());
        sampleAudio = new float[16_384];
        Random random = new Random(17);
        for (int index = 0; index < sampleAudio.length; index++) {
            sampleAudio[index] = random.nextFloat() - 0.5f;
        }
        AudioDecoderShadow.audio = new float[60_000 * 8];
        System.arraycopy(sampleAudio, 0, AudioDecoderShadow.audio, 8_000 * 8, sampleAudio.length);
        System.arraycopy(sampleAudio, 0, AudioDecoderShadow.audio, 40_000 * 8, sampleAudio.length);
        AudioDecoderShadow.calls.set(0);
        AudioDecoderShadow.firstWindowCalls.set(0);
        AudioDecoderShadow.sessions.set(0);
        AudioDecoderShadow.closedSessions.set(0);
        AudioDecoderShadow.requests = Collections.synchronizedList(new ArrayList<>());
        AudioDecoderShadow.decoderClosed = new CountDownLatch(1);
        AudioDecoderShadow.incompleteFirstDecode = false;
        AudioDecoderShadow.incompleteAllDecodes = false;
        AudioDecoderShadow.incompleteLaterWindow = false;
        AudioDecoderShadow.incompleteLaterWindowRemaining = 0;
        AudioDecoderShadow.lateStartOnSecondDecode = false;
        AudioDecoderShadow.eofDurationMs = -1;
        AudioDecoderShadow.probedDurationMs = 0;
        AudioDecoderShadow.blockSecondDecode = false;
        AudioDecoderShadow.secondDecodeEntered = null;
        AudioDecoderShadow.secondDecodeRelease = null;
        SkipSample marker = new SkipSample("sample", SkipMarker.START, 2_048, 0,
                SkipFingerprint.fromPcm(sampleAudio, 8_000));
        rule = new SkipRule("rule", "Promotion", true, SkipRule.Type.FIXED, 0, 0,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 5_000, 0, 0, Collections.singletonList(marker));
    }

    @Test
    public void playbackContinuesAfterFirstOccurrenceUntilEpisodeIsCovered() throws Exception {
        String feedId = UUID.randomUUID().toString();
        manager.saveRule(feedId, rule);
        AtomicBoolean partialMatch = new AtomicBoolean();
        AtomicReference<SkipAnalysisSnapshot> result = new AtomicReference<>();
        CountDownLatch completed = new CountDownLatch(1);
        try (SkipSubscription subscription = manager.observe(feedId, "episode", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.ANALYZING && snapshot.occurrences.size() == 1) {
                partialMatch.set(true);
            }
            if (snapshot.status != SkipAnalysisStatus.ANALYZING) {
                result.set(snapshot);
                completed.countDown();
            }
        })) {
            SkipTask task = manager.analyze(feedId, "episode", source, 60_000, 0, SkipPriority.CURRENT_PLAYBACK);
            try {
                assertTrue(completed.await(10, TimeUnit.SECONDS));
                assertEquals(SkipAnalysisStatus.READY, result.get().status);
                assertTrue(partialMatch.get());
                assertEquals(2, result.get().occurrences.size());
                assertEquals(8_000, result.get().occurrences.get(0).startMs, 32);
                assertEquals(40_000, result.get().occurrences.get(1).startMs, 32);
                assertEquals(1, result.get().coverage.size());
                assertEquals(0, result.get().coverage.get(0).startMs);
                assertEquals(60_000, result.get().coverage.get(0).endMs);
                assertEquals(1, AudioDecoderShadow.sessions.get());
                assertTrue(AudioDecoderShadow.decoderClosed.await(5, TimeUnit.SECONDS));
                assertEquals(1, AudioDecoderShadow.closedSessions.get());
                assertTrue(task.isDone());
            } finally {
                task.cancel();
            }
        }
    }

    @Test
    public void localPlaybackAnalysisKeepsMarkerOverlap() throws Exception {
        String feedId = UUID.randomUUID().toString();
        manager.saveRule(feedId, rule);
        CountDownLatch completed = new CountDownLatch(1);
        try (SkipSubscription subscription = manager.observe(feedId, "local-playback", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.READY) {
                completed.countDown();
            }
        })) {
            manager.analyzeForPlayback(feedId, "local-playback", Uri.parse("/skip-tests/local-playback.mp3"),
                    60_000, 40_000, SkipPriority.CURRENT_PLAYBACK);
            assertTrue(completed.await(10, TimeUnit.SECONDS));
            assertTrue(AudioDecoderShadow.requests.get(0) < 35_000);
        }
    }

    @Test
    public void continuesAfterIncompleteLocalDecoderWindow() throws Exception {
        String feedId = UUID.randomUUID().toString();
        manager.saveRule(feedId, rule);
        AudioDecoderShadow.incompleteFirstDecode = true;
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<SkipAnalysisSnapshot> result = new AtomicReference<>();
        AtomicReference<SkipAnalysisSnapshot> partial = new AtomicReference<>();
        try (SkipSubscription subscription = manager.observe(feedId, "episode", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.ANALYZING && !snapshot.coverage.isEmpty()) {
                partial.compareAndSet(null, snapshot);
            }
            if (snapshot.status == SkipAnalysisStatus.READY || snapshot.status == SkipAnalysisStatus.ERROR) {
                result.set(snapshot);
                completed.countDown();
            }
        })) {
            SkipTask task = manager.analyze(feedId, "episode", Uri.parse("/skip-tests/incomplete-file.mp3"),
                    60_000, 0, SkipPriority.CURRENT_PLAYBACK);
            assertTrue(completed.await(10, TimeUnit.SECONDS));
            assertEquals(SkipAnalysisStatus.READY, result.get().status);
            assertTrue(partial.get() != null);
            assertEquals(25_000, partial.get().coverage.get(0).endMs);
            assertEquals(2, AudioDecoderShadow.firstWindowCalls.get());
            task.cancel();
        }
    }

    @Test
    public void repeatedIncompleteLocalDecoderWindowBecomesError() throws Exception {
        String feedId = UUID.randomUUID().toString();
        manager.saveRule(feedId, rule);
        AudioDecoderShadow.incompleteAllDecodes = true;
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<SkipAnalysisSnapshot> result = new AtomicReference<>();
        try (SkipSubscription subscription = manager.observe(feedId, "episode", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.READY || snapshot.status == SkipAnalysisStatus.ERROR) {
                result.set(snapshot);
                completed.countDown();
            }
        })) {
            SkipTask task = manager.analyze(feedId, "episode", Uri.parse("/skip-tests/incomplete-file.mp3"),
                    60_000, 0, SkipPriority.CURRENT_PLAYBACK);
            assertTrue(completed.await(10, TimeUnit.SECONDS));
            assertEquals(SkipAnalysisStatus.ERROR, result.get().status);
            assertTrue(result.get().occurrences.isEmpty());
            assertTrue(result.get().coverage.isEmpty());
            assertEquals(2, AudioDecoderShadow.firstWindowCalls.get());
            assertEquals(2, AudioDecoderShadow.calls.get());
            assertTrue(task.isDone());
        }
    }

    @Test
    public void terminalAnalysisErrorCanBeRetried() throws Exception {
        String feedId = UUID.randomUUID().toString();
        manager.saveRule(feedId, rule);
        AudioDecoderShadow.incompleteAllDecodes = true;
        CountDownLatch failed = new CountDownLatch(1);
        AtomicReference<SkipAnalysisSnapshot> result = new AtomicReference<>();
        try (SkipSubscription subscription = manager.observe(feedId, "retry", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.ERROR) {
                result.set(snapshot);
                failed.countDown();
            }
            if (snapshot.status == SkipAnalysisStatus.READY) {
                result.set(snapshot);
            }
        })) {
            SkipTask first = manager.analyze(feedId, "retry", source, 60_000, 0, SkipPriority.CURRENT_PLAYBACK);
            assertTrue(failed.await(10, TimeUnit.SECONDS));
            assertEquals(SkipAnalysisStatus.ERROR, result.get().status);
            AudioDecoderShadow.incompleteAllDecodes = false;
            SkipTask retry = manager.retryAnalysis(feedId, "retry", source, 60_000, 0,
                    SkipPriority.CURRENT_PLAYBACK);
            assertTrue(retry == first);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (result.get().status != SkipAnalysisStatus.READY && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(SkipAnalysisStatus.READY, result.get().status);
            assertTrue(retry.isDone());
        }
    }

    @Test
    public void continuesAfterIncompleteLaterLocalDecoderWindow() throws Exception {
        String feedId = UUID.randomUUID().toString();
        manager.saveRule(feedId, rule);
        AudioDecoderShadow.incompleteLaterWindow = true;
        AudioDecoderShadow.incompleteLaterWindowRemaining = 2;
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<SkipAnalysisSnapshot> result = new AtomicReference<>();
        try (SkipSubscription subscription = manager.observe(feedId, "episode", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.READY || snapshot.status == SkipAnalysisStatus.ERROR) {
                result.set(snapshot);
                completed.countDown();
            }
        })) {
            SkipTask task = manager.analyze(feedId, "episode", Uri.parse("/skip-tests/incomplete-later.mp3"),
                    60_000, 0, SkipPriority.CURRENT_PLAYBACK);
            assertTrue(completed.await(10, TimeUnit.SECONDS));
            assertEquals(SkipAnalysisStatus.READY, result.get().status);
            assertEquals(2, result.get().occurrences.size());
            assertTrue(result.get().coverage.get(0).endMs >= 60_000);
            assertTrue(AudioDecoderShadow.calls.get() > 2);
            task.cancel();
        }
    }

    @Test
    public void completedSearchWindowSurvivesCancellation() throws Exception {
        String feedId = UUID.randomUUID().toString();
        manager.saveRule(feedId, rule);
        Uri source = Uri.parse("/skip-tests/cancelled-file.mp3");
        CountDownLatch partial = new CountDownLatch(1);
        CountDownLatch secondDecode = new CountDownLatch(1);
        CountDownLatch releaseSecondDecode = new CountDownLatch(1);
        AudioDecoderShadow.blockSecondDecode = true;
        AudioDecoderShadow.secondDecodeEntered = secondDecode;
        AudioDecoderShadow.secondDecodeRelease = releaseSecondDecode;
        try (SkipSubscription subscription = manager.observe(feedId, "episode", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.ANALYZING && snapshot.occurrences.size() == 1) {
                partial.countDown();
            }
        })) {
            SkipTask task = manager.analyze(feedId, "episode", source, 60_000, 0,
                    SkipPriority.CURRENT_PLAYBACK);
            assertTrue(partial.await(5, TimeUnit.SECONDS));
            assertTrue(secondDecode.await(5, TimeUnit.SECONDS));
            task.cancel();
            releaseSecondDecode.countDown();
            assertTrue(task.isCancelled());
            assertTrue(AudioDecoderShadow.decoderClosed.await(5, TimeUnit.SECONDS));
            assertEquals(1, AudioDecoderShadow.closedSessions.get());
        } finally {
            AudioDecoderShadow.blockSecondDecode = false;
            AudioDecoderShadow.secondDecodeEntered = null;
            AudioDecoderShadow.secondDecodeRelease = null;
            releaseSecondDecode.countDown();
        }

        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<SkipAnalysisSnapshot> result = new AtomicReference<>();
        try (SkipSubscription subscription = manager.observe(feedId, "episode", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.READY) {
                result.set(snapshot);
                completed.countDown();
            }
        })) {
            manager.analyze(feedId, "episode", source, 60_000, 0, SkipPriority.CURRENT_PLAYBACK);
            assertTrue(completed.await(5, TimeUnit.SECONDS));
            assertEquals(2, result.get().occurrences.size());
            assertEquals(1, AudioDecoderShadow.firstWindowCalls.get());
        }
    }

    @Test
    public void eofCompletedCheckpointIsReusedAcrossRestartAndRequestedDurationMismatch() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager firstManager = SkipManager.createForTest(context);
        String feedId = UUID.randomUUID().toString();
        String episodeId = "eof-checkpoint";
        firstManager.saveRule(feedId, rule);
        File audioFile = new File(context.getCacheDir(), "eof-" + UUID.randomUUID() + ".mp3");
        assertTrue(audioFile.createNewFile());
        Uri fileUri = Uri.fromFile(audioFile);
        AudioDecoderShadow.eofDurationMs = 59_500;
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<SkipAnalysisSnapshot> firstResult = new AtomicReference<>();
        try (SkipSubscription subscription = firstManager.observe(feedId, episodeId, snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.READY) {
                firstResult.set(snapshot);
                completed.countDown();
            }
        })) {
            SkipTask first = firstManager.analyze(feedId, episodeId, fileUri, 60_000, 0, SkipPriority.BACKGROUND);
            assertTrue(completed.await(10, TimeUnit.SECONDS));
            assertEquals(59_500, firstResult.get().durationMs);
            assertEquals(2, firstResult.get().occurrences.size());
            assertTrue(first.isDone());
        }
        File cacheFile = new File(new File(context.getFilesDir(), "skip-analysis"),
                SkipStorageKey.digest(feedId + "\n" + episodeId) + ".json");
        assertTrue(cacheFile.exists());
        int callsAfterFirst = AudioDecoderShadow.calls.get();

        SkipManager restartedManager = SkipManager.createForTest(context);
        CountDownLatch restoredLatch = new CountDownLatch(1);
        AtomicReference<SkipAnalysisSnapshot> restoredSnapshot = new AtomicReference<>();
        try (SkipSubscription subscription = restartedManager.observe(feedId, episodeId, snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.READY) {
                restoredSnapshot.set(snapshot);
                restoredLatch.countDown();
            }
        })) {
            restartedManager.restoreAnalysis(feedId, episodeId, fileUri, 60_000);
            assertTrue(restoredLatch.await(10, TimeUnit.SECONDS));
            assertEquals(2, restoredSnapshot.get().occurrences.size());
            assertEquals(59_500, restoredSnapshot.get().durationMs);
        }

        SkipManager thirdManager = SkipManager.createForTest(context);
        CountDownLatch reused = new CountDownLatch(1);
        AtomicReference<SkipAnalysisSnapshot> secondResult = new AtomicReference<>();
        try (SkipSubscription subscription = thirdManager.observe(feedId, episodeId, snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.READY) {
                secondResult.set(snapshot);
                reused.countDown();
            }
        })) {
            SkipTask second = thirdManager.analyzeForPlayback(feedId, episodeId, fileUri, 60_200, 0,
                    SkipPriority.CURRENT_PLAYBACK);
            assertTrue(reused.await(10, TimeUnit.SECONDS));
            assertEquals(2, secondResult.get().occurrences.size());
            assertEquals(callsAfterFirst, AudioDecoderShadow.calls.get());
            assertTrue(second.isDone());
        }
        assertTrue(audioFile.delete());
    }

    @Test
    public void localRetryNeverReplacesUsableStartWithLateStartResult() throws Exception {
        SkipAudioDecoder.DecodedAudio usableIncomplete = new SkipAudioDecoder.DecodedAudio(
                1_000, new float[8_000], 1_000, false);
        SkipAudioDecoder.DecodedAudio lateRetry = new SkipAudioDecoder.DecodedAudio(
                1_500, new float[16_000], 2_000, true);
        SkipAudioDecoder.DecodedAudio goodRetry = new SkipAudioDecoder.DecodedAudio(
                1_000, new float[16_000], 2_000, true);
        SkipAudioDecoder.DecodedAudio lateOriginal = new SkipAudioDecoder.DecodedAudio(
                1_500, new float[16_000], 2_000, false);

        assertFalse(SkipManager.shouldUseLocalRetryResult(1_000, usableIncomplete, lateRetry));
        assertTrue(SkipManager.shouldUseLocalRetryResult(1_000, usableIncomplete, goodRetry));
        assertTrue(SkipManager.shouldUseLocalRetryResult(1_000, lateOriginal, usableIncomplete));

        String feedId = UUID.randomUUID().toString();
        manager.saveRule(feedId, rule);
        AudioDecoderShadow.lateStartOnSecondDecode = true;
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<SkipAnalysisSnapshot> result = new AtomicReference<>();
        try (SkipSubscription subscription = manager.observe(feedId, "late-retry", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.READY || snapshot.status == SkipAnalysisStatus.ERROR) {
                result.set(snapshot);
                completed.countDown();
            }
        })) {
            manager.analyze(feedId, "late-retry", Uri.parse("/skip-tests/late-retry.mp3"),
                    60_000, 0, SkipPriority.CURRENT_PLAYBACK);
            assertTrue(completed.await(10, TimeUnit.SECONDS));
            assertEquals(SkipAnalysisStatus.READY, result.get().status);
            assertEquals(2, result.get().occurrences.size());
        }
    }

    @Test
    public void seekingBackwardAndForwardInsideAnalyzedLocalRangePreservesProgressAndOccurrences() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        String feedId = UUID.randomUUID().toString();
        manager.saveRule(feedId, rule);
        AudioDecoderShadow.audio = new float[120_000 * 8];
        System.arraycopy(sampleAudio, 0, AudioDecoderShadow.audio, 8_000 * 8, sampleAudio.length);
        System.arraycopy(sampleAudio, 0, AudioDecoderShadow.audio, 45_000 * 8, sampleAudio.length);
        System.arraycopy(sampleAudio, 0, AudioDecoderShadow.audio, 95_000 * 8, sampleAudio.length);
        File audioFile = new File(context.getCacheDir(), "seek-inside-" + UUID.randomUUID() + ".mp3");
        assertTrue(audioFile.createNewFile());
        Uri fileUri = Uri.parse(audioFile.getAbsolutePath());

        CountDownLatch firstWindowDone = new CountDownLatch(1);
        CountDownLatch secondEntered = new CountDownLatch(1);
        CountDownLatch releaseSecond = new CountDownLatch(1);
        CountDownLatch completed = new CountDownLatch(1);
        AtomicBoolean coverageRegressed = new AtomicBoolean();
        AtomicBoolean occurrenceLost = new AtomicBoolean();
        AtomicReference<Long> maxCovered = new AtomicReference<>(0L);
        AtomicReference<SkipAnalysisSnapshot> finalSnapshot = new AtomicReference<>();
        AudioDecoderShadow.blockSecondDecode = true;
        AudioDecoderShadow.secondDecodeEntered = secondEntered;
        AudioDecoderShadow.secondDecodeRelease = releaseSecond;

        try (SkipSubscription subscription = manager.observe(feedId, "seek-inside", snapshot -> {
            long covered = snapshot.getCoveredDurationMs();
            if (covered < maxCovered.get()) {
                coverageRegressed.set(true);
            } else {
                maxCovered.set(covered);
            }
            if (maxCovered.get() >= 30_000 && snapshot.occurrences.isEmpty()) {
                occurrenceLost.set(true);
            }
            if (covered >= 30_000 && !snapshot.occurrences.isEmpty()) {
                firstWindowDone.countDown();
            }
            if (snapshot.status == SkipAnalysisStatus.READY) {
                finalSnapshot.set(snapshot);
                completed.countDown();
            }
        })) {
            SkipTask task = manager.analyzeForPlayback(feedId, "seek-inside", fileUri, 120_000, 0,
                    SkipPriority.CURRENT_PLAYBACK);
            assertTrue(firstWindowDone.await(5, TimeUnit.SECONDS));
            assertTrue(secondEntered.await(5, TimeUnit.SECONDS));

            assertTrue(manager.reprioritize(feedId, "seek-inside", 5_000, SkipPriority.CURRENT_PLAYBACK));
            SkipTask afterRewind = manager.analyzeForPlayback(feedId, "seek-inside", fileUri, 120_400, 5_000,
                    SkipPriority.CURRENT_PLAYBACK);
            assertSame(task, afterRewind);

            assertTrue(manager.reprioritize(feedId, "seek-inside", 20_000, SkipPriority.CURRENT_PLAYBACK));
            SkipTask afterForwardInside = manager.analyzeForPlayback(feedId, "seek-inside", fileUri, 120_400, 20_000,
                    SkipPriority.CURRENT_PLAYBACK);
            assertSame(task, afterForwardInside);

            AudioDecoderShadow.eofDurationMs = 120_000;
            releaseSecond.countDown();
            assertTrue(completed.await(10, TimeUnit.SECONDS));
            assertFalse(coverageRegressed.get());
            assertFalse(occurrenceLost.get());
            assertEquals(1, finalSnapshot.get().coverage.size());
            assertEquals(0, finalSnapshot.get().coverage.get(0).startMs);
            assertEquals(120_000, finalSnapshot.get().coverage.get(0).endMs);
            assertEquals(3, finalSnapshot.get().occurrences.size());
            assertEquals(8_000, finalSnapshot.get().occurrences.get(0).startMs, 32);
            assertEquals(45_000, finalSnapshot.get().occurrences.get(1).startMs, 32);
            assertEquals(95_000, finalSnapshot.get().occurrences.get(2).startMs, 32);
            assertEquals(1, AudioDecoderShadow.firstWindowCalls.get());
        } finally {
            releaseSecond.countDown();
            assertTrue(audioFile.delete());
        }
    }

    @Test
    public void seekingPastAnalyzedSectionJumpsAheadPreservesEarlierProgressAndBackfillsGap() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        String feedId = UUID.randomUUID().toString();
        manager.saveRule(feedId, rule);
        AudioDecoderShadow.audio = new float[180_000 * 8];
        System.arraycopy(sampleAudio, 0, AudioDecoderShadow.audio, 8_000 * 8, sampleAudio.length);
        System.arraycopy(sampleAudio, 0, AudioDecoderShadow.audio, 65_000 * 8, sampleAudio.length);
        System.arraycopy(sampleAudio, 0, AudioDecoderShadow.audio, 125_000 * 8, sampleAudio.length);
        File audioFile = new File(context.getCacheDir(), "seek-past-" + UUID.randomUUID() + ".mp3");
        assertTrue(audioFile.createNewFile());
        Uri fileUri = Uri.fromFile(audioFile);

        CountDownLatch firstWindowDone = new CountDownLatch(1);
        CountDownLatch secondEntered = new CountDownLatch(1);
        CountDownLatch releaseSecond = new CountDownLatch(1);
        CountDownLatch nonContiguousSeen = new CountDownLatch(1);
        CountDownLatch completed = new CountDownLatch(1);
        AtomicBoolean coverageRegressed = new AtomicBoolean();
        AtomicReference<Long> maxCovered = new AtomicReference<>(0L);
        AtomicReference<SkipAnalysisSnapshot> splitSnapshot = new AtomicReference<>();
        AtomicReference<SkipAnalysisSnapshot> finalSnapshot = new AtomicReference<>();
        AudioDecoderShadow.blockSecondDecode = true;
        AudioDecoderShadow.secondDecodeEntered = secondEntered;
        AudioDecoderShadow.secondDecodeRelease = releaseSecond;

        try (SkipSubscription subscription = manager.observe(feedId, "seek-past", snapshot -> {
            long covered = snapshot.getCoveredDurationMs();
            if (covered < maxCovered.get()) {
                coverageRegressed.set(true);
            } else {
                maxCovered.set(covered);
            }
            if (covered >= 30_000) {
                firstWindowDone.countDown();
            }
            if (snapshot.coverage.size() >= 2 && snapshot.occurrences.size() >= 2) {
                splitSnapshot.compareAndSet(null, snapshot);
                nonContiguousSeen.countDown();
            }
            if (snapshot.status == SkipAnalysisStatus.READY) {
                finalSnapshot.set(snapshot);
                completed.countDown();
            }
        })) {
            SkipTask task = manager.analyzeForPlayback(feedId, "seek-past", fileUri, 180_000, 0,
                    SkipPriority.CURRENT_PLAYBACK);
            assertTrue(firstWindowDone.await(5, TimeUnit.SECONDS));
            assertTrue(secondEntered.await(5, TimeUnit.SECONDS));

            assertTrue(manager.reprioritize(feedId, "seek-past", 120_000, SkipPriority.CURRENT_PLAYBACK));
            SkipTask afterJump = manager.analyzeForPlayback(feedId, "seek-past", fileUri, 180_300, 120_000,
                    SkipPriority.CURRENT_PLAYBACK);
            assertSame(task, afterJump);

            AudioDecoderShadow.eofDurationMs = 180_000;
            releaseSecond.countDown();
            assertTrue(nonContiguousSeen.await(10, TimeUnit.SECONDS));
            assertTrue(completed.await(10, TimeUnit.SECONDS));
            assertFalse(coverageRegressed.get());
            assertEquals(2, splitSnapshot.get().coverage.size());
            assertEquals(0, splitSnapshot.get().coverage.get(0).startMs);
            assertTrue(splitSnapshot.get().coverage.get(1).startMs >= 114_000);
            assertEquals(8_000, splitSnapshot.get().occurrences.get(0).startMs, 32);
            assertEquals(125_000, splitSnapshot.get().occurrences.get(1).startMs, 32);

            assertEquals(1, finalSnapshot.get().coverage.size());
            assertEquals(0, finalSnapshot.get().coverage.get(0).startMs);
            assertEquals(180_000, finalSnapshot.get().coverage.get(0).endMs);
            assertEquals(3, finalSnapshot.get().occurrences.size());
            assertEquals(8_000, finalSnapshot.get().occurrences.get(0).startMs, 32);
            assertEquals(65_000, finalSnapshot.get().occurrences.get(1).startMs, 32);
            assertEquals(125_000, finalSnapshot.get().occurrences.get(2).startMs, 32);
        } finally {
            releaseSecond.countDown();
            assertTrue(audioFile.delete());
        }
    }

    @Test
    public void boundarySpanningJingleAtMergeBoundaryIsDetectedOnceWithoutDuplicates() throws Exception {
        String feedId = UUID.randomUUID().toString();
        manager.saveRule(feedId, rule);
        AudioDecoderShadow.audio = new float[120_000 * 8];
        System.arraycopy(sampleAudio, 0, AudioDecoderShadow.audio, 54_500 * 8, sampleAudio.length);
        System.arraycopy(sampleAudio, 0, AudioDecoderShadow.audio, 56_800 * 8, sampleAudio.length);

        CountDownLatch secondEntered = new CountDownLatch(1);
        CountDownLatch releaseSecond = new CountDownLatch(1);
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<SkipAnalysisSnapshot> finalSnapshot = new AtomicReference<>();
        AudioDecoderShadow.blockSecondDecode = true;
        AudioDecoderShadow.secondDecodeEntered = secondEntered;
        AudioDecoderShadow.secondDecodeRelease = releaseSecond;

        try (SkipSubscription subscription = manager.observe(feedId, "boundary-merge", snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.READY) {
                finalSnapshot.set(snapshot);
                completed.countDown();
            }
        })) {
            manager.analyzeForPlayback(feedId, "boundary-merge", Uri.parse("/skip-tests/boundary-merge.mp3"),
                    120_000, 0, SkipPriority.CURRENT_PLAYBACK);
            assertTrue(secondEntered.await(5, TimeUnit.SECONDS));
            assertTrue(manager.reprioritize(feedId, "boundary-merge", 60_000, SkipPriority.CURRENT_PLAYBACK));
            releaseSecond.countDown();
            assertTrue(completed.await(10, TimeUnit.SECONDS));
            assertEquals(1, finalSnapshot.get().coverage.size());
            assertEquals(2, finalSnapshot.get().occurrences.size());
            assertEquals(54_500, finalSnapshot.get().occurrences.get(0).startMs, 32);
            assertEquals(56_800, finalSnapshot.get().occurrences.get(1).startMs, 32);
        } finally {
            releaseSecond.countDown();
        }
    }

    @Test
    public void multiRangeCheckpointPersistsAndRestoresAcrossRestartAndDurationDifference() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager firstManager = SkipManager.createForTest(context);
        String feedId = UUID.randomUUID().toString();
        String episodeId = "multi-range-checkpoint";
        firstManager.saveRule(feedId, rule);
        AudioDecoderShadow.audio = new float[120_000 * 8];
        System.arraycopy(sampleAudio, 0, AudioDecoderShadow.audio, 8_000 * 8, sampleAudio.length);
        System.arraycopy(sampleAudio, 0, AudioDecoderShadow.audio, 95_000 * 8, sampleAudio.length);
        File audioFile = new File(context.getCacheDir(), "multi-range-" + UUID.randomUUID() + ".mp3");
        assertTrue(audioFile.createNewFile());
        Uri pathUri = Uri.parse(audioFile.getAbsolutePath());
        Uri fileUri = Uri.fromFile(audioFile);

        SkipAnalysisCache durableCache = SkipAnalysisCache.durable(context.getFilesDir());
        String identity = audioFile.getAbsolutePath() + ":" + audioFile.length() + ":" + audioFile.lastModified();
        durableCache.write(feedId, episodeId, new SkipAnalysisCache.Entry(identity, 1, 120_000, 120_000, false,
                Arrays.asList(new SkipCoverage(0, 30_000), new SkipCoverage(90_000, 120_000)),
                Arrays.asList(
                        new SkipMarkerHit("rule", "sample", SkipMarker.START, 8_000, 0.96f),
                        new SkipMarkerHit("rule", "sample", SkipMarker.START, 95_000, 0.94f))));

        SkipManager restoredManager = SkipManager.createForTest(context);
        CountDownLatch restoredLatch = new CountDownLatch(1);
        AtomicReference<SkipAnalysisSnapshot> restoredSnapshot = new AtomicReference<>();
        try (SkipSubscription subscription = restoredManager.observe(feedId, episodeId, snapshot -> {
            if (snapshot.coverage.size() == 2 && snapshot.occurrences.size() == 2) {
                restoredSnapshot.set(snapshot);
                restoredLatch.countDown();
            }
        })) {
            restoredManager.restoreAnalysis(feedId, episodeId, pathUri, 0);
            assertTrue(restoredLatch.await(5, TimeUnit.SECONDS));
            assertEquals(SkipAnalysisStatus.ANALYZING, restoredSnapshot.get().status);
            assertEquals(50, restoredSnapshot.get().getCoveragePercent());
        }

        SkipManager resumeManager = SkipManager.createForTest(context);
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<SkipAnalysisSnapshot> completedSnapshot = new AtomicReference<>();
        try (SkipSubscription subscription = resumeManager.observe(feedId, episodeId, snapshot -> {
            if (snapshot.status == SkipAnalysisStatus.READY) {
                completedSnapshot.set(snapshot);
                completed.countDown();
            }
        })) {
            AudioDecoderShadow.eofDurationMs = 120_000;
            SkipTask firstTask = resumeManager.analyzeForPlayback(feedId, episodeId, pathUri, 119_700, 40_000,
                    SkipPriority.CURRENT_PLAYBACK);
            SkipTask sameTask = resumeManager.analyzeForPlayback(feedId, episodeId, fileUri, 120_300, 40_000,
                    SkipPriority.CURRENT_PLAYBACK);
            assertSame(firstTask, sameTask);
            assertTrue(completed.await(10, TimeUnit.SECONDS));
            assertEquals(1, completedSnapshot.get().coverage.size());
            assertEquals(0, completedSnapshot.get().coverage.get(0).startMs);
            assertEquals(120_000, completedSnapshot.get().coverage.get(0).endMs);
            assertEquals(2, completedSnapshot.get().occurrences.size());
            assertEquals(0, AudioDecoderShadow.firstWindowCalls.get());
        } finally {
            assertTrue(audioFile.delete());
        }
    }

    @Test
    public void skipAnalysisWorkerProbesDurationWhenDatabaseDurationIsMissingAndPersistsDurably() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        UserPreferences.init(context);
        PodDBAdapter.init(context);
        PodDBAdapter.deleteDatabase();

        File audioFile = new File(context.getCacheDir(), "worker-probe-" + UUID.randomUUID() + ".mp3");
        assertTrue(audioFile.createNewFile());
        try {
            Feed feed = new Feed("https://example.com/worker-feed.xml", null, "Worker Feed");
            FeedItem item = new FeedItem(0, "Episode", "worker-guid", "https://example.com/ep",
                    new Date(), FeedItem.UNPLAYED, feed);
            FeedMedia media = new FeedMedia(item, "https://example.com/ep.mp3", 1024, "audio/mpeg");
            media.setDownloaded(true, System.currentTimeMillis());
            media.setLocalFileUrl(audioFile.getAbsolutePath());
            media.setDuration(0);
            item.setMedia(media);
            feed.setItems(new ArrayList<>(Collections.singletonList(item)));
            PodDBAdapter adapter = PodDBAdapter.getInstance();
            adapter.open();
            adapter.setCompleteFeed(feed);
            adapter.close();

            String feedId = String.valueOf(feed.getId());
            String episodeId = String.valueOf(item.getId());
            manager.saveRule(feedId, rule);
            AudioDecoderShadow.probedDurationMs = 60_000;

            WorkerParameters params = mock(WorkerParameters.class);
            when(params.getInputData()).thenReturn(new Data.Builder()
                    .putLong(SkipAnalysisWorker.WORK_DATA_MEDIA_ID, media.getId())
                    .build());
            SkipAnalysisWorker worker = new SkipAnalysisWorker(context, params);
            assertEquals(ListenableWorker.Result.success(), worker.doWork());

            SkipAnalysisSnapshot snapshot = manager.getSnapshot(feedId, episodeId);
            assertEquals(SkipAnalysisStatus.READY, snapshot.status);
            assertEquals(2, snapshot.occurrences.size());
            File durableFile = new File(manager.getAnalysisDirectory(),
                    SkipStorageKey.digest(feedId + "\n" + episodeId) + ".json");
            assertTrue(durableFile.exists());
            manager.removeAnalysis(feedId, episodeId);
            assertFalse(durableFile.exists());
        } finally {
            assertTrue(audioFile.delete());
        }
    }

    @Test
    public void skipAnalysisWorkerAnalyzesFeedSequentiallySkipsCompletedAndIsolatesErrors() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        UserPreferences.init(context);
        PodDBAdapter.init(context);
        PodDBAdapter.deleteDatabase();

        File file1 = new File(context.getCacheDir(), "feed-batch-1-" + UUID.randomUUID() + ".mp3");
        File file2 = new File(context.getCacheDir(), "feed-batch-2-" + UUID.randomUUID() + ".mp3");
        File badFile = new File(context.getCacheDir(), "feed-batch-bad-" + UUID.randomUUID() + ".mp3");
        assertTrue(file1.createNewFile());
        assertTrue(file2.createNewFile());
        assertTrue(badFile.createNewFile());
        try {
            Feed feed = new Feed("https://example.com/feed-batch.xml", null, "Batch Feed");
            FeedItem item1 = new FeedItem(0, "Ep1", "batch-1", "https://example.com/b1",
                    new Date(3_000L), FeedItem.UNPLAYED, feed);
            FeedMedia media1 = new FeedMedia(item1, "https://example.com/b1.mp3", 1024, "audio/mpeg");
            media1.setDownloaded(true, 3_000L);
            media1.setLocalFileUrl(file1.getAbsolutePath());
            media1.setDuration(60_000);
            item1.setMedia(media1);

            FeedItem badItem = new FeedItem(0, "BadEp", "batch-bad", "https://example.com/bad",
                    new Date(2_000L), FeedItem.UNPLAYED, feed);
            FeedMedia badMedia = new FeedMedia(badItem, "https://example.com/bad.mp3", 1024, "audio/mpeg");
            badMedia.setDownloaded(true, 2_000L);
            badMedia.setLocalFileUrl(badFile.getAbsolutePath());
            badMedia.setDuration(0);
            badItem.setMedia(badMedia);

            FeedItem item2 = new FeedItem(0, "Ep2", "batch-2", "https://example.com/b2",
                    new Date(1_000L), FeedItem.UNPLAYED, feed);
            FeedMedia media2 = new FeedMedia(item2, "https://example.com/b2.mp3", 1024, "audio/mpeg");
            media2.setDownloaded(true, 1_000L);
            media2.setLocalFileUrl(file2.getAbsolutePath());
            media2.setDuration(60_000);
            item2.setMedia(media2);

            FeedItem streamedItem = new FeedItem(0, "Streamed", "batch-s", "https://example.com/s",
                    new Date(500L), FeedItem.UNPLAYED, feed);
            streamedItem.setMedia(new FeedMedia(streamedItem, "https://example.com/s.mp3", 1024, "audio/mpeg"));

            feed.setItems(new ArrayList<>(Arrays.asList(item1, badItem, item2, streamedItem)));
            PodDBAdapter adapter = PodDBAdapter.getInstance();
            adapter.open();
            adapter.setCompleteFeed(feed);
            adapter.close();

            String feedId = String.valueOf(feed.getId());
            manager.saveRule(feedId, rule);
            AudioDecoderShadow.probedDurationMs = 0;

            Data input = new Data.Builder()
                    .putLong(SkipAnalysisWorker.WORK_DATA_FEED_ID, feed.getId())
                    .build();
            WorkerParameters firstParams = mock(WorkerParameters.class);
            when(firstParams.getInputData()).thenReturn(input);
            when(firstParams.getRunAttemptCount()).thenReturn(0);
            assertEquals(ListenableWorker.Result.retry(), new SkipAnalysisWorker(context, firstParams).doWork());

            assertEquals(SkipAnalysisStatus.READY, manager.getSnapshot(feedId, String.valueOf(item1.getId())).status);
            assertEquals(SkipAnalysisStatus.READY, manager.getSnapshot(feedId, String.valueOf(item2.getId())).status);
            assertEquals(SkipAnalysisStatus.NOT_ANALYZED,
                    manager.getSnapshot(feedId, String.valueOf(streamedItem.getId())).status);

            int callsAfterFirstRun = AudioDecoderShadow.calls.get();
            ListenableWorker.Result retryResult = ListenableWorker.Result.retry();
            for (int attempt = 1; attempt <= 4 && retryResult.equals(ListenableWorker.Result.retry()); attempt++) {
                WorkerParameters retryParams = mock(WorkerParameters.class);
                when(retryParams.getInputData()).thenReturn(input);
                when(retryParams.getRunAttemptCount()).thenReturn(attempt);
                retryResult = new SkipAnalysisWorker(context, retryParams).doWork();
            }
            assertEquals(ListenableWorker.Result.success(), retryResult);
            assertEquals(callsAfterFirstRun, AudioDecoderShadow.calls.get());

            manager.removeAnalysis(feedId, String.valueOf(item1.getId()));
            manager.removeAnalysis(feedId, String.valueOf(item2.getId()));
        } finally {
            assertTrue(file1.delete());
            assertTrue(file2.delete());
            assertTrue(badFile.delete());
        }
    }

    @Test
    public void ruleTestStopsAfterFirstOccurrence() throws Exception {
        assertRuleTestStopsEarly(false);
    }

    @Test
    public void boundedRuleTestStopsAfterFirstOccurrence() throws Exception {
        assertRuleTestStopsEarly(true);
    }

    private void assertRuleTestStopsEarly(boolean bounded) throws Exception {
        AtomicReference<SkipAnalysisSnapshot> result = new AtomicReference<>();
        CountDownLatch completed = new CountDownLatch(1);
        SkipAnalysisCallback callback = snapshot -> {
            if (snapshot.status != SkipAnalysisStatus.ANALYZING) {
                result.set(snapshot);
                completed.countDown();
            }
        };
        SkipTask task = bounded ? manager.testRule(rule, source, 60_000, 8_000, callback)
                : manager.testRule(rule, source, 60_000, callback);
        try {
            assertTrue(completed.await(10, TimeUnit.SECONDS));
            assertEquals(SkipAnalysisStatus.READY, result.get().status);
            assertEquals(1, result.get().occurrences.size());
            assertEquals(8_000, result.get().occurrences.get(0).startMs, 32);
            assertEquals(1, result.get().coverage.size());
            assertTrue(result.get().coverage.get(0).endMs < 40_000);
            assertTrue(task.isDone());
        } finally {
            task.cancel();
        }
    }

    @Implements(SkipAudioDecoder.class)
    public static class AudioDecoderShadow {
        private static float[] audio;
        private static final AtomicInteger calls = new AtomicInteger();
        private static final AtomicInteger firstWindowCalls = new AtomicInteger();
        private static final AtomicInteger sessions = new AtomicInteger();
        private static final AtomicInteger closedSessions = new AtomicInteger();
        private static volatile boolean incompleteFirstDecode;
        private static volatile boolean incompleteAllDecodes;
        private static volatile boolean incompleteLaterWindow;
        private static volatile int incompleteLaterWindowRemaining;
        private static volatile boolean lateStartOnSecondDecode;
        private static volatile long eofDurationMs = -1;
        private static volatile long probedDurationMs;
        private static volatile boolean blockSecondDecode;
        private static volatile CountDownLatch secondDecodeEntered;
        private static volatile CountDownLatch secondDecodeRelease;
        private static volatile CountDownLatch decoderClosed;
        private static volatile List<Long> requests;

        @Implementation
        protected static long probeDurationMs(Context context, Uri uri) {
            return probedDurationMs;
        }

        @Implementation
        protected static SkipAudioDecoder.Session openSession(Context context, Uri uri, boolean fetchMissing,
                                                               boolean analysisFetch) {
            sessions.incrementAndGet();
            return new SkipAudioDecoder.Session(startMs -> new SkipAudioDecoder.Decoder() {
                @Override
                public boolean canDecode(long requestedStartMs) {
                    return true;
                }

                @Override
                public SkipAudioDecoder.DecodedAudio decode(long requestedStartMs, long requestedEndMs)
                        throws IOException, InterruptedException {
                    return decodeWindow(requestedStartMs, requestedEndMs);
                }

                @Override
                public void close() {
                    closedSessions.incrementAndGet();
                    decoderClosed.countDown();
                }
            });
        }

        private static SkipAudioDecoder.DecodedAudio decodeWindow(long startMs, long endMs)
                throws InterruptedException {
            int call = calls.getAndIncrement();
            requests.add(startMs);
            if (startMs == 0) {
                firstWindowCalls.incrementAndGet();
            }
            if (incompleteAllDecodes) {
                int decodedEndMs = (int) startMs + 100;
                return new SkipAudioDecoder.DecodedAudio(startMs,
                        Arrays.copyOfRange(audio, (int) startMs * 8, decodedEndMs * 8), 100, false);
            }
            if (incompleteLaterWindow && startMs > 0 && incompleteLaterWindowRemaining > 0) {
                incompleteLaterWindowRemaining--;
                int decodedEndMs = Math.max((int) startMs, (int) endMs - 5_000);
                return new SkipAudioDecoder.DecodedAudio(startMs,
                        Arrays.copyOfRange(audio, (int) startMs * 8, decodedEndMs * 8), decodedEndMs - startMs,
                        false);
            }
            if (lateStartOnSecondDecode && call == 0) {
                int decodedEndMs = Math.max((int) startMs, (int) endMs - 5_000);
                return new SkipAudioDecoder.DecodedAudio(startMs,
                        Arrays.copyOfRange(audio, (int) startMs * 8, decodedEndMs * 8), decodedEndMs - startMs,
                        false);
            }
            if (lateStartOnSecondDecode && call == 1) {
                int lateStart = (int) startMs + 500;
                return new SkipAudioDecoder.DecodedAudio(lateStart,
                        Arrays.copyOfRange(audio, lateStart * 8, (int) endMs * 8), endMs - lateStart, true);
            }
            if (eofDurationMs > 0 && endMs >= eofDurationMs) {
                int clampedEnd = (int) Math.min(endMs, eofDurationMs);
                return new SkipAudioDecoder.DecodedAudio(startMs,
                        Arrays.copyOfRange(audio, (int) startMs * 8, clampedEnd * 8),
                        Math.max(0, clampedEnd - startMs), true, true);
            }
            if (incompleteFirstDecode && call < 2) {
                int decodedEndMs = Math.max((int) startMs, (int) endMs - 5_000);
                return new SkipAudioDecoder.DecodedAudio(startMs,
                        Arrays.copyOfRange(audio, (int) startMs * 8, decodedEndMs * 8), decodedEndMs - startMs,
                        false);
            }
            if (blockSecondDecode && call == 1) {
                CountDownLatch entered = secondDecodeEntered;
                CountDownLatch release = secondDecodeRelease;
                if (entered != null) {
                    entered.countDown();
                }
                if (release != null) {
                    release.await();
                }
            }
            int audioDurationMs = audio.length / 8;
            int safeStart = (int) Math.min(startMs, audioDurationMs);
            int safeEnd = (int) Math.min(endMs, audioDurationMs);
            return new SkipAudioDecoder.DecodedAudio(safeStart,
                    Arrays.copyOfRange(audio, safeStart * 8, safeEnd * 8), safeEnd - safeStart, true,
                    eofDurationMs > 0 && endMs >= eofDurationMs);
        }
    }
}
