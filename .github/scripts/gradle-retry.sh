#!/usr/bin/env bash
# Runs a Gradle command and retries it when, and only when, it failed because a
# dependency could not be downloaded: Maven Central and the Gradle plugin portal
# answer bursts from shared runner IPs with 429s and timeouts. A compile error or
# a failing test is not retried, so a real failure still fails on the first run.
#
#   .github/scripts/gradle-retry.sh ./gradlew --no-daemon test -PtestKind=unit
#
# GRADLE_RETRY_ATTEMPTS (default 3) and GRADLE_RETRY_BACKOFF (seconds before the
# first retry, doubled each time, default 30) tune it.
set -uo pipefail

attempts="${GRADLE_RETRY_ATTEMPTS:-3}"
backoff="${GRADLE_RETRY_BACKOFF:-30}"
log="$(mktemp)"
trap 'rm -f "$log"' EXIT

# A download failure, as Gradle reports one. Each pattern names a remote
# repository or an HTTP transport failure during resolution, so a test that logs
# its own timeout does not trigger a retry.
pattern="Could not (GET|HEAD) 'https://|Received status code (429|5[0-9][0-9]) from server|(Read|Connect) timed out.*(repo\.maven|plugins\.gradle|maven\.org|services\.gradle)"

for ((i = 1; i <= attempts; i++)); do
  "$@" 2>&1 | tee "$log"
  status="${PIPESTATUS[0]}"
  [ "$status" -eq 0 ] && exit 0
  if [ "$i" -lt "$attempts" ] && grep -Eq "$pattern" "$log"; then
    echo "::warning::Dependency download failed (attempt $i of $attempts); retrying in ${backoff}s."
    sleep "$backoff"
    backoff=$((backoff * 2))
    continue
  fi
  exit "$status"
done
