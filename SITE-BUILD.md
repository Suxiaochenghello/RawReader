# RawReader 建站指南（RRP 协议）

RawReader 用自定义的 **RRP 协议** 取代 HTTP：页面、样式、脚本、图片、文件全部通过 `rr://` 地址取回，握手用后量子混合算法（ML-KEM-768 + X25519、ML-DSA-65 + Ed25519），之后每一帧数据都用 AES-256-GCM 加密。同一个站点同时监听 TCP 与 UDP（同一端口号），**FRP 只需要映射端口，不需要域名、证书，也不解析 HTTP**。

---

## 1. 站点目录约定

```
mysite/                     ← 站点根目录（自定义建站时选的就是它）
├── main.html               ← 必填，网站主页；访问 rr://主机:端口/ 返回它
├── style.css / app.js / logo.png …
├── sub/
│   └── index.html          ← 访问 /sub/ 时默认返回
└── uploads/                ← 客户端上传的文件落在这里，访问 /uploads/文件名
```

- `/` 固定映射到根目录的 `main.html`；`/sub/` 这类以 `/` 结尾的路径映射到该目录的 `index.html`。
- 页面里的相对路径、绝对路径、`fetch()` 请求都会被浏览器外壳拦截，转成 RRP 请求，由 core 统一取回；**不会发出任何 HTTP 请求**，外部 http/https 资源会被直接拦截。
- MIME 按扩展名自动识别（html/css/js/json/svg/png/jpg/webp/wasm/woff2/mp4/pdf/zip 等，内置在 `core` 的 `Mime` 类），未知类型按 `application/octet-stream`。
- 路径穿越（`../`）会被拦截返回 403；不存在的文件返回内置 404 页面。
- 简单动态接口：`fetch('/api/data.json')` 指向站点内的 JSON 文件即可；需要更复杂的后端时，可在 `core` 的 `ServerEngine` 基础上扩展路由（`handleRequest` 是唯一入口）。
- 上传接口：`FILE_BEGIN(路径,大小,SHA-256) → FILE_CHUNK×N → FILE_END`，服务端逐块确认并校验，文件只能写到站点目录的 `uploads/` 下，同名覆盖。

---

## 2. 方式一：客户端内建站（Windows 桌面端 / Android）

两端都用 core 里的同一个 `ServerEngine`，界面只是外壳；启动后立即在同一端口上同时监听 TCP 与 UDP。

### 2.1 Windows 桌面端

入口：发布版 `RawReader-windows-x64\RawReader.Desktop.exe`（开发构建：`powershell -ExecutionPolicy Bypass -File desktop-shell\build.ps1` 后运行 `desktop-shell\publish\RawReader.Desktop.exe`）。

1. 右上角 **【我的站点】**。
2. **快速建站**：点【快速建站…】→ 填站点名、端口（默认 9527）、是否“需要私钥访问” → 自动在 `%APPDATA%\RawReader\sites\<站点名>-<时间戳>\` 生成内置模板 `main.html` 并保存；随后自动尝试启动。
3. **自定义建站**：点【自定义建站…】→ 选择目录（根目录必须有 `main.html`）→ 填名称、端口、访问模式 → 自动启动。
4. 启动后弹窗显示：
   - 本机地址 `rr://127.0.0.1:<端口>/`
   - 局域网地址 `rr://<本机IP>:<端口>/`（UDP 写法把前缀换成 `rr+udp://`）
   - 也可随时点【复制访问地址】。
5. 修改配置（名称/端口/访问模式/允许的客户端公钥）后点【保存修改】；如果站点正在运行会自动重启生效。
6. 【停止】关闭引擎；【删除】只删配置，不动站点目录里的文件。

桌面端应用数据都在 `%APPDATA%\RawReader\`：`stations.properties`（站点配置）、`credentials.properties`（凭据字典）、`sites\`（快速建站目录）、`WebView2\`（WebView2 用户数据与缓存）。Windows 外壳是 C# WinForms + WebView2，RRP 协议由随包的 Java 桥接进程（`bridge\rawreader-desktop.jar` + `runtime\`）执行；渲染内核由系统 WebView2 Runtime 提供（Win11 内置，Win10 通常随 Edge 已装）。

### 2.2 Android 端

安装 `app/build/outputs/apk/debug/app-debug.apk`（或自行签名的 release 包），底部点 **【站点】**：

1. **快速建站**：填名称、端口、是否“需要私钥访问” → 模板写到应用专属目录 `.../files/sites/`（或外部专属目录）下的 `<站点名>/main.html`。用系统文件管理器/电脑共享可直接编辑它，然后重新访问。
2. **自定义建站**：填一个**本应用能读取的目录绝对路径**，根目录需有 `main.html`。受 Android 10+ 分区存储限制，建议先放在应用专属目录（对话框里已预填默认路径），再把网页文件拷进去。
3. 点【启动】：站点在后台以前台服务 + 常驻通知运行（尽量避免被系统杀后台），通知和页面信息里显示 `rr://<局域网IP>:<端口>/`；点【复制地址】可复制 TCP/UDP 两种写法。
4. 需要私钥访问时：把客户端公钥每行一个粘到“允许的客户端公钥”输入框，点【保存】，再启动（运行中会先停后启）。
5. 修改配置 → 【保存】；【停止】关闭引擎；没有运行中的站点时前台服务会自动退出。

Android 应用数据在 `/data/data/com.rawreader.app/files/`（`stations.properties`、`credentials.properties`）。

---

## 3. 方式二：命令行建站（`server` 模块，最省资源）

只跑服务端引擎、不启动任何图形界面，适合长期挂在服务器 / 小主机 / 后台计划任务上。

### 3.1 构建

```bat
gradlew.bat :server:installDist
```

产物：`server\build\install\server\`，启动脚本 `bin\server.bat`（Windows）和 `bin\server`（Linux/macOS，需 JRE 17+）。

### 3.2 快速建站（内置模板）

```bat
cd server\build\install\server
bin\server.bat --quick 我的站点 --port 9527 --sites D:\rawreader-sites
```

- 会在 `D:\rawreader-sites\我的站点\` 生成 `main.html`（已存在则复用），然后启动 TCP+UDP 服务。
- 首次运行会在当前目录生成服务端密钥 `server-key.txt` 与公钥 `server-key.txt.pub`。

### 3.3 自定义建站（已有目录）

```bat
bin\server.bat --dir D:\mysite --port 9527 --access open
```

`D:\mysite\main.html` 必须是已存在的文件。站点里的所有文件直接对外提供。

### 3.4 全部参数

| 参数 | 说明 |
| --- | --- |
| `--dir <目录>` | 自定义站点根目录（根下需有 `main.html`） |
| `--quick <站点名>` | 用内置模板快速建站；`--sites <目录>` 指定存放根（默认 `./sites`） |
| `--port <端口>` | 监听端口，默认 `9527`；TCP 与 UDP 使用同一端口号 |
| `--bind <地址>` | 绑定网卡，默认 `0.0.0.0` |
| `--access open\|key` | `open`：开放访问（仍全程加密）；`key`：需要已登记私钥的客户端 |
| `--server-key <文件>` | 服务端私钥（`RRKEY1:…`）；不指定则读取/生成当前目录 `server-key.txt` |
| `--allow <公钥文件>` | 允许访问的客户端公钥（`RRPUB1:…`，一行一个），可重复；`key` 模式必填 |
| `--keygen <文件名>` | 只生成密钥对：`<文件名>`（私钥）与 `<文件名>.pub`（公钥），不启动服务 |
| `--help` | 显示帮助 |

### 3.5 后台常驻示例

Windows（计划任务，开机自启、隐藏窗口）：

```bat
schtasks /Create /TN RawReaderSite /SC ONSTART /RL HIGHEST /TR "\"D:\rawreader\server\build\install\server\bin\server.bat\" --dir D:\mysite --port 9527 --server-key D:\rawreader\server-key.txt --access key --allow D:\rawreader\allow.txt"
```

Linux systemd（`/etc/systemd/system/rawreader.service`）：

```ini
[Unit]
Description=RawReader RRP site server
After=network.target

[Service]
WorkingDirectory=/opt/rawreader/server
ExecStart=/opt/rawreader/server/lib/../bin/server --dir /opt/site --port 9527 --server-key /opt/rawreader/server-key.txt --access key --allow /opt/rawreader/allow.txt
Restart=always

[Install]
WantedBy=multi-user.target
```

---

## 4. 访问控制与密钥

### 4.1 两种访问模式

- **开放访问（open）**：客户端匿名即可访问。握手仍然执行混合 KEM 协商会话密钥，**之后所有帧都加密**，只是不做客户端身份校验。
- **需要私钥访问（key）**：服务端必须持有服务端私钥且至少配置一个允许的客户端公钥。流程如下（对应 core 的 `AuthEnvelope`）：
  1. 客户端发 `HELLO`，服务端生成 **4096 字符随机字符串 challenge**（一次性、用完即作废），连同会话 ID、服务端 KEM/签名公钥、服务端对 challenge 的签名，一起发回 `CHALLENGE`。
  2. 客户端校验服务端签名（若凭据里填了服务端公钥，还会比对钉住的公钥是否一致）。
  3. 客户端：用**客户端私钥**对 challenge 做内层签名 → 把 `challenge + 内层签名 + 32 字节随机会话种子` 打包 → 用**服务端公钥**做混合 KEM 封装出会话密钥并用 AES-256-GCM 加密该包 → 对整段密文再做一次**外层签名** → 发 `AUTH`。
  4. 服务端：① 用该 `keyId` 对应的**客户端公钥验外层签名** → ② 用**服务端私钥解封装、解密** → ③ 用客户端公钥**验内层签名** → ④ 把解出的 challenge 与最初发出的做**常量时间比对**。四步全过发送 `AUTH_OK`，任一步失败统一回 `auth failed` 并断开。
  5. 通过后双方用 `HKDF(共享密钥 || 会话种子) → 会话密钥`，之后每一帧 AES-256-GCM 加密（帧头作 AAD，收发方向各自维护 nonce 计数器）。

### 4.2 key 模式手工配置（客户端内建站 + 客户端访问）

1. 开服端：建站时勾选“需要私钥访问”，或命令行 `--access key`。
2. **客户端生成密钥对**：打开【设置】（Android 底部【设置】/桌面右上角【凭据设置】）→ 点【生成客户端密钥对】→ 私钥自动填入、下方显示“你的客户端公钥（`RRPUB1:…`）”→ 点【保存】；点【复制公钥】。
3. **服务端登记客户端公钥**：把复制的 `RRPUB1:…` 粘到“我的站点”的 **允许的客户端公钥** 输入框（一行一个）→ 点【保存】/【保存修改】（运行中会自动重启）。命令行则写入 `allow.txt` 一行一个，用 `--allow allow.txt` 启动。
4. **客户端登记服务端公钥**：开服端点【复制服务端公钥】（桌面“我的站点 → 复制服务端公钥”；Android 同按钮；命令行看启动输出或 `server-key.txt.pub`）→ 填到客户端【设置】里对应站点的“服务端公钥”输入框 → 保存。
5. 访问 `rr://主机:端口/`（或 `rr+udp://主机:端口/`）即可。

### 4.3 客户端凭据字典

【设置 / 凭据设置】里每一行就是字典的一条记录，按 `主机:端口` 匹配（`rr://` 和 `rr+udp://` 都会命中同一条）：

| 字段 | 内容 | 何时需要 |
| --- | --- | --- |
| 名称 | 备注，方便识别 | 随意 |
| 站点地址 | `rr://主机:端口/` 或 `rr+udp://主机:端口/` | 必填 |
| 客户端私钥 | `RRKEY1:…`（设置页【生成客户端密钥对】得到） | 访问 key 模式站点时必填；open 模式留空 |
| 服务端公钥 | `RRPUB1:…`（开服端【复制服务端公钥】） | 建议填；不填也能访问，但无法钉住/校验服务端身份 |

> 私钥只保存在本机应用数据目录（桌面 `%APPDATA%\RawReader\credentials.properties`，Android 应用私有目录），不要发给别人；公钥可以随便发。

---

## 5. 访问站点

- 地址写法：
  - `rr://主机:端口/路径` → 默认 **TCP** 传输
  - `rr+tcp://主机:端口/路径` → 同 `rr://`
  - `rr+udp://主机:端口/路径` → **UDP** 传输（每帧分片 + 逐片确认 + 超时重传 + 乱序重组）
- 桌面端：地址栏输入回车（`rr://` 可省略，直接写 `主机:端口/路径` 也行）；顶部标签可多开、弹窗链接自动转新标签；右键菜单有后退/前进/刷新/复制页面地址；【传输】里用当前标签页的站点的会话下载/上传文件。
- Android：顶部标签条（长按标签关闭）、地址栏、底部 ◀ ▶ ↻ 站点 传输 设置；页面内链接、`fetch`、图片、脚本全部经 RRP 取回。
- 起始页是内置 `data:` 页面，不走网络协议，不用管。

---

## 6. FRP 端口映射

同一个本地端口同时支持 TCP 与 UDP，FRP（frpc）把两条映射到**同一个远程端口号**即可，客户端用域名/IP + 该远程端口：

```toml
serverAddr = "frp.example.com"
serverPort = 7000
auth.method = "token"
auth.token = "你的token"

[[proxies]]
name = "rawreader-tcp"
type = "tcp"
localIP = "127.0.0.1"
localPort = 9527
remotePort = 19527

[[proxies]]
name = "rawreader-udp"
type = "udp"
localIP = "127.0.0.1"
localPort = 9527
remotePort = 19527
```

- 只映射 TCP 也可以：客户端用 `rr://frp域名:19527/`。
- 想走 UDP：客户端写 `rr+udp://frp域名:19527/`（需 UDP 映射生效，且 FRP 服务端没有丢 UDP 包；丢包严重时切回 TCP）。
- 防火墙/安全组要放行本地 `9527/tcp` 与 `9527/udp`（或你改的端口）。
- 客户端连 FRP 地址时，凭据字典里的“站点地址”按 `frp域名:19527` 匹配即可（与局域网地址不同就再加一条凭据）。

---

## 7. 构建、打包与工程结构

工具链：Gradle 8.11.1（wrapper 已配置腾讯镜像）、Android Gradle Plugin 8.7.3、Java 源码/字节码 11（core、app）/17（desktop 桥接、server）、本机 JDK 21（`gradle.properties` 的 `org.gradle.java.home`）、Bouncy Castle 1.87；Windows 外壳为 C# / .NET 8 WinForms + Microsoft.Web.WebView2 1.0.2903.40（`desktop-shell/RawReader.Desktop.csproj`）。不使用 Kotlin，Gradle 全部 Groovy DSL。

| 操作 | 指令 | 产物 |
| --- | --- | --- |
| Windows 客户端 | `powershell -ExecutionPolicy Bypass -File desktop-shell\build.ps1` | `desktop-shell\publish\RawReader.Desktop.exe`（C# 外壳 + `bridge\` Java 桥接 + `runtime\` 裁剪 JRE；自带 .NET 8 运行时，需系统有 WebView2 Runtime） |
| Android Debug APK | `gradlew.bat :app:assembleDebug` | `app\build\outputs\apk\debug\app-debug.apk` |
| Android Release APK（v2 已签名） | `gradlew.bat :app:assembleRelease` | `app\build\outputs\apk\release\app-release.apk` |
| 命令行服务端 | `gradlew.bat :server:installDist` | `server\build\install\server\bin\server.bat` |
| Java 桥接构建 | `gradlew.bat :desktop:bridgeDist` | `desktop\build\install\desktop\lib\rawreader-desktop.jar` |

- 缓存与 SDK 位置：Gradle 缓存/Wrapper 发行包在项目 `.gradle-home\`（wrapper 脚本自动设 `GRADLE_USER_HOME`）；Android SDK（cmdline-tools、platform-tools、platforms;android-35、build-tools;35.0.0）在项目 `.android-sdk\`，`local.properties` 指向它；JDK 使用本机 `F:/IDE/jdk-21.0.13+9`。没有 Android SDK 的机器上 `settings.gradle` 会自动跳过 `:app`，仍可正常构建 `desktop` 与 `server`。
- **APK 签名**：`app/build.gradle` 的 `signingConfigs.release` 读取根目录 `keystore.properties`（`storeFile`、`storePassword`、`keyAlias`、`keyPassword`；模板见 `keystore.properties.example`，`keystore.properties` 与密钥库文件不入库），并显式设置 `enableV1Signing=false / enableV2Signing=true / enableV3Signing=false`，即只输出 **APK Signature Scheme v2** 签名（minSdk 26 只需 v2 及以上，不需要 v1）。密钥库可自行生成，例如：`keytool -genkeypair -storetype PKCS12 -alias rawreader -keyalg RSA -keysize 3072 -validity 10000 -keystore <文件>.jks`；构建后用 `apksigner verify --verbose app-release.apk` 检查，看到 `Verified using v2 scheme: true`。未提供 `keystore.properties` 时 release 会自动输出未签名包 `app-release-unsigned.apk`。**务必备份密钥库与口令，丢了以后同包名应用无法覆盖升级。**
- **桌面架构（C# 外壳 + Java 桥接 + WebView2）**：`desktop-shell\build.ps1` 先构建 Java 桥接（`:desktop:installDist` → `rawreader-desktop.jar` + core/bcprov），用 JDK `jlink` 生成 `publish\runtime\`，再 `dotnet publish` 自包含发布 C# WinForms 外壳并合并为 `publish\`。运行时不使用 HTTP：WebView2 的 `WebResourceRequested` 把 `https://rr.local/{route}/...` 转成对 Java 桥接进程 `BridgeMain` 的行协议命令（`GET <b64(url)>`），桥接通过 `RrpClient` 走 RRP 取回资源；我的站点、凭据字典、上传下载也走同一 stdin/stdout 协议；`%APPDATA%\RawReader\` 与 Android/命令行共用存储布局。
- 工程结构：`core/`（纯 Java，协议/加密/传输/引擎/站点管理，共用）、`desktop/`（Java 17 RRP 桥接 `BridgeMain`）、`desktop-shell/`（C# WinForms + WebView2 外壳：MainForm、SitesForm、CredentialsForm、TransferForm、BridgeClient）、`server/`（CLI 入口）、`app/`（Android：MainActivity、SitesActivity、SettingsActivity、TransferActivity、前台服务 StationService）。

---

## 8. 协议速查（排查用）

- 帧：20 字节头（`RRP1` + 版本 + 类型 + 标志 + `streamId` + `seq` + 负载长度）+ 负载；加密标志置位时负载为 AES-256-GCM 密文（16 字节 tag），帧头作 AAD。
- 类型：`HELLO(1) CHALLENGE(2) AUTH(3) AUTH_OK(4) ERR(5) REQ(6) META(7) DATA(8) END(9) PING(10) PONG(11) FILE_BEGIN(20) FILE_CHUNK(21) FILE_END(22) FILE_ACK(23)`。
- `REQ`：`GET + 路径`（UTF-8 明文路径）；`META`：状态码 + MIME + 长度 + sha；`DATA`：32KB 分块；`END` 收尾。
- `ERR`：错误文本，握手失败时为明文，会话中为加密帧。
- UDP 承载：每个 RRP 帧拆成 ≤1100 字节分片，数据报头 16 字节（`RU` + 版本 + 种类 + session + frameSeq + fragIndex + fragCount）；每片独立 ACK，超时 600ms、最多重试 8 次；`frameSeq` 每帧递增一次。

---

## 9. 常见问题

- **启动失败提示“私钥访问模式至少需要配置一个客户端公钥”**：key 模式必须先在“允许的客户端公钥”里粘至少一个 `RRPUB1:…` 并保存；只勾了“需要私钥访问”没填公钥会报这个。
- **页面显示 auth failed**：客户端没有对应站点的私钥，或服务端允许列表里没有这个客户端公钥，或站点地址的 `主机:端口` 和凭据里填的不一致。核对后重新加载；服务端改了允许列表要点【保存】重启站点。
- **页面显示“服务端公钥与设置里的凭据不匹配”**：服务端重新生成过密钥（换了 `server-key.txt`），把新的服务端公钥更新到客户端凭据里。
- **页面显示连接失败/超时**：检查端口、防火墙、FRP 映射；UDP 不通时把地址从 `rr+udp://` 换成 `rr://`。
- **Android 选不到自定义目录 / 启动报目录或 main.html 不存在**：分区存储限制，把站点放到应用专属目录（自定义建站对话框预填的路径），或用快速建站后编辑 `main.html`。
- **桌面端启动失败/空白页**：确认整个 `RawReader-windows-x64\` 目录完整（`RawReader.Desktop.exe` 与 `bridge\`、`runtime\` 必须在一起，不能只复制 exe）；系统需要 WebView2 Runtime（Win11 内置；Win10 可安装 Microsoft Edge WebView2 Runtime）。若提示找不到 Java 桥接，检查 `bridge\rawreader-desktop.jar` 与 `bridge\lib\*.jar` 是否齐全。
- **Android 后台站点被杀**：系统省电策略会限制后台；已在“设置 → 电池”里把 RawReader 设为不受限制可更稳。
- **改了允许列表但没生效**：客户端内建站保存时会自动停再启；命令行版需要 Ctrl+C 后重新启动。
- **UDP 为什么慢**：当前 UDP 可靠层是逐片停等确认（实现简单、易穿透 FRP）；局域网/普通 FRP 下可用，追求吞吐请用 TCP（`rr://`）。
