"""Shared helpers for the run.py scripts: locate the JDK, build classpaths, run commands"""

from __future__ import annotations

import os
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
EXE = ".exe" if os.name == "nt" else ""


def _jdk_homes() -> list[Path]:
    """Candidate JDK homes: the repo's jdk/ folder first, then JAVA_HOME."""
    homes: list[Path] = []
    for jdk in sorted((ROOT / "jdk").glob("jdk-*"), reverse=True):
        homes += [jdk, jdk / "Contents" / "Home"]  # macOS tarballs nest the JDK
    if os.environ.get("JAVA_HOME"):
        homes.append(Path(os.environ["JAVA_HOME"]))
    return homes


def jdk_tool(name: str) -> str:
    """Path to a JDK executable such as 'java' or 'javac'"""
    for home in _jdk_homes():
        tool = home / "bin" / f"{name}{EXE}"
        if tool.is_file() and os.access(tool, os.X_OK):
            return str(tool)
    found = shutil.which(name)
    if found:
        print(f"[devtools] no repo JDK for this platform, using {name} from PATH: {found}")
        return found
    sys.exit(f"[devtools] cannot find '{name}': put a JDK under {ROOT / 'jdk'} or set JAVA_HOME")


def classpath(*parts: str | Path) -> str:
    return os.pathsep.join(str(p) for p in parts)


def files(folder: Path, pattern: str) -> list[str]:
    found = sorted(str(p) for p in folder.rglob(pattern) if p.is_file())
    if not found:
        sys.exit(f"[devtools] no {pattern} files under {folder}")
    return found


def run(*cmd: str | Path, cwd: Path | None = None) -> None:
    """Run a command; on failure, exit with its exit code"""
    result = subprocess.run([str(c) for c in cmd], cwd=cwd)
    if result.returncode != 0:
        sys.exit(result.returncode)


def clean(folder: Path, *subdirs: str) -> None:
    shutil.rmtree(folder, ignore_errors=True)
    for sub in subdirs or ("",):
        (folder / sub).mkdir(parents=True, exist_ok=True)
