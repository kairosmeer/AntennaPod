package de.danoeh.antennapod.ui.screen.feed.preferences.audioskip;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import androidx.test.core.app.ApplicationProvider;
import com.google.android.material.button.MaterialButtonToggleGroup;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.playback.base.SkipAnalysisScheduler;
import de.danoeh.antennapod.playback.service.skip.AudioFingerprint;
import de.danoeh.antennapod.playback.service.skip.SkipManager;
import de.danoeh.antennapod.playback.service.skip.SkipMarker;
import de.danoeh.antennapod.playback.service.skip.SkipRule;
import de.danoeh.antennapod.playback.service.skip.SkipSample;
import de.danoeh.antennapod.playback.service.skip.SkipWaveform;
import de.danoeh.antennapod.storage.preferences.UserPreferences;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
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

    @Test
    public void rulesListAndEditRuleIntentsPreserveEpisodeContextAndMode() {
        Context context = ApplicationProvider.getApplicationContext();
        Uri episodeUri = Uri.parse("file:///episode.mp3");
        Intent listIntent = AudioSkipRulesActivity.createRulesListIntent(
                context, 42L, 99L, episodeUri, 75_000L, 600_000L);
        assertEquals(42L, listIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_FEED_ID, -1));
        assertFalse(listIntent.getBooleanExtra(AudioSkipRulesActivity.EXTRA_PLAYER_ORIGIN, true));
        assertNull(listIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_RULE_ID));
        assertEquals(99L, listIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_EPISODE_ID, -1));
        assertEquals(episodeUri.toString(), listIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_EPISODE_URI));
        assertEquals(75_000L, listIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_POSITION, -1));
        assertEquals(600_000L, listIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_DURATION, -1));

        Intent listWithoutSource = AudioSkipRulesActivity.createRulesListIntent(
                context, 42L, 99L, null, 75_000L, 600_000L);
        assertFalse(listWithoutSource.getBooleanExtra(AudioSkipRulesActivity.EXTRA_PLAYER_ORIGIN, true));
        assertNull(listWithoutSource.getStringExtra(AudioSkipRulesActivity.EXTRA_EPISODE_URI));

        Intent editRuleIntent = AudioSkipRulesActivity.createEditRuleIntent(
                context, 42L, "rule-7", 99L, episodeUri, 75_000L, 600_000L);
        assertTrue(editRuleIntent.getBooleanExtra(AudioSkipRulesActivity.EXTRA_PLAYER_ORIGIN, false));
        assertEquals("rule-7", editRuleIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_RULE_ID));
        assertNull(editRuleIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_TARGET_MARKER));
        assertEquals(episodeUri.toString(), editRuleIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_EPISODE_URI));

        Intent fineTuneIntent = AudioSkipRulesActivity.createEditRuleMarkerIntent(
                context, 42L, "rule-7", SkipMarker.START, 99L, episodeUri, 10_000L, 600_000L,
                10_000L, 12_000L, "s-1");
        assertEquals(10_000L, fineTuneIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_SELECTION_START, -1));
        assertEquals(12_000L, fineTuneIntent.getLongExtra(AudioSkipRulesActivity.EXTRA_SELECTION_END, -1));
        assertEquals("s-1", fineTuneIntent.getStringExtra(AudioSkipRulesActivity.EXTRA_REPLACE_SAMPLE_ID));
    }

    @Test
    public void resolveReplaceIndexReplacesExactSampleOrAddsEndWhenUseStartAsEndWasEnabled() {
        int[] hashes = new int[30];
        Arrays.fill(hashes, 0x456789ab);
        AudioFingerprint fp = new AudioFingerprint(8_000, 64, 32, hashes);
        SkipSample start = new SkipSample("start-1", SkipMarker.START, 1_500, 0, fp);
        SkipSample end = new SkipSample("end-1", SkipMarker.END, 1_500, 0, fp);

        SkipRule rule = new SkipRule("r1", "Ads", true, SkipRule.Type.BETWEEN, 10_000, 120_000,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 0, 0, 0, Arrays.asList(start, end));
        assertEquals(0, AudioSkipRulesActivity.resolveReplaceIndex(rule, SkipMarker.START, "start-1"));
        assertEquals(1, AudioSkipRulesActivity.resolveReplaceIndex(rule, SkipMarker.END, "end-1"));
        assertEquals(-1, AudioSkipRulesActivity.resolveReplaceIndex(rule, SkipMarker.END, "start-1"));
        assertEquals(-1, AudioSkipRulesActivity.resolveReplaceIndex(rule, SkipMarker.END, "missing"));

        SkipRule shared = new SkipRule("r1", "Ads", true, SkipRule.Type.BETWEEN, 10_000, 120_000,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 0, 0, 0, Collections.singletonList(start))
                .withUseStartAsEnd(true);
        assertEquals(0, AudioSkipRulesActivity.resolveReplaceIndex(shared, SkipMarker.START, "start-1"));
        int sharedEndReplaceIndex = AudioSkipRulesActivity.resolveReplaceIndex(shared, SkipMarker.END, "start-1");
        assertEquals(-1, sharedEndReplaceIndex);

        SkipSample newEnd = new SkipSample("end-new", SkipMarker.END, 1_500, 0, fp);
        SkipRule updated = AudioSkipRulesActivity.applySampleResult(shared, newEnd, sharedEndReplaceIndex);
        assertFalse(updated.useStartAsEnd);
        assertEquals(2, updated.samples.size());
        assertEquals("end-new", updated.samples.get(1).id);
    }

    @Test
    public void launchWithRulesListIntentShowsRulesListWithEpisodeContextPreSeeded() {
        Context context = ApplicationProvider.getApplicationContext();
        UserPreferences.init(context);
        Uri episodeUri = Uri.parse("file:///episode.mp3");
        Intent intent = AudioSkipRulesActivity.createRulesListIntent(
                context, 42L, 99L, episodeUri, 75_000L, 600_000L);
        try (ActivityController<AudioSkipRulesActivity> controller =
                     Robolectric.buildActivity(AudioSkipRulesActivity.class, intent).create().start().resume()) {
            AudioSkipRulesActivity activity = controller.get();
            assertNotNull(activity.findViewById(R.id.audioSkipAddRule));
            assertNotNull(activity.findViewById(R.id.audioSkipRulesList));
            assertEquals(episodeUri.toString(),
                    activity.getIntent().getStringExtra(AudioSkipRulesActivity.EXTRA_EPISODE_URI));
            assertEquals(99L, activity.getIntent().getLongExtra(AudioSkipRulesActivity.EXTRA_EPISODE_ID, -1));
        }
    }

    @Test
    public void saveAndDeleteRuleReenqueueFeedAsynchronouslyOnlyWhileEnabledRulesRemain() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        UserPreferences.init(context);
        long feedId = 7_777L;
        String feedKey = String.valueOf(feedId);
        SkipManager manager = SkipManager.getInstance(context);
        manager.deleteRulesForFeed(feedKey);

        int[] hashes = new int[45];
        Arrays.fill(hashes, 0x13579bdf);
        AudioFingerprint fp = new AudioFingerprint(8_000, 64, 32, hashes);
        SkipRule rule1 = new SkipRule("r1", "Intro", true, SkipRule.Type.FIXED, 0, 0,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 5_000, 0, 0,
                Collections.singletonList(new SkipSample("s1", SkipMarker.START, 1_500, 0, fp)));
        SkipRule rule2 = new SkipRule("r2", "Outro", true, SkipRule.Type.FIXED, 0, 0,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 5_000, 0, 0,
                Collections.singletonList(new SkipSample("s2", SkipMarker.START, 1_500, 0, fp)));

        Thread mainThread = Thread.currentThread();
        AtomicInteger enqueueCalls = new AtomicInteger();
        AtomicReference<CountDownLatch> enteredLatch = new AtomicReference<>(new CountDownLatch(1));
        AtomicReference<CountDownLatch> releaseLatch = new AtomicReference<>(new CountDownLatch(1));
        AtomicReference<Thread> schedulerThread = new AtomicReference<>();
        AtomicReference<Long> enqueuedFeedId = new AtomicReference<>();
        SkipAnalysisScheduler.setImpl(new SkipAnalysisScheduler() {
            @Override
            public void enqueue(Context ctx, long mediaId) {
            }

            @Override
            public void remove(Context ctx, long mediaId, String fId, String epId) {
            }

            @Override
            public void enqueueFeed(Context ctx, long fId) {
                schedulerThread.set(Thread.currentThread());
                enqueuedFeedId.set(fId);
                enqueueCalls.incrementAndGet();
                enteredLatch.get().countDown();
                try {
                    releaseLatch.get().await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        });

        Intent intent = AudioSkipRulesActivity.createRulesListIntent(context, feedId, -1, null, -1, -1);
        try (ActivityController<AudioSkipRulesActivity> controller =
                     Robolectric.buildActivity(AudioSkipRulesActivity.class, intent).create().start().resume()) {
            AudioSkipRulesActivity activity = controller.get();
            CountDownLatch saveCallbackDone = new CountDownLatch(1);
            activity.saveRule(rule1, saveCallbackDone::countDown);
            awaitWithMainLooper(saveCallbackDone);
            assertTrue(enteredLatch.get().await(5, TimeUnit.SECONDS));
            assertNotSame(mainThread, schedulerThread.get());
            assertEquals(Long.valueOf(feedId), enqueuedFeedId.get());
            releaseLatch.get().countDown();

            enteredLatch.set(new CountDownLatch(1));
            releaseLatch.set(new CountDownLatch(0));
            CountDownLatch secondSaveDone = new CountDownLatch(1);
            activity.saveRule(rule2, secondSaveDone::countDown);
            awaitWithMainLooper(secondSaveDone);
            assertTrue(enteredLatch.get().await(5, TimeUnit.SECONDS));
            assertEquals(2, enqueueCalls.get());

            enteredLatch.set(new CountDownLatch(1));
            activity.deleteRule(rule1);
            awaitMainLooperUntil(() -> manager.getRules(feedKey).size() == 1);
            assertTrue(enteredLatch.get().await(5, TimeUnit.SECONDS));
            assertEquals(3, enqueueCalls.get());

            enteredLatch.set(new CountDownLatch(1));
            activity.deleteRule(rule2);
            awaitMainLooperUntil(() -> manager.getRules(feedKey).isEmpty());
            assertFalse(enteredLatch.get().await(250, TimeUnit.MILLISECONDS));
            assertEquals(3, enqueueCalls.get());
        } finally {
            releaseLatch.get().countDown();
            SkipAnalysisScheduler.setImpl(null);
            manager.deleteRulesForFeed(feedKey);
        }
    }

    private static void awaitWithMainLooper(CountDownLatch latch) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (latch.getCount() > 0 && System.nanoTime() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            latch.await(20, TimeUnit.MILLISECONDS);
        }
        assertEquals(0, latch.getCount());
    }

    private static void awaitMainLooperUntil(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            if (Boolean.TRUE.equals(condition.call())) {
                return;
            }
            Thread.sleep(20);
        }
        assertTrue(Boolean.TRUE.equals(condition.call()));
    }
}
