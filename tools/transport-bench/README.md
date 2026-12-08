# MoonTone Direct 传输架构复评

**决定先保留现有发布路径。** AOO 上游已经通过 macOS 运行、Android 真机双向 UDP 收发和 Windows x64 交叉构建，适合做可回退的传输后端试验。现有结果支持继续评估 AOO，尚不足以切换默认后端。这个目录只增加测试工具和记录。

## 对照方法

- AOO 使用 [v2.0-pre4 对应提交 dc2a5be](https://github.com/Spacechild1/aoo/tree/dc2a5be2962ba02d6cebe297f31f2774f34e7bc7)。SonoBus 使用 [1.7.2](https://github.com/sonosaurus/sonobus/tree/1.7.2)，其内嵌 AOO 为 [SonoBus fork 9960da7](https://github.com/essej/aoo/tree/9960da7f277b2e0a4ef2725c33895559b634cab7)。Direct 使用工作区现有源码。宿主为 Apple Silicon Mac，实体手机为 Galaxy S25 Ultra。
- 数字对照给三个实现相同的 16 秒立体声输入，Opus 48 kHz、10 ms、96 kb/s，接收每 5 ms 拉取一次。Direct 探针运行现有 Kotlin `Stream`、漂移处理和 JNI 解码。它以测量时钟代替 Android 系统时钟。AOO 及 fork 调用各自原生 source / sink，实验队列在其数据报之间注入网络条件。SonoBus 的应用级自动调缓冲、JUCE 播放路径和路由在这张数字对照表之外。
- 干净条件为 5 ms 单向模拟交付。丢包条件额外丢弃 30 个首发音频包，允许 AOO 重传。停顿条件不丢包，按时序在 5 秒和 10.5 秒注入两段 240 ms 到包停顿，之后集中放行。混合压力同时加入上述两项和周期性额外 12 ms 延时，可能造成乱序。各实现使用各自的 Opus 构建，比较网络连续性及数字流时间差。
- 静音按 5 ms 块统计，连续正弦所在声道的 RMS 低于 0.002 算静音，排除首尾各 1 秒。数字延迟用另一声道 28 个不同的音频标记做相关匹配。指标包含模拟交付、编解码及接收缓冲。数字测量不含设备采集、AudioTrack、蓝牙与耳机声学时延；本轮另行采集了 Android 输出欠载计数。静音指标也可能漏掉相位跳变和 PLC 音质失真。

## 数字信号对照

| 引擎及配置 | 网络 | 静音总量 / 最长连续 | 数字延迟中位数 / P95 | 补充 |
| --- | --- | ---: | ---: | --- |
| Direct 自适应 | 干净 | 0 / 0 ms | 31.5 / 31.5 ms | 28 个标记全部检出 |
| 上游 AOO 40 ms | 干净 | 0 / 0 ms | 51.5 / 51.5 ms | 0 次 sink 欠载 |
| SonoBus fork 40 ms | 干净 | 0 / 0 ms | 56.5 / 56.5 ms | 28 个标记全部检出 |
| Direct 自适应 | 仅丢包 | 0 / 0 ms | 31.5 / 31.5 ms | 以现有 Opus PLC 掩盖缺口 |
| 上游 AOO 40 ms | 仅丢包 | 0 / 0 ms | 51.5 / 51.5 ms | 30 次重传块报告，0 次 sink 欠载 |
| SonoBus fork 40 ms | 仅丢包 | 0 / 0 ms | 56.5 / 56.5 ms | 30 次重传块报告 |
| Direct 自适应 | 仅停顿 | 220 / 220 ms | 281.5 / 281.6 ms | 停顿后缓冲目标升到 280 ms |
| 上游 AOO 40 ms | 仅停顿 | 400 / 200 ms | 51.5 / 375.5 ms | 2 次 sink 欠载、6 次溢出 |
| Direct 自适应 | 混合压力 | 185 / 185 ms | 60.2 / 252.3 ms | 27 个标记检出，目标峰值 80 ms |
| 上游 AOO 40 ms | 混合压力 | 400 / 200 ms | 51.5 / 380.7 ms | 2 次 sink 欠载、6 次溢出 |
| SonoBus fork 40 ms | 混合压力 | 670 / 210 ms | 41.5 / 539.8 ms | 100 个块丢失报告 |
| Direct 实验副本 300 ms | 混合压力 | 0 / 0 ms | 321.2 / 321.5 ms | 仅在临时编译输入中把稳定档下限改为 300 ms |
| 上游 AOO 300 ms | 混合压力 | 0 / 0 ms | 326.5 / 326.5 ms | Mac 重测及 Android arm64 探针均为 0 次 sink 欠载 |
| SonoBus fork 300 ms | 混合压力 | 0 / 0 ms | 311.5 / 311.5 ms | 28 个标记全部检出 |
| Direct 稳定 480 ms | 混合压力 | 0 / 0 ms | 501.5 / 501.5 ms | 28 个标记全部检出 |
| 上游 AOO 480 ms | 混合压力 | 0 / 0 ms | 506.5 / 506.5 ms | 0 次 sink 欠载 |

相同 300 ms 缓冲下，Direct 实验副本与上游 AOO 都保持连续，数字延迟分别为 321.2 和 326.5 ms。相同 480 ms 时也相近。300 ms 上游 AOO 相对当前发布版 480 ms 稳定档少约 175 ms 的差值主要来自缓冲设置。重传事件数可能包含重排和重复报告，指标采用接收 PCM 连续性与 sink 缓冲事件分别判断。

## 原版运行和三端验证

| 路径 | 实际结果和验证范围 |
| --- | --- |
| 原版 AOO 示例 | 在 Mac 构建并运行未改动的 `simple_receiver`。Core Audio 打开 48 kHz 输出，接收原生 AOO source 发出的 UDP，报告立体声 Opus 480 采样帧与 stream start。另用 `AOO_NET=OFF` 构建并静态链接上游 AOO 和 Opus，验证 source/sink 可独立使用。上游自带 `simple_sender` 需要打开音频输入，未取得可用的音频跑分，因此这里用调用同一上游库的独立信号源驱动。 |
| 原版 SonoBus 1.7.2 | 从官方 DMG 提取并运行 Apple Silicon 版本。两个原版进程在本机与 SonoBus fork 服务器建立 TCP 会话，并打开各自的 UDP 套接字。全应用音频延迟和 JUCE 输出欠载未测得。表中的 SonoBus 性能数字来自发行版所带的传输引擎。 |
| AOO macOS ↔ Android | NDK r27d 构建 arm64 原生库并在手机运行，AOO 和 Opus 的 ELF LOAD 段均为 16 KB 对齐。在真实 Wi-Fi 上，Mac 到 Android 探针收到 1193 个 UDP 数据报、解码出 1152 个非零 10 ms 块；反向收到 1218 个数据报、1174 个非零块。两边独立启动和结束，非零块数包含双端起停差，不能换算为真实丢包率。探针在 PCM 边界终止，Android 应用内 JNI、AudioTrack 以及 MediaProjection 单独验收。 |
| AOO Windows x64 | MinGW 从同一提交交叉构建 PE32+ DLL，确认导出 C API。构建产物依赖 libopus.dll。Windows 真机的 DLL 加载、WASAPI 采集、接收输出和休眠恢复尚未验证。 |
| Direct Android 真机与 AirPods Pro | 用户授权重开音频组，在当前默认自适应设置下，通过同一条 48 kHz A2DP AudioTrack 先后播放干净和压力样本。干净组 1600 个认证音频包，约 2.1–12.5 秒观察窗口内 AudioFlinger 欠载帧从 0 增到 735。压力组 1570 个认证音频包，同样窗口计数从 1485 增到 2970，窗口增加 1485 帧。两个数字均是欠载帧而非欠载次数，采样窗口之外未知。重开前发现请求超时，重开后认证收发恢复。整组测试没有声学回录。 |

## 根因和替换边界

1. **网络停顿是已复现的连续性问题。** 单独的约 1.9% 离散丢包在这个样本中没有制造静音。两个 240 ms 到包停顿即使不丢包，也耗尽了 Direct 和 AOO 的低延迟缓冲。AOO 的重传在数据能及时到达时有效。Direct 使用相邻高序号到达时间识别突发停顿，混合压力里目标峰值只有 80 ms，明显低于仅停顿场景的 280 ms。乱序会改变用于检测的序号与到达间隔。
2. **输出还有独立欠载。** Direct 数字探针在干净条件下没有静音，真机蓝牙输出却出现欠载帧。输出日志中 30 → 25 → 20 → 30 ms 的循环与新增欠载同窗。输出缓冲缩减策略是优先复测项，还需要单独控制 Wi-Fi 到达、播放线程调度和蓝牙路由，才能定量归因。AOO 的网络 sink 不能替手机提供 AudioTrack 的调度余量。[Android AudioFlinger 的欠载帧计数](https://android.googlesource.com/platform/frameworks/av/+/6a61bc6be4/services/audioflinger/Tracks.cpp)
3. **保留平台采集、混音和 UI。** 实验后端若通过验收，优先用上游 AOO 的 C API 接管 Opus、包排序、缓冲、重传和动态重采样。每源独立 sink 接既有混音，可保留独听和增益。Windows WASAPI、macOS Core Audio 自排除和 Android 播放不可捕获策略继续留在平台层。输出缓冲、从真实回调给 AOO 提供时钟、以及掉线后的重新绑定仍是宿主职责。SonoBus 把接收缓冲自动升降写在应用层，不能把应用策略的效果归给单独的 AOO 库。[AOO sink API](https://github.com/Spacechild1/aoo/blob/dc2a5be2962ba02d6cebe297f31f2774f34e7bc7/include/aoo_sink.hpp) · [SonoBus 应用的缓冲调节](https://github.com/sonosaurus/sonobus/blob/1.7.2/Source/SonobusPluginProcessor.cpp)
4. **保留授权和传输加密为合入条件。** AOO 采用 BSD 三条款，SonoBus 整体为 GPLv3，随附的 AOO fork 自带独立 BSD 许可。AOO 公开的自定义数据报入口允许在认证与加密通道内携带 AOO 数据报，避免复写它的媒体协议。SonoBus 文档明确其媒体通信未加密。现有 Direct 虽用 AES-GCM，但 LAN 发现回复会把共享密钥交给可达的同网段请求方，也需在正式集成前独立完成配对授权。[AOO 许可](https://github.com/Spacechild1/aoo/blob/dc2a5be2962ba02d6cebe297f31f2774f34e7bc7/LICENSE) · [SonoBus 许可和传输说明](https://github.com/sonosaurus/sonobus/blob/1.7.2/README.md)

默认替换的验收条件包括同一实体手机、同一个 AudioTrack 配置、同一蓝牙路由、相同源音频和网络重放。先比较较长时间的卡顿总量、最长卡顿和输出欠载帧，再比较数字延迟以及经声学回录测得的端到端延迟。还需补 Windows 真机和多台设备时钟漂移的实测。

## 0.4.3 音乐播放复测

- Galaxy S25 Ultra 在用户继续听歌时维持原有 AirPods Pro A2DP 播放。约一分钟内对同一活动 AudioTrack 采样 24 次，累计欠载帧保持在 4,189。后续两次查看蓝牙发送队列，累计欠载事件保持在 7，丢弃和断流事件保持为 0。用户反馈明显好转，仍有细微杂音。计数不能检测蓝牙空口和耳机端的全部问题。
- 在同一段实际音乐播放期间，并行将 Mac 系统 Tap 和虚拟设备 Tap 的 Opus 发往本机探针，继续保留原有手机会话。两路各观测约 24 秒，序号连续，均未检出全静音的 10 ms 块。两路时间对齐后，抽样的一秒窗口左声道相关系数为 0.9899–0.9950。探针在内存中比较波形，只输出汇总。这项对照覆盖 Mac 采集与编码，不包含到手机的 Wi-Fi 数据包。
- 用立体声斜坡和 5.1 kHz 音调对照现有 Direct 漂移处理与上游 AOO 三次插值重采样器。Direct 固定队列在目标 470 ms 时不做修正，固定在 430 或 500 ms 时，625 ms 分别重复或跳过 6 帧。跳帧组的最大相邻样本变化为 14,858 个 16 位单位，未修正组为 7,861。AOO 在 48 kHz 基准和 ±10 Hz 模拟时钟差下，斜坡步长保持在 0.9980–1.0020 帧，最大相邻样本变化为 7,863。该数字测试复现了一个可能产生咔声的机制。真机尚未把队列修正发生的时刻与用户听到杂音的时刻对应起来。

在完成下方数字对照并生成 `direct-probe.jar` 后，可从仓库根目录复跑第三项。`results` 使用上一步输出目录，`aoo` 使用同一份上游源码目录。两个探针均以 240 帧为输出块。Direct 通过固定队列偏差触发修正，AOO 直接提供约 ±208 ppm 的输入时钟差，因此这项对照只比较波形连续性。

```sh
"$JAVA_HOME/bin/java" -cp "$results/direct-probe.jar" tools/transport-bench/DriftStepProbe.java
cmake -S "$aoo" -B "$results/aoo-embed" -G Ninja \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 -DCMAKE_BUILD_TYPE=Release \
    -DAOO_NET=OFF -DAOO_BUILD_SHARED_LIBRARY=OFF -DAOO_BUILD_EXAMPLES=OFF -DAOO_LOCAL_OPUS=ON
cmake --build "$results/aoo-embed"
clang++ -std=c++20 -O2 -DAOO_STATIC -I "$aoo/include" -I "$aoo/aoo/src" \
    -I "$aoo" -I "$aoo/deps/oscpack" tools/transport-bench/aoo_drift_step_probe.cpp \
    "$results/aoo-embed/aoo/libaoo.a" "$results/aoo-embed/deps/opus/libopus.a" \
    -o "$results/aoo-drift-step-probe"
"$results/aoo-drift-step-probe"
```

## 本地复现数字对照

在 macOS 准备 CMake、Ninja、libopus、JDK（含 JNI 头文件）、Kotlin 编译器以及 Python 的 NumPy 和 SciPy。AOO 用上述提交并初始化 Opus/PortAudio 子模块，SonoBus 用 1.7.2。测试数据、上游代码和二进制留在工作区之外。

```sh
git -C /tmp/aoo submodule update --init --depth 1
tools/transport-bench/run-macos.sh /tmp/aoo /tmp/sonobus /tmp/transport-results "$JAVA_HOME" "$(command -v kotlinc)"
```

可以用 `BENCH_PYTHON` 指定 Python 虚拟环境。JDK 未配 JNI 头时，本次复测通过 `BENCH_JNI_HEADERS` 指定 Android NDK r27d 的兼容 JNI C 头目录。Direct 300 ms 对照可以用临时副本替换 `ArrivalBufferTarget.kt` 中的 `STABLE_BUFFER_MS`，重新编译探针并保留发布源码。
