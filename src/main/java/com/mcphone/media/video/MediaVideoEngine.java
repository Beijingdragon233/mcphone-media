package com.mcphone.media.video;

import com.mcphone.audio.api.DecodedAudio;
import com.mcphone.audio.api.McphoneAudioApi;
import com.mcphone.audio.codec.WavPcmCodec;
import com.mcphone.media.bridge.Lib325SoftBridge;
import com.mcphone.media.image.AnimatedImage;
import com.mcphone.media.image.ImageFormatId;
import com.mcphone.media.image.MediaImageEngine;

import java.awt.image.BufferedImage;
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

/**
 * 复合视频探测、抽帧与音轨提取引擎：
 * <ol>
 *   <li>纯 Java：GIF 动图完整帧解码 + ISO BMFF (MP4/MOV/M4V) 容器头元数据/封面探测；</li>
 *   <li>自定义 SPI：通过 {@link VideoCodec} 或 {@link ServiceLoader} 扩展的新视频编码器；</li>
 *   <li>系统原生兜底：软接 {@code lib325} 解锁 MP4/MKV/WebM/MOV/WMV（H.264/HEVC/VP9/AV1）
 *       探测、任意毫秒时间戳抽帧、音轨提取与高速 RGBA 实时帧流。</li>
 * </ol>
 */
public final class MediaVideoEngine {

    private static final Map<String, VideoCodec> CODECS = new LinkedHashMap<>();
    private static boolean initialized;

    private MediaVideoEngine() {}

    public static synchronized void ensureInitialized() {
        if (initialized) return;
        initialized = true;
        try {
            ServiceLoader<VideoCodec> loader = ServiceLoader.load(VideoCodec.class, VideoCodec.class.getClassLoader());
            for (VideoCodec extra : loader) {
                if (extra != null && extra.id() != null && !extra.id().isBlank()) {
                    CODECS.put(extra.id().trim().toLowerCase(Locale.ROOT), extra);
                }
            }
        } catch (Throwable ignored) {}
    }

    public static synchronized void registerCodec(VideoCodec codec) {
        if (codec == null || codec.id() == null || codec.id().isBlank()) {
            throw new IllegalArgumentException("VideoCodec and its id must not be blank");
        }
        ensureInitialized();
        CODECS.put(codec.id().trim().toLowerCase(Locale.ROOT), codec);
    }

    public static synchronized List<VideoCodec> customCodecs() {
        ensureInitialized();
        List<VideoCodec> list = new ArrayList<>(CODECS.values());
        list.sort(Comparator.comparingInt(VideoCodec::priority).reversed());
        return List.copyOf(list);
    }

    /** 探测本地视频或 GIF 动图的基础元数据。 */
    public static VideoInfo probe(Path file) {
        if (file == null || !Files.isRegularFile(file)) return VideoInfo.UNAVAILABLE;
        byte[] header = readHeader(file, 32);
        String hint = file.getFileName().toString();

        if (MediaImageEngine.detectFormat(header) == ImageFormatId.GIF) {
            try {
                AnimatedImage anim = MediaImageEngine.decodeAnimatedGif(Files.readAllBytes(file));
                if (anim != null && anim.isValid()) {
                    long dur = anim.totalDurationMs();
                    double fps = dur > 0 ? (anim.frames().size() * 1000.0 / dur) : 10.0;
                    return new VideoInfo(true, anim.width(), anim.height(), dur, fps,
                            "gif", "GIF", "", false, "", null);
                }
            } catch (IOException ignored) {}
        }

        for (VideoCodec codec : customCodecs()) {
            if (codec.supports(file, header, hint)) {
                try {
                    VideoInfo info = codec.probe(file, null, hint);
                    if (info != null && info.valid()) return info;
                } catch (Throwable ignored) {}
            }
        }

        VideoInfo mp4 = PureJavaMp4Prober.probe(file);
        VideoInfo os = Lib325SoftBridge.probeVideo(file);
        return mp4.valid() ? mp4.mergeWith(os) : os.mergeWith(mp4);
    }

    /** 探测内存视频或 GIF 动图字节的基础元数据。 */
    public static VideoInfo probe(byte[] rawBytes, String formatHint) {
        if (rawBytes == null || rawBytes.length < 12) return VideoInfo.UNAVAILABLE;
        if (MediaImageEngine.detectFormat(rawBytes) == ImageFormatId.GIF) {
            AnimatedImage anim = MediaImageEngine.decodeAnimatedGif(rawBytes);
            if (anim != null && anim.isValid()) {
                long dur = anim.totalDurationMs();
                double fps = dur > 0 ? (anim.frames().size() * 1000.0 / dur) : 10.0;
                return new VideoInfo(true, anim.width(), anim.height(), dur, fps,
                        "gif", "GIF", "", false, "", null);
            }
        }

        for (VideoCodec codec : customCodecs()) {
            if (codec.supports(null, rawBytes, formatHint)) {
                try {
                    VideoInfo info = codec.probe(null, rawBytes, formatHint);
                    if (info != null && info.valid()) return info;
                } catch (Throwable ignored) {}
            }
        }

        VideoInfo mp4 = PureJavaMp4Prober.probe(rawBytes);
        VideoInfo os = Lib325SoftBridge.probeVideo(rawBytes, formatHint);
        return mp4.valid() ? mp4.mergeWith(os) : os.mergeWith(mp4);
    }

    /** 抽取本地视频在指定时间点（毫秒）的画面并编码为 PNG 字节。 */
    public static byte[] extractFramePng(Path file, long timeMs, int maxWidth) {
        if (file == null || !Files.isRegularFile(file)) return null;
        byte[] header = readHeader(file, 32);
        String hint = file.getFileName().toString();

        if (MediaImageEngine.detectFormat(header) == ImageFormatId.GIF) {
            try {
                AnimatedImage anim = MediaImageEngine.decodeAnimatedGif(Files.readAllBytes(file));
                if (anim != null && anim.isValid()) {
                    AnimatedImage.Frame f = anim.frameAt(timeMs);
                    if (f != null) {
                        BufferedImage img = new com.mcphone.media.image.DecodedImage(
                                f.width(), f.height(), f.rgbaBytes(), null, ImageFormatId.GIF).toBufferedImage();
                        byte[] rawPng = MediaImageEngine.encodePng(img);
                        return maxWidth > 0 ? MediaImageEngine.decodeToPng(rawPng, maxWidth, maxWidth, false) : rawPng;
                    }
                }
            } catch (IOException ignored) {}
        }

        for (VideoCodec codec : customCodecs()) {
            if (codec.supports(file, header, hint)) {
                try {
                    VideoFrame f = codec.extractFrame(file, null, hint, timeMs, maxWidth);
                    if (f != null && f.isValid()) {
                        return MediaImageEngine.encodePng(new com.mcphone.media.image.DecodedImage(
                                f.width(), f.height(), f.rgbaBytes(), null, ImageFormatId.PNG).toBufferedImage());
                    }
                } catch (Throwable ignored) {}
            }
        }

        return Lib325SoftBridge.extractVideoFramePng(file, timeMs, maxWidth);
    }

    /** 抽取本地视频指定时间点（毫秒）的 RGBA8888 {@link VideoFrame}。 */
    public static VideoFrame extractFrame(Path file, long timeMs, int maxWidth) {
        if (file == null || !Files.isRegularFile(file)) return null;
        byte[] header = readHeader(file, 32);
        String hint = file.getFileName().toString();

        if (MediaImageEngine.detectFormat(header) == ImageFormatId.GIF) {
            try {
                AnimatedImage anim = MediaImageEngine.decodeAnimatedGif(Files.readAllBytes(file));
                if (anim != null && anim.isValid()) {
                    AnimatedImage.Frame f = anim.frameAt(timeMs);
                    if (f != null) return new VideoFrame(f.width(), f.height(), f.rgbaBytes(), timeMs);
                }
            } catch (IOException ignored) {}
        }

        for (VideoCodec codec : customCodecs()) {
            if (codec.supports(file, header, hint)) {
                try {
                    VideoFrame f = codec.extractFrame(file, null, hint, timeMs, maxWidth);
                    if (f != null && f.isValid()) return f;
                } catch (Throwable ignored) {}
            }
        }

        byte[] png = Lib325SoftBridge.extractVideoFramePng(file, timeMs, maxWidth);
        if (png == null) return null;
        BufferedImage img = MediaImageEngine.decodeToBufferedImage(png, "png", 0);
        if (img == null) return null;
        return new VideoFrame(img.getWidth(), img.getHeight(), MediaImageEngine.toRgbaBytes(img), timeMs);
    }

    /** 从本地视频文件提取音轨并解码为 16-bit LE PCM。 */
    public static DecodedAudio extractAudioTrack(Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IOException("视频文件不存在: " + file);
        }
        try {
            return McphoneAudioApi.decode(file);
        } catch (IOException pureErr) {
            byte[] wav = Lib325SoftBridge.decodeAudioFileToWav(file);
            if (wav != null && wav.length > 44) {
                return new WavPcmCodec().decode(wav, "wav");
            }
            throw pureErr;
        }
    }

    private static byte[] readHeader(Path file, int maxBytes) {
        try (var in = Files.newInputStream(file)) {
            byte[] buf = new byte[maxBytes];
            int n = in.read(buf);
            if (n <= 0) return new byte[0];
            if (n == maxBytes) return buf;
            byte[] slim = new byte[n];
            System.arraycopy(buf, 0, slim, 0, n);
            return slim;
        } catch (IOException ignored) {
            return new byte[0];
        }
    }
}
