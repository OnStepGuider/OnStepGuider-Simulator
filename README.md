# OnStepGuider Simulator

**离线双镜天文观测仿真** · Android、桌面 GUI、无界面批处理 · [MITNC-1.0](LICENSE)

用同一台虚拟赤道仪驱动主镜和导星镜。两台相机有独立的焦距、像元、曝光时间和旋转角。导星镜根据照片测量星点位移，修正会进入主镜的长曝光轨迹。可以在没有相机、赤道仪、星空或网络的情况下复现观测场景。

![桌面双镜预览与导星参数](docs/desktop.png)

## 从源码运行

使用 JDK 17。初次构建需要 Gradle 下载依赖。星表已随源码提供，运行时无需再下载。桌面和命令行共用一个程序，均无需 Android SDK。

```sh
git clone https://github.com/OnStepGuider/OnStepGuider-Simulator.git
cd OnStepGuider-Simulator
./gradlew test installDist
./build/install/simulator/bin/simulator --gui
```

在 Windows PowerShell 中把 `./gradlew` 换成 `.\gradlew.bat`。构建后可直接双击 `build\install\simulator\gui.bat`。运行 `./gradlew distZip` 可在 `build/distributions/` 生成带启动脚本的分发包，使用时请完整解压。

### 无界面批处理

```sh
SIM=./build/install/simulator/bin/simulator
"$SIM" --frames 20 --out runs/guided
"$SIM" --config examples/unguided.properties --frames 20 --out runs/unguided
"$SIM" --preset M31 --set sky=18 --set guide.angle=60 --seed 42 --frames 5 --out runs/m31
"$SIM" --config runs/m31/scenario.properties --frames 5 --out runs/replay
```

Windows 示例

```powershell
$sim = ".\build\install\simulator\bin\simulator.bat"
& $sim --config examples\full-moon.properties --frames 4 --images all --out runs\moon
Import-Csv runs\moon\main.csv | Select-Object -Last 1 sky_e_px,stars,guide_rms_arcsec,misses
```

`--frames` 控制主镜曝光次数。默认一帧 6 秒，期间导星镜曝光 4 次，每次 1.5 秒。两个快门可以跨帧工作。虚拟时间按曝光推进。指定新目录或空目录保存结果。参数有误时命令会返回非零状态码。模拟的失星和丢帧是正常输出，自动化测试应检查 CSV。

| 选项 | 作用 |
| --- | --- |
| `--list`、`--help` | 输出完整默认配置或命令帮助 |
| `--preset M45` | 同时切换指向与 UTC。可选 M45、M42、M31、M13 |
| `--config FILE`、`--set key=value`、`--seed N` | 从左向右覆盖参数。配置文件是 UTF-8 的 `.properties` 文本 |
| `--images last` | 默认保存末帧图像。`all` 保存全部曝光，`none` 只保存日志和配置 |

### Android

另外安装 Android SDK 36 和对应构建工具，配置 `ANDROID_HOME` 或本地 `local.properties`。用以下命令启用独立的 Android 工程。

```sh
./gradlew -Pandroid=true :androidApp:assembleDebug
```

调试包生成在 `androidApp/build/outputs/apk/debug/`，应用 ID 为 `io.github.tifisht.observatory`。打开后自动拍摄首帧。在「环境与设备」修改参数，点「应用并重置」。暂停后可导出当前快照 ZIP 和配置。使用命令行从头回放 N 帧即可重现第 N 帧的历史修正。

## 对照实验

建议先固定指向、UTC 和随机种子，再只改变一个变量。界面中圆圈标记实测锁定星。

| [示例场景](examples) | 检查内容 |
| --- | --- |
| dark.properties、city.properties | 关闭月光，比较天顶背景从 21.5 到 16.5 mag/arcsec² 的变化。相同视场下背景通量约增加 100 倍 |
| full-moon.properties | 满月高度 55°，与目标相距 12°。和暗夜比对弱星信噪比、画面梯度 |
| unguided.properties | 保留恒星时跟踪，关闭导星修正。与默认场景比较 RMS 和失星数 |
| trails.properties | 关闭跟踪和导星，检查主镜星点拖线 |
| drops.properties | 每五次导星曝光丢帧一次，确认没有沿用旧帧或发出脉冲 |

### 读懂结果

- `main.csv` 每次主镜曝光一行。`sky_e_px` 为中心天空背景电子数，`stars` 是检星数，`trail_rms_arcsec` 衡量单次曝光内的轨迹分散程度。
- `guide.csv` 每次导星曝光一行，记录星点质心、信噪比、半通量直径、实测偏移、两轴脉冲和实际指向。东、北为正。状态包括 LOCKED、MONITOR、LOST 和 DROPPED。
- `guide_rms_arcsec` 为相对于初始锁定点的累计二维 RMS，仅计有效读数。请结合 `misses` 一起看。仿真真值只用于验证。
- FITS 保存 16 位单色照片，BZERO 为 32768，偏置为 512 ADU。PNG 与预览共享显示拉伸。检星直接使用线性增益后的 8 位图像。
- `scenario.properties` 包含指向、时间、设备、环境和种子。对比结果时也请记录代码版本。

## 设备与环境

- **天空** 使用 HYG 星表的 117,930 颗恒星和 OpenNGC 的 10,869 个深空天体。深空天体按星等、尺寸和方向生成近似亮度轮廓。可用 `faint=false` 关闭统计补充的暗星。
- **时间和地点** `ra`、`dec` 为 J2000 度数，`latitude` 北正、`longitude` 东正，`utc` 格式如 `2025-12-20T13:00:00Z`。坐标使用[恒星时近似](https://aa.usno.navy.mil/faq/GAST)和 [IAU 1976 岁差](https://www.celestialprogramming.com/snippets/precessionMeeus.html)。
- **光污染和月光** `sky` 表示无月时的天顶面亮度，数值越小越亮。`moon=auto` 按观测站点和时间估算日月位置。`moon=off` 关闭月光，`moon=manual` 可设置照亮比例 `illumination`、月高 `moonAlt` 和角距 `moonDistance`。参考[低精度轨道近似](https://stjarnhimlen.se/comp/ppcomp.html)和 [Krisciunas 与 Schaefer 的月光散射模型](https://iopscience.iop.org/article/10.1086/132921/pdf)。手动月亮位于目标以东，只模拟散射光，角距小于 1° 按 1° 计算。
- **跟踪** `pe` 为赤经周期误差振幅角秒，`period` 为周期秒，`drift` 为角秒/分钟，`azError`、`altError` 为极轴偏差角分，`backlash` 为赤纬回差角秒。可独立关闭 `tracking` 或 `guiding`。
- **光学与相机** 使用 `main.`、`guide.` 前缀设置焦距、口径、像元、分辨率、曝光、旋转、读噪、满阱和离焦。`offsetE`、`offsetN` 为导星镜相对主镜的偏心角分。模型含视宁度、衍射、消光、渐晕、暗电流、散粒噪声和读噪。

### 适用范围

这套仿真从 OnStepGuider 中独立出来，提供自己的坐标变换、公开星表、检星和导星控制器。相同参数在两个项目中的结果可能不同。模型适用于短时、小视场的相对比较，忽略视场旋转、机械挠曲和复杂天气。每台相机对角视场不超过 24°，主镜一次曝光最多跨 300 次导星周期。仿真不连接硬件，无法验证 USB 协议、固件、实际停轴或真实相机标定。

### 开发与回归

`shared/` 存放成像、环境和导星代码。桌面程序和测试在 `src/`，独立手机端在 `androidApp/`。用 `./gradlew test` 检查双镜时序、噪声、月光、导星、回差、FITS、GUI 和三点极轴。极轴测试生成三个相隔 15° 的已停稳视场，从星点估计平移量，以已知像元尺度和相机方向恢复偏差。可用 `python tools/catalogs.py` 重新生成星表，脚本会下载指定版本并校验输入。

## 许可

原创代码和文档采用 [MIT + NO CLAUDE（MITNC-1.0）](LICENSE)，标识符为 `LicenseRef-MITNC-1.0`。该许可限制 Anthropic 相关使用，具体范围见第二节。项目公开提供源码，采用的许可不符合 [OSI 开源定义第五条](https://opensource.org/osd)。

两份离线星表及其数据改编保留 [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) 授权。其他第三方组件保留各自的许可。来源、改动和署名见 [NOTICE.md](NOTICE.md)。
