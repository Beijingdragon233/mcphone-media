package com.mcphone.audio.codec;

import com.mcphone.audio.api.AudioCodec;
import com.mcphone.audio.api.AudioFormatId;
import com.mcphone.audio.api.AudioMetadata;
import com.mcphone.audio.api.DecodedAudio;
import fr.delthas.javamp3.Sound;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;

/**
 * MP3 / MP2 / MP1 解码器与 ID3v2 元数据/封面解析器（基于 MIT JavaMP3 + AudioSystem SPI 兜底）。
 */
public final class Mp3Codec implements AudioCodec {

    @Override
    public String id() {
        return "mcphone:mp3";
    }

    @Override
    public AudioFormatId format() {
        return AudioFormatId.MP3;
    }

    @Override
    public boolean supports(byte[] data, String formatHint) {
        if (data != null && data.length >= 4) {
            if (data[0] == 'I' && data[1] == 'D' && data[2] == '3') {
                // 排除 ID3v2 后面紧跟 FLAC 的情况
                if (FlacCodec.findFlacMagic(data) >= 0) return false;
                return true;
            }
            if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xE0) == 0xE0) {
                int layer = (data[1] >> 1) & 0x03;
                if (layer != 0) return true; // layer==0 是 ADTS AAC，不抢 AAC
            }
        }
        String h = formatHint == null ? "" : formatHint.toLowerCase(Locale.ROOT);
        return h.equals("mp3") || h.endsWith(".mp3") || h.endsWith(".mp2")
                || h.contains("audio/mpeg") || h.contains("audio/mp3");
    }

    @Override
    public AudioMetadata readMetadata(byte[] data, String formatHint) {
        return parseId3v2(data);
    }

    @Override
    public DecodedAudio decode(byte[] data, String formatHint) throws IOException {
        AudioMetadata meta = parseId3v2(data);
        int offset = skipId3v2(data);
        int mpegVersion = detectMpegVersion(data, offset);

        if (mpegVersion == 3 || mpegVersion < 0) {
            // MPEG-1（32/44.1/48kHz）：走重定位内置的 MIT JavaMP3
            byte[] sliced = offset > 0 ? Arrays.copyOfRange(data, offset, data.length) : data;
            try (Sound sound = new Sound(new BufferedInputStream(new ByteArrayInputStream(sliced)))) {
                AudioFormat fmt = sound.getAudioFormat();
                ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(8192, data.length * 4));
                byte[] buf = new byte[8192];
                int n;
                while ((n = sound.read(buf)) >= 0) {
                    if (n > 0) out.write(buf, 0, n);
                }
                byte[] pcm = out.toByteArray();
                int ch = Math.max(1, fmt.getChannels());
                int rate = fmt.getSampleRate() > 0 ? Math.round(fmt.getSampleRate()) : 44100;
                long durMs = Math.round((pcm.length / (double) (ch * 2)) * 1000.0 / rate);
                return new DecodedAudio(pcm, rate, ch, AudioFormatId.MP3, meta.withDurationMs(durMs));
            } catch (Exception e) {
                // 继续尝试 AudioSystem SPI 兜底
            }
        }

        // 回退 JDK AudioSystem（若运行环境安装了支持 MPEG-2/2.5 的 SPI）
        try (AudioInputStream raw = AudioSystem.getAudioInputStream(new BufferedInputStream(new ByteArrayInputStream(data)))) {
            AudioFormat src = raw.getFormat();
            int ch = Math.max(1, src.getChannels());
            int rate = src.getSampleRate() > 0 ? Math.round(src.getSampleRate()) : 24000;
            AudioFormat target = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, rate, 16, ch, ch * 2, rate, false);
            try (AudioInputStream conv = AudioSystem.getAudioInputStream(target, raw)) {
                byte[] pcm = conv.readAllBytes();
                long durMs = Math.round((pcm.length / (double) (ch * 2)) * 1000.0 / rate);
                return new DecodedAudio(pcm, rate, ch, AudioFormatId.MP3, meta.withDurationMs(durMs));
            }
        } catch (Exception fallbackErr) {
            if (mpegVersion == 2 || mpegVersion == 0) {
                throw new IOException("该 MP3 为 MPEG-2/2.5 低采样率流（16/22.05/24kHz），MIT 内置解码器仅支持 MPEG-1；建议改用 WAV / FLAC / M4A / Ogg Opus", fallbackErr);
            }
            throw new IOException("MP3 解码失败: " + fallbackErr.getMessage(), fallbackErr);
        }
    }

    public static int skipId3v2(byte[] data) {
        if (data == null || data.length < 10) return 0;
        if (data[0] != 'I' || data[1] != 'D' || data[2] != '3') return 0;
        int size = ((data[6] & 0x7F) << 21)
                | ((data[7] & 0x7F) << 14)
                | ((data[8] & 0x7F) << 7)
                | (data[9] & 0x7F);
        int total = 10 + size;
        return (total >= 0 && total < data.length) ? total : 0;
    }

    public static int detectMpegVersion(byte[] data, int startOffset) {
        if (data == null) return -1;
        int limit = Math.min(data.length - 3, Math.max(0, startOffset) + 4096);
        for (int i = Math.max(0, startOffset); i < limit; i++) {
            if ((data[i] & 0xFF) == 0xFF && (data[i + 1] & 0xE0) == 0xE0) {
                int ver = (data[i + 1] >> 3) & 0x03;
                int layer = (data[i + 1] >> 1) & 0x03;
                if (ver != 1 && layer != 0) return ver;
            }
        }
        return -1;
    }

    /** 解析 ID3v2.3 / ID3v2.4 基础文本帧（TIT2 / TPE1 / TALB）与内嵌封面（APIC）。 */
    public static AudioMetadata parseId3v2(byte[] data) {
        if (data == null || data.length < 10 || data[0] != 'I' || data[1] != 'D' || data[2] != '3') {
            return AudioMetadata.EMPTY;
        }
        int major = data[3] & 0xFF;
        if (major != 3 && major != 4) return AudioMetadata.EMPTY;
        int tagSize = ((data[6] & 0x7F) << 21)
                | ((data[7] & 0x7F) << 14)
                | ((data[8] & 0x7F) << 7)
                | (data[9] & 0x7F);
        int end = Math.min(data.length, 10 + tagSize);

        String title = "";
        String artist = "";
        String album = "";
        byte[] cover = new byte[0];
        String coverMime = "";

        int p = 10;
        while (p + 10 <= end) {
            if (data[p] == 0) break;
            String frameId = new String(data, p, 4, StandardCharsets.US_ASCII);
            int frameSize = major == 4
                    ? (((data[p + 4] & 0x7F) << 21) | ((data[p + 5] & 0x7F) << 14)
                    | ((data[p + 6] & 0x7F) << 7) | (data[p + 7] & 0x7F))
                    : OggContainer.readBe32(data, p + 4);
            p += 10;
            if (frameSize <= 0 || p + frameSize > end) break;

            if ("TIT2".equals(frameId) && title.isEmpty()) {
                title = decodeId3Text(data, p, frameSize);
            } else if (("TPE1".equals(frameId) || "TPE2".equals(frameId)) && artist.isEmpty()) {
                artist = decodeId3Text(data, p, frameSize);
            } else if ("TALB".equals(frameId) && album.isEmpty()) {
                album = decodeId3Text(data, p, frameSize);
            } else if ("APIC".equals(frameId) && cover.length == 0) {
                int enc = data[p] & 0xFF;
                int cur = p + 1;
                int mimeEnd = indexOfZero(data, cur, p + frameSize);
                if (mimeEnd > cur) {
                    coverMime = new String(data, cur, mimeEnd - cur, StandardCharsets.ISO_8859_1);
                    cur = mimeEnd + 1;
                    if (cur < p + frameSize) {
                        cur++; // picture type
                        // 跳过描述串
                        if (enc == 1 || enc == 2) {
                            while (cur + 1 < p + frameSize && !(data[cur] == 0 && data[cur + 1] == 0)) cur += 2;
                            cur += 2;
                        } else {
                            int dEnd = indexOfZero(data, cur, p + frameSize);
                            cur = dEnd >= 0 ? dEnd + 1 : p + frameSize;
                        }
                        if (cur < p + frameSize) {
                            cover = Arrays.copyOfRange(data, cur, p + frameSize);
                        }
                    }
                }
            }
            p += frameSize;
        }
        return new AudioMetadata(title, artist, album, 0L, cover, coverMime);
    }

    private static String decodeId3Text(byte[] data, int offset, int length) {
        if (length <= 1) return "";
        int enc = data[offset] & 0xFF;
        Charset cs = switch (enc) {
            case 1 -> StandardCharsets.UTF_16;
            case 2 -> StandardCharsets.UTF_16BE;
            case 3 -> StandardCharsets.UTF_8;
            default -> StandardCharsets.ISO_8859_1;
        };
        String s = new String(data, offset + 1, length - 1, cs);
        int nul = s.indexOf('\0');
        return (nul >= 0 ? s.substring(0, nul) : s).trim();
    }

    private static int indexOfZero(byte[] data, int from, int end) {
        for (int i = from; i < end; i++) {
            if (data[i] == 0) return i;
        }
        return -1;
    }
}
