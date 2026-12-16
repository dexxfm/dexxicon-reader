import io, sys, codecs

# (kotlin key, python codec, aliases)
SETS = [
    ("windows-1250", "cp1250", ["cp1250", "x-cp1250"]),
    ("windows-1251", "cp1251", ["cp1251", "x-cp1251"]),
    ("windows-1252", "cp1252", ["cp1252", "x-cp1252"]),
    ("windows-1253", "cp1253", ["cp1253"]),
    ("windows-1254", "cp1254", ["cp1254"]),
    ("windows-1255", "cp1255", ["cp1255"]),
    ("windows-1256", "cp1256", ["cp1256"]),
    ("windows-1257", "cp1257", ["cp1257"]),
    ("windows-1258", "cp1258", ["cp1258"]),
    ("koi8-r", "koi8_r", ["koi8r", "koi8"]),
    ("koi8-u", "koi8_u", ["koi8u"]),
    ("iso-8859-1", "latin_1", ["latin1", "iso8859-1", "iso_8859-1", "l1"]),
    ("iso-8859-2", "iso8859_2", ["latin2", "iso8859-2", "iso_8859-2"]),
    ("iso-8859-4", "iso8859_4", ["iso8859-4", "iso_8859-4"]),
    ("iso-8859-5", "iso8859_5", ["iso8859-5", "iso_8859-5", "cyrillic"]),
    ("iso-8859-7", "iso8859_7", ["iso8859-7", "iso_8859-7", "greek"]),
    ("iso-8859-9", "iso8859_9", ["iso8859-9", "iso_8859-9", "latin5"]),
    ("iso-8859-13", "iso8859_13", ["iso8859-13", "iso_8859-13"]),
    ("iso-8859-15", "iso8859_15", ["iso8859-15", "iso_8859-15", "latin9"]),
    ("ibm866", "cp866", ["cp866", "866", "dos-866"]),
    ("macintosh", "mac_roman", ["mac", "macroman", "x-mac-roman"]),
]

def table(codec):
    out = []
    for b in range(128, 256):
        try:
            ch = bytes([b]).decode(codec)
        except UnicodeDecodeError:
            ch = "�"
        out.append("\\u%04x" % ord(ch))
    return "".join(out)

lines = []
lines.append("// Generated from Python's codecs (tools/ebook/gen_single_byte_tables.py): the upper half")
lines.append("// (0x80-0xFF) of each single-byte code page; the lower half is ASCII. Undefined bytes are U+FFFD.")
lines.append("package net.dexxicon.reader.core.common.ebook")
lines.append("")
lines.append("internal object SingleByteTables {")
lines.append("    /** Canonical name to the 128 characters of bytes 0x80-0xFF. */")
lines.append("    val tables: Map<String, String> = mapOf(")
for key, codec, _ in SETS:
    t = table(codec)
    # split into 4 chunks for line length
    chunks = [t[i:i + 192] for i in range(0, len(t), 192)]
    lines.append('        "%s" to' % key)
    for i, c in enumerate(chunks):
        sep = " +" if i < len(chunks) - 1 else ","
        lines.append('            "%s"%s' % (c, sep))
lines.append("    )")
lines.append("")
lines.append("    /** Other names the code pages go by. */")
lines.append("    val aliases: Map<String, String> = mapOf(")
for key, codec, al in SETS:
    for a in al:
        lines.append('        "%s" to "%s",' % (a, key))
lines.append("    )")
lines.append("}")
with io.open(sys.argv[1], "w", encoding="utf-8", newline="\n") as f:
    f.write("\n".join(lines) + "\n")
