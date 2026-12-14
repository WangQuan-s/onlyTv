# onlyTv

给长辈用的 Android 电视直播应用。第一次打开播放央视一套，以后自动回到上次看过的频道。用方向键和确定键就能选台，无需数字键或手动选择画质。

**[下载 onlyTv 1.5.1 安装包](https://github.com/WangQuan-s/onlyTv/releases/download/v1.5.1/onlyTv-1.5.1.apk)**　·　[查看最新发布](https://github.com/WangQuan-s/onlyTv/releases/latest)　·　[打印大字频道表（A4）](output/pdf/onlyTv-大字频道表.pdf)

## 用遥控器看电视

| 想做的事 | 按键 |
| --- | --- |
| 直接换台 | 全屏播放时按上键或下键 |
| 打开频道表 | 按确定键 |
| 选台 | 左右切换分类，上下移动黄色选框，按确定键播放 |
| 找湖南地方台 | 按确定键，再按两次右键，上下选好台后按确定键 |
| 关掉频道表 | 按返回键 |
| 退出应用 | 全屏时连续按两次返回键 |

共收录 **54 个频道入口**。01 到 18 为央视一至十七套及央视 5+，19 到 48 为 30 个卫视频道，49 到 54 为湖南电影、湖南电视剧、湖南经视、湖南都市、湖南娱乐和金鹰卡通。湖南卫视在「卫视」分类的第 21 台。

## 安装与更新

1. 下载 `onlyTv-1.5.1.apk`，只把这个文件复制到 U 盘。
2. 在支持安装 APK 的电视或电视盒子上，用文件管理器打开 U 盘，选择安装包并按提示安装。已安装本项目同签名旧版时可以直接更新。
3. 电视联网后打开「onlyTv」。频道表可以按 A4 纵向打印，放在遥控器旁边。

1.5.1 更换了应用名称和桌面横幅，沿用 1.5 的包名和签名。已安装本项目 1.5 版的用户无需卸载，覆盖更新可保留上次收看的频道。

最低系统版本为 Android 5.0。实际播放还需要支持现代网页视频的 Android System WebView 和视频解码能力。1.5 版已在 Android TV 13 模拟器上测试，尚未在华为智慧屏真机上验证安装、声音和长时间播放。

**华为智慧屏**的安装方式取决于型号和系统版本，请先查看华为的[第三方应用安装说明](https://consumer.huawei.com/cn/support/content/zh-cn01089258/)及[HarmonyOS 5.0 及以上机型说明](https://consumer.huawei.com/cn/support/content/zh-cn16073219/)。支持 U 盘安装的机型可在「媒体中心 → U 盘 → 文件」里打开 APK。系统不支持外部 APK 时，可使用兼容的安卓电视盒。

## 画质和播放问题

央视一套优先尝试高清线路，缓冲充足时会自动追赶直播进度，可能跳过一小段节目。连接失败或持续卡顿时会自动尝试备用线路。电视每次只播放一路，无法保证固定清晰度或延迟。详见[播放策略和实测记录](docs/PLAYBACK.md)。

- **正在连接直播**　首次加载或自动重试可能需要几十秒。等待时可以按确定键打开频道表。
- **暂时无法播放**　按左键或右键重试，或按上键、下键换台。多个台都无法播放时，检查网络、系统时间和系统网页组件。

## 节目来源和隐私

应用使用设备上的网页播放器打开[央视频](https://www.yangshipin.cn/tv/home)、[央视网](https://tv.cctv.com/live/)、[芒果 TV](https://www.mgtv.com/live-new?_source_=C)等平台的[公开页面](app/assets/channels.tsv)。项目不托管或转播节目。平台的播出安排、授权范围、地区限制和网页变化都可能影响观看。

应用仅申请联网权限，在本机保存上次成功播放的频道和线路。应用没有自建账号、广告或统计服务。网页会直接连接相应平台，可能显示平台广告并保存缓存、Cookie 等数据。

## 从源码构建

在 Windows 上安装 Python 3.10 或更新版本和 JDK 17。将 `JAVA_HOME` 指向 JDK 目录，并把 JDK 的 `bin` 加入 `PATH`。在仓库根目录打开 PowerShell，运行以下命令。

```powershell
python tools/get_sdk.py
python tools/build.py
```

第一个脚本下载并校验 Android SDK 35 构建依赖。第二个脚本编译应用并验证签名，生成带版本号的 `onlyTv-1.5.1.apk`。首次构建会在 `local-keys/` 生成自己的签名材料。请单独备份，勿上传或分享。自行构建的 APK 与发布版签名不同，无法直接覆盖安装发布版。

### 测试

以下离线检查分别覆盖频道导航、换台与追赶逻辑、时间戳分析。JavaScript 测试需要 Node.js 18 或更新版本。

```powershell
.\tests\test.ps1
node tests/switch_guard.cjs
python tests/test_stats_clock.py
```

可选的直播测量需要 Chrome、Playwright、NumPy 和 Pillow。测量会联网并将采样画面写入本地 `build/delay/`，每轮使用新的目录名。

```powershell
npm install --no-save --package-lock=false playwright
python -m pip install numpy Pillow
node tests/cctv1_compare.cjs demo 105 ysp cctv
python tests/stats_clock.py demo
python tests/compare_frames.py demo ysp cctv
```

模拟器测试脚本使用独立的 1280 × 720 Android TV 模拟器，ADB 服务端口为 5049，设备编号为 `emulator-5578`。旧版对照测试需要自行提供对应版本的 APK 或播放脚本。重新生成频道表可运行 `python tools/guide_pdf.py`，需要 ReportLab、pypdf 和微软雅黑字体。
