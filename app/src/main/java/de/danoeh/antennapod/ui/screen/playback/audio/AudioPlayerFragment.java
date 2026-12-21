package de.danoeh.antennapod.ui.screen.playback.audio;

import android.os.Bundle;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Button;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.cardview.widget.CardView;
import androidx.fragment.app.Fragment;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.media3.common.DeviceInfo;
import androidx.media3.common.MediaItem;
import androidx.media3.session.MediaController;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomsheet.BottomSheetBehavior;

import de.danoeh.antennapod.playback.service.PlaybackController;
import de.danoeh.antennapod.playback.service.PlaybackServiceInterface;
import de.danoeh.antennapod.playback.service.PlaybackServiceStarter;
import de.danoeh.antennapod.playback.service.skip.SkipAnalysisSnapshot;
import de.danoeh.antennapod.playback.service.skip.SkipAnalysisStatus;
import de.danoeh.antennapod.playback.service.skip.SkipManager;
import de.danoeh.antennapod.playback.service.skip.SkipOccurrence;
import de.danoeh.antennapod.playback.service.skip.SkipPlaybackDecision;
import de.danoeh.antennapod.playback.service.skip.SkipPriority;
import de.danoeh.antennapod.playback.service.skip.SkipStreamingSource;
import de.danoeh.antennapod.playback.service.skip.SkipSubscription;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.ui.chapters.ChapterUtils;
import de.danoeh.antennapod.ui.episodes.PlaybackSpeedUtils;
import de.danoeh.antennapod.ui.episodes.TimeSpeedConverter;
import de.danoeh.antennapod.ui.screen.playback.MediaPlayerErrorDialog;
import de.danoeh.antennapod.ui.screen.playback.PlayButton;
import de.danoeh.antennapod.ui.screen.playback.SleepTimerDialog;
import de.danoeh.antennapod.ui.screen.playback.TranscriptDialogFragment;
import de.danoeh.antennapod.ui.screen.playback.VariableSpeedDialog;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.text.DecimalFormat;
import java.text.NumberFormat;
import java.util.Collections;
import java.util.List;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.ui.common.Converter;
import de.danoeh.antennapod.ui.screen.chapter.ChaptersFragment;
import de.danoeh.antennapod.ui.screen.feed.preferences.FeedSettingsFragment;
import de.danoeh.antennapod.ui.screen.feed.preferences.SkipPreferenceDialog;
import de.danoeh.antennapod.ui.screen.feed.preferences.audioskip.AudioSkipRulesActivity;
import de.danoeh.antennapod.event.FeedItemEvent;
import de.danoeh.antennapod.event.PlayerErrorEvent;
import de.danoeh.antennapod.event.PlayerStatusEvent;
import de.danoeh.antennapod.event.playback.BufferUpdateEvent;
import de.danoeh.antennapod.event.playback.PlaybackPositionEvent;
import de.danoeh.antennapod.event.playback.PlaybackServiceEvent;
import de.danoeh.antennapod.event.playback.SleepTimerUpdatedEvent;
import de.danoeh.antennapod.event.playback.SpeedChangedEvent;
import de.danoeh.antennapod.ui.episodes.FavoriteAnimation;
import de.danoeh.antennapod.ui.episodeslist.FeedItemMenuHandler;
import de.danoeh.antennapod.model.feed.Chapter;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.playback.cast.CastEnabledActivity;
import de.danoeh.antennapod.playback.cast.CastStateListener;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Shows the audio player.
 */
public class AudioPlayerFragment extends Fragment implements
        ChapterSeekBar.OnSeekBarChangeListener, MaterialToolbar.OnMenuItemClickListener {
    public static final String TAG = "AudioPlayerFragment";
    public static final int POS_COVER = 0;
    public static final int POS_DESCRIPTION = 1;
    private static final int NUM_CONTENT_FRAGMENTS = 2;

    private TextView txtvPlaybackSpeed;
    private ViewPager2 pager;
    private TextView txtvPosition;
    private TextView txtvLength;
    private ChapterSeekBar sbPosition;
    private ImageButton butRev;
    private TextView txtvRev;
    private PlayButton butPlay;
    private ImageButton butFF;
    private TextView txtvFF;
    private ImageButton butSkip;
    private MaterialToolbar toolbar;
    private ProgressBar progressIndicator;
    private CardView cardViewSeek;
    private TextView txtvSeek;
    private Button skipAnalysisButton;
    private Button addSkipRuleButton;
    private SkipAnalysisSnapshot skipAnalysisSnapshot;
    private boolean addSkipRuleLaunching;

    private FeedMedia currentMedia;
    private Disposable disposable;
    private boolean showTimeLeft;
    private boolean seekedToChapterStart = false;
    private int currentChapterIndex = -1;
    private SkipSubscription skipSubscription;
    private String skipFeedId;
    private String skipEpisodeId;
    private Uri skipAnalysisSource;
    private long skipAnalysisDuration;
    private int skipSourceGeneration;
    private CastStateListener castStateListener;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        super.onCreateView(inflater, container, savedInstanceState);
        View root = inflater.inflate(R.layout.audioplayer_fragment, container, false);
        currentMedia = null;
        root.setOnTouchListener((v, event) -> true); // Avoid clicks going through player to fragments below
        toolbar = root.findViewById(R.id.toolbar);
        toolbar.setTitle("");
        toolbar.setNavigationOnClickListener(v ->
                ((MainActivity) getActivity()).getBottomSheet().setState(BottomSheetBehavior.STATE_COLLAPSED));
        toolbar.setOnMenuItemClickListener(this);
        toolbar.inflateMenu(R.menu.mediaplayer);

        ExternalPlayerFragment externalPlayerFragment = new ExternalPlayerFragment();
        getChildFragmentManager().beginTransaction()
                .replace(R.id.playerFragment, externalPlayerFragment, ExternalPlayerFragment.TAG)
                .commit();

        txtvPlaybackSpeed = root.findViewById(R.id.txtvPlaybackSpeed);
        sbPosition = root.findViewById(R.id.sbPosition);
        txtvPosition = root.findViewById(R.id.txtvPosition);
        txtvLength = root.findViewById(R.id.txtvLength);
        butRev = root.findViewById(R.id.butRev);
        txtvRev = root.findViewById(R.id.txtvRev);
        butPlay = root.findViewById(R.id.butPlay);
        butFF = root.findViewById(R.id.butFF);
        txtvFF = root.findViewById(R.id.txtvFF);
        butSkip = root.findViewById(R.id.butSkip);
        progressIndicator = root.findViewById(R.id.progLoading);
        cardViewSeek = root.findViewById(R.id.cardViewSeek);
        txtvSeek = root.findViewById(R.id.txtvSeek);
        skipAnalysisButton = root.findViewById(R.id.skipAnalysisButton);
        addSkipRuleButton = root.findViewById(R.id.addSkipRuleButton);
        skipAnalysisButton.setOnClickListener(v -> {
            if (skipAnalysisSnapshot != null && skipAnalysisSnapshot.status == SkipAnalysisStatus.ERROR) {
                retrySkipAnalysis();
            } else {
                showSkipAnalysisDialog();
            }
        });
        addSkipRuleButton.setOnClickListener(v -> addSkipRule());
        sbPosition.setContentDescription(getString(R.string.audio_skip_playback_show_sections));

        setupLengthTextView();
        setupControlButtons();
        final ImageButton butPlaybackSpeed = root.findViewById(R.id.butPlaybackSpeed);
        butPlaybackSpeed.setOnClickListener(v -> new VariableSpeedDialog().show(getChildFragmentManager(), null));
        sbPosition.setOnSeekBarChangeListener(this);

        pager = root.findViewById(R.id.pager);
        pager.setAdapter(new AudioPlayerPagerAdapter(this));
        //noinspection WrongConstant
        pager.setOffscreenPageLimit(NUM_CONTENT_FRAGMENTS);
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                pager.post(() -> {
                    if (getActivity() != null) {
                        // By the time this is posted, the activity might be closed again.
                        ((MainActivity) getActivity()).getBottomSheet().updateScrollingChild();
                    }
                });
            }
        });

        return root;
    }

    private void setChapterDividers() {
        if (currentMedia == null) {
            return;
        }

        float[] dividerPos = null;

        if (currentMedia.getChapters() != null && !currentMedia.getChapters().isEmpty()) {
            List<Chapter> chapters = currentMedia.getChapters();
            int duration = currentMedia.getDuration();
            if (duration > 0) {
                dividerPos = new float[chapters.size()];
                for (int i = 0; i < chapters.size(); i++) {
                    dividerPos[i] = chapters.get(i).getStart() / (float) duration;
                }
            }
        }

        sbPosition.setDividerPos(dividerPos);
    }

    private void setupControlButtons() {
        butRev.setOnClickListener(v -> {
            final FeedMedia media = currentMedia;
            final SkipAnalysisSnapshot snapshot = skipAnalysisSnapshot;
            PlaybackController.bindToMedia3Service(getContext(), controller -> {
                if (controller.getCurrentMediaItem() != null) {
                    controller.seekBack();
                } else if (media != null) {
                    seekWithoutPlaybackService(media, resolveOfflineRelativeSeekPosition(
                            media, snapshot, -UserPreferences.getRewindSecs() * 1000L));
                }
            });
        });
        butRev.setOnLongClickListener(v -> {
            SkipPreferenceDialog.showSkipPreference(getContext(),
                    SkipPreferenceDialog.SkipDirection.SKIP_REWIND, txtvRev);
            return true;
        });
        butPlay.setOnClickListener(v -> {
            if (PlaybackServiceInterface.isPlaying
                    && PlaybackPreferences.getCurrentPlayerStatus() == PlaybackPreferences.PLAYER_STATUS_PLAYING) {
                PlaybackController.bindToMedia3Service(getContext(), MediaController::pause);
            } else {
                new PlaybackServiceStarter(getContext(), currentMedia).start();
            }
        });
        butFF.setOnClickListener(v -> {
            final FeedMedia media = currentMedia;
            final SkipAnalysisSnapshot snapshot = skipAnalysisSnapshot;
            PlaybackController.bindToMedia3Service(getContext(), controller -> {
                if (controller.getCurrentMediaItem() != null) {
                    controller.seekForward();
                } else if (media != null) {
                    seekWithoutPlaybackService(media, resolveOfflineRelativeSeekPosition(
                            media, snapshot, UserPreferences.getFastForwardSecs() * 1000L));
                }
            });
        });
        butFF.setOnLongClickListener(v -> {
            SkipPreferenceDialog.showSkipPreference(getContext(),
                    SkipPreferenceDialog.SkipDirection.SKIP_FORWARD, txtvFF);
            return false;
        });
        butSkip.setOnClickListener(v -> {
            PlaybackController.bindToMedia3Service(getContext(), MediaController::seekToNextMediaItem);
        });
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onItemsUpdate(FeedItemEvent event) {
        if (currentMedia == null) {
            return;
        }
        if (FeedItemEvent.indexOfItemWithId(event.items, currentMedia.getItemId()) != -1) {
            AudioPlayerFragment.this.loadMediaInfo();
        }
        if (event.items.isEmpty()) {
            // The unread update event is sometimes abused to trigger UI updates
            updatePosition(new PlaybackPositionEvent(currentMedia.getPosition(),
                    currentMedia.getDuration()));
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onPlaybackServiceChanged(PlaybackServiceEvent event) {
        if (event.action == PlaybackServiceEvent.Action.SERVICE_SHUT_DOWN) {
            ((MainActivity) getActivity()).getBottomSheet().setState(BottomSheetBehavior.STATE_COLLAPSED);
        }
    }

    private void setupLengthTextView() {
        showTimeLeft = UserPreferences.shouldShowRemainingTime();
        txtvLength.setOnClickListener(v -> {
            if (currentMedia == null) {
                return;
            }
            showTimeLeft = !showTimeLeft;
            UserPreferences.setShowRemainTimeSetting(showTimeLeft);
            updatePosition(new PlaybackPositionEvent(currentMedia.getPosition(),
                    currentMedia.getDuration()));
        });
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void updatePlaybackSpeedButton(SpeedChangedEvent event) {
        String speedStr = new DecimalFormat("0.00").format(event.getNewSpeed());
        txtvPlaybackSpeed.setText(speedStr);
    }

    private void loadMediaInfo() {
        if (disposable != null) {
            disposable.dispose();
        }
        disposable = Maybe.<FeedMedia>create(emitter -> {
            FeedMedia media = DBReader.getFeedMedia(PlaybackPreferences.getCurrentlyPlayingFeedMediaId());
            if (media != null) {
                media.setChapters(ChapterUtils.getCachedChapters(media));
                emitter.onSuccess(media);
            } else {
                emitter.onComplete();
            }
        })
        .subscribeOn(Schedulers.computation())
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(media -> {
            boolean mediaChanged = currentMedia == null || currentMedia.getId() != media.getId();
            currentMedia = media;
            if (sbPosition != null && (mediaChanged || media.localFileAvailable())) {
                sbPosition.setSecondaryProgress(0);
            }
            updateUi();
            if (shouldResubscribeSkipAnalysis(media, mediaChanged)) {
                subscribeToSkipAnalysis();
            }
            if (media.getChapters() == null) {
                loadChapters(media);
            }
        }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    private void loadChapters(FeedMedia media) {
        disposable = Completable.fromAction(() -> ChapterUtils.loadChapters(media, getContext(), false))
                .subscribeOn(Schedulers.computation())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(this::updateUi, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    private void updateUi() {
        if (currentMedia == null) {
            return;
        }
        updatePosition(new PlaybackPositionEvent(currentMedia.getPosition(), currentMedia.getDuration()));
        updatePlaybackSpeedButton(new SpeedChangedEvent(PlaybackSpeedUtils.getCurrentPlaybackSpeed(currentMedia)));
        setChapterDividers();
        setupOptionsMenu();
        updatePlaybackButton();
    }

    private void updatePlaybackButton() {
        boolean isPlaying = PlaybackServiceInterface.isPlaying
                && PlaybackPreferences.getCurrentPlayerStatus() == PlaybackPreferences.PLAYER_STATUS_PLAYING;
        butPlay.setIsShowPlay(!isPlaying);
    }

    private boolean shouldResubscribeSkipAnalysis(FeedMedia media, boolean mediaChanged) {
        if (mediaChanged || skipSubscription == null || skipAnalysisSource == null) {
            return true;
        }
        return shouldResubscribeSkipAnalysisSource(media, skipAnalysisSource);
    }

    static boolean shouldResubscribeSkipAnalysisSource(@Nullable FeedMedia media, @Nullable Uri activeSource) {
        if (media == null || activeSource == null) {
            return true;
        }
        if (media.localFileAvailable() && media.getLocalFileUrl() != null) {
            return !Uri.parse(media.getLocalFileUrl()).equals(activeSource);
        }
        return !SkipStreamingSource.isStreaming(activeSource)
                || !SkipStreamingSource.isAvailable(activeSource);
    }

    private void subscribeToSkipAnalysis() {
        final int generation = ++skipSourceGeneration;
        unsubscribeFromSkipAnalysis();
        sbPosition.setSkipAnalysis(null);
        skipAnalysisSnapshot = null;
        skipAnalysisSource = null;
        skipAnalysisDuration = 0;
        skipAnalysisButton.setVisibility(View.GONE);
        addSkipRuleButton.setVisibility(View.GONE);
        addSkipRuleButton.setEnabled(false);
        if (currentMedia == null || currentMedia.getItem() == null
                || currentMedia.getItem().getFeed() == null) {
            return;
        }
        skipFeedId = String.valueOf(currentMedia.getItem().getFeed().getId());
        skipEpisodeId = String.valueOf(currentMedia.getItem().getId());
        if (skipFeedId == null || skipFeedId.isEmpty() || skipEpisodeId == null
                || skipEpisodeId.isEmpty()) {
            return;
        }
        final FeedMedia observedMedia = currentMedia;
        PlaybackController.bindToMedia3Service(getActivity(), controller -> {
            Uri sourceUri = getCurrentSkipSource(controller, observedMedia);
            long duration = resolveSkipDuration(controller, observedMedia);
            if (getActivity() != null) {
                getActivity().runOnUiThread(() -> {
                    if (!isAdded() || getView() == null || currentMedia == null
                            || currentMedia.getId() != observedMedia.getId()
                            || generation != skipSourceGeneration || sbPosition == null) {
                        return;
                    }
                    if (sourceUri == null) {
                        addSkipRuleButton.setVisibility(View.VISIBLE);
                        addSkipRuleButton.setEnabled(false);
                        addSkipRuleButton.setText(R.string.audio_skip_download_required);
                        addSkipRuleButton.setContentDescription(addSkipRuleButton.getText());
                        return;
                    }
                    addSkipRuleButton.setVisibility(View.VISIBLE);
                    addSkipRuleButton.setEnabled(true);
                    addSkipRuleButton.setText(R.string.audio_skip_add_rule_short);
                    addSkipRuleButton.setContentDescription(addSkipRuleButton.getText());
                    observeSkipSnapshot(generation, observedMedia, sourceUri, duration);
                });
            }
        });
    }

    private void refreshSkipAnalysisSource() {
        if (currentMedia == null || skipFeedId == null || skipEpisodeId == null
                || getActivity() == null) {
            return;
        }
        if (skipSubscription != null) {
            if (shouldResubscribeSkipAnalysisSource(currentMedia, skipAnalysisSource)) {
                subscribeToSkipAnalysis();
            }
            return;
        }
        final FeedMedia observedMedia = currentMedia;
        PlaybackController.bindToMedia3Service(getActivity(), controller -> {
            Uri sourceUri = getCurrentSkipSource(controller, observedMedia);
            long duration = resolveSkipDuration(controller, observedMedia);
            if (sourceUri == null || getActivity() == null) {
                return;
            }
            getActivity().runOnUiThread(() -> {
                if (!isAdded() || getView() == null || currentMedia == null
                        || currentMedia.getId() != observedMedia.getId() || skipSubscription != null
                        || sbPosition == null) {
                    return;
                }
                addSkipRuleButton.setVisibility(View.VISIBLE);
                addSkipRuleButton.setEnabled(true);
                addSkipRuleButton.setText(R.string.audio_skip_add_rule_short);
                addSkipRuleButton.setContentDescription(addSkipRuleButton.getText());
                observeSkipSnapshot(++skipSourceGeneration, observedMedia, sourceUri, duration);
            });
        });
    }

    static long resolveSkipDuration(@Nullable MediaController controller, @Nullable FeedMedia media) {
        long mediaDuration = media != null ? media.getDuration() : 0;
        if (controller == null || media == null) {
            return Math.max(0, mediaDuration);
        }
        MediaItem item = controller.getCurrentMediaItem();
        long controllerDuration = item != null && String.valueOf(media.getId()).equals(item.mediaId)
                ? controller.getDuration() : 0;
        return Math.max(0, Math.max(controllerDuration, mediaDuration));
    }

    private boolean isCurrentLocalPlayback(MediaController controller, FeedMedia media) {
        if (!media.localFileAvailable() || media.getLocalFileUrl() == null) {
            return false;
        }
        if (controller.getDeviceInfo().playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE) {
            return false;
        }
        MediaItem item = controller.getCurrentMediaItem();
        return item != null && item.localConfiguration != null
                && String.valueOf(media.getId()).equals(item.mediaId)
                && Uri.parse(media.getLocalFileUrl()).equals(item.localConfiguration.uri);
    }

    private Uri getCurrentSkipSource(MediaController controller, FeedMedia media) {
        if (controller.getDeviceInfo().playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE) {
            return null;
        }
        MediaItem item = controller.getCurrentMediaItem();
        if (media.localFileAvailable()) {
            if (item == null || String.valueOf(media.getId()).equals(item.mediaId)) {
                return Uri.parse(media.getLocalFileUrl());
            }
        }
        if (item == null || !String.valueOf(media.getId()).equals(item.mediaId)
                || item.localConfiguration == null) {
            return null;
        }
        if (isCurrentLocalPlayback(controller, media)) {
            return Uri.parse(media.getLocalFileUrl());
        }
        Uri source = SkipStreamingSource.getSource(item.localConfiguration.uri);
        return source != null && SkipStreamingSource.isAvailable(source) ? source : null;
    }

    private void observeSkipSnapshot(int generation, FeedMedia media, Uri sourceUri, long durationMs) {
        skipAnalysisSource = sourceUri;
        skipAnalysisDuration = Math.max(durationMs, 0);
        SkipManager manager = SkipManager.getInstance(requireContext());
        if (!SkipStreamingSource.isStreaming(sourceUri)) {
            manager.restoreAnalysis(skipFeedId, skipEpisodeId, sourceUri, skipAnalysisDuration);
        }
        SkipAnalysisSnapshot initialSnapshot = manager.getSnapshot(skipFeedId, skipEpisodeId);
        if (matchesSource(initialSnapshot, sourceUri)) {
            if (initialSnapshot.durationMs > skipAnalysisDuration) {
                skipAnalysisDuration = initialSnapshot.durationMs;
            }
            sbPosition.setSkipAnalysis(initialSnapshot);
            updateSkipAnalysisButton(initialSnapshot);
        }
        final String observedFeedId = skipFeedId;
        final String observedEpisodeId = skipEpisodeId;
        skipSubscription = manager.observe(skipFeedId, skipEpisodeId, snapshot -> {
            if (getActivity() != null) {
                getActivity().runOnUiThread(() -> {
                    if (!isAdded() || getView() == null || currentMedia == null
                            || currentMedia.getId() != media.getId()
                            || generation != skipSourceGeneration
                            || !observedFeedId.equals(snapshot.feedId)
                            || !observedEpisodeId.equals(snapshot.episodeId)
                            || !matchesSource(snapshot, sourceUri)
                            || sbPosition == null) {
                        return;
                    }
                    if (snapshot.durationMs > skipAnalysisDuration) {
                        skipAnalysisDuration = snapshot.durationMs;
                    }
                    sbPosition.setSkipAnalysis(snapshot);
                    updateSkipAnalysisButton(snapshot);
                });
            }
        });
    }

    private boolean matchesSource(SkipAnalysisSnapshot snapshot, Uri sourceUri) {
        return snapshot != null && (snapshot.status == SkipAnalysisStatus.NOT_ANALYZED
                || !SkipStreamingSource.isStreaming(sourceUri)
                || sourceUri.toString().equals(snapshot.sourceIdentity));
    }

    private void updateSkipAnalysisButton(SkipAnalysisSnapshot snapshot) {
        skipAnalysisSnapshot = snapshot;
        if (snapshot == null || snapshot.status == SkipAnalysisStatus.NOT_ANALYZED) {
            skipAnalysisButton.setVisibility(View.GONE);
            return;
        }
        skipAnalysisButton.setVisibility(View.VISIBLE);
        skipAnalysisButton.setEnabled(snapshot.status == SkipAnalysisStatus.ERROR
                || !snapshot.occurrences.isEmpty() || !snapshot.detections.isEmpty());
        CharSequence accessibilityDescription;
        if (snapshot.status == SkipAnalysisStatus.ANALYZING) {
            int percent = snapshot.getCoveragePercent();
            if (!snapshot.occurrences.isEmpty()) {
                skipAnalysisButton.setText(percent > 0
                        ? getString(R.string.audio_skip_playback_analyzing_progress_with_skips_short,
                                percent, snapshot.occurrences.size())
                        : getString(R.string.audio_skip_playback_analyzing_with_skips_short,
                                snapshot.occurrences.size()));
                accessibilityDescription = percent > 0
                        ? getString(R.string.audio_skip_playback_analyzing_progress_with_skips,
                                percent, snapshot.occurrences.size())
                        : getString(R.string.audio_skip_playback_analyzing_with_skips,
                                snapshot.occurrences.size());
            } else {
                skipAnalysisButton.setText(percent > 0
                        ? getString(R.string.audio_skip_playback_analyzing_progress_short, percent)
                        : getString(R.string.audio_skip_playback_analyzing_short));
                accessibilityDescription = percent > 0
                        ? getString(R.string.audio_skip_playback_analyzing_progress, percent)
                        : getString(R.string.audio_skip_playback_analyzing);
            }
        } else if (snapshot.status == SkipAnalysisStatus.WAITING_FOR_AUDIO) {
            if (!snapshot.occurrences.isEmpty()) {
                skipAnalysisButton.setText(getString(R.string.audio_skip_playback_waiting_with_skips_short,
                        snapshot.occurrences.size()));
                accessibilityDescription = getString(R.string.audio_skip_playback_waiting_with_skips,
                        snapshot.occurrences.size());
            } else {
                skipAnalysisButton.setText(getString(R.string.audio_skip_playback_waiting_for_audio_short));
                accessibilityDescription = getString(R.string.audio_skip_playback_waiting_for_audio);
            }
        } else if (snapshot.status == SkipAnalysisStatus.WINDOW_READY) {
            skipAnalysisButton.setText(snapshot.occurrences.isEmpty() && !snapshot.detections.isEmpty()
                    ? getString(R.string.audio_skip_playback_diagnostics_only_short,
                    snapshot.detections.size())
                    : getString(R.string.audio_skip_playback_window_ready_short,
                    snapshot.occurrences.size()));
            accessibilityDescription = snapshot.occurrences.isEmpty() && !snapshot.detections.isEmpty()
                    ? getString(R.string.audio_skip_playback_diagnostics_only, snapshot.detections.size())
                    : getString(R.string.audio_skip_playback_window_ready, snapshot.occurrences.size());
        } else if (snapshot.status == SkipAnalysisStatus.DOWNLOAD_REQUIRED) {
            skipAnalysisButton.setText(getString(R.string.audio_skip_playback_download_required_short));
            accessibilityDescription = getString(R.string.audio_skip_playback_download_required);
        } else if (snapshot.status == SkipAnalysisStatus.READY) {
            skipAnalysisButton.setText(snapshot.occurrences.isEmpty()
                    ? getString(R.string.audio_skip_playback_diagnostics_only_short,
                    snapshot.detections.size())
                    : getString(R.string.audio_skip_playback_ready_short, snapshot.occurrences.size()));
            accessibilityDescription = snapshot.occurrences.isEmpty()
                    ? getString(R.string.audio_skip_playback_diagnostics_only, snapshot.detections.size())
                    : getString(R.string.audio_skip_playback_ready, snapshot.occurrences.size());
        } else if (snapshot.status == SkipAnalysisStatus.NO_MATCHES) {
            skipAnalysisButton.setText(snapshot.detections.isEmpty()
                    ? getString(R.string.audio_skip_playback_no_matches_short)
                    : getString(R.string.audio_skip_playback_diagnostics_only_short,
                    snapshot.detections.size()));
            accessibilityDescription = snapshot.detections.isEmpty()
                    ? getString(R.string.audio_skip_playback_no_matches)
                    : getString(R.string.audio_skip_playback_diagnostics_only, snapshot.detections.size());
        } else {
            skipAnalysisButton.setText(getString(R.string.audio_skip_playback_retry));
            accessibilityDescription = snapshot.error == null
                    ? getString(R.string.audio_skip_playback_retry) + ". "
                    + getString(R.string.audio_skip_playback_error)
                    : getString(R.string.audio_skip_playback_retry) + ". "
                    + getString(R.string.audio_skip_playback_error_details, snapshot.error);
        }
        skipAnalysisButton.setContentDescription(accessibilityDescription);
    }

    private void retrySkipAnalysis() {
        if (currentMedia == null || skipAnalysisSource == null || skipFeedId == null || skipEpisodeId == null
                || skipAnalysisDuration <= 0) {
            return;
        }
        skipAnalysisButton.setEnabled(false);
        SkipManager.getInstance(requireContext()).retryAnalysis(skipFeedId, skipEpisodeId, skipAnalysisSource,
                skipAnalysisDuration, 0, SkipPriority.HIGH);
    }

    private void showSkipAnalysisDialog() {
        new ChaptersFragment().show(getChildFragmentManager(), ChaptersFragment.TAG);
    }

    private void addSkipRule() {
        if (addSkipRuleLaunching || currentMedia == null || currentMedia.getItem() == null
                || currentMedia.getItem().getFeed() == null) {
            return;
        }
        FeedMedia capturedMedia = currentMedia;
        FeedItem item = capturedMedia.getItem();
        long feedId = item.getFeed().getId();
        long episodeId = item.getId();
        addSkipRuleLaunching = true;
        PlaybackController.bindToMedia3Service(getContext(), controller -> {
            Uri sourceUri = getCurrentSkipSource(controller, capturedMedia);
            if (!isAdded() || currentMedia == null || currentMedia.getId() != capturedMedia.getId()
                    || sourceUri == null) {
                addSkipRuleLaunching = false;
                return;
            }
            long position = Math.max(0, controller.getCurrentPosition());
            long duration = Math.max(controller.getDuration(), capturedMedia.getDuration());
            controller.pause();
            if (getActivity() != null) {
                getActivity().runOnUiThread(() -> {
                    Intent intent = new Intent(getContext(), AudioSkipRulesActivity.class);
                    intent.putExtra(AudioSkipRulesActivity.EXTRA_FEED_ID, feedId);
                    intent.putExtra(AudioSkipRulesActivity.EXTRA_PLAYER_ORIGIN, true);
                    intent.putExtra(AudioSkipRulesActivity.EXTRA_EPISODE_ID, episodeId);
                    intent.putExtra(AudioSkipRulesActivity.EXTRA_EPISODE_URI, sourceUri.toString());
                    intent.putExtra(AudioSkipRulesActivity.EXTRA_POSITION, position);
                    intent.putExtra(AudioSkipRulesActivity.EXTRA_DURATION, duration);
                    startActivity(intent);
                });
            } else {
                addSkipRuleLaunching = false;
            }
        });
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onPlayerStatusEvent(PlayerStatusEvent event) {
        updatePlaybackButton();
        if (currentMedia == null
                || currentMedia.getId() != PlaybackPreferences.getCurrentlyPlayingFeedMediaId()
                || currentMedia.getDuration() <= 0) {
            loadMediaInfo();
        } else {
            refreshSkipAnalysisSource();
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    @SuppressWarnings("unused")
    public void sleepTimerUpdate(SleepTimerUpdatedEvent event) {
        boolean timerActive = !event.isCancelled() && !event.isOver();
        toolbar.getMenu().findItem(R.id.set_sleeptimer_item).setVisible(!timerActive);
        toolbar.getMenu().findItem(R.id.disable_sleeptimer_item).setVisible(timerActive);
        if (event.isCancelled() || event.wasJustEnabled() || event.isOver()) {
            AudioPlayerFragment.this.loadMediaInfo();
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        loadMediaInfo();
        EventBus.getDefault().register(this);
        castStateListener = new CastStateListener(requireContext()) {
            @Override
            public void onSessionStartedOrEnded() {
                if (getActivity() != null) {
                    getActivity().runOnUiThread(() -> {
                        if (isAdded() && isResumed()) {
                            subscribeToSkipAnalysis();
                        }
                    });
                }
            }
        };
        txtvRev.setText(NumberFormat.getInstance().format(UserPreferences.getRewindSecs()));
        txtvFF.setText(NumberFormat.getInstance().format(UserPreferences.getFastForwardSecs()));
    }

    @Override
    public void onStop() {
        super.onStop();
        skipSourceGeneration++;
        if (addSkipRuleButton != null) {
            addSkipRuleButton.setVisibility(View.GONE);
        }
        addSkipRuleLaunching = false;
        progressIndicator.setVisibility(View.GONE);
        EventBus.getDefault().unregister(this);
        if (disposable != null) {
            disposable.dispose();
        }
        if (castStateListener != null) {
            castStateListener.destroy();
            castStateListener = null;
        }
        unsubscribeFromSkipAnalysis();
        if (sbPosition != null) {
            sbPosition.setSkipAnalysis(null);
        }
    }

    private void unsubscribeFromSkipAnalysis() {
        if (skipSubscription != null) {
            skipSubscription.close();
            skipSubscription = null;
        }
    }

    @Override
    public void onDestroyView() {
        skipSourceGeneration++;
        unsubscribeFromSkipAnalysis();
        super.onDestroyView();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    @SuppressWarnings("unused")
    public void bufferUpdate(BufferUpdateEvent event) {
        if (event.hasStarted()) {
            progressIndicator.setVisibility(View.VISIBLE);
        } else if (event.hasEnded()) {
            progressIndicator.setVisibility(View.GONE);
            refreshSkipAnalysisSource();
        } else if (event.hasBufferedPosition()) {
            if (currentMedia != null && currentMedia.localFileAvailable()) {
                sbPosition.setSecondaryProgress(0);
            } else if (event.getDuration() > 0) {
                sbPosition.setSecondaryProgress((int) (event.getBufferedPosition()
                        * sbPosition.getMax() / (float) event.getDuration()));
            }
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void updatePosition(PlaybackPositionEvent event) {
        if (txtvPosition == null || txtvLength == null || sbPosition == null) {
            return;
        }

        float playbackSpeed = currentMedia != null ? PlaybackSpeedUtils.getCurrentPlaybackSpeed(currentMedia) : 1.0f;
        TimeSpeedConverter converter = new TimeSpeedConverter(playbackSpeed);
        int convertedPosition = converter.convert(event.getPosition());
        int convertedDuration = converter.convert(event.getDuration());
        int remainingTime = converter.convert(Math.max(event.getDuration() - event.getPosition(), 0));
        if (currentMedia != null) {
            currentChapterIndex = Chapter.getAfterPosition(currentMedia.getChapters(), convertedPosition);
        }
        Log.d(TAG, "currentPosition " + Converter.getDurationStringLong(convertedPosition));
        if (convertedPosition == FeedMedia.INVALID_TIME || convertedDuration == FeedMedia.INVALID_TIME) {
            Log.w(TAG, "Could not react to position observer update because of invalid time");
            return;
        }
        txtvPosition.setText(Converter.getDurationStringLong(convertedPosition));
        txtvPosition.setContentDescription(getString(R.string.position,
                Converter.getDurationStringLocalized(getContext(), convertedPosition)));
        showTimeLeft = UserPreferences.shouldShowRemainingTime();
        if (showTimeLeft) {
            txtvLength.setContentDescription(getString(R.string.remaining_time,
                    Converter.getDurationStringLocalized(getContext(), remainingTime)));
            txtvLength.setText(((remainingTime > 0) ? "-" : "") + Converter.getDurationStringLong(remainingTime));
        } else {
            txtvLength.setContentDescription(getString(R.string.chapter_duration,
                    Converter.getDurationStringLocalized(getContext(), convertedDuration)));
            txtvLength.setText(Converter.getDurationStringLong(convertedDuration));
        }

        if (!sbPosition.isPressed()) {
            float progress = ((float) event.getPosition()) / event.getDuration();
            sbPosition.setProgress((int) (progress * sbPosition.getMax()));
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void mediaPlayerError(PlayerErrorEvent event) {
        MediaPlayerErrorDialog.show(getActivity(), event);
    }

    @Override
    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
        if (currentMedia == null || txtvLength == null) {
            return;
        }

        if (fromUser) {
            float prog = progress / ((float) seekBar.getMax());
            float playbackSpeed = PlaybackSpeedUtils.getCurrentPlaybackSpeed(currentMedia);
            TimeSpeedConverter converter = new TimeSpeedConverter(playbackSpeed);
            int duration = currentMedia.getDuration();
            int position = converter.convert((int) (prog * duration));
            int newChapterIndex = Chapter.getAfterPosition(currentMedia.getChapters(), position);
            if (newChapterIndex > -1) {
                if (!sbPosition.isPressed() && currentChapterIndex != newChapterIndex) {
                    currentChapterIndex = newChapterIndex;
                    position = (int) currentMedia.getChapters().get(currentChapterIndex).getStart();
                    seekedToChapterStart = true;
                    final int positionFinal = position;
                    PlaybackController.bindToMedia3Service(getContext(), controller ->
                            controller.seekTo(positionFinal));
                    sbPosition.highlightCurrentChapter();
                }
                txtvSeek.setText(currentMedia.getChapters().get(newChapterIndex).getTitle()
                                + "\n" + Converter.getDurationStringLong(position));
            } else {
                txtvSeek.setText(Converter.getDurationStringLong(position));
            }
        }
    }

    @Override
    public void onStartTrackingTouch(SeekBar seekBar) {
        // interrupt position Observer, restart later
        cardViewSeek.setScaleX(.8f);
        cardViewSeek.setScaleY(.8f);
        cardViewSeek.animate()
                .setInterpolator(new FastOutSlowInInterpolator())
                .alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(200)
                .start();
    }

    @Override
    public void onStopTrackingTouch(SeekBar seekBar) {
        if (seekedToChapterStart) {
            seekedToChapterStart = false;
        } else if (currentMedia != null) {
            final float prog = seekBar.getProgress() / ((float) seekBar.getMax());
            final FeedMedia media = currentMedia;
            PlaybackController.bindToMedia3Service(getContext(), controller -> {
                if (controller.getCurrentMediaItem() != null) {
                    controller.seekTo((long) (controller.getDuration() * prog));
                } else {
                    seekWithoutPlaybackService(media, (int) (media.getDuration() * prog));
                }
            });
        }
        cardViewSeek.setScaleX(1f);
        cardViewSeek.setScaleY(1f);
        cardViewSeek.animate()
                .setInterpolator(new FastOutSlowInInterpolator())
                .alpha(0f).scaleX(.8f).scaleY(.8f)
                .setDuration(200)
                .start();
    }

    static int resolveOfflineRelativeSeekPosition(FeedMedia media, @Nullable SkipAnalysisSnapshot snapshot,
                                                  long deltaMs) {
        List<SkipOccurrence> occurrences = Collections.emptyList();
        long duration = media.getDuration();
        if (snapshot != null && media.getItem() != null && media.getItem().getFeed() != null
                && String.valueOf(media.getItem().getFeed().getId()).equals(snapshot.feedId)
                && String.valueOf(media.getItem().getId()).equals(snapshot.episodeId)) {
            occurrences = snapshot.occurrences;
            if (duration <= 0 && snapshot.durationMs > 0) {
                duration = snapshot.durationMs;
            }
        }
        SkipPlaybackDecision.Decision decision = SkipPlaybackDecision.resolveRelativeSeek(
                occurrences, media.getPosition(), deltaMs, duration);
        long targetMs;
        if (decision.action == SkipPlaybackDecision.Action.FINISH) {
            if (duration > 0) {
                targetMs = duration;
            } else {
                long occurrenceEndMs = decision.occurrence != null ? decision.occurrence.endMs : 0;
                targetMs = Math.max(Math.max(0, media.getPosition()), occurrenceEndMs);
            }
        } else {
            targetMs = duration > 0 ? Math.min(duration, decision.targetMs) : Math.max(0, decision.targetMs);
        }
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0, targetMs));
    }

    private void seekWithoutPlaybackService(FeedMedia media, int position) {
        media.setPosition(position);
        DBWriter.setFeedMediaPlaybackInformation(media);
        EventBus.getDefault().post(new PlaybackPositionEvent(media.getPosition(), media.getDuration()));
    }

    private void openAudioSkipRules() {
        if (currentMedia == null || currentMedia.getItem() == null
                || currentMedia.getItem().getFeed() == null || getContext() == null) {
            return;
        }
        final FeedMedia capturedMedia = currentMedia;
        final FeedItem item = capturedMedia.getItem();
        final long feedId = item.getFeed().getId();
        final long episodeId = item.getId();
        PlaybackController.bindToMedia3Service(getContext(), controller -> {
            Uri sourceUri = getCurrentSkipSource(controller, capturedMedia);
            long position = Math.max(0, controller.getCurrentPosition());
            long duration = resolveSkipDuration(controller, capturedMedia);
            controller.pause();
            if (getActivity() != null && isAdded()) {
                getActivity().runOnUiThread(() -> {
                    if (!isAdded() || getActivity() == null) {
                        return;
                    }
                    Intent intent = AudioSkipRulesActivity.createRulesListIntent(
                            requireContext(), feedId, episodeId, sourceUri, position, duration);
                    startActivity(intent);
                });
            }
        });
    }

    private void openPodcastSettings() {
        if (currentMedia == null || currentMedia.getItem() == null
                || !(getActivity() instanceof MainActivity)) {
            return;
        }
        Feed feed = currentMedia.getItem().getFeed();
        if (feed == null || feed.getState() == Feed.STATE_NOT_SUBSCRIBED) {
            return;
        }
        MainActivity mainActivity = (MainActivity) requireActivity();
        mainActivity.getBottomSheet().setState(BottomSheetBehavior.STATE_COLLAPSED);
        mainActivity.loadChildFragment(FeedSettingsFragment.newInstance(feed));
    }

    static void updatePlayerSkipAndSettingsMenu(Menu menu, @Nullable FeedMedia media) {
        Feed feed = media != null && media.getItem() != null ? media.getItem().getFeed() : null;
        MenuItem skipRulesItem = menu.findItem(R.id.player_audio_skip_rules);
        if (skipRulesItem != null) {
            skipRulesItem.setVisible(feed != null);
        }
        MenuItem podcastSettingsItem = menu.findItem(R.id.player_podcast_settings);
        if (podcastSettingsItem != null) {
            podcastSettingsItem.setVisible(feed != null && feed.getState() != Feed.STATE_NOT_SUBSCRIBED);
        }
    }

    public void setupOptionsMenu() {
        toolbar.getMenu().findItem(R.id.player_show_chapters).setVisible(true);
        updatePlayerSkipAndSettingsMenu(toolbar.getMenu(), currentMedia);
        FeedItemMenuHandler.onPrepareMenu(toolbar.getMenu(),
                Collections.singletonList(currentMedia.getItem()));
        FavoriteAnimation.animateIfNewlyFavorite(toolbar, R.id.remove_from_favorites_item, currentMedia.getItem());
        ((CastEnabledActivity) getActivity()).requestCastButton(toolbar.getMenu());
    }

    @Override
    public boolean onMenuItemClick(MenuItem item) {
        if (currentMedia == null) {
            return false;
        }

        final @Nullable FeedItem feedItem = currentMedia.getItem();
        if (feedItem != null && FeedItemMenuHandler.onMenuItemClicked(this, item.getItemId(), feedItem)) {
            return true;
        }

        final int itemId = item.getItemId();
        if (itemId == R.id.disable_sleeptimer_item || itemId == R.id.set_sleeptimer_item) {
            new SleepTimerDialog().show(getChildFragmentManager(), "SleepTimerDialog");
            return true;
        } else if (itemId == R.id.transcript_item) {
            new TranscriptDialogFragment().show(
                    getActivity().getSupportFragmentManager(), TranscriptDialogFragment.TAG);
            return true;
        } else if (itemId == R.id.player_show_chapters) {
            showSkipAnalysisDialog();
            return true;
        } else if (itemId == R.id.player_audio_skip_rules) {
            openAudioSkipRules();
            return true;
        } else if (itemId == R.id.player_podcast_settings) {
            openPodcastSettings();
            return true;
        }
        return false;
    }

    public void updateVideoPlayer() {
        Fragment cover = getChildFragmentManager().findFragmentByTag("f" + POS_COVER);
        if (cover instanceof CoverFragment) {
            ((CoverFragment) cover).updateVideoPlayer();
        }
    }

    public void fadePlayerToToolbar(float slideOffset) {
        float playerFadeProgress = Math.max(0.0f, Math.min(0.2f, slideOffset - 0.2f)) / 0.2f;
        View player = getView().findViewById(R.id.playerFragment);
        player.setAlpha(1 - playerFadeProgress);
        player.setVisibility(playerFadeProgress > 0.99f ? View.INVISIBLE : View.VISIBLE);
        float toolbarFadeProgress = Math.max(0.0f, Math.min(0.2f, slideOffset - 0.6f)) / 0.2f;
        toolbar.setAlpha(toolbarFadeProgress);
        toolbar.setVisibility(toolbarFadeProgress < 0.01f ? View.INVISIBLE : View.VISIBLE);
    }

    private static class AudioPlayerPagerAdapter extends FragmentStateAdapter {
        private static final String TAG = "AudioPlayerPagerAdapter";

        public AudioPlayerPagerAdapter(@NonNull Fragment fragment) {
            super(fragment);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            Log.d(TAG, "getItem(" + position + ")");

            switch (position) {
                case POS_COVER:
                    return new CoverFragment();
                default:
                case POS_DESCRIPTION:
                    return new ItemDescriptionFragment();
            }
        }

        @Override
        public int getItemCount() {
            return NUM_CONTENT_FRAGMENTS;
        }
    }

    public void scrollToPage(int page, boolean smoothScroll) {
        if (pager == null) {
            return;
        }

        pager.setCurrentItem(page, smoothScroll);

        Fragment visibleChild = getChildFragmentManager().findFragmentByTag("f" + POS_DESCRIPTION);
        if (visibleChild instanceof ItemDescriptionFragment) {
            ((ItemDescriptionFragment) visibleChild).scrollToTop();
        }
    }

    public void scrollToPage(int page) {
        scrollToPage(page, false);
    }
}
