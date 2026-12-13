package com.mcphone.media.bridge;

import com.mcphone.media.video.VideoInfo;

import java.lang.reflect.Method;
import java.nio.file.Path;

/**
 * 零硬依赖的 {@code lib325} 软反射桥接层：
 * <ul>
 *   <li>当客户端未安装 {@code lib325} 时，所有方法静默返回 {@code null} / {@code false} / {@link VideoInfo#UNAVAILABLE}，不抛异常；</li>
 *   <li>当安装了 {@code lib325} 0.3.0+ / 0.4.0+ 时，自动解锁系统原生图片（HEIC/WebP/AVIF/JXL）、
 *       系统原生音频（MPEG-2 MP3/ALAC/WMA/视频音轨）与系统原生视频（MP4/HEVC/AV1 探测、抽帧、实时 RGBA 流）能力；</li>
 *   <li>{@code mcphone-media} 本体因此始终保持 100% 纯 Java、零进程调用、零原生二进制，确保平台审核友好。</li>
 * </ul>
 */
public final class Lib325SoftBridge {

    private static volatile boolean probed;
    private static volatile boolean available;
    private static volatile int apiVersion;

    private static volatile Method mDecodeImageWithMax;
    private static volatile Method mDecodeImagePlain;
    private static volatile Method mDecodeAudioBytes;
    private static volatile Method mDecodeAudioFile;
    private static volatile Method mProbeVideoFile;
    private static volatile Method mProbeVideoBytes;
    private static volatile Method mExtractFrameFile;
    private static volatile Method mExtractFrameBytes;
    private static volatile Method mHasFfmpeg;
    private static volatile Method mOpenRgbaPipe;

    private Lib325SoftBridge() {}

    public static boolean isAvailable() {
        ensureProbed();
        return available;
    }

    public static int apiVersion() {
        ensureProbed();
        return apiVersion;
    }

    public static byte[] decodeImageToPng(byte[] rawBytes, int maxDimension) {
        ensureProbed();
        if (!available || rawBytes == null || rawBytes.length == 0) return null;
        try {
            if (mDecodeImageWithMax != null) {
                Object res = mDecodeImageWithMax.invoke(null, rawBytes, maxDimension);
                return res instanceof byte[] b ? b : null;
            }
            if (mDecodeImagePlain != null) {
                Object res = mDecodeImagePlain.invoke(null, (Object) rawBytes);
                return res instanceof byte[] b ? b : null;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public static byte[] decodeAudioToWav(byte[] rawBytes, String hintExt) {
        ensureProbed();
        if (!available || mDecodeAudioBytes == null || rawBytes == null || rawBytes.length == 0) return null;
        try {
            Object res = mDecodeAudioBytes.invoke(null, rawBytes, hintExt);
            return res instanceof byte[] b ? b : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static byte[] decodeAudioFileToWav(Path file) {
        ensureProbed();
        if (!available || mDecodeAudioFile == null || file == null) return null;
        try {
            Object res = mDecodeAudioFile.invoke(null, file);
            return res instanceof byte[] b ? b : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static VideoInfo probeVideo(Path file) {
        ensureProbed();
        if (!available || mProbeVideoFile == null || file == null) return VideoInfo.UNAVAILABLE;
        try {
            return convertProbeInfo(mProbeVideoFile.invoke(null, file));
        } catch (Throwable ignored) {
            return VideoInfo.UNAVAILABLE;
        }
    }

    public static VideoInfo probeVideo(byte[] rawBytes, String hintExt) {
        ensureProbed();
        if (!available || mProbeVideoBytes == null || rawBytes == null || rawBytes.length == 0) return VideoInfo.UNAVAILABLE;
        try {
            return convertProbeInfo(mProbeVideoBytes.invoke(null, rawBytes, hintExt));
        } catch (Throwable ignored) {
            return VideoInfo.UNAVAILABLE;
        }
    }

    public static byte[] extractVideoFramePng(Path file, long timeMs, int maxWidth) {
        ensureProbed();
        if (!available || mExtractFrameFile == null || file == null) return null;
        try {
            Object res = mExtractFrameFile.invoke(null, file, timeMs, maxWidth);
            return res instanceof byte[] b ? b : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static byte[] extractVideoFramePng(byte[] rawBytes, String hintExt, long timeMs, int maxWidth) {
        ensureProbed();
        if (!available || mExtractFrameBytes == null || rawBytes == null || rawBytes.length == 0) return null;
        try {
            Object res = mExtractFrameBytes.invoke(null, rawBytes, hintExt, timeMs, maxWidth);
            return res instanceof byte[] b ? b : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean hasSystemFfmpeg() {
        ensureProbed();
        if (!available || mHasFfmpeg == null) return false;
        try {
            return Boolean.TRUE.equals(mHasFfmpeg.invoke(null));
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static Process openVideoRgbaPipe(String sourcePathOrUrl, int width, int height, double fps, long startMs) {
        ensureProbed();
        if (!available || mOpenRgbaPipe == null) return null;
        try {
            Object res = mOpenRgbaPipe.invoke(null, sourcePathOrUrl, width, height, fps, startMs);
            return res instanceof Process p ? p : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static VideoInfo convertProbeInfo(Object obj) {
        if (obj == null) return VideoInfo.UNAVAILABLE;
        try {
            Class<?> c = obj.getClass();
            boolean valid = Boolean.TRUE.equals(c.getMethod("valid").invoke(obj));
            if (!valid) return VideoInfo.UNAVAILABLE;
            int w = ((Number) c.getMethod("width").invoke(obj)).intValue();
            int h = ((Number) c.getMethod("height").invoke(obj)).intValue();
            long dur = ((Number) c.getMethod("durationMs").invoke(obj)).longValue();
            double fps = ((Number) c.getMethod("fps").invoke(obj)).doubleValue();
            String vCodec = String.valueOf(c.getMethod("videoCodec").invoke(obj));
            String aCodec = String.valueOf(c.getMethod("audioCodec").invoke(obj));
            boolean hasAud = Boolean.TRUE.equals(c.getMethod("hasAudio").invoke(obj));
            return new VideoInfo(true, w, h, dur, fps, "native", vCodec, aCodec, hasAud, "", null);
        } catch (Throwable ignored) {
            return VideoInfo.UNAVAILABLE;
        }
    }

    private static void ensureProbed() {
        if (probed) return;
        synchronized (Lib325SoftBridge.class) {
            if (probed) return;
            try {
                Class<?> api = Class.forName("com.lib325.api.Lib325Api");
                available = true;
                try {
                    apiVersion = api.getField("API_VERSION").getInt(null);
                } catch (Throwable ignored) {
                    apiVersion = 1;
                }
                mDecodeImageWithMax = findMethod(api, "decodeImageToPng", byte[].class, int.class);
                mDecodeImagePlain = findMethod(api, "decodeImageToPng", byte[].class);
                mDecodeAudioBytes = findMethod(api, "decodeAudioToWav", byte[].class, String.class);
                mDecodeAudioFile = findMethod(api, "decodeAudioFileToWav", Path.class);
                mProbeVideoFile = findMethod(api, "probeVideo", Path.class);
                mProbeVideoBytes = findMethod(api, "probeVideo", byte[].class, String.class);
                mExtractFrameFile = findMethod(api, "extractVideoFramePng", Path.class, long.class, int.class);
                mExtractFrameBytes = findMethod(api, "extractVideoFramePng", byte[].class, String.class, long.class, int.class);
                mHasFfmpeg = findMethod(api, "hasSystemFfmpeg");
                mOpenRgbaPipe = findMethod(api, "openVideoRgbaPipe", String.class, int.class, int.class, double.class, long.class);
            } catch (Throwable ignored) {
                available = false;
            } finally {
                probed = true;
            }
        }
    }

    private static Method findMethod(Class<?> cls, String name, Class<?>... params) {
        try {
            return cls.getMethod(name, params);
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }
}
