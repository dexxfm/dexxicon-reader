"""python -m unittest discover -s tools/ci"""
import os
import struct
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check_android_api as check

# Shaped like the SDK's api-versions.xml.
API = check.AndroidApi("""<api version="3">
  <class name="java/lang/Object" since="1"><method name="&lt;init>()V"/></class>
  <class name="android/content/Context" since="1">
    <extends name="java/lang/Object"/>
    <method name="getDisplay()Landroid/view/Display;" since="30"/>
    <method name="getString(I)Ljava/lang/String;"/>
  </class>
  <class name="android/app/Activity" since="1"><extends name="android/content/Context"/></class>
  <class name="android/graphics/pdf/PdfRenderer$Page" since="21">
    <method name="close()V"/>
    <method name="getTextContents()Ljava/util/List;" since="35"/>
    <method name="render(Landroid/graphics/Bitmap;I)V"/>
    <method name="render(Landroid/graphics/Bitmap;Landroid/graphics/pdf/RenderParams;)V" since="35"/>
  </class>
  <class name="android/graphics/pdf/PdfRendererPreV" since="35" sdks="31:13,0:35"><method name="close()V"/></class>
  <class name="android/os/Build$VERSION" since="1"><field name="SDK_INT" since="4"/></class>
  <class name="android/os/ext/SdkExtensions" since="30"><method name="getExtensionVersion(I)I"/></class>
</api>""")

PAGE = "Landroid/graphics/pdf/PdfRenderer$Page;"
TEXT = (PAGE, ("getTextContents", ""))
SDK_INT = ("Landroid/os/Build$VERSION;", "SDK_INT")


class FakeDex:
    """Classes as {descriptor: (parents, {method: [what it uses]})}; a use is (owner, (name, arguments)) or (owner, field)."""

    def __init__(self, classes):
        self.methods, self.fields, self._classes, self._uses = [], [], [], []
        for owner, (parents, functions) in classes.items():
            found = []
            for name, uses in functions.items():
                calls = {self._index(self.methods, u) for u in uses if isinstance(u[1], tuple)}
                fields = {self._index(self.fields, u) for u in uses if not isinstance(u[1], tuple)}
                self._uses.append((calls, fields))
                found.append((self._index(self.methods, (owner, (name, ""))), len(self._uses)))
            self._classes.append((owner, parents, found))

    @staticmethod
    def _index(items, item):
        if item not in items:
            items.append(item)
        return items.index(item)

    def method(self, i):
        return self.methods[i]

    def field(self, i):
        return self.fields[i]

    def classes(self):
        return iter(self._classes)

    def uses(self, code):
        return self._uses[code - 1]


def calls(*classes):
    return check.newer_calls([FakeDex(c) for c in classes], API, 29)


class Versions(unittest.TestCase):
    def test_a_function_newer_than_its_class(self):
        self.assertEqual(35, API.since("android.graphics.pdf.PdfRenderer.Page", ("getTextContents", "")))
        self.assertEqual(21, API.since("android.graphics.pdf.PdfRenderer.Page", ("close", "")))

    def test_two_functions_of_one_name_are_told_apart(self):
        page = "android.graphics.pdf.PdfRenderer.Page"
        self.assertEqual(21, API.since(page, ("render", "android.graphics.Bitmap,int")))
        self.assertEqual(35, API.since(page, ("render", "android.graphics.Bitmap,android.graphics.pdf.RenderParams")))

    def test_an_inherited_function(self):
        self.assertEqual(30, API.since("android.app.Activity", ("getDisplay", "")))

    def test_everything_in_a_newer_class_is_newer(self):
        self.assertEqual(35, API.since("android.graphics.pdf.PdfRendererPreV", ("close", "")))

    def test_unknown(self):
        self.assertIsNone(API.since("com.example.Mine", ("close", "")))


class Calls(unittest.TestCase):
    def test_the_pdf_crash(self):
        found = calls({"Lnet/dexxicon/PdfPageText;": (["Ljava/lang/Object;"], {"text": [TEXT]})})
        self.assertEqual(
            {check.Call("net.dexxicon.PdfPageText.text", "android.graphics.pdf.PdfRenderer.Page.getTextContents", 35, False)}, found)
        self.assertEqual(1, len(check.problems(found, {}, set())[0]))

    def test_a_version_check_in_the_same_function(self):
        found = calls({"Lnet/dexxicon/A;": ([], {"text": [TEXT, SDK_INT]})})
        self.assertTrue(all(c.checked for c in found))
        self.assertEqual(([], []), check.problems(found, {}, set()))

    def test_an_extension_check_counts_too(self):
        extensions = ("Landroid/os/ext/SdkExtensions;", ("getExtensionVersion", "int"))
        found = calls({"Lnet/dexxicon/A;": ([], {"text": [TEXT, extensions]})})
        self.assertTrue(all(c.checked for c in found))

    def test_a_check_in_another_function_does_not_count(self):
        found = calls({"Lnet/dexxicon/A;": ([], {"text": [TEXT], "supported": [SDK_INT]})})
        self.assertEqual([False], [c.checked for c in found])

    def test_older_functions_are_left_alone(self):
        self.assertEqual(set(), calls({"Lnet/dexxicon/A;": ([], {"text": [(PAGE, ("close", ""))]})}))

    def test_a_framework_function_called_on_the_apps_own_class(self):
        found = calls(
            {"Lnet/dexxicon/MainActivity;": (["Landroidx/Base;"], {"show": [("Lnet/dexxicon/MainActivity;", ("getDisplay", ""))]})},
            {"Landroidx/Base;": (["Landroid/app/Activity;"], {})},
        )
        self.assertEqual({"android.content.Context.getDisplay", "android.app.Activity.getDisplay"} & {c.api for c in found}, {c.api for c in found})
        self.assertEqual(1, len(found))

    def test_the_apps_own_function_of_the_same_name(self):
        mine = ("Lnet/dexxicon/MainActivity;", ("getDisplay", ""))
        self.assertEqual(set(), calls({"Lnet/dexxicon/MainActivity;": (["Landroid/app/Activity;"], {"getDisplay": [], "show": [mine]})}))


class KnownList(unittest.TestCase):
    LIST = """# A comment.
ours net.dexxicon.pdf.Texts made on Android 15 only

library androidx.core.view android.view.View.old
"""

    def call(self, caller, api="android.view.View.f", checked=False):
        return check.Call(caller, api, 31, checked)

    def test_a_known_class_covers_its_lambdas(self):
        ours, libraries = check.read_known(self.LIST)
        found = [self.call("net.dexxicon.pdf.Texts.text"), self.call("net.dexxicon.pdf.Texts$text$1.invoke")]
        self.assertEqual(([], []), check.problems(found, ours, libraries))
        self.assertEqual(1, len(check.problems([self.call("net.dexxicon.pdf.Other.text")], ours, libraries)[0]))

    def test_only_a_librarys_new_calls_are_problems(self):
        known = self.call("androidx.core.view.X$Api30.a", "android.view.View.old")
        new = self.call("androidx.core.view.Y.b", "android.view.View.new")
        self.assertEqual(([], [new]), check.problems([known, new], *check.read_known(self.LIST)))

    def test_a_librarys_renamed_class_is_still_known(self):
        a, b = "com.google.android.gms.internal.cast.zza.a", "com.google.android.gms.internal.cast.zzq.b"
        self.assertEqual(check.library_of(a), check.library_of(b))

    def test_a_package_with_a_dollar_in_it(self):
        self.assertEqual("j$.util.concurrent", check.library_of("j$.util.concurrent.Flow$Publisher$Wrapper.subscribe"))

    def test_update_replaces_the_library_lines_only(self):
        text = check.updated(self.LIST, [self.call("okio.A.b", "java.lang.X.f"), self.call("okio.A.c", "java.lang.X.g", True),
                                         self.call("net.dexxicon.A.b")])
        self.assertIn("ours net.dexxicon.pdf.Texts made on Android 15 only\n", text)
        self.assertTrue(text.endswith("library okio java.lang.X.f\n"))
        self.assertEqual(1, text.count("library "))
        self.assertEqual(text, check.updated(text, [self.call("okio.A.b", "java.lang.X.f")]))

    def test_a_class_needs_a_reason(self):
        with self.assertRaises(SystemExit):
            check.read_known("ours net.dexxicon.pdf.Texts\n")

    def test_the_real_list_reads(self):
        with open(check.KNOWN, encoding="utf-8") as f:
            ours, libraries = check.read_known(f.read())
        self.assertTrue(ours and libraries)


class Code(unittest.TestCase):
    def uses(self, *units):
        dex = check.Dex.__new__(check.Dex)
        dex.b = b"\0" * 12 + struct.pack("<I", len(units)) + struct.pack("<%dH" % len(units), *units)
        return dex.uses(0)

    def test_calls_and_fields(self):
        # sget v0, field 7; invoke-virtual {v0}, method 9; const-wide (5 units) holding what looks like a call; return-void
        self.assertEqual(({9}, {7}), self.uses(0x0060, 7, 0x106E, 9, 0, 0x0018, 0x106E, 5, 0, 0, 0x000E))

    def test_a_switchs_data_is_not_code(self):
        # packed-switch data with one target, then invoke-static {}, method 3
        self.assertEqual(({3}, set()), self.uses(0x0100, 1, 0x006E, 4, 0, 0, 0x0071, 3, 0))


class Names(unittest.TestCase):
    def test_descriptors(self):
        self.assertEqual("android.view.View.OnClickListener[]", check.java_name("[Landroid/view/View$OnClickListener;"))
        self.assertEqual(["[I", "Ljava/lang/String;", "J"], check.split_descriptors("[ILjava/lang/String;J"))


if __name__ == "__main__":
    unittest.main()
