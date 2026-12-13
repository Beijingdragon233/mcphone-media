package com.mcphone.audio.api;

/**
 * 音频文件内嵌元数据（ID3v2 / VorbisComment / OpusTags / FLAC Picture / MP4 ilst）。
 */
public record AudioMetadata(
        String title,
        String artist,
        String album,
        long durationMs,
        byte[] coverArt,
        String coverMime
) {
    public static final AudioMetadata EMPTY = new AudioMetadata("", "", "", 0L, new byte[0], "");

    public AudioMetadata {
        title = title == null ? "" : title.trim();
        artist = artist == null ? "" : artist.trim();
        album = album == null ? "" : album.trim();
        durationMs = Math.max(0L, durationMs);
        coverArt = coverArt == null ? new byte[0] : coverArt;
        coverMime = coverMime == null ? "" : coverMime.trim();
    }

    public boolean hasCoverArt() {
        return coverArt.length > 0;
    }

    public boolean isEmpty() {
        return title.isEmpty() && artist.isEmpty() && album.isEmpty() && durationMs <= 0L && coverArt.length == 0;
    }

    public AudioMetadata withDurationMs(long ms) {
        return new AudioMetadata(title, artist, album, Math.max(0L, ms), coverArt, coverMime);
    }
}
