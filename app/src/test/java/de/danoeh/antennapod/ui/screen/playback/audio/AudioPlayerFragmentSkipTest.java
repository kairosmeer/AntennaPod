package de.danoeh.antennapod.ui.screen.playback.audio;

import de.danoeh.antennapod.model.feed.FeedMedia;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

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
}
