"""Record a real native workflow, owning only a uniquely identified recorder."""

import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
import uuid

ROOT = Path(__file__).resolve().parents[1]
RECORDER_SECONDS = 180
WORKFLOW_SECONDS = 120


def adb(prefix, parts, timeout=5, check=True):
    result = subprocess.run([*prefix, *parts], capture_output=True, timeout=timeout)
    if check and result.returncode != 0:
        detail = result.stderr.decode("utf-8", errors="replace")[-1500:]
        raise RuntimeError(f"adb exited {result.returncode}: {detail}")
    return result


def remaining(deadline, maximum=2):
    available = deadline - time.monotonic()
    if available <= 0:
        raise TimeoutError("Recorder ownership check exceeded its time budget")
    return min(available, maximum)


def recorder_arguments(remote):
    return ["--bit-rate", "4000000", "--time-limit", str(RECORDER_SECONDS), remote]


def owns_pid(prefix, pid, remote, timeout=2):
    if not pid.isdigit():
        return False
    result = adb(prefix, ["exec-out", "cat", f"/proc/{pid}/cmdline"], timeout, check=False)
    if result.returncode != 0:
        return False
    arguments = result.stdout.rstrip(b"\0").decode("utf-8", errors="replace").split("\0")
    return (
        bool(arguments)
        and arguments[0].rsplit("/", 1)[-1] == "screenrecord"
        and arguments[1:] == recorder_arguments(remote)
    )


def find_owned_pid(prefix, remote, deadline):
    result = adb(prefix, ["shell", "pidof", "screenrecord"], remaining(deadline), check=False)
    candidates = result.stdout.decode("ascii", errors="replace").split()
    for pid in candidates[:32]:
        if owns_pid(prefix, pid, remote, remaining(deadline)):
            return pid
    return None


def stop_owned_recorder(prefix, recorder, pid, remote):
    """Return diagnostic errors; never signal an unverified device PID."""
    errors = []
    if recorder.poll() is None:
        try:
            deadline = time.monotonic() + 6
            if not pid or not owns_pid(prefix, pid, remote, remaining(deadline)):
                pid = find_owned_pid(prefix, remote, deadline)
            # Recheck immediately before signalling: a remembered PID is not ownership.
            if pid and owns_pid(prefix, pid, remote, remaining(deadline)):
                adb(prefix, ["shell", "kill", "-2", pid], timeout=3)
            else:
                errors.append(
                    "Could not verify owned Android recorder; no device PID was signalled"
                )
        except Exception as failure:
            errors.append(f"Recorder stop: {type(failure).__name__}: {failure}")
    try:
        recorder.wait(timeout=12)
    except subprocess.TimeoutExpired:
        errors.append(
            "Owned host adb recorder did not exit after stop; terminating that host process"
        )
        try:
            recorder.terminate()
            recorder.wait(timeout=3)
        except subprocess.TimeoutExpired:
            try:
                recorder.kill()
                recorder.wait(timeout=3)
            except Exception as failure:
                errors.append(f"Host recorder kill: {type(failure).__name__}: {failure}")
        except Exception as failure:
            errors.append(f"Host recorder termination: {type(failure).__name__}: {failure}")
    except Exception as failure:
        errors.append(f"Host recorder wait: {type(failure).__name__}: {failure}")
    if recorder.poll() is not None and recorder.returncode != 0:
        errors.append(f"Owned recorder exited with code {recorder.returncode}")
    return errors


def record_workflow(prefix, remote, adb_binary, serial):
    flags = subprocess.CREATE_NO_WINDOW if sys.platform == "win32" else 0
    pid = None
    failure = None
    cleanup_errors = []
    # A file drains output without a PIPE filling while native tests execute.
    with tempfile.TemporaryFile() as recorder_output:
        recorder = subprocess.Popen(
            [*prefix, "shell", "screenrecord", *recorder_arguments(remote)],
            stdout=recorder_output,
            stderr=subprocess.STDOUT,
            creationflags=flags,
        )
        try:
            deadline = time.monotonic() + 10
            while time.monotonic() < deadline:
                if recorder.poll() is not None:
                    raise RuntimeError("Owned recorder exited before workflow startup")
                pid = find_owned_pid(prefix, remote, deadline)
                if pid:
                    break
                time.sleep(0.1)
            if not pid:
                raise RuntimeError("Could not identify the uniquely owned Android recorder")
            try:
                subprocess.run(
                    [
                        sys.executable,
                        str(ROOT / "scripts/android_checks.py"),
                        "--adb",
                        adb_binary,
                        "--serial",
                        serial,
                        "--capture",
                        "--class-name",
                        "ca.transitpocket.UiInstrumentedTest#searchSaveTripAndRecreationUseActualSchedule",
                    ],
                    check=True,
                    cwd=ROOT,
                    timeout=WORKFLOW_SECONDS,
                )
            except (subprocess.TimeoutExpired, KeyboardInterrupt):
                # Killing the Python wrapper alone does not stop its device-side instrumentation.
                # Only this repository's target app is stopped; no adb-server or emulator action.
                try:
                    adb(prefix, ["shell", "am", "force-stop", "ca.transitpocket"], timeout=5)
                except Exception as stop_failure:
                    cleanup_errors.append(f"Interrupted test cleanup: {stop_failure}")
                raise
            if recorder.poll() is not None:
                raise RuntimeError(
                    "Recorder exited before workflow completion; refusing a partial recording"
                )
        except BaseException:
            failure = sys.exc_info()
        finally:
            try:
                cleanup_errors.extend(stop_owned_recorder(prefix, recorder, pid, remote))
            except Exception as stop_failure:
                cleanup_errors.append(f"Unexpected recorder cleanup error: {stop_failure}")
        recorder_output.seek(0)
        diagnostics = recorder_output.read().decode("utf-8", errors="replace")[-3000:]
    if cleanup_errors:
        print("Recorder cleanup diagnostics: " + "; ".join(cleanup_errors), file=sys.stderr)
    if failure:
        if diagnostics:
            print(diagnostics, file=sys.stderr)
        raise failure[1].with_traceback(failure[2])
    if cleanup_errors:
        raise RuntimeError("Recording cleanup failed: " + "; ".join(cleanup_errors))
    return {"android_pid": pid, "recorder_output": diagnostics}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--ffprobe", default="ffprobe", help="ffprobe executable name or full path")
    args = parser.parse_args()
    ffprobe = shutil.which(args.ffprobe)
    if ffprobe is None:
        raise RuntimeError(
            "ffprobe is required before recording; install FFmpeg or pass --ffprobe PATH"
        )
    prefix = [args.adb, "-s", args.serial]
    existing = adb(prefix, ["shell", "pidof", "screenrecord"], check=False)
    if existing.stdout.strip():
        raise RuntimeError("Another recorder is already active on the selected device")
    token = uuid.uuid4().hex
    remote = f"/sdcard/transit-pocket-walkthrough-{token}.mp4"
    folder = ROOT / "docs/recordings"
    folder.mkdir(parents=True, exist_ok=True)
    staging = ROOT / ".runtime/recordings"
    staging.mkdir(parents=True, exist_ok=True)
    temporary = staging / f"{token}.mp4"
    primary = None
    try:
        adb(prefix, ["shell", "am", "start", "-n", "ca.transitpocket/.MainActivity"], timeout=15)
        ownership = record_workflow(prefix, remote, args.adb, args.serial)
        adb(prefix, ["pull", remote, str(temporary)], timeout=30)
        probe = subprocess.run(
            [
                ffprobe,
                "-v",
                "error",
                "-show_entries",
                "format=duration:stream=codec_name,codec_type,width,height",
                "-of",
                "json",
                str(temporary),
            ],
            capture_output=True,
            text=True,
            check=True,
            timeout=30,
        )
        metadata = json.loads(probe.stdout)
        duration = float(metadata["format"]["duration"])
        if not 2 <= duration <= RECORDER_SECONDS + 2:
            raise ValueError("Recording duration is outside the expected bounds")
        if not any(
            stream.get("codec_type") == "video"
            and stream.get("width", 0) > 0
            and stream.get("height", 0) > 0
            for stream in metadata.get("streams", [])
        ):
            raise ValueError("Recording has no valid video stream")
        with temporary.open("rb") as source:
            digest = hashlib.file_digest(source, "sha256").hexdigest()
        destination = folder / "native-walkthrough.mp4"
        temporary.replace(destination)
        validation = ROOT / ".runtime/validation"
        validation.mkdir(parents=True, exist_ok=True)
        (validation / "recording.json").write_text(
            json.dumps(
                {
                    "captured_at_utc": datetime.now(timezone.utc).isoformat(),
                    "serial": args.serial,
                    "file": destination.relative_to(ROOT).as_posix(),
                    "sha256": digest,
                    "run_id": token,
                    "owned_android_pid": ownership["android_pid"],
                    "recorder_time_limit_seconds": RECORDER_SECONDS,
                    "workflow_timeout_seconds": WORKFLOW_SECONDS,
                    "media": metadata,
                    "scope": "Unedited native Android screenrecord of an automated Compose workflow; no HTML mockup or synthesized frames.",
                },
                indent=2,
            )
            + "\n",
            encoding="utf-8",
            newline="\n",
        )
        print(json.dumps(metadata))
    except BaseException:
        primary = sys.exc_info()
    finally:
        errors = []
        try:
            temporary.unlink(missing_ok=True)
        except Exception as failure:
            errors.append(f"Temporary recording cleanup: {failure}")
        try:
            adb(prefix, ["shell", "rm", "-f", remote], timeout=5)
        except Exception as failure:
            errors.append(f"Owned remote recording cleanup: {failure}")
        if errors:
            print("; ".join(errors), file=sys.stderr)
    if primary:
        raise primary[1].with_traceback(primary[2])


if __name__ == "__main__":
    main()
