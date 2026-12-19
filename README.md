# RawReader

**不用 HTTP 的浏览器、建站工具与文件传输软件。**

RawReader 是一个基于自研 **RRP 协议** 的跨端网络传输与 HTML 渲染项目：它在 TCP / UDP 之上完成加密握手、网页渲染、站点托管和文件收发，用 `rr://主机:端口/路径` 取代网页地址。共享的 `core` 与 RRP 桥接/服务端/Android 客户端使用纯 Java（Gradle Groovy DSL，不含 Kotlin）；Windows 桌面壳使用 **C#（.NET 8 WinForms + WebView2）**，通过本地桥接进程复用同一套 Java RRP 核心。

---

## 为什么会有这个项目

- **可以不依赖 HTTP / 域名 / 证书**：网页、样式、脚本、图片和下载文件全部通过 RRP 取回，页面里不会发出任何 HTTP 请求；内网穿透时 FRP 只需要映射一个 TCP 或 UDP 端口，不必理解或改造 HTTP。
- **传输全程加密，并带后量子抗性**：每次连接都用 ML-KEM-768 + X25519 协商会话密钥，ML-DSA-65 + Ed25519 做身份签名，之后每一帧数据用 AES-256-GCM 加密；即使未来出现量子计算机，抓包也无法事后解密。
- **把“开服”做成客户端里的一个按钮**：Windows 和 Android 客户端都能直接建站（内置模板 或 选一个带 `main.html` 的目录），也可以只跑无界面的命令行服务端；手机还能在后台开站，当随身文件/网页服务器用。
- **证明浏览器渲染可以完全脱离 HTTP 栈**：Windows 端用 WebView2 渲染，把页面请求统一劫持到虚拟源 `https://rr.local/{route}/...`，再经本地 Java 桥接走 RRP 取回；Android 端用 `loadDataWithBaseURL` + 拦截 `rr.local` 子资源请求，渲染内核始终只跑在 RRP 上。

## 核心特性

- **自定义 RRP 协议**：20 字节固定帧头 + TLV 负载；TCP 单连接多路复用，UDP 带分片、逐片 ACK、超时重传与乱序重组的可靠层；同一站点同一端口同时监听 TCP 与 UDP。
- **后量子混合加密体系**：密钥封装用 ML-KEM-768 + X25519，签名用 ML-DSA-65 + Ed25519（Bouncy Castle 1.87 纯 Java 实现，Android/桌面桥接通吃），会话加密 AES-256-GCM，收发方向各自维护 nonce 计数器。
- **双层签名信封认证（可选）**：站点可设为“需要私钥访问”——服务端下发一次性 4096 字符随机 challenge；客户端对 challenge 做内层签名 → 把 `challenge + 内层签名 + 会话种子` 打包并用服务端公钥封装加密 → 对整段密文做外层签名；服务端依次 ①验外层签名 ②私钥解密 ③验内层签名 ④常量时间比对 challenge，全部通过才建立会话。开放模式不做身份校验，但依然全程加密。
- **浏览器风格的双端界面（形态不同）**：Windows 是原生 C# WinForms 外壳 + WebView2（标签页、地址栏、前进/后退/刷新、我的站点、凭据设置、传输），RRP 协议/加密/站点引擎由后台 Java 桥接进程执行；Android 是标签条 + 地址栏 + 底栏 + 系统 WebView，另带前台服务保活。
- **客户端内建站 + 独立命令行服务端**：快速建站使用内置模板；自定义建站选择一个目录，根目录 `main.html` 即主页，相对路径资源自动经协议取回，上传文件放在 `uploads/`；命令行 `server` 模块只跑引擎，最省内存。
- **文件传输**：基于同一会话的 `FILE_BEGIN / FILE_CHUNK / FILE_END / FILE_ACK`，32KB 分块、逐块确认、SHA-256 校验，支持进度回调。
- **密钥可视化管理**：两端设置页都有“站点凭据字典”（站点 → 客户端私钥 + 服务端公钥），内置【生成客户端密钥对】，服务端提供【复制服务端公钥】；密钥是单行文本（`RRKEY1:` 私钥 / `RRPUB1:` 公钥），方便复制粘贴。

## 工作原理一览

1. 客户端输入 `rr://192.168.1.10:9527/`（或 `rr+udp://...`），向站点发起 `HELLO`。
2. 服务端返回 `CHALLENGE`（随机 challenge、会话 ID、KEM/签名公钥、服务端签名）。
3. 客户端完成密钥封装与（需要时）签名信封，发送 `AUTH`；服务端校验通过后回 `AUTH_OK`。
4. 此后所有帧（`REQ / META / DATA / END / FILE_* / ERR`）都在 AES-256-GCM 会话中传输。
5. 服务端用 `main.html` 作为 `/` 的响应；浏览器内核随后发起的 CSS、JS、图片、`fetch()` 请求在 Windows 端进入 WebView2 的 `WebResourceRequested`（虚拟源 `https://rr.local/{route}/...`，经 stdin/stdout 行协议交给 Java `BridgeMain` 走 RRP），在 Android 端进入 `WebViewClient.shouldInterceptRequest`，统一回到 RRP 客户端取回，内核只负责排版与执行脚本。

## 项目结构

| 模块 | 说明 |
| --- | --- |
| `core/` | 纯 Java 共用库（Java 11 字节码）：`protocol` 帧编解码、`crypto` 混合后量子原语与信封、`transport`（TCP / UDP 可靠层）、`client`、`server` 引擎、`station` 站点管理、`store` 凭据/站点持久化 |
| `desktop/` | Java 17 RRP 桥接（`BridgeMain`）：给 C# 外壳提供 GET、我的站点（建站/启动/停止/密钥）、凭据字典、文件上传下载、密钥生成等命令，按站点主机:端口缓存 RRP 客户端 |
| `desktop-shell/` | Windows 原生桌面外壳（C# / .NET 8 WinForms + WebView2）：标签页、工具栏、地址栏、WebView2 资源拦截、我的站点 / 凭据设置 / 传输窗口；`build.ps1` 一键打包 |
| `app/` | Android 客户端（Java，minSdk 26 / targetSdk 35）：MainActivity、SitesActivity、SettingsActivity、TransferActivity、前台服务 StationService |
| `server/` | 命令行服务端入口：`--quick / --dir / --port / --access / --keygen / --allow / --server-key` |

## 技术栈

- **核心与构建**：Java 11（core、app）/ 17（desktop 桥接、server），Gradle 8.11.1（Groovy DSL）、Android Gradle Plugin 8.7.3；不使用 Kotlin
- **Windows 外壳**：C# / .NET 8 WinForms + Microsoft.Web.WebView2（Chromium 内核由系统 WebView2 Runtime 提供）；发布包自带 .NET 自包含运行时与裁剪后的 Java 运行时
- **密码学**：Bouncy Castle 1.87（`bcprov-jdk18on`）的 ML-KEM-768、ML-DSA-65、X25519、Ed25519，配合 JDK/Android 自带 AES-GCM 与 HKDF-SHA256
- **浏览器内核**：Windows 使用 WebView2 Runtime（Win11 内置，Win10 通常随 Edge 安装）；Android 使用系统 WebView
- **跨端复用**：`core` 以本地模块依赖 `implementation project(':core')` 同时被桌面桥接、Android 端、服务端引用

## 适用场景

- 家庭服务器 / NAS / 内网小主机：通过 FRP 把端口暴露出去即可用 `rr://` 域名访问自建页面、互传文件，不用配域名和证书
- 手机与电脑之间的临时建站、文件共享（Android 前台服务可后台开站）
- 想尝试后量子密码、自定义传输协议与非 HTTP 渲染架构的开发者
- 说明：RawReader **不是**通用 Web 浏览器，不解析 HTTP/HTTPS 互联网站点，只面向 RRP 站点与自建服务

## 快速开始

- 建站与使用：[SITE-BUILD.md](SITE-BUILD.md)（快速/自定义建站、命令行建站、密钥配置、FRP 映射、构建打包、协议速查、FAQ）
- 发布校验信息：[GITHUB_RELEASE.md](GITHUB_RELEASE.md)（产物 SHA-256、APK/EXE 签名公钥与签名步骤）

```bat
:: 在项目根目录
powershell -ExecutionPolicy Bypass -File desktop-shell\build.ps1   → desktop-shell\publish\RawReader.Desktop.exe（C# 外壳 + Java RRP 桥接）
gradlew.bat :desktop:bridgeDist    → desktop\build\install\desktop\lib\rawreader-desktop.jar（Java 桥接）
gradlew.bat :app:assembleDebug     → app\build\outputs\apk\debug\app-debug.apk
gradlew.bat :app:assembleRelease   → app\build\outputs\apk\release\app-release.apk（仅 v2 签名）
gradlew.bat :server:installDist    → server\build\install\server\bin\server.bat
```

> 本地构建提示：Gradle 缓存默认放在项目内 `.gradle-home\`（wrapper 已指向腾讯镜像），Android SDK 通过 `local.properties` 的 `sdk.dir` 指定；没有 Android SDK 时 `settings.gradle` 会自动跳过 `:app`，仍可构建 `desktop` 与 `server`。Windows 外壳构建需要 .NET 8 SDK（或更高版本 SDK）与 JDK 17+（用于 `jlink`）；首次 `dotnet publish` 会通过 NuGet 还原 WebView2 包。签名用的 `keystore.properties` 与密钥库不入库，模板见 `keystore.properties.example`。
