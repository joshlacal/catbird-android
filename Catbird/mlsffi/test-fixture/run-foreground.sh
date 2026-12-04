#!/usr/bin/env bash
# Run after installing the debug APK and its instrumentation APK on an ARM64 device.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
sdk="$(cd "${CATBIRD_PUSH_FIXTURE_SDK:-$here/../../../../catbird-mls}" && pwd)"
adb="${ANDROID_HOME:?Set ANDROID_HOME}/platform-tools/adb"
export CMAKE_POLICY_VERSION_MINIMUM=3.5
# Build before starting the peer's bounded device connection window.
cargo test --manifest-path "$sdk/Cargo.toml" --locked --test client_live_chat_data_plane --no-run
tmp="$(mktemp -d)"
host_pid=""
port=""
cleanup() {
    if [[ -n "$port" ]]; then "$adb" reverse --remove "tcp:$port" >/dev/null 2>&1 || true; fi
    if [[ -n "$host_pid" ]]; then kill "$host_pid" 2>/dev/null || true; fi
    rm -rf "$tmp"
}
trap cleanup EXIT
for shipping in true false; do
    ready="$tmp/peer-$shipping.json"
    CATBIRD_MOBILE_PEER_READY="$ready" cargo test --manifest-path "$sdk/Cargo.toml" --locked \
        --test client_live_chat_data_plane mobile_peer::round_trip -- --ignored --exact >"$tmp/host.log" 2>&1 &
    host_pid=$!
    for ((i=0; i<60; i++)); do
        if [[ -s "$ready" ]]; then break; fi
        if ! kill -0 "$host_pid" 2>/dev/null; then break; fi
        sleep 1
    done
    if [[ ! -s "$ready" ]]; then cat "$tmp/host.log"; exit 1; fi
    port="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["port"])' "$ready")"
    nonce="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["nonce"])' "$ready")"
    "$adb" reverse "tcp:$port" "tcp:$port" >/dev/null
    test_method=sendThroughShippingClient
    if [[ "$shipping" == false ]]; then test_method=receiveAndReplyThroughForegroundChat; fi
    "$adb" shell am instrument -w -r -e shippingNative "$shipping" -e peerPort "$port" -e peerNonce "$nonce" \
        -e class "blue.catbird.ForegroundPeerInstrumentedTest#$test_method" \
        blue.catbird.debug.test/blue.catbird.ProtocolFixtureTestRunner | tee "$tmp/device.log"
    grep -q '^OK (1 test)' "$tmp/device.log"
    wait "$host_pid"
    host_pid=""
    "$adb" reverse --remove "tcp:$port" >/dev/null
    port=""
done
