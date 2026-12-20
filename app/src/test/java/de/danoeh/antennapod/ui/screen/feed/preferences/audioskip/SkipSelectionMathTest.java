package de.danoeh.antennapod.ui.screen.feed.preferences.audioskip;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SkipSelectionMathTest {
    @Test
    public void initialStateCentersAroundPreferredPlaybackPosition() {
        SkipSelectionMath.InitialState state = SkipSelectionMath.initialState(3_600_000, 120_000);

        assertEquals(20_000, state.windowLength);
        assertEquals(120_000, state.cursor);
        assertEquals(116_000, state.selectionStart);
        assertEquals(120_000, state.selectionEnd);
        assertTrue(state.windowStart <= state.selectionStart);
        assertTrue(state.windowStart + state.windowLength >= state.selectionEnd);
    }

    @Test
    public void initialStateClampsNearStartOfEpisode() {
        SkipSelectionMath.InitialState state = SkipSelectionMath.initialState(60_000, 100);

        assertEquals(0, state.windowStart);
        assertEquals(0, state.selectionStart);
        assertEquals(150, state.selectionEnd);
        assertEquals(100, state.cursor);
    }

    @Test
    public void setStartFromCursorPreservesEndWhenRangeIsValid() {
        SkipSelectionMath.SelectionRange result = SkipSelectionMath.setStartFromCursor(
                10_000, 8_000, 14_000, 60_000);

        assertEquals(10_000, result.startMs);
        assertEquals(14_000, result.endMs);
    }

    @Test
    public void setStartFromCursorShiftsWindowWhenCursorMovesPastEnd() {
        SkipSelectionMath.SelectionRange result = SkipSelectionMath.setStartFromCursor(
                30_000, 5_000, 9_000, 60_000);

        assertEquals(30_000, result.startMs);
        assertEquals(34_000, result.endMs);
    }

    @Test
    public void setEndFromCursorPreservesStartWhenRangeIsValid() {
        SkipSelectionMath.SelectionRange result = SkipSelectionMath.setEndFromCursor(
                16_000, 10_000, 12_000, 60_000);

        assertEquals(10_000, result.startMs);
        assertEquals(16_000, result.endMs);
    }

    @Test
    public void setEndFromCursorShiftsStartWhenCursorPrecedesStart() {
        SkipSelectionMath.SelectionRange result = SkipSelectionMath.setEndFromCursor(
                8_000, 20_000, 23_000, 60_000);

        assertEquals(5_000, result.startMs);
        assertEquals(8_000, result.endMs);
    }

    @Test
    public void nudgeRespectsMinimumAndMaximumSelectionDuration() {
        assertEquals(19_850, SkipSelectionMath.nudgeStart(5_000, 18_000, 20_000, 60_000));
        assertEquals(10_000, SkipSelectionMath.nudgeStart(-20_000, 20_000, 40_000, 60_000));
        assertEquals(20_150, SkipSelectionMath.nudgeEnd(-5_000, 20_000, 22_000, 60_000));
        assertEquals(50_000, SkipSelectionMath.nudgeEnd(20_000, 20_000, 45_000, 60_000));
    }

    @Test
    public void zoomWindowPreservesAnchorRatioWithoutTeleporting() {
        SkipSelectionMath.WindowRange zoomedIn = SkipSelectionMath.zoomWindow(
                100_000, 20_000, 115_000, 2.0, 300_000);

        assertEquals(10_000, zoomedIn.lengthMs);
        assertEquals(107_500, zoomedIn.startMs);

        SkipSelectionMath.WindowRange minZoom = SkipSelectionMath.zoomWindow(
                100_000, 1_000, 100_500, 4.0, 300_000);
        assertEquals(500, SkipSelectionMath.MIN_WINDOW_MS);
        assertEquals(SkipSelectionMath.MIN_WINDOW_MS, minZoom.lengthMs);

        SkipSelectionMath.WindowRange maxZoom = SkipSelectionMath.zoomWindow(
                100_000, 60_000, 130_000, 0.25, 300_000);
        assertEquals(SkipSelectionMath.MAX_WINDOW_MS, maxZoom.lengthMs);
    }

    @Test
    public void zoomAnchorPrefersVisibleSelectionThenCursorThenWindowCenter() {
        assertEquals(12_000, SkipSelectionMath.zoomAnchor(10_000, 20_000, 11_000, 13_000, 25_000));
        assertEquals(65_000, SkipSelectionMath.zoomAnchor(60_000, 20_000, 10_000, 14_000, 65_000));
        assertEquals(70_000, SkipSelectionMath.zoomAnchor(60_000, 20_000, 10_000, 14_000, 20_000));
    }

    @Test
    public void rulerStepsAndFormattingCoverZoomScales() {
        assertEquals(100, SkipSelectionMath.rulerStepMs(500));
        assertEquals(100, SkipSelectionMath.rulerStepMs(800));
        assertEquals(200, SkipSelectionMath.rulerStepMs(1_000));
        assertEquals(200, SkipSelectionMath.rulerStepMs(1_500));
        assertEquals(500, SkipSelectionMath.rulerStepMs(2_000));
        assertEquals(1_000, SkipSelectionMath.rulerStepMs(8_000));
        assertEquals(5_000, SkipSelectionMath.rulerStepMs(20_000));
        assertEquals(10_000, SkipSelectionMath.rulerStepMs(45_000));
        assertEquals(15_000, SkipSelectionMath.rulerStepMs(90_000));

        assertEquals("04:12", SkipSelectionMath.formatShortTime(252_345));
        assertEquals("1:04:12", SkipSelectionMath.formatShortTime(3_852_000));
        assertEquals("00:02.1", SkipSelectionMath.formatRulerTime(2_100, 100));
        assertEquals("00:02.2", SkipSelectionMath.formatRulerTime(2_200, 200));
        assertEquals("00:02.5", SkipSelectionMath.formatRulerTime(2_500, 500));
        assertEquals("00:02", SkipSelectionMath.formatRulerTime(2_000, 100));
        assertEquals("00:02", SkipSelectionMath.formatRulerTime(2_000, 500));
        assertEquals("0.5s", SkipSelectionMath.formatCompactDuration(500));
        assertEquals("3.2s", SkipSelectionMath.formatCompactDuration(3_200));
        assertEquals("20s", SkipSelectionMath.formatCompactDuration(20_000));
        assertEquals("1m 30s", SkipSelectionMath.formatCompactDuration(90_000));
    }

    @Test
    public void panAndEnsureRangeVisibleKeepSelectionInBounds() {
        assertEquals(0, SkipSelectionMath.panWindow(5_000, 20_000, -10_000, 60_000));
        assertEquals(40_000, SkipSelectionMath.panWindow(35_000, 20_000, 20_000, 60_000));
        assertEquals(20_000, SkipSelectionMath.centerWindowOn(30_000, 20_000, 60_000));

        SkipSelectionMath.WindowRange unchanged = SkipSelectionMath.ensureRangeVisible(
                10_000, 20_000, 12_000, 16_000, 60_000);
        assertEquals(10_000, unchanged.startMs);
        assertEquals(20_000, unchanged.lengthMs);

        SkipSelectionMath.WindowRange expanded = SkipSelectionMath.ensureRangeVisible(
                10_000, 5_000, 40_000, 50_000, 60_000);
        assertTrue(expanded.startMs <= 40_000);
        assertTrue(expanded.startMs + expanded.lengthMs >= 50_000);
    }

    @Test
    public void resolveFocusMsPrefersEarlierSelectionStartOverPlayhead() {
        assertEquals(116_000, SkipSelectionMath.resolveFocusMs(106_000, 126_000, 116_000, 120_000));
        assertEquals(110_000, SkipSelectionMath.resolveFocusMs(106_000, 126_000, 116_000, 110_000));
        assertEquals(120_000, SkipSelectionMath.resolveFocusMs(106_000, 126_000, 10_000, 120_000));
        assertEquals(116_000, SkipSelectionMath.resolveFocusMs(106_000, 126_000, 116_000, 200_000));
        assertEquals(-1, SkipSelectionMath.resolveFocusMs(106_000, 126_000, 10_000, 200_000));
    }

    @Test
    public void playbackStartPositionRestartsCleanlyAtEndedEvenBelowDbDuration() {
        assertEquals(0, SkipSelectionMath.playbackStartPosition(false, true, 59_400, 10_000, 14_000, 60_000));
        assertEquals(10_000, SkipSelectionMath.playbackStartPosition(true, true, 59_400, 10_000, 14_000, 60_000));
        assertEquals(0, SkipSelectionMath.playbackStartPosition(false, false, 60_000, 10_000, 14_000, 60_000));
        assertEquals(25_000, SkipSelectionMath.playbackStartPosition(false, false, 25_000, 10_000, 14_000, 60_000));
        assertEquals(12_000, SkipSelectionMath.playbackStartPosition(true, false, 12_000, 10_000, 14_000, 60_000));
        assertEquals(10_000, SkipSelectionMath.playbackStartPosition(true, false, 25_000, 10_000, 14_000, 60_000));
    }

    @Test
    public void initialStateWithExplicitRangeCentersAndZoomsForMidEpisodeStartAndEnd() {
        SkipSelectionMath.InitialState mid = SkipSelectionMath.initialState(600_000, 50_000, 100_000, 102_000);
        assertEquals(100_000, mid.selectionStart);
        assertEquals(102_000, mid.selectionEnd);
        assertEquals(8_000, mid.windowLength);
        assertEquals(97_000, mid.windowStart);
        assertEquals(100_000, mid.cursor);

        SkipSelectionMath.InitialState startOfEpisode = SkipSelectionMath.initialState(60_000, 0, 0, 1_500);
        assertEquals(0, startOfEpisode.windowStart);
        assertEquals(6_000, startOfEpisode.windowLength);
        assertEquals(0, startOfEpisode.selectionStart);
        assertEquals(1_500, startOfEpisode.selectionEnd);

        SkipSelectionMath.InitialState nearEnd = SkipSelectionMath.initialState(60_000, 59_000, 58_500, 60_000);
        assertEquals(54_000, nearEnd.windowStart);
        assertEquals(6_000, nearEnd.windowLength);
        assertEquals(58_500, nearEnd.selectionStart);
        assertEquals(60_000, nearEnd.selectionEnd);

        SkipSelectionMath.InitialState shortJingle = SkipSelectionMath.initialState(600_000, -1, 50_000, 50_200);
        assertEquals(2_000, shortJingle.windowLength);
        assertEquals(49_100, shortJingle.windowStart);
        assertEquals(50_000, shortJingle.selectionStart);
        assertEquals(50_200, shortJingle.selectionEnd);

        SkipSelectionMath.InitialState longJingle = SkipSelectionMath.initialState(600_000, -1, 100_000, 110_000);
        assertEquals(20_000, longJingle.windowLength);
        assertEquals(95_000, longJingle.windowStart);
        assertEquals(100_000, longJingle.selectionStart);
        assertEquals(110_000, longJingle.selectionEnd);

        SkipSelectionMath.InitialState veryLongJingle = SkipSelectionMath.initialState(600_000, -1, 100_000, 124_000);
        assertEquals(30_000, veryLongJingle.windowLength);
        assertEquals(97_000, veryLongJingle.windowStart);
        assertTrue(veryLongJingle.windowStart <= veryLongJingle.selectionStart);
        assertTrue(veryLongJingle.windowStart + veryLongJingle.windowLength >= veryLongJingle.selectionEnd);

        SkipSelectionMath.InitialState fallback = SkipSelectionMath.initialState(3_600_000, 120_000, -1, -1);
        SkipSelectionMath.InitialState defaultState = SkipSelectionMath.initialState(3_600_000, 120_000);
        assertEquals(defaultState.windowStart, fallback.windowStart);
        assertEquals(defaultState.windowLength, fallback.windowLength);
        assertEquals(defaultState.selectionStart, fallback.selectionStart);
        assertEquals(defaultState.selectionEnd, fallback.selectionEnd);
        assertEquals(defaultState.cursor, fallback.cursor);
    }

    @Test
    public void shouldAutoAdvanceWindowGuardsAgainstPannedLeftStorm() {
        assertTrue(SkipSelectionMath.shouldAutoAdvanceWindow(117_950, 118_100, 100_000, 20_000, 300_000));
        assertFalse(SkipSelectionMath.shouldAutoAdvanceWindow(118_100, 118_100, 100_000, 20_000, 300_000));
        assertFalse(SkipSelectionMath.shouldAutoAdvanceWindow(118_200, 118_100, 100_000, 20_000, 300_000));
        assertFalse(SkipSelectionMath.shouldAutoAdvanceWindow(110_000, 110_033, 100_000, 20_000, 300_000));
        assertFalse(SkipSelectionMath.shouldAutoAdvanceWindow(110_000, 110_033, 40_000, 20_000, 300_000));
        assertFalse(SkipSelectionMath.shouldAutoAdvanceWindow(112_000, 112_033, 90_000, 20_000, 300_000));
        assertFalse(SkipSelectionMath.shouldAutoAdvanceWindow(298_000, 298_500, 280_000, 20_000, 300_000));
    }
}
