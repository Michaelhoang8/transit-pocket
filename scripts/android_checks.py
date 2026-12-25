"""Run actual Android instrumentation on an explicitly selected existing device.

Does not create/stop emulators, modify hypervisors or restart the adb server.
"""

import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import subprocess
import uuid
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def capture_failure(prefix, folder, label):
    """Best-effort evidence; every command targets the caller's exact device.

    Diagnostic errors are returned as data and never replace the test failure.
    The hierarchy dump owns one unique remote file and removes only that file.
    """
    token = uuid.uuid4().hex
    safe_label = re.sub(r"[^A-Za-z0-9_.-]", "_", label)[:80]
    stem = f"{safe_label}-failure-{token}"
    remote = f"/sdcard/transit-pocket-failure-{token}.xml"
    evidence = {
        "captured_at_utc": datetime.now(timezone.utc).isoformat(),
        "serial": prefix[2],
        "scope": "Actual selected-device state after failed instrumentation; capture may itself fail.",
    }

    def execute(arguments, timeout):
        result = subprocess.run([*prefix, *arguments], capture_output=True, timeout=timeout)
        if result.returncode != 0:
            detail = result.stderr.decode("utf-8", errors="replace")[-1500:]
            raise RuntimeError(f"adb exited {result.returncode}: {detail}")
        return result.stdout

    def save(kind, suffix, payload):
        destination = folder / f"{stem}.{suffix}"
        destination.write_bytes(payload)
        evidence[kind] = {
            "file": destination.name,
            "bytes": len(payload),
            "sha256": hashlib.sha256(payload).hexdigest(),
        }

    try:
        png = execute(["exec-out", "screencap", "-p"], 15)
        if not png.startswith(b"\x89PNG\r\n\x1a\n") or len(png) > 16_000_000:
            raise ValueError("screencap did not return a PNG within the 16 MB limit")
        save("screenshot", "png", png)
    except Exception as failure:
        evidence["screenshot"] = {"error": f"{type(failure).__name__}: {failure}"}

    try:
        execute(["shell", "uiautomator", "dump", remote], 20)
        hierarchy = execute(["exec-out", "cat", remote], 10)
        if len(hierarchy) > 4_000_000:
            raise ValueError("UI hierarchy exceeds the 4 MB limit")
        if ElementTree.fromstring(hierarchy).tag != "hierarchy":
            raise ValueError("uiautomator did not return a hierarchy document")
        save("hierarchy", "xml", hierarchy)
    except Exception as failure:
        evidence["hierarchy"] = {"error": f"{type(failure).__name__}: {failure}"}
    finally:
        try:
            execute(["shell", "rm", "-f", remote], 5)
        except Exception as failure:
            evidence["cleanup_error"] = f"{type(failure).__name__}: {failure}"
    return evidence


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--install", action="store_true")
    parser.add_argument("--class-name")
    parser.add_argument("--collect", action="store_true")
    parser.add_argument("--capture", action="store_true")
    args = parser.parse_args()
    prefix = [args.adb, "-s", args.serial]
    app = ROOT / "app/build/outputs/apk/debug/app-debug.apk"
    tests = ROOT / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
    if args.install:
        for path in [app, tests]:
            subprocess.run([*prefix, "install", "-r", str(path)], check=True)
    command = [*prefix, "shell", "am", "instrument", "-w", "-r"]
    if args.capture:
        command.extend(["-e", "capture", "true"])
    if args.class_name:
        command.extend(["-e", "class", args.class_name])
    else:
        command.extend(
            [
                "-e",
                "notClass",
                "ca.transitpocket.CrashRecoveryTest,ca.transitpocket.LivePublisherTest",
            ]
        )
    command.append("ca.transitpocket.test/androidx.test.runner.AndroidJUnitRunner")
    execution_error = None
    try:
        result = subprocess.run(command, capture_output=True, text=True, timeout=900)
        output = result.stdout + result.stderr
        returncode = result.returncode
    except subprocess.TimeoutExpired as failure:

        def decoded(value):
            return (
                value.decode("utf-8", errors="replace")
                if isinstance(value, bytes)
                else (value or "")
            )

        execution_error = "Instrumentation exceeded the 900-second timeout"
        output = decoded(failure.stdout) + decoded(failure.stderr) + "\n" + execution_error + "\n"
        returncode = None
    except OSError as failure:
        execution_error = f"Could not execute instrumentation: {type(failure).__name__}: {failure}"
        output = execution_error + "\n"
        returncode = None
    folder = ROOT / ".runtime/validation"
    folder.mkdir(parents=True, exist_ok=True)
    label = args.class_name.rsplit(".", 1)[-1] if args.class_name else "android"
    (folder / f"{label}-instrumentation.log").write_text(output, encoding="utf-8", newline="\n")
    counts = re.findall(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", output)
    completed = re.search(r"OK \((\d+) tests?\)", output)
    passed = (
        returncode == 0
        and completed is not None
        and all(c not in {"-1", "-2", "-3", "-4", "-5"} for c in counts)
    )
    record = {
        "verified_at_utc": datetime.now(timezone.utc).isoformat(),
        "serial": args.serial,
        "passed": passed,
        "tests": int(completed.group(1)) if completed else None,
        "status_codes": counts,
        "instrumentation_returncode": returncode,
        "execution_error": execution_error,
        "app_apk_sha256": sha(app),
        "test_apk_sha256": sha(tests),
        "command": ["adb", "-s", args.serial, *command[3:]],
        "source_sha256": {
            p.relative_to(ROOT).as_posix(): sha(p)
            for directory in ["app/src", "core/src"]
            for p in sorted((ROOT / directory).rglob("*"))
            if p.is_file()
        },
    }
    if not passed:
        try:
            record["failure_evidence"] = capture_failure(prefix, folder, label)
        except Exception as failure:
            # Even unexpected diagnostic setup failures must preserve the primary result.
            record["failure_evidence"] = {"error": f"{type(failure).__name__}: {failure}"}
    (folder / f"{label}-instrumentation.json").write_text(
        json.dumps(record, indent=2) + "\n", encoding="utf-8", newline="\n"
    )
    print(output[-2500:])
    if not passed:
        raise SystemExit("Android instrumentation failed; retained full output")
    if args.collect:
        for name in ["bundled-query-verification.json", "native-import-verification.json"]:
            subprocess.run(
                [
                    *prefix,
                    "pull",
                    "/sdcard/Android/data/ca.transitpocket/files/" + name,
                    str(folder / name),
                ],
                check=True,
            )
        destination = ROOT / ".runtime/android-import.sqlite"
        with destination.open("wb") as output_file:
            subprocess.run(
                [
                    *prefix,
                    "exec-out",
                    "run-as",
                    "ca.transitpocket",
                    "cat",
                    "cache/imported-schedule.sqlite",
                ],
                stdout=output_file,
                check=True,
            )
        with destination.open("rb") as source:
            if source.read(16) != b"SQLite format 3\0":
                raise ValueError("Android database export did not contain a SQLite header")
        expected = json.loads((folder / "native-import-verification.json").read_bytes())[
            "database_sha256"
        ]
        if sha(destination) != expected:
            raise ValueError("Android export hash differs from the actually tested database")
    if args.capture:
        subprocess.run(
            [
                *prefix,
                "pull",
                "/sdcard/Android/data/ca.transitpocket/files/screenshots",
                str(ROOT / ".runtime"),
            ],
            check=True,
        )


if __name__ == "__main__":
    main()
