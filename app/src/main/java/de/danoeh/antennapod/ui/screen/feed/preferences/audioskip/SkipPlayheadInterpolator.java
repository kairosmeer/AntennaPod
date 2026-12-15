package de.danoeh.antennapod.ui.screen.feed.preferences.audioskip;

final class SkipPlayheadInterpolator {
    private static final long LARGE_DISCONTINUITY_MS = 500;
    private static final long MAX_PREDICTION_AHEAD_MS = 450;

    private long lastReportedPositionMs;
    private long anchorPositionMs;
    private long anchorWallTimeMs;
    private long displayedPositionMs;
    private boolean initialized;

    void reset(long positionMs, long nowMs) {
        long clamped = Math.max(0, positionMs);
        lastReportedPositionMs = clamped;
        anchorPositionMs = clamped;
        anchorWallTimeMs = nowMs;
        displayedPositionMs = clamped;
        initialized = true;
    }

    long update(long reportedPositionMs, boolean playing, long nowMs, long minBoundMs, long maxBoundMs) {
        long high = Math.max(minBoundMs, maxBoundMs);
        long reported = clamp(reportedPositionMs, minBoundMs, high);
        if (!initialized) {
            reset(reported, nowMs);
            return displayedPositionMs;
        }
        if (!playing) {
            if (reported != lastReportedPositionMs) {
                if (reported > displayedPositionMs
                        || Math.abs(reported - displayedPositionMs) > LARGE_DISCONTINUITY_MS) {
                    displayedPositionMs = reported;
                }
                lastReportedPositionMs = reported;
            }
            displayedPositionMs = clamp(displayedPositionMs, minBoundMs, high);
            anchorPositionMs = displayedPositionMs;
            anchorWallTimeMs = nowMs;
            return displayedPositionMs;
        }
        long elapsed = Math.max(0, nowMs - anchorWallTimeMs);
        long predicted = anchorPositionMs + elapsed;
        if (reported != lastReportedPositionMs) {
            lastReportedPositionMs = reported;
            if (Math.abs(reported - predicted) > LARGE_DISCONTINUITY_MS) {
                anchorPositionMs = reported;
                anchorWallTimeMs = nowMs;
                displayedPositionMs = reported;
            } else if (reported > predicted) {
                long blended = predicted + (reported - predicted) / 2;
                anchorPositionMs = blended;
                anchorWallTimeMs = nowMs;
                if (blended > displayedPositionMs) {
                    displayedPositionMs = blended;
                }
            } else if (reported >= displayedPositionMs) {
                anchorPositionMs = reported;
                anchorWallTimeMs = nowMs;
                displayedPositionMs = reported;
            } else {
                anchorPositionMs = reported;
                anchorWallTimeMs = nowMs;
            }
        } else {
            long cappedPredicted = Math.min(predicted, lastReportedPositionMs + MAX_PREDICTION_AHEAD_MS);
            if (cappedPredicted > displayedPositionMs) {
                displayedPositionMs = cappedPredicted;
            }
        }
        displayedPositionMs = clamp(displayedPositionMs, minBoundMs, high);
        return displayedPositionMs;
    }

    private static long clamp(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }
}
