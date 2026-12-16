#!/bin/bash
# issue #777 — builds the iPhone app (Swift and the shared Kotlin framework) for the simulator,
# without signing, to find compile errors before a PR is merged. #769 got through because the PR
# checks compiled only the Kotlin side: Swift sees some Kotlin types under other names
# (ContentFormat is ModelContentFormat), and only a real Swift build shows that.
#
#   tools/ci/ios_build_check.sh [log file]
#
# Runs on a Mac with Xcode, XcodeGen and a JDK 21 (JAVA_HOME, or org.gradle.java.home in
# ~/.gradle/gradle.properties). The same steps as the release, minus signing: a Debug build,
# arm64 only (the shared framework has no Intel simulator target). Exit code: xcodebuild's.
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
mkdir -p "$ROOT/build"
LOG="${1:-$ROOT/build/ios-build-check.log}"
cd "$ROOT/iosApp" || exit 1

# The project file isn't committed: XcodeGen makes it from project.yml.
xcodegen generate --quiet || exit 1

# The pinned Swift package versions (Package.resolved is the committed copy).
PINNED="Dexxicon.xcodeproj/project.xcworkspace/xcshareddata/swiftpm"
mkdir -p "$PINNED"
cp Package.resolved "$PINNED/Package.resolved"

xcodebuild build \
  -project Dexxicon.xcodeproj -scheme Dexxicon -configuration Debug \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath "$ROOT/build/ios-build-check" \
  -skipPackagePluginValidation -skipMacroValidation \
  ARCHS=arm64 ONLY_ACTIVE_ARCH=NO \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO DEVELOPMENT_TEAM= \
  > "$LOG" 2>&1
STATUS=$?

# The compiler's own error lines (Swift and Kotlin), first 50, so a failure reads at a glance.
if [ $STATUS -ne 0 ]; then
  echo "The iPhone app didn't build (xcodebuild exit $STATUS). Errors:"
  grep -E "^(/.*: error: |e: )" "$LOG" | sort -u | head -50
else
  echo "The iPhone app built."
fi
tail -3 "$LOG"
exit $STATUS
