package com.mcphone.media;

import com.mcphone.audio.McphoneAudioSelfTest;
import com.mcphone.media.api.McphoneMediaApi;
import com.mcphone.media.image.AnimatedImage;
import com.mcphone.media.image.DecodedImage;
import com.mcphone.media.image.ImageCodec;
import com.mcphone.media.image.ImageFormatId;
import com.mcphone.media.lyrics.LyricDocument;
import com.mcphone.media.lyrics.LyricLine;
import com.mcphone.media.video.PureJavaMp4Prober;
import com.mcphone.media.video.VideoFrame;
import com.mcphone.media.video.VideoInfo;
import com.mcphone.media.video.VideoPlayer;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

public final class McphoneMediaSelfTest {

    private static int passed;

    public static void main(String[] args) throws Exception {
        // 1) 运行全部 41 项音频编解码/元数据/变速/焦点自测
        McphoneAudioSelfTest.main(args);

        // 2) 运行复合多媒体新增自测（图片/动图/视频/歌词/SPI）
        McphoneMediaApi.ensureInitialized();
        System.out.println("Capabilities: " + McphoneMediaApi.capabilitiesSummary());

        testImageEngineAndSpi();
        testAnimatedGifAndVideoPlayer();
        testPureJavaMp4Prober();
        testLyricsEngine();

        System.out.println("McphoneMediaSelfTest ALL PASSED (" + passed + " composite assertions + 41 audio assertions)");
    }

    private static void testImageEngineAndSpi() throws Exception {
        check(McphoneMediaApi.detectImageFormat(new byte[]{0, 0, 0, 24, 'f', 't', 'y', 'p', 'h', 'e', 'i', 'c'}) == ImageFormatId.HEIC,
                "应识别 HEIC 魔数");
        check(McphoneMediaApi.detectImageFormat(new byte[]{0, 0, 0, 24, 'f', 't', 'y', 'p', 'a', 'v', 'i', 'f'}) == ImageFormatId.AVIF,
                "应识别 AVIF 魔数");
        check(McphoneMediaApi.detectImageFormat(new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'}) == ImageFormatId.WEBP,
                "应识别 WebP 魔数");
        check(McphoneMediaApi.detectImageFormat(new byte[]{(byte) 0xFF, 0x0A, 0, 0}) == ImageFormatId.JXL,
                "应识别 JXL 魔数");

        // 构造 200x100 JPEG 测试居中裁切为 96x128 竖版封面与保持比例缩放
        BufferedImage img = new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(0xCC4422));
        g.fillRect(0, 0, 200, 100);
        g.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "jpg", baos);
        byte[] jpg = baos.toByteArray();

        check(McphoneMediaApi.detectImageFormat(jpg) == ImageFormatId.JPEG, "应识别 JPEG");
        byte[] cropped = McphoneMediaApi.decodeImageToPng(jpg, 96, 128, true);
        check(cropped != null, "居中裁切应输出 PNG");
        BufferedImage cImg = ImageIO.read(new ByteArrayInputStream(cropped));
        check(cImg != null && cImg.getWidth() == 75 && cImg.getHeight() == 100,
                "200x100 按 3:4 居中裁切不放大应为 75x100，实际 " + (cImg == null ? "null" : cImg.getWidth() + "x" + cImg.getHeight()));

        DecodedImage dec = McphoneMediaApi.decodeImage(jpg, "jpg", 100);
        check(dec != null && dec.isValid() && dec.width() == 100 && dec.height() == 50,
                "等比解码应为 100x50 RGBA");

        // 测试自定义 ImageCodec SPI
        McphoneMediaApi.registerImageCodec(new ImageCodec() {
            @Override public String id() { return "test-dummy-img"; }
            @Override public int priority() { return 50; }
            @Override public ImageFormatId format() { return ImageFormatId.UNKNOWN; }
            @Override public boolean supports(byte[] b, String hint) {
                return b != null && b.length >= 4 && b[0] == 'D' && b[1] == 'I' && b[2] == 'M' && b[3] == 'G';
            }
            @Override public BufferedImage decode(byte[] b, String hint, int maxHintDim) {
                return new BufferedImage(12, 16, BufferedImage.TYPE_INT_ARGB);
            }
        });
        DecodedImage spiImg = McphoneMediaApi.decodeImage("DIMG1234".getBytes(StandardCharsets.US_ASCII));
        check(spiImg != null && spiImg.width() == 12 && spiImg.height() == 16, "自定义 ImageCodec SPI 应生效");
    }

    private static void testAnimatedGifAndVideoPlayer() throws Exception {
        byte[] gif = buildTwoFrameGif();
        check(McphoneMediaApi.detectImageFormat(gif) == ImageFormatId.GIF, "应识别 GIF");

        AnimatedImage anim = McphoneMediaApi.decodeAnimatedGif(gif);
        check(anim != null && anim.isValid() && anim.frames().size() == 2,
                "多帧 GIF 应解码出 2 帧");
        check(anim.width() == 24 && anim.height() == 24 && anim.totalDurationMs() >= 160,
                "多帧 GIF 宽高与总时长正确");

        VideoInfo vInfo = McphoneMediaApi.probeVideo(gif, "anim.gif");
        check(vInfo.valid() && "GIF".equals(vInfo.videoCodec()) && vInfo.width() == 24 && vInfo.height() == 24,
                "GIF 应可直接作为视频探测");

        try (VideoPlayer vp = McphoneMediaApi.createVideoPlayer()) {
            VideoInfo played = vp.playAnimatedGif(gif);
            check(played.valid() && vp.isPlaying(), "VideoPlayer 应支持纯 Java 播放 GIF 动图");
            VideoFrame f = vp.latestFrame();
            check(f != null && f.isValid() && f.width() == 24 && f.height() == 24, "VideoPlayer 首帧有效");
            vp.pause();
            check(vp.isPaused(), "VideoPlayer 暂停状态正确");
            vp.resume();
            check(vp.isPlaying(), "VideoPlayer 恢复状态正确");
            vp.stop();
        }
    }

    private static void testPureJavaMp4Prober() {
        byte[] syntheticMp4 = buildSyntheticMp4Header(1280, 720, 1000, 15000, "avc1", "mp4a", "Demo Clip");
        VideoInfo info = PureJavaMp4Prober.probe(syntheticMp4);
        check(info.valid(), "纯 Java MP4 探测应识别合法 ISO BMFF");
        check(info.width() == 1280 && info.height() == 720, "MP4 宽高应为 1280x720，实际 " + info.width() + "x" + info.height());
        check(info.durationMs() == 15000L, "MP4 时长应为 15000ms，实际 " + info.durationMs());
        check("avc1".equals(info.videoCodec()) && "mp4a".equals(info.audioCodec()) && info.hasAudio(),
                "MP4 音视频编码识别正确: " + info.videoCodec() + "/" + info.audioCodec());
        check("Demo Clip".equals(info.title()), "MP4 内嵌标题识别正确: " + info.title());
    }

    private static void testLyricsEngine() {
        String lrc = """
                [ti:夜曲]
                [ar:周杰伦]
                [al:十一月的萧邦]
                [offset:0]
                [00:10.00]一群嗜血的蚂蚁
                [00:10.00]A swarm of bloodthirsty ants
                [00:15.50][01:15.50]<00:15.50>为你<00:16.50>弹奏<00:17.50>萧邦的夜曲
                """;
        LyricDocument doc = McphoneMediaApi.parseLyrics(lrc);
        check(doc.synced() && "夜曲".equals(doc.title()) && "周杰伦".equals(doc.artist()), "LRC 元数据解析正确");
        check(doc.lines().size() == 3, "多时间戳复唱 + 同时间戳双语合并后应为 3 行，实际 " + doc.lines().size());
        check(doc.lineAt(5000L) == null, "首句前应返回 null");

        LyricLine first = doc.lineAt(12000L);
        check(first != null && "一群嗜血的蚂蚁".equals(first.text())
                && "A swarm of bloodthirsty ants".equals(first.translation()),
                "同时间戳双语翻译应正确合并");

        LyricLine second = doc.lineAt(16800L);
        check(second != null && "为你弹奏萧邦的夜曲".equals(second.text()) && second.hasWords() && second.words().size() == 3,
                "增强逐字 ELRC 应拆出 3 个词片");

        LyricDocument merged = McphoneMediaApi.parseLyricsWithTranslation(
                "[00:05.00]Hello world\n[00:10.00]Good night",
                "[00:05.10]你好世界\n[00:10.00]晚安");
        check(merged.lines().size() == 2 && "你好世界".equals(merged.lines().get(0).translation())
                && "晚安".equals(merged.lines().get(1).translation()),
                "独立翻译 LRC 应按容差对齐合并");

        LyricDocument plain = McphoneMediaApi.parseLyrics("纯文本第一行\n纯文本第二行");
        check(!plain.synced() && plain.lines().size() == 2, "无时间戳文本应降级为静态歌词");
    }

    private static byte[] buildTwoFrameGif() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(baos)) {
            writer.setOutput(ios);
            writer.prepareWriteSequence(null);
            for (int f = 0; f < 2; f++) {
                BufferedImage img = new BufferedImage(24, 24, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = img.createGraphics();
                g.setColor(f == 0 ? Color.RED : Color.BLUE);
                g.fillRect(0, 0, 24, 24);
                g.dispose();

                ImageWriteParam param = writer.getDefaultWriteParam();
                IIOMetadata meta = writer.getDefaultImageMetadata(
                        ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_ARGB), param);
                String fmt = meta.getNativeMetadataFormatName();
                IIOMetadataNode root = (IIOMetadataNode) meta.getAsTree(fmt);
                IIOMetadataNode gce = new IIOMetadataNode("GraphicControlExtension");
                gce.setAttribute("disposalMethod", "none");
                gce.setAttribute("userInputFlag", "FALSE");
                gce.setAttribute("transparentColorFlag", "FALSE");
                gce.setAttribute("delayTime", "10");
                gce.setAttribute("transparentColorIndex", "0");
                root.appendChild(gce);
                meta.setFromTree(fmt, root);
                writer.writeToSequence(new IIOImage(img, null, meta), param);
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
        return baos.toByteArray();
    }

    private static byte[] buildSyntheticMp4Header(int w, int h, int timescale, int duration,
                                                  String vFourcc, String aFourcc, String title) {
        byte[] ftyp = box("ftyp", concat(ascii("isom"), u32(512), ascii("isommp42")));

        byte[] mvhdPayload = new byte[20];
        putU32(mvhdPayload, 12, timescale);
        putU32(mvhdPayload, 16, duration);
        byte[] mvhd = box("mvhd", mvhdPayload);

        byte[] tkhdPayload = new byte[84];
        putU32(tkhdPayload, 76, w << 16);
        putU32(tkhdPayload, 80, h << 16);
        byte[] vHdlr = box("hdlr", concat(new byte[8], ascii("vide"), new byte[12]));
        byte[] vStsd = box("stsd", concat(new byte[8], u32(16), ascii(vFourcc), new byte[8]));
        byte[] vTrak = box("trak", concat(box("tkhd", tkhdPayload), box("mdia", concat(vHdlr, box("minf", box("stbl", vStsd))))));

        byte[] aHdlr = box("hdlr", concat(new byte[8], ascii("soun"), new byte[12]));
        byte[] aStsd = box("stsd", concat(new byte[8], u32(16), ascii(aFourcc), new byte[8]));
        byte[] aTrak = box("trak", box("mdia", concat(aHdlr, box("minf", box("stbl", aStsd)))));

        byte[] dataAtom = box("data", concat(new byte[8], title.getBytes(StandardCharsets.UTF_8)));
        byte[] nam = box("\u00A9nam", dataAtom);
        byte[] udta = box("udta", box("meta", concat(new byte[4], box("ilst", nam))));

        byte[] moov = box("moov", concat(mvhd, vTrak, aTrak, udta));
        return concat(ftyp, moov);
    }

    private static byte[] box(String type, byte[] payload) {
        byte[] out = new byte[8 + payload.length];
        putU32(out, 0, out.length);
        byte[] tb = type.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(tb, 0, out, 4, 4);
        System.arraycopy(payload, 0, out, 8, payload.length);
        return out;
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] u32(int v) {
        byte[] b = new byte[4];
        putU32(b, 0, v);
        return b;
    }

    private static void putU32(byte[] b, int off, int v) {
        b[off] = (byte) ((v >>> 24) & 0xFF);
        b[off + 1] = (byte) ((v >>> 16) & 0xFF);
        b[off + 2] = (byte) ((v >>> 8) & 0xFF);
        b[off + 3] = (byte) (v & 0xFF);
    }

    private static byte[] concat(byte[]... arrays) {
        int total = 0;
        for (byte[] a : arrays) total += a.length;
        byte[] out = new byte[total];
        int p = 0;
        for (byte[] a : arrays) {
            System.arraycopy(a, 0, out, p, a.length);
            p += a.length;
        }
        return out;
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
        passed++;
    }
}
