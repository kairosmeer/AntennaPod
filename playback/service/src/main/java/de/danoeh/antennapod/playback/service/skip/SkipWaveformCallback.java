package de.danoeh.antennapod.playback.service.skip;

public interface SkipWaveformCallback {
    default void onProgress(SkipWaveform waveform) {
    }

    void onSuccess(SkipWaveform waveform);

    void onError(Throwable error);
}
