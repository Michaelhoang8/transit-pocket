"""Verify the committed publisher archive or recover the same pinned download."""

import hashlib
import json
from pathlib import Path
import urllib.request

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def main():
    manifest = json.loads((ROOT / "data/source-manifest.json").read_bytes())
    target = ROOT / "data/CT_GTFS.zip"
    if target.exists():
        if target.stat().st_size != manifest["bytes"] or sha(target) != manifest["sha256"]:
            raise ValueError("Committed publisher ZIP differs from the source manifest")
        print("Committed publisher ZIP verified; no network request required.")
        return
    candidate = ROOT / ".runtime/source-candidate.zip"
    candidate.parent.mkdir(parents=True, exist_ok=True)
    request = urllib.request.Request(
        manifest["download_url"],
        headers={"User-Agent": "TransitPocketPortfolio/1.0 (https://github.com/Michaelhoang8)"},
    )
    with urllib.request.urlopen(request, timeout=60) as source, candidate.open("wb") as output:
        size = 0
        while block := source.read(1024 * 1024):
            size += len(block)
            if size > 50_000_000:
                raise ValueError("Publisher download exceeds supported bound")
            output.write(block)
    if size != manifest["bytes"] or sha(candidate) != manifest["sha256"]:
        raise ValueError(
            "Publisher now serves a different archive. The historical repository source was not replaced; retrieve the committed ZIP for exact reproduction."
        )
    target.write_bytes(candidate.read_bytes())
    print("Pinned publisher ZIP recovered and verified.")


if __name__ == "__main__":
    main()
