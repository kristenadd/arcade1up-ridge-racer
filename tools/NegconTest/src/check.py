#!/usr/bin/env python3
"""Check a disassembly (llvm-objdump -d --no-show-raw-insn) for what a real R3000 can't run:
a loaded register used by the very next instruction, and mult/div within two of mflo/mfhi."""
import re
import sys

code = [m[1].strip() for m in (re.match(r"\s*[0-9a-f]{8}:\s*([^<#]*)", l) for l in open(sys.argv[1])) if m]
bad = []
for a, b in zip(code, code[1:]):
    m = re.match(r"(?:lw|lbu|lb|lhu|lh|mfc0)\s+(\$\w+),", a)
    if not m or not re.search(re.escape(m[1]) + r"\b", b):
        continue
    op, *rest = b.split(None, 1)
    regs = re.findall(r"\$\w+", rest[0]) if rest else []
    reads = regs if op[0] == "b" or op in ("sw", "sh", "sb", "jr", "mult", "multu", "div", "divu") else regs[1:]
    if m[1] in reads:
        bad.append(f"{a} | {b}")
for i, a in enumerate(code):
    if a.startswith(("mflo", "mfhi")) and any(x.startswith(("mult", "div")) for x in code[i + 1:i + 3]):
        bad.append(" | ".join(code[i:i + 3]))
if len(code) < 100 or bad:
    sys.exit("R3000 check failed (%d instructions):\n" % len(code) + "\n".join(bad))
print(f"R3000 check passed: {len(code)} instructions")
