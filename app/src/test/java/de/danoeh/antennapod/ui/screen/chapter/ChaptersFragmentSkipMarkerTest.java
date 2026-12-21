package de.danoeh.antennapod.ui.screen.chapter;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.test.core.app.ApplicationProvider;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.playback.service.skip.AudioFingerprint;
import de.danoeh.antennapod.playback.service.skip.SkipAnalysisSnapshot;
import de.danoeh.antennapod.playback.service.skip.SkipAnalysisStatus;
import de.danoeh.antennapod.playback.service.skip.SkipCoverage;
import de.danoeh.antennapod.playback.service.skip.SkipDetection;
import de.danoeh.antennapod.playback.service.skip.SkipMarker;
import de.danoeh.antennapod.playback.service.skip.SkipOccurrence;
import de.danoeh.antennapod.playback.service.skip.SkipRule;
import de.danoeh.antennapod.playback.service.skip.SkipSample;
import de.danoeh.antennapod.playback.service.skip.SkipStreamingSource;
import de.danoeh.antennapod.ui.screen.feed.preferences.audioskip.AudioSkipRulesActivity;
import de.danoeh.antennapod.ui.screen.playback.audio.ChapterSeekBar;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(shadows = ChaptersFragmentSkipMarkerTest.StreamingSourceShadow.class)
public class ChaptersFragmentSkipMarkerTest {
    @Before
    public void setUp() {
        StreamingSourceShadow.availableUri = null;
    }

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

    @Test
    public void formatsDualMatchScoreForBetweenAndSingleMatchScoreForFixed() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_AntennaPod_Light);
        SkipOccurrence between = new SkipOccurrence("r1", 10_000, 32_000, 0.82f, 1.0f, 0.82f,
                SkipRule.Type.BETWEEN, "s1", "e1", 12_000, 30_000);
        SkipOccurrence fixed = new SkipOccurrence("r2", 5_000, 20_000, 0.95f, 0.95f, Float.NaN,
                SkipRule.Type.FIXED, "s2", null, 7_000, -1);

        assertEquals("Match: 100% / 82%", ChaptersFragment.formatMatchQuality(context, between));
        assertEquals("Match: 95%", ChaptersFragment.formatMatchQuality(context, fixed));
        assertEquals(context.getString(R.string.audio_skip_playback_detected_with_pair_quality_accessibility,
                        "00:10", "00:32", 100, 82),
                ChaptersFragment.formatOccurrenceAccessibility(context, between, "00:10", "00:32"));
        assertEquals(context.getString(R.string.audio_skip_playback_detected_with_quality_accessibility,
                        "00:05", "00:20", 95),
                ChaptersFragment.formatOccurrenceAccessibility(context, fixed, "00:05", "00:20"));

        ChapterSeekBar seekBar = new ChapterSeekBar(context);
        SkipAnalysisSnapshot pairedSnapshot = new SkipAnalysisSnapshot("1", "2", SkipAnalysisStatus.READY, 1,
                "id", 60_000, Collections.emptyList(), Collections.singletonList(between), null, 1);
        seekBar.setSkipAnalysis(pairedSnapshot);
        assertTrue(seekBar.getContentDescription().toString().contains("start match 100 percent, end match 82 percent"));

        SkipAnalysisSnapshot singleSnapshot = new SkipAnalysisSnapshot("1", "2", SkipAnalysisStatus.READY, 1,
                "id", 60_000, Collections.emptyList(), Collections.singletonList(fixed), null, 1);
        seekBar.setSkipAnalysis(singleSnapshot);
        assertTrue(seekBar.getContentDescription().toString().contains("match quality 95 percent"));
    }

    @Test
    public void skipAnalysisLayoutsContainEditAndManageRulesButtons() {
        Context themed = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_AntennaPod_Light);
        LayoutInflater inflater = LayoutInflater.from(themed);
        View row = inflater.inflate(R.layout.skip_analysis_row, null, false);
        assertNotNull(row.findViewById(R.id.skipAnalysisListen));
        assertNotNull(row.findViewById(R.id.skipAnalysisJump));
        Button editButton = row.findViewById(R.id.skipAnalysisEdit);
        assertNotNull(editButton);
        assertEquals(themed.getString(R.string.audio_skip_playback_edit), editButton.getText().toString());

        View section = inflater.inflate(R.layout.skip_analysis_section, null, false);
        Button manageRules = section.findViewById(R.id.skipAnalysisManageRules);
        assertNotNull(manageRules);
        assertEquals(themed.getString(R.string.audio_skip_playback_manage_rules), manageRules.getText().toString());
    }

    @Test
    public void occurrenceEditIntentsPopulateExactSelectionRangesAndReplaceSampleIds() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_AntennaPod_Light);
        Uri uri = Uri.parse("file:///episode.mp3");
        AudioFingerprint fp = new AudioFingerprint(8_000, 64, 32, new int[30]);
        SkipRule between = new SkipRule("r1", "Ads", true, SkipRule.Type.BETWEEN, 10_000, 120_000,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 0, 0, 0, Arrays.asList(
                new SkipSample("s1", SkipMarker.START, 2_000, 0, fp),
                new SkipSample("e1", SkipMarker.END, 2_000, 0, fp)));
        SkipOccurrence paired = new SkipOccurrence("r1", 10_000, 32_000, 0.82f, 1.0f, 0.82f,
                SkipRule.Type.BETWEEN, "s1", "e1", 12_000, 30_000);

        Intent startIntent = ChaptersFragment.createOccurrenceEditIntent(
                context, 7L, between, paired, SkipMarker.START, 99L, uri, 15_000L, 600_000L);
        assertEquals("r1", startIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_RULE_ID));
        assertEquals(SkipMarker.START.name(), startIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_TARGET_MARKER));
        assertEquals(10_000L, startIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_SELECTION_START, -1));
        assertEquals(12_000L, startIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_SELECTION_END, -1));
        assertEquals("s1", startIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_REPLACE_SAMPLE_ID));

        Intent endIntent = ChaptersFragment.createOccurrenceEditIntent(
                context, 7L, between, paired, SkipMarker.END, 99L, uri, 15_000L, 600_000L);
        assertEquals(SkipMarker.END.name(), endIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_TARGET_MARKER));
        assertEquals(30_000L, endIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_SELECTION_START, -1));
        assertEquals(32_000L, endIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_SELECTION_END, -1));
        assertEquals("e1", endIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_REPLACE_SAMPLE_ID));

        SkipRule shared = between.withUseStartAsEnd(true);
        SkipOccurrence sharedPaired = new SkipOccurrence("r1", 10_000, 32_000, 0.85f, 0.96f, 0.85f,
                SkipRule.Type.BETWEEN, "s1", "s1", 12_000, 30_000);
        Intent sharedEndIntent = ChaptersFragment.createOccurrenceEditIntent(
                context, 7L, shared, sharedPaired, SkipMarker.END, 99L, uri, 15_000L, 600_000L);
        assertEquals(SkipMarker.END.name(), sharedEndIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_TARGET_MARKER));
        assertEquals(30_000L, sharedEndIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_SELECTION_START, -1));
        assertEquals(32_000L, sharedEndIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_SELECTION_END, -1));
        assertNull(sharedEndIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_REPLACE_SAMPLE_ID));

        SkipOccurrence fallback = new SkipOccurrence("r1", 10_000, 25_000, 0.91f, 0.91f, Float.NaN,
                SkipRule.Type.BETWEEN, "s1", null, 12_000, -1);
        Intent fallbackEndIntent = ChaptersFragment.createOccurrenceEditIntent(
                context, 7L, between, fallback, SkipMarker.END, 99L, uri, 15_000L, 600_000L);
        assertEquals(SkipMarker.END.name(),
                fallbackEndIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_TARGET_MARKER));
        assertEquals(25_000L, fallbackEndIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_POSITION, -1));
        assertEquals(-1L, fallbackEndIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_SELECTION_START, -1));
        assertNull(fallbackEndIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_REPLACE_SAMPLE_ID));

        Intent settingsIntent = ChaptersFragment.createOccurrenceEditIntent(
                context, 7L, between, paired, null, 99L, uri, 15_000L, 600_000L);
        assertEquals("r1", settingsIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_RULE_ID));
        assertNull(settingsIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_TARGET_MARKER));
        assertTrue(settingsIntent.getBooleanExtra(AudioSkipRulesActivity.EXTRA_PLAYER_ORIGIN, false));

        SkipRule fixed = new SkipRule("r2", "Intro", true, SkipRule.Type.FIXED, 0, 0,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 15_000, 0, 0,
                Collections.singletonList(new SkipSample("s2", SkipMarker.START, 1_800, 0, fp)));
        SkipOccurrence fixedOccurrence = new SkipOccurrence("r2", 5_000, 20_000, 0.94f, 0.94f, Float.NaN,
                SkipRule.Type.FIXED, "s2", null, 6_800, -1);
        Intent fixedIntent = ChaptersFragment.createOccurrenceEditIntent(
                context, 7L, fixed, fixedOccurrence, SkipMarker.START, 99L, uri, 15_000L, 600_000L);
        assertEquals("r2", fixedIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_RULE_ID));
        assertEquals(SkipMarker.START.name(), fixedIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_TARGET_MARKER));
        assertEquals(5_000L, fixedIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_SELECTION_START, -1));
        assertEquals(6_800L, fixedIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_SELECTION_END, -1));
        assertEquals("s2", fixedIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_REPLACE_SAMPLE_ID));

        SkipRule finish = new SkipRule("r3", "Outro", true, SkipRule.Type.FINISH, 0, 0,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 0, 0, 0,
                Collections.singletonList(new SkipSample("s3", SkipMarker.START, 1_500, 0, fp)));
        SkipOccurrence finishOccurrence = new SkipOccurrence("r3", 580_000, 600_000, 0.95f, 0.95f, Float.NaN,
                SkipRule.Type.FINISH, "s3", null, 581_500, -1);
        Intent finishIntent = ChaptersFragment.createOccurrenceEditIntent(
                context, 7L, finish, finishOccurrence, SkipMarker.START, 99L, uri, 15_000L, 600_000L);
        assertEquals("r3", finishIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_RULE_ID));
        assertEquals(SkipMarker.START.name(), finishIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_TARGET_MARKER));
        assertEquals(580_000L, finishIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_SELECTION_START, -1));
        assertEquals(581_500L, finishIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_SELECTION_END, -1));
        assertEquals("s3", finishIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_REPLACE_SAMPLE_ID));

        Intent manageRulesIntent = AudioSkipRulesActivity.createRulesListIntent(
                context, 7L, 99L, uri, 15_000L, 600_000L);
        assertEquals(7L, manageRulesIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_FEED_ID, -1));
        assertFalse(manageRulesIntent.getBooleanExtra(AudioSkipRulesActivity.EXTRA_PLAYER_ORIGIN, true));
        assertEquals(99L, manageRulesIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_EPISODE_ID, -1));
        assertEquals(uri.toString(), manageRulesIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_EPISODE_URI));

        ChaptersFragment fragment = new ChaptersFragment();
        PopupMenu popup = fragment.createEditOccurrenceMenu(new View(context), between, paired);
        Menu menu = popup.getMenu();
        assertEquals(3, menu.size());
        assertEquals(context.getString(R.string.audio_skip_playback_edit_start_marker), menu.getItem(0).getTitle());
        assertEquals(context.getString(R.string.audio_skip_playback_edit_end_marker), menu.getItem(1).getTitle());
        assertEquals(context.getString(R.string.audio_skip_playback_open_rule_settings), menu.getItem(2).getTitle());
    }

    @Test
    public void formatAnalysisStatusShowsMergedPercentAcrossDisjointRanges() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_AntennaPod_Light);
        SkipAnalysisSnapshot starting = new SkipAnalysisSnapshot("1", "2", SkipAnalysisStatus.ANALYZING, 1,
                "id", 100_000, Collections.emptyList(), Collections.emptyList(), null, 1);
        assertEquals(context.getString(R.string.audio_skip_playback_analyzing),
                ChaptersFragment.formatAnalysisStatus(context, starting));

        SkipAnalysisSnapshot disjointNoSkips = new SkipAnalysisSnapshot("1", "2", SkipAnalysisStatus.ANALYZING, 1,
                "id", 100_000, Arrays.asList(new SkipCoverage(0, 25_000), new SkipCoverage(75_000, 100_000)),
                Collections.emptyList(), null, 1);
        assertEquals(context.getString(R.string.audio_skip_playback_analyzing_progress, 50),
                ChaptersFragment.formatAnalysisStatus(context, disjointNoSkips));

        SkipOccurrence occ = new SkipOccurrence("r1", 10_000, 20_000, 0.95f);
        SkipAnalysisSnapshot disjointWithSkip = new SkipAnalysisSnapshot("1", "2", SkipAnalysisStatus.ANALYZING, 1,
                "id", 100_000, Arrays.asList(new SkipCoverage(0, 25_000), new SkipCoverage(75_000, 100_000)),
                Collections.singletonList(occ), null, 1);
        assertEquals(context.getString(R.string.audio_skip_playback_analyzing_progress_with_skips, 50, 1),
                ChaptersFragment.formatAnalysisStatus(context, disjointWithSkip));
    }

    @Test
    public void skipSubscriptionResubscribesWhenStreamingSourceBecomesUnavailable() {
        FeedMedia localMedia = new FeedMedia(null, "https://example.com/a.mp3", 0, "audio/mpeg");
        localMedia.setDownloaded(true, 1_000L);
        localMedia.setLocalFileUrl("/storage/emulated/0/ep.mp3");
        Uri localUri = Uri.parse("/storage/emulated/0/ep.mp3");
        Uri streamUri = Uri.parse("skip-cache://stream-chapter");

        assertFalse(ChaptersFragment.shouldResubscribeSkipAnalysisSource(localMedia, localUri));
        assertTrue(ChaptersFragment.shouldResubscribeSkipAnalysisSource(localMedia, streamUri));
        assertTrue(ChaptersFragment.shouldResubscribeSkipAnalysisSource(localMedia, null));

        FeedMedia streamingMedia = new FeedMedia(null, "https://example.com/b.mp3", 0, "audio/mpeg");
        StreamingSourceShadow.availableUri = streamUri;
        assertFalse(ChaptersFragment.shouldResubscribeSkipAnalysisSource(streamingMedia, streamUri));
        StreamingSourceShadow.availableUri = null;
        assertTrue(ChaptersFragment.shouldResubscribeSkipAnalysisSource(streamingMedia, streamUri));
        assertTrue(ChaptersFragment.shouldResubscribeSkipAnalysisSource(streamingMedia, localUri));
    }

    @Implements(SkipStreamingSource.class)
    public static class StreamingSourceShadow {
        private static volatile Uri availableUri;

        @Implementation
        protected static boolean isAvailable(Uri uri) {
            return uri != null && uri.equals(availableUri);
        }
    }
}
