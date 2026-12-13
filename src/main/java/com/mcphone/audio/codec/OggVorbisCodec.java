package com.mcphone.audio.codec;

import com.mcphone.audio.api.AudioCodec;
import com.mcphone.audio.api.AudioFormatId;
import com.mcphone.audio.api.AudioMetadata;
import com.mcphone.audio.api.DecodedAudio;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.List;
import java.util.Locale;

/**
 * OGG Vorbis 解码器：自动桥接 Minecraft 客户端自带的 LWJGL {@code STBVorbis}，零编译依赖与零额外体积。
 */
public final class OggVorbisCodec implements AudioCodec {

    @Override
    public String id() {
        return "mcphone:ogg_vorbis";
    }

    @Override
    public AudioFormatId format() {
        return AudioFormatId.OGG_VORBIS;
    }

    @Override
    public boolean supports(byte[] data, String formatHint) {
        if (OggContainer.isVorbisStream(data)) return true;
        if (OggContainer.isOpusStream(data)) return false;
        String h = formatHint == null ? "" : formatHint.toLowerCase(Locale.ROOT);
        return h.equals("ogg") || h.equals("vorbis") || h.endsWith(".ogg") || h.contains("vorbis");
    }

    @Override
    public AudioMetadata readMetadata(byte[] data, String formatHint) {
        try {
            List<byte[]> pkts = OggContainer.readPackets(data);
            if (pkts.size() >= 2) {
                byte[] commentPkt = pkts.get(1);
                if (commentPkt.length > 7 && commentPkt[0] == 3
                        && OggContainer.matchesAscii(commentPkt, 1, "vorbis")) {
                    return OggContainer.parseVorbisComments(commentPkt, 7);
                }
            }
        } catch (IOException ignored) {}
        return AudioMetadata.EMPTY;
    }

    @Override
    public DecodedAudio decode(byte[] data, String formatHint) throws IOException {
        try {
            Class<?> memUtilCls = Class.forName("org.lwjgl.system.MemoryUtil");
            Class<?> stbCls = Class.forName("org.lwjgl.stb.STBVorbis");
            Method memAlloc = memUtilCls.getMethod("memAlloc", int.class);
            Method memAllocInt = memUtilCls.getMethod("memAllocInt", int.class);
            Method memFreeBuf = memUtilCls.getMethod("memFree", java.nio.Buffer.class);
            Method decodeMem = stbCls.getMethod("stb_vorbis_decode_memory",
                    ByteBuffer.class, IntBuffer.class, IntBuffer.class);

            ByteBuffer nativeBuf = (ByteBuffer) memAlloc.invoke(null, data.length);
            IntBuffer channelsBuf = (IntBuffer) memAllocInt.invoke(null, 1);
            IntBuffer rateBuf = (IntBuffer) memAllocInt.invoke(null, 1);
            ShortBuffer pcmShorts = null;
            try {
                nativeBuf.put(data).flip();
                pcmShorts = (ShortBuffer) decodeMem.invoke(null, nativeBuf, channelsBuf, rateBuf);
                if (pcmShorts == null) {
                    throw new IOException("OGG Vorbis 解码失败");
                }
                int channels = Math.max(1, channelsBuf.get(0));
                int rate = Math.max(8000, rateBuf.get(0));
                int count = pcmShorts.remaining();
                byte[] bytes = new byte[count * 2];
                ByteBuffer bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
                for (int i = 0; i < count; i++) {
                    bb.putShort(pcmShorts.get(i));
                }
                long durMs = Math.round((bytes.length / (double) (channels * 2)) * 1000.0 / rate);
                AudioMetadata meta = readMetadata(data, formatHint).withDurationMs(durMs);
                return new DecodedAudio(bytes, rate, channels, AudioFormatId.OGG_VORBIS, meta);
            } finally {
                if (pcmShorts != null) {
                    try { Class.forName("org.lwjgl.system.libc.LibCStdlib").getMethod("free", java.nio.Buffer.class).invoke(null, pcmShorts); }
                    catch (Throwable ignored) { try { memFreeBuf.invoke(null, pcmShorts); } catch (Throwable ignored2) {} }
                }
                try { memFreeBuf.invoke(null, nativeBuf); } catch (Throwable ignored) {}
                try { memFreeBuf.invoke(null, channelsBuf); } catch (Throwable ignored) {}
                try { memFreeBuf.invoke(null, rateBuf); } catch (Throwable ignored) {}
            }
        } catch (IOException e) {
            throw e;
        } catch (ClassNotFoundException e) {
            throw new IOException("当前运行环境缺少 LWJGL STBVorbis（OGG Vorbis 需在 Minecraft 客户端内运行）", e);
        } catch (Throwable t) {
            throw new IOException("OGG Vorbis 解码异常: " + t.getMessage(), t);
        }
    }
}
