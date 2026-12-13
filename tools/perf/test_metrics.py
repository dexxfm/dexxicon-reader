"""python -m unittest discover -s tools/perf"""
import os
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import iphone_check
import metrics
import release_check

# Every metric at 100, which makes the limits easy to see.
LAST = {m.key: 100.0 for m in metrics.METRICS}


def result_file(name, measured, sampled=None):
    return {"benchmarks": [{"name": name, "metrics": {k: {"runs": v} for k, v in measured.items()},
                            "sampledMetrics": {k: {"runs": v} for k, v in (sampled or {}).items()}}]}


class Reading(unittest.TestCase):
    def test_start_and_opening_times(self):
        self.assertEqual({"start_cold": [500, 520]}, metrics.samples(result_file("coldStart", {"timeToInitialDisplayMs": [500, 520]})))
        self.assertEqual({"open_epub_offline": [400]}, metrics.samples(
            result_file("open[Perf EPUB offline]", {"OpenBookSumMs": [400], "OpenBook.pageSumMs": [90]})))

    def test_frames_and_memory(self):
        frames = {"frameMainMs": [[1.0] * 98 + [40.0, 50.0], [2.0] * 100], "frameDrawMs": [[3.0] * 50, [4.0] * 100]}
        got = metrics.samples(result_file("comic", {"memoryRssAnonMaxKb": [204800, 102400]}, frames))
        # Work per frame drawn: (188 + 150) / 50 and (200 + 400) / 100.
        self.assertEqual({"frame_comic": [6.76, 6.0], "stall_comic": [40.0, 2.0], "memory_comic": [200, 100]}, got)

    def test_a_benchmark_without_results_is_left_out(self):
        self.assertEqual({}, metrics.samples(result_file("pdf", {}, {})))
        self.assertEqual({}, metrics.samples({}))

    def test_every_result_has_a_metric(self):
        names = ["coldStart", "warmStart", "library", *(k.lower() for k in metrics.READERS),
                 *(f"open[Perf {k} {w}]" for k in metrics.KINDS for w in ("offline", "online"))]
        keys = set()
        for name in names:
            keys |= metrics.samples(result_file(name, {"timeToInitialDisplayMs": [1], "OpenBookSumMs": [1], "memoryRssAnonMaxKb": [1]},
                                                {"frameMainMs": [[1]], "frameDrawMs": [[1]]})).keys()
        self.assertEqual({m.key for m in metrics.METRICS if m.group != "build"}, keys)

    def test_the_middle_run_counts_not_the_slowest(self):
        self.assertEqual({"a": 340}, metrics.medians({"a": [340, 930, 335, 338, 341]}))

    def test_percentile(self):
        self.assertEqual(7, metrics.percentile([7], 95))
        self.assertEqual(19, metrics.percentile(range(1, 21), 95))

    def test_download_counts_one_processor_and_compresses(self):
        with tempfile.TemporaryDirectory() as folder:
            apk = os.path.join(folder, "a.apk")
            with zipfile.ZipFile(apk, "w") as z:
                for processor in ("arm64-v8a", "x86_64"):
                    z.writestr(f"lib/{processor}/libx.so", os.urandom(500_000))
                z.writestr("resources.arsc", bytes(1_000_000))
            got = metrics.sizes(apk)
        self.assertAlmostEqual(2.0, got["apk_mb"], places=2)
        self.assertAlmostEqual(0.5, got["download_mb"], places=2)


def xctest(identifier, measured):
    return {"testIdentifier": identifier, "testRuns": [{"metrics": [
        {"identifier": "com.apple.dt.XCTMetric_" + key, "measurements": values} for key, values in measured.items()]}]}


class ReadingIphone(unittest.TestCase):
    everything = {"ApplicationLaunch-AppLaunch.duration": [1.0], "OSSignpost-OpenBook.duration": [1.0],
                  f"CPU-{iphone_check.APP_ID}.time": [1.0], f"Memory-{iphone_check.APP_ID}.physical_peak": [1.0]}

    def test_times_are_in_milliseconds_and_memory_in_megabytes(self):
        got = metrics.iphone_samples([
            xctest("StartTests/testColdStart()", {"ApplicationLaunch-AppLaunch.duration": [1.5, 1.25]}),
            xctest("OpenBookTests/testComicOnline()", {"OSSignpost-OpenBook.duration": [0.5]}),
            xctest("ReadingTests/testLibrary()", {
                f"CPU-{iphone_check.APP_ID}.time": [2.0], f"CPU-{iphone_check.APP_ID}.cycles": [9.0],
                f"Memory-{iphone_check.APP_ID}.physical": [4.0], f"Memory-{iphone_check.APP_ID}.physical_peak": [2048.0]})])
        self.assertEqual({"start_cold": [1500, 1250], "open_comic_online": [500], "work_library": [2000], "memory_library": [2]}, got)

    def test_a_test_that_failed_is_left_out(self):
        self.assertEqual({}, metrics.iphone_samples([xctest("OpenBookTests/testPDFOffline()", {})]))
        self.assertEqual({}, metrics.iphone_samples([]))

    def test_every_metric_has_a_test_in_its_group(self):
        for group in metrics.GROUPS:
            keys = metrics.iphone_samples([xctest(test + "()", self.everything) for test in iphone_check.tests_of(group)]).keys()
            self.assertEqual({m.key for m in metrics.IPHONE_METRICS if m.group == group}, keys)

    def test_the_tests_exist(self):
        with open(os.path.join(iphone_check.HERE, "iphone", "PerfTests", "PerfTests.swift"), encoding="utf-8") as f:
            swift = f.read()
        for group in metrics.GROUPS:
            for test in iphone_check.tests_of(group):
                suite, name = test.split("/")
                self.assertIn(f"func {name}()", swift.split(f"class {suite}:")[1].split("\nfinal class ")[0])

    def test_the_size_counts_every_file(self):
        with tempfile.TemporaryDirectory() as folder:
            os.makedirs(os.path.join(folder, "Frameworks"))
            for name, data in (("app", os.urandom(500_000)), ("Frameworks/font", bytes(1_000_000))):
                with open(os.path.join(folder, name), "wb") as f:
                    f.write(data)
            got = metrics.app_sizes(folder)
        self.assertAlmostEqual(1.5, got["app_mb"], places=2)
        self.assertAlmostEqual(0.5, got["download_mb"], places=2)


class Judging(unittest.TestCase):
    metric = metrics.Metric("k", "K", "ms", "start", percent=10, extra=20)  # 100 may become 130.

    def test_verdicts(self):
        for now, expected in ((100, "pass"), (130, "pass"), (130.1, "FAIL"), (70, "pass"), (69, "better"), (None, "MISSING")):
            self.assertEqual(expected, metrics.judge(self.metric, 100, now).result, now)

    def test_a_metric_the_last_release_lacks_cannot_fail(self):
        self.assertEqual("new", metrics.judge(self.metric, None, 900).result)
        self.assertFalse(metrics.judge(self.metric, None, 900).failed)

    def test_not_measured_is_a_failure(self):
        self.assertTrue(metrics.judge(self.metric, 100, None).failed)
        self.assertTrue(metrics.judge(self.metric, None, None).failed)

    def test_only_the_groups_that_ran_are_compared(self):
        got = metrics.compare(LAST, LAST, ("Comic",))
        self.assertEqual({"build", "Comic"}, {v.metric.group for v in got})
        self.assertEqual(len(metrics.METRICS), len(metrics.compare(LAST, LAST)))

    def test_slow_groups_are_measured_again_but_sizes_are_not(self):
        verdicts = metrics.compare(LAST, {**LAST, "apk_mb": 200, "open_pdf_online": 900, "start_cold": 900})
        self.assertEqual(["start", "PDF"], metrics.groups_to_repeat(verdicts))

    def test_slow_once_is_not_a_failure_slow_twice_is(self):
        once = metrics.better_of({"start_cold": 900, "start_warm": 900}, {"start_cold": 101, "start_warm": 890})
        results = {v.metric.key: v.result for v in metrics.compare(LAST, {**LAST, **once})}
        self.assertEqual(("pass", "FAIL"), (results["start_cold"], results["start_warm"]))

    def test_the_table_shows_every_metric(self):
        text = metrics.table(metrics.compare(LAST, {**LAST, "start_cold": 500}))
        self.assertEqual(len(metrics.METRICS) + 2, len(text.splitlines()))
        self.assertRegex(text, r"Start, cold +100 ms +500 ms +\+400% +160 ms +FAIL")


class Storing(unittest.TestCase):
    def test_the_middle_of_the_passes_is_stored(self):
        second = {**LAST, "start_cold": 120.0}
        stored = metrics.new_baseline("9.9.9", "2026-01-01", {}, [LAST, second])
        self.assertEqual({"value": 110.0, "passes": [100.0, 120.0]}, stored["metrics"]["start_cold"])
        self.assertEqual(LAST.keys(), metrics.baseline_values(stored).keys())

    def test_an_incomplete_measurement_is_not_stored(self):
        with self.assertRaisesRegex(ValueError, "Start, cold"):
            metrics.new_baseline("9.9.9", "", {}, [{k: v for k, v in LAST.items() if k != "start_cold"}])

    def test_the_file_in_the_repo_has_every_metric(self):
        self.assertEqual(metrics.BY_KEY.keys(), metrics.load(release_check.BASELINE)["metrics"].keys())


    def test_the_iphone_file_in_the_repo_has_every_metric(self):
        stored = metrics.load(iphone_check.BASELINE)["metrics"]
        self.assertEqual({m.key for m in metrics.IPHONE_METRICS}, stored.keys())


class Options(unittest.TestCase):
    def test_iphone_takes_the_same_groups(self):
        self.assertEqual(metrics.GROUPS, iphone_check.options([]).groups)
        self.assertEqual(("start", "PDF"), iphone_check.options(["--only", "PDF,start"]).groups)

    def test_groups(self):
        self.assertEqual(metrics.GROUPS, release_check.options(["--avd", "a"]).groups)
        self.assertEqual(("start", "PDF"), release_check.options(["--avd", "a", "--only", "PDF,start"]).groups)

    def test_every_group_has_tests(self):
        for group in metrics.GROUPS:
            tests, only = release_check.tests_of(group)
            self.assertTrue(tests)
            self.assertEqual(None if group == "start" else group, only)


if __name__ == "__main__":
    unittest.main()
