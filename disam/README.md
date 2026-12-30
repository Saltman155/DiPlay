# DiSam 0.1.1

DiSam 是面向比亚迪安卓车机的三星车联 ICCOA 接收端测试版。手机端以 Galaxy S24 Ultra 上原签名的三星车联 3.1.04.10 为适配目标。车机需支持安装第三方 APK，系统为 Android 8.0 或以上，处理器为 ARM 或 ARM64。应用包名为 `com.disam.app`，可和 DiPlay 并存。

![DiSam 无线连接页](docs/normal.png)

[小屏大字体](docs/compact.png) · [宽屏大字体](docs/full.png) · [阿拉伯语系统的从右向左布局](docs/rtl.png)

以上为 Android 视图测试生成的界面预览。

## 从 0.1.0 升级

使用相同签名的 0.1.1 可直接覆盖安装。无线直连、车机热点和 USB 共用的 SDK 服务在启动时都会加载 USB 库。0.1.0 的 ARM64 USB 库节头表未按 Android 10 加载器要求对齐，可能导致三种模式都在开始连接时闪退。0.1.1 修正了该文件的元数据，在绑定服务前检查加载结果，并在加载失败时显示提示。

如果仍然退出，重新打开 DiSam，先点右上角「诊断」，拍下第一屏再重试。这里显示进程位数、最近的异常类型和调用位置。若系统直接结束进程，可能只留下最后一个连接步骤，该步骤不能单独证明崩溃原因。诊断记录只保存在车机本地。

## 停车后首次连接

1. 在车机上安装 DiSam，先断开其他投屏应用。打开手机和车机的蓝牙及 Wi-Fi。
2. 在 DiSam 选择「无线直连」，点「开始连接」。部分旧版 Android 需要定位权限和系统定位开关才能发现附近设备。
3. 手机进入「三星车联 → 连接汽车」，选择 DiSam。若出现配对码，确认两端一致后再同意连接。请按需授权。
4. 投屏后点右上角 DiSam 回到控制页（长按可以切换上下位置），可查看诊断、返回投屏或断开。保存新设置后请手动断开并重连。

无线直连失败时，先试关掉 5 GHz 信道。如果始终搜不到车机，可启用补充蓝牙广播。热点方式需要预先开启原车热点，并在 DiSam 输入同一名称和密码。SDK 要求名称占 9 至 32 字节，密码为 8 至 63 个字符。USB 方式需要车机支持 USB 主机模式，使用数据口和数据线，插拔手机时留意授权弹窗。不同车机的蓝牙广播、热点管理、USB 外设权限和视频解码能力有差异。

## 如何判断音画效果

- 默认请求 H.264、60 fps，长边不超过 1920 像素。可切换 30 fps、取消 1920 限制或启用 H.265。视频随可用区域等比缩放。诊断记录请求参数，画面帧率来自 TextureView 收到的新画面，按约 2 秒窗口统计。请在持续滑动地图时观察，静止画面可能降帧。
- 发现阶段使用小写型号 `001a0010`。三星车联 3.1.04.10 的音乐格式选择与手机配置、车型匹配结果有关。车机保留 SDK 原有配对和音频通道，允许手机协商使用 PCM。音乐播放后查看「音乐」一栏。只认 SDK 音乐播放器的输入格式，AAC 解码后的 PCM 输出不会作为无损传输证据。读不到格式时显示「待确认」。
- 音乐显示 PCM 只说明该段输入使用未压缩音频。音源质量、手机混音与车机后级重采样需要分别验证。60 fps、PCM、手机系统权限、实际配对及车型兼容性均待实车验证。

## 车机集成与范围

ICCOA 服务、发现、配对、音视频编解码和触控通道由本地原版 SDK 提供。DiSam 负责连接状态、有限重连、渲染表面、多点触控、前台服务、媒体会话、按键转发和系统昼夜模式同步。媒体按键能否使用取决于原车是否把按键交给 Android。麦克风和比亚迪导航显示默认关闭。

导航开启后，DiSam 用手机提供的转向和距离，经比亚迪高德仪表广播及可用的 SOME/IP 显示服务输出。共享 DiPlay 的 HUD 编码、图标和转向表。未识别或过期的指引会清除。部分车型需已启用简易导航模式。未移植 CarPlay 认证、独立仪表地图、来电弹窗或车辆控制。此版本仅覆盖普通投屏模式，尚未通过 ICCOA 认证或整车互通测试。

诊断页提供手动复制。DiSam 不要求 Root、ADB、通讯录或读取全部应用列表的权限。音乐探测仅筛选本进程指定的播放器日志，不保存原始行。诊断内容不包含配对码、热点密码、曲名或路线。热点凭据用于建立本次连接。第三方 SDK 和手机端的内部存储及网络行为需独立评估。

## 从源码构建

此目录是独立的 Gradle 项目。需要 JDK 17、Android SDK 36、Python 3.9 或更高版本及获准使用的 ICCOA SDK 输入。源码以 [DiPlay](../) 为基础，参考 [QPlay 的 ICCOA 接收端](https://github.com/Saltman155/QPlay/tree/a1f7d9331afacd566e4f74d5fa46aeaeebb2ef9c)。开源部分遵循[仓库许可](../LICENSE)，外部 SDK 与相关文件的权利归各自持有人。请确认授权后使用和分发。

将 `QPLAY_HOME` 指向与上面版本相同的本地 QPlay 仓库，默认查找与 DiPlay 并列的 QPlay 目录。构建读取 `source/app` 下的编译桩、原始 SDK DEX、配套资源和动态库。SDK 文件与签名材料不进入此仓库。

```sh
cd disam
export QPLAY_HOME=/path/to/QPlay
python3 -B -m unittest -v test_native_libs.py
./gradlew testDebugUnitTest
```

制作自己的测试包时，请在仓库外准备私有目录。首次生成密钥后需妥善备份，后续升级使用同一密钥。以下示例会创建新目录，若已有密钥请直接指定已有目录。

```sh
export DISAM_SIGNING_DIR="$(mktemp -d "$HOME/disam-sign.XXXXXXXX")"
umask 077
openssl rand -hex 32 > "$DISAM_SIGNING_DIR/disam.pass"
keytool -genkeypair -storetype PKCS12 -keystore "$DISAM_SIGNING_DIR/disam.p12" \
  -alias disam -keyalg RSA -keysize 3072 -validity 10000 -dname CN=DiSam \
  -storepass:file "$DISAM_SIGNING_DIR/disam.pass"
./gradlew disamApk
```

安装 `build/outputs/disam/DiSam-0.1.1.apk`。普通 assemble 产物缺少 SDK。`disamApk` 校验 SDK 哈希，合入原始 DEX，再对齐、签名并验证 APK。目录权限要求 0700，密钥与口令文件要求 0600。

打包脚本只对匹配已知 SHA-256 的 ARM64 `libusbio.so` 修正节头表对齐及两个非加载节的文件偏移，保留原有可执行代码。签名前后均检查两种架构的 ELF 表范围及对齐，规则参考 [Android 10 的 ReadSectionHeaders](https://android.googlesource.com/platform/bionic/+/refs/tags/android-10.0.0_r1/linker/linker_phdr.cpp#342)。
