package com.mcphone.audio.api;

import java.io.IOException;

/**
 * 可扩展纯 Java 音频解码器 SPI。
 * <p>第三方模组可通过 {@link McphoneAudioApi#registerCodec(AudioCodec)} 或
 * {@code META-INF/services/com.mcphone.audio.api.AudioCodec} 自动注册自定义格式解码器。</p>
 */
public interface AudioCodec {

    /** 唯一编码器 ID（如 {@code "mcphone:flac"}）。 */
    String id();

    /** 此解码器负责的主格式。 */
    AudioFormatId format();

    /** 优先级（数值越大越先尝试，默认 0；外部插件可设为正数覆盖内置解码器）。 */
    default int priority() {
        return 0;
    }

    /** 根据音频字节头与格式提示（扩展名 / Content-Type / 格式名）判断是否支持。 */
    boolean supports(byte[] data, String formatHint);

    /** 将完整音频字节解码为标准 16-bit signed little-endian PCM。 */
    DecodedAudio decode(byte[] data, String formatHint) throws IOException;

    /** 可选快速读取元数据（不完整解码全部 PCM）。 */
    default AudioMetadata readMetadata(byte[] data, String formatHint) {
        return AudioMetadata.EMPTY;
    }
}
