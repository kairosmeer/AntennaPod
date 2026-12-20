package de.danoeh.antennapod.ui.screen.feed.preferences.audioskip;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Spinner;
import android.widget.TextView;
import androidx.media3.common.Player;
import androidx.test.core.app.ApplicationProvider;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.playback.service.skip.SkipManager;
import de.danoeh.antennapod.playback.service.skip.SkipMarker;
import de.danoeh.antennapod.playback.service.skip.SkipPreviewPlayer;
import de.danoeh.antennapod.playback.service.skip.SkipPriority;
import de.danoeh.antennapod.playback.service.skip.SkipRule;
import de.danoeh.antennapod.playback.service.skip.SkipStreamingSource;
import de.danoeh.antennapod.playback.service.skip.SkipTask;
import de.danoeh.antennapod.playback.service.skip.SkipWaveform;
import de.danoeh.antennapod.playback.service.skip.SkipWaveformCallback;
import de.danoeh.antennapod.storage.database.PodDBAdapter;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(shadows = {SampleEditorViewTest.SkipManagerShadow.class,
        SampleEditorViewTest.StreamingSourceShadow.class,
        SampleEditorViewTest.PreviewPlayerShadow.class})
public class SampleEditorViewTest {
    @Before
    public void setUp() {
        Context base = ApplicationProvider.getApplicationContext();
        UserPreferences.init(base);
        PodDBAdapter.init(base);
        PodDBAdapter.deleteDatabase();
        SkipManagerShadow.reset();
        StreamingSourceShadow.available = true;
    }

    @Test
    public void nudgeStepToggleSupportsFiftyMillisecondCycleWithHundredMillisecondDefault() throws Exception {
        SampleEditorView editor = createMountedEditor("skip-cache://nudge-" + UUID.randomUUID());
        MaterialButtonToggleGroup stepGroup = editor.findViewById(R.id.audioSkipStepGroup);
        EditText startInput = editor.findViewById(R.id.audioSkipSampleStart);
        View startForward = editor.findViewById(R.id.audioSkipStartForward);
        View startBack = editor.findViewById(R.id.audioSkipStartBack);

        assertEquals(R.id.audioSkipStepSmall, stepGroup.getCheckedButtonId());
        assertEquals("00:06.000", startInput.getText().toString());

        startForward.performClick();
        assertEquals("00:06.100", startInput.getText().toString());

        editor.findViewById(R.id.audioSkipStepFine).performClick();
        assertEquals(R.id.audioSkipStepFine, stepGroup.getCheckedButtonId());
        startForward.performClick();
        assertEquals("00:06.150", startInput.getText().toString());

        editor.findViewById(R.id.audioSkipStepMedium).performClick();
        startForward.performClick();
        assertEquals("00:06.650", startInput.getText().toString());

        editor.findViewById(R.id.audioSkipStepLarge).performClick();
        startForward.performClick();
        assertEquals("00:07.650", startInput.getText().toString());

        editor.findViewById(R.id.audioSkipStepSmall).performClick();
        startBack.performClick();
        assertEquals("00:07.550", startInput.getText().toString());
    }

    @Test
    public void deepZoomReachesFiveHundredMillisecondsTriggersHighResAndRespectsOneFiftySelection() throws Exception {
        SampleEditorView editor = createMountedEditor("skip-cache://zoom-" + UUID.randomUUID());
        MaterialButton zoomIn = editor.findViewById(R.id.audioSkipZoomIn);
        TextView zoomLabel = editor.findViewById(R.id.audioSkipZoomLabel);
        EditText startInput = editor.findViewById(R.id.audioSkipSampleStart);
        EditText endInput = editor.findViewById(R.id.audioSkipSampleEnd);
        TextView status = editor.findViewById(R.id.audioSkipSampleStatus);

        assertEquals("20s", zoomLabel.getText().toString());
        assertTrue(zoomIn.isEnabled());

        for (int tap = 0; tap < 8 && zoomIn.isEnabled(); tap++) {
            zoomIn.performClick();
        }
        assertEquals("0.5s", zoomLabel.getText().toString());
        assertFalse(zoomIn.isEnabled());

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
        assertEquals(1, countHighResRequests());
        WaveformRequest highResRequest = findLastHighResRequest();
        assertNotNull(highResRequest);
        assertEquals(SkipPriority.HIGH, highResRequest.priority);
        assertTrue(highResRequest.pointCount >= 512);
        assertTrue(highResRequest.endMs - highResRequest.startMs <= 1_000);

        FrameLayout container = editor.findViewById(R.id.audioSkipWaveformContainer);
        Bitmap bitmap = Bitmap.createBitmap(960, 480, Bitmap.Config.ARGB_8888);
        container.draw(new Canvas(bitmap));
        bitmap.recycle();

        startInput.setText("00:08.000");
        endInput.setText("00:08.150");
        endInput.onEditorAction(EditorInfo.IME_ACTION_DONE);
        assertEquals("00:08.000", startInput.getText().toString());
        assertEquals("00:08.150", endInput.getText().toString());
        assertEquals(View.GONE, status.getVisibility());

        endInput.setText("00:08.149");
        endInput.onEditorAction(EditorInfo.IME_ACTION_DONE);
        assertEquals(View.VISIBLE, status.getVisibility());
    }

    @Test
    public void deepZoomDuringActiveStreamingPlaybackSkipsNetworkFetch() throws Exception {
        SampleEditorView editor = createMountedEditor("skip-cache://stream-play-" + UUID.randomUUID());
        View play = editor.findViewById(R.id.audioSkipPlaySample);
        MaterialButton zoomIn = editor.findViewById(R.id.audioSkipZoomIn);

        play.performClick();
        SkipManagerShadow.requests.clear();

        for (int tap = 0; tap < 6 && zoomIn.isEnabled(); tap++) {
            zoomIn.performClick();
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
        WaveformRequest highResRequest = findLastHighResRequest();
        assertNotNull(highResRequest);
        assertFalse(highResRequest.allowNetworkFetch);
    }

    @Test
    public void streamingHighResEndingNearEofUpdatesWaveformWhenNotPreviouslyCovered() throws Exception {
        SkipManagerShadow.overrideEndMs = 500;
        SampleEditorView editor = createMountedEditor("skip-cache://stream-eof-" + UUID.randomUUID(), 500L, 1_000L);
        SkipWaveform initial = editor.getDisplayedWaveform();
        assertNotNull(initial);
        assertEquals(500, initial.endMs);

        SkipManagerShadow.overrideEndMs = 990;
        SkipManagerShadow.requests.clear();
        View play = editor.findViewById(R.id.audioSkipPlaySample);
        play.performClick();
        play.performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));

        WaveformRequest highResRequest = findLastHighResRequest();
        assertNotNull(highResRequest);
        assertTrue(highResRequest.pointCount >= 512);
        SkipWaveform displayed = editor.getDisplayedWaveform();
        assertNotNull(displayed);
        assertEquals(990, displayed.endMs);
        assertEquals(highResRequest.pointCount, displayed.maximum.length);
    }

    @Test
    public void maxPointHighResWaveformIsNotTreatedAsAdequateAfterFourXZoom() {
        SkipWaveform wideMaxPoints = new SkipWaveform(8_000, 12_000, new float[4_096], new float[4_096]);
        assertFalse(SampleEditorView.isHighResAdequate(wideMaxPoints, 9_500, 10_500, 2_000));

        SkipWaveform narrowMaxPoints = new SkipWaveform(9_250, 10_750, new float[4_096], new float[4_096]);
        assertTrue(SampleEditorView.isHighResAdequate(narrowMaxPoints, 9_500, 10_500, 6_000));
    }

    @Test
    public void explicitSelectionRangePreSelectsExactMarkerAndZoomsWindow() throws Exception {
        SampleEditorView editor = createMountedEditor(
                "skip-cache://preselect-" + UUID.randomUUID(), 20_000L, 60_000L, 20_000L, 22_000L);
        EditText startInput = editor.findViewById(R.id.audioSkipSampleStart);
        EditText endInput = editor.findViewById(R.id.audioSkipSampleEnd);
        TextView zoomLabel = editor.findViewById(R.id.audioSkipZoomLabel);

        assertEquals("00:20.000", startInput.getText().toString());
        assertEquals("00:22.000", endInput.getText().toString());
        assertEquals("8s", zoomLabel.getText().toString());
    }

    private SampleEditorView createMountedEditor(String episodeUri) throws Exception {
        return createMountedEditor(episodeUri, 10_000L, 60_000L, -1L, -1L);
    }

    private SampleEditorView createMountedEditor(String episodeUri, long positionMs, long durationMs)
            throws Exception {
        return createMountedEditor(episodeUri, positionMs, durationMs, -1L, -1L);
    }

    private SampleEditorView createMountedEditor(String episodeUri, long positionMs, long durationMs,
                                                 long selectionStartMs, long selectionEndMs)
            throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).create().start().resume().visible().get();
        activity.setTheme(R.style.Theme_AntennaPod_Light);
        SkipRule draft = new SkipRule("rule-1", "Ads", true, SkipRule.Type.BETWEEN, 10_000, 120_000,
                SkipRule.MissingEndBehavior.UNTOUCHED, 0, 0, 0, 0, Collections.emptyList());
        SampleEditorView editor = new SampleEditorView(activity, 1L, draft, SkipMarker.START, -1,
                100L, episodeUri, positionMs, durationMs, selectionStartMs, selectionEndMs,
                ignored -> { }, () -> { });
        activity.setContentView(editor);
        editor.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST));
        editor.layout(0, 0, 1080, editor.getMeasuredHeight());
        Spinner spinner = editor.findViewById(R.id.audioSkipSampleEpisode);
        long deadline = System.currentTimeMillis() + 5_000;
        while (spinner.getCount() == 0 && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertTrue(spinner.getCount() > 0);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
        return editor;
    }

    private static int countHighResRequests() {
        int count = 0;
        for (WaveformRequest request : new ArrayList<>(SkipManagerShadow.requests)) {
            if (request.priority == SkipPriority.HIGH) {
                count++;
            }
        }
        return count;
    }

    private static WaveformRequest findLastHighResRequest() {
        List<WaveformRequest> copy = new ArrayList<>(SkipManagerShadow.requests);
        for (int index = copy.size() - 1; index >= 0; index--) {
            WaveformRequest request = copy.get(index);
            if (request.priority == SkipPriority.HIGH) {
                return request;
            }
        }
        return null;
    }

    static final class WaveformRequest {
        final long startMs;
        final long endMs;
        final int pointCount;
        final SkipPriority priority;
        final boolean allowNetworkFetch;

        WaveformRequest(long startMs, long endMs, int pointCount,
                        SkipPriority priority, boolean allowNetworkFetch) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.pointCount = pointCount;
            this.priority = priority;
            this.allowNetworkFetch = allowNetworkFetch;
        }
    }

    @Implements(SkipManager.class)
    public static class SkipManagerShadow {
        static final List<WaveformRequest> requests = Collections.synchronizedList(new ArrayList<>());
        static volatile long overrideEndMs = -1;

        static void reset() {
            requests.clear();
            overrideEndMs = -1;
        }

        @Implementation
        protected SkipTask extractWaveform(Uri audioUri, long startMs, long endMs, long focusMs, int pointCount,
                                           SkipPriority priority, boolean allowNetworkFetch,
                                           SkipWaveformCallback callback) {
            requests.add(new WaveformRequest(startMs, endMs, pointCount, priority, allowNetworkFetch));
            SkipTask task = Shadow.newInstanceOf(SkipTask.class);
            long actualEnd = overrideEndMs > startMs ? Math.min(endMs, overrideEndMs) : endMs;
            float[] minimum = new float[pointCount];
            float[] maximum = new float[pointCount];
            Arrays.fill(minimum, 0, pointCount / 2, 0f);
            Arrays.fill(maximum, 0, pointCount / 2, 0f);
            Arrays.fill(minimum, pointCount / 2, pointCount, -0.5f);
            Arrays.fill(maximum, pointCount / 2, pointCount, 0.7f);
            callback.onSuccess(new SkipWaveform(startMs, actualEnd, minimum, maximum));
            return task;
        }
    }

    @Implements(SkipStreamingSource.class)
    public static class StreamingSourceShadow {
        static volatile boolean available = true;

        @Implementation
        protected static boolean isAvailable(Uri uri) {
            return available;
        }
    }

    @Implements(SkipPreviewPlayer.class)
    public static class PreviewPlayerShadow {
        @Implementation
        protected static Player create(Context context, Uri uri) {
            return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                    new Class<?>[] {Player.class}, (proxy, method, args) -> {
                        String name = method.getName();
                        if ("isPlaying".equals(name)) {
                            return true;
                        }
                        if ("getPlaybackState".equals(name)) {
                            return Player.STATE_READY;
                        }
                        if ("getCurrentPosition".equals(name)) {
                            return 10_000L;
                        }
                        Class<?> returnType = method.getReturnType();
                        if (returnType == boolean.class) {
                            return false;
                        }
                        if (returnType == int.class) {
                            return 0;
                        }
                        if (returnType == long.class) {
                            return 0L;
                        }
                        if (returnType == float.class) {
                            return 0f;
                        }
                        return null;
                    });
        }
    }
}
