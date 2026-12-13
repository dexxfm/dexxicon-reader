# Performance pass

A measured sweep over startup, scrolling, image loading, and the network layer. This file
records what was measured, what changed, and what was deliberately left alone.

## Method

- **Baseline Profile** — a new `:baselineprofile` macrobenchmark module
  (`BaselineProfileGenerator`) records the startup path, a scroll of each top-level screen,
  and opening an EPUB, a PDF, a comic and an audiobook. The profile is bundled into the
  release APK/AAB and installed by `androidx.profileinstaller` on first run, so ART
  pre-compiles the hot paths. Regenerate with one API 33+ device connected and the stand-in
  server up (about 30 minutes):
  `python tools/perf/book_server.py --port 8707`, `adb reverse tcp:8707 tcp:8707`, then
  `./gradlew :app:generateBaselineProfile -PallowUnsignedRelease`.
- **Startup timing** — `StartupBenchmark` measures cold start under three compilation
  modes. Run `./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest`.
- **Compose** — `-PcomposeMetrics` dumps per-module skippability reports to
  `<module>/build/compose-metrics/`.

## Before a release (issues #710 and #740)

One command for each platform compares the app with the last release, and prints a pass or fail for
each metric. This one is Android's; [iPhone's](#iphone) is below, and runs on a Mac.

```
python tools/perf/release_check.py --avd <emulator name>
```

It builds the app as it's released, then for each group of metrics starts the emulator afresh and
runs the benchmarks in `:baselineprofile` against `tools/perf/book_server.py`, a stand-in server
with invented books. No real server is involved: the app is removed from the emulator before it
can open, and is only given the stand-in server's address. The emulator is started read-only, so
nothing done in it is kept. Use one with Android 13 or later, and don't start it yourself.

It ends with exit code 0 (all passed), 1 (something failed) or 2 (it couldn't run). The results and
traces are in `build/perf/`. `--only start,Comic` measures some of it; `--help` has the rest.

| Metric | Measured as | May be worse by |
|---|---|---|
| App size, and the download for a phone | The APK; its arm64 part, compressed | 1% + 0.1 MB |
| Start, cold and warm | To the first frame of a signed-in Home, 20 times | 20% + 40 ms |
| Opening a book | From the tap to the first page, 8 times for each kind, downloaded and from the server | 25% + 50 ms |
| Turning pages, scrolling the Library: work per frame | The processor time the app spends on a frame, on average, 5 times | 15% + 1 ms |
| The same: longest holdups | The main thread's time in the slowest 1% of frames | 25% + 4 ms |
| Memory while doing that | The app's own memory (anonymous RSS) at its highest | 10% + 15 MB |

The middle of the runs counts. Whatever fails is measured once more on a fresh emulator, and only
counts if it fails again. The tolerances are a little more than the differences seen between runs
of the same app (up to 25% for opening an EPUB), so a pass means "no clear change", not "exactly as
fast". A change smaller than that needs a closer comparison: both versions in turn, several times.

**Good to know**

- The numbers are for comparing, not for quoting: an emulator draws much slower than a phone.
- They only compare on the same computer and Android image. Anywhere else the check refuses to run,
  until the last release has been measured there with `--record`.
- Leave the computer alone while it runs. A build in the background is enough to fail it.
- Smoothness is the app's own work, not the time until a frame is on screen. On an emulator that
  time is mostly waiting for the computer's graphics, and it doubles between two runs. Time the app
  spends waiting, for a file say, isn't counted either.
- An emulator gets several times slower over an hour of use, so it's started again for each group.
- The memory doesn't include the web view that draws EPUB pages, which is a process of its own.

**After the release**, store its numbers for the next one, and commit `tools/perf/baseline.json`:

```
python tools/perf/release_check.py --avd <emulator name> --record <version>
```

This measures everything twice and stores the middle. `python -m unittest discover -s tools/perf`
tests the arithmetic.

### iPhone

```
python3 tools/perf/iphone_check.py
```

It runs on a Mac with Xcode, XcodeGen and JDK 21, and takes about an hour, the build included. It
builds the app as it's released, but for a simulator, and measures each group on a new simulator that
is deleted afterwards. The Mac's other simulators aren't used. The stand-in server, the exit codes,
the second try after a failure and the options (`--only`, `--record <version>`) are the same as on
Android. The numbers are in `tools/perf/iphone_baseline.json`.

| Metric | Measured as | May be worse by |
|---|---|---|
| App size, and the download | The app's folder; the same, compressed | 1% + 0.1 MB |
| Start | To the first frame of a signed-in Home, 10 times | 20% + 100 ms |
| Opening a book | From the tap to the first page, 6 times for each kind, downloaded and from the server | 25% + 50 ms |
| Turning pages (EPUB, comic), scrolling the Library | The processor time the app spends on the same swipes, 4 times | 10% + 50 ms |
| Memory while doing that | The app's own memory at its highest | 10% + 15 MB |

- The measurements are UI tests (`tools/perf/iphone`), in a project of their own that finds the
  installed app by its id. Opening a book is timed by the app's own signposts (`OpenBookSignposts`).
- A simulator doesn't measure smoothness: Apple's metrics for it come back empty. Processor time is
  the nearest thing, and hardly varies between runs. A hitch while the app waits doesn't show in it.
- The sizes are the simulator's build, so they differ a little from the App Store's. A change in
  them is real.
- Turning PDF pages isn't measured. iOS reads the text off every page it shows; a phone has a chip
  for that, but a simulator does it on the processor, for about 5 seconds a page.
- As on Android, the web view that draws EPUB pages isn't included in the memory or the work.
- The numbers only compare on the same kind of Mac and the same iOS version. After an Xcode update
  brings a newer iOS, add `--ios <the old version>`, or record the last release again.

## Cold start (Pixel_10_Pro_Fold emulator, API 37, `benchmarkRelease`, 10 iterations)

| Compilation mode | timeToInitialDisplay | notes |
|---|---|---|
| `None` (no profile) | **583 ms** median, 552–1185 | worst case — a first run before `profileinstaller` applies the profile |
| `Partial(BaselineProfile)` | **538 ms** median, 495–747 | what users get from launch 2 on |
| `Full` (everything AOT) | 723 ms median, 658–878 | not profile-guided; slower here, as often happens |

The profile trims ~45 ms (8%) off the median **and roughly halves the tail** — worst-case
launch drops from 1185 ms to 747 ms. Emulator timings understate the win (fast disk, no
real JIT pressure); a physical device usually sees more. Rerun on a real phone with
`./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest` for trustworthy absolute
numbers (the emulator-suppression flag becomes a no-op there).

## App size and cold start (#709, 2026-12-12)

| | Before | After |
|---|---|---|
| GitHub APK (every processor type) | 43.4 MB | 39.0 MB |
| App code inside it | 18.1 MB | 13.9 MB |
| Cold start, with the profile (emulator, two runs of 10 each) | 817 and 735 ms | 605 and 686 ms |

- `proguard-rules.pro` no longer keeps the whole of Readium, Media3 and junrar, only what they
  reach by reflection and the names that saved state and error messages depend on. After a
  change there, open every kind of book in a release build, from the server and downloaded:
  a missing rule only shows when the code runs.
- The old profile dated from September and had almost nothing for the book readers.
- Over half of the GitHub APK is native code (PDFium, SQLite) for four processor types. Google
  Play sends each device only its own.

## Changes

### Baseline Profile (`:baselineprofile`, `app/src/release/generated/baselineProfiles/`)
The single biggest lever for cold start and first-scroll jank. `baseline-prof.txt` carries
~60k pre-compile rules; `startup-prof.txt` is the smaller startup-critical subset, which also
decides how the code is laid out in the APK.

### Image loading (`DexxiconApplication.newImageLoader`)
Coil's `ImageLoader` now declares an explicit **memory cache** (25% of app RAM) and a
**256 MB disk cache** at `cacheDir/image_cache`. Covers previously had no persistent cache,
so every app launch re-downloaded the whole visible grid through the authed client; they
now come straight off disk.

### Network logging (`NetworkModule.provideLoggingInterceptor`)
`HttpLoggingInterceptor` was pinned to `BASIC` in every build. It's now `BASIC` only in
debug and `NONE` in release — no per-request string formatting, and request URLs no longer
land in logcat on user devices. (`core:network` gained `buildConfig = true`.)

### Auth refresh storm (`TokenManager`)
When a session died, every pending request 401'd at once and each 401 triggered its own
`/auth/refresh` — ~10–20 serial refresh calls per sync, all failing. A 30 s negative cache
(`refreshFailedAt`) now short-circuits repeat attempts until a real sign-in
(`seedSession`) or `invalidate` clears it. Cuts request volume and server load for an
expired session roughly in half and removes the per-server mutex pile-up.

### Startup work (`DexxiconApplication.onCreate`)
`SessionRefreshWorker.schedule` (which forces first `WorkManager.getInstance()` init +
a periodic-work enqueue, both disk I/O) is now posted to a daemon thread instead of
running inline on the main thread. The 6-hour cadence doesn't care about the few ms.

## Looked at, left alone

- **Compose stability** — already clean. Kotlin 2.4's strong-skipping mode is on, so every
  composable in `catalog` / `library` / `player` is already `restartable skippable` and the
  UI-state classes report as `stable` **without** a stability-config file. No work needed.
- **Lazy list keys** — every `items(...)` that matters already passes a stable `key`.
- **Room indices** — the tables hold at most a few hundred rows; `WHERE key = :key` hits the
  primary key and the rare non-indexed scans are sub-millisecond. A migration isn't worth it
  at this scale.
- **APK size / ABI splits** — the AAB is already split per-ABI by Play; the GitHub-release
  APK is intentionally a universal APK so sideloaders don't have to know their ABI.
- **`AuthHeaderProviderImpl` `runBlocking`** — the per-request `runBlocking` sits on OkHttp
  dispatcher threads (not main) and the common path returns a cached token immediately, so
  it's cheap. The negative cache above removes the expensive (network) case.

## Follow-ups

- Regenerate the baseline profile whenever the startup path or a top-level screen changes
  materially (it's not auto-generated on every build).
