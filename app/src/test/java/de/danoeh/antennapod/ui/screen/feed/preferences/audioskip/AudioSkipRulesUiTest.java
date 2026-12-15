package de.danoeh.antennapod.ui.screen.feed.preferences.audioskip;

import android.content.Context;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import androidx.test.core.app.ApplicationProvider;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import de.danoeh.antennapod.R;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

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
            assertNotNull(sampleHost.findViewById(R.id.audioSkipStepGroup));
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
        }
    }

    @Test
    public void parseAndFormatDurationRoundTrip() {
        assertEquals(0, AudioSkipRulesActivity.parseDuration(""));
        assertEquals(12_345, AudioSkipRulesActivity.parseDuration("00:12.345"));
        assertEquals(3_723_456, AudioSkipRulesActivity.parseDuration("1:02:03.456"));
        assertEquals(-1, AudioSkipRulesActivity.parseDuration("invalid"));
        assertEquals("00:12.345", AudioSkipRulesActivity.formatTime(12_345));
        assertEquals("1:02:03.456", AudioSkipRulesActivity.formatTime(3_723_456));
    }
}
