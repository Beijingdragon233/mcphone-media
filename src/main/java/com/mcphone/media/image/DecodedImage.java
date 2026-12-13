package com.mcphone.media.image;

import java.awt.image.BufferedImage;

/**
 * 解码后的通用图像数据（同时保留标准 RGBA8888 像素缓冲区与可选 PNG 字节，零 Minecraft GL 依赖）。
 */
public record DecodedImage(
        int width,
        int height,
        byte[] rgbaBytes,
        byte[] pngBytes,
        ImageFormatId format
) {
    public DecodedImage {
        width = Math.max(0, width);
        height = Math.max(0, height);
        rgbaBytes = rgbaBytes == null ? new byte[0] : rgbaBytes;
        format = format == null ? ImageFormatId.UNKNOWN : format;
    }

    public boolean isValid() {
        return width > 0 && height > 0 && rgbaBytes.length == width * height * 4;
    }

    /** 转换为标准 {@code TYPE_INT_ARGB} {@link BufferedImage}。 */
    public BufferedImage toBufferedImage() {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int[] argb = new int[width * height];
        for (int i = 0, p = 0; i < argb.length; i++, p += 4) {
            int r = rgbaBytes[p] & 0xFF;
            int g = rgbaBytes[p + 1] & 0xFF;
            int b = rgbaBytes[p + 2] & 0xFF;
            int a = rgbaBytes[p + 3] & 0xFF;
            argb[i] = (a << 24) | (r << 16) | (g << 8) | b;
        }
        img.setRGB(0, 0, width, height, argb, 0, width);
        return img;
    }
}
