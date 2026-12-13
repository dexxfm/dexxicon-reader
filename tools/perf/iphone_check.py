"""Checks the iPhone app's speed, memory and size before a release (issue #740).

    python3 tools/perf/iphone_check.py

Runs on a Mac. It builds the app as it's released, but for a simulator, starts the stand-in server,
measures, and prints a pass or fail for each metric against the last release's numbers
(iphone_baseline.json). Exit code: 0 everything passed, 1 something failed, 2 it couldn't run.
Takes about an hour, the build included.

After a release, store its numbers for the next one:

    python3 tools/perf/iphone_check.py --record 2.3.0

Every group is measured on a fresh simulator, deleted afterwards; the simulators already on the Mac
aren't used. The app is only ever given the stand-in server's address.

Needs Xcode, XcodeGen, JDK 21 and an Android SDK (the shared code is built with Gradle), and only
Python's standard library. docs/dev/performance.md has more. The measurements themselves are UI
tests, in tools/perf/iphone.
"""
import argparse
import json
import os
import platform
import shutil
import subprocess
import sys
import time

import metrics
from release_check import (HERE, ROOT, CannotRun, Server, check, choose_groups, common_options,
                           new_folder, same_machine, say)

BASELINE = os.path.join(HERE, "iphone_baseline.json")
WORK = os.path.join(ROOT, "build", "perf-iphone")
APP_ID = "net.dexxicon.reader"
SIMULATOR = "Dexxicon performance check"
PHONE = "iPhone 18 Pro"
# As in release_check.py: the Mac has settled once it's been this idle for this many seconds.
IDLE_SHARE, IDLE_SECONDS, LONGEST_SETTLE = 80, 15, 420


def run(*command, timeout=300, check=True, **options):
    done = subprocess.run(command, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout,
                          stdin=subprocess.DEVNULL, **options)
    if check and done.returncode:
        raise CannotRun(f"{' '.join(command[:4])}: {(done.stderr or done.stdout).strip()[-600:]}")
    return done.stdout.strip()


# ---- Building ---------------------------------------------------------------------------------

def build_environment():
    env = {**os.environ, "LANG": "en_US.UTF-8"}
    env["PATH"] = os.pathsep.join(["/opt/homebrew/bin", "/usr/local/bin", env["PATH"]])
    if not env.get("JAVA_HOME"):
        env["JAVA_HOME"] = run("/usr/libexec/java_home", "-v", "21")
    if not shutil.which("xcodegen", path=env["PATH"]):
        raise CannotRun("XcodeGen wasn't found: brew install xcodegen")
    return env


def xcodebuild(log, *arguments, env=None, timeout=7200):
    """Runs xcodebuild into a log file; gives whether it succeeded."""
    with open(log, "ab") as out:
        return subprocess.run(["xcodebuild", *arguments], stdout=out, stderr=out, stdin=subprocess.DEVNULL, env=env,
                              timeout=timeout).returncode == 0


def build_app(env, folder):
    say("Building the app as it's released, for a simulator (about 10 minutes)")
    project = os.path.join(ROOT, "iosApp")
    run("xcodegen", "generate", cwd=project, env=env)
    pinned = os.path.join(project, "Dexxicon.xcodeproj", "project.xcworkspace", "xcshareddata", "swiftpm")
    os.makedirs(pinned, exist_ok=True)
    shutil.copy(os.path.join(project, "Package.resolved"), pinned)
    log = os.path.join(folder, "build-app.log")
    # Only for this Mac, so the App Store's certificate and profile aren't needed.
    if not xcodebuild(log, "build", "-project", os.path.join(project, "Dexxicon.xcodeproj"), "-scheme", "Dexxicon",
                      "-configuration", "Release", "-destination", "generic/platform=iOS Simulator",
                      "-derivedDataPath", os.path.join(WORK, "app"), f"ARCHS={platform.machine()}", "CODE_SIGN_IDENTITY=-",
                      "PROVISIONING_PROFILE_SPECIFIER=", "DEVELOPMENT_TEAM=", env=env):
        raise CannotRun(f"The app didn't build; see {log}")
    return os.path.join(WORK, "app", "Build", "Products", "Release-iphonesimulator", "Dexxicon.app")


TESTS = ("-project", os.path.join(WORK, "PerfTests.xcodeproj"), "-scheme", "PerfTests",
         "-derivedDataPath", os.path.join(WORK, "tests"))


def build_tests(env, folder):
    os.makedirs(WORK, exist_ok=True)
    run("xcodegen", "generate", "--spec", os.path.join(HERE, "iphone", "project.yml"), "--project", WORK, env=env)
    log = os.path.join(folder, "build-tests.log")
    if not xcodebuild(log, "build-for-testing", *TESTS, "-destination", "generic/platform=iOS Simulator", env=env):
        raise CannotRun(f"The measurements didn't build; see {log}")


# ---- The simulator ----------------------------------------------------------------------------

def find_runtime(phone, wanted=None):
    """The newest iOS on this Mac that runs on [phone], or the [wanted] one: (iOS, the phone's type)."""
    found = []
    for runtime in json.loads(run("xcrun", "simctl", "list", "-j", "runtimes"))["runtimes"]:
        kinds = {kind["name"]: kind["identifier"] for kind in runtime.get("supportedDeviceTypes", ())}
        if runtime["isAvailable"] and runtime.get("platform", "iOS") == "iOS" and phone in kinds and wanted in (None, runtime["version"]):
            found.append(([int(n) for n in runtime["version"].split(".")], runtime, kinds[phone]))
    if not found:
        raise CannotRun(f"There's no simulator of an {phone} with iOS {wanted or 'of any version'} on this Mac")
    return max(found, key=lambda each: each[0])[1:]


class Simulators:
    """New simulators, deleted again afterwards. A new one is busy for minutes after its first start,
    so one is prepared with the app on it, and every group gets a copy of that."""

    def __init__(self, runtime, kind):
        self.runtime, self.kind, self.prepared, self.running = runtime, kind, None, None

    def prepare(self, app):
        delete_leftovers()
        self.prepared = simctl("create", SIMULATOR, self.kind, self.runtime["identifier"])
        simctl("bootstatus", self.prepared, "-b", timeout=600)
        simctl("install", self.prepared, app)
        settle()
        simctl("shutdown", self.prepared)

    def start(self):
        """Starts a copy; gives the folder that the app's data is in."""
        self.running = simctl("clone", self.prepared, SIMULATOR)
        simctl("bootstatus", self.running, "-b", timeout=600)
        settle()
        return simctl("get_app_container", self.running, APP_ID, "data")

    def stop(self):
        if self.running:
            simctl("shutdown", self.running, check=False)
            simctl("delete", self.running, check=False)
        self.running = None


def simctl(*arguments, **options):
    return run("xcrun", "simctl", *arguments, **options)


def settle():
    """Waits until the Mac has little else to do."""
    until, quiet = time.monotonic() + LONGEST_SETTLE, 0
    while quiet * 5 < IDLE_SECONDS:
        if time.monotonic() > until:
            say("The Mac is still busy; its times may come out slow")
            return
        last = run("top", "-l", "2", "-s", "4", "-n", "0").split("CPU usage:")[-1]
        idle = float(last.split("% idle")[0].split()[-1])
        quiet = quiet + 1 if idle >= IDLE_SHARE else 0


def delete_leftovers():
    """Deletes the simulators of this check, also those of one that was cut off."""
    for devices in json.loads(simctl("list", "-j", "devices"))["devices"].values():
        for device in devices:
            if device["name"] == SIMULATOR:
                simctl("shutdown", device["udid"], check=False)
                simctl("delete", device["udid"])


# ---- Measuring --------------------------------------------------------------------------------

def tests_of(group):
    if group == "start":
        return ["StartTests/testColdStart", "ReadingTests/testLibrary"]
    tests = [f"OpenBookTests/test{group}{where}" for where in ("Offline", "Online")]
    return tests + [f"ReadingTests/test{group}"] if group in metrics.READERS else tests


def measure(simulators, server, group, folder, env):
    os.makedirs(folder)
    found = {}
    try:
        say(f"{group}: starting a simulator")
        data = simulators.start()
        say(f"{group}: measuring")
        results = os.path.join(folder, "results.xcresult")
        log = os.path.join(folder, "tests.log")
        # xcodebuild hands TEST_RUNNER_X to the tests as X.
        passed = xcodebuild(log, "test-without-building", *TESTS, "-destination", f"id={simulators.running}", "-resultBundlePath", results,
                            "-parallel-testing-enabled", "NO", "-collect-test-diagnostics", "never",
                            *(f"-only-testing:PerfTests/{test}" for test in tests_of(group)), timeout=2400,
                            env={**env, "TEST_RUNNER_PERF_URL": f"http://127.0.0.1:{server.port}", "TEST_RUNNER_PERF_DATA": data})
        if not passed:
            say(f"{group}: not everything finished; see {log}")
        found = metrics.iphone_samples(json.loads(run("xcrun", "xcresulttool", "get", "test-results", "metrics", "--path", results)))
    except subprocess.TimeoutExpired:
        say(f"{group}: gave up waiting")
    finally:
        simulators.stop()
    return metrics.medians(found)


# ---- The command ------------------------------------------------------------------------------

def options(argv):
    parser = argparse.ArgumentParser(description="Compares the iPhone app's performance with the last release's.")
    parser.add_argument("--phone", default=PHONE, help=f"the kind of simulator, as Xcode names it ({PHONE})")
    parser.add_argument("--ios", help="its iOS version; otherwise the newest on this Mac")
    parser.add_argument("--server-port", type=int, default=8711)
    parser.add_argument("--app", help="a Release build of the app for a simulator, instead of building this one")
    common_options(parser, BASELINE)
    return choose_groups(parser, parser.parse_args(argv))


def measure_release(chosen):
    if sys.platform != "darwin":
        raise CannotRun("This needs a Mac, for the iPhone simulator")
    baseline = None if chosen.record else metrics.load(chosen.baseline)
    runtime, kind = find_runtime(chosen.phone, chosen.ios)
    here = {"processor": f"{run('sysctl', '-n', 'machdep.cpu.brand_string')}, {os.cpu_count()} cores",
            "simulator": f"{chosen.phone}, iOS {runtime['version']} ({runtime['buildversion']})"}
    same_machine(chosen, baseline, here)
    folder, env = new_folder(), build_environment()
    app = os.path.abspath(chosen.app) if chosen.app else build_app(env, folder)
    if not os.path.isdir(app):
        raise CannotRun(f"Not found: {app}")
    build_tests(env, folder)
    server, simulators = Server(chosen.server_port, folder, "--audio", "m4b"), Simulators(runtime, kind)

    def measure_group(name, group):
        return measure(simulators, server, group, os.path.join(folder, f"{name}-{group}"), env)

    try:
        server.start()
        say("Preparing a simulator (a few minutes)")
        simulators.prepare(app)
        return check(chosen, baseline, metrics.IPHONE_METRICS, metrics.app_sizes(app), measure_group, here, folder)
    finally:
        server.stop()
        delete_leftovers()


def main(argv=None):
    chosen = options(argv)
    try:
        return measure_release(chosen)
    except (CannotRun, ValueError, FileNotFoundError) as problem:
        print(f"\nCouldn't run: {problem}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
