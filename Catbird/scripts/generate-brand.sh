#!/usr/bin/env bash
# Regenerates Catbird brand Kotlin types from docs/brand/tokens/*.pkl
# into app/build/generated/source/brand/. Runs as a preBuild task.
#
# Requires pkl-codegen-kotlin 0.31+ on PATH (install: curl -L -o
# ~/.local/bin/pkl-codegen-kotlin \
#   https://github.com/apple/pkl/releases/download/0.31.1/pkl-codegen-kotlin
# && chmod +x ~/.local/bin/pkl-codegen-kotlin).
set -euo pipefail

PROJECT_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORKSPACE_ROOT="$(cd "$PROJECT_ROOT/../.." && pwd)"
TOKENS_DIR="$WORKSPACE_ROOT/docs/brand/tokens"
OUT="$PROJECT_ROOT/app/build/generated/source/brand/main"

if ! command -v pkl-codegen-kotlin > /dev/null 2>&1; then
  echo "Error: pkl-codegen-kotlin not on PATH." >&2
  echo "Install: curl -L -o ~/.local/bin/pkl-codegen-kotlin 'https://github.com/apple/pkl/releases/download/0.31.1/pkl-codegen-kotlin' && chmod +x ~/.local/bin/pkl-codegen-kotlin" >&2
  exit 1
fi

rm -rf "$OUT"
mkdir -p "$OUT"

pkl-codegen-kotlin \
  --working-dir "$WORKSPACE_ROOT" \
  --rename "catbird=blue.catbird.brand" \
  -o "$OUT" \
  "$TOKENS_DIR/Color.pkl" \
  "$TOKENS_DIR/Space.pkl" \
  "$TOKENS_DIR/Radius.pkl" \
  "$TOKENS_DIR/Type.pkl" \
  "$TOKENS_DIR/Motion.pkl" \
  "$TOKENS_DIR/Material.pkl"

# Post-process: add @Serializable annotations so Brand.kt can decode tokens.json
# via kotlinx.serialization. pkl-codegen-kotlin doesn't support this out of the
# box (the --implement-serializable flag adds java.io.Serializable, not the
# kotlinx annotation).
python3 - "$OUT/kotlin" <<'PYEOF'
import pathlib, re, sys

root = pathlib.Path(sys.argv[1])
for kt in root.rglob("*.kt"):
    src = kt.read_text()
    lines = src.splitlines(keepends=True)
    out = []
    for line in lines:
        if line.startswith("package "):
            out.append(line)
            out.append("\nimport kotlinx.serialization.Serializable\n")
            continue
        m = re.match(r"^(\s*)data class ", line)
        if m:
            out.append(f"{m.group(1)}@Serializable\n")
        out.append(line)
    kt.write_text("".join(out))
PYEOF

# Also emit tokens.json as an asset so callers can decode at runtime
ASSETS="$PROJECT_ROOT/app/src/main/assets/brand"
mkdir -p "$ASSETS"
pkl eval "$TOKENS_DIR/Catbird.pkl" --format json > "$ASSETS/tokens.json"

echo "Generated:"
find "$OUT" -name "*.kt" | sed "s|$OUT/||"
echo ""
echo "Asset: $ASSETS/tokens.json ($(wc -c < "$ASSETS/tokens.json") bytes)"
