# MCphone 音频解码库 (`mcphone-audio`)

纯 Java、全宽松开源协议（MIT / BSD-3-Clause / Public Domain）、单包跨 Loader（Fabric / NeoForge / Forge）通用的全格式音频解码与播放基础库。

## 支持格式

- **WAV / AIFF / AU / 16-bit LE PCM**（JDK 内置）
- **FLAC 无损**（内置纯 Java MIT RFC 9639 解码器 + `VORBIS_COMMENT` / `PICTURE` 元数据）
- **Ogg Opus**（重定位内嵌 BSD-3-Clause Concentus + RFC 3533 Ogg 解复用 + `OpusTags`）
- **OGG Vorbis**（自动桥接 Minecraft 内置 LWJGL `STBVorbis` + `VorbisComment`）
- **M4A / MP4 (AAC) & ADTS AAC**（重定位内嵌 Public Domain JAAD + iTunes 元数据/封面）
- **MP3**（重定位内嵌 MIT JavaMP3 + ID3v2 文本/封面解析 + `AudioSystem` SPI 兜底）

## 核心能力

- 统一公开 API：`McphoneAudioApi.decode(...)` / `detectFormat(...)` / `readMetadata(...)` / `timeStretch(...)`
- 可扩展解码器 SPI：`META-INF/services/com.mcphone.audio.api.AudioCodec`
- 独立后台 `AudioPlayer`（基于 `SourceDataLine`，支持暂停/恢复/实时音量/Seek）
- 全局音频焦点互斥：`AudioFocusManager`（音乐 App 与在线阅读听书自动互斥暂停）

## 构建与自测

```powershell
.\gradlew.bat check build publishToMavenLocal --no-daemon
```

产物位于 `build/libs/mcphone-audio-0.1.0-universal.jar`（所有三方包已重定位至 `com.mcphone.audio.shaded.*`，无 NeoForge JPMS split-package 冲突）。
