package com.mcphone.media.image;

public enum ImageFormatId {
    PNG("PNG"),
    JPEG("JPEG"),
    GIF("GIF"),
    BMP("BMP"),
    TIFF("TIFF"),
    WEBP("WebP"),
    HEIC("HEIC/HEIF"),
    AVIF("AVIF"),
    JXL("JPEG XL"),
    ICO("ICO"),
    UNKNOWN("Unknown");

    private final String displayName;

    ImageFormatId(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }
}
