package de.danoeh.antennapod.ui.screen.playback.audio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.view.ContextThemeWrapper;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.View;
import androidx.appcompat.widget.PopupMenu;
import androidx.test.core.app.ApplicationProvider;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.playback.service.skip.SkipAnalysisSnapshot;
import de.danoeh.antennapod.playback.service.skip.SkipAnalysisStatus;
import de.danoeh.antennapod.playback.service.skip.SkipCoverage;
import de.danoeh.antennapod.playback.service.skip.SkipOccurrence;
import de.danoeh.antennapod.playback.service.skip.SkipRule;
import de.danoeh.antennapod.playback.service.skip.SkipStreamingSource;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(shadows = AudioPlayerFragmentSkipTest.StreamingSourceShadow.class)
public class AudioPlayerFragmentSkipTest {
    @Before
    public void setUp() {
        StreamingSourceShadow.availableUri = null;
    }

    @Test
    public void resolveSkipDurationGuardsZeroAndNegativeDurations() {
        FeedMedia media = new FeedMedia(null, "https://example.com/a.mp3", 0, "audio/mpeg");
        media.setDuration(0);
        assertEquals(0, AudioPlayerFragment.resolveSkipDuration(null, media));

        media.setDuration(-10);
        assertEquals(0, AudioPlayerFragment.resolveSkipDuration(null, media));

        media.setDuration(120_000);
        assertEquals(120_000, AudioPlayerFragment.resolveSkipDuration(null, media));
        assertEquals(0, AudioPlayerFragment.resolveSkipDuration(null, null));
    }

    @Test
    public void overflowMenuVisibilityFollowsFeedPresenceAndSubscriptionState() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_AntennaPod_Light);
        Menu menu = new PopupMenu(context, new View(context)).getMenu();
        new MenuInflater(context).inflate(R.menu.mediaplayer, menu);

        Feed subscribedFeed = new Feed("https://example.com/feed1.xml", null, "Test Podcast");
        subscribedFeed.setId(1L);
        subscribedFeed.setState(Feed.STATE_SUBSCRIBED);
        FeedItem subscribedItem = new FeedItem();
        subscribedItem.setFeed(subscribedFeed);
        FeedMedia subscribedMedia = new FeedMedia(subscribedItem, "https://example.com/a.mp3", 0, "audio/mpeg");

        AudioPlayerFragment.updatePlayerSkipAndSettingsMenu(menu, subscribedMedia);
        assertTrue(menu.findItem(R.id.player_audio_skip_rules).isVisible());
        assertTrue(menu.findItem(R.id.player_podcast_settings).isVisible());

        Feed unsubscribedFeed = new Feed("https://example.com/feed2.xml", null, "Preview Podcast");
        unsubscribedFeed.setId(2L);
        unsubscribedFeed.setState(Feed.STATE_NOT_SUBSCRIBED);
        FeedItem unsubscribedItem = new FeedItem();
        unsubscribedItem.setFeed(unsubscribedFeed);
        FeedMedia unsubscribedMedia = new FeedMedia(unsubscribedItem, "https://example.com/b.mp3", 0, "audio/mpeg");

        AudioPlayerFragment.updatePlayerSkipAndSettingsMenu(menu, unsubscribedMedia);
        assertTrue(menu.findItem(R.id.player_audio_skip_rules).isVisible());
        assertFalse(menu.findItem(R.id.player_podcast_settings).isVisible());

        FeedMedia orphanMedia = new FeedMedia(null, "https://example.com/c.mp3", 0, "audio/mpeg");
        AudioPlayerFragment.updatePlayerSkipAndSettingsMenu(menu, orphanMedia);
        assertFalse(menu.findItem(R.id.player_audio_skip_rules).isVisible());
        assertFalse(menu.findItem(R.id.player_podcast_settings).isVisible());

        AudioPlayerFragment.updatePlayerSkipAndSettingsMenu(menu, null);
        assertFalse(menu.findItem(R.id.player_audio_skip_rules).isVisible());
        assertFalse(menu.findItem(R.id.player_podcast_settings).isVisible());
    }

    @Test
    public void skipSubscriptionStaysAttachedUnlessMediaSourceChanges() {
        FeedMedia localMedia = new FeedMedia(null, "https://example.com/a.mp3", 0, "audio/mpeg");
        localMedia.setDownloaded(true, 1_000L);
        localMedia.setLocalFileUrl("/storage/emulated/0/ep.mp3");
        Uri localUri = Uri.parse("/storage/emulated/0/ep.mp3");
        Uri streamUri = Uri.parse("skip-cache://stream-1");

        assertFalse(AudioPlayerFragment.shouldResubscribeSkipAnalysisSource(localMedia, localUri));
        assertTrue(AudioPlayerFragment.shouldResubscribeSkipAnalysisSource(localMedia, streamUri));
        assertTrue(AudioPlayerFragment.shouldResubscribeSkipAnalysisSource(localMedia, null));

        FeedMedia streamingMedia = new FeedMedia(null, "https://example.com/b.mp3", 0, "audio/mpeg");
        StreamingSourceShadow.availableUri = streamUri;
        assertFalse(AudioPlayerFragment.shouldResubscribeSkipAnalysisSource(streamingMedia, streamUri));
        StreamingSourceShadow.availableUri = null;
        assertTrue(AudioPlayerFragment.shouldResubscribeSkipAnalysisSource(streamingMedia, streamUri));
        assertTrue(AudioPlayerFragment.shouldResubscribeSkipAnalysisSource(streamingMedia, localUri));
    }

    @Test
    public void chapterSeekBarDescribesAndDrawsMultiRangeCoverage() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_AntennaPod_Light);
        ChapterSeekBar seekBar = new ChapterSeekBar(context);
        seekBar.setMax(500);
        seekBar.layout(0, 0, 500, 48);

        SkipAnalysisSnapshot singleRange = new SkipAnalysisSnapshot("1", "2", SkipAnalysisStatus.ANALYZING, 1,
                "id", 120_000, Collections.singletonList(new SkipCoverage(0, 30_000)),
                Collections.emptyList(), null, 1);
        seekBar.setSkipAnalysis(singleRange);
        assertEquals(context.getString(R.string.audio_skip_playback_coverage_accessibility, "00:00:00", "00:00:30"),
                seekBar.getContentDescription().toString());

        SkipAnalysisSnapshot multiRange = new SkipAnalysisSnapshot("1", "2", SkipAnalysisStatus.ANALYZING, 1,
                "id", 120_000, Arrays.asList(new SkipCoverage(0, 30_000), new SkipCoverage(60_000, 90_000)),
                Collections.emptyList(), null, 1);
        seekBar.setSkipAnalysis(multiRange);
        assertEquals(context.getString(R.string.audio_skip_playback_coverage_multi_accessibility, 50, 2),
                seekBar.getContentDescription().toString());

        Canvas canvas = new Canvas(Bitmap.createBitmap(500, 48, Bitmap.Config.ARGB_8888));
        seekBar.draw(canvas);
    }

    @Test
    public void offlineRelativeSeekAdjustsAroundSkipZonesForMatchingSnapshot() {
        Feed feed = new Feed("https://example.com/feed.xml", null, "Test Podcast");
        feed.setId(3L);
        FeedItem item = new FeedItem();
        item.setId(44L);
        item.setFeed(feed);
        FeedMedia media = new FeedMedia(item, "https://example.com/ep.mp3", 0, "audio/mpeg");
        media.setDuration(300_000);

        SkipAnalysisSnapshot matching = new SkipAnalysisSnapshot("3", "44", SkipAnalysisStatus.READY, 1,
                "local", 300_000, Collections.singletonList(new SkipCoverage(0, 300_000)),
                Arrays.asList(
                        new SkipOccurrence("ad", 60_000, 120_000, 1),
                        new SkipOccurrence("outro", 240_000, 300_000, 1, SkipRule.Type.FINISH)),
                null, 1);

        media.setPosition(55_000);
        assertEquals(120_000, AudioPlayerFragment.resolveOfflineRelativeSeekPosition(media, matching, 10_000));

        media.setPosition(125_000);
        assertEquals(50_000, AudioPlayerFragment.resolveOfflineRelativeSeekPosition(media, matching, -10_000));

        media.setPosition(235_000);
        assertEquals(300_000, AudioPlayerFragment.resolveOfflineRelativeSeekPosition(media, matching, 10_000));

        SkipAnalysisSnapshot otherEpisode = new SkipAnalysisSnapshot("3", "99", SkipAnalysisStatus.READY, 1,
                "local", 300_000, Collections.singletonList(new SkipCoverage(0, 300_000)),
                Collections.singletonList(new SkipOccurrence("ad", 60_000, 120_000, 1)),
                null, 1);
        media.setPosition(55_000);
        assertEquals(65_000, AudioPlayerFragment.resolveOfflineRelativeSeekPosition(media, otherEpisode, 10_000));
    }

    @Test
    public void offlineRelativeSeekFinishWithUnknownMediaDurationDoesNotRewindToZero() {
        Feed feed = new Feed("https://example.com/feed.xml", null, "Test Podcast");
        feed.setId(3L);
        FeedItem item = new FeedItem();
        item.setId(44L);
        item.setFeed(feed);
        FeedMedia media = new FeedMedia(item, "https://example.com/ep.mp3", 0, "audio/mpeg");
        media.setDuration(0);

        SkipAnalysisSnapshot snapshotWithDuration = new SkipAnalysisSnapshot("3", "44", SkipAnalysisStatus.READY, 1,
                "local", 300_000, Collections.singletonList(new SkipCoverage(0, 300_000)),
                Collections.singletonList(new SkipOccurrence("outro", 240_000, 300_000, 1, SkipRule.Type.FINISH)),
                null, 1);
        media.setPosition(235_000);
        assertEquals(300_000, AudioPlayerFragment.resolveOfflineRelativeSeekPosition(
                media, snapshotWithDuration, 10_000));

        SkipAnalysisSnapshot snapshotWithoutDuration = new SkipAnalysisSnapshot("3", "44", SkipAnalysisStatus.READY, 1,
                "local", 0, Collections.emptyList(),
                Collections.singletonList(new SkipOccurrence("outro", 240_000, 260_000, 1, SkipRule.Type.FINISH)),
                null, 1);
        media.setPosition(235_000);
        assertEquals(260_000, AudioPlayerFragment.resolveOfflineRelativeSeekPosition(
                media, snapshotWithoutDuration, 10_000));

        media.setPosition(270_000);
        assertEquals(270_000, AudioPlayerFragment.resolveOfflineRelativeSeekPosition(
                media, snapshotWithoutDuration, 10_000));
    }

    @Implements(SkipStreamingSource.class)
    public static class StreamingSourceShadow {
        private static volatile Uri availableUri;

        @Implementation
        protected static boolean isAvailable(Uri uri) {
            return uri != null && uri.equals(availableUri);
        }
    }
}
