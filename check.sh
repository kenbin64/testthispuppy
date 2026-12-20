#!/bin/sh
# Preserve each argument, including paths with spaces, through Maven exec:java.
here="$(cd "$(dirname "$0")" && pwd)"
n=0
for arg do
    export "TTP_CHECK_ARG_$n=$arg"
    n=$((n + 1))
done
export TTP_CHECK_ARGC="$n"
exec mvn -q -f "$here/puppy/pom.xml" -Dttp.build.base=target/ttp-check compile exec:java -Dexec.args=check-argv
