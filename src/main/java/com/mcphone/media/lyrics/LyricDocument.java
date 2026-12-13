package com.mcphone.media.lyrics;

import java.util.List;

/**
 * 解析完成的歌词文档（支持标准 LRC、双语翻译 LRC、增强逐字 LRC 与纯文本静态歌词）。
 */
public record LyricDocument(
        String title,
        String artist,
        String album,
        long offsetMs,
        List<LyricLine> lines,
        boolean synced
) {
    public static final LyricDocument EMPTY = new LyricDocument("", "", "", 0L, List.of(), false);

    public LyricDocument {
        title = title == null ? "" : title;
        artist = artist == null ? "" : artist;
        album = album == null ? "" : album;
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    public boolean isEmpty() {
        return lines.isEmpty();
    }

    /** O(log N) 二分定位当前播放时间对应的歌词行索引（未到首句返回 -1，纯文本歌词返回 0）。 */
    public int indexAt(long positionMs) {
        if (lines.isEmpty()) return -1;
        if (!synced) return 0;
        long effective = positionMs + offsetMs;
        int lo = 0;
        int hi = lines.size() - 1;
        int ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).timeMs() <= effective) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    /** 返回当前时间对应的歌词行；未到首句或为空返回 {@code null}。 */
    public LyricLine lineAt(long positionMs) {
        int idx = indexAt(positionMs);
        return idx >= 0 && idx < lines.size() ? lines.get(idx) : null;
    }
}
