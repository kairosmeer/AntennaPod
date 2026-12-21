package de.danoeh.antennapod.ui.screen.chapter;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDialogFragment;
import androidx.appcompat.widget.PopupMenu;
import androidx.media3.common.DeviceInfo;
import androidx.media3.common.MediaItem;
import androidx.media3.session.MediaController;
import androidx.recyclerview.widget.ConcatAdapter;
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
import de.danoeh.antennapod.playback.base.MediaItemAdapter;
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
import de.danoeh.antennapod.playback.service.skip.SkipSample;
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
    private static final int MENU_EDIT_START_MARKER = 1;
    private static final int MENU_EDIT_END_MARKER = 2;
    private static final int MENU_OPEN_RULE_SETTINGS = 3;
    private ChaptersListAdapter adapter;
    private SkipAnalysisHeaderAdapter skipHeaderAdapter;
    private Disposable disposable;
    private int focusedChapter = -1;
    private FeedMedia media;
    private LinearLayoutManager layoutManager;
    private ProgressBar progressBar;
    private TextView emptyView;
    private SwipeRefreshLayout swipeRefreshLayout;
    private SkipSubscription skipSubscription;
    private Uri skipSourceUri;
    private String skipFeedId;
    private String skipEpisodeId;
    private long skipAnalysisDuration;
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
        progressBar = root.findViewById(R.id.progLoading);
        emptyView = root.findViewById(R.id.emptyView);
        RecyclerView recyclerView = root.findViewById(R.id.recyclerView);
        recyclerView.setHasFixedSize(false);
        layoutManager = new LinearLayoutManager(getActivity());
        recyclerView.setLayoutManager(layoutManager);
        recyclerView.addItemDecoration(new DividerItemDecoration(recyclerView.getContext(),
                layoutManager.getOrientation()));

        skipHeaderAdapter = new SkipAnalysisHeaderAdapter();
        adapter = new ChaptersListAdapter(getActivity(), pos -> {
            Chapter chapter = adapter.getItem(pos);
            new PlaybackServiceStarter(getActivity(), media).withStartPosition(chapter.getStart()).start();
            updateChapterSelection(pos, true);
        });
        recyclerView.setAdapter(new ConcatAdapter(skipHeaderAdapter, adapter));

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
        skipAnalysisDuration = 0;
        if (skipHeaderAdapter == null) {
            return;
        }
        skipHeaderAdapter.clear();
        updateEmptyState();
        if (media == null || media.getItem() == null || media.getItem().getFeed() == null) {
            return;
        }
        skipFeedId = String.valueOf(media.getItem().getFeed().getId());
        skipEpisodeId = String.valueOf(media.getItem().getId());
        if (skipFeedId == null || skipFeedId.isEmpty() || skipEpisodeId == null || skipEpisodeId.isEmpty()) {
            return;
        }
        final FeedMedia observedMedia = media;
        PlaybackController.bindToMedia3Service(getActivity(), controller -> {
            Uri sourceUri = getCurrentSkipSource(controller, observedMedia);
            long duration = resolveSkipDuration(controller, observedMedia);
            if (getActivity() != null) {
                getActivity().runOnUiThread(() -> {
                    if (!isAdded() || skipHeaderAdapter == null || generation != skipSourceGeneration
                            || this.media == null || this.media.getId() != observedMedia.getId()) {
                        return;
                    }
                    if (sourceUri == null) {
                        List<SkipRule> rules = SkipManager.getInstance(requireContext()).getRules(skipFeedId);
                        skipHeaderAdapter.showNoAudio(!rules.isEmpty(), rules);
                        updateEmptyState();
                        return;
                    }
                    observeSkipSnapshot(generation, observedMedia, sourceUri, duration);
                });
            }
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

    static boolean hasSkipContent(@Nullable SkipAnalysisSnapshot snapshot, List<SkipRule> rules) {
        if (rules != null && !rules.isEmpty()) {
            return true;
        }
        if (snapshot == null || snapshot.status == SkipAnalysisStatus.NOT_ANALYZED) {
            return false;
        }
        if (!snapshot.occurrences.isEmpty() || !snapshot.detections.isEmpty()) {
            return true;
        }
        return snapshot.status != SkipAnalysisStatus.NO_MATCHES;
    }

    private void updateEmptyState() {
        if (emptyView == null || adapter == null || skipHeaderAdapter == null) {
            return;
        }
        boolean showEmpty = media != null && adapter.getItemCount() == 0
                && skipHeaderAdapter.getItemCount() == 0;
        emptyView.setVisibility(showEmpty ? View.VISIBLE : View.GONE);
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
        skipSourceUri = sourceUri;
        skipAnalysisDuration = Math.max(durationMs, 0);
        SkipManager manager = SkipManager.getInstance(requireContext());
        if (!SkipStreamingSource.isStreaming(sourceUri)) {
            manager.restoreAnalysis(skipFeedId, skipEpisodeId, sourceUri, skipAnalysisDuration);
        }
        SkipAnalysisSnapshot initialSnapshot = manager.getSnapshot(skipFeedId, skipEpisodeId);
        if (matchesSource(initialSnapshot, sourceUri)) {
            displaySkipAnalysis(initialSnapshot);
        }
        final String observedFeedId = skipFeedId;
        final String observedEpisodeId = skipEpisodeId;
        skipSubscription = manager.observe(skipFeedId, skipEpisodeId, snapshot -> {
            if (getActivity() != null) {
                getActivity().runOnUiThread(() -> {
                    if (isAdded() && skipHeaderAdapter != null && generation == skipSourceGeneration
                            && this.media != null && this.media.getId() == media.getId()
                            && observedFeedId.equals(snapshot.feedId)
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
        if (skipHeaderAdapter == null || getContext() == null) {
            return;
        }
        if (snapshot.durationMs > skipAnalysisDuration) {
            skipAnalysisDuration = snapshot.durationMs;
        }
        List<SkipRule> rules = skipFeedId == null ? Collections.emptyList()
                : SkipManager.getInstance(requireContext()).getRules(skipFeedId);
        skipHeaderAdapter.showSnapshot(hasSkipContent(snapshot, rules), snapshot, rules);
        updateEmptyState();
    }

    private void bindSkipAnalysis(HeaderHolder holder, SkipAnalysisSnapshot snapshot,
                                  List<SkipRule> rules, boolean retryDisabled) {
        holder.rows.removeAllViews();
        boolean isError = snapshot.status == SkipAnalysisStatus.ERROR;
        holder.retry.setVisibility(isError ? View.VISIBLE : View.GONE);
        holder.retry.setEnabled(isError && !retryDisabled);
        String status = formatAnalysisStatus(holder.itemView.getContext(), snapshot);
        holder.status.setText(status);
        LayoutInflater inflater = LayoutInflater.from(holder.itemView.getContext());
        for (SkipOccurrence occurrence : snapshot.occurrences) {
            View row = inflater.inflate(R.layout.skip_analysis_row, holder.rows, false);
            SkipRule matched = findRuleById(rules, occurrence.ruleId);
            String ruleName = matched != null ? matched.name : occurrence.ruleId;
            String start = formatTime(occurrence.startMs);
            String end = formatTime(occurrence.endMs);
            TextView rule = row.findViewById(R.id.skipAnalysisRule);
            rule.setText(getString(R.string.audio_skip_playback_rule, ruleName));
            TextView range = row.findViewById(R.id.skipAnalysisRange);
            range.setText(getString(R.string.audio_skip_playback_range, start, end));
            TextView quality = row.findViewById(R.id.skipAnalysisMatchQuality);
            quality.setText(formatMatchQuality(holder.itemView.getContext(), occurrence));
            row.setContentDescription(formatOccurrenceAccessibility(
                    holder.itemView.getContext(), occurrence, start, end));
            Button listen = row.findViewById(R.id.skipAnalysisListen);
            listen.setOnClickListener(v -> seekTo(occurrence.startMs, true));
            Button jump = row.findViewById(R.id.skipAnalysisJump);
            jump.setOnClickListener(v -> seekTo(occurrence.endMs, false));
            Button edit = row.findViewById(R.id.skipAnalysisEdit);
            if (matched != null && media != null && skipSourceUri != null
                    && media.getItem() != null && media.getItem().getFeed() != null) {
                edit.setVisibility(View.VISIBLE);
                edit.setOnClickListener(v -> onEditOccurrenceClicked(v, matched, occurrence));
            } else {
                edit.setVisibility(View.GONE);
            }
            holder.rows.addView(row);
        }
        for (SkipDetection detection : snapshot.detections) {
            View row = inflater.inflate(R.layout.skip_analysis_diagnostic_row, holder.rows, false);
            final SkipRule matchedRule = findRuleById(rules, detection.ruleId);
            String ruleName = matchedRule != null ? matchedRule.name : detection.ruleId;
            String time = formatTime(detection.timeMs);
            String role = detection.marker == SkipMarker.START
                    ? getString(R.string.audio_skip_playback_start_marker)
                    : getString(R.string.audio_skip_playback_end_marker);
            String reason = getString(diagnosticReason(detection.reason));
            TextView rule = row.findViewById(R.id.skipAnalysisDiagnosticRule);
            rule.setText(getString(R.string.audio_skip_playback_rule, ruleName));
            TextView details = row.findViewById(R.id.skipAnalysisDiagnosticDetails);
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
            holder.rows.addView(row);
        }
    }

    static String formatAnalysisStatus(Context context, SkipAnalysisSnapshot snapshot) {
        if (snapshot.status == SkipAnalysisStatus.ANALYZING) {
            int percent = snapshot.getCoveragePercent();
            if (percent > 0) {
                return snapshot.occurrences.isEmpty()
                        ? context.getString(R.string.audio_skip_playback_analyzing_progress, percent)
                        : context.getString(R.string.audio_skip_playback_analyzing_progress_with_skips,
                                percent, snapshot.occurrences.size());
            }
            return snapshot.occurrences.isEmpty()
                    ? context.getString(R.string.audio_skip_playback_analyzing)
                    : context.getString(R.string.audio_skip_playback_analyzing_with_skips,
                            snapshot.occurrences.size());
        } else if (snapshot.status == SkipAnalysisStatus.WAITING_FOR_AUDIO) {
            return snapshot.error != null
                    ? context.getString(R.string.audio_skip_playback_waiting_for_audio_details, snapshot.error)
                    : snapshot.occurrences.isEmpty()
                    ? context.getString(R.string.audio_skip_playback_waiting_for_audio)
                    : context.getString(R.string.audio_skip_playback_waiting_with_skips,
                            snapshot.occurrences.size());
        } else if (snapshot.status == SkipAnalysisStatus.WINDOW_READY) {
            return snapshot.occurrences.isEmpty() && !snapshot.detections.isEmpty()
                    ? context.getString(R.string.audio_skip_playback_diagnostics_only,
                            snapshot.detections.size())
                    : context.getString(R.string.audio_skip_playback_window_ready, snapshot.occurrences.size());
        } else if (snapshot.status == SkipAnalysisStatus.DOWNLOAD_REQUIRED) {
            return context.getString(R.string.audio_skip_playback_download_required);
        } else if (snapshot.status == SkipAnalysisStatus.READY) {
            return snapshot.occurrences.isEmpty()
                    ? context.getString(R.string.audio_skip_playback_diagnostics_only,
                            snapshot.detections.size())
                    : context.getString(R.string.audio_skip_playback_ready, snapshot.occurrences.size());
        } else if (snapshot.status == SkipAnalysisStatus.NO_MATCHES) {
            return snapshot.detections.isEmpty()
                    ? context.getString(R.string.audio_skip_playback_no_matches)
                    : context.getString(R.string.audio_skip_playback_diagnostics_only,
                            snapshot.detections.size());
        } else if (snapshot.status == SkipAnalysisStatus.ERROR) {
            return snapshot.error == null
                    ? context.getString(R.string.audio_skip_playback_error)
                    : context.getString(R.string.audio_skip_playback_error_details, snapshot.error);
        }
        return context.getString(R.string.audio_skip_playback_not_analyzed);
    }

    static String formatMatchQuality(Context context, SkipOccurrence occurrence) {
        if (occurrence.hasEndScore()) {
            return context.getString(R.string.audio_skip_playback_match_quality_pair,
                    Math.round(occurrence.startScore * 100),
                    Math.round(occurrence.endScore * 100));
        }
        return context.getString(R.string.audio_skip_playback_match_quality,
                Math.round(occurrence.score * 100));
    }

    static String formatOccurrenceAccessibility(Context context, SkipOccurrence occurrence,
                                                String start, String end) {
        if (occurrence.hasEndScore()) {
            return context.getString(
                    R.string.audio_skip_playback_detected_with_pair_quality_accessibility,
                    start, end,
                    Math.round(occurrence.startScore * 100),
                    Math.round(occurrence.endScore * 100));
        }
        return context.getString(
                R.string.audio_skip_playback_detected_with_quality_accessibility,
                start, end, Math.round(occurrence.score * 100));
    }

    static Intent createOccurrenceEditIntent(Context context, long feedId, SkipRule rule,
                                             SkipOccurrence occurrence, @Nullable SkipMarker targetMarker,
                                             long episodeId, Uri episodeUri,
                                             long currentPositionMs, long durationMs) {
        if (targetMarker == null) {
            return AudioSkipRulesActivity.createEditRuleIntent(
                    context, feedId, rule.id, episodeId, episodeUri, currentPositionMs, durationMs);
        }
        if (targetMarker == SkipMarker.START) {
            long selectionStart = occurrence.startMs;
            long selectionEnd = resolveStartMarkerEnd(rule, occurrence);
            boolean hasRange = selectionEnd > selectionStart;
            return AudioSkipRulesActivity.createEditRuleMarkerIntent(
                    context, feedId, rule.id, SkipMarker.START, episodeId, episodeUri,
                    occurrence.startMs, durationMs,
                    hasRange ? selectionStart : -1,
                    hasRange ? selectionEnd : -1,
                    occurrence.startSampleId);
        }
        boolean hasEndRange = occurrence.hasEndScore()
                && occurrence.endMarkerStartMs >= 0
                && occurrence.endMs > occurrence.endMarkerStartMs;
        String replaceSampleId = rule.useStartAsEnd ? null : occurrence.endSampleId;
        return AudioSkipRulesActivity.createEditRuleMarkerIntent(
                context, feedId, rule.id, SkipMarker.END, episodeId, episodeUri,
                occurrence.endMs, durationMs,
                hasEndRange ? occurrence.endMarkerStartMs : -1,
                hasEndRange ? occurrence.endMs : -1,
                replaceSampleId);
    }

    private static long resolveStartMarkerEnd(SkipRule rule, SkipOccurrence occurrence) {
        if (occurrence.startMarkerEndMs > occurrence.startMs) {
            return occurrence.startMarkerEndMs;
        }
        if (occurrence.startSampleId != null) {
            for (SkipSample sample : rule.samples) {
                if (occurrence.startSampleId.equals(sample.id)) {
                    return occurrence.startMs + sample.durationMs;
                }
            }
        }
        return -1;
    }

    private void onEditOccurrenceClicked(View anchor, SkipRule rule, SkipOccurrence occurrence) {
        if (rule.type != SkipRule.Type.BETWEEN) {
            openOccurrenceEditor(rule, occurrence, SkipMarker.START);
            return;
        }
        createEditOccurrenceMenu(anchor, rule, occurrence).show();
    }

    PopupMenu createEditOccurrenceMenu(View anchor, SkipRule rule, SkipOccurrence occurrence) {
        PopupMenu popup = new PopupMenu(anchor.getContext(), anchor);
        popup.getMenu().add(0, MENU_EDIT_START_MARKER, 0, R.string.audio_skip_playback_edit_start_marker);
        popup.getMenu().add(0, MENU_EDIT_END_MARKER, 1, R.string.audio_skip_playback_edit_end_marker);
        popup.getMenu().add(0, MENU_OPEN_RULE_SETTINGS, 2, R.string.audio_skip_playback_open_rule_settings);
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == MENU_EDIT_START_MARKER) {
                openOccurrenceEditor(rule, occurrence, SkipMarker.START);
                return true;
            } else if (id == MENU_EDIT_END_MARKER) {
                openOccurrenceEditor(rule, occurrence, SkipMarker.END);
                return true;
            } else if (id == MENU_OPEN_RULE_SETTINGS) {
                openOccurrenceEditor(rule, occurrence, null);
                return true;
            }
            return false;
        });
        return popup;
    }

    private void openOccurrenceEditor(SkipRule rule, SkipOccurrence occurrence, @Nullable SkipMarker targetMarker) {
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
            long duration = resolveSkipDuration(controller, capturedMedia);
            if (targetMarker != null) {
                controller.pause();
            }
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                Intent intent = createOccurrenceEditIntent(activity, feedId, rule, occurrence,
                        targetMarker, episodeId, sourceUri, currentPosition, duration);
                if (isAdded()) {
                    dismissAllowingStateLoss();
                }
                activity.startActivity(intent);
            });
        });
    }

    private void openManageRules() {
        final Activity activity = getActivity();
        final FeedMedia capturedMedia = media;
        if (activity == null || capturedMedia == null
                || capturedMedia.getItem() == null || capturedMedia.getItem().getFeed() == null) {
            return;
        }
        final long feedId = capturedMedia.getItem().getFeed().getId();
        final long episodeId = capturedMedia.getItem().getId();
        PlaybackController.bindToMedia3Service(activity, controller -> {
            Uri sourceUri = getCurrentSkipSource(controller, capturedMedia);
            long currentPosition = Math.max(0, controller.getCurrentPosition());
            long duration = resolveSkipDuration(controller, capturedMedia);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                Intent intent = AudioSkipRulesActivity.createRulesListIntent(
                        activity, feedId, episodeId, sourceUri, currentPosition, duration);
                if (isAdded()) {
                    dismissAllowingStateLoss();
                }
                activity.startActivity(intent);
            });
        });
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
        long duration = media == null ? 0 : Math.max(skipAnalysisDuration, media.getDuration());
        if (media == null || skipSourceUri == null || skipFeedId == null
                || skipEpisodeId == null || duration <= 0) {
            return;
        }
        if (skipHeaderAdapter != null) {
            skipHeaderAdapter.disableRetry();
        }
        FeedMedia capturedMedia = media;
        if (!SkipStreamingSource.isStreaming(skipSourceUri)) {
            SkipManager.getInstance(requireContext()).retryAnalysis(skipFeedId, skipEpisodeId, skipSourceUri,
                    duration, 0, SkipPriority.HIGH);
            return;
        }
        PlaybackController.bindToMedia3Service(getActivity(), controller -> {
            long effectiveDuration = Math.max(duration, resolveSkipDuration(controller, capturedMedia));
            if (getActivity() != null && this.media != null
                    && this.media.getId() == capturedMedia.getId() && effectiveDuration > 0) {
                SkipManager.getInstance(requireContext()).retryAnalysis(skipFeedId, skipEpisodeId, skipSourceUri,
                        effectiveDuration, Math.max(0, controller.getCurrentPosition()),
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
        final Activity activity = getActivity();
        final FeedMedia targetMedia = media;
        if (activity == null) {
            return;
        }
        PlaybackController.bindToMedia3Service(activity, controller -> {
            if (controller.getCurrentMediaItem() != null
                    && (targetMedia == null
                    || String.valueOf(targetMedia.getId()).equals(controller.getCurrentMediaItem().mediaId))) {
                controller.seekTo(positionMs);
                if (play && !controller.isPlaying()) {
                    controller.play();
                }
            } else if (targetMedia != null) {
                if (play) {
                    new PlaybackServiceStarter(activity, targetMedia)
                            .withStartPosition(positionMs)
                            .start();
                } else {
                    controller.setMediaItem(MediaItemAdapter.fromMediaIdStub(targetMedia.getId()), positionMs);
                    controller.prepare();
                }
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
        skipHeaderAdapter = null;
        emptyView = null;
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
        boolean mediaChanged = this.media == null || this.media.getId() != media.getId();
        boolean resubscribe = shouldResubscribeSkipAnalysis(media, mediaChanged);
        if (resubscribe && skipSubscription != null) {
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
        if (resubscribe) {
            observeSkipAnalysis();
        }
        updateChapterSelection(positionOfCurrentChapter, true);
        updateEmptyState();
    }

    private boolean shouldResubscribeSkipAnalysis(FeedMedia updatedMedia, boolean mediaChanged) {
        if (mediaChanged || skipSubscription == null || skipSourceUri == null) {
            return true;
        }
        return shouldResubscribeSkipAnalysisSource(updatedMedia, skipSourceUri);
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

    private void updateChapterSelection(int position, boolean scrollTo) {
        if (adapter == null) {
            return;
        }

        if (position != -1 && focusedChapter != position) {
            focusedChapter = position;
            adapter.notifyChapterChanged(focusedChapter);
            int headerCount = skipHeaderAdapter == null ? 0 : skipHeaderAdapter.getItemCount();
            int adapterPosition = position + headerCount;
            if (scrollTo && (layoutManager.findFirstCompletelyVisibleItemPosition() >= adapterPosition
                    || layoutManager.findLastCompletelyVisibleItemPosition() <= adapterPosition)) {
                layoutManager.scrollToPositionWithOffset(adapterPosition, 100);
            }
        }
    }

    private static final class HeaderHolder extends RecyclerView.ViewHolder {
        final LinearLayout rows;
        final TextView status;
        final Button retry;
        final Button manageRules;

        HeaderHolder(@NonNull View itemView) {
            super(itemView);
            rows = itemView.findViewById(R.id.skipAnalysisRows);
            status = itemView.findViewById(R.id.skipAnalysisStatus);
            retry = itemView.findViewById(R.id.skipAnalysisRetry);
            manageRules = itemView.findViewById(R.id.skipAnalysisManageRules);
        }
    }

    private final class SkipAnalysisHeaderAdapter extends RecyclerView.Adapter<HeaderHolder> {
        private boolean visible;
        private SkipAnalysisSnapshot snapshot = SkipAnalysisSnapshot.notAnalyzed("", "");
        private List<SkipRule> rules = Collections.emptyList();
        private boolean noAudio;
        private boolean retryDisabled;

        void clear() {
            noAudio = false;
            retryDisabled = false;
            snapshot = SkipAnalysisSnapshot.notAnalyzed("", "");
            rules = Collections.emptyList();
            updateVisibility(false);
        }

        void showNoAudio(boolean show, List<SkipRule> currentRules) {
            noAudio = true;
            retryDisabled = false;
            snapshot = SkipAnalysisSnapshot.notAnalyzed("", "");
            rules = currentRules;
            updateVisibility(show);
        }

        void showSnapshot(boolean show, SkipAnalysisSnapshot currentSnapshot, List<SkipRule> currentRules) {
            noAudio = false;
            retryDisabled = false;
            snapshot = currentSnapshot;
            rules = currentRules;
            updateVisibility(show);
        }

        void disableRetry() {
            retryDisabled = true;
            if (visible) {
                notifyItemChanged(0);
            }
        }

        private void updateVisibility(boolean show) {
            if (visible && !show) {
                visible = false;
                notifyItemRemoved(0);
            } else if (!visible && show) {
                visible = true;
                notifyItemInserted(0);
            } else if (visible) {
                notifyItemChanged(0);
            }
        }

        @NonNull
        @Override
        public HeaderHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.skip_analysis_section, parent, false);
            return new HeaderHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull HeaderHolder holder, int position) {
            holder.retry.setOnClickListener(v -> retrySkipAnalysis());
            boolean canManageRules = media != null && media.getItem() != null
                    && media.getItem().getFeed() != null;
            holder.manageRules.setVisibility(canManageRules ? View.VISIBLE : View.GONE);
            holder.manageRules.setOnClickListener(v -> openManageRules());
            if (noAudio) {
                holder.rows.removeAllViews();
                holder.status.setText(R.string.audio_skip_playback_no_audio);
                holder.retry.setVisibility(View.GONE);
                return;
            }
            bindSkipAnalysis(holder, snapshot, rules, retryDisabled);
        }

        @Override
        public int getItemCount() {
            return visible ? 1 : 0;
        }
    }
}
