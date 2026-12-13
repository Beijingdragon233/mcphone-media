package com.mcphone.audio.api;

import com.mcphone.audio.codec.AacMp4Codec;
import com.mcphone.audio.codec.AudioTimeStretch;
import com.mcphone.audio.codec.FlacCodec;
import com.mcphone.audio.codec.Mp3Codec;
import com.mcphone.audio.codec.OggOpusCodec;
import com.mcphone.audio.codec.OggVorbisCodec;
import com.mcphone.audio.codec.WavPcmCodec;
import com.mcphone.media.bridge.Lib325SoftBridge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.stream.Collectors;

/**
 * {@code mcphone-audio} 统一公开入口（纯 Java、宽松协议、跨 Loader 通用）：
 * <ul>
 *   <li>全格式解码：WAV / PCM / FLAC / Ogg Opus / OGG Vorbis / M4A &amp; MP4 (AAC) / ADTS AAC / MP3；</li>
 *   <li>支持通过 {@link #registerCodec(AudioCodec)} 或 {@code META-INF/services/com.mcphone.audio.api.AudioCodec} 扩展新格式；</li>
 *   <li>提供元数据解析、Hann 窗 OLA 变速不变调、PCM 软件增益与全局音频焦点互斥（{@link #focus()}）。</li>
 * </ul>
 */
public final class McphoneAudioApi {

    private static final Map<String, AudioCodec> CODECS = new LinkedHashMap<>();
    private static boolean initialized;

    private McphoneAudioApi() {}

    public static synchronized void ensureInitialized() {
        if (initialized) return;
        initialized = true;
        registerInternal(new WavPcmCodec());
        registerInternal(new FlacCodec());
        registerInternal(new OggOpusCodec());
        registerInternal(new OggVorbisCodec());
        registerInternal(new AacMp4Codec());
        registerInternal(new Mp3Codec());
        try {
            ServiceLoader<AudioCodec> loader = ServiceLoader.load(AudioCodec.class, AudioCodec.class.getClassLoader());
            for (AudioCodec extra : loader) {
                if (extra != null && extra.id() != null && !extra.id().isBlank()) {
                    registerInternal(extra);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void registerInternal(AudioCodec codec) {
        CODECS.put(codec.id().trim().toLowerCase(Locale.ROOT), codec);
    }

    /** 注册或替换一个自定义音频解码器（按 {@link AudioCodec#priority()} 降序匹配）。 */
    public static synchronized void registerCodec(AudioCodec codec) {
        if (codec == null || codec.id() == null || codec.id().isBlank()) {
            throw new IllegalArgumentException("AudioCodec and its id must not be blank");
        }
        ensureInitialized();
        registerInternal(codec);
    }

    public static synchronized List<AudioCodec> codecs() {
        ensureInitialized();
        List<AudioCodec> list = new ArrayList<>(CODECS.values());
        list.sort(Comparator.comparingInt(AudioCodec::priority).reversed());
        return List.copyOf(list);
    }

    public static String supportedFormatNames() {
        return codecs().stream()
                .map(c -> c.format().displayName())
                .distinct()
                .collect(Collectors.joining(" / "));
    }

    /** 嗅探音频格式。 */
    public static AudioFormatId detectFormat(byte[] data, String formatHint) {
        if (isRawPcmHint(formatHint)) return AudioFormatId.PCM;
        for (AudioCodec codec : codecs()) {
            if (codec.supports(data, formatHint)) {
                return codec.format();
            }
        }
        return AudioFormatId.UNKNOWN;
    }

    /** 从内存字节解码为标准 16-bit Signed Little-Endian PCM。 */
    public static DecodedAudio decode(byte[] data, String formatHint) throws IOException {
        if (data == null || data.length == 0) {
            throw new IOException("空的音频数据");
        }
        IOException lastErr = null;
        for (AudioCodec codec : codecs()) {
            if (codec.supports(data, formatHint)) {
                try {
                    return codec.decode(data, formatHint);
                } catch (IOException e) {
                    lastErr = e;
                }
            }
        }
        // 复合解码第二层：纯 Java 解码器不支持或失败时（如 MPEG-2 MP3 / WMA / ALAC / AAC-HE / 视频音轨），
        // 自动软接 lib325 系统原生音频桥转码为 WAV 后再读入，保留已解析的音频元数据。
        byte[] nativeWav = Lib325SoftBridge.decodeAudioToWav(data, formatHint);
        if (nativeWav != null && nativeWav.length > 44) {
            try {
                DecodedAudio wavDecoded = new WavPcmCodec().decode(nativeWav, "wav");
                AudioMetadata meta = readMetadata(data, formatHint);
                if (meta != null && !meta.isEmpty()) {
                    AudioMetadata merged = meta.durationMs() > 0 ? meta : meta.withDurationMs(wavDecoded.durationMs());
                    return new DecodedAudio(wavDecoded.pcm16Le(), wavDecoded.sampleRate(), wavDecoded.channels(),
                            detectFormat(data, formatHint), merged);
                }
                return wavDecoded;
            } catch (IOException e) {
                if (lastErr == null) lastErr = e;
            }
        }
        if (lastErr != null) throw lastErr;
        throw new IOException("不支持的音频格式（" + (formatHint == null || formatHint.isBlank() ? "未知" : formatHint)
                + "），当前支持：" + supportedFormatNames()
                + (Lib325SoftBridge.isAvailable() ? " + lib325 系统原生解码" : ""));
    }

    /** 从磁盘文件解码为标准 16-bit Signed Little-Endian PCM。 */
    public static DecodedAudio decode(Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IOException("音频文件不存在: " + file);
        }
        byte[] bytes = Files.readAllBytes(file);
        return decode(bytes, file.getFileName().toString());
    }

    /** 包装原始 16-bit Signed Little-Endian PCM。 */
    public static DecodedAudio decodePcm16Le(byte[] pcm16Le, int sampleRate, int channels) {
        int rate = sampleRate > 0 ? sampleRate : 24000;
        int ch = channels > 0 ? channels : 1;
        long durMs = pcm16Le == null ? 0L : Math.round((pcm16Le.length / (double) (ch * 2)) * 1000.0 / rate);
        return new DecodedAudio(pcm16Le, rate, ch, AudioFormatId.PCM, AudioMetadata.EMPTY.withDurationMs(durMs));
    }

    /** 快速读取内嵌元数据（不完整解码全部 PCM）。 */
    public static AudioMetadata readMetadata(byte[] data, String formatHint) {
        if (data == null || data.length == 0) return AudioMetadata.EMPTY;
        for (AudioCodec codec : codecs()) {
            if (codec.supports(data, formatHint)) {
                AudioMetadata meta = codec.readMetadata(data, formatHint);
                if (meta != null && !meta.isEmpty()) return meta;
            }
        }
        return AudioMetadata.EMPTY;
    }

    public static AudioMetadata readMetadata(Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) return AudioMetadata.EMPTY;
        return readMetadata(Files.readAllBytes(file), file.getFileName().toString());
    }

    /** 变速不变调（Hann 窗 OLA，0.5x – 2.5x）。 */
    public static DecodedAudio timeStretch(DecodedAudio audio, float speed) {
        return AudioTimeStretch.timeStretch(audio, speed);
    }

    /** 16-bit LE PCM 软件音量缩放。 */
    public static void scalePcm16Le(byte[] src, int offset, int length, byte[] dst, float volume) {
        AudioTimeStretch.scalePcm16Le(src, offset, length, dst, volume);
    }

    /** 返回全局音频焦点管理器（用于音乐 App 与听书自动互斥暂停）。 */
    public static AudioFocusManager focus() {
        return AudioFocusManager.get();
    }

    private static boolean isRawPcmHint(String hint) {
        if (hint == null || hint.isBlank()) return false;
        String h = hint.trim().toLowerCase(Locale.ROOT);
        return h.equals("pcm") || h.contains("audio/pcm") || h.contains("audio/l16");
    }
}
