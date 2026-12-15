package de.danoeh.antennapod.playback.service.skip;

import android.content.Context;
import android.net.Uri;
import androidx.test.core.app.ApplicationProvider;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(shadows = SkipWaveformExtractionTest.WaveformDecoderShadow.class)
public class SkipWaveformExtractionTest {
    private SkipManager manager;

    @Before
    public void setUp() {
        manager = SkipManager.getInstance(ApplicationProvider.getApplicationContext());
        WaveformDecoderShadow.reset();
    }

    @Test
    public void extractWaveformSupportsWideNinetySecondWindowAndRejectsInvalidBounds() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<SkipWaveform> received = new AtomicReference<>();
        manager.extractWaveform(Uri.parse("file:///episode.mp3"), 0, 90_000, 300,
                new SkipWaveformCallback() {
                    @Override
                    public void onSuccess(SkipWaveform waveform) {
                        received.set(waveform);
                        done.countDown();
                    }

                    @Override
                    public void onError(Throwable error) {
                        done.countDown();
                    }
                });
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertNotNull(received.get());
        assertEquals(0, received.get().startMs);
        assertEquals(90_000, received.get().endMs);
        assertEquals(300, received.get().maximum.length);

        assertThrows(IllegalArgumentException.class, () -> manager.extractWaveform(
                Uri.parse("file:///episode.mp3"), 0, 90_001, 300, noopCallback()));
        assertThrows(IllegalArgumentException.class, () -> manager.extractWaveform(
                Uri.parse("file:///episode.mp3"), 0, 50, 300, noopCallback()));
    }

    @Test
    public void extractWaveformEmitsProgressiveUpdatesBeforeSuccess() throws Exception {
        WaveformDecoderShadow.emitProgress = true;
        List<SkipWaveform> progressEvents = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<SkipWaveform> finalWaveform = new AtomicReference<>();

        manager.extractWaveform(Uri.parse("skip-cache://progressive"), 10_000, 30_000, 20_000, 200,
                new SkipWaveformCallback() {
                    @Override
                    public void onProgress(SkipWaveform waveform) {
                        progressEvents.add(waveform);
                    }

                    @Override
                    public void onSuccess(SkipWaveform waveform) {
                        finalWaveform.set(waveform);
                        done.countDown();
                    }

                    @Override
                    public void onError(Throwable error) {
                        done.countDown();
                    }
                });

        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals(1, progressEvents.size());
        assertEquals(10_000, progressEvents.get(0).startMs);
        assertEquals(20_000, progressEvents.get(0).endMs);
        assertNotNull(finalWaveform.get());
        assertEquals(10_000, finalWaveform.get().startMs);
        assertEquals(30_000, finalWaveform.get().endMs);
        assertTrue(WaveformDecoderShadow.lastFetchMissing);
    }

    @Test
    public void streamingWaveformFallsBackToCachedFocusRangeWhenRangeFetchFails() throws Exception {
        WaveformDecoderShadow.failPrimaryRange = true;
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<SkipWaveform> received = new AtomicReference<>();

        manager.extractWaveform(Uri.parse("skip-cache://no-range"), 10_000, 30_000, 20_000, 200,
                new SkipWaveformCallback() {
                    @Override
                    public void onSuccess(SkipWaveform waveform) {
                        received.set(waveform);
                        done.countDown();
                    }

                    @Override
                    public void onError(Throwable error) {
                        done.countDown();
                    }
                });

        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertNotNull(received.get());
        assertEquals(20_000, received.get().startMs);
        assertEquals(30_000, received.get().endMs);
        assertEquals(100, received.get().maximum.length);
        assertEquals(2, WaveformDecoderShadow.waveformCalls.size());
        assertEquals("10000..30000:true", WaveformDecoderShadow.waveformCalls.get(0));
        assertEquals("20000..30000:false", WaveformDecoderShadow.waveformCalls.get(1));
    }

    @Test
    public void streamingWaveformReportsErrorWhenFallbackAlsoFails() throws Exception {
        WaveformDecoderShadow.failPrimaryRange = true;
        WaveformDecoderShadow.failFallback = true;
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> receivedError = new AtomicReference<>();

        manager.extractWaveform(Uri.parse("skip-cache://unavailable"), 10_000, 30_000, 20_000, 200,
                new SkipWaveformCallback() {
                    @Override
                    public void onSuccess(SkipWaveform waveform) {
                        done.countDown();
                    }

                    @Override
                    public void onError(Throwable error) {
                        receivedError.set(error);
                        done.countDown();
                    }
                });

        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertTrue(receivedError.get() instanceof SkipStreamingSource.UnavailableException);
    }

    @Test
    public void cancelledWaveformDoesNotDeliverCallbacks() throws Exception {
        WaveformDecoderShadow.blockStarted = new CountDownLatch(1);
        WaveformDecoderShadow.releaseBlock = new CountDownLatch(1);
        AtomicBoolean callbackInvoked = new AtomicBoolean();
        SkipTask task = manager.extractWaveform(Uri.parse("skip-cache://cancel"), 0, 20_000, 10_000, 100,
                new SkipWaveformCallback() {
                    @Override
                    public void onProgress(SkipWaveform waveform) {
                        callbackInvoked.set(true);
                    }

                    @Override
                    public void onSuccess(SkipWaveform waveform) {
                        callbackInvoked.set(true);
                    }

                    @Override
                    public void onError(Throwable error) {
                        callbackInvoked.set(true);
                    }
                });
        try {
            assertTrue(WaveformDecoderShadow.blockStarted.await(5, TimeUnit.SECONDS));
            task.cancel();
            WaveformDecoderShadow.releaseBlock.countDown();
            Thread.sleep(50);
            assertTrue(task.isCancelled());
            assertFalse(callbackInvoked.get());
        } finally {
            WaveformDecoderShadow.releaseBlock.countDown();
        }
    }

    @Test
    public void streamingExtractSampleRequestsFetchMissing() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<SkipSample> saved = new AtomicReference<>();
        manager.extractSample("feed", "episode", Uri.parse("skip-cache://sample"),
                SkipMarker.START, 10_000, 12_000, 0, 10_000,
                new SkipSampleCallback() {
                    @Override
                    public void onSuccess(SkipSample sample) {
                        saved.set(sample);
                        done.countDown();
                    }

                    @Override
                    public void onError(Throwable error) {
                        done.countDown();
                    }
                });
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertNotNull(saved.get());
        assertTrue(WaveformDecoderShadow.sampleFetchMissing);
    }

    @Test
    public void interruptedIoExceptionSuppressesWaveformAndSampleErrorCallbacks() throws Exception {
        WaveformDecoderShadow.throwInterruptedIo = true;
        AtomicBoolean waveformError = new AtomicBoolean();
        AtomicBoolean sampleError = new AtomicBoolean();

        SkipTask waveformTask = manager.extractWaveform(Uri.parse("skip-cache://interrupted-io"),
                0, 20_000, 10_000, 100, new SkipWaveformCallback() {
                    @Override
                    public void onSuccess(SkipWaveform waveform) {
                        waveformError.set(true);
                    }

                    @Override
                    public void onError(Throwable error) {
                        waveformError.set(true);
                    }
                });
        SkipTask sampleTask = manager.extractSample("feed", "episode",
                Uri.parse("skip-cache://interrupted-io-sample"),
                SkipMarker.START, 10_000, 12_000, 0, 10_000, new SkipSampleCallback() {
                    @Override
                    public void onSuccess(SkipSample sample) {
                        sampleError.set(true);
                    }

                    @Override
                    public void onError(Throwable error) {
                        sampleError.set(true);
                    }
                });

        long deadline = System.currentTimeMillis() + 5_000;
        while ((!waveformTask.isDone() || !sampleTask.isDone()) && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertTrue(waveformTask.isDone());
        assertTrue(sampleTask.isDone());
        assertFalse(waveformError.get());
        assertFalse(sampleError.get());
    }

    @Test
    public void interruptedIoExceptionDuringFallbackSuppressesWaveformErrorCallback() throws Exception {
        WaveformDecoderShadow.failPrimaryRange = true;
        WaveformDecoderShadow.throwFallbackInterruptedIo = true;
        AtomicBoolean callbackCalled = new AtomicBoolean();

        SkipTask waveformTask = manager.extractWaveform(Uri.parse("skip-cache://fallback-interrupted-io"),
                0, 20_000, 10_000, 100, new SkipWaveformCallback() {
                    @Override
                    public void onSuccess(SkipWaveform waveform) {
                        callbackCalled.set(true);
                    }

                    @Override
                    public void onError(Throwable error) {
                        callbackCalled.set(true);
                    }
                });

        long deadline = System.currentTimeMillis() + 5_000;
        while (!waveformTask.isDone() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertTrue(waveformTask.isDone());
        assertFalse(callbackCalled.get());
    }

    @Test
    public void extractSampleAcceptsTwoHundredFiftyMillisecondsAndRejectsShorter() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> manager.extractSample(
                "feed", "episode", Uri.parse("file:///jingle.mp3"),
                SkipMarker.START, 10_000, 10_249, 0, 10_000, new SkipSampleCallback() {
                    @Override
                    public void onSuccess(SkipSample sample) {
                    }

                    @Override
                    public void onError(Throwable error) {
                    }
                }));
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<SkipSample> saved = new AtomicReference<>();
        manager.extractSample("feed", "episode", Uri.parse("file:///jingle.mp3"),
                SkipMarker.START, 10_000, 10_250, 0, 10_000, new SkipSampleCallback() {
                    @Override
                    public void onSuccess(SkipSample sample) {
                        saved.set(sample);
                        done.countDown();
                    }

                    @Override
                    public void onError(Throwable error) {
                        done.countDown();
                    }
                });
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertNotNull(saved.get());
        assertEquals(250, saved.get().durationMs);
        assertEquals(6, saved.get().fingerprint.frameCount());
    }

    private static SkipWaveformCallback noopCallback() {
        return new SkipWaveformCallback() {
            @Override
            public void onSuccess(SkipWaveform waveform) {
            }

            @Override
            public void onError(Throwable error) {
            }
        };
    }

    @Implements(SkipAudioDecoder.class)
    public static class WaveformDecoderShadow {
        static volatile boolean emitProgress;
        static volatile boolean failPrimaryRange;
        static volatile boolean failFallback;
        static volatile boolean throwInterruptedIo;
        static volatile boolean throwFallbackInterruptedIo;
        static volatile boolean lastFetchMissing;
        static volatile boolean sampleFetchMissing;
        static volatile CountDownLatch blockStarted;
        static volatile CountDownLatch releaseBlock;
        static final List<String> waveformCalls = Collections.synchronizedList(new ArrayList<>());

        static void reset() {
            emitProgress = false;
            failPrimaryRange = false;
            failFallback = false;
            throwInterruptedIo = false;
            throwFallbackInterruptedIo = false;
            lastFetchMissing = false;
            sampleFetchMissing = false;
            blockStarted = null;
            releaseBlock = null;
            waveformCalls.clear();
        }

        @Implementation
        protected static SkipWaveform decodeWaveform(Context context, Uri uri, long startMs, long endMs,
                                                     int pointCount, boolean fetchMissing,
                                                     SkipAudioDecoder.WaveformProgressListener progressListener)
                throws IOException, InterruptedException {
            lastFetchMissing = fetchMissing;
            waveformCalls.add(startMs + ".." + endMs + ":" + fetchMissing);
            if (throwInterruptedIo) {
                throw new InterruptedIOException("cancelled");
            }
            if (blockStarted != null && releaseBlock != null) {
                blockStarted.countDown();
                releaseBlock.await(5, TimeUnit.SECONDS);
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException();
                }
            }
            if (fetchMissing && failPrimaryRange) {
                throw new SkipStreamingSource.UnavailableException("Range unsupported");
            }
            if (!fetchMissing && throwFallbackInterruptedIo) {
                throw new InterruptedIOException("fallback cancelled");
            }
            if (!fetchMissing && failFallback) {
                throw new SkipStreamingSource.CacheMissException("Not cached");
            }
            if (emitProgress && progressListener != null) {
                long mid = startMs + (endMs - startMs) / 2;
                int halfPoints = Math.max(1, pointCount / 2);
                progressListener.onProgress(new SkipWaveform(startMs, mid,
                        new float[halfPoints], new float[halfPoints]));
            }
            return new SkipWaveform(startMs, endMs, new float[pointCount], new float[pointCount]);
        }

        @Implementation
        protected static SkipAudioDecoder.DecodedAudio decode(Context context, Uri uri, long startMs,
                                                              long endMs, boolean fetchMissing)
                throws IOException {
            sampleFetchMissing = fetchMissing;
            if (throwInterruptedIo) {
                throw new InterruptedIOException("cancelled");
            }
            int count = (int) ((endMs - startMs) * SkipFingerprint.SAMPLE_RATE / 1_000);
            float[] samples = new float[count];
            Random random = new Random(42);
            for (int index = 0; index < samples.length; index++) {
                samples[index] = (random.nextFloat() - 0.5f) * 0.8f;
            }
            return new SkipAudioDecoder.DecodedAudio(startMs, samples, endMs - startMs, true, false);
        }
    }
}
