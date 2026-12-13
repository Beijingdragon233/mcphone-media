package com.mcphone.media.lyrics;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LRC / 增强逐字 ELRC / 双语翻译歌词解析器：
 * <ul>
 *   <li>支持标准 {@code [mm:ss.xx]}、{@code [mm:ss.xxx]}、{@code [mm:ss:xx]} 与同一行多个时间戳复唱展开；</li>
 *   <li>支持元数据标签 {@code [ti:]} / {@code [ar:]} / {@code [al:]} / {@code [offset:]}；</li>
 *   <li>支持增强型逐字时间戳 {@code <mm:ss.xx>词}；</li>
 *   <li>自动合并同时间戳的双语行，并提供 {@link #parseWithTranslation(String, String)} 合并独立翻译 LRC；</li>
 *   <li>无时间戳的纯文本歌词自动降级为 {@code synced = false} 的可滚动歌词。</li>
 * </ul>
 */
public final class LyricsParser {

    private static final Pattern LINE_TIME = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]");
    private static final Pattern WORD_TIME = Pattern.compile("<(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?>");
    private static final Pattern META_TAG = Pattern.compile("^\\[(ti|ar|al|offset):(.*)]$");

    private LyricsParser() {}

    public static LyricDocument parse(String rawText) {
        if (rawText == null || rawText.isBlank()) return LyricDocument.EMPTY;

        String title = "";
        String artist = "";
        String album = "";
        long offsetMs = 0L;

        record RawEntry(long timeMs, String text, List<LyricWord> words, int order) {}
        List<RawEntry> entries = new ArrayList<>();
        List<String> plainLines = new ArrayList<>();
        int seq = 0;

        for (String rawLine : rawText.split("\r?\n")) {
            String trimmed = rawLine.trim();
            if (trimmed.isEmpty()) continue;

            Matcher mm = META_TAG.matcher(trimmed);
            if (mm.matches()) {
                String k = mm.group(1);
                String v = mm.group(2).trim();
                switch (k) {
                    case "ti" -> title = v;
                    case "ar" -> artist = v;
                    case "al" -> album = v;
                    case "offset" -> {
                        try { offsetMs = Long.parseLong(v); } catch (NumberFormatException ignored) {}
                    }
                    default -> {}
                }
                continue;
            }

            Matcher tm = LINE_TIME.matcher(trimmed);
            List<Long> stamps = new ArrayList<>();
            int lastEnd = 0;
            while (tm.find()) {
                stamps.add(parseTimestampMs(tm.group(1), tm.group(2), tm.group(3)));
                lastEnd = tm.end();
            }

            if (stamps.isEmpty()) {
                plainLines.add(trimmed);
                continue;
            }

            String content = trimmed.substring(lastEnd).trim();
            List<LyricWord> words = parseWords(content);
            String cleanText = words.isEmpty() ? content : joinWords(words);
            for (long ts : stamps) {
                entries.add(new RawEntry(ts, cleanText, words, seq++));
            }
        }

        if (entries.isEmpty()) {
            if (plainLines.isEmpty()) return LyricDocument.EMPTY;
            List<LyricLine> unsynced = new ArrayList<>(plainLines.size());
            for (String p : plainLines) {
                unsynced.add(new LyricLine(0L, 0L, p, "", List.of()));
            }
            return new LyricDocument(title, artist, album, offsetMs, unsynced, false);
        }

        entries.sort(Comparator.comparingLong(RawEntry::timeMs).thenComparingInt(RawEntry::order));

        // 合并完全相同时间戳的双语行（如网易云/QQ 音乐内联双语 LRC）
        List<LyricLine> merged = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            RawEntry cur = entries.get(i);
            if (i + 1 < entries.size() && entries.get(i + 1).timeMs() == cur.timeMs()
                    && !cur.text().isEmpty() && !entries.get(i + 1).text().isEmpty()) {
                RawEntry tr = entries.get(++i);
                merged.add(new LyricLine(cur.timeMs(), 0L, cur.text(), tr.text(), cur.words()));
            } else {
                merged.add(new LyricLine(cur.timeMs(), 0L, cur.text(), "", cur.words()));
            }
        }

        // 回填每行 endMs 以便进度渲染
        List<LyricLine> finalized = new ArrayList<>(merged.size());
        for (int i = 0; i < merged.size(); i++) {
            LyricLine cur = merged.get(i);
            long endMs = (i + 1 < merged.size()) ? merged.get(i + 1).timeMs() : (cur.timeMs() + 5000L);
            List<LyricWord> fixedWords = finalizeWordEndTimes(cur.words(), endMs);
            finalized.add(new LyricLine(cur.timeMs(), endMs, cur.text(), cur.translation(), fixedWords));
        }

        return new LyricDocument(title, artist, album, offsetMs, finalized, true);
    }

    /** 将主歌词 LRC 与独立翻译 LRC 按时间戳（±250ms 容差）合并为双语歌词文档。 */
    public static LyricDocument parseWithTranslation(String mainLrc, String translationLrc) {
        LyricDocument main = parse(mainLrc);
        if (main.isEmpty() || !main.synced() || translationLrc == null || translationLrc.isBlank()) {
            return main;
        }
        LyricDocument trans = parse(translationLrc);
        if (trans.isEmpty() || !trans.synced()) return main;

        List<LyricLine> combined = new ArrayList<>(main.lines().size());
        for (LyricLine line : main.lines()) {
            if (line.hasTranslation()) {
                combined.add(line);
                continue;
            }
            String matchedTrans = findClosestTranslation(trans.lines(), line.timeMs(), 250L);
            combined.add(new LyricLine(line.timeMs(), line.endMs(), line.text(), matchedTrans, line.words()));
        }
        return new LyricDocument(main.title(), main.artist(), main.album(), main.offsetMs(), combined, true);
    }

    private static String findClosestTranslation(List<LyricLine> transLines, long targetMs, long toleranceMs) {
        String best = "";
        long bestDiff = toleranceMs + 1;
        for (LyricLine t : transLines) {
            long diff = Math.abs(t.timeMs() - targetMs);
            if (diff < bestDiff && !t.text().isEmpty()) {
                bestDiff = diff;
                best = t.text();
            }
        }
        return best;
    }

    private static List<LyricWord> parseWords(String content) {
        Matcher wm = WORD_TIME.matcher(content);
        List<Long> times = new ArrayList<>();
        List<Integer> starts = new ArrayList<>();
        List<Integer> ends = new ArrayList<>();
        while (wm.find()) {
            times.add(parseTimestampMs(wm.group(1), wm.group(2), wm.group(3)));
            starts.add(wm.start());
            ends.add(wm.end());
        }
        if (times.isEmpty()) return List.of();
        List<LyricWord> words = new ArrayList<>(times.size());
        for (int i = 0; i < times.size(); i++) {
            int segStart = ends.get(i);
            int segEnd = (i + 1 < starts.size()) ? starts.get(i + 1) : content.length();
            String seg = content.substring(segStart, segEnd);
            if (!seg.isEmpty()) {
                long endMs = (i + 1 < times.size()) ? times.get(i + 1) : times.get(i);
                words.add(new LyricWord(times.get(i), endMs, seg));
            }
        }
        return words;
    }

    private static List<LyricWord> finalizeWordEndTimes(List<LyricWord> words, long lineEndMs) {
        if (words.isEmpty()) return List.of();
        List<LyricWord> out = new ArrayList<>(words.size());
        for (int i = 0; i < words.size(); i++) {
            LyricWord w = words.get(i);
            long end = w.endMs() > w.startMs() ? w.endMs()
                    : (i + 1 < words.size() ? words.get(i + 1).startMs() : Math.max(w.startMs(), lineEndMs));
            out.add(new LyricWord(w.startMs(), end, w.text()));
        }
        return out;
    }

    private static String joinWords(List<LyricWord> words) {
        StringBuilder sb = new StringBuilder();
        for (LyricWord w : words) sb.append(w.text());
        return sb.toString().trim();
    }

    private static long parseTimestampMs(String minStr, String secStr, String fracStr) {
        long min = Long.parseLong(minStr);
        long sec = Long.parseLong(secStr);
        long ms = 0L;
        if (fracStr != null && !fracStr.isEmpty()) {
            if (fracStr.length() == 1) ms = Long.parseLong(fracStr) * 100L;
            else if (fracStr.length() == 2) ms = Long.parseLong(fracStr) * 10L;
            else ms = Long.parseLong(fracStr.substring(0, 3));
        }
        return min * 60_000L + sec * 1000L + ms;
    }
}
