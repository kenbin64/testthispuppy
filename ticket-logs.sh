#!/usr/bin/env sh
set -eu
[ "$#" -eq 2 ] || exit 2
TTP_TICKET_LOG="$1" TTP_TICKET_LOG_RECEIPT="$2" mvn -o -q -f "$(dirname "$0")/puppy/pom.xml" -Dttp.build.base=target/ttp-ticket-logs compile exec:java -Dexec.args=ticket-log-env
