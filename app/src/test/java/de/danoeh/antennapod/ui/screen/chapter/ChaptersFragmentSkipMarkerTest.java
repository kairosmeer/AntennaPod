package de.danoeh.antennapod.ui.screen.chapter;

import de.danoeh.antennapod.playback.service.skip.SkipDetection;
import de.danoeh.antennapod.playback.service.skip.SkipMarker;
import de.danoeh.antennapod.playback.service.skip.SkipRule;
import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class ChaptersFragmentSkipMarkerTest {
    @Test
    public void selectsMissingMarkerTargetOnlyForBetweenRuleMissingDetections() {
        SkipRule between = new SkipRule("r1", "Ads", true, SkipRule.Type.BETWEEN, 10_000, 120_000,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 0, 0, 0, Collections.emptyList());
        SkipRule fixed = new SkipRule("r2", "Intro", true, SkipRule.Type.FIXED, 0, 0,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 15_000, 0, 0, Collections.emptyList());

        SkipDetection missingEnd = new SkipDetection("r1", SkipMarker.START, 60_000, 60_000,
                SkipDetection.Reason.MISSING_END);
        SkipDetection fallback = new SkipDetection("r1", SkipMarker.START, 60_000, 90_000,
                SkipDetection.Reason.FALLBACK);
        SkipDetection missingStart = new SkipDetection("r1", SkipMarker.END, 90_000, 90_000,
                SkipDetection.Reason.MISSING_START);
        SkipDetection pending = new SkipDetection("r1", SkipMarker.START, 60_000, 60_000,
                SkipDetection.Reason.PENDING);
        SkipDetection tooLong = new SkipDetection("r1", SkipMarker.START, 60_000, 60_000,
                SkipDetection.Reason.TOO_LONG);

        assertEquals(SkipMarker.END, ChaptersFragment.missingMarkerTarget(missingEnd, between));
        assertEquals(SkipMarker.END, ChaptersFragment.missingMarkerTarget(fallback, between));
        assertEquals(SkipMarker.START, ChaptersFragment.missingMarkerTarget(missingStart, between));
        assertNull(ChaptersFragment.missingMarkerTarget(pending, between));
        assertNull(ChaptersFragment.missingMarkerTarget(tooLong, between));
        assertNull(ChaptersFragment.missingMarkerTarget(missingEnd, fixed));
        assertNull(ChaptersFragment.missingMarkerTarget(missingEnd, null));
    }
}
