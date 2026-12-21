package de.danoeh.antennapod.playback.service.skip;

import android.content.Context;
import android.net.Uri;
import androidx.test.core.app.ApplicationProvider;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(shadows = SkipRestoreRaceTest.BlockingAnalysisCacheShadow.class)
public class SkipRestoreRaceTest {
    private SkipRule rule;

    @Before
    public void setUp() {
        BlockingAnalysisCacheShadow.reset();
        float[] sample = new float[16_384];
        Random random = new Random(31);
        for (int index = 0; index < sample.length; index++) {
            sample[index] = random.nextFloat() - 0.5f;
        }
        SkipSample marker = new SkipSample("sample", SkipMarker.START, 2_048, 0,
                SkipFingerprint.fromPcm(sample, 8_000));
        rule = new SkipRule("rule", "Intro", true, SkipRule.Type.FIXED, 0, 0,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 5_000, 0, 0, Collections.singletonList(marker));
    }

    @Test
    public void restoreAnalysisDoesNotRepublishAfterConcurrentRemoveAnalysis() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.createForTest(context);
        String feedId = UUID.randomUUID().toString();
        String episodeId = "race-remove";
        manager.saveRule(feedId, rule);

        File audioFile = new File(context.getCacheDir(), "race-remove-" + UUID.randomUUID() + ".mp3");
        assertTrue(audioFile.createNewFile());
        try {
            String identity = audioFile.getAbsolutePath() + ":" + audioFile.length() + ":" + audioFile.lastModified();
            SkipAnalysisCache durable = SkipAnalysisCache.durable(context.getFilesDir());
            durable.write(feedId, episodeId, new SkipAnalysisCache.Entry(identity, 1, 60_000, 60_000, true,
                    Collections.singletonList(new SkipCoverage(0, 60_000)),
                    Collections.singletonList(new SkipMarkerHit("rule", "sample", SkipMarker.START, 8_000, 0.95f))));

            CountDownLatch readEntered = new CountDownLatch(1);
            CountDownLatch allowReadReturn = new CountDownLatch(1);
            BlockingAnalysisCacheShadow.targetEpisodeId = episodeId;
            BlockingAnalysisCacheShadow.readEntered = readEntered;
            BlockingAnalysisCacheShadow.allowReadReturn = allowReadReturn;

            AtomicBoolean publishedReady = new AtomicBoolean();
            try (SkipSubscription subscription = manager.observe(feedId, episodeId, snapshot -> {
                if (snapshot.status != SkipAnalysisStatus.NOT_ANALYZED) {
                    publishedReady.set(true);
                }
            })) {
                manager.restoreAnalysis(feedId, episodeId, Uri.parse(audioFile.getAbsolutePath()), 60_000);
                assertTrue(readEntered.await(5, TimeUnit.SECONDS));

                manager.removeAnalysis(feedId, episodeId);
                allowReadReturn.countDown();
                waitForRestoreThreads();

                assertFalse(publishedReady.get());
                assertEquals(SkipAnalysisStatus.NOT_ANALYZED, manager.getSnapshot(feedId, episodeId).status);
            }
        } finally {
            BlockingAnalysisCacheShadow.reset();
            assertTrue(audioFile.delete());
        }
    }

    @Test
    public void restoreAnalysisDoesNotRepublishAfterConcurrentInvalidateFeed() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SkipManager manager = SkipManager.createForTest(context);
        String feedId = UUID.randomUUID().toString();
        String episodeId = "race-invalidate";
        manager.saveRule(feedId, rule);

        File audioFile = new File(context.getCacheDir(), "race-invalidate-" + UUID.randomUUID() + ".mp3");
        assertTrue(audioFile.createNewFile());
        try {
            String identity = audioFile.getAbsolutePath() + ":" + audioFile.length() + ":" + audioFile.lastModified();
            SkipAnalysisCache durable = SkipAnalysisCache.durable(context.getFilesDir());
            durable.write(feedId, episodeId, new SkipAnalysisCache.Entry(identity, 1, 60_000, 60_000, true,
                    Collections.singletonList(new SkipCoverage(0, 60_000)),
                    Collections.singletonList(new SkipMarkerHit("rule", "sample", SkipMarker.START, 8_000, 0.95f))));

            CountDownLatch readEntered = new CountDownLatch(1);
            CountDownLatch allowReadReturn = new CountDownLatch(1);
            BlockingAnalysisCacheShadow.targetEpisodeId = episodeId;
            BlockingAnalysisCacheShadow.readEntered = readEntered;
            BlockingAnalysisCacheShadow.allowReadReturn = allowReadReturn;

            manager.restoreAnalysis(feedId, episodeId, Uri.parse(audioFile.getAbsolutePath()), 60_000);
            assertTrue(readEntered.await(5, TimeUnit.SECONDS));

            manager.saveRule(feedId, rule);
            allowReadReturn.countDown();
            waitForRestoreThreads();

            assertEquals(SkipAnalysisStatus.NOT_ANALYZED, manager.getSnapshot(feedId, episodeId).status);
        } finally {
            BlockingAnalysisCacheShadow.reset();
            assertTrue(audioFile.delete());
        }
    }

    private static void waitForRestoreThreads() throws InterruptedException {
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if ("skip-audio-analysis-restore".equals(thread.getName())) {
                thread.join(5_000);
            }
        }
    }

    @Implements(SkipAnalysisCache.class)
    public static class BlockingAnalysisCacheShadow {
        @RealObject
        private SkipAnalysisCache realCache;
        private static volatile String targetEpisodeId;
        private static volatile CountDownLatch readEntered;
        private static volatile CountDownLatch allowReadReturn;

        static void reset() {
            CountDownLatch release = allowReadReturn;
            targetEpisodeId = null;
            readEntered = null;
            allowReadReturn = null;
            if (release != null) {
                release.countDown();
            }
        }

        @Implementation
        protected SkipAnalysisCache.Entry read(String feedId, String episodeId) throws IOException {
            SkipAnalysisCache.Entry result = Shadow.directlyOn(realCache, SkipAnalysisCache.class, "read",
                    ReflectionHelpers.ClassParameter.from(String.class, feedId),
                    ReflectionHelpers.ClassParameter.from(String.class, episodeId));
            if (episodeId != null && episodeId.equals(targetEpisodeId)) {
                CountDownLatch entered = readEntered;
                CountDownLatch allow = allowReadReturn;
                if (entered != null) {
                    entered.countDown();
                }
                if (allow != null) {
                    try {
                        allow.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
            return result;
        }
    }
}
