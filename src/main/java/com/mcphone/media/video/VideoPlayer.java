package com.mcphone.media.video;

import com.mcphone.audio.api.AudioPlayer;
import com.mcphone.audio.api.DecodedAudio;
import com.mcphone.media.bridge.Lib325SoftBridge;
import com.mcphone.media.image.AnimatedImage;
import com.mcphone.media.image.ImageFormatId;
import com.mcphone.media.image.MediaImageEngine;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 独立、零 Minecraft GL 依赖的复合视频播放引擎（客户端 UI 每帧非阻塞调用 {@link #latestFrame()} 刷纹理即可）：
 * <ol>
 *   <li><b>纯 Java GIF 动图模式</b>：零外部工具，按真实帧延迟循环播放；</li>
 *   <li><b>高速流式模式（lib325 + ffmpeg）</b>：开启原始 RGBA32 帧管道并与 {@link AudioPlayer} 音画时钟同步，支持 24–60fps；</li>
 *   <li><b>系统原生步进模式（lib325 WinRT 无 ffmpeg）</b>：同步播放提取出的完整音轨，并在后台预取线程平滑抽取画面帧。</li>
 * </ol>
 */
public final class VideoPlayer implements AutoCloseable {

    private final AudioPlayer audioPlayer = new AudioPlayer();
    private final AtomicReference<VideoFrame> latestFrame = new AtomicReference<>();
    private final AtomicBoolean playing = new AtomicBoolean(false);
    private final AtomicBoolean paused = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean audioActive = new AtomicBoolean(false);

    private volatile VideoInfo info = VideoInfo.UNAVAILABLE;
    private volatile boolean looping = false;
    private volatile float volume = 1.0f;
    private volatile long basePosMs = 0L;
    private volatile long clockStartNano = 0L;
    private volatile Path currentFile;
    private volatile AnimatedImage currentGif;
    private volatile Thread workerThread;
    private volatile Thread audioThread;
    private volatile Process activePipe;

    public VideoPlayer() {}

    public VideoInfo info() {
        return info;
    }

    public VideoFrame latestFrame() {
        return latestFrame.get();
    }

    public boolean isPlaying() {
        return playing.get() && !paused.get();
    }

    public boolean isPaused() {
        return paused.get();
    }

    public void setLooping(boolean loop) {
        this.looping = loop;
    }

    public void setVolume(float vol) {
        this.volume = Math.max(0f, Math.min(1f, vol));
    }

    /** 返回当前播放时钟位置（毫秒）。 */
    public long positionMs() {
        if (audioActive.get()) {
            return audioPlayer.positionMs();
        }
        if (!playing.get()) return basePosMs;
        if (paused.get()) return basePosMs;
        long elapsed = (System.nanoTime() - clockStartNano) / 1_000_000L;
        long pos = basePosMs + Math.max(0L, elapsed);
        long dur = info.durationMs();
        if (dur > 0) {
            return looping ? (pos % dur) : Math.min(pos, dur);
        }
        return pos;
    }

    /** 打开并播放本地视频或 GIF 文件（{@code maxWidth} 控制解码目标最大宽度以节省显存）。 */
    public VideoInfo playFile(Path file, int maxWidth) throws IOException {
        if (closed.get()) throw new IOException("VideoPlayer 已关闭");
        if (file == null || !Files.isRegularFile(file)) {
            throw new IOException("视频文件不存在: " + file);
        }
        stop();

        byte[] header = new byte[16];
        try (InputStream in = Files.newInputStream(file)) {
            in.read(header);
        }
        if (MediaImageEngine.detectFormat(header) == ImageFormatId.GIF) {
            AnimatedImage gif = MediaImageEngine.decodeAnimatedGif(Files.readAllBytes(file));
            if (gif != null && gif.isValid()) {
                return startGifPlayback(gif);
            }
        }

        VideoInfo probed = MediaVideoEngine.probe(file);
        if (!probed.valid()) {
            throw new IOException("无法识别视频文件或缺少系统解码器（请确认已安装 lib325 0.4.0+）: " + file.getFileName());
        }
        this.info = probed;
        this.currentFile = file;
        this.currentGif = null;

        int targetW = computeTargetWidth(probed.width(), maxWidth);
        int targetH = Math.max(2, (int) Math.round(probed.height() * ((double) targetW / Math.max(1, probed.width()))) & ~1);
        double targetFps = probed.fps() > 0 ? Math.min(30.0, probed.fps()) : 24.0;

        // 优先预取首帧，保证 UI 第一帧立即可显示画面
        VideoFrame first = MediaVideoEngine.extractFrame(file, 0L, targetW);
        if (first != null) latestFrame.set(first);

        // 提取并播放音轨（若有）
        DecodedAudio track = null;
        if (probed.hasAudio()) {
            try {
                track = MediaVideoEngine.extractAudioTrack(file);
            } catch (IOException ignored) {}
        }

        playing.set(true);
        paused.set(false);
        basePosMs = 0L;
        clockStartNano = System.nanoTime();
        if (track != null) {
            final DecodedAudio audioToPlay = track;
            audioPlayer.reset();
            audioActive.set(true);
            Thread at = new Thread(() -> {
                try {
                    audioPlayer.playBlocking(audioToPlay, () -> (double) volume, () -> !playing.get());
                } catch (IOException ignored) {
                } finally {
                    audioActive.set(false);
                }
            }, "mcphone-media-video-audio");
            at.setDaemon(true);
            audioThread = at;
            at.start();
        }

        if (Lib325SoftBridge.hasSystemFfmpeg()) {
            startFfmpegStreamLoop(file.toAbsolutePath().toString(), targetW, targetH, targetFps);
        } else {
            startNativeStepLoop(file, targetW, probed.durationMs());
        }
        return probed;
    }

    /** 播放内存 GIF 动图（纯 Java，零依赖）。 */
    public VideoInfo playAnimatedGif(byte[] gifBytes) throws IOException {
        if (closed.get()) throw new IOException("VideoPlayer 已关闭");
        AnimatedImage gif = MediaImageEngine.decodeAnimatedGif(gifBytes);
        if (gif == null || !gif.isValid()) {
            throw new IOException("无效的 GIF 动图数据");
        }
        stop();
        return startGifPlayback(gif);
    }

    public void pause() {
        if (!playing.get() || paused.get()) return;
        basePosMs = positionMs();
        paused.set(true);
        audioPlayer.setPaused(true);
    }

    public void resume() {
        if (!playing.get() || !paused.get()) return;
        clockStartNano = System.nanoTime();
        paused.set(false);
        audioPlayer.setPaused(false);
    }

    public void stop() {
        playing.set(false);
        paused.set(false);
        audioActive.set(false);
        audioPlayer.cancel();
        Process p = activePipe;
        activePipe = null;
        if (p != null) p.destroyForcibly();
        Thread t = workerThread;
        workerThread = null;
        if (t != null) t.interrupt();
        Thread at = audioThread;
        audioThread = null;
        if (at != null) at.interrupt();
        basePosMs = 0L;
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            stop();
        }
    }

    private VideoInfo startGifPlayback(AnimatedImage gif) {
        long dur = gif.totalDurationMs();
        double fps = dur > 0 ? (gif.frames().size() * 1000.0 / dur) : 10.0;
        VideoInfo gifInfo = new VideoInfo(true, gif.width(), gif.height(), dur, fps,
                "gif", "GIF", "", false, "", null);
        this.info = gifInfo;
        this.currentGif = gif;
        this.currentFile = null;
        this.looping = true;
        AnimatedImage.Frame first = gif.frames().get(0);
        latestFrame.set(new VideoFrame(first.width(), first.height(), first.rgbaBytes(), 0L));

        playing.set(true);
        paused.set(false);
        basePosMs = 0L;
        clockStartNano = System.nanoTime();

        Thread t = new Thread(() -> {
            while (playing.get() && !Thread.currentThread().isInterrupted()) {
                if (paused.get()) {
                    sleepQuietly(30);
                    continue;
                }
                long pos = positionMs();
                AnimatedImage.Frame f = gif.frameAt(pos);
                if (f != null) {
                    latestFrame.set(new VideoFrame(f.width(), f.height(), f.rgbaBytes(), pos));
                }
                sleepQuietly(16);
            }
        }, "mcphone-media-gif");
        t.setDaemon(true);
        workerThread = t;
        t.start();
        return gifInfo;
    }

    private void startFfmpegStreamLoop(String source, int width, int height, double fps) {
        final int frameBytes = width * height * 4;
        final double frameMs = 1000.0 / Math.max(1.0, fps);
        Thread t = new Thread(() -> {
            Process p = Lib325SoftBridge.openVideoRgbaPipe(source, width, height, fps, 0L);
            if (p == null) {
                if (currentFile != null) startNativeStepLoop(currentFile, width, info.durationMs());
                return;
            }
            activePipe = p;
            try (InputStream in = p.getInputStream()) {
                long frameIndex = 0;
                while (playing.get() && !Thread.currentThread().isInterrupted()) {
                    while (paused.get() && playing.get()) {
                        sleepQuietly(25);
                    }
                    if (!playing.get()) break;
                    byte[] buf = new byte[frameBytes];
                    int read = 0;
                    while (read < frameBytes) {
                        int n = in.read(buf, read, frameBytes - read);
                        if (n < 0) break;
                        read += n;
                    }
                    if (read < frameBytes) break;

                    long ptsMs = Math.round(frameIndex * frameMs);
                    frameIndex++;
                    long clock = positionMs();
                    long leadMs = ptsMs - clock;
                    if (leadMs > 5) {
                        sleepQuietly(Math.min(leadMs, 200));
                    }
                    latestFrame.set(new VideoFrame(width, height, buf, ptsMs));
                }
            } catch (IOException ignored) {
            } finally {
                p.destroyForcibly();
                if (activePipe == p) activePipe = null;
                playing.set(false);
            }
        }, "mcphone-media-video-stream");
        t.setDaemon(true);
        workerThread = t;
        t.start();
    }

    private void startNativeStepLoop(Path file, int targetW, long durationMs) {
        Thread t = new Thread(() -> {
            while (playing.get() && !Thread.currentThread().isInterrupted()) {
                if (paused.get()) {
                    sleepQuietly(40);
                    continue;
                }
                long pos = positionMs();
                if (durationMs > 0 && !looping && pos >= durationMs) {
                    playing.set(false);
                    break;
                }
                VideoFrame f = MediaVideoEngine.extractFrame(file, pos, targetW);
                if (f != null && f.isValid()) {
                    latestFrame.set(f);
                }
                sleepQuietly(120);
            }
        }, "mcphone-media-video-step");
        t.setDaemon(true);
        workerThread = t;
        t.start();
    }

    private static int computeTargetWidth(int srcW, int maxWidth) {
        int w = srcW > 0 ? srcW : 320;
        if (maxWidth > 0 && w > maxWidth) w = maxWidth;
        return Math.max(2, w & ~1);
    }

    private static void sleepQuietly(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
