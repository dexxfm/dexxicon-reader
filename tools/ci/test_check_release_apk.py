"""python -m unittest discover -s tools/ci"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check_release_apk as check

# Shaped like `apkanalyzer manifest print` output of the 2.4.0 release.
MANIFEST = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.example">
    <application android:name="com.example.App" android:appComponentFactory="androidx.core.app.CoreComponentFactory">
        <meta-data android:name="com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME"
            android:value="com.example.CastOptions" />
        <activity android:name=".MainActivity" />
        <service android:name="com.example.PlaybackService" />
        <receiver android:name="Boot" />
        <provider android:name="androidx.startup.InitializationProvider">
            <meta-data android:name="androidx.emoji2.text.EmojiCompatInitializer" android:value="androidx.startup" />
        </provider>
        <service android:name="com.google.mlkit.common.internal.MlKitComponentDiscoveryService">
            <meta-data android:name="com.google.firebase.components:com.google.mlkit.Registrar"
                android:value="com.google.firebase.components.ComponentRegistrar" />
        </service>
        <service android:name="com.google.android.datatransport.runtime.backends.TransportBackendDiscovery">
            <meta-data android:name="backend:com.google.CctBackendFactory" android:value="cct" />
        </service>
        <meta-data android:name="com.google.android.gms.version" android:value="@ref/0x7f0a0005" />
    </application>
</manifest>
"""

ALL = [
    "com.example.App", "androidx.core.app.CoreComponentFactory", "com.example.CastOptions",
    "com.example.MainActivity", "com.example.PlaybackService", "com.example.Boot",
    "androidx.startup.InitializationProvider", "androidx.emoji2.text.EmojiCompatInitializer",
    "com.google.mlkit.common.internal.MlKitComponentDiscoveryService", "com.google.mlkit.Registrar",
    "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery", "com.google.CctBackendFactory",
]


def listing(classes):
    """`apkanalyzer dex packages --defined-only` lines for these {class: [signatures]}."""
    lines = ["P d 71971\t78309\t12239710\t<TOTAL>", "P d 5\t1171\t12113\tcom.example"]
    for name, signatures in classes.items():
        lines.append(f"C d 1\t1\t85\t{name}")
        lines += [f"M d 1\t1\t40\t{name} {s}" for s in signatures]
    return "\n".join(lines) + "\n"


def intact():
    classes = {name: ["<init>()"] for name in ALL}
    classes["com.google.mlkit.Registrar"] = ["<init>()", "java.util.List getComponents()"]
    return classes


class Manifest(unittest.TestCase):
    def test_finds_every_class_created_by_name(self):
        self.assertEqual(sorted(ALL), sorted(check.needed(MANIFEST)))

    def test_registrars_need_get_components_too(self):
        members, whys = check.needed(MANIFEST)["com.google.mlkit.Registrar"]
        self.assertEqual({"<init>()", "java.util.List getComponents()"}, members)
        self.assertEqual(["component registrar"], whys)

    def test_short_names_take_the_package(self):
        needs = check.needed(MANIFEST)
        self.assertIn("com.example.MainActivity", needs)
        self.assertIn("com.example.Boot", needs)

    def test_resource_values_are_not_classes(self):
        self.assertFalse(any(name.startswith("@") for name in check.needed(MANIFEST)))


class Dex(unittest.TestCase):
    def test_reads_classes_and_methods(self):
        classes = check.defined(listing({"a.B": ["<init>()", "java.util.List a()"]}))
        self.assertEqual({"a.B": {"<init>()", "java.util.List a()"}}, classes)

    def test_a_method_of_an_obfuscated_class_counts_for_that_class(self):
        text = "M d 1\t1\t600\tc74 com.google.CctBackendFactory I(java.lang.String)\n"
        self.assertEqual({"c74": {"com.google.CctBackendFactory I(java.lang.String)"}}, check.defined(text))

    def test_windows_line_ends(self):
        self.assertEqual({"a.B": {"<init>()"}}, check.defined("C d 1\t1\t85\ta.B\r\nM d 1\t1\t40\ta.B <init>()\r\n"))


class Problems(unittest.TestCase):
    def test_nothing_wrong(self):
        self.assertEqual([], check.problems(check.needed(MANIFEST), check.defined(listing(intact()))))

    def test_issue_774_registrar_kept_by_name_only(self):
        classes = intact()
        classes["com.google.mlkit.Registrar"] = ["java.util.List a()"]
        found = check.problems(check.needed(MANIFEST), check.defined(listing(classes)))
        self.assertEqual(["com.google.mlkit.Registrar (component registrar) has lost "
                          "<init>(), java.util.List getComponents()"], found)

    def test_a_removed_class(self):
        classes = intact()
        del classes["com.example.CastOptions"]
        found = check.problems(check.needed(MANIFEST), check.defined(listing(classes)))
        self.assertEqual(["com.example.CastOptions (Cast options provider) is not in the APK"], found)

    def test_a_component_without_its_constructor(self):
        classes = intact()
        classes["com.example.PlaybackService"] = []
        found = check.problems(check.needed(MANIFEST), check.defined(listing(classes)))
        self.assertEqual(["com.example.PlaybackService (service) has lost <init>()"], found)


if __name__ == "__main__":
    unittest.main()
