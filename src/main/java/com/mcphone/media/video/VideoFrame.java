package com.mcphone.media.video;

/**
 * 解码后的单帧视频画面（标准 RGBA8888，逐行自顶向下，可直接上传至 Minecraft {@code NativeImage} / {@code DynamicTexture}）。
 */
public record VideoFrame(
        int width,
        int height,
        byte[] rgbaBytes,
        long timestampMs
) {
    public VideoFrame {
        width = Math.max(0, width);
        height = Math.max(0, height);
        rgbaBytes = rgbaBytes == null ? new byte[0] : rgbaBytes;
        timestampMs = Math.max(0L, timestampMs);
    }

    public boolean isValid() {
        return width > 0 && height > 0 && rgbaBytes.length == width * height * 4;
    }
}
