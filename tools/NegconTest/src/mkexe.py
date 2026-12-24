#!/usr/bin/env python3
"""Wrap a flat binary linked at 0x80010000 as a PS-X EXE. Usage: mkexe.py in.bin out.exe"""
import struct
import sys

LOAD = 0x80010000
code = open(sys.argv[1], "rb").read()
code += bytes(-len(code) % 2048)
head = bytearray(2048)
head[:8] = b"PS-X EXE"
struct.pack_into("<4I", head, 0x10, LOAD, 0, LOAD, len(code))   # entry (_start is first), gp, load address, size
struct.pack_into("<2I", head, 0x30, 0x801FFF00, 0)              # stack
open(sys.argv[2], "wb").write(head + code)
