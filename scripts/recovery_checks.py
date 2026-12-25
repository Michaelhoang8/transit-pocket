"""Exercise deliberate Android process death, then verify in a fresh process."""

import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import subprocess
import uuid

ROOT = Path(__file__).resolve().parents[1]
PHASES = ("imported", "installed", "pointer-written", "renamed")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    args = parser.parse_args()
    prefix = [args.adb, "-s", args.serial]
    folder = ROOT / ".runtime/validation"
    folder.mkdir(parents=True, exist_ok=True)
    records = []
    nonce = uuid.uuid4().hex
    for phase in PHASES:
        modes = {}
        for mode in ("crash", "verify"):
            command = [
                *prefix,
                "shell",
                "am",
                "instrument",
                "-w",
                "-r",
                "-e",
                "class",
                "ca.transitpocket.CrashRecoveryTest",
                "-e",
                "recoveryMode",
                mode,
                "-e",
                "checkpoint",
                phase,
                "-e",
                "recoveryNonce",
                nonce,
                "ca.transitpocket.test/androidx.test.runner.AndroidJUnitRunner",
            ]
            result = subprocess.run(command, capture_output=True, text=True, timeout=180)
            output = result.stdout + result.stderr
            (folder / f"recovery-{phase}-{mode}.log").write_text(
                output, encoding="utf-8", newline="\n"
            )
            if mode == "crash":
                passed = "Process crashed" in output and "OK (1 test)" not in output
            else:
                passed = result.returncode == 0 and "OK (1 test)" in output
            modes[mode] = {"expected_outcome_observed": passed, "returncode": result.returncode}
            if not passed:
                raise RuntimeError(f"Unexpected {phase}/{mode} result; inspect retained log")
        target = folder / f"recovery-{phase}.json"
        subprocess.run(
            [
                *prefix,
                "pull",
                f"/sdcard/Android/data/ca.transitpocket/files/recovery-{phase}.json",
                str(target),
            ],
            check=True,
            timeout=30,
        )
        record = json.loads(target.read_bytes())
        if (
            record.get("passed") is not True
            or record.get("checkpoint") != phase
            or record.get("run_nonce") != nonce
        ):
            raise ValueError("Fresh-process verification did not confirm its checkpoint")
        records.append({**record, "process_outcomes": modes})
    (folder / "process-recovery.json").write_text(
        json.dumps(
            {
                "verified_at_utc": datetime.now(timezone.utc).isoformat(),
                "serial": args.serial,
                "run_nonce": nonce,
                "passed": True,
                "scope": "Four controlled instrumentation-process kills and four fresh-process verifications. No physical power-loss or filesystem durability claim.",
                "checkpoints": records,
            },
            indent=2,
        )
        + "\n",
        encoding="utf-8",
        newline="\n",
    )
    print("Four process-death boundaries verified in fresh Android processes")


if __name__ == "__main__":
    main()
