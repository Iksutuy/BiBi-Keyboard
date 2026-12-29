# 2026-12-29 Upstream Sync Workflow

## 问题

fork 的上游同步此前依赖 `UPSTREAM_SYNC.md` 手工执行；用户希望自动跟随 `BryceWG/BiBi-Keyboard` 最新 Release（含 Pre-release），并自动推进版本、合并 PR、触发 Release 构建。

## 改动

- 新增 `.github/workflows/upstream-sync.yml`（4 个 job）：
  - `prepare`（写权限，但不执行上游代码）：每天 UTC 03:00 + `workflow_dispatch`（`dry_run` 输入）；用 Releases API 选 SemVer 最高的非 draft Release（含 prerelease；同版本按发布时间 tie-break）；若 tag 已是 `main` 祖先则跳过；合并上游 tag，仅自动解决白名单元数据冲突（`app/build.gradle.kts` 仅版本行、`version.json`、两种 CHANGELOG）；其他冲突停止并创建/更新 `[upstream-sync] <tag> blocked` issue。
  - `prepare` 还负责推进 `versionName=<上游完整版本>-sui.N`、`versionCode=max(current,upstream)+1`，生成中英文 CHANGELOG 段并更新 README 当前版本；先复制 `HEAD:scripts/upstream_sync.py` 到 `/tmp` 并用 `python3 -I -P` 隔离执行，不执行合并后的仓库代码；推分支（含 `run_id`/`run_attempt`）、用 `GITHUB_TOKEN` 创建 PR。任何准备阶段失败都会创建/更新 issue（拿到 tag 前失败用 `[upstream-sync] workflow failed`）。
  - `verify`（`contents: read`）：checkout 准备分支后先运行 helper 单测，再运行 `./gradlew --no-daemon :app:compileDebugKotlin :app:ktlintMainSourceSetCheck`；不持有写权限 token，构建是该 job 最后一步。
  - `finalize`（不 checkout 仓库）：轮询 PR mergeable，使用 merge commit 合并；轮询 `main` ref 等于 merge commit 后，显式 `gh workflow run release-on-version-bump.yml --ref main -f force_release=true`（仅 dispatch 命令失败时重试；成功后只确认 run 出现，不重复 dispatch）；删除已合并同步分支；失败时创建/更新 issue。
  - `report-verify-failure`（不 checkout 仓库）：构建失败时创建/更新 issue，保留未合并 PR。
  - 同一 tag 的 open issue 存在时跳过后续定时/手动运行；关闭 issue 后可重试；dry run 不跳过，也不 push / 建 PR / 合并 / 发布 / 建 issue（因分支不推送，dry run 跳过独立构建校验）。
  - 仓库设置：`can_approve_pull_request_reviews=true`（允许 `GITHUB_TOKEN` 创建/合并 PR）；Issues 已启用（此前关闭）；workflow 按 job 最小授权。
- 新增 `scripts/upstream_sync.py`：SemVer 选择与防降级校验、版本解析/计算、CHANGELOG 提取/合并/生成、README 版本替换（仅当前版本与第一处当前基线）、白名单冲突解析与 `prepare_release`；CLI 供 workflow 调用。
- 新增 `scripts/test_upstream_sync.py`：36 个 unittest，覆盖 Release SemVer 选择/防回退、版本规则、CHANGELOG、冲突解析（2-way/diff3、仅版本行、含依赖项拒绝）、真实 git 冲突集成、README 历史保护（含历史基线在当前版本行之前）、CLI、workflow 合同（顶层 env、job 隔离、可信 `/tmp` helper、单测在 verify）与 release workflow 正则。
- 更新 `UPSTREAM_SYNC.md` 第 3.1 节、`FORK_KNOWLEDGE_BASE.md` 第 8 节、顶部说明；新增 `.gitignore` Python bytecode 忽略。
- 新增设计/计划文档：`docs/superpowers/specs/2026-12-29-upstream-sync-workflow-design.md`、`docs/superpowers/plans/2026-12-29-upstream-sync-workflow.md`。

## 独立审查与修复

- 审查结论：无“无冲突 Release”主路径必然失败问题；有 1 个 Critical 安全隔离问题 + Important/Minor。
- Critical（已修复）：构建与写权限步骤同 job/workspace，上游构建可篡改后续步骤环境；`prepare` 运行合并后工作树中的 helper 可能被上游新增 `scripts/json.py` 等遮蔽标准库。已拆为 `prepare`/`verify`/`finalize`/`report-verify-failure` 四个 job；`verify` 只读且构建为最后一步；`prepare` 只运行从 `HEAD` 复制到 `/tmp` 的可信 helper（`python3 -I -P`），不执行合并后的仓库代码/测试；`finalize`/`report` 不 checkout。
- Important（已修复）：
  - 早期失败不建 issue → `prepare` 内失败报告步骤 + fallback 标题；构建失败由 `report-verify-failure` 报告（已补顶层 `FORK_REPO` env 修复缺失变量）；合并失败由 `finalize` 报告。
  - dispatch 无校验/重试 → 轮询 main ref；dispatch 命令失败才重试；命令成功后只轮询确认 workflow_dispatch run 出现，避免重复发版；失败提示手动处理。
  - 旧维护版更晚发布可能降级 → 按 SemVer 最高选择，并在 `compute_next_version` 拒绝低于当前基线的上游版本。
  - README 基线替换可能改历史 → 只在包含当前版本的行内替换当前基线，并补历史在前的回归测试。
- Important（已记录限制）：现有 `release-on-version-bump.yml` 未修改且固定 `prerelease: false`；同步上游 Pre-release 后 fork GitHub Release 仍按正式 Release 标记。
- Minor（已修复）：测试 fixture 行首冲突标记导致 `git diff --check main` 失败 → 改为缩进标记并让解析器支持；新增 workflow 合同/真实 release 正则测试；分支加 `run_attempt`、合并后删分支；`PYTHONDONTWRITEBYTECODE=1` + `.gitignore`；移除未使用输出并延长 mergeable 轮询。
- 未修复/边界：Release workflow 被 dispatch 后自身失败不自动重试（Actions 独立可见）；自动 PR/合并/Release dispatch 路径需在首个无代码冲突 Release 上首次完整验证；Pre-release 仍以正式 Release 标记（现有 workflow 固定 `prerelease: false`，未修改）；issue 去重依赖精确标题与最多 100 个 open issue。
- 实际验证（2026-12-29）：PR #12 merge commit `3400f2f4`；首次运行 `52527864539` 在冲突处理阶段失败并创建 issue #13（21 个冲突文件，未推送/未合并/未发版）；第二次运行 `52528033821` 检测到 open issue #13 后成功跳过。

## 验证证据

- `python3 -m unittest discover -s scripts -p 'test_upstream_sync.py' -v` → `Ran 36 tests` / `OK`（exit 0）。
- `python3 -m py_compile scripts/upstream_sync.py scripts/test_upstream_sync.py` → exit 0。
- PyYAML 解析 `.github/workflows/upstream-sync.yml` 成功（jobs: prepare/verify/finalize/report-verify-failure）；全部 `run` 块 `bash -n` 通过。
- `git diff --check main` → exit 0（含已提交测试 fixture）。
- 真实数据 smoke：
  - Releases API → `latest-release` 输出 `v5.0.0-beta.1`。
  - `next-version`：`4.7.2-sui.1/185` + `v5.0.0-beta.1/185` → `5.0.0-beta.1-sui.1` / `186`。
  - 临时 worktree 预演 `merge v5.0.0-beta.1` 产出 21 个冲突文件；`resolve-conflicts` 返回 1（`unsupported conflict: .github/workflows/release-on-version-bump.yml`），未修改冲突文件。
  - 真实上游 v5 CHANGELOG 段生成的新 fork 段可被 release workflow 现有正则提取（中文 1812 字符 / 英文 4474 字符）。
  - 6 个 README 当前版本与第一处反引号基线替换 smoke 通过。

## 实际 workflow 验证（2026-12-29）

- PR #12 已合并到 `main`：merge commit `3400f2f4`。
- Run `52527864539`（workflow_dispatch，`main`）：`Prepare upstream sync` 在 `Merge upstream release and prepare release files` 阶段因 v5 beta 非白名单冲突失败；`Report prepare failure` 成功创建 issue #13 `[upstream-sync] v5.0.0-beta.1 blocked`，列出 21 个冲突文件；`verify`/`finalize`/`report-verify-failure` 均 skipped。未 push 分支、未合并、未发版。
- Run `52528033821`：`Detect latest upstream release` 命中 open issue #13 后 `sync_needed=false`；`Prepare upstream sync` 成功，其余 job skipped，未重复创建 issue。验证了 open-issue 跳过逻辑。
- 由于当前上游 v5 beta 与 fork 存在真实代码冲突，PR/构建/合并/dispatch Release 的主路径尚未实际走通；待首个无代码冲突的上游 Release 验证。

## 版本评估

- 本次仅新增 CI/workflow、维护脚本与文档，不改变应用代码、不触发应用版本发布；**不推进 `versionName`/`versionCode`，不创建 tag/release**。
- 后续该 workflow 自身会在上游新 Release 到来时按规则推进版本并触发 Release。

## 授权

- 用户 2026-12-29：要求增加自动同步 workflow，最好同步上游跟着 Release；已选择跟随最新 Release（含 Pre-release）、全自动（同步+版本推进+PR+合并+触发 Release）、`<上游完整版本>-sui.N`、启用 `GITHUB_TOKEN` 创建/合并 PR、冲突创建/更新 issue 并停止。随后授权修改仓库设置以启用 PR 创建与 Issues。
- 合并、运行 workflow 验证按本仓库维护流程执行。
