"""Bind retained verification and media to the exact checked-in source bytes."""

from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def main():
    folder = ROOT / "docs/validation"
    native = json.loads((folder / "android-instrumentation.json").read_bytes())
    if not native["passed"] or native["tests"] != 19:
        raise ValueError("Expected the complete 19-test actual Android suite")
    for name, expected in native["source_sha256"].items():
        if sha(ROOT / name) != expected:
            raise ValueError(f"Native evidence is stale for {name}")
    for key, path in [
        ("app_apk_sha256", "app/build/outputs/apk/debug/app-debug.apk"),
        ("test_apk_sha256", "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"),
    ]:
        if sha(ROOT / path) != native[key]:
            raise ValueError(f"Native evidence is stale for {path}")
    for report in [
        "bundled-query-verification",
        "native-import-verification",
        "android-projection-verification",
        "process-recovery",
        "user-process-restart",
    ]:
        if json.loads((folder / f"{report}.json").read_bytes())["passed"] is not True:
            raise ValueError(f"Failed evidence: {report}")
    recording = json.loads((folder / "recording.json").read_bytes())
    if sha(ROOT / recording["file"]) != recording["sha256"]:
        raise ValueError("Recording bytes differ from executed capture metadata")
    if "OK (1 test)" not in (folder / "live-publisher-instrumentation.log").read_text(
        encoding="utf-8"
    ):
        raise ValueError("No successful explicit publisher execution")
    suites = [
        ET.parse(path).getroot()
        for path in (ROOT / "core/build/test-results/test").glob("TEST-*.xml")
    ]
    if not suites or any(
        int(s.get("failures", 0)) + int(s.get("errors", 0)) + int(s.get("skipped", 0))
        for s in suites
    ):
        raise ValueError("Core JVM suite did not complete cleanly")
    count = sum(int(s.get("tests", 0)) for s in suites)
    target = folder / "evidence-manifest.json"
    paths = []
    for name in ["app/src", "core/src", "scripts", "tests", "docs", "data", ".github", "gradle"]:
        paths.extend(
            p
            for p in (ROOT / name).rglob("*")
            if p.is_file() and "__pycache__" not in p.parts and p != target
        )
    paths.extend(p for p in ROOT.iterdir() if p.is_file() and p.name not in {"local.properties"})
    paths.extend(ROOT / module / "build.gradle.kts" for module in ["app", "core"])
    artifacts = {
        p.relative_to(ROOT).as_posix(): {"bytes": p.stat().st_size, "sha256": sha(p)}
        for p in sorted(set(paths))
    }
    if any(v["bytes"] > 50_000_000 for v in artifacts.values()):
        raise ValueError("Unexpected public artifact larger than 50 MB")
    result = {
        "recorded_at_utc": datetime.now(timezone.utc).isoformat(),
        "android_tests": native["tests"],
        "core_jvm_tests": count,
        "app_apk_sha256": native["app_apk_sha256"],
        "test_apk_sha256": native["test_apk_sha256"],
        "scope": "Hashes bind retained evidence and current sources; APKs, SDK, emulator and expanded databases are ignored local build products.",
        "files": artifacts,
    }
    target.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(f"Bound {len(artifacts)} files; {native['tests']} Android and {count} JVM tests")


if __name__ == "__main__":
    main()
