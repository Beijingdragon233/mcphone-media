package com.mcphone.media.image;

import java.util.List;

/**
 * 多帧动图（如 GIF）的完整合成帧序列，可直接用于贴纸、动态封面或轻量视频循环播放。
 */
public record AnimatedImage(
        int width,
        int height,
        List<Frame> frames,
        int loopCount
) {
    public record Frame(int width, int height, byte[] rgbaBytes, int delayMs) {
        public Frame {
            delayMs = Math.max(20, delayMs);
            rgbaBytes = rgbaBytes == null ? new byte[0] : rgbaBytes;
        }
    }

    public AnimatedImage {
        width = Math.max(0, width);
        height = Math.max(0, height);
        frames = frames == null ? List.of() : List.copyOf(frames);
        loopCount = Math.max(0, loopCount);
    }

    public boolean isValid() {
        return width > 0 && height > 0 && !frames.isEmpty();
    }

    public long totalDurationMs() {
        long sum = 0L;
        for (Frame f : frames) {
            sum += f.delayMs();
        }
        return sum;
    }

    /** 根据播放时间（毫秒）定位当前应显示的帧（支持循环取模）。 */
    public Frame frameAt(long timeMs) {
        if (frames.isEmpty()) return null;
        if (frames.size() == 1) return frames.get(0);
        long total = totalDurationMs();
        if (total <= 0) return frames.get(0);
        long pos = timeMs <= 0 ? 0L : (timeMs % total);
        long acc = 0L;
        for (Frame f : frames) {
            acc += f.delayMs();
            if (pos < acc) return f;
        }
        return frames.get(frames.size() - 1);
    }
}
