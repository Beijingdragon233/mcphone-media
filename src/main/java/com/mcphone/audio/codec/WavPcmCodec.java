package com.mcphone.audio.codec;

import com.mcphone.audio.api.AudioCodec;
import com.mcphone.audio.api.AudioFormatId;
import com.mcphone.audio.api.AudioMetadata;
import com.mcphone.audio.api.DecodedAudio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * WAV / AIFF / AU 解码器（JDK 内置 {@link AudioSystem}，任意采样率自动转 16-bit signed LE PCM）。
 */
public final class WavPcmCodec implements AudioCodec {

    @Override
    public String id() {
        return "mcphone:wav";
    }

    @Override
    public AudioFormatId format() {
        return AudioFormatId.WAV;
    }

    @Override
    public boolean supports(byte[] data, String formatHint) {
        if (data != null && data.length >= 12) {
            if (data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                    && data[8] == 'W' && data[9] == 'A' && data[10] == 'V' && data[11] == 'E') {
                return true;
            }
            if (data[0] == 'F' && data[1] == 'O' && data[2] == 'R' && data[3] == 'M'
                    && data[8] == 'A' && data[9] == 'I' && data[10] == 'F') {
                return true;
            }
        }
        String h = formatHint == null ? "" : formatHint.toLowerCase(Locale.ROOT);
        return h.equals("wav") || h.endsWith(".wav") || h.contains("audio/wav") || h.contains("audio/x-wav")
                || h.endsWith(".aiff") || h.endsWith(".aif");
    }

    @Override
    public DecodedAudio decode(byte[] data, String formatHint) throws IOException {
        try (AudioInputStream raw = AudioSystem.getAudioInputStream(new BufferedInputStream(new ByteArrayInputStream(data)))) {
            AudioFormat src = raw.getFormat();
            int ch = Math.max(1, src.getChannels());
            int rate = src.getSampleRate() > 0 ? Math.round(src.getSampleRate()) : 44100;
            AudioFormat target = new AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    rate,
                    16,
                    ch,
                    ch * 2,
                    rate,
                    false
            );
            try (AudioInputStream conv = isPcm16Le(src) ? raw : AudioSystem.getAudioInputStream(target, raw)) {
                byte[] pcm = conv.readAllBytes();
                long durMs = Math.round((pcm.length / (double) (ch * 2)) * 1000.0 / rate);
                return new DecodedAudio(pcm, rate, ch, AudioFormatId.WAV, AudioMetadata.EMPTY.withDurationMs(durMs));
            }
        } catch (UnsupportedAudioFileException e) {
            throw new IOException("无法解码 WAV 音频: " + e.getMessage(), e);
        }
    }

    private static boolean isPcm16Le(AudioFormat f) {
        return AudioFormat.Encoding.PCM_SIGNED.equals(f.getEncoding())
                && f.getSampleSizeInBits() == 16
                && !f.isBigEndian()
                && f.getChannels() > 0;
    }
}
