#!/usr/bin/env python3
"""Post-process Pkl-generated Kotlin sources for the Catbird brand module.

Runs after the Pkl Gradle plugin's `brandTokens` code generator and
`brandJson` evaluator have produced the raw outputs. This script:

  (1) Injects `@Serializable` annotations (and the corresponding import)
      onto every generated `data class` so kotlinx.serialization can
      decode tokens.json into the typed shape. pkl-codegen-kotlin has
      no native kotlinx-serialization emitter.

  (2) Emits `BrandConstants.kt` — a compile-time `object` holding
      androidx.compose.ui.graphics.Color literals for every palette's
      accentLight/accentDark and the semantic colors. This lets static
      contexts (enum class initializers, top-level `val`s) reference
      brand values without loading tokens.json via a Context.

Usage:
  python3 post-process-brand.py <generated_kt_dir> <tokens_json_path>
"""
from __future__ import annotations

import json
import pathlib
import re
import sys


def inject_serializable(kt_dir: pathlib.Path) -> None:
    """Add `@Serializable` before each `data class` and import the annotation."""
    for kt in kt_dir.rglob("*.kt"):
        # Skip the file we generate ourselves — it doesn't hold data classes.
        if kt.name == "BrandConstants.kt":
            continue
        text = kt.read_text()
        if "@Serializable" in text:
            continue  # idempotent
        lines = text.splitlines(keepends=True)
        out: list[str] = []
        imported = False
        for line in lines:
            if line.startswith("package ") and not imported:
                out.append(line)
                out.append("\nimport kotlinx.serialization.Serializable\n")
                imported = True
                continue
            m = re.match(r"^(\s*)data class ", line)
            if m:
                out.append(f"{m.group(1)}@Serializable\n")
            out.append(line)
        kt.write_text("".join(out))


def emit_brand_constants(out_file: pathlib.Path, tokens_json: pathlib.Path) -> None:
    """Emit `BrandConstants.kt` with Color vals derived from tokens.json."""
    tokens = json.loads(tokens_json.read_text())

    def long_literal(hex6: str) -> str:
        return f"0xFF{hex6.lstrip('#').upper()}"

    palettes = [
        ("catbird",  tokens["color"]["catbird"]),
        ("twilight", tokens["color"]["twilight"]),
        ("lavender", tokens["color"]["lavender"]),
        ("sunrise",  tokens["color"]["sunrise"]),
        ("aurora",   tokens["color"]["aurora"]),
        ("dusk",     tokens["color"]["dusk"]),
        ("midnight", tokens["color"]["midnight"]),
    ]

    lines = [
        "// AUTO-GENERATED from docs/brand/tokens/Catbird.pkl via the",
        "// generateBrandKotlin + postProcessBrandTokens Gradle tasks.",
        "// DO NOT EDIT BY HAND — changes will be overwritten on the next build.",
        "package blue.catbird.brand",
        "",
        "import androidx.compose.ui.graphics.Color",
        "",
        "/**",
        " * Compile-time brand constants. The same values are available at",
        " * runtime via [Brand.tokens] after decoding the bundled tokens.json",
        " * asset; these top-level [Color] vals exist so static-init contexts",
        " * (enum class initializers, top-level val declarations) that cannot",
        " * obtain a Context can still reference brand values.",
        " */",
        "object BrandConstants {",
    ]
    for name, pal in palettes:
        cap = name.capitalize()
        on_accent = pal.get("onAccent", {})
        on_accent_light = on_accent.get("light", "#FFFFFF")
        on_accent_dark = on_accent.get("dark", "#0B0D12")
        lines.append(f"    val {cap}AccentLight     = Color({long_literal(pal['accentLight'])})")
        lines.append(f"    val {cap}AccentDark      = Color({long_literal(pal['accentDark'])})")
        lines.append(f"    val {cap}AccentText      = Color({long_literal(pal['accentText'])})")
        lines.append(f"    val {cap}AccentTextDark  = Color({long_literal(pal['accentTextDark'])})")
        lines.append(f"    val {cap}GradientPartner = Color({long_literal(pal['gradientPartner'])})")
        lines.append(f"    val {cap}OnAccentLight   = Color({long_literal(on_accent_light)})")
        lines.append(f"    val {cap}OnAccentDark    = Color({long_literal(on_accent_dark)})")

    border = tokens["color"]["border"]
    light = tokens["color"]["light"]
    dim = tokens["color"]["dim"]
    true_black = tokens["color"]["trueBlack"]
    lines.extend([
        "",
        "    // Semantic colors — identical across palettes.",
        f"    val Success          = Color({long_literal(tokens['color']['semantic']['success'])})",
        f"    val Warning          = Color({long_literal(tokens['color']['semantic']['warning'])})",
        f"    val Danger           = Color({long_literal(tokens['color']['semantic']['danger'])})",
        f"    val EncryptionShield = Color({long_literal(tokens['color']['semantic']['encryptionShield'])})",
        "",
        "    // Mode-indexed border colors (Color.pkl v0.2.1).",
        f"    val BorderLightSubtle        = Color({long_literal(border['light']['subtle'])})",
        f"    val BorderLightProminent     = Color({long_literal(border['light']['prominent'])})",
        f"    val BorderDimSubtle          = Color({long_literal(border['dim']['subtle'])})",
        f"    val BorderDimProminent       = Color({long_literal(border['dim']['prominent'])})",
        f"    val BorderTrueBlackSubtle    = Color({long_literal(border['trueBlack']['subtle'])})",
        f"    val BorderTrueBlackProminent = Color({long_literal(border['trueBlack']['prominent'])})",
        "",
        "    // Surface & foreground tokens across Light, Dim, and True Black.",
        f"    val LightCanvas           = Color({long_literal(light['canvas'])})",
        f"    val LightCard             = Color({long_literal(light['card'])})",
        f"    val LightElevated         = Color({long_literal(light['elevated'])})",
        f"    val LightGrouped          = Color({long_literal(light['grouped'])})",
        f"    val LightOnSurface        = Color({long_literal(light['onSurface'])})",
        f"    val LightOnSurfaceVariant = Color({long_literal(light['onSurfaceVariant'])})",
        f"    val DimBackground           = Color({long_literal(dim['background'])})",
        f"    val DimSurface              = Color({long_literal(dim['surface'])})",
        f"    val DimSurfaceContainer     = Color({long_literal(dim['surfaceContainer'])})",
        f"    val DimSurfaceContainerHigh = Color({long_literal(dim['surfaceContainerHigh'])})",
        f"    val DimOnSurface            = Color({long_literal(dim['onSurface'])})",
        f"    val DimOnSurfaceVariant     = Color({long_literal(dim['onSurfaceVariant'])})",
        f"    val TrueBlackBackground           = Color({long_literal(true_black['background'])})",
        f"    val TrueBlackSurface              = Color({long_literal(true_black['surface'])})",
        f"    val TrueBlackSurfaceContainer     = Color({long_literal(true_black['surfaceContainer'])})",
        f"    val TrueBlackSurfaceContainerHigh = Color({long_literal(true_black['surfaceContainerHigh'])})",
        f"    val TrueBlackOnSurface            = Color({long_literal(true_black['onSurface'])})",
        f"    val TrueBlackOnSurfaceVariant     = Color({long_literal(true_black['onSurfaceVariant'])})",
        "}",
    ])
    out_file.parent.mkdir(parents=True, exist_ok=True)
    out_file.write_text("\n".join(lines) + "\n")


def main(argv: list[str]) -> int:
    if len(argv) != 3:
        print(f"Usage: {argv[0]} <generated_kt_dir> <tokens_json_path>", file=sys.stderr)
        return 2
    kt_dir = pathlib.Path(argv[1])
    tokens_json = pathlib.Path(argv[2])
    if not kt_dir.is_dir():
        print(f"Error: {kt_dir} is not a directory", file=sys.stderr)
        return 1
    if not tokens_json.is_file():
        print(f"Error: {tokens_json} not found", file=sys.stderr)
        return 1

    inject_serializable(kt_dir)
    emit_brand_constants(kt_dir / "BrandConstants.kt", tokens_json)
    print(f"Post-processed {kt_dir} (added @Serializable + BrandConstants.kt)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
