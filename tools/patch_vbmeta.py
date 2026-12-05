#!/usr/bin/env python3
"""Disable dm-verity and verification in a vbmeta image (same as fastboot --disable-verity --disable-verification).

Needed when flashing with mtkclient instead of fastboot. Sets the flags field (bytes 120-123, big-endian) to 3.
Usage: python patch_vbmeta.py vbmeta.img vbmeta_patched.img
"""
import sys

src, dst = sys.argv[1], sys.argv[2]
data = bytearray(open(src, "rb").read())
if data[:4] != b"AVB0":
    sys.exit("not a vbmeta image (no AVB0 magic)")
data[120:124] = (3).to_bytes(4, "big")
open(dst, "wb").write(data)
print("written", dst, "flags =", int.from_bytes(data[120:124], "big"))
