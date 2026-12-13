package com.mcphone.audio.codec;

import com.mcphone.audio.api.AudioMetadata;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 纯 Java MIT RFC 3533 Ogg 容器解复用器 + VorbisComment / OpusTags 元数据解析器。
 */
public final class OggContainer {

    private OggContainer() {}

    public static boolean isOgg(byte[] data) {
        return data != null && data.length >= 28
                && data[0] == 'O' && data[1] == 'g' && data[2] == 'g' && data[3] == 'S';
    }

    /** 读取第一个逻辑流的完整数据包列表（自动拼接跨页大包）。 */
    public static List<byte[]> readPackets(byte[] data) throws IOException {
        if (!isOgg(data)) throw new IOException("不是合法的 Ogg 容器");
        List<byte[]> packets = new ArrayList<>();
        ByteArrayOutputStream current = new ByteArrayOutputStream();
        boolean hasPartial = false;
        Integer firstSerial = null;

        int pos = 0;
        while (pos + 27 <= data.length) {
            if (data[pos] != 'O' || data[pos + 1] != 'g' || data[pos + 2] != 'g' || data[pos + 3] != 'S') {
                int next = findSync(data, pos + 1);
                if (next < 0) break;
                pos = next;
                continue;
            }
            int headerType = data[pos + 5] & 0xFF;
            int serial = readLe32(data, pos + 14);
            int numSegments = data[pos + 26] & 0xFF;
            int segTableEnd = pos + 27 + numSegments;
            if (segTableEnd > data.length) break;

            int bodyLen = 0;
            for (int i = 0; i < numSegments; i++) {
                bodyLen += data[pos + 27 + i] & 0xFF;
            }
            int pageEnd = segTableEnd + bodyLen;
            if (pageEnd > data.length) break;

            if (firstSerial == null) {
                firstSerial = serial;
            }
            if (serial == firstSerial) {
                boolean continued = (headerType & 0x01) != 0;
                if (!continued && hasPartial && current.size() > 0) {
                    packets.add(current.toByteArray());
                    current.reset();
                    hasPartial = false;
                }
                int bodyPos = segTableEnd;
                for (int i = 0; i < numSegments; i++) {
                    int segLen = data[pos + 27 + i] & 0xFF;
                    if (segLen > 0) {
                        current.write(data, bodyPos, segLen);
                        bodyPos += segLen;
                    }
                    hasPartial = true;
                    if (segLen < 255) {
                        packets.add(current.toByteArray());
                        current.reset();
                        hasPartial = false;
                    }
                }
            }
            pos = pageEnd;
        }
        if (hasPartial && current.size() > 0) {
            packets.add(current.toByteArray());
        }
        return packets;
    }

    /** 检查 Ogg 首个包是否为 Opus（{@code "OpusHead"}）。 */
    public static boolean isOpusStream(byte[] data) {
        if (!isOgg(data)) return false;
        int numSeg = data[26] & 0xFF;
        int bodyStart = 27 + numSeg;
        return bodyStart + 8 <= data.length
                && matchesAscii(data, bodyStart, "OpusHead");
    }

    /** 检查 Ogg 首个包是否为 Vorbis（{@code 0x01 + "vorbis"}）。 */
    public static boolean isVorbisStream(byte[] data) {
        if (!isOgg(data)) return false;
        int numSeg = data[26] & 0xFF;
        int bodyStart = 27 + numSeg;
        return bodyStart + 7 <= data.length
                && data[bodyStart] == 1
                && matchesAscii(data, bodyStart + 1, "vorbis");
    }

    /** 解析 VorbisComment / OpusTags / FLAC VORBIS_COMMENT 块（从 vendorLength 开始）。 */
    public static AudioMetadata parseVorbisComments(byte[] payload, int offset) {
        if (payload == null || offset + 8 > payload.length) return AudioMetadata.EMPTY;
        int p = offset;
        int vendorLen = readLe32(payload, p);
        p += 4;
        if (vendorLen < 0 || p + vendorLen + 4 > payload.length) return AudioMetadata.EMPTY;
        p += vendorLen;
        int count = readLe32(payload, p);
        p += 4;
        if (count <= 0 || count > 2048) return AudioMetadata.EMPTY;

        Map<String, String> tags = new LinkedHashMap<>();
        byte[] cover = new byte[0];
        String coverMime = "";

        for (int i = 0; i < count; i++) {
            if (p + 4 > payload.length) break;
            int len = readLe32(payload, p);
            p += 4;
            if (len < 0 || p + len > payload.length) break;
            String entry = new String(payload, p, len, StandardCharsets.UTF_8);
            p += len;
            int eq = entry.indexOf('=');
            if (eq <= 0) continue;
            String k = entry.substring(0, eq).trim().toUpperCase(Locale.ROOT);
            String v = entry.substring(eq + 1).trim();
            if ("METADATA_BLOCK_PICTURE".equals(k) && cover.length == 0) {
                try {
                    byte[] picBlock = Base64.getDecoder().decode(v);
                    PictureData pic = parseFlacPictureBlock(picBlock, 0, picBlock.length);
                    if (pic != null) {
                        cover = pic.bytes;
                        coverMime = pic.mime;
                    }
                } catch (IllegalArgumentException ignored) {}
            } else if (!tags.containsKey(k)) {
                tags.put(k, v);
            }
        }
        String title = tags.getOrDefault("TITLE", "");
        String artist = tags.getOrDefault("ARTIST", tags.getOrDefault("ALBUMARTIST", ""));
        String album = tags.getOrDefault("ALBUM", "");
        return new AudioMetadata(title, artist, album, 0L, cover, coverMime);
    }

    public record PictureData(String mime, byte[] bytes) {}

    /** 解析 FLAC METADATA_BLOCK_PICTURE（大端格式，同样被 VorbisComment/OpusTags 复用）。 */
    public static PictureData parseFlacPictureBlock(byte[] data, int offset, int length) {
        int end = Math.min(data.length, offset + length);
        int p = offset;
        if (p + 8 > end) return null;
        p += 4; // picture type
        int mimeLen = readBe32(data, p);
        p += 4;
        if (mimeLen < 0 || p + mimeLen + 4 > end) return null;
        String mime = new String(data, p, mimeLen, StandardCharsets.US_ASCII);
        p += mimeLen;
        int descLen = readBe32(data, p);
        p += 4;
        if (descLen < 0 || p + descLen + 20 > end) return null;
        p += descLen;
        p += 16; // width, height, depth, colors
        int picLen = readBe32(data, p);
        p += 4;
        if (picLen <= 0 || p + picLen > end) return null;
        byte[] picBytes = new byte[picLen];
        System.arraycopy(data, p, picBytes, 0, picLen);
        return new PictureData(mime, picBytes);
    }

    public static boolean matchesAscii(byte[] data, int offset, String ascii) {
        if (offset < 0 || offset + ascii.length() > data.length) return false;
        for (int i = 0; i < ascii.length(); i++) {
            if ((data[offset + i] & 0xFF) != ascii.charAt(i)) return false;
        }
        return true;
    }

    private static int findSync(byte[] data, int from) {
        for (int i = from; i + 4 <= data.length; i++) {
            if (data[i] == 'O' && data[i + 1] == 'g' && data[i + 2] == 'g' && data[i + 3] == 'S') {
                return i;
            }
        }
        return -1;
    }

    public static int readLe32(byte[] d, int o) {
        return (d[o] & 0xFF)
                | ((d[o + 1] & 0xFF) << 8)
                | ((d[o + 2] & 0xFF) << 16)
                | ((d[o + 3] & 0xFF) << 24);
    }

    public static int readBe32(byte[] d, int o) {
        return ((d[o] & 0xFF) << 24)
                | ((d[o + 1] & 0xFF) << 16)
                | ((d[o + 2] & 0xFF) << 8)
                | (d[o + 3] & 0xFF);
    }
}
