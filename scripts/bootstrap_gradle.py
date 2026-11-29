"""Optional verified Gradle bootstrap when the Java downloader cannot use the host network."""

import hashlib
from pathlib import Path
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[1]
EXPECTED = "20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78"
folder = ROOT / ".runtime/gradle"
folder.mkdir(parents=True, exist_ok=True)
archive = folder / "gradle-8.13-bin.zip"
if not archive.exists():
    temporary = archive.with_suffix(".part")
    with (
        urllib.request.urlopen(
            "https://downloads.gradle.org/distributions/gradle-8.13-bin.zip", timeout=60
        ) as response,
        temporary.open("wb") as output,
    ):
        size = 0
        while chunk := response.read(1024 * 1024):
            size += len(chunk)
            if size > 200_000_000:
                raise ValueError("Gradle archive exceeds bound")
            output.write(chunk)
            if size % (16 * 1024 * 1024) == 0:
                print(size, flush=True)
    temporary.replace(archive)
with archive.open("rb") as source:
    if hashlib.file_digest(source, "sha256").hexdigest() != EXPECTED:
        raise ValueError("Official Gradle distribution checksum mismatch")
with zipfile.ZipFile(archive) as source:
    if sum(member.file_size for member in source.infolist()) > 500_000_000:
        raise ValueError("Gradle extraction exceeds bound")
    for name in source.namelist():
        if not (folder / name).resolve().is_relative_to(folder.resolve()):
            raise ValueError("Unsafe Gradle archive member")
    source.extractall(folder)
print(folder / "gradle-8.13/bin/gradle.bat", flush=True)
