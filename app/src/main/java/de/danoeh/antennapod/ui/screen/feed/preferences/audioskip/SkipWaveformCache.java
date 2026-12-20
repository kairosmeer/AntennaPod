package de.danoeh.antennapod.ui.screen.feed.preferences.audioskip;

import de.danoeh.antennapod.playback.service.skip.SkipWaveform;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class SkipWaveformCache {
    static final long BUCKET_MS = 20;
    static final long LOCAL_PREFETCH_AHEAD_MS = 60_000;
    static final long LOCAL_PREFETCH_BEHIND_MS = 15_000;
    static final long STREAM_PREFETCH_AHEAD_MS = 40_000;
    static final long PREFETCH_CHUNK_MS = 30_000;
    private static final int CHUNK_BUCKETS = 512;
    private static final int MAX_CHUNKS = 256;
    private static final long MIN_DECODE_SPAN_MS = 100;
    private static final long MAX_DECODE_SPAN_MS = 90_000;
    private static final int MIN_POINT_COUNT = 256;
    private static final int MAX_POINT_COUNT = 4_096;

    private final Map<Long, Chunk> chunks = new LinkedHashMap<>(16, 0.75f, true);
    private final List<Range> covered = new ArrayList<>();

    void put(SkipWaveform waveform, boolean includeTrailingBucket) {
        if (waveform == null || waveform.maximum.length == 0 || waveform.endMs <= waveform.startMs) {
            return;
        }
        int totalPoints = waveform.maximum.length;
        int count = includeTrailingBucket ? totalPoints : totalPoints - 1;
        if (count <= 0) {
            return;
        }
        double stepMs = (double) (waveform.endMs - waveform.startMs) / totalPoints;
        boolean overwriteFine = includeTrailingBucket && stepMs <= BUCKET_MS + 0.5;
        long lastWrittenBucket = -1;
        for (int index = 0; index < count; index++) {
            long pointStart = waveform.startMs + (long) Math.floor(index * stepMs);
            long pointEnd = waveform.startMs + (long) Math.ceil((index + 1) * stepMs);
            long firstBucket = pointStart / BUCKET_MS;
            long lastBucket = Math.max(firstBucket, (Math.max(pointStart + 1, pointEnd) - 1) / BUCKET_MS);
            float min = waveform.minimum[index];
            float max = waveform.maximum[index];
            for (long bucket = firstBucket; bucket <= lastBucket; bucket++) {
                boolean firstVisit = bucket > lastWrittenBucket;
                writeBucket(bucket, min, max, overwriteFine && firstVisit);
                if (firstVisit) {
                    lastWrittenBucket = bucket;
                }
            }
        }
        long coveredEnd = includeTrailingBucket
                ? waveform.endMs
                : waveform.startMs + (long) Math.floor(count * stepMs);
        if (coveredEnd > waveform.startMs) {
            mergeCoverage(waveform.startMs, coveredEnd);
        }
    }

    boolean isCovered(long startMs, long endMs) {
        if (endMs <= startMs) {
            return true;
        }
        for (Range range : covered) {
            if (range.startMs <= startMs + BUCKET_MS && range.endMs >= endMs - BUCKET_MS) {
                return true;
            }
        }
        return false;
    }

    Range missingSpan(long startMs, long endMs, long episodeDurationMs) {
        return missingSpan(startMs, endMs, episodeDurationMs, MAX_DECODE_SPAN_MS);
    }

    private Range missingSpan(long startMs, long endMs, long episodeDurationMs, long maxSpanMs) {
        long clampedStart = Math.max(0, startMs);
        long clampedEnd = Math.min(Math.max(0, episodeDurationMs), endMs);
        if (clampedEnd <= clampedStart) {
            return null;
        }
        long cursor = clampedStart;
        long gapStart = -1;
        long gapEnd = -1;
        for (Range range : covered) {
            if (range.endMs <= cursor) {
                continue;
            }
            if (range.startMs > cursor + BUCKET_MS) {
                gapStart = cursor;
                gapEnd = Math.min(clampedEnd, range.startMs);
                break;
            }
            cursor = Math.max(cursor, range.endMs);
            if (cursor >= clampedEnd - BUCKET_MS) {
                return null;
            }
        }
        if (gapStart < 0) {
            if (clampedEnd - cursor <= BUCKET_MS) {
                return null;
            }
            gapStart = cursor;
            gapEnd = clampedEnd;
        }
        if (gapEnd - gapStart < MIN_DECODE_SPAN_MS) {
            long expandedEnd = Math.min(episodeDurationMs, gapStart + MIN_DECODE_SPAN_MS);
            long expandedStart = Math.max(0, expandedEnd - MIN_DECODE_SPAN_MS);
            gapStart = expandedStart;
            gapEnd = expandedEnd;
        }
        long boundedSpan = Math.max(MIN_DECODE_SPAN_MS, Math.min(MAX_DECODE_SPAN_MS, maxSpanMs));
        if (gapEnd - gapStart > boundedSpan) {
            gapEnd = gapStart + boundedSpan;
        }
        if (gapEnd - gapStart < MIN_DECODE_SPAN_MS) {
            return null;
        }
        return new Range(gapStart, gapEnd);
    }

    Range nextPrefetchSpan(long windowStartMs, long windowEndMs, long episodeDurationMs, boolean streaming) {
        long duration = Math.max(0, episodeDurationMs);
        if (duration < MIN_DECODE_SPAN_MS) {
            return null;
        }
        long clampedStart = Math.max(0, Math.min(duration, windowStartMs));
        long clampedEnd = Math.max(clampedStart, Math.min(duration, windowEndMs));
        long aheadBudget = streaming ? STREAM_PREFETCH_AHEAD_MS : LOCAL_PREFETCH_AHEAD_MS;
        long aheadEnd = Math.min(duration, clampedEnd + aheadBudget);
        Range ahead = missingSpan(clampedEnd, aheadEnd, duration, PREFETCH_CHUNK_MS);
        if (ahead != null) {
            return ahead;
        }
        if (streaming) {
            return null;
        }
        long behindStart = Math.max(0, clampedStart - LOCAL_PREFETCH_BEHIND_MS);
        return missingSpan(behindStart, clampedStart, duration, PREFETCH_CHUNK_MS);
    }

    int recommendedPointCount(long startMs, long endMs) {
        long span = Math.max(1, endMs - startMs);
        int points = (int) Math.min(MAX_POINT_COUNT, (span + BUCKET_MS - 1) / BUCKET_MS);
        return Math.max(MIN_POINT_COUNT, points);
    }

    SkipWaveform slice(long startMs, long endMs) {
        if (endMs <= startMs || chunks.isEmpty()) {
            return null;
        }
        long firstBucket = Math.max(0, startMs) / BUCKET_MS;
        long lastBucket = Math.max(firstBucket, (endMs - 1) / BUCKET_MS);
        long firstPopulated = -1;
        long lastPopulated = -1;
        for (long bucket = firstBucket; bucket <= lastBucket; bucket++) {
            if (isBucketPopulated(bucket)) {
                if (firstPopulated < 0) {
                    firstPopulated = bucket;
                }
                lastPopulated = bucket;
            }
        }
        if (firstPopulated < 0) {
            return null;
        }
        int count = (int) (lastPopulated - firstPopulated + 1);
        float[] minimum = new float[count];
        float[] maximum = new float[count];
        for (int index = 0; index < count; index++) {
            long bucket = firstPopulated + index;
            Chunk chunk = chunks.get(bucket / CHUNK_BUCKETS);
            if (chunk != null) {
                int slot = (int) (bucket % CHUNK_BUCKETS);
                if (chunk.isPopulated(slot)) {
                    minimum[index] = chunk.minimum[slot];
                    maximum[index] = chunk.maximum[slot];
                }
            }
        }
        long sliceStart = Math.max(startMs, firstPopulated * BUCKET_MS);
        long sliceEnd = Math.min(endMs, (lastPopulated + 1) * BUCKET_MS);
        if (sliceEnd <= sliceStart) {
            sliceEnd = sliceStart + 1;
        }
        return new SkipWaveform(sliceStart, sliceEnd, minimum, maximum);
    }

    private void writeBucket(long bucket, float min, float max, boolean overwriteFine) {
        long chunkIndex = bucket / CHUNK_BUCKETS;
        Chunk chunk = chunks.get(chunkIndex);
        if (chunk == null) {
            chunk = new Chunk();
            chunks.put(chunkIndex, chunk);
            evictIfNeeded();
        }
        int slot = (int) (bucket % CHUNK_BUCKETS);
        if (!chunk.isPopulated(slot) || overwriteFine) {
            chunk.set(slot, min, max);
        } else {
            chunk.merge(slot, min, max);
        }
    }

    private boolean isBucketPopulated(long bucket) {
        Chunk chunk = chunks.get(bucket / CHUNK_BUCKETS);
        return chunk != null && chunk.isPopulated((int) (bucket % CHUNK_BUCKETS));
    }

    private void evictIfNeeded() {
        while (chunks.size() > MAX_CHUNKS) {
            Iterator<Map.Entry<Long, Chunk>> iterator = chunks.entrySet().iterator();
            if (!iterator.hasNext()) {
                return;
            }
            long evictedIndex = iterator.next().getKey();
            iterator.remove();
            removeCoverage(evictedIndex * CHUNK_BUCKETS * BUCKET_MS,
                    (evictedIndex + 1) * CHUNK_BUCKETS * BUCKET_MS);
        }
    }

    private void mergeCoverage(long startMs, long endMs) {
        covered.add(new Range(startMs, endMs));
        Collections.sort(covered, (first, second) -> Long.compare(first.startMs, second.startMs));
        List<Range> merged = new ArrayList<>();
        for (Range range : covered) {
            if (merged.isEmpty() || range.startMs > merged.get(merged.size() - 1).endMs + BUCKET_MS) {
                merged.add(range);
            } else {
                Range previous = merged.remove(merged.size() - 1);
                merged.add(new Range(previous.startMs, Math.max(previous.endMs, range.endMs)));
            }
        }
        covered.clear();
        covered.addAll(merged);
    }

    private void removeCoverage(long removeStart, long removeEnd) {
        List<Range> updated = new ArrayList<>();
        for (Range range : covered) {
            if (range.endMs <= removeStart || range.startMs >= removeEnd) {
                updated.add(range);
            } else {
                if (range.startMs < removeStart) {
                    updated.add(new Range(range.startMs, removeStart));
                }
                if (range.endMs > removeEnd) {
                    updated.add(new Range(removeEnd, range.endMs));
                }
            }
        }
        covered.clear();
        covered.addAll(updated);
    }

    static final class Range {
        final long startMs;
        final long endMs;

        Range(long startMs, long endMs) {
            this.startMs = startMs;
            this.endMs = endMs;
        }
    }

    private static final class Chunk {
        final float[] minimum = new float[CHUNK_BUCKETS];
        final float[] maximum = new float[CHUNK_BUCKETS];
        final long[] populated = new long[CHUNK_BUCKETS / 64];

        boolean isPopulated(int slot) {
            return (populated[slot >>> 6] & (1L << (slot & 63))) != 0;
        }

        void set(int slot, float min, float max) {
            populated[slot >>> 6] |= 1L << (slot & 63);
            minimum[slot] = min;
            maximum[slot] = max;
        }

        void merge(int slot, float min, float max) {
            minimum[slot] = Math.min(minimum[slot], min);
            maximum[slot] = Math.max(maximum[slot], max);
        }
    }
}
