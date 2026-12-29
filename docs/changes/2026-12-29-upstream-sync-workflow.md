# 2026-12-29 Upstream Sync Workflow

## 问题

fork 的上游同步此前依赖 `UPSTREAM_SYNC.md` 手工执行；用户希望自动跟随 `BryceWG/BiBi-Keyboard` 最新 Release（含 Pre-release），并自动推进版本、合并 PR、触发 Release 构建。

## 改动

- 新增 `.github/workflows/upstream-sync.yml`
  - 每天 UTC 03:00 + `workflow_dispatch`（`dry_run` 输入）。
  - 用 GitHub Releases API 选择最新非 draft、SemVer tag（含 prerelease）；若 tag 已是 `main` 祖先则跳过。
  - 自动合并上游 Release tag；仅自动解决白名单元数据冲突，其他冲突停止并创建/更新 `[upstream-sync] <tag> blocked` issue。
  - 自动推进 `versionName=<上游完整版本>-sui.N`、`versionCode=max(current,upstream)+1`；生成中英文 CHANGELOG 段并更新 README 当前版本。
  - 运行 helper 单测与 `:app:compileDebugKotlin :app:ktlintMainSourceSetCheck`；通过后用 `GITHUB_TOKEN` 创建 PR（merge commit）并显式 dispatch `release-on-version-bump.yml`（`force_release=true`）。
  - 同一 tag 的 open issue 存在时跳过后续定时运行；关闭 issue 后可重试；dry run 不跳过也不产生外部副作用。
  - 权限：`contents/pull-requests/issues/actions: write`；仓库设置已启用 `can_approve_pull_request_reviews=true`（用户授权）。
- 新增 `scripts/upstream_sync.py`：Release 选择、版本解析/计算、CHANGELOG 提取/合并/生成、README 版本替换、白名单冲突解析与 `prepare_release`；CLI 供 workflow 调用。
- 新增 `scripts/test_upstream_sync.py`：29 个 unittest，覆盖纯函数、CLI、真实 git 冲突集成（临时仓库）。
- 更新 `UPSTREAM_SYNC.md` 第 3.1 节、`FORK_KNOWLEDGE_BASE.md` 第 8 节、顶部说明。
- 新增设计/计划文档：`docs/superpowers/specs/2026-12-29-upstream-sync-workflow-design.md`、`docs/superpowers/plans/2026-12-29-upstream-sync-workflow.md`。

## 验证证据

- `python3 -m unittest discover -s scripts -p 'test_upstream_sync.py' -v` → `Ran 29 tests in 0.470s` / `OK`（exit 0）。
- `python3 -m py_compile scripts/upstream_sync.py scripts/test_upstream_sync.py` → exit 0。
- PyYAML 解析 `.github/workflows/upstream-sync.yml` 成功；全部 8 个 `run` 块 `bash -n` 通过。
- `git diff --check` → exit 0。
- 真实数据 smoke：
  - `latest-release` 对上游 Releases API 输出 `v5.0.0-beta.1`。
  - `next-version` 基于当前 `4.7.2-sui.1/185` + `v5.0.0-beta.1/185` 输出 `5.0.0-beta.1-sui.1` / `186`。
  - 在临时 worktree 预演 `merge v5.0.0-beta.1` 产出 21 个冲突文件；`resolve-conflicts` 返回 1（`unsupported conflict: .github/workflows/release-on-version-bump.yml`），未修改冲突文件，符合“代码冲突停止并开 issue”。
  - 真实上游 v5 CHANGELOG 段生成的新 fork 段可被 release workflow 现有正则提取（中文 1812 字符 / 英文 4474 字符）。
  - 6 个 README 的当前版本与反引号上游基线替换 smoke 通过。

## 版本评估

- 本次仅新增 CI/workflow 与维护脚本、文档，不改变应用代码、不触发应用版本发布；**不推进 `versionName`/`versionCode`，不创建 tag/release**。
- 后续该 workflow 自身会在上游新 Release 到来时按规则推进版本并触发 Release。

## 授权

- 用户 2026-12-29：要求增加自动同步 workflow，最好同步上游跟着 Release；已选择跟随最新 Release（含 Pre-release）、全自动（同步+版本推进+PR+合并+触发 Release）、`<上游完整版本>-sui.N`、启用 `GITHUB_TOKEN` 创建/合并 PR、冲突创建/更新 issue 并停止。

## 评审与未决项

- 独立评审：待执行后补充。
- 当前上游 `v5.0.0-beta.1` 与 fork 有真实代码/资源/上游 release workflow 冲突（21 个文件）；首次实际运行预期创建 issue 并停止，不合并、不发版。后续需人工解决代码冲突后才能继续自动同步。
- 自动 PR/合并/Release dispatch 路径需在后续无代码冲突的 Release 上首次完整验证；当前仅验证 dry run/冲突路径与本地逻辑。
