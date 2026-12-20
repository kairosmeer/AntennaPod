package de.danoeh.antennapod.ui.screen.feed.preferences.audioskip;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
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
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.playback.service.skip.SkipManager;
import de.danoeh.antennapod.playback.service.skip.SkipMarker;
import de.danoeh.antennapod.playback.service.skip.SkipPreviewPlayer;
import de.danoeh.antennapod.playback.service.skip.SkipPriority;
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
    private static final long LOCAL_WAVEFORM_DEBOUNCE_MS = 90;
    private static final long STREAM_WAVEFORM_DEBOUNCE_MS = 180;
    private static final long PREFETCH_SETTLE_DELAY_MS = 220;
    private static final long DEEP_ZOOM_WINDOW_MS = 4_000;
    private static final long HIGH_RES_PAD_MAX_MS = 500;
    private static final int MIN_HIGH_RES_POINTS = 512;
    private static final int MAX_HIGH_RES_POINTS = 4_096;
    private static final int MAX_CACHED_EPISODES = 4;
    private static final int MAX_CHAINED_WAVEFORM_SEGMENTS = 2;
    private static final int MAX_PREFETCH_CHUNKS = 6;
    private static final long SEEK_STEP_MS = 5_000;
    private static final long END_PREVIEW_PREROLL_MS = 1_500;
    private static final Map<String, SkipWaveformCache> WAVEFORM_CACHES =
            new LinkedHashMap<>(MAX_CACHED_EPISODES + 1, 0.75f, true);

    private final long feedId;
    private final SkipMarker marker;
    private final int replaceIndex;
    private final Consumer<SkipSampleResult> onSaved;
    private final Runnable onCancel;
    private final long preferredEpisodeId;
    private final String preferredEpisodeUri;
    private final long preferredPosition;
    private final long preferredDuration;
    private final long preferredSelectionStart;
    private final long preferredSelectionEnd;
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
    private final Handler waveformHandler = new Handler(Looper.getMainLooper());
    private final Runnable debouncedWaveformLoad = this::loadWaveform;
    private final Runnable debouncedHighResLoad = this::loadHighResWaveform;
    private final Runnable delayedWaveformPrefetch = this::startWaveformPrefetch;
    private final SkipPlayheadInterpolator playheadInterpolator = new SkipPlayheadInterpolator();
    private final Runnable cursorAnimation = this::onCursorAnimationFrame;
    private Disposable episodesTask;
    private SkipTask waveformTask;
    private SkipTask highResTask;
    private SkipTask prefetchTask;
    private SkipTask sampleTask;
    private Player mediaPlayer;
    private EpisodeInfo episode;
    private SkipWaveformCache waveformCache;
    private SkipWaveform highResWaveform;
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
    private int highResGeneration;
    private int prefetchGeneration;
    private int sampleGeneration;

    public SampleEditorView(Context context, long feedId, SkipRule rule, SkipMarker marker, int replaceIndex,
                            long preferredEpisodeId, String preferredEpisodeUri, long preferredPosition,
                            long preferredDuration,
                            Consumer<SkipSampleResult> onSaved, Runnable onCancel) {
        this(context, feedId, rule, marker, replaceIndex, preferredEpisodeId, preferredEpisodeUri,
                preferredPosition, preferredDuration, -1, -1, onSaved, onCancel);
    }

    public SampleEditorView(Context context, long feedId, SkipRule rule, SkipMarker marker, int replaceIndex,
                            long preferredEpisodeId, String preferredEpisodeUri, long preferredPosition,
                            long preferredDuration, long preferredSelectionStart, long preferredSelectionEnd,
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
        this.preferredSelectionStart = preferredSelectionStart;
        this.preferredSelectionEnd = preferredSelectionEnd;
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
                cancelHighResWaveformLoad();
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                scrubberDragging = false;
                if (episode != null) {
                    playheadInterpolator.reset(playbackCursor, SystemClock.elapsedRealtime());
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
            if (checkedId == R.id.audioSkipStepFine) {
                fineStep = 50;
            } else if (checkedId == R.id.audioSkipStepMedium) {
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
        cancelHighResWaveformLoad();
        cancelWaveformPrefetch();
        cancelSampleExtraction();
        highResWaveform = null;
        releasePreview();
        waveformView.removeCallbacks(cursorAnimation);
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
        cancelHighResWaveformLoad();
        cancelWaveformPrefetch();
        cancelSampleExtraction();
        highResWaveform = null;
        waveformView.setWaveform(null);
        episode = value;
        waveformCache = cacheForEpisode(value);
        episodeDuration = Math.max(1, value.durationMs);
        boolean preferred = isPreferredEpisode(value);
        long initialPosition = preferred && preferredPosition >= 0 ? preferredPosition : -1;
        long initialSelectionStart = preferred ? preferredSelectionStart : -1;
        long initialSelectionEnd = preferred ? preferredSelectionEnd : -1;
        SkipSelectionMath.InitialState initial = SkipSelectionMath.initialState(
                episodeDuration, initialPosition, initialSelectionStart, initialSelectionEnd);
        windowStart = initial.windowStart;
        windowLength = initial.windowLength;
        selectionStart = initial.selectionStart;
        selectionEnd = initial.selectionEnd;
        playbackCursor = initial.cursor;
        playheadInterpolator.reset(playbackCursor, SystemClock.elapsedRealtime());
        windowPosition.setMax((int) episodeDuration);
        scrubberStartLabel.setText(SkipSelectionMath.formatShortTime(0));
        scrubberEndLabel.setText(SkipSelectionMath.formatShortTime(episodeDuration));
        waveformView.setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
        setSelectionInputs();
        updateHeaderReadouts();
        updateCursorProgress();
        updateStreamControls();
        applyCachedWaveform(true);
        loadWaveformNow();
    }

    private static SkipWaveformCache cacheForEpisode(EpisodeInfo value) {
        String key = episodeCacheKey(value);
        synchronized (WAVEFORM_CACHES) {
            SkipWaveformCache cache = WAVEFORM_CACHES.get(key);
            if (cache == null) {
                cache = new SkipWaveformCache();
                WAVEFORM_CACHES.put(key, cache);
                while (WAVEFORM_CACHES.size() > MAX_CACHED_EPISODES) {
                    Iterator<Map.Entry<String, SkipWaveformCache>> iterator = WAVEFORM_CACHES.entrySet().iterator();
                    if (iterator.hasNext()) {
                        iterator.next();
                        iterator.remove();
                    }
                }
            }
            return cache;
        }
    }

    private static String episodeCacheKey(EpisodeInfo value) {
        String base = value.uri + ":" + value.durationMs;
        if (value.uri.getScheme() == null || "file".equals(value.uri.getScheme())) {
            String path = value.uri.getPath();
            if (path != null) {
                return base + ":" + new File(path).lastModified();
            }
        }
        return base;
    }

    private static void setTextIfChanged(TextView view, String text) {
        if (!text.contentEquals(view.getText())) {
            view.setText(text);
        }
    }

    private static void setEnabledIfChanged(View view, boolean enabled) {
        if (view.isEnabled() != enabled) {
            view.setEnabled(enabled);
        }
    }

    private void updateCursorProgress() {
        if (!scrubberDragging) {
            int progress = (int) playbackCursor;
            if (windowPosition.getProgress() != progress) {
                windowPosition.setProgress(progress);
            }
        }
        setTextIfChanged(cursorTimeLabel, AudioSkipRulesActivity.formatTime(playbackCursor));
    }

    private void updateHeaderReadouts() {
        long duration = Math.max(0, selectionEnd - selectionStart);
        setTextIfChanged(selectionDurationLabel, SkipSelectionMath.formatCompactDuration(duration));
        setTextIfChanged(zoomLabel, SkipSelectionMath.formatCompactDuration(windowLength));
        long minLength = Math.min(SkipSelectionMath.MIN_WINDOW_MS, episodeDuration);
        long maxLength = Math.min(SkipSelectionMath.MAX_WINDOW_MS, episodeDuration);
        setEnabledIfChanged(zoomIn, episode != null && windowLength > minLength);
        setEnabledIfChanged(zoomOut, episode != null && windowLength < maxLength);
    }

    private void applyCachedWaveform(boolean force) {
        if (episode == null || waveformCache == null) {
            return;
        }
        long end = Math.min(episodeDuration, windowStart + windowLength);
        if (end <= windowStart) {
            return;
        }
        if (!force) {
            SkipWaveform current = waveformView.getWaveform();
            if (current != null && current.startMs <= windowStart && current.endMs >= end) {
                return;
            }
        }
        long pad = Math.min(windowLength / 2, 30_000);
        long sliceStart = Math.max(0, windowStart - pad);
        long sliceEnd = Math.min(episodeDuration, end + pad);
        waveformView.setWaveform(waveformCache.slice(sliceStart, sliceEnd));
    }

    private void updateStreamingCoverageStatus() {
        if (episode != null && SkipStreamingSource.isStreaming(episode.uri) && waveformCache != null
                && !waveformCache.isCovered(selectionStart, selectionEnd)) {
            setStatus(R.string.audio_skip_stream_sample_unavailable, false);
        } else {
            setStatus("", false);
        }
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
        cancelHighResWaveformLoad();
        cancelWaveformPrefetch();
        applyCachedWaveform(false);
        long end = Math.min(episodeDuration, windowStart + windowLength);
        if (waveformCache != null && waveformCache.missingSpan(windowStart, end, episodeDuration) == null) {
            cancelWaveformLoad();
            updateStreamingCoverageStatus();
            maybeScheduleHighResWaveformLoad();
            scheduleWaveformPrefetch();
            return;
        }
        long delayMs = SkipStreamingSource.isStreaming(episode.uri)
                ? STREAM_WAVEFORM_DEBOUNCE_MS : LOCAL_WAVEFORM_DEBOUNCE_MS;
        waveformHandler.postDelayed(debouncedWaveformLoad, delayMs);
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

    static boolean isDeepZoom(long windowLengthMs, int columnCount) {
        if (windowLengthMs <= 0) {
            return false;
        }
        if (windowLengthMs < DEEP_ZOOM_WINDOW_MS) {
            return true;
        }
        return columnCount > 0 && windowLengthMs < (long) columnCount * SkipWaveformCache.BUCKET_MS;
    }

    static boolean isHighResAdequate(SkipWaveform candidate, long viewStart, long viewEnd, int columnCount) {
        if (candidate == null || viewEnd <= viewStart || candidate.maximum.length == 0
                || candidate.endMs <= candidate.startMs) {
            return false;
        }
        if (candidate.startMs > viewStart || candidate.endMs < viewEnd) {
            return false;
        }
        if (candidate.maximum.length >= MAX_HIGH_RES_POINTS
                && (candidate.endMs - candidate.startMs) <= (viewEnd - viewStart) * 2L) {
            return true;
        }
        int effectiveColumns = Math.max(1, columnCount);
        double candidateStepMs = (double) (candidate.endMs - candidate.startMs) / candidate.maximum.length;
        double columnMs = (double) (viewEnd - viewStart) / effectiveColumns;
        return candidateStepMs <= columnMs * 1.1;
    }

    static int highResPointCount(long requestStartMs, long requestEndMs, long viewLengthMs, int columnCount) {
        long requestSpan = Math.max(1, requestEndMs - requestStartMs);
        long effectiveView = Math.max(1, viewLengthMs);
        int effectiveColumns = Math.max(MIN_HIGH_RES_POINTS / 2, columnCount);
        double pointsPerMs = (effectiveColumns * 2.0) / effectiveView;
        int points = (int) Math.ceil(requestSpan * pointsPerMs);
        return Math.max(MIN_HIGH_RES_POINTS, Math.min(MAX_HIGH_RES_POINTS, points));
    }

    private void cancelHighResWaveformLoad() {
        waveformHandler.removeCallbacks(debouncedHighResLoad);
        highResGeneration++;
        if (highResTask != null) {
            highResTask.cancel();
            highResTask = null;
        }
    }

    private boolean showHighResIfAdequate() {
        if (episode == null || highResWaveform == null) {
            return false;
        }
        long end = Math.min(episodeDuration, windowStart + windowLength);
        int columns = waveformView.estimatedColumnCount();
        if (end <= windowStart || !isDeepZoom(windowLength, columns)) {
            return false;
        }
        if (isHighResAdequate(highResWaveform, windowStart, end, columns)) {
            waveformView.setWaveform(highResWaveform);
            return true;
        }
        return false;
    }

    private void maybeScheduleHighResWaveformLoad() {
        if (episode == null || destroyed || waveformLoading || sampleTask != null
                || scrubberDragging || waveformView.isViewportInteracting()) {
            return;
        }
        long end = Math.min(episodeDuration, windowStart + windowLength);
        if (end <= windowStart) {
            return;
        }
        int columns = waveformView.estimatedColumnCount();
        if (!isDeepZoom(windowLength, columns)) {
            cancelHighResWaveformLoad();
            highResWaveform = null;
            return;
        }
        if (showHighResIfAdequate()) {
            return;
        }
        boolean streaming = SkipStreamingSource.isStreaming(episode.uri);
        if (streaming && !SkipStreamingSource.isAvailable(episode.uri)) {
            return;
        }
        waveformHandler.removeCallbacks(debouncedHighResLoad);
        long delayMs = streaming ? STREAM_WAVEFORM_DEBOUNCE_MS : LOCAL_WAVEFORM_DEBOUNCE_MS;
        waveformHandler.postDelayed(debouncedHighResLoad, delayMs);
    }

    private void loadHighResWaveform() {
        if (episode == null || destroyed || waveformLoading || sampleTask != null
                || scrubberDragging || waveformView.isViewportInteracting()) {
            return;
        }
        long viewStart = windowStart;
        long viewEnd = Math.min(episodeDuration, windowStart + windowLength);
        if (viewEnd <= viewStart) {
            return;
        }
        int columns = waveformView.estimatedColumnCount();
        if (!isDeepZoom(windowLength, columns) || showHighResIfAdequate()) {
            return;
        }
        boolean streaming = SkipStreamingSource.isStreaming(episode.uri);
        if (streaming && !SkipStreamingSource.isAvailable(episode.uri)) {
            return;
        }
        long pad = Math.min(windowLength / 4, HIGH_RES_PAD_MAX_MS);
        long requestStart = Math.max(0, viewStart - pad);
        long requestEnd = Math.min(episodeDuration, viewEnd + pad);
        if (requestEnd - requestStart < 100) {
            return;
        }
        boolean allowNetworkFetch = !streaming || !isStreamingPreviewActive();
        int points = highResPointCount(requestStart, requestEnd, viewEnd - viewStart, columns);
        if (highResTask != null) {
            highResTask.cancel();
            highResTask = null;
        }
        final int generation = ++highResGeneration;
        final SkipWaveformCache targetCache = waveformCache;
        highResTask = manager.extractWaveform(episode.uri, requestStart, requestEnd,
                resolveFocusMs(requestStart, requestEnd), points, SkipPriority.HIGH, allowNetworkFetch,
                new SkipWaveformCallback() {
                    @Override
                    public void onSuccess(SkipWaveform waveform) {
                        post(() -> {
                            if (destroyed || generation != highResGeneration) {
                                return;
                            }
                            highResTask = null;
                            if (episode == null) {
                                return;
                            }
                            long currentEnd = Math.min(episodeDuration, windowStart + windowLength);
                            boolean wasCovered = targetCache != null
                                    && targetCache.isCovered(windowStart, currentEnd);
                            if (targetCache != null) {
                                targetCache.put(waveform, true);
                            }
                            int currentColumns = waveformView.estimatedColumnCount();
                            boolean adequate = isHighResAdequate(waveform, windowStart, currentEnd, currentColumns);
                            boolean boundaryCover = waveform.startMs <= windowStart + SkipWaveformCache.BUCKET_MS
                                    && waveform.endMs >= currentEnd - SkipWaveformCache.BUCKET_MS
                                    && (!streaming || !wasCovered);
                            if (adequate || boundaryCover) {
                                highResWaveform = waveform;
                                if (!scrubberDragging && !waveformView.isViewportInteracting()) {
                                    waveformView.setWaveform(waveform);
                                }
                            }
                            scheduleWaveformPrefetch();
                        });
                    }

                    @Override
                    public void onError(Throwable error) {
                        post(() -> {
                            if (destroyed || generation != highResGeneration) {
                                return;
                            }
                            highResTask = null;
                            scheduleWaveformPrefetch();
                        });
                    }
                });
    }

    private void cancelWaveformPrefetch() {
        waveformHandler.removeCallbacks(delayedWaveformPrefetch);
        prefetchGeneration++;
        if (prefetchTask != null) {
            prefetchTask.cancel();
            prefetchTask = null;
        }
    }

    private void scheduleWaveformPrefetch() {
        if (episode == null || destroyed || waveformCache == null || waveformLoading || sampleTask != null) {
            return;
        }
        if (SkipStreamingSource.isStreaming(episode.uri) && !SkipStreamingSource.isAvailable(episode.uri)) {
            return;
        }
        waveformHandler.removeCallbacks(delayedWaveformPrefetch);
        waveformHandler.postDelayed(delayedWaveformPrefetch, PREFETCH_SETTLE_DELAY_MS);
    }

    private boolean isStreamingPreviewActive() {
        return episode != null && SkipStreamingSource.isStreaming(episode.uri)
                && mediaPlayer != null && (playbackRequested || mediaPlayer.isPlaying());
    }

    private void startWaveformPrefetch() {
        if (episode == null || destroyed || waveformCache == null || waveformLoading || highResTask != null
                || sampleTask != null || scrubberDragging || waveformView.isInteracting()) {
            return;
        }
        boolean streaming = SkipStreamingSource.isStreaming(episode.uri);
        if (streaming && !SkipStreamingSource.isAvailable(episode.uri)) {
            return;
        }
        long viewStart = windowStart;
        long viewEnd = Math.min(episodeDuration, windowStart + windowLength);
        if (viewEnd <= viewStart || waveformCache.missingSpan(viewStart, viewEnd, episodeDuration) != null) {
            return;
        }
        SkipWaveformCache.Range next = waveformCache.nextPrefetchSpan(
                viewStart, viewEnd, episodeDuration, streaming);
        if (next == null) {
            return;
        }
        final int generation = ++prefetchGeneration;
        if (prefetchTask != null) {
            prefetchTask.cancel();
            prefetchTask = null;
        }
        prefetchWaveformSegment(next, generation, MAX_PREFETCH_CHUNKS, streaming);
    }

    private void prefetchWaveformSegment(SkipWaveformCache.Range segment, int generation,
                                         int remainingChunks, boolean streaming) {
        if (episode == null || destroyed || generation != prefetchGeneration || highResTask != null
                || waveformLoading || sampleTask != null || scrubberDragging || waveformView.isInteracting()) {
            return;
        }
        if (streaming && !SkipStreamingSource.isAvailable(episode.uri)) {
            return;
        }
        boolean allowNetworkFetch = !streaming || !isStreamingPreviewActive();
        final SkipWaveformCache targetCache = waveformCache;
        int points = targetCache != null
                ? targetCache.recommendedPointCount(segment.startMs, segment.endMs) : 320;
        prefetchTask = manager.extractWaveform(episode.uri, segment.startMs, segment.endMs, -1, points,
                SkipPriority.BACKGROUND, allowNetworkFetch, new SkipWaveformCallback() {
                    @Override
                    public void onProgress(SkipWaveform waveform) {
                        post(() -> {
                            if (destroyed || generation != prefetchGeneration || targetCache == null) {
                                return;
                            }
                            targetCache.put(waveform, false);
                        });
                    }

                    @Override
                    public void onSuccess(SkipWaveform waveform) {
                        post(() -> {
                            if (destroyed || generation != prefetchGeneration) {
                                return;
                            }
                            prefetchTask = null;
                            if (targetCache == null || episode == null) {
                                return;
                            }
                            targetCache.put(waveform, true);
                            boolean fullSegment = waveform.startMs <= segment.startMs + SkipWaveformCache.BUCKET_MS
                                    && waveform.endMs >= segment.endMs - SkipWaveformCache.BUCKET_MS;
                            if (remainingChunks > 1 && fullSegment) {
                                long viewEnd = Math.min(episodeDuration, windowStart + windowLength);
                                SkipWaveformCache.Range next = targetCache.nextPrefetchSpan(
                                        windowStart, viewEnd, episodeDuration, streaming);
                                if (next != null) {
                                    prefetchWaveformSegment(next, generation, remainingChunks - 1, streaming);
                                }
                            }
                        });
                    }

                    @Override
                    public void onError(Throwable error) {
                        post(() -> {
                            if (destroyed || generation != prefetchGeneration) {
                                return;
                            }
                            prefetchTask = null;
                        });
                    }
                });
    }

    private void loadWaveform() {
        if (episode == null || destroyed) {
            return;
        }
        cancelWaveformPrefetch();
        cancelHighResWaveformLoad();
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
        if (!isDeepZoom(windowLength, waveformView.estimatedColumnCount())) {
            highResWaveform = null;
        }
        applyCachedWaveform(false);
        SkipWaveformCache.Range missing = waveformCache != null
                ? waveformCache.missingSpan(start, end, episodeDuration)
                : new SkipWaveformCache.Range(start, end);
        if (missing == null) {
            setWaveformLoading(false);
            updateStreamingCoverageStatus();
            maybeScheduleHighResWaveformLoad();
            scheduleWaveformPrefetch();
            return;
        }
        loadWaveformSegment(missing, generation, MAX_CHAINED_WAVEFORM_SEGMENTS);
    }

    private void loadWaveformSegment(SkipWaveformCache.Range segment, int generation, int remainingSegments) {
        if (episode == null || destroyed || generation != waveformGeneration) {
            return;
        }
        setWaveformLoading(true);
        setStatus("", false);
        updateStreamControls();
        long focusMs = resolveFocusMs(segment.startMs, segment.endMs);
        int points = waveformCache != null
                ? waveformCache.recommendedPointCount(segment.startMs, segment.endMs) : 320;
        final SkipWaveformCache targetCache = waveformCache;
        waveformTask = manager.extractWaveform(episode.uri, segment.startMs, segment.endMs, focusMs, points,
                new SkipWaveformCallback() {
                    @Override
                    public void onProgress(SkipWaveform waveform) {
                        post(() -> {
                            if (destroyed || generation != waveformGeneration) {
                                return;
                            }
                            if (targetCache != null) {
                                targetCache.put(waveform, false);
                                long viewEnd = Math.min(episodeDuration, windowStart + windowLength);
                                SkipWaveform stitched = targetCache.slice(windowStart, viewEnd);
                                waveformView.setWaveform(stitched != null ? stitched : waveform);
                            } else {
                                waveformView.setWaveform(waveform);
                            }
                        });
                    }

                    @Override
                    public void onSuccess(SkipWaveform waveform) {
                        post(() -> {
                            if (destroyed || generation != waveformGeneration) {
                                return;
                            }
                            waveformTask = null;
                            if (targetCache != null) {
                                targetCache.put(waveform, true);
                                applyCachedWaveform(true);
                                long viewEnd = Math.min(episodeDuration, windowStart + windowLength);
                                boolean fullSegment = waveform.startMs <= segment.startMs + SkipWaveformCache.BUCKET_MS
                                        && waveform.endMs >= segment.endMs - SkipWaveformCache.BUCKET_MS;
                                if (remainingSegments > 1 && fullSegment) {
                                    SkipWaveformCache.Range next = targetCache.missingSpan(
                                            windowStart, viewEnd, episodeDuration);
                                    if (next != null
                                            && next.startMs >= segment.endMs - SkipWaveformCache.BUCKET_MS) {
                                        loadWaveformSegment(next, generation, remainingSegments - 1);
                                        return;
                                    }
                                }
                                setWaveformLoading(false);
                                updateStreamingCoverageStatus();
                                if (fullSegment) {
                                    maybeScheduleHighResWaveformLoad();
                                    scheduleWaveformPrefetch();
                                }
                            } else {
                                setWaveformLoading(false);
                                waveformView.setWaveform(waveform);
                                if (episode != null && SkipStreamingSource.isStreaming(episode.uri)
                                        && (selectionStart < waveform.startMs || selectionEnd > waveform.endMs)) {
                                    setStatus(R.string.audio_skip_stream_sample_unavailable, false);
                                } else {
                                    setStatus("", false);
                                }
                            }
                        });
                    }

                    @Override
                    public void onError(Throwable error) {
                        post(() -> {
                            if (destroyed || generation != waveformGeneration) {
                                return;
                            }
                            waveformTask = null;
                            setWaveformLoading(false);
                            if (episode != null && SkipStreamingSource.isStreaming(episode.uri)
                                    && error instanceof SkipStreamingSource.UnavailableException) {
                                Log.w("SampleEditorView", "Streaming waveform unavailable for "
                                        + segment.startMs + "-" + segment.endMs + " ms", error);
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

    private void updateSelectionDuringDrag() {
        waveformView.setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
        setTextIfChanged(selectionDurationLabel,
                SkipSelectionMath.formatCompactDuration(Math.max(0, selectionEnd - selectionStart)));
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
            setEnabledIfChanged(play, false);
            setEnabledIfChanged(save, false);
            return;
        }
        boolean available = !SkipStreamingSource.isStreaming(episode.uri)
                || SkipStreamingSource.isAvailable(episode.uri);
        setEnabledIfChanged(play, available);
        setEnabledIfChanged(save, available && sampleTask == null);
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
        cancelHighResWaveformLoad();
        cancelWaveformPrefetch();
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
        if (SkipStreamingSource.isStreaming(episode.uri)) {
            cancelHighResWaveformLoad();
            cancelWaveformPrefetch();
        }
        playbackRequested = true;
        updatePlayButtonState();
        if (mediaPlayer != null && playerPrepared) {
            long start = playbackStartPosition();
            playbackCursor = start;
            playheadInterpolator.reset(start, SystemClock.elapsedRealtime());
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
                            playheadInterpolator.reset(selectionStart, SystemClock.elapsedRealtime());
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
                            playheadInterpolator.reset(start, SystemClock.elapsedRealtime());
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
        waveformView.removeCallbacks(cursorAnimation);
        playbackRequested = false;
        long nowMs = SystemClock.elapsedRealtime();
        if (ended) {
            playbackCursor = episodeDuration;
            playheadInterpolator.reset(episodeDuration, nowMs);
        } else if (mediaPlayer != null && playerPrepared) {
            long reported = Math.max(0, Math.min(episodeDuration, mediaPlayer.getCurrentPosition()));
            playbackCursor = playheadInterpolator.update(reported, false, nowMs, 0, episodeDuration);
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
        if (!destroyed && episode != null && SkipStreamingSource.isStreaming(episode.uri)
                && !waveformLoading && sampleTask == null) {
            maybeScheduleHighResWaveformLoad();
            scheduleWaveformPrefetch();
        }
    }

    private void releasePreview() {
        waveformView.removeCallbacks(cursorAnimation);
        playbackRequested = false;
        Player player = mediaPlayer;
        mediaPlayer = null;
        if (player != null) {
            if (playerPrepared) {
                long nowMs = SystemClock.elapsedRealtime();
                long reported = Math.max(0, Math.min(episodeDuration, player.getCurrentPosition()));
                playbackCursor = playheadInterpolator.update(reported, false, nowMs, 0, episodeDuration);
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
        waveformView.removeCallbacks(cursorAnimation);
        waveformView.postOnAnimation(cursorAnimation);
    }

    private void onCursorAnimationFrame() {
        if (mediaPlayer == null || !playerPrepared || !playbackRequested || destroyed) {
            return;
        }
        if (!scrubberDragging) {
            long nowMs = SystemClock.elapsedRealtime();
            boolean activePlaying = mediaPlayer.isPlaying()
                    && mediaPlayer.getPlaybackState() == Player.STATE_READY;
            long previousCursor = playbackCursor;
            long reported = Math.max(0, Math.min(episodeDuration, mediaPlayer.getCurrentPosition()));
            long maxBound = loop.isChecked() ? Math.min(episodeDuration, selectionEnd) : episodeDuration;
            playbackCursor = playheadInterpolator.update(reported, activePlaying, nowMs, 0, maxBound);
            if (loop.isChecked() && playbackCursor >= selectionEnd) {
                playbackCursor = selectionStart;
                playheadInterpolator.reset(selectionStart, nowMs);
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
        waveformView.postOnAnimation(cursorAnimation);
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
        playheadInterpolator.reset(playbackCursor, SystemClock.elapsedRealtime());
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
        playheadInterpolator.reset(playbackCursor, SystemClock.elapsedRealtime());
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
        playbackCursor = Math.max(0, Math.min(episodeDuration, targetCursor));
        playheadInterpolator.reset(playbackCursor, SystemClock.elapsedRealtime());
        if (mediaPlayer != null && playerPrepared) {
            mediaPlayer.seekTo(playbackCursor);
        }
        long focus = start ? selectionStart : selectionEnd;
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

    SkipWaveform getDisplayedWaveform() {
        return waveformView.getWaveform();
    }

    void stopPlayback() {
        cancelHighResWaveformLoad();
        cancelWaveformPrefetch();
        releasePreview();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE && !destroyed) {
            cancelHighResWaveformLoad();
            cancelWaveformPrefetch();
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
        private static final long EDGE_PAN_MIN_INTERVAL_MS = 16;
        private static final long EDGE_PAN_MAX_ELAPSED_MS = 100;
        private static final long EDGE_PAN_WINDOW_DIVISOR_MS = 750;

        private final Paint waveformPaint = new Paint();
        private final Paint selectedWaveformPaint = new Paint();
        private final Paint selectionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handleGripPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cursorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rulerTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rulerLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint baselinePaint = new Paint();
        private final Paint calloutBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint calloutTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF tempRect = new RectF();
        private final Path cursorHeadPath = new Path();
        private final ScaleGestureDetector scaleDetector;
        private final float touchSlop;
        private final float rulerHeight;
        private final float rulerTickTop;
        private final float rulerTextY;
        private final float rulerEdgePad;
        private final float rulerMinGap;
        private final float rulerLabelGap;
        private final float stepPx;
        private final int hairlineStrokePx;
        private final boolean hairlineOddStroke;
        private final float barInset;
        private final float barAmplitudePad;
        private final float handleVisibleMargin;
        private final float handleHitRadius;
        private final float handleInactiveLineHalf;
        private final float handleActiveLineHalf;
        private final float handleInactivePillW;
        private final float handleActivePillW;
        private final float handleInactivePillH;
        private final float handleActivePillH;
        private final float handleRadius;
        private final float handleGripOffset;
        private final float handleGripHalfH;
        private final float cursorLineTop;
        private final float cursorTriHalf;
        private final float cursorTriTop;
        private final float cursorTriBottom;
        private final float calloutPadX;
        private final float calloutEdgePad;
        private final float calloutTop;
        private final float calloutBottom;
        private final float calloutRadius;
        private final float calloutTextY;
        private final float edgeMargin;

        private SkipWaveform waveform;
        private long rangeStart;
        private long rangeEnd;
        private long start;
        private long end;
        private int mode;
        private float downX;
        private float lastX;
        private long lastEdgePanUptimeMs;
        private boolean edgePanned;
        private boolean movedBeyondSlop;
        private boolean scaling;

        private boolean rulerDirty = true;
        private float[] rulerTickLines = new float[64];
        private int rulerTickLineCount;
        private String[] rulerLabels = new String[16];
        private float[] rulerLabelX = new float[16];
        private int rulerLabelCount;

        private boolean barsDirty = true;
        private float[] barLines = new float[0];
        private long[] barMidTimes = new long[0];
        private int barCount;

        private boolean layerDirty = true;
        private Bitmap cachedLayer;
        private Canvas cachedLayerCanvas;

        private long cachedCalloutTimeMs = Long.MIN_VALUE;
        private String cachedCalloutText = "";
        private float cachedCalloutWidth;

        WaveformView(Context context) {
            super(context);
            setContentDescription(context.getString(R.string.audio_skip_waveform_accessibility));
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            final int onSurfaceVariant = MaterialColors.getColor(this, R.attr.colorOnSurfaceVariant);
            final int primary = MaterialColors.getColor(this, R.attr.colorPrimary);
            final int onPrimary = MaterialColors.getColor(this, R.attr.colorOnPrimary);
            final int primaryContainer = MaterialColors.getColor(this, R.attr.colorPrimaryContainer);
            final int errorColor = MaterialColors.getColor(this, R.attr.colorError);

            rulerHeight = dpFloat(24f);
            rulerTickTop = rulerHeight - dpFloat(5f);
            rulerTextY = rulerHeight - dpFloat(8f);
            rulerEdgePad = dpFloat(4f);
            rulerMinGap = dpFloat(48f);
            rulerLabelGap = dpFloat(6f);
            stepPx = Math.max(2f, Math.round(dpFloat(1f)));
            hairlineStrokePx = Math.max(1, Math.round(stepPx * 0.5f));
            hairlineOddStroke = (hairlineStrokePx & 1) != 0;
            barInset = dpFloat(4f);
            barAmplitudePad = dpFloat(6f);
            handleVisibleMargin = dpFloat(12f);
            handleHitRadius = dpFloat(30f);
            handleInactiveLineHalf = dpFloat(1.25f);
            handleActiveLineHalf = dpFloat(1.8f);
            handleInactivePillW = dpFloat(6f);
            handleActivePillW = dpFloat(7f);
            handleInactivePillH = dpFloat(15f);
            handleActivePillH = dpFloat(18f);
            handleRadius = dpFloat(6f);
            handleGripOffset = dpFloat(2f);
            handleGripHalfH = dpFloat(6f);
            cursorLineTop = rulerHeight - dpFloat(6f);
            cursorTriHalf = dpFloat(5f);
            cursorTriTop = rulerHeight - dpFloat(10f);
            cursorTriBottom = rulerHeight - dpFloat(2f);
            calloutPadX = dpFloat(7f);
            calloutEdgePad = dpFloat(4f);
            calloutTop = dpFloat(2f);
            calloutBottom = rulerHeight - dpFloat(2f);
            calloutRadius = (calloutBottom - calloutTop) / 2f;
            edgeMargin = dpFloat(16f);

            waveformPaint.setAntiAlias(false);
            waveformPaint.setColor(ColorUtils.setAlphaComponent(onSurfaceVariant, 200));
            waveformPaint.setStrokeCap(Paint.Cap.BUTT);
            waveformPaint.setStrokeWidth(hairlineStrokePx);

            selectedWaveformPaint.setAntiAlias(false);
            selectedWaveformPaint.setColor(ColorUtils.setAlphaComponent(primary, 255));
            selectedWaveformPaint.setStrokeCap(Paint.Cap.BUTT);
            selectedWaveformPaint.setStrokeWidth(hairlineStrokePx);

            selectionPaint.setColor(ColorUtils.setAlphaComponent(primaryContainer, 125));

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

            baselinePaint.setAntiAlias(false);
            baselinePaint.setColor(ColorUtils.setAlphaComponent(onSurfaceVariant, 65));
            baselinePaint.setStrokeWidth(1f);

            calloutBgPaint.setColor(primary);
            calloutTextPaint.setColor(onPrimary);
            calloutTextPaint.setTextSize(dpFloat(11f));
            calloutTextPaint.setFakeBoldText(true);
            calloutTextPaint.setFontFeatureSettings("tnum");
            Paint.FontMetrics calloutMetrics = calloutTextPaint.getFontMetrics();
            calloutTextY = (calloutTop + calloutBottom) / 2f
                    - (calloutMetrics.ascent + calloutMetrics.descent) / 2f;

            scaleDetector = new ScaleGestureDetector(context,
                    new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        @Override
                        public boolean onScaleBegin(ScaleGestureDetector detector) {
                            scaling = true;
                            mode = MODE_NONE;
                            cancelHighResWaveformLoad();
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
                            if (zoomed.startMs == windowStart && zoomed.lengthMs == windowLength) {
                                return true;
                            }
                            windowStart = zoomed.startMs;
                            windowLength = zoomed.lengthMs;
                            applyCachedWaveform(false);
                            setRange(windowStart, windowStart + windowLength, selectionStart, selectionEnd);
                            setTextIfChanged(zoomLabel, SkipSelectionMath.formatCompactDuration(windowLength));
                            return true;
                        }

                        @Override
                        public void onScaleEnd(ScaleGestureDetector detector) {
                            scaling = false;
                            updateHeaderReadouts();
                            loadWaveformNow();
                        }
                    });
        }

        boolean isInteracting() {
            return mode != MODE_NONE || scaling;
        }

        boolean isViewportInteracting() {
            return mode == MODE_PAN || scaling || edgePanned;
        }

        int estimatedColumnCount() {
            int width = getWidth();
            if (width <= 0) {
                return 0;
            }
            return Math.max(1, (int) Math.ceil(width / stepPx));
        }

        SkipWaveform getWaveform() {
            return waveform;
        }

        void setWaveform(SkipWaveform waveform) {
            if (this.waveform == waveform) {
                return;
            }
            this.waveform = waveform;
            barsDirty = true;
            layerDirty = true;
            invalidate();
        }

        void setRange(long rangeStart, long rangeEnd, long start, long end) {
            boolean rangeChanged = this.rangeStart != rangeStart || this.rangeEnd != rangeEnd;
            boolean selectionChanged = this.start != start || this.end != end;
            if (!rangeChanged && !selectionChanged) {
                return;
            }
            this.rangeStart = rangeStart;
            this.rangeEnd = rangeEnd;
            this.start = start;
            this.end = end;
            if (rangeChanged) {
                rulerDirty = true;
                barsDirty = true;
            }
            layerDirty = true;
            invalidate();
        }

        @Override
        protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            rulerDirty = true;
            barsDirty = true;
            layerDirty = true;
            releaseCachedLayer();
            if (width > 0 && oldWidth == 0 && episode != null) {
                maybeScheduleHighResWaveformLoad();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            releaseCachedLayer();
            super.onDetachedFromWindow();
        }

        private void releaseCachedLayer() {
            if (cachedLayer != null) {
                cachedLayer.recycle();
                cachedLayer = null;
                cachedLayerCanvas = null;
            }
            layerDirty = true;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int widthInt = getWidth();
            int heightInt = getHeight();
            if (widthInt <= 0 || heightInt <= 0 || rangeEnd <= rangeStart) {
                return;
            }
            float width = widthInt;
            float height = heightInt;
            float waveTop = rulerHeight;
            float waveHeight = Math.max(1f, height - waveTop);
            float centerY = waveTop + waveHeight / 2f;

            if (rulerDirty) {
                rebuildRulerCache(width);
            }
            if (barsDirty) {
                rebuildBarsCache(width, waveTop, waveHeight, centerY);
            }

            if (isInteracting()) {
                drawStaticLayer(canvas, width, height, waveTop, centerY);
            } else {
                ensureCachedLayer(widthInt, heightInt, width, height, waveTop, centerY);
                if (cachedLayer != null) {
                    canvas.drawBitmap(cachedLayer, 0, 0, null);
                } else {
                    drawStaticLayer(canvas, width, height, waveTop, centerY);
                }
            }

            float left = positionX(start);
            float right = positionX(end);
            if (left >= -handleVisibleMargin && left <= width + handleVisibleMargin) {
                drawHandle(canvas, left, waveTop, height, mode == MODE_START_HANDLE);
            }
            if (right >= -handleVisibleMargin && right <= width + handleVisibleMargin) {
                drawHandle(canvas, right, waveTop, height, mode == MODE_END_HANDLE);
            }

            float cursorX = positionX(playbackCursor);
            if (cursorX >= 0 && cursorX <= width) {
                drawCursor(canvas, cursorX, height);
            }

            if (mode == MODE_START_HANDLE) {
                drawCallout(canvas, left, start, width);
            } else if (mode == MODE_END_HANDLE) {
                drawCallout(canvas, right, end, width);
            }
        }

        private void ensureCachedLayer(int widthInt, int heightInt, float width, float height,
                                       float waveTop, float centerY) {
            if (!layerDirty && cachedLayer != null && cachedLayer.getWidth() == widthInt
                    && cachedLayer.getHeight() == heightInt) {
                return;
            }
            if (cachedLayer == null || cachedLayer.getWidth() != widthInt || cachedLayer.getHeight() != heightInt) {
                releaseCachedLayer();
                cachedLayer = Bitmap.createBitmap(widthInt, heightInt, Bitmap.Config.ARGB_8888);
                cachedLayerCanvas = new Canvas(cachedLayer);
            } else {
                cachedLayerCanvas.drawColor(0, PorterDuff.Mode.CLEAR);
            }
            drawStaticLayer(cachedLayerCanvas, width, height, waveTop, centerY);
            layerDirty = false;
        }

        private void drawStaticLayer(Canvas canvas, float width, float height, float waveTop, float centerY) {
            drawRuler(canvas, width);

            float left = positionX(start);
            float right = positionX(end);
            float visibleLeft = Math.max(0, Math.min(width, left));
            float visibleRight = Math.max(0, Math.min(width, right));
            if (visibleRight > visibleLeft) {
                canvas.drawRect(visibleLeft, waveTop, visibleRight, height, selectionPaint);
            }

            float baselineY = (float) Math.floor(centerY) + 0.5f;
            canvas.drawLine(0, baselineY, width, baselineY, baselinePaint);
            drawCachedWaveformBars(canvas);
        }

        private void rebuildRulerCache(float width) {
            rulerDirty = false;
            rulerTickLineCount = 0;
            rulerLabelCount = 0;
            long step = SkipSelectionMath.rulerStepMs(rangeEnd - rangeStart);
            long firstTick = ((rangeStart + step - 1) / step) * step;
            float lastLabelRight = -rulerMinGap;
            for (long tick = firstTick; tick <= rangeEnd; tick += step) {
                float x = positionX(tick);
                int coordOffset = rulerTickLineCount * 4;
                if (coordOffset + 4 > rulerTickLines.length) {
                    float[] grown = new float[rulerTickLines.length * 2];
                    System.arraycopy(rulerTickLines, 0, grown, 0, rulerTickLines.length);
                    rulerTickLines = grown;
                }
                rulerTickLines[coordOffset] = x;
                rulerTickLines[coordOffset + 1] = rulerTickTop;
                rulerTickLines[coordOffset + 2] = x;
                rulerTickLines[coordOffset + 3] = rulerHeight;
                rulerTickLineCount++;

                String label = SkipSelectionMath.formatRulerTime(tick, step);
                float labelWidth = rulerTextPaint.measureText(label);
                float labelX = Math.max(rulerEdgePad, Math.min(width - labelWidth - rulerEdgePad,
                        x - labelWidth / 2f));
                if (labelX >= lastLabelRight + rulerLabelGap) {
                    if (rulerLabelCount >= rulerLabels.length) {
                        String[] grownLabels = new String[rulerLabels.length * 2];
                        float[] grownX = new float[rulerLabelX.length * 2];
                        System.arraycopy(rulerLabels, 0, grownLabels, 0, rulerLabels.length);
                        System.arraycopy(rulerLabelX, 0, grownX, 0, rulerLabelX.length);
                        rulerLabels = grownLabels;
                        rulerLabelX = grownX;
                    }
                    rulerLabels[rulerLabelCount] = label;
                    rulerLabelX[rulerLabelCount] = labelX;
                    rulerLabelCount++;
                    lastLabelRight = labelX + labelWidth;
                }
            }
        }

        private void drawRuler(Canvas canvas, float width) {
            canvas.drawLine(0, rulerHeight, width, rulerHeight, rulerLinePaint);
            if (rulerTickLineCount > 0) {
                canvas.drawLines(rulerTickLines, 0, rulerTickLineCount * 4, rulerLinePaint);
            }
            for (int i = 0; i < rulerLabelCount; i++) {
                canvas.drawText(rulerLabels[i], rulerLabelX[i], rulerTextY, rulerTextPaint);
            }
        }

        private void rebuildBarsCache(float width, float waveTop, float waveHeight, float centerY) {
            barsDirty = false;
            barCount = 0;
            SkipWaveform current = waveform;
            if (current == null || current.maximum.length == 0 || current.endMs <= current.startMs) {
                return;
            }
            int maxBars = (int) Math.ceil(width / stepPx) + 2;
            if (barMidTimes.length < maxBars) {
                barMidTimes = new long[maxBars];
                barLines = new float[maxBars * 4];
            }
            float halfAmplitude = (waveHeight / 2f) - barAmplitudePad;
            float minTop = waveTop + barInset;
            float maxBottom = waveTop + waveHeight - barInset;
            float baselineY = (float) Math.floor(centerY) + 0.5f;
            long waveDuration = current.endMs - current.startMs;
            int pointCount = current.maximum.length;
            float visibleStart = Math.max(0, positionX(current.startMs));
            float visibleEnd = Math.min(width, positionX(current.endMs));
            float halfStep = stepPx / 2f;
            float startPx = (float) Math.floor(visibleStart / stepPx) * stepPx + halfStep;
            for (float x = startPx; x <= visibleEnd && barCount < maxBars; x += stepPx) {
                long timeStart = timeForX(x - halfStep);
                long timeEnd = timeForX(x + halfStep);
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
                    float high = current.maximum[index];
                    float low = current.minimum[index];
                    if (high > maxAmp) {
                        maxAmp = high;
                    }
                    if (low < minAmp) {
                        minAmp = low;
                    }
                }
                float upper = maxAmp * halfAmplitude;
                float lower = -minAmp * halfAmplitude;
                if (upper < 0.5f && lower < 0.5f) {
                    continue;
                }
                float drawX = hairlineOddStroke ? (float) Math.floor(x) + 0.5f : Math.round(x);
                int coordOffset = barCount * 4;
                barLines[coordOffset] = drawX;
                barLines[coordOffset + 1] = Math.max(minTop, (float) Math.floor(baselineY - upper));
                barLines[coordOffset + 2] = drawX;
                barLines[coordOffset + 3] = Math.min(maxBottom, (float) Math.ceil(baselineY + lower));
                barMidTimes[barCount] = (timeStart + timeEnd) / 2;
                barCount++;
            }
        }

        private void drawCachedWaveformBars(Canvas canvas) {
            if (barCount == 0) {
                return;
            }
            int firstSelected = barCount;
            int afterSelected = barCount;
            for (int i = 0; i < barCount; i++) {
                long mid = barMidTimes[i];
                if (mid >= start && mid <= end) {
                    if (firstSelected == barCount) {
                        firstSelected = i;
                    }
                    afterSelected = i + 1;
                } else if (mid > end) {
                    break;
                }
            }
            if (firstSelected == barCount) {
                canvas.drawLines(barLines, 0, barCount * 4, waveformPaint);
                return;
            }
            if (firstSelected > 0) {
                canvas.drawLines(barLines, 0, firstSelected * 4, waveformPaint);
            }
            int selectedCount = afterSelected - firstSelected;
            if (selectedCount > 0) {
                canvas.drawLines(barLines, firstSelected * 4, selectedCount * 4, selectedWaveformPaint);
            }
            int trailingCount = barCount - afterSelected;
            if (trailingCount > 0) {
                canvas.drawLines(barLines, afterSelected * 4, trailingCount * 4, waveformPaint);
            }
        }

        private void drawHandle(Canvas canvas, float x, float waveTop, float height, boolean active) {
            float lineHalf = active ? handleActiveLineHalf : handleInactiveLineHalf;
            canvas.drawRect(x - lineHalf, waveTop, x + lineHalf, height, handlePaint);
            float pillHalfW = active ? handleActivePillW : handleInactivePillW;
            float pillHalfH = active ? handleActivePillH : handleInactivePillH;
            float midY = waveTop + (height - waveTop) / 2f;
            tempRect.set(x - pillHalfW, midY - pillHalfH, x + pillHalfW, midY + pillHalfH);
            canvas.drawRoundRect(tempRect, handleRadius, handleRadius, handlePaint);
            canvas.drawLine(x - handleGripOffset, midY - handleGripHalfH,
                    x - handleGripOffset, midY + handleGripHalfH, handleGripPaint);
            canvas.drawLine(x + handleGripOffset, midY - handleGripHalfH,
                    x + handleGripOffset, midY + handleGripHalfH, handleGripPaint);
        }

        private void drawCursor(Canvas canvas, float cursorX, float height) {
            canvas.drawLine(cursorX, cursorLineTop, cursorX, height, cursorPaint);
            cursorHeadPath.reset();
            cursorHeadPath.moveTo(cursorX - cursorTriHalf, cursorTriTop);
            cursorHeadPath.lineTo(cursorX + cursorTriHalf, cursorTriTop);
            cursorHeadPath.lineTo(cursorX, cursorTriBottom);
            cursorHeadPath.close();
            canvas.drawPath(cursorHeadPath, cursorPaint);
        }

        private void drawCallout(Canvas canvas, float x, long timeMs, float width) {
            if (timeMs != cachedCalloutTimeMs) {
                cachedCalloutTimeMs = timeMs;
                cachedCalloutText = AudioSkipRulesActivity.formatTime(timeMs);
                cachedCalloutWidth = calloutTextPaint.measureText(cachedCalloutText);
            }
            float boxWidth = cachedCalloutWidth + calloutPadX * 2f;
            float boxLeft = Math.max(calloutEdgePad,
                    Math.min(width - boxWidth - calloutEdgePad, x - boxWidth / 2f));
            tempRect.set(boxLeft, calloutTop, boxLeft + boxWidth, calloutBottom);
            canvas.drawRoundRect(tempRect, calloutRadius, calloutRadius, calloutBgPaint);
            canvas.drawText(cachedCalloutText, boxLeft + calloutPadX, calloutTextY, calloutTextPaint);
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
                lastEdgePanUptimeMs = 0;
                edgePanned = false;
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
            float startX = positionX(start);
            float endX = positionX(end);
            boolean startHit = startX >= -handleHitRadius && startX <= getWidth() + handleHitRadius
                    && Math.abs(touchX - startX) <= handleHitRadius;
            boolean endHit = endX >= -handleHitRadius && endX <= getWidth() + handleHitRadius
                    && Math.abs(touchX - endX) <= handleHitRadius;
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
                selectionStart = SkipSelectionMath.nudgeStart(
                        value - selectionStart, selectionStart, selectionEnd, episodeDuration);
                maybeEdgePan(rawX);
                if (sampleTask != null) {
                    cancelSampleExtraction();
                }
                updateSelectionDuringDrag();
            } else if (mode == MODE_END_HANDLE) {
                selectionEnd = SkipSelectionMath.nudgeEnd(
                        value - selectionEnd, selectionStart, selectionEnd, episodeDuration);
                maybeEdgePan(rawX);
                if (sampleTask != null) {
                    cancelSampleExtraction();
                }
                updateSelectionDuringDrag();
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
            boolean nearLeft = rawX < edgeMargin && windowStart > 0;
            boolean nearRight = rawX > getWidth() - edgeMargin && windowStart + windowLength < episodeDuration;
            if (!nearLeft && !nearRight) {
                lastEdgePanUptimeMs = 0;
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (lastEdgePanUptimeMs == 0) {
                lastEdgePanUptimeMs = now;
                return;
            }
            long elapsedMs = Math.min(EDGE_PAN_MAX_ELAPSED_MS, now - lastEdgePanUptimeMs);
            if (elapsedMs < EDGE_PAN_MIN_INTERVAL_MS) {
                return;
            }
            lastEdgePanUptimeMs = now;
            long step = Math.max(1, windowLength * elapsedMs / EDGE_PAN_WINDOW_DIVISOR_MS);
            long shifted = SkipSelectionMath.panWindow(
                    windowStart, windowLength, nearLeft ? -step : step, episodeDuration);
            if (shifted != windowStart) {
                windowStart = shifted;
                edgePanned = true;
                scheduleDebouncedWaveformLoad();
            }
        }

        private void finishGesture(float rawX, boolean cancelled) {
            disallowParentIntercept(false);
            final int previousMode = mode;
            mode = MODE_NONE;
            lastEdgePanUptimeMs = 0;
            final boolean didEdgePan = edgePanned;
            edgePanned = false;
            if (!cancelled && previousMode == MODE_PAN && !movedBeyondSlop) {
                float clampedX = Math.max(0, Math.min(getWidth(), rawX));
                seekCursor(timeForX(clampedX), false);
            } else if (previousMode == MODE_PAN && movedBeyondSlop) {
                loadWaveformNow();
            } else if (previousMode == MODE_START_HANDLE || previousMode == MODE_END_HANDLE) {
                setSelectionInputs();
                updateHeaderReadouts();
                updateStreamControls();
                if (didEdgePan) {
                    loadWaveformNow();
                } else {
                    layerDirty = true;
                    invalidate();
                }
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
