# BiBi-Keyboard fork — 开发交接与知识库

> **2026-12-29 更新**：代码已通过 merge `21b86d51` 合入上游 `v5.0.0-beta.1`（`e134fde5`；同步分支 `chore/sync-upstream-5.0.0-beta.1`）并推进版本到 **`5.0.0-beta.1-sui.1`**（`versionCode=186`）。上游 v5 改为插件化 ASR，旧 DashScope Kotlin 引擎/设置 UI 删除；fork 的百炼默认端点与 Workspace ID 迁移到内置 `dashscope` 插件（见 4.4）。`upstream/main` 在 tag 之后还有 3 个未发布提交（`8f2c651f`），本次未合入。合并 main 后由 release workflow 构建；因版本名含 `beta`，v5 release workflow 会自动发布为 Pre-release 并跳过 `version.json` 更新。当前 `origin/main` 以 `git log origin/main` 为准。

> 最后更新：2026-12-29（Asia/Shanghai）
> 2026-12-29 更新：新增 `.github/workflows/upstream-sync.yml` 自动跟随上游最新 Release（含 Pre-release），见第 8 节。
> 适用仓库：`D:\Project\BiBi-Keyboard`（`Iksutuy/BiBi-Keyboard`）
> 配套仓库：`D:\Project\fcitx5-android-bibi-keyboard`（Fcitx fork，最新 `v0.4.3`）
> 当前 `origin/main`（同步前）：`55699908`；同步分支 merge `21b86d51` 已合入上游 `v5.0.0-beta.1`（`e134fde5`），版本推进到 `5.0.0-beta.1-sui.1` / `186`；上一 Release：`v4.7.2-sui.1`
> 给在其他终端/新会话开发新功能的人：先读第 0、3、4 节；上游同步见 [UPSTREAM_SYNC.md](UPSTREAM_SYNC.md)。

## 0. 一分钟上手

```powershell
cd D:\Project\BiBi-Keyboard
git fetch origin --prune --tags
git switch -c feat/<topic> origin/main
# 开发/测试；不要直接 push main，不要 force-push main
git push -u origin feat/<topic>
gh pr create --repo Iksutuy/BiBi-Keyboard --base main --head feat/<topic> --fill
```

- 构建环境：`JAVA_HOME=D:\Tools\jdk-21`、`ANDROID_HOME=D:\Android\Sdk`；Gradle wrapper 9.9.3（上游 v4.7.2 同步后）；**release 构建需要 `GRADLE_OPTS='-Xmx5g -XX:MaxMetaspaceSize=2g'`**（默认堆下 Kotlin IR 生成 OOM，不是代码错误）。
- 上一测试包：`v4.7.1-sui.4`（GitHub Release 资产 `app-release-4.7.1-sui.4-arm64-v8a.apk`，SHA-256 `7c5994fa4cd4cffbef0eb45e7b03783aeb9a9e4fc4a07228abba760bd0de0302`）；`v4.7.2-sui.1` 合并后由 release workflow 构建，资产 SHA 以 Release 为准。
- 配套 Fcitx 测试包：见 `Iksutuy/fcitx5-android-bibi-keyboard` 最新 Release `v0.4.3`。
- 无 PR CI 检查（仓库未配置 pull_request CI）；本地编译/ktlint/release 与人工 review 是主要防线。

## 1. 这个 fork 解决什么

Fork 是 BiBi Keyboard 的测试分支，保留上游功能与默认行为，针对三个真机痛点：

1. **后台语音被系统静音**：Android/MIUI 在 BiBi 退后台 idle 后按 while-in-use `RECORD_AUDIO` AppOps 静音 `AudioRecord`；`AsrRecognitionService` 在录音前进入 `FOREGROUND_SERVICE_TYPE_MICROPHONE`，开启后台/增强保活时跨会话保持，未开启按会话退出。配对 Fcitx fork 检测无有效音频后回退 AIDL。
2. **SUI 无法使用增强保活**：SUI 是 Magisk 模块、无管理器应用，Porter 的 Shizuku 后端误报不可用/未检测到 root；fork 通过 Shizuku API 直接接入 SUI，SUI 可用时优先于 root。
3. **保活/看门狗生命周期不可靠**：SUI 初始化/重连竞态、watchdog 恢复广播旧客户端代次、shell 输出阻塞/超时、FGS 被系统拒绝后的重启循环、无界重试；P2 修复并加有界退避/稳定重置。

## 2. 当前状态（2026-12-29）

| 项目 | 值 |
|---|---|
| Fork `origin/main`（同步前） | `55699908`（Merge PR #14，自动同步 workflow 文档）；同步分支 `chore/sync-upstream-5.0.0-beta.1` |
| 上游同步目标 | tag `v5.0.0-beta.1` = `e134fde5`；`upstream/main` = `8f2c651f`（tag 后 3 个未合入提交） |
| Fork merge commit | 分支 merge `21b86d51`（双亲 `55699908` + `e134fde5`）；PR #15；main merge `11000ae4` |
| Fork 相对上游 tag 差异 | 53 files changed, 5377 insertions(+), 168 deletions(-)（含文档/README/插件补丁） |
| 发布 | 上一发布 `v4.7.2-sui.1`；本次 `v5.0.0-beta.1-sui.1`、`versionCode=186` 已发布为 Pre-release（run `52546002519`，含 arm64-v8a/armeabi-v7a APK；按上游 v5 行为跳过 `version.json`，其保持 `4.7.2-sui.1`） |
| 配套 Fcitx | `v0.4.3`（`Iksutuy/fcitx5-android-bibi-keyboard`） |

Release：https://github.com/Iksutuy/BiBi-Keyboard/releases/tag/v5.0.0-beta.1-sui.1

## 3. 代码地图（按需求找文件）

| 想改什么 | 入口文件 | 测试/文档 |
|---|---|---|
| RecognitionService 麦克风前台 | `app/src/main/java/com/brycewg/asrkb/api/AsrRecognitionService.kt`、`api/RecognitionMicForeground.kt`、`AndroidManifest.xml`（`foregroundServiceType="microphone"`） | 无独立单测；真机验证；`CHANGELOG` |
| SUI 初始化/连接 | `ui/floating/SuiPrivilegedBackend.kt`、`ui/floating/SuiInitState.kt`、`ui/floating/PrivilegedAccessManager.kt`、`PrivilegedAccessibilityRecovery.kt` | `SuiInitStateTest` |
| SUI shell 超时/输出 | `SuiPrivilegedBackend.runShell` | 无独立 Android 单测；代码 review/真机 |
| 特权看门狗恢复 | `ui/floating/PrivilegedKeepAliveUserService.kt`、`KeepAliveCoordinator.kt`、`proguard-rules.pro` | `RecoveryLaunchGateTest`、`StableForegroundTimerPolicyTest` |
| 普通 FGS 启动/自愈 | `ui/floating/KeepAliveCoordinator.kt`、`FloatingKeepAliveService.kt` | `StableForegroundTimerPolicyTest` |
| 设置页前置检查/异步 | `ui/settings/compose/screens/OtherSettingsActions.kt`、`OtherSettingsScreen.kt`、`PrivilegedAccessManager.kt` | 编译 + 真机 |
| 保活文案 | `app/src/main/res/values*/strings_floating.xml`（5 个 locale） | `StringEscape` 等；保留全部 key |
| 构建/版本 | `app/build.gradle.kts`（`versionName`/`versionCode`）、`CHANGELOG*.md` | 发布说明 |
| DashScope（百炼/千问 MaaS/Workspace） | `app/src/main/assets/plugins/scripts/dashscope.bibi-asr.js`、`app/src/main/assets/plugins/manifest-lock.json`、`store/DashScopePrefsCompat.kt`、`store/LegacyProviderConfigFields.kt` | `scripts/test_dashscope_plugin_contract.py`、`DashScopePrefsCompatTest` |
| 上游同步 | `UPSTREAM_SYNC.md` | 本文件、README |

**共享上游基础设施（不是 fork 独有）**：`scripts/generate_app_icons.py`、`scripts/prune_silero_vad.py`、`app/libs/foxlet/rebuild.py`、`.github/workflows/release-on-version-bump.yml`、`version.json`——与上游 v5 同源，但 fork 保留 `GITHUB_REPOSITORY` 的 `version.json` download_url 适配；v5 release workflow 自动识别 `-beta` 等预发布后缀并跳过 `version.json`；改动前先读 `UPSTREAM_SYNC.md` 与第 6 节。

## 4. 防回归红线（改代码前必读）

### 4.1 RecognitionService 麦克风
- 保留 Manifest `android:foregroundServiceType="microphone"` 与 `RecognitionMicForeground` 路径。
- `AsrRecognitionService` 在录音前调用 `startMicForeground()`；`floatingKeepAliveEnabled || floatingKeepAlivePrivilegedEnabled` 为真时跨会话保持，未开保活按会话退出；`onDestroy` 强制停止；异常路径（engine 构建失败、`session.start` 异常、处理超时）清理。
- **不要改**默认语音识别服务、AIDL 协议；这些是配套 Fcitx 兼容性的基础。

### 4.2 SUI / 看门狗 / FGS
- `SuiInitState`：`suiInited` 必须 `initOk && pingAlive`；binder 死亡清空可用状态；`received` 时先 IO ping，live 不重复 init。
- SUI shell：stdout/stderr 并发排空、单流 64 KiB 上限、15s `waitForTimeout`、先 cleanup 再快照输出、取消/中断正确传播；日志不含命令内容。
- `PrivilegedKeepAliveUserService`：`recover` 不持客户端锁执行外部命令；`watch/unwatch/report` 状态在锁内；generation + `OwnerGuardedStart` 同 monitor 校验 owner/最终 generation 后再 `start`；ProGuard 保留公开无参构造与 `rikka.shizuku/sui` 反射规则。
- `FloatingKeepAliveService`：保留 `START_STICKY` + `specialUse`；系统明确拒绝后台 FGS 后不重试；仅意外 timeout/destroy 按 2s/10s/60s、10 分钟最多 3 次；稳定前台 2 分钟重置；重复 accepted `ACTION_START` 重新 arm 稳定计时器。
- `KeepAliveCoordinator`：每轮最多一次 FGS 启动；特权启动仅 `ok==true` 直接返回，null/false/抛错回退普通启动；切 SUI 时 15s 清理陈旧 root，仅清 `root_started` 不阻塞 SUI。

### 4.3 字符串 / 构建 / 发布
- 5 个 locale 的 `strings_floating.xml` 都要保留麦克风通知 4 个 key 与 SUI 3 条文案。
- `versionName = <上游版本>-sui.N`（当前 `5.0.0-beta.1-sui.1`）；`versionCode = 186`（当前）；release 构建需 `GRADLE_OPTS=-Xmx5g`。
- 测试包使用测试签名 `56:80:20:2E:...`，可覆盖安装；不要提交 `app/build`、APK、`.superpowers/`。
- `docs/` 被 `.gitignore` 忽略；新增 docs 文件用 `git add -f`（本知识库在根目录，不受影响）。

### 4.4 DashScope 插件补丁（v5 起）
- v5 上游已删除旧 DashScope Kotlin 引擎、`AsrDashScopeConfig`/`AsrOnlineSettingsFields` 与对应设置路由；不要再从旧版本恢复这些文件，统一修改内置插件。
- 内置脚本 `dashscope.bibi-asr.js` 中 `cn`/`intl` 默认指向阿里云百炼（`dashscope.aliyuncs.com` / `dashscope-intl.aliyuncs.com`），`qianwen_cn`/`qianwen_intl` 指向千问 MaaS；`buildAuthHeaders` 在百炼/自定义端点附带 `X-DashScope-WorkSpace`。
- 修改脚本后必须同步更新脚本内嵌 `manifest` 与 `manifest-lock.json` 的 `sha256`（并用 Python contract test 验证），以及 `workspaceId` 字段/域名白名单/`hotwordSync.scopeConfigKeys`；两处 manifest 需保持一致。
- 旧用户配置迁移：`LegacyPrefsKeys.KEY_DASH_WORKSPACE_ID` + `LegacyProviderConfigFields.DashScope.WORKSPACE_ID`；`DashScopePrefsCompat.normalizeDashRegion` 必须保留 `qianwen_cn`/`qianwen_intl`。

## 5. 功能与历史（PR 级别）

| 版本 | 内容 | PR / 提交 |
|---|---|---|
| `4.7.1-sui.1` | 增强保活识别 SUI；SUI 优先于 root | PR #1；`dd778206` |
| `4.7.1-sui.2` | RecognitionService microphone 前台服务，修复后台 SpeechRecognizer 静音 | PR #2；`9d3acd20` |
| `4.7.1-sui.3` | P2 SUI/保活加固（异步初始化、shell 超时、watchdog handoff、FGS 自愈、稳定计时器）+ R8 keep + ktlint | PR #3；`cb9d2e75`..`35172180` |
| `4.7.1-sui.4` | 百炼恢复默认 `cn`/`intl` 端点、可选 Workspace ID、`/api-ws` 流式修复 | PR #7–#9 |
| docs | 中文/英文 README P2 章节（PR #4）；六语言开篇痛点 + VAD 中文版（PR #5） | PR #4、#5 |
| 未发布 | 上游同步审计（`UPSTREAM_SYNC.md`）；Python→Kotlin 仅研究，未改代码 | 本知识库 PR |
| `4.7.2-sui.1` | 合入 upstream v4.7.2（`03628dc7`，设置 UI/缩放/模糊/导航/JVM21），保留 SUI/保活/麦克风/百炼特性；`versionCode=185` | PR #11；merge `53255650` |

细节：`CHANGELOG.md` / `CHANGELOG_EN.md`、`README*.md`。

## 6. Python 重写研究（仅研究，未执行）

仓库内 **3 个 `.py`（共 366 行）**，均为开发/构建工具，**无 Python 运行时依赖**；`.github/workflows/release-on-version-bump.yml` 内嵌 4 段 Python 发布逻辑（约 300 行）按先前决定**不在范围**，保持不动。

| 脚本 | 行数 | 作用/依赖 | 上游触达 | 结论/建议 |
|---|---|---|---|---|
| `scripts/prune_silero_vad.py` | 49 | 裁剪 Silero v6.2.3 16k 分支；依赖 `onnx==1.23.2`（`uv run`） | 1（`112b7b8e`） | Kotlin 可行；研究原型验证可逐字节复现 bundled 模型（源 `1a153a22...` → 输出 `7a45d784...`，1,311,632 字节）；需自写 ONNX raw protobuf；建议优先 |
| `app/libs/foxlet/rebuild.py` | 48 | 下载 Foxlet AAR/源码、`preload.patch`、Gradle 重编 `classes.jar` | 1（`6dd7a33f`） | Kotlin 可行且价值高：原脚本硬编码 `gradlew-win` 与 `%LOCALAPPDATA%/Android/Sdk`，本机不存在；可改 `ANDROID_HOME`/wrapper 探测；建议优先 |
| `scripts/generate_app_icons.py` | 269 | 纯 stdlib 生成 158 个矢量/mipmap 资源与 108 个 manifest alias | 1（`d149cb57`） | 精确移植可行，但上游图标功能仍活跃；建议最后或等上游稳定 |
| `.github/workflows/release-on-version-bump.yml` 内嵌 | ~300 | 版本检测/发布说明/Changelog 发布自动化 | 24 | 保留；改 Kotlin 会引入 Gradle 依赖与发版风险 |

**建议顺序（若后续批准）**：`prune_silero_vad` + `rebuild_foxlet` 先做（低上游改动 + 解决硬编码问题）；`generate_app_icons` 后做；统一 `:scripts` Kotlin CLI 模块、删除对应 `.py`、更新引用；**与上游同步 PR 分开**；workflow 内嵌 Python 保留。

**当前状态**：未创建 `:scripts` 模块；`settings.gradle.kts` 仍只有 `:app`；三个 `.py` 均保留；未删除任何文件。

## 7. 测试与构建

```powershell
cd D:\Project\BiBi-Keyboard
$env:JAVA_HOME='D:\Tools\jdk-21'; $env:ANDROID_HOME='D:\Android\Sdk'
$env:GRADLE_OPTS='-Xmx5g -XX:MaxMetaspaceSize=2g'
$env:KEYSTORE_FILE='D:\Project\signing\syncclipboard-test.jks'
$env:KEYSTORE_PASSWORD='syncclipboard-test'; $env:KEY_ALIAS='syncclipboard-test'; $env:KEY_PASSWORD='syncclipboard-test'
.\gradlew.bat -I D:\Project\_research\gradle-aliyun.init.gradle :app:compileDebugKotlin :app:ktlintMainSourceSetCheck :app:assembleRelease
```

- 已验证（4.7.1-sui.3）：`compileDebugKotlin`、`ktlintMainSourceSetCheck`（含 `--rerun-tasks`）、`assembleRelease` 通过；纯逻辑测试 `SuiInitStateTest` / `RecoveryLaunchGateTest` / `StableForegroundTimerPolicyTest` 通过（通过临时过滤 init 脚本运行）。
- 已验证（2026-12-29 上游 v5.0.0-beta.1 手动同步，版本推进 5.0.0-beta.1-sui.1/186）：`:app:compileDebugKotlin` 通过；`:app:ktlintMainSourceSetCheck` 通过；`DashScopePrefsCompatTest` 6/6 通过（临时移开基线编译失败的 3 个测试源）；`scripts/test_upstream_sync.py` 36/36 与 `scripts/test_dashscope_plugin_contract.py` 4/4 通过；`node --check` 通过。完整 `:app:compileDebugUnitTestKotlin` 仍被 3 个既有无关测试源编译错误阻塞（`VadDetectorTuningTest`、`InputConnectionHelperStreamingPreviewTest`、`KeyboardLayoutBundleTest`）；`OpenSourceVadEndToEndVerificationTest` 因上游 v5 删除旧引擎文件而基线失败。
- 历史验证（2026-12-24 v4.7.2 同步）：`:app:compileDebugKotlin` 与 ktlint 通过；临时源集 5 个测试类 18 个用例全通过（`DashscopeRecognitionWorkspaceTest` 3、`DashScopePrefsCompatTest` 10、`SuiInitStateTest` 3、`RecoveryLaunchGateTest` 1、`StableForegroundTimerPolicyTest` 1）。
- **完整 `testDebugUnitTest` 被既有无关测试源编译错误阻塞**：`AsrVendorRegistryTest`/`CurrentAsrConstructionBaseline`、`VadDetectorTuningTest`、`InputConnectionHelperStreamingPreviewTest`、`KeyboardLayoutBundleTest`。不要把这些错误误判为新改动导致。
- APK 校验：`versionName=4.7.1-sui.3`、`versionCode=183`、测试签名 `5680202e...`、manifest 保留 `microphone` 与 `specialUse` FGS 类型；SHA `E0BB31D9...`。
- **未验证**：SUI 重连、shell 超时、watchdog 恢复、FGS 拒绝/退避/2 分钟稳定重置、4.7.1-sui.3 的 P2 分支均未真机验证；`4.7.1-sui.2` 的麦克风 FGS 行为已真机确认。
- 无 PR CI 检查；变更需本地验证 + review。

## 8. 上游同步

- 上游 `BryceWG/BiBi-Keyboard`：当前同步目标 `v5.0.0-beta.1`（`e134fde5`）已通过 merge `21b86d51` 合入；`upstream/main=8f2c651f` 比 tag 多 3 个未发布提交，本次未合入。本次手动解决 21 个冲突文件（DashScope 旧引擎/UI 上游删除、Prefs/Keys/Compat/设置路由、release workflow、版本/CHANGELOG 等），详见 `UPSTREAM_SYNC.md` 第 1 节。
- 审计/流程：`UPSTREAM_SYNC.md`（上游热点、冲突规则、同步步骤、验证、版本策略、回退）。
- 自动同步：`.github/workflows/upstream-sync.yml`（2026-12-29 新增）每天 UTC 03:00 检查上游最高 SemVer Release（含 Pre-release；旧维护版更晚发布不回退），按 `<上游完整版本>-sui.N` 推进版本，自动解决 CHANGELOG/version.json/仅版本字段的 build.gradle.kts 冲突；其他冲突停止并创建/更新 issue。job 分离：`prepare`（写权限，仅 `/tmp/upstream_sync.py` 可信 helper + git/gh，不执行合并后代码）→ `verify`（`contents: read`，helper 单测 + 构建 `compileDebugKotlin` + `ktlintMainSourceSetCheck`）→ `finalize`（不 checkout，merge commit 合并 PR、轮询 main、dispatch `release-on-version-bump.yml` 并确认 run）。同一 tag 的 open issue 存在时会跳过后续定时运行，关闭 issue 后重试；dry run 只做准备、跳过 helper 单测/构建、不产生外部副作用。需仓库设置允许 `GITHUB_TOKEN` 创建 PR 且启用 Issues（均已启用）；合入上游 v5 后 release workflow 由上游同源：自动识别 `versionName` 的 `-beta` 等预发布后缀，发布 Pre-release 并跳过 `version.json` 更新；自动同步上游含预发布后缀的版本时会发布 Pre-release。
- 手动流程仍见 `UPSTREAM_SYNC.md` 第 3 节；自动流程见第 3.1 节。2026-12-24 的同步使用 `chore/sync-upstream-4.7.2`，版本推进到 4.7.2-sui.1 / 185；上游 Pre-release `v5.0.0-beta.1` 曾与 fork 存在代码冲突；2026-12-29 首次运行 `52527864539` 已停止并创建 issue #13（21 个冲突文件），未合并/未发版；第二次运行 `52528033821` 因 open issue 跳过；随后手动同步分支 `chore/sync-upstream-5.0.0-beta.1` 解决冲突并推进版本，合并后关闭 #13。
- 关键冲突热点：`ui/floating/*`、`AsrRecognitionService.kt`、`AndroidManifest.xml`、5 个 `strings_floating.xml`、`OtherSettingsActions/Screen.kt`、`app/build.gradle.kts`、`proguard-rules.pro`、`App.kt`、README/CHANGELOG、`settings.gradle.kts`（若未来加 `:scripts`）。
- 上游活跃文件（当前与上游一致，改动前先对齐）：`scripts/generate_app_icons.py`、`scripts/prune_silero_vad.py`、`app/libs/foxlet/rebuild.py`、release workflow、`version.json`（发布自动更新）。
- 未来同步时保留：`AsrRecognitionService` microphone FGS、`RecognitionMicForeground`、SUI 直连/`PrivilegedKeepAliveUserService`/ProGuard keep、FGS 自愈、`versionName` 后缀、5 locale 文案、fork 新增测试/docs。

## 9. 发布流程（BiBi）

1. 更新 `app/build.gradle.kts` 的 `versionName`（`<上游>-sui.N`）/`versionCode`、`CHANGELOG.md`/`CHANGELOG_EN.md`，提交 PR 合并。
2. 本地（或 CI）用测试签名构建 `assembleRelease`；当前 release 构建需要 `GRADLE_OPTS=-Xmx5g`。
3. 校验 APK：`aapt2 dump badging`、`apksigner verify --print-certs`、SHA-256、Manifest FGS 类型；复制到 `dist`（`BiBi-Keyboard-<version>-test-arm64-v8a.apk`）。
4. GitHub Release 由 release workflow 在 main 的 versionCode 变化时创建（本次目标 `v4.7.2-sui.1`）；资产与 dist 保持一致；更新 dist README。
5. 回退：保留 `sui.2`/`sui.1` APK 与 Release；不要强制覆盖旧 tag。

## 10. 已知问题 / 待办

- 真机未验证：P2 生命周期（SUI 重连/shell 超时/watchdog/FGS 退避/稳定重置）；4.7.1-sui.2 麦克风 FGS 已真机确认，sui.3 未改该路径但新分支未确认。
- 完整单测被既有无关测试源错误阻塞（见第 7 节）。
- 无 PR CI；建议新功能补纯逻辑测试 + 编译/ktlint/release 检查。
- Python→Kotlin 重写尚未执行（仅研究）；`UPSTREAM_SYNC.md` 为审计文档，不是代码迁移。
- `docs/` 被 `.gitignore` 忽略；`docs/superpowers` 已通过 `git add -f` 提交；新增 docs 记得 force-add 或放根目录。
- `dist`/Release 的 Fcitx 0.4.3 已发布；本仓库 4.7.2-sui.1 是配套测试版，后续改动需保持与 Fcitx 0.4.3 兼容（语音回退/AIDL）。

## 11. 文档索引

- [README.md](README.md)（中文）、[README_EN.md](README_EN.md)、[README_JA.md](README_JA.md)、[README_KO.md](README_KO.md)、[README_AR.md](README_AR.md)、[README_RU.md](README_RU.md) — 开篇痛点 + 功能
- [UPSTREAM_SYNC.md](UPSTREAM_SYNC.md) — 上游审计与同步手册
- [CHANGELOG.md](CHANGELOG.md)、[CHANGELOG_EN.md](CHANGELOG_EN.md) — 版本历史
- [app/src/main/assets/vad/README_ZH.md](app/src/main/assets/vad/README_ZH.md) — VAD 中文说明
- `D:\Project\dist\README.txt` — 测试包交付说明与 SHA
- `D:\Project\hindsight\` — Hindsight 导入包
- 配套 Fcitx：`D:\Project\fcitx5-android-bibi-keyboard\FORK_KNOWLEDGE_BASE.md`、`UPSTREAM_SYNC.md`
