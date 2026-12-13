package com.mcphone.media.image;

import com.mcphone.media.bridge.Lib325SoftBridge;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageInputStream;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;

/**
 * 复合图片解码与归一化引擎：
 * <ol>
 *   <li>第一层（纯 Java 零开销）：JDK {@code ImageIO}（PNG/JPG/GIF/BMP/TIFF）+ 防解压炸弹校验；</li>
 *   <li>第二层（自定义 SPI）：通过 {@link ImageCodec} 或 {@link ServiceLoader} 注册的第三方纯 Java 解码器；</li>
 *   <li>第三层（系统原生兜底）：软接 {@code lib325} 解码 HEIC/HEIF、WebP、AVIF、JXL、ICO、RAW 等格式；</li>
 *   <li>附加：纯 Java 多帧 GIF 动画完整帧合成器（处理画布偏移、帧延迟与 disposal 模式）。</li>
 * </ol>
 */
public final class MediaImageEngine {

    private static final int MAX_DECODE_DIMENSION = 8192;
    private static final long MAX_DECODE_PIXELS = 32_000_000L;
    private static final int MAX_GIF_FRAMES = 600;

    private static final Map<String, ImageCodec> CODECS = new LinkedHashMap<>();
    private static boolean initialized;

    private MediaImageEngine() {}

    public static synchronized void ensureInitialized() {
        if (initialized) return;
        initialized = true;
        try {
            ServiceLoader<ImageCodec> loader = ServiceLoader.load(ImageCodec.class, ImageCodec.class.getClassLoader());
            for (ImageCodec extra : loader) {
                if (extra != null && extra.id() != null && !extra.id().isBlank()) {
                    CODECS.put(extra.id().trim().toLowerCase(Locale.ROOT), extra);
                }
            }
        } catch (Throwable ignored) {}
    }

    public static synchronized void registerCodec(ImageCodec codec) {
        if (codec == null || codec.id() == null || codec.id().isBlank()) {
            throw new IllegalArgumentException("ImageCodec and its id must not be blank");
        }
        ensureInitialized();
        CODECS.put(codec.id().trim().toLowerCase(Locale.ROOT), codec);
    }

    public static synchronized List<ImageCodec> customCodecs() {
        ensureInitialized();
        List<ImageCodec> list = new ArrayList<>(CODECS.values());
        list.sort(Comparator.comparingInt(ImageCodec::priority).reversed());
        return List.copyOf(list);
    }

    /** 依据文件头魔数嗅探图片格式。 */
    public static ImageFormatId detectFormat(byte[] b) {
        if (b == null || b.length < 4) return ImageFormatId.UNKNOWN;
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
                && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A) {
            return ImageFormatId.PNG;
        }
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return ImageFormatId.JPEG;
        }
        if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8'
                && (b[4] == '7' || b[4] == '9') && b[5] == 'a') {
            return ImageFormatId.GIF;
        }
        if (b[0] == 'B' && b[1] == 'M') return ImageFormatId.BMP;
        if ((b[0] == 'I' && b[1] == 'I' && b[2] == 42 && b[3] == 0)
                || (b[0] == 'M' && b[1] == 'M' && b[2] == 0 && b[3] == 42)) {
            return ImageFormatId.TIFF;
        }
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return ImageFormatId.WEBP;
        }
        if (b.length >= 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') {
            String brand = new String(b, 8, 4, StandardCharsets.US_ASCII).toLowerCase(Locale.ROOT);
            if (brand.startsWith("avi")) return ImageFormatId.AVIF;
            if (brand.startsWith("hei") || brand.startsWith("hev") || brand.equals("mif1") || brand.equals("msf1")) {
                return ImageFormatId.HEIC;
            }
        }
        if (((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0x0A)
                || (b.length >= 12 && b[0] == 0 && b[1] == 0 && b[2] == 0 && b[3] == 0x0C
                && b[4] == 'J' && b[5] == 'X' && b[6] == 'L' && b[7] == ' ')) {
            return ImageFormatId.JXL;
        }
        if (b[0] == 0 && b[1] == 0 && (b[2] == 1 || b[2] == 2) && b[3] == 0) {
            return ImageFormatId.ICO;
        }
        return ImageFormatId.UNKNOWN;
    }

    /** 复合解码任意图片为 {@link BufferedImage}（纯 Java → 自定义 SPI → lib325 系统原生）。 */
    public static BufferedImage decodeToBufferedImage(byte[] rawBytes, String formatHint, int maxHintDim) {
        if (rawBytes == null || rawBytes.length == 0) return null;
        BufferedImage direct = decodeWithImageIo(rawBytes);
        if (direct != null) return direct;

        for (ImageCodec codec : customCodecs()) {
            if (codec.supports(rawBytes, formatHint)) {
                try {
                    BufferedImage img = codec.decode(rawBytes, formatHint, maxHintDim);
                    if (img != null && img.getWidth() > 0 && img.getHeight() > 0) return img;
                } catch (Throwable ignored) {}
            }
        }

        byte[] nativePng = Lib325SoftBridge.decodeImageToPng(rawBytes, maxHintDim);
        if (nativePng != null && nativePng.length > 8) {
            return decodeWithImageIo(nativePng);
        }
        return null;
    }

    /** 解码任意图片为统一 RGBA8888 {@link DecodedImage}（可选按比例缩小至 maxDim）。 */
    public static DecodedImage decode(byte[] rawBytes, String formatHint, int maxDim) {
        if (rawBytes == null || rawBytes.length == 0) return null;
        ImageFormatId fmt = detectFormat(rawBytes);
        int hint = maxDim > 0 ? Math.max(256, maxDim * 2) : 0;
        BufferedImage src = decodeToBufferedImage(rawBytes, formatHint, hint);
        if (src == null) return null;

        BufferedImage out = src;
        if (maxDim > 0 && (src.getWidth() > maxDim || src.getHeight() > maxDim)) {
            double scale = Math.min((double) maxDim / src.getWidth(), (double) maxDim / src.getHeight());
            int tw = Math.max(1, (int) Math.round(src.getWidth() * scale));
            int th = Math.max(1, (int) Math.round(src.getHeight() * scale));
            out = scaleProgressiveArgb(src, tw, th);
        } else if (src.getType() != BufferedImage.TYPE_INT_ARGB) {
            out = drawArgb(src, src.getWidth(), src.getHeight());
        }
        byte[] rgba = toRgbaBytes(out);
        byte[] png = encodePng(out);
        return new DecodedImage(out.getWidth(), out.getHeight(), rgba, png, fmt);
    }

    /**
     * 解码并归一化为标准 32-bit ARGB PNG：
     * <ul>
     *   <li>{@code centerCrop == true}：按 {@code maxW : maxH} 居中裁切并高质量缩放至不超过 {@code maxW × maxH}（适合 3:4 书封 / 1:1 专辑图）；</li>
     *   <li>{@code centerCrop == false}：保持原始宽高比，仅在超限时等比缩小（适合壁纸 / 详情原图）。</li>
     * </ul>
     */
    public static byte[] decodeToPng(byte[] rawBytes, int maxW, int maxH, boolean centerCrop) {
        if (rawBytes == null || rawBytes.length == 0) return null;
        int hint = (maxW > 0 && maxH > 0) ? Math.max(256, Math.max(maxW, maxH) * 2) : 0;
        BufferedImage src = decodeToBufferedImage(rawBytes, null, hint);
        if (src == null) return null;

        int sw = src.getWidth();
        int sh = src.getHeight();
        if (sw <= 0 || sh <= 0) return null;

        try {
            BufferedImage work = src;
            int outW = sw;
            int outH = sh;

            if (maxW > 0 && maxH > 0) {
                if (centerCrop) {
                    double targetRatio = (double) maxW / (double) maxH;
                    double srcRatio = (double) sw / (double) sh;
                    int cropX, cropY, cropW, cropH;
                    if (srcRatio > targetRatio) {
                        cropH = sh;
                        cropW = Math.max(1, Math.min(sw, (int) Math.round(sh * targetRatio)));
                        cropX = Math.max(0, (sw - cropW) / 2);
                        cropY = 0;
                    } else {
                        cropW = sw;
                        cropH = Math.max(1, Math.min(sh, (int) Math.round(sw / targetRatio)));
                        cropX = 0;
                        cropY = Math.max(0, (sh - cropH) / 2);
                    }
                    work = (cropX == 0 && cropY == 0 && cropW == sw && cropH == sh)
                            ? src : src.getSubimage(cropX, cropY, cropW, cropH);
                    if (cropW >= maxW || cropH >= maxH) {
                        outW = maxW;
                        outH = maxH;
                    } else {
                        outW = cropW;
                        outH = cropH;
                    }
                } else if (sw > maxW || sh > maxH) {
                    double scale = Math.min((double) maxW / sw, (double) maxH / sh);
                    outW = Math.max(1, (int) Math.round(sw * scale));
                    outH = Math.max(1, (int) Math.round(sh * scale));
                }
            }
            BufferedImage scaled = scaleProgressiveArgb(work, outW, outH);
            return encodePng(scaled);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 纯 Java 多帧 GIF 动图解码与画布合成器（处理每帧偏移、延迟与 disposal 模式）。
     */
    public static AnimatedImage decodeAnimatedGif(byte[] rawBytes) {
        if (detectFormat(rawBytes) != ImageFormatId.GIF) return null;
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(rawBytes))) {
            if (iis == null) return null;
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("gif");
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, false);
                int count = Math.min(reader.getNumImages(true), MAX_GIF_FRAMES);
                if (count <= 0) return null;

                int canvasW = 0;
                int canvasH = 0;
                IIOMetadata streamMeta = reader.getStreamMetadata();
                if (streamMeta != null) {
                    Node root = streamMeta.getAsTree(streamMeta.getNativeMetadataFormatName());
                    Node lsd = findChild(root, "LogicalScreenDescriptor");
                    if (lsd != null) {
                        canvasW = attrInt(lsd, "logicalScreenWidth", 0);
                        canvasH = attrInt(lsd, "logicalScreenHeight", 0);
                    }
                }
                if (canvasW <= 0 || canvasH <= 0) {
                    canvasW = reader.getWidth(0);
                    canvasH = reader.getHeight(0);
                }
                if (canvasW <= 0 || canvasH <= 0 || canvasW > 2048 || canvasH > 2048) return null;

                BufferedImage canvas = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_ARGB);
                BufferedImage backup = null;
                List<AnimatedImage.Frame> frames = new ArrayList<>(count);

                for (int i = 0; i < count; i++) {
                    BufferedImage rawFrame = reader.read(i);
                    int x = 0, y = 0, delayMs = 100;
                    String disposal = "none";
                    IIOMetadata frameMeta = reader.getImageMetadata(i);
                    if (frameMeta != null) {
                        Node root = frameMeta.getAsTree(frameMeta.getNativeMetadataFormatName());
                        Node desc = findChild(root, "ImageDescriptor");
                        if (desc != null) {
                            x = attrInt(desc, "imageLeftPosition", 0);
                            y = attrInt(desc, "imageTopPosition", 0);
                        }
                        Node gce = findChild(root, "GraphicControlExtension");
                        if (gce != null) {
                            int d = attrInt(gce, "delayTime", 10);
                            delayMs = d <= 1 ? 100 : d * 10;
                            String disp = attrStr(gce, "disposalMethod", "none");
                            if (disp != null) disposal = disp;
                        }
                    }

                    if ("restoreToPrevious".equals(disposal)) {
                        backup = copyImage(canvas);
                    }
                    Graphics2D g = canvas.createGraphics();
                    g.drawImage(rawFrame, x, y, null);
                    g.dispose();

                    frames.add(new AnimatedImage.Frame(canvasW, canvasH, toRgbaBytes(canvas), delayMs));

                    if ("restoreToBackgroundColor".equals(disposal)) {
                        Graphics2D cg = canvas.createGraphics();
                        cg.setComposite(AlphaComposite.Clear);
                        cg.setColor(new Color(0, 0, 0, 0));
                        cg.fillRect(x, y, rawFrame.getWidth(), rawFrame.getHeight());
                        cg.dispose();
                    } else if ("restoreToPrevious".equals(disposal) && backup != null) {
                        canvas = backup;
                        backup = null;
                    }
                }
                return new AnimatedImage(canvasW, canvasH, frames, 0);
            } finally {
                reader.dispose();
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static byte[] toRgbaBytes(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
        byte[] rgba = new byte[w * h * 4];
        for (int i = 0, p = 0; i < argb.length; i++, p += 4) {
            int c = argb[i];
            rgba[p] = (byte) ((c >>> 16) & 0xFF);
            rgba[p + 1] = (byte) ((c >>> 8) & 0xFF);
            rgba[p + 2] = (byte) (c & 0xFF);
            rgba[p + 3] = (byte) ((c >>> 24) & 0xFF);
        }
        return rgba;
    }

    public static byte[] encodePng(BufferedImage img) {
        if (img == null) return null;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(1024, img.getWidth() * img.getHeight() / 2));
            if (!ImageIO.write(img, "png", baos)) return null;
            byte[] bytes = baos.toByteArray();
            return bytes.length > 0 ? bytes : null;
        } catch (IOException ignored) {
            return null;
        }
    }

    private static BufferedImage decodeWithImageIo(byte[] rawBytes) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(rawBytes))) {
            if (iis == null) return null;
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                if (w <= 0 || h <= 0 || w > MAX_DECODE_DIMENSION || h > MAX_DECODE_DIMENSION
                        || (long) w * (long) h > MAX_DECODE_PIXELS) {
                    return null;
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static BufferedImage scaleProgressiveArgb(BufferedImage src, int targetW, int targetH) {
        BufferedImage cur = src;
        int cw = src.getWidth();
        int ch = src.getHeight();
        while (cw / 2 >= targetW && ch / 2 >= targetH) {
            cw = Math.max(targetW, cw / 2);
            ch = Math.max(targetH, ch / 2);
            cur = drawArgb(cur, cw, ch);
        }
        if (cur.getWidth() != targetW || cur.getHeight() != targetH
                || cur.getType() != BufferedImage.TYPE_INT_ARGB) {
            cur = drawArgb(cur, targetW, targetH);
        }
        return cur;
    }

    private static BufferedImage drawArgb(BufferedImage src, int w, int h) {
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = dst.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(src, 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        return dst;
    }

    private static BufferedImage copyImage(BufferedImage src) {
        BufferedImage dst = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = dst.createGraphics();
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return dst;
    }

    private static Node findChild(Node root, String name) {
        if (root == null) return null;
        NodeList children = root.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (name.equals(n.getNodeName())) return n;
        }
        return null;
    }

    private static int attrInt(Node node, String attr, int def) {
        String v = attrStr(node, attr, null);
        if (v == null) return def;
        try { return Integer.parseInt(v); } catch (NumberFormatException e) { return def; }
    }

    private static String attrStr(Node node, String attr, String def) {
        NamedNodeMap attrs = node.getAttributes();
        if (attrs == null) return def;
        Node item = attrs.getNamedItem(attr);
        return item != null ? item.getNodeValue() : def;
    }
}
