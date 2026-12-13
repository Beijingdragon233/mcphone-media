package com.mcphone.audio.codec;

import com.mcphone.audio.api.AudioCodec;
import com.mcphone.audio.api.AudioFormatId;
import com.mcphone.audio.api.AudioMetadata;
import com.mcphone.audio.api.DecodedAudio;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * 纯 Java MIT RFC 9639 FLAC 无损音频解码器（零第三方依赖，无 LGPL 风险）：
 * <ul>
 *   <li>自动跳过可选前置 ID3v2 标签并解析 {@code fLaC} 元数据块（STREAMINFO / VORBIS_COMMENT / PICTURE）；</li>
 *   <li>完整支持 4 种 FLAC 子帧类型（CONSTANT / VERBATIM / FIXED 0–4 阶 / LPC 1–32 阶）、Rice/Rice2 残差、
 *       wasted bits 与 4 种声道去相关模式（Independent / Left-Side / Right-Side / Mid-Side）；</li>
 *   <li>自动将 8 / 12 / 16 / 20 / 24 位无损采样归一化输出为 16-bit Signed Little-Endian PCM。</li>
 * </ul>
 */
public final class FlacCodec implements AudioCodec {

    private static final int[] SAMPLE_RATE_TABLE = {
            0, 88200, 176400, 192000, 8000, 16000, 22050, 24000,
            32000, 44100, 48000, 96000, 0, 0, 0, 0
    };

    private static final int[] BIT_DEPTH_TABLE = {0, 8, 12, 0, 16, 20, 24, 32};

    @Override
    public String id() {
        return "mcphone:flac";
    }

    @Override
    public AudioFormatId format() {
        return AudioFormatId.FLAC;
    }

    @Override
    public boolean supports(byte[] data, String formatHint) {
        if (findFlacMagic(data) >= 0) return true;
        String h = formatHint == null ? "" : formatHint.toLowerCase(Locale.ROOT);
        return h.equals("flac") || h.endsWith(".flac") || h.contains("audio/flac");
    }

    @Override
    public AudioMetadata readMetadata(byte[] data, String formatHint) {
        try {
            int magic = findFlacMagic(data);
            if (magic < 0) return AudioMetadata.EMPTY;
            return parseHeader(data, magic).metadata;
        } catch (IOException e) {
            return AudioMetadata.EMPTY;
        }
    }

    @Override
    public DecodedAudio decode(byte[] data, String formatHint) throws IOException {
        int magic = findFlacMagic(data);
        if (magic < 0) throw new IOException("找不到 FLAC 文件头 fLaC");

        HeaderInfo hdr = parseHeader(data, magic);
        BitReader br = new BitReader(data, hdr.framesStartOffset);

        int outChannels = Math.min(2, Math.max(1, hdr.channels));
        ByteArrayOutputStream pcmOut = new ByteArrayOutputStream(
                hdr.totalSamples > 0 && hdr.totalSamples < 50_000_000L
                        ? (int) (hdr.totalSamples * outChannels * 2)
                        : Math.max(8192, data.length * 2));

        int[][] chBuf = new int[hdr.channels][];
        int actualRate = hdr.sampleRate;

        while (br.hasMoreBytes(4)) {
            br.alignToByte();
            if (!br.hasMoreBytes(4)) break;
            int sync = br.readUnsigned(14);
            if (sync != 0x3FFE) {
                // 尝试向后寻找下一个帧同步字，找不到即结束
                if (!seekNextSync(br)) break;
                sync = br.readUnsigned(14);
                if (sync != 0x3FFE) break;
            }
            br.readUnsigned(1); // reserved 0
            int blockingStrategy = br.readUnsigned(1);
            int blockSizeCode = br.readUnsigned(4);
            int sampleRateCode = br.readUnsigned(4);
            int channelAssign = br.readUnsigned(4);
            int sampleSizeCode = br.readUnsigned(3);
            br.readUnsigned(1); // reserved 0

            // UTF-8 编码帧号或样本号
            readUtf8Number(br);

            int blockSize = decodeBlockSize(blockSizeCode, br);
            int frameRate = decodeSampleRate(sampleRateCode, hdr.sampleRate, br);
            if (frameRate > 0) actualRate = frameRate;
            int bitDepth = sampleSizeCode == 0 ? hdr.bitsPerSample : BIT_DEPTH_TABLE[sampleSizeCode];
            if (bitDepth <= 0) bitDepth = hdr.bitsPerSample;

            br.readUnsigned(8); // header CRC-8

            int frameChannels = channelAssign < 8 ? (channelAssign + 1) : 2;
            if (chBuf.length < frameChannels) {
                chBuf = new int[frameChannels][];
            }
            for (int c = 0; c < frameChannels; c++) {
                if (chBuf[c] == null || chBuf[c].length < blockSize) {
                    chBuf[c] = new int[blockSize];
                }
                int subBps = bitDepth;
                if ((channelAssign == 8 && c == 1)
                        || (channelAssign == 9 && c == 0)
                        || (channelAssign == 10 && c == 1)) {
                    subBps++;
                }
                decodeSubframe(br, chBuf[c], blockSize, subBps);
            }

            // 声道去相关还原
            if (channelAssign == 8) { // Left / Side
                for (int i = 0; i < blockSize; i++) {
                    chBuf[1][i] = chBuf[0][i] - chBuf[1][i];
                }
            } else if (channelAssign == 9) { // Side / Right
                for (int i = 0; i < blockSize; i++) {
                    chBuf[0][i] = chBuf[0][i] + chBuf[1][i];
                }
            } else if (channelAssign == 10) { // Mid / Side
                for (int i = 0; i < blockSize; i++) {
                    int side = chBuf[1][i];
                    int mid = (chBuf[0][i] << 1) | (side & 1);
                    chBuf[0][i] = (mid + side) >> 1;
                    chBuf[1][i] = (mid - side) >> 1;
                }
            }

            br.alignToByte();
            if (br.hasMoreBytes(2)) {
                br.readUnsigned(16); // frame CRC-16
            }

            // 输出为 16-bit signed little-endian PCM（超过 2 声道取前 2 声道）
            int writeCh = Math.min(outChannels, frameChannels);
            byte[] frameBytes = new byte[blockSize * writeCh * 2];
            int outPos = 0;
            for (int i = 0; i < blockSize; i++) {
                for (int c = 0; c < writeCh; c++) {
                    int sample16 = toInt16(chBuf[c][i], bitDepth);
                    frameBytes[outPos++] = (byte) (sample16 & 0xFF);
                    frameBytes[outPos++] = (byte) ((sample16 >> 8) & 0xFF);
                }
            }
            pcmOut.write(frameBytes);
        }

        byte[] pcm = pcmOut.toByteArray();
        if (pcm.length == 0) {
            throw new IOException("FLAC 解码结果为空");
        }
        long durMs = Math.round((pcm.length / (double) (outChannels * 2)) * 1000.0 / actualRate);
        return new DecodedAudio(pcm, actualRate, outChannels, AudioFormatId.FLAC, hdr.metadata.withDurationMs(durMs));
    }

    private static int toInt16(int sample, int bitDepth) {
        int v;
        if (bitDepth == 16) {
            v = sample;
        } else if (bitDepth < 16) {
            v = sample << (16 - bitDepth);
        } else {
            v = sample >> (bitDepth - 16);
        }
        if (v > Short.MAX_VALUE) return Short.MAX_VALUE;
        if (v < Short.MIN_VALUE) return Short.MIN_VALUE;
        return v;
    }

    private static void decodeSubframe(BitReader br, int[] out, int blockSize, int bps) throws IOException {
        if (br.readUnsigned(1) != 0) {
            throw new IOException("FLAC 子帧填充位无效");
        }
        int type = br.readUnsigned(6);
        int wasted = 0;
        if (br.readUnsigned(1) == 1) {
            wasted = 1;
            while (br.readUnsigned(1) == 0) {
                wasted++;
                if (wasted > 31) throw new IOException("FLAC wasted bits 溢出");
            }
        }
        int effBps = Math.max(1, bps - wasted);

        if (type == 0) {
            // CONSTANT
            int val = br.readSigned(effBps);
            for (int i = 0; i < blockSize; i++) out[i] = val;
        } else if (type == 1) {
            // VERBATIM
            for (int i = 0; i < blockSize; i++) out[i] = br.readSigned(effBps);
        } else if (type >= 8 && type <= 12) {
            // FIXED prediction (order 0..4)
            int order = type - 8;
            for (int i = 0; i < order; i++) out[i] = br.readSigned(effBps);
            decodeResiduals(br, out, blockSize, order);
            restoreFixed(out, blockSize, order);
        } else if (type >= 32) {
            // LPC prediction (order 1..32)
            int order = type - 31;
            for (int i = 0; i < order; i++) out[i] = br.readSigned(effBps);
            int precision = br.readUnsigned(4) + 1;
            int shift = br.readSigned(5);
            int[] coefs = new int[order];
            for (int i = 0; i < order; i++) coefs[i] = br.readSigned(precision);
            decodeResiduals(br, out, blockSize, order);
            restoreLpc(out, blockSize, order, coefs, shift);
        } else {
            throw new IOException("不支持的 FLAC 子帧类型: " + type);
        }

        if (wasted > 0) {
            for (int i = 0; i < blockSize; i++) {
                out[i] <<= wasted;
            }
        }
    }

    private static void decodeResiduals(BitReader br, int[] out, int blockSize, int predictorOrder) throws IOException {
        int method = br.readUnsigned(2);
        if (method != 0 && method != 1) {
            throw new IOException("不支持的 FLAC 残差编码方法: " + method);
        }
        int paramBits = (method == 0) ? 4 : 5;
        int escapeParam = (method == 0) ? 15 : 31;
        int partitionOrder = br.readUnsigned(4);
        int numPartitions = 1 << partitionOrder;
        int partSamples = blockSize >> partitionOrder;

        int pos = predictorOrder;
        for (int p = 0; p < numPartitions; p++) {
            int count = (p == 0) ? (partSamples - predictorOrder) : partSamples;
            int param = br.readUnsigned(paramBits);
            if (param == escapeParam) {
                int rawBits = br.readUnsigned(5);
                for (int i = 0; i < count && pos < blockSize; i++) {
                    out[pos++] = rawBits == 0 ? 0 : br.readSigned(rawBits);
                }
            } else {
                for (int i = 0; i < count && pos < blockSize; i++) {
                    int q = br.readUnary();
                    int r = param > 0 ? br.readUnsigned(param) : 0;
                    int u = (q << param) | r;
                    out[pos++] = (u >>> 1) ^ -(u & 1);
                }
            }
        }
    }

    private static void restoreFixed(int[] s, int n, int order) {
        switch (order) {
            case 0 -> {}
            case 1 -> {
                for (int i = 1; i < n; i++) s[i] += s[i - 1];
            }
            case 2 -> {
                for (int i = 2; i < n; i++) s[i] += 2 * s[i - 1] - s[i - 2];
            }
            case 3 -> {
                for (int i = 3; i < n; i++) s[i] += 3 * s[i - 1] - 3 * s[i - 2] + s[i - 3];
            }
            case 4 -> {
                for (int i = 4; i < n; i++) s[i] += 4 * s[i - 1] - 6 * s[i - 2] + 4 * s[i - 3] - s[i - 4];
            }
        }
    }

    private static void restoreLpc(int[] s, int n, int order, int[] coefs, int shift) {
        for (int i = order; i < n; i++) {
            long sum = 0L;
            for (int j = 0; j < order; j++) {
                sum += (long) coefs[j] * s[i - 1 - j];
            }
            s[i] += (int) (sum >> shift);
        }
    }

    private static int decodeBlockSize(int code, BitReader br) throws IOException {
        if (code == 1) return 192;
        if (code >= 2 && code <= 5) return 576 << (code - 2);
        if (code == 6) return br.readUnsigned(8) + 1;
        if (code == 7) return br.readUnsigned(16) + 1;
        if (code >= 8 && code <= 15) return 256 << (code - 8);
        throw new IOException("非法 FLAC 块大小码: " + code);
    }

    private static int decodeSampleRate(int code, int fallback, BitReader br) throws IOException {
        if (code == 0) return fallback;
        if (code >= 1 && code <= 11) return SAMPLE_RATE_TABLE[code];
        if (code == 12) return br.readUnsigned(8) * 1000;
        if (code == 13) return br.readUnsigned(16);
        if (code == 14) return br.readUnsigned(16) * 10;
        throw new IOException("非法 FLAC 采样率码: " + code);
    }

    private static long readUtf8Number(BitReader br) throws IOException {
        int b0 = br.readUnsigned(8);
        if ((b0 & 0x80) == 0) return b0;
        int extra;
        long val;
        if ((b0 & 0xE0) == 0xC0) { extra = 1; val = b0 & 0x1F; }
        else if ((b0 & 0xF0) == 0xE0) { extra = 2; val = b0 & 0x0F; }
        else if ((b0 & 0xF8) == 0xF0) { extra = 3; val = b0 & 0x07; }
        else if ((b0 & 0xFC) == 0xF8) { extra = 4; val = b0 & 0x03; }
        else if ((b0 & 0xFE) == 0xFC) { extra = 5; val = b0 & 0x01; }
        else if (b0 == 0xFE) { extra = 6; val = 0; }
        else throw new IOException("非法 FLAC UTF-8 帧号头: " + b0);
        for (int i = 0; i < extra; i++) {
            val = (val << 6) | (br.readUnsigned(8) & 0x3F);
        }
        return val;
    }

    private static boolean seekNextSync(BitReader br) {
        br.alignToByte();
        while (br.hasMoreBytes(2)) {
            int b0 = br.peekByte(0);
            int b1 = br.peekByte(1);
            if (b0 == 0xFF && (b1 & 0xFC) == 0xF8) return true;
            br.skipByte();
        }
        return false;
    }

    private record HeaderInfo(int sampleRate, int channels, int bitsPerSample, long totalSamples,
                              int framesStartOffset, AudioMetadata metadata) {}

    private static HeaderInfo parseHeader(byte[] data, int magicPos) throws IOException {
        int p = magicPos + 4;
        int sampleRate = 44100;
        int channels = 2;
        int bitsPerSample = 16;
        long totalSamples = 0L;
        boolean foundStreamInfo = false;
        String title = "";
        String artist = "";
        String album = "";
        byte[] cover = new byte[0];
        String coverMime = "";

        boolean last = false;
        while (!last && p + 4 <= data.length) {
            int header = data[p] & 0xFF;
            last = (header & 0x80) != 0;
            int type = header & 0x7F;
            int len = ((data[p + 1] & 0xFF) << 16)
                    | ((data[p + 2] & 0xFF) << 8)
                    | (data[p + 3] & 0xFF);
            p += 4;
            if (p + len > data.length) break;

            if (type == 0 && len >= 34) {
                // STREAMINFO
                long packed = ((long) (data[p + 10] & 0xFF) << 56)
                        | ((long) (data[p + 11] & 0xFF) << 48)
                        | ((long) (data[p + 12] & 0xFF) << 40)
                        | ((long) (data[p + 13] & 0xFF) << 32)
                        | ((long) (data[p + 14] & 0xFF) << 24)
                        | ((long) (data[p + 15] & 0xFF) << 16)
                        | ((long) (data[p + 16] & 0xFF) << 8)
                        | (data[p + 17] & 0xFF);
                sampleRate = (int) ((packed >>> 44) & 0xFFFFFL);
                channels = (int) (((packed >>> 41) & 0x7L) + 1);
                bitsPerSample = (int) (((packed >>> 36) & 0x1FL) + 1);
                totalSamples = packed & 0xFFFFFFFFFL;
                foundStreamInfo = true;
            } else if (type == 4) {
                AudioMetadata vc = OggContainer.parseVorbisComments(data, p);
                if (!vc.title().isEmpty()) title = vc.title();
                if (!vc.artist().isEmpty()) artist = vc.artist();
                if (!vc.album().isEmpty()) album = vc.album();
                if (vc.hasCoverArt() && cover.length == 0) {
                    cover = vc.coverArt();
                    coverMime = vc.coverMime();
                }
            } else if (type == 6 && cover.length == 0) {
                OggContainer.PictureData pic = OggContainer.parseFlacPictureBlock(data, p, len);
                if (pic != null) {
                    cover = pic.bytes();
                    coverMime = pic.mime();
                }
            }
            p += len;
        }
        if (!foundStreamInfo || sampleRate <= 0) {
            throw new IOException("FLAC 缺少合法的 STREAMINFO 头");
        }
        long durMs = totalSamples > 0 ? Math.round(totalSamples * 1000.0 / sampleRate) : 0L;
        return new HeaderInfo(sampleRate, channels, bitsPerSample, totalSamples, p,
                new AudioMetadata(title, artist, album, durMs, cover, coverMime));
    }

    static int findFlacMagic(byte[] data) {
        if (data == null || data.length < 8) return -1;
        int start = 0;
        if (data.length >= 10 && data[0] == 'I' && data[1] == 'D' && data[2] == '3') {
            int sz = ((data[6] & 0x7F) << 21) | ((data[7] & 0x7F) << 14)
                    | ((data[8] & 0x7F) << 7) | (data[9] & 0x7F);
            if (10 + sz < data.length) start = 10 + sz;
        }
        if (start + 4 <= data.length
                && data[start] == 'f' && data[start + 1] == 'L'
                && data[start + 2] == 'a' && data[start + 3] == 'C') {
            return start;
        }
        return -1;
    }

    private static final class BitReader {
        private final byte[] data;
        private int bytePos;
        private long bitBuf;
        private int bitsInBuf;

        BitReader(byte[] data, int startByte) {
            this.data = data;
            this.bytePos = Math.max(0, startByte);
        }

        boolean hasMoreBytes(int minBytes) {
            return (data.length - bytePos) + (bitsInBuf / 8) >= minBytes;
        }

        void alignToByte() {
            int drop = bitsInBuf & 7;
            if (drop > 0) {
                bitsInBuf -= drop;
            }
        }

        int peekByte(int ahead) {
            alignToByte();
            int back = bitsInBuf / 8;
            int idx = bytePos - back + ahead;
            return (idx >= 0 && idx < data.length) ? (data[idx] & 0xFF) : -1;
        }

        void skipByte() {
            if (bitsInBuf >= 8) {
                bitsInBuf -= 8;
            } else if (bytePos < data.length) {
                bytePos++;
            }
        }

        int readUnsigned(int n) throws IOException {
            if (n == 0) return 0;
            while (bitsInBuf < n) {
                if (bytePos >= data.length) throw new IOException("FLAC 位流意外结束");
                bitBuf = (bitBuf << 8) | (data[bytePos++] & 0xFFL);
                bitsInBuf += 8;
            }
            bitsInBuf -= n;
            int mask = (n == 32) ? -1 : ((1 << n) - 1);
            return (int) ((bitBuf >>> bitsInBuf) & (mask & 0xFFFFFFFFL));
        }

        int readSigned(int n) throws IOException {
            int v = readUnsigned(n);
            int shift = 32 - n;
            return (v << shift) >> shift;
        }

        int readUnary() throws IOException {
            int zeros = 0;
            while (true) {
                if (bitsInBuf == 0) {
                    if (bytePos >= data.length) throw new IOException("FLAC Rice 位流意外结束");
                    bitBuf = (bitBuf << 8) | (data[bytePos++] & 0xFFL);
                    bitsInBuf += 8;
                }
                bitsInBuf--;
                if (((bitBuf >>> bitsInBuf) & 1L) != 0L) {
                    return zeros;
                }
                zeros++;
            }
        }
    }
}
