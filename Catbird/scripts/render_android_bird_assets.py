"""
Catbird Android 3D Adaptive Launcher Icon & Companion Sprite Generator (Blender 5.x Cycles).

Reuses the canonical iOS v5 3D Catbird rig (`Catbird/tools/bird-art/build_rig.py` +
`render_icons.py`, read-only) so Android shares the exact studio-lit 3D Catbird look
as iOS with zero real-time 3D GPU overhead on low-end phones.

Outputs (under `--android-res-dir`, defaulting to `Catbird/app/src/main/res`):
  1. Adaptive launcher icon foreground (`ic_launcher_foreground.webp`) across
     `drawable-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}` (108/162/216/324/432 px), framed
     strictly inside Android's 66dp inner safe circle of the 108dp adaptive canvas.
  2. Adaptive launcher icon background (`drawable/ic_launcher_background.xml`)
     matching iOS `AppIcon.icon/icon.json`'s rich Catbird cobalt-to-blue gradient.
  3. Material You monochrome vector (`drawable/ic_launcher_monochrome.xml`) traced
     directly from the v5 3D rendered bird silhouette + front eye cutout.
  4. Legacy mipmap icons (`mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png`
     rounded-squircle and `ic_launcher_round.png` circular) Lanczos-3 resampled in
     linear light from the high-res studio composite.
  5. Seven 512x512 transparent 3D companion expression WebPs in `drawable-nodpi/`
     on a 1.4x overhang canvas (zero dark edge fringing via edge color dilation +
     cwebp `-exact`):
       - `bird_companion_rest.webp`
       - `bird_companion_blink.webp`
       - `bird_companion_curious.webp`
       - `bird_companion_thinking.webp`
       - `bird_companion_sleepy.webp`
       - `bird_companion_happy.webp`
       - `bird_companion_chirp.webp`
  6. Optional studio QA contact sheet PNG (`--contact-sheet <abs-path>`) showing
     all Android adaptive masks (Circle, Squircle, Rounded Square, Teardrop,
     Monochrome, Legacy Square & Round) plus all 7 decoded WebP sprites on Light
     (`#FFFFFF`), Dim (`#1D1F26`), and True Black (`#000000`).

Usage:
  /opt/homebrew/bin/blender --background --python Catbird/scripts/render_android_bird_assets.py -- \\
      --samples 192 --sprite-samples 160 \\
      --contact-sheet /path/to/android_3d_bird_qa_contact_sheet.png
"""

from __future__ import annotations

import argparse
import math
import os
import shutil
import subprocess
import sys
import tempfile
from collections import deque

sys.dont_write_bytecode = True

import bmesh
import bpy
import numpy as np
from mathutils import Matrix, Quaternion, Vector
from mathutils.bvhtree import BVHTree

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))


def _resolve_bird_art_dir(explicit: str | None) -> str:
    candidates = []
    if explicit:
        candidates.append(explicit)
    # Typical layouts:
    # - android/Catbird/scripts/ -> ../../.. -> workspace root -> Catbird/tools/bird-art
    # - .jj-ws/<name>/Catbird/scripts/ -> ../../../.. -> workspace root -> Catbird/tools/bird-art
    # - Relative ../../Catbird/tools/bird-art from android repo root
    for rel in (
        os.path.join(SCRIPT_DIR, "..", "..", "Catbird", "tools", "bird-art"),
        os.path.join(SCRIPT_DIR, "..", "..", "..", "Catbird", "tools", "bird-art"),
        os.path.join(SCRIPT_DIR, "..", "..", "..", "..", "Catbird", "tools", "bird-art"),
        "/Users/joshlacalamito/Developer/Catbird+Petrel/Catbird/tools/bird-art",
    ):
        candidates.append(os.path.normpath(rel))
    for path in candidates:
        if os.path.isfile(os.path.join(path, "build_rig.py")) and os.path.isfile(
            os.path.join(path, "render_icons.py")
        ):
            return path
    raise FileNotFoundError(
        "Could not locate canonical iOS bird-art tools (build_rig.py + render_icons.py). "
        f"Searched: {candidates}. Pass --bird-art-dir explicitly."
    )


def _resolve_fallback_usdz(bird_art_dir: str, explicit: str | None) -> str | None:
    if explicit and os.path.isfile(explicit):
        return explicit
    candidate = os.path.normpath(
        os.path.join(bird_art_dir, "..", "..", "Catbird", "Resources", "Models", "Catbird.usdz")
    )
    return candidate if os.path.isfile(candidate) else None


def _preparse_bird_art_dir() -> str | None:
    argv = sys.argv[sys.argv.index("--") + 1 :] if "--" in sys.argv else []
    for idx, tok in enumerate(argv):
        if tok == "--bird-art-dir" and idx + 1 < len(argv):
            return argv[idx + 1]
        if tok.startswith("--bird-art-dir="):
            return tok.split("=", 1)[1]
    return None


BIRD_ART_DIR = _resolve_bird_art_dir(_preparse_bird_art_dir())
if BIRD_ART_DIR not in sys.path:
    sys.path.insert(0, BIRD_ART_DIR)

import build_rig  # noqa: E402
import render_icons  # noqa: E402


# ---------------------------------------------------------------------------
# Constants: Android Adaptive Icon & Companion Framing
# ---------------------------------------------------------------------------

# Adaptive icon density table (108dp canvas -> px)
ADAPTIVE_FG_DENSITIES: list[tuple[str, int]] = [
    ("drawable-mdpi", 108),
    ("drawable-hdpi", 162),
    ("drawable-xhdpi", 216),
    ("drawable-xxhdpi", 324),
    ("drawable-xxxhdpi", 432),
]

# Legacy mipmap density table (48dp icon -> px)
LEGACY_MIPMAP_DENSITIES: list[tuple[str, int]] = [
    ("mipmap-mdpi", 48),
    ("mipmap-hdpi", 72),
    ("mipmap-xhdpi", 96),
    ("mipmap-xxhdpi", 144),
    ("mipmap-xxxhdpi", 192),
]

# Android adaptive icon canvas math:
# Full canvas = 108dp, visible mask = 72dp (radius 36dp), safe inner zone = 66dp (radius 33dp).
# Target bird bounding-circle radius = 29.2dp (diameter 58.4dp = 81.1% of 72dp visible mask,
# giving generous royal-blue breathing room above the dark cap inside Circle/Teardrop masks
# while staying strictly inside the 66dp safe circle).
ADAPTIVE_CANVAS_DP = 108.0
ADAPTIVE_SAFE_RADIUS_DP = 33.0
ADAPTIVE_TARGET_BIRD_RADIUS_DP = 29.2
MONOCHROME_YAW_DEG = 22.0

# Companion sprites: 512x512 on a 1.4x overhang transparent canvas
# (rest bird height = 1 / 1.4 = 71.4% of canvas, matching iOS LaunchIcon@2x h_frac=0.722).
COMPANION_SPRITE_RES = 512
COMPANION_TARGET_HEIGHT_FRAC = 0.715

# Default studio lighting matching iOS AppIcon.icon (`DefaultLight`) & `BirdSpinnerLighting.swift`
STUDIO_WORLD = {
    "bottom_color": (0.22, 0.52, 1.00),
    "top_color": (0.80, 0.90, 1.00),
    "bottom_strength": 0.72,
    "top_strength": 0.58,
    "glossy_color": (0.92, 0.95, 1.00),
    "glossy_gain_main": 0.45,
    "glossy_gain_rim": 0.12,
    "glossy_floor": 0.06,
}

STUDIO_SUN = {
    "energy": 1.30,
    "color": (1.00, 0.95, 0.88),
    "angle": 42.0,
    "quat": render_icons.ICON_SUN_QUAT,
}

STUDIO_EYE_GLOW = ((0.10, 0.20, 0.42), 0.50)

# Rich Catbird blue gradient matching iOS AppIcon.icon/icon.json & render_icons.py DefaultLight
ICON_BG_STOPS = [(0.0, "#00308C"), (0.70, "#5192FF"), (1.0, "#5192FF")]
ICON_BG_GLOW = (0.55, 0.88, 0.72, "#7EB4FF", 0.06)
ICON_BG_VIGNETTE = 0.04

# 7 Companion expression definitions (neutral studio lighting across all 7 per 10-delight.md)
COMPANION_SPRITES: list[dict] = [
    {
        "name": "bird_companion_rest",
        "label": "REST",
        "pose": {},
        "cheek_smooth": False,
        "throat_scale": (1.0, 1.0, 1.0),
    },
    {
        "name": "bird_companion_blink",
        "label": "BLINK",
        "pose": {
            "extra_pitch_deg": 0.6,
            "scale_xyz": (1.006, 1.006, 0.992),
            "upper_lid_deg": 82.0,
            "lower_lid_deg": 64.0,
            "squint_deg": 0.0,
        },
        "cheek_smooth": False,
        "throat_scale": (1.0, 1.0, 1.0),
    },
    {
        "name": "bird_companion_curious",
        "label": "CURIOUS",
        "pose": {
            "extra_yaw_deg": -6.5,
            "extra_pitch_deg": -3.0,
            "extra_roll_deg": -9.0,
            "scale_xyz": (0.994, 0.994, 1.012),
            "glint_pitch_deg": -4.0,
            "glint_yaw_deg": -3.0,
        },
        "cheek_smooth": False,
        "throat_scale": (1.0, 1.0, 1.0),
    },
    {
        "name": "bird_companion_thinking",
        "label": "THINKING",
        "pose": {
            "extra_yaw_deg": 2.5,
            "extra_pitch_deg": -10.0,
            "extra_roll_deg": 4.0,
            "glint_pitch_deg": -5.0,
            "glint_yaw_deg": 2.5,
        },
        "cheek_smooth": False,
        "throat_scale": (1.0, 1.0, 1.0),
    },
    {
        "name": "bird_companion_sleepy",
        "label": "SLEEPY",
        "pose": {
            "extra_yaw_deg": -2.0,
            "extra_pitch_deg": 5.0,
            "extra_roll_deg": 3.0,
            "scale_xyz": (1.028, 1.028, 0.960),
            "upper_lid_deg": 50.0,
            "lower_lid_deg": 0.0,
            "squint_deg": 0.0,
            "glint_pitch_deg": 2.5,
        },
        "cheek_smooth": False,
        "throat_scale": (1.0, 1.0, 1.0),
    },
    {
        "name": "bird_companion_happy",
        "label": "HAPPY",
        "pose": {
            "extra_yaw_deg": -9.0,
            "extra_pitch_deg": -2.0,
            "extra_roll_deg": -4.0,
            "scale_xyz": (1.018, 1.018, 0.985),
            "upper_lid_deg": 126.0,
            "lower_lid_deg": 0.0,
            "squint_deg": 86.0,
        },
        "cheek_smooth": True,
        "throat_scale": (1.0, 1.0, 1.0),
    },
    {
        "name": "bird_companion_chirp",
        "label": "CHIRP",
        "pose": {
            "extra_yaw_deg": -8.5,
            "extra_pitch_deg": -4.5,
            "extra_roll_deg": -3.0,
            "scale_xyz": (0.986, 0.986, 1.020),
            "beak_u_deg": -6.0,
            "beak_l_deg": 18.5,
            "glint_pitch_deg": -3.5,
            "glint_yaw_deg": -2.5,
        },
        "cheek_smooth": False,
        "throat_scale": (1.06, 1.0, 0.92),
    },
]


# ---------------------------------------------------------------------------
# Rig Loading (Canonical Blend Primary + Clean Catbird.usdz Fallback)
# ---------------------------------------------------------------------------

def load_rig_scene(source_blend: str, fallback_usdz: str | None) -> tuple[dict, str]:
    """Load the v5 Catbird rig from canonical Catbird-realtime.blend, falling back cleanly
    to importing Catbird.usdz if the external .blend file is absent.
    """
    if source_blend and os.path.isfile(source_blend):
        print(f"Loading canonical v5 rig from blend: {source_blend}")
        rig = build_rig.build_rig_scene(source_blend=source_blend, optimize=False)
        return rig, "blend"

    if not fallback_usdz or not os.path.isfile(fallback_usdz):
        raise FileNotFoundError(
            f"Neither source blend ({source_blend}) nor fallback USDZ ({fallback_usdz}) exists."
        )

    print(f"Source blend absent; falling back cleanly to USDZ: {fallback_usdz}")
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.wm.usd_import(filepath=fallback_usdz, import_materials=True, read_mesh_uvs=True)

    # Unparent Catbird from USDZ Y-up Root so local coordinates match Catbird-realtime.blend (-Y fwd, +Z up)
    catbird = bpy.data.objects["Catbird"]
    catbird.parent = None
    catbird.location = (0.0, 0.0, 0.0)
    catbird.scale = (1.0, 1.0, 1.0)
    catbird.rotation_mode = "QUATERNION"
    catbird.rotation_quaternion = Quaternion((1.0, 0.0, 0.0, 0.0))

    root = bpy.data.objects.get("Root")
    if root is not None:
        bpy.data.objects.remove(root, do_unlink=True)

    rig: dict = {
        "catbird": catbird,
        "head": bpy.data.objects["Head"],
        "eye_l": bpy.data.objects["EyeL"],
        "eye_r": bpy.data.objects["EyeR"],
        "beak_pivot": bpy.data.objects["Beak"],
        "beak_u": bpy.data.objects["BeakUpper"],
        "beak_l": bpy.data.objects["BeakLower"],
        "beak_throat": bpy.data.objects["BeakThroat"],
    }
    for side in ("L", "R"):
        rig[f"socket_{side}"] = bpy.data.objects[f"EyeSocket{side}"]
        rig[f"lid_u_{side}"] = bpy.data.objects[f"LidUpper{side}"]
        rig[f"lid_l_{side}"] = bpy.data.objects[f"LidLower{side}"]
        rig[f"squint_{side}"] = bpy.data.objects[f"SquintArc{side}"]
        rig[f"gaze_{side}"] = bpy.data.objects[f"Eye{side}Gaze"]
        for key in (f"lid_u_{side}", f"lid_l_{side}", f"squint_{side}", f"gaze_{side}"):
            rig[key].rotation_mode = "XYZ"
    rig["beak_u"].rotation_mode = "XYZ"
    rig["beak_l"].rotation_mode = "XYZ"
    return rig, "usdz"


def polish_materials_safe(rig: dict) -> dict:
    """Apply `render_icons.polish_icon_materials` when full Principled/Image nodes are present,
    with safe fallbacks for USDZ-imported node graphs.
    """
    try:
        return render_icons.polish_icon_materials(rig)
    except StopIteration:
        # USDZ fallback: still enable smooth subdivision and glossy/shadow flags
        head = rig["head"]
        sub = head.modifiers.new("IconSmooth", "SUBSURF")
        sub.levels = 1
        sub.render_levels = 1
        for ob in bpy.data.objects:
            if ob.type == "MESH":
                ob.visible_glossy = False
                if any(k in ob.name for k in ("Glint", "SquintArc", "Lid")):
                    ob.visible_shadow = False
        return {"eye_bsdf": None, "eye_glow_mult": None}


def apply_studio_lighting(sc, sun_ob, rim_ob, mat_handles: dict) -> None:
    render_icons.configure_world(sc, **STUDIO_WORLD)
    sun_ob.data.energy = STUDIO_SUN["energy"]
    sun_ob.data.color = STUDIO_SUN["color"]
    sun_ob.data.angle = math.radians(STUDIO_SUN["angle"])
    sun_ob.rotation_quaternion = STUDIO_SUN["quat"].copy()
    rim_ob.data.energy = 0.0
    if mat_handles.get("eye_bsdf") is not None and mat_handles.get("eye_glow_mult") is not None:
        eye_col, eye_str = STUDIO_EYE_GLOW
        mat_handles["eye_bsdf"].inputs["Emission Color"].default_value = (*eye_col, 1.0)
        mat_handles["eye_glow_mult"].inputs[1].default_value = eye_str / 0.21


# ---------------------------------------------------------------------------
# Camera Framing Solver (Exact World-Space Projection of Rest-Pose Bird)
# ---------------------------------------------------------------------------

def measure_bird_world_xy(rig: dict) -> tuple[np.ndarray, np.ndarray]:
    """Evaluate posed bird mesh vertices in world space (XY projected onto ortho camera plane)."""
    depsgraph = bpy.context.evaluated_depsgraph_get()
    xs, ys = [], []

    def _collect(ob):
        if ob.type == "MESH" and not any(k in ob.name for k in ("Lid", "SquintArc", "BeakThroat")):
            ob_eval = ob.evaluated_get(depsgraph)
            me = ob_eval.to_mesh()
            mw = ob_eval.matrix_world
            for v in me.vertices:
                p = mw @ v.co
                xs.append(p.x)
                ys.append(p.y)
            ob_eval.to_mesh_clear()
        for ch in ob.children:
            _collect(ch)

    _collect(rig["catbird"])
    return np.array(xs, dtype=np.float64), np.array(ys, dtype=np.float64)


def min_enclosing_circle_approx(xs: np.ndarray, ys: np.ndarray) -> tuple[float, float, float]:
    """Compute exact minimum enclosing circle (cx, cy, r) via convex hull + iterative refinement."""
    # Sample boundary points along 180 angular directions for fast exact hull approximation
    cx = float(0.5 * (xs.min() + xs.max()))
    cy = float(0.5 * (ys.min() + ys.max()))
    angles = np.linspace(0.0, 2.0 * math.pi, 180, endpoint=False)
    hull_pts = []
    for a in angles:
        proj = xs * math.cos(a) + ys * math.sin(a)
        i = int(np.argmax(proj))
        hull_pts.append((float(xs[i]), float(ys[i])))
    pts = np.unique(np.array(hull_pts, dtype=np.float64), axis=0)

    # Coordinate-descent refinement minimizing max distance from (cx, cy) to hull points
    step = float(max(xs.max() - xs.min(), ys.max() - ys.min())) * 0.25
    while step > 1e-6:
        improved = True
        while improved:
            improved = False
            best_r = float(np.hypot(pts[:, 0] - cx, pts[:, 1] - cy).max())
            for dx, dy in ((step, 0), (-step, 0), (0, step), (0, -step),
                           (step, step), (step, -step), (-step, step), (-step, -step)):
                r = float(np.hypot(pts[:, 0] - (cx + dx), pts[:, 1] - (cy + dy)).max())
                if r < best_r - 1e-9:
                    cx += dx
                    cy += dy
                    best_r = r
                    improved = True
        step *= 0.5
    radius = float(np.hypot(pts[:, 0] - cx, pts[:, 1] - cy).max())
    return cx, cy, radius


def solve_adaptive_camera(rig: dict, extra_yaw_deg: float = 0.0, optical_y_shift: float = 0.16) -> tuple[Vector, float]:
    """Compute orthographic camera (loc, ortho_scale) so the posed 3D bird fits
    strictly inside Android's 66dp inner safe circle of the 108dp adaptive canvas,
    with a subtle optical downward nudge so the dark crown never crowds the top edge
    of circular launcher masks.
    """
    render_icons.pose_bird_for_icon(rig, extra_yaw_deg=extra_yaw_deg)
    bpy.context.view_layer.update()
    xs, ys = measure_bird_world_xy(rig)
    cx, cy, r_bird = min_enclosing_circle_approx(xs, ys)
    ortho_scale = r_bird * (ADAPTIVE_CANVAS_DP / ADAPTIVE_TARGET_BIRD_RADIUS_DP)
    cam_loc = Vector((cx, cy + optical_y_shift, 20.0))
    tag = "monochrome" if abs(extra_yaw_deg) > 1e-3 else "adaptive icon"
    print(
        f"Solved {tag} camera: center=({cam_loc.x:.4f}, {cam_loc.y:.4f}), "
        f"bird_r={r_bird:.4f}, ortho_scale={ortho_scale:.4f} "
        f"(target_r={ADAPTIVE_TARGET_BIRD_RADIUS_DP:.1f}dp / safe={ADAPTIVE_SAFE_RADIUS_DP:.1f}dp)"
    )
    return cam_loc, ortho_scale


def solve_companion_camera(rig: dict) -> tuple[Vector, float]:
    """Compute orthographic camera (loc, ortho_scale) for the 7 companion sprites on a
    1.4x overhang canvas (rest height ~71.5% of canvas, matching iOS LaunchIcon).
    """
    render_icons.pose_bird_for_icon(rig)
    bpy.context.view_layer.update()
    xs, ys = measure_bird_world_xy(rig)
    cx = float(0.5 * (xs.min() + xs.max()))
    cy = float(0.5 * (ys.min() + ys.max()))
    h_bird = float(ys.max() - ys.min())
    w_bird = float(xs.max() - xs.min())
    span = max(h_bird, w_bird)
    ortho_scale = span / COMPANION_TARGET_HEIGHT_FRAC
    # Keep a tiny upward bias so open-beak chirp and curious tilt stay centered
    cam_loc = Vector((cx, cy + 0.04 * h_bird, 20.0))
    print(
        f"Solved companion camera (1.4x overhang): center=({cam_loc.x:.4f}, {cam_loc.y:.4f}), "
        f"span={span:.4f}, ortho_scale={ortho_scale:.4f}"
    )
    return cam_loc, ortho_scale


# ---------------------------------------------------------------------------
# Edge Color Dilation (Zero Dark Fringing) & WebP Encode / Decode
# ---------------------------------------------------------------------------

def dilate_transparent_edges(arr_srgb: np.ndarray, bleed_passes: int = 16) -> np.ndarray:
    """Bleed valid edge RGB colors outward into transparent pixels (`alpha == 0`) while
    keeping the alpha channel bit-exact. Eliminates dark YUV block halos in lossy WebP
    and dark seams during Android Compose/Skia bilinear downscaling.
    """
    out = arr_srgb.astype(np.float32).copy()
    rgb = out[:, :, :3]
    alpha = out[:, :, 3]

    # Pixels with alpha > 0.03 hold reliable straight-alpha RGB from Cycles;
    # ultra-faint sub-pixel fringe (0 < alpha <= 0.03) inherits clean neighbor RGB
    # so 8-bit unpremultiply noise can never create dark specks.
    valid = alpha > 0.03
    if not np.any(valid):
        return out

    # Compute mean edge color to seed far-away transparent region for better WebP compression
    edge_band = valid & (alpha < 0.95)
    fill_rgb = rgb[edge_band].mean(axis=0) if np.any(edge_band) else rgb[valid].mean(axis=0)

    work = np.where(valid[:, :, None], rgb, 0.0)
    known = valid.astype(np.float32)

    shifts = [
        (-1, 0, 1.0), (1, 0, 1.0), (0, -1, 1.0), (0, 1, 1.0),
        (-1, -1, 0.707), (-1, 1, 0.707), (1, -1, 0.707), (1, 1, 0.707),
    ]

    for _ in range(bleed_passes):
        need = known < 0.5
        if not np.any(need):
            break
        acc_rgb = np.zeros_like(work)
        acc_w = np.zeros_like(known)
        pad_rgb = np.pad(work, ((1, 1), (1, 1), (0, 0)), mode="edge")
        pad_k = np.pad(known, ((1, 1), (1, 1)), mode="edge")
        h, w = known.shape
        for dy, dx, wt in shifts:
            y0, x0 = 1 + dy, 1 + dx
            nk = pad_k[y0 : y0 + h, x0 : x0 + w] * wt
            acc_rgb += pad_rgb[y0 : y0 + h, x0 : x0 + w, :] * nk[:, :, None]
            acc_w += nk
        fillable = need & (acc_w > 1e-6)
        if not np.any(fillable):
            break
        work[fillable] = acc_rgb[fillable] / acc_w[fillable, None]
        known[fillable] = 1.0

    # Fill any remaining distant alpha==0 pixels with uniform edge tone so cwebp compresses tightly
    still_empty = known < 0.5
    work[still_empty] = fill_rgb

    out[:, :, :3] = np.clip(work, 0.0, 1.0)
    out[:, :, 3] = np.clip(alpha, 0.0, 1.0)
    return out


def encode_webp_clean(
    arr_srgb: np.ndarray,
    out_path: str,
    quality: int = 92,
    allow_lossless_if_smaller: bool = True,
) -> int:
    """Encode a straight-alpha RGBA float32 sRGB array to WebP using cwebp with edge
    dilation + `-exact` so transparent areas never bleed black into the silhouette.
    Returns output file size in bytes.
    """
    cwebp = shutil.which("cwebp") or "/opt/homebrew/bin/cwebp"
    if not os.path.isfile(cwebp):
        raise RuntimeError(f"cwebp not found at {cwebp}")

    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    bled = dilate_transparent_edges(arr_srgb, bleed_passes=16)
    arr_u8 = np.clip(np.round(bled * 255.0), 0, 255).astype(np.uint8)

    with tempfile.TemporaryDirectory(prefix="catbird_webp_") as td:
        tmp_png = os.path.join(td, "in.png")
        tmp_lossy = os.path.join(td, "lossy.webp")
        tmp_lossless = os.path.join(td, "lossless.webp")
        render_icons.write_png_u8(tmp_png, arr_u8)

        subprocess.run(
            [
                cwebp,
                "-quiet",
                "-q", str(quality),
                "-alpha_q", "100",
                "-alpha_filter", "best",
                "-m", "6",
                "-sharp_yuv",
                "-exact",
                tmp_png,
                "-o", tmp_lossy,
            ],
            check=True,
        )
        chosen = tmp_lossy
        if allow_lossless_if_smaller:
            subprocess.run(
                [cwebp, "-quiet", "-lossless", "-z", "9", "-exact", tmp_png, "-o", tmp_lossless],
                check=True,
            )
            if os.path.getsize(tmp_lossless) <= os.path.getsize(tmp_lossy):
                chosen = tmp_lossless
        shutil.copyfile(chosen, out_path)
    return os.path.getsize(out_path)


def decode_webp_float_srgb(path: str) -> np.ndarray:
    """Decode an actual saved WebP file via dwebp -> Blender PNG load so QA inspects
    the exact compressed pixels Android will decode at runtime.
    """
    dwebp = shutil.which("dwebp") or "/opt/homebrew/bin/dwebp"
    with tempfile.NamedTemporaryFile(suffix=".png", delete=False) as tf:
        tmp_png = tf.name
    try:
        subprocess.run([dwebp, "-quiet", path, "-o", tmp_png], check=True)
        return render_icons.load_png_float_srgb(tmp_png)
    finally:
        if os.path.exists(tmp_png):
            os.remove(tmp_png)


# ---------------------------------------------------------------------------
# Android Adaptive Icon XML Generators (Background + Traced Monochrome)
# ---------------------------------------------------------------------------

def write_adaptive_background_xml(out_path: str) -> None:
    """Write `res/drawable/ic_launcher_background.xml` matching iOS AppIcon.icon's rich
    cobalt-to-Catbird-blue vertical gradient across the 72dp visible viewport (y=18..90)
    with linear-light intermediate stops so Android's sRGB interpolation stays silky-smooth.
    """
    bg = render_icons.make_gradient_bg(
        1024,
        1024,
        stops=ICON_BG_STOPS,
        radial_glow=ICON_BG_GLOW,
        vignette_strength=ICON_BG_VIGNETTE,
    )
    mid_col = bg[:, 512, :]  # (1024, 3) sRGB float32

    def _hex_at(frac: float) -> str:
        y = int(round(max(0.0, min(1.0, frac)) * (mid_col.shape[0] - 1)))
        r, g, b = [int(round(max(0.0, min(1.0, float(v))) * 255.0)) for v in mid_col[y]]
        return f"#FF{r:02X}{g:02X}{b:02X}"

    offsets = [0.00, 0.22, 0.45, 0.70, 0.86, 1.00]
    items_xml = "\n".join(
        f'                <item android:offset="{off:.2f}" android:color="{_hex_at(off)}" />'
        for off in offsets
    )
    xml = f"""<?xml version="1.0" encoding="utf-8"?>
<!--
  Catbird Android adaptive-icon background: rich Catbird Blue vertical gradient
  matching iOS AppIcon.icon/icon.json (#00308C -> #5192FF -> luminous bottom sky)
  across the central 72dp visible viewport (y=18..90) of the 108dp adaptive canvas.
  Generated by Catbird/scripts/render_android_bird_assets.py.
-->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">

    <path android:pathData="M0,0 L108,0 L108,108 L0,108 Z">
        <aapt:attr name="android:fillColor">
            <gradient
                android:type="linear"
                android:startX="54"
                android:startY="18"
                android:endX="54"
                android:endY="90">
{items_xml}
            </gradient>
        </aapt:attr>
    </path>
</vector>
"""
    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    with open(out_path, "w", encoding="utf-8") as f:
        f.write(xml)
    print(f"WROTE BACKGROUND XML  : {out_path}")


def _trace_alpha_contour_marching_squares(alpha: np.ndarray, level: float = 0.5) -> np.ndarray:
    """Extract the longest closed contour from a 2D float mask using marching squares.
    Returns (N, 2) array of (x, y) coordinates in pixel units.
    """
    h, w = alpha.shape
    # Pad by 1 zero pixel so contour never touches image border
    grid = np.pad(alpha, ((1, 1), (1, 1)), mode="constant", constant_values=0.0)
    gh, gw = grid.shape

    # Edge endpoints for each of the 16 marching-squares cell configurations
    # Edges: 0=top (y, x..x+1), 1=right (x+1, y..y+1), 2=bottom (y+1, x..x+1), 3=left (x, y..y+1)
    # Corner bits: TL=8, TR=4, BR=2, BL=1
    ms_table = {
        1: [(3, 2)],
        2: [(2, 1)],
        3: [(3, 1)],
        4: [(0, 1)],
        5: [(3, 0), (2, 1)],
        6: [(0, 2)],
        7: [(3, 0)],
        8: [(0, 3)],
        9: [(0, 2)],
        10: [(0, 1), (3, 2)],
        11: [(0, 1)],
        12: [(1, 3)],
        13: [(1, 2)],
        14: [(2, 3)],
    }

    def edge_pt(cy: int, cx: int, edge_id: int) -> tuple[float, float]:
        if edge_id == 0:
            v0, v1 = float(grid[cy, cx]), float(grid[cy, cx + 1])
            t = (level - v0) / (v1 - v0) if abs(v1 - v0) > 1e-8 else 0.5
            return (cx + t - 1.0, cy - 1.0)
        if edge_id == 1:
            v0, v1 = float(grid[cy, cx + 1]), float(grid[cy + 1, cx + 1])
            t = (level - v0) / (v1 - v0) if abs(v1 - v0) > 1e-8 else 0.5
            return (cx + 1.0 - 1.0, cy + t - 1.0)
        if edge_id == 2:
            v0, v1 = float(grid[cy + 1, cx]), float(grid[cy + 1, cx + 1])
            t = (level - v0) / (v1 - v0) if abs(v1 - v0) > 1e-8 else 0.5
            return (cx + t - 1.0, cy + 1.0 - 1.0)
        v0, v1 = float(grid[cy, cx]), float(grid[cy + 1, cx])
        t = (level - v0) / (v1 - v0) if abs(v1 - v0) > 1e-8 else 0.5
        return (cx - 1.0, cy + t - 1.0)

    def edge_key(cy: int, cx: int, edge_id: int) -> tuple[int, int, int]:
        # Canonical undirected cell-edge identifier
        if edge_id == 0:
            return (0, cy, cx)
        if edge_id == 2:
            return (0, cy + 1, cx)
        if edge_id == 3:
            return (1, cy, cx)
        return (1, cy, cx + 1)

    adj: dict[tuple[int, int, int], list[tuple[tuple[int, int, int], tuple[float, float]]]] = {}
    pts_map: dict[tuple[int, int, int], tuple[float, float]] = {}

    tl = grid[:-1, :-1] >= level
    tr = grid[:-1, 1:] >= level
    br = grid[1:, 1:] >= level
    bl = grid[1:, :-1] >= level
    codes = (tl.astype(np.int32) << 3) | (tr.astype(np.int32) << 2) | (br.astype(np.int32) << 1) | bl.astype(np.int32)
    active = np.argwhere((codes > 0) & (codes < 15))

    for cy, cx in active:
        cy_i, cx_i = int(cy), int(cx)
        for e0, e1 in ms_table[int(codes[cy_i, cx_i])]:
            k0 = edge_key(cy_i, cx_i, e0)
            k1 = edge_key(cy_i, cx_i, e1)
            if k0 not in pts_map:
                pts_map[k0] = edge_pt(cy_i, cx_i, e0)
            if k1 not in pts_map:
                pts_map[k1] = edge_pt(cy_i, cx_i, e1)
            adj.setdefault(k0, []).append((k1, pts_map[k1]))
            adj.setdefault(k1, []).append((k0, pts_map[k0]))

    visited: set[tuple[int, int, int]] = set()
    best_loop: list[tuple[float, float]] = []

    for start in adj:
        if start in visited:
            continue
        loop = []
        cur = start
        prev = None
        while True:
            visited.add(cur)
            loop.append(pts_map[cur])
            nxt = None
            for cand, _ in adj.get(cur, []):
                if cand != prev and cand not in visited:
                    nxt = cand
                    break
            if nxt is None:
                break
            prev, cur = cur, nxt
        if len(loop) > len(best_loop):
            best_loop = loop

    return np.array(best_loop, dtype=np.float64)


def _rdp_indices(pts: np.ndarray, eps: float) -> list[int]:
    """Ramer-Douglas-Peucker simplification returning kept indices of an open polyline."""
    if len(pts) <= 2:
        return list(range(len(pts)))
    a, b = pts[0], pts[-1]
    ab = b - a
    ab_len = float(np.hypot(ab[0], ab[1]))
    if ab_len < 1e-9:
        dists = np.hypot(pts[:, 0] - a[0], pts[:, 1] - a[1])
    else:
        dists = np.abs(ab[0] * (a[1] - pts[:, 1]) - (a[0] - pts[:, 0]) * ab[1]) / ab_len
    idx = int(np.argmax(dists[1:-1])) + 1
    if dists[idx] > eps:
        left = _rdp_indices(pts[: idx + 1], eps)
        right = _rdp_indices(pts[idx:], eps)
        return left[:-1] + [idx + r for r in right]
    return [0, len(pts) - 1]


def contour_to_smooth_svg_path(pts_dp: np.ndarray, rdp_eps: float = 0.28) -> str:
    """Convert a closed contour in 108dp coordinates into a crisp SVG cubic Bezier path,
    preserving sharp beak tip corners while fitting smooth Catmull-Rom cubics along the
    rounded head and chin.
    """
    # Ensure consistent clockwise orientation in SVG Y-down space
    area2 = float(
        np.sum(pts_dp[:, 0] * np.roll(pts_dp[:, 1], -1) - np.roll(pts_dp[:, 0], -1) * pts_dp[:, 1])
    )
    if area2 < 0:
        pts_dp = pts_dp[::-1].copy()

    # Roll so index 0 is the exact rightmost beak tip (guarantees razor-sharp beak apex!)
    tip_idx = int(np.argmax(pts_dp[:, 0]))
    pts_dp = np.roll(pts_dp, -tip_idx, axis=0)

    # Simplify the closed loop by splitting at the beak tip and farthest opposite point
    opp_idx = int(np.argmax(np.hypot(pts_dp[:, 0] - pts_dp[0, 0], pts_dp[:, 1] - pts_dp[0, 1])))
    seg1 = pts_dp[: opp_idx + 1]
    seg2 = np.vstack([pts_dp[opp_idx:], pts_dp[0:1]])

    k1 = _rdp_indices(seg1, eps=rdp_eps)
    k2 = _rdp_indices(seg2, eps=rdp_eps)
    ctrl = np.vstack([seg1[k1[:-1]], seg2[k2[:-1]]])
    n = len(ctrl)

    # Detect sharp corner vertices (turning angle > 36 deg, e.g. beak tip & beak-cheek creases)
    sharp = np.zeros(n, dtype=bool)
    sharp[0] = True  # Beak tip is always crisp
    for i in range(n):
        p_prev = ctrl[(i - 1) % n]
        p_cur = ctrl[i]
        p_next = ctrl[(i + 1) % n]
        v1 = p_cur - p_prev
        v2 = p_next - p_cur
        n1 = float(np.hypot(v1[0], v1[1]))
        n2 = float(np.hypot(v2[0], v2[1]))
        if n1 > 1e-6 and n2 > 1e-6:
            cos_ang = max(-1.0, min(1.0, float(np.dot(v1, v2) / (n1 * n2))))
            if math.degrees(math.acos(cos_ang)) > 36.0:
                sharp[i] = True

    # Emit smooth Catmull-Rom cubic segments (clamping tangents to chord at sharp corners)
    cmds = [f"M{ctrl[0, 0]:.2f},{ctrl[0, 1]:.2f}"]
    for i in range(n):
        p0 = ctrl[(i - 1) % n]
        p1 = ctrl[i]
        p2 = ctrl[(i + 1) % n]
        p3 = ctrl[(i + 2) % n]

        if sharp[i]:
            t1 = (p2 - p1) / 3.0
        else:
            t1 = (p2 - p0) / 6.0

        if sharp[(i + 1) % n]:
            t2 = (p2 - p1) / 3.0
        else:
            t2 = (p3 - p1) / 6.0

        # Prevent overshoot when adjacent chords differ strongly in length
        chord = float(np.hypot(*(p2 - p1)))
        for vec_name, vec in (("t1", t1), ("t2", t2)):
            vlen = float(np.hypot(vec[0], vec[1]))
            if vlen > chord * 0.45 and vlen > 1e-6:
                scaled = vec * (chord * 0.45 / vlen)
                if vec_name == "t1":
                    t1 = scaled
                else:
                    t2 = scaled

        c1 = p1 + t1
        c2 = p2 - t2
        cmds.append(
            f"C{c1[0]:.2f},{c1[1]:.2f} {c2[0]:.2f},{c2[1]:.2f} {p2[0]:.2f},{p2[1]:.2f}"
        )
    cmds.append("Z")
    return " ".join(cmds)


def render_front_eye_mask_dp(
    rig: dict,
    cam_loc: Vector,
    ortho_scale: float,
    extra_yaw_deg: float = MONOCHROME_YAW_DEG,
) -> tuple[float, float, float]:
    """Project `EyeR` (the large front viewer-facing eye when the bird faces right)
    analytically through the monochrome orthographic camera to obtain its exact
    (cx_dp, cy_dp, radius_dp) in 108dp coordinates.
    """
    render_icons.pose_bird_for_icon(rig, extra_yaw_deg=extra_yaw_deg)
    bpy.context.view_layer.update()
    depsgraph = bpy.context.evaluated_depsgraph_get()
    eye_eval = rig["eye_r"].evaluated_get(depsgraph)
    me = eye_eval.to_mesh()
    mw = eye_eval.matrix_world
    pts = np.array([(mw @ v.co)[:] for v in me.vertices], dtype=np.float64)
    eye_eval.to_mesh_clear()

    # Orthographic camera looks down -Z from cam_loc=(cx, cy, 20), +X right, +Y up
    x_dp = ((pts[:, 0] - cam_loc.x) / ortho_scale + 0.5) * ADAPTIVE_CANVAS_DP
    y_dp = (0.5 - (pts[:, 1] - cam_loc.y) / ortho_scale) * ADAPTIVE_CANVAS_DP
    ecx = float(0.5 * (x_dp.min() + x_dp.max()))
    ecy = float(0.5 * (y_dp.min() + y_dp.max()))
    rx = float(0.5 * (x_dp.max() - x_dp.min()))
    ry = float(0.5 * (y_dp.max() - y_dp.min()))
    # Inset slightly (~70%) so the negative-space eye cutout reads crisply at 24dp-48dp Material You sizes
    r_dp = 0.70 * 0.5 * (rx + ry)
    print(f"Projected front EyeR for monochrome cutout: center=({ecx:.2f}dp, {ecy:.2f}dp), r={r_dp:.2f}dp")
    return ecx, ecy, r_dp


def write_monochrome_xml(
    fg_rgba_highres: np.ndarray,
    eye_cx_dp: float,
    eye_cy_dp: float,
    eye_r_dp: float,
    out_path: str,
) -> tuple[str, tuple[float, float, float]]:
    """Trace the v5 3D bird alpha silhouette into a crisp Material You VectorDrawable."""
    contour_px = _trace_alpha_contour_marching_squares(fg_rgba_highres[:, :, 3], level=0.5)
    res = fg_rgba_highres.shape[0]
    contour_dp = contour_px * (ADAPTIVE_CANVAS_DP / float(res))
    silhouette_d = contour_to_smooth_svg_path(contour_dp, rdp_eps=0.30)

    # Clean circular cutout for EyeL using SVG arc commands (evenOdd fillType)
    eye_d = (
        f"M{eye_cx_dp - eye_r_dp:.2f},{eye_cy_dp:.2f} "
        f"a{eye_r_dp:.2f},{eye_r_dp:.2f} 0 1,0 {2.0 * eye_r_dp:.2f},0 "
        f"a{eye_r_dp:.2f},{eye_r_dp:.2f} 0 1,0 {-2.0 * eye_r_dp:.2f},0 Z"
    )
    full_path_data = f"{silhouette_d} {eye_d}"

    xml = f"""<?xml version="1.0" encoding="utf-8"?>
<!--
  Catbird Material You monochrome adaptive icon: smooth vector silhouette traced
  directly from the v5 3D Catbird Cycles render (rounded head, beak pointing right,
  front eye cutout via evenOdd), fitting strictly inside the 66dp/72dp safe zone.
  Generated by Catbird/scripts/render_android_bird_assets.py.
-->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">

    <path
        android:fillColor="#1A1C1E"
        android:fillType="evenOdd"
        android:pathData="{full_path_data}" />
</vector>
"""
    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    with open(out_path, "w", encoding="utf-8") as f:
        f.write(xml)
    print(f"WROTE MONOCHROME XML  : {out_path} ({len(silhouette_d)} chars)")
    return silhouette_d, (eye_cx_dp, eye_cy_dp, eye_r_dp)


# ---------------------------------------------------------------------------
# Launcher Masks & Legacy Mipmap Composites
# ---------------------------------------------------------------------------

def mask_circle(size: int, radius_frac: float = 1.0) -> np.ndarray:
    coords = (np.arange(size, dtype=np.float32) + 0.5) / size * 2.0 - 1.0
    x = coords[None, :]
    y = coords[:, None]
    dist = np.sqrt(x * x + y * y) - radius_frac
    aa = 2.2 / size
    return np.clip(0.5 - dist / aa, 0.0, 1.0)


def mask_rounded_square(size: int, radius_frac: float = 0.22, inset_frac: float = 0.0) -> np.ndarray:
    coords = (np.arange(size, dtype=np.float32) + 0.5) / size * 2.0 - 1.0
    half = 1.0 - inset_frac * 2.0
    x = np.abs(coords)[None, :]
    y = np.abs(coords)[:, None]
    r = radius_frac * 2.0 * half
    qx = np.maximum(x - (half - r), 0.0)
    qy = np.maximum(y - (half - r), 0.0)
    dist = np.sqrt(qx * qx + qy * qy) - r
    aa = 2.2 / size
    return np.clip(0.5 - dist / aa, 0.0, 1.0)


def mask_squircle(size: int, power: float = 4.2, inset_frac: float = 0.0) -> np.ndarray:
    coords = (np.arange(size, dtype=np.float32) + 0.5) / size * 2.0 - 1.0
    half = 1.0 - inset_frac * 2.0
    x = np.abs(coords / half)[None, :]
    y = np.abs(coords / half)[:, None]
    dist = (x**power + y**power) ** (1.0 / power) - 1.0
    aa = 2.2 / size
    return np.clip(0.5 - dist / aa, 0.0, 1.0)


def mask_teardrop(size: int) -> np.ndarray:
    """Android Teardrop launcher mask: full circle in 3 quadrants, gentle rounded corner
    in bottom-right quadrant (the strictest test for a right-facing beak!).
    """
    coords = (np.arange(size, dtype=np.float32) + 0.5) / size * 2.0 - 1.0
    x = coords[None, :]
    y = coords[:, None]
    # Circle SDF on top/left/bottom-left, small rounded corner (r=0.22) on bottom-right (+x, +y)
    d_circ = np.sqrt(x * x + y * y) - 1.0
    r_br = 0.24
    qx = np.maximum(x - (1.0 - r_br), 0.0)
    qy = np.maximum(y - (1.0 - r_br), 0.0)
    d_sq = np.sqrt(qx * qx + qy * qy) - r_br
    # Inside bottom-right quadrant (x > 0 and y > 0), blend smoothly to rounded corner
    in_br = (x > 0.0) & (y > 0.0)
    dist = np.where(in_br, np.minimum(d_circ, d_sq), d_circ)
    aa = 2.2 / size
    return np.clip(0.5 - dist / aa, 0.0, 1.0)


def composite_adaptive_viewport_72dp(
    fg_108_rgba: np.ndarray,
    out_res: int = 512,
    with_shadow: bool = False,
) -> np.ndarray:
    """Composite an adaptive foreground (108dp canvas) over the rich Catbird blue gradient
    and crop the central 72dp visible launcher viewport (pixels 1/6 .. 5/6).
    """
    h, _, _ = fg_108_rgba.shape
    c0 = h // 6
    c1 = h - c0
    fg_72 = fg_108_rgba[c0:c1, c0:c1, :]
    if fg_72.shape[0] != out_res:
        fg_72 = render_icons.resample_lanczos_srgb(fg_72, out_res, out_res)
    bg_72 = render_icons.make_gradient_bg(
        out_res,
        out_res,
        stops=ICON_BG_STOPS,
        radial_glow=ICON_BG_GLOW,
        vignette_strength=ICON_BG_VIGNETTE,
    )
    return render_icons.composite_bird_on_bg(
        fg_72,
        bg_72,
        shadow_hex="#001B54",
        shadow_opacity=0.26 if with_shadow else 0.0,
        shadow_sigma=(out_res * 0.024) if with_shadow else 0.0,
        shadow_offset=(0, int(round(out_res * 0.012))),
    )


def write_legacy_mipmaps(fg_108_highres: np.ndarray, res_dir: str) -> None:
    """Write legacy `mipmap-{mdpi..xxxhdpi}/ic_launcher.png` (rounded squircle RGBA so
    Android Lint `IconLauncherShape` is satisfied cleanly) and `ic_launcher_round.png`
    (circular RGBA), Lanczos-3 downsampled in linear light from a 768px studio master.
    """
    master_res = 768
    comp_768 = composite_adaptive_viewport_72dp(fg_108_highres, out_res=master_res, with_shadow=True)

    # Rounded-square legacy icon (3% outer margin so Android Lint IconLauncherShape passes cleanly)
    m_sq = mask_rounded_square(master_res, radius_frac=0.22, inset_frac=0.03)
    sq_rgba_master = np.concatenate([comp_768, m_sq[:, :, None]], axis=2)

    # Circular round legacy icon (3% outer margin preserving full royal-blue headroom above cap)
    m_rd = mask_circle(master_res, radius_frac=0.95)
    rd_rgba_master = np.concatenate([comp_768, m_rd[:, :, None]], axis=2)

    for folder, px in LEGACY_MIPMAP_DENSITIES:
        sq = render_icons.resample_lanczos_srgb(sq_rgba_master, px, px)
        rd = render_icons.resample_lanczos_srgb(rd_rgba_master, px, px)

        sq_path = os.path.join(res_dir, folder, "ic_launcher.png")
        rd_path = os.path.join(res_dir, folder, "ic_launcher_round.png")
        render_icons.write_png_u8(sq_path, np.clip(np.round(sq * 255.0), 0, 255).astype(np.uint8))
        render_icons.write_png_u8(rd_path, np.clip(np.round(rd * 255.0), 0, 255).astype(np.uint8))
        print(f"WROTE LEGACY MIPMAP   : {folder}/ic_launcher.png + ic_launcher_round.png ({px}x{px})")


# ---------------------------------------------------------------------------
# Studio QA Contact Sheet Builder
# ---------------------------------------------------------------------------

# Extend render_icons._FONT_5X7 with digits & punctuation needed for QA labels
_FONT_EXTRA = {
    "0": ["01110", "10011", "10101", "11001", "10001", "10001", "01110"],
    "1": ["00100", "01100", "00100", "00100", "00100", "00100", "01110"],
    "2": ["01110", "10001", "00001", "00110", "01000", "10000", "11111"],
    "3": ["11110", "00001", "00001", "01110", "00001", "00001", "11110"],
    "4": ["00010", "00110", "01010", "10010", "11111", "00010", "00010"],
    "5": ["11111", "10000", "11110", "00001", "00001", "10001", "01110"],
    "6": ["01110", "10000", "11110", "10001", "10001", "10001", "01110"],
    "7": ["11111", "00001", "00010", "00100", "01000", "01000", "01000"],
    "8": ["01110", "10001", "10001", "01110", "10001", "10001", "01110"],
    "9": ["01110", "10001", "10001", "01111", "00001", "00010", "01100"],
    ".": ["00000", "00000", "00000", "00000", "00000", "01100", "01100"],
    "-": ["00000", "00000", "00000", "11111", "00000", "00000", "00000"],
    "#": ["01010", "11111", "01010", "01010", "11111", "01010", "00000"],
    ":": ["00000", "00100", "00100", "00000", "00100", "00100", "00000"],
    "/": ["00001", "00010", "00100", "01000", "10000", "00000", "00000"],
    "J": ["00111", "00010", "00010", "00010", "10010", "10010", "01100"],
    "Q": ["01110", "10001", "10001", "10001", "10101", "10010", "01101"],
    "X": ["10001", "01010", "00100", "00100", "00100", "01010", "10001"],
    "Z": ["11111", "00001", "00010", "00100", "01000", "10000", "11111"],
}
FONT_5X7 = {**render_icons._FONT_5X7, **_FONT_EXTRA}


def draw_text(
    canvas: np.ndarray,
    text: str,
    x: int,
    y: int,
    scale: int = 2,
    color=(0.14, 0.16, 0.20),
    align: str = "center",
) -> None:
    s = text.upper()
    char_w = 6 * scale
    total_w = len(s) * char_w - scale
    x0 = x - total_w // 2 if align == "center" else x
    col = np.array(color, dtype=np.float32)
    h, w, _ = canvas.shape
    for idx, ch in enumerate(s):
        glyph = FONT_5X7.get(ch, FONT_5X7[" "])
        gx = x0 + idx * char_w
        for r, row in enumerate(glyph):
            for c, bit in enumerate(row):
                if bit == "1":
                    y1, y2 = y + r * scale, y + (r + 1) * scale
                    x1, x2 = gx + c * scale, gx + (c + 1) * scale
                    if 0 <= y1 and y2 <= h and 0 <= x1 and x2 <= w:
                        canvas[y1:y2, x1:x2] = col


def composite_rgba_over_solid_srgb(rgba_srgb: np.ndarray, bg_hex: str) -> np.ndarray:
    bg_lin = render_icons.srgb_to_linear(render_icons.hex_to_srgb(bg_hex))
    fg_lin = render_icons.srgb_to_linear(rgba_srgb[:, :, :3])
    a = rgba_srgb[:, :, 3:4]
    return render_icons.linear_to_srgb(fg_lin * a + bg_lin[None, None, :] * (1.0 - a))


def render_monochrome_preview_tile(
    fg_108_rgba: np.ndarray,
    eye_geom: tuple[float, float, float],
    tile: int,
    bg_hex: str = "#D3E3FD",
    fg_hex: str = "#041E49",
) -> np.ndarray:
    """Render a Material You monochrome preview using the exact silhouette + EyeL cutout
    in the 72dp circular launcher viewport.
    """
    h, _, _ = fg_108_rgba.shape
    c0 = h // 6
    c1 = h - c0
    a72 = fg_108_rgba[c0:c1, c0:c1, 3]
    a_tile = render_icons.resample_lanczos_srgb(
        np.repeat(a72[:, :, None], 3, axis=2), tile, tile
    )[:, :, 0]
    sil_mask = np.clip((a_tile - 0.35) / 0.30, 0.0, 1.0)

    # Punch out EyeL circle in 72dp viewport coordinates (dp 18..90 -> 0..tile)
    ecx_dp, ecy_dp, er_dp = eye_geom
    px_per_dp = tile / 72.0
    ecx = (ecx_dp - 18.0) * px_per_dp
    ecy = (ecy_dp - 18.0) * px_per_dp
    er = er_dp * px_per_dp
    yy, xx = np.mgrid[0:tile, 0:tile].astype(np.float32)
    eye_dist = np.sqrt((xx + 0.5 - ecx) ** 2 + (yy + 0.5 - ecy) ** 2) - er
    eye_hole = np.clip(0.5 + eye_dist / 1.4, 0.0, 1.0)  # 0 inside eye, 1 outside
    mono_alpha = sil_mask * eye_hole

    bg_lin = render_icons.srgb_to_linear(render_icons.hex_to_srgb(bg_hex))
    fg_lin = render_icons.srgb_to_linear(render_icons.hex_to_srgb(fg_hex))
    out_lin = fg_lin[None, None, :] * mono_alpha[:, :, None] + bg_lin[None, None, :] * (
        1.0 - mono_alpha[:, :, None]
    )
    return render_icons.linear_to_srgb(out_lin)


def build_android_qa_contact_sheet(
    res_dir: str,
    mono_fg_rgba: np.ndarray,
    eye_geom: tuple[float, float, float],
    sprite_sizes_kb: dict[str, float],
    out_path: str,
) -> None:
    """Build studio visual QA contact sheet decoding ACTUAL saved WebP/PNG outputs:
      Row 1: Adaptive Icon (Circle, Squircle, Rounded Sq, Teardrop, Material You Monochrome)
             + Legacy Square & Round mipmaps
      Row 2: 7 Companion WebPs on Light (#FFFFFF)
      Row 3: 7 Companion WebPs on Dim (#1D1F26)
      Row 4: 7 Companion WebPs on True Black (#000000)
    """
    tile = 220
    pad_x = 24
    pad_y = 26
    left_gutter = 160
    header_h = 56
    section_gap = 38
    label_h = 34
    cols = 7

    w = left_gutter + cols * tile + (cols + 1) * pad_x
    row1_h = header_h + tile + label_h + pad_y
    sprite_row_h = tile + pad_y
    h = pad_y + row1_h + section_gap + header_h + 3 * sprite_row_h + label_h + pad_y

    canvas = np.ones((h, w, 3), dtype=np.float32) * np.array([0.945, 0.952, 0.965], dtype=np.float32)

    # Decode ACTUAL saved xxxhdpi foreground WebP & legacy PNGs
    fg_432 = decode_webp_float_srgb(os.path.join(res_dir, "drawable-xxxhdpi", "ic_launcher_foreground.webp"))
    # Honest Android AdaptiveIconDrawable composite (exact foreground WebP over exact background gradient)
    comp_tile = composite_adaptive_viewport_72dp(fg_432, out_res=tile, with_shadow=False)
    mono_tile = render_monochrome_preview_tile(mono_fg_rgba, eye_geom, tile=tile)

    leg_sq_192 = render_icons.load_png_float_srgb(os.path.join(res_dir, "mipmap-xxxhdpi", "ic_launcher.png"))
    leg_rd_192 = render_icons.load_png_float_srgb(os.path.join(res_dir, "mipmap-xxxhdpi", "ic_launcher_round.png"))

    # Section A header
    y_sec_a = pad_y
    draw_text(
        canvas,
        "A. ANDROID 3D ADAPTIVE LAUNCHER ICON MASKS AND LEGACY MIPMAPS",
        x=left_gutter + pad_x,
        y=y_sec_a + 14,
        scale=3,
        color=(0.10, 0.14, 0.22),
        align="left",
    )

    row1_tiles: list[tuple[str, np.ndarray, np.ndarray]] = [
        ("CIRCLE", comp_tile, mask_circle(tile, 0.98)),
        ("SQUIRCLE", comp_tile, mask_squircle(tile, power=4.2, inset_frac=0.01)),
        ("ROUNDED SQ", comp_tile, mask_rounded_square(tile, radius_frac=0.22, inset_frac=0.01)),
        ("TEARDROP", comp_tile, mask_teardrop(tile)),
        ("MONOCHROME", mono_tile, mask_circle(tile, 0.98)),
        (
            "LEGACY SQ",
            render_icons.resample_lanczos_srgb(leg_sq_192, tile, tile)[:, :, :3],
            render_icons.resample_lanczos_srgb(leg_sq_192, tile, tile)[:, :, 3],
        ),
        (
            "LEGACY RND",
            render_icons.resample_lanczos_srgb(leg_rd_192, tile, tile)[:, :, :3],
            render_icons.resample_lanczos_srgb(leg_rd_192, tile, tile)[:, :, 3],
        ),
    ]

    y_row1 = y_sec_a + header_h
    draw_text(
        canvas,
        "LAUNCHER",
        x=left_gutter // 2,
        y=y_row1 + tile // 2 - 14,
        scale=2,
        color=(0.28, 0.32, 0.40),
    )
    draw_text(
        canvas,
        "MASKS",
        x=left_gutter // 2,
        y=y_row1 + tile // 2 + 8,
        scale=2,
        color=(0.28, 0.32, 0.40),
    )

    for idx, (label, rgb, alpha_m) in enumerate(row1_tiles):
        x0 = left_gutter + pad_x + idx * (tile + pad_x)
        # Soft drop shadow under launcher icon
        sh_pad = 16
        sh_base = np.zeros((tile + 2 * sh_pad, tile + 2 * sh_pad), dtype=np.float32)
        sh_base[sh_pad : sh_pad + tile, sh_pad : sh_pad + tile] = alpha_m
        sh_blur = render_icons.gaussian_blur_2d(sh_base, 7.0) * 0.16
        sx0, sy0 = x0 - sh_pad, y_row1 - sh_pad + 6
        canvas[sy0 : sy0 + sh_blur.shape[0], sx0 : sx0 + sh_blur.shape[1]] *= 1.0 - sh_blur[:, :, None]

        m3 = alpha_m[:, :, None]
        canvas[y_row1 : y_row1 + tile, x0 : x0 + tile] = (
            rgb * m3 + canvas[y_row1 : y_row1 + tile, x0 : x0 + tile] * (1.0 - m3)
        )
        draw_text(canvas, label, x=x0 + tile // 2, y=y_row1 + tile + 12, scale=2, color=(0.14, 0.17, 0.24))

    # Section B header: 7 companion WebPs on Light / Dim / True Black
    y_sec_b = y_row1 + tile + label_h + pad_y + section_gap
    draw_text(
        canvas,
        "B. 7 COMPANION 3D WEBP SPRITES (1.4X OVERHANG) ON LIGHT / DIM / TRUE BLACK",
        x=left_gutter + pad_x,
        y=y_sec_b + 10,
        scale=3,
        color=(0.10, 0.14, 0.22),
        align="left",
    )

    # Decode all 7 saved WebPs once
    decoded_sprites: list[tuple[str, str, np.ndarray]] = []
    for sp in COMPANION_SPRITES:
        wp = os.path.join(res_dir, "drawable-nodpi", f"{sp['name']}.webp")
        arr = decode_webp_float_srgb(wp)
        arr_t = render_icons.resample_lanczos_srgb(arr, tile, tile)
        decoded_sprites.append((sp["name"], sp["label"], arr_t))

    themes = [
        ("LIGHT", "#FFFFFF", (0.14, 0.16, 0.20)),
        ("DIM", "#1D1F26", (0.86, 0.89, 0.94)),
        ("TRUE BLACK", "#000000", (0.86, 0.89, 0.94)),
    ]

    y_rows_start = y_sec_b + header_h
    for r_idx, (t_name, bg_hex, _txt_col) in enumerate(themes):
        yr = y_rows_start + r_idx * sprite_row_h
        # Draw full-row theme strip behind the 7 tiles so edge halos jump out immediately!
        strip_bg = render_icons.hex_to_srgb(bg_hex)
        canvas[yr - 8 : yr + tile + 8, left_gutter : w - pad_x // 2] = strip_bg

        draw_text(canvas, t_name, x=left_gutter // 2, y=yr + tile // 2 - 14, scale=2, color=(0.18, 0.21, 0.28))
        draw_text(canvas, bg_hex, x=left_gutter // 2, y=yr + tile // 2 + 8, scale=2, color=(0.40, 0.44, 0.52))

        for c_idx, (sp_name, sp_label, sp_rgba) in enumerate(decoded_sprites):
            x0 = left_gutter + pad_x + c_idx * (tile + pad_x)
            comp = composite_rgba_over_solid_srgb(sp_rgba, bg_hex)
            canvas[yr : yr + tile, x0 : x0 + tile] = comp

            if r_idx == len(themes) - 1:
                kb = sprite_sizes_kb.get(sp_name, 0.0)
                draw_text(
                    canvas,
                    f"{sp_label} {kb:.0f}KB",
                    x=x0 + tile // 2,
                    y=yr + tile + 16,
                    scale=2,
                    color=(0.14, 0.17, 0.24),
                )

    arr_u8 = np.clip(np.round(canvas * 255.0), 0, 255).astype(np.uint8)
    render_icons.write_png_u8(out_path, arr_u8)
    print(f"WROTE QA CONTACT SHEET: {out_path} ({w}x{h})")


# ---------------------------------------------------------------------------
# Cheek Normal Smoothing Helper for `bird_companion_happy`
# ---------------------------------------------------------------------------

def apply_happy_cheek_smoothing(rig: dict) -> list[tuple]:
    """Blend LidUpper normals 100% into Head curvature when fully closed at +126 deg
    for `bird_companion_happy` so the happy squint cheeks melt seamlessly into matte Head.
    Returns restore list for reverting normals cleanly.
    """
    restore_lids = []
    bm_h = bmesh.new()
    bm_h.from_mesh(rig["head"].data)
    bvh_h = BVHTree.FromBMesh(bm_h)
    for side in ("L", "R"):
        lid = rig[f"lid_u_{side}"]
        sock = rig[f"socket_{side}"]
        m_sock = Matrix.Translation(sock.location) @ sock.rotation_quaternion.to_matrix().to_4x4()
        m_sock_3 = m_sock.to_3x3()
        rot_pose = Matrix.Rotation(math.radians(126.0), 3, "X")
        m_to_local_n = (m_sock_3 @ rot_pose).inverted()
        orig_norms = [tuple(l.normal) for l in lid.data.loops]
        restore_lids.append((lid, orig_norms))
        new_norms = []
        for poly in lid.data.polygons:
            for li in poly.loop_indices:
                v_local = lid.data.vertices[lid.data.loops[li].vertex_index].co
                p_world = m_sock @ (rot_pose @ v_local)
                _, n_head_w, _, _ = bvh_h.find_nearest(p_world)
                new_norms.append((m_to_local_n @ n_head_w.normalized()).normalized())
        lid.data.normals_split_custom_set(new_norms)
        lid.data.update()
    bm_h.free()
    return restore_lids


def restore_cheek_normals(restore_lids: list[tuple]) -> None:
    for lid, orig_norms in restore_lids:
        lid.data.normals_split_custom_set(orig_norms)
        lid.data.update()


# ---------------------------------------------------------------------------
# CLI & Main Pipeline
# ---------------------------------------------------------------------------

def parse_args() -> argparse.Namespace:
    argv = sys.argv[sys.argv.index("--") + 1 :] if "--" in sys.argv else []
    default_res = os.path.normpath(os.path.join(SCRIPT_DIR, "..", "app", "src", "main", "res"))
    parser = argparse.ArgumentParser(
        description="Render Catbird Android 3D Adaptive Launcher Icons & 7 Companion Sprites."
    )
    parser.add_argument(
        "--bird-art-dir",
        default=BIRD_ART_DIR,
        help="Path to canonical read-only Catbird/tools/bird-art directory",
    )
    parser.add_argument(
        "--source",
        default=build_rig.DEFAULT_SOURCE_BLEND,
        help="Path to read-only Catbird-realtime.blend (falls back to Catbird.usdz if absent)",
    )
    parser.add_argument(
        "--usdz-fallback",
        default=_resolve_fallback_usdz(BIRD_ART_DIR, None),
        help="Fallback Catbird.usdz path when source .blend is unavailable",
    )
    parser.add_argument(
        "--android-res-dir",
        default=default_res,
        help="Destination Android res/ directory (default: Catbird/app/src/main/res)",
    )
    parser.add_argument("--samples", type=int, default=192, help="Cycles samples for launcher icon master (864px)")
    parser.add_argument("--sprite-samples", type=int, default=160, help="Cycles samples for 512px companion sprites")
    parser.add_argument("--webp-quality", type=int, default=92, help="Lossy WebP quality for companion sprites")
    parser.add_argument("--contact-sheet", default=None, help="Optional path to save studio QA contact sheet PNG")
    parser.add_argument(
        "--only",
        nargs="*",
        default=None,
        help="Optional subset: icon, sprites, contact_sheet, or specific sprite names",
    )
    return parser.parse_args(argv)


def main() -> None:
    args = parse_args()
    only = set(args.only) if args.only else None
    res_dir = os.path.abspath(args.android_res_dir)

    rig, source_kind = load_rig_scene(args.source, args.usdz_fallback)
    print(f"Rig loaded cleanly via {source_kind} source.")
    mat_handles = polish_materials_safe(rig)

    sc = bpy.context.scene
    cam_ob, sun_ob, rim_ob = render_icons.setup_base_cycles_scene(sc)
    apply_studio_lighting(sc, sun_ob, rim_ob, mat_handles)

    # Always compute exact camera framings from the posed v5 rig
    icon_cam_loc, icon_ortho_scale = solve_adaptive_camera(rig, extra_yaw_deg=0.0, optical_y_shift=0.16)
    mono_cam_loc, mono_ortho_scale = solve_adaptive_camera(rig, extra_yaw_deg=MONOCHROME_YAW_DEG, optical_y_shift=0.14)
    comp_cam_loc, comp_ortho_scale = solve_companion_camera(rig)
    eye_geom = render_front_eye_mask_dp(rig, mono_cam_loc, mono_ortho_scale, extra_yaw_deg=MONOCHROME_YAW_DEG)

    mono_rgba_864: np.ndarray | None = None

    # 1. Android Adaptive Launcher Icon + Background + Monochrome + Legacy Mipmaps
    if only is None or "icon" in only:
        render_icons.pose_bird_for_icon(rig)
        rig["beak_throat"].scale = (1.0, 1.0, 1.0)
        fg_864 = render_icons.render_rgba_array(
            sc,
            cam_ob,
            res=864,
            samples=args.samples,
            cam_loc=icon_cam_loc,
            ortho_scale=icon_ortho_scale,
        )

        # Verify strict Android 66dp inner safe zone compliance!
        nz = np.argwhere(fg_864[:, :, 3] > 0.01)
        cy_px, cx_px = 864.0 / 2.0, 864.0 / 2.0
        dists_dp = np.hypot(nz[:, 1] + 0.5 - cx_px, nz[:, 0] + 0.5 - cy_px) * (ADAPTIVE_CANVAS_DP / 864.0)
        max_r_dp = float(dists_dp.max())
        print(
            f"ADAPTIVE SAFE-ZONE CHECK: max_pixel_radius={max_r_dp:.2f}dp "
            f"(limit={ADAPTIVE_SAFE_RADIUS_DP:.1f}dp, visible_mask=36.0dp)"
        )
        if max_r_dp > ADAPTIVE_SAFE_RADIUS_DP:
            raise RuntimeError(
                f"Adaptive foreground exceeds 66dp safe zone! max_r={max_r_dp:.2f}dp > {ADAPTIVE_SAFE_RADIUS_DP:.1f}dp"
            )

        # Write density-bucketed WebP foregrounds (108, 162, 216, 324, 432 px)
        for folder, px in ADAPTIVE_FG_DENSITIES:
            fg_d = render_icons.resample_lanczos_srgb(fg_864, px, px)
            out_webp = os.path.join(res_dir, folder, "ic_launcher_foreground.webp")
            sz = encode_webp_clean(fg_d, out_webp, quality=args.webp_quality, allow_lossless_if_smaller=True)
            print(f"WROTE ADAPTIVE FG WEBP: {folder}/ic_launcher_foreground.webp ({px}x{px}, {sz / 1024:.1f} KB)")

        # Remove legacy flat XML foreground if still present so adaptive XML resolves the 3D WebP cleanly
        old_fg_xml = os.path.join(res_dir, "drawable", "ic_launcher_foreground.xml")
        if os.path.exists(old_fg_xml):
            os.remove(old_fg_xml)
            print(f"REMOVED OLD FLAT XML  : {old_fg_xml}")

        # Write matching rich Catbird Blue adaptive background XML
        write_adaptive_background_xml(os.path.join(res_dir, "drawable", "ic_launcher_background.xml"))

        # Render v5 3D bird silhouette at right-facing 3/4 profile (+22 deg) for unmistakable Material You monochrome
        render_icons.pose_bird_for_icon(rig, extra_yaw_deg=MONOCHROME_YAW_DEG)
        mono_rgba_864 = render_icons.render_rgba_array(
            sc,
            cam_ob,
            res=864,
            samples=32,  # Only alpha silhouette needed for crisp vector tracing
            cam_loc=mono_cam_loc,
            ortho_scale=mono_ortho_scale,
        )
        mnz = np.argwhere(mono_rgba_864[:, :, 3] > 0.5)
        mono_r_dp = float(
            np.hypot(mnz[:, 1] + 0.5 - 432.0, mnz[:, 0] + 0.5 - 432.0).max() * (ADAPTIVE_CANVAS_DP / 864.0)
        )
        print(f"MONOCHROME SAFE-ZONE  : max_pixel_radius={mono_r_dp:.2f}dp (limit={ADAPTIVE_SAFE_RADIUS_DP:.1f}dp)")
        if mono_r_dp > ADAPTIVE_SAFE_RADIUS_DP:
            raise RuntimeError(f"Monochrome silhouette exceeds 66dp safe zone: {mono_r_dp:.2f}dp")

        write_monochrome_xml(
            mono_rgba_864,
            eye_geom[0],
            eye_geom[1],
            eye_geom[2],
            os.path.join(res_dir, "drawable", "ic_launcher_monochrome.xml"),
        )

        # Write Lanczos-3 resampled legacy mipmaps (rounded square + round circle)
        write_legacy_mipmaps(fg_864, res_dir)

    # 2. Seven 512x512 Transparent 3D Companion Expression WebPs (1.4x Overhang Canvas)
    sprite_sizes_kb: dict[str, float] = {}
    nodpi_dir = os.path.join(res_dir, "drawable-nodpi")
    os.makedirs(nodpi_dir, exist_ok=True)

    for sp in COMPANION_SPRITES:
        sp_name = sp["name"]
        out_webp = os.path.join(nodpi_dir, f"{sp_name}.webp")
        if only is not None and "sprites" not in only and sp_name not in only:
            if os.path.isfile(out_webp):
                sprite_sizes_kb[sp_name] = os.path.getsize(out_webp) / 1024.0
            continue

        render_icons.pose_bird_for_icon(rig, **sp["pose"])
        rig["beak_throat"].scale = sp["throat_scale"]

        restore_lids = apply_happy_cheek_smoothing(rig) if sp["cheek_smooth"] else []
        try:
            # Render at 1024px (2x supersampled) then Lanczos-3 downsample to 512px for razor-crisp edges!
            rgba_1024 = render_icons.render_rgba_array(
                sc,
                cam_ob,
                res=1024,
                samples=args.sprite_samples,
                cam_loc=comp_cam_loc,
                ortho_scale=comp_ortho_scale,
            )
        finally:
            if restore_lids:
                restore_cheek_normals(restore_lids)
            rig["beak_throat"].scale = (1.0, 1.0, 1.0)

        rgba_512 = render_icons.resample_lanczos_srgb(rgba_1024, COMPANION_SPRITE_RES, COMPANION_SPRITE_RES)

        # Verify zero clipping on the 1.4x overhang canvas (at least 4% margin on every edge)
        nz = np.argwhere(rgba_512[:, :, 3] > 0.01)
        y0, x0 = int(nz[:, 0].min()), int(nz[:, 1].min())
        y1, x1 = int(nz[:, 0].max()), int(nz[:, 1].max())
        margin_px = min(x0, y0, COMPANION_SPRITE_RES - 1 - x1, COMPANION_SPRITE_RES - 1 - y1)
        if margin_px < 16:
            raise RuntimeError(
                f"Companion sprite {sp_name} clipped/too close to edge: margin={margin_px}px, bbox=({x0},{y0})-({x1},{y1})"
            )

        sz = encode_webp_clean(
            rgba_512,
            out_webp,
            quality=args.webp_quality,
            allow_lossless_if_smaller=True,
        )
        sprite_sizes_kb[sp_name] = sz / 1024.0
        print(
            f"WROTE COMPANION SPRITE: drawable-nodpi/{sp_name}.webp "
            f"(512x512, {sz / 1024:.1f} KB, margin={margin_px}px, bbox=({x0},{y0})-({x1},{y1}))"
        )

    # 3. Studio QA Contact Sheet
    if args.contact_sheet and (only is None or "contact_sheet" in only or "icon" in only or "sprites" in only):
        if mono_rgba_864 is None:
            render_icons.pose_bird_for_icon(rig, extra_yaw_deg=MONOCHROME_YAW_DEG)
            mono_rgba_864 = render_icons.render_rgba_array(
                sc,
                cam_ob,
                res=864,
                samples=32,
                cam_loc=mono_cam_loc,
                ortho_scale=mono_ortho_scale,
            )
        build_android_qa_contact_sheet(
            res_dir=res_dir,
            mono_fg_rgba=mono_rgba_864,
            eye_geom=eye_geom,
            sprite_sizes_kb=sprite_sizes_kb,
            out_path=os.path.abspath(args.contact_sheet),
        )


if __name__ == "__main__":
    main()
