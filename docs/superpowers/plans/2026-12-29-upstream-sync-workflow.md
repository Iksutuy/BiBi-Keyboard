# Upstream Sync Workflow 实现计划

> **面向 AI 代理的工作者：** 必需子技能：使用 subagent-driven-development 或 executing-plans 逐任务实现此计划。步骤使用复选框（`- [ ]`）语法来跟踪进度。

**目标：** 新增自动同步上游最新 Release（含 Pre-release）的 GitHub Actions workflow 与同步脚本，自动推进版本、校验构建、创建/合并 PR 并触发现有 Release workflow；冲突/失败时创建/更新 issue 并停止。

**架构：** `scripts/upstream_sync.py` 封装可测试的版本计算、CHANGELOG 合并、元数据冲突解析与发布准备；`.github/workflows/upstream-sync.yml` 负责调度、git 操作、构建校验、PR/合并和 release workflow dispatch；失败时汇总冲突/日志到 issue。

**技术栈：** GitHub Actions、Python 3.12 标准库、Git、Gradle/Kotlin 构建校验。

**规格：** `docs/superpowers/specs/2026-12-29-upstream-sync-workflow-design.md`

## 全局约束

- 只同步上游最新 Release（包含 Pre-release），不跟随未发布的 `upstream/main` 提交。
- 版本规则：`<上游完整版本>-sui.N`（同上游版本递增 `.N`），`versionCode = max(current, upstream) + 1`。
- 不自动解决代码/资源/依赖/release workflow 冲突；自动解决范围仅限 `app/build.gradle.kts`（仅版本字段冲突）、`version.json`（保留 fork 侧）、`CHANGELOG.md`/`CHANGELOG_EN.md`（合并历史）。
- 不修改现有 `release-on-version-bump.yml` 的发布逻辑；合并后显式 dispatch 它并传 `force_release=true`。
- 自动合并必须使用 merge commit；禁止 squash/rebase/force-push。
- 不改 `version.json` 手工内容；发布后由 release workflow 更新。
- 失败时创建/更新 issue，绝不推送冲突内容、绝不合并、绝不发版。
- 同一上游 tag 的 `[upstream-sync] <tag> blocked` issue 仍 open 时，非 dry-run 运行跳过，关闭 issue 后重试。
- 保留 fork 的 SUI/保活、后台麦克风前台、百炼 Workspace 等特性。

## 审查重点

- 上游 Release 列表含 draft、非 SemVer tag、多个预发布版本时，必须选中最新已发布版本且不误选 draft；用 `select_latest_release` 测试覆盖。
- 同上游版本再次同步时版本后缀必须递增而不是重置为 `.1`，versionCode 必须大于双方已发布值；用 `compute_next_version` 测试覆盖。
- `build.gradle.kts` 冲突包含依赖/构建项时不能被误判为版本冲突；仅版本字段冲突可自动解决，其他必须失败并进 issue。
- CHANGELOG 合并必须同时保留上游新版本段与全部 fork 历史，且生成的新 fork 段可被 release workflow 的正则提取；用临时 git 仓库和段提取测试覆盖。
- 失败或 dry run 不得产生部分副作用：失败不 push/不建 PR/不合并/不发版；dry run 同样不创建 issue。

## Task 1：实现同步辅助脚本与单元测试

**文件：**
- 创建 `scripts/upstream_sync.py`
- 创建 `scripts/test_upstream_sync.py`

**接口：**
- `select_latest_release(releases: list[dict]) -> dict`：过滤 `draft`、要求 tag 匹配 `^v?\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?$`，按 `published_at`/`created_at` 取最新，包含 prerelease。
- `parse_versions(text) -> tuple[str, int]`、`compute_next_version(current_name, current_code, upstream_version, upstream_code) -> tuple[str, int]`。
- `extract_changelog_section(content, version) -> str | None`、`build_merged_changelog(ours, upstream, upstream_version) -> str`、`build_fork_changelog_section(...)`、`prepend_changelog_section(...)`。
- `resolve_version_only_conflicts(text) -> str | None`：仅当每个冲突块的双方都只有 `versionCode`/`versionName` 赋值时返回解析文本（保留 ours 侧），否则返回 `None`。
- `resolve_conflicts(repo, upstream_tag, upstream_version) -> list[str]`：两阶段校验后解决白名单元数据冲突并 `git add`，有未支持冲突抛 `SyncError` 且不修改文件。
- `prepare_release(repo, new_version, new_code, upstream_version, upstream_tag, upstream_sha, upstream_url, date=None) -> list[str]`：更新 `app/build.gradle.kts`、两种 CHANGELOG、README；不改 `version.json`。
- CLI：`latest-release`、`next-version`、`resolve-conflicts`、`prepare-release`，供 workflow 调用。

**步骤：**
- [x] 写 `scripts/test_upstream_sync.py`，先覆盖上述纯函数、冲突解析和临时 git 仓库集成。
- [x] 运行 `python3 -m unittest discover -s scripts -p 'test_upstream_sync.py' -v`，确认因实现不存在而失败（红灯）。
- [x] 实现 `scripts/upstream_sync.py` 最小功能，使测试通过（绿灯）。
- [x] 复跑测试并检查 `python3 -m py_compile scripts/upstream_sync.py scripts/test_upstream_sync.py`。
- [x] 提交：`feat(ci): add upstream sync helper script and tests`。

**验收：** 测试全部通过；冲突解析只接受元数据白名单，`v5.0.0-beta.1` 类真实代码冲突会被判为未支持。

## Task 2：实现 workflow 并更新仓库文档

**文件：**
- 创建 `.github/workflows/upstream-sync.yml`
- 修改 `UPSTREAM_SYNC.md`、`FORK_KNOWLEDGE_BASE.md`（更新“无自动同步 workflow”的现状说明）
- 修改 `docs/superpowers/specs/2026-12-29-upstream-sync-workflow-design.md`、`docs/superpowers/plans/2026-12-29-upstream-sync-workflow.md`（若实现中调整设计，先同步文档）
- 创建仓库变更记录 `docs/changes/2026-12-29-upstream-sync-workflow.md`

**步骤：**
- [x] 写 workflow：trigger（schedule 03:00 UTC + workflow_dispatch `dry_run`）、权限、checkout `persist-credentials: false`、Python 测试、检测最新 Release、版本计算、merge + 冲突解析、版本/文档准备、Java/Gradle/Android SDK 设置、构建校验、PR、merge、dispatch release、失败 issue 汇总。
- [x] 失败 issue 步骤只在 `failure() && sync_needed && dry_run != true` 时运行；dry run 不 push/不建 PR/不合并/不发版/不建 issue。
- [x] 用 `python3 -c "import yaml; ..."` 或等价方式解析 workflow YAML，检查 `on`、`permissions`、关键 step id 与条件；如无 PyYAML，使用 Ruby/Python 可用解析器并记录。
- [x] 更新 `UPSTREAM_SYNC.md` 第 3.1 节与 `FORK_KNOWLEDGE_BASE.md` 自动化现状，说明触发、版本规则、冲突策略、dry run、issue、token 权限与 release dispatch。
- [x] 提交：`feat(ci): automate upstream release sync and release dispatch`。

**验收：** workflow 语法有效；脚本测试通过；文档不再声称“没有自动同步 workflow”；失败/成功路径描述与实现一致。

## Task 3：验证、PR、评审与启用

**步骤：**
- [x] 运行完整本地验证：脚本单测、`python3 -m py_compile`、workflow YAML 解析、`git diff --check`、`git status` 干净。
- [x] 独立评审（子代理）审查脚本、workflow、测试、文档；修复阻塞问题并复跑验证。
- [x] push 分支并开 PR；PR 描述包含变更、验证、风险/回滚、当前 v5 beta 会因代码冲突停下并开 issue 的预期。
- [x] 合并 PR（merge commit；用户已授权推进本仓库维护，若用户撤回则停在 PR）。
- [x] 在 main 上手动 `workflow_dispatch` 验证：dry run 或实际运行；确认当前 v5 beta 冲突按预期停止/issue、未合并/未发版；记录 workflow run 结果。
- [x] 更新记忆库、清理 worktree/分支；向用户报告。

**验收：** workflow 存在于 `main`；脚本测试与构建校验有证据；首次运行按设计处理 `v5.0.0-beta.1` 冲突（不合并、不发版，issue 创建/更新）；用户得到明确结果与后续人工处理入口。

## 执行修订（独立审查后，2026-12-29）

- 按独立审查拆分 workflow job：`prepare`（写权限，仅可信脚本/git/gh）→ `verify`（`contents: read` 构建，最后一步）→ `finalize`（不 checkout，merge + 主分支校验 + dispatch Release）→ `report-verify-failure`（只报 issue）。
- 早期失败与构建/合并失败分别创建/更新 issue；dry run 跳过构建；open issue 跳过后续重试。
- Release 选择改为 SemVer 最高（旧维护版更晚发布不回退），并拒绝低于当前 fork 基线的上游版本；README 只改第一处当前反引号基线；测试增至 35 个。
- 现有 release workflow 保持未修改，固定 `prerelease: false` 的限制已写入 spec/UPSTREAM_SYNC/KB。
- `git diff --check main` 通过（测试 fixture 冲突标记改为缩进，解析器支持缩进标记）。

## 复核修订（第二轮独立审查后，2026-12-29）

- 修复 `report-verify-failure` 缺 `FORK_REPO`：仓库变量移到顶层 workflow `env`，所有 job 共享。
- 修复 `prepare` 可能执行合并后仓库 Python 的问题：`HEAD:scripts/upstream_sync.py` 复制到 `/tmp`，以 `python3 -I -P /tmp/upstream_sync.py` 隔离执行；helper 单测移到只读 `verify` job，与构建一起在无写权限环境运行。
- 修复 dispatch 重复触发风险：仅 `gh workflow run` 命令失败时重试；命令成功后只轮询确认 run 出现，不重复 dispatch；改用 jq `first(...) // empty` 避免 `head -1` 与 pipefail 冲突。
- README 当前基线替换限定在包含当前版本的行；测试增至 36 个；合同测试覆盖顶层 env、job 边界与可信 `/tmp` helper。

## 实际验证结果（2026-12-29）

- PR #12 已合并（merge commit `3400f2f4`）。
- 首次实际运行 `52527864539`：`Prepare upstream sync` 按预期在冲突处理阶段失败；`Report prepare failure` 成功创建 issue #13（`[upstream-sync] v5.0.0-beta.1 blocked`，列出 21 个冲突文件）；未推送/未合并/未发版。`Build verification`、`Merge and trigger release` 均 skipped。
- 第二次实际运行 `52528033821`：检测到同 tag 的 open issue #13 后跳过，`Prepare upstream sync` 成功（其余 job skipped），未产生重复 issue。
- 因当前 v5 beta 代码冲突，PR/构建/合并/Release dispatch 主路径尚未实际走通，待首个无代码冲突 Release 验证。
