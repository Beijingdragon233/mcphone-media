package com.mcphone.audio;

import com.mcphone.audio.api.AudioCodec;
import com.mcphone.audio.api.AudioFocusManager;
import com.mcphone.audio.api.AudioFormatId;
import com.mcphone.audio.api.AudioMetadata;
import com.mcphone.audio.api.DecodedAudio;
import com.mcphone.audio.api.McphoneAudioApi;
import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusEncoder;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 独立全格式音频解码与 AudioFocus 自测套件（无需启动 Minecraft）。
 */
public final class McphoneAudioSelfTest {

    private static int checks;
    private static final List<String> failures = new ArrayList<>();

    private static void check(boolean cond, String what) {
        checks++;
        if (!cond) failures.add(what);
    }

    private static void eq(Object actual, Object expected, String what) {
        checks++;
        if (!Objects.equals(actual, expected)) {
            failures.add(what + " expected=[" + expected + "] actual=[" + actual + "]");
        }
    }

    public static void main(String[] args) throws Exception {
        McphoneAudioBootstrap.initClient();

        testWavDecode();
        testFlacDecodeAndMetadata();
        testOggOpusEncodeDecodeAndMetadata();
        testId3v2AndFormatDetection();
        testTimeStretchAndGain();
        testAudioFocus();
        testCustomCodecRegistration();

        if (failures.isEmpty()) {
            System.out.println("mcphone-audio selfTest PASSED: " + checks + " assertions");
        } else {
            System.err.println("mcphone-audio selfTest FAILED: " + failures.size() + " / " + checks);
            for (String f : failures) System.err.println("  FAIL: " + f);
            System.exit(1);
        }
    }

    private static void testWavDecode() throws Exception {
        byte[] wav = buildWav(16000, 1, 16000);
        eq(McphoneAudioApi.detectFormat(wav, ""), AudioFormatId.WAV, "WAV format sniff");
        DecodedAudio dec = McphoneAudioApi.decode(wav, "sample.wav");
        eq(dec.sourceFormat(), AudioFormatId.WAV, "WAV decoded format");
        eq(dec.sampleRate(), 16000, "WAV sampleRate");
        eq(dec.channels(), 1, "WAV channels");
        check(Math.abs(dec.durationMs() - 1000L) <= 15L, "WAV 1s duration: " + dec.durationMs());
    }

    private static void testFlacDecodeAndMetadata() throws Exception {
        // 构造真实 RFC 9639 FLAC 流：STREAMINFO + VORBIS_COMMENT + VERBATIM 子帧（192 个 16-bit 采样）
        short[] expected = new short[192];
        for (int i = 0; i < expected.length; i++) {
            expected[i] = (short) ((i - 96) * 200);
        }
        byte[] flac = buildMinimalVerbatimFlac(44100, expected, "夜曲", "测试歌手", "测试专辑");
        eq(McphoneAudioApi.detectFormat(flac, ""), AudioFormatId.FLAC, "FLAC magic sniff");

        AudioMetadata meta = McphoneAudioApi.readMetadata(flac, "song.flac");
        eq(meta.title(), "夜曲", "FLAC VorbisComment TITLE");
        eq(meta.artist(), "测试歌手", "FLAC VorbisComment ARTIST");
        eq(meta.album(), "测试专辑", "FLAC VorbisComment ALBUM");

        DecodedAudio dec = McphoneAudioApi.decode(flac, "song.flac");
        eq(dec.sourceFormat(), AudioFormatId.FLAC, "FLAC decoded format");
        eq(dec.sampleRate(), 44100, "FLAC sampleRate");
        eq(dec.channels(), 1, "FLAC channels");
        eq(dec.pcm16Le().length, expected.length * 2, "FLAC decoded PCM byte length");

        ByteBuffer bb = ByteBuffer.wrap(dec.pcm16Le()).order(ByteOrder.LITTLE_ENDIAN);
        boolean exactMatch = true;
        for (short exp : expected) {
            if (bb.getShort() != exp) {
                exactMatch = false;
                break;
            }
        }
        check(exactMatch, "FLAC lossless PCM sample-exact match");
    }

    private static void testOggOpusEncodeDecodeAndMetadata() throws Exception {
        // 使用 Concentus OpusEncoder 现场编码 2 帧 20ms (960 samples @ 48kHz) 封装为 Ogg Opus 容器
        OpusEncoder enc = new OpusEncoder(48000, 1, OpusApplication.OPUS_APPLICATION_AUDIO);
        short[] pcmIn = new short[960];
        for (int i = 0; i < pcmIn.length; i++) {
            pcmIn[i] = (short) Math.round(Math.sin(2.0 * Math.PI * 440.0 * i / 48000.0) * 12000.0);
        }
        byte[] opusBuf1 = new byte[400];
        int len1 = enc.encode(pcmIn, 0, 960, opusBuf1, 0, opusBuf1.length);
        byte[] pkt1 = java.util.Arrays.copyOf(opusBuf1, len1);

        byte[] opusBuf2 = new byte[400];
        int len2 = enc.encode(pcmIn, 0, 960, opusBuf2, 0, opusBuf2.length);
        byte[] pkt2 = java.util.Arrays.copyOf(opusBuf2, len2);

        byte[] oggOpus = buildOggOpus(1, 0, "Opus曲目", "Opus作者", List.of(pkt1, pkt2));
        eq(McphoneAudioApi.detectFormat(oggOpus, ""), AudioFormatId.OGG_OPUS, "Ogg Opus magic sniff");

        AudioMetadata meta = McphoneAudioApi.readMetadata(oggOpus, "test.opus");
        eq(meta.title(), "Opus曲目", "OpusTags TITLE");
        eq(meta.artist(), "Opus作者", "OpusTags ARTIST");

        DecodedAudio dec = McphoneAudioApi.decode(oggOpus, "test.opus");
        eq(dec.sourceFormat(), AudioFormatId.OGG_OPUS, "Ogg Opus decoded format");
        eq(dec.sampleRate(), 48000, "Ogg Opus 48kHz sampleRate");
        eq(dec.channels(), 1, "Ogg Opus mono");
        check(dec.pcm16Le().length == 1920 * 2, "Ogg Opus 2x20ms decoded bytes: " + dec.pcm16Le().length);
        eq(dec.metadata().title(), "Opus曲目", "Ogg Opus decoded metadata preserved");
    }

    private static void testId3v2AndFormatDetection() {
        byte[] id3 = buildId3v2Tag("晴天", "周杰伦", "叶惠美", new byte[]{1, 2, 3, 4});
        eq(McphoneAudioApi.detectFormat(id3, ""), AudioFormatId.MP3, "ID3v2 MP3 sniff");
        AudioMetadata meta = McphoneAudioApi.readMetadata(id3, "song.mp3");
        eq(meta.title(), "晴天", "ID3v2 TIT2");
        eq(meta.artist(), "周杰伦", "ID3v2 TPE1");
        eq(meta.album(), "叶惠美", "ID3v2 TALB");
        check(meta.hasCoverArt() && meta.coverArt().length == 4, "ID3v2 APIC embedded cover");

        byte[] mp4Head = new byte[]{0, 0, 0, 20, 'f', 't', 'y', 'p', 'M', '4', 'A', ' ', 0, 0, 0, 0};
        eq(McphoneAudioApi.detectFormat(mp4Head, ""), AudioFormatId.M4A_AAC, "M4A/MP4 ftyp sniff");

        byte[] adtsHead = new byte[]{(byte) 0xFF, (byte) 0xF1, 0x50, (byte) 0x80, 0x02, 0x1F, (byte) 0xFC};
        eq(McphoneAudioApi.detectFormat(adtsHead, ""), AudioFormatId.M4A_AAC, "ADTS AAC sniff");

        eq(McphoneAudioApi.detectFormat(new byte[]{1, 2, 3, 4}, "pcm"), AudioFormatId.PCM, "Raw PCM hint");
    }

    private static void testTimeStretchAndGain() throws Exception {
        DecodedAudio wav = McphoneAudioApi.decode(buildWav(16000, 1, 16000), "wav");
        DecodedAudio fast = McphoneAudioApi.timeStretch(wav, 1.5f);
        check(fast.durationMs() > 550L && fast.durationMs() < 780L,
                "1.5x OLA timeStretch duration ~667ms: " + fast.durationMs());

        byte[] src = new byte[]{(byte) 0xE8, 0x03, (byte) 0x18, (byte) 0xFC};
        byte[] dst = new byte[4];
        McphoneAudioApi.scalePcm16Le(src, 0, 4, dst, 0.5f);
        short s0 = (short) ((dst[1] << 8) | (dst[0] & 0xFF));
        short s1 = (short) ((dst[3] << 8) | (dst[2] & 0xFF));
        eq((int) s0, 500, "PCM scale positive");
        eq((int) s1, -500, "PCM scale negative");
    }

    private static void testAudioFocus() {
        AudioFocusManager focus = McphoneAudioApi.focus();
        focus.clearForTest();
        boolean[] lostA = {false};
        boolean[] lostB = {false};

        focus.requestFocus("reader:audiobook", () -> lostA[0] = true);
        eq(focus.activeOwner(), "reader:audiobook", "Focus assigned to audiobook");
        check(!lostA[0], "Initial focus does not fire lost");

        focus.requestFocus("music:player", () -> lostB[0] = true);
        eq(focus.activeOwner(), "music:player", "Focus transferred to music");
        check(lostA[0], "Previous owner notified on focus loss");
        check(!lostB[0], "New owner not lost");

        focus.abandonFocus("reader:audiobook");
        eq(focus.activeOwner(), "music:player", "Abandon by non-owner ignored");
        focus.abandonFocus("music:player");
        eq(focus.activeOwner(), "", "Abandon by active owner clears focus");
    }

    private static void testCustomCodecRegistration() throws Exception {
        McphoneAudioApi.registerCodec(new AudioCodec() {
            @Override public String id() { return "test:custom"; }
            @Override public AudioFormatId format() { return AudioFormatId.PCM; }
            @Override public int priority() { return 100; }
            @Override public boolean supports(byte[] data, String hint) { return "custom_magic".equals(hint); }
            @Override public DecodedAudio decode(byte[] data, String hint) {
                return McphoneAudioApi.decodePcm16Le(new byte[32], 16000, 1);
            }
        });
        DecodedAudio d = McphoneAudioApi.decode(new byte[]{1, 2}, "custom_magic");
        eq(d.pcm16Le().length, 32, "Custom AudioCodec SPI invoked");
    }

    // ============================================================
    //  测试用标准比特流构造器（零外部夹具文件）
    // ============================================================

    private static byte[] buildWav(int sampleRate, int channels, int frames) {
        int dataSize = frames * channels * 2;
        byte[] wav = new byte[44 + dataSize];
        ByteBuffer bb = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        bb.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        bb.putInt(36 + dataSize);
        bb.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        bb.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        bb.putInt(16);
        bb.putShort((short) 1);
        bb.putShort((short) channels);
        bb.putInt(sampleRate);
        bb.putInt(sampleRate * channels * 2);
        bb.putShort((short) (channels * 2));
        bb.putShort((short) 16);
        bb.put("data".getBytes(StandardCharsets.US_ASCII));
        bb.putInt(dataSize);
        for (int i = 0; i < frames; i++) {
            short v = (short) Math.round(Math.sin(2.0 * Math.PI * 440.0 * i / sampleRate) * 8000.0);
            for (int c = 0; c < channels; c++) bb.putShort(v);
        }
        return wav;
    }

    private static byte[] buildMinimalVerbatimFlac(int sampleRate, short[] samples,
                                                   String title, String artist, String album) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("fLaC".getBytes(StandardCharsets.US_ASCII));

        // Block 0: STREAMINFO (not last, type=0, len=34)
        out.write(0x00);
        out.write(0); out.write(0); out.write(34);
        ByteBuffer si = ByteBuffer.allocate(34).order(ByteOrder.BIG_ENDIAN);
        si.putShort((short) samples.length); // min block size
        si.putShort((short) samples.length); // max block size
        si.put((byte) 0).put((byte) 0).put((byte) 0); // min frame size
        si.put((byte) 0).put((byte) 0).put((byte) 0); // max frame size
        long packed = ((long) sampleRate << 44)
                | (0L << 41)       // 1 channel (0+1)
                | (15L << 36)      // 16 bps (15+1)
                | (samples.length & 0xFFFFFFFFFL);
        si.putLong(packed);
        si.put(new byte[16]); // MD5
        out.write(si.array());

        // Block 1: VORBIS_COMMENT (last=1, type=4)
        byte[] vc = buildVorbisCommentPayload(List.of("TITLE=" + title, "ARTIST=" + artist, "ALBUM=" + album));
        out.write(0x84);
        out.write((vc.length >> 16) & 0xFF);
        out.write((vc.length >> 8) & 0xFF);
        out.write(vc.length & 0xFF);
        out.write(vc);

        // Single FLAC frame: sync=0xFFF8 (fixed block), blockSizeCode=1 (192), sampleRateCode=9 (44100),
        // channel=0 (mono), sampleSize=4 (16-bit), frameNumber=0, crc8=0
        out.write(0xFF);
        out.write(0xF8);
        out.write((1 << 4) | 9); // block=192, rate=44100
        out.write((0 << 4) | (4 << 1)); // mono, 16-bit
        out.write(0x00); // UTF-8 frame 0
        out.write(0x00); // header CRC-8
        // Subframe header: 0 (pad) + 000001 (VERBATIM) + 0 (no wasted) = 0x02
        out.write(0x02);
        for (short s : samples) {
            out.write((s >> 8) & 0xFF);
            out.write(s & 0xFF);
        }
        // Frame CRC-16
        out.write(0x00);
        out.write(0x00);
        return out.toByteArray();
    }

    private static byte[] buildVorbisCommentPayload(List<String> comments) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] vendor = "mcphone-audio-test".getBytes(StandardCharsets.UTF_8);
        writeLe32(out, vendor.length);
        out.write(vendor);
        writeLe32(out, comments.size());
        for (String c : comments) {
            byte[] b = c.getBytes(StandardCharsets.UTF_8);
            writeLe32(out, b.length);
            out.write(b);
        }
        return out.toByteArray();
    }

    private static byte[] buildOggOpus(int channels, int preSkip, String title, String artist,
                                       List<byte[]> audioPackets) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // Page 0: OpusHead
        byte[] head = new byte[19];
        System.arraycopy("OpusHead".getBytes(StandardCharsets.US_ASCII), 0, head, 0, 8);
        head[8] = 1; // version
        head[9] = (byte) channels;
        head[10] = (byte) (preSkip & 0xFF);
        head[11] = (byte) ((preSkip >> 8) & 0xFF);
        head[12] = (byte) (48000 & 0xFF);
        head[13] = (byte) ((48000 >> 8) & 0xFF);
        writeOggPage(out, 0x02, 0, 1, 0, List.of(head));

        // Page 1: OpusTags
        ByteArrayOutputStream tags = new ByteArrayOutputStream();
        tags.write("OpusTags".getBytes(StandardCharsets.US_ASCII));
        tags.write(buildVorbisCommentPayload(List.of("TITLE=" + title, "ARTIST=" + artist)));
        writeOggPage(out, 0x00, 0, 1, 1, List.of(tags.toByteArray()));

        // Page 2: Audio packets
        writeOggPage(out, 0x04, 1920, 1, 2, audioPackets);
        return out.toByteArray();
    }

    private static void writeOggPage(ByteArrayOutputStream out, int headerType, long granule,
                                     int serial, int seq, List<byte[]> packets) throws Exception {
        ByteArrayOutputStream segs = new ByteArrayOutputStream();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (byte[] p : packets) {
            int rem = p.length;
            while (rem >= 255) {
                segs.write(255);
                rem -= 255;
            }
            segs.write(rem);
            body.write(p);
        }
        byte[] segBytes = segs.toByteArray();
        out.write("OggS".getBytes(StandardCharsets.US_ASCII));
        out.write(0); // version
        out.write(headerType);
        for (int i = 0; i < 8; i++) out.write((int) ((granule >>> (i * 8)) & 0xFF));
        writeLe32(out, serial);
        writeLe32(out, seq);
        writeLe32(out, 0); // CRC placeholder
        out.write(segBytes.length);
        out.write(segBytes);
        out.write(body.toByteArray());
    }

    private static byte[] buildId3v2Tag(String title, String artist, String album, byte[] cover) {
        ByteArrayOutputStream frames = new ByteArrayOutputStream();
        writeId3TextFrame(frames, "TIT2", title);
        writeId3TextFrame(frames, "TPE1", artist);
        writeId3TextFrame(frames, "TALB", album);
        // APIC
        ByteArrayOutputStream apic = new ByteArrayOutputStream();
        apic.write(0); // latin1
        apic.writeBytes("image/png".getBytes(StandardCharsets.ISO_8859_1));
        apic.write(0);
        apic.write(3); // front cover
        apic.write(0); // empty desc
        apic.writeBytes(cover);
        byte[] apicBytes = apic.toByteArray();
        frames.writeBytes("APIC".getBytes(StandardCharsets.US_ASCII));
        frames.write((apicBytes.length >> 24) & 0xFF);
        frames.write((apicBytes.length >> 16) & 0xFF);
        frames.write((apicBytes.length >> 8) & 0xFF);
        frames.write(apicBytes.length & 0xFF);
        frames.write(0); frames.write(0);
        frames.writeBytes(apicBytes);

        byte[] body = frames.toByteArray();
        int sz = body.length;
        ByteArrayOutputStream tag = new ByteArrayOutputStream();
        tag.writeBytes("ID3".getBytes(StandardCharsets.US_ASCII));
        tag.write(3); tag.write(0); tag.write(0);
        tag.write((sz >> 21) & 0x7F);
        tag.write((sz >> 14) & 0x7F);
        tag.write((sz >> 7) & 0x7F);
        tag.write(sz & 0x7F);
        tag.writeBytes(body);
        return tag.toByteArray();
    }

    private static void writeId3TextFrame(ByteArrayOutputStream out, String id, String text) {
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        int len = 1 + utf8.length;
        out.writeBytes(id.getBytes(StandardCharsets.US_ASCII));
        out.write((len >> 24) & 0xFF);
        out.write((len >> 16) & 0xFF);
        out.write((len >> 8) & 0xFF);
        out.write(len & 0xFF);
        out.write(0); out.write(0);
        out.write(3); // UTF-8
        out.writeBytes(utf8);
    }

    private static void writeLe32(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 24) & 0xFF);
    }
}
