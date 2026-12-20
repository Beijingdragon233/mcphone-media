# MCphone 复合多媒体库 (`mcphone-media`)

[![Build & Test](https://github.com/Beijingdragon233/mcphone-media/actions/workflows/build.yml/badge.svg)](https://github.com/Beijingdragon233/mcphone-media/actions/workflows/build.yml)
[![CurseForge](https://img.shields.io/badge/CurseForge-1879834-F16436?logo=curseforge&logoColor=white)](https://www.curseforge.com/minecraft/mc-mods/mcphone-media)
[![GitHub Release](https://img.shields.io/github/v/release/Beijingdragon233/mcphone-media)](https://github.com/Beijingdragon233/mcphone-media/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

面向 **MCphone** 生态的**全平台通用单 JAR 纯 Java 复合多媒体前置库**——一份 JAR 同时支持 **Fabric / NeoForge / Forge** 及 **Minecraft 1.20.1 – 26.4+**（Java 17+）。

本体 100% 纯 Java，所有依赖均为宽松开源协议（MIT / BSD-3-Clause / Public Domain），无 LGPL/GPL 依赖、无原生二进制注入、无外部进程拉起；如需调用系统原生编解码加速（如 HEIC / WebP / AVIF / JXL 封面或系统音视频解码），可通过软反射自动桥接可选前置 [`lib325`](https://github.com/Beijingdragon233/lib325)。

---

## 下载与安装

- **CurseForge**：[MCPhone Media (`1879834`)](https://www.curseforge.com/minecraft/mc-mods/mcphone-media)
- **GitHub Releases**：[Latest Release](https://github.com/Beijingdragon233/mcphone-media/releases/latest)

### 玩家安装（仅客户端）
1. 下载 **`mcphone-media-<version>-universal.jar`**（当前最新：`v0.2.1`）。
2. 直接放入 Minecraft 客户端的 `mods/` 目录即可，**无需区分 MC 版本或加载器**（Fabric / NeoForge / Forge 通用）。
3. 可选安装 [`lib325`](https://github.com/Beijingdragon233/lib325) 开启 OS 原生格式扩展（HEIC / WebP / AVIF / JXL / Windows Media Foundation / macOS `afconvert` / `ffmpeg`）。

### 支持矩阵与实测状态

| 加载器 | Minecraft 版本 | Java | 说明 |
|---|---|---|---|
| **Fabric** | `1.20.1` / `1.21.1` / `1.21.11` / `26.1.2` / `26.2` / `26.3` / `26.4` / `26.4.1` | 17 / 21 / 25 | 通用单 JAR，已实测 `1.21.1` / `26.4` 联调启动 |
| **NeoForge** | `1.21.1` / `1.21.11` / `26.1.2` / `26.2` / `26.3` / `26.4` / `26.4.1` | 21 / 25 | 通用单 JAR，`v0.2.1` 已修复 JPMS SPI 冲突，已实测 `26.3` 联调启动 |
| **Forge** | `1.20.1` | 17 | 通用单 JAR，已实测 `1.20.1` 联调启动 |

---

## 核心能力（`com.mcphone.media.api.McphoneMediaApi`）

1. **混合音频引擎（完整向后兼容旧名 `com.mcphone.audio.api.McphoneAudioApi`）**
   - **纯 Java 快速路径**：支持 WAV、PCM、RFC 9639 FLAC、Ogg Opus、OGG Vorbis、M4A / MP4 (AAC)、ADTS AAC、MPEG-1 MP3；支持 ID3v2 / Vorbis Comment / MP4 元数据与内嵌封面解析、Hann 窗 OLA 变速不变调（`0.5x – 2.5x`）、`AudioPlayer` 播放器与 `AudioFocusManager` 音频焦点管理。
   - **可选 `lib325` 系统兜底**：MPEG-2 MP3、ALAC、WMA、AAC-HE 及视频音轨提取。
   - **可扩展 SPI**：`com.mcphone.audio.api.AudioCodec`。
2. **混合图像与动图引擎（`com.mcphone.media.image`）**
   - **纯 Java 快速路径**：支持 PNG、JPEG、GIF（含完整多帧动图画布合成）、BMP、TIFF，内置防解压炸弹保护、3:4 / 任意比例居中裁切与渐进双三次 ARGB PNG 归一化。
   - **可选 `lib325` 系统兜底**：支持 HEIC / HEIF、WebP、AVIF、JPEG XL、ICO、DDS、RAW（适合在线阅读器封面解码）。
   - **可扩展 SPI**：`com.mcphone.media.image.ImageCodec`。
3. **混合视频引擎与播放器（`com.mcphone.media.video`）**
   - **纯 Java**：支持 GIF 动图播放与 ISO BMFF（MP4 / MOV / M4V）容器头探测（分辨率、时长、编码、标题、内嵌封面）。
   - **可选 `lib325` 系统兜底**：完整 MP4 / MKV / WebM / MOV / WMV（H.264 / HEVC / VP9 / AV1）探测、定位抽帧、音轨提取与可选 `ffmpeg` 实时 RGBA32 帧流。
   - **无 GL `VideoPlayer`**：音画同步播放控制器，UI 渲染线程只需拉取 `latestFrame()`。
   - **可扩展 SPI**：`com.mcphone.media.video.VideoCodec`。
4. **同步歌词引擎（`com.mcphone.media.lyrics`）**
   - 支持标准 LRC（`[mm:ss.xx]`、多时间戳展开、元数据与 `[offset:]`）、行内与独立双语翻译合并、逐字增强 LRC（`<mm:ss.xx>`）、纯文本降级与 `O(log N)` 时间轴定位。

### 生态联动
- **[MCphone 在线阅读器 (`mcphone-online-reader`)](https://github.com/Beijingdragon233/mcphone-online-reader)**：自动启用 Ogg Opus / FLAC / M4A 等全格式原生听书，以及多格式书架封面解码。
- **[MCphone 番茄书源 (`mcphone-reader-fanqie`)](https://github.com/Beijingdragon233/mcphone-reader-fanqie)**：自动启用番茄官方 AI 朗读听书（CENC 解密转封装后的 Ogg Opus 流由本库解码；未安装时自动回退本地 TTS）。

---

## 开发者接入

- **编译期依赖**：使用 `mcphone-media-<version>-slim.jar` 或本地 Maven（`com.mcphone.media:mcphone-media:<version>`）。
- **包隔离与 JPMS 安全**：`shadowJar` 已将所有三方纯 Java 解码包重定位至 `com.mcphone.media.shaded.*`，并排除 `jaad` 残留的 `META-INF/services/javax.sound.sampled.spi.*`，避免与 MCphone 或其他模组在 NeoForge / Forge JPMS 下产生 split-package 或 `InvalidModuleDescriptorException` 冲突。
- **Mod ID**：`mcphonemedia`（同时保留 `com.mcphone.audio.api.McphoneAudioApi` 类路径兼容旧版 `mcphone-audio`）。

---

## 本地构建、自测与发布

```bash
# 运行全部 70 项离线自测（29 项复合多媒体断言 + 41 项音频断言）并产出 universal / slim JAR
./gradlew clean check build publishToMavenLocal
```

- 玩家发布包：`build/libs/mcphone-media-<version>-universal.jar`
- 轻量开发包：`build/libs/mcphone-media-<version>-slim.jar`
- **CurseForge 自动发布**：仓库已配置 [`.github/workflows/publish-curseforge.yml`](.github/workflows/publish-curseforge.yml)（基于 `Kira-NT/mc-publish`），发完 GitHub Release Tag 后在 Actions 页手动触发并填入 Tag（如 `v0.2.1`）即可同步发布至 CurseForge。

---

## English Overview

**MCPhone Media (`mcphone-media`)** is a universal, single-JAR, pure-Java composite multimedia library for Minecraft mods (**Fabric / NeoForge / Forge**, **MC 1.20.1 – 26.4+**, **Java 17+**).

- **100% permissive licenses** (MIT / BSD-3-Clause / Public Domain), zero bundled native binaries, and zero external process spawning; optional OS-native acceleration is softly bridged via [`lib325`](https://github.com/Beijingdragon233/lib325).
- Covers **Audio** (WAV, PCM, FLAC, Ogg Opus, OGG Vorbis, M4A/AAC, MP3, time-stretch, `AudioFocusManager`, backward-compatible `McphoneAudioApi`), **Images & Animated GIF** (PNG, JPEG, multi-frame GIF, BMP, TIFF + optional `lib325` HEIC/WebP/AVIF/JXL), **Video** (GIF/MP4 probe & GL-free `VideoPlayer`), and **Synchronized Lyrics** (LRC / bilingual / Enhanced LRC).
- All shaded third-party codecs are relocated under `com.mcphone.media.shaded.*` with relocated JavaSound SPI entries stripped (`v0.2.1+`) for clean NeoForge / Forge JPMS loading.
- Download `mcphone-media-<version>-universal.jar` from [CurseForge](https://www.curseforge.com/minecraft/mc-mods/mcphone-media) or [GitHub Releases](https://github.com/Beijingdragon233/mcphone-media/releases) and drop it into your client `mods/` folder.
