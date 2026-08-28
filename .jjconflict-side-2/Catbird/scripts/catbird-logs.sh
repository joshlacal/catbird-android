#!/usr/bin/env bash
# Resilient logcat capture for Catbird debug build.
# Survives wireless adb drops; tees to ~/catbird-logs/ for post-mortem.
# Usage:
#   ./scripts/catbird-logs.sh                 # tail everything
#   ./scripts/catbird-logs.sh -v              # verbose: also show system + crash
#   ./scripts/catbird-logs.sh --pid           # only this PID's lines (drops on app restart)
#   ./scripts/catbird-logs.sh --filter Foo    # only lines containing "Foo"

set -u

PKG="${CATBIRD_PKG:-blue.catbird.debug}"
HOST_FALLBACK="${CATBIRD_ADB_HOST:-192.168.1.160}"
LOG_DIR="${HOME}/catbird-logs"
mkdir -p "$LOG_DIR"
LOG_FILE="${LOG_DIR}/$(date +%Y-%m-%d_%H%M%S)_${PKG}.log"

VERBOSE=0
PID_ONLY=0
FILTER=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    -v|--verbose) VERBOSE=1; shift;;
    --pid) PID_ONLY=1; shift;;
    --filter) FILTER="$2"; shift 2;;
    *) echo "Unknown arg: $1" >&2; exit 2;;
  esac
done

connect_if_needed() {
  if ! adb get-state >/dev/null 2>&1; then
    echo "[$(date +%H:%M:%S)] adb not connected — trying mdns + ${HOST_FALLBACK}…" >&2
    # Try whatever mdns says first
    local target
    target=$(adb mdns services 2>/dev/null | awk '/_adb-tls-connect/{print $NF; exit}')
    if [[ -n "$target" ]]; then
      adb connect "$target" >/dev/null 2>&1 || true
    fi
    # Try last-known IP on common ports if still not up
    if ! adb get-state >/dev/null 2>&1; then
      for port in 5555 44609 43683; do
        adb connect "${HOST_FALLBACK}:${port}" >/dev/null 2>&1 && break
      done
    fi
  fi
}

bump_buffers_once() {
  adb shell logcat -G 16M     >/dev/null 2>&1 || true
  adb shell logcat -b system  -G 8M  >/dev/null 2>&1 || true
  adb shell logcat -b crash   -G 4M  >/dev/null 2>&1 || true
}

build_logcat_cmd() {
  local args=(-v threadtime)
  if (( PID_ONLY )); then
    local pid
    pid=$(adb shell pidof "$PKG" 2>/dev/null | tr -d '\r')
    if [[ -n "$pid" ]]; then
      args+=(--pid="$pid")
    else
      echo "[warn] $PKG not running yet — capturing all and waiting for it" >&2
    fi
  fi
  if (( VERBOSE )); then
    echo "adb logcat ${args[*]}"
  else
    # Default: only Catbird app + crash buffer + AndroidRuntime
    echo "adb logcat ${args[*]} -b main -b crash AndroidRuntime:E ActivityManager:I System.err:W ${PKG}:V *:S"
  fi
}

trap 'echo "[$(date +%H:%M:%S)] stopping" >&2; exit 0' INT TERM

echo "[$(date +%H:%M:%S)] writing to $LOG_FILE"

while true; do
  connect_if_needed
  bump_buffers_once
  CMD="$(build_logcat_cmd)"

  if [[ -n "$FILTER" ]]; then
    eval "$CMD" 2>&1 | grep --line-buffered -i "$FILTER" | tee -a "$LOG_FILE"
  else
    eval "$CMD" 2>&1 | tee -a "$LOG_FILE"
  fi

  echo "[$(date +%H:%M:%S)] logcat exited — reconnecting in 2s" | tee -a "$LOG_FILE" >&2
  sleep 2
done
