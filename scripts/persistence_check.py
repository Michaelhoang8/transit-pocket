"""Verify choices seeded by the native UI test survive an actual force-stop."""

import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import subprocess
import time
import xml.etree.ElementTree as ET
import uuid

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    args = parser.parse_args()
    prefix = [args.adb, "-s", args.serial]
    folder = ROOT / "docs/validation"

    def adb(*parts, check=True):
        return subprocess.run(
            [*prefix, *parts], check=check, capture_output=True, text=True, timeout=20
        )

    def launch():
        adb("shell", "am", "start", "-W", "-n", "ca.transitpocket/.MainActivity")
        for _ in range(20):
            pid = adb("shell", "pidof", "ca.transitpocket", check=False).stdout.strip()
            if pid.isdigit():
                return pid
            time.sleep(0.1)
        raise ValueError("App did not start")

    old_pid = launch()
    adb("shell", "am", "force-stop", "ca.transitpocket")
    if adb("shell", "pidof", "ca.transitpocket", check=False).stdout.strip():
        raise ValueError("Old application process is still running")
    new_pid = launch()
    if old_pid == new_pid:
        raise ValueError("Expected an actual new application process")
    target = folder / "restored-hierarchy.xml"
    found = False
    attempts = []
    for _ in range(8):
        remote = f"/sdcard/transit-restored-{uuid.uuid4().hex}.xml"
        try:
            adb("shell", "uiautomator", "dump", remote)
            adb("pull", remote, str(target))
            tree = ET.parse(target)
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired, ET.ParseError) as error:
            attempts.append(str(error))
            time.sleep(0.4)
            continue
        finally:
            adb("shell", "rm", "-f", remote, check=False)
        texts = {node.get("text", "") for node in tree.iter("node")}
        descriptions = {node.get("content-desc", "") for node in tree.iter("node")}
        if (
            "HISTORICAL PREVIEW" in texts
            and "Unsave stop" in descriptions
            and "Stop 6822 \u00b7 ID 6822" in texts
        ):
            found = True
            break
        time.sleep(0.4)
    if not found:
        raise ValueError("Fresh process did not show the saved stop and explicit preview")
    with (ROOT / "docs/screenshots/restored-board.png").open("wb") as output:
        subprocess.run(
            [*prefix, "exec-out", "screencap", "-p"], stdout=output, check=True, timeout=20
        )
    (folder / "user-process-restart.json").write_text(
        json.dumps(
            {
                "verified_at_utc": datetime.now(timezone.utc).isoformat(),
                "serial": args.serial,
                "passed": True,
                "old_pid": old_pid,
                "new_pid": new_pid,
                "transient_hierarchy_attempts": attempts,
                "assertions": [
                    "Old process absent after force-stop",
                    "New process has different PID",
                    "Stop 6822 selected",
                    "Favorite remains saved",
                    "Historical preview remains explicit",
                ],
                "scope": "Real Android application force-stop and relaunch after the UI workflow; no device reboot or power-loss claim.",
            },
            indent=2,
        )
        + "\n",
        encoding="utf-8",
        newline="\n",
    )
    print(f"Saved choices restored in new Android process {new_pid}")


if __name__ == "__main__":
    main()
