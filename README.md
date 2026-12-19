# onlyTv

给长辈用的 Android 电视直播应用。第一次打开播放央视一套，以后自动回到上次看过的频道。用方向键和确定键就能选台，无需数字键或手动选择画质。

**[下载 onlyTv 1.9 安装包](https://github.com/WangQuan-s/onlyTv/releases/download/v1.9/onlyTv-1.9.apk)**　·　[最新版本说明](https://github.com/WangQuan-s/onlyTv/releases/latest)　·　[打印遥控器指南](output/pdf/onlyTv-遥控器指南.pdf)　·　[打印大字频道表（A4）](output/pdf/onlyTv-大字频道表.pdf)

## 1.9 用遥控器看电视

| 想做的事 | 按键 |
| --- | --- |
| 直接换台 | 全屏播放时按上键或下键 |
| 换回刚才看的台 | 全屏播放时按左键，再按确定键 |
| 从最近看的台里选 | 全屏按左键，上下选择，再按确定键 |
| 打开频道表 | 按确定键 |
| 选台 | 左右切换分类，上下移动黄色选框，按确定键播放 |
| 找湖南地方台 | 按确定键，再按两次右键，上下选好台后按确定键 |
| 关掉频道表 | 按返回键 |
| 换台后还在等画面 | 看到「按返回键看…」时，按返回键回到刚才成功播出的台 |
| 开机恢复上次的频道，等了 5 秒还没画面 | 若屏幕提示「按返回键看…」，按一次返回键就能换到提示中的台。想继续等就不用按键 |
| 退出应用 | 全屏播放时连续按两次返回键 |

共收录 **54 个频道入口**。01 到 18 为央视一至十七套及央视 5+，19 到 48 为 30 个卫视频道，49 到 54 为湖南电影、湖南电视剧、湖南经视、湖南都市、湖南娱乐和金鹰卡通。湖南卫视在「卫视」分类的第 21 台。

## 安装与更新

1. 下载上方的 `onlyTv-1.9.apk`，把这个文件复制到 U 盘。无需下载或解压源码。
2. 在支持安装 APK 的电视或电视盒子上，用文件管理器打开 U 盘，选择安装包并按提示安装。已安装本项目同签名旧版时可以直接更新。
3. 电视联网后打开「onlyTv」。频道表可以按 A4 纵向打印，放在遥控器旁边。

1.9 沿用 1.5.1 的包名和签名。已安装本仓库 1.5.1 的用户可以直接更新，保留上次收看的频道。原 1.8 遥控器指南的按键仍然适用。

在模拟器上按台号依次换台，54 个台都收到画面，52 个台在 5 秒内通过截图确认。央视十六套和首次进入的湖南电影分别用了 23.04 秒和 8.90 秒。央视一套保留 1080p，接入直播时根据节目时间自动选择较新的起点。详见[测试方法与限制](docs/PLAYBACK.md)、[逐台测试表](docs/STARTUP-1.9.tsv)和[一套时差对比](docs/CCTV1-1.9.tsv)。

最低系统版本为 Android 5.0。电视需要支持视频解码，网页线路还依赖支持现代视频播放的 Android System WebView。1.9 版已在 Android TV 13 模拟器上测试，尚未在华为智慧屏真机上验证安装、声音和长时间播放。

**华为智慧屏**的安装方式取决于型号和系统版本，请先查看华为的[第三方应用安装说明](https://consumer.huawei.com/cn/support/content/zh-cn01089258/)及[HarmonyOS 5.0 及以上机型说明](https://consumer.huawei.com/cn/support/content/zh-cn16073219/)。支持 U 盘安装的机型可在「媒体中心 → U 盘 → 文件」里打开 APK。系统不支持外部 APK 时，可使用兼容的安卓电视盒。

## 画质和播放问题

46 个频道优先用内置播放器直接打开 HTTPS 直播，包括央视一套和湖南卫视。连接失败或持续卡顿时会自动尝试原网页。央视十六套、山西卫视和 6 个湖南地方台使用网页播放器。画质和等待时间取决于线路和设备。

按主页键离开时，直连会停止，返回后重新接入直播。若正在用央视频、央视网或芒果 TV 网页，应用会暂停并静音，最多保留页面 12 秒，期间网页仍可能使用网络。连续按两次返回键退出会释放播放器。

- **正在连接直播**　首次加载或自动重试可能需要几十秒。等待时可以按确定键打开频道表。重新打开上次看的网页频道时，如果 5 秒后还在等，按提示可返回最近看过的直连台。没有这类记录时会提示央视一套。
- **网络已断开**　电视重新连上网络后，会自动播放当前选定的台。移动选框不会改变要恢复的频道。
- **这个台暂时无法播放**　可以等它自动重试一次，也可以按左键或右键立即重试，或按上键、下键换台。多个台都无法播放时，检查网络、系统时间和系统网页组件。

## 节目来源和隐私

设备直接访问[频道表](app/assets/channels.tsv)中的第三方 HTTPS 直播地址或[央视频](https://www.yangshipin.cn/tv/home)、[央视网](https://tv.cctv.com/live/)、[芒果 TV](https://www.mgtv.com/live-new?_source_=C)等平台的公开页面。部分地址参考 [iptv-list](https://github.com/wnhhh/iptv-list/blob/main/iptv.m3u) 和 [iptv-sources](https://github.com/best-fan/iptv-sources/blob/main/cn_all.m3u8)。公开列出不代表取得了转播或再分发授权。项目不托管或转播节目。平台的播出安排、授权范围、地区限制和线路变化都可能影响观看。

应用申请联网和查看网络状态两项权限。在电视本机保存最近成功播放的最多 6 个台号和各台使用的网页线路。同一台电视的其他使用者也能看到「最近」。应用没有自建账号、广告或统计服务。直播服务商会收到播放请求，网页可能显示平台广告并保存缓存、Cookie 等数据。

## 从源码构建

在 Windows 上安装 Python 3.10 或更新版本和 JDK 17。将 `JAVA_HOME` 指向 JDK 目录，并把 JDK 的 `bin` 加入 `PATH`。在仓库根目录打开 PowerShell，运行以下命令。

```powershell
python tools/get_sdk.py
python tools/build.py
```

第一个脚本下载并校验 Android SDK 35 构建依赖。第二个脚本会在首次运行时下载并校验 Media3 1.5.1 等依赖，编译应用并验证签名，生成 `onlyTv-1.9.apk`。组件清单和 Apache 2.0 许可证包含在 APK 内。首次构建会在 `local-keys/` 生成自己的签名材料。请单独备份，勿上传或分享。自行构建的 APK 与发布版签名不同，无法直接覆盖安装发布版。

### 测试

以下离线检查覆盖频道导航、直播起点、网页换台与追赶逻辑、时间戳分析。JavaScript 测试需要 Node.js 18 或更新版本。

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
