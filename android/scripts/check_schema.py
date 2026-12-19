"""Fails if the Room schema Room just generated differs from the one committed in app/schemas.

A changed schema needs a new database version, a Migration and its test, and the new JSON
committed. Compared as JSON, so formatting doesn't matter.
"""
import json, pathlib, subprocess, sys

root = pathlib.Path("app/schemas")
generated = sorted(root.rglob("*.json")) if root.exists() else []
if not generated:
    sys.exit("No schema was generated (is room.schemaLocation set?)")
bad = 0
for path in generated:
    try:
        committed = subprocess.run(["git", "show", f"HEAD:android/{path.as_posix()}"], capture_output=True, text=True, check=True).stdout
    except subprocess.CalledProcessError:
        print(f"::error::{path} is new and not committed. Commit it (and the Migration that goes with it).")
        print(path.read_text())
        bad += 1
        continue
    if json.loads(committed) != json.loads(path.read_text()):
        print(f"::error::{path} differs from the committed schema: the database changed without a new version.")
        bad += 1
    else:
        print(f"{path}: matches")
sys.exit(1 if bad else 0)
