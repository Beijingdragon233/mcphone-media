package com.mcphone.media.image;

import java.awt.image.BufferedImage;
import java.io.IOException;

/**
 * 可扩展图片解码器 SPI（可通过 {@code McphoneMediaApi.registerImageCodec} 或
 * {@code META-INF/services/com.mcphone.media.image.ImageCodec} 注册新格式）。
 */
public interface ImageCodec {

    String id();

    default int priority() {
        return 0;
    }

    ImageFormatId format();

    boolean supports(byte[] rawBytes, String formatHint);

    BufferedImage decode(byte[] rawBytes, String formatHint, int maxHintDim) throws IOException;
}
