#!/usr/bin/env bash
# Compiler launcher for the Android build (CMAKE_CXX_COMPILER_LAUNCHER = bash;timed_cc.sh;ccache).
# Logs the start and end of every object with its duration, so a unit that never finishes is named in the log.
# A unit that runs past SIMPSONS_CC_LIMIT seconds (default 25 minutes) fails the build with its name, instead of
# keeping the job busy until the step timeout.
limit="${SIMPSONS_CC_LIMIT:-1500}"
out=""
prev=""
for a in "$@"; do
  if [ "$prev" = "-o" ]; then out="$a"; fi
  prev="$a"
done
start=$(date +%s)
echo "SIMPSONS-CC START $(date -u +%H:%M:%S) ${out:-?}"
timeout --kill-after=30 "$limit" "$@"
rc=$?
secs=$(( $(date +%s) - start ))
if [ "$rc" -eq 124 ] || [ "$rc" -eq 137 ]; then
  echo "SIMPSONS-CC TIMEOUT after ${secs}s: ${out:-?}"
else
  echo "SIMPSONS-CC END rc=$rc ${secs}s ${out:-?}"
fi
exit "$rc"
