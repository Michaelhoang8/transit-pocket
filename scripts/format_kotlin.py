"""Pinned ktfmt wrapper; downloads only the verified Maven Central formatter."""

import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
URL = (
    "https://repo.maven.apache.org/maven2/com/facebook/ktfmt/0.58/ktfmt-0.58-with-dependencies.jar"
)
SHA = "0369a4351367b0de2374b0f1c3962ef7d5d222a4bc58d7197d06948d46e4bea5"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    jar = ROOT / ".runtime/tools/ktfmt-0.58.jar"
    jar.parent.mkdir(parents=True, exist_ok=True)
    if not jar.exists():
        with urllib.request.urlopen(URL, timeout=60) as response:
            data = response.read(80_000_001)
        if len(data) > 80_000_000 or hashlib.sha256(data).hexdigest() != SHA:
            raise ValueError("Formatter integrity failure")
        jar.write_bytes(data)
    if hashlib.sha256(jar.read_bytes()).hexdigest() != SHA:
        raise ValueError("Formatter integrity failure")
    java = (
        Path(os.environ["JAVA_HOME"]) / "bin" / ("java.exe" if os.name == "nt" else "java")
        if "JAVA_HOME" in os.environ
        else "java"
    )
    sources = [
        p for folder in ["app/src", "core/src"] for p in sorted((ROOT / folder).rglob("*.kt"))
    ]
    sources += sorted(ROOT.glob("*.gradle.kts")) + [
        ROOT / "app/build.gradle.kts",
        ROOT / "core/build.gradle.kts",
    ]
    command = [str(java), "-jar", str(jar), "--kotlinlang-style"]
    if args.check:
        command += ["--dry-run", "--set-exit-if-changed"]
    subprocess.run([*command, *map(str, sources)], check=True)


if __name__ == "__main__":
    main()
