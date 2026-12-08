"""icons.json -> XmbIconData.kt (path strings per XIcon). Usage: python gen_kotlin.py icons.json out.kt"""
import json, sys

d = json.load(open(sys.argv[1], encoding="utf-8"))
vb, sw = d.get("viewBox", 48), d.get("strokeWidth", 2)
lines = [
    "package com.bitmo",
    "",
    "// Generated from the XMB icon set (SVG path data on a %d x %d grid, stroke %s). Edit the JSON source, not this file." % (vb, vb, sw),
    "",
    "internal const val ICON_GRID = %sf" % vb,
    "internal const val ICON_STROKE = %sf" % sw,
    "",
    "/** Stroke paths and small filled accents for each icon, as SVG path data. */",
    "internal val ICON_DATA: Map<XIcon, Pair<List<String>, List<String>>> = mapOf(",
]
q = lambda s: '"' + s.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$") + '"'
for k, v in d["icons"].items():
    st = ", ".join(q(p) for p in v.get("stroke", []))
    fi = ", ".join(q(p) for p in v.get("fill", []))
    lines.append(f"    XIcon.{k} to (listOf({st}) to listOf<String>({fi})),")
lines.append(")")
open(sys.argv[2], "w", encoding="utf-8").write("\n".join(lines) + "\n")
print("ok", len(d["icons"]))
