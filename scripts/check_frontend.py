"""Static checks for hand-written Nexacro sources (they cannot be compiled without Nexacro Studio).

- every .xprj/.xadl/.xfdl/.xml under frontend/ must be well-formed XML
- every <Script> body must parse as JavaScript (node --check) and must not use ES2015+ syntax
  that the xscript5.1 engine may not support (let/const/arrow/class/template literals)
- Grid binddataset / transaction in-datasets / event handlers must reference things that exist in the form

This is a smoke test, not a substitute for running the form in the Nexacro runtime.
"""
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

root = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "frontend")
files = [p for p in root.rglob("*") if p.suffix.lower() in {".xprj", ".xadl", ".xfdl", ".xml", ".xtheme"}]
errors = []
node = shutil.which("node")

ES6 = [(re.compile(r"\b(let|const|class)\s"), "let/const/class"), (re.compile(r"=>"), "arrow function"),
       (re.compile(r"`"), "template literal")]
EVENT_ATTRS = re.compile(r'\s(on[a-z]+)="([A-Za-z_][\w]*)"')

for f in files:
    try:
        ET.parse(f)
    except ET.ParseError as e:
        errors.append(f"{f}: XML parse error: {e}")
        continue
    if f.suffix.lower() != ".xfdl":
        continue
    xml = f.read_text(encoding="utf-8")
    declared = set(re.findall(r'<Dataset\s+id="([^"]+)"', xml))
    for ref in re.findall(r'binddataset="([^"]+)"', xml):
        if ref not in declared:
            errors.append(f"{f}: Grid binds unknown dataset '{ref}'")
    for ref in re.findall(r'innerdataset="([^"]+)"', xml):
        if ref not in declared:
            errors.append(f"{f}: Combo uses unknown innerdataset '{ref}'")

    scripts = re.findall(r"<Script[^>]*><!\[CDATA\[(.*?)\]\]></Script>", xml, flags=re.S)
    js = "\n".join(scripts)
    for _, handler in EVENT_ATTRS.findall(xml):
        if not re.search(r"this\." + re.escape(handler) + r"\s*=\s*function", js):
            errors.append(f"{f}: event handler '{handler}' is not defined in Script")
    for ds in re.findall(r'"(?:input)=(\w+):[AUN]"', js):
        if ds not in declared:
            errors.append(f"{f}: transaction sends undeclared dataset '{ds}'")
    for ds in re.findall(r'"(\w+)=\1(?:\s|")', js):
        if ds not in declared:
            errors.append(f"{f}: transaction receives into undeclared dataset '{ds}'")
    for comp in set(re.findall(r"this\.((?:btn|edt|cbo|chk|grd|stc|txt)\w+)", js)):
        if "_on" in comp:
            continue  # event handler name, checked above
        if f'id="{comp}"' not in xml:
            errors.append(f"{f}: script references unknown component '{comp}'")
    for pat, name in ES6:
        if pat.search(re.sub(r"//[^\n]*|/\*.*?\*/", "", js, flags=re.S)):
            errors.append(f"{f}: uses {name} (keep xscript5.1 / ES5 syntax)")
    if node and js:
        with tempfile.NamedTemporaryFile("w", suffix=".js", delete=False, encoding="utf-8") as tmp:
            tmp.write("(function(){\n" + js + "\n});\n")
        r = subprocess.run([node, "--check", tmp.name], capture_output=True, text=True)
        pathlib.Path(tmp.name).unlink(missing_ok=True)
        if r.returncode != 0:
            errors.append(f"{f}: JavaScript syntax error:\n{r.stderr.strip()}")

print(f"checked {len(files)} Nexacro source file(s), node={'yes' if node else 'no'}")
if errors:
    print("\n".join(errors))
    sys.exit(1)
