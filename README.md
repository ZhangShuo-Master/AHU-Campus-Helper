# 安大校园网助手

面向 `ahu.portal` 的非官方 Android 校园网认证工具（当前版本 **0.6.0**，`versionCode 10`），适配学校 **Dr.COM ePortal v4.5.2** 门户协议。点击“一键认证”后，应用按当前系统能力自动确认或请求连接所选 Wi-Fi，收到匹配的 Wi-Fi 网络后自动完成新版门户认证。Android 11 及以上支持系统保存/连接确认弹层；Android 10 尝试 `WifiNetworkSuggestion` 并提供系统 Wi-Fi 面板回退；Android 8–9 仍需预先手动连接。不需要 Root。

- **适用系统**：Android 8–15（含鸿蒙 HarmonyOS 4.x 及以下兼容层；不支持 HarmonyOS NEXT 5.0+ 原生系统与 iOS）。
- **真机验证说明**：当前版本仅以 Android 的 Xiaomi 设备完成真机验证。
- **安装包下载**：前往 GitHub Releases 最新版本页面下载 `AHU-Campus-Helper-0.6.0.apk`（`https://github.com/ZhangShuo-Master/AHU-Campus-Helper/releases/latest`，并可对照同页 `SHA256SUMS.txt` 校验文件完整性）。

## 安装和使用

1. 从 GitHub Releases（或本地 `dist/` 目录）下载并安装 `AHU-Campus-Helper-0.6.0.apk`。与本包应用 ID（`com.ahu.portalhelper`）相同、发布签名证书一致且 `versionCode` 不低于已装版本的旧版安装可直接覆盖升级；按已有真机覆盖实测，本机加密保存的校园账号与默认网络配置可保留（不含卸载或清除应用数据的场景）。
2. 在校园 Wi-Fi 覆盖范围内打开应用。首次默认目标为 `ahu.portal`，之后默认使用应用上次成功连接的网络。
3. 打开“安大校园网助手”，点击“校园网账号”卡片，填写平时学校网页登录所用的本人账号和密码。
4. 点击“一键认证”。首次按提示允许精确定位权限（Android 13 及以上同时请求“附近设备”权限），并保持系统定位开关开启。权限仅用于扫描及确认 Wi-Fi 名称，不采集地理位置。
5. 系统可能弹出开启 Wi-Fi、保存或连接网络的确认框；允许后等待，应用自动继续认证，无须返回再点击一次。若系统未自动选择目标网络，会显示系统 Wi-Fi 面板供选择，不打开完整系统设置页。
6. 点击“认证网络 · 记住上次 / 切换”可查看系统扫描到的附近网络。选择后连接并认证，开放网络无需 Wi-Fi 密码；WPA2/WPA3 个人网络需 Wi-Fi 密码。选择或连接失败不会覆盖上次成功连接的本地记录。

**系统边界：** 普通应用不能保证静默打开 Wi-Fi 或强制抢占其他网络。系统连接确认或面板仍可能出现；允许后由应用自动接续认证。本应用使用面向整机上网的网络建议/系统保存网络接口，不使用仅限应用内通信的 `WifiNetworkSpecifier`。仅在所选 SSID 的系统 Wi-Fi 连接被确认后提交凭据，不会改用移动网络或其他 Wi-Fi。

已认证时重复点击会显示“当前设备已认证”。应用先检查学校首页及在线状态接口，若已确认在线则直接结束，不再读取后续脚本或提交认证；若提交后学校返回代码 2（终端 IP 已在线），同样显示已认证，不再误报账密错误。这只表示当前设备在线，不代表学校重新验证了本次保存的账密，也不会切换已在线的账号。

当前门户适配从 `a41.js` 读取 `epHTTPPort`（默认 803）与传输参数，按需读取 `a59.js` / `a40.js` 获取 `jsVersion`，经 `/eportal/portal/page/loadConfig` 获取动态方案，对账密按校方约定执行 UTF-8 Base64 与逐字节异或十六进制编码后提交至 `/eportal/portal/login`。首页徽标在 Android 12+ 单 Wi-Fi 场景下支持辅助显示当前已连接目标网络，但认证连接入口仍严格等待系统回调确认。

账号设置可修改或清除本机账密，不会修改学校服务器上的密码。连接记录仅保留最近 50 次结果，可清空。连接设置提供认证端口（默认 803，801/803 会自动跟随学校 `a41.js` 中的 `epHTTPPort`）及每个请求的超时秒数（默认 12）。认证服务器固定为 `172.16.253.3`，不接受其他服务器地址。

向同学分享同一 APK 即可；安装包中不含任何个人账号、密码或连接记录，每个人首次自行填写。适用范围是同一学校、已适配的门户流程，不是其他学校校园网的通用工具。

## 隐私与安全设计

- 账号、密码和历史记录用 Android Keystore 管理的 AES-256-GCM 密钥加密后存入应用私有 `noBackupFilesDir`；连接设置也仅放在此目录。
- 禁用 Android 自动备份，并在旧版备份及 Android 12+ 数据提取规则中排除云备份和设备迁移。卸载或清除应用数据后需要重新填写。
- 无广告、统计、云后台、自动更新、后台服务或应用层自动重试任务。没有网络日志输出；异常原文和服务器任意文本不会进入界面或历史。
- 精确定位权限及（Android 13+）附近设备权限用于扫描和确认 Wi-Fi；不申请后台定位、通讯录、照片或存储权限。系统扫描缓存仅显示在选择框中，不保存、不上传。
- 上次成功连接的 SSID、加密类型及必要的 Wi-Fi 密码同样在本机加密保存。允许系统保存 Wi-Fi 时，系统另行管理这份 Wi-Fi 配置，其备份行为由手机设置控制；校园账号密码不会放进系统 Wi-Fi 配置。
- 认证请求绑定当次已连接的 Wi-Fi 网络，不使用默认的移动数据通道。拒绝 HTTP 重定向；对目标 IP 做显式检查。
- 不使用 WebView，不保存浏览器 Cookie。凭据输入关闭系统自动填充和界面状态保存；应用窗口屏蔽系统截图及最近任务预览。

**传输边界：** 学校目前公开页面的实际认证接口使用明文 HTTP GET；新版页面启用 `page_data_encrypt=1` 后，应用会按照学校公开脚本 `a41.js` 的逻辑对参数做 Base64 与单字节异或混淆传输，但这只是与校方脚本一致的编码混淆，**不是密码学意义上的端到端加密**。网络路径上的设备及学校服务器仍可能还原参数；本地 Keystore 加密也不能替代传输安全。应用不使用不受信任的 HTTPS 证书，也不绕过证书验证。请仅在可信校园 Wi-Fi 上使用。

## 验证情况和限制

- 已只读核对学校公开 HTML 和 JavaScript（`a41.js`、`a43.js`、`a44.js`、`a59.js`、`a40.js` 及 `page/loadConfig`）中实际使用的登录接口，以及代码 2 的“终端 IP 已在线”定义。真机测试由用户在已授权的手机端完成，账密仅由手机应用发送至学校。
- 仓库离线测试（`tools/test.ps1`）包含 2,679 项门户协议、39 项 Wi-Fi 配置和 12 项连接事件判定断言（共 2,730 项），覆盖加密/Base64 往返编解码、动态端口、选错网络、取消、旧回调、重复回调及异常响应拒收。
- 发布前执行 `assembleRelease`、`lintRelease` 并检查包名、版本、签名、对齐与权限。
- 当前支持直接访问入口、IPv4、无验证码、`port_mode=0`、`apg_switch=0`、`en_md5=0`：现网已观测到认证方式 1，应用代码同时兼容方式 8（方式 8 未单独现网实测）。若学校启用验证码、MD5、APG 校验或修改接口结构，应用会提示未完成并停止，不猜测账密反复尝试。

第一次手机测试建议按顺序确认：安装并保存账号 → 关闭重开应用后账号仍在 → 点击认证后正常上网 → 离开后重连再认证 → 修改/删除账号和清空记录。如遇到失败，反馈界面上的固定提示即可，不要发送密码、完整请求 URL 或包含凭据的抓包。

## 文档位置说明

- **交付目录（`dist/`，共五件文件）**：同目录下直接提供 `VERIFICATION.md`（当前版本验证记录）与 `SHA256SUMS.txt`（APK 与源码压缩包 SHA-256 校验清单），本文件在此处对应 `使用说明.md`。
- **源码仓库或解压后的源码包（`AHU-Campus-Helper/`）**：
  - `docs/VERIFICATION.md`：完整构建、测试、签名与真机验证记录（规范源）；
  - `docs/ARCHITECTURE.md`：项目目录结构、模块职责、构建约束与变更-文档同步矩阵；
  - `docs/auto-wifi.md`：自动连网流程、系统弹层与各 Android 版本权限边界；
  - `docs/portal-protocol.md`：学校 Dr.COM ePortal v4.5.2 协议观测证据、参数映射与静态扫描边界；
  - `AGENTS.md`：仓库维护、文档同步与安全红线规范。

## 源码和构建

原生 Java + Android SDK，无第三方运行时依赖。包名 `com.ahu.portalhelper`，`compileSdk/targetSdk 35`、`minSdk 26`，AGP 8.7.3、Gradle 8.9、JDK 17。

维护环境已准备便携工具链（`tools/build.ps1` 会在路径包含非 ASCII 字符时自动建立临时 ASCII 目录联接），常用命令：

```powershell
# 运行仓库离线测试（2,730 项断言）
powershell -ExecutionPolicy Bypass -File tools/test.ps1

# 执行 release 构建与 lint
powershell -ExecutionPolicy Bypass -File tools/build.ps1

# 需要绕过构建缓存、强制重跑 release 与 lint 时
powershell -ExecutionPolicy Bypass -Command "& '.\tools\build.ps1' -Tasks @('assembleRelease', 'lintRelease', '--no-build-cache', '--rerun-tasks')"

# 运行隔离打包与恢复验收回归（正式发布前置门槛，不触碰 dist/）
python -B tools/test_package.py

# 打包正式发布五件套至 dist/（校验签名证书、对齐、文档与源码清单）
python -B tools/package.py
```

Release APK 输出到 `app/build/outputs/apk/release/app-release.apk`。源码分享包不包含体积较大的便携工具链；在新电脑可使用 Android Studio 或自行安装 JDK 17、SDK 35、Build Tools 35.0.0，再配置 `JAVA_HOME` 和本机 `local.properties` 的 `sdk.dir`。

发布签名密钥和口令文件仅保留在本机 `.signing/`，不在源码包或 APK 中，切勿分享该目录；请妥善备份以便后续生成能够覆盖安装的更新。没有 `.signing/release.properties` 时，Gradle 会构建未签名 release，可使用独立开发输出入口 `python tools/package.py --unsigned-output-dir <空目录>` 打包无签名开发产物（不会触碰 `dist/`），或另行配置自己的发布签名。其他签名证书构建的安装包不能直接覆盖当前官方签名的安装。

在 Git 工作树中，可通过环境变量 `CAMPUS_TOOLCHAIN_ROOT` 指向保存 `.tools` 的目录，通过 `CAMPUS_SIGNING_ROOT` 指向保存 `.signing` 的目录。构建结果仍写入当前工作树；密钥不复制进源码，也不提交 Git。

debug 构建专用于隔离界面预览，包名为 `com.ahu.portalhelper.preview`，移除 `INTERNET` 权限，与正式应用的数据完全隔离。默认 `tools/build.ps1` 仅构建 release 与 lint；如需界面预览，请先单独执行：

```powershell
powershell -ExecutionPolicy Bypass -Command "& '.\tools\build.ps1' -Tasks @('assembleDebug')"
```

构建产物位于 `app/build/outputs/apk/debug/app-debug.apk`。先将该隔离预览包安装到测试手机，再运行 `powershell -ExecutionPolicy Bypass -File tools/capture-preview.ps1 -Scenario ready`（亦支持 `success` / `error` / `empty`），生成的虚构账号本地渲染 PNG 输出至 `build/ui-previews/`。预览包不能用于真实校园网认证，正式发布请使用 release APK。

核心文件：`MainActivity.java`（界面与连接状态机）、`WifiConnector.java`（系统 Wi-Fi 建议与连接监听）、`WifiScanner.java`（可见网络列表）、`ConnectionAttempt.java`（异步连接防串台门控）、`PortalClient.java`（Wi-Fi 绑定与 HTTP 传输）、`PortalProtocol.java`（门户解析与参数编码）、`LocalStore.java`（本地加密）、`ConnectionSettings.java`（连接配置）、`NetworkProfile.java`（认证网络配置）。
