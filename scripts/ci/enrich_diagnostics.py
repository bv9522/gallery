#!/usr/bin/env python3
"""Enrich CI diagnostics with original test XML, source excerpts, and an inventory."""
from __future__ import annotations
import re
import shutil
import sys
from pathlib import Path
import xml.etree.ElementTree as ET

repo = Path(sys.argv[1]).resolve()
diag = Path(sys.argv[2]).resolve()
diag.mkdir(parents=True, exist_ok=True)

# Preserve original test result XML in a predictable folder.
xml_dir = diag / "test-results"
xml_dir.mkdir(exist_ok=True)
for candidate in repo.rglob("*.xml"):
    if diag in candidate.parents or any(part in {".git", "node_modules", ".venv"} for part in candidate.parts):
        continue
    rel = candidate.relative_to(repo)
    if not (
        "test-results" in rel.parts
        or "TestResults" in rel.parts
        or "pester-results" in candidate.name.lower()
        or "test" in candidate.name.lower()
        or "result" in candidate.name.lower()
    ):
        continue
    target = xml_dir / rel
    target.parent.mkdir(parents=True, exist_ok=True)
    try:
        if not target.exists():
            shutil.copy2(candidate, target)
    except OSError:
        pass

# Extract source file/line references from logs and structured XML.
ref_re = re.compile(
    r"(?P<path>(?:[A-Za-z]:)?(?:[A-Za-z0-9_. @()+-]+[/\\])+[A-Za-z0-9_. @()+-]+\.(?:kt|java|cs|ps1|psm1)):(?P<line>\d+)",
    re.I,
)
refs: set[tuple[str, int]] = set()
for path in diag.rglob("*"):
    if not path.is_file() or path.suffix.lower() not in {".log", ".txt", ".xml"}:
        continue
    try:
        content = path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        continue
    for match in ref_re.finditer(content):
        raw = match.group("path").replace("\\", "/")
        # Ignore absolute runner paths; only resolve repository-relative references.
        raw = re.sub(r"^[A-Za-z]:/", "", raw)
        raw = raw.lstrip("/")
        line = int(match.group("line"))
        candidate = (repo / raw).resolve()
        try:
            candidate.relative_to(repo)
        except ValueError:
            continue
        if candidate.is_file() and 1 <= line <= 10_000_000:
            refs.add((raw, line))

source_root = diag / "source-context"
source_root.mkdir(exist_ok=True)
index = [
    "SOURCE CONTEXT",
    "=" * 38,
    "Extracted from repository files around source locations referenced by test XML/logs.",
    "Context window: up to 12 lines before and after each referenced line.",
    "",
]
for raw, line in sorted(refs):
    source = (repo / raw).resolve()
    try:
        lines = source.read_text(encoding="utf-8", errors="replace").splitlines()
    except OSError:
        continue
    start = max(1, line - 12)
    end = min(len(lines), line + 12)
    destination = source_root / raw
    destination.parent.mkdir(parents=True, exist_ok=True)
    excerpt = [
        f"# Source: {raw}",
        f"# Referenced line: {line}; excerpt: {start}-{end}",
        "",
    ]
    for number in range(start, end + 1):
        excerpt.append(f"{number:6}: {lines[number - 1]}")
    destination.write_text("\n".join(excerpt) + "\n", encoding="utf-8")
    index.append(f"{raw}:{line} -> {destination.relative_to(diag)}")
if not refs:
    index.append("No repository-relative source locations could be resolved from the available logs/XML.")
(source_root / "INDEX.txt").write_text("\n".join(index) + "\n", encoding="utf-8")

# Manifest is generated last so it describes the complete package contents.
manifest = [
    "CI DIAGNOSTICS MANIFEST",
    "=" * 38,
    f"Repository: {repo.name}",
    "All paths below are relative to the ci-diagnostics directory.",
    "",
]
for path in sorted(diag.rglob("*")):
    if path.is_file() and path.name != "artifact-manifest.txt":
        manifest.append(f"{path.relative_to(diag)} ({path.stat().st_size:,} bytes)")
(diag / "artifact-manifest.txt").write_text("\n".join(manifest) + "\n", encoding="utf-8")
