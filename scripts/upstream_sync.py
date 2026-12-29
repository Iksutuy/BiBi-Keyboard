#!/usr/bin/env python3
"""Helpers for the upstream-sync GitHub Actions workflow.

The module contains pure functions for release selection, version computation,
CHANGELOG merging and metadata conflict resolution, plus a tiny CLI used by
``.github/workflows/upstream-sync.yml``.  Only the Python standard library is
required.
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

BUILD_FILE = "app/build.gradle.kts"
VERSION_FILE = "version.json"
CHANGELOG_FILES = ("CHANGELOG.md", "CHANGELOG_EN.md")
ALLOWED_CONFLICT_FILES = frozenset(
    {BUILD_FILE, VERSION_FILE, "CHANGELOG.md", "CHANGELOG_EN.md"}
)

# Upstream releases to consider: SemVer tags with optional prerelease/build suffix.
_SEMVER_TAG_RE = re.compile(
    r"^v?\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?$"
)
_EPOCH = datetime(1970, 1, 1, tzinfo=timezone.utc)
_MARKERS = ("<<<<<<<", "|||||||", "=======", ">>>>>>>")
_SEMVER_CORE_RE = re.compile(
    r"^v?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$"
)
_VERSION_ASSIGNMENT_RE = re.compile(r"^\s*(?:versionCode|versionName)\s*=\s*[^\n]+$")
_TITLE_RE = re.compile(r"\A(#(?!#)[^\n]*\n)(?:[ \t]*\n)*")


class SyncError(RuntimeError):
    """Raised when the upstream-sync helper cannot safely continue."""


def _strip_v(version: str) -> str:
    """Return ``version`` without one leading ``v`` tag prefix.

    Args:
        version: Version or tag string such as ``v5.0.0-beta.1``.

    Returns:
        The version without a leading ``v``.
    """
    return version[1:] if version.startswith("v") else version


def _semver_key(version: str) -> tuple[int, int, int, int, tuple[tuple[int, Any], ...]]:
    """Return a sortable SemVer precedence key (build metadata ignored)."""
    match = _SEMVER_CORE_RE.fullmatch(_strip_v(str(version).strip()))
    if not match:
        raise SyncError(f"invalid semantic version: {version!r}")
    major, minor, patch = (int(match.group(i)) for i in (1, 2, 3))
    prerelease = match.group(4)
    if not prerelease:
        return (major, minor, patch, 1, ())
    identifiers = prerelease.split(".")
    pre_key = tuple(
        (0, int(part)) if part.isdigit() else (1, part)
        for part in identifiers
    )
    return (major, minor, patch, 0, pre_key)


def _release_timestamp(release: dict[str, Any]) -> datetime:
    """Return a comparable UTC timestamp for a release entry.

    Args:
        release: GitHub release JSON object.

    Returns:
        Parsed ``published_at``/``created_at`` as an aware datetime; invalid or
        missing values map to the Unix epoch so they sort first.
    """
    raw = release.get("published_at") or release.get("created_at") or ""
    if not raw:
        return _EPOCH
    try:
        parsed = datetime.fromisoformat(str(raw).replace("Z", "+00:00"))
    except ValueError:
        return _EPOCH
    if parsed.tzinfo is None:
        return parsed.replace(tzinfo=timezone.utc)
    return parsed.astimezone(timezone.utc)


def select_latest_release(releases: list[dict[str, Any]]) -> dict[str, Any]:
    """Pick the highest published SemVer release, including prereleases.

    Draft releases and non-SemVer tags are ignored.  SemVer precedence wins so
    a later maintenance release for an older major/minor cannot downgrade the
    fork; ``published_at``/``created_at`` only break exact version ties.

    Args:
        releases: Raw GitHub releases API list.

    Returns:
        The selected release object.

    Raises:
        SyncError: If no release has a valid SemVer tag.
    """
    if not isinstance(releases, list):
        raise SyncError("releases payload must be a list")
    candidates: list[dict[str, Any]] = []
    for release in releases:
        if not isinstance(release, dict) or release.get("draft"):
            continue
        tag = str(release.get("tag_name") or "")
        if not _SEMVER_TAG_RE.fullmatch(tag):
            continue
        candidates.append(release)
    if not candidates:
        raise SyncError("no published SemVer release found upstream")
    return max(
        candidates,
        key=lambda release: (
            _semver_key(str(release.get("tag_name") or "")),
            _release_timestamp(release),
        ),
    )


def parse_versions(text: str) -> tuple[str, int]:
    """Parse ``versionName`` and ``versionCode`` from a version-bearing file.

    Supports the Gradle Kotlin DSL file used by the app (and compatible
    ``versionCode 123`` / ``<versionName>`` forms for defensive reuse).

    Args:
        text: Contents of ``app/build.gradle.kts``-style file.

    Returns:
        ``(version_name, version_code)``.

    Raises:
        SyncError: If either field cannot be found.
    """
    name_patterns = (
        r'^\s*versionName\s*=\s*"([^"]+)"',
        r"^\s*versionName\s*=\s*'([^']+)'",
        r"^\s*versionName\s*=\s*([^\s<]+)",
        r"<versionName>([^<]+)</versionName>",
    )
    code_patterns = (
        r"^\s*versionCode\s*=\s*(\d+)",
        r"^\s*versionCode\s+(\d+)",
        r"<versionCode>(\d+)</versionCode>",
    )
    name_match = None
    for pattern in name_patterns:
        name_match = re.search(pattern, text, re.MULTILINE)
        if name_match:
            break
    code_match = None
    for pattern in code_patterns:
        code_match = re.search(pattern, text, re.MULTILINE)
        if code_match:
            break
    if not name_match or not code_match:
        raise SyncError("cannot parse versionName/versionCode from build file")
    return name_match.group(1).strip(), int(code_match.group(1))


def compute_next_version(
    current_name: str,
    current_code: int,
    upstream_version: str,
    upstream_code: int,
) -> tuple[str, int]:
    """Compute the next fork version name and versionCode.

    Rule: ``<upstream_version>-sui.N``.  When the current fork version already
    targets the same upstream version, ``N`` increments; otherwise it starts at
    1.  The new versionCode is ``max(current_code, upstream_code) + 1``.

    Args:
        current_name: Current fork ``versionName``.
        current_code: Current fork ``versionCode``.
        upstream_version: Upstream version/tag with optional leading ``v``.
        upstream_code: Upstream ``versionCode``.

    Returns:
        ``(new_version_name, new_version_code)``.

    Raises:
        SyncError: If ``upstream_version`` is empty.
    """
    base = _strip_v(str(upstream_version).strip())
    if not base:
        raise SyncError("upstream version is empty")
    current = _strip_v(str(current_name).strip())
    suffix_match = re.fullmatch(rf"{re.escape(base)}-sui\.(\d+)", current)
    suffix = int(suffix_match.group(1)) + 1 if suffix_match else 1
    current_base = re.sub(r"-sui\.\d+$", "", current)
    if current_base and _semver_key(base) < _semver_key(current_base):
        raise SyncError(
            f"upstream version {base} is older than current fork base {current_base}"
        )
    new_version_name = f"{base}-sui.{suffix}"
    new_version_code = max(int(current_code), int(upstream_code)) + 1
    return new_version_name, new_version_code


def _version_heading_pattern(version: str) -> re.Pattern[str]:
    """Compile a strict changelog heading regex for one version.

    The heading must be ``## v<version>`` followed by a space, ``(`` or the end
    of line, so ``## v5.0.0-beta.1-sui.1`` never matches version
    ``5.0.0-beta.1``.

    Args:
        version: Version to match (leading ``v`` optional).

    Returns:
        Compiled regex matching the heading line (not its newline).
    """
    normalized = _strip_v(str(version).strip())
    return re.compile(
        rf"^##[ \t]+v?{re.escape(normalized)}(?=[ \t(]|$)[^\n]*$",
        re.MULTILINE,
    )


def _extract_section_parts(content: str, version: str) -> tuple[str, str] | None:
    """Extract a changelog section's heading and body for ``version``.

    The body runs until a ``---`` separator line or the next ``##`` heading,
    matching the release workflow's extraction semantics.

    Args:
        content: Full CHANGELOG text.
        version: Version whose section should be extracted.

    Returns:
        ``(heading_line, body)`` or ``None`` when the heading is absent.
    """
    match = _version_heading_pattern(version).search(content)
    if not match:
        return None
    rest = content[match.end() :]
    boundary = re.search(r"^(?:---[ \t]*$|##[ \t])", rest, re.MULTILINE)
    if boundary:
        rest = rest[: boundary.start()]
    return match.group(0), rest.strip()


def extract_changelog_section(content: str, version: str) -> str | None:
    """Return the body of the changelog section for ``version``.

    Args:
        content: Full CHANGELOG text.
        version: Version to look up (without the heading's leading ``v``).

    Returns:
        Trimmed section body, or ``None`` when no such version section exists.
    """
    parts = _extract_section_parts(content, version)
    return None if parts is None else parts[1]


def prepend_changelog_section(content: str, section: str) -> str:
    """Insert a changelog section at the top of an existing changelog.

    The new section is placed immediately below the H1 title (when present);
    all existing sections and separators are kept untouched.  A ``---``
    separator is added between the new section and the existing history.

    Args:
        content: Existing CHANGELOG text.
        section: New section text (heading and body, separator optional).

    Returns:
        Updated changelog text.
    """
    cleaned = section.strip()
    cleaned = re.sub(r"(?:\n+)?---[ \t]*$", "", cleaned).rstrip()
    if not cleaned:
        return content

    title_match = _TITLE_RE.match(content)
    if title_match:
        title = title_match.group(1)
        rest = content[title_match.end() :]
        result = title + "\n" + cleaned
        if rest.strip():
            result += "\n\n---\n\n" + rest.lstrip("\n")
        else:
            result += "\n"
        return result

    result = cleaned
    if content.strip():
        result += "\n\n---\n\n" + content.lstrip("\n")
    else:
        result += "\n"
    return result


def build_merged_changelog(ours: str, upstream: str, upstream_version: str) -> str:
    """Merge the upstream release section into the fork changelog.

    Only the new upstream version section is copied; the fork's complete
    history is preserved and the operation is idempotent when the section
    already exists.

    Args:
        ours: Current fork CHANGELOG text (without conflict markers).
        upstream: Upstream CHANGELOG text from the release tag.
        upstream_version: Upstream version section to copy.

    Returns:
        Merged changelog text.

    Raises:
        SyncError: If the upstream CHANGELOG lacks the requested section.
    """
    parts = _extract_section_parts(upstream, upstream_version)
    if parts is None:
        raise SyncError(
            f"upstream changelog has no section for version {upstream_version}"
        )
    if _version_heading_pattern(upstream_version).search(ours):
        return ours
    heading, body = parts
    section = heading + ("\n\n" + body if body else "")
    return prepend_changelog_section(ours, section)


def build_fork_changelog_section(
    new_version: str,
    date: str,
    upstream_version: str,
    upstream_tag: str,
    upstream_sha: str,
    upstream_url: str,
    upstream_body: str,
    language: str = "zh",
) -> str:
    """Build the new fork CHANGELOG section for a synced upstream release.

    Args:
        new_version: New fork version (heading is ``## v<new_version> (date)``).
        date: Release date in ``YYYY-MM-DD`` form.
        upstream_version: Upstream version that was synced.
        upstream_tag: Upstream git tag (used for display text).
        upstream_sha: Upstream tag commit SHA (shortened to 7 characters).
        upstream_url: URL of the upstream GitHub Release.
        upstream_body: Upstream version section body to embed.
        language: ``zh`` for ``CHANGELOG.md`` or ``en`` for ``CHANGELOG_EN.md``.

    Returns:
        Section text without a trailing ``---`` separator.

    Raises:
        SyncError: If ``language`` is not ``zh`` or ``en``.
    """
    if language not in ("zh", "en"):
        raise SyncError(f"unsupported changelog language: {language}")
    normalized_version = _strip_v(str(upstream_version).strip())
    tag_display = str(upstream_tag).strip() or f"v{normalized_version}"
    if not tag_display.startswith("v"):
        tag_display = f"v{tag_display}"
    short_sha = (str(upstream_sha).strip() or "unknown")[:7]
    lines = [f"## v{_strip_v(str(new_version).strip())} ({date})", ""]
    if language == "zh":
        lines.append(
            f"> 上游同步：`BryceWG/BiBi-Keyboard` "
            f"[{tag_display}]({upstream_url})（`{short_sha}`）。"
        )
        lines.append(
            "> 保留 fork 特性：SUI 直连与增强/普通保活、后台麦克风前台服务、"
            "百炼端点/Workspace ID、fork 发布流程与文档。"
        )
    else:
        lines.append(
            f"> Upstream sync: `BryceWG/BiBi-Keyboard` "
            f"[{tag_display}]({upstream_url}) (`{short_sha}`)."
        )
        lines.append(
            "> Fork features preserved: SUI direct connection and enhanced/ordinary "
            "keep-alive, background microphone foreground service, Bailian "
            "endpoint/Workspace ID, fork release workflow and docs."
        )
    body = str(upstream_body).strip()
    if body:
        lines.append("")
        lines.append(body)
    return "\n".join(lines)


def _is_marker_line(line: str) -> bool:
    """Return True when ``line`` starts with any standard conflict marker."""
    return line.lstrip().startswith(_MARKERS)


def _side_is_version_only(lines: list[str]) -> bool:
    """Validate that a conflict side has only version assignment lines.

    Args:
        lines: Lines (with line endings) from one side of a conflict block.

    Returns:
        True when every non-blank line is a ``versionCode``/``versionName``
        assignment and at least one assignment is present.
    """
    assignments = 0
    for line in lines:
        stripped = line.strip()
        if not stripped:
            continue
        if not _VERSION_ASSIGNMENT_RE.match(stripped):
            return False
        assignments += 1
    return assignments > 0


def resolve_version_only_conflicts(text: str) -> str | None:
    """Resolve Gradle conflicts whose sides only touch version assignments.

    Supports standard two-way and diff3 conflict markers.  Both sides of every
    conflict block must contain only ``versionCode``/``versionName``
    assignments; the ours side is kept.  A text without conflict markers is
    returned unchanged.

    Args:
        text: Build file contents, possibly containing conflict markers.

    Returns:
        Resolved text, or ``None`` when any conflict block is not version-only
        or malformed.
    """
    lines = text.splitlines(keepends=True)
    out: list[str] = []
    index = 0
    while index < len(lines):
        line = lines[index]
        if not line.lstrip().startswith("<<<<<<<"):
            if _is_marker_line(line):
                return None
            out.append(line)
            index += 1
            continue
        index += 1
        ours: list[str] = []
        while (
            index < len(lines)
            and not lines[index].lstrip().startswith("=======")
            and not lines[index].lstrip().startswith("|||||||")
        ):
            if _is_marker_line(lines[index]):
                return None
            ours.append(lines[index])
            index += 1
        if index >= len(lines):
            return None
        if lines[index].lstrip().startswith("|||||||"):
            index += 1
            while index < len(lines) and not lines[index].lstrip().startswith("======="):
                if _is_marker_line(lines[index]):
                    return None
                index += 1
            if index >= len(lines):
                return None
        index += 1  # skip the ======= separator
        theirs: list[str] = []
        while (
            index < len(lines)
            and not lines[index].lstrip().startswith(">>>>>>>")
        ):
            if _is_marker_line(lines[index]):
                return None
            theirs.append(lines[index])
            index += 1
        if index >= len(lines):
            return None
        index += 1  # skip the >>>>>>> marker
        if not _side_is_version_only(ours) or not _side_is_version_only(theirs):
            return None
        out.extend(ours)
    return "".join(out)


def _git(repo: Path, *args: str) -> str:
    """Run git inside ``repo`` and return stdout, raising SyncError on failure.

    Args:
        repo: Repository path.
        *args: Git arguments.

    Returns:
        Command stdout decoded as UTF-8.

    Raises:
        SyncError: When git exits non-zero.
    """
    result = subprocess.run(
        ["git", "-C", str(repo), *args],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if result.returncode != 0:
        raise SyncError(f"git {' '.join(args)} failed: {result.stderr.strip()}")
    return result.stdout


def _read_text(path: Path, label: str) -> str:
    """Read UTF-8 text from ``path``, raising SyncError with a clear label."""
    try:
        return path.read_text(encoding="utf-8")
    except OSError as exc:
        raise SyncError(f"cannot read {label}: {exc}") from exc


def _write_text(path: Path, content: str, label: str) -> None:
    """Write UTF-8 text to ``path``, raising SyncError with a clear label."""
    try:
        path.write_text(content, encoding="utf-8")
    except OSError as exc:
        raise SyncError(f"cannot write {label}: {exc}") from exc


def resolve_conflicts(
    repo: str | Path, upstream_tag: str, upstream_version: str
) -> list[str]:
    """Resolve the supported metadata conflicts of an in-progress merge.

    Resolution is two-phase: every conflicted path is validated and its target
    content computed first; only then are files written and staged.  That
    guarantees a later unsupported conflict leaves every file untouched.

    Supported conflicts:
      * ``app/build.gradle.kts``: only version assignment blocks (ours kept).
      * ``version.json``: fork/ours content kept.
      * ``CHANGELOG.md`` / ``CHANGELOG_EN.md``: upstream release section merged
        above the fork history.

    Args:
        repo: Repository path.
        upstream_tag: Upstream release tag used as ``git show <tag>:<path>``.
        upstream_version: Upstream version used to find the changelog section.

    Returns:
        Sorted list of resolved and staged repository-relative paths.

    Raises:
        SyncError: If a conflict is outside the whitelist or cannot be resolved.
    """
    repo_path = Path(repo)
    output = _git(
        repo_path,
        "-c",
        "core.quotepath=false",
        "diff",
        "--name-only",
        "--diff-filter=U",
    )
    conflicts = sorted({line.strip() for line in output.splitlines() if line.strip()})
    if not conflicts:
        return []

    plans: dict[str, str] = {}
    for path in conflicts:
        if path not in ALLOWED_CONFLICT_FILES:
            raise SyncError(f"unsupported conflict: {path}")
        if path == BUILD_FILE:
            working_text = _read_text(repo_path / path, path)
            if "<<<<<<<" not in working_text:
                raise SyncError(
                    f"unsupported conflict in {path}: no textual conflict block"
                )
            resolved = resolve_version_only_conflicts(working_text)
            if resolved is None:
                raise SyncError(
                    f"unsupported conflict in {path}: only versionCode/versionName "
                    "assignments can be auto-resolved"
                )
            plans[path] = resolved
        elif path in CHANGELOG_FILES:
            ours = _git(repo_path, "show", f":2:{path}")
            upstream = _git(repo_path, "show", f"{upstream_tag}:{path}")
            plans[path] = build_merged_changelog(ours, upstream, upstream_version)
        else:
            # The whitelist check above restricts this branch to version.json,
            # which keeps the fork/ours stage content untouched.
            plans[path] = _git(repo_path, "show", f":2:{path}")

    for path, content in plans.items():
        _write_text(repo_path / path, content, path)
        _git(repo_path, "add", "--", path)
    return sorted(plans)


def replace_versions(text: str, version_name: str, version_code: int) -> str:
    """Replace the versionCode and versionName assignments in build.gradle.kts.

    Args:
        text: Gradle Kotlin DSL file contents.
        version_name: New versionName value (without quotes).
        version_code: New integer versionCode.

    Returns:
        Updated build file text.

    Raises:
        SyncError: If either assignment is missing.
    """
    code_pattern = re.compile(r"^(\s*versionCode\s*=\s*)\d+", re.MULTILINE)
    new_text, code_count = code_pattern.subn(
        lambda match: f"{match.group(1)}{int(version_code)}", text, count=1
    )
    if code_count != 1:
        raise SyncError("cannot find versionCode assignment in app/build.gradle.kts")
    name_pattern = re.compile(
        r"^(\s*versionName\s*=\s*)([\"'])(.*?)\2", re.MULTILINE
    )
    new_text, name_count = name_pattern.subn(
        lambda match: (
            f"{match.group(1)}{match.group(2)}{version_name}{match.group(2)}"
        ),
        new_text,
        count=1,
    )
    if name_count != 1:
        raise SyncError("cannot find versionName assignment in app/build.gradle.kts")
    return new_text


def update_readme_versions(
    text: str,
    current_version: str,
    new_version: str,
    upstream_version: str,
) -> str:
    """Update current fork version and backticked upstream baseline in a README.

    Only exact occurrences of the current fork version (optionally prefixed by
    ``v``) are replaced, so historical versions and similarly prefixed versions
    such as ``4.7.2-sui.10`` stay untouched.  The old upstream baseline is
    derived from ``current_version`` by dropping the ``-sui.N`` suffix and is
    replaced only on the line that also contains the current fork version.

    Args:
        text: README contents.
        current_version: Current fork version to replace.
        new_version: New fork version.
        upstream_version: New upstream baseline version.

    Returns:
        Updated README text.
    """
    version_pattern = re.compile(
        rf"(?<![\w.])v?{re.escape(current_version)}(?![\w.\-])"
    )

    def replace_match(match: re.Match[str]) -> str:
        prefix = "v" if match.group(0).startswith("v") else ""
        return f"{prefix}{new_version}"

    old_baseline = re.sub(r"-sui\.\d+$", "", _strip_v(current_version))
    updated_lines: list[str] = []
    for line in text.splitlines(keepends=True):
        has_current_version = current_version in line
        updated_line = version_pattern.sub(replace_match, line)
        if (
            has_current_version
            and old_baseline
            and old_baseline != upstream_version
        ):
            updated_line = updated_line.replace(
                f"`{old_baseline}`", f"`{upstream_version}`", 1
            )
        updated_lines.append(updated_line)
    return "".join(updated_lines)


def prepare_release(
    repo: str | Path,
    new_version: str,
    new_code: int,
    upstream_version: str,
    upstream_tag: str,
    upstream_sha: str,
    upstream_url: str,
    date: str | None = None,
) -> list[str]:
    """Prepare fork version, changelogs and READMEs for a sync release.

    Updates ``app/build.gradle.kts`` and both CHANGELOG files (new fork section
    with upstream body inserted at the top), then updates ``README*.md``
    version mentions.  ``version.json`` is deliberately not modified.  All
    content is computed before any file is written.

    Args:
        repo: Repository path.
        new_version: New fork version name.
        new_code: New fork version code.
        upstream_version: Upstream version that was synced.
        upstream_tag: Upstream release tag for ``git show`` and display.
        upstream_sha: Upstream tag commit SHA (shortened in changelog).
        upstream_url: Upstream GitHub Release URL.
        date: Release date ``YYYY-MM-DD``; defaults to today's UTC date.

    Returns:
        Sorted list of changed repository-relative paths.

    Raises:
        SyncError: If a required file or upstream changelog section is missing.
    """
    repo_path = Path(repo)
    release_date = date or datetime.now(timezone.utc).date().isoformat()

    gradle_path = repo_path / BUILD_FILE
    gradle_text = _read_text(gradle_path, BUILD_FILE)
    current_name, _current_code = parse_versions(gradle_text)
    updates: dict[str, str] = {
        BUILD_FILE: replace_versions(gradle_text, new_version, new_code)
    }

    for filename in CHANGELOG_FILES:
        language = "en" if filename == "CHANGELOG_EN.md" else "zh"
        current = _read_text(repo_path / filename, filename)
        if _version_heading_pattern(new_version).search(current):
            continue
        upstream = _git(repo_path, "show", f"{upstream_tag}:{filename}")
        upstream_body = extract_changelog_section(upstream, upstream_version)
        if upstream_body is None:
            raise SyncError(
                f"upstream {filename} has no section for version {upstream_version}"
            )
        section = build_fork_changelog_section(
            new_version=new_version,
            date=release_date,
            upstream_version=upstream_version,
            upstream_tag=upstream_tag,
            upstream_sha=upstream_sha,
            upstream_url=upstream_url,
            upstream_body=upstream_body,
            language=language,
        )
        updates[filename] = prepend_changelog_section(current, section)

    for readme in sorted(repo_path.glob("README*.md")):
        if not readme.is_file():
            continue
        relative = readme.relative_to(repo_path).as_posix()
        text = _read_text(readme, relative)
        updated_text = update_readme_versions(
            text, current_name, new_version, upstream_version
        )
        if updated_text != text:
            updates[relative] = updated_text

    for relative, content in updates.items():
        _write_text(repo_path / relative, content, relative)
    return sorted(updates)


def _build_parser() -> argparse.ArgumentParser:
    """Build the CLI parser for the four workflow subcommands."""
    parser = argparse.ArgumentParser(
        prog="upstream_sync.py",
        description="Helper commands for the upstream-sync workflow.",
    )
    commands = parser.add_subparsers(dest="command", required=True)

    latest = commands.add_parser(
        "latest-release", help="print the latest published SemVer release tag"
    )
    latest.add_argument("--releases", required=True, help="GitHub releases JSON file")

    next_version = commands.add_parser(
        "next-version", help="compute and write the next fork version"
    )
    next_version.add_argument("--current-build", required=True)
    next_version.add_argument("--upstream-build", required=True)
    next_version.add_argument("--upstream-version", required=True)
    next_version.add_argument("--github-output", required=True)

    resolve = commands.add_parser(
        "resolve-conflicts", help="resolve supported metadata merge conflicts"
    )
    resolve.add_argument("--repo", required=True)
    resolve.add_argument("--upstream-tag", required=True)
    resolve.add_argument("--upstream-version", required=True)

    prepare = commands.add_parser(
        "prepare-release", help="write version, changelog and README updates"
    )
    prepare.add_argument("--repo", required=True)
    prepare.add_argument("--new-version", required=True)
    prepare.add_argument("--new-code", required=True, type=int)
    prepare.add_argument("--upstream-version", required=True)
    prepare.add_argument("--upstream-tag", required=True)
    prepare.add_argument("--upstream-sha", required=True)
    prepare.add_argument("--upstream-url", required=True)
    prepare.add_argument("--date", default=None, help="YYYY-MM-DD, defaults to UTC today")
    return parser


def _command_latest_release(args: argparse.Namespace) -> int:
    """Execute ``latest-release`` and print the selected tag."""
    raw = _read_text(Path(args.releases), args.releases)
    data = json.loads(raw)
    if isinstance(data, dict):
        data = data.get("releases")
    if not isinstance(data, list):
        raise SyncError("releases JSON must be a list of release objects")
    release = select_latest_release(data)
    print(release["tag_name"])
    return 0


def _command_next_version(args: argparse.Namespace) -> int:
    """Execute ``next-version`` and append outputs to ``GITHUB_OUTPUT``."""
    current_text = _read_text(Path(args.current_build), args.current_build)
    upstream_text = _read_text(Path(args.upstream_build), args.upstream_build)
    current_name, current_code = parse_versions(current_text)
    _upstream_name, upstream_code = parse_versions(upstream_text)
    new_name, new_code = compute_next_version(
        current_name, current_code, args.upstream_version, upstream_code
    )
    lines = (
        f"new_version_name={new_name}\n"
        f"new_version_code={new_code}\n"
    )
    output_path = Path(args.github_output)
    output_path.parent.mkdir(parents=True, exist_ok=True)
    with output_path.open("a", encoding="utf-8") as handle:
        handle.write(lines)
    sys.stdout.write(lines)
    return 0


def _command_resolve_conflicts(args: argparse.Namespace) -> int:
    """Execute ``resolve-conflicts`` and print resolved paths."""
    resolved = resolve_conflicts(args.repo, args.upstream_tag, args.upstream_version)
    for path in resolved:
        print(path)
    return 0


def _command_prepare_release(args: argparse.Namespace) -> int:
    """Execute ``prepare-release`` and print changed paths."""
    changed = prepare_release(
        repo=args.repo,
        new_version=args.new_version,
        new_code=args.new_code,
        upstream_version=args.upstream_version,
        upstream_tag=args.upstream_tag,
        upstream_sha=args.upstream_sha,
        upstream_url=args.upstream_url,
        date=args.date,
    )
    for path in changed:
        print(path)
    return 0


def main(argv: list[str] | None = None) -> int:
    """CLI entry point.

    Args:
        argv: Argument list; defaults to ``sys.argv[1:]``.

    Returns:
        Process exit code.  Expected failures print ``error: ...`` to stderr
        and return 1.
    """
    parser = _build_parser()
    args = parser.parse_args(argv)
    handlers = {
        "latest-release": _command_latest_release,
        "next-version": _command_next_version,
        "resolve-conflicts": _command_resolve_conflicts,
        "prepare-release": _command_prepare_release,
    }
    try:
        return handlers[args.command](args)
    except (SyncError, OSError, json.JSONDecodeError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
