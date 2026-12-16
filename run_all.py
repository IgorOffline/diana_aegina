#!/usr/bin/env python3
"""Full pipeline: format Java sources -> generate Rust with ANTLR -> verify sha256"""

import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def step(title: str, script: str) -> None:
    print(f"\n== {title}", flush=True)
    rc = subprocess.run([sys.executable, str(ROOT / script)]).returncode
    if rc != 0:
        print(f"\n== FAILED: {title} (exit {rc})", file=sys.stderr)
        sys.exit(rc)


def main() -> None:
    step("1/3 jformat", "jformat/run.py")
    step("2/3 jantlr: diana/<name>.diana -> antlr_output/<name>.gen.rs", "jantlr/run.py")
    step("3/3 scala_check: sha256", "scala_check/run.py")
    print("\n== all good")


if __name__ == "__main__":
    main()
