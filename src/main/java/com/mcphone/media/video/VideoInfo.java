package com.mcphone.media.video;

/**
 * 统一视频媒体信息（涵盖纯 Java ISO BMFF / GIF 解析与 lib325 系统原生探测结果）。
 */
public record VideoInfo(
        boolean valid,
        int width,
        int height,
        long durationMs,
        double fps,
        String container,
        String videoCodec,
        String audioCodec,
        boolean hasAudio,
        String title,
        byte[] coverBytes
) {
    public static final VideoInfo UNAVAILABLE = new VideoInfo(
            false, 0, 0, 0L, 0.0, "", "", "", false, "", null);

    public VideoInfo {
        width = Math.max(0, width);
        height = Math.max(0, height);
        durationMs = Math.max(0L, durationMs);
        fps = Double.isFinite(fps) && fps > 0 ? fps : 0.0;
        container = container == null ? "" : container;
        videoCodec = videoCodec == null ? "" : videoCodec;
        audioCodec = audioCodec == null ? "" : audioCodec;
        title = title == null ? "" : title;
    }

    public boolean hasCover() {
        return coverBytes != null && coverBytes.length > 0;
    }

    /** 将本信息与另一份探测信息合并（互补非空字段）。 */
    public VideoInfo mergeWith(VideoInfo fallback) {
        if (fallback == null || !fallback.valid()) return this;
        if (!this.valid) return fallback;
        return new VideoInfo(
                true,
                this.width > 0 ? this.width : fallback.width,
                this.height > 0 ? this.height : fallback.height,
                this.durationMs > 0 ? this.durationMs : fallback.durationMs,
                this.fps > 0 ? this.fps : fallback.fps,
                !this.container.isEmpty() && !"native".equals(this.container) ? this.container : fallback.container,
                !this.videoCodec.isEmpty() ? this.videoCodec : fallback.videoCodec,
                !this.audioCodec.isEmpty() ? this.audioCodec : fallback.audioCodec,
                this.hasAudio || fallback.hasAudio,
                !this.title.isEmpty() ? this.title : fallback.title,
                this.hasCover() ? this.coverBytes : fallback.coverBytes
        );
    }
}
