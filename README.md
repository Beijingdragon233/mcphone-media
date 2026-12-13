# MCphone 复合多媒体库 (`mcphone-media`)

Universal pure-Java composite multimedia decoding, playback, and lyrics library for Minecraft mods (Fabric / NeoForge / Forge, Minecraft 1.20.1 – 26.4+, Java 17+).

100% permissive open-source licenses (MIT / BSD-3-Clause / Public Domain), zero LGPL/GPL dependencies, zero bundled native binaries, and zero external process spawning inside this library (OS-native acceleration is softly bridged via optional [`lib325`](https://github.com/Beijingdragon233/lib325)).

## Composite Capabilities (`com.mcphone.media.api.McphoneMediaApi`)

1. **Hybrid Audio Engine** (also backward-compatible via `com.mcphone.audio.api.McphoneAudioApi`):
   - **Pure-Java fast path**: WAV, PCM, RFC 9639 FLAC, Ogg Opus, OGG Vorbis, M4A/MP4 (AAC), ADTS AAC, MPEG-1 MP3, ID3v2 / Vorbis Comment / MP4 tags + embedded cover art, Hann-window OLA time-stretch (`0.5x – 2.5x`), `AudioPlayer`, and `AudioFocusManager`.
   - **Automatic `lib325` OS fallback**: MPEG-2 MP3, ALAC, WMA, AAC-HE, and video audio tracks via Windows Media Foundation / macOS `afconvert` / `ffmpeg`.
   - **Extensible SPI**: `com.mcphone.audio.api.AudioCodec`.
2. **Hybrid Image & Animated GIF Engine** (`com.mcphone.media.image`):
   - **Pure-Java fast path**: PNG, JPEG, GIF (including full multi-frame animated GIF canvas compositing), BMP, TIFF, decompression-bomb protection, 3:4 / arbitrary aspect center-crop and progressive bicubic ARGB PNG normalization.
   - **Automatic `lib325` OS fallback**: HEIC / HEIF, WebP, AVIF, JPEG XL, ICO, DDS, RAW via Windows WIC / macOS `sips` / Linux `heif-convert` & `dwebp`.
   - **Extensible SPI**: `com.mcphone.media.image.ImageCodec`.
3. **Hybrid Video Engine & Player** (`com.mcphone.media.video`):
   - **Pure-Java**: animated GIF playback & ISO BMFF (MP4/MOV/M4V) container header probing (dimensions, duration, codecs, title, cover art).
   - **Automatic `lib325` OS fallback**: full MP4/MKV/WebM/MOV/WMV (H.264/HEVC/VP9/AV1) probing, seek-frame PNG/RGBA extraction, audio track extraction, and optional `ffmpeg` real-time RGBA32 frame streaming.
   - **`VideoPlayer`**: GL-free A/V synchronized playback controller — UI render thread simply polls `latestFrame()`.
   - **Extensible SPI**: `com.mcphone.media.video.VideoCodec`.
4. **Synchronized Lyrics Engine** (`com.mcphone.media.lyrics`):
   - Standard LRC (`[mm:ss.xx]`, multi-timestamp expansion, metadata & `[offset:]`), inline & separate bilingual translation merging, word-by-word Enhanced LRC (`<mm:ss.xx>`), unsynced plain-text fallback, and `O(log N)` timeline lookup.

## Build & Self-Test

```bash
./gradlew check build publishToMavenLocal
```

Output JAR: `build/libs/mcphone-media-<version>-universal.jar` (all third-party codecs relocated under `com.mcphone.media.shaded.*` for zero JPMS split-package conflicts).
