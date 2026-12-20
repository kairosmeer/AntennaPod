package de.danoeh.antennapod.playback.service.skip;

public final class SkipOccurrence {
    public final String ruleId;
    public final long startMs;
    public final long endMs;
    public final float score;
    public final float startScore;
    public final float endScore;
    public final SkipRule.Type type;
    public final String startSampleId;
    public final String endSampleId;
    public final long startMarkerEndMs;
    public final long endMarkerStartMs;

    public SkipOccurrence(String ruleId, long startMs, long endMs, float score) {
        this(ruleId, startMs, endMs, score, SkipRule.Type.BETWEEN);
    }

    public SkipOccurrence(String ruleId, long startMs, long endMs, float score, SkipRule.Type type) {
        this(ruleId, startMs, endMs, score, score, Float.NaN, type, null, null, -1, -1);
    }

    public SkipOccurrence(String ruleId, long startMs, long endMs, float score,
                          float startScore, float endScore, SkipRule.Type type,
                          String startSampleId, String endSampleId,
                          long startMarkerEndMs, long endMarkerStartMs) {
        if (ruleId == null || ruleId.isEmpty() || startMs < 0 || endMs <= startMs
                || Float.isNaN(score) || score < 0 || score > 1
                || Float.isNaN(startScore) || startScore < 0 || startScore > 1
                || (!Float.isNaN(endScore) && (endScore < 0 || endScore > 1))
                || type == null || startMarkerEndMs < -1 || endMarkerStartMs < -1) {
            throw new IllegalArgumentException("Invalid skip occurrence");
        }
        this.ruleId = ruleId;
        this.startMs = startMs;
        this.endMs = endMs;
        this.score = score;
        this.startScore = startScore;
        this.endScore = endScore;
        this.type = type;
        this.startSampleId = startSampleId;
        this.endSampleId = endSampleId;
        this.startMarkerEndMs = startMarkerEndMs;
        this.endMarkerStartMs = endMarkerStartMs;
    }

    public boolean hasEndScore() {
        return !Float.isNaN(endScore);
    }
}
