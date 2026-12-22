"""Recalculates the cost model in LibreOffice and checks it against the Python computation (SIM-04).

  1. LibreOffice (samples/delivery/libreoffice, a container: nothing is installed) opens the workbook, computes every formula
     and saves a copy.
  2. No cell of the copy may hold an error (#REF!, #NAME?, #DIV/0!, ...), and every formula must have a value.
  3. The totals per cell and scale, the cost per payment, the ROI and the vendor comparison must equal expected() of
     cost_model.py to 1e-9 relative: two independent computations of the same model.
  4. The values are written into docs/11-infrastructure/cost-model.xlsx as cached values, next to the formulas, so a viewer that
     does not calculate (a preview, a diff) shows the numbers. The formulas stay exactly as cost_model.py wrote them.

Run from the repository root after cost_model.py: python samples/delivery/cost_model_test.py
"""
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
import xml.etree.ElementTree as ET

from openpyxl import load_workbook

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import cost_model as cm  # noqa: E402

IMAGE = "swe2c/libreoffice:local"
NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
ERRORS = ("#REF!", "#NAME?", "#DIV/0!", "#VALUE!", "#N/A", "#NUM!", "#NULL!", "Err:")


def recalculated(path):
    if subprocess.run(["docker", "image", "inspect", IMAGE], capture_output=True).returncode:
        subprocess.run(["docker", "build", "-q", "-t", IMAGE, os.path.join(os.path.dirname(os.path.abspath(__file__)), "libreoffice")], check=True)
    tmp = tempfile.mkdtemp()
    os.chmod(tmp, 0o777)  # the container runs as user 1000
    shutil.copy(path, f"{tmp}/in.xlsx")
    subprocess.run(["docker", "run", "--rm", "-v", f"{tmp}:/work", IMAGE, "/work/in.xlsx", "/work/out.xlsx"], check=True, capture_output=True, timeout=300)
    return tmp, f"{tmp}/out.xlsx"


def values_of(path):
    wb = load_workbook(path, data_only=True)
    return {(ws.title, c.coordinate): c.value for ws in wb.worksheets for r in ws.iter_rows() for c in r}


def find(formulas, sheet, text):
    """Row of the first cell in column A of a sheet that starts with text."""
    for (s, coord), v in formulas.items():
        if s == sheet and coord.startswith("A") and coord[1:].isdigit() and isinstance(v, str) and v.startswith(text):
            return int(coord[1:])
    raise KeyError(f"{sheet}: no row '{text}'")


def close(a, b):
    return isinstance(a, (int, float)) and abs(a - b) <= 1e-9 * max(1.0, abs(b))


def compare(m, formulas, values):
    res, errors = cm.expected(m), []

    def check(what, sheet, coord, want):
        got = values.get((sheet, coord))
        if not close(got, want):
            errors.append(f"{what}: workbook {sheet}!{coord} = {got}, Python = {want}")

    cols = {"1x": "F", "3x": "H", "10x": "J"}
    for cell in cm.CELLS:
        row = find(formulas, "Model", f"Total {cell}")
        for sc, col in cols.items():
            check(f"total {cell} {sc}", "Model", f"{col}{row}", res["lines"][(cell, sc)]["total"])
    sumcols = {"1x": "B", "3x": "C", "10x": "D"}
    per = find(formulas, "Summary", "Cost per payment")
    for sc, col in sumcols.items():
        check(f"cost per payment {sc}", "Summary", f"{col}{per}", res[sc]["per_payment"])
    check("legacy month", "Summary", f"B{find(formulas, 'Summary', 'Legacy monolith')}", res["legacy_month"])
    for i, case in enumerate(("conservative", "base", "optimistic")):
        col = "BCD"[i]
        x = res["roi"]["cases"][case]
        check(f"net benefit {case}", "ROI", f"{col}7", x["net"])
        if x["payback_months"]:
            check(f"payback {case}", "ROI", f"{col}9", x["payback_months"])
    check("false positives", "ROI", "C11", res["roi"]["fp_saving"])
    vendor = find(formulas, "Build vs buy", "Vendor at a fee")
    for sc, col in sumcols.items():
        check(f"vendor {sc}", "Build vs buy", f"{col}{vendor}", res["vendor"][sc])
        check(f"own {sc}", "Build vs buy", f"{col}{vendor + 1}", res["own"][sc])
    # every line of the India block, against the Python line costs
    first = find(formulas, "Model", cm.LINES[0][2])
    for i, (key, *_rest) in enumerate(cm.LINES):
        for sc, col in cols.items():
            check(f"india {key} {sc}", "Model", f"{col}{first + i}", res["lines"][("india", sc)][key])
    return errors


def broken(formulas, values):
    out = []
    for k, f in formulas.items():
        v = values.get(k)
        if isinstance(v, str) and v.startswith(ERRORS):
            out.append(f"{k[0]}!{k[1]}: {v}")
        elif isinstance(f, str) and f.startswith("=") and v is None:
            out.append(f"{k[0]}!{k[1]}: formula without a value")
    return out


def inject(path, values):
    """Writes the computed values as cached values into the workbook of cost_model.py, leaving every formula unchanged."""
    ET.register_namespace("", NS)
    for prefix, uri in (("r", "http://schemas.openxmlformats.org/officeDocument/2006/relationships"),
                        ("mc", "http://schemas.openxmlformats.org/markup-compatibility/2006"),
                        ("x14ac", "http://schemas.microsoft.com/office/spreadsheetml/2009/9/ac")):
        ET.register_namespace(prefix, uri)
    wb = load_workbook(path)
    sheet_files = {}
    with zipfile.ZipFile(path) as z:
        rels = z.read("xl/_rels/workbook.xml.rels").decode()
        book = z.read("xl/workbook.xml").decode()
        for name, rid in re.findall(r'<sheet[^>]*name="([^"]+)"[^>]*r:id="([^"]+)"', book):
            target = re.search(rf'Id="{rid}"[^>]*Target="([^"]+)"|Target="([^"]+)"[^>]*Id="{rid}"', rels)
            t = target.group(1) or target.group(2)
            sheet_files[name.replace("&amp;", "&")] = "xl/" + t.lstrip("/").removeprefix("xl/")
        contents = {n: z.read(n) for n in z.namelist()}
    for title, part in sheet_files.items():
        root = ET.fromstring(contents[part])
        for c in root.iter(f"{{{NS}}}c"):
            f = c.find(f"{{{NS}}}f")
            if f is None:
                continue
            v = values.get((title, c.get("r")))
            old = c.find(f"{{{NS}}}v")
            if old is not None:
                c.remove(old)
            if v is None:
                continue
            node = ET.SubElement(c, f"{{{NS}}}v")
            if isinstance(v, bool):
                c.set("t", "b")
                node.text = "1" if v else "0"
            elif isinstance(v, (int, float)):
                c.attrib.pop("t", None)
                node.text = repr(float(v)) if isinstance(v, float) else str(v)
            else:
                c.set("t", "str")
                node.text = str(v)
        contents[part] = ET.tostring(root, xml_declaration=True, encoding="UTF-8")
    tmp = path + ".tmp"
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as z:
        for n, data in contents.items():
            z.writestr(n, data)
    os.replace(tmp, path)
    assert cm.formulas(path) == cm.formulas(wb), "writing the values changed a formula"


def main():
    m = cm.Model()
    if cm.formulas(cm.XLSX) != cm.formulas(cm.workbook(m)):
        sys.exit(f"{cm.XLSX} is not what cost_model.py writes: run it first")
    tmp, out = recalculated(cm.XLSX)
    try:
        formulas, values = cm.formulas(cm.XLSX), values_of(out)
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    problems = broken(formulas, values) + compare(m, formulas, values)
    if problems:
        sys.exit("cost model FAILED:\n" + "\n".join(problems[:40]))
    inject(cm.XLSX, values)
    n = sum(1 for f in formulas.values() if isinstance(f, str) and f.startswith("="))
    print(f"cost model OK: {n} formulas recalculated by LibreOffice, no errors, equal to the Python computation")


if __name__ == "__main__":
    main()
