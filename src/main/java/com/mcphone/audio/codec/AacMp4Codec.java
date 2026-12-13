package com.mcphone.audio.codec;

import com.mcphone.audio.api.AudioCodec;
import com.mcphone.audio.api.AudioFormatId;
import com.mcphone.audio.api.AudioMetadata;
import com.mcphone.audio.api.DecodedAudio;
import net.sourceforge.jaad.aac.Decoder;
import net.sourceforge.jaad.aac.SampleBuffer;
import net.sourceforge.jaad.adts.ADTSDemultiplexer;
import net.sourceforge.jaad.mp4.MP4Container;
import net.sourceforge.jaad.mp4.api.Artwork;
import net.sourceforge.jaad.mp4.api.AudioTrack;
import net.sourceforge.jaad.mp4.api.Frame;
import net.sourceforge.jaad.mp4.api.MetaData;
import net.sourceforge.jaad.mp4.api.Movie;
import net.sourceforge.jaad.mp4.api.Track;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * M4A / MP4 (AAC) 与原始 ADTS AAC 纯 Java 解码器（基于 Public Domain / MIT 兼容的 JAAD）：
 * 支持 MP4 容器解复用、AAC-LC/HE-AAC 解码、16-bit LE PCM 输出与 iTunes/MP4 元数据/封面解析。
 */
public final class AacMp4Codec implements AudioCodec {

    @Override
    public String id() {
        return "mcphone:aac_mp4";
    }

    @Override
    public AudioFormatId format() {
        return AudioFormatId.M4A_AAC;
    }

    @Override
    public boolean supports(byte[] data, String formatHint) {
        if (isMp4(data) || isAdtsAac(data)) return true;
        String h = formatHint == null ? "" : formatHint.toLowerCase(Locale.ROOT);
        return h.equals("m4a") || h.equals("aac") || h.equals("mp4")
                || h.endsWith(".m4a") || h.endsWith(".aac") || h.endsWith(".mp4")
                || h.contains("audio/mp4") || h.contains("audio/aac") || h.contains("audio/x-m4a");
    }

    @Override
    public AudioMetadata readMetadata(byte[] data, String formatHint) {
        if (!isMp4(data)) return AudioMetadata.EMPTY;
        try {
            MP4Container cont = new MP4Container(new ByteArrayInputStream(data));
            Movie movie = cont.getMovie();
            return extractMp4Metadata(movie);
        } catch (Throwable ignored) {
            return AudioMetadata.EMPTY;
        }
    }

    @Override
    public DecodedAudio decode(byte[] data, String formatHint) throws IOException {
        if (isMp4(data)) {
            return decodeMp4(data);
        }
        if (isAdtsAac(data)) {
            return decodeAdts(data);
        }
        // 按格式提示再尝试一次
        String h = formatHint == null ? "" : formatHint.toLowerCase(Locale.ROOT);
        if (h.contains("aac")) return decodeAdts(data);
        return decodeMp4(data);
    }

    private static DecodedAudio decodeMp4(byte[] data) throws IOException {
        MP4Container cont = new MP4Container(new ByteArrayInputStream(data));
        Movie movie = cont.getMovie();
        if (movie == null) throw new IOException("MP4/M4A 缺少 moov 轨道头");
        List<Track> tracks = movie.getTracks(AudioTrack.AudioCodec.AAC);
        if (tracks == null || tracks.isEmpty()) {
            throw new IOException("MP4/M4A 文件中未找到 AAC 音轨");
        }
        AudioTrack track = (AudioTrack) tracks.get(0);
        byte[] dsi = track.getDecoderSpecificInfo();
        if (dsi == null || dsi.length == 0) {
            throw new IOException("MP4/M4A 音轨缺少 AAC DecoderSpecificInfo");
        }
        Decoder decoder = new Decoder(dsi);
        SampleBuffer buf = new SampleBuffer();
        buf.setBigEndian(false);

        ByteArrayOutputStream pcmOut = new ByteArrayOutputStream(Math.max(16384, data.length * 4));
        int sampleRate = track.getSampleRate();
        int channels = track.getChannelCount();

        while (track.hasMoreFrames()) {
            Frame frame = track.readNextFrame();
            if (frame == null) break;
            byte[] frameData = frame.getData();
            if (frameData == null || frameData.length == 0) continue;
            decoder.decodeFrame(frameData, buf);
            byte[] pcm = buf.getData();
            if (pcm != null && pcm.length > 0) {
                pcmOut.write(pcm);
                if (buf.getSampleRate() > 0) sampleRate = buf.getSampleRate();
                if (buf.getChannels() > 0) channels = buf.getChannels();
            }
        }

        byte[] allPcm = pcmOut.toByteArray();
        if (allPcm.length == 0) {
            throw new IOException("MP4/M4A 未解码出有效 PCM 数据");
        }
        int rate = sampleRate > 0 ? sampleRate : 44100;
        int ch = channels > 0 ? channels : 2;
        long durMs = Math.round((allPcm.length / (double) (ch * 2)) * 1000.0 / rate);
        AudioMetadata meta = extractMp4Metadata(movie).withDurationMs(durMs);
        return new DecodedAudio(allPcm, rate, ch, AudioFormatId.M4A_AAC, meta);
    }

    private static DecodedAudio decodeAdts(byte[] data) throws IOException {
        ADTSDemultiplexer adts = new ADTSDemultiplexer(new ByteArrayInputStream(data));
        Decoder decoder = new Decoder(adts.getDecoderSpecificInfo());
        SampleBuffer buf = new SampleBuffer();
        buf.setBigEndian(false);

        ByteArrayOutputStream pcmOut = new ByteArrayOutputStream(Math.max(16384, data.length * 4));
        int sampleRate = adts.getSampleFrequency();
        int channels = adts.getChannelCount();

        while (true) {
            byte[] frameData;
            try {
                frameData = adts.readNextFrame();
            } catch (EOFException eof) {
                break;
            }
            if (frameData == null || frameData.length == 0) break;
            decoder.decodeFrame(frameData, buf);
            byte[] pcm = buf.getData();
            if (pcm != null && pcm.length > 0) {
                pcmOut.write(pcm);
                if (buf.getSampleRate() > 0) sampleRate = buf.getSampleRate();
                if (buf.getChannels() > 0) channels = buf.getChannels();
            }
        }

        byte[] allPcm = pcmOut.toByteArray();
        if (allPcm.length == 0) {
            throw new IOException("ADTS AAC 未解码出有效 PCM 数据");
        }
        int rate = sampleRate > 0 ? sampleRate : 44100;
        int ch = channels > 0 ? channels : 2;
        long durMs = Math.round((allPcm.length / (double) (ch * 2)) * 1000.0 / rate);
        return new DecodedAudio(allPcm, rate, ch, AudioFormatId.ADTS_AAC, AudioMetadata.EMPTY.withDurationMs(durMs));
    }

    private static AudioMetadata extractMp4Metadata(Movie movie) {
        if (movie == null) return AudioMetadata.EMPTY;
        long durMs = movie.getDuration() > 0 ? Math.round(movie.getDuration() * 1000.0) : 0L;
        if (!movie.containsMetaData()) {
            return AudioMetadata.EMPTY.withDurationMs(durMs);
        }
        MetaData md = movie.getMetaData();
        String title = safeStr(md.get(MetaData.Field.TITLE));
        String artist = safeStr(md.get(MetaData.Field.ARTIST));
        if (artist.isEmpty()) artist = safeStr(md.get(MetaData.Field.ALBUM_ARTIST));
        String album = safeStr(md.get(MetaData.Field.ALBUM));
        byte[] cover = new byte[0];
        String mime = "";
        List<Artwork> arts = md.get(MetaData.Field.COVER_ARTWORKS);
        if (arts != null && !arts.isEmpty()) {
            Artwork first = arts.get(0);
            if (first != null && first.getData() != null && first.getData().length > 0) {
                cover = first.getData();
                mime = first.getType() != null && first.getType().name().contains("PNG")
                        ? "image/png" : "image/jpeg";
            }
        }
        return new AudioMetadata(title, artist, album, durMs, cover, mime);
    }

    private static String safeStr(String s) {
        return s == null ? "" : s.trim();
    }

    public static boolean isMp4(byte[] data) {
        return data != null && data.length >= 12
                && data[4] == 'f' && data[5] == 't' && data[6] == 'y' && data[7] == 'p';
    }

    /** 检查原始 ADTS AAC 帧同步头（12 位 0xFFF + layer == 0）。 */
    public static boolean isAdtsAac(byte[] data) {
        if (data == null || data.length < 7) return false;
        return (data[0] & 0xFF) == 0xFF
                && (data[1] & 0xF6) == 0xF0; // 1111 0xx0 (sync=FFF, layer=00)
    }
}
