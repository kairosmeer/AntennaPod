package de.danoeh.antennapod.ui.screen.chapter;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDialogFragment;
import androidx.media3.common.DeviceInfo;
import androidx.media3.common.MediaItem;
import androidx.media3.session.MediaController;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.event.PlayerStatusEvent;
import de.danoeh.antennapod.event.playback.PlaybackPositionEvent;
import de.danoeh.antennapod.model.feed.Chapter;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.playback.cast.CastStateListener;
import de.danoeh.antennapod.playback.service.PlaybackController;
import de.danoeh.antennapod.playback.service.PlaybackServiceStarter;
import de.danoeh.antennapod.playback.service.skip.SkipAnalysisSnapshot;
import de.danoeh.antennapod.playback.service.skip.SkipAnalysisStatus;
import de.danoeh.antennapod.playback.service.skip.SkipDetection;
import de.danoeh.antennapod.playback.service.skip.SkipManager;
import de.danoeh.antennapod.playback.service.skip.SkipMarker;
import de.danoeh.antennapod.playback.service.skip.SkipOccurrence;
import de.danoeh.antennapod.playback.service.skip.SkipPriority;
import de.danoeh.antennapod.playback.service.skip.SkipRule;
import de.danoeh.antennapod.playback.service.skip.SkipStreamingSource;
import de.danoeh.antennapod.playback.service.skip.SkipSubscription;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.ui.chapters.ChapterUtils;
import de.danoeh.antennapod.ui.common.Converter;
import de.danoeh.antennapod.ui.screen.feed.preferences.audioskip.AudioSkipRulesActivity;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.Collections;
import java.util.List;

public class ChaptersFragment extends AppCompatDialogFragment {
    public static final String TAG = "ChaptersFragment";
    private ChaptersListAdapter adapter;
    private Disposable disposable;
    private int focusedChapter = -1;
    private FeedMedia media;
    private LinearLayoutManager layoutManager;
    private ProgressBar progressBar;
    private SwipeRefreshLayout swipeRefreshLayout;
    private LinearLayout skipAnalysisRows;
    private TextView skipAnalysisStatus;
    private Button skipAnalysisRetry;
    private SkipSubscription skipSubscription;
    private Uri skipSourceUri;
    private String skipFeedId;
    private String skipEpisodeId;
    private int skipSourceGeneration;
    private CastStateListener castStateListener;

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {

        AlertDialog dialog = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.chapters_label))
                .setView(onCreateView(getLayoutInflater()))
                .setPositiveButton(getString(R.string.close_label), null) //dismisses
                .create();
        dialog.show();

        return dialog;
    }


    public View onCreateView(@NonNull LayoutInflater inflater) {
        media = null;
        View root = inflater.inflate(R.layout.chapters_dialog, null, false);
        swipeRefreshLayout = root.findViewById(R.id.swipeRefresh);
        swipeRefreshLayout.setEnabled(false);
        swipeRefreshLayout.setOnRefreshListener(() -> loadMediaInfo(true));
        RecyclerView recyclerView = root.findViewById(R.id.recyclerView);
        progressBar = root.findViewById(R.id.progLoading);
        skipAnalysisRows = root.findViewById(R.id.skipAnalysisRows);
        skipAnalysisStatus = root.findViewById(R.id.skipAnalysisStatus);
        skipAnalysisRetry = root.findViewById(R.id.skipAnalysisRetry);
        skipAnalysisRetry.setOnClickListener(v -> retrySkipAnalysis());
        layoutManager = new LinearLayoutManager(getActivity());
        recyclerView.setLayoutManager(layoutManager);
        recyclerView.addItemDecoration(new DividerItemDecoration(recyclerView.getContext(),
                layoutManager.getOrientation()));

        adapter = new ChaptersListAdapter(getActivity(), pos -> {
            Chapter chapter = adapter.getItem(pos);
            new PlaybackServiceStarter(getActivity(), media).withStartPosition(chapter.getStart()).start();
            updateChapterSelection(pos, true);
        });
        recyclerView.setAdapter(adapter);

        progressBar.setVisibility(View.VISIBLE);
        observeSkipAnalysis();

        return root;
    }

    private void observeSkipAnalysis() {
        final int generation = ++skipSourceGeneration;
        if (skipSubscription != null) {
            skipSubscription.close();
            skipSubscription = null;
        }
        skipSourceUri = null;
        skipAnalysisRetry.setVisibility(View.GONE);
        displaySkipAnalysis(SkipAnalysisSnapshot.notAnalyzed("", ""));
        if (media == null || media.getItem() == null || media.getItem().getFeed() == null) {
            displaySkipAnalysis(SkipAnalysisSnapshot.notAnalyzed("", ""));
            return;
        }
        skipFeedId = String.valueOf(media.getItem().getFeed().getId());
        skipEpisodeId = String.valueOf(media.getItem().getId());
        if (skipFeedId == null || skipFeedId.isEmpty() || skipEpisodeId == null || skipEpisodeId.isEmpty()) {
            displaySkipAnalysis(SkipAnalysisSnapshot.notAnalyzed("", ""));
            return;
        }
        final FeedMedia observedMedia = media;
        PlaybackController.bindToMedia3Service(getActivity(), controller -> {
            Uri sourceUri = getCurrentSkipSource(controller, observedMedia);
            if (getActivity() != null) {
                getActivity().runOnUiThread(() -> {
                    if (!isAdded() || skipAnalysisRows == null || generation != skipSourceGeneration
                            || this.media != observedMedia) {
                        return;
                    }
                    if (sourceUri == null) {
                        skipAnalysisRows.removeAllViews();
                        skipAnalysisStatus.setText(R.string.audio_skip_playback_no_audio);
                        skipAnalysisRetry.setVisibility(View.GONE);
                        return;
                    }
                    observeSkipSnapshot(generation, observedMedia, sourceUri);
                });
            }
        });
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

    private void observeSkipSnapshot(int generation, FeedMedia media, Uri sourceUri) {
        skipSourceUri = sourceUri;
        SkipManager manager = SkipManager.getInstance(requireContext());
        manager.restoreAnalysis(skipFeedId, skipEpisodeId, sourceUri, media.getDuration());
        SkipAnalysisSnapshot initialSnapshot = manager.getSnapshot(skipFeedId, skipEpisodeId);
        if (matchesSource(initialSnapshot, sourceUri)) {
            displaySkipAnalysis(initialSnapshot);
        }
        final String observedFeedId = skipFeedId;
        final String observedEpisodeId = skipEpisodeId;
        skipSubscription = manager.observe(skipFeedId, skipEpisodeId, snapshot -> {
            if (getActivity() != null) {
                getActivity().runOnUiThread(() -> {
                    if (isAdded() && skipAnalysisRows != null && generation == skipSourceGeneration
                            && this.media == media && observedFeedId.equals(snapshot.feedId)
                            && observedEpisodeId.equals(snapshot.episodeId) && matchesSource(snapshot, sourceUri)) {
                        displaySkipAnalysis(snapshot);
                    }
                });
            }
        });
    }

    private boolean matchesSource(SkipAnalysisSnapshot snapshot, Uri sourceUri) {
        return snapshot.status == SkipAnalysisStatus.NOT_ANALYZED
                || !SkipStreamingSource.isStreaming(sourceUri)
                || sourceUri.toString().equals(snapshot.sourceIdentity);
    }

    private void displaySkipAnalysis(SkipAnalysisSnapshot snapshot) {
        if (skipAnalysisRows == null || skipAnalysisStatus == null || skipAnalysisRetry == null) {
            return;
        }
        skipAnalysisRows.removeAllViews();
        skipAnalysisRetry.setVisibility(snapshot.status == SkipAnalysisStatus.ERROR ? View.VISIBLE : View.GONE);
        skipAnalysisRetry.setEnabled(snapshot.status == SkipAnalysisStatus.ERROR);
        String status;
        if (snapshot.status == SkipAnalysisStatus.ANALYZING) {
            status = snapshot.occurrences.isEmpty()
                    ? getString(R.string.audio_skip_playback_analyzing)
                    : getString(R.string.audio_skip_playback_analyzing_with_skips,
                    snapshot.occurrences.size());
        } else if (snapshot.status == SkipAnalysisStatus.WAITING_FOR_AUDIO) {
            status = snapshot.error != null
                    ? getString(R.string.audio_skip_playback_waiting_for_audio_details, snapshot.error)
                    : snapshot.occurrences.isEmpty()
                    ? getString(R.string.audio_skip_playback_waiting_for_audio)
                    : getString(R.string.audio_skip_playback_waiting_with_skips,
                    snapshot.occurrences.size());
        } else if (snapshot.status == SkipAnalysisStatus.WINDOW_READY) {
            status = snapshot.occurrences.isEmpty() && !snapshot.detections.isEmpty()
                    ? getString(R.string.audio_skip_playback_diagnostics_only,
                    snapshot.detections.size())
                    : getString(R.string.audio_skip_playback_window_ready, snapshot.occurrences.size());
        } else if (snapshot.status == SkipAnalysisStatus.DOWNLOAD_REQUIRED) {
            status = getString(R.string.audio_skip_playback_download_required);
        } else if (snapshot.status == SkipAnalysisStatus.READY) {
            status = snapshot.occurrences.isEmpty()
                    ? getString(R.string.audio_skip_playback_diagnostics_only,
                    snapshot.detections.size())
                    : getString(R.string.audio_skip_playback_ready, snapshot.occurrences.size());
        } else if (snapshot.status == SkipAnalysisStatus.NO_MATCHES) {
            status = snapshot.detections.isEmpty()
                    ? getString(R.string.audio_skip_playback_no_matches)
                    : getString(R.string.audio_skip_playback_diagnostics_only,
                    snapshot.detections.size());
        } else if (snapshot.status == SkipAnalysisStatus.ERROR) {
            status = snapshot.error == null
                    ? getString(R.string.audio_skip_playback_error)
                    : getString(R.string.audio_skip_playback_error_details, snapshot.error);
        } else {
            status = getString(R.string.audio_skip_playback_not_analyzed);
        }
        skipAnalysisStatus.setText(status);
        List<SkipRule> rules = skipFeedId == null ? Collections.emptyList()
                : SkipManager.getInstance(requireContext()).getRules(skipFeedId);
        for (SkipOccurrence occurrence : snapshot.occurrences) {
            View row = getLayoutInflater().inflate(R.layout.skip_analysis_row, skipAnalysisRows, false);
            TextView rule = row.findViewById(R.id.skipAnalysisRule);
            TextView range = row.findViewById(R.id.skipAnalysisRange);
            TextView quality = row.findViewById(R.id.skipAnalysisMatchQuality);
            Button listen = row.findViewById(R.id.skipAnalysisListen);
            Button jump = row.findViewById(R.id.skipAnalysisJump);
            String ruleName = occurrence.ruleId;
            for (SkipRule candidate : rules) {
                if (candidate.id.equals(occurrence.ruleId)) {
                    ruleName = candidate.name;
                    break;
                }
            }
            String start = formatTime(occurrence.startMs);
            String end = formatTime(occurrence.endMs);
            rule.setText(getString(R.string.audio_skip_playback_rule, ruleName));
            range.setText(getString(R.string.audio_skip_playback_range, start, end));
            quality.setText(getString(R.string.audio_skip_playback_match_quality,
                    Math.round(occurrence.score * 100)));
            row.setContentDescription(getString(
                    R.string.audio_skip_playback_detected_with_quality_accessibility,
                    start, end, Math.round(occurrence.score * 100)));
            listen.setOnClickListener(v -> seekTo(occurrence.startMs, true));
            jump.setOnClickListener(v -> seekTo(occurrence.endMs, false));
            skipAnalysisRows.addView(row);
        }
        for (SkipDetection detection : snapshot.detections) {
            View row = getLayoutInflater().inflate(R.layout.skip_analysis_diagnostic_row,
                    skipAnalysisRows, false);
            TextView rule = row.findViewById(R.id.skipAnalysisDiagnosticRule);
            TextView details = row.findViewById(R.id.skipAnalysisDiagnosticDetails);
            final SkipRule matchedRule = findRuleById(rules, detection.ruleId);
            String ruleName = matchedRule != null ? matchedRule.name : detection.ruleId;
            String time = formatTime(detection.timeMs);
            String role = detection.marker == SkipMarker.START
                    ? getString(R.string.audio_skip_playback_start_marker)
                    : getString(R.string.audio_skip_playback_end_marker);
            String reason = getString(diagnosticReason(detection.reason));
            rule.setText(getString(R.string.audio_skip_playback_rule, ruleName));
            details.setText(detection.reason == SkipDetection.Reason.FALLBACK
                    ? getString(R.string.audio_skip_playback_diagnostic_fallback, time,
                    formatTime(detection.endMs), role, reason)
                    : getString(R.string.audio_skip_playback_diagnostic, time, role, reason));
            row.setContentDescription(details.getText());
            final SkipMarker targetMarker = missingMarkerTarget(detection, matchedRule);
            if (targetMarker != null && media != null && skipSourceUri != null
                    && media.getItem() != null && media.getItem().getFeed() != null) {
                Button action = row.findViewById(R.id.skipAnalysisDiagnosticAction);
                action.setText(targetMarker == SkipMarker.END
                        ? R.string.audio_skip_playback_add_end_marker
                        : R.string.audio_skip_playback_add_start_marker);
                action.setVisibility(View.VISIBLE);
                action.setOnClickListener(v -> openMissingMarkerEditor(matchedRule, detection, targetMarker));
            }
            skipAnalysisRows.addView(row);
        }
    }

    @Nullable
    private static SkipRule findRuleById(List<SkipRule> rules, String ruleId) {
        for (SkipRule candidate : rules) {
            if (candidate.id.equals(ruleId)) {
                return candidate;
            }
        }
        return null;
    }

    @Nullable
    static SkipMarker missingMarkerTarget(SkipDetection detection, @Nullable SkipRule rule) {
        if (detection == null || rule == null || rule.type != SkipRule.Type.BETWEEN) {
            return null;
        }
        if (detection.reason == SkipDetection.Reason.MISSING_END
                || detection.reason == SkipDetection.Reason.FALLBACK) {
            return SkipMarker.END;
        }
        if (detection.reason == SkipDetection.Reason.MISSING_START) {
            return SkipMarker.START;
        }
        return null;
    }

    private void openMissingMarkerEditor(SkipRule rule, SkipDetection detection, SkipMarker targetMarker) {
        final Activity activity = getActivity();
        final FeedMedia capturedMedia = media;
        final Uri sourceUri = skipSourceUri;
        if (activity == null || capturedMedia == null || sourceUri == null
                || capturedMedia.getItem() == null || capturedMedia.getItem().getFeed() == null) {
            return;
        }
        final long feedId = capturedMedia.getItem().getFeed().getId();
        final long episodeId = capturedMedia.getItem().getId();
        PlaybackController.bindToMedia3Service(activity, controller -> {
            long currentPosition = Math.max(0, controller.getCurrentPosition());
            long duration = Math.max(controller.getDuration(), capturedMedia.getDuration());
            long initialPosition = AudioSkipRulesActivity.resolveMissingMarkerPosition(
                    targetMarker, detection.timeMs, currentPosition,
                    rule.minDurationMs, rule.maxDurationMs, duration);
            controller.pause();
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                Intent intent = AudioSkipRulesActivity.createEditRuleMarkerIntent(
                        activity, feedId, rule.id, targetMarker, episodeId, sourceUri, initialPosition, duration);
                if (isAdded()) {
                    dismissAllowingStateLoss();
                }
                activity.startActivity(intent);
            });
        });
    }

    private void retrySkipAnalysis() {
        if (media == null || skipSourceUri == null || skipFeedId == null
                || skipEpisodeId == null || media.getDuration() <= 0) {
            return;
        }
        skipAnalysisRetry.setEnabled(false);
        FeedMedia capturedMedia = media;
        if (!SkipStreamingSource.isStreaming(skipSourceUri)) {
            SkipManager.getInstance(requireContext()).retryAnalysis(skipFeedId, skipEpisodeId, skipSourceUri,
                    capturedMedia.getDuration(), 0, SkipPriority.HIGH);
            return;
        }
        PlaybackController.bindToMedia3Service(getActivity(), controller -> {
            if (getActivity() != null && this.media == capturedMedia) {
                SkipManager.getInstance(requireContext()).retryAnalysis(skipFeedId, skipEpisodeId, skipSourceUri,
                        capturedMedia.getDuration(), Math.max(0, controller.getCurrentPosition()),
                        SkipPriority.HIGH);
            }
        });
    }

    private int diagnosticReason(SkipDetection.Reason reason) {
        switch (reason) {
            case MISSING_END:
                return R.string.audio_skip_playback_reason_missing_end;
            case MISSING_START:
                return R.string.audio_skip_playback_reason_missing_start;
            case TOO_SHORT:
                return R.string.audio_skip_playback_reason_too_short;
            case TOO_LONG:
                return R.string.audio_skip_playback_reason_too_long;
            case REPLACED_START:
                return R.string.audio_skip_playback_reason_replaced_start;
            case FALLBACK:
                return R.string.audio_skip_playback_reason_fallback;
            case PENDING:
            default:
                return R.string.audio_skip_playback_reason_pending;
        }
    }

    private String formatTime(long timeMs) {
        return Converter.getDurationStringLong((int) timeMs);
    }

    private void seekTo(long positionMs, boolean play) {
        PlaybackController.bindToMedia3Service(getActivity(), controller -> {
            controller.seekTo(positionMs);
            if (play && !controller.isPlaying()) {
                controller.play();
            }
        });
    }

    @Override
    public void onStart() {
        super.onStart();
        EventBus.getDefault().register(this);
        castStateListener = new CastStateListener(requireContext()) {
            @Override
            public void onSessionStartedOrEnded() {
                if (getActivity() != null) {
                    getActivity().runOnUiThread(() -> {
                        if (isAdded() && isResumed()) {
                            observeSkipAnalysis();
                        }
                    });
                }
            }
        };
        loadMediaInfo(false);
    }

    @Override
    public void onStop() {
        super.onStop();
        skipSourceGeneration++;

        if (disposable != null) {
            disposable.dispose();
        }
        if (skipSubscription != null) {
            skipSubscription.close();
            skipSubscription = null;
        }
        if (castStateListener != null) {
            castStateListener.destroy();
            castStateListener = null;
        }
        EventBus.getDefault().unregister(this);
    }

    @Override
    public void onDestroyView() {
        skipSourceGeneration++;
        if (skipSubscription != null) {
            skipSubscription.close();
            skipSubscription = null;
        }
        skipAnalysisRows = null;
        skipAnalysisStatus = null;
        super.onDestroyView();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onPlayerStatusEvent(PlayerStatusEvent event) {
        loadMediaInfo(false);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onEventMainThread(PlaybackPositionEvent event) {
        updateChapterSelection(getCurrentChapter(media, event.getPosition()), false);
        adapter.notifyTimeChanged(event.getPosition());
    }

    private int getCurrentChapter(FeedMedia media, int position) {
        if (media == null) {
            return -1;
        }
        return Chapter.getAfterPosition(media.getChapters(), position);
    }

    private void loadMediaInfo(boolean forceRefresh) {
        if (disposable != null) {
            disposable.dispose();
        }
        disposable = Maybe.create(emitter -> {
            FeedMedia media = DBReader.getFeedMedia(PlaybackPreferences.getCurrentlyPlayingFeedMediaId());
            if (media != null) {
                ChapterUtils.loadChapters(media, getContext(), forceRefresh);
                emitter.onSuccess(media);
            } else {
                emitter.onComplete();
            }
        })
        .subscribeOn(Schedulers.computation())
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(media -> onMediaChanged((FeedMedia) media),
                error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    private void onMediaChanged(FeedMedia media) {
        if (skipSubscription != null) {
            skipSubscription.close();
            skipSubscription = null;
        }
        this.media = media;
        focusedChapter = -1;
        if (adapter == null) {
            return;
        }
        progressBar.setVisibility(View.GONE);
        adapter.setMedia(media);
        swipeRefreshLayout.setRefreshing(false);
        swipeRefreshLayout.setEnabled(media.getItem() != null
                && !TextUtils.isEmpty(media.getItem().getPodcastIndexChapterUrl()));
        int positionOfCurrentChapter = getCurrentChapter(media, media.getPosition());
        updateChapterSelection(positionOfCurrentChapter, true);
        observeSkipAnalysis();
    }

    private void updateChapterSelection(int position, boolean scrollTo) {
        if (adapter == null) {
            return;
        }

        if (position != -1 && focusedChapter != position) {
            focusedChapter = position;
            adapter.notifyChapterChanged(focusedChapter);
            if (scrollTo && (layoutManager.findFirstCompletelyVisibleItemPosition() >= position
                    || layoutManager.findLastCompletelyVisibleItemPosition() <= position)) {
                layoutManager.scrollToPositionWithOffset(position, 100);
            }
        }
    }
}
