package de.danoeh.antennapod.ui.screen.feed.preferences.audioskip;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import androidx.test.core.app.ApplicationProvider;
import com.google.android.material.button.MaterialButtonToggleGroup;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Arrays;
import java.util.Collections;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.playback.service.skip.AudioFingerprint;
import de.danoeh.antennapod.playback.service.skip.SkipMarker;
import de.danoeh.antennapod.playback.service.skip.SkipRule;
import de.danoeh.antennapod.playback.service.skip.SkipSample;
import de.danoeh.antennapod.playback.service.skip.SkipWaveform;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class AudioSkipRulesUiTest {
    @Test
    public void redesignedLayoutsInflateAcrossLightDarkAndTrueBlackThemes() {
        int[] themes = {
                R.style.Theme_AntennaPod_Light,
                R.style.Theme_AntennaPod_Dark,
                R.style.Theme_AntennaPod_TrueBlack
        };
        Context base = ApplicationProvider.getApplicationContext();
        for (int theme : themes) {
            Context themed = new ContextThemeWrapper(base, theme);
            LayoutInflater inflater = LayoutInflater.from(themed);

            LinearLayout sampleHost = new LinearLayout(themed);
            inflater.inflate(R.layout.audio_skip_sample_editor, sampleHost, true);
            assertNotNull(sampleHost.findViewById(R.id.audioSkipWaveformContainer));
            assertNotNull(sampleHost.findViewById(R.id.audioSkipWaveformProgress));
            assertNotNull(sampleHost.findViewById(R.id.audioSkipCursorTime));
            assertNotNull(sampleHost.findViewById(R.id.audioSkipSelectionDuration));
            assertNotNull(sampleHost.findViewById(R.id.audioSkipZoomIn));
            assertNotNull(sampleHost.findViewById(R.id.audioSkipZoomOut));
            assertNotNull(sampleHost.findViewById(R.id.audioSkipPlaySample));
            assertNotNull(sampleHost.findViewById(R.id.audioSkipLoopSample));
            assertNotNull(sampleHost.findViewById(R.id.audioSkipFocusSelection));
            assertNotNull(sampleHost.findViewById(R.id.audioSkipSetStart));
            assertNotNull(sampleHost.findViewById(R.id.audioSkipSetEnd));
            MaterialButtonToggleGroup stepGroup = sampleHost.findViewById(R.id.audioSkipStepGroup);
            assertNotNull(stepGroup);
            assertNotNull(sampleHost.findViewById(R.id.audioSkipStepFine));
            assertEquals(R.id.audioSkipStepSmall, stepGroup.getCheckedButtonId());
            assertNotNull(sampleHost.findViewById(R.id.audioSkipJumpStart));
            assertNotNull(sampleHost.findViewById(R.id.audioSkipJumpEnd));
            assertNotNull(sampleHost.findViewById(R.id.audioSkipSampleStart));
            assertNotNull(sampleHost.findViewById(R.id.audioSkipSampleEnd));

            View ruleEditor = inflater.inflate(R.layout.audio_skip_rule_editor, null);
            assertNotNull(ruleEditor.findViewById(R.id.audioSkipAdvancedCard));
            assertNotNull(ruleEditor.findViewById(R.id.audioSkipDurationSummary));
            assertNotNull(ruleEditor.findViewById(R.id.audioSkipSearchSummary));
            assertNotNull(ruleEditor.findViewById(R.id.audioSkipTestEpisodeInput));
            assertNotNull(ruleEditor.findViewById(R.id.audioSkipTestRule));

            View rulesList = inflater.inflate(R.layout.audio_skip_rules, null);
            assertNotNull(rulesList.findViewById(R.id.audioSkipAddRule));

            View ruleRow = inflater.inflate(R.layout.audio_skip_rule_row, null);
            assertNotNull(ruleRow.findViewById(R.id.audioSkipRuleName));
            assertNotNull(ruleRow.findViewById(R.id.audioSkipRuleEnabled));
            assertNotNull(ruleRow.findViewById(R.id.audioSkipDeleteRule));

            View sampleRow = inflater.inflate(R.layout.audio_skip_sample_row, null);
            assertNotNull(sampleRow.findViewById(R.id.audioSkipSampleMarker));
            assertNotNull(sampleRow.findViewById(R.id.audioSkipReplaceSample));
            assertNotNull(sampleRow.findViewById(R.id.audioSkipRemoveSample));

            View diagnosticRow = inflater.inflate(R.layout.skip_analysis_diagnostic_row, null);
            assertNotNull(diagnosticRow.findViewById(R.id.skipAnalysisDiagnosticRule));
            assertNotNull(diagnosticRow.findViewById(R.id.skipAnalysisDiagnosticDetails));
            assertNotNull(diagnosticRow.findViewById(R.id.skipAnalysisDiagnosticAction));
        }
    }

    @Test
    public void parseAndFormatDurationRoundTrip() {
        assertEquals(0, AudioSkipRulesActivity.parseDuration(""));
        assertEquals(12_345, AudioSkipRulesActivity.parseDuration("00:12.345"));
        assertEquals(3_723_456, AudioSkipRulesActivity.parseDuration("1:02:03.456"));
        assertEquals(-1, AudioSkipRulesActivity.parseDuration("invalid"));
        assertEquals("00:00.000", AudioSkipRulesActivity.formatTime(0));
        assertEquals("00:12.345", AudioSkipRulesActivity.formatTime(12_345));
        assertEquals("1:02:03.456", AudioSkipRulesActivity.formatTime(3_723_456));
    }

    @Test
    public void editRuleMarkerIntentCarriesRuleMarkerAndEpisodeContext() {
        Context context = ApplicationProvider.getApplicationContext();
        Uri episodeUri = Uri.parse("file:///episode.mp3");
        Intent intent = AudioSkipRulesActivity.createEditRuleMarkerIntent(
                context, 42L, "rule-1", SkipMarker.END, 99L, episodeUri, 75_000L, 600_000L);

        assertEquals(42L, intent.getLongExtra(AudioSkipRulesActivity.EXTRA_FEED_ID, -1));
        assertTrue(intent.getBooleanExtra(AudioSkipRulesActivity.EXTRA_PLAYER_ORIGIN, false));
        assertEquals("rule-1", intent.getStringExtra(AudioSkipRulesActivity.EXTRA_RULE_ID));
        assertEquals(SkipMarker.END.name(), intent.getStringExtra(AudioSkipRulesActivity.EXTRA_TARGET_MARKER));
        assertEquals(99L, intent.getLongExtra(AudioSkipRulesActivity.EXTRA_EPISODE_ID, -1));
        assertEquals(episodeUri.toString(), intent.getStringExtra(AudioSkipRulesActivity.EXTRA_EPISODE_URI));
        assertEquals(75_000L, intent.getLongExtra(AudioSkipRulesActivity.EXTRA_POSITION, -1));
        assertEquals(600_000L, intent.getLongExtra(AudioSkipRulesActivity.EXTRA_DURATION, -1));
    }

    @Test
    public void resolveMissingMarkerPositionUsesPlaybackWhenPastStartOrSensibleOffset() {
        assertEquals(95_000L, AudioSkipRulesActivity.resolveMissingMarkerPosition(
                SkipMarker.END, 60_000, 95_000, 10_000, 120_000, 600_000));
        assertEquals(75_000L, AudioSkipRulesActivity.resolveMissingMarkerPosition(
                SkipMarker.END, 60_000, 30_000, 10_000, 120_000, 600_000));
        assertEquals(90_000L, AudioSkipRulesActivity.resolveMissingMarkerPosition(
                SkipMarker.END, 60_000, 60_000, 30_000, 120_000, 600_000));
        assertEquals(70_000L, AudioSkipRulesActivity.resolveMissingMarkerPosition(
                SkipMarker.END, 60_000, 20_000, 10_000, 120_000, 70_000));
        assertEquals(68_000L, AudioSkipRulesActivity.resolveMissingMarkerPosition(
                SkipMarker.END, 60_000, 20_000, 5_000, 8_000, 600_000));
        assertEquals(45_000L, AudioSkipRulesActivity.resolveMissingMarkerPosition(
                SkipMarker.START, 60_000, 80_000, 10_000, 120_000, 600_000));
        assertEquals(42_000L, AudioSkipRulesActivity.resolveMissingMarkerPosition(
                SkipMarker.START, 60_000, 42_000, 10_000, 120_000, 600_000));
    }

    @Test
    public void applySampleResultTurnsOffUseStartAsEndWhenAddingDedicatedEndMarker() {
        int[] hashes = new int[30];
        Arrays.fill(hashes, 0x456789ab);
        AudioFingerprint fp = new AudioFingerprint(8_000, 64, 32, hashes);
        SkipSample start = new SkipSample("start", SkipMarker.START, 1_000, 0, fp);
        SkipSample end = new SkipSample("end", SkipMarker.END, 1_000, 0, fp);
        SkipSample extraStart = new SkipSample("start-2", SkipMarker.START, 1_000, 0, fp);

        SkipRule sharedRule = new SkipRule("r1", "Ads", true, SkipRule.Type.BETWEEN, 10_000, 120_000,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 0, 0, 0, Collections.singletonList(start))
                .withUseStartAsEnd(true);

        SkipRule withExtraStart = AudioSkipRulesActivity.applySampleResult(sharedRule, extraStart, -1);
        assertTrue(withExtraStart.useStartAsEnd);
        assertEquals(2, withExtraStart.samples.size());

        SkipRule withDedicatedEnd = AudioSkipRulesActivity.applySampleResult(sharedRule, end, -1);
        assertFalse(withDedicatedEnd.useStartAsEnd);
        assertEquals(2, withDedicatedEnd.samples.size());
        assertEquals(SkipMarker.END, withDedicatedEnd.samples.get(1).marker);

        SkipSample replacementEnd = new SkipSample("end-2", SkipMarker.END, 1_000, 0, fp);
        SkipRule replaced = AudioSkipRulesActivity.applySampleResult(withDedicatedEnd, replacementEnd, 1);
        assertEquals(2, replaced.samples.size());
        assertEquals("end-2", replaced.samples.get(1).id);
    }

    @Test
    public void betweenRuleAllowsUnboundedMaxZeroAndPreservesItInSavedState() {
        assertTrue(AudioSkipRulesActivity.isValidBetweenRange(10_000, 0));
        assertTrue(AudioSkipRulesActivity.isValidBetweenRange(0, 0));
        assertTrue(AudioSkipRulesActivity.isValidBetweenRange(10_000, 30_000));
        assertFalse(AudioSkipRulesActivity.isValidBetweenRange(30_000, 10_000));
        assertFalse(AudioSkipRulesActivity.isValidBetweenRange(-1, 0));
        assertFalse(AudioSkipRulesActivity.isValidBetweenRange(10_000, -1));

        assertEquals(0, AudioSkipRulesActivity.normalizeBetweenMaxForState(10_000, 0));
        assertEquals(30_000, AudioSkipRulesActivity.normalizeBetweenMaxForState(10_000, 30_000));
        assertEquals(30_000, AudioSkipRulesActivity.normalizeBetweenMaxForState(30_000, 10_000));
    }

    @Test
    public void deepZoomHelpersRequireHighResWhenCacheBucketsAreCoarserThanColumns() {
        assertTrue(SampleEditorView.isDeepZoom(500, 320));
        assertTrue(SampleEditorView.isDeepZoom(3_999, 100));
        assertTrue(SampleEditorView.isDeepZoom(5_000, 320));
        assertFalse(SampleEditorView.isDeepZoom(20_000, 320));
        assertFalse(SampleEditorView.isDeepZoom(5_000, 160));
        assertTrue(SampleEditorView.isDeepZoom(3_500, 0));
        assertFalse(SampleEditorView.isDeepZoom(4_000, 0));

        int points = SampleEditorView.highResPointCount(9_875, 10_625, 500, 320);
        assertTrue(points >= 512 && points <= 4_096);

        SkipWaveform fine = new SkipWaveform(9_875, 10_625, new float[points], new float[points]);
        assertTrue(SampleEditorView.isHighResAdequate(fine, 10_000, 10_500, 320));
        assertFalse(SampleEditorView.isHighResAdequate(fine, 9_500, 10_000, 320));

        SkipWaveform coarse = new SkipWaveform(9_000, 11_000, new float[100], new float[100]);
        assertFalse(SampleEditorView.isHighResAdequate(coarse, 10_000, 10_500, 320));
    }
}
