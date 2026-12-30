# XploreMobile

X-plore File Manager 内置「WiFi 文件共享」服务的 Android 原生客户端。  
Kotlin + Jetpack Compose + OkHttp，直连 X-plore 的私有 HTTP+JSON 接口，不依赖电脑端或浏览器。

> 适用场景：在手机/平板上管理另一台设备（如电视盒子、平板、开发板）上 X-plore 开启的 WiFi 文件服务（默认端口 `1111`）。

## 功能

- **文件浏览**：存储卷（Home）→ 目录列表，面包屑逐级跳转、当前目录搜索、隐藏文件开关、名称/时间排序、刷新；进入下一层目录自动回到顶部
- **批量操作**：多选后批量下载 / 删除
- **上传 / 新建文件夹**：底部悬浮 `＋` 菜单，「上传文件」（系统文件选择器，多选）与「新建文件夹」
- **下载到手机**：统一保存到 `Download/Xplore/`（即 `/sdcard/Download/Xplore/`，保留原文件名）。Android 10+ 先下载到应用专属临时目录再通过 MediaStore 发布到公共目录（无需存储权限）；Android 9 及以下直接写入并申请存储读写权限。支持 `.part` 临时文件 + `Range` 断点续传，失败自动重下，前台服务保活并显示进度通知，传输完成不跳页
- **传输中心**：进行中 / 已完成，可取消进行中任务，已完成支持单条「清除」与「清除列表」，失败原因友好提示
- **音频试听**：点击音频文件即出现底部迷你播放条，支持播放/暂停、拖动进度、关闭；离开当前页面继续播放
- **设备管理**：保存多个设备、切换、删除（最后一个保留）、访问密码（MD5 哈希）、测试连接
- **局域网扫描**：右上角放大镜弹出扫描层，显示进度、当前网段与已发现设备，可「取消扫描 / 重新扫描」，结果行一键「添加 / 切换」
- **连接刷新**：首页右上角「刷新连接」，断链时给出中文提示（设备离线 / 未开启无线文件共享等）

## 截图

| 首页 / 存储卷 | 目录浏览 + 迷你试听条 | 局域网扫描弹层 |
| --- | --- | --- |
| ![首页](docs/screenshots/01_home.png) | ![目录浏览](docs/screenshots/02_browse_player.png) | ![扫描](docs/screenshots/03_scan.png) |

| 添加到当前目录 | 新建文件夹 |
| --- | --- |
| ![添加菜单](docs/screenshots/04_add_menu.png) | ![新建文件夹](docs/screenshots/05_new_folder.png) |

## 下载安装

- 仓库内已附带编译好的 Debug APK：[`apk/xplore-mobile-1.1-debug.apk`](apk/xplore-mobile-1.1-debug.apk)（版本 `1.1`，versionCode `2`）
- 也可以在 [Releases](https://github.com/serverliujie/XploreMobile/releases) 页下载
- 系统要求：Android 5.0+（`minSdk 21`，`targetSdk 30`），仅使用局域网明文 HTTP
- 使用：打开 App → 在「设备」页填写运行 X-plore 的设备 IP 与端口（默认 `1111`），或点右上角放大镜扫描同网段 → 连接成功后进入「文件」页

## 服务端 X-plore 版本（重要）

本客户端是直接调用 X-plore 内置「WiFi 文件共享」的私有 HTTP+JSON 协议实现的，**协议细节随 X-plore 版本可能变化**。当前开发、联调与验证均基于电视/盒子上实际运行的这一版本，仓库已一并附带该版本安装包，**建议服务端统一使用此版本**，避免安装其他版本后出现接口不兼容（列目录失败、新建/删除报错、上传异常等）。

| 项目 | 值 |
| --- | --- |
| 文件 | [`server/x-plore-3.87.14.apk`](server/x-plore-3.87.14.apk) |
| 应用名 | X-plore（Lonely Cat Games） |
| 包名 | `com.lonelycatgames.Xplore` |
| versionName / versionCode | `3.87.14` / `38714` |
| minSdk / targetSdk | 15 / 23 |
| 大小 | 5,120,207 字节（约 4.9 MB） |
| SHA-256 | `bbbf21bc43f1469140330277da4b12eb72fdc20ff655c606713f0c6c7719ef69` |

安装与校验：

```bash
# 校验安装包与电视上运行的版本一致
sha256sum server/x-plore-3.87.14.apk
# 通过 adb 安装/覆盖安装到电视盒子
adb install -r server/x-plore-3.87.14.apk
```

也可以把 APK 拷到电视上用文件管理器安装。安装后在 X-plore 菜单中开启「WiFi 文件共享 / 无线文件服务」，默认端口 `1111`；如需访问密码，在手机端设备配置里填写相同密码即可（客户端会自动按 X-plore 规则计算 `pass` 参数）。

> 注意：若电视上已安装其他版本且不想覆盖，也可以保留，但客户端功能（尤其「新建文件夹」「删除」「上传」「音频试听」）不保证兼容；遇到异常请先核对服务端版本是否为本仓库附带的 `3.87.14`。

## 构建

环境：JDK 17、Gradle 8.7（已带 Wrapper）、Android SDK 34（`compileSdk 34`，AGP 8.5.2，Kotlin 1.9.20，Compose BOM 2024.06.00）

```bash
# 1. 配置 SDK 路径（二选一）
#    local.properties 写入 sdk.dir=/path/to/android-sdk
#    或设置环境变量 ANDROID_HOME
# 2. 构建 Debug APK
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

## X-plore WiFi 服务协议速览

客户端直接调用 X-plore 内置服务（无 HTTPS、无 CORS，不支持 HEAD/OPTIONS）：

| 操作 | 请求 |
| --- | --- |
| 列存储卷 | `GET /?cmd=list_root&filter=dirs` |
| 列目录 | `GET /<path>?cmd=list[&filter=dirs][&fs=<fs>]` |
| 判断存在 | `GET /<path>?cmd=exists` |
| 下载 | `GET /<path>?cmd=file[&fs=<fs>]`（支持 `Range`，返回 206） |
| 上传 | `POST /<path>?cmd=file&size=<bytes>`（请求体为原始字节流） |
| 新建文件夹 | `PUT /<path>?cmd=new_dir` |
| 删除 | `DELETE /<path>?cmd=delete` |
| 退出服务 | `PUT /?cmd=quit` |

- 路径需**逐段** URL 编码；条目带 `fs` 时追加 `&fs=`
- 可选访问密码：`&pass=` 为密码 MD5 前 12 字节两两 XOR 得到的 12 位 hex
- 列表返回 `{"files":[{n,t,size,time,mime,hidden,has_children,sym_link,fs,...}],"device_name":"...","read_only":...}`，`t`: 0=存储卷 1=目录 2=文件

更详细的分析见 [`docs/Xplore_WiFi_手机端_技术分析与方案报告.md`](docs/Xplore_WiFi_手机端_技术分析与方案报告.md) 与可交互原型 [`docs/Xplore_Mobile_UI_Prototype.html`](docs/Xplore_Mobile_UI_Prototype.html)。

## 目录结构

```
app/src/main/java/com/xplore/mobile/
├── MainActivity.kt      Compose 界面（首页/浏览/传输/设备/弹层/迷你播放条）
├── AppState.kt          应用状态与业务（加载、下载、删除、新建目录、扫描、试听）
├── XploreApi.kt         X-plore 协议客户端（OkHttp）
├── TransferManager.kt   传输队列（单线程 + 前台服务 + 断点续传）
├── TransferService.kt   前台服务与进度通知
├── AudioPlayer.kt       音频试听（MediaPlayer 流式播放）
├── DownloadsPublisher.kt  Android 10+ 下载完成后的 MediaStore 发布（写入公共 Download/Xplore）
├── LanScanner.kt        局域网扫描（私网网段枚举 + 并发探测）
├── Model.kt             数据模型
├── Prefs.kt             设备配置持久化（SharedPreferences）
└── App.kt               Application
docs/                    技术方案报告、UI 原型、截图
apk/                     预编译 Debug APK（手机客户端）
server/                  电视端 X-plore 服务端 APK（3.87.14，推荐与客户端配套使用）
```

## 已知说明

- 局域网扫描只覆盖常见私网网段：`192.168.0.0/16`、`10.0.0.0/8`、`172.16.0.0/12`（大网段按本机所在 `/24` 扫描），默认端口 `1111`，会同时尝试已保存设备的端口
- X-plore 的 `list_root` 在设备休眠/刚唤醒时偶尔需要 3~4 秒返回，扫描探测已放宽读超时
- 暂不支持图片预览、文本编辑与文件夹下载（与需求范围一致）
- 客户端仅针对 `server/x-plore-3.87.14.apk`（`com.lonelycatgames.Xplore` 3.87.14）的协议实现并验证；其他 X-plore 版本对 `new_dir` / `delete` / 上传 / `file` 的响应可能略有差异，如更换服务端版本请先做兼容性验证
