#!/usr/bin/env python3
"""Build the grammar and turn diana/<name>.diana files into Rust (.gen.rs)"""

import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True  # keep __pycache__ out of the repo
sys.path.insert(0, str(HERE.parent))
from devtools import ROOT, classpath, clean, files, jdk_tool, run  # noqa: E402

ANTLR = HERE / "lib" / "antlr-4.13.2-complete.jar"
RUST = HERE / "rust"  # Rust sources the visitor copies into its output
BUILD = HERE / "build"
GEN = BUILD / "gen"
CLASSES = BUILD / "classes"


def main() -> None:
    # Resolve user paths against the caller's working directory
    if len(sys.argv) > 1:
        src = Path(sys.argv[1]).resolve()
        out = Path(sys.argv[2]).resolve() if len(sys.argv) > 2 else gen_rs(src)
        jobs = [(src, out)]
    else:
        jobs = [(Path(src), gen_rs(Path(src))) for src in files(HERE / "diana", "*.diana")]

    java, javac = jdk_tool("java"), jdk_tool("javac")
    clean(BUILD, "gen", "classes")

    run(java, "-jar", ANTLR, "-visitor", "-no-listener", "-Xexact-output-dir",
        "-o", GEN, HERE / "g4" / "DianaAegina.g4")
    run(javac, "-cp", ANTLR, "-d", CLASSES, *files(GEN, "*.java"), *files(HERE / "src", "*.java"))
    for src, out in jobs:
        run(java, "-cp", classpath(ANTLR, CLASSES, RUST), "Main", src, out)


def gen_rs(src: Path) -> Path:
    return ROOT / "antlr_output" / f"{src.stem}.gen.rs"


if __name__ == "__main__":
    main()
