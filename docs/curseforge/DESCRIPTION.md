<!--
========================================================================
CurseForge 后台快速填写参考（不要把这段注释贴进 Description 正文）
========================================================================
Project Name:     MCPhone Media
Short Summary:    Universal pure-Java multimedia library (audio, images, video, lyrics) for MCphone mods across Fabric, NeoForge & Forge (1.20.1–26.4.1).
Main Category:    API and Library
Additional Cats:  Utility & QoL, Addons
License:          MIT
Source URL:       https://github.com/Beijingdragon233/mcphone-media
Issues URL:       https://github.com/Beijingdragon233/mcphone-media/issues
========================================================================
以下正文可直接整体复制粘贴到 CurseForge 的 Project Description（Markdown 模式）
========================================================================
-->

# MCPhone Media

A **universal, single-JAR, pure-Java composite multimedia library** for the **MCphone** mod ecosystem — works across **Fabric, NeoForge, and Forge** from **Minecraft 1.20.1 to 26.4+** (Java 17+).

Provides unified audio decoding & playback, image & animated GIF decoding, video probing & playback, synchronized lyrics, and audio focus management with **100% permissive open-source licenses (MIT / BSD-3-Clause / Public Domain)**, **zero native binaries**, and **zero external process spawning**.

> **Client-side universal library** — one JAR works on Fabric, NeoForge, and Forge across MC 1.20.1–26.4+. All third-party pure-Java codecs are relocated under `com.mcphone.media.shaded.*` to prevent JPMS split-package conflicts.

---

## Core Capabilities (`McphoneMediaApi`)

### 1. Hybrid Audio Engine (also compatible with `McphoneAudioApi`)
- **Pure-Java Fast Path**: Decodes **WAV, PCM, RFC 9639 FLAC, Ogg Opus, OGG Vorbis, M4A / MP4 (AAC), ADTS AAC, and MPEG-1 MP3**.
- **Metadata & Playback**: Reads ID3v2, Vorbis Comment, and MP4 tags + embedded album cover art; includes Hann-window OLA time-stretch (`0.5x – 2.5x`), `AudioPlayer`, and `AudioFocusManager`.
- **Optional OS Fallback (`lib325`)**: Soft-bridges to optional [`lib325`](https://github.com/Beijingdragon233/lib325) for MPEG-2 MP3, ALAC, WMA, AAC-HE, and video audio tracks.
- **Extensible SPI**: `com.mcphone.audio.api.AudioCodec`.

### 2. Hybrid Image & Animated GIF Engine (`com.mcphone.media.image`)
- **Pure-Java Fast Path**: Decodes **PNG, JPEG, GIF** (including multi-frame animated GIF canvas compositing), **BMP, and TIFF** with decompression-bomb protection, center-crop, and progressive bicubic ARGB normalization.
- **Optional OS Fallback (`lib325`)**: Supports **HEIC / HEIF, WebP, AVIF, JPEG XL, ICO, DDS, and RAW** (great for modern novel covers and web images).
- **Extensible SPI**: `com.mcphone.media.image.ImageCodec`.

### 3. Hybrid Video Engine & Player (`com.mcphone.media.video`)
- **Pure-Java**: Animated GIF playback and ISO BMFF (`MP4` / `MOV` / `M4V`) container header probing (dimensions, duration, codecs, title, embedded artwork).
- **GL-Free `VideoPlayer`**: A/V synchronized playback controller — UI render threads simply poll `latestFrame()`.
- **Optional OS Fallback (`lib325`)**: Full MP4/MKV/WebM/MOV/WMV probing, seek-frame extraction, and real-time RGBA32 frame streaming.

### 4. Synchronized Lyrics Engine (`com.mcphone.media.lyrics`)
- Parses standard **LRC** (`[mm:ss.xx]`, multi-timestamp expansion, `[offset:]`), inline & separate **bilingual translations**, word-by-word **Enhanced LRC (`<mm:ss.xx>`)**, and plain-text fallback with `O(log N)` timeline lookup.

---

## Installation

1. Download **`mcphone-media-<version>-universal.jar`**.
2. Drop it directly into your **client's** `mods/` folder.
3. No Minecraft version or loader-specific variant is needed — the same universal JAR works on **Fabric, NeoForge, and Forge** (MC `1.20.1` – `26.4+`, Java `17+`).

### Ecosystem Compatibility
- Used as an optional multimedia enhancement by **MCphone Online Reader** (cover decoding + Ogg Opus / multi-format audiobook playback), **MCphone Fanqie Reader** (AI audiobook Ogg Opus playback), and other MCphone add-ons.
- **Optional OS native acceleration**: Install [`lib325`](https://github.com/Beijingdragon233/lib325) if you need HEIC/WebP/AVIF/JXL image decoding or OS-native video/audio codecs.

---

## Source & License
- **Source Code & Issues**: [github.com/Beijingdragon233/mcphone-media](https://github.com/Beijingdragon233/mcphone-media)
- **License**: MIT (bundled pure-Java decoders: `javamp3` MIT, `concentus` BSD-3-Clause, `jaad` Public Domain / MIT)

---

# MCPhone Media · 复合多媒体前置库（简体中文）

面向 **MCphone** 生态的**全平台通用单 JAR 纯 Java 复合多媒体前置库**，一份 JAR 同时支持 **Fabric / NeoForge / Forge** 及 **Minecraft 1.20.1 – 26.4+**（Java 17+）。

本体 100% 纯 Java、仅使用宽松开源协议（MIT / BSD-3-Clause / Public Domain），无原生二进制注入、无外部进程拉起；所有三方纯 Java 解码器均已重定位至 `com.mcphone.media.shaded.*`，彻底避免 NeoForge / Forge JPMS 包冲突。

## 核心能力
- **全格式音频解码与播放（兼容旧名 `McphoneAudioApi`）**：纯 Java 支持 WAV / PCM / FLAC / Ogg Opus / OGG Vorbis / M4A(AAC) / ADTS AAC / MP3，提供元数据与内嵌封面读取、变速不变调（`0.5x – 2.5x`）、`AudioPlayer` 与 `AudioFocusManager` 音频焦点管理。
- **复合图像与动图解码**：纯 Java 支持 PNG / JPEG / BMP / TIFF / 多帧 GIF 动图合成与防解压炸弹保护；可选配合 `lib325` 解码 HEIC / WebP / AVIF / JXL 等现代格式封面图。
- **视频引擎与无 GL 播放器**：纯 Java 支持 GIF 动图与 MP4/MOV 容器元数据探测，提供音画同步 `VideoPlayer` 控制器（渲染线程只需拉取 `latestFrame()`）。
- **同步歌词引擎**：支持标准 LRC、双语翻译合并、逐字增强 LRC（ELRC）及 `O(log N)` 时间轴定位。

## 安装说明
- 直接下载 **`mcphone-media-<version>-universal.jar`** 放入客户端 `mods/` 目录即可，无需区分 MC 版本或加载器。
- 搭配 **MCphone 在线阅读器** / **番茄书源** 可自动开启 Ogg Opus 官方 AI 听书与更多封面图格式解码。
- 开源仓库：[github.com/Beijingdragon233/mcphone-media](https://github.com/Beijingdragon233/mcphone-media)（MIT 协议）
