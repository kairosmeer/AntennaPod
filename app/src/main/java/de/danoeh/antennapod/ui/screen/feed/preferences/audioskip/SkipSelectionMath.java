package de.danoeh.antennapod.ui.screen.feed.preferences.audioskip;

import java.util.Locale;

final class SkipSelectionMath {
    static final long MIN_SELECTION_MS = 150;
    static final long MAX_SELECTION_MS = 30_000;
    static final long MIN_WINDOW_MS = 500;
    static final long MAX_WINDOW_MS = 90_000;
    static final long DEFAULT_WINDOW_MS = 20_000;
    private static final long MIN_FOCUSED_WINDOW_MS = 2_000;
    private static final long DEFAULT_SELECTION_MS = 4_000;

    private SkipSelectionMath() {
    }

    static InitialState initialState(long episodeDurationMs, long preferredPositionMs) {
        long duration = Math.max(1, episodeDurationMs);
        long windowLength = Math.min(DEFAULT_WINDOW_MS, duration);
        long windowStart;
        long selectionStart;
        long selectionEnd;
        long cursor;
        if (preferredPositionMs >= 0) {
            cursor = Math.min(preferredPositionMs, duration);
            windowStart = clampWindowStart(cursor - windowLength * 2 / 3, windowLength, duration);
            selectionStart = Math.max(0, Math.min(cursor - DEFAULT_SELECTION_MS, duration - MIN_SELECTION_MS));
            selectionEnd = Math.min(duration, Math.max(selectionStart + MIN_SELECTION_MS, cursor));
            if (selectionEnd - selectionStart < MIN_SELECTION_MS && duration >= MIN_SELECTION_MS) {
                selectionStart = Math.max(0, selectionEnd - MIN_SELECTION_MS);
            }
        } else {
            windowStart = 0;
            selectionStart = 0;
            selectionEnd = Math.min(duration, Math.min(DEFAULT_SELECTION_MS, windowLength));
            cursor = 0;
        }
        return new InitialState(windowStart, windowLength, selectionStart, selectionEnd, cursor);
    }

    static InitialState initialState(long episodeDurationMs, long preferredPositionMs,
                                     long preferredSelectionStartMs, long preferredSelectionEndMs) {
        if (preferredSelectionStartMs < 0 || preferredSelectionEndMs <= preferredSelectionStartMs) {
            return initialState(episodeDurationMs, preferredPositionMs);
        }
        long duration = Math.max(1, episodeDurationMs);
        long clampedStart = clamp(preferredSelectionStartMs, 0, Math.max(0, duration - MIN_SELECTION_MS));
        long maxEnd = Math.min(duration, clampedStart + MAX_SELECTION_MS);
        long clampedEnd = clamp(preferredSelectionEndMs, Math.min(duration, clampedStart + MIN_SELECTION_MS), maxEnd);
        if (clampedEnd - clampedStart < MIN_SELECTION_MS && duration >= MIN_SELECTION_MS) {
            clampedStart = Math.max(0, clampedEnd - MIN_SELECTION_MS);
        }
        long selectionLength = Math.max(1, clampedEnd - clampedStart);
        long targetWindow = clamp(selectionLength * 4, MIN_FOCUSED_WINDOW_MS, DEFAULT_WINDOW_MS);
        long maxWindow = Math.min(MAX_WINDOW_MS, duration);
        long windowLength = Math.min(maxWindow, Math.max(targetWindow, selectionLength + selectionLength / 4));
        long center = clampedStart + selectionLength / 2;
        long windowStart = clampWindowStart(center - windowLength / 2, windowLength, duration);
        return new InitialState(windowStart, windowLength, clampedStart, clampedEnd, clampedStart);
    }

    static SelectionRange setStartFromCursor(long cursorMs, long selectionStart, long selectionEnd,
                                             long episodeDurationMs) {
        long duration = Math.max(1, episodeDurationMs);
        long clampedCursor = clamp(cursorMs, 0, duration);
        long gapToEnd = selectionEnd - clampedCursor;
        if (gapToEnd >= MIN_SELECTION_MS && gapToEnd <= MAX_SELECTION_MS && selectionEnd <= duration) {
            return new SelectionRange(clampedCursor, selectionEnd);
        }
        long preserved = clamp(selectionEnd - selectionStart, MIN_SELECTION_MS,
                Math.min(MAX_SELECTION_MS, duration));
        long newStart = clamp(clampedCursor, 0, Math.max(0, duration - preserved));
        long newEnd = Math.min(duration, newStart + preserved);
        return new SelectionRange(newStart, newEnd);
    }

    static SelectionRange setEndFromCursor(long cursorMs, long selectionStart, long selectionEnd,
                                           long episodeDurationMs) {
        long duration = Math.max(1, episodeDurationMs);
        long clampedCursor = clamp(cursorMs, 0, duration);
        long gapFromStart = clampedCursor - selectionStart;
        if (gapFromStart >= MIN_SELECTION_MS && gapFromStart <= MAX_SELECTION_MS && selectionStart >= 0) {
            return new SelectionRange(selectionStart, clampedCursor);
        }
        long preserved = clamp(selectionEnd - selectionStart, MIN_SELECTION_MS,
                Math.min(MAX_SELECTION_MS, duration));
        long newEnd = clamp(clampedCursor, Math.min(duration, preserved), duration);
        long newStart = Math.max(0, newEnd - preserved);
        return new SelectionRange(newStart, newEnd);
    }

    static long nudgeStart(long deltaMs, long selectionStart, long selectionEnd, long episodeDurationMs) {
        long minStart = Math.max(0, selectionEnd - MAX_SELECTION_MS);
        long maxStart = Math.max(0, Math.min(episodeDurationMs, selectionEnd) - MIN_SELECTION_MS);
        return clamp(selectionStart + deltaMs, minStart, Math.max(minStart, maxStart));
    }

    static long nudgeEnd(long deltaMs, long selectionStart, long selectionEnd, long episodeDurationMs) {
        long minEnd = Math.min(episodeDurationMs, selectionStart + MIN_SELECTION_MS);
        long maxEnd = Math.min(episodeDurationMs, selectionStart + MAX_SELECTION_MS);
        return clamp(selectionEnd + deltaMs, minEnd, Math.max(minEnd, maxEnd));
    }

    static long zoomAnchor(long windowStart, long windowLength, long selectionStart,
                           long selectionEnd, long cursorMs) {
        long windowEnd = windowStart + windowLength;
        long selectionCenter = selectionStart + (selectionEnd - selectionStart) / 2;
        if (selectionCenter >= windowStart && selectionCenter <= windowEnd) {
            return selectionCenter;
        }
        if (cursorMs >= windowStart && cursorMs <= windowEnd) {
            return cursorMs;
        }
        return windowStart + windowLength / 2;
    }

    static WindowRange zoomWindow(long windowStart, long windowLength, long anchorMs,
                                  double scaleFactor, long episodeDurationMs) {
        long duration = Math.max(1, episodeDurationMs);
        long minLength = Math.min(MIN_WINDOW_MS, duration);
        long maxLength = Math.min(MAX_WINDOW_MS, duration);
        long clampedAnchor = clamp(anchorMs, 0, duration);
        double anchorRatio = windowLength > 0
                ? clampDouble((double) (clampedAnchor - windowStart) / windowLength, 0, 1) : 0.5;
        long newLength = clamp(Math.round(windowLength / scaleFactor), minLength, maxLength);
        long desiredStart = Math.round(clampedAnchor - anchorRatio * newLength);
        long newStart = clampWindowStart(desiredStart, newLength, duration);
        return new WindowRange(newStart, newLength);
    }

    static long panWindow(long windowStart, long windowLength, long deltaMs, long episodeDurationMs) {
        return clampWindowStart(windowStart + deltaMs, windowLength, Math.max(1, episodeDurationMs));
    }

    static long centerWindowOn(long targetMs, long windowLength, long episodeDurationMs) {
        long duration = Math.max(1, episodeDurationMs);
        return clampWindowStart(targetMs - windowLength / 2, windowLength, duration);
    }

    static WindowRange ensureRangeVisible(long windowStart, long windowLength, long selectionStart,
                                          long selectionEnd, long episodeDurationMs) {
        long duration = Math.max(1, episodeDurationMs);
        long selectionLength = Math.max(0, selectionEnd - selectionStart);
        if (selectionStart >= windowStart && selectionEnd <= windowStart + windowLength) {
            return new WindowRange(windowStart, windowLength);
        }
        long newLength = Math.min(Math.min(MAX_WINDOW_MS, duration),
                Math.max(windowLength, selectionLength + selectionLength / 4));
        long center = selectionStart + selectionLength / 2;
        long newStart = clampWindowStart(center - newLength / 2, newLength, duration);
        return new WindowRange(newStart, newLength);
    }

    static long resolveFocusMs(long windowStart, long windowEnd, long selectionStart, long cursorMs) {
        boolean selectionInside = selectionStart > windowStart && selectionStart < windowEnd;
        boolean cursorInside = cursorMs > windowStart && cursorMs < windowEnd;
        if (selectionInside && cursorInside) {
            return Math.min(selectionStart, cursorMs);
        }
        if (selectionInside) {
            return selectionStart;
        }
        if (cursorInside) {
            return cursorMs;
        }
        return -1;
    }

    static long playbackStartPosition(boolean loop, boolean playerEnded, long cursorMs,
                                      long selectionStart, long selectionEnd, long episodeDurationMs) {
        if (loop && (playerEnded || cursorMs < selectionStart || cursorMs >= selectionEnd)) {
            return selectionStart;
        }
        if (playerEnded || cursorMs >= episodeDurationMs) {
            return loop ? selectionStart : 0;
        }
        return Math.max(0, cursorMs);
    }

    static boolean shouldAutoAdvanceWindow(long previousCursorMs, long currentCursorMs,
                                           long windowStart, long windowLength, long episodeDurationMs) {
        long windowEnd = windowStart + windowLength;
        if (windowLength <= 0 || windowEnd >= episodeDurationMs || currentCursorMs <= previousCursorMs) {
            return false;
        }
        if (previousCursorMs < windowStart || previousCursorMs > windowEnd) {
            return false;
        }
        long trailingThreshold = windowEnd - windowLength / 10;
        long maxGrace = windowEnd + Math.max(1_000, windowLength / 4);
        return currentCursorMs > trailingThreshold && currentCursorMs <= maxGrace;
    }

    static long rulerStepMs(long windowLengthMs) {
        if (windowLengthMs <= 800) {
            return 100;
        }
        if (windowLengthMs < 2_000) {
            return 200;
        }
        if (windowLengthMs <= 4_000) {
            return 500;
        }
        if (windowLengthMs <= 10_000) {
            return 1_000;
        }
        if (windowLengthMs <= 25_000) {
            return 5_000;
        }
        if (windowLengthMs <= 60_000) {
            return 10_000;
        }
        return 15_000;
    }

    static String formatShortTime(long milliseconds) {
        long totalSeconds = Math.max(0, milliseconds) / 1_000;
        long hours = totalSeconds / 3_600;
        long minutes = (totalSeconds % 3_600) / 60;
        long seconds = totalSeconds % 60;
        if (hours > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    static String formatRulerTime(long milliseconds, long stepMs) {
        long value = Math.max(0, milliseconds);
        if (stepMs < 1_000 && value % 1_000 != 0) {
            long tenths = (value % 1_000) / 100;
            return formatShortTime(value) + "." + tenths;
        }
        return formatShortTime(value);
    }

    static String formatCompactDuration(long durationMs) {
        long value = Math.max(0, durationMs);
        if (value >= 60_000 && value % 1_000 == 0) {
            long minutes = value / 60_000;
            long seconds = (value % 60_000) / 1_000;
            return seconds == 0
                    ? String.format(Locale.US, "%dm", minutes)
                    : String.format(Locale.US, "%dm %ds", minutes, seconds);
        }
        if (value % 1_000 == 0) {
            return String.format(Locale.US, "%ds", value / 1_000);
        }
        return String.format(Locale.US, "%.1fs", value / 1_000.0);
    }

    private static long clampWindowStart(long startMs, long windowLength, long episodeDurationMs) {
        return clamp(startMs, 0, Math.max(0, episodeDurationMs - windowLength));
    }

    private static long clamp(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double clampDouble(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    static final class InitialState {
        final long windowStart;
        final long windowLength;
        final long selectionStart;
        final long selectionEnd;
        final long cursor;

        InitialState(long windowStart, long windowLength, long selectionStart,
                     long selectionEnd, long cursor) {
            this.windowStart = windowStart;
            this.windowLength = windowLength;
            this.selectionStart = selectionStart;
            this.selectionEnd = selectionEnd;
            this.cursor = cursor;
        }
    }

    static final class WindowRange {
        final long startMs;
        final long lengthMs;

        WindowRange(long startMs, long lengthMs) {
            this.startMs = startMs;
            this.lengthMs = lengthMs;
        }
    }

    static final class SelectionRange {
        final long startMs;
        final long endMs;

        SelectionRange(long startMs, long endMs) {
            this.startMs = startMs;
            this.endMs = endMs;
        }
    }
}
