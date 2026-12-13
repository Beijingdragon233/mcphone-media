package com.mcphone.media.video;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * 纯 Java ISO BMFF（MP4 / MOV / M4V）容器头快速解析器：
 * 即使未安装 {@code lib325} 或 {@code ffmpeg}，也可在 1ms 内解析视频宽高、时长、视频/音频编码 FourCC、
 * 标题与内嵌封面（{@code covr}）。
 */
public final class PureJavaMp4Prober {

    private PureJavaMp4Prober() {}

    public static boolean looksLikeIsoBmff(byte[] b) {
        return b != null && b.length >= 12
                && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p';
    }

    public static VideoInfo probe(Path file) {
        if (file == null) return VideoInfo.UNAVAILABLE;
        try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
            long len = raf.length();
            if (len < 16) return VideoInfo.UNAVAILABLE;
            byte[] head = new byte[(int) Math.min(16, len)];
            raf.readFully(head);
            if (!looksLikeIsoBmff(head)) return VideoInfo.UNAVAILABLE;
            String brand = new String(head, 8, 4, StandardCharsets.US_ASCII).trim();

            State st = new State(brand);
            scanFileBoxes(raf, 0, len, st, 0);
            if (st.width <= 0 && st.height <= 0 && st.durationMs <= 0 && st.videoCodec.isEmpty()) {
                return VideoInfo.UNAVAILABLE;
            }
            return new VideoInfo(
                    st.width > 0 && st.height > 0,
                    st.width,
                    st.height,
                    st.durationMs,
                    0.0,
                    brand.isEmpty() ? "mp4" : brand,
                    st.videoCodec,
                    st.audioCodec,
                    st.hasAudio,
                    st.title,
                    st.cover
            );
        } catch (Throwable ignored) {
            return VideoInfo.UNAVAILABLE;
        }
    }

    public static VideoInfo probe(byte[] bytes) {
        if (!looksLikeIsoBmff(bytes)) return VideoInfo.UNAVAILABLE;
        String brand = new String(bytes, 8, 4, StandardCharsets.US_ASCII).trim();
        State st = new State(brand);
        scanMemBoxes(bytes, 0, bytes.length, st, 0);
        if (st.width <= 0 && st.height <= 0 && st.durationMs <= 0 && st.videoCodec.isEmpty()) {
            return VideoInfo.UNAVAILABLE;
        }
        return new VideoInfo(
                st.width > 0 && st.height > 0,
                st.width,
                st.height,
                st.durationMs,
                0.0,
                brand.isEmpty() ? "mp4" : brand,
                st.videoCodec,
                st.audioCodec,
                st.hasAudio,
                st.title,
                st.cover
        );
    }

    private static final class State {
        final String container;
        int width;
        int height;
        long durationMs;
        String videoCodec = "";
        String audioCodec = "";
        boolean hasAudio;
        String title = "";
        byte[] cover;
        String currentTrackHandler = "";

        State(String container) {
            this.container = container;
        }
    }

    private static void scanFileBoxes(RandomAccessFile raf, long start, long end, State st, int depth) throws IOException {
        if (depth > 8) return;
        long pos = start;
        byte[] hdr = new byte[8];
        while (pos + 8 <= end) {
            raf.seek(pos);
            raf.readFully(hdr);
            long size = ((hdr[0] & 0xFFL) << 24) | ((hdr[1] & 0xFFL) << 16)
                    | ((hdr[2] & 0xFFL) << 8) | (hdr[3] & 0xFFL);
            String type = new String(hdr, 4, 4, StandardCharsets.ISO_8859_1);
            int headerSize = 8;
            if (size == 1 && pos + 16 <= end) {
                size = raf.readLong();
                headerSize = 16;
            } else if (size == 0) {
                size = end - pos;
            }
            if (size < headerSize || pos + size > end) break;
            long payloadStart = pos + headerSize;
            long payloadEnd = pos + size;
            long payloadLen = payloadEnd - payloadStart;

            if ("moov".equals(type) || "trak".equals(type) || "mdia".equals(type)
                    || "minf".equals(type) || "stbl".equals(type) || "udta".equals(type) || "ilst".equals(type)) {
                if ("trak".equals(type)) st.currentTrackHandler = "";
                scanFileBoxes(raf, payloadStart, payloadEnd, st, depth + 1);
            } else if ("meta".equals(type) && payloadLen > 4) {
                scanFileBoxes(raf, payloadStart + 4, payloadEnd, st, depth + 1);
            } else if (payloadLen <= 2 * 1024 * 1024 && isInterestingLeaf(type)) {
                byte[] buf = new byte[(int) payloadLen];
                raf.seek(payloadStart);
                raf.readFully(buf);
                parseLeaf(type, buf, 0, buf.length, st);
            }
            pos = payloadEnd;
        }
    }

    private static void scanMemBoxes(byte[] data, int start, int end, State st, int depth) {
        if (depth > 8) return;
        int pos = start;
        while (pos + 8 <= end) {
            long size = u32(data, pos);
            String type = new String(data, pos + 4, 4, StandardCharsets.ISO_8859_1);
            int headerSize = 8;
            if (size == 1 && pos + 16 <= end) {
                size = ByteBuffer.wrap(data, pos + 8, 8).getLong();
                headerSize = 16;
            } else if (size == 0) {
                size = end - pos;
            }
            if (size < headerSize || pos + size > end) break;
            int payloadStart = pos + headerSize;
            int payloadEnd = (int) (pos + size);

            if ("moov".equals(type) || "trak".equals(type) || "mdia".equals(type)
                    || "minf".equals(type) || "stbl".equals(type) || "udta".equals(type) || "ilst".equals(type)) {
                if ("trak".equals(type)) st.currentTrackHandler = "";
                scanMemBoxes(data, payloadStart, payloadEnd, st, depth + 1);
            } else if ("meta".equals(type) && payloadEnd - payloadStart > 4) {
                scanMemBoxes(data, payloadStart + 4, payloadEnd, st, depth + 1);
            } else if (isInterestingLeaf(type)) {
                parseLeaf(type, data, payloadStart, payloadEnd - payloadStart, st);
            }
            pos = payloadEnd;
        }
    }

    private static boolean isInterestingLeaf(String type) {
        return "mvhd".equals(type) || "tkhd".equals(type) || "hdlr".equals(type)
                || "stsd".equals(type) || "covr".equals(type) || "\u00A9nam".equals(type);
    }

    private static void parseLeaf(String type, byte[] b, int off, int len, State st) {
        switch (type) {
            case "mvhd" -> {
                if (len < 20) return;
                int ver = b[off] & 0xFF;
                if (ver == 0 && len >= 20) {
                    long timescale = u32(b, off + 12);
                    long duration = u32(b, off + 16);
                    if (timescale > 0 && duration > 0) {
                        st.durationMs = Math.round((duration * 1000.0) / timescale);
                    }
                } else if (ver == 1 && len >= 32) {
                    long timescale = u32(b, off + 20);
                    long duration = ByteBuffer.wrap(b, off + 24, 8).getLong();
                    if (timescale > 0 && duration > 0) {
                        st.durationMs = Math.round((duration * 1000.0) / timescale);
                    }
                }
            }
            case "tkhd" -> {
                int ver = len > 0 ? (b[off] & 0xFF) : 0;
                int whOff = ver == 1 ? (off + 88) : (off + 76);
                if (whOff + 8 <= off + len) {
                    int w = (int) (u32(b, whOff) >>> 16);
                    int h = (int) (u32(b, whOff + 4) >>> 16);
                    if (w > 0 && h > 0 && (st.width == 0 || st.height == 0)) {
                        st.width = w;
                        st.height = h;
                    }
                }
            }
            case "hdlr" -> {
                if (len >= 12) {
                    st.currentTrackHandler = new String(b, off + 8, 4, StandardCharsets.ISO_8859_1);
                    if ("soun".equals(st.currentTrackHandler)) {
                        st.hasAudio = true;
                    }
                }
            }
            case "stsd" -> {
                if (len >= 16) {
                    String fourcc = new String(b, off + 12, 4, StandardCharsets.ISO_8859_1).trim();
                    if ("vide".equals(st.currentTrackHandler)) {
                        if (st.videoCodec.isEmpty()) st.videoCodec = fourcc;
                        if (len >= 44 && (st.width == 0 || st.height == 0)) {
                            int w = ((b[off + 40] & 0xFF) << 8) | (b[off + 41] & 0xFF);
                            int h = ((b[off + 42] & 0xFF) << 8) | (b[off + 43] & 0xFF);
                            if (w > 0 && h > 0) {
                                st.width = w;
                                st.height = h;
                            }
                        }
                    } else if ("soun".equals(st.currentTrackHandler)) {
                        st.hasAudio = true;
                        if (st.audioCodec.isEmpty()) st.audioCodec = fourcc;
                    }
                }
            }
            case "covr" -> {
                byte[] d = extractIlstData(b, off, len);
                if (d != null && d.length > 0 && st.cover == null) st.cover = d;
            }
            case "\u00A9nam" -> {
                byte[] d = extractIlstData(b, off, len);
                if (d != null && d.length > 0 && st.title.isEmpty()) {
                    st.title = new String(d, StandardCharsets.UTF_8).trim();
                }
            }
            default -> {}
        }
    }

    private static byte[] extractIlstData(byte[] b, int off, int len) {
        int pos = off;
        int end = off + len;
        while (pos + 16 <= end) {
            long sz = u32(b, pos);
            if (sz < 16 || pos + sz > end) break;
            if (b[pos + 4] == 'd' && b[pos + 5] == 'a' && b[pos + 6] == 't' && b[pos + 7] == 'a') {
                int payloadLen = (int) sz - 16;
                byte[] out = new byte[payloadLen];
                System.arraycopy(b, pos + 16, out, 0, payloadLen);
                return out;
            }
            pos += (int) sz;
        }
        return null;
    }

    private static long u32(byte[] b, int off) {
        return ((b[off] & 0xFFL) << 24) | ((b[off + 1] & 0xFFL) << 16)
                | ((b[off + 2] & 0xFFL) << 8) | (b[off + 3] & 0xFFL);
    }
}
