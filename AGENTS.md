# 仓库维护与文档同步规范（AGENTS.md）

本文件适用于在本仓库（`net_android/`）内开展开发、修复、测试、构建或发版的维护者与所有 AI 智能体。

## 1. 强制文档同步规则

每次修改项目（无论代码、配置、权限、协议、测试、版本号还是构建打包脚本）时，**必须在同一批次任务中核查以下五份规范文档，并对全部受影响项同步更新**：

1. `README.md`（用户安装、使用、权限边界与构建说明；发布时原样复制为 `dist/使用说明.md`）
2. `docs/ARCHITECTURE.md`（目录结构、模块职责、构建约束，以及**唯一权威的「变更-文档同步矩阵」**）
3. `docs/portal-protocol.md`（学校 Dr.COM ePortal 协议观测证据、参数映射、静态扫描与脱敏边界）
4. `docs/auto-wifi.md`（Wi-Fi 权限、系统连接/保存弹层、Android 各版本流程与网络绑定规则）
5. `docs/VERIFICATION.md`（当前版本构建、测试、签名、制品摘要与真机验证记录；发布时原样复制为 `dist/VERIFICATION.md`）

- **唯一权威矩阵**：变更类型到必更文档的完整映射及检查项以 `docs/ARCHITECTURE.md` 第 6 节为准，本文件不重复维护第二份矩阵以避免漂移。
- **执行顺序**：完成代码/配置改动 → 按 `docs/ARCHITECTURE.md` 第 6 节逐类核查五份文档 → 同步更新受影响文档 → 跑通仓库离线测试与干净构建 → 更新 `docs/VERIFICATION.md` 的当前发布 APK 摘要与实际构建任务结果 → **先运行 `python -B tools/test_package.py` 通过全量隔离打包与恢复验收** → 再运行 `python -B tools/package.py` 提交单版本五件交付至 `dist/`。
- **核查留痕**：每次变更的总结或复核报告中，必须明确列出已更新的文档，以及已复核且确认无需改写的文档及原因。

## 2. 单版本 `dist/` 与源码清单纪律

- `dist/` 仅保留**当前发布版本**的五件交付：`AHU-Campus-Helper-<version>.apk`、`AHU-Campus-Helper-<version>-source.zip`、`SHA256SUMS.txt`、`使用说明.md`、`VERIFICATION.md`。严禁手动向 `dist/` 放入临时文件或旧版产物。
- 新增、重命名或删除受 Git 跟踪的文件时，必须同步更新 `tools/package.py` 中的 `SOURCE_MANIFEST`（并在必要时更新 `docs/ARCHITECTURE.md` 目录树），确保 `SOURCE_MANIFEST`、`git ls-files` 与源码 ZIP 成员三方完全一致。
- 正式发版前，对同一份输入快照核验以下全部验收项：
  - 仓库离线测试（`tools/test.ps1`）通过与准确断言数；
  - `assembleRelease` 与 `lintRelease` 实际执行且 Lint 零问题；
  - 隔离打包与恢复回归（`python -B tools/test_package.py`）全部通过，**未通过前严禁向正式 `dist/` 执行发布提交**；
  - APK 身份（`applicationId`、`versionCode`、`versionName`、非 debuggable）、权限清单、固定发布证书 SHA-256（`e1f6ac98c9e234581a61370963e16bae977c70921e1744ef17b9b7d6c13c14eb`）与 `zipalign` 对齐；
  - 源码 ZIP 的 CRC、三方文件集一致、全量禁入路径/后缀规则、`gradlew`（`0755`）与 `gradlew.bat`（`0644`）权限；
  - `dist/使用说明.md` 与 `dist/VERIFICATION.md` 分别与 `README.md`、`docs/VERIFICATION.md` 逐字节一致，且 `dist/SHA256SUMS.txt` 匹配 APK 与 ZIP；
  - `docs/VERIFICATION.md` 专用当前发布 APK 行精确绑定 APK 大小与 SHA-256（源码 ZIP 摘要指向 `SHA256SUMS.txt`，避免自引用），严格区分当前本地验证、已有用户授权真机实测与未覆盖的真机分支。
- 若因异常中断导致 `.gradle/package-tx/journal.json` 残留，必须先运行 `python tools/package.py --recover` 完成终态恢复与校验。

## 3. 安全、隐私与资产保护红线

- **凭据与隐私**：严禁在代码、日志、测试、文档、提交说明或复核报告中记录、回显或泄露任何真实校园网账号、密码、`uid` 或真实 MAC 地址。
- **签名密钥与本地工具链**：严禁提交、打包或删除 `.signing/`（`campus-release.jks`、`release.properties`）及 `.tools/` 下的便携工具链（`jdk/`、`android-sdk/`、`gradle-user-home/`）；`local.properties` 仅限本机保留，允许 `tools/build.ps1` 维护 `sdk.dir`，严禁提交或打入源码包。
- **真机与网络授权红线**：未经用户明确授权，严禁调用 ADB 覆盖安装/修改真机应用数据、触发校园网认证、注销当前在线会话或人为制造离线状态。
- **编码与行尾**：全部受跟踪文本文件保持无 BOM UTF-8 与 LF 行尾；提交/交付前确保 `git diff --check` 无告警。
