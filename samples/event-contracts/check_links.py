"""Check that every relative Markdown link points to a file that exists. Run from the repository root."""
import pathlib
import re
import sys
from urllib.parse import unquote

SKIP = {".git", ".venv", "node_modules", "target"}
LINK = re.compile(r"\[[^\]]*\]\(\s*<?([^)>]+?)>?\s*\)")
FENCE = re.compile(r"```.*?```|`[^`\n]*`", re.S)

root = pathlib.Path(".")
files = [p for p in root.rglob("*.md") if not SKIP & set(p.parts)]
checked, broken = 0, []
for path in files:
    for target in LINK.findall(FENCE.sub("", path.read_text(encoding="utf-8"))):
        if re.match(r"[a-z][a-z0-9+.-]*:", target) or target.startswith("#"):
            continue
        checked += 1
        if not (path.parent / unquote(target.split("#")[0])).exists():
            broken.append(f"BROKEN {path}: {target}")

print(*broken, sep="\n", end="\n" if broken else "")
print(f"files: {len(files)}; relative links: {checked}; broken: {len(broken)}")
sys.exit(1 if broken else 0)
