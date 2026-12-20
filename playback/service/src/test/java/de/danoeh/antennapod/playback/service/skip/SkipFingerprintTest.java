package de.danoeh.antennapod.playback.service.skip;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class SkipFingerprintTest {
    @Test
    public void recognizesGainNoiseResamplingAndUnalignedOffset() {
        float[] reference = audio(8_000, 4, 17);
        float[] recording = audio(16_000, 4, 17);
        float[] episode = audio(16_000, 12, 53);
        int offset = 3 * 16_000 + 272;
        Random noise = new Random(19);
        for (int index = 0; index < recording.length; index++) {
            episode[offset + index] = recording[index] * 0.43f + (noise.nextFloat() - 0.5f) * 0.002f;
        }
        List<SkipFingerprint.Match> matches = SkipFingerprint.findMatches(
                SkipFingerprint.fromPcm(reference, 8_000), SkipFingerprint.fromPcm(episode, 16_000), 0, 0.82f);
        assertEquals(1, matches.size());
        assertEquals(3_017, matches.get(0).startMs, 32);
        SkipFingerprint.Match best = SkipFingerprint.findBestMatch(
                SkipFingerprint.fromPcm(reference, 8_000), SkipFingerprint.fromPcm(episode, 16_000), 0);
        assertNotNull(best);
        assertEquals(matches.get(0).startMs, best.startMs, 32);
        assertEquals(matches.get(0).score, best.score, 0.000001f);
    }

    @Test
    public void reportsBestMatchFrameDifferencesWithoutChangingScore() {
        float[] reference = audio(8_000, 4, 17);
        float[] episode = audio(8_000, 12, 53);
        System.arraycopy(reference, 0, episode, 3 * 8_000 + 136, reference.length);
        AudioFingerprint sample = SkipFingerprint.fromPcm(reference, 8_000);
        AudioFingerprint target = SkipFingerprint.fromPcm(episode, 8_000);

        SkipFingerprint.MatchDetails details = SkipFingerprint.findBestMatchDetails(sample, target, 0);
        SkipFingerprint.Match match = SkipFingerprint.findBestMatch(sample, target, 0);

        assertNotNull(details);
        assertEquals(match.startMs, details.match.startMs);
        assertEquals(match.score, details.match.score, 0.000001f);
        assertTrue(details.activeFrames > 0);
        assertTrue(details.mismatchingFrames >= 0);
        assertTrue(details.distance >= details.mismatchingFrames);
        assertEquals(4, details.segmentDistance.length);
        assertEquals(details.activeFrames, Arrays.stream(details.segmentFrames).sum());
    }

    @Test
    public void recognizesSameMarkerAtEveryMillisecondPhase() {
        float[] reference = audio(8_000, 3, 17);
        AudioFingerprint sample = SkipFingerprint.fromPcm(reference, 8_000);
        for (int phaseMs = 0; phaseMs < SkipFingerprint.HOP_MS; phaseMs++) {
            float[] episode = audio(8_000, 8, 53);
            int offset = 2 * 8_000 + phaseMs * 8;
            System.arraycopy(reference, 0, episode, offset, reference.length);
            SkipFingerprint.Match best = SkipFingerprint.findBestMatch(sample,
                    SkipFingerprint.fromPcm(episode, 8_000), 0);
            assertNotNull(best);
            assertTrue("phase=" + phaseMs + " score=" + best.score, best.score >= 0.82f);
        }
    }

    @Test
    public void rejectsMatchLimitedToLeadingHalf() {
        float[] reference = audio(8_000, 4, 17);
        float[] occurrence = audio(8_000, 4, 53);
        System.arraycopy(reference, 0, occurrence, 0, 2 * 8_000);
        float[] episode = audio(8_000, 8, 91);
        System.arraycopy(occurrence, 0, episode, 2 * 8_000, occurrence.length);

        assertTrue(SkipFingerprint.findMatches(SkipFingerprint.fromPcm(reference, 8_000),
                SkipFingerprint.fromPcm(episode, 8_000), 0, 0.82f).isEmpty());
    }

    @Test
    public void rejectsUnrelatedAudioAndSilence() {
        AudioFingerprint sample = SkipFingerprint.fromPcm(audio(8_000, 4, 17), 8_000);
        assertTrue(SkipFingerprint.findMatches(sample,
                SkipFingerprint.fromPcm(audio(8_000, 12, 91), 8_000), 0, 0.82f).isEmpty());
        AudioFingerprint silence = SkipFingerprint.fromPcm(new float[8_000 * 12], 8_000);
        assertTrue(SkipFingerprint.findMatches(sample, silence, 0, 0.82f).isEmpty());
        assertTrue(SkipFingerprint.findMatches(silence, silence, 0, 0.82f).isEmpty());
    }

    @Test
    public void findsRepeatedAudioAtDifferentEpisodeOffsets() {
        float[] reference = audio(8_000, 3, 17);
        float[] episode = new float[8_000 * 16];
        System.arraycopy(reference, 0, episode, 8_000, reference.length);
        System.arraycopy(reference, 0, episode, 8_000 * 10, reference.length);
        List<SkipFingerprint.Match> matches = SkipFingerprint.findMatches(
                SkipFingerprint.fromPcm(reference, 8_000), SkipFingerprint.fromPcm(episode, 8_000), 80_000, 0.82f);
        assertEquals(2, matches.size());
        assertEquals(81_000, matches.get(0).startMs, 32);
        assertEquals(90_000, matches.get(1).startMs, 32);
    }

    @Test
    public void recognizesIndependentFiveHundredMillisecondJingleSamples() {
        float[] first = audio(8_000, 1, 17);
        float[] second = audio(8_000, 1, 53);
        first = Arrays.copyOf(first, 4_000);
        second = Arrays.copyOf(second, 4_000);
        float[] episode = new float[8_000 * 6];
        System.arraycopy(first, 0, episode, 8_000, first.length);
        System.arraycopy(second, 0, episode, 4 * 8_000, second.length);
        List<SkipFingerprint.Match> firstMatches = SkipFingerprint.findMatches(
                SkipFingerprint.fromPcm(first, 8_000), SkipFingerprint.fromPcm(episode, 8_000), 0, 0.82f);
        List<SkipFingerprint.Match> secondMatches = SkipFingerprint.findMatches(
                SkipFingerprint.fromPcm(second, 8_000), SkipFingerprint.fromPcm(episode, 8_000), 0, 0.82f);
        assertEquals(1, firstMatches.size());
        assertEquals(1_000, firstMatches.get(0).startMs, SkipFingerprint.HOP_MS);
        assertEquals(1, secondMatches.size());
        assertEquals(4_000, secondMatches.get(0).startMs, SkipFingerprint.HOP_MS);
    }

    @Test
    public void fullSampleOverlapRecognizesBoundarySpanningMarker() {
        float[] reference = audio(8_000, 4, 17);
        float[] episode = new float[8_000 * 40];
        System.arraycopy(reference, 0, episode, 29 * 8_000, reference.length);
        AudioFingerprint sample = SkipFingerprint.fromPcm(reference, 8_000);
        assertTrue(SkipFingerprint.findMatches(sample, SkipFingerprint.fromPcm(
                Arrays.copyOf(episode, 30 * 8_000 + 512), 8_000), 0, 0.82f).isEmpty());
        List<SkipFingerprint.Match> matches = SkipFingerprint.findMatches(sample, SkipFingerprint.fromPcm(
                Arrays.copyOf(episode, 34 * 8_000 + 512), 8_000), 0, 0.82f);
        assertFalse(matches.isEmpty());
        assertEquals(29_000, matches.get(0).startMs, 32);
    }

    @Test
    public void gainChangePreservesSpectralSignature() {
        float[] reference = audio(8_000, 4, 17);
        float[] quieter = reference.clone();
        for (int index = 0; index < quieter.length; index++) {
            quieter[index] *= 0.1f;
        }
        assertTrue(SkipFingerprint.similarity(SkipFingerprint.fromPcm(reference, 8_000),
                SkipFingerprint.fromPcm(quieter, 8_000)) > 0.99f);
    }

    @Test
    public void unrelatedTonesDoNotMatchThroughSharedEmptyBands() {
        float[] first = new float[8_000 * 3];
        float[] second = new float[first.length];
        for (int index = 0; index < first.length; index++) {
            first[index] = (float) Math.sin(2 * Math.PI * 440 * index / 8_000);
            second[index] = (float) Math.sin(2 * Math.PI * 1_760 * index / 8_000);
        }
        assertTrue(SkipFingerprint.findMatches(SkipFingerprint.fromPcm(first, 8_000),
                SkipFingerprint.fromPcm(second, 8_000), 0, 0.82f).isEmpty());
    }

    @Test
    public void loudBriefBurstPassesPcmEnergyButHasTooFewAudibleFrames() {
        float[] reference = new float[8_000 * 4];
        float[] audible = audio(8_000, 1, 17);
        for (int index = 0; index < 190; index++) {
            reference[8_000 + index] = audible[index] * 2f;
        }
        assertTrue(SkipFingerprint.isUsable(reference));
        AudioFingerprint fingerprint = SkipFingerprint.fromPcm(reference, 8_000);
        assertFalse(SkipFingerprint.isUsable(fingerprint));
        assertTrue(SkipFingerprint.findMatches(fingerprint, fingerprint, 0, 0.82f).isEmpty());
    }

    @Test
    public void subHopRefinementRestoresNearPerfectScoreAndMillisecondAccuracyOnUnalignedSample() {
        float[] episode = audio(8_000, 12, 53);
        int sampleStartMs = 1_016;
        int sampleStartIndex = sampleStartMs * 8;
        float[] reference = Arrays.copyOfRange(episode, sampleStartIndex, sampleStartIndex + 3 * 8_000);
        AudioFingerprint sample = SkipFingerprint.fromPcm(reference, 8_000);
        AudioFingerprint target = SkipFingerprint.fromPcm(episode, 8_000);

        List<SkipFingerprint.Match> coarse = SkipFingerprint.findMatches(sample, target, 0, 0.82f);
        List<SkipFingerprint.Match> refined = SkipFingerprint.findMatchesRefined(
                sample, target, episode, 0, 0.82f);

        assertEquals(1, coarse.size());
        assertTrue("Expected coarse phase misalignment to degrade score: " + coarse.get(0).score,
                coarse.get(0).score < 0.99f);
        assertEquals(1, refined.size());
        assertTrue("Expected refined score >= 0.99, got " + refined.get(0).score,
                refined.get(0).score >= 0.99f);
        assertEquals(sampleStartMs, refined.get(0).startMs, 4);

        for (int phaseMs = 0; phaseMs < SkipFingerprint.HOP_MS; phaseMs++) {
            int offsetMs = 2_000 + phaseMs;
            float[] phaseSample = Arrays.copyOfRange(episode, offsetMs * 8, offsetMs * 8 + 2 * 8_000);
            List<SkipFingerprint.Match> phaseMatches = SkipFingerprint.findMatchesRefined(
                    SkipFingerprint.fromPcm(phaseSample, 8_000), target, episode, 0, 0.82f);
            assertEquals("phase=" + phaseMs, 1, phaseMatches.size());
            assertTrue("phase=" + phaseMs + " score=" + phaseMatches.get(0).score,
                    phaseMatches.get(0).score >= 0.99f);
            assertEquals("phase=" + phaseMs, offsetMs, phaseMatches.get(0).startMs, 4);
        }
    }

    @Test
    public void precomputedFftAndLookupTableMatchReferenceMathBitForBit() {
        float[] pcm = new float[8_000 * 4];
        float[] signal = audio(8_000, 3, 73);
        System.arraycopy(signal, 0, pcm, 4_000, signal.length);
        AudioFingerprint actual = SkipFingerprint.fromPcm(pcm, 8_000);
        int[] expectedHashes = referenceFromPcm(pcm);

        assertArrayEquals(expectedHashes, actual.hashes);

        float[] other = audio(8_000, 4, 29);
        AudioFingerprint otherFp = SkipFingerprint.fromPcm(other, 8_000);
        int[] otherExpected = referenceFromPcm(other);
        assertArrayEquals(otherExpected, otherFp.hashes);

        int refDistance = 0;
        for (int i = 0; i < expectedHashes.length; i++) {
            refDistance += referenceFrameDistance(expectedHashes[i], otherExpected[i]);
        }
        float expectedSimilarity = 1f - refDistance / (float) (expectedHashes.length * 32);
        assertEquals(expectedSimilarity, SkipFingerprint.similarity(actual, otherFp), 0f);
    }

    @Test
    public void recognizesTwoHundredFiftyMillisecondJingleWithoutMatchingUnrelatedAudio() {
        float[] jingle = Arrays.copyOf(audio(8_000, 1, 17), 2_000);
        assertTrue(SkipFingerprint.isUsable(jingle));
        AudioFingerprint sample = SkipFingerprint.fromPcm(jingle, 8_000);
        assertEquals(6, sample.frameCount());
        assertTrue(SkipFingerprint.isUsable(sample));

        for (int phaseMs = 0; phaseMs < SkipFingerprint.HOP_MS; phaseMs++) {
            float[] episode = audio(8_000, 6, 53);
            int startMs = 2_000 + phaseMs;
            System.arraycopy(jingle, 0, episode, startMs * 8, jingle.length);
            AudioFingerprint target = SkipFingerprint.fromPcm(episode, 8_000);
            List<SkipFingerprint.Match> matches = SkipFingerprint.findMatchesRefined(
                    sample, target, episode, 0, 0.82f);
            assertEquals("phase=" + phaseMs, 1, matches.size());
            assertTrue("phase=" + phaseMs + " score=" + matches.get(0).score,
                    matches.get(0).score >= 0.99f);
            assertEquals("phase=" + phaseMs, startMs, matches.get(0).startMs, 4);
        }

        for (long seed : new long[] {91, 107, 211}) {
            float[] unrelated = audio(8_000, 12, seed);
            AudioFingerprint unrelatedTarget = SkipFingerprint.fromPcm(unrelated, 8_000);
            assertTrue(SkipFingerprint.findMatchesRefined(
                    sample, unrelatedTarget, unrelated, 0, 0.82f).isEmpty());
        }
        float[] silence = new float[8_000 * 6];
        assertTrue(SkipFingerprint.findMatchesRefined(
                sample, SkipFingerprint.fromPcm(silence, 8_000), silence, 0, 0.82f).isEmpty());
    }

    @Test
    public void recognizesOneHundredFiftyMillisecondJingleAcrossPhasesWithoutMatchingUnrelatedAudio() {
        float[] jingle = Arrays.copyOf(audio(8_000, 1, 17), 1_200);
        assertTrue(SkipFingerprint.isUsable(jingle));
        AudioFingerprint sample = SkipFingerprint.fromPcm(jingle, 8_000);
        assertEquals(3, sample.frameCount());
        assertTrue(SkipFingerprint.isUsable(sample));

        for (int phaseMs = 0; phaseMs < SkipFingerprint.HOP_MS; phaseMs++) {
            float[] episode = audio(8_000, 6, 53);
            int startMs = 2_000 + phaseMs;
            System.arraycopy(jingle, 0, episode, startMs * 8, jingle.length);
            AudioFingerprint target = SkipFingerprint.fromPcm(episode, 8_000);
            List<SkipFingerprint.Match> matches = SkipFingerprint.findMatchesRefined(
                    sample, target, episode, 0, 0.82f);
            assertEquals("phase=" + phaseMs, 1, matches.size());
            assertTrue("phase=" + phaseMs + " score=" + matches.get(0).score,
                    matches.get(0).score >= 0.99f);
            assertEquals("phase=" + phaseMs, startMs, matches.get(0).startMs, 8);
        }

        for (long seed : new long[] {91, 107, 211}) {
            float[] unrelated = audio(8_000, 12, seed);
            AudioFingerprint unrelatedTarget = SkipFingerprint.fromPcm(unrelated, 8_000);
            assertTrue(SkipFingerprint.findMatchesRefined(
                    sample, unrelatedTarget, unrelated, 0, 0.82f).isEmpty());
        }
        float[] silence = new float[8_000 * 6];
        assertTrue(SkipFingerprint.findMatchesRefined(
                sample, SkipFingerprint.fromPcm(silence, 8_000), silence, 0, 0.82f).isEmpty());
    }

    @Test
    public void appliesUltraShortThresholdAndCoarseGateTiers() {
        assertEquals(0.90f, SkipFingerprint.effectiveThreshold(3, 0.82f), 0.0001f);
        assertEquals(0.90f, SkipFingerprint.effectiveThreshold(4, 0.82f), 0.0001f);
        assertEquals(0.86f, SkipFingerprint.effectiveThreshold(5, 0.82f), 0.0001f);
        assertEquals(0.86f, SkipFingerprint.effectiveThreshold(9, 0.82f), 0.0001f);
        assertEquals(0.82f, SkipFingerprint.effectiveThreshold(10, 0.82f), 0.0001f);
        assertEquals(0.95f, SkipFingerprint.effectiveThreshold(3, 0.95f), 0.0001f);

        assertEquals(0.78f, SkipFingerprint.coarseCandidateThreshold(3, 0.82f), 0.0001f);
        assertEquals(0.78f, SkipFingerprint.coarseCandidateThreshold(4, 0.82f), 0.0001f);
        assertEquals(0.72f, SkipFingerprint.coarseCandidateThreshold(5, 0.82f), 0.0001f);
        assertEquals(0.72f, SkipFingerprint.coarseCandidateThreshold(10, 0.82f), 0.0001f);

        int balanced = 0x55555555;
        AudioFingerprint ultraShort = new AudioFingerprint(8_000, 64, 32,
                new int[] {balanced, balanced, balanced});
        AudioFingerprint belowUltraShort = new AudioFingerprint(8_000, 64, 32,
                new int[] {balanced ^ 0x0000000f, balanced ^ 0x0000000f, balanced ^ 0x0000000f});
        AudioFingerprint aboveUltraShort = new AudioFingerprint(8_000, 64, 32,
                new int[] {balanced ^ 0x00000007, balanced ^ 0x00000007, balanced ^ 0x00000007});
        assertTrue(SkipFingerprint.findMatches(ultraShort, belowUltraShort, 0, 0.82f).isEmpty());
        assertEquals(1, SkipFingerprint.findMatches(ultraShort, aboveUltraShort, 0, 0.82f).size());
    }

    private static int[] referenceFromPcm(float[] samples) {
        int frameSize = 512;
        int hopSize = 256;
        int frameCount = 1 + (samples.length - frameSize) / hopSize;
        int[] hashes = new int[frameCount];
        for (int frame = 0; frame < frameCount; frame++) {
            double[] real = new double[frameSize];
            double[] imag = new double[frameSize];
            double energy = 0;
            for (int i = 0; i < frameSize; i++) {
                double value = samples[frame * hopSize + i]
                        * (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (frameSize - 1)));
                real[i] = value;
                energy += value * value;
            }
            for (int i = 1, j = 0; i < frameSize; i++) {
                int bit = frameSize >> 1;
                for (; (j & bit) != 0; bit >>= 1) {
                    j ^= bit;
                }
                j ^= bit;
                if (i < j) {
                    double swap = real[i];
                    real[i] = real[j];
                    real[j] = swap;
                }
            }
            for (int length = 2; length <= frameSize; length <<= 1) {
                double angle = -2 * Math.PI / length;
                double stepReal = Math.cos(angle);
                double stepImag = Math.sin(angle);
                for (int offset = 0; offset < frameSize; offset += length) {
                    double curReal = 1;
                    double curImag = 0;
                    int half = length / 2;
                    for (int i = 0; i < half; i++) {
                        int even = offset + i;
                        int odd = even + half;
                        double prodReal = curReal * real[odd] - curImag * imag[odd];
                        double prodImag = curReal * imag[odd] + curImag * real[odd];
                        real[odd] = real[even] - prodReal;
                        imag[odd] = imag[even] - prodImag;
                        real[even] += prodReal;
                        imag[even] += prodImag;
                        double nextReal = curReal * stepReal - curImag * stepImag;
                        curImag = curReal * stepImag + curImag * stepReal;
                        curReal = nextReal;
                    }
                }
            }
            double[] bands = new double[32];
            for (int band = 0; band < 32; band++) {
                int low = 6 + band * 7;
                double sum = 0;
                for (int bin = low; bin < low + 7; bin++) {
                    sum += real[bin] * real[bin] + imag[bin] * imag[bin];
                }
                bands[band] = sum / 7.0;
            }
            if (energy < 0.000001) {
                hashes[frame] = 0;
                continue;
            }
            double max = 0;
            for (double band : bands) {
                max = Math.max(max, band);
            }
            for (int band = 0; band < 32; band++) {
                bands[band] = Math.max(bands[band], max * 0.0001);
            }
            int hash = 0;
            for (int band = 0; band < 32; band++) {
                if (bands[band] > bands[(band + 11) % 32]) {
                    hash |= 1 << band;
                }
            }
            hashes[frame] = hash;
        }
        return hashes;
    }

    private static int referenceFrameDistance(int first, int second) {
        int minority = Math.min(Math.min(Integer.bitCount(first), Integer.bitCount(second)),
                Math.min(Integer.bitCount(~first), Integer.bitCount(~second)));
        return minority == 0 ? 32 : Math.min(32, Integer.bitCount(first ^ second) * 16 / minority);
    }

    @Test
    public void sampleWithSilentPaddingStillRecognizesItsAudibleContent() {
        float[] reference = new float[8_000 * 4];
        float[] audible = audio(8_000, 2, 17);
        System.arraycopy(audible, 0, reference, 8_000, audible.length);
        assertTrue(SkipFingerprint.isUsable(reference));
        assertTrue(SkipFingerprint.isUsable(SkipFingerprint.fromPcm(reference, 8_000)));
        float[] episode = new float[8_000 * 10];
        System.arraycopy(reference, 0, episode, 8_000 * 3, reference.length);
        List<SkipFingerprint.Match> matches = SkipFingerprint.findMatches(
                SkipFingerprint.fromPcm(reference, 8_000), SkipFingerprint.fromPcm(episode, 8_000), 0, 0.82f);
        assertEquals(1, matches.size());
        assertEquals(3_000, matches.get(0).startMs, 32);
    }

    @Test
    public void recognizesLongRepeatingJingleAtUnalignedPhaseWithoutBarSuppression() {
        int motifMs = 4_016;
        float[] motif = steppedAudio(8_000, motifMs, 32, 37);
        float[] ending = steppedAudio(8_000, 1_500, 32, 91);
        float[] jingle = new float[8_000 * 16];
        int filled = 0;
        while (filled < jingle.length - ending.length) {
            int copy = Math.min(motif.length, jingle.length - ending.length - filled);
            System.arraycopy(motif, 0, jingle, filled, copy);
            filled += copy;
        }
        System.arraycopy(ending, 0, jingle, jingle.length - ending.length, ending.length);

        float[] episode = steppedAudio(8_000, 32_000, 32, 53);
        int trueStartMs = 4_016;
        System.arraycopy(jingle, 0, episode, trueStartMs * 8, jingle.length);

        AudioFingerprint sample = SkipFingerprint.fromPcm(jingle, 8_000);
        AudioFingerprint target = SkipFingerprint.fromPcm(episode, 8_000);

        List<SkipFingerprint.Match> coarseOnly = SkipFingerprint.findMatches(sample, target, 0, 0.72f);
        assertFalse(coarseOnly.isEmpty());
        for (SkipFingerprint.Match coarseMatch : coarseOnly) {
            assertTrue("Expected in-phase shifted bar to suppress unaligned true start on coarse grid, got start="
                            + coarseMatch.startMs + " score=" + coarseMatch.score,
                    Math.abs(coarseMatch.startMs - trueStartMs) > 1_000);
        }

        List<SkipFingerprint.Match> refined = SkipFingerprint.findMatchesRefined(
                sample, target, episode, 0, 0.82f);
        assertEquals(1, refined.size());
        assertEquals(trueStartMs, refined.get(0).startMs, 2);
        assertTrue("Expected refined score >= 0.99, got " + refined.get(0).score,
                refined.get(0).score >= 0.99f);
    }

    @Test
    public void refinesOffByOneHopAndSubFourMillisecondPeaksAccurately() {
        float[] jingle = steppedAudio(8_000, 600, 40, 23);
        AudioFingerprint sample = SkipFingerprint.fromPcm(jingle, 8_000);
        for (int phaseMs = 0; phaseMs < SkipFingerprint.HOP_MS; phaseMs++) {
            float[] episode = steppedAudio(8_000, 4_000, 40, 71);
            int startMs = 1_500 + phaseMs;
            System.arraycopy(jingle, 0, episode, startMs * 8, jingle.length);
            AudioFingerprint target = SkipFingerprint.fromPcm(episode, 8_000);
            List<SkipFingerprint.Match> matches = SkipFingerprint.findMatchesRefined(
                    sample, target, episode, 0, 0.82f);
            assertEquals("phase=" + phaseMs, 1, matches.size());
            assertTrue("phase=" + phaseMs + " score=" + matches.get(0).score,
                    matches.get(0).score >= 0.99f);
            assertEquals("phase=" + phaseMs, startMs, matches.get(0).startMs, 1);
        }

        int blockSamples = 256 * 8;
        int blocks = 8;
        float[] asymmetric = new float[blockSamples * blocks];
        for (int block = 0; block < blocks; block++) {
            float[] soft = steppedAudio(8_000, 96, 1, 100 + block * 2L);
            float[] loud = steppedAudio(8_000, 32, 1, 101 + block * 2L);
            int base = block * blockSamples;
            for (int index = 0; index < soft.length; index++) {
                asymmetric[base + 64 * 8 + index] = soft[index] * 0.05f;
            }
            for (int index = 0; index < loud.length; index++) {
                asymmetric[base + 160 * 8 + index] = loud[index] * 1.5f;
            }
        }

        float[] episode = new float[8_000 * 6];
        int trueStartMs = 2_006;
        System.arraycopy(asymmetric, 0, episode, trueStartMs * 8, asymmetric.length);
        AudioFingerprint asymmetricSample = SkipFingerprint.fromPcm(asymmetric, 8_000);
        AudioFingerprint asymmetricTarget = SkipFingerprint.fromPcm(episode, 8_000);
        SkipFingerprint.Match bestCoarse = SkipFingerprint.findBestMatch(asymmetricSample, asymmetricTarget, 0);
        assertNotNull(bestCoarse);
        assertTrue("Expected off-by-one-hop coarse peak (>16ms away), got start="
                        + bestCoarse.startMs + " delta=" + Math.abs(bestCoarse.startMs - trueStartMs),
                Math.abs(bestCoarse.startMs - trueStartMs) > 16);

        List<SkipFingerprint.Match> refined = SkipFingerprint.findMatchesRefined(
                asymmetricSample, asymmetricTarget, episode, 0, 0.82f);
        assertEquals(1, refined.size());
        assertEquals(trueStartMs, refined.get(0).startMs, 1);
        assertTrue("Expected refined score >= 0.99, got " + refined.get(0).score,
                refined.get(0).score >= 0.99f);
    }

    private static float[] steppedAudio(int rate, int durationMs, int segmentsPerSecond, long seed) {
        int length = (int) ((long) rate * durationMs / 1_000);
        float[] result = new float[length];
        Random random = new Random(seed);
        int segmentCount = Math.max(1, (int) Math.ceil(durationMs * segmentsPerSecond / 1_000.0)) + 1;
        double[][] amplitudes = new double[segmentCount][32];
        double[] phases = new double[32];
        for (int band = 0; band < 32; band++) {
            phases[band] = random.nextDouble() * 2 * Math.PI;
        }
        for (double[] segment : amplitudes) {
            for (int band = 0; band < 32; band++) {
                segment[band] = Math.pow(10, -2 * random.nextDouble());
            }
        }
        for (int index = 0; index < result.length; index++) {
            double time = index / (double) rate;
            int segment = Math.min(segmentCount - 1, (int) (time * segmentsPerSecond));
            double value = 0;
            for (int band = 0; band < 32; band++) {
                value += amplitudes[segment][band]
                        * Math.sin(2 * Math.PI * (140 + band * 109.375) * time + phases[band]);
            }
            result[index] = (float) (value / 12);
        }
        return result;
    }

    private static float[] audio(int rate, int seconds, long seed) {
        float[] result = new float[rate * seconds];
        Random random = new Random(seed);
        double[][] amplitudes = new double[seconds * 4 + 1][32];
        double[] phases = new double[32];
        for (int band = 0; band < 32; band++) {
            phases[band] = random.nextDouble() * 2 * Math.PI;
        }
        for (double[] segment : amplitudes) {
            for (int band = 0; band < 32; band++) {
                segment[band] = Math.pow(10, -2 * random.nextDouble());
            }
        }
        for (int index = 0; index < result.length; index++) {
            double time = index / (double) rate;
            int segment = (int) (time * 4);
            double blend = time * 4 - segment;
            double value = 0;
            for (int band = 0; band < 32; band++) {
                double amplitude = amplitudes[segment][band] * (1 - blend)
                        + amplitudes[segment + 1][band] * blend;
                value += amplitude * Math.sin(2 * Math.PI * (140 + band * 109.375) * time + phases[band]);
            }
            result[index] = (float) (value / 12);
        }
        return result;
    }
}
