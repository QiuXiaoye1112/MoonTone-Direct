# MoonTone Direct

多设备局域网音频聚合与 **360° 空间音频混音** 套件 —— 让你的 **macOS**、**Windows** 电脑同时把系统声音无损推流到同一台 **Android** 手机，戴一副耳机即可同时收听多台设备，并自由摆放每台设备在你周围的 360° 空间方位。

> 基于 [Halo0sama/MoonTone](https://github.com/Halo0sama/MoonTone) v0.4.0 基线深度扩展，原版 Sunshine 模式完整保留在 `echolink-app/`。

## 核心特性

- **360° 空间音频定位（Valve Steam Audio v4.8.1 HRTF）**
  - 安卓端内置 360° 声场圆盘（支持弹簧阻尼跟随 + 甩动惯性 + 边缘柔弹），拖动彩色光球即可把不同电脑摆放在 **正前 / 左前 / 右前 / 正左 / 正右 / 左后 / 右后 / 正后** 及远近位置。
  - 中心区域自动磁吸并 **100% 直通原声立体声**（零 HRTF 染色，保留 Hi-Fi 听歌音质）。
- **高音质低延迟音频链路**
  - 三端统一 `48 kHz` 立体声、`320 kbps` Opus (`OPUS_SIGNAL_MUSIC`, complexity `10`)，AES-256-GCM 端到端加密。
  - 内置广播级 **自动响度均衡（RMS Leveler）**、单路 **0%～200% 音量增益（+6 dB）**、透明软限幅器、线性 `0–600 ms` 抗干扰缓冲、一键 **全部静音 / 独听**。
- **macOS 免驱动原生体验**
  - 基于 Apple Core Audio `CATapMuteBehavior.mutedWhenTapped`，**无需安装任何虚拟声卡驱动**。
  - 支持「仅手机播放 / 同时外放」一键切换，以及系统音量键与手机滑块的双向实时同步。
- **Windows 单文件开箱即用**
  - 单文件自包含 `MoonToneDirect.exe`，内置微软 WHQL 签名虚拟声卡，首次加入「仅手机播放」自动静默部署，自动隐藏多余通道并重命名为 `MoonTone Direct`，同时支持系统「应用与功能」一键彻底卸载。

## 下载使用

前往本仓库的 [**Releases**](https://github.com/QiuXiaoye1112/MoonTone-Direct/releases) 页面下载对应平台成品：

| 平台 | 文件 | 说明 |
| --- | --- | --- |
| **Android 接收端** | `MoonToneDirect-Android.apk` | Android 10+（arm64-v8a / x86_64，支持 16 KB 页对齐） |
| **macOS 发送端** | `MoonToneDirect-macOS.zip` | macOS 14.2+，解压运行 `MoonTone Direct.app`，免驱动 |
| **Windows 发送端** | `MoonToneDirect-Windows-x64.exe` | Windows 11 x64，单文件双击直接运行 |

## 从源码构建

### Android 接收端
```sh
echolink-app/gradlew -p direct/android assembleDebug testDebugUnitTest lintDebug
```

### macOS 发送端
```sh
direct/macos/build.sh
```

### Windows 发送端
```sh
dotnet publish direct/windows/MoonToneDirect.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:EnableCompressionInSingleFile=true
```

## 开源致谢

- [MoonTone](https://github.com/Halo0sama/MoonTone) (MIT)
- [Valve Steam Audio v4.8.1](https://github.com/ValveSoftware/steam-audio) (Apache-2.0)
- [Opus](https://opus-codec.org/) (BSD-3-Clause) · [Concentus](https://github.com/lostromb/concentus) · [NAudio](https://github.com/naudio/NAudio) (MIT)
- 详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 与 [direct/README.md](direct/README.md)。
