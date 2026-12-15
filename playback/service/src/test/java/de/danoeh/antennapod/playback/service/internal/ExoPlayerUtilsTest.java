package de.danoeh.antennapod.playback.service.internal;

import android.net.Uri;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSpec;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@OptIn(markerClass = UnstableApi.class)
@RunWith(RobolectricTestRunner.class)
public class ExoPlayerUtilsTest {
    @Test
    public void captureHttpSourceDoesNotReadErrorResponseBody() throws Exception {
        AtomicInteger openedBodies = new AtomicInteger();
        HttpURLConnection connection = new HttpURLConnection(new URL("https://example.com/audio")) {
            @Override
            public int getResponseCode() {
                return 500;
            }

            @Override
            public InputStream getInputStream() {
                openedBodies.incrementAndGet();
                throw new AssertionError();
            }

            @Override
            public InputStream getErrorStream() {
                openedBodies.incrementAndGet();
                throw new AssertionError();
            }

            @Override
            public void disconnect() {
            }

            @Override
            public boolean usingProxy() {
                return false;
            }

            @Override
            public void connect() {
            }
        };
        ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource source =
                new ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource(
                        null, url -> connection);
        try {
            try {
                source.open(new DataSpec(Uri.parse("https://example.com/audio")));
                fail("Expected HTTP failure");
            } catch (IOException expected) {
                assertEquals("HTTP response code: 500", expected.getMessage());
            } finally {
                source.close();
            }
        } finally {
            source.close();
        }
        assertEquals(0, openedBodies.get());
    }

    @Test
    public void captureHttpSourceDisconnectsAfterRuntimeCloseFailure() throws Exception {
        HttpURLConnection connection = mock(HttpURLConnection.class);
        InputStream input = mock(InputStream.class);
        IllegalStateException failure = new IllegalStateException("Unbalanced enter/exit");
        when(connection.getResponseCode()).thenReturn(200);
        when(connection.getInputStream()).thenReturn(input);
        doThrow(failure).when(input).close();
        ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource source =
                new ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource(null, url -> connection);
        source.open(new DataSpec(Uri.parse("https://example.com/audio")));

        try {
            source.close();
            fail("Expected close failure");
        } catch (IOException expected) {
            assertSame(failure, expected.getCause());
        }
        source.close();
        verify(input).close();
        verify(connection).disconnect();
    }

    @Test
    public void captureHttpSourceWrapsRuntimeDisconnectFailure() throws Exception {
        HttpURLConnection connection = mock(HttpURLConnection.class);
        InputStream input = mock(InputStream.class);
        IllegalStateException failure = new IllegalStateException("Unbalanced enter/exit");
        when(connection.getResponseCode()).thenReturn(200);
        when(connection.getInputStream()).thenReturn(input);
        doThrow(failure).when(connection).disconnect();
        ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource source =
                new ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource(null, url -> connection);
        source.open(new DataSpec(Uri.parse("https://example.com/audio")));

        try {
            source.close();
            fail("Expected disconnect failure");
        } catch (IOException expected) {
            assertSame(failure, expected.getCause());
        }
        source.close();
        verify(input).close();
        verify(connection).disconnect();
    }

    @Test
    public void captureHttpSourceFollowsCrossProtocolRedirectWithHeaders() throws Exception {
        Map<String, String> finalHeaders = new HashMap<>();
        AtomicInteger disconnectedRedirects = new AtomicInteger();
        ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource source =
                new ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource("Basic secret", url -> {
                    if ("http".equals(url.getProtocol())) {
                        return new StubHttpURLConnection(url, 302, "https://example.com/final.mp3", null,
                                new HashMap<>(), disconnectedRedirects);
                    }
                    return new StubHttpURLConnection(url, 206, null, new ByteArrayInputStream(new byte[] {7, 8}),
                            finalHeaders, new AtomicInteger());
                });
        try {
            DataSpec spec = new DataSpec.Builder()
                    .setUri(Uri.parse("http://example.com/start.mp3"))
                    .setPosition(100)
                    .setLength(2)
                    .build();
            assertEquals(2, source.open(spec));
            assertEquals(Uri.parse("https://example.com/final.mp3"), source.getUri());
            assertEquals("bytes=100-101", finalHeaders.get("Range"));
            assertEquals("Basic secret", finalHeaders.get("Authorization"));
            assertTrue(finalHeaders.containsKey("User-Agent"));
            assertEquals(1, disconnectedRedirects.get());
            byte[] buf = new byte[2];
            assertEquals(2, source.read(buf, 0, 2));
            assertEquals(7, buf[0]);
            assertEquals(8, buf[1]);
        } finally {
            source.close();
        }
    }

    @Test
    public void captureHttpSourceStripsAuthOnCrossHostRedirectAndBoundsRedirectLoops() throws Exception {
        Map<String, String> cdnHeaders = new HashMap<>();
        ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource crossHost =
                new ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource("Basic secret", url -> {
                    if ("auth.example.com".equals(url.getHost())) {
                        return new StubHttpURLConnection(url, 302, "https://cdn.other.com/audio.mp3", null,
                                new HashMap<>(), new AtomicInteger());
                    }
                    return new StubHttpURLConnection(url, 206, null, new ByteArrayInputStream(new byte[] {1}),
                            cdnHeaders, new AtomicInteger());
                });
        try {
            crossHost.open(new DataSpec.Builder()
                    .setUri(Uri.parse("https://auth.example.com/audio.mp3"))
                    .setPosition(10)
                    .setLength(1)
                    .build());
            assertNull(cdnHeaders.get("Authorization"));
            assertEquals("bytes=10-10", cdnHeaders.get("Range"));
        } finally {
            crossHost.close();
        }

        ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource loop =
                new ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource(null, url ->
                        new StubHttpURLConnection(url, 302, "https://example.com/loop.mp3", null,
                                new HashMap<>(), new AtomicInteger()));
        try {
            loop.open(new DataSpec(Uri.parse("https://example.com/loop.mp3")));
            fail("Expected redirect limit error");
        } catch (IOException expected) {
            assertEquals("Too many redirects", expected.getMessage());
        } finally {
            loop.close();
        }
    }

    @Test
    public void captureHttpSourceConcurrentCloseDuringOpenAndReadDoesNotThrowNpe() throws Exception {
        CountDownLatch inConnect = new CountDownLatch(1);
        CountDownLatch releaseConnect = new CountDownLatch(1);
        HttpURLConnection blockingConnect = new StubHttpURLConnection(
                new URL("https://example.com/slow.mp3"), 200, null, new ByteArrayInputStream(new byte[] {1}),
                new HashMap<>(), new AtomicInteger()) {
            @Override
            public void connect() {
                inConnect.countDown();
                try {
                    releaseConnect.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException expected) {
                }
            }
        };
        ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource openSource =
                new ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource(null, url -> blockingConnect);
        AtomicReference<Throwable> openError = new AtomicReference<>();
        Thread opener = new Thread(() -> {
            try {
                openSource.open(new DataSpec(Uri.parse("https://example.com/slow.mp3")));
            } catch (Throwable error) {
                openError.set(error);
            }
        });
        opener.start();
        assertTrue(inConnect.await(2, TimeUnit.SECONDS));
        openSource.close();
        releaseConnect.countDown();
        opener.join(2_000);
        assertTrue(openError.get() instanceof InterruptedIOException);

        CountDownLatch inRead = new CountDownLatch(1);
        CountDownLatch releaseRead = new CountDownLatch(1);
        InputStream blockingInput = new InputStream() {
            @Override
            public int read() throws IOException {
                inRead.countDown();
                try {
                    releaseRead.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException expected) {
                }
                throw new IOException("closed");
            }

            @Override
            public void close() {
                releaseRead.countDown();
            }
        };
        ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource readSource =
                new ExoPlayerUtils.ApMediaSourceFactory.CaptureHttpDataSource(null, url ->
                        new StubHttpURLConnection(url, 200, null, blockingInput,
                                new HashMap<>(), new AtomicInteger()));
        readSource.open(new DataSpec(Uri.parse("https://example.com/read.mp3")));
        AtomicReference<Throwable> readError = new AtomicReference<>();
        Thread reader = new Thread(() -> {
            try {
                readSource.read(new byte[4], 0, 4);
            } catch (Throwable error) {
                readError.set(error);
            }
        });
        reader.start();
        assertTrue(inRead.await(2, TimeUnit.SECONDS));
        readSource.close();
        reader.join(2_000);
        assertTrue(readError.get() instanceof IOException);
    }

    private static class StubHttpURLConnection extends HttpURLConnection {
        private final int status;
        private final String location;
        private final InputStream stream;
        private final Map<String, String> headers;
        private final AtomicInteger disconnects;

        StubHttpURLConnection(URL url, int status, String location, InputStream stream,
                              Map<String, String> headers, AtomicInteger disconnects) {
            super(url);
            this.status = status;
            this.location = location;
            this.stream = stream;
            this.headers = headers;
            this.disconnects = disconnects;
        }

        @Override
        public void setRequestProperty(String key, String value) {
            headers.put(key, value);
        }

        @Override
        public int getResponseCode() {
            return status;
        }

        @Override
        public String getHeaderField(String name) {
            return "Location".equalsIgnoreCase(name) ? location : null;
        }

        @Override
        public InputStream getInputStream() {
            return stream;
        }

        @Override
        public void disconnect() {
            disconnects.incrementAndGet();
        }

        @Override
        public boolean usingProxy() {
            return false;
        }

        @Override
        public void connect() {
        }
    }
}
