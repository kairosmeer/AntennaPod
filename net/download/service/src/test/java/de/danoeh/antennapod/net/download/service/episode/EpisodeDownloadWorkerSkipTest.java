package de.danoeh.antennapod.net.download.service.episode;

import android.content.Context;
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
import org.robolectric.RuntimeEnvironment;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class EpisodeDownloadWorkerSkipTest {
    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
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
    public void enqueueSkipAnalysisSchedulesOnlyWhenFeedHasEnabledRulesAndResolvesDetachedMedia() {
        Feed feed = new Feed("https://example.com/feed.xml", null, "Test Feed");
        FeedItem item = new FeedItem(0, "Episode", "ep-1", "https://example.com/ep1",
                new Date(), FeedItem.UNPLAYED, feed);
        FeedMedia media = new FeedMedia(item, "https://example.com/ep1.mp3", 1024, "audio/mpeg");
        item.setMedia(media);
        feed.setItems(new ArrayList<>(Collections.singletonList(item)));
        PodDBAdapter adapter = PodDBAdapter.getInstance();
        adapter.open();
        adapter.setCompleteFeed(feed);
        adapter.close();

        AtomicBoolean hasRules = new AtomicBoolean(false);
        List<Long> enqueuedMediaIds = new ArrayList<>();
        SkipAnalysisScheduler.setImpl(new SkipAnalysisScheduler() {
            @Override
            public void enqueue(Context ctx, long mediaId) {
                enqueuedMediaIds.add(mediaId);
            }

            @Override
            public void remove(Context ctx, long mediaId, String feedId, String episodeId) {
            }

            @Override
            public boolean hasEnabledRules(Context ctx, String feedId) {
                return hasRules.get() && String.valueOf(feed.getId()).equals(feedId);
            }
        });

        EpisodeDownloadWorker.enqueueSkipAnalysis(context, media);
        assertTrue(enqueuedMediaIds.isEmpty());

        hasRules.set(true);
        EpisodeDownloadWorker.enqueueSkipAnalysis(context, media);
        assertEquals(Collections.singletonList(media.getId()), enqueuedMediaIds);

        FeedMedia detached = new FeedMedia(null, media.getDownloadUrl(), 1024, "audio/mpeg");
        detached.setId(media.getId());
        EpisodeDownloadWorker.enqueueSkipAnalysis(context, detached);
        assertEquals(2, enqueuedMediaIds.size());
        assertEquals(Long.valueOf(media.getId()), enqueuedMediaIds.get(1));
    }
}
