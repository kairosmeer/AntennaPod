package de.danoeh.antennapod.playback.service.skip;

import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
public class SkipStorageTest {
    @Test
    public void fingerprintsRoundTripWithoutDependingOnSourceEpisode() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        SkipRuleStore store = new SkipRuleStore(context);
        String feedId = UUID.randomUUID().toString();
        int[] hashes = new int[61];
        Arrays.fill(hashes, 0x456789ab);
        AudioFingerprint fingerprint = new AudioFingerprint(8_000, 64, 32, hashes);
        SkipSample sample = new SkipSample("sample", SkipMarker.START, 2_000, 0, 42_000, fingerprint);
        SkipRule rule = new SkipRule("rule", "Intro", true, SkipRule.Type.FIXED, 0, 0,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 5_000, 0, 0,
                Collections.singletonList(sample)).withUseStartAsEnd(true);
        store.write(feedId, new SkipRuleStore.RuleSet(7, Collections.singletonList(rule)));
        SkipRuleStore.RuleSet restored = new SkipRuleStore(context).read(feedId);
        assertEquals(7, restored.revision);
        assertEquals(fingerprint, restored.rules.get(0).samples.get(0).fingerprint);
        assertEquals(42_000, restored.rules.get(0).samples.get(0).sourcePositionMs);
        assertEquals("Intro", restored.rules.get(0).name);
        assertTrue(restored.rules.get(0).useStartAsEnd);
    }

    @Test
    public void malformedSavedRuleBecomesCheckedError() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        SkipRuleStore store = new SkipRuleStore(context);
        String feedId = UUID.randomUUID().toString();
        File file = new File(new File(context.getFilesDir(), "skip-rules"), SkipStorageKey.digest(feedId) + ".json");
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write("{\"version\":2,\"rules\":[{\"type\":\"INVALID\"}]}".getBytes(StandardCharsets.UTF_8));
        }
        try {
            store.read(feedId);
            fail("Malformed rule was accepted");
        } catch (IOException error) {
            assertTrue(error.getMessage().contains("Cannot read"));
        }
    }

    @Test
    public void missingSharedMarkerFieldDefaultsToFalse() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        SkipRuleStore store = new SkipRuleStore(context);
        String feedId = UUID.randomUUID().toString();
        int[] hashes = new int[61];
        Arrays.fill(hashes, 0x456789ab);
        StringBuilder hashesJson = new StringBuilder();
        for (int index = 0; index < hashes.length; index++) {
            if (index > 0) {
                hashesJson.append(',');
            }
            hashesJson.append(hashes[index]);
        }
        String sample = "{\"id\":\"%s\",\"marker\":\"%s\",\"durationMs\":2000,"
                + "\"sampleRate\":8000,\"frameMs\":64,\"hopMs\":32,\"hashes\":[" + hashesJson + "]}";
        String json = "{\"version\":2,\"rules\":[{\"id\":\"rule\",\"name\":\"Ads\","
                + "\"type\":\"BETWEEN\",\"samples\":["
                + String.format(sample, "start", "START") + ","
                + String.format(sample, "end", "END") + "]}]}";
        File file = new File(new File(context.getFilesDir(), "skip-rules"), SkipStorageKey.digest(feedId) + ".json");
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(json.getBytes(StandardCharsets.UTF_8));
        }
        assertTrue(!store.read(feedId).rules.get(0).useStartAsEnd);
    }

    @Test
    public void cachePreservesSourceRevisionCoverageAndMarkerSample() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        SkipAnalysisCache cache = new SkipAnalysisCache(context.getFilesDir());
        String feedId = UUID.randomUUID().toString();
        SkipAnalysisCache.Entry entry = new SkipAnalysisCache.Entry("source:size:mtime", 12, 100_000,
                Arrays.asList(new SkipCoverage(0, 30_000), new SkipCoverage(60_000, 90_000)),
                Collections.singletonList(new SkipMarkerHit("rule", "alternate", SkipMarker.END, 65_000, 0.91f)));
        cache.write(feedId, "episode", entry);
        SkipAnalysisCache.Entry restored = cache.read(feedId, "episode");
        assertEquals(entry.sourceIdentity, restored.sourceIdentity);
        assertEquals(12, restored.rulesRevision);
        assertEquals(2, restored.coverage.size());
        assertEquals(60_000, restored.coverage.get(1).startMs);
        assertEquals("alternate", restored.hits.get(0).sampleId);
        assertEquals(65_000, restored.hits.get(0).timeMs);
    }

    @Test
    public void cacheCanBeDeletedForEpisode() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        SkipAnalysisCache cache = new SkipAnalysisCache(context.getFilesDir());
        String feedId = UUID.randomUUID().toString();
        cache.write(feedId, "episode", new SkipAnalysisCache.Entry("source", 1, 100_000,
                Collections.singletonList(new SkipCoverage(0, 30_000)), Collections.emptyList()));
        cache.delete(feedId, "episode");
        assertNull(cache.read(feedId, "episode"));
    }

    @Test
    public void cachePreservesRequestedDurationAndDefaultsWhenMissing() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        File root = new File(context.getCacheDir(), "skip-storage-test-" + UUID.randomUUID());
        SkipAnalysisCache cache = new SkipAnalysisCache(root);
        String feedId = UUID.randomUUID().toString();
        SkipAnalysisCache.Entry entry = new SkipAnalysisCache.Entry("source:1:1", 3, 99_712, 100_000, true,
                Collections.singletonList(new SkipCoverage(0, 99_712)), Collections.emptyList());
        cache.write(feedId, "ep1", entry);
        SkipAnalysisCache.Entry restored = cache.read(feedId, "ep1");
        assertEquals(99_712, restored.durationMs);
        assertEquals(100_000, restored.requestedDurationMs);
        assertTrue(restored.reachedEof);

        File legacyFile = new File(new File(root, "skip-analysis"),
                SkipStorageKey.digest(feedId + "\nlegacy") + ".json");
        try (FileOutputStream output = new FileOutputStream(legacyFile)) {
            String legacyJson = "{\"version\":5,\"sourceIdentity\":\"source:1:1\",\"rulesRevision\":3,"
                    + "\"durationMs\":50000,\"coverage\":[[0,50000]],\"hits\":[]}";
            output.write(legacyJson.getBytes(StandardCharsets.UTF_8));
        }
        SkipAnalysisCache.Entry legacy = cache.read(feedId, "legacy");
        assertEquals(50_000, legacy.durationMs);
        assertEquals(50_000, legacy.requestedDurationMs);
        assertFalse(legacy.reachedEof);
    }

    @Test
    public void cacheDiscardsStaleVersionFourEntriesCleanly() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        File root = new File(context.getCacheDir(), "skip-stale-v4-test-" + UUID.randomUUID());
        SkipAnalysisCache cache = new SkipAnalysisCache(root);
        String feedId = UUID.randomUUID().toString();
        File staleFile = new File(new File(root, "skip-analysis"),
                SkipStorageKey.digest(feedId + "\nstale") + ".json");
        try (FileOutputStream output = new FileOutputStream(staleFile)) {
            String staleJson = "{\"version\":4,\"sourceIdentity\":\"source:1:1\",\"rulesRevision\":3,"
                    + "\"durationMs\":50000,\"requestedDurationMs\":50000,\"eof\":true,"
                    + "\"coverage\":[[0,50000]],\"hits\":[{\"ruleId\":\"r1\",\"sampleId\":\"s1\","
                    + "\"marker\":\"START\",\"timeMs\":10000,\"score\":0.82}]}";
            output.write(staleJson.getBytes(StandardCharsets.UTF_8));
        }
        assertNull(cache.read(feedId, "stale"));
    }

    @Test
    public void ruleStoreCanDeleteFeedFile() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        SkipRuleStore store = new SkipRuleStore(context);
        String feedId = UUID.randomUUID().toString();
        store.write(feedId, new SkipRuleStore.RuleSet(2, Collections.emptyList()));
        File file = new File(new File(context.getFilesDir(), "skip-rules"),
                SkipStorageKey.digest(feedId) + ".json");
        assertTrue(file.exists());
        store.delete(feedId);
        assertFalse(file.exists());
        assertEquals(0, store.read(feedId).revision);
    }

    @Test
    public void cacheEvictsOldestFilesByLastModifiedWhenExceedingLimit() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        File root = new File(context.getCacheDir(), "skip-evict-test-" + UUID.randomUUID());
        SkipAnalysisCache cache = new SkipAnalysisCache(root, 3);
        String feedId = UUID.randomUUID().toString();
        SkipAnalysisCache.Entry entry = new SkipAnalysisCache.Entry("source", 1, 10_000,
                Collections.singletonList(new SkipCoverage(0, 10_000)), Collections.emptyList());

        File dir = new File(root, "skip-analysis");
        cache.write(feedId, "ep1", entry);
        File file1 = new File(dir, SkipStorageKey.digest(feedId + "\nep1") + ".json");
        assertTrue(file1.setLastModified(1_000L));

        cache.write(feedId, "ep2", entry);
        File file2 = new File(dir, SkipStorageKey.digest(feedId + "\nep2") + ".json");
        assertTrue(file2.setLastModified(2_000L));

        cache.write(feedId, "ep3", entry);
        File file3 = new File(dir, SkipStorageKey.digest(feedId + "\nep3") + ".json");
        assertTrue(file3.setLastModified(3_000L));

        cache.write(feedId, "ep4", entry);

        assertNull(cache.read(feedId, "ep1"));
        assertTrue(cache.read(feedId, "ep2") != null);
        assertTrue(cache.read(feedId, "ep3") != null);
        assertTrue(cache.read(feedId, "ep4") != null);
    }

    @Test
    public void durableCacheDoesNotEvictBeyondDefaultLruLimit() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        File root = new File(context.getFilesDir(), "skip-durable-test-" + UUID.randomUUID());
        SkipAnalysisCache cache = SkipAnalysisCache.durable(root);
        String feedId = UUID.randomUUID().toString();
        SkipAnalysisCache.Entry entry = new SkipAnalysisCache.Entry("source", 1, 10_000,
                Collections.singletonList(new SkipCoverage(0, 10_000)), Collections.emptyList());

        int count = SkipAnalysisCache.DEFAULT_MAX_ENTRIES + 10;
        for (int index = 0; index < count; index++) {
            cache.write(feedId, "ep" + index, entry);
        }

        assertTrue(cache.read(feedId, "ep0") != null);
        assertTrue(cache.read(feedId, "ep" + (count - 1)) != null);
        for (int index = 0; index < count; index++) {
            cache.delete(feedId, "ep" + index);
        }
    }

    @Test
    public void durableCacheDeletesEntriesForFeedAndStaleRevisions() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        File root = new File(context.getFilesDir(), "skip-feed-delete-test-" + UUID.randomUUID());
        SkipAnalysisCache cache = SkipAnalysisCache.durable(root);
        String feedA = UUID.randomUUID().toString();
        String feedB = UUID.randomUUID().toString();
        SkipAnalysisCache.Entry rev1 = new SkipAnalysisCache.Entry("source", 1, 10_000,
                Collections.singletonList(new SkipCoverage(0, 10_000)), Collections.emptyList());
        SkipAnalysisCache.Entry rev2 = new SkipAnalysisCache.Entry("source", 2, 10_000,
                Collections.singletonList(new SkipCoverage(0, 10_000)), Collections.emptyList());

        cache.write(feedA, "ep1", rev1);
        cache.write(feedA, "ep2", rev2);
        cache.write(feedB, "ep1", rev1);

        cache.deleteFeedBeforeRevision(feedA, 2);
        assertNull(cache.read(feedA, "ep1"));
        assertTrue(cache.read(feedA, "ep2") != null);
        assertTrue(cache.read(feedB, "ep1") != null);

        cache.deleteFeed(feedA);
        assertNull(cache.read(feedA, "ep2"));
        assertTrue(cache.read(feedB, "ep1") != null);
        cache.delete(feedB, "ep1");
    }

    @Test
    public void snapshotCoverageHelpersComputeMergedDurationAndPercentageAcrossDisjointRanges() {
        SkipAnalysisSnapshot empty = new SkipAnalysisSnapshot("f", "e", SkipAnalysisStatus.ANALYZING, 1,
                "id", 100_000, Collections.emptyList(), Collections.emptyList(), null, 1);
        assertEquals(0, empty.getCoveredDurationMs());
        assertEquals(0, empty.getCoveragePercent());
        assertFalse(empty.isFullyCovered());

        SkipAnalysisSnapshot disjoint = new SkipAnalysisSnapshot("f", "e", SkipAnalysisStatus.ANALYZING, 1,
                "id", 100_000, Arrays.asList(new SkipCoverage(60_000, 80_000), new SkipCoverage(0, 30_000)),
                Collections.emptyList(), null, 1);
        assertEquals(50_000, disjoint.getCoveredDurationMs());
        assertEquals(50, disjoint.getCoveragePercent());
        assertFalse(disjoint.isFullyCovered());

        SkipAnalysisSnapshot overlapping = new SkipAnalysisSnapshot("f", "e", SkipAnalysisStatus.ANALYZING, 1,
                "id", 100_000, Arrays.asList(new SkipCoverage(0, 40_000), new SkipCoverage(20_000, 60_000)),
                Collections.emptyList(), null, 1);
        assertEquals(60_000, overlapping.getCoveredDurationMs());
        assertEquals(60, overlapping.getCoveragePercent());

        SkipAnalysisSnapshot almostDone = new SkipAnalysisSnapshot("f", "e", SkipAnalysisStatus.ANALYZING, 1,
                "id", 100_000, Collections.singletonList(new SkipCoverage(0, 99_900)),
                Collections.emptyList(), null, 1);
        assertEquals(99, almostDone.getCoveragePercent());
        assertFalse(almostDone.isFullyCovered());

        SkipAnalysisSnapshot complete = new SkipAnalysisSnapshot("f", "e", SkipAnalysisStatus.READY, 1,
                "id", 100_000, Collections.singletonList(new SkipCoverage(0, 100_000)),
                Collections.emptyList(), null, 1);
        assertEquals(100_000, complete.getCoveredDurationMs());
        assertEquals(100, complete.getCoveragePercent());
        assertTrue(complete.isFullyCovered());
    }
}
