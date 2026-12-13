package com.mcphone.media.lyrics;

import java.util.List;

/**
 * 单行歌词（支持原文、双语翻译以及可选逐字卡拉OK时间轴）。
 */
public record LyricLine(
        long timeMs,
        long endMs,
        String text,
        String translation,
        List<LyricWord> words
) {
    public LyricLine {
        timeMs = Math.max(0L, timeMs);
        endMs = endMs > 0 ? Math.max(timeMs, endMs) : 0L;
        text = text == null ? "" : text;
        translation = translation == null ? "" : translation;
        words = words == null ? List.of() : List.copyOf(words);
    }

    public boolean hasTranslation() {
        return !translation.isEmpty();
    }

    public boolean hasWords() {
        return !words.isEmpty();
    }

    /** 计算指定播放时间在当前行的渲染进度（0.0 – 1.0），用于逐字高亮或平滑进度条。 */
    public float progressAt(long positionMs) {
        if (positionMs <= timeMs) return 0f;
        if (endMs <= timeMs) return 1f;
        if (positionMs >= endMs) return 1f;
        return (float) (positionMs - timeMs) / (float) (endMs - timeMs);
    }
}
