package com.mcphone.audio.codec;

import com.mcphone.audio.api.AudioCodec;
import com.mcphone.audio.api.AudioFormatId;
import com.mcphone.audio.api.AudioMetadata;
import com.mcphone.audio.api.DecodedAudio;
import io.github.jaredmdobson.concentus.OpusDecoder;
import io.github.jaredmdobson.concentus.OpusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Locale;

/**
 * Ogg Opus 解码器（纯 Java BSD-3-Clause Concentus + RFC 3533 Ogg 解复用）：
 * 完整支持 {@code OpusHead} pre-skip、单声道/立体声 48kHz 16-bit LE PCM 输出与 {@code OpusTags} 元数据/内嵌封面。
 */
public final class OggOpusCodec implements AudioCodec {

    private static final int OPUS_SAMPLE_RATE = 48_000;
    private static final int MAX_FRAME_SAMPLES = 5760; // 120ms @ 48kHz

    @Override
    public String id() {
        return "mcphone:ogg_opus";
    }

    @Override
    public AudioFormatId format() {
        return AudioFormatId.OGG_OPUS;
    }

    @Override
    public int priority() {
        return 10; // 在 OggVorbisCodec 之前优先认领 Opus 流
    }

    @Override
    public boolean supports(byte[] data, String formatHint) {
        if (OggContainer.isOpusStream(data)) return true;
        if (OggContainer.isVorbisStream(data)) return false;
        String h = formatHint == null ? "" : formatHint.toLowerCase(Locale.ROOT);
        return h.equals("opus") || h.endsWith(".opus") || h.contains("audio/opus");
    }

    @Override
    public AudioMetadata readMetadata(byte[] data, String formatHint) {
        try {
            List<byte[]> packets = OggContainer.readPackets(data);
            if (packets.size() >= 2 && OggContainer.matchesAscii(packets.get(1), 0, "OpusTags")) {
                return OggContainer.parseVorbisComments(packets.get(1), 8);
            }
        } catch (IOException ignored) {}
        return AudioMetadata.EMPTY;
    }

    @Override
    public DecodedAudio decode(byte[] data, String formatHint) throws IOException {
        List<byte[]> packets = OggContainer.readPackets(data);
        if (packets.isEmpty() || !OggContainer.matchesAscii(packets.get(0), 0, "OpusHead")
                || packets.get(0).length < 19) {
            throw new IOException("缺少合法的 OpusHead 头");
        }
        byte[] head = packets.get(0);
        int channels = Math.max(1, Math.min(2, head[9] & 0xFF));
        int preSkip = (head[10] & 0xFF) | ((head[11] & 0xFF) << 8);

        AudioMetadata meta = AudioMetadata.EMPTY;
        int audioStartIdx = 1;
        if (packets.size() >= 2 && OggContainer.matchesAscii(packets.get(1), 0, "OpusTags")) {
            meta = OggContainer.parseVorbisComments(packets.get(1), 8);
            audioStartIdx = 2;
        }

        OpusDecoder decoder;
        try {
            decoder = new OpusDecoder(OPUS_SAMPLE_RATE, channels);
        } catch (OpusException e) {
            throw new IOException("初始化 Opus 解码器失败: " + e.getMessage(), e);
        }

        ByteArrayOutputStream pcmOut = new ByteArrayOutputStream(Math.max(8192, data.length * 6));
        short[] frameShorts = new short[MAX_FRAME_SAMPLES * channels];
        int skipRemaining = preSkip;

        for (int i = audioStartIdx; i < packets.size(); i++) {
            byte[] pkt = packets.get(i);
            if (pkt.length == 0) continue;
            int decodedPerChannel;
            try {
                decodedPerChannel = decoder.decode(pkt, 0, pkt.length, frameShorts, 0, MAX_FRAME_SAMPLES, false);
            } catch (OpusException e) {
                continue;
            }
            if (decodedPerChannel <= 0) continue;

            int startSample = 0;
            if (skipRemaining > 0) {
                int drop = Math.min(skipRemaining, decodedPerChannel);
                skipRemaining -= drop;
                startSample = drop;
            }
            int keepSamples = decodedPerChannel - startSample;
            if (keepSamples <= 0) continue;

            byte[] chunk = new byte[keepSamples * channels * 2];
            ByteBuffer bb = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN);
            int idx = startSample * channels;
            int totalShorts = keepSamples * channels;
            for (int j = 0; j < totalShorts; j++) {
                bb.putShort(frameShorts[idx + j]);
            }
            pcmOut.write(chunk);
        }

        byte[] pcm = pcmOut.toByteArray();
        if (pcm.length == 0) {
            throw new IOException("Ogg Opus 未解码出有效音频帧");
        }
        long durMs = Math.round((pcm.length / (double) (channels * 2)) * 1000.0 / OPUS_SAMPLE_RATE);
        return new DecodedAudio(pcm, OPUS_SAMPLE_RATE, channels, AudioFormatId.OGG_OPUS, meta.withDurationMs(durMs));
    }
}
