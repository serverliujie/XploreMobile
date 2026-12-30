# X-plore WiFi 文件管理 · 手机 App 端技术分析与方案报告

> 调研对象：`http://192.168.136.22:1111/`  
> 调研时间：2026-12-29  
> 状态：**范围已确认（2026-12-29）**：仅做 文件浏览 / 批量 / 上传 / 下载 / 删除 + 音乐播放；不做图片预览与文本编辑。UI 原型见 `Xplore_Mobile_UI_Prototype.html`  
> 服务端版本说明：客户端最终按电视上运行的 **X-plore 3.87.14**（`com.lonelycatgames.Xplore`，versionCode `38714`）协议实现与验证，该版本 APK 已随仓库附带于 `server/x-plore-3.87.14.apk`，建议服务端统一使用该版本以避免协议差异导致的兼容问题（详见根目录 README「服务端 X-plore 版本」）。

---

## 1. 结论摘要（TL;DR）

1. 目标地址不是自建 Web 文件管理器，而是 **X-plore File Manager（Lonely Cat Games）内置 WiFi 文件管理服务**，运行在 Android 设备 `alps spm8666p1_64_bsp` 上。它提供一套**轻量的 HTTP + JSON 私有协议**，无需 WebDAV/SMB/FTP。
2. 该服务**当前未设密码**（`list_root` 直接 200），已捐赠（`hasDon: true`），支持读写、上传、删除、重命名、新建目录、文本编辑、打包 ZIP、缩略图与 **HTTP Range 断点续传**。
3. 原网页是**桌面双栏布局**，手机浏览器体验差：按钮小、无手势、无后台传输队列、无系统分享、无下载管理、无离线缓存。做一个专用手机 App 价值明确。
4. 推荐方案：**Android 原生（Kotlin + Jetpack Compose + OkHttp）**，直接对接 JSON API（不套 WebView）。若必须同时覆盖 iOS，则选 **Flutter**。
5. 最大风险不在客户端，而在**服务端运行环境**：手机须与设备同 WiFi、X-plore WiFi 服务须保持前台存活、设备 IP 可能随 DHCP 变化、服务无 HTTPS 且默认无鉴权。

---

## 2. 目标服务实测画像

| 项目 | 实测结果 | 来源 |
|---|---|---|
| 服务类型 | X-plore WiFi file manager（WebView 服务页面标题、logo 与 `lonelycatgames.com` 链接） | 首页 HTML |
| 服务端 | Android 上的 Java 轻量 HTTP 服务（`ETag: -1`、部分响应 `Accept-Ranges: none`） | 响应头 |
| 设备名 / UUID | `alps spm8666p1_64_bsp` / `-8280630049112871022` | `cmd=list_root` |
| 授权状态 | `hasDon: true`（已捐赠，无捐赠弹窗限制） | `list_root` / `list` |
| 访问密码 | 当前未启用（未返回 401，直接返回数据） | 实测 `list_root` |
| CORS | **不支持**（`OPTIONS` 返回 `500 Invalid command`、无 `Access-Control-Allow-Origin`） | 实测 OPTIONS |
| HEAD 方法 | **不支持**（`HEAD /sdcard/id3cover.JPEG?cmd=file` 返回 500） | 实测 HEAD |
| Range 下载 | **支持**（`Range: bytes=0-99` → `206 Partial Content`，`Accept-Ranges: bytes`） | 实测 GET |
| 默认超时 | 前端普通请求 10 秒（debug 模式 5 秒），上传请求不设超时 | `main.js` |
| 界面语言 | 中文（`loc.json?cmd=localize` 返回中文字符串表） | 实测 |

### 挂载卷（实测）

| 卷名 | 挂载路径 | 总容量 | 可用 |
|---|---|---:|---:|
| 内部共享存储空间 | `/sdcard` | 20.36 GB | 11.20 GB |
| SanDisk U 盘 | `/storage/0CDD-1031` | 7.88 GB | 3.93 GB |
| Root | `/` | 20.46 GB | 11.30 GB |

`/sdcard` 下已有 29 个目录、1 个文件（含 `carota`、`Music`、`DCIM`、`Download`、`amap`、`tencent`、`xbfile`、`mcar` 等）。Root 卷可见 Android 系统目录，属高风险操作区，App 需做二次确认保护。

---

## 3. 协议逆向清单（来自前端 `main.js` / `g.js` 与实测验证）

### 3.1 URL 规则

- 所有请求形如：`http://192.168.136.22:1111/<URL编码后的绝对路径>?cmd=<命令>[&参数]`
- 路径编码规则（`g.urlEncode`）：**按 `/` 分段后逐段 `encodeURIComponent`，再用 `/` 拼接**，避免目录名中的中文、空格、`#`、`?` 破坏 URL。
  - 例：`/sdcard/我的 文件/a#1.txt` → `/sdcard/%E6%88%91%E7%9A%84%20%E6%96%87%E4%BB%B6/a%231.txt`
- 若条目带 `fs` 字段，需追加 `&fs=<fs值>`（多文件系统标识）。
- 认证密码存在时追加 `&pass=<passHash>`。

### 3.2 认证机制（可选）

服务端返回 `401` 时前端弹出密码框，客户端计算 12 位 hex 的 `passHash`：

```
md5Bytes = MD5(password)  // 16 字节
passHash = hex(
    md5Bytes[0] ^ md5Bytes[6],
    md5Bytes[1] ^ md5Bytes[7],
    md5Bytes[2] ^ md5Bytes[8],
    md5Bytes[3] ^ md5Bytes[9],
    md5Bytes[4] ^ md5Bytes[10],
    md5Bytes[5] ^ md5Bytes[11]
)
```

请求追加 `&pass=<passHash>`。客户端只需实现标准 MD5 与这一异或规则，本地保存密码/哈希，401 时自动重带凭证（**仅用于用户自己设置的合法访问密码，不涉及任何绕过**）。

### 3.3 命令表

| 命令 | HTTP 方法 | 路径 / 参数 | 返回 | 说明 |
|---|---|---|---|---|
| `list_root` | GET | `/?cmd=list_root[&filter=dirs]` | JSON | 挂载卷列表、`device_name`、`device_uuid`、`hasDon` |
| `list` | GET | `<dir>?cmd=list[&filter=dirs][&fs=]` | JSON | 目录条目；`filter=dirs` 只返回目录 |
| `dir_size` | GET | `<dir>?cmd=dir_size` | `{"size":...}` | 目录递归大小 |
| `exists` | GET | `<path>?cmd=exists` | `{"exists":true/false}` | 路径存在性 |
| `file` | GET | `<path>?cmd=file[&mime=][&fs=]` | 文件二进制 | 按 MIME 返回；`&mime=application%2Foctet-stream` 强制下载；支持 Range |
| `thumbnail` | GET | `<path>?cmd=thumbnail` | 图片 | 图片/视频缩略图（实测 60×60 PNG） |
| `res_id` / `ext_icon` | GET | `/<icon_id>?cmd=res_id`、`<ext>?cmd=ext_icon` | 图片 | 内置资源图标 / 文件类型图标 |
| `text_file` | GET | `<path>?cmd=text_file[&fs=]` | 文本 | 响应头 `x-bom: 1` 表示带 BOM |
| `text_file` | POST | `<path>?cmd=text_file[&fs=]` | `{"ok":true}` | Body 为 UTF-8 文本，`Content-Type: text/plain; charset=utf-8`，可带 `x-bom: 1` |
| `file` | POST | `<目标路径>?cmd=file&size=<字节数>[&fs=]` | JSON | **上传**：Body 为原始文件字节流（非 multipart），需进度监听 |
| `new_dir` | PUT | `<父目录>/<新目录名>?cmd=new_dir` | `{"ok":true}` | 新建目录 |
| `rename` | PUT | `<旧路径>?cmd=rename&n=<新完整路径>` | `{"ok":true}` | 重命名 / 移动（同卷内复制移动也复用此命令） |
| `delete` | DELETE | `<path>?cmd=delete` | `{"ok":true,"vol_free_space":...}` | 删除文件/目录 |
| `hide_unhide` | PUT | `<path>?cmd=hide_unhide[&hide]` | `{"ok":true}` | 隐藏/取消隐藏 |
| `zip` | GET | `<dir>/<name>.zip?cmd=zip[&f=文件名...]` | ZIP 流 | 打包下载当前目录或选中项 |
| `quit` | PUT | `/?cmd=quit` | `{"ok":true}` | 关闭服务端 WiFi |
| `localize` | GET | `/loc.json?cmd=localize` | 字符串数组 | 静态本地化文案 |
| `web_error` | POST | `?cmd=web_error` | `{"ok":...}` | 前端错误上报（客户端不需要） |

### 3.4 `list` 返回结构（实测）

```json
{
  "files": [
    {"n": "carota", "t": 1, "has_children": true, "icon_id": "7f0200e4", "fs": "..."},
    {"n": "id3cover.JPEG", "t": 2, "size": 23302, "time": 1796599576000,
     "mime": "image/jpeg", "hidden": false, "sym_link": "...", "fs": "..."}
  ],
  "read_only": false,
  "hasDon": true
}
```

- `t`: `0`=卷，`1`=目录，`2`=文件；`time` 为毫秒时间戳；`size` 为字节。
- `files` 服务端不排序；前端按 `t` 升序、名称大小写不敏感排序，目录在前。
- `read_only` 为真时禁用一切写操作。
- `list_root` 的卷条目额外含 `space_total`、`space_free`、`label`、`mount`、`has_children`。
- 错误响应：`{"err":"..."}`；403 时可能出现 `{"err":"Donation required"}`。

---

## 4. 手机端痛点分析（为什么要做 App）

| 现有 Web 页面问题 | 手机 App 的改进 |
|---|---|
| PC 双栏（树 + 网格）布局，手机屏幕拥挤 | 单栏列表/网格切换 + 面包屑路径 + 抽屉式卷切换 |
| 按钮密集、无触控手势 | 左滑操作（下载/重命名/删除）、长按多选、下拉刷新、双指缩放 |
| 上传/下载依赖浏览器，切后台即中断 | 前台 Service + 持久化传输队列 + 断点续传 + 通知栏进度 |
| 大文件无法可靠下载到「文件」App | 接入系统 DownloadsProvider / SAF，下载完可系统分享 |
| 音频文件只能网页内嵌播放 | 点开即在底部试听条播放，支持拖动进度 |
| 每次要手输 IP | 本地保存多设备配置 + 一键切换 + 连通性检测 |
| 无搜索、无排序、无收藏 | 目录内搜索、按名称/大小/时间排序、收藏夹/最近访问 |
| 误删 Root 系统目录风险高 | 危险路径二次确认 + 回收保护提示 |

---

## 5. 技术选型对比

| 方案 | 开发效率 | 手机体验 | 后台传输 | 系统能力 | 跨端 | 结论 |
|---|---|---|---|---|---|---|
| **A. 原生 Android（Kotlin + Compose + OkHttp）** | 中 | ★★★★★ | ★★★★★（前台 Service + WorkManager） | ★★★★★（分享/SAF/媒体/通知） | 仅 Android | **推荐** |
| B. Flutter + dio | 中高 | ★★★★☆ | ★★★☆☆（需原生插件） | ★★★☆☆（需插件桥接） | Android + iOS | 需覆盖 iOS 时选它 |
| C. WebView 套壳原网页 | 极高 | ★★☆☆☆ | ★☆☆☆☆ | ★☆☆☆☆ | 依赖适配 | 仅适合临时验证，不建议 |
| D. PWA / 移动网页 | 高 | ★★☆☆☆ | ★☆☆☆☆ | ★★☆☆☆ | 全平台 | 局域网 HTTP 非 HTTPS，PWA 能力受限，不推荐 |

**推荐 A 的理由**：目标服务是 Android 设备上的 X-plore，用户诉求是「好用的手机端」，而文件管理 App 的体验护城河恰恰在**后台传输、系统文件互通、手势与媒体预览**——这些是原生能力；直接调 JSON API 比套 WebView 只多写一层 Repository，却能彻底摆脱桌面布局束缚。

> 备选：若最终要求同时支持 iPhone，建议改用 Flutter，协议层完全复用同一套 Dart 模型，UI 与上传下载用 `dio` + `background_downloader` 插件实现。

---

## 6. 推荐架构（Android 原生）

```mermaid
flowchart LR
  UI[Compose UI<br/>卷列表 / 目录 / 批量 / 传输 / 播放] --> VM[ViewModel<br/>状态与交互]
  VM --> Repo[XploreRepository<br/>业务封装]
  Repo --> API[XploreApiService<br/>OkHttp + 路径编码 + 认证]
  API --> Srv[(X-plore WiFi<br/>192.168.136.22:1111)]
  Repo --> TM[TransferManager<br/>上传/下载队列 + Range 续传]
  TM --> FS[Android 文件系统<br/>Downloads / SAF / MediaStore]
  TM --> Noti[前台 Service 通知栏]
  Repo --> Prefs[DataStore<br/>多设备 / 密码 / 排序偏好]
```

### 模块划分

| 层 | 职责 | 关键实现 |
|---|---|---|
| `network` | 协议对接 | OkHttp；统一拦截器注入 `pass`；路径分段编码；`t` 区分卷/目录/文件；超时 10s（上传不超时）；401 自动提示密码 |
| `model` | 数据模型 | `XploreEntry(t, n, path, size, time, mime, hidden, hasChildren, fs, spaceTotal, spaceFree)`、`ListResult(entries, readOnly)` |
| `repository` | 业务编排 | 目录缓存、排序/过滤、批量操作串行化、危险路径判定 |
| `transfer` | 传输引擎 | 上传 `POST ?cmd=file&size=` 原始流 + 进度；下载 `GET ?cmd=file` + `Range` 断点续传 + 校验大小；SQLite/Room 持久化任务；前台 Service 保活 |
| `player` | 音乐试听 | 底部迷你试听条；ExoPlayer 直连 `GET ?cmd=file`（Range 支持进度拖动） |
| `ui` | 界面 | Material 3；卷切换抽屉、面包屑、列表/网格、多选操作条、传输中心、设备配置 |

---

## 7. 功能范围建议（分期）

### P0 · 必做（已确认范围）
- 设备配置：IP/端口手动输入、多设备保存、一键连通性检测（调 `list_root`），支持密码哈希认证
- 文件浏览：卷容量展示、面包屑、返回上级、下拉刷新、显示隐藏文件、排序（名称/时间）、目录内搜索
- 批量操作：长按/多选，批量下载与批量删除（二次确认）
- 下载：单文件/批量下载到手机、进度通知、断点续传、完成后系统通知/打开
- 上传：从系统文件选择器上传单/多文件，进度与取消（取消时按原协议清理未完成文件）
- 删除：单文件/文件夹删除，危险路径二次确认
- 音乐试听：点音频文件后在底部试听条播放，仅保留播放/暂停、拖动进度条与关闭
- 传输中心：进行中/已完成队列、失败重试

### P1 · 提升体验
- 收藏夹/最近目录
- 目录大小统计（`cmd=dir_size`）、存储空间可视化
- 手势：左滑快捷操作、滑动返回
- 局域网自动发现（UDP 广播/mDNS 探索，需实测 X-plore 发现协议是否可用；不可用则退化为手动输入 + 扫码/粘贴）
- 平板双栏自适应（深色模式已在原型中支持）

### P2 · 可选增强
- 离线收藏（常用小文件缓存）
- 与系统「文件」App 深度集成（SAF 文档提供者）
- 局域网测速、批量操作日志
- 一键关闭 X-plore WiFi 服务（`cmd=quit`，需强确认）

---

## 8. 关键实现要点与坑

1. **上传是裸流 POST，不是 multipart**：`POST /sdcard/dir/name.jpg?cmd=file&size=23302`，Body 即文件字节。OkHttp 用 `RequestBody.create(contentType, file)` 直接上传，进度用 `RequestBody` 包装或 `CountingSink`。
2. **下载断点续传**：利用已验证的 `Range` 支持，先查本地 `.part` 文件大小，请求头 `Range: bytes=<n>-`，得到 `206` 追加写，`200` 则从头覆盖；完成后比对 `Content-Length`。注意**不要用 HEAD 探测**（服务端返回 500）。
3. **路径编码**：**逐段编码**，绝对不能把整条路径一次性 `encodeURIComponent`（会把 `/` 编成 `%2F` 导致服务端找不到文件）。
4. **超时与弱网**：服务端默认 10 秒超时；局域网跨房间/2.4G 干扰时列表请求可能超时，需自动重试 1 次 + 清晰错误提示。
5. **401 与密码**：保存 `passHash`（12 位 hex）即可，不必存明文；收到 401 弹窗输入密码并在本地保存，避免每次重输。
6. **CORS 不适用**：原生 HTTP 客户端不受 CORS 限制；若后续改做混合 Web，必须同源加载或加本地代理。
7. **只读与捐赠判断**：`read_only == true` 时隐藏所有写按钮；`hasDon == false` 时部分写操作可能返回 403 `Donation required`，需给出明确中文提示而非泛化「操作失败」。
8. **批量删除串行**：服务端是轻量 Java 服务，并发写请求建议串行+节流，避免连接池打满或设备卡顿。
9. **Root 卷保护**：`/`、`/system`、`/data`、`/proc` 等路径删除/重命名需高亮警告或默认禁用。
10. **音频直连试听**：`cmd=file` 支持 Range，ExoPlayer 可直接以 URL 播放音频并实现进度拖动，配合底部迷你试听条；`&mime=application/octet-stream` 仅用于强制下载。

---

## 9. 风险与限制

| 风险 | 影响 | 缓解措施 |
|---|---|---|
| 手机与目标设备需同一局域网 | 不在同 WiFi 时完全不可用 | 连接检测 + 清晰提示当前网络；支持多设备配置（家中/车机） |
| 设备 IP 由 DHCP 分配会变化 | 保存的地址失效 | 多设备编辑 + 局域网扫描/发现（P1）+ 失败时引导确认 X-plore 显示的 IP |
| X-plore WiFi 服务需保持运行 | 锁屏/后台被杀导致连接中断 | 首次使用说明引导；关闭电池优化提示；请求失败时提示「检查 X-plore 是否仍在运行」 |
| 服务无 HTTPS、默认无密码 | 同网段任何人可读写设备文件 | 建议在 X-plore 内设置访问密码；App 支持密码认证；报告不提供任何绕过手段 |
| 服务端并发与性能有限 | 大量小文件/并发传输慢 | 传输队列限流（并发 1~2）、列表分页/缓存 |
| 无 HEAD、OPTIONS 报错 | 常规探测手段失效 | 使用 `GET ?cmd=exists` 或 `GET ?cmd=list_root` 做连通性探测 |
| 客户端平台未定 | 影响架构与工作量 | 见下方「待确认」 |

---

## 10. 实施计划（确认后启动）

1. **协议层与 Demo 验证**：实现 `XploreApiService`，对真实地址跑通 `list_root` / `list` / `dir_size` / `exists` / `thumbnail` / `file`（Range）/ 文本读取，建立模型与错误码。
2. **核心 UI**：设备配置页 + 卷页 + 目录浏览 + 面包屑 + 多选操作条。
3. **传输引擎**：上传/下载队列、进度、断点续传、前台 Service 通知、失败重试。
4. **音乐试听与删除**：底部迷你试听条（播放/暂停 + 拖动进度）、单文件/批量删除与危险路径二次确认。
5. **打磨与真机联调**：手势、深色模式、弱网/超时/密码/只读等异常场景测试，输出可安装 APK。

---

## 11. 待你确认的问题

1. **目标平台**：只做 Android 原生（推荐），还是要 Android + iOS（Flutter）？
2. **使用形态**：独立安装 App，还是集成进现有项目（如 NewLauncher）作为一个模块？
3. **第一版范围**：按上表 P0 全套，还是先做「浏览 + 下载 + 上传」最小可用版？
4. **是否需要密码认证支持**：当前服务未设密码，是否需要 App 预留 401 密码输入与记忆功能？（建议预留）
5. **设备发现**：是否需要做局域网自动发现，还是手动输入/保存 IP 即可？
6. **UI 风格**：Material 3 标准风格，还是希望贴近某类文件管理器（如 X-plore、ES 文件浏览器、iOS Files）的视觉与交互？
7. **交付形式**：源码工程 + 可安装 APK（Android 设备可直接 `adb install -r` 测试）？

---

*说明：本报告中所有接口、返回结构、状态码与限制均来自对 `http://192.168.136.22:1111/` 的只读实测以及其公开前端脚本 `main.js` / `g.js` 的静态分析；未对目标设备执行任何写操作。*
