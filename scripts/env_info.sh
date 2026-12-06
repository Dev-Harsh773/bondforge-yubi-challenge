#!/usr/bin/env sh
set -eu
echo "=== BondForge Environment Info ==="
echo "Date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
echo "OS: $(uname -a)"
echo "CPUs (nproc): $(nproc 2>/dev/null || echo unknown)"
if [ -f /proc/cpuinfo ]; then
  grep -m1 "model name" /proc/cpuinfo || true
fi
if [ -f /proc/meminfo ]; then
  grep -m1 "MemTotal" /proc/meminfo || true
fi
java -version 2>&1 || true
mvn -version 2>&1 | head -n 3 || true
