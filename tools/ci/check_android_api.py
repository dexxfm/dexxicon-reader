"""Checks a debug APK for calls to Android functions that the oldest supported Android doesn't have.

issue #921 — on Android 12 to 14 any PDF crashed the app (#919): it called a function that only
Android 15 has. Android's lint finds that, but nothing ran it on a pull request, and it doesn't
cover :shared, where most of the app's code is. This reads the built app instead, so it covers
every module and every library.

It takes each function the app's code calls, looks up which Android version it arrived in (the
SDK's own api-versions.xml), and for those newer than minSdk looks at the function making the call:

  - The app's own code must check the Android version (Build.VERSION.SDK_INT, or SdkExtensions) in
    that same function. A class that is only used after such a check elsewhere goes on the
    known list, android_api_known.txt, with the reason.
  - Libraries check in many ways, so what they called when this was written is on the known list
    (recorded, not looked at one by one), and only something new fails. Usually that's a library
    update: look at the new lines, then run this with --update to add them.

It can't tell whether a check is the right one, only that there is one.

    python3 tools/ci/check_android_api.py app/build/outputs/apk/debug/app-debug.apk

Exit code 1 means a problem was found. Tests: python -m unittest discover -s tools/ci
"""
import argparse
import collections
import glob
import os
import re
import struct
import sys
import xml.etree.ElementTree as ET
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
KNOWN = os.path.join(HERE, "android_api_known.txt")
OURS = "net.dexxicon."

PRIMITIVES = {"V": "void", "Z": "boolean", "B": "byte", "S": "short", "C": "char", "I": "int", "J": "long", "F": "float", "D": "double"}

# How long each DEX instruction is, in 16-bit units; 1 for those not listed.
_WIDTHS = {
    2: [(0x02, 0x02), (0x05, 0x05), (0x08, 0x08), (0x13, 0x13), (0x15, 0x16), (0x19, 0x1A), (0x1C, 0x1C), (0x1F, 0x20),
        (0x22, 0x23), (0x29, 0x29), (0x2D, 0x3D), (0x44, 0x6D), (0x90, 0xAF), (0xD0, 0xE2), (0xFE, 0xFF)],
    3: [(0x03, 0x03), (0x06, 0x06), (0x09, 0x09), (0x14, 0x14), (0x17, 0x17), (0x1B, 0x1B), (0x24, 0x26), (0x2A, 0x2C),
        (0x6E, 0x72), (0x74, 0x78), (0xFC, 0xFD)],
    4: [(0xFA, 0xFB)],
    5: [(0x18, 0x18)],
}
WIDTH = [1] * 256
for _width, _ranges in _WIDTHS.items():
    for _first, _last in _ranges:
        for _op in range(_first, _last + 1):
            WIDTH[_op] = _width

Call = collections.namedtuple("Call", "caller api since checked")


def java_name(descriptor):
    """"[Landroid/view/View$OnClickListener;" as "android.view.View.OnClickListener[]"."""
    base = descriptor.lstrip("[")
    name = base[1:-1].replace("/", ".").replace("$", ".") if base.startswith("L") else PRIMITIVES[base]
    return name + "[]" * (len(descriptor) - len(base))


def split_descriptors(text):
    return re.findall(r"\[*(?:L[^;]+;|[VZBSCIJFD])", text)


class AndroidApi:
    """Which Android version each framework class, function and field arrived in."""

    def __init__(self, xml):
        self.classes = {}
        for c in ET.fromstring(xml).iter("class"):
            since = self._since(c, 1)
            functions, fields, parents = {}, {}, []
            for x in c:
                own = max(since, self._since(x, since))
                if x.tag == "method":
                    name, rest = x.get("name").split("(", 1)
                    functions[(name, ",".join(java_name(d) for d in split_descriptors(rest.split(")")[0])))] = own
                elif x.tag == "field":
                    fields[x.get("name")] = own
                elif x.tag in ("extends", "implements"):
                    parents.append((self._class(x.get("name")), self._since(x, since)))
            self.classes[self._class(c.get("name"))] = (functions, fields, parents)

    @staticmethod
    def _class(name):
        return name.replace("/", ".").replace("$", ".")

    @staticmethod
    def _since(x, otherwise):
        return int(str(x.get("since") or otherwise).split(".")[0])

    def since(self, owner, member, field=False):
        """The version [member] arrived in, on [owner] or what it inherits from; None when unknown."""
        if owner not in self.classes:
            return None
        functions, fields, parents = self.classes[owner]
        best = (fields if field else functions).get(member)
        for parent, added in parents:
            inherited = self.since(parent, member, field)
            if inherited is not None:
                inherited = max(inherited, added)
                best = inherited if best is None else min(best, inherited)
        return best


class Dex:
    """The parts of one classes.dex this needs."""

    def __init__(self, data):
        self.b = data
        (self.string_n, self.string_o, type_n, type_o, _, self.proto_o, field_n, field_o, method_n, method_o,
         self.class_n, self.class_o) = struct.unpack_from("<12I", data, 0x38)
        self.types = [self.string(i) for i in struct.unpack_from("<%dI" % type_n, data, type_o)]
        self.methods = [struct.unpack_from("<HHI", data, method_o + 8 * i) for i in range(method_n)]
        self.fields = [struct.unpack_from("<HHI", data, field_o + 8 * i) for i in range(field_n)]

    def string(self, index):
        at = struct.unpack_from("<I", self.b, self.string_o + 4 * index)[0]
        _, at = self._uleb(at)
        return self.b[at:self.b.index(0, at)].decode("utf-8", "replace")

    def _uleb(self, at):
        value = shift = 0
        while True:
            byte = self.b[at]
            at += 1
            value |= (byte & 0x7F) << shift
            shift += 7
            if byte < 0x80:
                return value, at

    def _type_list(self, at):
        if not at:
            return []
        n = struct.unpack_from("<I", self.b, at)[0]
        return [self.types[i] for i in struct.unpack_from("<%dH" % n, self.b, at + 4)]

    def method(self, index):
        """(class descriptor, (name, argument types))"""
        owner, proto, name = self.methods[index]
        arguments = self._type_list(struct.unpack_from("<3I", self.b, self.proto_o + 12 * proto)[2])
        return self.types[owner], (self.string(name), ",".join(java_name(d) for d in arguments))

    def field(self, index):
        owner, _, name = self.fields[index]
        return self.types[owner], self.string(name)

    def classes(self):
        """(descriptor, parents, [(method index, code offset)]) for each class defined here."""
        for i in range(self.class_n):
            kind, _, parent, interfaces, _, _, data, _ = struct.unpack_from("<8I", self.b, self.class_o + 32 * i)
            parents = ([self.types[parent]] if parent != 0xFFFFFFFF else []) + self._type_list(interfaces)
            found = []
            if data:
                sizes = []
                for _ in range(4):
                    size, data = self._uleb(data)
                    sizes.append(size)
                for _ in range(2 * (sizes[0] + sizes[1])):
                    _, data = self._uleb(data)
                for count in sizes[2:]:
                    index = 0
                    for _ in range(count):
                        step, data = self._uleb(data)
                        index += step
                        _, data = self._uleb(data)
                        code, data = self._uleb(data)
                        found.append((index, code))
            yield self.types[kind], parents, found

    def uses(self, code):
        """(functions called, fields touched) by the code at [code], as indexes."""
        functions, fields = set(), set()
        at = code + 16
        end = at + 2 * struct.unpack_from("<I", self.b, code + 12)[0]
        while at < end:
            unit = struct.unpack_from("<H", self.b, at)[0]
            op, high = unit & 0xFF, unit >> 8
            if op == 0 and high in (1, 2, 3):  # a switch's or an array's data, not an instruction
                size = struct.unpack_from("<H", self.b, at + 2)[0]
                if high == 3:
                    units = (struct.unpack_from("<I", self.b, at + 4)[0] * size + 1) // 2 + 4
                else:
                    units = size * 2 + 4 if high == 1 else size * 4 + 2
                at += 2 * units
                continue
            if 0x6E <= op <= 0x72 or 0x74 <= op <= 0x78:
                functions.add(struct.unpack_from("<H", self.b, at + 2)[0])
            elif 0x52 <= op <= 0x6D:
                fields.add(struct.unpack_from("<H", self.b, at + 2)[0])
            at += 2 * WIDTH[op]
        return functions, fields


def newer_calls(dexes, api, minimum):
    """Every [Call] to a framework function or field newer than [minimum]."""
    parents, defined = {}, {}
    for dex in dexes:
        for name, above, methods in dex.classes():
            parents[name] = above
            defined[name] = {dex.method(m)[1] for m, _ in methods}

    def since(owner, member, field, seen=()):
        """Follows the app's own classes up to the framework one the member comes from."""
        name = java_name(owner)
        if name in api.classes:
            found = api.since(name, member, field)
            return (name, found) if found is not None else None
        if owner in seen or owner not in parents or (not field and member in defined[owner]):
            return None
        for parent in parents[owner]:
            found = since(parent, member, field, seen + (owner,))
            if found:
                return found
        return None

    calls = set()
    for dex in dexes:
        newer, version = [{}, {}], [set(), set()]
        for kind, (count, read) in enumerate([(len(dex.methods), dex.method), (len(dex.fields), dex.field)]):
            for i in range(count):
                owner, member = read(i)
                if owner.startswith("["):
                    continue
                name = member if kind else member[0]
                if (kind and owner == "Landroid/os/Build$VERSION;" and name.startswith("SDK_INT")) or \
                        (not kind and owner == "Landroid/os/ext/SdkExtensions;"):
                    version[kind].add(i)
                found = since(owner, member, bool(kind))
                if found and found[1] > minimum:
                    newer[kind][i] = (found[0] + "." + name, found[1])
        for owner, _, methods in dex.classes():
            for index, code in methods:
                if not code:
                    continue
                used = dex.uses(code)
                hits = [newer[kind][i] for kind in (0, 1) for i in used[kind] if i in newer[kind]]
                if hits:
                    checked = any(used[kind] & version[kind] for kind in (0, 1))
                    caller = owner[1:-1].replace("/", ".") + "." + dex.method(index)[1][0]
                    calls.update(Call(caller, name, level, checked) for name, level in hits)
    return calls


def class_of(caller):
    """The top class a caller is in: lambdas and nested helpers count as it."""
    package, _, name = caller.rsplit(".", 1)[0].rpartition(".")
    return package + "." + name.split("$")[0]


def library_of(caller):
    """The library's package, short enough that a library's renamed (shrunk) classes don't matter."""
    return ".".join(class_of(caller).split(".")[:-1][:4])


def read_known(text):
    """({our class: reason}, {(library, function)})"""
    ours, libraries = {}, set()
    for line in text.splitlines():
        words = line.split(None, 2)
        if not words or words[0].startswith("#"):
            continue
        if words[0] == "ours" and len(words) == 3:
            ours[words[1]] = words[2]
        elif words[0] == "library" and len(words) == 3:
            libraries.add((words[1], words[2]))
        else:
            raise SystemExit(f"Can't read this line of the known list: {line}")
    return ours, libraries


def problems(calls, ours, libraries):
    """(our calls to fix, new library calls to look at), each sorted."""
    bad = [c for c in calls if not c.checked]
    mine = [c for c in bad if c.caller.startswith(OURS) and class_of(c.caller) not in ours]
    theirs = [c for c in bad if not c.caller.startswith(OURS) and (library_of(c.caller), c.api) not in libraries]
    return sorted(mine), sorted(theirs)


def updated(text, calls):
    """The known list with its library lines replaced by what [calls] has now."""
    kept = [line for line in text.splitlines() if not line.startswith("library ")]
    now = sorted({(library_of(c.caller), c.api) for c in calls if not c.checked and not c.caller.startswith(OURS)})
    return "\n".join(kept).rstrip("\n") + "\n" + "".join(f"library {name} {function}\n" for name, function in now)


def min_sdk():
    with open(os.path.join(REPO, "gradle", "android-common.gradle"), encoding="utf-8") as f:
        return int(re.search(r"minSdk\s*=\s*(\d+)", f.read()).group(1))


def api_versions():
    """api-versions.xml of the newest platform installed."""
    places = [os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"),
              os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk")]
    for sdk in filter(None, places):
        found = glob.glob(os.path.join(sdk, "platforms", "android-*", "data", "api-versions.xml"))
        numbered = [(tuple(map(int, m.group(1).split("."))), p) for p in found
                    if (m := re.search(r"android-(\d+(?:\.\d+)?)[\\/]", p))]
        if numbered:
            return max(numbered)[1]
    raise SystemExit("No api-versions.xml: set ANDROID_HOME, or give its path with --api-versions.")


def report(mine, theirs, minimum):
    lines = [f"### Functions newer than Android API {minimum}", ""]
    if not mine and not theirs:
        lines.append("Every call is behind a version check, or on the known list.")
    if mine:
        lines += ["The app calls these without checking the Android version in the same function. On an older phone each "
                  "is a crash. Check `Build.VERSION.SDK_INT` there, or, if the class is only used after such a check, "
                  "add it to `tools/ci/android_api_known.txt` with the reason.", ""]
        lines += [f"- `{c.api}` (API {c.since}) in `{c.caller}`" for c in mine]
    if theirs:
        lines += ["" if mine else None, "Libraries call these, and they aren't on the known list. Usually it's a library update: check that "
                  "the library looks at the Android version first, then run this with `--update`.", ""]
        lines += [f"- `{c.api}` (API {c.since}) in `{c.caller}`" for c in theirs]
    return "\n".join(line for line in lines if line is not None) + "\n"


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("apk", help="a debug APK: a shrunk one has the app's own names removed")
    parser.add_argument("--api-versions", help="the SDK's api-versions.xml")
    parser.add_argument("--summary", help="also add the result to this file (GitHub's step summary)")
    parser.add_argument("--update", action="store_true", help="accept what the libraries call now")
    options = parser.parse_args(argv)

    with open(options.api_versions or api_versions(), encoding="utf-8") as f:
        api = AndroidApi(f.read())
    with zipfile.ZipFile(options.apk) as apk:
        dexes = [Dex(apk.read(name)) for name in apk.namelist() if re.fullmatch(r"classes\d*\.dex", name)]
    minimum = min_sdk()
    calls = newer_calls(dexes, api, minimum)
    if not calls:
        # The app and its libraries always have some: none means this read the APK wrongly.
        raise SystemExit("Found no newer calls at all: is this the app's debug APK?")
    with open(KNOWN, encoding="utf-8") as f:
        text = f.read()
    if options.update:
        text = updated(text, calls)
        with open(KNOWN, "w", encoding="utf-8", newline="\n") as f:
            f.write(text)
    mine, theirs = problems(calls, *read_known(text))
    result = report(mine, theirs, minimum)
    print(result)
    if options.summary:
        with open(options.summary, "a", encoding="utf-8") as f:
            f.write(result)
    return 1 if mine or theirs else 0


if __name__ == "__main__":
    sys.exit(main())
