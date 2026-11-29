"""Rebuild the independent reference TZif from pinned official IANA source.

Only reference-data regeneration needs Docker. Normal oracle checks read the
committed TZif directly and never depend on the host's installed timezone rules.
"""

import hashlib
import io
import json
from pathlib import Path
import subprocess
import tarfile
import tempfile

ROOT = Path(__file__).resolve().parents[1]


def main():
    folder = ROOT / "data/timezone"
    metadata = json.loads((folder / "source.json").read_bytes())
    archive = (folder / "tzdata2026f.tar.gz").read_bytes()
    if hashlib.sha256(archive).hexdigest() != metadata["archive_sha256"]:
        raise ValueError("Original IANA archive hash differs")
    with tarfile.open(fileobj=io.BytesIO(archive), mode="r:gz") as source:
        for name in ["version", "northamerica", "LICENSE"]:
            member = source.getmember(name)
            if not member.isfile() or member.size > 1_000_000:
                raise ValueError("Unexpected IANA source member")
            if source.extractfile(member).read() != (folder / name).read_bytes():
                raise ValueError(f"Extracted IANA source differs: {name}")
    if (folder / "version").read_text().strip() != "2026f":
        raise ValueError("Unexpected IANA release")
    runtime = (ROOT / ".runtime").resolve()
    runtime.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="timezone-build-", dir=runtime) as name:
        scratch = Path(name).resolve()
        # Bound TemporaryDirectory's eventual recursive cleanup to this workspace.
        if scratch.parent != runtime:
            raise ValueError("Timezone scratch directory escaped the workspace")
        subprocess.run(
            [
                "docker",
                "run",
                "--rm",
                "--pull",
                "never",
                "--network",
                "none",
                "--cpus",
                "1",
                "--memory",
                "256m",
                "--read-only",
                "--mount",
                f"type=bind,source={folder.resolve()},target=/source,readonly",
                "--mount",
                f"type=bind,source={scratch},target=/output",
                metadata["compiler_image"],
                "zic",
                "-b",
                "fat",
                "-d",
                "/output",
                "/source/northamerica",
            ],
            check=True,
            timeout=60,
        )
        data = (scratch / "America/Edmonton").read_bytes()
        digest = hashlib.sha256(data).hexdigest()
        if not data.startswith(b"TZif") or digest != metadata["tzif_sha256"]:
            raise ValueError("Recompiled timezone differs from the verified reference")
        (folder / "America-Edmonton.tzif").write_bytes(data)
    print(json.dumps({"version": "2026f", "bytes": len(data), "sha256": digest}))


if __name__ == "__main__":
    main()
