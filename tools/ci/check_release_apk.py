"""Checks a shrunk (R8) release APK for classes that are created by name but lost what that needs.

issue #778 — the PR checks build only the debug app, which R8 doesn't shrink, so R8 problems showed
up only after a release:

  - #456: the release build failed outright (a missing -dontwarn rule). Building it finds that.
  - #774: the build worked, but R8 kept ML Kit's "registrar" classes by name only and dropped their
    constructors and getComponents(). ML Kit creates them by reflection from names in the manifest,
    so the first translation crashed. Nothing fails at build time; this check finds it.

Android and several libraries create classes from names written in the merged manifest. This lists
those names and checks, in the APK's own code, that each class is still there with what the caller
needs (a no-argument constructor, and for registrars getComponents()).

    python3 tools/ci/check_release_apk.py app/build/outputs/apk/release/app-arm64-v8a-release.apk

It runs apkanalyzer from the Android SDK (ANDROID_HOME, ANDROID_SDK_ROOT, or the usual Windows
place); --apkanalyzer gives its path. Exit code 1 means a problem was found. Tests:
python -m unittest discover -s tools/ci
"""
import argparse
import os
import re
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET

ANDROID = "{http://schemas.android.com/apk/res/android}"
NO_ARGS = "<init>()"
GET_COMPONENTS = "java.util.List getComponents()"

# Manifest elements Android itself creates with a no-argument constructor.
COMPONENTS = ("activity", "service", "receiver", "provider")
APPLICATION_ATTRIBUTES = ("name", "appComponentFactory", "backupAgent")
REGISTRAR_PREFIX = "com.google.firebase.components:"
REGISTRAR_VALUE = "com.google.firebase.components.ComponentRegistrar"
BACKEND_PREFIX = "backend:"
CAST_OPTIONS = "com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME"

DEX_LINE = re.compile(r"^([PCMF]) ([dr]) \d+\s+\d+\s+\d+\s+(.*)$")


def full_name(name, package):
    """A manifest class name as Java sees it: ".Foo" and "Foo" are short for package.Foo."""
    if name.startswith("."):
        return package + name
    if "." not in name:
        return package + "." + name
    return name


def needed(manifest_xml):
    """{class name: (what it needs, why)} for every class the manifest has created by name."""
    root = ET.fromstring(manifest_xml)
    package = root.get("package", "")
    found = {}

    def need(name, members, why):
        if not name or name.startswith("@"):
            return
        name = full_name(name, package)
        have, whys = found.get(name, (set(), []))
        found[name] = (have | set(members), whys + [why])

    application = root.find("application")
    if application is not None:
        for attribute in APPLICATION_ATTRIBUTES:
            need(application.get(ANDROID + attribute), [NO_ARGS], "application " + attribute)
        for tag in COMPONENTS:
            for element in application.iter(tag):
                need(element.get(ANDROID + "name"), [NO_ARGS], tag)

    for meta in root.iter("meta-data"):
        name, value = meta.get(ANDROID + "name") or "", meta.get(ANDROID + "value") or ""
        if value == REGISTRAR_VALUE and name.startswith(REGISTRAR_PREFIX):
            # Firebase/ML Kit: ComponentDiscovery creates it, then calls getComponents() (#774).
            need(name[len(REGISTRAR_PREFIX):], [NO_ARGS, GET_COMPONENTS], "component registrar")
        elif value == "androidx.startup":
            need(name, [NO_ARGS], "androidx.startup initializer")
        elif name.startswith(BACKEND_PREFIX):
            need(name[len(BACKEND_PREFIX):], [NO_ARGS], "data transport backend")
        elif name == CAST_OPTIONS:
            need(value, [NO_ARGS], "Cast options provider")
    return found


def defined(dex_listing):
    """{class name: set of method signatures} from `apkanalyzer dex packages --defined-only`."""
    classes = {}
    for line in dex_listing.splitlines():
        match = DEX_LINE.match(line.strip("\r"))
        if not match or match.group(2) != "d":
            continue
        kind, rest = match.group(1), match.group(3)
        if kind == "C":
            classes.setdefault(rest, set())
        elif kind == "M":
            owner, _, signature = rest.partition(" ")
            classes.setdefault(owner, set()).add(signature)
    return classes


def problems(needs, classes):
    """One line per class that's missing, or lost something it needs."""
    found = []
    for name in sorted(needs):
        members, whys = needs[name]
        why = ", ".join(sorted(set(whys)))
        if name not in classes:
            found.append(f"{name} ({why}) is not in the APK")
            continue
        missing = sorted(m for m in members if m not in classes[name])
        if missing:
            found.append(f"{name} ({why}) has lost {', '.join(missing)}")
    return found


def apkanalyzer_path(given):
    if given:
        return given
    tool = "apkanalyzer.bat" if os.name == "nt" else "apkanalyzer"
    homes = [os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT")]
    if os.environ.get("LOCALAPPDATA"):
        homes.append(os.path.join(os.environ["LOCALAPPDATA"], "Android", "Sdk"))
    for home in filter(None, homes):
        path = os.path.join(home, "cmdline-tools", "latest", "bin", tool)
        if os.path.isfile(path):
            return path
    return shutil.which(tool) or sys.exit("apkanalyzer not found: set ANDROID_HOME or pass --apkanalyzer")


def run(tool, *args):
    result = subprocess.run([tool, *args], capture_output=True, text=True, encoding="utf-8")
    if result.returncode != 0:
        sys.exit(f"apkanalyzer {' '.join(args[:2])} failed:\n{result.stderr or result.stdout}")
    return result.stdout


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("apk")
    parser.add_argument("--apkanalyzer", help="path to apkanalyzer")
    parser.add_argument("--summary", help="append a Markdown summary to this file (GitHub step summary)")
    args = parser.parse_args(argv)

    tool = apkanalyzer_path(args.apkanalyzer)
    needs = needed(run(tool, "manifest", "print", args.apk))
    classes = defined(run(tool, "dex", "packages", "--defined-only", args.apk))
    found = problems(needs, classes)

    if found:
        lines = [f"### Shrunk release check: {len(found)} problem(s) in {len(needs)} classes created by name", ""]
        lines += [f"- {p}" for p in found]
        lines += ["", "R8 removed or renamed what reflection needs. Add a -keep rule in app/proguard-rules.pro "
                      "(see issue #774)."]
        for p in found:
            print(f"::error::Shrunk release: {p}")
    else:
        lines = [f"### Shrunk release check: all {len(needs)} classes created by name are intact"]
    print("\n".join(lines))
    if args.summary:
        with open(args.summary, "a", encoding="utf-8") as out:
            out.write("\n".join(lines) + "\n")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
