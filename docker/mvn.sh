#!/usr/bin/env bash
# Runs Maven in a JDK 21 container; no local JDK/Maven needed. Example: docker/mvn.sh package
set -euo pipefail
cd "$(dirname "$0")/.."
exec docker run --rm -v "$PWD":/work -v bitbucket-heatmap-m2:/root/.m2 -w /work \
  maven:3.9-eclipse-temurin-21 mvn -B -ntp -Daether.dependencyCollector.impl=bf -Dmaven.artifact.threads=12 "$@"
