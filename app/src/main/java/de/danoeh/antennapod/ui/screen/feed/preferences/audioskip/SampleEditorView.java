package de.danoeh.antennapod.ui.screen.feed.preferences.audioskip;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.inputmethod.EditorInfo;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.ColorUtils;
import androidx.core.util.Consumer;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.playback.service.skip.SkipManager;
import de.danoeh.antennapod.playback.service.skip.SkipMarker;
import de.danoeh.antennapod.playback.service.skip.SkipPreviewPlayer;
import de.danoeh.antennapod.playback.service.skip.SkipRule;
import de.danoeh.antennapod.playback.service.skip.SkipSample;
import de.danoeh.antennapod.playback.service.skip.SkipSampleCallback;
import de.danoeh.antennapod.playback.service.skip.SkipStreamingSource;
import de.danoeh.antennapod.playback.service.skip.SkipTask;
import de.danoeh.antennapod.playback.service.skip.SkipWaveform;
import de.danoeh.antennapod.playback.service.skip.SkipWaveformCallback;
import de.danoeh.antennapod.storage.database.DBReader;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

@SuppressLint("ViewConstructor")
public final class SampleEditorView extends LinearLayout {
    public static final String EXTRA_MARKER = "marker";
    private static final long DRAG_WAVEFORM_DEBOUNCE_MS = 180;
    private static final int WAVEFORM_POINTS = 320;
    private static final long SEEK_STEP_MS = 5_000;
    private static final long END_PREVIEW_PREROLL_MS = 1_500;
    private static final long CURSOR_POLL_MS = 33;

    private final long feedId;
    private final SkipMarker marker;
    private final int replaceIndex;
    private final Consumer<SkipSampleResult> onSaved;
    private final Runnable onCancel;
    private final long preferredEpisodeId;
    private final String preferredEpisodeUri;
    private final long preferredPosition;
    private final long preferredDuration;
    private final SkipManager manager;
    private final WaveformView waveformView;
    private final View episodeCard;
    private final Spinner episodeSpinner;
    private final SeekBar windowPosition;
    private final TextView cursorTimeLabel;
    private final TextView selectionDurationLabel;
    private final TextView zoomLabel;
    private final TextView scrubberStartLabel;
    private final TextView scrubberEndLabel;
    private final LinearProgressIndicator waveformProgress;
    private final TextView status;
    private final EditText startLabel;
    private final EditText endLabel;
    private final MaterialButton loop;
    private final MaterialButton play;
    private final MaterialButton zoomIn;
    private final MaterialButton zoomOut;
    private final Button save;
    private final List<EpisodeInfo> episodes = new ArrayList<>();
    private final Handler previewHandler = new Handler(Looper.getMainLooper());
    private final Handler waveformHandler = new Handler(Looper.getMainLooper());
    private final Runnable debouncedWaveformLoad = this::loadWaveform;
    private Disposable episodesTask;
    private SkipTask waveformTask;
    private SkipTask sampleTask;
    private Player mediaPlayer;
    private EpisodeInfo episode;
    private long episodeDuration;
    private long windowStart;
    private long windowLength;
    private long selectionStart;
    private long selectionEnd;
    private long playbackCursor;
    private boolean destroyed;
    private boolean waveformLoading;
    private boolean updatingInputs;
    private boolean pendingInput;
    private boolean pendingStartEdit;
    private boolean playerPrepared;
    private boolean playbackRequested;
    private boolean scrubberDragging;
    private boolean keyboardVisible;
    private int fineStep = 100;
    private int waveformGeneration;
    private int sampleGeneration;

    public SampleEditorView(Context context, long feedId, SkipRule rule, SkipMarker marker, int replaceIndex,
                            long preferredEpisodeId, String preferredEpisodeUri, long preferredPosition,
                            long preferredDuration,
                            Consumer<SkipSampleResult> onSaved, Runnable onCancel) {
        super(context);
        this.feedId = feedId;
        this.marker = marker;
        this.replaceIndex = replaceIndex;
        this.onSaved = onSaved;
        this.onCancel = onCancel;
        this.preferredEpisodeId = preferredEpisodeId;
        this.preferredEpisodeUri = preferredEpisodeUri;
        this.preferredPosition = preferredPosition;
        this.preferredDuration = preferredDuration;
        manager = SkipManager.getInstance(context);
        setOrientation(VERTICAL);
        setPadding(dp(16), dp(12), dp(16), dp(24));
        LayoutInflater.from(context).inflate(R.layout.audio_skip_sample_editor, this, true);

        episodeCard = findViewById(R.id.audioSkipEpisodeCard);
        episodeSpinner = findViewById(R.id.audioSkipSampleEpisode);
        cursorTimeLabel = findViewById(R.id.audioSkipCursorTime);
        selectionDurationLabel = findViewById(R.id.audioSkipSelectionDuration);
        zoomLabel = findViewById(R.id.audioSkipZoomLabel);
        scrubberStartLabel = findViewById(R.id.audioSkipScrubberStart);
        scrubberEndLabel = findViewById(R.id.audioSkipScrubberEnd);
        waveformProgress = findViewById(R.id.audioSkipWaveformProgress);
        status = findViewById(R.id.audioSkipSampleStatus);
        waveformView = new WaveformView(context);
        FrameLayout waveformContainer = findViewById(R.id.audioSkipWaveformContainer);
        waveformContainer.addView(waveformView, new FrameLayout.LayoutParams(-1, -1));
        windowPosition = findViewById(R.id.audioSkipWindowPosition);
        windowPosition.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && commitPendingInput()) {
                    scrubEpisodePosition(progress, scrubberDragging);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                scrubberDragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                scrubberDragging = false;
                if (episode != null) {
                    if (mediaPlayer != null && playerPrepared) {
                        mediaPlayer.seekTo(playbackCursor);
                    }
                    loadWaveformNow();
                }
            }
        });
        startLabel = findViewById(R.id.audioSkipSampleStart);
        endLabel = findViewById(R.id.audioSkipSampleEnd);
        startLabel.addTextChangedListener(new SelectionTextWatcher(true));
        endLabel.addTextChangedListener(new SelectionTextWatcher(false));
        setInputCommitListeners(startLabel);
        setInputCommitListeners(endLabel);
        ViewCompat.setOnApplyWindowInsetsListener(this, (view, insets) -> {
            boolean visible = insets.isVisible(WindowInsetsCompat.Type.ime());
            if (keyboardVisible && !visible) {
                commitPendingInput();
            }
            keyboardVisible = visible;
            return insets;
        });

        zoomOut = findViewById(R.id.audioSkipZoomOut);
        zoomIn = findViewById(R.id.audioSkipZoomIn);
        zoomOut.setOnClickListener(view -> applyZoom(0.5));
        zoomIn.setOnClickListener(view -> applyZoom(2.0));

        loop = findViewById(R.id.audioSkipLoopSample);
        loop.setBackgroundTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{MaterialColors.getColor(loop, R.attr.colorPrimary),
                        MaterialColors.getColor(loop, R.attr.colorSecondaryContainer)}));
        loop.setIconTint(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{MaterialColors.getColor(loop, R.attr.colorOnPrimary),
                        MaterialColors.getColor(loop, R.attr.colorOnSecondaryContainer)}));
        loop.addOnCheckedChangeListener((button, checked) -> {
            if (checked && isPlayingPreview() && (playbackCursor < selectionStart || playbackCursor >= selectionEnd)) {
                seekCursor(selectionStart, true);
            }
        });

        play = findViewById(R.id.audioSkipPlaySample);
        play.setOnClickListener(view -> togglePreviewPlayback());

        findViewById(R.id.audioSkipCursorBack).setOnClickListener(view -> seekCursorBy(-SEEK_STEP_MS));
        findViewById(R.id.audioSkipCursorForward).setOnClickListener(view -> seekCursorBy(SEEK_STEP_MS));
        findViewById(R.id.audioSkipFocusSelection).setOnClickListener(view -> focusOnSelection());
        findViewById(R.id.audioSkipSetStart).setOnClickListener(view -> setStartFromCursor());
        findViewById(R.id.audioSkipSetEnd).setOnClickListener(view -> setEndFromCursor());
        findViewById(R.id.audioSkipJumpStart).setOnClickListener(view -> jumpToSelectionEdge(true));
        findViewById(R.id.audioSkipJumpEnd).setOnClickListener(view -> jumpToSelectionEdge(false));
        findViewById(R.id.audioSkipStartBack).setOnClickListener(view -> nudgeSelection(-1, true));
        findViewById(R.id.audioSkipStartForward).setOnClickListener(view -> nudgeSelection(1, true));
        findViewById(R.id.audioSkipEndBack).setOnClickListener(view -> nudgeSelection(-1, false));
        findViewById(R.id.audioSkipEndForward).setOnClickListener(view -> nudgeSelection(1, false));

        MaterialButtonToggleGroup stepGroup = findViewById(R.id.audioSkipStepGroup);
        stepGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            if (checkedId == R.id.audioSkipStepMedium) {
                fineStep = 500;
            } else if (checkedId == R.id.audioSkipStepLarge) {
                fineStep = 1_000;
            } else {
                fineStep = 100;
            }
        });

        Button cancel = findViewById(R.id.audioSkipCancelSample);
        cancel.setOnClickListener(view -> onCancel.run());
        save = findViewById(R.id.audioSkipSaveSample);
        save.setOnClickListener(view -> saveSample());
        updatePlayButtonState();
        loadEpisodes();
    }

    @Override
    protected void onDetachedFromWindow() {
        destroyed = true;
        if (episodesTask != null) {
            episodesTask.dispose();
            episodesTask = null;
        }
        cancelWaveformLoad();
        cancelSampleExtraction();
        releasePreview();
        previewHandler.removeCallbacksAndMessages(null);
        waveformHandler.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
    }

    private List<EpisodeInfo> loadEpisodesSync() {
        List<EpisodeInfo> result = findEpisodesSync(feedId);
        if (preferredEpisodeUri != null) {
            Uri preferredUri = Uri.parse(preferredEpisodeUri);
            if (SkipStreamingSource.isStreaming(preferredUri)
                    && preferredDuration >= SkipSelectionMath.MIN_SELECTION_MS) {
                boolean included = false;
                for (EpisodeInfo value : result) {
                    included |= value.id == preferredEpisodeId;
                }
                if (!included) {
                    FeedItem item = preferredEpisodeId < 0 ? null
                            : DBReader.getFeedItem(preferredEpisodeId);
                    result.add(0, new EpisodeInfo(preferredEpisodeId,
                            item == null ? null : item.getTitle(), preferredUri, preferredDuration));
                }
            }
        }
        return result;
    }

    private void loadEpisodes() {
        episodesTask = Single.fromCallable(this::loadEpisodesSync)
                .subscribeOn(Schedulers.computation())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(result -> {
                    if (destroyed) {
                        return;
                    }
                    episodes.clear();
                    episodes.addAll(result);
                    List<String> labels = new ArrayList<>();
                    for (EpisodeInfo value : episodes) {
                        labels.add(value.title == null ? value.uri.toString() : value.title);
                    }
                    if (labels.isEmpty()) {
                        setStatus(R.string.audio_skip_no_downloaded_episodes, true);
                        play.setEnabled(false);
                        save.setEnabled(false);
                        return;
                    }
                    int selected = -1;
                    for (int index = 0; index < episodes.size(); index++) {
                        EpisodeInfo value = episodes.get(index);
                        if (isPreferredEpisode(value)) {
                            selected = index;
                            break;
                        }
                    }
                    episodeSpinner.setAdapter(new ArrayAdapter<>(getContext(),
                            android.R.layout.simple_spinner_dropdown_item, labels));
                    if (selected < 0 && (preferredEpisodeId >= 0 || preferredEpisodeUri != null)) {
                        episodeSpinner.setEnabled(false);
                        play.setEnabled(false);
                        save.setEnabled(false);
                        setStatus(R.string.audio_skip_download_required, true);
                        return;
                    }
                    if (selected < 0) {
                        selected = 0;
                    }
                    episodeCard.setVisibility(episodes.size() <= 1 && preferredEpisodeUri != null ? GONE : VISIBLE);
                    episodeSpinner.setSelection(selected);
                    episodeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                        @Override
                        public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                            EpisodeInfo chosen = episodes.get(position);
                            if (episode == null || !chosen.uri.equals(episode.uri) || chosen.id != episode.id) {
                                selectEpisode(chosen);
                            }
                        }

                        @Override
                        public void onNothingSelected(AdapterView<?> parent) {
                        }
                    });
                    selectEpisode(episodes.get(selected));
                }, error -> {
                    if (!destroyed) {
                        setStatus(error.getLocalizedMessage(), true);
                    }
                });
    }

    private void selectEpisode(EpisodeInfo value) {
        releasePreview();
        cancelWaveformLoad();
        cancelSampleExtraction();
        waveformView.setWaveform(null);
        episode = value;
        episodeDuration = Math.max(1, value.durationMs);
        long initialPosition = isPreferredEpisode(value) && preferredPosition >= 0 ? preferredPosition : -1;
        SkipSelectionMath.InitialState initial = SkipSelectionMath.initialState(episodeDuration, initialPosition);
        windowStart = initial.windowStart;
        windowLength = initial.windowLength;
        selectionStart = initial.selectionStart;
        selectionEnd = initial.selectionEnd;
        playbackCursor = initial.cursor;
        windowPosition.setMax((int) episodeDuration);
        scrubberStartLabel.setText(SkipSelectionMath.formatShortTime(0));
        scrubberEndLabel.setText(SkipSelectionMath.formatShortTime(episodeDuration));
        waveformView.setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
        setSelectionInputs();
        updateHeaderReadouts();
        updateCursorProgress();
        updateStreamControls();
        loadWaveformNow();
    }

    private void updateCursorProgress() {
        if (!scrubberDragging) {
            windowPosition.setProgress((int) playbackCursor);
        }
        cursorTimeLabel.setText(AudioSkipRulesActivity.formatTime(playbackCursor));
    }

    private void updateHeaderReadouts() {
        long duration = Math.max(0, selectionEnd - selectionStart);
        selectionDurationLabel.setText(SkipSelectionMath.formatCompactDuration(duration));
        zoomLabel.setText(SkipSelectionMath.formatCompactDuration(windowLength));
        long minLength = Math.min(SkipSelectionMath.MIN_WINDOW_MS, episodeDuration);
        long maxLength = Math.min(SkipSelectionMath.MAX_WINDOW_MS, episodeDuration);
        zoomIn.setEnabled(episode != null && windowLength > minLength);
        zoomOut.setEnabled(episode != null && windowLength < maxLength);
    }

    private void loadWaveformNow() {
        waveformHandler.removeCallbacks(debouncedWaveformLoad);
        loadWaveform();
    }

    private void scheduleDebouncedWaveformLoad() {
        if (episode == null || destroyed) {
            return;
        }
        waveformHandler.removeCallbacks(debouncedWaveformLoad);
        if (!SkipStreamingSource.isStreaming(episode.uri)) {
            loadWaveform();
            return;
        }
        waveformHandler.postDelayed(debouncedWaveformLoad, DRAG_WAVEFORM_DEBOUNCE_MS);
    }

    private void cancelWaveformLoad() {
        waveformHandler.removeCallbacks(debouncedWaveformLoad);
        waveformGeneration++;
        if (waveformTask != null) {
            waveformTask.cancel();
            waveformTask = null;
        }
        setWaveformLoading(false);
    }

    private void loadWaveform() {
        if (episode == null || destroyed) {
            return;
        }
        final int generation = ++waveformGeneration;
        if (waveformTask != null) {
            waveformTask.cancel();
            waveformTask = null;
        }
        long start = windowStart;
        long end = Math.min(episodeDuration, windowStart + windowLength);
        if (end <= start) {
            setWaveformLoading(false);
            return;
        }
        setWaveformLoading(true);
        setStatus("", false);
        updateStreamControls();
        long focusMs = resolveFocusMs(start, end);
        waveformTask = manager.extractWaveform(episode.uri, start, end, focusMs, WAVEFORM_POINTS,
                new SkipWaveformCallback() {
                    @Override
                    public void onProgress(SkipWaveform waveform) {
                        post(() -> {
                            if (destroyed || generation != waveformGeneration) {
                                return;
                            }
                            waveformView.setWaveform(waveform);
                        });
                    }

                    @Override
                    public void onSuccess(SkipWaveform waveform) {
                        post(() -> {
                            if (destroyed || generation != waveformGeneration) {
                                return;
                            }
                            setWaveformLoading(false);
                            waveformView.setWaveform(waveform);
                            if (episode != null && SkipStreamingSource.isStreaming(episode.uri)
                                    && (selectionStart < waveform.startMs || selectionEnd > waveform.endMs)) {
                                setStatus(R.string.audio_skip_stream_sample_unavailable, false);
                            } else {
                                setStatus("", false);
                            }
                        });
                    }

                    @Override
                    public void onError(Throwable error) {
                        post(() -> {
                            if (destroyed || generation != waveformGeneration) {
                                return;
                            }
                            setWaveformLoading(false);
                            if (episode != null && SkipStreamingSource.isStreaming(episode.uri)
                                    && error instanceof SkipStreamingSource.UnavailableException) {
                                Log.w("SampleEditorView", "Streaming waveform unavailable for "
                                        + start + "-" + end + " ms", error);
                                setStatus(R.string.audio_skip_stream_sample_download_required, true);
                            } else {
                                setStatus(R.string.audio_skip_waveform_unavailable, true);
                            }
                        });
                    }
                });
    }

    private long resolveFocusMs(long start, long end) {
        return SkipSelectionMath.resolveFocusMs(start, end, selectionStart, playbackCursor);
    }

    private void setWaveformLoading(boolean loading) {
        waveformLoading = loading;
        updateProgressVisibility();
        waveformView.invalidate();
    }

    private void updateProgressVisibility() {
        waveformProgress.setVisibility(waveformLoading || sampleTask != null ? VISIBLE : INVISIBLE);
    }

    private boolean isPreferredEpisode(EpisodeInfo value) {
        return value.id == preferredEpisodeId
                || (preferredEpisodeUri != null
                && (preferredEpisodeUri.equals(value.uri.toString())
                || value.uri.equals(Uri.fromFile(new File(preferredEpisodeUri)))));
    }

    private void nudgeSelection(int direction, boolean start) {
        if (!commitPendingInput() || episode == null) {
            return;
        }
        long delta = (long) direction * fineStep;
        if (start) {
            selectionStart = SkipSelectionMath.nudgeStart(delta, selectionStart, selectionEnd, episodeDuration);
        } else {
            selectionEnd = SkipSelectionMath.nudgeEnd(delta, selectionStart, selectionEnd, episodeDuration);
        }
        cancelSampleExtraction();
        setSelectionInputs();
        updateWindowForSelection(true);
    }

    private void applyZoom(double scaleFactor) {
        if (!commitPendingInput() || episode == null) {
            return;
        }
        long anchor = SkipSelectionMath.zoomAnchor(
                windowStart, windowLength, selectionStart, selectionEnd, playbackCursor);
        SkipSelectionMath.WindowRange zoomed = SkipSelectionMath.zoomWindow(
                windowStart, windowLength, anchor, scaleFactor, episodeDuration);
        if (zoomed.startMs == windowStart && zoomed.lengthMs == windowLength) {
            return;
        }
        windowStart = zoomed.startMs;
        windowLength = zoomed.lengthMs;
        waveformView.setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
        updateHeaderReadouts();
        loadWaveformNow();
    }

    private void updateSelection() {
        waveformView.setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
        setSelectionInputs();
        updateHeaderReadouts();
        updateStreamControls();
    }

    private void setSelectionInputs() {
        pendingInput = false;
        updatingInputs = true;
        startLabel.setText(AudioSkipRulesActivity.formatTime(selectionStart));
        endLabel.setText(AudioSkipRulesActivity.formatTime(selectionEnd));
        updatingInputs = false;
    }

    private void updateWindowForSelection(boolean immediateReload) {
        SkipSelectionMath.WindowRange updated = SkipSelectionMath.ensureRangeVisible(
                windowStart, windowLength, selectionStart, selectionEnd, episodeDuration);
        final boolean reloadWaveform = updated.startMs != windowStart || updated.lengthMs != windowLength;
        windowStart = updated.startMs;
        windowLength = updated.lengthMs;
        if (!waveformLoading) {
            setStatus("", false);
        }
        waveformView.setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
        updateHeaderReadouts();
        updateStreamControls();
        if (reloadWaveform) {
            if (immediateReload) {
                loadWaveformNow();
            } else {
                scheduleDebouncedWaveformLoad();
            }
        }
    }

    private void updateStreamControls() {
        if (episode == null) {
            play.setEnabled(false);
            save.setEnabled(false);
            return;
        }
        boolean available = !SkipStreamingSource.isStreaming(episode.uri)
                || SkipStreamingSource.isAvailable(episode.uri);
        play.setEnabled(available);
        save.setEnabled(available && sampleTask == null);
    }

    private void cancelSampleExtraction() {
        sampleGeneration++;
        if (sampleTask != null) {
            sampleTask.cancel();
            sampleTask = null;
            updateProgressVisibility();
            updateStreamControls();
        }
    }

    private void saveSample() {
        if (!commitPendingInput()) {
            return;
        }
        long length = selectionEnd - selectionStart;
        if (episode == null || length < SkipSelectionMath.MIN_SELECTION_MS
                || length > SkipSelectionMath.MAX_SELECTION_MS) {
            Toast.makeText(getContext(), R.string.audio_skip_validation_duration, Toast.LENGTH_LONG).show();
            return;
        }
        if (SkipStreamingSource.isStreaming(episode.uri) && !SkipStreamingSource.isAvailable(episode.uri)) {
            setStatus(R.string.audio_skip_stream_sample_download_required, true);
            return;
        }
        cancelSampleExtraction();
        setStatus("", false);
        final int requestGeneration = sampleGeneration;
        sampleTask = manager.extractSample(String.valueOf(feedId), String.valueOf(episode.id), episode.uri,
                marker, selectionStart, selectionEnd, 0, selectionStart,
                new SkipSampleCallback() {
                    @Override
                    public void onSuccess(SkipSample sample) {
                        post(() -> {
                            if (!destroyed && requestGeneration == sampleGeneration) {
                                sampleTask = null;
                                updateProgressVisibility();
                                updateStreamControls();
                                onSaved.accept(new SkipSampleResult(sample, replaceIndex));
                            }
                        });
                    }

                    @Override
                    public void onError(Throwable error) {
                        post(() -> {
                            if (!destroyed && requestGeneration == sampleGeneration) {
                                sampleTask = null;
                                updateProgressVisibility();
                                updateStreamControls();
                                if (error instanceof SkipStreamingSource.UnavailableException) {
                                    setStatus(R.string.audio_skip_stream_sample_download_required, true);
                                } else {
                                    setStatus(R.string.audio_skip_sample_weak, true);
                                }
                            }
                        });
                    }
                });
        updateProgressVisibility();
        updateStreamControls();
    }

    private boolean isPlayingPreview() {
        return mediaPlayer != null && playbackRequested;
    }

    private void togglePreviewPlayback() {
        if (isPlayingPreview()) {
            pausePreview();
            return;
        }
        playPreview();
    }

    private void playPreview() {
        if (!commitPendingInput()) {
            return;
        }
        if (episode == null) {
            Toast.makeText(getContext(), R.string.audio_skip_preview_unavailable, Toast.LENGTH_LONG).show();
            return;
        }
        playbackRequested = true;
        updatePlayButtonState();
        if (mediaPlayer != null && playerPrepared) {
            long start = playbackStartPosition();
            playbackCursor = start;
            mediaPlayer.seekTo(start);
            mediaPlayer.play();
            updateCursorDisplay();
            scheduleCursorUpdate();
            return;
        }
        if (mediaPlayer != null) {
            return;
        }
        try {
            Player player = SkipPreviewPlayer.create(getContext(), episode.uri);
            mediaPlayer = player;
            player.addListener(new Player.Listener() {
                @Override
                public void onPlaybackStateChanged(int playbackState) {
                    if (mediaPlayer != player) {
                        return;
                    }
                    if (playbackState == Player.STATE_ENDED) {
                        if (loop.isChecked() && playbackRequested && !destroyed) {
                            playbackCursor = selectionStart;
                            player.seekTo(selectionStart);
                            player.play();
                            scheduleCursorUpdate();
                        } else {
                            pausePreview(true);
                        }
                    } else if (playbackState == Player.STATE_READY && !playerPrepared) {
                        if (destroyed) {
                            releasePreview();
                            return;
                        }
                        playerPrepared = true;
                        if (playbackRequested) {
                            long start = playbackStartPosition();
                            player.seekTo(start);
                            playbackCursor = start;
                            updateCursorDisplay();
                            player.play();
                            scheduleCursorUpdate();
                        }
                    }
                }

                @Override
                public void onPlayerError(PlaybackException error) {
                    if (mediaPlayer == player) {
                        releasePreview();
                        Toast.makeText(getContext(), R.string.audio_skip_preview_unavailable,
                                Toast.LENGTH_LONG).show();
                    }
                }
            });
            player.prepare();
        } catch (Exception error) {
            releasePreview();
            Toast.makeText(getContext(), R.string.audio_skip_preview_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    private long playbackStartPosition() {
        boolean ended = mediaPlayer != null && mediaPlayer.getPlaybackState() == Player.STATE_ENDED;
        return SkipSelectionMath.playbackStartPosition(loop.isChecked(), ended, playbackCursor,
                selectionStart, selectionEnd, episodeDuration);
    }

    private void pausePreview() {
        pausePreview(false);
    }

    private void pausePreview(boolean ended) {
        previewHandler.removeCallbacksAndMessages(null);
        playbackRequested = false;
        if (ended) {
            playbackCursor = episodeDuration;
        } else if (mediaPlayer != null && playerPrepared) {
            playbackCursor = Math.max(0, Math.min(episodeDuration, mediaPlayer.getCurrentPosition()));
        }
        if (mediaPlayer != null) {
            if (episode != null && SkipStreamingSource.isStreaming(episode.uri)) {
                Player player = mediaPlayer;
                mediaPlayer = null;
                playerPrepared = false;
                player.pause();
                player.release();
            } else {
                mediaPlayer.pause();
            }
        }
        updatePlayButtonState();
        updateCursorDisplay();
    }

    private void releasePreview() {
        previewHandler.removeCallbacksAndMessages(null);
        playbackRequested = false;
        Player player = mediaPlayer;
        mediaPlayer = null;
        if (player != null) {
            if (playerPrepared) {
                playbackCursor = Math.max(0, Math.min(episodeDuration, player.getCurrentPosition()));
            }
            player.pause();
            player.release();
        }
        playerPrepared = false;
        updatePlayButtonState();
        updateCursorDisplay();
    }

    private void updatePlayButtonState() {
        boolean playing = isPlayingPreview();
        play.setIconResource(playing ? R.drawable.ic_pause : R.drawable.ic_play_24dp);
        play.setContentDescription(getContext().getString(
                playing ? R.string.audio_skip_pause_sample : R.string.audio_skip_play_sample));
    }

    private void scheduleCursorUpdate() {
        previewHandler.removeCallbacksAndMessages(null);
        previewHandler.postDelayed(() -> {
            if (mediaPlayer == null || !playerPrepared || !playbackRequested || destroyed) {
                return;
            }
            if (!scrubberDragging) {
                long previousCursor = playbackCursor;
                playbackCursor = Math.max(0, Math.min(episodeDuration, mediaPlayer.getCurrentPosition()));
                if (loop.isChecked() && playbackCursor >= selectionEnd) {
                    playbackCursor = selectionStart;
                    mediaPlayer.seekTo(selectionStart);
                    mediaPlayer.play();
                } else if (!loop.isChecked() && !waveformView.isInteracting()
                        && SkipSelectionMath.shouldAutoAdvanceWindow(
                        previousCursor, playbackCursor, windowStart, windowLength, episodeDuration)) {
                    windowStart = SkipSelectionMath.panWindow(
                            windowStart, windowLength, windowLength * 3 / 4, episodeDuration);
                    waveformView.setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
                    loadWaveformNow();
                }
                updateCursorDisplay();
            }
            scheduleCursorUpdate();
        }, CURSOR_POLL_MS);
    }

    private boolean commitPendingInput() {
        if (!pendingInput) {
            return true;
        }
        long start = AudioSkipRulesActivity.parseDuration(startLabel.getText().toString());
        long end = AudioSkipRulesActivity.parseDuration(endLabel.getText().toString());
        if (pendingStartEdit && start >= 0 && start <= episodeDuration && (end <= start
                || end - start < SkipSelectionMath.MIN_SELECTION_MS
                || end - start > SkipSelectionMath.MAX_SELECTION_MS)) {
            long duration = selectionEnd - selectionStart;
            if (start + SkipSelectionMath.MIN_SELECTION_MS <= episodeDuration) {
                end = Math.min(episodeDuration, start + duration);
            }
        }
        if (start < 0 || end <= start || end - start < SkipSelectionMath.MIN_SELECTION_MS
                || end - start > SkipSelectionMath.MAX_SELECTION_MS
                || episode == null || end > episodeDuration) {
            updateCursorProgress();
            setStatus(R.string.audio_skip_validation_timestamp, true);
            return false;
        }
        final long previousStart = selectionStart;
        final long previousEnd = selectionEnd;
        selectionStart = start;
        selectionEnd = end;
        pendingInput = false;
        setSelectionInputs();
        if (selectionStart != previousStart || selectionEnd != previousEnd) {
            cancelSampleExtraction();
        }
        updateWindowForSelection(true);
        return true;
    }

    private void setInputCommitListeners(EditText input) {
        input.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                commitPendingInput();
                return true;
            }
            return false;
        });
        input.setOnFocusChangeListener((view, hasFocus) -> {
            if (!hasFocus) {
                commitPendingInput();
            }
        });
    }

    private final class SelectionTextWatcher implements TextWatcher {
        private final boolean start;

        SelectionTextWatcher(boolean start) {
            this.start = start;
        }

        @Override
        public void beforeTextChanged(CharSequence value, int startIndex, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence value, int startIndex, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable value) {
            if (updatingInputs || episode == null) {
                return;
            }
            cancelSampleExtraction();
            pendingInput = true;
            pendingStartEdit = start;
        }
    }

    private void seekCursorBy(long delta) {
        if (commitPendingInput() && episode != null) {
            seekCursor(playbackCursor + delta, true);
        }
    }

    private void scrubEpisodePosition(long position, boolean debounced) {
        playbackCursor = Math.max(0, Math.min(episodeDuration, position));
        if (!debounced && mediaPlayer != null && playerPrepared) {
            mediaPlayer.seekTo(playbackCursor);
        }
        long centered = SkipSelectionMath.centerWindowOn(playbackCursor, windowLength, episodeDuration);
        if (centered != windowStart) {
            windowStart = centered;
            waveformView.setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
            if (debounced) {
                scheduleDebouncedWaveformLoad();
            } else {
                loadWaveformNow();
            }
        }
        updateCursorDisplay();
    }

    private void seekCursor(long position, boolean keepVisible) {
        playbackCursor = Math.max(0, Math.min(episodeDuration, position));
        if (mediaPlayer != null && playerPrepared) {
            mediaPlayer.seekTo(playbackCursor);
        }
        if (keepVisible && (playbackCursor < windowStart || playbackCursor > windowStart + windowLength)) {
            windowStart = SkipSelectionMath.centerWindowOn(playbackCursor, windowLength, episodeDuration);
            waveformView.setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
            loadWaveformNow();
        }
        updateCursorDisplay();
    }

    private void focusOnSelection() {
        if (!commitPendingInput() || episode == null) {
            return;
        }
        long center = selectionStart + (selectionEnd - selectionStart) / 2;
        long targetStart = SkipSelectionMath.centerWindowOn(center, windowLength, episodeDuration);
        if (targetStart != windowStart) {
            windowStart = targetStart;
            waveformView.setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
            loadWaveformNow();
        } else {
            waveformView.invalidate();
        }
    }

    private void jumpToSelectionEdge(boolean start) {
        if (!commitPendingInput() || episode == null) {
            return;
        }
        long targetCursor = start ? selectionStart
                : Math.max(selectionStart, selectionEnd - END_PREVIEW_PREROLL_MS);
        long focus = start ? selectionStart : selectionEnd;
        playbackCursor = Math.max(0, Math.min(episodeDuration, targetCursor));
        if (mediaPlayer != null && playerPrepared) {
            mediaPlayer.seekTo(playbackCursor);
        }
        long targetStart = SkipSelectionMath.centerWindowOn(focus, windowLength, episodeDuration);
        if (targetStart != windowStart) {
            windowStart = targetStart;
            waveformView.setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
            loadWaveformNow();
        }
        updateCursorDisplay();
    }

    private void setStartFromCursor() {
        if (!commitPendingInput() || episode == null) {
            return;
        }
        SkipSelectionMath.SelectionRange updated = SkipSelectionMath.setStartFromCursor(
                playbackCursor, selectionStart, selectionEnd, episodeDuration);
        selectionStart = updated.startMs;
        selectionEnd = updated.endMs;
        cancelSampleExtraction();
        setSelectionInputs();
        updateWindowForSelection(true);
    }

    private void setEndFromCursor() {
        if (!commitPendingInput() || episode == null) {
            return;
        }
        SkipSelectionMath.SelectionRange updated = SkipSelectionMath.setEndFromCursor(
                playbackCursor, selectionStart, selectionEnd, episodeDuration);
        selectionStart = updated.startMs;
        selectionEnd = updated.endMs;
        cancelSampleExtraction();
        setSelectionInputs();
        updateWindowForSelection(true);
    }

    private void updateCursorDisplay() {
        updateCursorProgress();
        waveformView.invalidate();
    }

    void stopPlayback() {
        releasePreview();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE && !destroyed) {
            releasePreview();
        }
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private float dpFloat(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private void setStatus(int value, boolean error) {
        setStatus(getContext().getString(value), error);
    }

    private void setStatus(CharSequence value, boolean error) {
        status.setText(value);
        status.setTextColor(MaterialColors.getColor(status,
                error ? R.attr.colorError : R.attr.colorOnSurfaceVariant));
        status.setVisibility(value == null || value.length() == 0 ? GONE : VISIBLE);
    }

    public static void findEpisode(Context context, long feedId, Consumer<EpisodeInfo> callback) {
        findEpisodes(context, feedId, episodes -> callback.accept(episodes.isEmpty() ? null : episodes.get(0)));
    }

    private static List<EpisodeInfo> findEpisodesSync(long feedId) {
        Feed feed = DBReader.getFeed(feedId, false, 0, 0);
        if (feed == null) {
            return new ArrayList<>();
        }
        List<FeedItem> items = DBReader.getFeedItemList(feed,
                new FeedItemFilter(FeedItemFilter.DOWNLOADED,
                        FeedItemFilter.INCLUDE_ALL_FEED_STATES), SortOrder.DATE_NEW_OLD, 0, -1);
        List<EpisodeInfo> result = new ArrayList<>();
        for (FeedItem item : items) {
            FeedMedia media = item.getMedia();
            if (media != null && media.getLocalFileUrl() != null) {
                Uri uri = media.getLocalFileUrl().startsWith("content://")
                        ? Uri.parse(media.getLocalFileUrl())
                        : Uri.fromFile(new File(media.getLocalFileUrl()));
                if (media.getDuration() >= SkipSelectionMath.MIN_SELECTION_MS) {
                    result.add(new EpisodeInfo(item.getId(), item.getTitle(), uri, media.getDuration()));
                }
            }
        }
        return result;
    }

    public static void findEpisodes(Context context, long feedId, Consumer<List<EpisodeInfo>> callback) {
        Single.fromCallable(() -> findEpisodesSync(feedId))
                .subscribeOn(Schedulers.computation())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(result -> callback.accept(result), ignored -> callback.accept(new ArrayList<>()));
    }

    public static final class EpisodeInfo {
        public final long id;
        public final String title;
        public final Uri uri;
        public final long durationMs;

        EpisodeInfo(long id, String title, Uri uri, long durationMs) {
            this.id = id;
            this.title = title;
            this.uri = uri;
            this.durationMs = durationMs;
        }
    }

    public static final class SkipSampleResult {
        final SkipSample sample;
        final int replaceIndex;

        SkipSampleResult(SkipSample sample, int replaceIndex) {
            this.sample = sample;
            this.replaceIndex = replaceIndex;
        }
    }

    private final class WaveformView extends View {
        private static final int MODE_NONE = 0;
        private static final int MODE_START_HANDLE = 1;
        private static final int MODE_END_HANDLE = 2;
        private static final int MODE_PAN = 3;

        private final Paint waveformPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint selectedWaveformPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint selectionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handleGripPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cursorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rulerTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rulerLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint baselinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint calloutBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint calloutTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF tempRect = new RectF();
        private final Path cursorHeadPath = new Path();
        private final ScaleGestureDetector scaleDetector;
        private final float touchSlop;
        private SkipWaveform waveform;
        private long rangeStart;
        private long rangeEnd;
        private long start;
        private long end;
        private int mode;
        private float downX;
        private float lastX;
        private boolean movedBeyondSlop;
        private boolean scaling;

        WaveformView(Context context) {
            super(context);
            setContentDescription(context.getString(R.string.audio_skip_waveform_accessibility));
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            final int onSurfaceVariant = MaterialColors.getColor(this, R.attr.colorOnSurfaceVariant);
            final int primary = MaterialColors.getColor(this, R.attr.colorPrimary);
            final int onPrimary = MaterialColors.getColor(this, R.attr.colorOnPrimary);
            final int primaryContainer = MaterialColors.getColor(this, R.attr.colorPrimaryContainer);
            final int errorColor = MaterialColors.getColor(this, R.attr.colorError);

            waveformPaint.setColor(ColorUtils.setAlphaComponent(onSurfaceVariant, 165));
            waveformPaint.setStrokeCap(Paint.Cap.ROUND);
            waveformPaint.setStrokeWidth(dpFloat(2.2f));

            selectedWaveformPaint.setColor(primary);
            selectedWaveformPaint.setStrokeCap(Paint.Cap.ROUND);
            selectedWaveformPaint.setStrokeWidth(dpFloat(2.4f));

            selectionPaint.setColor(ColorUtils.setAlphaComponent(primaryContainer, 185));

            handlePaint.setColor(primary);
            handleGripPaint.setColor(onPrimary);
            handleGripPaint.setStrokeWidth(dpFloat(1.3f));
            handleGripPaint.setStrokeCap(Paint.Cap.ROUND);

            cursorPaint.setColor(errorColor);
            cursorPaint.setStrokeWidth(dpFloat(2f));

            rulerTextPaint.setColor(onSurfaceVariant);
            rulerTextPaint.setTextSize(dpFloat(11f));
            rulerTextPaint.setFontFeatureSettings("tnum");

            rulerLinePaint.setColor(ColorUtils.setAlphaComponent(onSurfaceVariant, 65));
            rulerLinePaint.setStrokeWidth(dpFloat(1f));

            baselinePaint.setColor(ColorUtils.setAlphaComponent(onSurfaceVariant, 55));
            baselinePaint.setStrokeWidth(dpFloat(1f));

            calloutBgPaint.setColor(primary);
            calloutTextPaint.setColor(onPrimary);
            calloutTextPaint.setTextSize(dpFloat(11f));
            calloutTextPaint.setFakeBoldText(true);
            calloutTextPaint.setFontFeatureSettings("tnum");

            scaleDetector = new ScaleGestureDetector(context,
                    new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        @Override
                        public boolean onScaleBegin(ScaleGestureDetector detector) {
                            scaling = true;
                            mode = MODE_NONE;
                            return true;
                        }

                        @Override
                        public boolean onScale(ScaleGestureDetector detector) {
                            if (episode == null || getWidth() <= 0) {
                                return false;
                            }
                            float focusX = Math.max(0, Math.min(getWidth(), detector.getFocusX()));
                            long anchor = timeForX(focusX);
                            SkipSelectionMath.WindowRange zoomed = SkipSelectionMath.zoomWindow(
                                    windowStart, windowLength, anchor, detector.getScaleFactor(), episodeDuration);
                            windowStart = zoomed.startMs;
                            windowLength = zoomed.lengthMs;
                            setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
                            updateHeaderReadouts();
                            return true;
                        }

                        @Override
                        public void onScaleEnd(ScaleGestureDetector detector) {
                            scaling = false;
                            loadWaveformNow();
                        }
                    });
        }

        boolean isInteracting() {
            return mode != MODE_NONE || scaling;
        }

        void setWaveform(SkipWaveform waveform) {
            this.waveform = waveform;
            invalidate();
        }

        void setRange(long rangeStart, long rangeEnd, long start, long end) {
            this.rangeStart = rangeStart;
            this.rangeEnd = rangeEnd;
            this.start = start;
            this.end = end;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float width = getWidth();
            float height = getHeight();
            if (width <= 0 || height <= 0 || rangeEnd <= rangeStart) {
                return;
            }
            float rulerHeight = dpFloat(24f);
            float waveTop = rulerHeight;
            float waveHeight = Math.max(1f, height - waveTop);
            float centerY = waveTop + waveHeight / 2f;

            drawRuler(canvas, width, rulerHeight);
            canvas.drawLine(0, centerY, width, centerY, baselinePaint);

            float left = positionX(start);
            float right = positionX(end);
            float visibleLeft = Math.max(0, Math.min(width, left));
            float visibleRight = Math.max(0, Math.min(width, right));
            if (visibleRight > visibleLeft) {
                canvas.drawRect(visibleLeft, waveTop, visibleRight, height, selectionPaint);
            }

            drawWaveformBars(canvas, width, waveTop, waveHeight, centerY);

            if (left >= -dpFloat(12f) && left <= width + dpFloat(12f)) {
                drawHandle(canvas, left, waveTop, height, mode == MODE_START_HANDLE);
            }
            if (right >= -dpFloat(12f) && right <= width + dpFloat(12f)) {
                drawHandle(canvas, right, waveTop, height, mode == MODE_END_HANDLE);
            }

            float cursorX = positionX(playbackCursor);
            if (cursorX >= 0 && cursorX <= width) {
                drawCursor(canvas, cursorX, rulerHeight, height);
            }

            if (mode == MODE_START_HANDLE) {
                drawCallout(canvas, left, rulerHeight, AudioSkipRulesActivity.formatTime(start), width);
            } else if (mode == MODE_END_HANDLE) {
                drawCallout(canvas, right, rulerHeight, AudioSkipRulesActivity.formatTime(end), width);
            }
        }

        private void drawRuler(Canvas canvas, float width, float rulerHeight) {
            canvas.drawLine(0, rulerHeight, width, rulerHeight, rulerLinePaint);
            long step = SkipSelectionMath.rulerStepMs(rangeEnd - rangeStart);
            long firstTick = ((rangeStart + step - 1) / step) * step;
            float minLabelGap = dpFloat(48f);
            float lastLabelRight = -minLabelGap;
            for (long tick = firstTick; tick <= rangeEnd; tick += step) {
                float x = positionX(tick);
                canvas.drawLine(x, rulerHeight - dpFloat(5f), x, rulerHeight, rulerLinePaint);
                String label = SkipSelectionMath.formatRulerTime(tick, step);
                float labelWidth = rulerTextPaint.measureText(label);
                float labelX = Math.max(dpFloat(4f), Math.min(width - labelWidth - dpFloat(4f),
                        x - labelWidth / 2f));
                if (labelX >= lastLabelRight + dpFloat(6f)) {
                    canvas.drawText(label, labelX, rulerHeight - dpFloat(8f), rulerTextPaint);
                    lastLabelRight = labelX + labelWidth;
                }
            }
        }

        private void drawWaveformBars(Canvas canvas, float width, float waveTop,
                                      float waveHeight, float centerY) {
            SkipWaveform current = waveform;
            if (current == null || current.maximum.length == 0 || current.endMs <= current.startMs) {
                return;
            }
            float stepPx = dpFloat(3.4f);
            float halfAmplitude = (waveHeight / 2f) - dpFloat(8f);
            float minHalfBar = dpFloat(1.2f);
            long waveDuration = current.endMs - current.startMs;
            int pointCount = current.maximum.length;
            float visibleStart = Math.max(0, positionX(current.startMs));
            float visibleEnd = Math.min(width, positionX(current.endMs));
            float startPx = (float) Math.floor(visibleStart / stepPx) * stepPx + stepPx / 2f;
            for (float x = startPx; x <= visibleEnd; x += stepPx) {
                long timeStart = timeForX(x - stepPx / 2f);
                long timeEnd = timeForX(x + stepPx / 2f);
                if (timeEnd < current.startMs || timeStart > current.endMs) {
                    continue;
                }
                int from = (int) ((timeStart - current.startMs) * pointCount / waveDuration);
                int to = (int) ((timeEnd - current.startMs) * pointCount / waveDuration);
                from = Math.max(0, Math.min(pointCount - 1, from));
                to = Math.max(from, Math.min(pointCount - 1, to));
                float maxAmp = 0;
                float minAmp = 0;
                for (int index = from; index <= to; index++) {
                    maxAmp = Math.max(maxAmp, current.maximum[index]);
                    minAmp = Math.min(minAmp, current.minimum[index]);
                }
                float top = Math.max(waveTop + dpFloat(4f),
                        centerY - Math.max(minHalfBar, maxAmp * halfAmplitude));
                float bottom = Math.min(waveTop + waveHeight - dpFloat(4f),
                        centerY + Math.max(minHalfBar, -minAmp * halfAmplitude));
                long midTime = (timeStart + timeEnd) / 2;
                Paint paint = midTime >= start && midTime <= end ? selectedWaveformPaint : waveformPaint;
                canvas.drawLine(x, top, x, bottom, paint);
            }
        }

        private void drawHandle(Canvas canvas, float x, float waveTop, float height, boolean active) {
            float lineHalf = dpFloat(active ? 1.8f : 1.25f);
            canvas.drawRect(x - lineHalf, waveTop, x + lineHalf, height, handlePaint);
            float pillHalfW = dpFloat(active ? 7f : 6f);
            float pillHalfH = dpFloat(active ? 18f : 15f);
            float midY = waveTop + (height - waveTop) / 2f;
            tempRect.set(x - pillHalfW, midY - pillHalfH, x + pillHalfW, midY + pillHalfH);
            float radius = dpFloat(6f);
            canvas.drawRoundRect(tempRect, radius, radius, handlePaint);
            float gripOffset = dpFloat(2f);
            float gripHalfH = dpFloat(6f);
            canvas.drawLine(x - gripOffset, midY - gripHalfH, x - gripOffset, midY + gripHalfH, handleGripPaint);
            canvas.drawLine(x + gripOffset, midY - gripHalfH, x + gripOffset, midY + gripHalfH, handleGripPaint);
        }

        private void drawCursor(Canvas canvas, float cursorX, float rulerHeight, float height) {
            canvas.drawLine(cursorX, rulerHeight - dpFloat(6f), cursorX, height, cursorPaint);
            float triHalf = dpFloat(5f);
            cursorHeadPath.reset();
            cursorHeadPath.moveTo(cursorX - triHalf, rulerHeight - dpFloat(10f));
            cursorHeadPath.lineTo(cursorX + triHalf, rulerHeight - dpFloat(10f));
            cursorHeadPath.lineTo(cursorX, rulerHeight - dpFloat(2f));
            cursorHeadPath.close();
            canvas.drawPath(cursorHeadPath, cursorPaint);
        }

        private void drawCallout(Canvas canvas, float x, float rulerHeight, String text, float width) {
            float padX = dpFloat(7f);
            float textWidth = calloutTextPaint.measureText(text);
            float boxWidth = textWidth + padX * 2f;
            float boxLeft = Math.max(dpFloat(4f), Math.min(width - boxWidth - dpFloat(4f), x - boxWidth / 2f));
            float boxTop = dpFloat(2f);
            float boxBottom = rulerHeight - dpFloat(2f);
            tempRect.set(boxLeft, boxTop, boxLeft + boxWidth, boxBottom);
            float radius = (boxBottom - boxTop) / 2f;
            canvas.drawRoundRect(tempRect, radius, radius, calloutBgPaint);
            Paint.FontMetrics metrics = calloutTextPaint.getFontMetrics();
            float textY = (boxTop + boxBottom) / 2f - (metrics.ascent + metrics.descent) / 2f;
            canvas.drawText(text, boxLeft + padX, textY, calloutTextPaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (rangeEnd <= rangeStart || getWidth() <= 0) {
                return true;
            }
            scaleDetector.onTouchEvent(event);
            if (scaling) {
                disallowParentIntercept(true);
                return true;
            }
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                disallowParentIntercept(true);
                if (!commitPendingInput()) {
                    return true;
                }
                downX = event.getX();
                lastX = downX;
                movedBeyondSlop = false;
                mode = hitTestMode(downX);
                invalidate();
                return true;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                handleMove(event.getX());
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                finishGesture(event.getX(), false);
                return performClick();
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                finishGesture(event.getX(), true);
                return true;
            }
            return true;
        }

        private int hitTestMode(float touchX) {
            float hitRadius = dpFloat(30f);
            float startX = positionX(start);
            float endX = positionX(end);
            boolean startHit = startX >= -hitRadius && startX <= getWidth() + hitRadius
                    && Math.abs(touchX - startX) <= hitRadius;
            boolean endHit = endX >= -hitRadius && endX <= getWidth() + hitRadius
                    && Math.abs(touchX - endX) <= hitRadius;
            if (startHit && endHit) {
                return Math.abs(touchX - startX) <= Math.abs(touchX - endX)
                        ? MODE_START_HANDLE : MODE_END_HANDLE;
            }
            if (startHit) {
                return MODE_START_HANDLE;
            }
            if (endHit) {
                return MODE_END_HANDLE;
            }
            return MODE_PAN;
        }

        private void handleMove(float rawX) {
            if (!movedBeyondSlop && Math.abs(rawX - downX) >= touchSlop) {
                movedBeyondSlop = true;
            }
            float clampedX = Math.max(0, Math.min(getWidth(), rawX));
            long value = timeForX(clampedX);
            if (mode == MODE_START_HANDLE) {
                long newStart = SkipSelectionMath.nudgeStart(
                        value - selectionStart, selectionStart, selectionEnd, episodeDuration);
                selectionStart = newStart;
                maybeEdgePan(rawX);
                cancelSampleExtraction();
                updateSelection();
            } else if (mode == MODE_END_HANDLE) {
                long newEnd = SkipSelectionMath.nudgeEnd(
                        value - selectionEnd, selectionStart, selectionEnd, episodeDuration);
                selectionEnd = newEnd;
                maybeEdgePan(rawX);
                cancelSampleExtraction();
                updateSelection();
            } else if (mode == MODE_PAN && movedBeyondSlop) {
                long delta = (long) ((lastX - rawX) * (rangeEnd - rangeStart) / getWidth());
                long updatedStart = SkipSelectionMath.panWindow(windowStart, windowLength, delta, episodeDuration);
                lastX = rawX;
                if (updatedStart != windowStart) {
                    windowStart = updatedStart;
                    setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
                    scheduleDebouncedWaveformLoad();
                }
            }
        }

        private void maybeEdgePan(float rawX) {
            float edgeMargin = dpFloat(16f);
            long step = Math.max(100, windowLength / 40);
            long shifted = windowStart;
            if (rawX < edgeMargin && windowStart > 0) {
                shifted = SkipSelectionMath.panWindow(windowStart, windowLength, -step, episodeDuration);
            } else if (rawX > getWidth() - edgeMargin && windowStart + windowLength < episodeDuration) {
                shifted = SkipSelectionMath.panWindow(windowStart, windowLength, step, episodeDuration);
            }
            if (shifted != windowStart) {
                windowStart = shifted;
                scheduleDebouncedWaveformLoad();
            }
        }

        private void finishGesture(float rawX, boolean cancelled) {
            disallowParentIntercept(false);
            int previousMode = mode;
            mode = MODE_NONE;
            if (!cancelled && previousMode == MODE_PAN && !movedBeyondSlop) {
                float clampedX = Math.max(0, Math.min(getWidth(), rawX));
                seekCursor(timeForX(clampedX), false);
            } else if (previousMode == MODE_PAN && movedBeyondSlop) {
                loadWaveformNow();
            } else if (previousMode == MODE_START_HANDLE || previousMode == MODE_END_HANDLE) {
                invalidate();
            }
        }

        private void disallowParentIntercept(boolean disallow) {
            ViewParent parent = getParent();
            if (parent != null) {
                parent.requestDisallowInterceptTouchEvent(disallow);
            }
        }

        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }

        private float positionX(long value) {
            return (float) (value - rangeStart) / Math.max(1, rangeEnd - rangeStart) * getWidth();
        }

        private long timeForX(float x) {
            return rangeStart + Math.round((double) (rangeEnd - rangeStart) * x / Math.max(1, getWidth()));
        }
    }
}
