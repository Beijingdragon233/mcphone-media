package com.mcphone.audio.codec;

import com.mcphone.audio.api.DecodedAudio;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 16-bit signed little-endian PCM 变速不变调（Hann 窗 OLA）与软件增益工具。
 */
public final class AudioTimeStretch {

    private AudioTimeStretch() {}

    /** 对 16-bit LE PCM 执行 Hann 窗重叠相加（OLA）变速不变调（0.5x – 2.5x）。 */
    public static DecodedAudio timeStretch(DecodedAudio input, float speed) {
        if (input == null || input.pcm16Le().length == 0) return input;
        float rate = Math.max(0.5f, Math.min(2.5f, speed));
        if (Math.abs(rate - 1.0f) < 0.03f) return input;

        int channels = Math.max(1, input.channels());
        int frameBytes = channels * 2;
        int inFrames = input.pcm16Le().length / frameBytes;
        int winFrames = Math.max(256, Math.min(2048, Math.round(input.sampleRate() * 0.030f)));
        if (inFrames < winFrames * 2) return input;

        int hopOut = winFrames / 2;
        int hopIn = Math.max(1, Math.round(hopOut * rate));
        int numWindows = Math.max(1, (inFrames - winFrames) / hopIn + 1);
        int outFrames = (numWindows - 1) * hopOut + winFrames;

        float[] window = new float[winFrames];
        for (int i = 0; i < winFrames; i++) {
            window[i] = (float) (0.5 * (1.0 - Math.cos(2.0 * Math.PI * i / (winFrames - 1))));
        }

        short[] inSamples = new short[inFrames * channels];
        ByteBuffer.wrap(input.pcm16Le()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(inSamples);

        float[] accum = new float[outFrames * channels];
        float[] norm = new float[outFrames];

        for (int w = 0; w < numWindows; w++) {
            int inPos = w * hopIn;
            int outPos = w * hopOut;
            if (inPos + winFrames > inFrames) break;
            for (int f = 0; f < winFrames; f++) {
                float winVal = window[f];
                int dstF = outPos + f;
                norm[dstF] += winVal;
                int srcBase = (inPos + f) * channels;
                int dstBase = dstF * channels;
                for (int c = 0; c < channels; c++) {
                    accum[dstBase + c] += inSamples[srcBase + c] * winVal;
                }
            }
        }

        byte[] outBytes = new byte[outFrames * frameBytes];
        ByteBuffer outBuf = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int f = 0; f < outFrames; f++) {
            float inv = norm[f] > 1e-4f ? (1f / norm[f]) : 1f;
            int base = f * channels;
            for (int c = 0; c < channels; c++) {
                int v = Math.round(accum[base + c] * inv);
                if (v > Short.MAX_VALUE) v = Short.MAX_VALUE;
                else if (v < Short.MIN_VALUE) v = Short.MIN_VALUE;
                outBuf.putShort((short) v);
            }
        }
        return new DecodedAudio(outBytes, input.sampleRate(), channels, input.sourceFormat(), input.metadata());
    }

    /** 将线性音量系数 [0, 1] 应用到 16-bit LE PCM 切片。 */
    public static void scalePcm16Le(byte[] src, int offset, int length, byte[] dst, float volume) {
        float gain = Math.max(0f, Math.min(1f, volume));
        if (gain >= 0.995f) {
            System.arraycopy(src, offset, dst, 0, length);
            return;
        }
        if (gain <= 0.001f) {
            java.util.Arrays.fill(dst, 0, length, (byte) 0);
            return;
        }
        int pairs = length & ~1;
        for (int i = 0; i < pairs; i += 2) {
            int lo = src[offset + i] & 0xFF;
            int hi = src[offset + i + 1];
            short sample = (short) ((hi << 8) | lo);
            int scaled = Math.round(sample * gain);
            if (scaled > Short.MAX_VALUE) scaled = Short.MAX_VALUE;
            else if (scaled < Short.MIN_VALUE) scaled = Short.MIN_VALUE;
            dst[i] = (byte) (scaled & 0xFF);
            dst[i + 1] = (byte) ((scaled >> 8) & 0xFF);
        }
    }
}
