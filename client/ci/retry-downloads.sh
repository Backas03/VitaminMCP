#!/usr/bin/env bash
set -uo pipefail
unreachable='Could not (resolve|download|GET|HEAD)|Received status code|Server returned HTTP response code|timed out|Connection reset|java\.net\.'
log=$(mktemp)
for wait in ${RETRY_WAITS:-60 180 480} 0; do
  if "$@" 2>&1 | tee "$log"; then exit 0; fi
  if [ "$wait" = 0 ] || ! grep -qE "$unreachable" "$log"; then exit 1; fi
  echo "::warning::a download failed, trying again in ${wait}s"
  sleep "$wait"
done
