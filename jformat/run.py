#!/usr/bin/env python3
"""Format Java sources with google-java-format (Google style, 2-space indent)"""

import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True  # keep __pycache__ out of the repo
sys.path.insert(0, str(HERE.parent))
from devtools import ROOT, jdk_tool, run  # noqa: E402

JAR = HERE / "google-java-format-2.0.0-all-deps.jar"


def java_files(targets: list[Path]) -> list[str]:
    found: set[Path] = set()
    for t in targets:
        if t.is_dir():
            found.update(p for p in t.rglob("*.java") if p.is_file())
        elif t.suffix == ".java" and t.is_file():
            found.add(t)
        else:
            sys.exit(f"jformat: not a .java file or folder: {t}")
    if not found:
        sys.exit(f"jformat: no .java files in {', '.join(map(str, targets))}")
    return sorted(str(p) for p in found)


def main() -> None:
    if not JAR.is_file():
        sys.exit(f"jformat: missing {JAR} (it is git-ignored; download it first)")

    targets = [Path(a).resolve() for a in sys.argv[1:]] or [ROOT / "jantlr" / "src"]
    srcs = java_files(targets)

    run(jdk_tool("java"), "-jar", JAR, "--replace", *srcs)
    print(f"jformat: {len(srcs)} file(s) formatted")


if __name__ == "__main__":
    main()
