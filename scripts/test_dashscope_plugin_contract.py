"""Fork contract tests for the patched built-in DashScope plugin.

The fork keeps Bailian as the default endpoint and forwards the optional
Workspace ID as ``X-DashScope-WorkSpace``. Upstream v5 ships DashScope as a
built-in plugin; these tests guard the fork patch across future syncs.
"""

from __future__ import annotations

import hashlib
import json
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LOCK = ROOT / "app/src/main/assets/plugins/manifest-lock.json"
SCRIPT = ROOT / "app/src/main/assets/plugins/scripts/dashscope.bibi-asr.js"
LEGACY_KEYS = ROOT / "app/src/main/java/com/brycewg/asrkb/store/LegacyPrefsKeys.kt"
LEGACY_FIELDS = ROOT / "app/src/main/java/com/brycewg/asrkb/store/LegacyProviderConfigFields.kt"


def dashscope_entry() -> dict:
    data = json.loads(LOCK.read_text(encoding="utf-8"))
    return next(item for item in data["plugins"] if item["id"] == "dashscope")


class DashScopePluginContractTest(unittest.TestCase):
    def test_manifest_digest_matches_script(self) -> None:
        entry = dashscope_entry()
        digest = hashlib.sha256(SCRIPT.read_bytes()).hexdigest()
        self.assertEqual(digest, entry["sha256"])

    def test_manifest_exposes_bailian_and_workspace_options(self) -> None:
        manifest = dashscope_entry()["manifest"]
        fields = {field["key"]: field for field in manifest["configSchema"]}
        self.assertIn("workspaceId", fields)
        workspace = fields["workspaceId"]
        self.assertEqual("text", workspace["type"])
        self.assertEqual(
            {"field": "region", "in": ["cn", "intl", "custom"]},
            workspace["visibleWhen"],
        )
        region_values = [option["value"] for option in fields["region"]["options"]]
        self.assertEqual(
            ["cn", "intl", "qianwen_cn", "qianwen_intl", "custom"], region_values
        )
        self.assertIn("dashscope.aliyuncs.com", manifest["allowedDomains"])
        self.assertIn("dashscope-intl.aliyuncs.com", manifest["allowedDomains"])
        for domain in ("maas.qianwenaiapi.com", "maas.qwencloudapi.com"):
            self.assertIn(domain, manifest["allowedDomains"])
        self.assertIn("workspaceId", manifest["hotwordSync"]["scopeConfigKeys"])

    def test_script_uses_bailian_default_and_workspace_header(self) -> None:
        script = SCRIPT.read_text(encoding="utf-8")
        self.assertIn('var CN_HTTP_ORIGIN = "https://dashscope.aliyuncs.com";', script)
        self.assertIn(
            'var INTL_HTTP_ORIGIN = "https://dashscope-intl.aliyuncs.com";', script
        )
        self.assertIn(
            'var QWEN_CN_HTTP_ORIGIN = "https://maas.qianwenaiapi.com";', script
        )
        self.assertIn(
            'var QWEN_INTL_HTTP_ORIGIN = "https://maas.qwencloudapi.com";', script
        )
        self.assertIn('headers["X-DashScope-WorkSpace"] = workspaceId;', script)
        self.assertIn('if (region === "qianwen_cn" || region === "qianwen_intl") return "";', script)
        # Embedded plugin manifest must stay in sync with manifest-lock.json.
        self.assertIn('version: "1.3.1"', script)
        self.assertIn('"dashscope.aliyuncs.com"', script)
        self.assertIn('key: "workspaceId"', script)
        self.assertIn('value: "qianwen_cn"', script)
        self.assertIn('scopeConfigKeys: ["apiKey", "region", "customEndpoint", "workspaceId", "model"]', script)
        # Only the shared header builder may construct the Authorization header.
        self.assertEqual(1, script.count("Authorization: `Bearer ${apiKey}`"))

    def test_legacy_workspace_pref_is_migrated(self) -> None:
        self.assertIn('KEY_DASH_WORKSPACE_ID = "dash_workspace_id"', LEGACY_KEYS.read_text(encoding="utf-8"))
        fields = LEGACY_FIELDS.read_text(encoding="utf-8")
        self.assertIn('const val WORKSPACE_ID = "workspaceId"', fields)
        self.assertIn("legacyKey = KEY_DASH_WORKSPACE_ID", fields)


if __name__ == "__main__":
    unittest.main()
