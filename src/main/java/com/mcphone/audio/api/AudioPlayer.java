package com.mcphone.audio.api;

import com.mcphone.audio.codec.AudioTimeStretch;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;

/**
 * 独立后台 PCM 音频播放器（基于 JDK {@link SourceDataLine}）：
 * 不依赖 Minecraft OpenAL 上下文，支持暂停/恢复、零延迟停止、实时音量调节与 Seek 进度跳转。
 */
public final class AudioPlayer {

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean paused = new AtomicBoolean(false);
    private final AtomicInteger pendingSeekByte = new AtomicInteger(-1);
    private final AtomicLong positionMs = new AtomicLong(0L);
    private final AtomicLong durationMs = new AtomicLong(0L);
    private volatile SourceDataLine activeLine;
    private volatile int activeTotalBytes;
    private volatile int activeFrameSize = 2;

    public void reset() {
        cancelled.set(false);
        paused.set(false);
        pendingSeekByte.set(-1);
        positionMs.set(0L);
        durationMs.set(0L);
    }

    public void setPaused(boolean p) {
        paused.set(p);
        SourceDataLine line = activeLine;
        if (line != null) {
            try {
                if (p) line.stop();
                else line.start();
            } catch (Exception ignored) {}
        }
    }

    public boolean isPaused() {
        return paused.get();
    }

    public void cancel() {
        cancelled.set(true);
        paused.set(false);
        SourceDataLine line = activeLine;
        if (line != null) {
            try {
                line.stop();
                line.flush();
            } catch (Exception ignored) {}
        }
    }

    public void seekFraction(float fraction) {
        int total = activeTotalBytes;
        int frameSize = activeFrameSize;
        if (total <= 0) return;
        float f = Math.max(0f, Math.min(0.999f, fraction));
        int align = Math.max(2, frameSize);
        int target = (Math.round(total * f) / align) * align;
        pendingSeekByte.set(Math.max(0, Math.min(total - align, target)));
        SourceDataLine line = activeLine;
        if (line != null) {
            try { line.flush(); } catch (Exception ignored) {}
        }
    }

    public void seekMs(long targetMs) {
        long dur = durationMs.get();
        if (dur <= 0L) return;
        seekFraction(Math.max(0f, Math.min(0.999f, targetMs / (float) dur)));
    }

    public long positionMs() { return positionMs.get(); }
    public long durationMs() { return durationMs.get(); }

    /**
     * 阻塞播放一段解码后的音频。返回 {@code true} 表示完整播完，{@code false} 表示被取消。
     */
    public boolean playBlocking(DecodedAudio audio, DoubleSupplier volumeSupplier,
                                BooleanSupplier stopCheck) throws IOException {
        if (audio == null || audio.pcm16Le().length == 0) return true;
        AudioFormat fmt = audio.toJavaAudioFormat();
        byte[] pcm = audio.pcm16Le();
        int frameSize = Math.max(2, audio.frameSize());
        double bytesPerMs = (audio.sampleRate() * frameSize) / 1000.0;
        long totalMs = audio.durationMs();
        activeTotalBytes = pcm.length;
        activeFrameSize = frameSize;
        durationMs.set(totalMs);
        positionMs.set(0L);
        pendingSeekByte.set(-1);

        SourceDataLine line = openLine(fmt);
        activeLine = line;
        try {
            line.start();
            int chunkFrames = Math.max(128, Math.round(audio.sampleRate() * 0.025f));
            int chunkBytes = chunkFrames * frameSize;
            byte[] scaled = new byte[chunkBytes];

            int pos = 0;
            while (pos < pcm.length) {
                if (cancelled.get() || Thread.currentThread().isInterrupted()
                        || (stopCheck != null && stopCheck.getAsBoolean())) {
                    line.stop();
                    line.flush();
                    return false;
                }
                int seek = pendingSeekByte.getAndSet(-1);
                if (seek >= 0) {
                    pos = Math.max(0, Math.min(pcm.length, (seek / frameSize) * frameSize));
                    positionMs.set(bytesPerMs > 0 ? Math.round(pos / bytesPerMs) : 0L);
                    continue;
                }
                if (paused.get()) {
                    try {
                        Thread.sleep(25L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                    continue;
                }
                int len = Math.min(chunkBytes, pcm.length - pos);
                len = (len / frameSize) * frameSize;
                if (len <= 0) break;

                float vol = volumeSupplier != null ? (float) volumeSupplier.getAsDouble() : 1.0f;
                AudioTimeStretch.scalePcm16Le(pcm, pos, len, scaled, vol);
                int written = line.write(scaled, 0, len);
                pos += Math.max(len, written);
                positionMs.set(bytesPerMs > 0 ? Math.min(totalMs, Math.round(pos / bytesPerMs)) : 0L);
            }
            if (cancelled.get() || (stopCheck != null && stopCheck.getAsBoolean())) {
                line.stop();
                line.flush();
                return false;
            }
            line.drain();
            positionMs.set(totalMs);
            return !cancelled.get();
        } finally {
            activeLine = null;
            activeTotalBytes = 0;
            try { line.stop(); } catch (Exception ignored) {}
            try { line.close(); } catch (Exception ignored) {}
        }
    }

    private static SourceDataLine openLine(AudioFormat fmt) throws IOException {
        DataLine.Info info = new DataLine.Info(SourceDataLine.class, fmt);
        try {
            SourceDataLine line = (SourceDataLine) AudioSystem.getLine(info);
            int bufBytes = Math.max(4096, Math.round(fmt.getSampleRate() * fmt.getFrameSize() * 0.12f));
            line.open(fmt, bufBytes);
            return line;
        } catch (LineUnavailableException | IllegalArgumentException e) {
            throw new IOException("Unable to open system audio line (" + fmt.getSampleRate() + "Hz): " + e.getMessage(), e);
        }
    }
}
