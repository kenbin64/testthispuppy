#!/usr/bin/env sh
set -eu
if [ "$#" -ne 2 ]; then
  echo "Usage: sh ai.sh /absolute/path/request.json /absolute/path/new-result.json" >&2
  exit 2
fi
if [ -e "$2" ] || [ -L "$2" ]; then
  echo "Result already exists. Choose a new result file." >&2
  exit 2
fi
export TTP_HEADLESS_REQUEST="$1"
export TTP_HEADLESS_RESULT="$2"
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
mvn -o -q -f "$ROOT/puppy/pom.xml" -Dttp.build.base=target/ttp-headless compile exec:java -Dexec.args=headless-env || :
# Read only the runner's top-level numeric fields from its stable pretty-printed JSON.
if [ ! -f "$2" ]; then exit 2; fi
code=$(awk '/^  "protocolVersion" : 1,?$/ {v=1} /^  "done" : true,?$/ {d=1} /^  "exitCode" : [0-3],?$/ {c=$3; sub(/,$/,"",c)} END {if(v && d && c ~ /^[0-3]$/) print c; else print 2}' "$2")
exit "$code"
