#!/usr/bin/env bash
# Hard-reset Mac-side adb and try every connection path to the moto g 2025.
# Use when adb devices is empty, "offline", or "unauthorized".

set -u

PKG="${CATBIRD_PKG:-blue.catbird.debug}"
HOST="${CATBIRD_ADB_HOST:-192.168.1.160}"

echo "==> kill-server"
adb kill-server
sleep 1

echo "==> start-server"
adb start-server
sleep 1

echo "==> mdns services"
adb mdns services 2>/dev/null || echo "(mdns unavailable)"

echo "==> trying mdns connect targets"
adb mdns services 2>/dev/null \
  | awk '/_adb-tls-connect/{print $NF}' \
  | while read -r target; do
      [[ -z "$target" ]] && continue
      echo "  -> adb connect $target"
      adb connect "$target" 2>&1 | sed 's/^/     /'
    done

echo "==> trying common static endpoints on ${HOST}"
for port in 5555 44609 43683 5037; do
  out=$(adb connect "${HOST}:${port}" 2>&1)
  echo "  ${HOST}:${port} -> ${out}"
done

echo "==> final state"
adb devices -l

echo "==> if still nothing:"
echo "   1. On phone: Settings → Developer → Wireless debugging → toggle OFF/ON"
echo "   2. On phone: tap 'Pair device with pairing code' and run:"
echo "        adb pair ${HOST}:<pair-port>     (paste 6-digit code when prompted)"
echo "   3. Then re-run this script"
