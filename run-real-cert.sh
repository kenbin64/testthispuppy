#!/bin/bash
# Build TestThisPuppy once, then run the real engine (tests, mutation, code checks, libraries) on the Java demo-app.
# This is the real software pillar on real code, no Python stand-in. Its report.json becomes the gate's verdict.
cd "$(dirname "$0")" || exit 1
export JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-21.0.13.9-hotspot"
echo "== build $(date +%H:%M)"
mvn -q install -DskipTests 2>&1 | tail -3
echo "== check demo-app (standard, real mutation) $(date +%H:%M)"
./check.sh demo-app --level standard 2>&1 | tail -8
echo "== done $(date +%H:%M)"
ls -la puppy-check/report.json 2>&1
