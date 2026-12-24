#!/bin/bash
# Builds NegconTest.exe, a PlayStation program (PS-X EXE), with Homebrew's llvm and lld. No PlayStation SDK.
set -euo pipefail
cd "$(dirname "$0")"
LLVM=${LLVM:-/opt/homebrew/opt/llvm/bin}
LLD=${LLD:-/opt/homebrew/bin/ld.lld}
OUT=build
mkdir -p "$OUT"
python3 src/mkfont.py "$OUT/font.h"
"$LLVM/clang" --target=mipsel-none-elf -march=mips1 -mabi=32 -msoft-float -mno-abicalls -fno-pic -G0 \
  -mno-check-zero-division -ffreestanding -fno-builtin -fno-stack-protector -Os -Wall -Wextra -I"$OUT" \
  -c src/main.c -o "$OUT/main.o"
"$LLD" -T src/link.ld "$OUT/main.o" -o "$OUT/negcon.elf"
"$LLVM/llvm-objdump" -d --no-show-raw-insn "$OUT/negcon.elf" > "$OUT/negcon.dis"
python3 src/check.py "$OUT/negcon.dis"
"$LLVM/llvm-objcopy" -O binary "$OUT/negcon.elf" "$OUT/negcon.bin"
python3 src/mkexe.py "$OUT/negcon.bin" NegconTest.exe
echo "Built $(pwd)/NegconTest.exe"
