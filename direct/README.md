# MoonTone Direct 开发预览

Windows 和 macOS 可加入由 Android 创建的音频组，共享系统音频。Android 将多个远程源混入一条立体声 AudioTrack，并使用系统当前的媒体输出设备。原版 MoonTone 的 Sunshine 模式可从原应用继续使用，Direct 以单独的 Android 包安装。

## 加入和退出

1. 手机打开 MoonTone Direct，点击 **创建音频组**。
2. Mac 打开 `MoonTone Direct.app`，Windows 打开 `MoonToneDirect.exe`。在 **附近的音频组** 中选择手机，点击 **加入音频组**。电脑收到确认后开始共享系统音频，手机显示参与设备、实时输入电平、音量和静音控制。
3. 每台电脑可在自己的窗口中点击 **退出音频组**，其他设备继续工作。手机退出会停止整个接收服务。窗口关闭时发送端也会退出。网络中断后，接收端在约 6 秒未收到成员心跳时清理该成员，电脑在约 6 秒未收到确认时停止发送。

同一局域网内能与手机互访的设备可以发现并加入已开启的音频组。自动发现要求两端使用 0.3 或更新版本，虚拟声卡和单独播放需要相应的 0.4 应用。

## 虚拟声卡和音源切换

在 Mac 上安装 `MoonToneAudio-0.5.pkg`，按系统提示完成管理员授权。若系统仍在使用旧驱动，重启 Mac 以加载新版本。安装使用 Core Audio 的 Audio Server Plug-in。[Apple Core Audio](https://developer.apple.com/documentation/coreaudio/creating-an-audio-server-driver-plug-in)

1. 在手机上创建音频组，在 Mac 的 **附近的音频组** 选择手机并点 **加入音频组**。
2. 安装声卡后的默认发送方式为 **自动切换到 MoonTone Audio**。手机确认加入后，Mac 自动切换输出，声音从手机播放。退出或断线时，应用会恢复由它切换前的输出；如果原设备已拔出，会尝试可用的系统提示音输出。应用也提供 **保持当前系统输出** 方式。
3. 手机上点 **只听这台** 切换来源，点 **恢复混音** 播放全部音源。独听源退出或断线后自动恢复混音，每路的音量和静音设置继续生效。

Mac 发送端 0.4.5 配合驱动 0.5 时，在 **MoonTone Audio** 虚拟声卡模式下，使用控制中心或系统音量键调节发往音频组的声音。两个入口控制同一个系统音量，发送端在编码前只应用一次。使用「保持当前系统输出」模式时，可在安卓侧独立调节 Mac 音源的混音音量。

Mac 0.4.6 和 Android 0.4.4 连接后，安卓端 Mac 音源的音量滑块对应同一个 **MoonTone Audio** 系统音量。Mac 音量变化会反映到手机滑块，拖动手机滑块也会改 Mac 音量。安卓媒体总音量及各源静音仍在安卓侧生效。未提供音量同步的发送端继续使用安卓本地单路音量。

虚拟声卡安装包适用于 macOS 14.2 及以上的 Apple Silicon 和 Intel。Windows 发送端仍可加入同一个组并使用原有系统音频采集方式。

在仓库根目录可独立构建驱动安装包。它使用 MIT 许可的 libASPL 3.1.2，构建时校验源码归档，许可证随驱动打包。[libASPL](https://github.com/gavv/libASPL/tree/v3.1.2)

```sh
direct/macos/build-virtual-audio.sh
```

## 构建和运行

### Android 接收端

需要 Android SDK API 37、NDK r27d 和兼容 Gradle 9.8 的 JDK。在仓库根目录运行：

```sh
echolink-app/gradlew -p direct/android assembleDebug testDebugUnitTest lintDebug
adb install -r direct/android/build/outputs/apk/debug/MoonToneDirect-debug.apk
```

如果 Gradle 未自动找到 SDK，可设置 `ANDROID_HOME`。APK 支持 Android 10 及以上的 arm64-v8a、x86_64 设备，当前使用调试签名。安装后打开 **MoonTone Direct**，点击 **创建音频组**。Android 17 需要授予局域网权限；通知中可以直接退出音频组。Android 系统的媒体输出选择决定声音送往哪个耳机或扬声器。

### macOS 发送端

需要 macOS 14.2 或更高版本、Xcode Command Line Tools。首次构建下载经过哈希校验的 Opus 1.6.1 源码，静态链接到 app。构建后可直接打开图形窗口。按提示授权系统音频采集；如果系统请求访问局域网，也需允许。

```sh
direct/macos/build.sh
open "direct/macos/build/MoonTone Direct.app"

# 命令行模式
'direct/macos/build/MoonTone Direct.app/Contents/MacOS/MoonToneDirect' --list
'direct/macos/build/MoonTone Direct.app/Contents/MacOS/MoonToneDirect' 192.168.1.35
# 加入后自动切到虚拟声卡
'direct/macos/build/MoonTone Direct.app/Contents/MacOS/MoonToneDirect' 192.168.1.35 --virtual
```

将命令行示例 IP 换成列表中显示的地址。Ctrl-C 停止发送。默认使用 ad-hoc 签名，可通过 `MOONTONE_SIGN_IDENTITY` 指定自己的签名身份。

### Windows 发送端

使用 Microsoft 文档给出的进程环回下限（系统 build 20348），实际桌面测试应使用 Windows 11。开发构建需要 .NET 10 SDK，可发布为包含运行时的目录。在仓库根目录用 PowerShell 运行：

```powershell
dotnet publish direct/windows -c Release -r win-x64 --self-contained true -p:BundleVbCable=true
Set-Location .\direct\windows\bin\Release\net10.0-windows10.0.20348.0\win-x64\publish
.\MoonToneDirect.exe

# 命令行模式
Start-Process .\MoonToneDirect.exe -ArgumentList '--list' -NoNewWindow -Wait
Start-Process .\MoonToneDirect.exe -ArgumentList '192.168.1.35' -NoNewWindow -Wait
```

已取得发布目录时，双击 `MoonToneDirect.exe` 即打开图形窗口。只有显式传入命令行参数时，应用才会使用已有的终端。其他 CPU 架构需要相应 RID 的构建和真机验证。多台电脑可以同时向同一手机共享音频。接收面板显示参与设备、实时输入电平及目标抖动缓冲，支持单独调节音量和静音。当前活跃源数决定总混音的防削波余量，静音某一路时保持其他活跃源的增益。

Android 接收端监听 UDP 42820。桌面应用通过 IPv4 广播发现房间。访客网络隔离或屏蔽 UDP 广播时，房间可能无法出现在列表中。

#### Windows 可选虚拟声卡

解压 MoonTone 的完整 Windows 发布包，在主窗口点 **安装 VB-CABLE**。MoonTone 会打开随包提供的 VB-Audio 原版安装程序。按照安装窗口提示操作，安装完成后重启 Windows。VB-CABLE 由 VB-Audio 提供，按 donationware 方式发布，欢迎通过官网捐赠或购买许可。[VB-CABLE 官网与支持](https://vb-audio.com/Cable/) · [VB-Audio 许可](https://vb-audio.com/Services/licensing.htm)

安装后，MoonTone Direct 检测 `CABLE Input` 立体声播放设备，主窗口显示 **切换到 MoonTone Audio**。手机确认加入后，MoonTone 将 Windows 默认媒体输出切到该设备，只采集送到该设备的声音。退出或断线后会尝试恢复原默认媒体输出。运行期间手动选择的新输出会保留，默认通信设备也保留。

Windows 0.4.3 配合 Android 0.4.4 或更高版本，在 **切换到 MoonTone Audio** 模式下，任务栏系统音量、音量键和手机上对应 Windows 那一路的滑块控制同一个虚拟设备音量。Windows 主窗口已移除发送音量滑块。手机的媒体总音量仍控制耳机中所有声音。

VB-CABLE Pack46 使用默认驱动设置时，MoonTone 保留播放端环回，在编码前按系统音量平滑调节。如果通过 VB-CABLE 控制面板启用了驱动自己的 **Windows Volume Control** 并重启，MoonTone 改从 `CABLE Output` 读取已经调节过的音频。若该录音端点不可用，应用会继续使用播放端环回，手机上的音量滑块改用本地混音调节。[VB-CABLE 官方手册](https://vb-audio.com/Cable/VBCABLE_ReferenceManual.pdf#page=13) · [Windows 端点音量接口](https://learn.microsoft.com/en-us/windows/win32/api/endpointvolume/nn-endpointvolume-iaudioendpointvolume)

如果也希望 Windows 的声音列表显示 **MoonTone Audio**，点 **设备改名**，在打开的设备属性页用 Windows 的重命名功能输入 `MoonTone Audio`。MoonTone 同时识别原名和改名后的设备。若安装包额外提供 `CABLE In 16 Ch`，退出音频组后可点 **隐藏 16 声道**，它会从可用输出列表移除。要恢复，可在 Windows 传统声音面板的播放设备列表显示已禁用的设备，再启用该设备。[Windows 播放设备属性](https://learn.microsoft.com/en-us/windows/uwp/launch-resume/launch-settings-app#sound) · [Windows 音频设备命名说明](https://learn.microsoft.com/en-us/windows-hardware/drivers/audio/friendly-names-for-audio-endpoint-devices)

取消勾选时，MoonTone 通过 WASAPI 进程环回发送，并保留本地播放，手机上的滑块独立控制接收到的 Windows 音量。已在 Windows 音量混音器里指定其他输出的应用，需要把输出选回系统默认设备，才会跟随切换。若原播放设备在共享期间被拔掉，MoonTone 会提示到 Windows 声音设置里选择可用设备。

带驱动的发布包保留 VB-Audio 的原始压缩包，构建时和启动原版安装程序前均校验 SHA-256。省略构建参数 `BundleVbCable` 时，主窗口提供官网入口。

命令行可在接收手机的 IP 地址后添加 `--virtual`。自动切换采用 Windows 的 `IPolicyConfig` COM 接口。已交叉构建 Windows x64 应用，输出切换与恢复、发送增益过渡、与 Android 一致的音量协议均通过自动化测试。Windows 11 真机上的设备识别、系统音量键双向同步及播放效果仍需联调。

```sh
dotnet run --project tools/tests/windows-output/WindowsOutput.Tests.csproj -c Release
```

## 第一阶段源码分析

基线为 MoonTone v0.4.0 的 `801d213c2e1d6f2569caf589f3fb71a05cbe74d9`。

| 范围 | 源码结论与复用决策 |
| --- | --- |
| 主机发现及控制 | `DeviceDiscovery` 用 Android NSD 查找 `_nvstream._tcp`；`MoonTonePairing` 实现 Sunshine HTTP 配对和之后的 HTTPS/mTLS 会话启动；`MultiSessionLauncher` 取得 RTSP 地址、版本能力与 RI 密钥。适合维持兼容模式，新协议可复用 NSD 的生命周期思路。 |
| 网络与解码 | `MoonToneConnection` 通过 MoonBridge JNI 进入 `LiStartConnection`。GameStream 的 RTSP/SDP 协商、控制通道与 UDP/RTP 音频相互关联。`AudioStream.c` 按协商处理加密音频，按 RTP 序号派生 AES-CBC IV；`RtpAudioQueue` 负责乱序和 4+2 Reed–Solomon FEC，JNI 解码 Opus 并输出 PCM。Direct 复用独立的 Opus 编解码能力。 |
| 多路与 IPC | Moonlight C 和 JNI 持有全局会话状态。原版声明最多 32 个 Worker 进程，每个进程维护一个连接，通过 LocalSocket 向主进程发送带 `MTPC` 头的 48 kHz、双声道 PCM16。Direct 在一个进程里用每源独立 Opus 解码器和压缩包缓冲，省去 Worker 和 IPC。 |
| 混音与时钟 | 原版 `AdaptivePcmBuffer` 调节目标时长、限制积压；`StereoDriftBuffer` 以完整左右采样帧修正时钟漂移，`PcmMixing` 叠加并按有效源数归一化；`PlaybackBufferTuner` 根据 underrun 调整 AudioTrack 队列。Direct 共用后三项，在 Opus 解码之前按序缓存和执行丢包补偿。 |
| 许可证 | MoonTone 原创代码顶层 MIT，版权归 Halo0sama。原应用还包含 GPLv3 的 Moonlight 导入代码及 ENet、Reed–Solomon、OpenSSL 等独立组件。Direct Android 构建复用 MIT 的 Kotlin 文件，以及上游仓库中 BSD 许可的 Opus 1.5.2 静态库。原版权、许可证和导入说明继续保留。参见 [原项目组件清单](../THIRD_PARTY_NOTICES.md)。 |

调研的替代实现包括：

- **NAudio** 的 MIT 许可 WASAPI 进程环回封装支持排除进程树，直接复用。Microsoft 的官方示例用于核对操作系统下限。.NET 侧通过 Concentus 编码 Opus，避免在发布目录另外部署原生 codec DLL。[NAudio](https://github.com/naudio/NAudio/tree/18a5be88abe64134db9aee6dbd03611140c526f0) · [Microsoft Application Loopback](https://github.com/microsoft/Windows-classic-samples/tree/main/Samples/ApplicationLoopback) · [Concentus](https://github.com/lostromb/concentus/tree/9edc8dcd3ae9f3fa4793c03ff3caeaec1add42c5)
- **Apple Core Audio Tap** 原生采集，可私有聚合设备并排除指定进程。OBS 的跨平台音频源适合参考捕获策略；引入完整 OBS 会增加运行依赖及 GPL 代码范围。[Apple Core Audio taps](https://developer.apple.com/documentation/coreaudio/capturing-system-audio-with-core-audio-taps) · [OBS 源码](https://github.com/obsproject/obs-studio)
- **SonoBus/AOO** 的多参与方 Opus 和抖动缓冲提供参考；SonoBus 主应用为 GPLv3。**Scream** 需要 Windows 虚拟音频设备，PCM 多播模式与免驱部署目标不匹配。Direct 在首版使用有界单播 UDP，后续协议演进应单独评估成熟的实时安全传输实现。[SonoBus](https://github.com/sonosaurus/sonobus) · [Scream](https://github.com/duncanthrax/scream) · [Opus](https://opus-codec.org/license/)

## Direct 传输和音频路径

- 桌面端发送 `MTQ1` 加 16 字节随机查询值。已开启的 Android 音频组只回答本地子网内的查询，返回 `MTR1`、原查询值、组的 32 字节会话材料和 UTF-8 组名。每次创建组都会重新生成会话材料。局域网内的设备可直接获取该材料并加入。
- 每个发送进程生成新的 16 字节随机会话 ID。单个 UDP 包内容依次为 `MTD1`（4 字节）、会话 ID（16 字节）、大端序号（4 字节）、Opus 密文及 16 字节 GCM tag。头部 24 字节均参与认证，数据报最多 1200 字节。
- 32 字节接收密钥经 HKDF-SHA256 派生会话 AES-256-GCM 密钥。HKDF salt 是会话 ID，info 为 UTF-8 字符串 `MoonTone Direct v1`；nonce 是 8 个零字节拼接 4 字节大端序号。编码使用 48 kHz、双声道、10 ms 帧，发送端停止在计数器回绕之前。
- 成员控制使用 `MTC1` 头，布局与音频包相同，使用独立的大端控制序号。AES-GCM nonce 的首字节为 `1`，后接 7 个零字节及该序号。明文 `01` 加最多 96 字节 UTF-8 设备名代表加入或心跳，单字节 `02` 代表退出。接收端丢弃已主动退出会话的迟到包。每次重新加入会生成新会话。
- 接收端接纳成员或更新心跳后，将 `MTA1` 确认发回原地址和端口。它使用原会话 ID、控制序号和会话密钥，AES-GCM nonce 的首字节为 `2`，明文为单字节 `03`。发送端验证近期发出的控制序号，丢弃重复或过期确认。
- 使用虚拟声卡的 Mac 发送端用 `MTV1` 报告系统音量和已确认的调节编号。安卓端以 `MTW1` 回送待处理的调节请求，沿用这次报告的序号，使用独立 nonce 首字节 `3` 和 `4` 加密两个方向。安卓仅接收已加入且地址和端口匹配的音源报告。接收端重试最新请求，发送端按请求编号去重并回报实际音量，避免重复应用增益。
- Android 验证数据报后接纳音源，最多同时保留 8 路，依据序号重排并丢弃重复、过期包。每源用有界队列调节缓冲，短缺口用 Opus PLC，过长缺口重新进入缓冲。参加音频组的设备每秒公告一次，主动退出或在 6 秒未公告时释放解码器。接收服务在本次运行期间保留退役会话的序号下限，重开音频组后启用新会话材料并清除历史。
- Windows 请求 48 kHz/16-bit 立体声进程环回，排除自身进程树。macOS 将系统 Tap PCM 转成 48 kHz 立体声，Tap 排除自身进程并保持本机输出。Android 的应用声明和 AudioTrack 均禁止捕获，播放不主动申请音频焦点。当前 Android 只接收，后续加入发送时仍需按 UID 排除本应用并用实际设备验证回环。
- 接收端展示的是网络抖动缓冲的目标值。输出缓冲、编解码、网络和硬件都影响端到端延迟；目前没有跨设备时间基准，也没有音画同步或实测端到端延迟。不同路由、DRM、电话及强制抢占焦点的应用需要实机验证。

## 已完成的验证

| 环境 | 结果 |
| --- | --- |
| Apple Silicon Mac 真机，macOS 27.2 | 签名校验通过。系统 Tap 采集其他进程播放的音频，发送端生成可认证、可解码的 Opus 数据报。单独运行 Tap 自排除测试，在测试进程和外部播放器同时播放不同频率的声音时验证了外部音源通过、同进程音源受到抑制。 |
| Android API 37 arm64 模拟器 | 通过 UDP 转发同时接收真实 Mac 音频和一路自动化 Opus 音源。测试音源注入丢包、重复包和篡改头，界面只显示已认证的两路，单路静音切换保持独立。切换到独立本地播放器后，AudioFlinger 同时报告本地与远程 AudioTrack 活跃。模拟器音量置零以避免宿主 Mac 捕获模拟器扬声器输出，验证依据是系统音轨状态。 |
| 自动构建与单元测试 | Android APK 的 arm64-v8a、x86_64 链接通过。协议单元测试 6 项通过，Lint 0 错误、7 警告。Windows x64 自包含发布在 macOS 构建成功，Windows 发送代码的 AES-GCM 与加入确认通过独立参考向量验证，Concentus 生成的 Opus 帧可由原生 libopus 解码。 |
| Samsung Galaxy S25 Ultra 实体机（SM-S9380，Android API 37） | 安装后与 Mac 在同一 Wi-Fi 上直连。接收面板同时显示实际 Mac 采集流和一路独立的测试 Opus 流，AudioFlinger 报告 48 kHz 接收音轨活跃并路由到手机扬声器。随后连接 AirPods Pro，Android AudioFlinger 确认接收音轨切到 Bluetooth A2DP。用户确认在 AirPods Pro 中听到 Mac 上正在播放的音乐。 |
| Direct 0.2 音频组真机联调 | Mac 与两个独立测试成员同时出现在 Android 真机名单中，Mac 收到确认后开始发送音频。验证了错误密钥超时、主动退出、迟到公告被丢弃、断线成员超时清理、手机关闭音频组后 Mac 停止发送，以及重新创建组。macOS 图形窗口在真机上启动。Android 两种 ABI 的原生解码库 LOAD 段及 APK ZIP 布局通过 16 KB 对齐检查。 |
| Direct 0.3 自动发现和音频组面板 | 开启 VPN 的 Galaxy S25 Ultra 通过 Wi-Fi 回复发现请求。实体 Mac 自动发现并加入，随后发送系统音频。手机面板实测同时显示三路成员及 Mac 的实时电平，成员退出时更新人数，关闭后音频组从发现结果消失。Windows 发现代码通过同一台手机的广播互通验证，Windows 真机音频采集仍待验证。 |
| Direct 0.4 虚拟声卡和音源切换 | macOS 在系统音频设备列表中识别到 `MoonTone Audio`，为 48 kHz 双声道虚拟输出。实体 Mac 将测试音频路由到该声卡并发送至 Galaxy S25 Ultra，手机显示实时电平。实测两路之间切换、恢复混音及独听成员退出后的自动恢复，Mac 原输出已恢复。 |
| Direct 0.4.1 自动切换系统输出 | 实体 Mac 通过图形窗口加入 Galaxy S25 Ultra 音频组，确认后自动切换到 `MoonTone Audio`，Android 启动播放。通过图形窗口退出后恢复同一个原输出。独立测试覆盖了加入超时前保持原输出，以及已加入后断线时恢复原输出。 |
| Direct 0.4.2 macOS 采集稳定性 | Mac 发送端直接在 Core Audio 线程写入预分配的单生产者、单消费者缓冲；发送期间保持后台采集活跃。通过双声道交错、分离输入、满缓冲和并发帧顺序测试。一次本机 UDP 对照短测中，两版均无序号缺口，最大包间隔从 20.0 ms 降到 14.8 ms。 |
| Direct 0.4.3 Android 输出缓冲修复 | Android 真机的 AirPods Pro 音轨原先以约 7 秒间隔把缓冲从 30 ms 降到 20 ms 并触发欠载，约 29 秒增加 2,955 个欠载帧。修正版从 60 ms 起步，保持会话播放余量。覆盖安装后，以同一耳机播放 48 秒认证 Opus 测试流，约 44 秒的有效观测窗口中欠载帧一直为 0。再用 Mac Core Audio Tap 采集系统播放的测试音，约 34 秒的有效观测窗口也没有新增欠载帧。 |
| Direct 0.4.4 与 MoonTone Audio 0.5 | Apple Silicon Mac 覆盖安装并重载音频服务。控制中心的音量滑块可调，Core Audio 实测系统音量和静音均可写入并读取。MoonTone Audio 为默认输出时，Mac 正在向 Galaxy S25 Ultra 发送，手机的 MoonTone 音轨处于 Bluetooth A2DP 路由。数字测试通过系统音量与发送音量叠加和静音过渡，未进行耳机声学回录。 |
| Mac 0.4.6 与 Android 0.4.4 | 在 Mac 和 Galaxy S25 Ultra 实体设备上验证双向音量同步。Mac 系统音量改为实际读数 94% 后，安卓音源滑块显示 94%。从安卓拖动到 86% 后，Mac 系统音量读数为约 86%。测试结束后恢复原音量。Android 12 项单元测试通过，包含认证消息、过期状态与重试验证。 |
| 待实机验证 | Windows WASAPI 采集、实体 Android 的后台和系统音频共存、其他蓝牙设备、有线及 2.4 GHz 输出路由、权限及焦点边界、实际端到端延迟、休眠恢复和长时间资源占用。 |

## 下一阶段入口

Android 发送需要由用户授权 MediaProjection，并在前台服务使用 AudioPlaybackCapture。可采集性取决于源应用、用途、用户配置文件和其捕获策略，禁止捕获的应用和通话音频要按系统规则处理。接收不主动请求焦点只覆盖本应用的行为，不能控制其他应用或系统的焦点策略。Windows/macOS 接收需要共享式系统输出，并继续在采集入口排除本程序播放。后续可验证地址变更和休眠后的自动恢复、各平台后台管理以及真实耳机路由和延迟。[Android 播放采集](https://developer.android.com/media/platform/av-capture) · [Android 音频焦点](https://developer.android.com/media/optimize/audio-focus) · [Android 局域网权限](https://developer.android.com/privacy-and-security/local-network-permission)
