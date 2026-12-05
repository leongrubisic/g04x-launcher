# Convert an Android sparse image to a raw image.
# Usage: python simg2img.py super.img super_raw.img
import struct
import sys

src, dst = sys.argv[1], sys.argv[2]

with open(src, "rb") as f, open(dst, "wb") as out:
    hdr = f.read(28)
    magic, major, minor, file_hdr_sz, chunk_hdr_sz, blk_sz, total_blks, total_chunks, _ = \
        struct.unpack("<IHHHHIIII", hdr)
    if magic != 0xED26FF3A:
        sys.exit("Not a sparse image")
    f.seek(file_hdr_sz)

    for i in range(total_chunks):
        ch = f.read(chunk_hdr_sz)
        ctype, _, chunk_blks, total_sz = struct.unpack("<HHII", ch[:12])
        size = chunk_blks * blk_sz
        if ctype == 0xCAC1:            # raw data
            remaining = size
            while remaining:
                buf = f.read(min(remaining, 16 * 1024 * 1024))
                out.write(buf)
                remaining -= len(buf)
        elif ctype == 0xCAC2:          # fill with 4-byte pattern
            pattern = f.read(4)
            block = pattern * (blk_sz // 4)
            for _ in range(chunk_blks):
                out.write(block)
        elif ctype == 0xCAC3:          # don't care -> zeros
            out.seek(size, 1)
        elif ctype == 0xCAC4:          # crc32, skip
            f.read(4)
        else:
            sys.exit(f"Unknown chunk type {ctype:#x}")
        print(f"\rChunk {i + 1}/{total_chunks}", end="")

    out.truncate(total_blks * blk_sz)

print(f"\nDone: {total_blks * blk_sz} bytes")
