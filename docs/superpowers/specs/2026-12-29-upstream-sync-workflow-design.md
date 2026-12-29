# BiBi-Keyboard 上游自动同步 Workflow 设计

## 问题与目标

当前 fork `Iksutuy/BiBi-Keyboard` 只能按 `UPSTREAM_SYNC.md` 手动同步上游，缺少自动化。目标是在 fork 仓库增加一个 GitHub Actions 工作流，按上游最新 Release（含 Pre-release）自动执行：

1. 检测上游最新 Release，判断是否尚未合入 fork `main`。
2. 合并上游 Release tag，自动处理版本/变更日志等可预期冲突；遇到代码冲突时停止并创建/更新 issue。
3. 按 fork 规则推进 `versionName` / `versionCode`，生成中英文 CHANGELOG 与 README 版本信息。
4. 本地构建校验通过后，用 `GITHUB_TOKEN` 创建同步 PR、以 merge commit 合并到 `main`。
5. 合并后显式触发现有 `release-on-version-bump.yml`，由现有发布流程构建签名 APK、创建 Release、更新 `version.json`。

## 非目标

- 不自动解决代码、资源、Gradle 依赖或上游 release workflow 的冲突；这些冲突只报告 issue。
- 不跟随 `upstream/main` 中尚未发布为 Release 的提交；只跟随 GitHub Release（包含预发布）。
- 不修改现有 release workflow 的签名、ABI、release notes 提取、version.json 更新逻辑。
- 不在本变更中手动解决 `v5.0.0-beta.1` 的现有代码冲突；工作流首次实际运行会按设计停下并报告。

## 当前基线（2026-12-29）

- fork `origin/main`：`10ab6b37`，`versionName=4.7.2-sui.1`、`versionCode=185`；`version.json` 已由上次 release workflow 更新。
- 上游 `BryceWG/BiBi-Keyboard` 最新 Release：Pre-release `v5.0.0-beta.1`（2026-12-28），stable 最新仍为 `v4.7.2`（已同步）。
- `upstream/main` 比 `v5.0.0-beta.1` 多 3 个提交，但本工作流按 Release tag 同步。
- 预演合并 `origin/main` 与 `v5.0.0-beta.1`：`app/build.gradle.kts` 冲突仅在 `versionCode` / `versionName` 行；`CHANGELOG*.md`、`version.json` 可预期；另有代码/资源/上游 release workflow 等真实冲突，将由工作流报告为 issue。
- 现有 `release-on-version-bump.yml` 由 push `main` 且 `versionCode` 变化触发；其 `workflow_dispatch` 支持 `force_release=true`。`GITHUB_TOKEN` 产生的 push 不会递归触发其他 workflow，因此同步 workflow 合并后必须显式 `gh workflow run` 触发 release workflow。
- 仓库 Actions 设置：`can_approve_pull_request_reviews=true`（用户已授权启用）；仓库 Issues 于 2026-12-29 启用（此前关闭，issue 上报必需）；workflow 内显式声明 `contents/pull-requests/issues/actions: write` 权限。
- 当前没有 PAT secret；只使用 `secrets.GITHUB_TOKEN`。

## 已确认决策（用户 2026-12-29）

- 同步目标：上游最新 Release，包含 Pre-release。
- 自动化程度：全自动——同步、版本推进、构建校验、PR、合并、触发 Release。
- 版本命名：`<上游完整版本>-sui.N`，例如 `5.0.0-beta.1-sui.1`；同一上游版本后续同步递增 `.2`、`.3`。
- PR/合并权限：启用 `GITHUB_TOKEN` 创建/合并 PR。
- 冲突处理：自动创建/更新 issue 并停止，不推送冲突内容、不合并、不发版。

## 方案与取舍

### 触发

- `schedule`：每天 UTC 03:00（北京时间 11:00）。
- `workflow_dispatch`：支持 `dry_run` 布尔输入；dry run 执行检测、合并与版本推进，但跳过 `verify`（helper 单测和构建校验；分支不推送、无法在另一 job checkout）、不 push、不建 PR、不合并、不触发 Release、不创建 issue。
- `concurrency: upstream-sync`，不取消正在运行的同步，避免重复合并。
- 不增加 `push` 触发，避免与现有发布/人工提交形成循环。
- 若同一上游 tag 已有 open 的 `[upstream-sync] <tag> blocked` issue，非 dry-run 运行直接跳过（成功退出），关闭 issue 后才会重试，避免每天重复失败/评论。

### 检测与版本计算

- 用 `gh api repos/BryceWG/BiBi-Keyboard/releases?per_page=100` 获取 Release，筛选 `draft == false` 且 tag 匹配 SemVer（允许 prerelease），按 SemVer 优先级取最高版本；仅同版本时用 `published_at`（缺失用 `created_at`）tie-break。这样旧维护版即使更晚发布也不会造成版本回退；当前会选中 `v5.0.0-beta.1`。`next-version` 还会拒绝低于当前 fork 基线的上游版本。
- 若 tag 提交已是 fork `main` 祖先，直接成功退出（幂等）。
- 从 fork 当前 `app/build.gradle.kts` 与上游 tag 的 `app/build.gradle.kts` 解析版本：
  - `upstream_version = tag 去掉前导 v`。
  - 当前 fork 版本若为 `<upstream_version>-sui.N`，新后缀为 `N+1`；否则为 `sui.1`。
  - `new_version_name = <upstream_version>-sui.<N>`。
  - `new_version_code = max(current_code, upstream_code) + 1`。
- 以当前基线、上游 `v5.0.0-beta.1` 为例：结果为 `5.0.0-beta.1-sui.1` / `versionCode=186`。

### 合并与可自动处理的冲突

- `git merge --no-commit --no-ff <tag>`；所有冲突先收集。
- 只允许自动处理以下元数据冲突：
  - `app/build.gradle.kts`：仅当每个冲突块的双方内容都只包含 `versionCode` / `versionName` 赋值时，保留 fork 侧；后续版本推进再写入新版本号。其他依赖/构建冲突视为代码冲突。
  - `version.json`：保留 fork 当前内容；发布成功后由 release workflow 更新。
  - `CHANGELOG.md` / `CHANGELOG_EN.md`：从上游 tag 的对应 CHANGELOG 提取新版本段，拼接在 fork 现有历史之前；不丢失任何 fork 历史。
- 任何其他文件冲突（代码、资源、proguard、release workflow 等）→ 不提交合并，工作流失败并创建/更新 issue，列出冲突文件和上游 Release。
- 自动解决完成后先提交 merge commit，再提交版本/文档准备 commit。

### 版本与文档准备

- `app/build.gradle.kts` 写入新 `versionName` / `versionCode`。
- 从上游 tag 的 `CHANGELOG.md` 提取上游版本段，生成新的 fork 版本段：包含新版本标题、上游 Release 链接/短 SHA、fork 特性保留说明，以及上游版本段正文；插入 `CHANGELOG.md` 顶部。`CHANGELOG_EN.md` 同理。
- README：把当前 fork 版本字符串替换为新版本（含 release 链接），把当前上游基线反引号版本替换为新上游版本；不改历史段落。
- `version.json` 不在同步 PR 中手改，由 release workflow 发布后更新。
- `FORK_KNOWLEDGE_BASE.md` / `UPSTREAM_SYNC.md` 不在自动同步中全局替换，以免破坏历史审计记录；本次新增本 workflow 的说明。

### 构建校验与 job 隔离

- `prepare` job（有写权限）先把可信 helper 从 `HEAD:scripts/upstream_sync.py` 复制到 `/tmp`，之后只用 `python3 -I -P /tmp/upstream_sync.py` 调用（隔离模式，避免合并后仓库内的 `scripts/json.py` 等遮蔽标准库）；**不执行合并后的仓库代码/测试**。
- `verify` job（`needs: prepare`，`permissions: contents: read`）checkout 准备分支后运行：
  - `python3 -m unittest discover -s scripts -p 'test_upstream_sync.py' -v`
  - `./gradlew --no-daemon :app:compileDebugKotlin :app:ktlintMainSourceSetCheck`
- 运行环境：`ubuntu-latest`、Java 21、Gradle setup、Android SDK（`platform-tools`，与现有 release workflow 一致）。
- 构建/单测期间没有写权限 token；即使上游脚本修改 workspace/环境，也没有后续特权步骤可劫持（构建是 `verify` 最后一步）。
- 不跑完整 `testDebugUnitTest`（仓库存在既有测试源编译错误，见知识库）；不跑 `assembleRelease`（由 release workflow 做）。
- helper 单测或构建失败时 PR 保持未合并，由 `report-verify-failure` job 创建/更新 issue（链接运行日志）；不合并/不发版。

### PR、合并与触发 Release

- `prepare` job：推送分支 `chore/sync-upstream-<safe-tag>-<run_id>-<run_attempt>`，用 `gh pr create` 创建 PR（PR 在构建前创建，但只在构建通过后合并）。
- `finalize` job（`needs: [prepare, verify]`，不 checkout 仓库）：用 `gh pr merge --merge` 以 merge commit 合并，保留上游祖先关系；不使用 squash/rebase。轮询 PR `mergeable`，合并后轮询 `main` ref 直到等于 PR 的 merge commit SHA。
- 合并成功后 `gh workflow run release-on-version-bump.yml --ref main -f force_release=true` 触发现有 Release workflow；仅当 dispatch 命令本身失败时重试；命令成功后只轮询确认出现 headSha 等于 merge commit 的 workflow_dispatch run，不再重复 dispatch（避免重复构建/发版）。不等待 Release 构建完成（其构建/发布结果在 Actions 中独立可见）。
- 合并成功后删除已合并的远端同步分支。
- 说明：因 `GITHUB_TOKEN` push 不触发 push workflow，显式 workflow_dispatch 是必要步骤；`force_release=true` 保证即使 `HEAD^` 检测不满足也能发布本次版本。
- 本流程需要 repo setting `can_approve_pull_request_reviews=true` 且仓库启用 Issues（均已由用户授权/启用）。

### 失败与 issue

- 任一阶段失败都会创建/更新 issue（dry run 除外）：
  - `prepare` 失败：job 内最后一步；包含冲突文件与自动处理输出；若失败发生在拿到 tag 之前，标题回退为 `[upstream-sync] workflow failed`；若 tag 已知，标题为 `[upstream-sync] <tag> blocked`。
  - `verify`（helper 单测或构建）失败：`report-verify-failure` job（不 checkout 仓库）创建/更新 `[upstream-sync] <tag> blocked`，附同步 PR 与运行链接；不附构建日志（点运行链接查看）。
  - `finalize` 失败：job 内最后一步；提示 PR 可能已合并但 Release 未触发，附 PR 与运行链接。
  - 已有同标题 open issue 时评论更新；同一 tag 的 open issue 会阻止后续运行重试，关闭后重试。
- 不推送含冲突标记的分支；不自动 force-push、不删除未合并分支。

## 安全与回滚

- 按 job 最小授权：`prepare`（contents/pull-requests/issues write，仅 `/tmp/upstream_sync.py` + git + gh，不执行合并后的仓库代码）、`verify`（contents read，执行上游单测/构建）、`finalize`（contents/pull-requests/actions/issues write，不 checkout 仓库）、`report-verify-failure`（issues write，不 checkout 仓库）。顶层 `env` 统一定义 `UPSTREAM_REPO`/`FORK_REPO`，避免 job 缺变量。
- Checkout 使用 `persist-credentials: false`；`GH_TOKEN` 仅注入需要 `gh`/push 的步骤；`verify` 的构建步骤不获得写权限 token，且是 job 最后一步。
- 自动合并的代码来自受信任的上游 Release；构建阶段仍会执行上游代码（只读权限）。现有 release workflow 本身在发布时也会执行合并后的代码，这是仓库既有风险；本 workflow 不再把上游构建与写权限放在同一 job。
- 回滚方式：合并 commit 可在 GitHub revert；或禁用/删除 workflow 并手动 revert 对应 release commit。
- 当前上游 `v5.0.0-beta.1` 存在真实代码冲突，因此首次自动运行预计会创建 issue 并停止，不合并。

## 测试策略

- `scripts/upstream_sync.py` 的纯函数与 git 冲突集成用 Python `unittest` 覆盖（36 个测试）：
  - Release 筛选（SemVer 最高优先、含 prerelease、忽略 draft/非 SemVer、旧维护版更晚发布不回退）；
  - 版本解析/推进（新上游版本 `.1`、同上游版本递增 `.N`、versionCode 取 max+1、拒绝低于当前基线的上游版本）；
  - CHANGELOG 段提取、合并拼接（保留 fork 历史）、fork 段生成；
  - 仅版本字段冲突可解决、含非版本字段冲突返回失败；
  - 临时 git 仓库中真实 `git merge` 冲突后解析、commit 准备流程；
  - README 只替换当前版本，并在包含当前版本的行上替换当前基线，不改历史段落（含历史基线在当前行之前的回归）；
  - workflow 合同断言（顶层 env、job 分离、只读 verify、可信 `/tmp` 脚本隔离、单测在 verify、dispatch 参数、release workflow 正则）。
- Workflow YAML 解析校验 + 全部 `run` 块 `bash -n`。
- 合并后在 GitHub Actions 手动 `workflow_dispatch` 验证：
  - dry run 验证检测/预准备（当前 v5 beta 预期停在冲突解析并失败，不产生推送；dry run 不跑构建）；
  - 必要时实际运行验证 issue 创建/更新；PR/构建/合并/Release 路径将在首次无代码冲突的上游 Release 时验证。

## 未决问题

- 上游 `v5.0.0-beta.1` 的代码冲突需要后续单独人工同步；自动工作流只会创建/更新 issue。
- 自动 PR 使用 `GITHUB_TOKEN`，其创建的 PR 不会触发其他 push workflow；本流程已显式 dispatch Release workflow，但不会附加 PR CI 状态检查（仓库当前无 PR CI）。
- 现有 `release-on-version-bump.yml` 未修改且固定 `prerelease: false`：即使同步上游 Pre-release，fork GitHub Release 仍按正式 Release 标记；如需镜像预发布标记，另行修改现有 release workflow。
- 自动同步不更新 `FORK_KNOWLEDGE_BASE.md` / `UPSTREAM_SYNC.md` 的历史审计内容，仅本次更新 workflow 说明。
- 若 Release workflow 被 dispatch 后自身构建失败，同步 workflow 不等待/不自动重试；失败在 Actions 中独立可见，后续可手动 force_release 重跑或另加 workflow_run 报告。
