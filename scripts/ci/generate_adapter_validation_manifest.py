#!/usr/bin/env python3
"""Generate revision-bound Gallery adapter evidence from executed JUnit XML."""
import argparse
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ENUM_RE = re.compile(
    r'^\\s*([A-Z][A-Z0-9_]*)\\("([^"]+)",\\s*"([^"]+)"\\),?\\s*$'
)


def read_cases(source: Path):
    text = source.read_text(encoding="utf-8")
    block = re.search(r"enum class GalleryAdapterTestCase\\([\\s\\S]*?\\n\\}", text)
    if not block:
        raise ValueError("GalleryAdapterTestCase enum was not found.")
    cases = []
    for line in block.group(0).splitlines():
        match = ENUM_RE.match(line)
        if match:
            cases.append({
                "id": match.group(1),
                "class": match.group(2),
                "method": match.group(3),
            })
    if not cases:
        raise ValueError("No adapter test cases were parsed from the Kotlin registry.")
    ids = [case["id"] for case in cases]
    if len(ids) != len(set(ids)):
        raise ValueError("Adapter test case identifiers are duplicated.")
    return cases


def executed_testcases(results_dir: Path):
    found = {}
    xml_files = sorted(results_dir.glob("*.xml"))
    if not xml_files:
        raise ValueError(f"No JUnit XML files found in {results_dir}.")
    for path in xml_files:
        try:
            root = ET.parse(path).getroot()
        except (ET.ParseError, OSError) as exc:
            raise ValueError(f"Could not parse JUnit XML {path}: {exc}") from exc
        for node in root.iter():
            if node.tag.rsplit("}", 1)[-1].lower() != "testcase":
                continue
            classname = node.attrib.get("classname", "").split(".")[-1]
            method = node.attrib.get("name", "")
            if not classname or not method:
                continue
            key = (classname, method)
            skipped = any(child.tag.rsplit("}", 1)[-1].lower() == "skipped" for child in node)
            failed = any(child.tag.rsplit("}", 1)[-1].lower() in ("failure", "error") for child in node)
            status = "skipped" if skipped else "failed" if failed else "passed"
            found.setdefault(key, []).append({"status": status, "xml": path.name})
    return found


def build_manifest(project_root: Path, results_dir: Path, commit: str, run_id: str):
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        raise ValueError("Commit SHA must be a full 40-character lowercase Git SHA.")
    if not run_id:
        raise ValueError("GitHub Actions run ID is required.")
    source = project_root / "src/main/java/com/google/ai/edge/gallery/data/cloud/CloudCapabilityDiscovery.kt"
    cases = read_cases(source)
    executions = executed_testcases(results_dir)
    records = []
    errors = []
    for case in cases:
        key = (case["class"], case["method"])
        matches = executions.get(key, [])
        if len(matches) != 1:
            status = "missing" if not matches else "ambiguous"
            errors.append(f"{case['id']}: expected exactly one execution, found {len(matches)}.")
            records.append({**case, "status": status, "resultFile": None})
        else:
            result = matches[0]
            records.append({**case, "status": result["status"], "resultFile": result["xml"]})
            if result["status"] != "passed":
                errors.append(f"{case['id']}: test outcome was {result['status']}.")
    manifest = {
        "schemaVersion": 1,
        "repository": "bv9522/gallery",
        "commitSha": commit,
        "workflowRunId": str(run_id),
        "gradleTask": ":app:testShizukuDebugUnitTest",
        "sourceOfRequirements": "CloudCapabilityDiscovery.kt:GalleryAdapterTestCase",
        "overallStatus": "passed" if not errors else "failed",
        "requiredTestCount": len(records),
        "passedTestCount": sum(item["status"] == "passed" for item in records),
        "tests": records,
        "errors": errors,
    }
    return manifest


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--project-root", required=True, type=Path)
    parser.add_argument("--results-dir", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--commit", required=True)
    parser.add_argument("--run-id", required=True)
    args = parser.parse_args()
    try:
        manifest = build_manifest(args.project_root, args.results_dir, args.commit, args.run_id)
    except (OSError, ValueError) as exc:
        print(f"Adapter validation evidence generation failed: {exc}", file=sys.stderr)
        return 2
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(manifest, indent=2) + "\\n", encoding="utf-8")
    print(f"Adapter validation: {manifest['overallStatus']} ({manifest['passedTestCount']}/{manifest['requiredTestCount']})")
    if manifest["overallStatus"] != "passed":
        for error in manifest["errors"]:
            print(f"::error::{error}")
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
