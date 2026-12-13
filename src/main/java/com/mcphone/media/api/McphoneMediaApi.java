package com.mcphone.media.api;

import com.mcphone.audio.api.AudioCodec;
import com.mcphone.audio.api.AudioFocusManager;
import com.mcphone.audio.api.AudioFormatId;
import com.mcphone.audio.api.AudioMetadata;
import com.mcphone.audio.api.AudioPlayer;
import com.mcphone.audio.api.DecodedAudio;
import com.mcphone.audio.api.McphoneAudioApi;
import com.mcphone.media.bridge.Lib325SoftBridge;
import com.mcphone.media.image.AnimatedImage;
import com.mcphone.media.image.DecodedImage;
import com.mcphone.media.image.ImageCodec;
import com.mcphone.media.image.ImageFormatId;
import com.mcphone.media.image.MediaImageEngine;
import com.mcphone.media.lyrics.LyricDocument;
import com.mcphone.media.lyrics.LyricsParser;
import com.mcphone.media.video.MediaVideoEngine;
import com.mcphone.media.video.VideoCodec;
import com.mcphone.media.video.VideoFrame;
import com.mcphone.media.video.VideoInfo;
import com.mcphone.media.video.VideoPlayer;

import java.io.IOException;
import java.nio.file.Path;

/**
 * {@code mcphone-media} 复合多媒体统一入口（纯 Java + 宽松协议 + 自动软接 {@code lib325} 系统原生桥）：
 * <ul>
 *   <li><b>音频</b>：纯 Java 全格式（WAV/PCM/FLAC/Ogg Opus/OGG Vorbis/M4A-AAC/MP3）+ 软接 {@code lib325}
 *       系统原生解码（MPEG-2 MP3/ALAC/WMA/AAC-HE/视频音轨）+ 变速不变调 + 全局音频焦点；</li>
 *   <li><b>图片</b>：纯 Java（PNG/JPG/GIF/BMP/TIFF + 多帧 GIF 动图合成）+ 软接 {@code lib325}
 *       系统原生解码（HEIC/HEIF/WebP/AVIF/JXL/ICO/RAW）；</li>
 *   <li><b>视频</b>：纯 Java（GIF 动图 + ISO BMFF/MP4 头探测）+ 软接 {@code lib325}
 *       系统原生探测/抽帧/音轨提取/实时 RGBA 帧流 + {@link VideoPlayer} 音画同步播放器；</li>
 *   <li><b>歌词</b>：标准 LRC、双语翻译、增强逐字 ELRC 解析与 O(log N) 时间轴定位。</li>
 * </ul>
 */
public final class McphoneMediaApi {

    public static final String MOD_ID = "mcphonemedia";
    public static final int API_VERSION = 1;

    private McphoneMediaApi() {}

    public static void ensureInitialized() {
        McphoneAudioApi.ensureInitialized();
        MediaImageEngine.ensureInitialized();
        MediaVideoEngine.ensureInitialized();
    }

    // ===== 能力探测 =====

    /** 返回是否检测到 {@code lib325} 系统原生桥（解锁 HEIC/WebP/AVIF/Media Foundation/FFmpeg 等）。 */
    public static boolean hasNativeBridge() {
        return Lib325SoftBridge.isAvailable();
    }

    /** 返回本机是否可通过 {@code lib325} 调用系统 {@code ffmpeg} 进行高速实时视频解码。 */
    public static boolean hasSystemFfmpeg() {
        return Lib325SoftBridge.hasSystemFfmpeg();
    }

    public static String capabilitiesSummary() {
        return "Audio[" + McphoneAudioApi.supportedFormatNames()
                + (hasNativeBridge() ? " + lib325-OS" : "") + "]"
                + " | Image[PNG/JPG/GIF/BMP/TIFF/AnimGIF"
                + (hasNativeBridge() ? " + HEIC/WebP/AVIF/JXL" : "") + "]"
                + " | Video[GIF/MP4-Probe"
                + (hasNativeBridge() ? (hasSystemFfmpeg() ? " + WinRT/FFmpeg-Stream" : " + OS-Native") : "") + "]"
                + " | Lyrics[LRC/ELRC/Bilingual]";
    }

    // ===== 1. 音频复合解码与播放 =====

    public static void registerAudioCodec(AudioCodec codec) {
        McphoneAudioApi.registerCodec(codec);
    }

    public static AudioFormatId detectAudioFormat(byte[] data, String formatHint) {
        return McphoneAudioApi.detectFormat(data, formatHint);
    }

    public static DecodedAudio decodeAudio(byte[] data, String formatHint) throws IOException {
        return McphoneAudioApi.decode(data, formatHint);
    }

    public static DecodedAudio decodeAudio(Path file) throws IOException {
        return McphoneAudioApi.decode(file);
    }

    public static DecodedAudio decodePcm16Le(byte[] pcm16Le, int sampleRate, int channels) {
        return McphoneAudioApi.decodePcm16Le(pcm16Le, sampleRate, channels);
    }

    public static AudioMetadata readAudioMetadata(byte[] data, String formatHint) {
        return McphoneAudioApi.readMetadata(data, formatHint);
    }

    public static AudioMetadata readAudioMetadata(Path file) throws IOException {
        return McphoneAudioApi.readMetadata(file);
    }

    public static DecodedAudio timeStretchAudio(DecodedAudio audio, float speed) {
        return McphoneAudioApi.timeStretch(audio, speed);
    }

    public static AudioPlayer createAudioPlayer() {
        return new AudioPlayer();
    }

    public static AudioFocusManager audioFocus() {
        return McphoneAudioApi.focus();
    }

    // ===== 2. 图片与动图复合解码 =====

    public static void registerImageCodec(ImageCodec codec) {
        MediaImageEngine.registerCodec(codec);
    }

    public static ImageFormatId detectImageFormat(byte[] rawBytes) {
        return MediaImageEngine.detectFormat(rawBytes);
    }

    /** 复合解码任意图片（PNG/JPG/GIF/BMP + lib325 HEIC/WebP/AVIF/JXL）为标准 RGBA8888。 */
    public static DecodedImage decodeImage(byte[] rawBytes, String formatHint, int maxDim) {
        return MediaImageEngine.decode(rawBytes, formatHint, maxDim);
    }

    public static DecodedImage decodeImage(byte[] rawBytes) {
        return MediaImageEngine.decode(rawBytes, null, 0);
    }

    /** 复合解码任意图片并归一化为 32-bit ARGB PNG（可选居中裁切为指定宽高比）。 */
    public static byte[] decodeImageToPng(byte[] rawBytes, int maxW, int maxH, boolean centerCrop) {
        return MediaImageEngine.decodeToPng(rawBytes, maxW, maxH, centerCrop);
    }

    public static byte[] decodeImageToPng(byte[] rawBytes) {
        return MediaImageEngine.decodeToPng(rawBytes, 0, 0, false);
    }

    /** 纯 Java 多帧 GIF 动图完整合成解码。 */
    public static AnimatedImage decodeAnimatedGif(byte[] rawBytes) {
        return MediaImageEngine.decodeAnimatedGif(rawBytes);
    }

    // ===== 3. 视频探测、抽帧、音轨提取与播放 =====

    public static void registerVideoCodec(VideoCodec codec) {
        MediaVideoEngine.registerCodec(codec);
    }

    public static VideoInfo probeVideo(Path file) {
        return MediaVideoEngine.probe(file);
    }

    public static VideoInfo probeVideo(byte[] rawBytes, String formatHint) {
        return MediaVideoEngine.probe(rawBytes, formatHint);
    }

    public static VideoFrame extractVideoFrame(Path file, long timeMs, int maxWidth) {
        return MediaVideoEngine.extractFrame(file, timeMs, maxWidth);
    }

    public static byte[] extractVideoFramePng(Path file, long timeMs, int maxWidth) {
        return MediaVideoEngine.extractFramePng(file, timeMs, maxWidth);
    }

    public static DecodedAudio extractVideoAudio(Path file) throws IOException {
        return MediaVideoEngine.extractAudioTrack(file);
    }

    public static VideoPlayer createVideoPlayer() {
        return new VideoPlayer();
    }

    // ===== 4. 同步歌词引擎 =====

    public static LyricDocument parseLyrics(String rawText) {
        return LyricsParser.parse(rawText);
    }

    public static LyricDocument parseLyricsWithTranslation(String mainLrc, String translationLrc) {
        return LyricsParser.parseWithTranslation(mainLrc, translationLrc);
    }
}
