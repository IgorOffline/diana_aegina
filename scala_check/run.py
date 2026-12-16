#!/usr/bin/env python3
"""Compile the Scala checker and verify files against their .sha256 hashes"""

import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True  # keep __pycache__ out of the repo
sys.path.insert(0, str(HERE.parent))
from devtools import ROOT, classpath, clean, files, jdk_tool, run  # noqa: E402

CLASSES = HERE / "build" / "classes"


def scala_home() -> Path:
    homes = sorted((HERE / "lib").glob("scala3-*/"), reverse=True)
    homes = [h for h in homes if (h / "lib" / "scala.jar").is_file()]
    if not homes:
        sys.exit(f"Scala 3 distribution not found (expected {HERE / 'lib'}/scala3-<version>/lib/scala.jar)")
    return homes[0]


def main() -> None:
    target = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else ROOT / "antlr_output"

    java = jdk_tool("java")
    # scala.jar only carries a manifest Class-Path to the compiler and library jars
    scala_jar = scala_home() / "lib" / "scala.jar"
    clean(CLASSES)

    run(java, "-cp", scala_jar,
        "-Dscala.expandjavacp=true", "-Dscala.usejavacp=true",
        "dotty.tools.MainGenericCompiler",
        "-d", CLASSES, *files(HERE / "src", "*.scala"))
    run(java, "-cp", classpath(scala_jar, CLASSES), "Main", target)


if __name__ == "__main__":
    main()
