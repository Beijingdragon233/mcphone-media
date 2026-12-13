package com.mcphone.media.video;

import java.io.IOException;
import java.nio.file.Path;

/**
 * 可扩展视频解码器 SPI（可通过 {@code McphoneMediaApi.registerVideoCodec} 或
 * {@code META-INF/services/com.mcphone.media.video.VideoCodec} 注册）。
 */
public interface VideoCodec {

    String id();

    default int priority() {
        return 0;
    }

    boolean supports(Path file, byte[] headerBytes, String formatHint);

    VideoInfo probe(Path file, byte[] rawBytes, String formatHint) throws IOException;

    VideoFrame extractFrame(Path file, byte[] rawBytes, String formatHint, long timeMs, int maxWidth) throws IOException;
}
