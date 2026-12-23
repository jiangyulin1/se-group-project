"""Run after KSP: require an archived schema for the current Room version and no drift."""
import json
from pathlib import Path
import re
import subprocess


def main():
    source = Path("app/src/main/kotlin/io/github/jiangyulin1/dsonandr/data/AppDatabase.kt").read_text(encoding="utf-8")
    version = int(re.search(r"version\s*=\s*(\d+)", source).group(1))
    schemas = list(Path("app/schemas").rglob(f"{version}.json"))
    if len(schemas) != 1:
        raise SystemExit("Current Room schema is missing or ambiguous; generate and commit it.")
    database = json.loads(schemas[0].read_text(encoding="utf-8"))["database"]
    if database["version"] != version:
        raise SystemExit("Archived schema version does not match AppDatabase.")
    changed = subprocess.check_output(
        ["git", "status", "--porcelain", "--untracked-files=all", "--", "app/schemas"], text=True
    )
    if changed.strip():
        raise SystemExit("Generated Room schema differs from the committed schema:\n" + changed)
    print(f"Room v{version}: {len(database['entities'])} tables; committed schema matches KSP output.")


if __name__ == "__main__":
    main()
