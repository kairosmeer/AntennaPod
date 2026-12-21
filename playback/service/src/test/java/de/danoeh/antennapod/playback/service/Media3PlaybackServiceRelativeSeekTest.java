package de.danoeh.antennapod.playback.service;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import androidx.annotation.OptIn;
import androidx.media3.common.DeviceInfo;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaSession;
import androidx.media3.session.SessionCommand;
import androidx.test.core.app.ApplicationProvider;
import de.danoeh.antennapod.event.playback.PlaybackPositionEvent;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.net.sync.serviceinterface.SynchronizationQueue;
import de.danoeh.antennapod.net.sync.serviceinterface.SynchronizationQueueStub;
import de.danoeh.antennapod.playback.service.skip.SkipManager;
import de.danoeh.antennapod.playback.service.skip.SkipOccurrence;
import de.danoeh.antennapod.playback.service.skip.SkipPlaybackDecision;
import de.danoeh.antennapod.playback.service.skip.SkipPriority;
import de.danoeh.antennapod.playback.service.skip.SkipRule;
import de.danoeh.antennapod.playback.service.skip.SkipStreamingSource;
import de.danoeh.antennapod.storage.database.PodDBAdapter;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import de.danoeh.antennapod.ui.appstartintent.MediaButtonStarter;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@RunWith(RobolectricTestRunner.class)
@Config(shadows = {Media3PlaybackServiceRelativeSeekTest.StreamingSourceShadow.class,
        Media3PlaybackServiceRelativeSeekTest.SkipManagerShadow.class})
@OptIn(markerClass = UnstableApi.class)
public class Media3PlaybackServiceRelativeSeekTest {
    private static final long DURATION_MS = 300_000L;
    private static final Uri LOCAL_URI = Uri.parse("file:///storage/emulated/0/episode.mp3");

    private Context context;
    private Media3PlaybackService service;
    private Player wrappedPlayer;
    private ForwardingPlayer forwardingPlayer;
    private AtomicLong positionMs;
    private FeedMedia media;
    private List<PlaybackPositionEvent> positionEvents;

    @Before
    public void setUp() throws Exception {
        context = ApplicationProvider.getApplicationContext();
        UserPreferences.init(context);
        PlaybackPreferences.init(context);
        PodDBAdapter.init(context);
        PodDBAdapter.deleteDatabase();
        SynchronizationQueue.setInstance(new SynchronizationQueueStub());
        UserPreferences.setFastForwardSecs(10);
        UserPreferences.setRewindSecs(10);
        StreamingSourceShadow.streamingSource = null;
        SkipManagerShadow.reset();

        positionMs = new AtomicLong(0);
        positionEvents = new ArrayList<>();
        EventBus.getDefault().register(this);

        service = Robolectric.buildService(Media3PlaybackService.class).get();
        wrappedPlayer = createMockPlayer(LOCAL_URI, true, DeviceInfo.PLAYBACK_TYPE_LOCAL);
        forwardingPlayer = service.createForwardingPlayer(wrappedPlayer);
        setField(service, "player", forwardingPlayer);

        media = createFeedMedia(42L, 7L, 99L, LOCAL_URI);
        setField(service, "currentPlayable", media);
        setField(service, "skipAnalysisSource", LOCAL_URI);
        setField(service, "skipFeedId", "7");
        setField(service, "skipEpisodeId", "99");
    }

    @After
    public void tearDown() {
        EventBus.getDefault().unregister(this);
        PodDBAdapter.deleteDatabase();
        StreamingSourceShadow.streamingSource = null;
    }

    @Subscribe
    public void onPlaybackPositionEvent(PlaybackPositionEvent event) {
        positionEvents.add(event);
    }

    @Test
    public void seekForwardLandingInSkipZoneJumpsToEnd() throws Exception {
        setOccurrences(Collections.singletonList(new SkipOccurrence("ad", 60_000, 120_000, 1)));
        positionMs.set(55_000);

        forwardingPlayer.seekForward();

        assertEquals(120_000, positionMs.get());
        verify(wrappedPlayer).seekTo(120_000);
        assertEquals(120_000, positionEvents.get(positionEvents.size() - 1).getPosition());
        assertEquals(120_000L, getField(service, "previousSkipPosition"));
        assertEquals(120_000L, SkipManagerShadow.lastStreamingPositionMs);
        assertEquals(Boolean.TRUE, SkipManagerShadow.lastStreamingReset);
        assertEquals(120_000L, SkipManagerShadow.lastReprioritizePositionMs);
    }

    @Test
    public void seekForwardLandingInFinishZoneFinishesEpisodeAndPauses() throws Exception {
        setOccurrences(Collections.singletonList(
                new SkipOccurrence("outro", 240_000, 300_000, 1, SkipRule.Type.FINISH)));
        positionMs.set(235_000);

        forwardingPlayer.seekForward();

        verify(wrappedPlayer, never()).seekTo(anyLong());
        verify(wrappedPlayer).pause();
        assertNull(getField(service, "currentPlayable"));
    }

    @Test
    public void seekBackLandingInSkipZoneJumpsBeforeStartAndSubsequentPlaybackStillSkips() throws Exception {
        List<SkipOccurrence> occurrences = Collections.singletonList(new SkipOccurrence("ad", 60_000, 120_000, 1));
        setOccurrences(occurrences);
        positionMs.set(125_000);

        forwardingPlayer.seekBack();

        assertEquals(50_000, positionMs.get());
        verify(wrappedPlayer).seekTo(50_000);
        assertEquals(50_000, positionEvents.get(positionEvents.size() - 1).getPosition());

        positionMs.set(60_100);
        invokeApplySkipDecision();

        assertEquals(120_000, positionMs.get());
        verify(wrappedPlayer).seekTo(120_000);
    }

    @Test
    public void seekBackClampingAtOpeningIntroZeroSuppressesImmediateBounce() throws Exception {
        List<SkipOccurrence> occurrences = Collections.singletonList(new SkipOccurrence("intro", 0, 15_000, 1));
        setOccurrences(occurrences);
        positionMs.set(20_000);

        forwardingPlayer.seekBack();

        assertEquals(0, positionMs.get());
        verify(wrappedPlayer).seekTo(0);

        positionMs.set(150);
        invokeApplySkipDecision();

        assertEquals(150, positionMs.get());
        verify(wrappedPlayer, never()).seekTo(15_000);
    }

    @Test
    public void directManualSeekToInsideSkipZoneRemainsUnadjustedAndSuppressed() throws Exception {
        setOccurrences(Collections.singletonList(new SkipOccurrence("ad", 60_000, 120_000, 1)));
        positionMs.set(50_000);

        forwardingPlayer.seekTo(75_000);

        assertEquals(75_000, positionMs.get());
        verify(wrappedPlayer).seekTo(75_000);

        positionMs.set(76_000);
        invokeApplySkipDecision();

        assertEquals(76_000, positionMs.get());
        verify(wrappedPlayer, never()).seekTo(120_000);
    }

    @Test
    public void mediaSessionCommandsAndMediaButtonsUseSkipZoneJumpLogic() throws Exception {
        setOccurrences(Arrays.asList(
                new SkipOccurrence("ad1", 60_000, 120_000, 1),
                new SkipOccurrence("ad2", 180_000, 210_000, 1)));
        MediaSession session = mock(MediaSession.class);
        MediaSession.ControllerInfo controller = mock(MediaSession.ControllerInfo.class);
        when(session.getPlayer()).thenReturn(forwardingPlayer);

        positionMs.set(55_000);
        service.sessionCallback.onCustomCommand(session, controller,
                new SessionCommand("fast_forward", Bundle.EMPTY), Bundle.EMPTY);
        assertEquals(120_000, positionMs.get());

        positionMs.set(125_000);
        service.sessionCallback.onCustomCommand(session, controller,
                new SessionCommand("rewind", Bundle.EMPTY), Bundle.EMPTY);
        assertEquals(50_000, positionMs.get());

        positionMs.set(175_000);
        service.sessionCallback.onMediaButtonEvent(session, controller,
                MediaButtonStarter.createIntent(context, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD));
        assertEquals(210_000, positionMs.get());

        positionMs.set(215_000);
        service.sessionCallback.onMediaButtonEvent(session, controller,
                MediaButtonStarter.createIntent(context, KeyEvent.KEYCODE_MEDIA_REWIND));
        assertEquals(170_000, positionMs.get());
    }

    @Test
    public void streamingSourceMatchesAndAppliesRelativeSkipJump() throws Exception {
        Uri streamPlaybackUri = Uri.parse("https://example.com/episode.mp3");
        Uri streamSourceUri = Uri.parse("skip-cache://stream-episode-42");
        StreamingSourceShadow.streamingSource = streamSourceUri;

        wrappedPlayer = createMockPlayer(streamPlaybackUri, true, DeviceInfo.PLAYBACK_TYPE_LOCAL);
        forwardingPlayer = service.createForwardingPlayer(wrappedPlayer);
        setField(service, "player", forwardingPlayer);
        setField(service, "skipAnalysisSource", streamSourceUri);
        setOccurrences(Collections.singletonList(new SkipOccurrence("ad", 60_000, 120_000, 1)));

        positionMs.set(125_000);
        forwardingPlayer.seekBack();

        assertEquals(50_000, positionMs.get());
        verify(wrappedPlayer).seekTo(50_000);
        assertEquals(50_000L, getField(service, "previousSkipPosition"));
        assertEquals(50_000L, SkipManagerShadow.lastStreamingPositionMs);
        assertEquals(Boolean.TRUE, SkipManagerShadow.lastStreamingReset);
        assertEquals(50_000L, SkipManagerShadow.lastReprioritizePositionMs);
    }

    @Test
    public void hardwareButtonRemapsUseSkipZoneJumpLogic() throws Exception {
        setOccurrences(Collections.singletonList(new SkipOccurrence("ad", 60_000, 120_000, 1)));

        positionMs.set(55_000);
        forwardingPlayer.seekToNext();
        assertEquals(120_000, positionMs.get());

        positionMs.set(125_000);
        forwardingPlayer.seekToPrevious();
        assertEquals(50_000, positionMs.get());
    }

    @Test
    public void remoteCastingDoesNotApplyLocalSkipZonesOnRelativeSeek() throws Exception {
        wrappedPlayer = createMockPlayer(LOCAL_URI, true, DeviceInfo.PLAYBACK_TYPE_REMOTE);
        forwardingPlayer = service.createForwardingPlayer(wrappedPlayer);
        setField(service, "player", forwardingPlayer);
        setOccurrences(Collections.singletonList(new SkipOccurrence("ad", 60_000, 120_000, 1)));

        positionMs.set(55_000);
        forwardingPlayer.seekForward();
        assertEquals(65_000, positionMs.get());

        positionMs.set(125_000);
        forwardingPlayer.seekBack();
        assertEquals(115_000, positionMs.get());
    }

    private Player createMockPlayer(Uri uri, boolean seekable, int playbackType) {
        Player mockPlayer = mock(Player.class);
        MediaItem mediaItem = new MediaItem.Builder().setMediaId("42").setUri(uri).build();
        DeviceInfo deviceInfo = new DeviceInfo.Builder(playbackType).build();
        when(mockPlayer.getCurrentMediaItem()).thenReturn(mediaItem);
        when(mockPlayer.getDuration()).thenReturn(DURATION_MS);
        when(mockPlayer.getBufferedPosition()).thenReturn(DURATION_MS);
        when(mockPlayer.isCurrentMediaItemSeekable()).thenReturn(seekable);
        when(mockPlayer.isPlaying()).thenReturn(true);
        when(mockPlayer.getPlaybackParameters()).thenReturn(PlaybackParameters.DEFAULT);
        when(mockPlayer.getDeviceInfo()).thenReturn(deviceInfo);
        when(mockPlayer.getCurrentPosition()).thenAnswer(invocation -> positionMs.get());
        doAnswer(invocation -> {
            positionMs.set(invocation.getArgument(0));
            return null;
        }).when(mockPlayer).seekTo(anyLong());
        return mockPlayer;
    }

    private FeedMedia createFeedMedia(long mediaId, long feedId, long itemId, Uri localUri) {
        Feed feed = new Feed("https://example.com/feed.xml", null, "Test Podcast");
        feed.setId(feedId);
        FeedItem item = new FeedItem();
        item.setId(itemId);
        item.setFeed(feed);
        FeedMedia feedMedia = new FeedMedia(item, "https://example.com/episode.mp3", 0, "audio/mpeg");
        feedMedia.setId(mediaId);
        feedMedia.setLocalFileUrl(localUri.toString());
        feedMedia.setDownloaded(true, 1_000L);
        return feedMedia;
    }

    private void setOccurrences(List<SkipOccurrence> occurrences) throws Exception {
        setField(service, "skipOccurrences", occurrences);
        SkipPlaybackDecision.State state = (SkipPlaybackDecision.State) getField(service, "skipDecisionState");
        SkipPlaybackDecision.updateOccurrences(occurrences, 0, state);
    }

    private void invokeApplySkipDecision() throws Exception {
        Method method = Media3PlaybackService.class.getDeclaredMethod("applySkipDecision");
        method.setAccessible(true);
        method.invoke(service);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = Media3PlaybackService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object getField(Object target, String name) throws Exception {
        Field field = Media3PlaybackService.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    @Implements(SkipStreamingSource.class)
    public static class StreamingSourceShadow {
        private static volatile Uri streamingSource;

        @Implementation
        protected static Uri getSource(Uri playbackUri) {
            return streamingSource;
        }
    }

    @Implements(SkipManager.class)
    public static class SkipManagerShadow {
        private static volatile long lastStreamingPositionMs = -1;
        private static volatile Boolean lastStreamingReset;
        private static volatile long lastReprioritizePositionMs = -1;

        private static void reset() {
            lastStreamingPositionMs = -1;
            lastStreamingReset = null;
            lastReprioritizePositionMs = -1;
        }

        @Implementation
        protected boolean updateStreamingPosition(String feedId, String episodeId, long positionMs,
                                                  float speed, long bufferedPositionMs,
                                                  boolean resetAnalysisPosition) {
            lastStreamingPositionMs = positionMs;
            lastStreamingReset = resetAnalysisPosition;
            return true;
        }

        @Implementation
        protected boolean reprioritize(String feedId, String episodeId, long positionMs,
                                       SkipPriority priority) {
            lastReprioritizePositionMs = positionMs;
            return true;
        }
    }
}
