"""Assemble the consolidated submission from configs/assembly/master.yaml (Day 15, brief pp.36-37).

  python samples/assembly/assemble.py          fill the generated sections of docs/MASTER_ARCHITECTURE.md, copy the
                                               named workbook, write target/assembly/plan.json for build_pdf.mjs
  python samples/assembly/assemble.py --check  fail when a document is in no part or in two, a generated section or
                                               the named workbook is out of date, or a PDF was built from other sources

Every Markdown file under docs/ and diagrams/ must be in exactly one part of the outline, or excluded with a reason,
so a new document cannot be left out of the submission. docs/submission-manifest.json records the hash of the
sources each PDF was printed from.
"""
import glob
import hashlib
import json
import pathlib
import re
import shutil
import sys

import yaml

OUTLINE = pathlib.Path("configs/assembly/master.yaml")
MASTER = pathlib.Path("docs/MASTER_ARCHITECTURE.md")
MANIFEST = pathlib.Path("docs/submission-manifest.json")
PLAN = pathlib.Path("target/assembly/plan.json")
BUILD_FILES = [pathlib.Path("samples/assembly/build_pdf.mjs"), pathlib.Path("samples/assembly/print.css"), OUTLINE]
SCANNED = ("docs", "diagrams")


def title_of(path):
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.startswith("# "):
            return line[2:].strip()
    return path.stem


def expand(part, named):
    """Files of a part in the order of the outline. A glob adds, sorted, the files that no part names explicitly and
    that are not yet in this part; a file named explicitly in two parts is an error found by plan()."""
    files = []
    for entry in part["files"]:
        if any(c in entry for c in "*?["):
            matches = [m for m in sorted(glob.glob(entry)) if m not in named]
            if not matches:
                raise SystemExit(f"{OUTLINE}: '{entry}' of part {part['id']} matches no file")
        else:
            matches = [entry]
        files += [m for m in matches if m not in files]
    return files


def plan(outline):
    excluded = set(outline["excluded"])
    parts, seen, problems = [], {}, []
    named = {e for part in outline["parts"] for e in part["files"] if not any(c in e for c in "*?[")}
    for part in outline["parts"]:
        files = [f for f in expand(part, named) if f not in excluded]
        for f in files:
            if not pathlib.Path(f).is_file():
                problems.append(f"{part['id']}: {f} does not exist")
            elif f in seen:
                problems.append(f"{f} is in part {seen[f]} and in part {part['id']}")
            seen.setdefault(f, part["id"])
        parts.append({**{k: part[k] for k in ("id", "title", "day", "pages")},
                      "files": [{"path": f, "title": title_of(pathlib.Path(f))} for f in files if pathlib.Path(f).is_file()]})
    for root in SCANNED:
        for p in sorted(pathlib.Path(root).rglob("*.md")):
            if str(p) not in seen and str(p) not in excluded:
                problems.append(f"{p} is in no part of {OUTLINE} and not excluded")
    for item in outline["machine_readable"]:
        if not pathlib.Path(item["path"]).exists():
            problems.append(f"machine_readable: {item['path']} does not exist")
    return parts, problems


def adr_index():
    rows = ["| ADR | Decision | Day |", "|---|---|---|"]
    for p in sorted(pathlib.Path("docs/adr").glob("ADR-[0-9][0-9][0-9]-*.md")):
        if p.name.startswith("ADR-000"):
            continue
        text = p.read_text(encoding="utf-8")
        number, _, decision = title_of(p).partition(": ")
        day = re.search(r"Status:[^\n]*?\(Day (\d+)", text)
        if not day:
            raise SystemExit(f"{p}: the status line must say the day it was accepted, as 'Status: Accepted (Day N)'")
        rows.append(f"| [{number}](adr/{p.name}) | {decision} | {day.group(1)} |")
    return "\n".join(rows)


def day_map(parts):
    rows = ["| Day | Topic | Brief | Documents |", "|---|---|---|---|"]
    for part in parts:
        if part["id"] in ("front",):
            continue
        links = []
        groups = {}
        for f in part["files"]:
            folder = str(pathlib.Path(f["path"]).parent)
            groups.setdefault(folder, []).append(f)
        for folder, files in groups.items():
            if len(files) > 10:
                first = pathlib.Path(files[0]["path"])
                links.append(f"[{len(files)} files in {folder}/]({pathlib.Path('..') / first if not str(first).startswith('docs/') else first.relative_to('docs')})")
            else:
                for f in files:
                    p = pathlib.Path(f["path"])
                    target = p.relative_to("docs") if str(p).startswith("docs/") else pathlib.Path("..") / p
                    links.append(f"[{f['title']}]({target})")
        rows.append(f"| {part['day']} | {part['title']} | {part['pages']} | {', '.join(links)} |")
    return "\n".join(rows)


def fill(text, name, body):
    start, end = f"<!-- generated:{name} -->", f"<!-- /generated:{name} -->"
    head, rest = text.split(start)
    _, tail = rest.split(end)
    return f"{head}{start}\n<!-- written by samples/assembly/assemble.py from {OUTLINE} and the files it names -->\n{body}\n{end}{tail}"


def sources_hash(parts):
    """Hash of every file the PDF is printed from: the documents, the pictures they link and the build files."""
    digest = hashlib.sha256()
    paths = [pathlib.Path(f["path"]) for part in parts for f in part["files"]] + BUILD_FILES
    for p in paths:
        digest.update(str(p).encode())
        digest.update(p.read_bytes())
        for picture in re.findall(r"\]\(([^)#\s]+\.(?:png|svg|jpg))\)", p.read_text(encoding="utf-8") if p.suffix == ".md" else ""):
            q = (p.parent / picture).resolve()
            if q.is_file():
                digest.update(q.read_bytes())
    return digest.hexdigest()


def main():
    check = "--check" in sys.argv
    outline = yaml.safe_load(OUTLINE.read_text(encoding="utf-8"))
    parts, problems = plan(outline)

    text = MASTER.read_text(encoding="utf-8")
    wanted = fill(fill(text, "adr-index", adr_index()), "day-map", day_map(parts))
    workbook = outline["submission"]["workbook"]
    source, named = pathlib.Path(workbook["source"]), pathlib.Path(workbook["output"])
    if check:
        if wanted != text:
            problems.append(f"{MASTER}: generated sections are out of date; run samples/assembly/assemble.py")
        if not named.is_file() or named.read_bytes() != source.read_bytes():
            problems.append(f"{named} differs from {source}; run samples/assembly/assemble.py")
        deck = outline["submission"]["presentation"]
        for f in deck["files"] + [deck["notes"]]:
            if not pathlib.Path(f).is_file():
                problems.append(f"{f} is missing; run node samples/assembly/build_deck.cjs --pdf")
        manifest = json.loads(MANIFEST.read_text()) if MANIFEST.is_file() else {}
        digest = sources_hash(parts)
        for doc in outline["submission"]["documents"]:
            built = manifest.get(doc["output"], {})
            if not pathlib.Path(doc["output"]).is_file():
                problems.append(f"{doc['output']} is missing; run node samples/assembly/build_pdf.mjs")
            elif built.get("sources") != digest:
                problems.append(f"{doc['output']} was printed from other sources; run node samples/assembly/build_pdf.mjs")
    else:
        MASTER.write_text(wanted, encoding="utf-8")
        shutil.copyfile(source, named)
        parts, _ = plan(outline)  # titles may have changed with the generated sections
        PLAN.parent.mkdir(parents=True, exist_ok=True)
        PLAN.write_text(json.dumps({"submission": outline["submission"], "parts": parts,
                                    "machine_readable": outline["machine_readable"], "sources": sources_hash(parts)},
                                   indent=1), encoding="utf-8")

    print(*problems, sep="\n", end="\n" if problems else "")
    files = sum(len(p["files"]) for p in parts)
    print(f"assembly: {len(parts)} parts, {files} documents, {len(outline['machine_readable'])} machine-readable deliverables; "
          f"{len(problems)} problems")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
