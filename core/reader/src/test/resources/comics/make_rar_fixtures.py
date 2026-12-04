"""Write stored (uncompressed) RAR4 and RAR5 archives, per RARLAB's format notes.

Issue #501: makes the rar4.cbr / rar5.cbr fixtures for ComicArchiveNormalizerTest without
needing WinRAR. The fixtures hold two 300x450 PNG pages, page01.png (CRC 7832113f, 1600 bytes)
and page02.png (CRC d48b806d, 1703 bytes); libarchive (bsdtar) lists and extracts both files.

usage: python make_rar_fixtures.py OUTDIR FILE...   -> OUTDIR/rar4.cbr and OUTDIR/rar5.cbr
"""
import os, struct, sys, zlib


def vint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def rar5_block(htype, hflags, fields, data=b""):
    if data:
        hflags |= 0x0002
    body = vint(htype) + vint(hflags) + (vint(len(data)) if data else b"") + fields
    size = vint(len(body))
    crc = zlib.crc32(size + body) & 0xFFFFFFFF
    return struct.pack("<I", crc) + size + body + data


def rar5(entries):
    out = bytearray(b"Rar!\x1a\x07\x01\x00")
    out += rar5_block(1, 0, vint(0))  # main archive header, no archive flags
    for name, data in entries:
        nm = name.encode("utf-8")
        fields = (
            vint(0x0002 | 0x0004)          # file flags: mtime + CRC32 present
            + vint(len(data))               # unpacked size
            + vint(0o100644)                # attributes: Unix mode -rw-r--r--
            + struct.pack("<I", 1733270400)  # mtime, unix seconds
            + struct.pack("<I", zlib.crc32(data) & 0xFFFFFFFF)
            + vint(0)                       # compression info: version 0, method 0 (store)
            + vint(1)                       # host OS: Unix
            + vint(len(nm)) + nm
        )
        out += rar5_block(2, 0, fields, data)
    out += rar5_block(5, 0, vint(0))  # end of archive
    return bytes(out)


def rar4(entries):
    out = bytearray(b"Rar!\x1a\x07\x00")
    main = struct.pack("<BHH", 0x73, 0x0000, 13) + struct.pack("<HI", 0, 0)
    out += struct.pack("<H", zlib.crc32(main) & 0xFFFF) + main
    for name, data in entries:
        nm = name.encode("ascii")
        size = 32 + len(nm)
        head = (
            struct.pack("<BHH", 0x74, 0x8000, size)
            + struct.pack("<II", len(data), len(data))   # packed, unpacked
            + struct.pack("<B", 3)                       # host OS: Unix
            + struct.pack("<I", zlib.crc32(data) & 0xFFFFFFFF)
            + struct.pack("<I", 0x5984_0000)             # DOS time (2024-12-04 00:00)
            + struct.pack("<BB", 20, 0x30)               # version 2.0, method store
            + struct.pack("<H", len(nm))
            + struct.pack("<I", 0o100644)
            + nm
        )
        out += struct.pack("<H", zlib.crc32(head) & 0xFFFF) + head + data
    end = struct.pack("<BHH", 0x7B, 0x4000, 7)
    out += struct.pack("<H", zlib.crc32(end) & 0xFFFF) + end
    return bytes(out)


if __name__ == "__main__":
    outdir = sys.argv[1]
    entries = []
    for path in sys.argv[2:]:
        with open(path, "rb") as f:
            entries.append((os.path.basename(path), f.read()))
    with open(os.path.join(outdir, "rar4.cbr"), "wb") as f:
        f.write(rar4(entries))
    with open(os.path.join(outdir, "rar5.cbr"), "wb") as f:
        f.write(rar5(entries))
    print("ok", [os.path.getsize(os.path.join(outdir, n)) for n in ("rar4.cbr", "rar5.cbr")])
