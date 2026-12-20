#!/usr/bin/env sh
set -eu
if [ "$#" -eq 5 ] && { [ "$1" = preview ] || [ "$1" = deterministic-preview ]; }; then output="$5"
elif [ "$#" -eq 6 ] && { [ "$1" = apply-approved ] || [ "$1" = deterministic-apply-approved ]; }; then output="$6"
else echo "Usage: sh ai-repair.sh preview REQUEST REPORT PROPOSAL NEW-RECEIPT (or apply-approved REQUEST REPORT PROPOSAL RECEIPT NEW-RESULT)" >&2; exit 2
fi
if [ -e "$output" ] || [ -L "$output" ]; then exit 2; fi
export TTP_REPAIR_MODE="$1" TTP_REPAIR_REQUEST="$2" TTP_REPAIR_REPORT="$3" TTP_REPAIR_PROPOSAL="$4" TTP_REPAIR_RECEIPT="$5" TTP_REPAIR_RESULT="${6:-}"
root=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
mvn -o -q -f "$root/puppy/pom.xml" -Dttp.build.base=target/ttp-headless compile exec:java -Dexec.args=headless-repair-env || :
if [ ! -f "$output" ]; then exit 2; fi
code=$(awk '/^  "protocolVersion" : 1,?$/ {v=1} /^  "done" : true,?$/ {d=1} /^  "exitCode" : [0-3],?$/ {c=$3; sub(/,$/,"",c)} END {if(v && d && c ~ /^[0-3]$/) print c; else print 2}' "$output")
exit "$code"
