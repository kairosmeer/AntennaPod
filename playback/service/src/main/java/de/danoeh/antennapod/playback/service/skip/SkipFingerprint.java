package de.danoeh.antennapod.playback.service.skip;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;

public final class SkipFingerprint {
    public static final int SAMPLE_RATE = 8_000;
    public static final int FRAME_MS = 64;
    public static final int HOP_MS = 32;
    static final int MIN_AUDIBLE_FRAMES = 3;
    private static final int ULTRA_SHORT_SAMPLE_FRAMES = 5;
    private static final float ULTRA_SHORT_SAMPLE_THRESHOLD = 0.90f;
    private static final float ULTRA_SHORT_COARSE_CANDIDATE_THRESHOLD = 0.78f;
    private static final int SHORT_SAMPLE_FRAMES = 10;
    private static final float SHORT_SAMPLE_THRESHOLD = 0.86f;
    private static final float COARSE_CANDIDATE_THRESHOLD = 0.72f;
    private static final int SAMPLES_PER_MS = SAMPLE_RATE / 1_000;
    private static final int FRAME_SIZE = SAMPLE_RATE * FRAME_MS / 1_000;
    private static final int HOP_SIZE = SAMPLE_RATE * HOP_MS / 1_000;
    private static final int BAND_COUNT = 32;
    private static final int FFT_SIZE = 512;
    private static final int FFT_STAGES = 9;
    private static final float MIN_RMS = 0.004f;
    private static final int[] COARSE_OFFSETS_4MS = {
            -4, 4, -8, 8, -12, 12, -16, 16, -20, 20, -24, 24, -28, 28, -32, 32
    };
    private static final int[] FINE_OFFSETS_2MS = {-2, 2};
    private static final int[] FINE_OFFSETS_1MS = {-1, 1};
    private static final double[] HANN_WINDOW = buildHannWindow();
    private static final int[] BIT_REVERSE = buildBitReverse();
    private static final double[][] TWIDDLE_REAL = new double[FFT_STAGES][];
    private static final double[][] TWIDDLE_IMAG = new double[FFT_STAGES][];
    private static final int[][] DISTANCE_TABLE = buildDistanceTable();

    static {
        for (int stage = 0; stage < FFT_STAGES; stage++) {
            int length = 1 << (stage + 1);
            int half = length / 2;
            double angle = -2 * Math.PI / length;
            double stepReal = Math.cos(angle);
            double stepImaginary = Math.sin(angle);
            double[] realRow = new double[half];
            double[] imagRow = new double[half];
            double currentReal = 1;
            double currentImaginary = 0;
            for (int i = 0; i < half; i++) {
                realRow[i] = currentReal;
                imagRow[i] = currentImaginary;
                double nextReal = currentReal * stepReal - currentImaginary * stepImaginary;
                currentImaginary = currentReal * stepImaginary + currentImaginary * stepReal;
                currentReal = nextReal;
            }
            TWIDDLE_REAL[stage] = realRow;
            TWIDDLE_IMAG[stage] = imagRow;
        }
    }

    private SkipFingerprint() {
    }

    private static double[] buildHannWindow() {
        double[] window = new double[FRAME_SIZE];
        for (int i = 0; i < FRAME_SIZE; i++) {
            window[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (FRAME_SIZE - 1));
        }
        return window;
    }

    private static int[] buildBitReverse() {
        int[] table = new int[FFT_SIZE];
        for (int i = 1, j = 0; i < FFT_SIZE; i++) {
            int bit = FFT_SIZE >> 1;
            for (; (j & bit) != 0; bit >>= 1) {
                j ^= bit;
            }
            j ^= bit;
            table[i] = j;
        }
        return table;
    }

    private static int[][] buildDistanceTable() {
        int[][] table = new int[17][33];
        for (int xorBits = 0; xorBits <= 32; xorBits++) {
            table[0][xorBits] = 32;
        }
        for (int minority = 1; minority <= 16; minority++) {
            for (int xorBits = 0; xorBits <= 32; xorBits++) {
                table[minority][xorBits] = Math.min(32, xorBits * 16 / minority);
            }
        }
        return table;
    }

    public static AudioFingerprint fromPcm(float[] pcm, int sampleRate) {
        if (pcm == null || sampleRate <= 0 || pcm.length < (long) sampleRate * FRAME_MS / 1_000
                || pcm.length * 1_000L / sampleRate > 120_000) {
            throw new IllegalArgumentException("PCM is too short");
        }
        float[] resampled = resample(pcm, sampleRate);
        int frameCount = 1 + (resampled.length - FRAME_SIZE) / HOP_SIZE;
        if (frameCount <= 0) {
            throw new IllegalArgumentException("PCM is too short");
        }
        int[] hashes = new int[frameCount];
        double[] real = new double[FFT_SIZE];
        double[] imaginary = new double[FFT_SIZE];
        double[] bands = new double[BAND_COUNT];
        for (int frame = 0; frame < frameCount; frame++) {
            if ((frame & 63) == 0) {
                checkCancelled();
            }
            hashes[frame] = hashFrame(resampled, frame * HOP_SIZE, real, imaginary, bands);
        }
        return new AudioFingerprint(SAMPLE_RATE, FRAME_MS, HOP_MS, hashes);
    }

    public static boolean isUsable(float[] pcm) {
        if (pcm == null || pcm.length == 0) {
            return false;
        }
        double energy = 0;
        double peak = 0;
        for (float value : pcm) {
            energy += value * value;
            peak = Math.max(peak, Math.abs(value));
        }
        double rms = Math.sqrt(energy / pcm.length);
        return rms >= MIN_RMS && peak >= MIN_RMS * 2;
    }

    static boolean isUsable(AudioFingerprint fingerprint) {
        int audibleFrames = 0;
        for (int hash : fingerprint.hashes) {
            if (hash != 0) {
                audibleFrames++;
            }
        }
        return audibleFrames >= MIN_AUDIBLE_FRAMES;
    }

    static float effectiveThreshold(int activeFrames, float baseThreshold) {
        if (activeFrames < ULTRA_SHORT_SAMPLE_FRAMES) {
            return Math.max(baseThreshold, ULTRA_SHORT_SAMPLE_THRESHOLD);
        }
        return activeFrames < SHORT_SAMPLE_FRAMES
                ? Math.max(baseThreshold, SHORT_SAMPLE_THRESHOLD) : baseThreshold;
    }

    static float coarseCandidateThreshold(int activeFrames, float baseThreshold) {
        float gate = activeFrames < ULTRA_SHORT_SAMPLE_FRAMES
                ? ULTRA_SHORT_COARSE_CANDIDATE_THRESHOLD : COARSE_CANDIDATE_THRESHOLD;
        return Math.min(effectiveThreshold(activeFrames, baseThreshold), gate);
    }

    public static float similarity(AudioFingerprint first, AudioFingerprint second) {
        if (first.sampleRate != second.sampleRate || first.frameMs != second.frameMs
                || first.hopMs != second.hopMs) {
            return 0;
        }
        int count = Math.min(first.hashes.length, second.hashes.length);
        if (count == 0) {
            return 0;
        }
        int distance = 0;
        for (int i = 0; i < count; i++) {
            distance += frameDistance(first.hashes[i], second.hashes[i]);
        }
        return 1f - distance / (float) (count * 32);
    }

    static List<Match> findMatches(AudioFingerprint sample, AudioFingerprint target,
                                   long targetStartMs, float threshold) {
        if (sample.frameCount() > target.frameCount() || sample.sampleRate != target.sampleRate
                || sample.frameMs != target.frameMs || sample.hopMs != target.hopMs) {
            return Collections.emptyList();
        }
        CompactedSample compacted = compactSample(sample);
        if (compacted == null) {
            return Collections.emptyList();
        }
        float effective = effectiveThreshold(compacted.activeFrames, threshold);
        return findMatchesWithThreshold(compacted, sample.frameCount(), sample.durationMs(),
                target, targetStartMs, effective);
    }

    static List<Match> findMatchesRefined(AudioFingerprint sample, AudioFingerprint target,
                                          float[] targetPcm, long targetStartMs, float threshold) {
        if (sample.frameCount() > target.frameCount() || sample.sampleRate != target.sampleRate
                || sample.frameMs != target.frameMs || sample.hopMs != target.hopMs) {
            return Collections.emptyList();
        }
        CompactedSample compacted = compactSample(sample);
        if (compacted == null) {
            return Collections.emptyList();
        }
        float effective = effectiveThreshold(compacted.activeFrames, threshold);
        if (targetPcm == null || targetPcm.length < FRAME_SIZE) {
            return findMatchesWithThreshold(compacted, sample.frameCount(), sample.durationMs(),
                    target, targetStartMs, effective);
        }
        float candidateGate = coarseCandidateThreshold(compacted.activeFrames, threshold);
        List<Match> candidates = findCoarseCandidates(compacted, sample.frameCount(),
                target, targetStartMs, candidateGate);
        if (candidates.isEmpty()) {
            return Collections.emptyList();
        }
        double[] real = new double[FFT_SIZE];
        double[] imaginary = new double[FFT_SIZE];
        double[] bands = new double[BAND_COUNT];
        int requiredSamples = (sample.frameCount() - 1) * HOP_SIZE + FRAME_SIZE;
        List<Match> refined = new ArrayList<>();
        for (Match candidate : candidates) {
            checkCancelled();
            Match best = refineCandidate(compacted, requiredSamples, candidate, targetPcm, targetStartMs,
                    real, imaginary, bands);
            if (best.score >= effective) {
                refined.add(best);
            }
        }
        return selectPeaks(refined, sample.durationMs());
    }

    private static List<Match> findMatchesWithThreshold(CompactedSample compacted, int sampleFrameCount,
                                                        int sampleDurationMs, AudioFingerprint target,
                                                        long targetStartMs, float threshold) {
        int[] targetHashes = target.hashes;
        int[] targetMinority = buildMinorityTable(targetHashes);
        int budget = (int) ((1 - threshold) * compacted.activeFrames * 32);
        List<Match> matches = new ArrayList<>();
        int lastFrame = targetHashes.length - sampleFrameCount;
        for (int start = 0; start <= lastFrame; start++) {
            if ((start & 63) == 0) {
                checkCancelled();
            }
            float score = scoreAt(compacted, targetHashes, targetMinority, start, budget);
            if (score >= threshold) {
                matches.add(new Match(targetStartMs + (long) start * target.hopMs, score));
            }
        }
        return selectPeaks(matches, sampleDurationMs);
    }

    private static List<Match> findCoarseCandidates(CompactedSample compacted, int sampleFrameCount,
                                                    AudioFingerprint target, long targetStartMs, float threshold) {
        int[] targetHashes = target.hashes;
        int[] targetMinority = buildMinorityTable(targetHashes);
        int budget = (int) ((1 - threshold) * compacted.activeFrames * 32);
        List<Match> candidates = new ArrayList<>();
        int lastFrame = targetHashes.length - sampleFrameCount;
        float previousScore = -1f;
        int plateauStart = -1;
        float plateauScore = -1f;
        boolean plateauRising = false;
        for (int start = 0; start <= lastFrame; start++) {
            if ((start & 63) == 0) {
                checkCancelled();
            }
            float rawScore = scoreAt(compacted, targetHashes, targetMinority, start, budget);
            float score = rawScore >= threshold ? rawScore : -1f;
            if (score >= 0f && Float.compare(score, plateauScore) == 0) {
                continue;
            }
            if (plateauStart >= 0 && plateauRising && score < plateauScore) {
                addPlateauCandidates(candidates, targetStartMs, target.hopMs, plateauStart, start - 1, plateauScore);
            }
            if (score >= 0f) {
                plateauStart = start;
                plateauScore = score;
                plateauRising = score > previousScore;
            } else {
                plateauStart = -1;
                plateauScore = -1f;
                plateauRising = false;
            }
            previousScore = score;
        }
        if (plateauStart >= 0 && plateauRising) {
            addPlateauCandidates(candidates, targetStartMs, target.hopMs, plateauStart, lastFrame, plateauScore);
        }
        return candidates;
    }

    private static void addPlateauCandidates(List<Match> candidates, long targetStartMs, int hopMs,
                                             int plateauStart, int plateauEnd, float score) {
        if (plateauStart == plateauEnd) {
            candidates.add(new Match(targetStartMs + (long) plateauStart * hopMs, score));
            return;
        }
        for (int frame = plateauStart + 1; frame <= plateauEnd; frame += 2) {
            candidates.add(new Match(targetStartMs + (long) frame * hopMs, score));
        }
    }

    private static List<Match> selectPeaks(List<Match> matches, int sampleDurationMs) {
        if (matches.isEmpty()) {
            return Collections.emptyList();
        }
        Collections.sort(matches, (first, second) -> Float.compare(second.score, first.score));
        long suppressionMs = Math.max(256, sampleDurationMs / 2);
        List<Match> peaks = new ArrayList<>();
        for (Match match : matches) {
            boolean duplicate = false;
            for (Match peak : peaks) {
                if (Math.abs(peak.startMs - match.startMs) <= suppressionMs) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                peaks.add(match);
            }
        }
        Collections.sort(peaks, (first, second) -> Long.compare(first.startMs, second.startMs));
        return peaks;
    }

    private static Match refineCandidate(CompactedSample compacted, int requiredSamples, Match candidate,
                                         float[] targetPcm, long targetStartMs,
                                         double[] real, double[] imaginary, double[] bands) {
        int totalBits = compacted.activeFrames * 32;
        int bestDistance = Math.max(0, Math.min(totalBits, Math.round((1f - candidate.score) * totalBits)));
        if (bestDistance == 0) {
            return candidate;
        }
        long offsetMs = candidate.startMs - targetStartMs;
        if (offsetMs < 0 || offsetMs * SAMPLES_PER_MS > Integer.MAX_VALUE) {
            return candidate;
        }
        int baseSampleOffset = (int) (offsetMs * SAMPLES_PER_MS);
        int bestDeltaMs = 0;
        int secondBestDistance = totalBits + 1;
        int secondBestDeltaMs = 0;
        boolean hasSecondBest = false;
        for (int deltaMs : COARSE_OFFSETS_4MS) {
            int sampleOffset = baseSampleOffset + deltaMs * SAMPLES_PER_MS;
            if (sampleOffset < 0 || sampleOffset + requiredSamples > targetPcm.length) {
                continue;
            }
            int distance = distanceAtPcm(compacted, targetPcm, sampleOffset, secondBestDistance,
                    real, imaginary, bands);
            if (distance < bestDistance) {
                secondBestDistance = bestDistance;
                secondBestDeltaMs = bestDeltaMs;
                hasSecondBest = true;
                bestDistance = distance;
                bestDeltaMs = deltaMs;
                if (bestDistance == 0) {
                    return new Match(candidate.startMs + bestDeltaMs, 1f);
                }
            } else if (distance < secondBestDistance) {
                secondBestDistance = distance;
                secondBestDeltaMs = deltaMs;
                hasSecondBest = true;
            }
        }
        if (bestDeltaMs == -HOP_MS || bestDeltaMs == HOP_MS) {
            int direction = bestDeltaMs > 0 ? 1 : -1;
            for (int magnitude = HOP_MS + 4; magnitude <= 2 * HOP_MS; magnitude += 4) {
                int deltaMs = direction * magnitude;
                int sampleOffset = baseSampleOffset + deltaMs * SAMPLES_PER_MS;
                if (sampleOffset < 0 || sampleOffset + requiredSamples > targetPcm.length) {
                    continue;
                }
                int distance = distanceAtPcm(compacted, targetPcm, sampleOffset, secondBestDistance,
                        real, imaginary, bands);
                if (distance < bestDistance) {
                    secondBestDistance = bestDistance;
                    secondBestDeltaMs = bestDeltaMs;
                    hasSecondBest = true;
                    bestDistance = distance;
                    bestDeltaMs = deltaMs;
                    if (bestDistance == 0) {
                        return new Match(candidate.startMs + bestDeltaMs, 1f);
                    }
                } else if (distance < secondBestDistance) {
                    secondBestDistance = distance;
                    secondBestDeltaMs = deltaMs;
                    hasSecondBest = true;
                }
            }
        }
        int firstCoarse = bestDeltaMs;
        for (int step : FINE_OFFSETS_2MS) {
            int deltaMs = firstCoarse + step;
            int sampleOffset = baseSampleOffset + deltaMs * SAMPLES_PER_MS;
            if (sampleOffset < 0 || sampleOffset + requiredSamples > targetPcm.length) {
                continue;
            }
            int distance = distanceAtPcm(compacted, targetPcm, sampleOffset, bestDistance,
                    real, imaginary, bands);
            if (distance < bestDistance) {
                bestDistance = distance;
                bestDeltaMs = deltaMs;
                if (bestDistance == 0) {
                    return new Match(candidate.startMs + bestDeltaMs, 1f);
                }
            }
        }
        if (hasSecondBest) {
            for (int step : FINE_OFFSETS_2MS) {
                int deltaMs = secondBestDeltaMs + step;
                if (deltaMs == firstCoarse - 2 || deltaMs == firstCoarse + 2) {
                    continue;
                }
                int sampleOffset = baseSampleOffset + deltaMs * SAMPLES_PER_MS;
                if (sampleOffset < 0 || sampleOffset + requiredSamples > targetPcm.length) {
                    continue;
                }
                int distance = distanceAtPcm(compacted, targetPcm, sampleOffset, bestDistance,
                        real, imaginary, bands);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    bestDeltaMs = deltaMs;
                    if (bestDistance == 0) {
                        return new Match(candidate.startMs + bestDeltaMs, 1f);
                    }
                }
            }
        }
        int mediumBest = bestDeltaMs;
        for (int step : FINE_OFFSETS_1MS) {
            int deltaMs = mediumBest + step;
            int sampleOffset = baseSampleOffset + deltaMs * SAMPLES_PER_MS;
            if (sampleOffset < 0 || sampleOffset + requiredSamples > targetPcm.length) {
                continue;
            }
            int distance = distanceAtPcm(compacted, targetPcm, sampleOffset, bestDistance,
                    real, imaginary, bands);
            if (distance < bestDistance) {
                bestDistance = distance;
                bestDeltaMs = deltaMs;
                if (bestDistance == 0) {
                    return new Match(candidate.startMs + bestDeltaMs, 1f);
                }
            }
        }
        float bestScore = 1f - bestDistance / (float) totalBits;
        return new Match(candidate.startMs + bestDeltaMs, bestScore);
    }

    private static int distanceAtPcm(CompactedSample sample, float[] targetPcm, int sampleOffset,
                                     int bestDistance, double[] real, double[] imaginary, double[] bands) {
        int distance = 0;
        for (int index = 0; index < sample.activeFrames; index++) {
            int frameOffset = sampleOffset + sample.offsets[index] * HOP_SIZE;
            int targetHash = hashFrame(targetPcm, frameOffset, real, imaginary, bands);
            int minority = Math.min(sample.minorities[index], minorityOf(targetHash));
            distance += DISTANCE_TABLE[minority][Integer.bitCount(sample.hashes[index] ^ targetHash)];
            if (distance >= bestDistance) {
                return distance;
            }
        }
        return distance;
    }

    private static float scoreAt(CompactedSample sample, int[] targetHashes, int[] targetMinority,
                                 int start, int budget) {
        int distance = 0;
        int[] offsets = sample.offsets;
        int[] hashes = sample.hashes;
        int[] minorities = sample.minorities;
        int activeFrames = sample.activeFrames;
        for (int index = 0; index < activeFrames; index++) {
            int targetIndex = start + offsets[index];
            int minority = Math.min(minorities[index], targetMinority[targetIndex]);
            distance += DISTANCE_TABLE[minority][Integer.bitCount(hashes[index] ^ targetHashes[targetIndex])];
            if (distance > budget) {
                break;
            }
        }
        return 1f - distance / (float) (activeFrames * 32);
    }

    static Match findBestMatch(AudioFingerprint sample, AudioFingerprint target, long targetStartMs) {
        MatchDetails details = findBestMatchDetails(sample, target, targetStartMs);
        return details == null ? null : details.match;
    }

    static MatchDetails findBestMatchDetails(AudioFingerprint sample, AudioFingerprint target, long targetStartMs) {
        if (sample.frameCount() > target.frameCount() || sample.sampleRate != target.sampleRate
                || sample.frameMs != target.frameMs || sample.hopMs != target.hopMs) {
            return null;
        }
        CompactedSample compacted = compactSample(sample);
        if (compacted == null) {
            return null;
        }
        int[] targetHashes = target.hashes;
        int[] targetMinority = buildMinorityTable(targetHashes);
        MatchDetails best = null;
        int lastFrame = targetHashes.length - sample.frameCount();
        for (int start = 0; start <= lastFrame; start++) {
            if ((start & 63) == 0) {
                checkCancelled();
            }
            int distance = 0;
            int mismatchingFrames = 0;
            for (int index = 0; index < compacted.activeFrames; index++) {
                int targetIndex = start + compacted.offsets[index];
                int minority = Math.min(compacted.minorities[index], targetMinority[targetIndex]);
                int currentDistance = DISTANCE_TABLE[minority][
                        Integer.bitCount(compacted.hashes[index] ^ targetHashes[targetIndex])];
                distance += currentDistance;
                if (currentDistance > 0) {
                    mismatchingFrames++;
                }
            }
            float score = 1f - distance / (float) (compacted.activeFrames * 32);
            if (best == null || score > best.match.score) {
                int[] segmentDistance = new int[4];
                int[] segmentFrames = new int[4];
                for (int index = 0; index < compacted.activeFrames; index++) {
                    int offset = compacted.offsets[index];
                    int targetIndex = start + offset;
                    int segment = Math.min(3, offset * 4 / sample.frameCount());
                    int minority = Math.min(compacted.minorities[index], targetMinority[targetIndex]);
                    segmentDistance[segment] += DISTANCE_TABLE[minority][
                            Integer.bitCount(compacted.hashes[index] ^ targetHashes[targetIndex])];
                    segmentFrames[segment]++;
                }
                best = new MatchDetails(new Match(targetStartMs + (long) start * target.hopMs, score),
                        compacted.activeFrames, mismatchingFrames, distance, segmentDistance, segmentFrames);
            }
        }
        return best;
    }

    private static CompactedSample compactSample(AudioFingerprint sample) {
        int activeFrames = 0;
        for (int hash : sample.hashes) {
            if (hash != 0) {
                activeFrames++;
            }
        }
        if (activeFrames < MIN_AUDIBLE_FRAMES) {
            return null;
        }
        int[] offsets = new int[activeFrames];
        int[] hashes = new int[activeFrames];
        int[] minorities = new int[activeFrames];
        int write = 0;
        for (int offset = 0; offset < sample.hashes.length; offset++) {
            int hash = sample.hashes[offset];
            if (hash != 0) {
                offsets[write] = offset;
                hashes[write] = hash;
                minorities[write] = minorityOf(hash);
                write++;
            }
        }
        return new CompactedSample(activeFrames, offsets, hashes, minorities);
    }

    private static int[] buildMinorityTable(int[] hashes) {
        int[] result = new int[hashes.length];
        for (int i = 0; i < hashes.length; i++) {
            result[i] = minorityOf(hashes[i]);
        }
        return result;
    }

    private static int minorityOf(int hash) {
        int ones = Integer.bitCount(hash);
        return Math.min(ones, 32 - ones);
    }

    private static int frameDistance(int first, int second) {
        int minority = Math.min(minorityOf(first), minorityOf(second));
        return DISTANCE_TABLE[minority][Integer.bitCount(first ^ second)];
    }

    private static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException();
        }
    }

    private static final class CompactedSample {
        final int activeFrames;
        final int[] offsets;
        final int[] hashes;
        final int[] minorities;

        CompactedSample(int activeFrames, int[] offsets, int[] hashes, int[] minorities) {
            this.activeFrames = activeFrames;
            this.offsets = offsets;
            this.hashes = hashes;
            this.minorities = minorities;
        }
    }

    static final class Match {
        final long startMs;
        final float score;

        Match(long startMs, float score) {
            this.startMs = startMs;
            this.score = score;
        }
    }

    static final class MatchDetails {
        final Match match;
        final int activeFrames;
        final int mismatchingFrames;
        final int distance;
        final int[] segmentDistance;
        final int[] segmentFrames;

        MatchDetails(Match match, int activeFrames, int mismatchingFrames, int distance,
                     int[] segmentDistance, int[] segmentFrames) {
            this.match = match;
            this.activeFrames = activeFrames;
            this.mismatchingFrames = mismatchingFrames;
            this.distance = distance;
            this.segmentDistance = segmentDistance;
            this.segmentFrames = segmentFrames;
        }
    }

    private static float[] resample(float[] source, int sourceRate) {
        if (sourceRate == SAMPLE_RATE) {
            return source;
        }
        int outputLength = Math.max(1, (int) Math.round(source.length * (double) SAMPLE_RATE / sourceRate));
        float[] output = new float[outputLength];
        float scale = sourceRate / (float) SAMPLE_RATE;
        for (int i = 0; i < output.length; i++) {
            float sourcePosition = i * scale;
            int lower = Math.min(source.length - 1, (int) sourcePosition);
            int upper = Math.min(source.length - 1, lower + 1);
            float fraction = sourcePosition - lower;
            output[i] = source[lower] + fraction * (source[upper] - source[lower]);
        }
        return output;
    }

    private static int hashFrame(float[] samples, int offset, double[] real, double[] imaginary, double[] bands) {
        double energy = 0;
        for (int i = 0; i < FRAME_SIZE; i++) {
            double value = samples[offset + i] * HANN_WINDOW[i];
            real[i] = value;
            energy += value * value;
        }
        if (energy < 0.000001) {
            return 0;
        }
        Arrays.fill(imaginary, 0);
        fft(real, imaginary);
        for (int band = 0; band < BAND_COUNT; band++) {
            int low = 6 + band * 7;
            int high = low + 7;
            double sum = 0;
            for (int bin = low; bin < high; bin++) {
                sum += real[bin] * real[bin] + imaginary[bin] * imaginary[bin];
            }
            bands[band] = sum / Math.max(1, high - low);
        }
        int hash = 0;
        double maximum = 0;
        for (int band = 0; band < BAND_COUNT; band++) {
            maximum = Math.max(maximum, bands[band]);
        }
        for (int band = 0; band < BAND_COUNT; band++) {
            bands[band] = Math.max(bands[band], maximum * 0.0001);
        }
        for (int band = 0; band < BAND_COUNT; band++) {
            if (bands[band] > bands[(band + 11) % BAND_COUNT]) {
                hash |= 1 << band;
            }
        }
        return hash;
    }

    private static void fft(double[] real, double[] imaginary) {
        for (int i = 1; i < FFT_SIZE; i++) {
            int j = BIT_REVERSE[i];
            if (i < j) {
                double swap = real[i];
                real[i] = real[j];
                real[j] = swap;
            }
        }
        for (int stage = 0; stage < FFT_STAGES; stage++) {
            int length = 1 << (stage + 1);
            int half = length / 2;
            double[] twiddleReal = TWIDDLE_REAL[stage];
            double[] twiddleImag = TWIDDLE_IMAG[stage];
            for (int offset = 0; offset < FFT_SIZE; offset += length) {
                for (int i = 0; i < half; i++) {
                    int even = offset + i;
                    int odd = even + half;
                    double currentReal = twiddleReal[i];
                    double currentImaginary = twiddleImag[i];
                    double productReal = currentReal * real[odd] - currentImaginary * imaginary[odd];
                    double productImaginary = currentReal * imaginary[odd]
                            + currentImaginary * real[odd];
                    real[odd] = real[even] - productReal;
                    imaginary[odd] = imaginary[even] - productImaginary;
                    real[even] += productReal;
                    imaginary[even] += productImaginary;
                }
            }
        }
    }
}
