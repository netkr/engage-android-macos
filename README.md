# Engage Android

《火焰纹章 Engage》的非官方 Android 原生移植，基于 [Somniel v0.1.7a](https://github.com/teton-dev/somniel)。支持 64 位 ARM 设备，最低系统版本为 Android 10（API 29）。

## 下载安卓版 0.1.7a-import.2

在手机上安装 `Engage-Android-Game.apk`，游戏和密钥由玩家自备。已安装旧版的玩家可直接覆盖更新，保留原有数据和存档。[下载新版 APK](https://github.com/renmianxiao/Engage-Android/releases/download/v0.1.7a-import.2/Engage-Android-Game.apk)

打开应用后点「选择游戏文件夹」，选中同时存放本体、更新和 DLC 的游戏目录，例如手机上的“下载/火焰纹章 Engage”。应用会查看这一层及其直属子目录。也可以点「选择游戏文件（可多选）」导入单个合并包，或自行勾选多个文件。

本体支持 NSP、XCI，配套更新和 DLC 可以是 NSZ。新手机需准备自己的 `prod.keys`，部分文件还需要匹配的 `title.keys`。在「导入预览」核对目标版本、更新和每项 DLC，再点「确认导入」。

- **本体和 2.0.0 更新**放在一起时，应用优先导入 2.0.0，并匹配兼容 DLC。小米 12X 已用原版 NSP、独立 NSZ 更新和两份 NSZ DLC 实测。游戏挂载了两份 DLC，在第 17 章保存后，重新启动游戏也能读回该存档。
- **只有原版 1.0.0 本体**时，可以直接导入。小米 12X 已用原版 NSP 单独启动至标题画面，显示 Ver. 1.0.0。该版本使用游戏原生帧率。36 项内置金手指、角色 SP 和资源修改需要 2.0.0。实测的两份 DLC 均要求更新，选择原版时会在预览中列为跳过。
- 独立 1.x 更新尚未适配。原版搭配这类更新时，预览会提示仅安装 1.0.0，可继续补选 2.0.0 更新。XCI 的容器读取通过了合成样本测试，真实卡带镜像的真机启动仍待验证。

## 旧版下载 0.1.7a-nsp

旧版首次使用时需要自己的 `prod.keys`，以及一个同时包含游戏本体和 2.0.0 内容的 `.nsp` 文件。[下载旧版 APK](https://github.com/renmianxiao/Engage-Android/releases/download/v0.1.7a-nsp/Engage-Android-Game.apk)

1. 打开 Engage，点「选择 2.0.0 游戏 NSP」，选中上述 NSP。单独的更新包、只有初版内容的本体和 XCI 均不适用于这个入口。
2. 点「选择自己的密钥文件」，选自己的 `prod.keys`。如果 NSP 的票据无法提供可用的标题密钥，同时选与该游戏匹配的 `title.keys`。应用会继续读取刚选的 NSP。
3. 导入完成后点「启动游戏」。游戏数据会保存在手机上，以后打开应用可直接游玩。

如果这份应用已经导入过有效密钥，就会跳过选密钥这一步。

公开版包含全部 36 项内置金手指。游戏内用安卓返回手势或返回键打开「游戏设置」→「数值与资源」，可以修改角色 SP、军队资源及经验和 SP 获取倍率。触控、画质和存档的操作见[安卓版使用说明](./Engage-安卓版使用说明.txt)。

## 源码

| 目录 | 内容 |
| --- | --- |
| `AndroidCore/platform/` | 安卓适配、画面修正、中文界面与训练器接入 |
| `AndroidCore/vendor/somniel/` | Somniel 宿主、第三方组件和本项目修改过的 NSP 导入器 |
| `AndroidCore/tools/` | 构建、安装与资源处理脚本 |
| `Trainer/` | 角色 SP、资源和金手指的共享逻辑 |

## 在 Windows 上构建

当前构建脚本依赖本地开发环境。克隆仓库后，需要准备以下输入。

- 安装 Python 3 和带 `javac` 的 JDK 17 或更高版本，并设置 `JAVA_HOME`。
- 将 `ENGAGE_LOCAL_WORKSPACE` 指向外部依赖目录。脚本会在其中寻找 `.android-build-tools/` 下的 Android SDK Platform 35、Build Tools 35、NDK r27c 和本地签名文件 `signing/debug.p12`。具体工具目录布局见[构建脚本](./AndroidCore/tools/build_game_host.py)。
- 同一外部目录还需包含电脑版开发环境的 `Game/launcher-current.txt`、`Game/.launcher/<版本>/runtime/`、该版本的 `LICENSE`，以及 `Trainer/build/runtime/deps/include/` 头文件。
- 将与脚本固定 SHA-256 匹配的上游参考 APK 放在 `AndroidCore/vendor/inputs/Somniel-reference.apk`。首次构建需要下载并校验 Java 依赖及相应的许可文件。
- NSZ 所用的 zstd 1.5.7 解码源码随项目提供。构建脚本校验源码，并用同一 Android NDK 编译 arm64 解码库。[zstd 许可证](./AndroidCore/vendor/zstd-1.5.7/LICENSE)

准备好依赖后，在仓库根目录运行以下命令。

```powershell
python AndroidCore/tools/build_game_host.py
```

安装包输出到 `AndroidCore/build/Engage-Android-Game.apk`。默认构建不含密钥。

## 许可证与致谢

本分支于 2026 年 11 月 27 日发布的源码包含对上游 NSP 解析和密钥导入流程的修改。本项目沿用 Somniel 的 [GNU GPL v3.0](./LICENSE)。各第三方组件保留原有许可和署名，详见[第三方声明](./AndroidCore/vendor/somniel/THIRD_PARTY_NOTICES.md)和[上游项目说明](./AndroidCore/vendor/somniel/README.md)。
