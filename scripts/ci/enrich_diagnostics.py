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

# Accept both full paths and stack-frame basenames such as FooTest.kt:123.
ref_re = re.compile(
    r"(?P<path>(?:[A-Za-z]:)?(?:[A-Za-z0-9_. @()+-]+[/\\])*[A-Za-z0-9_. @()+-]+\.(?:kt|java|cs|ps1|psm1)):(?P<line>\d+)",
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
        parts = [p for p in raw.split("/") if p and not re.fullmatch(r"[A-Za-z]:", p)]
        candidates = []
        for offset in range(len(parts)):
            candidate = (repo / Path(*parts[offset:])).resolve()
            try:
                candidate.relative_to(repo)
            except ValueError:
                continue
            if candidate.is_file():
                candidates.append(candidate)
                break
        if not candidates and parts:
            basename = parts[-1]
            try:
                candidates = [p for p in repo.rglob(basename)
                              if p.is_file() and not any(x in {".git", "build", "bin", "obj", "node_modules"} for x in p.parts)]
            except OSError:
                candidates = []
        if len(candidates) == 1 and 1 <= line <= 10_000_000:
            refs.add((candidates[0].relative_to(repo).as_posix(), line))

source_root = diag / "source-context"
source_root.mkdir(exist_ok=True)
index = ["SOURCE CONTEXT", "=" * 38,
         "Repository excerpts around source locations referenced by test XML/logs.",
         "Context window: up to 12 lines before and after each referenced line.", ""]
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
\n
# JUnit XML is the authoritative source for test totals. Console progress counters can
# include skipped-test events differently across Android Test Orchestrator/UTP versions.
import xml.etree.ElementTree as ET

test_totals = {
    "unit": {"tests": 0, "failures": 0, "errors": 0, "skipped": 0, "reports": 0},
    "instrumentation": {"tests": 0, "failures": 0, "errors": 0, "skipped": 0, "reports": 0},
}
instrumentation_console = []
for path in sorted(xml_dir.rglob("*.xml")):
    try:
        root = ET.parse(path).getroot()
    except (ET.ParseError, OSError):
        continue
    relative = path.relative_to(xml_dir).as_posix().lower()
    kind = "instrumentation" if any(token in relative for token in
                                    ("androidtest", "connected", "androidtests")) else "unit"
    cases = [node for node in root.iter()
             if node.tag.rsplit("}", 1)[-1].lower() in ("testcase", "test-case")]
    if not cases:
        continue
    totals = test_totals[kind]
    totals["reports"] += 1
    for case in cases:
        totals["tests"] += 1
        child_tags = {child.tag.rsplit("}", 1)[-1].lower() for child in case}
        if "failure" in child_tags:
            totals["failures"] += 1
        if "error" in child_tags:
            totals["errors"] += 1
        if "skipped" in child_tags:
            totals["skipped"] += 1

for log_path in sorted(diag.rglob("*")):
    if not log_path.is_file() or log_path.suffix.lower() not in {".log", ".txt"}:
        continue
    try:
        log_text = log_path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        continue
    if "instrumentation" not in log_path.name.lower() and "test" not in log_path.name.lower():
        continue
    for line in log_text.splitlines():
        if re.search(r"\\b(?:Starting|Finished)\\s+\\d+\\s+tests?\\s+on\\b", line, re.I):
            instrumentation_console.append((log_path.relative_to(diag).as_posix(), line.strip()))

count_lines = [
    "AUTHORITATIVE TEST COUNTS (JUnit XML)",
    "=" * 38,
    "Counts are calculated from individual testcase nodes; console progress counters are diagnostic only.",
    "",
]
for kind in ("unit", "instrumentation"):
    totals = test_totals[kind]
    count_lines.append(
        f"{kind.title()}: {totals['tests']} tests across {totals['reports']} reports; "
        f"{totals['failures']} failures, {totals['errors']} errors, {totals['skipped']} skipped."
    )
if instrumentation_console:
    count_lines.extend(["", "Instrumentation console progress (for comparison only):"])
    count_lines.extend(f"{name}: {line}" for name, line in instrumentation_console)
    expected = test_totals["instrumentation"]["tests"]
    mismatches = []
    for _, line in instrumentation_console:
        match = re.search(r"\\b(Finished|Starting)\\s+(\\d+)\\s+tests?\\s+on\\b", line, re.I)
        if match and int(match.group(2)) != expected:
            mismatches.append((match.group(1), int(match.group(2))))
    if mismatches:
        count_lines.extend([
            "",
            f"WARNING: console progress differs from the authoritative instrumentation XML total ({expected}).",
            "Use the XML testcase total above; the console counter is not used as the test count.",
        ])
else:
    count_lines.extend(["", "No instrumentation console progress lines were found; XML totals remain authoritative."])
(diag / "test-counts.txt").write_text("\\n".join(count_lines) + "\\n", encoding="utf-8")

manifest = ["CI DIAGNOSTICS MANIFEST", "=" * 38,
            f"Repository: {repo.name}",
            "All paths below are relative to the ci-diagnostics directory.", ""]
for path in sorted(diag.rglob("*")):
    if path.is_file() and path.name != "artifact-manifest.txt":
        manifest.append(f"{path.relative_to(diag)} ({path.stat().st_size:,} bytes)")
(diag / "artifact-manifest.txt").write_text("\n".join(manifest) + "\n", encoding="utf-8")
