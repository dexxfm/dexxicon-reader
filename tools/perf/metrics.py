"""What release_check.py and iphone_check.py measure, and what counts as too slow or too big
(issues #710 and #740).

Nothing here needs a device, so it's all covered by test_metrics.py.
"""
from __future__ import annotations  # The Mac's own Python is 3.9.

import json
import os
import statistics
import zipfile
import zlib
from dataclasses import dataclass


@dataclass(frozen=True)
class Metric:
    key: str
    label: str
    unit: str
    group: str  # What has to run again to measure it once more; "build" for the sizes.
    percent: float  # How much worse than the last release is still a pass: a share of it...
    extra: float  # ...plus this much, so that small numbers aren't failed over noise.

    def limit(self, before):
        return before * (1 + self.percent / 100) + self.extra

    def floor(self, before):
        """Below this, the change is more than noise in the other direction."""
        return before * (1 - self.percent / 100) - self.extra


KINDS = ("EPUB", "PDF", "Comic", "Audiobook")
READERS = ("EPUB", "PDF", "Comic")

# Why these tolerances: docs/dev/performance.md, "Before a release".
METRICS = (
    Metric("apk_mb", "App size (all processors)", "MB", "build", 1, 0.1),
    Metric("download_mb", "Download for a phone, about", "MB", "build", 1, 0.1),
    Metric("start_cold", "Start, cold", "ms", "start", 20, 40),
    Metric("start_warm", "Start, warm", "ms", "start", 20, 40),
    *(Metric(f"open_{kind}_{where}".lower(), f"Open: {kind}, {said}", "ms", kind, 25, 50)
      for kind in KINDS for where, said in (("offline", "downloaded"), ("online", "from the server"))),
    *(Metric(f"frame_{kind}".lower(), f"Turning pages: {kind}, work per frame", "ms", kind, 15, 1) for kind in READERS),
    Metric("frame_library", "Scrolling the Library, work per frame", "ms", "start", 15, 1),
    *(Metric(f"stall_{kind}".lower(), f"Turning pages: {kind}, longest holdups", "ms", kind, 25, 4) for kind in READERS),
    Metric("stall_library", "Scrolling the Library, longest holdups", "ms", "start", 25, 4),
    *(Metric(f"memory_{kind}".lower(), f"Memory reading: {kind}", "MB", kind, 10, 15) for kind in READERS),
    Metric("memory_library", "Memory in the Library", "MB", "start", 10, 15),
)
BY_KEY = {m.key: m for m in METRICS}
GROUPS = ("start", *KINDS)

# The same on iPhone, as far as a simulator can measure it: it has no frame times, so turning pages
# is judged by the processor time it takes. Not for PDF: iOS reads the text off every page it shows,
# which a simulator does on the processor, and that's nearly all of what would be measured.
IPHONE_METRICS = (
    Metric("app_mb", "App size", "MB", "build", 1, 0.1),
    Metric("download_mb", "Download, about", "MB", "build", 1, 0.1),
    Metric("start_cold", "Start", "ms", "start", 20, 100),
    *(m for m in METRICS if m.key.startswith("open_")),
    *(Metric(f"work_{kind}".lower(), f"Turning pages: {kind}, processor time", "ms", kind, 10, 50) for kind in ("EPUB", "Comic")),
    Metric("work_library", "Scrolling the Library, processor time", "ms", "start", 10, 50),
    *(m for m in METRICS if m.key.startswith("memory_")),
)
IPHONE_KEYS = {m.key for m in IPHONE_METRICS}


# ---- Reading the results ----------------------------------------------------------------------

def percentile(values, share):
    """The value that [share] of [values] are at or below, taken from the values themselves."""
    ordered = sorted(values)
    return ordered[min(len(ordered) - 1, max(0, -(-len(ordered) * share // 100) - 1))]


def _runs(metrics, *names):
    for name in names:
        if name in metrics:
            return metrics[name]["runs"]
    return []


def samples(benchmark_data):
    """{metric key: one number per run of the benchmark} from a Macrobenchmark result file."""
    found = {}
    for bench in benchmark_data.get("benchmarks", ()):
        name, metrics = bench["name"], bench.get("metrics", {})
        if name in ("coldStart", "warmStart"):
            found["start_" + name[:4]] = _runs(metrics, "timeToInitialDisplayMs")
        elif name.startswith("open["):
            _, kind, where = name[5:-1].split(" ")  # "open[Perf EPUB offline]"
            found[f"open_{kind}_{where}".lower()] = _runs(metrics, "OpenBookSumMs", "OpenBookMs")
        elif name in ("epub", "pdf", "comic", "library"):
            frames = bench.get("sampledMetrics", {})
            main, draw = (frames.get(key, {}).get("runs", []) for key in ("frameMainMs", "frameDrawMs"))
            found["frame_" + name] = [(sum(m) + sum(d)) / len(d) for m, d in zip(main, draw) if d]
            found["stall_" + name] = [percentile(m, 99) for m in main if m]
            found["memory_" + name] = [kb / 1024 for kb in _runs(metrics, "memoryRssAnonMaxKb")]
    return {key: runs for key, runs in found.items() if runs}


def iphone_samples(test_results):
    """As [samples], from `xcresulttool get test-results metrics`."""
    found = {}
    for test in test_results:
        suite, _, name = test["testIdentifier"].removesuffix("()").partition("/test")
        kinds = {metric["identifier"]: metric["measurements"] for run in test["testRuns"] for metric in run["metrics"]}

        def runs(ending, scale):
            return next(([value * scale for value in values] for key, values in kinds.items() if key.endswith(ending)), [])

        if suite == "StartTests":
            found["start_cold"] = runs("ApplicationLaunch-AppLaunch.duration", 1000)
        elif suite == "OpenBookTests":
            where = "offline" if name.endswith("Offline") else "online"
            found[f"open_{name[:-len(where)]}_{where}".lower()] = runs("-OpenBook.duration", 1000)
        elif suite == "ReadingTests":
            if f"work_{name}".lower() in IPHONE_KEYS:
                found[f"work_{name}".lower()] = runs(".time", 1000)
            found[f"memory_{name}".lower()] = runs(".physical_peak", 1 / 1024)
    return {key: values for key, values in found.items() if values}


def medians(sampled):
    return {key: statistics.median(runs) for key, runs in sampled.items()}


def sizes(apk):
    """The APK's size, and about what Google Play sends to a phone: one processor's code, compressed."""
    whole = download = 0
    with open(apk, "rb") as f:
        whole = f.seek(0, 2)
    with zipfile.ZipFile(apk) as z:
        for item in z.infolist():
            if item.filename.startswith("lib/") and not item.filename.startswith("lib/arm64-v8a/"):
                continue
            stored = item.compress_type == zipfile.ZIP_STORED
            download += len(zlib.compress(z.read(item), 9)) if stored else item.compress_size
    return {"apk_mb": whole / 1e6, "download_mb": download / 1e6}


def app_sizes(app):
    """The size of an .app folder, and about what the App Store sends: the same, compressed."""
    whole = download = 0
    for folder, _, names in os.walk(app):
        for name in names:
            with open(os.path.join(folder, name), "rb") as f:
                data = f.read()
            whole += len(data)
            download += len(zlib.compress(data, 6))
    return {"app_mb": whole / 1e6, "download_mb": download / 1e6}


# ---- Comparing --------------------------------------------------------------------------------

PASS, FAIL, BETTER, NEW, MISSING = "pass", "FAIL", "better", "new", "MISSING"


@dataclass(frozen=True)
class Verdict:
    metric: Metric
    before: float | None
    now: float | None
    result: str

    @property
    def failed(self):
        return self.result in (FAIL, MISSING)


def judge(metric, before, now):
    if now is None:
        result = MISSING
    elif before is None:
        result = NEW
    elif now > metric.limit(before):
        result = FAIL
    elif now < metric.floor(before):
        result = BETTER
    else:
        result = PASS
    return Verdict(metric, before, now, result)


def compare(baseline, measured, groups=GROUPS, wanted=METRICS):
    """A verdict for every [wanted] metric of the [groups] that ran (and the sizes), in a fixed order."""
    return [judge(m, baseline.get(m.key), measured.get(m.key)) for m in wanted if m.group in (*groups, "build")]


def groups_to_repeat(verdicts):
    """A failed timing is measured again before it counts; a size can't come out differently."""
    failed = {v.metric.group for v in verdicts if v.failed}
    return [g for g in GROUPS if g in failed]


def better_of(first, second):
    """The lower of two measurements of each metric: only something slow both times is a failure."""
    return {key: min(values) for key in {*first, *second} if (values := [d[key] for d in (first, second) if key in d])}


def table(verdicts):
    def number(value, unit):
        return "-" if value is None else f"{value:.1f} {unit}" if unit == "MB" or value < 100 else f"{value:.0f} {unit}"

    rows = [("", "Last release", "Now", "Change", "Limit", "Result")]
    for v in verdicts:
        unit = v.metric.unit
        change = f"{(v.now / v.before - 1) * 100:+.0f}%" if v.before and v.now is not None else "-"
        limit = number(v.metric.limit(v.before), unit) if v.before is not None else "-"
        rows.append((v.metric.label, number(v.before, unit), number(v.now, unit), change, limit, v.result))
    widths = [max(len(row[i]) for row in rows) for i in range(len(rows[0]))]
    lines = ["  ".join(cell.ljust(w) if i in (0, 5) else cell.rjust(w) for i, (cell, w) in enumerate(zip(row, widths))).rstrip()
             for row in rows]
    return "\n".join([lines[0], "-" * len(lines[0]), *lines[1:]])


# ---- The stored numbers -----------------------------------------------------------------------

def new_baseline(version, date, measured_on, passes, provisional=False, wanted=METRICS):
    """The numbers to store: the middle of each metric's passes, and the passes themselves."""
    values = {}
    for metric in wanted:
        got = [p[metric.key] for p in passes if metric.key in p]
        if len(got) != len(passes):
            raise ValueError(f"not measured every time: {metric.label}")
        values[metric.key] = {"value": round(statistics.median(got), 2), "passes": [round(v, 2) for v in got]}
    return {"version": version, "date": date, "provisional": provisional, "measured_on": measured_on, "metrics": values}


def baseline_values(baseline):
    return {key: entry["value"] for key, entry in baseline["metrics"].items()}


def load(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def save(path, baseline):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(baseline, f, indent=2)
        f.write("\n")
