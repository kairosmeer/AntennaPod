package de.danoeh.antennapod.playback.service.skip;

import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

public final class SkipPlaybackDecision {
    public enum Action {
        NONE,
        SEEK_TO,
        FINISH
    }

    public static final class State {
        private final Set<String> knownOccurrences = new HashSet<>();
        private final Set<String> suppressedOccurrences = new HashSet<>();
        private final Set<String> consumedOccurrences = new HashSet<>();

        public State() {
        }
    }

    public static final class Decision {
        public final Action action;
        public final long targetMs;
        public final SkipOccurrence occurrence;

        private Decision(Action action, long targetMs, SkipOccurrence occurrence) {
            this.action = action;
            this.targetMs = targetMs;
            this.occurrence = occurrence;
        }

        public static Decision none() {
            return new Decision(Action.NONE, -1, null);
        }

        public static Decision seekTo(long targetMs, SkipOccurrence occurrence) {
            return new Decision(Action.SEEK_TO, targetMs, occurrence);
        }

        public static Decision finish(SkipOccurrence occurrence) {
            return new Decision(Action.FINISH, -1, occurrence);
        }
    }

    private SkipPlaybackDecision() {
    }

    public static void updateOccurrences(List<SkipOccurrence> occurrences, long positionMs, State state) {
        if (occurrences == null || state == null) {
            return;
        }
        Set<String> current = new HashSet<>();
        for (SkipOccurrence occurrence : occurrences) {
            String key = key(occurrence);
            current.add(key);
            if (!state.knownOccurrences.contains(key) && shouldSuppressOnDiscovery(occurrence, positionMs)) {
                state.suppressedOccurrences.add(key);
            }
        }
        state.knownOccurrences.clear();
        state.knownOccurrences.addAll(current);
        state.suppressedOccurrences.retainAll(current);
        state.consumedOccurrences.retainAll(current);
        removeExited(occurrences, positionMs, state.suppressedOccurrences);
        removeExited(occurrences, positionMs, state.consumedOccurrences);
    }

    public static void onUserSeek(List<SkipOccurrence> occurrences, long positionMs, State state) {
        if (occurrences == null || state == null) {
            return;
        }
        removeExited(occurrences, positionMs, state.suppressedOccurrences);
        removeExited(occurrences, positionMs, state.consumedOccurrences);
        for (SkipOccurrence occurrence : occurrences) {
            if (contains(occurrence, positionMs)) {
                state.suppressedOccurrences.add(key(occurrence));
            }
        }
    }

    public static Decision decide(List<SkipOccurrence> occurrences, long previousPositionMs,
                                  long positionMs, State state) {
        if (occurrences == null || state == null || positionMs < 0) {
            return Decision.none();
        }
        removeExited(occurrences, positionMs, state.suppressedOccurrences);
        removeExited(occurrences, positionMs, state.consumedOccurrences);
        for (SkipOccurrence occurrence : occurrences) {
            String key = key(occurrence);
            boolean entered = contains(occurrence, positionMs)
                    || previousPositionMs >= 0 && previousPositionMs < occurrence.startMs
                    && positionMs >= occurrence.startMs;
            if (!entered || state.suppressedOccurrences.contains(key)
                    || state.consumedOccurrences.contains(key)
                    || overlapsSuppressedBounded(occurrences, occurrence, positionMs, state)) {
                continue;
            }
            if (occurrence.type == SkipRule.Type.FINISH) {
                state.consumedOccurrences.add(key);
                return Decision.finish(occurrence);
            }
            long targetMs = occurrence.endMs;
            boolean extended;
            do {
                extended = false;
                for (SkipOccurrence overlapping : occurrences) {
                    if (overlapping.startMs <= targetMs
                            && !state.suppressedOccurrences.contains(key(overlapping))
                            && !overlapsSuppressedBounded(occurrences, overlapping, positionMs, state)) {
                        if (overlapping.type == SkipRule.Type.FINISH
                                && overlapping.startMs >= occurrence.startMs) {
                            state.consumedOccurrences.add(key);
                            return Decision.finish(overlapping);
                        }
                        if (overlapping.endMs > targetMs) {
                            targetMs = overlapping.endMs;
                            extended = true;
                        }
                    }
                }
            } while (extended);
            state.consumedOccurrences.add(key);
            if (targetMs > positionMs) {
                return Decision.seekTo(targetMs, occurrence);
            }
        }
        return Decision.none();
    }

    public static Decision resolveRelativeSeek(List<SkipOccurrence> occurrences, long currentPositionMs,
                                               long deltaMs, long durationMs) {
        long basePositionMs = Math.max(0, currentPositionMs);
        if (deltaMs == 0) {
            long targetMs = durationMs > 0 ? Math.min(basePositionMs, durationMs) : basePositionMs;
            return Decision.seekTo(targetMs, null);
        }
        if (deltaMs > 0) {
            return resolveForwardSeek(occurrences, basePositionMs, deltaMs, durationMs);
        }
        return resolveBackwardSeek(occurrences, basePositionMs, deltaMs);
    }

    public static boolean isSuppressed(List<SkipOccurrence> occurrences, long positionMs, State state) {
        if (occurrences == null || state == null) {
            return false;
        }
        for (SkipOccurrence occurrence : occurrences) {
            if (occurrence.type != SkipRule.Type.FINISH && contains(occurrence, positionMs)
                    && state.suppressedOccurrences.contains(key(occurrence))) {
                return true;
            }
        }
        return false;
    }

    private static Decision resolveForwardSeek(List<SkipOccurrence> occurrences, long basePositionMs,
                                               long deltaMs, long durationMs) {
        long targetMs = basePositionMs > Long.MAX_VALUE - deltaMs ? Long.MAX_VALUE : basePositionMs + deltaMs;
        SkipOccurrence matched = null;
        if (occurrences != null && !occurrences.isEmpty()) {
            for (int step = 0; step <= occurrences.size(); step++) {
                long nextTargetMs = targetMs;
                SkipOccurrence stepMatch = null;
                for (SkipOccurrence occurrence : occurrences) {
                    if (!contains(occurrence, targetMs)) {
                        continue;
                    }
                    if (occurrence.type == SkipRule.Type.FINISH) {
                        return Decision.finish(occurrence);
                    }
                    if (occurrence.endMs > nextTargetMs) {
                        nextTargetMs = occurrence.endMs;
                        stepMatch = occurrence;
                    }
                }
                if (stepMatch == null) {
                    break;
                }
                targetMs = nextTargetMs;
                matched = stepMatch;
            }
        }
        if (durationMs > 0 && targetMs > durationMs) {
            targetMs = durationMs;
        }
        return Decision.seekTo(targetMs, matched);
    }

    private static Decision resolveBackwardSeek(List<SkipOccurrence> occurrences, long basePositionMs,
                                                long deltaMs) {
        long jumpDistanceMs = deltaMs == Long.MIN_VALUE ? Long.MAX_VALUE : -deltaMs;
        long targetMs = basePositionMs > jumpDistanceMs ? basePositionMs - jumpDistanceMs : 0;
        SkipOccurrence matched = null;
        if (occurrences != null && !occurrences.isEmpty()) {
            for (int step = 0; step <= occurrences.size(); step++) {
                long earliestStartMs = Long.MAX_VALUE;
                SkipOccurrence stepMatch = null;
                for (SkipOccurrence occurrence : occurrences) {
                    if (contains(occurrence, targetMs) && occurrence.startMs < earliestStartMs) {
                        earliestStartMs = occurrence.startMs;
                        stepMatch = occurrence;
                    }
                }
                if (stepMatch == null) {
                    break;
                }
                matched = stepMatch;
                long zoneStartMs = expandZoneStart(occurrences, earliestStartMs);
                long nextTargetMs = zoneStartMs > jumpDistanceMs ? zoneStartMs - jumpDistanceMs : 0;
                if (nextTargetMs >= targetMs) {
                    break;
                }
                targetMs = nextTargetMs;
            }
        }
        return Decision.seekTo(targetMs, matched);
    }

    private static long expandZoneStart(List<SkipOccurrence> occurrences, long zoneStartMs) {
        long startMs = zoneStartMs;
        boolean extended;
        do {
            extended = false;
            for (SkipOccurrence occurrence : occurrences) {
                boolean touches = occurrence.type == SkipRule.Type.FINISH
                        || occurrence.endMs >= startMs;
                if (touches && occurrence.startMs < startMs) {
                    startMs = occurrence.startMs;
                    extended = true;
                }
            }
        } while (extended);
        return startMs;
    }

    private static boolean shouldSuppressOnDiscovery(SkipOccurrence occurrence, long positionMs) {
        if (!contains(occurrence, positionMs)) {
            return false;
        }
        return !(occurrence.startMs == 0 && positionMs == 0);
    }

    private static boolean overlapsSuppressedBounded(List<SkipOccurrence> occurrences, SkipOccurrence candidate,
                                                     long positionMs, State state) {
        for (SkipOccurrence other : occurrences) {
            if (other.type == SkipRule.Type.FINISH || !contains(other, positionMs)
                    || !state.suppressedOccurrences.contains(key(other))) {
                continue;
            }
            if (rangesOverlap(candidate, other)) {
                return true;
            }
        }
        return false;
    }

    private static boolean rangesOverlap(SkipOccurrence first, SkipOccurrence second) {
        if (first.type == SkipRule.Type.FINISH) {
            return first.startMs < second.endMs;
        }
        if (second.type == SkipRule.Type.FINISH) {
            return second.startMs < first.endMs;
        }
        return first.startMs < second.endMs && second.startMs < first.endMs;
    }

    private static void removeExited(List<SkipOccurrence> occurrences, long positionMs, Set<String> keys) {
        Iterator<String> iterator = keys.iterator();
        while (iterator.hasNext()) {
            if (!containsKey(occurrences, iterator.next(), positionMs)) {
                iterator.remove();
            }
        }
    }

    private static boolean containsKey(List<SkipOccurrence> occurrences, String key, long positionMs) {
        for (SkipOccurrence occurrence : occurrences) {
            if (key.equals(key(occurrence)) && contains(occurrence, positionMs)) {
                return true;
            }
        }
        return false;
    }

    private static boolean contains(SkipOccurrence occurrence, long positionMs) {
        return positionMs >= occurrence.startMs
                && (occurrence.type == SkipRule.Type.FINISH || positionMs < occurrence.endMs);
    }

    private static String key(SkipOccurrence occurrence) {
        return occurrence.ruleId + ':' + occurrence.type + ':' + occurrence.startMs + ':' + occurrence.endMs;
    }
}
