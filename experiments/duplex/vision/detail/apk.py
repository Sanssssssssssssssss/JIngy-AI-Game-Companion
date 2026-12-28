"""Reuse the isolated Android benchmark toolchain with this activity and manifest."""
import argparse
from pathlib import Path
import sys

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(HERE.parent / "android"))
import build

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    build.build(parser.parse_args().output.resolve(), HERE, (*build.TRIPLES, build.HERE / "Reference.java"))
