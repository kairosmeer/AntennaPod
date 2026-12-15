package de.danoeh.antennapod.ui.screen.feed.preferences.audioskip;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SkipPlayheadInterpolatorTest {
    @Test
    public void interpolatesSmoothlyAcrossQuantizedThreeHundredThirtyMillisecondTicks() {
        SkipPlayheadInterpolator interpolator = new SkipPlayheadInterpolator();
        interpolator.reset(1_000, 0);

        long previous = 1_000;
        for (long now = 16; now <= 1_000; now += 16) {
            long reported = 1_000 + (now / 330) * 330;
            long current = interpolator.update(reported, true, now, 0, 60_000);
            assertTrue("Expected monotonic position at t=" + now + ": " + previous + " -> " + current,
                    current >= previous);
            assertTrue("Expected smooth frame step at t=" + now + ": delta=" + (current - previous),
                    current - previous <= 24);
            previous = current;
        }
        assertEquals(2_000, previous, 24);
    }

    @Test
    public void preventsBackwardJitterWhenQuantizedTickArrivesSlightlyBehind() {
        SkipPlayheadInterpolator interpolator = new SkipPlayheadInterpolator();
        interpolator.reset(1_000, 0);

        assertEquals(1_320, interpolator.update(1_000, true, 320, 0, 60_000));
        assertEquals(1_320, interpolator.update(1_305, true, 336, 0, 60_000));
        assertEquals(1_321, interpolator.update(1_305, true, 352, 0, 60_000));
        assertEquals(1_337, interpolator.update(1_305, true, 368, 0, 60_000));
    }

    @Test
    public void freezesImmediatelyWhileBufferingOrPausedAndResumesSmoothly() {
        SkipPlayheadInterpolator interpolator = new SkipPlayheadInterpolator();
        interpolator.reset(5_000, 100);

        assertEquals(5_160, interpolator.update(5_000, true, 260, 0, 60_000));
        assertEquals(5_160, interpolator.update(5_000, false, 400, 0, 60_000));
        assertEquals(5_160, interpolator.update(5_000, false, 900, 0, 60_000));
        assertEquals(5_176, interpolator.update(5_000, true, 916, 0, 60_000));
    }

    @Test
    public void snapsOnExplicitSeekResetLargeDiscontinuityLoopAndEof() {
        SkipPlayheadInterpolator interpolator = new SkipPlayheadInterpolator();
        interpolator.reset(2_000, 0);
        assertEquals(2_100, interpolator.update(2_000, true, 100, 0, 60_000));

        interpolator.reset(12_000, 116);
        assertEquals(12_016, interpolator.update(12_000, true, 132, 0, 60_000));

        assertEquals(4_000, interpolator.update(4_000, true, 148, 0, 60_000));

        interpolator.reset(13_900, 150);
        assertEquals(14_000, interpolator.update(13_900, true, 300, 0, 14_000));
        interpolator.reset(10_000, 300);
        assertEquals(10_016, interpolator.update(10_000, true, 316, 0, 14_000));

        interpolator.reset(59_800, 400);
        assertEquals(60_000, interpolator.update(59_800, true, 700, 0, 60_000));
    }

    @Test
    public void capsPredictionWhenPlayerReportsStopAdvancing() {
        SkipPlayheadInterpolator interpolator = new SkipPlayheadInterpolator();
        interpolator.reset(1_000, 0);

        long stalled = interpolator.update(1_000, true, 2_000, 0, 60_000);
        assertEquals(1_450, stalled);
    }
}
