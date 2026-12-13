package com.mcphone.audio.api;

import javax.sound.sampled.AudioFormat;

/**
 * 解码后的统一标准 16-bit Signed Little-Endian PCM 音频载荷。
 */
public record DecodedAudio(
        byte[] pcm16Le,
        int sampleRate,
        int channels,
        AudioFormatId sourceFormat,
        AudioMetadata metadata
) {
    public DecodedAudio {
        pcm16Le = pcm16Le == null ? new byte[0] : pcm16Le;
        sampleRate = sampleRate <= 0 ? 44100 : sampleRate;
        channels = channels <= 0 ? 1 : channels;
        sourceFormat = sourceFormat == null ? AudioFormatId.UNKNOWN : sourceFormat;
        metadata = metadata == null ? AudioMetadata.EMPTY : metadata;
    }

    public int frameSize() {
        return channels * 2;
    }

    public long durationMs() {
        if (pcm16Le.length == 0 || sampleRate <= 0) return 0L;
        long frames = pcm16Le.length / frameSize();
        return Math.round(frames * 1000.0 / sampleRate);
    }

    public AudioFormat toJavaAudioFormat() {
        return new AudioFormat(
                AudioFormat.Encoding.PCM_SIGNED,
                sampleRate,
                16,
                channels,
                frameSize(),
                sampleRate,
                false
        );
    }
}
