# 上游同步审计与操作手册（UPSTREAM_SYNC）

> 对象：fork `Iksutuy/BiBi-Keyboard`（origin）同步上游 `BryceWG/BiBi-Keyboard`（`upstream`）。
> 审计基准：2026-12-29（v5.0.0-beta.1 手动同步后）；当前同步分支：`chore/sync-upstream-5.0.0-beta.1`。
> 本文只描述审计结论与操作流程，不改代码；同步 PR 不要顺手混入工具链迁移。
> 2026-12-29 新增自动同步 workflow（`.github/workflows/upstream-sync.yml`），见第 3.1 节。

## 1. 当前审计（2026-12-29，v5.0.0-beta.1 手动同步后）

**结论：上游 `v5.0.0-beta.1`（`e134fde5`）已通过 merge commit `21b86d51` 合入 fork；`upstream/main` 在 tag 之后还有 3 个未发布提交，本次未合入。fork 的 SUI/保活、后台麦克风前台、fork 发布流程与文档全部保留；DashScope 百炼默认端点与 Workspace ID 能力迁移到 v5 内置插件。版本推进到 `5.0.0-beta.1-sui.1` / `versionCode 186`，合并 main 后由 release workflow 构建（v5 release workflow 会按 `beta` 自动标记 Pre-release，并跳过 `version.json` 更新）。**

| 项目 | 审计值 |
|---|---|
| fork 同步前 `origin/main` | `55699908`（Merge PR #14，自动同步 workflow 文档） |
| 同步分支 / merge commit | `chore/sync-upstream-5.0.0-beta.1`；分支 merge `21b86d51`（双亲 `55699908` + `e134fde5`）；PR #15；main merge `11000ae4` |
| 上游 tag | `v5.0.0-beta.1` = `e134fde521c244049ced2cb3f03c8cb02ae7114e` |
| 上游 `upstream/main` | `8f2c651f`（比 tag 多 3 个提交：`fa976c20` 移除 hiddenapibypass/预测返回开关、`9c9f420e` 清理 Kotlin 警告、`8f2c651f` 隔离翻译下载入口 R8 lambda；本次未合入） |
| 冲突文件 | 21 个：`Prefs.kt`、`PrefsKeys.kt`、`DashScopePrefsCompat.kt`、旧 DashScope 引擎/UI（5 个 `UD`）、`AsrSettingsRouteContent/Contract.kt`、5 个 `strings_dashscope.xml`、`DashScopePrefsCompatTest.kt`、`app/build.gradle.kts`、`app/proguard-rules.pro`、`.github/workflows/release-on-version-bump.yml`、`CHANGELOG*.md` |
| 冲突解决 | DashScope 采用上游 v5 插件架构：删除旧引擎/设置页/路由与旧测试；`Prefs.kt`/`PrefsKeys.kt`/`strings_*` 取上游；`build.gradle.kts` 仅保留 fork 版本字段并推进；`proguard-rules.pro` 合并 SUI 与上游插件保留规则；release workflow 取上游 v5、恢复 fork 的 `GITHUB_REPOSITORY` download_url 适配并更新 helper 合同测试；CHANGELOG 由 helper 生成并保留全部历史 |
| DashScope 迁移 | 内置 `dashscope.bibi-asr.js` 恢复 `cn`/`intl` 为阿里云百炼（`dashscope.aliyuncs.com` / `dashscope-intl.aliyuncs.com`），保留 `qianwen_cn`/`qianwen_intl` 为千问 MaaS；发送 `X-DashScope-WorkSpace`（仅百炼/自定义端点）；`manifest-lock.json` 增加 `workspaceId` 配置字段、区域选项、百炼域名白名单并更新 sha256/版本 `1.3.1`；`LegacyPrefsKeys.kt` + `LegacyProviderConfigFields.kt` 迁移旧 `dash_workspace_id`；`DashScopePrefsCompat.normalizeDashRegion` 保留 qianwen 区域 |
| 本次验证 | `:app:compileDebugKotlin` 通过；`:app:ktlintMainSourceSetCheck` 通过；聚焦 `DashScopePrefsCompatTest` 6/6 通过；`scripts/test_upstream_sync.py` 36/36 通过；`scripts/test_dashscope_plugin_contract.py` 4/4 通过；`node --check` 通过。完整 `:app:compileDebugUnitTestKotlin` 仍被 3 个既有无关测试源编译错误阻塞（`VadDetectorTuningTest`、`InputConnectionHelperStreamingPreviewTest`、`KeyboardLayoutBundleTest`）；`OpenSourceVadEndToEndVerificationTest` 因上游 v5 删除多个旧引擎文件而基线失败，未修改该测试 |
| 保留特性 | SUI 直连/增强保活、普通保活自愈、后台麦克风前台、DashScope 百炼端点/Workspace（插件实现）、fork 发布流程/文档 |
| 本次决策 | 只同步上游 release tag（与自动 workflow 一致），不合入 tag 后 3 个未发布提交；合并后关闭 issue #13 |
| 落地结果 | PR #15 已合并（`11000ae4`）；Release workflow run `52546002519` 成功，发布 Pre-release `v5.0.0-beta.1-sui.1`（`arm64-v8a` + `armeabi-v7a` APK）；按上游 v5 行为 `version.json` 保持 `4.7.2-sui.1`；issue #13 已关闭；手动 `upstream-sync.yml` dry run `52549994818` 成功 |

## 1.1 历史审计（2026-12-24，v4.7.2 同步后）

**结论：上游 `upstream/main` `03628dc7`（v4.7.2，15 个提交）已合入 fork 同步分支，合并后 `upstream/main` 是 HEAD 祖先，upstream-only = 0。fork 的 SUI/保活、后台麦克风前台、百炼端点/Workspace、fork 版本/文档等本地特性全部保留。本次同步并推进版本到 `4.7.2-sui.1` / `versionCode 185`；合并 main 后由 release workflow 构建发布。**

| 项目 | 审计值 |
|---|---|
| fork 同步前 `origin/main` | `55ba641e`（Merge PR #10，`v4.7.1-sui.4`） |
| 同步分支 / merge commit | `chore/sync-upstream-4.7.2`；merge `53255650`（双亲 `55ba641e` + `03628dc7`） |
| `upstream/main` | `03628dc7`（v4.7.2） |
| merge-base（合并后） | `03628dc7` |
| upstream 独有提交 | **0**（`git rev-list --count HEAD..upstream/main`） |
| fork-only 提交 | 38（`git rev-list --count upstream/main..HEAD`，含 merge、文档与版本提交） |
| 本次冲突文件 | `CHANGELOG.md`、`CHANGELOG_EN.md`、`app/build.gradle.kts`（仅 `versionName`）、`version.json` |
| 冲突解决 | CHANGELOG 新增 `v4.7.2-sui.1` 段、放入上游 v4.7.2 段并保留全部 fork 历史；build.gradle.kts 保留 fork 版本字段并推进版本、接受其余上游构建/依赖改动；version.json 发布前保留 fork 当前内容（发布后由 workflow 更新） |
| fork 相对上游差异 | `git diff --shortstat upstream/main..HEAD`：58 files changed, 2644 insertions(+), 169 deletions(-) |
| 保留特性 | SUI 直连/增强保活、普通前台自愈、后台麦克风前台、百炼端点/Workspace、fork 版本与发布文档 |
| 构建工具链 | 跟随上游 v4.7.2（含 Kotlin 2.5.0、JVM 21 等自动合并改动）；不改变 fork 发布版本 |
| 本次用户决策 | 同步并推进版本到 `4.7.2-sui.1` / `versionCode 185`，合并后由 release workflow 构建发布；CHANGELOG 保留全部历史并把上游 v4.7.2 段置顶；仅同步 `upstream/main`；同步分支 + PR；文档同步更新 |

**v4.7.2 功能核对**：截图中的 `RecognizerIntent`、StepAudio 2.5、Hy ASR 3.0、备份选择/加密、Gemini Transcribe/Live、AI 编辑原生模式、设置页滚动位置等提交均已是 fork 祖先；本次补入的是后续设置 UI 重构（界面缩放、顶部模糊、Miuix 导航/返回手势）、JVM 21 目标与版本提交。

> 注：`upstream/main` `03628dc7` 位于 v4.7.2 tag `7d70c468` 之后 13 个提交（设置 UI/JVM21 等），本次按“同步 upstream/main”决策一并合入；`CHANGELOG` 的 v4.7.2 段不包含这些 post-tag 改动，下次发版需补充说明。

### 本次同步验证（2026-12-24）

- `git merge-base --is-ancestor upstream/main HEAD`：退出 0；`git diff --check`：通过；合并后无冲突标记。
- 版本推进：`app/build.gradle.kts` 为 `versionName = "4.7.2-sui.1"`、`versionCode = 185`；`version.json` 发布前保持 fork 当前内容，发布成功后由 release workflow 更新；PR 合并前未创建 tag/release。
- 构建/格式：JDK 21 + Android SDK 37.2 + build-tools 37.0.0（工作区副本）+ Gradle 9.9.3 + Kotlin 2.5.0；`./gradlew :app:compileDebugKotlin :app:ktlintMainSourceSetCheck --no-daemon` 通过（`--rerun-tasks` 时主源码编译/ktlint 亦通过）。
- 单测：完整 `:app:testDebugUnitTest` 仍被既有无关测试源编译错误阻塞（`AsrVendorRegistryTest`/`CurrentAsrConstructionBaseline`、`VadDetectorTuningTest`、`InputConnectionHelperStreamingPreviewTest`、`KeyboardLayoutBundleTest`，与知识库基线一致）；使用临时源集过滤运行 fork 相关纯 JVM 测试共 5 个测试类 18 个用例，全部通过（`DashscopeRecognitionWorkspaceTest` 3、`DashScopePrefsCompatTest` 10、`SuiInitStateTest` 3、`RecoveryLaunchGateTest` 1、`StableForegroundTimerPolicyTest` 1）。未修改仓库测试文件或门禁。
- 未运行 `assembleRelease`；无真机验证。

## 2. 冲突热点与处理规则

分级依据：`git diff --name-status upstream/main..HEAD` 的 58 个文件（fork 侧改动量/耦合度）+ 上游历史触达次数。**触达数** = `git rev-list --count upstream/main -- <path>`，表示上游历史改过该文件的提交数；**不是**“最近 200 个上游提交内”。`git log -n 200` 对 `app/build.gradle.kts` 也是 195，未触顶。上游当前无独有提交，下表是**未来同步的预测**。

| 级别 | 文件（上游触达） | Fork 改动 / 关键不变量 | 解决规则 |
|---|---|---|---|
| 高 | `ui/floating/`：`FloatingKeepAliveService.kt`(11)、`KeepAliveCoordinator.kt`(1)、`PrivilegedAccessManager.kt`(3)、`PrivilegedAccessibilityRecovery.kt`(1)、`PrivilegedKeepAliveUserService.kt`(1) | SUI 直连 + P2 看门狗/普通前台自愈；fork 改动集中、上游易改同一生命周期 | 逐 hunk 重放 fork 改动；禁止整文件 `--ours/--theirs`；保留 SUI 分支、journal key、重试/代次/owner 校验；上游改签名时同步改 fork 调用方 |
| 高 | `api/AsrRecognitionService.kt`(48) | 录音前进入 microphone 前台；保活开启时跨会话保持；异常/超时/销毁清理 | 先合入上游识别修复，再重放 `RecognitionMicForeground` 调用、`shouldKeepMicForeground` 与全部清理路径 |
| 高 | `AndroidManifest.xml`(65) | `AsrRecognitionService` 增加 `android:foregroundServiceType="microphone"` | 保留该属性与 `FOREGROUND_SERVICE_MICROPHONE`/`SPECIAL_USE` 权限；合并上游新增 service/alias；若上游改图标则重跑生成器 |
| 高 | `res/values*/strings_floating.xml`（5 个 locale；上游 31/31/30/30/14） | 3 条 SUI 提示 + 4 个麦克风通知字符串 | 5 个文件全部保留；上游新增 key 一并保留；SUI 文案不能退回“仅 Porter/Shizuku” |
| 高 | `OtherSettingsActions.kt`(5)、`OtherSettingsScreen.kt`(16) | 前置检查改 `suspend`；SUI 可用时优先 SUI，不直接判 root | 保留 `suspend` 签名、`isServiceGranted(context)` 与 `isSuiAvailable` 顺序；合并上游设置项 |
| 中 | `app/build.gradle.kts`(195) | `versionName = "4.7.2-sui.1"`、`versionCode = 185`、`dev.rikka.shizuku:api:13.1.5` 及注释 | 保留 Shizuku API 依赖；本次已按规则推进到 `4.7.2-sui.1` / `185`；后续发版改为 `<上游>-sui.N` 并递增 versionCode；合入上游依赖/构建改动 |
| 中 | `proguard-rules.pro`(11) | 保留 `PrivilegedKeepAliveUserService` 及 `rikka.shizuku`/`rikka.sui`/`moe.shizuku` 反射规则 | 追加/保留 fork 规则，不删上游规则；缺 keep 会导致 SUI 反射构造/`newProcess` 失败 |
| 中 | `App.kt`(25) | `SuiPrivilegedBackend.init(this)`，且位于 `KeepAliveCoordinator.init(this)` 之前 | 保留初始化及顺序；合并上游其他启动初始化 |
| 中 | `README.md`(71)、`README_EN.md`(52) | 末尾新增“测试分支：SUI / 保活 P2 加固”段 | 中英同步；保留 fork 段与 release 链接；上游 README 改动合入，必要时移动段落位置 |
| 中 | `CHANGELOG.md`(68)、`CHANGELOG_EN.md`(65) | 顶部新增 `v4.7.1-sui.1/.2/.3` 三个版本 | 中英同步；上游新版本条目放前、fork 条目紧随；保持 `## v<version> (日期)` 标题；下次上游发版时顶部几乎必冲突 |
| 中 | `settings.gradle.kts`(6) | 当前无差异；仅 `:scripts` 迁移落地后才加 `include(":scripts")` | 当前不要改；迁移落地后保留 `:app` 并追加 `:scripts`；迁移 PR 与同步 PR 分开 |
| 中 | `.gitignore`(34) | 增加 `.kotlin` | 保留 `.kotlin` 与上游条目；`.superpowers/`、`dist/`、`app/build`、`release-artifacts` 不提交 |
| 低 | fork 新增：`SuiPrivilegedBackend.kt`、`SuiInitState.kt`、`RecognitionMicForeground.kt`、3 个测试（`RecoveryLaunchGateTest`、`StableForegroundTimerPolicyTest`、`SuiInitStateTest`）、`docs/superpowers/` 2 个文档、`UPSTREAM_SYNC.md` | 上游均 0 触达（`git rev-list --count upstream/main -- <path>` = 0） | 保留，不要被同步删除；若上游新增同名路径再人工合并 |
| 低 | 共享上游基础设施（**不是 fork-only**）：`scripts/generate_app_icons.py`(1)、`scripts/prune_silero_vad.py`(1)、`app/libs/foxlet/rebuild.py`(1)、`.github/workflows/release-on-version-bump.yml`(24)、`version.json`(164) | 共享基础设施，但 fork 已对 release workflow 做版本后缀/仓库分支适配，`version.json` 也保持 fork 当前发布内容（发布后由 workflow 更新），**非逐字节一致**；上游近期有改动：`d149cb57`（图标）、`112b7b8e`（VAD）、`6dd7a33f`（`app/libs/foxlet/rebuild.py`）、`b5ffbc4b` 等（workflow） | 上游改动直接合入；`:scripts` 迁移待批准，替换/删除 Python 前先对齐上游版本，否则制造新的 fork 分歧；`version.json` 由发布自动更新；本次发布前保留 fork 当前内容（4.7.1-sui.4/184），合并发布后更新为 4.7.2-sui.1 |

### 2.0 v5 插件架构补充（2026-12-29）

- `dashscope.bibi-asr.js`、`manifest-lock.json`、`LegacyPrefsKeys.kt`、`LegacyProviderConfigFields.kt` 属于 fork 已定制文件：上游后续改动内置插件/迁移字段时会与 fork 冲突（自动同步会按阻塞 issue 处理）。重新同步时按本文件第 1 节 DashScope 迁移说明重放改动，并同步更新脚本内嵌 `manifest` 与 `manifest-lock.json` 的 `sha256`、区域选项/workspace 字段与域名白名单。
- `scripts/test_dashscope_plugin_contract.py` 是 fork 插件补丁的静态合同测试；运行 `python3 -m unittest scripts/test_upstream_sync.py scripts/test_dashscope_plugin_contract.py`。
- release workflow 必须保留 fork 的 `GITHUB_REPOSITORY` 版本更新 URL（两处 `version.json` 写入步骤），`test_upstream_sync.py` 已有断言防回归。
- 上游 v5 release workflow 会自动识别 `versionName` 预发布后缀（如 `-beta`）并跳过 `version.json` 更新；fork 当前 `5.0.0-beta.1-sui.1` 会发布为 Pre-release。

### 2.1 高优先级不变量（逐项核对）

- **SUI 直连（不能退回 Porter-only）**：`PrivilegedMethod` 保留 `Sui`；`isServiceGranted(context)` 先 Porter 后 SUI；`requestPermission()` 在 SUI 可用时优先 SUI；`App` 启动调用 `SuiPrivilegedBackend.init`。SUI 通过 `rikka.shizuku`/`Sui.init` 取得 binder，不依赖管理器应用；`PrivilegedKeepAliveUserService` 由 SUI/Shizuku user service 绑定。
- **SUI 生命周期**：初始化/重连串行并移出主线程；binder 死亡后尝试点为 2s/5s/15s（等待间隔 2s/3s/10s）；shell 命令 15s 超时、stdout/stderr 并发排空、每流最多保留 64 KiB，先清理进程再取输出快照。
- **看门狗与自愈（P2）**：`PrivilegedKeepAliveUserService` 用代次 + `OwnerGuardedStart`；`recover` 不持客户端锁执行外部命令，`am broadcast` 前校验当前 owner/代次；保留公开无参构造与 ProGuard。`KeepAliveCoordinator` 的 `sui_started`/`root_started` journal 分开，陈旧 root 记录不得阻塞 SUI；普通前台启动不依赖 watchdog，特权启动失败回退普通启动；启动冷却只约束特权 shell。
- **前台保活策略**：`FloatingKeepAliveService` 显式以 `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` 启动并保留 `START_STICKY`；意外 timeout/destroy 按 2s/10s/60s 退避、10 分钟最多 3 次、稳定前台 2 分钟重置；系统明确拒绝后台 FGS 后不重试；重复 accepted start 重新 arm 稳定计时器。
- **麦克风前台（sui.2 修复）**：保留 Manifest `foregroundServiceType="microphone"`、`RecognitionMicForeground` 及 `AsrRecognitionService` 的 `micForegroundActive`/清理路径；`floatingKeepAliveEnabled || floatingKeepAlivePrivilegedEnabled` 为真时跨会话保持，未开保活时每会话退出；`onDestroy` 强制停止。
- **字符串**：5 个 locale（`values`、`values-zh-rCN`、`values-zh-rTW`、`values-ja`、`values-ar`）的 `strings_floating.xml` 都必须含 `notif_channel_recognition_mic`、`notif_channel_recognition_mic_desc`、`notif_recognition_mic_title`、`notif_recognition_mic_desc`；`toast_shizuku_permission_waiting`、`toast_shizuku_permission_request_failed`、`toast_shizuku_or_root_unavailable` 的 SUI 文案三处都要保留。
- **设置页**：`checkPrivilegedKeepAlivePreconditions` 与 `autoEnablePrivilegedKeepAliveAfterGranted` 的 `suspend` 签名保留；SUI 可用时不因 root 可用而跳过 SUI 授权路径。
- **图标/别名**：若上游改了 `images/new-design/`、`app/src/main/res-app-icons/` 或 Manifest 的 `BEGIN/END GENERATED ICON ALIASES` 块，重跑图标生成器并检查 diff；不要手改生成块。

### 2.2 通用冲突处理规则

1. **保留双方（keep both）**：禁止 `git checkout --ours/--theirs <file>` 整文件了事；也禁止直接 `git merge -X ours`。
2. 用 `git diff upstream/main..HEAD -- <file>` 看 fork 相对上游改了什么（合并提交前 `HEAD` = fork）；以它作为“需要重放”的参考。
3. 先合上游语义/重构，再重放 fork hunk；同一位置冲突时合并成一份新代码，双方功能都保留。上游改 API 签名时，适配 fork 调用方与测试，不要靠删功能/删测试让编译通过。
4. 每次解决完运行 `git diff --check`；构建/测试失败时先看是否由冲突解决遗漏导致，再归因上游。
5. `scripts/` 与 `.github/workflows/release-on-version-bump.yml` 目前是上游共享设施；`:scripts` 迁移未获批前不要在同步分支重写它们。

## 3. 标准同步流程

> 在 `D:\Project\BiBi-Keyboard` 执行；`YYYYMMDD` 用当天日期。`main` 是共享分支，**禁止 force-push / rebase / reset**。

1. **刷新并审计**（`:scripts` 迁移落地后可用 `./gradlew.bat :scripts:run --args="upstream-status --fetch"` 替代手工步骤）：

```powershell
git fetch origin --prune
git fetch upstream --prune
git status --short --branch
git rev-parse origin/main upstream/main
git merge-base origin/main upstream/main
git rev-list --count upstream/main..origin/main
git rev-list --count origin/main..upstream/main
git merge-tree --write-tree --name-only upstream/main HEAD   # 0=无冲突；非 0 看冲突路径
```

2. **从 `origin/main` 建同步分支**：

```powershell
git switch -c sync/upstream-YYYYMMDD origin/main
```

3. **合并上游**（先不提交，便于审阅；如提示 `Already up to date` 则上游无新提交，结束）：

```powershell
git merge --no-commit --no-ff upstream/main
```

4. **冲突检查与定位**（`ours` = 当前 sync/fork，`theirs` = upstream）：

```powershell
git diff --name-only --diff-filter=U
git checkout --conflict=diff3 <file>      # 仅对冲突文件；生成含 base/ours/theirs 的标记
git diff --cc -- <file>                   # 合并后的组合 diff
git log --merge -p -- <file>              # 双方自 merge-base 起改过该文件的提交
git diff upstream/main..HEAD -- <file>    # fork 侧改动参考（提交合并前 HEAD=fork）
git show :1:<file>; git show :2:<file>; git show :3:<file>   # base / ours / theirs
```

按第 2 节规则逐文件解决；`git add <file>` 标记已解决。全部解决后：

```powershell
git diff --cached --check
git status --short
```

5. **提交合并**（`--no-commit` 时用 `git commit` 完成；保留默认 merge message 或补充同步说明）：

```powershell
git commit
```

6. **验证**：执行第 4 节；按第 5 节更新 `CHANGELOG*.md`、`README*.md` 与 `app/build.gradle.kts` 的版本号（`version.json` 不手改），并刷新本文第 1 节审计数字（日期、commit、计数、merge-tree）。本次 2026-12-24 同步按第 5 节推进版本到 `4.7.2-sui.1` / `185`，合并 main 后由 release workflow 构建发布；`version.json` 由发布自动更新。

7. **推送、PR、合并**：

```powershell
git push -u origin sync/upstream-YYYYMMDD
```

向 `main` 开 PR；描述附上：上游新提交范围、冲突文件及解决规则、第 4 节验证结果、版本策略。**必须用 merge commit 合并，禁止 squash/rebase merge**（否则上游提交不再位于 `main` 祖先链，下次同步会重复冲突）。合并后：

```powershell
git fetch origin --prune
git merge-base --is-ancestor upstream/main origin/main   # 应为 0
```

**上游 force-push 时**：`git fetch upstream --prune` 后重新跑第 1 步审计（merge-base 可能变化、旧提交可能不可达），把新的 `upstream/main` 正常 merge 进 `main` 并解决冲突；不要改写 `main` 历史。**不要**因为“看起来落后”把 main reset 到上游。

## 3.1 自动同步 workflow（2026-12-29 新增）

`.github/workflows/upstream-sync.yml` 每天 UTC 03:00（北京时间 11:00）检查 `BryceWG/BiBi-Keyboard` 最高 SemVer 的 GitHub Release（含 Pre-release；旧维护版即使更晚发布也不会回退；同版本按发布时间 tie-break），也支持手动 `workflow_dispatch`（`dry_run=true` 只做检测、合并与版本准备，跳过 helper 单测/构建、不推送/不建 PR/不合并/不发布/不建 issue）。

自动流程（job 分离：`prepare` 有写权限但只运行 `/tmp` 可信 helper + git/gh，不执行合并后的代码/测试；`verify` 只读执行 helper 单测与构建；`finalize` 不 checkout 只做 merge/dispatch；`report-verify-failure` 只报 issue）：

1. 取 Release tag，若已是 `main` 祖先则直接结束；否则计算版本 `<上游完整版本>-sui.N`（同上游版本递增 `N`）与 `versionCode = max(current, upstream) + 1`；拒绝低于当前 fork 基线的上游版本。
2. `prepare` job 执行 `git merge --no-commit --no-ff <tag>`。自动解决白名单元数据冲突：`app/build.gradle.kts`（仅 `versionName`/`versionCode` 行）、`version.json`（保留 fork 侧，发布后由 release workflow 更新）、`CHANGELOG.md`/`CHANGELOG_EN.md`（保留 fork 历史并加入上游新段）。其他任何冲突都停止，不推送、不合并、不发布，并创建/更新 issue。
3. `prepare` 先把可信 helper 从 `HEAD:scripts/upstream_sync.py` 复制到 `/tmp`，再用 `python3 -I -P /tmp/upstream_sync.py`（隔离模式）计算版本、处理冲突和准备发布文件；更新 `versionName`/`versionCode`，生成中英文 `v<version>` release notes 段落，并替换 README 中当前版本与当前版本所在行的上游基线（不改历史段落）。
4. `prepare` 推送分支 `chore/sync-upstream-<tag>-<run_id>-<run_attempt>` 并用 `GITHUB_TOKEN` 创建 PR。PR 在构建前创建，但只有 `verify` job（`contents: read`，checkout 该分支）运行 helper 单测 `python3 -m unittest discover -s scripts -p 'test_upstream_sync.py' -v` 与 `./gradlew --no-daemon :app:compileDebugKotlin :app:ktlintMainSourceSetCheck` 通过后，`finalize` 才会合并。
5. `finalize` job 用 **merge commit** 合并 PR（轮询 mergeable），轮询 `main` ref 直到等于 merge commit，然后显式 `gh workflow run release-on-version-bump.yml --ref main -f force_release=true` 触发原有 release workflow（仅 dispatch 命令失败时重试；成功确认 run 出现，不重复 dispatch；`GITHUB_TOKEN` 的 push 不会自动触发其他 workflow）。合并成功后删除同步分支；`version.json` 由 release workflow 发布后更新。
6. 任一阶段失败都会创建/更新 issue：`prepare` 失败附冲突文件/解析输出（拿到 tag 前失败则标题回退 `[upstream-sync] workflow failed`）；`verify`（单测或构建）失败由 `report-verify-failure` job 报 issue 并保留未合并 PR；`finalize` 失败提示 PR 可能已合并但 Release 未触发。同一 tag 的 `[upstream-sync] <tag> blocked` issue 仍处于 open 状态时，后续定时/手动运行会跳过（关闭 issue 后可重试）；dry run 不受此限制且不建 issue。

需要仓库设置：`can_approve_pull_request_reviews=true`（允许 `GITHUB_TOKEN` 创建/合并 PR）且 Issues 已启用（本仓库此前关闭，2026-12-29 已启用）。workflow 按 job 声明最小权限，顶层 env 定义 `UPSTREAM_REPO`/`FORK_REPO`，不把上游构建与写权限放在同一 job。

注意：
- 当前上游最高 Release 为 `v5.0.0-beta.1`，其与 fork 存在代码/资源/上游 release workflow 冲突（21 个文件）。2026-12-29 首次实际运行 `52527864539` 已在冲突处理阶段停止并创建 issue [#13](https://github.com/Iksutuy/BiBi-Keyboard/issues/13)，未推送/未合并/未发版；第二次运行 `52528033821` 检测到 open issue 后跳过。代码冲突需人工处理后，关闭 issue 再重试。
- 现有 `release-on-version-bump.yml` 未修改且固定 `prerelease: false`：即使同步上游 Pre-release，fork 的 GitHub Release 仍按正式 Release 标记。
- 若 Release workflow 被 dispatch 后自身构建失败，同步 workflow 不等待/不自动重试；失败在 Actions 中独立可见，可手动 force_release 重跑。

## 4. 合并后验证清单

迁移落地后按顺序执行；当前分支尚无 `:scripts` 任务，第 1、2 项用下方回退：

```powershell
./gradlew.bat :scripts:test
./gradlew.bat :scripts:run --args="generate-app-icons --check"
./gradlew.bat :app:compileDebugKotlin
./gradlew.bat :app:ktlintMainSourceSetCheck
./gradlew.bat :app:testDebugUnitTest --tests "com.brycewg.asrkb.ui.floating.*"
$env:GRADLE_OPTS = "-Xmx5g"; ./gradlew.bat :app:assembleRelease   # Git Bash: GRADLE_OPTS=-Xmx5g ./gradlew.bat ...
```

- **图标检查当前回退**（现有脚本没有 `--check`，生成是幂等的）：先 `python scripts/generate_app_icons.py`，再 `git diff --exit-code -- app/src/main/res-app-icons app/src/main/AndroidManifest.xml`；无 diff 即通过。
- **单测说明**：`:scripts:test` 属于 `scripts` 模块，与 `app` 单测是两套。全量 `:app:testDebugUnitTest` 目前被**既有无关测试源 API 不匹配**阻塞（`4.7.1-sui.3` 起记录）；同步 PR 只需聚焦 `ui.floating` 测试（必要时沿用既有隔离方式），**不要在同步 PR 顺手修无关测试**。
- **Release 构建**：默认堆会 OOM，需 `GRADLE_OPTS=-Xmx5g`；签名由 `KEYSTORE_FILE`/`KEYSTORE_PASSWORD`/`KEY_ALIAS`/`KEY_PASSWORD` 环境变量提供。
- **APK 检查（用本机 Android SDK 的 `aapt2`/`apksigner`，不要用 adb；不在 PATH 时写完整路径）**：

```powershell
$apk = "app/build/outputs/apk/release/app-release-<versionName>-arm64-v8a.apk"
aapt2 dump badging $apk | Select-String "package:|uses-permission"
aapt2 dump xmltree $apk --file AndroidManifest.xml | Select-String "AsrRecognitionService|FloatingKeepAliveService|foregroundServiceType"
apksigner verify --print-certs $apk
```

核对：`versionName` 为 `<上游>-sui.N`、`versionCode` 已递增、ABI 正确；签名证书与上一版测试/发布证书一致（同签名可覆盖安装）；`AsrRecognitionService` 带 microphone 类型、`FloatingKeepAliveService` 带 specialUse，且含 `FOREGROUND_SERVICE_MICROPHONE`、`FOREGROUND_SERVICE_SPECIAL_USE` 权限；资产名与 `UpdateApkNaming.kt` 的 `app-release-<version>-<abi>.apk` 一致。
- **发布与记录**：`versionCode` 递增才会触发 `.github/workflows/release-on-version-bump.yml`（仅改 `versionName` 会被跳过，除非 `workflow_dispatch` 勾选 `force_release`）；确认 Action 通过、GitHub Release tag 为 `v<versionName>`、中英文 release notes 与资产正确；工作流会自动提交 `version.json`，之后先 `git fetch origin` 并同步本地 `main` 再继续。
- **工作区**：`git status --short` 只应有预期文件；不要提交 `.superpowers/`、`app/build/`、`build/`、`release-artifacts/`、`dist/`、`local.properties` 或其他本地产物。

## 5. 发布与版本策略

- **版本基线**：同步后以 `upstream/main` 的 `versionName` 为基线加 fork 后缀。例：上游 `4.8.0` → `4.8.0-sui.1`；同一上游基线上的后续 fork 修复依次 `.2`、`.3`。本次 2026-12-24 同步按此规则推进到 `4.7.2-sui.1` / `185`（上游 4.7.2 的 184 + fork 后缀 1）。
- **versionCode**：每次发布严格递增，取 `max(导入的上游 versionCode, 上一个 fork 发布 versionCode) + 1`；必须大于两端已发布版本，保证升级顺序。例：上游 `4.8.0` 的 versionCode 为 `N` → fork `4.8.0-sui.1` 用 `N+1`（若上一 fork 更高则再 +1）。`versionName` 变化本身不触发发布，`versionCode` 变化才触发。
- **CHANGELOG**：在 `CHANGELOG.md` 与 `CHANGELOG_EN.md` 顶部各加 `## v<versionName> (YYYY-MM-DD)`；同步发布写明“包含上游 X.Y.Z 的哪些变更 + fork 的 SUI/P2 变更”；两语言同步；标题必须是 `## v<versionName>`，工作流据此提取 release notes。
- **README**：更新 fork 的“测试分支：SUI / 保活 P2 加固”段（版本号、release 链接、验证/未验证说明），中英同步；上游重构 README 时保留该段并放到合适位置。
- **发布工作流（上游基础设施）**：`.github/workflows/release-on-version-bump.yml` 与上游同源，但 fork 已做版本后缀与仓库分支适配（非逐字节一致）；同步时合并上游改动并保留 fork 适配。push `main` 且 `versionCode` 变化时：Java 21、Gradle 构建；有 keystore secrets 时签名构建 `arm64-v8a` + `armeabi-v7a` Release（`app-release-${VERSION}-${ABI}.apk`），无 keystore 时回退 Debug（`app-debug-${VERSION}-${ABI}.apk`）；从 CHANGELOG 提取中英文 notes，创建 `v${VERSION}` Release，并用内联 Python 更新 `version.json` 后提交回 main（`[skip ci]`）。**内联 Python 是上游 CI 基础设施，同步 PR 不要重写**；若要替换应另立变更并评估与上游的分歧。
- **`version.json` 注意**：fork 的 release workflow 使用 `GITHUB_REPOSITORY` 生成 `download_url`，发布后指向 fork；本次同步发布前保留 fork 当前内容，发布成功后由 workflow 更新为 `4.7.2-sui.1`。不要在同步 PR 手改 `version.json`。
- **本地测试分发 / dist README**：若沿用 `dist/`，把签名 APK 按现有惯例命名复制到 `D:\Project\dist\BiBi-Keyboard-<versionName>-test-<abi>.apk`（如 `BiBi-Keyboard-4.7.2-sui.1-test-arm64-v8a.apk`），并更新工作区 `dist/README.txt`（**不在仓库内，不提交**）：versionName/versionCode、签名与覆盖安装说明、已验证/未验证项、已知问题、Release 链接。当前 `4.7.2-sui.1` 的 versionCode 185 大于上游 `4.7.2` 的 184，合并 main 会触发 release workflow；下次发版继续递增。
- **release assets**：保持 `app-release-<version>-<abi>.apk` 命名与 `UpdateApkNaming.kt` 一致；两个 ABI 都要出包；保持签名证书与上一版一致。

## 6. 紧急回退

- **PR 未合并**：直接关闭 PR，或在 `sync/upstream-YYYYMMDD` 上修复后重跑第 4 节；不要 force-push `main`。
- **已合并且构建/运行回归**：从最新 `main` 切 `revert/upstream-sync-YYYYMMDD`，回退 **PR 的合并提交**（第一父是 `main`；若直接把 upstream merge 进 main，则回退该 merge）：

```powershell
git switch -c revert/upstream-sync-YYYYMMDD origin/main
git revert -m 1 <sync-PR-merge-commit>
# 解决冲突，跑第 4 节关键项
git push -u origin revert/upstream-sync-YYYYMMDD
```

提 PR 合回 `main`。**不要** `git reset --hard`、不要 force-push `main`；保留 `upstream` remote 与 `upstream/main` ref。
- **回退后的同步**：merge 提交仍在历史中，`git merge-base --is-ancestor upstream/main origin/main` 仍为 0，但工作树已撤销上游改动；下次重新同步前先 `git revert <revert-commit>`（revert the revert）或在新分支上重新合并新的 `upstream/main`。单纯再次 `git merge upstream/main` **不会**自动恢复已被回退的上游改动（上游提交已是祖先）。重新同步前重跑第 1 节审计。
- **发布已触发**：优先用修复 PR 前滚，不删除已发布 tag/release、不改写 `main`；必要时用 `workflow_dispatch` 的 `force_release` 重发正确版本，并在 CHANGELOG 与 `dist/README.txt` 记录回退/重发情况。

## 附：本次审计命令（2026-12-24）

```powershell
git fetch upstream --prune
git ls-remote origin refs/heads/main
git ls-remote upstream refs/heads/main
git rev-parse origin/main upstream/main
git merge-base origin/main upstream/main
git rev-list --count upstream/main..origin/main
git rev-list --count origin/main..upstream/main
git log --oneline upstream/main..origin/main
git merge-base --is-ancestor upstream/main origin/main
git merge-tree --write-tree --name-only upstream/main HEAD
git diff --name-status upstream/main..origin/main
git diff --shortstat upstream/main..origin/main
git diff --quiet upstream/main..origin/main -- .github scripts app/libs/foxlet
git rev-list --count upstream/main -- <path>     # 逐文件上游历史触达数
```
