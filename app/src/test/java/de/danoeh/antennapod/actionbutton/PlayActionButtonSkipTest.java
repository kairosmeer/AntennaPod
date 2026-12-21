package de.danoeh.antennapod.actionbutton;

import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.playback.base.SkipAnalysisScheduler;
import de.danoeh.antennapod.storage.database.PodDBAdapter;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Date;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class PlayActionButtonSkipTest {
    private Context context;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        UserPreferences.init(context);
        PodDBAdapter.init(context);
        PodDBAdapter.deleteDatabase();
    }

    @After
    public void tearDown() {
        SkipAnalysisScheduler.setImpl(null);
        PodDBAdapter.tearDownTests();
    }

    @Test
    public void missingDownloadedFileDispatchesSkipAnalysisRemovalOffMainThread() throws Exception {
        Feed feed = new Feed("https://example.com/feed.xml", null, "Test Feed");
        feed.setId(11L);
        FeedItem item = new FeedItem(22L, "Missing Episode", "guid-missing", "https://example.com/ep",
                new Date(), FeedItem.UNPLAYED, feed);
        FeedMedia media = new FeedMedia(item, "https://example.com/ep.mp3", 1024, "audio/mpeg");
        media.setId(33L);
        media.setDownloaded(true, System.currentTimeMillis());
        media.setLocalFileUrl("/nonexistent/path/missing-episode.mp3");
        item.setMedia(media);

        Thread callingThread = Thread.currentThread();
        CountDownLatch removeCalled = new CountDownLatch(1);
        CountDownLatch releaseRemove = new CountDownLatch(1);
        AtomicReference<Thread> removeThread = new AtomicReference<>();
        AtomicReference<Long> removedMediaId = new AtomicReference<>();
        AtomicReference<String> removedFeedId = new AtomicReference<>();
        AtomicReference<String> removedEpisodeId = new AtomicReference<>();

        SkipAnalysisScheduler.setImpl(new SkipAnalysisScheduler() {
            @Override
            public void enqueue(Context ctx, long mediaId) {
            }

            @Override
            public void remove(Context ctx, long mediaId, String feedId, String episodeId) {
                removeThread.set(Thread.currentThread());
                removedMediaId.set(mediaId);
                removedFeedId.set(feedId);
                removedEpisodeId.set(episodeId);
                removeCalled.countDown();
                try {
                    releaseRemove.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        });

        try {
            new PlayActionButton(item).onClick(context);
            assertFalse(media.isDownloaded());
            assertTrue(removeCalled.await(5, TimeUnit.SECONDS));
            assertNotSame(callingThread, removeThread.get());
            assertEquals(Long.valueOf(33L), removedMediaId.get());
            assertEquals("11", removedFeedId.get());
            assertEquals("22", removedEpisodeId.get());
        } finally {
            releaseRemove.countDown();
        }
    }
}
