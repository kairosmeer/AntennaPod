package de.danoeh.antennapod.actionbutton;

import android.content.Context;
import android.util.Log;
import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.playback.base.SkipAnalysisScheduler;
import de.danoeh.antennapod.playback.service.PlaybackServiceInterface;
import de.danoeh.antennapod.playback.service.PlaybackServiceStarter;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.event.FeedItemEvent;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.playback.MediaType;
import io.reactivex.rxjava3.schedulers.Schedulers;
import org.greenrobot.eventbus.EventBus;

import java.util.Collections;

public class PlayActionButton extends ItemActionButton {
    private static final String TAG = "PlayActionButton";

    public PlayActionButton(FeedItem item) {
        super(item);
    }

    @Override
    @StringRes
    public int getLabel() {
        return R.string.play_label;
    }

    @Override
    @DrawableRes
    public int getDrawable() {
        return R.drawable.ic_play_24dp;
    }

    @Override
    public void onClick(Context context) {
        FeedMedia media = item.getMedia();
        if (media == null) {
            return;
        }
        if (!media.fileExists()) {
            Log.i(TAG, "Missing episode. Will update the database now.");
            SkipAnalysisScheduler scheduler = SkipAnalysisScheduler.get();
            if (scheduler != null && media.getItem() != null && media.getItem().getFeed() != null) {
                final Context appContext = context.getApplicationContext() != null
                        ? context.getApplicationContext() : context;
                final long mediaId = media.getId();
                final String feedId = String.valueOf(media.getItem().getFeed().getId());
                final String episodeId = String.valueOf(media.getItem().getId());
                Schedulers.io().scheduleDirect(() -> {
                    try {
                        scheduler.remove(appContext, mediaId, feedId, episodeId);
                    } catch (RuntimeException error) {
                        Log.w(TAG, "Unable to remove audio skip analysis", error);
                    }
                });
            }
            media.setDownloaded(false, 0);
            media.setLocalFileUrl(null);
            DBWriter.setMediaDownloadInformation(media);
            EventBus.getDefault().post(new FeedItemEvent(Collections.singletonList(media.getItem()), false));
            EventBus.getDefault().post(new MessageEvent(context.getString(R.string.error_file_not_found)));
            return;
        }
        new PlaybackServiceStarter(context, media).start();

        if (media.getMediaType() == MediaType.VIDEO) {
            context.startActivity(PlaybackServiceInterface.getPlayerActivityIntent(context, media));
        }
    }
}
