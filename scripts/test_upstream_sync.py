"""Unit and integration tests for scripts/upstream_sync.py (standard library only)."""

from __future__ import annotations

import json
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import upstream_sync as sync

SCRIPT_PATH = Path(__file__).resolve().parent / "upstream_sync.py"

GRADLE_TEMPLATE = """android {
    defaultConfig {
        versionCode = 185
        versionName = "4.7.2-sui.1"
        buildConfigField("String", "KEY", "\\"value\\"")
    }
}
"""

ZH_UPSTREAM = """# 更新日志 / Changelog

## v5.0.0-beta.1 (2026-12-28)

### 新增功能

- 上游新功能

---

## v4.7.1 (2026-12-12)

- 旧功能
"""

ZH_FORK = """# 更新日志 / Changelog

## v4.7.2-sui.1 (2026-12-24)

### 新增功能

- fork 历史版本

---

## v4.7.2 (2026-12-23)

- 上游 4.7.2
"""

EN_UPSTREAM = """# Changelog

## v5.0.0-beta.1 (2026-12-28)

### New Features

- Upstream feature

---

## v4.7.1 (2026-12-12)

- Old feature
"""

EN_FORK = """# Changelog

## v4.7.2-sui.1 (2026-12-24)

### New Features

- Fork history

---

## v4.7.2 (2026-12-23)

- Upstream 4.7.2
"""

README_TEXT = """# BiBi Keyboard

当前测试版 `4.7.2-sui.1`，代码已合入上游 `4.7.2`。

[v4.7.2-sui.1 Release](https://github.com/Iksutuy/BiBi-Keyboard/releases/tag/v4.7.2-sui.1)

## 测试分支（4.7.1-sui.x）

历史版本 `4.7.1-sui.4` 与 `4.7.2-sui.10` 不应被修改。
"""


def _run_cli(*args: str) -> subprocess.CompletedProcess[str]:
    """Run the helper CLI in a fresh Python process and capture text output."""
    return subprocess.run(
        [sys.executable, str(SCRIPT_PATH), *args],
        capture_output=True,
        text=True,
        check=False,
    )


def _write(path: Path, content: str) -> None:
    """Create parent directories if needed and write UTF-8 text."""
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


def _git(repo: Path, *args: str, check: bool = True) -> subprocess.CompletedProcess[str]:
    """Run a git command inside the given repository, asserting success when requested."""
    result = subprocess.run(
        ["git", "-C", str(repo), *args],
        capture_output=True,
        text=True,
        check=False,
    )
    if check and result.returncode != 0:
        raise AssertionError(f"git {' '.join(args)} failed: {result.stderr}")
    return result


class SelectLatestReleaseTests(unittest.TestCase):
    """Release selection ignores drafts/non-SemVer tags and keeps prereleases."""

    def test_selects_latest_published_prerelease_and_ignores_draft_and_junk(self) -> None:
        releases = [
            {
                "tag_name": "v4.7.2",
                "draft": False,
                "prerelease": False,
                "published_at": "2026-12-23T00:00:00Z",
            },
            {
                "tag_name": "v5.0.0-beta.2",
                "draft": True,
                "prerelease": True,
                "published_at": "2026-12-30T00:00:00Z",
            },
            {
                "tag_name": "v5.0.0-beta.1",
                "draft": False,
                "prerelease": True,
                "published_at": "2026-12-28T00:00:00Z",
            },
            {
                "tag_name": "nightly",
                "draft": False,
                "prerelease": False,
                "published_at": "2026-12-31T00:00:00Z",
            },
            {
                "tag_name": "v5.0",
                "draft": False,
                "prerelease": False,
                "published_at": "2026-12-31T00:00:00Z",
            },
        ]
        selected = sync.select_latest_release(releases)
        self.assertEqual(selected["tag_name"], "v5.0.0-beta.1")

    def test_selects_highest_semver_over_newer_maintenance_release(self) -> None:
        releases = [
            {
                "tag_name": "v5.0.0-beta.1",
                "draft": False,
                "prerelease": True,
                "published_at": "2026-12-28T00:00:00Z",
            },
            {
                "tag_name": "v4.7.3",
                "draft": False,
                "prerelease": False,
                "published_at": "2026-12-30T00:00:00Z",
            },
            {
                "tag_name": "v5.0.0-beta.10",
                "draft": False,
                "prerelease": True,
                "published_at": "2026-12-26T00:00:00Z",
            },
            {
                "tag_name": "v5.0.0-beta.2",
                "draft": False,
                "prerelease": True,
                "published_at": "2026-12-27T00:00:00Z",
            },
        ]
        self.assertEqual(
            sync.select_latest_release(releases)["tag_name"], "v5.0.0-beta.10"
        )

    def test_stable_release_ranks_above_its_prerelease(self) -> None:
        releases = [
            {
                "tag_name": "v5.0.0-beta.10",
                "draft": False,
                "prerelease": True,
                "published_at": "2026-12-31T00:00:00Z",
            },
            {
                "tag_name": "v5.0.0",
                "draft": False,
                "prerelease": False,
                "published_at": "2026-12-01T00:00:00Z",
            },
        ]
        self.assertEqual(
            sync.select_latest_release(releases)["tag_name"], "v5.0.0"
        )

    def test_falls_back_to_created_at_when_published_at_is_missing(self) -> None:
        releases = [
            {
                "tag_name": "v1.0.0",
                "published_at": "2026-01-01T00:00:00Z",
                "created_at": "2026-01-01T00:00:00Z",
            },
            {"tag_name": "v1.1.0", "created_at": "2026-02-01T00:00:00Z"},
        ]
        self.assertEqual(sync.select_latest_release(releases)["tag_name"], "v1.1.0")

    def test_raises_when_no_release_matches(self) -> None:
        with self.assertRaises(sync.SyncError):
            sync.select_latest_release([{"tag_name": "not-a-version", "draft": False}])
        with self.assertRaises(sync.SyncError):
            sync.select_latest_release([])


class VersionTests(unittest.TestCase):
    """Version parsing and fork version/code advancement rules."""

    def test_parse_versions_extracts_name_and_code(self) -> None:
        name, code = sync.parse_versions(GRADLE_TEMPLATE)
        self.assertEqual((name, code), ("4.7.2-sui.1", 185))

    def test_parse_versions_requires_both_fields(self) -> None:
        with self.assertRaises(sync.SyncError):
            sync.parse_versions("android { versionCode = 1 }")
        with self.assertRaises(sync.SyncError):
            sync.parse_versions('android { versionName = "1.0.0" }')

    def test_new_upstream_version_starts_at_sui_1_and_bumps_code(self) -> None:
        self.assertEqual(
            sync.compute_next_version("4.7.2-sui.1", 185, "5.0.0-beta.1", 186),
            ("5.0.0-beta.1-sui.1", 187),
        )

    def test_same_upstream_version_increments_suffix_and_uses_max_code(self) -> None:
        self.assertEqual(
            sync.compute_next_version("5.0.0-beta.1-sui.1", 186, "5.0.0-beta.1", 185),
            ("5.0.0-beta.1-sui.2", 187),
        )
        self.assertEqual(
            sync.compute_next_version("5.0.0-beta.1-sui.9", 200, "5.0.0-beta.1", 250),
            ("5.0.0-beta.1-sui.10", 251),
        )

    def test_current_name_without_sui_suffix_starts_at_sui_1(self) -> None:
        self.assertEqual(
            sync.compute_next_version("4.7.2", 42, "4.7.2", 43),
            ("4.7.2-sui.1", 44),
        )

    def test_rejects_downgrade_to_older_upstream_version(self) -> None:
        with self.assertRaises(sync.SyncError):
            sync.compute_next_version("5.0.0-beta.1-sui.1", 186, "4.7.3", 190)
        with self.assertRaises(sync.SyncError):
            sync.compute_next_version("5.0.0-sui.1", 200, "5.0.0-beta.1", 190)

    def test_replace_versions_updates_only_version_fields(self) -> None:
        updated = sync.replace_versions(GRADLE_TEMPLATE, "5.0.0-beta.1-sui.1", 186)
        self.assertIn('versionName = "5.0.0-beta.1-sui.1"', updated)
        self.assertIn("versionCode = 186", updated)
        self.assertIn('buildConfigField("String", "KEY"', updated)
        with self.assertRaises(sync.SyncError):
            sync.replace_versions("android { }", "1.0.0", 1)


class ChangelogTests(unittest.TestCase):
    """Changelog extraction, merge, fork section generation and insertion."""

    def test_extract_changelog_section_returns_body_only(self) -> None:
        section = sync.extract_changelog_section(ZH_UPSTREAM, "5.0.0-beta.1")
        self.assertIsNotNone(section)
        assert section is not None
        self.assertIn("上游新功能", section)
        self.assertNotIn("## v5.0.0-beta.1", section)
        self.assertNotIn("旧功能", section)

    def test_extract_changelog_section_does_not_match_fork_suffix_heading(self) -> None:
        content = "# Changelog\n\n## v4.7.2-sui.1 (2026-12-24)\n\n- fork\n"
        self.assertIsNone(sync.extract_changelog_section(content, "4.7.2"))

    def test_extract_changelog_section_returns_none_for_missing_version(self) -> None:
        self.assertIsNone(sync.extract_changelog_section(ZH_UPSTREAM, "9.9.9"))

    def test_build_merged_changelog_prepends_upstream_section_and_keeps_fork_history(
        self,
    ) -> None:
        merged = sync.build_merged_changelog(ZH_FORK, ZH_UPSTREAM, "5.0.0-beta.1")
        self.assertLess(
            merged.index("## v5.0.0-beta.1 (2026-12-28)"),
            merged.index("## v4.7.2-sui.1 (2026-12-24)"),
        )
        self.assertIn("上游新功能", merged)
        self.assertIn("fork 历史版本", merged)
        self.assertIn("上游 4.7.2", merged)
        self.assertEqual(merged.count("## v5.0.0-beta.1"), 1)
        self.assertEqual(
            sync.build_merged_changelog(merged, ZH_UPSTREAM, "5.0.0-beta.1"), merged
        )

    def test_build_merged_changelog_requires_upstream_section(self) -> None:
        with self.assertRaises(sync.SyncError):
            sync.build_merged_changelog(ZH_FORK, "# Changelog\n", "5.0.0-beta.1")

    def test_build_fork_changelog_section_has_heading_link_sha_features_and_body(
        self,
    ) -> None:
        section = sync.build_fork_changelog_section(
            new_version="5.0.0-beta.1-sui.1",
            date="2026-12-29",
            upstream_version="5.0.0-beta.1",
            upstream_tag="v5.0.0-beta.1",
            upstream_sha="abcdef1234567890",
            upstream_url="https://github.com/BryceWG/BiBi-Keyboard/releases/tag/v5.0.0-beta.1",
            upstream_body="### 新增功能\n\n- 上游新功能",
            language="zh",
        )
        self.assertTrue(section.startswith("## v5.0.0-beta.1-sui.1 (2026-12-29)"))
        self.assertIn(
            "https://github.com/BryceWG/BiBi-Keyboard/releases/tag/v5.0.0-beta.1",
            section,
        )
        self.assertIn("abcdef1", section)
        self.assertIn("fork", section.lower())
        self.assertIn("上游新功能", section)

        english = sync.build_fork_changelog_section(
            new_version="5.0.0-beta.1-sui.1",
            date="2026-12-29",
            upstream_version="5.0.0-beta.1",
            upstream_tag="v5.0.0-beta.1",
            upstream_sha="abcdef1234567890",
            upstream_url="https://github.com/BryceWG/BiBi-Keyboard/releases/tag/v5.0.0-beta.1",
            upstream_body="### New Features\n\n- Upstream feature",
            language="en",
        )
        self.assertTrue(english.startswith("## v5.0.0-beta.1-sui.1 (2026-12-29)"))
        self.assertIn("Upstream sync", english)
        self.assertIn("Upstream feature", english)

    def test_prepend_changelog_section_inserts_below_title(self) -> None:
        section = "## v9.0.0 (2026-12-30)\n\n- new"
        result = sync.prepend_changelog_section(ZH_FORK, section)
        self.assertTrue(result.startswith("# 更新日志 / Changelog\n\n## v9.0.0 (2026-12-30)"))
        self.assertIn("fork 历史版本", result)
        self.assertLess(result.index("## v9.0.0"), result.index("## v4.7.2-sui.1"))

    def test_release_workflow_regex_extracts_generated_fork_section(self) -> None:
        section = sync.build_fork_changelog_section(
            new_version="5.0.0-beta.1-sui.1",
            date="2026-12-29",
            upstream_version="5.0.0-beta.1",
            upstream_tag="v5.0.0-beta.1",
            upstream_sha="abcdef1234567890",
            upstream_url="https://github.com/BryceWG/BiBi-Keyboard/releases/tag/v5.0.0-beta.1",
            upstream_body="### 新增功能\n\n- 上游新功能",
            language="zh",
        )
        content = sync.prepend_changelog_section(ZH_FORK, section)
        version = "5.0.0-beta.1-sui.1"
        # Mirrors .github/workflows/release-on-version-bump.yml extraction regex.
        pattern = rf"(## v?{re.escape(version)}[^\n]*\n)(.*?)(?=\n---|\n## v|\Z)"
        match = re.search(pattern, content, re.DOTALL)
        self.assertIsNotNone(match)
        assert match is not None
        self.assertIn("上游新功能", match.group(2))
        self.assertNotIn("fork 历史版本", match.group(2))


class ConflictResolutionTests(unittest.TestCase):
    """Version-only conflict resolution accepts only version assignments."""

    def test_resolves_two_way_version_only_conflict_to_ours(self) -> None:
        conflict = """android {
    defaultConfig {
 <<<<<<< HEAD
        versionCode = 185
        versionName = "4.7.2-sui.1"
 =======
        versionCode = 186
        versionName = "5.0.0-beta.1"
 >>>>>>> v5.0.0-beta.1
    }
}
"""
        resolved = sync.resolve_version_only_conflicts(conflict)
        self.assertIsNotNone(resolved)
        assert resolved is not None
        self.assertIn("versionCode = 185", resolved)
        self.assertIn('versionName = "4.7.2-sui.1"', resolved)
        self.assertNotIn("<<<<<<<", resolved)
        self.assertNotIn("=======", resolved)
        self.assertNotIn(">>>>>>>", resolved)

    def test_resolves_diff3_conflict_block(self) -> None:
        conflict = """<<<<<<< HEAD
        versionCode = 185
        versionName = "4.7.2-sui.1"
 ||||||| base
        versionCode = 100
        versionName = "4.7.1"
 =======
        versionCode = 186
        versionName = "5.0.0-beta.1"
 >>>>>>> v5.0.0-beta.1
"""
        resolved = sync.resolve_version_only_conflicts(conflict)
        self.assertEqual(
            resolved,
            '        versionCode = 185\n        versionName = "4.7.2-sui.1"\n',
        )

    def test_rejects_conflict_when_theirs_contains_dependency_change(self) -> None:
        conflict = """<<<<<<< HEAD
        versionCode = 185
 =======
        versionCode = 186
        implementation("foo:bar:1.0")
 >>>>>>> v5.0.0-beta.1
"""
        self.assertIsNone(sync.resolve_version_only_conflicts(conflict))

    def test_rejects_conflict_when_ours_contains_other_build_change(self) -> None:
        conflict = """<<<<<<< HEAD
        versionCode = 185
        buildConfigField("String", "KEY", "\\"value\\"")
 =======
        versionCode = 186
 >>>>>>> v5.0.0-beta.1
"""
        self.assertIsNone(sync.resolve_version_only_conflicts(conflict))

    def test_rejects_mixed_conflict_blocks(self) -> None:
        conflict = """<<<<<<< HEAD
        versionCode = 185
 =======
        versionCode = 186
 >>>>>>> v5.0.0-beta.1

 <<<<<<< HEAD
        implementation("foo:bar:1.0")
 =======
        implementation("foo:bar:2.0")
 >>>>>>> v5.0.0-beta.1
"""
        self.assertIsNone(sync.resolve_version_only_conflicts(conflict))

    def test_rejects_conflict_side_without_version_assignments(self) -> None:
        conflict = """<<<<<<< HEAD
 =======
        versionCode = 186
        versionName = "5.0.0-beta.1"
 >>>>>>> v5.0.0-beta.1
"""
        self.assertIsNone(sync.resolve_version_only_conflicts(conflict))

    def test_returns_text_unchanged_when_no_conflict_markers(self) -> None:
        text = "android {\n    defaultConfig {\n        versionCode = 1\n    }\n}\n"
        self.assertEqual(sync.resolve_version_only_conflicts(text), text)


class ReadmeTests(unittest.TestCase):
    """README updates replace only current fork version and backticked baseline."""

    def test_update_readme_versions_replaces_current_and_baseline(self) -> None:
        updated = sync.update_readme_versions(
            README_TEXT, "4.7.2-sui.1", "5.0.0-beta.1-sui.1", "5.0.0-beta.1"
        )
        self.assertIn("当前测试版 `5.0.0-beta.1-sui.1`", updated)
        self.assertIn("代码已合入上游 `5.0.0-beta.1`", updated)
        self.assertIn(
            "[v5.0.0-beta.1-sui.1 Release]"
            "(https://github.com/Iksutuy/BiBi-Keyboard/releases/tag/v5.0.0-beta.1-sui.1)",
            updated,
        )
        self.assertIn("`4.7.1-sui.4`", updated)
        self.assertIn("`4.7.2-sui.10`", updated)
        self.assertNotIn("4.7.2-sui.1`", updated)


    def test_update_readme_versions_only_changes_baseline_on_current_version_line(self) -> None:
        text = (
            "历史：上游 `4.7.2` 是当时基线。\n"
            "当前测试版 `4.7.2-sui.1`，代码已合入上游 `4.7.2`。\n"
        )
        updated = sync.update_readme_versions(
            text, "4.7.2-sui.1", "5.0.0-beta.1-sui.1", "5.0.0-beta.1"
        )
        self.assertIn("历史：上游 `4.7.2` 是当时基线。", updated)
        self.assertIn(
            "当前测试版 `5.0.0-beta.1-sui.1`，代码已合入上游 `5.0.0-beta.1`。",
            updated,
        )

    def test_update_readme_versions_does_not_rewrite_later_baseline_mentions(self) -> None:
        text = (
            "当前测试版 `4.7.2-sui.1`，代码已合入上游 `4.7.2`。\n"
            "历史：上游 `4.7.2` 是当时基线。\n"
        )
        updated = sync.update_readme_versions(
            text, "4.7.2-sui.1", "5.0.0-beta.1-sui.1", "5.0.0-beta.1"
        )
        self.assertIn("代码已合入上游 `5.0.0-beta.1`", updated)
        self.assertIn("历史：上游 `4.7.2` 是当时基线。", updated)

class TempRepoTestCase(unittest.TestCase):
    """Base class providing an isolated git repository per integration test."""

    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.repo = Path(self._tmp.name) / "repo"
        self.repo.mkdir()
        _git(self.repo, "init", "-q")
        _git(self.repo, "checkout", "-q", "-b", "main")
        _git(self.repo, "config", "user.email", "test@example.com")
        _git(self.repo, "config", "user.name", "Test User")
        _git(self.repo, "config", "commit.gpgsign", "false")

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def _seed_base(self) -> None:
        """Commit the shared base state used by fork and upstream branches."""
        _write(
            self.repo / "app/build.gradle.kts",
            """android {
    defaultConfig {
        versionCode = 100
        versionName = "4.7.1"
    }
}
""",
        )
        _write(
            self.repo / "CHANGELOG.md",
            """# 更新日志 / Changelog

## v4.7.1 (2026-12-12)

- 旧版功能
""",
        )
        _write(
            self.repo / "CHANGELOG_EN.md",
            """# Changelog

## v4.7.1 (2026-12-12)

- Old feature
""",
        )
        _write(
            self.repo / "version.json",
            '{\n  "version": "4.7.1",\n  "version_code": 100\n}\n',
        )
        _write(
            self.repo / "README.md",
            """# BiBi Keyboard

当前测试版 `4.7.1-sui.1`，代码已合入上游 `4.7.1`。
""",
        )
        _write(
            self.repo / "README_EN.md",
            """# BiBi Keyboard

Current test build `4.7.1-sui.1`; code includes upstream `4.7.1` changes.
""",
        )
        _git(self.repo, "add", "-A")
        _git(self.repo, "commit", "-q", "-m", "base")

    def _create_upstream_tag(self, add_code_conflict: bool = False) -> str:
        """Create the upstream side on a branch, tag it and return its commit SHA."""
        _git(self.repo, "checkout", "-q", "-b", "upstream-work")
        _write(
            self.repo / "app/build.gradle.kts",
            """android {
    defaultConfig {
        versionCode = 186
        versionName = "5.0.0-beta.1"
    }
}
""",
        )
        _write(
            self.repo / "CHANGELOG.md",
            """# 更新日志 / Changelog

## v5.0.0-beta.1 (2026-12-28)

### 新增功能

- 上游新功能

---

## v4.7.1 (2026-12-12)

- 旧版功能
""",
        )
        _write(
            self.repo / "CHANGELOG_EN.md",
            """# Changelog

## v5.0.0-beta.1 (2026-12-28)

### New Features

- Upstream feature

---

## v4.7.1 (2026-12-12)

- Old feature
""",
        )
        _write(
            self.repo / "version.json",
            '{\n  "version": "5.0.0-beta.1",\n  "version_code": 186\n}\n',
        )
        if add_code_conflict:
            _write(self.repo / "app/src/Main.kt", "// upstream change\n")
        _git(self.repo, "add", "-A")
        _git(self.repo, "commit", "-q", "-m", "upstream v5.0.0-beta.1")
        _git(self.repo, "tag", "v5.0.0-beta.1")
        return _git(self.repo, "rev-parse", "HEAD").stdout.strip()

    def _create_fork_side(self, add_code_conflict: bool = False) -> None:
        """Advance fork main and start a merge that conflicts with the upstream tag."""
        _git(self.repo, "checkout", "-q", "main")
        _write(
            self.repo / "app/build.gradle.kts",
            """android {
    defaultConfig {
        versionCode = 185
        versionName = "4.7.2-sui.1"
    }
}
""",
        )
        _write(
            self.repo / "CHANGELOG.md",
            """# 更新日志 / Changelog

## v4.7.2-sui.1 (2026-12-24)

### 新增功能

- fork 历史版本

---

## v4.7.1 (2026-12-12)

- 旧版功能
""",
        )
        _write(
            self.repo / "CHANGELOG_EN.md",
            """# Changelog

## v4.7.2-sui.1 (2026-12-24)

### New Features

- Fork history

---

## v4.7.1 (2026-12-12)

- Old feature
""",
        )
        _write(
            self.repo / "version.json",
            '{\n  "version": "4.7.2-sui.1",\n  "version_code": 185\n}\n',
        )
        _write(
            self.repo / "README.md",
            """# BiBi Keyboard

当前测试版 `4.7.2-sui.1`，代码已合入上游 `4.7.2`。

[v4.7.2-sui.1 Release](https://github.com/Iksutuy/BiBi-Keyboard/releases/tag/v4.7.2-sui.1)
""",
        )
        _write(
            self.repo / "README_EN.md",
            """# BiBi Keyboard

Current test build `4.7.2-sui.1`; code includes upstream `4.7.2` changes.

[v4.7.2-sui.1 Release](https://github.com/Iksutuy/BiBi-Keyboard/releases/tag/v4.7.2-sui.1)
""",
        )
        if add_code_conflict:
            _write(self.repo / "app/src/Main.kt", "// fork change\n")
        _git(self.repo, "add", "-A")
        _git(self.repo, "commit", "-q", "-m", "fork v4.7.2-sui.1")
        merge = _git(
            self.repo, "merge", "--no-commit", "--no-ff", "v5.0.0-beta.1", check=False
        )
        self.assertNotEqual(merge.returncode, 0, "expected merge conflicts")


class GitIntegrationTests(TempRepoTestCase):
    """Real git merge conflict resolution and release preparation in a temp repo."""

    def test_resolve_conflicts_and_prepare_release(self) -> None:
        self._seed_base()
        upstream_sha = self._create_upstream_tag()
        self._create_fork_side()

        resolve = _run_cli(
            "resolve-conflicts",
            "--repo",
            str(self.repo),
            "--upstream-tag",
            "v5.0.0-beta.1",
            "--upstream-version",
            "5.0.0-beta.1",
        )
        self.assertEqual(resolve.returncode, 0, resolve.stderr)
        unresolved = _git(
            self.repo, "diff", "--name-only", "--diff-filter=U"
        ).stdout.split()
        self.assertEqual(unresolved, [])

        gradle = (self.repo / "app/build.gradle.kts").read_text(encoding="utf-8")
        self.assertNotIn("<<<<<<<", gradle)
        self.assertIn("versionCode = 185", gradle)
        self.assertIn('versionName = "4.7.2-sui.1"', gradle)

        zh = (self.repo / "CHANGELOG.md").read_text(encoding="utf-8")
        self.assertNotIn("<<<<<<<", zh)
        self.assertIn("## v5.0.0-beta.1 (2026-12-28)", zh)
        self.assertIn("## v4.7.2-sui.1 (2026-12-24)", zh)
        self.assertIn("## v4.7.1 (2026-12-12)", zh)
        self.assertLess(zh.index("## v5.0.0-beta.1"), zh.index("## v4.7.2-sui.1"))

        self.assertEqual(
            (self.repo / "version.json").read_text(encoding="utf-8"),
            '{\n  "version": "4.7.2-sui.1",\n  "version_code": 185\n}\n',
        )

        prepare = _run_cli(
            "prepare-release",
            "--repo",
            str(self.repo),
            "--new-version",
            "5.0.0-beta.1-sui.1",
            "--new-code",
            "187",
            "--upstream-version",
            "5.0.0-beta.1",
            "--upstream-tag",
            "v5.0.0-beta.1",
            "--upstream-sha",
            upstream_sha,
            "--upstream-url",
            "https://github.com/BryceWG/BiBi-Keyboard/releases/tag/v5.0.0-beta.1",
            "--date",
            "2026-12-29",
        )
        self.assertEqual(prepare.returncode, 0, prepare.stderr)
        for expected in (
            "app/build.gradle.kts",
            "CHANGELOG.md",
            "CHANGELOG_EN.md",
            "README.md",
            "README_EN.md",
        ):
            self.assertIn(expected, prepare.stdout)

        gradle = (self.repo / "app/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn("versionCode = 187", gradle)
        self.assertIn('versionName = "5.0.0-beta.1-sui.1"', gradle)

        zh = (self.repo / "CHANGELOG.md").read_text(encoding="utf-8")
        self.assertTrue(
            zh.startswith(
                "# 更新日志 / Changelog\n\n## v5.0.0-beta.1-sui.1 (2026-12-29)\n"
            )
        )
        self.assertIn(
            "https://github.com/BryceWG/BiBi-Keyboard/releases/tag/v5.0.0-beta.1", zh
        )
        self.assertIn(upstream_sha[:7], zh)
        self.assertIn("上游新功能", zh)
        self.assertIn("fork 历史版本", zh)
        self.assertIn("旧版功能", zh)
        self.assertEqual(zh.count("## v5.0.0-beta.1 ("), 1)

        en = (self.repo / "CHANGELOG_EN.md").read_text(encoding="utf-8")
        self.assertTrue(
            en.startswith("# Changelog\n\n## v5.0.0-beta.1-sui.1 (2026-12-29)\n")
        )
        self.assertIn("Upstream feature", en)
        self.assertIn("Fork history", en)
        self.assertIn("Old feature", en)

        readme = (self.repo / "README.md").read_text(encoding="utf-8")
        self.assertIn("当前测试版 `5.0.0-beta.1-sui.1`", readme)
        self.assertIn("代码已合入上游 `5.0.0-beta.1`", readme)
        self.assertIn(
            "releases/tag/v5.0.0-beta.1-sui.1", readme
        )
        readme_en = (self.repo / "README_EN.md").read_text(encoding="utf-8")
        self.assertIn("Current test build `5.0.0-beta.1-sui.1`", readme_en)
        self.assertIn("code includes upstream `5.0.0-beta.1` changes", readme_en)

        self.assertEqual(
            (self.repo / "version.json").read_text(encoding="utf-8"),
            '{\n  "version": "4.7.2-sui.1",\n  "version_code": 185\n}\n',
        )

    def test_resolve_conflicts_is_atomic_when_code_conflict_exists(self) -> None:
        self._seed_base()
        self._create_upstream_tag(add_code_conflict=True)
        self._create_fork_side(add_code_conflict=True)

        resolve = _run_cli(
            "resolve-conflicts",
            "--repo",
            str(self.repo),
            "--upstream-tag",
            "v5.0.0-beta.1",
            "--upstream-version",
            "5.0.0-beta.1",
        )
        self.assertNotEqual(resolve.returncode, 0)
        self.assertIn("app/src/Main.kt", resolve.stderr)

        unresolved = set(
            _git(self.repo, "diff", "--name-only", "--diff-filter=U").stdout.split()
        )
        self.assertIn("app/src/Main.kt", unresolved)
        self.assertIn("app/build.gradle.kts", unresolved)
        self.assertIn("CHANGELOG.md", unresolved)
        self.assertIn("version.json", unresolved)

        gradle = (self.repo / "app/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn("<<<<<<<", gradle)
        zh = (self.repo / "CHANGELOG.md").read_text(encoding="utf-8")
        self.assertIn("<<<<<<<", zh)
        version_json = (self.repo / "version.json").read_text(encoding="utf-8")
        self.assertIn("<<<<<<<", version_json)


class CliTests(TempRepoTestCase):
    """CLI entry points used by the upstream-sync workflow."""

    def test_latest_release_prints_single_tag(self) -> None:
        releases_path = self.repo / "releases.json"
        releases_path.write_text(
            json.dumps(
                [
                    {
                        "tag_name": "v4.7.2",
                        "draft": False,
                        "published_at": "2026-12-23T00:00:00Z",
                    },
                    {
                        "tag_name": "v5.0.0-beta.1",
                        "draft": False,
                        "prerelease": True,
                        "published_at": "2026-12-28T00:00:00Z",
                    },
                    {
                        "tag_name": "v6.0.0",
                        "draft": True,
                        "published_at": "2026-12-30T00:00:00Z",
                    },
                ]
            ),
            encoding="utf-8",
        )
        result = _run_cli("latest-release", "--releases", str(releases_path))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), "v5.0.0-beta.1")

    def test_next_version_writes_github_output(self) -> None:
        current = self.repo / "current.gradle.kts"
        upstream = self.repo / "upstream.gradle.kts"
        github_output = self.repo / "github-output.txt"
        _write(current, GRADLE_TEMPLATE)
        _write(
            upstream,
            GRADLE_TEMPLATE.replace("4.7.2-sui.1", "5.0.0-beta.1").replace(
                "versionCode = 185", "versionCode = 186"
            ),
        )
        result = _run_cli(
            "next-version",
            "--current-build",
            str(current),
            "--upstream-build",
            str(upstream),
            "--upstream-version",
            "5.0.0-beta.1",
            "--github-output",
            str(github_output),
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(
            github_output.read_text(encoding="utf-8"),
            "new_version_name=5.0.0-beta.1-sui.1\nnew_version_code=187\n",
        )


class WorkflowContractTests(unittest.TestCase):
    """The sync workflow keeps the expected safety boundaries and release hook."""

    ROOT = Path(__file__).resolve().parent.parent

    def test_workflow_triggers_separation_and_release_dispatch(self) -> None:
        text = (self.ROOT / ".github/workflows/upstream-sync.yml").read_text(
            encoding="utf-8"
        )
        self.assertIn('cron: "0 3 * * *"', text)
        self.assertIn("workflow_dispatch:", text)
        self.assertIn("dry_run:", text)
        for job in ("prepare:", "verify:", "finalize:", "report-verify-failure:"):
            self.assertIn(f"\n  {job}\n", text)
        self.assertIn(
            "env:\n  UPSTREAM_REPO: BryceWG/BiBi-Keyboard\n"
            "  FORK_REPO: Iksutuy/BiBi-Keyboard\n",
            text,
        )
        self.assertIn("GITHUB_RUN_ATTEMPT", text)
        self.assertIn("force_release=true", text)
        self.assertIn("needs: [prepare, verify]", text)
        self.assertIn(
            "git show HEAD:scripts/upstream_sync.py > /tmp/upstream_sync.py", text
        )
        self.assertIn("python3 -I -P /tmp/upstream_sync.py", text)

        prepare = self._job_block(text, "prepare")
        verify = self._job_block(text, "verify")
        self.assertNotIn("unittest discover", prepare)
        self.assertIn("Set up Python 3.12", verify)
        self.assertIn("unittest discover", verify)
        self.assertIn("permissions:\n      contents: read", verify)
        self.assertNotIn("contents: write", verify)

    @staticmethod
    def _job_block(text: str, job: str) -> str:
        match = re.search(
            rf"\n  {re.escape(job)}:\n(.*?)(?=\n  [a-z][a-z-]*:\n|\Z)",
            text,
            re.DOTALL,
        )
        if not match:
            raise AssertionError(f"job block not found: {job}")
        return match.group(1)

    def test_release_workflow_section_regex_is_the_one_we_generate_for(self) -> None:
        release = (
            self.ROOT / ".github/workflows/release-on-version-bump.yml"
        ).read_text(encoding="utf-8")
        self.assertIn(
            "pattern = rf'(## v?{re.escape(version)}(?=\\s|$)[^\\n]*\\n)(.*?)(?=\\n---|\\n## |\\Z)'",
            release,
        )
        # release workflow must keep fork repo-aware version.json download URLs.
        self.assertEqual(
            2,
            release.count(
                "repo = os.environ.get('GITHUB_REPOSITORY', 'Iksutuy/BiBi-Keyboard')"
            ),
        )
        self.assertNotIn(
            "https://github.com/BryceWG/BiBi-Keyboard/releases/tag/{tag}", release
        )

if __name__ == "__main__":
    unittest.main()
