#!/usr/bin/env bash
# Runs Gradle for the Android app, and again if a server that it downloads libraries from turned it away.
#
#   scripts/gradle-with-retries.sh assembleDebug testDebugUnitTest
#
# Maven Central now and then answers a build on GitHub with "429 Too Many Requests", for a minute or so. What was
# downloaded and built is kept, so another go only does the rest. Any other failure is final at once.
set -euo pipefail

cd "$(dirname "$0")/../android"
log="$(mktemp)"
trap 'rm -f "$log"' EXIT
for wait in 60 120 0; do
  if "${GRADLE:-./gradlew}" "$@" 2>&1 | tee "$log"; then exit 0; fi
  if [ "$wait" = 0 ] || ! grep -qE 'Received status code (429|5[0-9][0-9]) from server' "$log"; then exit 1; fi
  echo "::notice::A download was refused for now; trying again in $wait seconds."
  sleep "$wait"
done
