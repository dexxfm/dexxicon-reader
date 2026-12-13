"""Checks the app's speed, smoothness, memory and size before a release (issue #710).

    python tools/perf/release_check.py --avd <emulator name>

It builds the app as it's released, starts the stand-in server and the emulator, measures, and
prints a pass or fail for each metric against the last release's numbers (baseline.json). Exit
code: 0 everything passed, 1 something failed, 2 it couldn't run. Takes about 40 minutes.

After a release, store its numbers for the next one:

    python tools/perf/release_check.py --avd <emulator name> --record 2.3.0

Only the emulator named here is used. It is started read-only, so nothing done in it is kept, and
it must not be running already. The app is only ever given the stand-in server's address.

Python's standard library only. Needs the Android SDK and JAVA_HOME; docs/dev/performance.md has
more. The steps, and what counts as a failure, are in metrics.py.
"""
import argparse
import datetime
import glob
import os
import platform
import re
import socket
import subprocess
import sys
import time
import urllib.request

import metrics

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
BASELINE = os.path.join(HERE, "baseline.json")

APP = "com.dexxfm.dexxicon_reader"
TESTS = "net.dexxicon.reader.baselineprofile"
APP_APK = "app/build/outputs/apk/benchmarkRelease/app-benchmarkRelease.apk"
TEST_APK = "baselineprofile/build/outputs/apk/benchmarkRelease/baselineprofile-benchmarkRelease.apk"
RESULTS = f"/sdcard/Android/media/{TESTS}/out"

# The same every time, or the numbers can't be compared: a home connection, and a phone's screen.
NETWORK = ("--latency-ms", "60", "--mbit", "40")
SCREEN, DENSITY = "1080x2340", "420"
EMULATOR = ("-read-only", "-no-snapshot", "-no-boot-anim", "-no-audio", "-no-window",
            "-gpu", "host", "-cores", "8", "-memory", "8192")
# An emulator is busy for minutes after it says it has started, which doubles the first times.
# Measuring starts once it's this idle for this many seconds, or after the longest wait.
IDLE_SHARE, IDLE_SECONDS, LONGEST_SETTLE = 0.93, 15, 300


class CannotRun(Exception):
    pass


def say(text):
    print(f"[{time.strftime('%H:%M:%S')}] {text}", flush=True)


# ---- The emulator -----------------------------------------------------------------------------

def find_sdk():
    places = [os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT")]
    try:
        with open(os.path.join(ROOT, "local.properties"), encoding="utf-8") as f:
            found = re.search(r"^sdk\.dir=(.+)$", f.read(), re.M)
        places.append(re.sub(r"\\(.)", r"\1", found.group(1).strip()) if found else None)
    except FileNotFoundError:
        pass
    for place in places:
        if place and os.path.isdir(os.path.join(place, "platform-tools")):
            return place
    raise CannotRun("The Android SDK wasn't found: set ANDROID_HOME, or sdk.dir in local.properties")


class Emulator:
    """One named emulator, started fresh and shut down again. Every command names it."""

    def __init__(self, sdk, avd, port, folder):
        exe = ".exe" if os.name == "nt" else ""
        self.adb_path = os.path.join(sdk, "platform-tools", "adb" + exe)
        self.emulator_path = os.path.join(sdk, "emulator", "emulator" + exe)
        self.avd, self.port, self.serial, self.folder = avd, port, f"emulator-{port}", folder
        self.process = None

    def adb(self, *args, check=True, timeout=180):
        for attempt in range(4):
            done = subprocess.run([self.adb_path, "-s", self.serial, *args], capture_output=True, text=True, encoding="utf-8",
                                  errors="replace", timeout=timeout, stdin=subprocess.DEVNULL)
            if not (check and done.returncode and f"device '{self.serial}' not found" in done.stderr):
                break
            # adb was restarted, by another program or by itself, and has forgotten the emulator.
            self.introduce()
            time.sleep(5)
        if check and done.returncode:
            raise CannotRun(f"adb {' '.join(args)}: {(done.stderr or done.stdout).strip()}")
        return done.stdout.strip()

    def introduce(self):
        """Tells adb about the emulator, as the emulator itself does once, when it starts."""
        message = f"host:emulator:{self.port + 1}"
        try:
            with socket.create_connection(("127.0.0.1", int(os.environ.get("ANDROID_ADB_SERVER_PORT", 5037))), timeout=10) as s:
                s.sendall(f"{len(message):04x}{message}".encode())
        except OSError:
            pass  # The next command starts adb again.

    def shell(self, *args, **options):
        return self.adb("shell", *args, **options)

    def connected(self):
        listed = subprocess.run([self.adb_path, "devices"], capture_output=True, text=True, timeout=60).stdout
        return any(line.split("\t")[0] == self.serial for line in listed.splitlines())

    def start(self):
        names = subprocess.run([self.emulator_path, "-list-avds"], capture_output=True, text=True, timeout=60).stdout.split()
        if self.avd not in names:
            raise CannotRun(f"There's no emulator named {self.avd}. There are: {', '.join(names) or 'none'}")
        if self.connected():
            raise CannotRun(f"{self.serial} is already running. Close it, or choose another --port; this check starts its own")
        with open(os.path.join(self.folder, "emulator.log"), "ab") as log:
            self.process = subprocess.Popen([self.emulator_path, "-avd", self.avd, "-port", str(self.port), *EMULATOR],
                                            stdout=log, stderr=log, stdin=subprocess.DEVNULL)
        until = time.monotonic() + 300
        while self.shell("getprop", "sys.boot_completed", check=False) != "1":
            if self.process.poll() is not None:
                raise CannotRun(f"The emulator stopped while starting; see {self.folder}/emulator.log")
            if time.monotonic() > until:
                raise CannotRun("The emulator didn't start within 5 minutes")
            time.sleep(2)
        if self.adb("emu", "avd", "name").splitlines()[0] != self.avd:
            raise CannotRun(f"{self.serial} isn't {self.avd}")
        # The app goes first, before it can be opened: an account in it could be on a real server.
        for line in self.shell("pm", "list", "packages").splitlines():
            package = line.removeprefix("package:").strip()
            if package.startswith(APP) or package == TESTS:
                self.adb("uninstall", package)
        self.shell("wm", "size", SCREEN)
        self.shell("wm", "density", DENSITY)
        self.shell("settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
        self.shell("pm", "disable-user", "--user", "0", "com.android.vending", check=False)  # Updates apps meanwhile.

    def settle(self):
        """Waits until the emulator has little else to do."""
        def ticks():
            fields = [int(n) for n in self.shell("head", "-1", "/proc/stat").split()[1:9]]
            return fields[3] + fields[4], sum(fields)  # Idle and waiting, of everything.

        until, quiet, last = time.monotonic() + LONGEST_SETTLE, 0, ticks()
        while quiet * 5 < IDLE_SECONDS:
            if time.monotonic() > until:
                say("The emulator is still busy; its times may come out slow")
                return
            time.sleep(5)
            now = ticks()
            idle = (now[0] - last[0]) / max(1, now[1] - last[1])
            quiet, last = quiet + 1 if idle >= IDLE_SHARE else 0, now

    def stop(self):
        if self.process is None:
            return
        self.adb("emu", "kill", check=False)
        try:
            self.process.wait(60)
        except subprocess.TimeoutExpired:
            self.process.kill()
        self.process = None
        until = time.monotonic() + 30
        while self.connected() and time.monotonic() < until:
            time.sleep(1)


# ---- The stand-in server ----------------------------------------------------------------------

class Server:
    def __init__(self, port, folder, *options):
        self.port, self.folder, self.options, self.process = port, folder, options, None

    def start(self):
        with socket.socket() as s:
            if s.connect_ex(("127.0.0.1", self.port)) == 0:
                raise CannotRun(f"Something already answers on port {self.port}. Stop it, or choose another --server-port")
        with open(os.path.join(self.folder, "server.log"), "wb") as log:
            self.process = subprocess.Popen([sys.executable, os.path.join(HERE, "book_server.py"), "--port", str(self.port), *NETWORK, *self.options],
                                            stdout=log, stderr=log, stdin=subprocess.DEVNULL)
        until = time.monotonic() + 180  # The first run makes the books.
        while time.monotonic() < until and self.process.poll() is None:
            try:
                with urllib.request.urlopen(f"http://127.0.0.1:{self.port}/perf/requests", timeout=5) as answer:
                    if answer.status == 200:
                        return
            except OSError:
                time.sleep(1)
        raise CannotRun(f"The stand-in server didn't start; see {self.folder}/server.log")

    def stop(self):
        if self.process is not None:
            self.process.terminate()
            self.process.wait(30)
            self.process = None


# ---- Measuring --------------------------------------------------------------------------------

def tests_of(group):
    """The benchmarks of a group, and the argument that narrows them to its kind of book."""
    if group == "start":
        return [f"{TESTS}.StartupBenchmark#coldStart", f"{TESTS}.StartupBenchmark#warmStart", f"{TESTS}.ReadingBenchmark#library"], None
    tests = [f"{TESTS}.OpenBookBenchmark"]
    if group in metrics.READERS:
        tests.append(f"{TESTS}.ReadingBenchmark#{group.lower()}")
    return tests, group


def measure(emulator, server, apks, group, folder, started):
    """Runs one group on a freshly started emulator, which gets slower the longer it runs."""
    os.makedirs(folder)
    emulator.folder = folder
    tests, only = tests_of(group)
    found = {}
    try:
        say(f"{group}: starting the emulator")
        emulator.start()
        started(emulator)
        emulator.adb("reverse", f"tcp:{server.port}", f"tcp:{server.port}")
        for apk in apks:
            emulator.adb("install", "-r", "-t", apk, timeout=300)
        emulator.settle()
        # One test at a time: a second one would overwrite the first one's results.
        for number, test in enumerate(tests):
            out = f"{RESULTS}{number}"
            emulator.shell("mkdir", "-p", out)
            say(f"{group}: {test.rsplit('.', 1)[1]}")
            arguments = {"class": test, "perf.url": f"http://127.0.0.1:{server.port}", "additionalTestOutputDir": out,
                         "androidx.benchmark.suppressErrors": "EMULATOR,LOW-BATTERY", "no-isolated-storage": "true"}
            if only:
                arguments["perf.only"] = only
            log = emulator.shell("am", "instrument", "-w", "-r", *(part for pair in arguments.items() for part in ("-e", *pair)),
                                 f"{TESTS}/androidx.test.runner.AndroidJUnitRunner", timeout=1500)
            with open(os.path.join(folder, f"test{number}.log"), "w", encoding="utf-8") as f:
                f.write(log)
            if not re.search(r"^OK \(", log, re.M):
                say(f"{group}: that didn't finish; see {folder}/test{number}.log")
            emulator.adb("pull", out, folder, check=False, timeout=600)
            for result in glob.glob(os.path.join(folder, f"out{number}", "*benchmarkData.json")):
                found.update(metrics.samples(metrics.load(result)))
    except subprocess.TimeoutExpired as e:
        say(f"{group}: gave up waiting for {e.cmd[3:5]}")
    finally:
        emulator.stop()
    return metrics.medians(found)


def build():
    say("Building the app as it's released (a few minutes)")
    gradlew = os.path.join(ROOT, "gradlew.bat" if os.name == "nt" else "gradlew")
    # Not for anyone to install, so the release key isn't needed.
    if subprocess.run([gradlew, "-q", "-PallowUnsignedRelease", ":app:assembleBenchmarkRelease",
                       ":baselineprofile:assembleBenchmarkRelease"], cwd=ROOT).returncode:
        raise CannotRun("The build failed")


def machine(emulator):
    """What has to be the same for two runs' times to be compared."""
    return {"processor": f"{platform.processor()}, {os.cpu_count()} threads",
            "android": emulator.shell("getprop", "ro.build.fingerprint")}


# ---- The command ------------------------------------------------------------------------------

def common_options(parser, baseline):
    """The options this check shares with iphone_check.py."""
    parser.add_argument("--only", help=f"some of the groups, separated by commas: {', '.join(metrics.GROUPS)}")
    parser.add_argument("--record", metavar="VERSION", help="store these numbers as VERSION's, instead of comparing")
    parser.add_argument("--passes", type=int, default=2, help="how many times --record measures everything")
    parser.add_argument("--provisional", action="store_true", help="with --record: say that they're to be measured again")
    parser.add_argument("--baseline", default=baseline, help="compare with (or store in) another file")
    parser.add_argument("--anyway", action="store_true", help="compare even if the stored numbers come from another computer")


def choose_groups(parser, chosen):
    chosen.groups = tuple(g for g in metrics.GROUPS if not chosen.only or g in chosen.only.split(","))
    if chosen.only and len(chosen.groups) != len(chosen.only.split(",")):
        parser.error(f"--only takes {', '.join(metrics.GROUPS)}")
    if chosen.record and chosen.only:
        parser.error("--record measures everything")
    return chosen


def options(argv):
    parser = argparse.ArgumentParser(description="Compares the app's performance with the last release's.")
    parser.add_argument("--avd", default=os.environ.get("DEXXICON_PERF_AVD"),
                        help="the emulator to use, as `emulator -list-avds` names it (or set DEXXICON_PERF_AVD)")
    parser.add_argument("--port", type=int, default=5584, help="the emulator's port: an even number from 5554 to 5584")
    parser.add_argument("--server-port", type=int, default=8710)
    parser.add_argument("--app", help="an app already built as benchmarkRelease, instead of building this one")
    parser.add_argument("--tests", help="its benchmarks, with --app")
    common_options(parser, BASELINE)
    chosen = parser.parse_args(argv)
    if not chosen.avd:
        parser.error("say which emulator to use with --avd")
    if bool(chosen.app) != bool(chosen.tests):
        parser.error("--app and --tests go together")
    return choose_groups(parser, chosen)


def new_folder():
    folder = os.path.join(ROOT, "build", "perf", time.strftime("%Y%m%d-%H%M%S"))
    os.makedirs(folder)
    return folder


def same_machine(chosen, baseline, here):
    """Stops a comparison with numbers that were measured somewhere else."""
    if baseline and not chosen.anyway and baseline["measured_on"] != here:
        raise CannotRun("The stored numbers were measured on a different computer or system version, so times can't be "
                        "compared.\nCheck out the last release and run this with --record there first, or add --anyway.\n"
                        f"  stored: {baseline['measured_on']}\n  here:   {here}")


def check(chosen, baseline, wanted, sizes, measure_group, here, folder):
    """Measures, then stores the numbers or compares them; gives the exit code.

    [measure_group] takes a name for the run and a group, and gives {metric key: its middle value}."""
    passes = []
    for number in range(1, (chosen.passes if chosen.record else 1) + 1):
        measured = dict(sizes)
        for group in chosen.groups:
            found = measure_group(number, group)
            if chosen.record and any(m.key not in found for m in wanted if m.group == group):
                say(f"{group}: not everything was measured; trying once more")
                found = measure_group(f"{number}-again", group)
            measured.update(found)
        passes.append(measured)
    if chosen.record:
        today = datetime.date.today().isoformat()
        stored = metrics.new_baseline(chosen.record, today, here, passes, chosen.provisional, wanted)
        before = metrics.load(chosen.baseline) if os.path.exists(chosen.baseline) else {"version": "nothing", "metrics": {}}
        print(f"\nCompared with {before['version']}, which this replaces:")
        print(metrics.table(metrics.compare(metrics.baseline_values(before), metrics.baseline_values(stored), wanted=wanted)) + "\n")
        metrics.save(chosen.baseline, stored)
        say(f"Stored as {chosen.record} in {chosen.baseline}")
        return 0

    before, measured = metrics.baseline_values(baseline), passes[0]
    verdicts = metrics.compare(before, measured, chosen.groups, wanted)
    again = metrics.groups_to_repeat(verdicts)
    if again:
        print("\n" + metrics.table(verdicts) + "\n")
        say(f"Measuring again before that counts: {', '.join(again)}")
        for group in again:
            measured = metrics.better_of(measured, measure_group(2, group))
        verdicts = metrics.compare(before, measured, chosen.groups, wanted)

    print(f"\nCompared with {baseline['version']}, measured {baseline['date']}"
          + (" (provisional: measure that release again)" if baseline.get("provisional") else ""))
    print(metrics.table(verdicts))
    failed = [v for v in verdicts if v.failed]
    print(f"\nFAILED: {len(failed)} of {len(verdicts)}. Details in {folder}" if failed else f"\nPASSED: all {len(verdicts)}")
    return 1 if failed else 0


def run(chosen):
    baseline = None if chosen.record else metrics.load(chosen.baseline)
    folder = new_folder()
    sdk = find_sdk()
    if not chosen.app:
        build()
    apks = [os.path.abspath(p) for p in ((chosen.app, chosen.tests) if chosen.app else (os.path.join(ROOT, APP_APK), os.path.join(ROOT, TEST_APK)))]
    for apk in apks:
        if not os.path.isfile(apk):
            raise CannotRun(f"Not found: {apk}")
    server, emulator = Server(chosen.server_port, folder), Emulator(sdk, chosen.avd, chosen.port, folder)
    here = {}

    def started(running):
        here.update(machine(running))
        same_machine(chosen, baseline, here)

    def measure_group(name, group):
        return measure(emulator, server, apks, group, os.path.join(folder, f"{name}-{group}"), started)

    try:
        server.start()
        return check(chosen, baseline, metrics.METRICS, metrics.sizes(apks[0]), measure_group, here, folder)
    finally:
        emulator.stop()
        server.stop()


def main(argv=None):
    chosen = options(argv)
    try:
        return run(chosen)
    except (CannotRun, ValueError, FileNotFoundError) as problem:
        print(f"\nCouldn't run: {problem}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
