package com.mcphone.media.lyrics;

/**
 * 增强型逐字歌词（ELRC）的单个词/字时间片。
 */
public record LyricWord(long startMs, long endMs, String text) {
    public LyricWord {
        startMs = Math.max(0L, startMs);
        endMs = Math.max(startMs, endMs);
        text = text == null ? "" : text;
    }
}
