package de.danoeh.antennapod.ui.screen.playback.audio;

import android.content.Context;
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
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class AudioPlayerFragmentSkipTest {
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
}
