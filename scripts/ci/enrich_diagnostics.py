#!/usr/bin/env python3
"""Enrich CI diagnostics with original test XML, source excerpts, and an inventory."""
from __future__ import annotations
import re
import shutil
import sys
from pathlib import Path

repo = Path(sys.argv[1]).resolve()
diag = Path(sys.argv[2]).resolve()
diag.mkdir(parents=True, exist_ok=True)

# Preserve original test result XML, including Gradle's reports under build/test-results.
xml_dir = diag / "test-results"
xml_dir.mkdir(exist_ok=True)
for candidate in repo.rglob("*.xml"):
    if diag in candidate.parents or any(part in {".git", "node_modules", ".venv", ".gradle"} for part in candidate.parts):
        continue
    rel = candidate.relative_to(repo)
    if not ("test-results" in rel.parts or "TestResults" in rel.parts or
            "test" in candidate.name.lower() or "result" in candidate.name.lower()):
        continue
    target = xml_dir / rel
    target.parent.mkdir(parents=True, exist_ok=True)
    try:
        if not target.exists():
            shutil.copy2(candidate, target)
    except OSError:
        pass

ref_re = re.compile(
    r"(?P<path>(?:[A-Za-z]:)?(?:[A-Za-z0-9_. @()+-]+[/\\])*[A-Za-z0-9_. @()+-]+\.(?:kt|java|cs|ps1|psm1)):(?:line\s*)?(?P<line>\d+)",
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
        line = int(match.group("line"))
        # Resolve absolute runner paths by testing each trailing path suffix against checkout.
        parts = [p for p in raw.split("/") if p and not re.fullmatch(r"[A-Za-z]:", p)]
        resolved = None
        for offset in range(len(parts)):
            candidate = (repo / Path(*parts[offset:])).resolve()
            try:
                candidate.relative_to(repo)
            except ValueError:
                continue
            if candidate.is_file():
                resolved = candidate
                break
        if resolved is None and len(parts) == 1:
            matches = [p for p in repo.rglob(parts[0]) if p.is_file() and
                       not any(part in {".git", ".gradle", "build", "node_modules"} for part in p.parts)]
            if len(matches) == 1:
                resolved = matches[0].resolve()
        if resolved is not None and 1 <= line <= 10_000_000:
            refs.add((resolved.relative_to(repo).as_posix(), line))

source_root = diag / "source-context"
source_root.mkdir(exist_ok=True)
index = [
    "SOURCE CONTEXT", "=" * 38,
    "Repository excerpts around source locations referenced by test XML/logs.",
    "Context window: up to 12 lines before and after each referenced line.", "",
]
for raw, line in sorted(refs):
    source = (repo / raw).resolve()
    try:
        lines = source.read_text(encoding="utf-8", errors="replace").splitlines()
    except OSError:
        continue
    start, end = max(1, line - 12), min(len(lines), line + 12)
    destination = source_root / raw
    destination.parent.mkdir(parents=True, exist_ok=True)
    excerpt = [f"# Source: {raw}", f"# Referenced line: {line}; excerpt: {start}-{end}", ""]
    excerpt.extend(f"{number:6}: {lines[number - 1]}" for number in range(start, end + 1))
    destination.write_text("\n".join(excerpt) + "\n", encoding="utf-8")
    index.append(f"{raw}:{line} -> {destination.relative_to(diag)}")
if not refs:
    index.append("No repository-relative source locations could be resolved from available logs/XML.")
(source_root / "INDEX.txt").write_text("\n".join(index) + "\n", encoding="utf-8")

manifest = ["CI DIAGNOSTICS MANIFEST", "=" * 38,
            f"Repository: {repo.name}",
            "All paths below are relative to the ci-diagnostics directory.", ""]
for path in sorted(diag.rglob("*")):
    if path.is_file() and path.name != "artifact-manifest.txt":
        manifest.append(f"{path.relative_to(diag)} ({path.stat().st_size:,} bytes)")
(diag / "artifact-manifest.txt").write_text("\n".join(manifest) + "\n", encoding="utf-8")
