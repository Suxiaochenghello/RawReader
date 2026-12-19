# RawReader v1.0.0 · GitHub Release 发布说明

RawReader 是一个兼容 **TCP / UDP** 的自定义协议网络传输与 HTML 渲染软件：共享的 RRP 核心/桥接/服务端/Android 客户端使用 Java + Gradle（Groovy DSL，不含 Kotlin），Windows 桌面外壳使用 C#（.NET 8 WinForms + WebView2）并通过本地 Java 桥接进程复用同一套 `core`。

- **自定义 RRP 协议取代 HTTP**：地址形如 `rr://主机:端口/路径`（TCP）或 `rr+udp://主机:端口/路径`（UDP），页面与资源全部经协议取回，不发 HTTP 请求
- **后量子混合加密**：ML-KEM-768 + X25519 协商会话密钥，ML-DSA-65 + Ed25519 签名；握手后逐帧 AES-256-GCM
- **访问控制**：站点可选开放访问或“需要私钥访问”——服务端下发 4096 字符随机 challenge，客户端内层签名 → 用服务端公钥封装加密 → 外层签名密文；服务端依次验外层签名、解密、验内层签名、常量时间比对 challenge
- **两端均可建站**：快速建站（内置模板）或自定义目录（根目录 `main.html` 作为主页）；Android 用前台服务保活；另有纯命令行 `server` 模块更省资源
- **浏览器风格界面**：Windows 为原生 C# WinForms 外壳 + WebView2（标签页、地址栏、前进/后退/刷新、我的站点、凭据设置、传输；页面经 `https://rr.local/{route}/...` 虚拟源拦截后由 Java 桥接走 RRP）；Android 为 WebView 拦截 `rr.local` + 标签条/地址栏/底栏
- **文件传输**：分块 + SHA-256 校验，上传文件落入站点 `uploads/`

<sub>仓库地址：`https://github.com/Suxiaochenghello/RawReader`</sub>

---

## 下载

| 附件 | 说明 | 大小 | SHA-256 |
| --- | --- | --- | --- |
| `RawReader-windows-x64-1.0.0.zip` | Windows 10/11 x64 客户端，C# 原生外壳 + WebView2，解压即用（含 .NET 8 与 Java 运行时；需系统 WebView2 Runtime，Win11 内置） | 104,787,166 字节（约 100MB） | `c869d95b0080f677e2d873aaae63fc480ff51f1d43b446c39be42f643139d87f` |
| `RawReader-android-v1.0.0.apk` | Android 8.0+（minSdk 26）客户端，**APK Signature Scheme v2** 已签名 | 2,292,461 字节（约 2.19MB） | `b61a45602c54a547c1007b08ad62999c861837d946eb87392de8e07f7d1cbdad` |
| `RawReader-server-1.0.0.zip` | 可选：纯命令行服务端（建站 + 文件托管），需 JRE 17+ | 6,221,504 字节 | `698cbb685881eeb68a81aa63a8f6c3dc00ac60d9a5d84de1b8baa6c707e19d7f` |
| `RawReader-certificates-1.0.0.zip` | 签名证书 / 公钥文件集合（`.pem` 与 `.cer`） | 5,357 字节 | `44e38da80279495119e0529c5429d91036a46f3255156507af488c277a0a2472` |
| `SHA256SUMS.txt` | 以上附件的 SHA-256 清单 | — | 见下文 |

> **重要**：`RawReader-windows-x64-1.0.0.zip` 解压后请保留整个 `RawReader-windows-x64\` 目录结构（`RawReader.Desktop.exe` + `bridge\` + `runtime\` + .NET 运行库文件必须在一起），不要只复制 exe。

---

## 校验信息

### 1. 文件哈希（SHA-256）

```
c869d95b0080f677e2d873aaae63fc480ff51f1d43b446c39be42f643139d87f  RawReader-windows-x64-1.0.0.zip
b61a45602c54a547c1007b08ad62999c861837d946eb87392de8e07f7d1cbdad  RawReader-android-v1.0.0.apk
698cbb685881eeb68a81aa63a8f6c3dc00ac60d9a5d84de1b8baa6c707e19d7f  RawReader-server-1.0.0.zip
44e38da80279495119e0529c5429d91036a46f3255156507af488c277a0a2472  RawReader-certificates-1.0.0.zip

# Windows 包内已签名的启动器（解压后文件）
7470f141704bcabf8716b15226948fe8ce491ed94692a94dc731337f37583712  RawReader-windows-x64/RawReader.Desktop.exe
```

校验命令：

```powershell
# Windows（PowerShell）
Get-FileHash .\RawReader-windows-x64-1.0.0.zip, .\RawReader-android-v1.0.0.apk -Algorithm SHA256 | Format-List Path, Hash
```

```bash
# Linux / macOS
sha256sum -c SHA256SUMS.txt
```

### 2. Android APK 签名公钥（APK Signature Scheme v2）

| 项 | 值 |
| --- | --- |
| 签名方案 | APK Signature Scheme **v2**（v1 / v3 / v4 均为 false） |
| 签名者 DN | `CN=RawReader, OU=Personal, O=RawReader, L=Local, ST=Local, C=CN` |
| 密钥算法 | RSA 3072（自签名证书） |
| 证书 SHA-256 指纹 | `8b761aacc31ed0af974eecd7b6557f485c4917254a24123311846f5b29b624ed` |
| 公钥（SubjectPublicKeyInfo DER）SHA-256 | `2ab0fad95777845ee64adb40ee1e51b696125f68435b6298cf7091627384030d` |
| 证书有效期 | 2026-12-18 → 2054-05-05（10000 天） |
| 证书文件 | `certificates/apk-signing-cert.pem`、`certificates/apk-signing-cert.cer` |

校验命令（Android SDK build-tools 里的 `apksigner`）：

```bash
apksigner verify --verbose --print-certs RawReader-android-v1.0.0.apk
```

应看到：

```
Verifies
Verified using v1 scheme (JAR signing): false
Verified using v2 scheme (APK Signature Scheme v2): true
Signer #1 certificate DN: CN=RawReader, OU=Personal, O=RawReader, L=Local, ST=Local, C=CN
Signer #1 certificate SHA-256 digest: 8b761aacc31ed0af974eecd7b6557f485c4917254a24123311846f5b29b624ed
Signer #1 public key SHA-256 digest: 2ab0fad95777845ee64adb40ee1e51b696125f68435b6298cf7091627384030d
```

或用 `openssl` 直接看证书指纹：

```bash
openssl x509 -in certificates/apk-signing-cert.pem -noout -fingerprint -sha256 -subject -dates
```

### 3. Windows EXE 签名公钥（Authenticode，自签名证书）

| 项 | 值 |
| --- | --- |
| 签名类型 | Authenticode（PE 嵌入式签名），摘要算法 SHA-256 |
| 签名对象 | `RawReader-windows-x64\RawReader.Desktop.exe`（C# WinForms 启动器） |
| 签名者 | `CN=RawReader`（**自签名**，issuer 同为 `CN=RawReader`） |
| 证书 SHA-1 指纹（Thumbprint） | `43A10F4D57251420081F2D2287B86C2A50A8F0D7` |
| 证书 SHA-256 指纹 | `8c5c5f970111e43078da9bee5e6ab4dccff91a55d6d03a0bc49205cd54dfeb0d` |
| 公钥（SubjectPublicKeyInfo DER）SHA-256 | `e8e2c023d6e62fca0ed8f265009c0cf013020d749bcb80107a4834d92436a8a4` |
| 证书序列号 | `6A4741E04010DEB9480E618750A77626` |
| 证书有效期 | 2026-12-18 → 2036-12-18（10 年） |
| 证书 / 公钥文件 | `certificates/windows-codesign-cert.pem`、`certificates/windows-codesign-cert.cer` |

> **关于“未知发布者”**：该证书是自签名证书，未受 Windows 系统信任链信任。`Get-AuthenticodeSignature` 会显示 `Status: UnknownError`（证书链不被信任），但 `SignatureType: Authenticode` 与签名者证书都存在、文件未被篡改。请以 **SHA-256 哈希** 为准校验；如果希望系统显示“有效”，可在信任该证书的前提下把 `windows-codesign-cert.cer` 导入“受信任的根证书颁发机构”（风险自负），或等后续使用正规代码签名证书重签。
>
> 另外，自定义 Authenticode 签名只覆盖启动器 `RawReader.Desktop.exe`；`bridge\*.jar`、`runtime\`、.NET 运行库等文件不在该签名覆盖范围内（包内其余 EXE 为 .NET / OpenJDK 官方已签名文件），整包完整性请用 zip 的 SHA-256 校验。

校验命令（Windows PowerShell）：

```powershell
Get-AuthenticodeSignature .\RawReader-windows-x64\RawReader.Desktop.exe |
  Format-List Status, SignatureType, @{n='Signer';e={$_.SignerCertificate.Subject}}, @{n='Thumbprint';e={$_.SignerCertificate.Thumbprint}}
```

应看到 `SignatureType : Authenticode`、`Signer : CN=RawReader`、`Thumbprint : 43A10F4D57251420081F2D2287B86C2A50A8F0D7`。

用 `openssl` 查看证书与公钥指纹：

```bash
openssl x509 -in certificates/windows-codesign-cert.pem -noout -fingerprint -sha256 -subject -issuer -dates
openssl x509 -in certificates/windows-codesign-cert.pem -pubkey -noout | openssl pkey -pubin -outform DER | openssl dgst -sha256
```

---

## 安装与使用

### Windows 客户端（推荐）

1. 解压 `RawReader-windows-x64-1.0.0.zip` 到任意目录（保持文件夹完整，不要单独拿出 exe）。
2. 运行 `RawReader-windows-x64\RawReader.Desktop.exe`（C# 原生外壳）。首次启动使用系统 WebView2 Runtime 渲染，RRP 由随包的 Java 桥接进程处理；无需另装 .NET 或 JRE。
3. 右上角【我的站点】→【快速建站…】或【自定义建站…】→ 启动；浏览器地址栏输入 `rr://127.0.0.1:9527/` 或局域网/FRP 地址。
4. 需要“私钥才能访问”的站点：【凭据设置】生成客户端密钥对，把客户端公钥给服务端允许列表；把服务端公钥填回客户端凭据。
5. 建站、FRP、密钥配置完整说明见包内 `SITE-BUILD.md`。

### Android 客户端

1. 把 `RawReader-android-v1.0.0.apk` 传到手机安装（需允许安装未知来源应用；Android 8.0+）。
2. 打开后顶部地址栏输入 `rr://主机:端口/`（UDP 用 `rr+udp://`）；底部【站点】可快速/自定义建站并后台运行；【设置】管理站点凭据字典与密钥生成；【传输】上传下载。
3. APK 使用系统自带 Android System WebView 渲染页面（无需额外下载内核）。

### 命令行服务端（可选）

```bat
:: 解压 RawReader-server-1.0.0.zip 后
bin\server.bat --help
bin\server.bat --quick 我的站点 --port 9527 --sites D:\sites
bin\server.bat --dir D:\mysite --port 9527 --access key --allow allow.txt
```

---

## 如何给 APK 与 EXE 签名（复现 / 重新发布）

### A. APK 签名（v2）

1. 生成密钥库（一次即可，务必备份）：

```bash
keytool -genkeypair -v -storetype PKCS12 -keystore key/apk/rawreader-release.jks \
  -alias rawreader -keyalg RSA -keysize 3072 -validity 10000
```

2. 在仓库根目录写 `keystore.properties`（示例见 `keystore.properties.example`）：

```properties
storeFile=key/apk/rawreader-release.jks
storePassword=你的密钥库口令
keyAlias=rawreader
keyPassword=你的密钥口令
```

3. 构建并签名（`app/build.gradle` 已配置 `enableV1Signing=false`、`enableV2Signing=true`、`enableV3Signing=false`）：

```bat
gradlew.bat :app:assembleRelease
:: 产物：app\build\outputs\apk\release\app-release.apk（仅 v2 签名）
```

也可以手动签（已有未签名包时）：

```bash
apksigner sign --ks key/apk/rawreader-release.jks --ks-key-alias rawreader \
  --ks-pass pass:你的口令 --key-pass pass:你的口令 \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled false \
  --out RawReader-android-v1.0.0.apk app-release-unsigned.apk

apksigner verify --verbose --print-certs RawReader-android-v1.0.0.apk
```

> `apksigner` 在 Android SDK `build-tools/<版本>/` 下；没有 `keystore.properties` 时 Gradle 会自动退化为输出未签名包 `app-release-unsigned.apk`。minSdk 26 的设备只支持 v2 及以上，关闭 v1 没有问题。

### B. EXE 签名（Authenticode）

`dotnet publish` 生成的 C# 外壳 `RawReader.Desktop.exe` 是启动器，直接对该 exe 签名即可（**不要**对目录里的 DLL/JAR 逐个签；包内其余 EXE 已由 .NET / OpenJDK 官方签名）。

方式一：有正规代码签名证书（推荐正式发布）——用 Windows SDK 的 `signtool`（需在仓库外/本机已装）：

```bat
signtool sign /fd sha256 /td sha256 /tr http://timestamp.digicert.com ^
  /f mycodesign.pfx /p 证书口令 RawReader-windows-x64\RawReader.Desktop.exe
signtool verify /pa /v RawReader-windows-x64\RawReader.Desktop.exe
```

方式二：自签名证书（本次发布所用的方式）：

```powershell
# 1) 生成代码签名证书（临时进入当前用户证书存储）
$cert = New-SelfSignedCertificate -Type CodeSigningCert -Subject 'CN=RawReader' `
  -KeyAlgorithm RSA -KeyLength 3072 -HashAlgorithm SHA256 `
  -CertStoreLocation 'Cert:\CurrentUser\My' -KeyExportPolicy Exportable `
  -NotAfter (Get-Date).AddYears(10)

# 2) 导出公钥证书与 PFX 私钥备份（口令自己输入）
Export-Certificate -Cert $cert -FilePath .\windows-codesign-cert.cer
Export-PfxCertificate -Cert $cert -FilePath .\rawreader-codesign.pfx -Password (Read-Host -AsSecureString)

# 3) 给发布版 exe 签名
Set-AuthenticodeSignature -FilePath '.\RawReader-windows-x64\RawReader.Desktop.exe' -Certificate $cert -HashAlgorithm SHA256

# 4) 复核并从证书存储移除（私钥已备份到 pfx）
Get-AuthenticodeSignature '.\RawReader-windows-x64\RawReader.Desktop.exe' | Format-List Status, SignatureType, SignerCertificate
Remove-Item ("Cert:\CurrentUser\My\" + $cert.Thumbprint)
```

> 重新签 exe 后：必须**重新打 `RawReader-windows-x64-1.0.0.zip`**，重新计算 zip 与 exe 的 SHA-256，并同步更新本文件的哈希与证书公钥信息；APK 同理（重新构建会改变 APK 哈希）。

---

## 关于 Windows 桌面架构（C# 外壳 + Java 桥接 + WebView2）

- **C# 外壳**：`RawReader.Desktop.exe` 是 .NET 8 WinForms 程序（`desktop-shell/`），使用 `Microsoft.Web.WebView2` 1.0.2903.40；发布包 `dotnet publish --self-contained true` 自带 .NET 8 运行时，无需另装 .NET。
- **Java 桥接**：`bridge\rawreader-desktop.jar` + `bridge\lib\`（core、bcprov）运行在 `runtime\bin\java.exe`（JDK `jlink --add-modules java.se` 裁剪运行时）中，进程间用 stdin/stdout 行协议（制表符分隔、Base64 字段）提供 `GET`、站点管理、凭据字典、上传/下载、密钥生成等命令；所有 RRP 加解密与站点引擎都在 Java 侧执行，客户端连接按 `主机:端口` 缓存。
- **WebView2 渲染与协议拦截**：页面从虚拟源 `https://rr.local/{route}/...` 加载，WebView2 `WebResourceRequested` 拦截 CSS/JS/图片/`fetch()` 并交给桥接走 `rr://`；HTML 会注入 `<base>` 以保持相对路径；不发起任何 HTTP 请求。WebView2 Runtime 由系统提供：Windows 11 内置，Windows 10 通常已随 Edge 安装（否则可从 Microsoft 官网安装 Evergreen WebView2 Runtime）。
- **数据目录**：与应用数据一致放在 `%APPDATA%\RawReader\`（`stations.properties`、`credentials.properties`、`sites\`、`WebView2\`）。
- **构建方式**：运行 `desktop-shell\build.ps1`（需要 JDK 17+ 与 .NET 8 SDK）：先 `:desktop:installDist` 构建桥接，再 `jlink` 生成 `runtime\`，然后 `dotnet publish` 发布 C# 外壳到 `desktop-shell\publish\`。

---

## 已知限制

- Windows 发布版的代码签名证书为**自签名**，系统可能提示“未知发布者”；请用哈希校验，或用正规代码签名证书重签。
- Android 端依赖系统 WebView（未内置浏览器内核）；Android 8.0 以下不支持。
- UDP 传输为逐片停等确认的可靠层，简单稳健但吞吐不如 TCP；默认/推荐用 `rr://`（TCP），UDP 用 `rr+udp://`。
- 桌面端 `bridge\*.jar`、`runtime\`、.NET 运行库等不在 Authenticode 单文件签名覆盖范围内，整包以 zip SHA-256 为准；Windows 需要 WebView2 Runtime（Win11 内置，Win10 通常随 Edge 已装）。
- 自建站监听端口时系统防火墙可能弹窗，请放行对应端口；使用 FRP 时 TCP 与 UDP 映射到同一远程端口（见 `SITE-BUILD.md` 第 6 节）。

---

## 完整文档

- `README.md`：项目结构、模块、构建命令
- `SITE-BUILD.md`：如何建站（客户端内建站 / 命令行建站）、密钥配置与双层签名校验流程、FRP 映射、构建打包、协议速查、FAQ
