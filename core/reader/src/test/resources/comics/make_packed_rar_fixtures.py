"""Write compressed RAR4 and RAR5 archives, plain and solid (issue #923).

Makes packed-rar4.cbr, packed-rar5.cbr, solid-rar4.cbr and solid-rar5.cbr for RarComicTest without
needing WinRAR. The packing is the simplest RAR's own unpacker takes: every byte as itself, coded by
how often it comes. That is about what RAR makes of a JPEG page too.

Each holds ComicInfo.xml, then page1.jpg to page5.jpg in the folder "Issue 1"; page N is 3000 + N
bytes, byte i being (i * (N + 2) + i // 13) % 251.

usage: python make_packed_rar_fixtures.py OUTDIR
"""
import collections, heapq, os, struct, sys, zlib


def code_lengths(counts):
    """How many bits each symbol gets (Huffman)."""
    heap = [(count, i, (symbol,)) for i, (symbol, count) in enumerate(sorted(counts.items()))]
    if len(heap) == 1:
        return {heap[0][2][0]: 1}
    heapq.heapify(heap)
    bits, order = collections.Counter(), len(heap)
    while len(heap) > 1:
        a, b = heapq.heappop(heap), heapq.heappop(heap)
        for symbol in a[2] + b[2]:
            bits[symbol] += 1
        heapq.heappush(heap, (a[0] + b[0], order, a[2] + b[2]))
        order += 1
    assert max(bits.values()) <= 15
    return dict(bits)


def codes(lengths):
    code, before, out = 0, 0, {}
    for symbol, bits in sorted(lengths.items(), key=lambda x: (x[1], x[0])):
        code <<= bits - before
        before = bits
        out[symbol] = format(code, f"0{bits}b")
        code += 1
    return out


def table(lengths):
    """The code lengths themselves, coded: runs of zeros are symbols 18 and 19."""
    parts, i = [], 0
    while i < len(lengths):
        run = 0
        while i + run < len(lengths) and lengths[i + run] == 0:
            run += 1
        if run >= 11:
            run = min(run, 138)
            parts.append((19, format(run - 11, "07b")))
        elif run >= 3:
            parts.append((18, format(run - 3, "03b")))
        else:
            run = 1
            parts.append((lengths[i], ""))
        i += run
    bits = code_lengths(collections.Counter(symbol for symbol, _ in parts))
    code = codes(bits)
    head = "".join(format(bits.get(k, 0), "04b") + ("0000" if bits.get(k) == 15 else "") for k in range(20))
    return head + "".join(code[symbol] + extra for symbol, extra in parts)


def to_bytes(bits):
    bits += "0" * (-len(bits) % 8)
    return int(bits, 2).to_bytes(len(bits) // 8, "big")


def pack5(data):
    lengths = code_lengths(collections.Counter(data))
    code = codes(lengths)
    bits = table([lengths.get(i, 0) for i in range(306 + 64 + 16 + 44)]) + "".join(code[b] for b in data)
    body = to_bytes(bits)
    size = struct.pack("<H", len(body))
    flags = (len(bits) - 1) % 8 | 1 << 3 | 0x40 | 0x80  # two size bytes, the last block, its own table
    return bytes([flags, 0x5A ^ flags ^ size[0] ^ size[1]]) + size + body


def pack4(data):
    counts = collections.Counter(data)
    counts[256] = 1  # the end of the file
    lengths = code_lengths(counts)
    code = codes(lengths)
    bits = table([lengths.get(i, 0) for i in range(299 + 60 + 17 + 28)])
    return to_bytes("00" + bits + "".join(code[b] for b in data) + code[256] + "01")


def vint(n):
    out = bytearray()
    while n > 0x7F:
        out.append(n & 0x7F | 0x80)
        n >>= 7
    return bytes(out + bytes([n]))


def rar5(entries, solid):
    def block(kind, fields, data=b""):
        body = vint(kind) + vint(2 if data else 0) + (vint(len(data)) if data else b"") + fields
        size = vint(len(body))
        return struct.pack("<I", zlib.crc32(size + body)) + size + body + data

    out = b"Rar!\x1a\x07\x01\x00" + block(1, vint(4 if solid else 0))
    for i, (name, data) in enumerate(entries):
        method = 3 << 7 | 5 << 10 | (0x40 if solid and i else 0)  # normal, a 4 MB dictionary
        out += block(2, vint(2 | 4) + vint(len(data)) + vint(0o100644) + struct.pack("<II", 1733270400, zlib.crc32(data))
                     + vint(method) + vint(1) + vint(len(name)) + name.encode(), pack5(data))
    return out + block(5, vint(0))


def rar4(entries, solid):
    def block(head):
        return struct.pack("<H", zlib.crc32(head) & 0xFFFF) + head

    out = b"Rar!\x1a\x07\x00" + block(struct.pack("<BHH", 0x73, 8 if solid else 0, 13) + bytes(6))
    for i, (name, data) in enumerate(entries):
        packed = pack4(data)
        flags = 0x8000 | 5 << 5 | (0x10 if solid and i else 0)
        out += block(struct.pack("<BHHIIBIIBBHI", 0x74, flags, 32 + len(name), len(packed), len(data), 3, zlib.crc32(data),
                                 0x5984_0000, 29, 0x33, len(name), 0o100644) + name.replace("/", "\\").encode()) + packed
    return out + block(struct.pack("<BHH", 0x7B, 0x4000, 7))


def page(n):
    return bytes((i * (n + 2) + i // 13) % 251 for i in range(3000 + n))


if __name__ == "__main__":
    entries = [("ComicInfo.xml", b"<ComicInfo><Title>Issue 1</Title></ComicInfo>")]
    entries += [(f"Issue 1/page{n}.jpg", page(n)) for n in range(1, 6)]
    for kind, make in (("rar4", rar4), ("rar5", rar5)):
        for solid in (False, True):
            with open(os.path.join(sys.argv[1], f"{'solid' if solid else 'packed'}-{kind}.cbr"), "wb") as f:
                f.write(make(entries, solid))
