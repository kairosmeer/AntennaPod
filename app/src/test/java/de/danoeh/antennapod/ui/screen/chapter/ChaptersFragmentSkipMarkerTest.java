package de.danoeh.antennapod.ui.screen.chapter;

import android.content.Context;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.test.core.app.ApplicationProvider;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.playback.service.skip.SkipAnalysisSnapshot;
import de.danoeh.antennapod.playback.service.skip.SkipAnalysisStatus;
import de.danoeh.antennapod.playback.service.skip.SkipDetection;
import de.danoeh.antennapod.playback.service.skip.SkipMarker;
import de.danoeh.antennapod.playback.service.skip.SkipOccurrence;
import de.danoeh.antennapod.playback.service.skip.SkipRule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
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

    @Test
    public void chaptersDialogHasDirectRecyclerViewUnderSwipeRefreshAndEmptyLabel() {
        Context themed = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_AntennaPod_Light);
        View root = LayoutInflater.from(themed).inflate(R.layout.chapters_dialog, null, false);
        SwipeRefreshLayout swipeRefresh = root.findViewById(R.id.swipeRefresh);
        RecyclerView recyclerView = root.findViewById(R.id.recyclerView);
        TextView emptyView = root.findViewById(R.id.emptyView);

        assertNotNull(swipeRefresh);
        assertNotNull(recyclerView);
        assertNotNull(emptyView);
        assertEquals(swipeRefresh, recyclerView.getParent());
        assertFalse(recyclerView.getParent() instanceof NestedScrollView);
        assertEquals(themed.getString(R.string.no_chapters_label), emptyView.getText().toString());
    }

    @Test
    public void hasSkipContentHidesHeaderWhenNoRulesAndNoActiveAnalysis() {
        SkipRule rule = new SkipRule("r1", "Intro", true, SkipRule.Type.FIXED, 0, 0,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 15_000, 0, 0, Collections.emptyList());
        SkipAnalysisSnapshot notAnalyzed = SkipAnalysisSnapshot.notAnalyzed("1", "2");
        SkipAnalysisSnapshot noMatches = new SkipAnalysisSnapshot("1", "2", SkipAnalysisStatus.NO_MATCHES, 1,
                "id", 60_000, Collections.emptyList(), Collections.emptyList(), null, 1);
        SkipAnalysisSnapshot readyWithSkip = new SkipAnalysisSnapshot("1", "2", SkipAnalysisStatus.READY, 1,
                "id", 60_000, Collections.emptyList(),
                Collections.singletonList(new SkipOccurrence("r1", 0, 15_000, 0.95f)), null, 1);
        SkipAnalysisSnapshot error = new SkipAnalysisSnapshot("1", "2", SkipAnalysisStatus.ERROR, 1,
                "id", 60_000, Collections.emptyList(), Collections.emptyList(), "boom", 1);

        assertFalse(ChaptersFragment.hasSkipContent(notAnalyzed, Collections.emptyList()));
        assertFalse(ChaptersFragment.hasSkipContent(noMatches, Collections.emptyList()));
        assertTrue(ChaptersFragment.hasSkipContent(notAnalyzed, Collections.singletonList(rule)));
        assertTrue(ChaptersFragment.hasSkipContent(readyWithSkip, Collections.emptyList()));
        assertTrue(ChaptersFragment.hasSkipContent(error, Collections.emptyList()));
    }

    @Test
    public void resolveSkipDurationGuardsZeroAndNegativeDurations() {
        FeedMedia unknownDuration = new FeedMedia(null, "https://example.com/a.mp3", 0, "audio/mpeg");
        unknownDuration.setDuration(0);
        assertEquals(0, ChaptersFragment.resolveSkipDuration(null, unknownDuration));

        unknownDuration.setDuration(-5);
        assertEquals(0, ChaptersFragment.resolveSkipDuration(null, unknownDuration));

        unknownDuration.setDuration(42_000);
        assertEquals(42_000, ChaptersFragment.resolveSkipDuration(null, unknownDuration));
    }
}
