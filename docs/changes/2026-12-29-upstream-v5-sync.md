# 2026-12-29 上游 v5.0.0-beta.1 手动同步

## 目标

手动解决自动同步 workflow 因上游 `v5.0.0-beta.1` 与 fork 冲突而阻塞的 issue #13，让自动同步/Release 链路恢复。

## 基线

- fork `origin/main`：`55699908`（自动同步 workflow 文档合并后）
- 上游 tag：`v5.0.0-beta.1`（`e134fde5`）
- 上游 `upstream/main`：`8f2c651f`（比 tag 多 3 个未发布提交，本次未合入）
- fork 版本：`4.7.2-sui.1` / `versionCode 185`

## 冲突与决策

21 个冲突文件，按以下方式解决：

1. **DashScope 架构切换**：v5 用内置插件替代旧 DashScope Kotlin 引擎；删除上游已删除的 5 个旧文件（`DashscopeFileAsrEngine.kt`、`DashscopeRecognitionConnectionCache.kt`、`DashscopeStreamAsrEngine.kt`、`AsrDashScopeConfig.kt`、`AsrOnlineSettingsFields.kt`）以及 fork 旧 Workspace SDK 测试。
2. **Prefs / 设置路由 / 文案 / 测试**：`Prefs.kt`、`PrefsKeys.kt`、`AsrSettingsRouteContent.kt`、`AsrSettingsRouteContract.kt`、5 个 `strings_dashscope.xml` 取上游 v5；旧 DashScope 设置 UI 不再保留。
3. **DashScope fork 能力迁移到插件**：
   - 内置脚本 `dashscope.bibi-asr.js`：`cn`/`intl` 恢复阿里云百炼端点，`qianwen_cn`/`qianwen_intl` 保留千问 MaaS；所有 WS/HTTP 请求通过 `buildAuthHeaders` 在百炼/自定义端点附带 `X-DashScope-WorkSpace`。
   - `manifest-lock.json`：版本 `1.3.1`；新增 `workspaceId` 文本字段（仅 `cn`/`intl`/`custom` 可见）；region 选项加入 qianwen 两项；`allowedDomains` 加入百炼域名；`hotwordSync.scopeConfigKeys` 加入 `workspaceId`；同步更新脚本 sha256。
   - 迁移：`LegacyPrefsKeys.KEY_DASH_WORKSPACE_ID` + `LegacyProviderConfigFields.DashScope.WORKSPACE_ID` 读取旧 `dash_workspace_id`；`DashScopePrefsCompat.normalizeDashRegion` 保留 qianwen 区域；`PrefsAsrVendorFields` 继续备份旧 Workspace 字段。
   - `scripts/test_dashscope_plugin_contract.py` 静态守护插件补丁、manifest 字段/摘要与迁移字段。
4. **构建/发布**：`app/build.gradle.kts` 版本推进到 `5.0.0-beta.1-sui.1` / `186`，保留 `dev.rikka.shizuku:api` 依赖；`proguard-rules.pro` 合并 fork SUI 规则与上游插件热词保留规则；release workflow 取上游 v5（自动识别 `-beta` 并发布 Pre-release、跳过 `version.json`），并恢复 fork 的 `GITHUB_REPOSITORY` download_url 适配（合同测试已加断言）。
5. **CHANGELOG/README**：helper 生成 `v5.0.0-beta.1-sui.1` 段（置顶，保留全部历史与上游 v5 段）；README 当前版本/上游基线更新。

## 验证

- `:app:compileDebugKotlin`：通过。
- `:app:ktlintMainSourceSetCheck`：通过。
- `DashScopePrefsCompatTest`：6/6 通过（临时移开基线无法编译的 3 个测试源）。
- `python3 -m unittest scripts/test_upstream_sync.py`：36/36 通过。
- `python3 -m unittest scripts/test_dashscope_plugin_contract.py`：4/4 通过。
- `node --check app/src/main/assets/plugins/scripts/dashscope.bibi-asr.js`：通过。
- 完整 `:app:compileDebugUnitTestKotlin`：仍被 3 个既有无关测试源编译错误阻塞（`VadDetectorTuningTest`、`InputConnectionHelperStreamingPreviewTest`、`KeyboardLayoutBundleTest`）；未运行完整单元测试。

## 落地结果

- PR #15 已合并到 main（merge commit `11000ae4`）；issue #13 已关闭。
- Release workflow run `52546002519` 成功：发布 Pre-release `v5.0.0-beta.1-sui.1`（`arm64-v8a` 与 `armeabi-v7a` APK）；按上游 v5 预发布行为未更新 `version.json`（仍为 `4.7.2-sui.1`）。
- 手动 `upstream-sync.yml` dry run `52549994818` 成功（tag 已是 main 祖先，跳过）。

## 未决

- 上游 `upstream/main` 在 tag 后的 3 个提交（`fa976c20`、`9c9f420e`、`8f2c651f`）未合入；待上游发布新 Release 或另行决定是否提前同步。
