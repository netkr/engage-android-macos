# engage-android-macos

> [!IMPORTANT]
> **免责声明**
>
> - **本项目只是一个启动器**，不包含《火焰纹章 Engage》的游戏本体、游戏资源，也不包含任何解密密钥（`prod.keys`、`title.keys`）。本仓库和发布的 APK 都不提供这些内容，也不提供获取途径。
> - 使用者需要自行合法购买正版游戏，并从**自己的设备**中提取游戏文件和密钥。请勿使用来源不明的游戏文件或密钥。
> - 本项目仅用于**学习和技术交流**，是**非营利**项目，不收取任何费用，也不接受任何形式的商业使用。
> - 本项目与任天堂（Nintendo）、Intelligent Systems 及其关联公司没有任何关系，也未获得其授权或认可。《火焰纹章》及相关名称、商标和游戏内容的权利归各自权利人所有。
> - 本项目按 GPL-3.0 许可证“按原样”提供，不附带任何担保。使用本项目产生的一切后果由使用者自行承担。请在遵守所在地法律法规的前提下使用。
> - 如果权利人认为本项目侵犯了其合法权益，请通过 [Issues](https://github.com/netkr/engage-android-macos/issues) 联系，核实后将及时处理或删除。

## 简介

《火焰纹章 Engage》非官方 Android 原生移植的分支版本，在 Windows 之外增加了 **macOS 构建支持**。支持 64 位 ARM 设备，最低系统版本为 Android 10（API 29）。

- 上游：[renmianxiao/Engage-Android](https://github.com/renmianxiao/Engage-Android)（0.1.7a-import.2），它本身基于 [Somniel v0.1.7a](https://github.com/teton-dev/somniel)。
- 本分支没有改动游戏宿主、导入器和训练器的源码，只调整了构建脚本、版本号和产物命名。版本号从 v0.1.0 重新开始计数。

## 下载 v0.1.0

[下载 engage-android-v0.1.0-arm64.apk](https://github.com/netkr/engage-android-macos/releases/download/v0.1.0/engage-android-v0.1.0-arm64.apk)

本版本使用独立签名，**不能覆盖安装**上游发布的 APK。已装上游版本时，先在「游戏设置 → 存档导入与导出」中导出存档，卸载后再安装本版，最后导入存档。卸载会清除应用目录中的存档。

## 使用

打开应用后点「选择游戏文件夹」，选中同时存放本体、更新和 DLC 的游戏目录，例如手机上的“下载/火焰纹章 Engage”。应用会查看这一层及其直属子目录。也可以点「选择游戏文件（可多选）」导入单个合并包，或自行勾选多个文件。

本体支持 NSP、XCI，配套更新和 DLC 可以是 NSZ。新手机需准备自己的 `prod.keys`，部分文件还需要匹配的 `title.keys`。在「导入预览」核对目标版本、更新和每项 DLC，再点「确认导入」。

- **本体和 2.0.0 更新**放在一起时，应用优先导入 2.0.0，并匹配兼容 DLC。
- **只有原版 1.0.0 本体**时可以直接导入，使用游戏原生帧率。36 项内置金手指、角色 SP 和资源修改需要 2.0.0。
- 独立 1.x 更新尚未适配。真实 XCI 卡带镜像的真机启动仍待验证。

游戏内用安卓返回手势或返回键打开「游戏设置」。触控、画质、存档、金手指和常见问题见[使用说明](./docs/user-guide.zh-CN.txt)。

## 源码

| 目录 | 内容 |
| --- | --- |
| `AndroidCore/platform/` | 安卓适配、画面修正、中文界面与训练器接入 |
| `AndroidCore/vendor/somniel/` | Somniel 宿主、第三方组件和上游修改过的 NSP 导入器 |
| `AndroidCore/tools/` | 构建、安装与资源处理脚本；版本号在 `version.py` |
| `Trainer/` | 角色 SP、资源和金手指的共享逻辑 |

## 构建

构建只需要一个仓库外的依赖目录，通过环境变量 `ENGAGE_LOCAL_WORKSPACE` 指定，以下记作 `$WS`。脚本按 `sys.platform` 自动选择 NDK 的宿主目录（`darwin-x86_64`、`windows-x86_64` 或 `linux-x86_64`）。

### 依赖目录布局

```text
$WS/
├── .android-build-tools/
│   ├── platform-35/android-35/        # Android SDK Platform 35
│   ├── build-tools-35/android-15/     # Build-Tools 35.0.0
│   ├── android-ndk-r27c/              # NDK 27.2.12479018
│   └── signing/debug.p12              # 签名密钥库，密码为 android
├── Game/
│   ├── launcher-current.txt           # 一行版本号，例如 0.1.0-alpha.17
│   └── .launcher/<版本号>/
│       ├── runtime/                   # engage-pc-recomp 的 runtime/ 目录
│       └── LICENSE                    # engage-pc-recomp 的许可证
└── Trainer/build/runtime/deps/include/
    ├── SDL3/                          # SDL 3.4.20 头文件
    ├── vulkan/                        # Vulkan-Headers v1.4.367
    └── vk_video/                      # 同上
```

此外，仓库内的 `AndroidCore/vendor/inputs/Somniel-reference.apk` 需要放上游 [Somniel v0.1.7a](https://github.com/teton-dev/somniel/releases/tag/v0.1.7a) 的 `Somniel-0.1.7a.apk`。脚本会校验其 SHA-256 为 `af029030c21a6821677a74dbef09029608a96de29bcb67f948b31943225013fb`，并从中取用 `libSDL3.so` 等预编译库。首次构建时，脚本会下载 Java 依赖和许可文本并校验哈希。

Vulkan-Headers 不放也能编译，但会回退到 NDK 自带的 1.3.275，生成的原生库和发布版不一致。

### 在 macOS 上构建

在 Apple Silicon 上验证过，NDK r27c 的 macOS 工具是通用二进制。需要 Python 3、Git，以及 JDK 17 或更高版本。

```bash
export WS="$HOME/engage-workspace"
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"   # 或指向任意 JDK 17+ 的 Contents/Home
mkdir -p "$WS"/{sdk,src}

# 1. Android SDK（命令行工具从 https://developer.android.com/studio#command-tools 下载，解压到 $WS/sdk/cmdline-tools/latest）
"$WS/sdk/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$WS/sdk" --licenses
"$WS/sdk/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$WS/sdk" \
  "platforms;android-35" "build-tools;35.0.0" "ndk;27.2.12479018"
T="$WS/.android-build-tools"; mkdir -p "$T/platform-35" "$T/build-tools-35" "$T/signing"
ln -sfn "$WS/sdk/platforms/android-35"  "$T/platform-35/android-35"
ln -sfn "$WS/sdk/build-tools/35.0.0"    "$T/build-tools-35/android-15"
ln -sfn "$WS/sdk/ndk/27.2.12479018"     "$T/android-ndk-r27c"

# 2. 签名密钥库（仅本地使用，不要提交）
"$JAVA_HOME/bin/keytool" -genkeypair -keystore "$T/signing/debug.p12" -storetype PKCS12 \
  -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 \
  -validity 10000 -dname "CN=Android Debug,O=Android,C=US"

# 3. engage-pc-recomp runtime
git clone --depth 1 https://gitlab.com/engage-pc-recomp/engage-pc-recomp "$WS/src/engage-pc-recomp"
V="$(tr -d '\r\n' < "$WS/src/engage-pc-recomp/VERSION")"
mkdir -p "$WS/Game/.launcher/$V"
ln -sfn "$WS/src/engage-pc-recomp/runtime" "$WS/Game/.launcher/$V/runtime"
cp "$WS/src/engage-pc-recomp/LICENSE" "$WS/Game/.launcher/$V/LICENSE"
echo "$V" > "$WS/Game/launcher-current.txt"

# 4. SDL3 与 Vulkan 头文件
I="$WS/Trainer/build/runtime/deps/include"; mkdir -p "$I"
git clone --depth 1 --branch release-3.4.20 https://github.com/libsdl-org/SDL "$WS/src/SDL"
git clone --depth 1 --branch v1.4.367 https://github.com/KhronosGroup/Vulkan-Headers "$WS/src/Vulkan-Headers"
ln -sfn "$WS/src/SDL/include/SDL3" "$I/SDL3"
ln -sfn "$WS/src/Vulkan-Headers/include/vulkan" "$I/vulkan"
ln -sfn "$WS/src/Vulkan-Headers/include/vk_video" "$I/vk_video"

# 5. 上游参考 APK
mkdir -p AndroidCore/vendor/inputs
curl -L -o AndroidCore/vendor/inputs/Somniel-reference.apk \
  https://github.com/teton-dev/somniel/releases/download/v0.1.7a/Somniel-0.1.7a.apk

# 6. 构建
ENGAGE_LOCAL_WORKSPACE="$WS" python3 AndroidCore/tools/build_game_host.py
```

### 在 Windows 上构建

依赖目录布局同上。安装 Python 3 和带 `javac` 的 JDK 17 或更高版本，设置 `JAVA_HOME` 和 `ENGAGE_LOCAL_WORKSPACE`，然后在仓库根目录运行：

```powershell
python AndroidCore/tools/build_game_host.py
```

### 产物

安装包输出到 `AndroidCore/build/engage-android-v0.1.0-arm64.apk`，默认不含密钥。

使用 `--prod-keys` 生成的私人构建输出为 `engage-android-v0.1.0-arm64-private.apk`，其中包含你的密钥，已被 `.gitignore` 排除，**请勿分发**。

## 许可证与致谢

本项目沿用 Somniel 的 [GNU GPL v3.0](./LICENSE)。

- 上游 [renmianxiao/Engage-Android](https://github.com/renmianxiao/Engage-Android) 完成了安卓适配、中文界面、训练器、NSP/XCI/NSZ 导入等全部功能开发，本分支只增加了 macOS 构建支持。
- 上游于 2026 年 11 月 27 日发布的源码包含对 Somniel NSP 解析和密钥导入流程的修改。
- NSZ 解码使用随项目提供的 zstd 1.5.7 源码（[许可证](./AndroidCore/vendor/zstd-1.5.7/LICENSE)）。
- 各第三方组件保留原有许可和署名，详见[第三方声明](./AndroidCore/vendor/somniel/THIRD_PARTY_NOTICES.md)和 [Somniel 项目说明](./AndroidCore/vendor/somniel/README.md)。
