"""Check that every relative Markdown link points to a file that exists, and that every #anchor to a Markdown
file (or within the same file) names one of its headings, as GitHub builds them. Run from the repository root."""
import pathlib
import re
import sys
from urllib.parse import unquote

SKIP = {".git", ".venv", "node_modules", "target"}
LINK = re.compile(r"\[[^\]]*\]\(\s*<?([^)>]+?)>?\s*\)")
FENCE = re.compile(r"```.*?```|`[^`\n]*`", re.S)
HEADING = re.compile(r"^#{1,6}\s+(.+?)\s*#*\s*$", re.M)
EXPLICIT = re.compile(r"<a\s+(?:name|id)=\"([^\"]+)\"")


def slug(heading):
    """GitHub's anchor of a heading: lower case, markup removed, punctuation dropped, spaces to hyphens."""
    text = re.sub(r"!?\[([^\]]*)\]\([^)]*\)", r"\1", heading)  # links keep their text
    text = re.sub(r"<[^>]+>", "", text).replace("`", "").strip().lower()
    return re.sub(r"[^\w\- ]", "", text).replace(" ", "-")


_anchors = {}


def anchors(path):
    """Every anchor of a Markdown file; repeated headings get -1, -2 like on GitHub."""
    if path not in _anchors:
        text = FENCE.sub("", re.sub(r"^```.*?^```", "", path.read_text(encoding="utf-8"), flags=re.S | re.M))
        seen, found = {}, set(EXPLICIT.findall(text))
        for heading in HEADING.findall(text):
            base = slug(heading)
            n = seen.get(base, 0)
            found.add(base if n == 0 else f"{base}-{n}")
            seen[base] = n + 1
        _anchors[path] = found
    return _anchors[path]


root = pathlib.Path(".")
files = [p for p in root.rglob("*.md") if not SKIP & set(p.parts)]
checked, broken = 0, []
for path in files:
    for target in LINK.findall(FENCE.sub("", path.read_text(encoding="utf-8"))):
        if re.match(r"[a-z][a-z0-9+.-]*:", target):
            continue
        checked += 1
        file_part, _, anchor = unquote(target).partition("#")
        linked = (path.parent / file_part) if file_part else path
        if not linked.exists():
            broken.append(f"BROKEN {path}: {target}")
        elif anchor and linked.suffix == ".md" and anchor.lower() not in anchors(linked.resolve()):
            broken.append(f"NO ANCHOR {path}: {target}")

print(*broken, sep="\n", end="\n" if broken else "")
print(f"files: {len(files)}; relative links: {checked}; broken: {len(broken)}")
sys.exit(1 if broken else 0)
