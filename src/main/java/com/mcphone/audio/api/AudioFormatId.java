package com.mcphone.audio.api;

/**
 * 音频格式枚举（由魔数与扩展名/Content-Type 联合识别）。
 */
public enum AudioFormatId {
    PCM("PCM"),
    WAV("WAV"),
    OGG_VORBIS("OGG Vorbis"),
    OGG_OPUS("Ogg Opus"),
    FLAC("FLAC"),
    M4A_AAC("M4A/AAC"),
    ADTS_AAC("AAC"),
    MP3("MP3"),
    UNKNOWN("Unknown");

    private final String displayName;

    AudioFormatId(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }
}
