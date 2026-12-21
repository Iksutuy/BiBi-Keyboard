# 上游同步审计与操作手册（UPSTREAM_SYNC）

> 对象：fork `Iksutuy/BiBi-Keyboard`（origin）同步上游 `BryceWG/BiBi-Keyboard`（`upstream`）。
> 审计基准：2026-12-20（2026-12-21 更新状态）；当前分支：`docs/knowledge-base`。
> 本文只描述审计结论与操作流程，不改代码；同步 PR 不要顺手混入工具链迁移。

## 1. 当前审计（2026-12-20）

**结论：fork 领先上游 22 个提交，上游独有提交 0；当前可无冲突合并。fork 不是“落后”，没有需要追赶的上游提交。**

| 项目 | 审计值（已执行 `git fetch upstream --prune`，并用 `git ls-remote` 核对 origin/upstream 远端 main 与本地 ref 一致） |
|---|---|
| `origin/main` | `fd2560d8`（Merge PR #5 `docs/fork-pain-readme`；PR #4 为 `5c7670bb`） |
| `upstream/main` | `7a80400451599cd6d321bf0567c2332ef6fee929`（`7a804004`，`fix(ime): keep navigation icons readable on Android 15 and later`） |
| merge-base | `7a80400451599cd6d321bf0567c2332ef6fee929`（= `upstream/main`；`git merge-base --is-ancestor upstream/main origin/main` 退出码 0） |
| fork-only 提交 | **22**（`git rev-list --count upstream/main..origin/main`），范围 `7a804004..fd2560d8` |
| upstream-only 提交 | **0**（`git rev-list --count origin/main..upstream/main`） |
| 合并预览 | `git merge-tree --write-tree --name-only upstream/main HEAD` → 退出码 0，tree `d3c8acff3bb8a57baa7be0c528e2da96d5155dbd`，无冲突文件 |
| 分支/工作区 | 审计文档已随 `FORK_KNOWLEDGE_BASE.md` 一起提交；新增知识库不改业务代码；`.superpowers/` 未跟踪、不提交 |
| 差异规模 | `git diff --shortstat upstream/main..origin/main`：**36 files changed, 1906 insertions(+), 111 deletions(-)** |

**22 个 fork-only 提交**（`git log --oneline upstream/main..origin/main`，新→旧）：

```text
fd2560d8 Merge pull request #5 from Iksutuy/docs/fork-pain-readme
09fa27c6 docs(README): add fork pain-point intro and Chinese VAD docs
5c7670bb Merge pull request #4 from Iksutuy/docs/p2-readme
f2ce2de4 docs(README): document SUI and keep-alive P2 hardening
55af588c Merge pull request #3 from Iksutuy/fix/keepalive-p2
85a27890 chore(release): prepare v4.7.1-sui.3 P2 keepalive
35172180 style: format keepalive policy signature
cc363fa8 style: format keepalive client signature
35f7bb22 fix: rearm stable keepalive timer on duplicate start
7cde41bf fix: bound keep-alive foreground retries
30c0d335 fix: guard watchdog broadcast process handoff
a908bab2 fix: snapshot SUI shell output after cleanup
cae1c350 fix: bound SUI shell output and timeout
5d8870aa fix: bound watchdog recovery and preserve SUI user service
f65234df fix: guard SUI received callback initialization
cb9d2e75 fix: serialize async SUI initialization and prechecks
8dc41bfa docs(spec): define SUI keep-alive P2 hardening
ebb34e42 docs(plan): scope SUI and keep-alive P2 hardening
2778a37b Merge pull request #2 from Iksutuy/fix/mic-foreground-background-recognition
9d3acd20 fix(recognition): keep microphone foreground state for background SpeechRecognizer
e501ff5a Merge pull request #1 from Iksutuy/feat/sui-keepalive
dd778206 fix(keepalive): recognize SUI for enhanced keep-alive
```

**怎么读这个结论**：`upstream-only = 0` 且 merge-base 就是 `upstream/main`，说明上游全部历史已经在 fork 中，当前不存在“上游有而 fork 没有”的提交。今后上游继续前进时：只改上游、fork 没碰的文件会干净合入；**只有双方都改了同一文件/同一 hunk 才产生冲突**。第 2 节按 fork 的 30 个变更文件与上游历史触达次数预测热点；当前 0 冲突不代表下一次一定 0 冲突。

> **工具状态（重要，待批准）**：把 Python 工具迁移为 Gradle `:scripts` Kotlin CLI（`upstream-status`、`generate-app-icons --check`、`prune-silero-vad`、`rebuild-foxlet`、`scripts/README.md`）的方案目前**待批准、尚未在本分支实现**：`settings.gradle.kts` 仍只有 `include(":app")`，`scripts/` 仍只有上游的 `generate_app_icons.py`、`prune_silero_vad.py`。下文 `./gradlew.bat :scripts:run ...` 均为**迁移落地后的目标入口**，并给出当前可用的 git/Python 等价操作；迁移前不要把它们当成已存在，也不要把 Python 重写混入同步 PR。

迁移落地后的目标入口（`scripts/README.md` 将记录细节）：

```powershell
./gradlew.bat :scripts:run --args="upstream-status --fetch"
./gradlew.bat :scripts:run --args="generate-app-icons --check"
./gradlew.bat :scripts:run --args="prune-silero-vad <source> <dest>"
./gradlew.bat :scripts:run --args="rebuild-foxlet"
```

当前等价：审计用第 3 节 git 命令；图标检查用 `python scripts/generate_app_icons.py` 后 `git diff --exit-code`；`prune-silero-vad`/`rebuild-foxlet` 分别对应现有 `scripts/prune_silero_vad.py` 与 `app/libs/foxlet/rebuild.py`，仅在 VAD/Foxlet 更新时使用，不属于每次同步的必跑项。

## 2. 冲突热点与处理规则

分级依据：`git diff --name-status upstream/main..origin/main` 的 30 个文件（fork 侧改动量/耦合度）+ 上游历史触达次数。**触达数** = `git rev-list --count upstream/main -- <path>`，表示上游历史改过该文件的提交数；**不是**“最近 200 个上游提交内”。`git log -n 200` 对 `app/build.gradle.kts` 也是 191，未触顶。上游当前无独有提交，下表是**未来同步的预测**。

| 级别 | 文件（上游触达） | Fork 改动 / 关键不变量 | 解决规则 |
|---|---|---|---|
| 高 | `ui/floating/`：`FloatingKeepAliveService.kt`(11)、`KeepAliveCoordinator.kt`(1)、`PrivilegedAccessManager.kt`(3)、`PrivilegedAccessibilityRecovery.kt`(1)、`PrivilegedKeepAliveUserService.kt`(1) | SUI 直连 + P2 看门狗/普通前台自愈；fork 改动集中、上游易改同一生命周期 | 逐 hunk 重放 fork 改动；禁止整文件 `--ours/--theirs`；保留 SUI 分支、journal key、重试/代次/owner 校验；上游改签名时同步改 fork 调用方 |
| 高 | `api/AsrRecognitionService.kt`(48) | 录音前进入 microphone 前台；保活开启时跨会话保持；异常/超时/销毁清理 | 先合入上游识别修复，再重放 `RecognitionMicForeground` 调用、`shouldKeepMicForeground` 与全部清理路径 |
| 高 | `AndroidManifest.xml`(64) | `AsrRecognitionService` 增加 `android:foregroundServiceType="microphone"` | 保留该属性与 `FOREGROUND_SERVICE_MICROPHONE`/`SPECIAL_USE` 权限；合并上游新增 service/alias；若上游改图标则重跑生成器 |
| 高 | `res/values*/strings_floating.xml`（5 个 locale；上游 31/31/30/30/14） | 3 条 SUI 提示 + 4 个麦克风通知字符串 | 5 个文件全部保留；上游新增 key 一并保留；SUI 文案不能退回“仅 Porter/Shizuku” |
| 高 | `OtherSettingsActions.kt`(5)、`OtherSettingsScreen.kt`(16) | 前置检查改 `suspend`；SUI 可用时优先 SUI，不直接判 root | 保留 `suspend` 签名、`isServiceGranted(context)` 与 `isSuiAvailable` 顺序；合并上游设置项 |
| 中 | `app/build.gradle.kts`(191) | `versionName = "4.7.1-sui.3"`、`versionCode = 183`、`dev.rikka.shizuku:api:13.1.5` 及注释 | 保留 Shizuku API 依赖；versionName 改为 `<上游>-sui.N`；versionCode 递增；合入上游依赖/构建改动，不保留旧版号 |
| 中 | `proguard-rules.pro`(11) | 保留 `PrivilegedKeepAliveUserService` 及 `rikka.shizuku`/`rikka.sui`/`moe.shizuku` 反射规则 | 追加/保留 fork 规则，不删上游规则；缺 keep 会导致 SUI 反射构造/`newProcess` 失败 |
| 中 | `App.kt`(25) | `SuiPrivilegedBackend.init(this)`，且位于 `KeepAliveCoordinator.init(this)` 之前 | 保留初始化及顺序；合并上游其他启动初始化 |
| 中 | `README.md`(71)、`README_EN.md`(52) | 末尾新增“测试分支：SUI / 保活 P2 加固”段 | 中英同步；保留 fork 段与 release 链接；上游 README 改动合入，必要时移动段落位置 |
| 中 | `CHANGELOG.md`(68)、`CHANGELOG_EN.md`(65) | 顶部新增 `v4.7.1-sui.1/.2/.3` 三个版本 | 中英同步；上游新版本条目放前、fork 条目紧随；保持 `## v<version> (日期)` 标题；下次上游发版时顶部几乎必冲突 |
| 中 | `settings.gradle.kts`(6) | 当前无差异；仅 `:scripts` 迁移落地后才加 `include(":scripts")` | 当前不要改；迁移落地后保留 `:app` 并追加 `:scripts`；迁移 PR 与同步 PR 分开 |
| 中 | `.gitignore`(34) | 增加 `.kotlin` | 保留 `.kotlin` 与上游条目；`.superpowers/`、`dist/`、`app/build`、`release-artifacts` 不提交 |
| 低 | fork 新增：`SuiPrivilegedBackend.kt`、`SuiInitState.kt`、`RecognitionMicForeground.kt`、3 个测试（`RecoveryLaunchGateTest`、`StableForegroundTimerPolicyTest`、`SuiInitStateTest`）、`docs/superpowers/` 2 个文档、`UPSTREAM_SYNC.md` | 上游均 0 触达（`git rev-list --count upstream/main -- <path>` = 0） | 保留，不要被同步删除；若上游新增同名路径再人工合并 |
| 低 | 共享上游基础设施（**不是 fork-only**）：`scripts/generate_app_icons.py`(1)、`scripts/prune_silero_vad.py`(1)、`app/libs/foxlet/rebuild.py`(1)、`.github/workflows/release-on-version-bump.yml`(24)、`version.json`(163) | 当前与上游逐字节一致；上游近期有改动：`d149cb57`（图标）、`112b7b8e`（VAD）、`6dd7a33f`（`app/libs/foxlet/rebuild.py`）、`b5ffbc4b` 等（workflow） | 上游改动直接合入；`:scripts` 迁移待批准，替换/删除 Python 前先对齐上游版本，否则制造新的 fork 分歧；`version.json` 由发布自动更新，不在同步 PR 手改 |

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

6. **验证**：执行第 4 节；按第 5 节更新 `CHANGELOG*.md`、`README*.md` 与 `app/build.gradle.kts` 的版本号（`version.json` 不手改），并刷新本文第 1 节审计数字（日期、commit、计数、merge-tree）。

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
- **单测说明**：`:scripts:test` 属于 `scripts` 模块，与 `app` 单测是两套。全量 `:app:testDebugUnitTest` 目前被**既有无关测试源 API 不匹配**阻塞（`4.7.1-sui.3` 验证记录）；同步 PR 只需聚焦 `ui.floating` 测试（必要时沿用既有隔离方式），**不要在同步 PR 顺手修无关测试**。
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

- **版本基线**：同步后以 `upstream/main` 的 `versionName` 为基线加 fork 后缀。例：上游 `4.8.0` → `4.8.0-sui.1`；同一上游基线上的后续 fork 修复依次 `.2`、`.3`。不要保留旧的 `4.7.1-sui.3`。
- **versionCode**：每次发布严格递增，取 `max(导入的上游 versionCode, 上一个 fork 发布 versionCode) + 1`；必须大于两端已发布版本，保证升级顺序。例：上游 `4.8.0` 的 versionCode 为 `N` → fork `4.8.0-sui.1` 用 `N+1`（若上一 fork 更高则再 +1）。`versionName` 变化本身不触发发布，`versionCode` 变化才触发。
- **CHANGELOG**：在 `CHANGELOG.md` 与 `CHANGELOG_EN.md` 顶部各加 `## v<versionName> (YYYY-MM-DD)`；同步发布写明“包含上游 X.Y.Z 的哪些变更 + fork 的 SUI/P2 变更”；两语言同步；标题必须是 `## v<versionName>`，工作流据此提取 release notes。
- **README**：更新 fork 的“测试分支：SUI / 保活 P2 加固”段（版本号、release 链接、验证/未验证说明），中英同步；上游重构 README 时保留该段并放到合适位置。
- **发布工作流（上游基础设施）**：`.github/workflows/release-on-version-bump.yml` 当前与上游逐字节一致。push `main` 且 `versionCode` 变化时：Java 21、Gradle 构建；有 keystore secrets 时签名构建 `arm64-v8a` + `armeabi-v7a` Release（`app-release-${VERSION}-${ABI}.apk`），无 keystore 时回退 Debug（`app-debug-${VERSION}-${ABI}.apk`）；从 CHANGELOG 提取中英文 notes，创建 `v${VERSION}` Release，并用内联 Python 更新 `version.json` 后提交回 main（`[skip ci]`）。**内联 Python 是上游 CI 基础设施，同步 PR 不要重写**；若要替换应另立变更并评估与上游的分歧。
- **`version.json` 注意**：工作流把 `download_url` 硬编码为 `https://github.com/BryceWG/BiBi-Keyboard/releases/tag/...`，fork 自动发布后该字段仍指向上游。若要让应用内更新指向 fork，需单独评审；不要在同步 PR 顺手改。同步时通常直接接受上游 `version.json`，不在同步 PR 手改。
- **本地测试分发 / dist README**：若沿用 `dist/`，把签名 APK 按现有惯例命名复制到 `D:\Project\dist\BiBi-Keyboard-<versionName>-test-<abi>.apk`（如 `BiBi-Keyboard-4.7.1-sui.3-test-arm64-v8a.apk`），并更新工作区 `dist/README.txt`（**不在仓库内，不提交**）：versionName/versionCode、签名与覆盖安装说明、已验证/未验证项、已知问题、Release 链接。当前 `4.7.1-sui.3` 的 versionCode 183 与上游 `4.7.1` 相同，自动发布不会因它触发；下一次同步发布必须递增 versionCode。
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

## 附：本次审计命令（2026-12-20）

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
