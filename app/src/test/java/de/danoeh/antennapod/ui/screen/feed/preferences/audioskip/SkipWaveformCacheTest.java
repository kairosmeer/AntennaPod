package de.danoeh.antennapod.ui.screen.feed.preferences.audioskip;

import de.danoeh.antennapod.playback.service.skip.SkipWaveform;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SkipWaveformCacheTest {
    @Test
    public void cachesDecodedRangeAndServesZoomedSubrangesWithoutRedecode() {
        SkipWaveformCache cache = new SkipWaveformCache();
        SkipWaveform initial = constantWaveform(10_000, 30_000, 1_000, -0.4f, 0.7f);
        cache.put(initial, true);

        assertNull(cache.missingSpan(10_000, 30_000, 120_000));
        assertNull(cache.missingSpan(14_000, 18_000, 120_000));
        assertTrue(cache.isCovered(12_000, 16_000));

        SkipWaveform zoomed = cache.slice(14_000, 18_000);
        assertNotNull(zoomed);
        assertEquals(14_000, zoomed.startMs);
        assertEquals(18_000, zoomed.endMs);
        assertEquals(200, zoomed.maximum.length);
        assertEquals(-0.4f, zoomed.minimum[100], 0.0001f);
        assertEquals(0.7f, zoomed.maximum[100], 0.0001f);
    }

    @Test
    public void panningRequestsOnlyUncoveredTailAndStitchesSeamlessly() {
        SkipWaveformCache cache = new SkipWaveformCache();
        cache.put(constantWaveform(10_000, 30_000, 1_000, -0.3f, 0.5f), true);

        SkipWaveformCache.Range rightGap = cache.missingSpan(15_000, 35_000, 120_000);
        assertNotNull(rightGap);
        assertEquals(30_000, rightGap.startMs);
        assertEquals(35_000, rightGap.endMs);

        cache.put(constantWaveform(30_000, 35_000, 250, -0.8f, 0.9f), true);
        assertNull(cache.missingSpan(15_000, 35_000, 120_000));

        SkipWaveform stitchedRight = cache.slice(15_000, 35_000);
        assertNotNull(stitchedRight);
        assertEquals(15_000, stitchedRight.startMs);
        assertEquals(35_000, stitchedRight.endMs);
        assertEquals(0.5f, stitchedRight.maximum[100], 0.0001f);
        assertEquals(0.9f, stitchedRight.maximum[stitchedRight.maximum.length - 10], 0.0001f);

        SkipWaveformCache.Range leftGap = cache.missingSpan(5_000, 25_000, 120_000);
        assertNotNull(leftGap);
        assertEquals(5_000, leftGap.startMs);
        assertEquals(10_000, leftGap.endMs);

        cache.put(constantWaveform(5_000, 10_000, 250, -0.2f, 0.25f), true);
        assertNull(cache.missingSpan(5_000, 35_000, 120_000));
        SkipWaveform full = cache.slice(5_000, 35_000);
        assertNotNull(full);
        assertEquals(5_000, full.startMs);
        assertEquals(35_000, full.endMs);
        assertEquals(0.25f, full.maximum[10], 0.0001f);
        assertEquals(0.5f, full.maximum[500], 0.0001f);
        assertEquals(0.9f, full.maximum[full.maximum.length - 10], 0.0001f);
    }

    @Test
    public void zoomOutFillsLeftAndRightGapsAndPadsTinySpans() {
        SkipWaveformCache cache = new SkipWaveformCache();
        cache.put(constantWaveform(10_000, 20_000, 500, -0.5f, 0.5f), true);

        SkipWaveformCache.Range first = cache.missingSpan(0, 30_000, 60_000);
        assertNotNull(first);
        assertEquals(0, first.startMs);
        assertEquals(10_000, first.endMs);
        cache.put(constantWaveform(0, 10_000, 500, -0.2f, 0.2f), true);

        SkipWaveformCache.Range second = cache.missingSpan(0, 30_000, 60_000);
        assertNotNull(second);
        assertEquals(20_000, second.startMs);
        assertEquals(30_000, second.endMs);
        cache.put(constantWaveform(20_000, 30_000, 500, -0.6f, 0.6f), true);

        assertNull(cache.missingSpan(0, 30_000, 60_000));

        SkipWaveformCache.Range tiny = cache.missingSpan(0, 30_050, 60_000);
        assertNotNull(tiny);
        assertTrue(tiny.endMs - tiny.startMs >= 100);
    }

    @Test
    public void progressiveUpdateExcludesTrailingBucketUntilComplete() {
        SkipWaveformCache cache = new SkipWaveformCache();
        SkipWaveform partial = constantWaveform(0, 1_000, 20, -0.5f, 0.5f);
        cache.put(partial, false);

        assertTrue(cache.isCovered(0, 950));
        assertFalse(cache.isCovered(0, 1_000));
        SkipWaveform partialSlice = cache.slice(0, 1_000);
        assertNotNull(partialSlice);
        assertTrue(partialSlice.endMs < 1_000);

        cache.put(partial, true);
        assertTrue(cache.isCovered(0, 1_000));
        assertNull(cache.missingSpan(0, 1_000, 60_000));
    }

    @Test
    public void localPrefetchCoversSixtySecondsAheadInChunksThenFifteenSecondsBehind() {
        SkipWaveformCache cache = new SkipWaveformCache();
        cache.put(constantWaveform(30_000, 50_000, 1_000, -0.3f, 0.3f), true);

        SkipWaveformCache.Range firstAhead = cache.nextPrefetchSpan(30_000, 50_000, 300_000, false);
        assertNotNull(firstAhead);
        assertEquals(50_000, firstAhead.startMs);
        assertEquals(80_000, firstAhead.endMs);
        cache.put(constantWaveform(firstAhead.startMs, firstAhead.endMs, 1_500, -0.4f, 0.4f), true);

        SkipWaveformCache.Range secondAhead = cache.nextPrefetchSpan(30_000, 50_000, 300_000, false);
        assertNotNull(secondAhead);
        assertEquals(80_000, secondAhead.startMs);
        assertEquals(110_000, secondAhead.endMs);
        cache.put(constantWaveform(secondAhead.startMs, secondAhead.endMs, 1_500, -0.5f, 0.5f), true);

        SkipWaveformCache.Range behind = cache.nextPrefetchSpan(30_000, 50_000, 300_000, false);
        assertNotNull(behind);
        assertEquals(15_000, behind.startMs);
        assertEquals(30_000, behind.endMs);
        cache.put(constantWaveform(behind.startMs, behind.endMs, 750, -0.2f, 0.2f), true);

        assertNull(cache.nextPrefetchSpan(30_000, 50_000, 300_000, false));
    }

    @Test
    public void streamingPrefetchCoversFortySecondsAheadOnlyWithoutBehind() {
        SkipWaveformCache cache = new SkipWaveformCache();
        cache.put(constantWaveform(30_000, 50_000, 1_000, -0.3f, 0.3f), true);

        SkipWaveformCache.Range firstAhead = cache.nextPrefetchSpan(30_000, 50_000, 300_000, true);
        assertNotNull(firstAhead);
        assertEquals(50_000, firstAhead.startMs);
        assertEquals(80_000, firstAhead.endMs);
        cache.put(constantWaveform(firstAhead.startMs, firstAhead.endMs, 1_500, -0.4f, 0.4f), true);

        SkipWaveformCache.Range secondAhead = cache.nextPrefetchSpan(30_000, 50_000, 300_000, true);
        assertNotNull(secondAhead);
        assertEquals(80_000, secondAhead.startMs);
        assertEquals(90_000, secondAhead.endMs);
        cache.put(constantWaveform(secondAhead.startMs, secondAhead.endMs, 500, -0.5f, 0.5f), true);

        assertNull(cache.nextPrefetchSpan(30_000, 50_000, 300_000, true));
        assertFalse(cache.isCovered(15_000, 30_000));
    }

    @Test
    public void prefetchClampsToEpisodeBoundsAndSkipsAlreadyCachedRanges() {
        SkipWaveformCache cache = new SkipWaveformCache();
        cache.put(constantWaveform(80_000, 100_000, 1_000, -0.3f, 0.3f), true);
        cache.put(constantWaveform(105_000, 110_000, 250, -0.6f, 0.6f), true);

        SkipWaveformCache.Range firstGap = cache.nextPrefetchSpan(80_000, 100_000, 115_000, false);
        assertNotNull(firstGap);
        assertEquals(100_000, firstGap.startMs);
        assertEquals(105_000, firstGap.endMs);
        cache.put(constantWaveform(firstGap.startMs, firstGap.endMs, 250, -0.4f, 0.4f), true);

        SkipWaveformCache.Range secondGap = cache.nextPrefetchSpan(80_000, 100_000, 115_000, false);
        assertNotNull(secondGap);
        assertEquals(110_000, secondGap.startMs);
        assertEquals(115_000, secondGap.endMs);
        cache.put(constantWaveform(secondGap.startMs, secondGap.endMs, 250, -0.5f, 0.5f), true);

        SkipWaveformCache.Range behind = cache.nextPrefetchSpan(80_000, 100_000, 115_000, false);
        assertNotNull(behind);
        assertEquals(65_000, behind.startMs);
        assertEquals(80_000, behind.endMs);
        cache.put(constantWaveform(behind.startMs, behind.endMs, 750, -0.2f, 0.2f), true);

        assertNull(cache.nextPrefetchSpan(80_000, 100_000, 115_000, false));

        SkipWaveformCache startBounded = new SkipWaveformCache();
        startBounded.put(constantWaveform(5_000, 25_000, 1_000, -0.3f, 0.3f), true);
        assertNull(startBounded.nextPrefetchSpan(5_000, 25_000, 25_000, true));
        SkipWaveformCache.Range clampedBehind = startBounded.nextPrefetchSpan(5_000, 25_000, 25_000, false);
        assertNotNull(clampedBehind);
        assertEquals(0, clampedBehind.startMs);
        assertEquals(5_000, clampedBehind.endMs);
    }

    @Test
    public void jumpingForwardIntoPrefetchedRangeIsCompleteCacheHit() {
        SkipWaveformCache cache = new SkipWaveformCache();
        cache.put(constantWaveform(10_000, 30_000, 1_000, -0.2f, 0.2f), true);

        SkipWaveformCache.Range firstChunk = cache.nextPrefetchSpan(10_000, 30_000, 300_000, false);
        assertNotNull(firstChunk);
        assertEquals(30_000, firstChunk.startMs);
        assertEquals(60_000, firstChunk.endMs);
        cache.put(constantWaveform(30_000, 45_000, 750, -0.5f, 0.6f), false);
        assertTrue(cache.isCovered(30_000, 44_900));
        cache.put(constantWaveform(30_000, 60_000, 1_500, -0.5f, 0.6f), true);

        SkipWaveformCache.Range secondChunk = cache.nextPrefetchSpan(10_000, 30_000, 300_000, false);
        assertNotNull(secondChunk);
        assertEquals(60_000, secondChunk.startMs);
        assertEquals(90_000, secondChunk.endMs);
        cache.put(constantWaveform(60_000, 90_000, 1_500, -0.7f, 0.8f), true);

        assertNull(cache.missingSpan(45_000, 65_000, 300_000));
        assertTrue(cache.isCovered(45_000, 65_000));
        SkipWaveform jumped = cache.slice(45_000, 65_000);
        assertNotNull(jumped);
        assertEquals(45_000, jumped.startMs);
        assertEquals(65_000, jumped.endMs);
        assertEquals(0.6f, jumped.maximum[100], 0.0001f);
        assertEquals(0.8f, jumped.maximum[jumped.maximum.length - 10], 0.0001f);

        assertNull(cache.missingSpan(70_000, 90_000, 300_000));
        assertTrue(cache.isCovered(70_000, 90_000));
    }

    @Test
    public void subTwentyMillisecondPutMergesPeaksWithinSameBucketAndReplacesCoarseValues() {
        SkipWaveformCache cache = new SkipWaveformCache();
        cache.put(constantWaveform(0, 1_000, 20, -0.8f, 0.85f), true);

        int points = 250;
        float[] minimum = new float[points];
        float[] maximum = new float[points];
        Arrays.fill(minimum, -0.02f);
        Arrays.fill(maximum, 0.02f);
        minimum[0] = -0.10f;
        maximum[0] = 0.12f;
        minimum[1] = -0.65f;
        maximum[1] = 0.72f;
        for (int index = 5; index < 10; index++) {
            minimum[index] = -0.05f;
            maximum[index] = 0.04f;
        }
        cache.put(new SkipWaveform(0, 1_000, minimum, maximum), true);

        SkipWaveform sliced = cache.slice(0, 1_000);
        assertNotNull(sliced);
        assertEquals(50, sliced.maximum.length);
        assertEquals(-0.65f, sliced.minimum[0], 0.0001f);
        assertEquals(0.72f, sliced.maximum[0], 0.0001f);
        assertEquals(-0.05f, sliced.minimum[1], 0.0001f);
        assertEquals(0.04f, sliced.maximum[1], 0.0001f);
    }

    private static SkipWaveform constantWaveform(long startMs, long endMs, int points, float min, float max) {
        float[] minimum = new float[points];
        float[] maximum = new float[points];
        Arrays.fill(minimum, min);
        Arrays.fill(maximum, max);
        return new SkipWaveform(startMs, endMs, minimum, maximum);
    }
}
