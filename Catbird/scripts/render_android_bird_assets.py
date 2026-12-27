"""
Catbird Android 3D Perched Catbird-on-a-Branch Launcher Icon & Companion Sprite Generator (Blender 5.x Cycles).

Renders the full-body Gray Catbird perched on the driftwood twig with two green leaves
using the canonical iOS studio master (`Polish/Catbird.blend` + `Twig.usdz` + curled gripping
toes from `Catbird.usdz`), keeping Android visually identical to iOS `PerchedLaunch` with zero
real-time 3D GPU overhead on phones.

Outputs (under `--android-res-dir`, defaulting to `Catbird/app/src/main/res`):
  1. Adaptive launcher icon foreground (`ic_launcher_foreground.webp`) across
     `drawable-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}` (108/162/216/324/432 px), framed
     strictly inside Android's 66dp inner safe circle of the 108dp adaptive canvas
     (also drives Android 12+ `windowSplashScreenAnimatedIcon`).
  2. Adaptive launcher icon background (`drawable/ic_launcher_background.xml`)
     matching iOS `AppIcon.icon/icon.json`'s rich Catbird cobalt-to-blue gradient.
  3. Material You monochrome vector (`drawable/ic_launcher_monochrome.xml`) traced
     from all closed contours of the lightly dilated perched-bird silhouette (preserving
     the interior gap between the legs/belly/branch) plus an evenOdd cutout for the near eye.
  4. Legacy mipmap icons (`mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png`
     rounded-square and `ic_launcher_round.png` circular) Lanczos-3 resampled in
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
  /opt/homebrew/bin/blender -b --factory-startup --disable-autoexec \\
      --python-exit-code 1 \\
      -P Catbird/scripts/render_android_bird_assets.py -- \\
      --samples 96 --sprite-samples 96 \\
      --contact-sheet /path/to/android_branch_logo_qa_sheet.png
"""

from __future__ import annotations

import argparse
import math
import os
import shutil
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True

import bpy
import numpy as np
from bpy_extras.object_utils import world_to_camera_view
from mathutils import Matrix, Vector

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))

DEFAULT_SOURCE_BLEND = os.path.expanduser(
    "~/Documents/Codex/2026-12-14/i-x20/outputs/Polish/Catbird.blend"
)
DEFAULT_CATBIRD_REPO = "/Users/joshlacalamito/Developer/Catbird+Petrel/Catbird"


def _resolve_catbird_repo(explicit: str | None = None) -> str:
    candidates = []
    if explicit:
        candidates.append(explicit)
    for rel in (
        os.path.join(SCRIPT_DIR, "..", "..", "Catbird"),
        os.path.join(SCRIPT_DIR, "..", "..", "..", "Catbird"),
        os.path.join(SCRIPT_DIR, "..", "..", "..", "..", "Catbird"),
        DEFAULT_CATBIRD_REPO,
    ):
        candidates.append(os.path.normpath(rel))
    for path in candidates:
        if os.path.isfile(os.path.join(path, "tools", "bird-art", "render_icons.py")):
            return path
    return DEFAULT_CATBIRD_REPO


def _resolve_bird_art_dir(explicit: str | None) -> str:
    candidates = []
    if explicit:
        candidates.append(explicit)
    for rel in (
        os.path.join(SCRIPT_DIR, "..", "..", "Catbird", "tools", "bird-art"),
        os.path.join(SCRIPT_DIR, "..", "..", "..", "Catbird", "tools", "bird-art"),
        os.path.join(SCRIPT_DIR, "..", "..", "..", "..", "Catbird", "tools", "bird-art"),
        os.path.join(DEFAULT_CATBIRD_REPO, "tools", "bird-art"),
    ):
        candidates.append(os.path.normpath(rel))
    for path in candidates:
        if os.path.isfile(os.path.join(path, "render_icons.py")):
            return path
    raise FileNotFoundError(
        "Could not locate canonical iOS bird-art helper (render_icons.py). "
        f"Searched: {candidates}. Pass --bird-art-dir explicitly."
    )


def _preparse_flag(name: str) -> str | None:
    argv = sys.argv[sys.argv.index("--") + 1 :] if "--" in sys.argv else []
    for idx, tok in enumerate(argv):
        if tok == name and idx + 1 < len(argv):
            return argv[idx + 1]
        if tok.startswith(f"{name}="):
            return tok.split("=", 1)[1]
    return None


BIRD_ART_DIR = _resolve_bird_art_dir(_preparse_flag("--bird-art-dir"))
if BIRD_ART_DIR not in sys.path:
    sys.path.insert(0, BIRD_ART_DIR)

import render_icons  # noqa: E402


# ---------------------------------------------------------------------------
# Constants: Android Adaptive Icon & Perched Companion Framing
# ---------------------------------------------------------------------------

ADAPTIVE_FG_DENSITIES: list[tuple[str, int]] = [
    ("drawable-mdpi", 108),
    ("drawable-hdpi", 162),
    ("drawable-xhdpi", 216),
    ("drawable-xxhdpi", 324),
    ("drawable-xxxhdpi", 432),
]

LEGACY_MIPMAP_DENSITIES: list[tuple[str, int]] = [
    ("mipmap-mdpi", 48),
    ("mipmap-hdpi", 72),
    ("mipmap-xhdpi", 96),
    ("mipmap-xxhdpi", 144),
    ("mipmap-xxxhdpi", 192),
]

# Android adaptive icon canvas math:
# Full canvas = 108dp, visible mask = 72dp (radius 36dp), safe inner zone = 66dp (radius 33dp).
# Target enclosing circle radius = 31.2dp (diameter 62.4dp = 86.7% of 72dp visible mask),
# keeping the perched bird, tail tip, driftwood branch, and leaves crisp and strictly inside
# Android's 66dp adaptive safe circle AND Android 12+ SplashScreen's 2/3 circular mask.
ADAPTIVE_CANVAS_DP = 108.0
ADAPTIVE_SAFE_RADIUS_DP = 33.0
ADAPTIVE_TARGET_RADIUS_DP = 31.2
ADAPTIVE_MASTER_RES = 864

# Companion sprites: 512x512 on a 1.4x overhang transparent canvas
COMPANION_SPRITE_RES = 512
COMPANION_TARGET_SPAN_FRAC = 0.78

# Rich Catbird blue gradient matching iOS AppIcon.icon/icon.json
ICON_BG_STOPS = [(0.0, "#00308C"), (0.70, "#5192FF"), (1.0, "#5192FF")]
ICON_BG_GLOW = (0.55, 0.88, 0.72, "#7EB4FF", 0.06)
ICON_BG_VIGNETTE = 0.04

# Verified exact iOS LaunchIcon / Twig.usdz viewpoint parameters
LAUNCH_VFOV_DEG = 7.05
RIG_ROOT_NAME = "Gray catbird • move whole bird"
RIG_POSE_KEYS = ("Turn", "Nod", "Lean", "Joy", "Blink", "Chirp", "Smile", "Tail flick")

# 7 Companion expression definitions for the full-body perched Catbird
COMPANION_SPRITES: list[dict] = [
    {
        "name": "bird_companion_rest",
        "label": "REST",
        "pose": {},
    },
    {
        "name": "bird_companion_blink",
        "label": "BLINK",
        "pose": {"Blink": 1.0, "Nod": 1.5},
    },
    {
        "name": "bird_companion_curious",
        "label": "CURIOUS",
        "pose": {"Turn": -8.0, "Nod": -4.0, "Lean": -10.0, "Tail flick": 6.0},
    },
    {
        "name": "bird_companion_thinking",
        "label": "THINKING",
        "pose": {"Turn": 6.0, "Nod": -12.0, "Lean": 6.0, "Tail flick": -8.0},
    },
    {
        "name": "bird_companion_sleepy",
        "label": "SLEEPY",
        "pose": {"Blink": 0.58, "Nod": 10.0, "Lean": 4.0, "Smile": 0.1, "Tail flick": -14.0},
    },
    {
        "name": "bird_companion_happy",
        "label": "HAPPY",
        "pose": {"Turn": -4.0, "Nod": -2.0, "Lean": -6.0, "Joy": 1.0, "Smile": 0.85, "Tail flick": 12.0},
    },
    {
        "name": "bird_companion_chirp",
        "label": "CHIRP",
        "pose": {
            "Turn": -2.0,
            "Nod": -1.0,
            "Lean": -7.0,
            "Joy": 1.0,
            "Chirp": 0.79,
            "Smile": 0.75,
            "Tail flick": 14.0,
        },
    },
]


# ---------------------------------------------------------------------------
# Coordinate Transforms & Asset Resolution (Polish/Catbird.blend + Twig.usdz)
# ---------------------------------------------------------------------------

def build_alignment_matrices() -> tuple[Matrix, Matrix]:
    """Return (M_u2b, M_p2b):
      - M_u2b maps Twig.usdz local coordinates (q_usd) -> Polish/Catbird.blend world.
      - M_p2b maps Catbird.usdz local coordinates (bird.npz p) -> Polish/Catbird.blend world.
    """
    c_mat = np.array([[0.0, 1.0, 0.0], [-1.0, 0.0, 0.0], [0.0, 0.0, 1.0]], dtype=np.float64)
    cos_y, sin_y = math.cos(math.radians(52.0)), math.sin(math.radians(52.0))
    cos_x, sin_x = math.cos(0.1), math.sin(0.1)
    view = np.array(
        [
            [cos_y, -sin_y, 0.0],
            [sin_x * sin_y, sin_x * cos_y, cos_x],
            [-cos_x * sin_y, -cos_x * cos_y, sin_x],
        ],
        dtype=np.float64,
    )
    offset = np.array([0.0, -0.039895102, 0.0673754], dtype=np.float64)
    scale = 0.6228543 / 0.16

    r_u2b = scale * (c_mat.T @ view.T)
    t_u2b = c_mat.T @ (offset / 0.16)
    m_u2b = Matrix((
        (r_u2b[0, 0], r_u2b[0, 1], r_u2b[0, 2], t_u2b[0]),
        (r_u2b[1, 0], r_u2b[1, 1], r_u2b[1, 2], t_u2b[1]),
        (r_u2b[2, 0], r_u2b[2, 1], r_u2b[2, 2], t_u2b[2]),
        (0.0, 0.0, 0.0, 1.0),
    ))

    r_p2b = (1.0 / 0.16) * c_mat.T
    m_p2b = Matrix((
        (r_p2b[0, 0], r_p2b[0, 1], r_p2b[0, 2], 0.0),
        (r_p2b[1, 0], r_p2b[1, 1], r_p2b[1, 2], 0.0),
        (r_p2b[2, 0], r_p2b[2, 1], r_p2b[2, 2], 0.0),
        (0.0, 0.0, 0.0, 1.0),
    ))
    return m_u2b, m_p2b


def _extract_git_usdz(catbird_repo: str, git_path: str, dest_path: str, ref: str = "origin/main") -> str:
    res = subprocess.run(
        ["git", "-C", catbird_repo, "show", f"{ref}:{git_path}"],
        capture_output=True,
        check=False,
    )
    if res.returncode != 0 or not res.stdout:
        stderr = res.stderr.decode("utf-8", errors="replace").strip()
        raise FileNotFoundError(
            f"Failed to extract {ref}:{git_path} from {catbird_repo}: {stderr}"
        )
    with open(dest_path, "wb") as f:
        f.write(res.stdout)
    print(f"Extracted {ref}:{git_path} -> {dest_path} ({len(res.stdout)} bytes)")
    return dest_path


def resolve_usdz_pair(
    catbird_repo: str,
    explicit_twig: str | None,
    explicit_catbird: str | None,
    tmp_dir: str,
) -> tuple[str, str]:
    """Resolve matched Twig.usdz + Catbird.usdz paths (falling back read-only to origin/main)."""
    local_twig = os.path.join(catbird_repo, "Catbird", "Resources", "Models", "Twig.usdz")
    local_catbird = os.path.join(catbird_repo, "Catbird", "Resources", "Models", "Catbird.usdz")

    if explicit_twig:
        if not os.path.isfile(explicit_twig):
            raise FileNotFoundError(f"Explicit --twig-usdz not found: {explicit_twig}")
        twig_path = explicit_twig
    elif os.path.isfile(local_twig):
        twig_path = local_twig
    else:
        twig_path = _extract_git_usdz(
            catbird_repo,
            "Catbird/Resources/Models/Twig.usdz",
            os.path.join(tmp_dir, "Twig.usdz"),
        )

    if explicit_catbird:
        if not os.path.isfile(explicit_catbird):
            raise FileNotFoundError(f"Explicit --catbird-usdz not found: {explicit_catbird}")
        catbird_path = explicit_catbird
    elif os.path.isfile(local_twig) and os.path.isfile(local_catbird):
        catbird_path = local_catbird
    else:
        catbird_path = _extract_git_usdz(
            catbird_repo,
            "Catbird/Resources/Models/Catbird.usdz",
            os.path.join(tmp_dir, "Catbird.usdz"),
        )

    return twig_path, catbird_path


def load_perched_scene(
    source_blend: str,
    twig_usdz: str,
    catbird_usdz: str,
) -> tuple[bpy.types.Scene, bpy.types.Object, bpy.types.Object, float]:
    """Load Polish/Catbird.blend, attach Twig.usdz and curled gripping toes from Catbird.usdz,
    configure Cycles Metal GPU transparent rendering, and return (scene, root, cam, base_lens).
    """
    if bpy.data.objects.get(RIG_ROOT_NAME) is None:
        if not os.path.isfile(source_blend):
            raise FileNotFoundError(f"Source blend not found: {source_blend}")
        print(f"Opening source blend: {source_blend}")
        bpy.ops.wm.open_mainfile(filepath=source_blend, load_ui=False, use_scripts=False)
    else:
        print(f"Using already-loaded blend scene containing '{RIG_ROOT_NAME}'.")

    sc = bpy.context.scene
    ob = bpy.data.objects
    root = ob[RIG_ROOT_NAME]

    # Grab Soot material from standing toes before hiding them
    tarsus_mat = None
    for mat_src in ("Digit", "Cylinder", "Joint"):
        if ob.get(mat_src) and ob[mat_src].data.materials:
            tarsus_mat = ob[mat_src].data.materials[0]
            break

    # Hide flat standing toes and wide background perches/canopy
    for name in list(bpy.data.objects.keys()):
        if name.startswith(("Digit", "Hallux", "Unguis")):
            ob[name].hide_render = True
    for name in ("Powder perch", "Perch", "Canopy • camera backdrop"):
        if ob.get(name):
            ob[name].hide_render = True

    m_u2b, m_p2b = build_alignment_matrices()

    # Import compact driftwood Twig.usdz
    before_twig = set(bpy.data.objects.keys())
    bpy.ops.wm.usd_import(filepath=twig_usdz, import_materials=True, read_mesh_uvs=True)
    twig_added = [bpy.data.objects[n] for n in bpy.data.objects.keys() if n not in before_twig]
    twig_roots = [o for o in twig_added if o.parent is None]
    if not twig_roots:
        raise RuntimeError(f"No root object imported from {twig_usdz}")
    twig_root = twig_roots[0]
    twig_root.matrix_world = m_u2b
    print(f"Imported Twig.usdz root '{twig_root.name}' ({len(twig_added)} objects).")

    # Import Catbird.usdz solely for the curled gripping toes (Digits*)
    before_cb = set(bpy.data.objects.keys())
    bpy.ops.wm.usd_import(filepath=catbird_usdz, import_materials=True, read_mesh_uvs=True)
    cb_added = [bpy.data.objects[n] for n in bpy.data.objects.keys() if n not in before_cb]
    cb_roots = [o for o in cb_added if o.parent is None]
    if not cb_roots:
        raise RuntimeError(f"No root object imported from {catbird_usdz}")
    cb_root = cb_roots[0]
    cb_root.matrix_world = m_p2b
    digits_count = 0
    for o in cb_added:
        if o.type == "MESH":
            if o.name.startswith("Digits"):
                o.hide_render = False
                if tarsus_mat is not None:
                    o.data.materials.clear()
                    o.data.materials.append(tarsus_mat)
                digits_count += 1
            else:
                o.hide_render = True
    print(f"Imported Catbird.usdz curled toes: enabled {digits_count} Digits mesh(es).")

    # Configure Cycles transparent RGBA on Metal GPU (macOS) or CPU elsewhere
    sc.render.engine = "CYCLES"
    sc.render.film_transparent = True
    sc.render.image_settings.color_mode = "RGBA"
    sc.render.image_settings.file_format = "PNG"
    sc.render.resolution_percentage = 100
    sc.render.use_persistent_data = True
    sc.cycles.use_denoising = True
    prefs = bpy.context.preferences.addons["cycles"].preferences
    if sys.platform == "darwin":
        sc.cycles.device = "GPU"
        prefs.compute_device_type = "METAL"
        prefs.refresh_devices()
        for dev in prefs.devices:
            dev.use = dev.type == "METAL"
    else:
        sc.cycles.device = "CPU"

    # Base camera matching iOS LaunchIcon / PerchedLaunch viewpoint
    cam = sc.camera = ob["Expression"]
    cam.data.type = "PERSP"
    cam.data.sensor_fit = "VERTICAL"
    cam.data.sensor_height = 36.0
    base_lens = 18.0 / math.tan(math.radians(LAUNCH_VFOV_DEG / 2.0))
    cam.data.lens = base_lens
    cam.data.shift_x = 0.0
    cam.data.shift_y = 0.0
    cam.data.dof.use_dof = False

    cam_pos = m_u2b @ Vector((0.0, 0.0, 11.0))
    cam_tgt = m_u2b @ Vector((0.0, 0.0, 0.0))
    cam_up = (m_u2b.to_3x3() @ Vector((0.0, 1.0, 0.0))).normalized()
    z_axis = (cam_pos - cam_tgt).normalized()
    x_axis = cam_up.cross(z_axis).normalized()
    y_axis = z_axis.cross(x_axis).normalized()
    cam.matrix_world = Matrix((
        (x_axis.x, y_axis.x, z_axis.x, cam_pos.x),
        (x_axis.y, y_axis.y, z_axis.y, cam_pos.y),
        (x_axis.z, y_axis.z, z_axis.z, cam_pos.z),
        (0.0, 0.0, 0.0, 1.0),
    ))
    bpy.context.view_layer.update()
    return sc, root, cam, base_lens


def pose_perched_bird(root: bpy.types.Object, **pose_overrides: float) -> None:
    for key in RIG_POSE_KEYS:
        root[key] = float(pose_overrides.get(key, 0.0))
    root.update_tag()
    bpy.context.view_layer.update()


def render_scene_rgba(
    sc: bpy.types.Scene,
    res: int,
    samples: int,
    tmp_dir: str,
    tag: str,
) -> np.ndarray:
    """Render current scene camera to float32 straight-alpha sRGB RGBA (H, W, 4)."""
    sc.render.resolution_x = res
    sc.render.resolution_y = res
    sc.cycles.samples = samples
    out_png = os.path.join(tmp_dir, f"{tag}.png")
    sc.render.filepath = out_png
    bpy.ops.render.render(write_still=True)
    return render_icons.load_png_float_srgb(out_png)


# ---------------------------------------------------------------------------
# Camera Framing Solvers (Alpha Probe + Minimum Enclosing Circle)
# ---------------------------------------------------------------------------

def min_enclosing_circle_approx(xs: np.ndarray, ys: np.ndarray) -> tuple[float, float, float]:
    """Compute minimum enclosing circle (cx, cy, r) via angular hull sampling + coordinate descent."""
    cx = float(0.5 * (xs.min() + xs.max()))
    cy = float(0.5 * (ys.min() + ys.max()))
    angles = np.linspace(0.0, 2.0 * math.pi, 180, endpoint=False)
    hull_pts = []
    for ang in angles:
        proj = xs * math.cos(ang) + ys * math.sin(ang)
        i = int(np.argmax(proj))
        hull_pts.append((float(xs[i]), float(ys[i])))
    pts = np.unique(np.array(hull_pts, dtype=np.float64), axis=0)

    step = float(max(xs.max() - xs.min(), ys.max() - ys.min())) * 0.25
    while step > 1e-4:
        improved = True
        while improved:
            improved = False
            best_r = float(np.hypot(pts[:, 0] - cx, pts[:, 1] - cy).max())
            for dx, dy in (
                (step, 0), (-step, 0), (0, step), (0, -step),
                (step, step), (step, -step), (-step, step), (-step, -step),
            ):
                r = float(np.hypot(pts[:, 0] - (cx + dx), pts[:, 1] - (cy + dy)).max())
                if r < best_r - 1e-6:
                    cx += dx
                    cy += dy
                    best_r = r
                    improved = True
        step *= 0.5
    radius = float(np.hypot(pts[:, 0] - cx, pts[:, 1] - cy).max())
    return cx, cy, radius


def solve_and_render_adaptive_icon(
    sc: bpy.types.Scene,
    root: bpy.types.Object,
    cam: bpy.types.Object,
    base_lens: float,
    samples: int,
    tmp_dir: str,
) -> tuple[np.ndarray, float, float, float]:
    """Solve perspective lens & shift so the perched bird + branch fits tightly inside
    Android's 66dp inner safe circle (target enclosing radius 31.2dp / 108dp canvas),
    with automatic corrective refinement if needed. Returns (fg_rgba_864, lens, shift_x, shift_y).
    """
    pose_perched_bird(root)
    probe_res = 512
    cam.data.lens = base_lens
    cam.data.shift_x = 0.0
    cam.data.shift_y = 0.0
    probe = render_scene_rgba(sc, res=probe_res, samples=16, tmp_dir=tmp_dir, tag="probe_icon")

    nz = np.argwhere(probe[:, :, 3] > 0.01)
    if len(nz) == 0:
        raise RuntimeError("Icon probe render is completely empty!")
    # Note: image row 0 is top (+Y in camera NDC), col 0 is left (-X in camera NDC)
    ys, xs = nz[:, 0].astype(np.float64) + 0.5, nz[:, 1].astype(np.float64) + 0.5
    cx_px, cy_px, r_px = min_enclosing_circle_approx(xs, ys)

    target_r_px = (ADAPTIVE_TARGET_RADIUS_DP / ADAPTIVE_CANVAS_DP) * probe_res
    zoom = target_r_px / r_px
    lens = base_lens * zoom
    # Convert probe offset from center (top-left origin -> Blender +X right, +Y up)
    dx_norm = (cx_px - probe_res * 0.5) / probe_res
    dy_norm = (probe_res * 0.5 - cy_px) / probe_res
    shift_x = dx_norm * zoom
    shift_y = dy_norm * zoom

    print(
        f"Adaptive probe: center=({cx_px:.1f},{cy_px:.1f}) r={r_px:.1f}px -> "
        f"lens={lens:.2f} (zoom={zoom:.3f}) shift=({shift_x:.4f},{shift_y:.4f})"
    )

    fg_864 = None
    for attempt in range(3):
        cam.data.lens = lens
        cam.data.shift_x = shift_x
        cam.data.shift_y = shift_y
        bpy.context.view_layer.update()
        fg_864 = render_scene_rgba(
            sc,
            res=ADAPTIVE_MASTER_RES,
            samples=samples,
            tmp_dir=tmp_dir,
            tag=f"icon_master_{attempt}",
        )
        nz8 = np.argwhere(fg_864[:, :, 3] > 0.01)
        ys8 = nz8[:, 0].astype(np.float64) + 0.5
        xs8 = nz8[:, 1].astype(np.float64) + 0.5
        half = ADAPTIVE_MASTER_RES * 0.5
        dp_per_px = ADAPTIVE_CANVAS_DP / float(ADAPTIVE_MASTER_RES)
        max_r_dp = float(np.hypot(xs8 - half, ys8 - half).max()) * dp_per_px
        cx8, cy8, r8 = min_enclosing_circle_approx(xs8, ys8)
        drift_dp = math.hypot(cx8 - half, cy8 - half) * dp_per_px
        enc_r_dp = r8 * dp_per_px
        print(
            f"Adaptive master attempt {attempt}: max_r={max_r_dp:.2f}dp "
            f"(limit={ADAPTIVE_SAFE_RADIUS_DP:.1f}dp), enclosing_r={enc_r_dp:.2f}dp, "
            f"center_drift={drift_dp:.2f}dp"
        )
        if max_r_dp <= ADAPTIVE_SAFE_RADIUS_DP and drift_dp <= 0.8 and abs(enc_r_dp - ADAPTIVE_TARGET_RADIUS_DP) <= 1.0:
            break
        # Refine lens & shift from exact measured 864px silhouette
        corr_zoom = ADAPTIVE_TARGET_RADIUS_DP / enc_r_dp
        dx8 = (cx8 - half) / ADAPTIVE_MASTER_RES
        dy8 = (half - cy8) / ADAPTIVE_MASTER_RES
        shift_x = (shift_x + dx8) * corr_zoom
        shift_y = (shift_y + dy8) * corr_zoom
        lens = lens * corr_zoom
        print(f"  Refining -> lens={lens:.2f}, shift=({shift_x:.4f},{shift_y:.4f})")

    assert fg_864 is not None
    nz8 = np.argwhere(fg_864[:, :, 3] > 0.01)
    half = ADAPTIVE_MASTER_RES * 0.5
    max_r_dp = float(np.hypot(nz8[:, 1] + 0.5 - half, nz8[:, 0] + 0.5 - half).max()) * (
        ADAPTIVE_CANVAS_DP / float(ADAPTIVE_MASTER_RES)
    )
    if max_r_dp > ADAPTIVE_SAFE_RADIUS_DP:
        raise RuntimeError(
            f"Adaptive foreground exceeds 66dp safe zone! max_r={max_r_dp:.2f}dp > {ADAPTIVE_SAFE_RADIUS_DP:.1f}dp"
        )
    return fg_864, lens, shift_x, shift_y


def solve_companion_camera(
    sc: bpy.types.Scene,
    root: bpy.types.Object,
    cam: bpy.types.Object,
    base_lens: float,
    tmp_dir: str,
) -> tuple[float, float, float]:
    """Solve one shared steady camera so the full perched bird + twig + leaves spans ~78%
    of the 512x512 1.4x overhang canvas (keeping the branch locked across all 7 poses).
    """
    pose_perched_bird(root)
    probe_res = 512
    cam.data.lens = base_lens
    cam.data.shift_x = 0.0
    cam.data.shift_y = 0.0
    probe = render_scene_rgba(sc, res=probe_res, samples=16, tmp_dir=tmp_dir, tag="probe_comp")

    nz = np.argwhere(probe[:, :, 3] > 0.01)
    if len(nz) == 0:
        raise RuntimeError("Companion probe render is completely empty!")
    y0, x0 = float(nz[:, 0].min()), float(nz[:, 1].min())
    y1, x1 = float(nz[:, 0].max() + 1), float(nz[:, 1].max() + 1)
    span_px = max(x1 - x0, y1 - y0)
    cx_px = 0.5 * (x0 + x1)
    cy_px = 0.5 * (y0 + y1)

    target_span_px = COMPANION_TARGET_SPAN_FRAC * probe_res
    zoom = target_span_px / span_px
    lens = base_lens * zoom
    shift_x = ((cx_px - probe_res * 0.5) / probe_res) * zoom
    shift_y = ((probe_res * 0.5 - cy_px) / probe_res) * zoom
    print(
        f"Companion camera: bbox=({x0:.0f},{y0:.0f})-({x1:.0f},{y1:.0f}) span={span_px:.1f}px -> "
        f"lens={lens:.2f} (zoom={zoom:.3f}) shift=({shift_x:.4f},{shift_y:.4f})"
    )
    return lens, shift_x, shift_y


# ---------------------------------------------------------------------------
# Edge Color Dilation (Zero Dark Fringing) & WebP Encode / Decode
# ---------------------------------------------------------------------------

def dilate_transparent_edges(arr_srgb: np.ndarray, bleed_passes: int = 16) -> np.ndarray:
    """Bleed valid edge RGB colors outward into transparent pixels (`alpha == 0`) while
    keeping the alpha channel bit-exact. Eliminates dark YUV block halos in WebP.
    """
    out = arr_srgb.astype(np.float32).copy()
    rgb = out[:, :, :3]
    alpha = out[:, :, 3]
    valid = alpha > 0.03
    if not np.any(valid):
        return out

    edge_band = valid & (alpha < 0.95)
    fill_rgb = rgb[edge_band].mean(axis=0) if np.any(edge_band) else rgb[valid].mean(axis=0)

    work = np.where(valid[:, :, None], rgb, 0.0)
    known = valid.astype(np.float32)

    shifts = [
        (-1, 0, 1.0), (1, 0, 1.0), (0, -1, 1.0), (0, 1, 1.0),
        (-1, -1, 0.707), (-1, 1, 0.707), (1, -1, 0.707), (1, 1, 0.707),
    ]
    h, w = known.shape
    for _ in range(bleed_passes):
        need = known < 0.5
        if not np.any(need):
            break
        acc_rgb = np.zeros_like(work)
        acc_w = np.zeros_like(known)
        pad_rgb = np.pad(work, ((1, 1), (1, 1), (0, 0)), mode="edge")
        pad_k = np.pad(known, ((1, 1), (1, 1)), mode="edge")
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

    work[known < 0.5] = fill_rgb
    out[:, :, :3] = np.clip(work, 0.0, 1.0)
    out[:, :, 3] = np.clip(alpha, 0.0, 1.0)
    return out


def encode_webp_clean(
    arr_srgb: np.ndarray,
    out_path: str,
    quality: int = 92,
    allow_lossless_if_smaller: bool = True,
) -> int:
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
                cwebp, "-quiet",
                "-q", str(quality),
                "-alpha_q", "100",
                "-alpha_filter", "best",
                "-m", "6",
                "-sharp_yuv",
                "-exact",
                tmp_png, "-o", tmp_lossy,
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
# Android Adaptive Icon XML Generators (Background + Multi-Contour Monochrome)
# ---------------------------------------------------------------------------

def write_adaptive_background_xml(out_path: str) -> None:
    bg = render_icons.make_gradient_bg(
        1024,
        1024,
        stops=ICON_BG_STOPS,
        radial_glow=ICON_BG_GLOW,
        vignette_strength=ICON_BG_VIGNETTE,
    )
    mid_col = bg[:, 512, :]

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


def _dilate_alpha_disk(alpha: np.ndarray, radius_px: int = 2) -> np.ndarray:
    """Light circular dilation so thin legs & sprig stem remain sturdy in monochrome icons."""
    if radius_px <= 0:
        return alpha.copy()
    h, w = alpha.shape
    pad = np.pad(alpha, ((radius_px, radius_px), (radius_px, radius_px)), mode="constant", constant_values=0.0)
    out = np.zeros_like(alpha)
    r2 = radius_px * radius_px + 0.25
    for dy in range(-radius_px, radius_px + 1):
        for dx in range(-radius_px, radius_px + 1):
            if dx * dx + dy * dy <= r2:
                y0, x0 = radius_px + dy, radius_px + dx
                np.maximum(out, pad[y0 : y0 + h, x0 : x0 + w], out=out)
    return out


def _polygon_area_abs(pts: np.ndarray) -> float:
    return 0.5 * abs(float(np.sum(pts[:, 0] * np.roll(pts[:, 1], -1) - np.roll(pts[:, 0], -1) * pts[:, 1])))


def _trace_all_alpha_contours_marching_squares(
    alpha: np.ndarray,
    level: float = 0.5,
    min_area_px2: float = 18.0,
) -> list[np.ndarray]:
    """Extract ALL closed contours (outer silhouette + interior holes such as leg-branch gap)
    from a 2D float mask using marching squares. Returns contours sorted descending by area.
    """
    grid = np.pad(alpha, ((1, 1), (1, 1)), mode="constant", constant_values=0.0)

    # Edges: 0=top, 1=right, 2=bottom, 3=left. Corner bits: TL=8, TR=4, BR=2, BL=1.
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
            return (cx, cy + t - 1.0)
        if edge_id == 2:
            v0, v1 = float(grid[cy + 1, cx]), float(grid[cy + 1, cx + 1])
            t = (level - v0) / (v1 - v0) if abs(v1 - v0) > 1e-8 else 0.5
            return (cx + t - 1.0, cy)
        v0, v1 = float(grid[cy, cx]), float(grid[cy + 1, cx])
        t = (level - v0) / (v1 - v0) if abs(v1 - v0) > 1e-8 else 0.5
        return (cx - 1.0, cy + t - 1.0)

    def edge_key(cy: int, cx: int, edge_id: int) -> tuple[int, int, int]:
        if edge_id == 0:
            return (0, cy, cx)
        if edge_id == 2:
            return (0, cy + 1, cx)
        if edge_id == 3:
            return (1, cy, cx)
        return (1, cy, cx + 1)

    adj: dict[tuple[int, int, int], list[tuple[int, int, int]]] = {}
    pts_map: dict[tuple[int, int, int], tuple[float, float]] = {}

    tl = grid[:-1, :-1] >= level
    tr = grid[:-1, 1:] >= level
    br = grid[1:, 1:] >= level
    bl = grid[1:, :-1] >= level
    codes = (
        (tl.astype(np.int32) << 3)
        | (tr.astype(np.int32) << 2)
        | (br.astype(np.int32) << 1)
        | bl.astype(np.int32)
    )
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
            adj.setdefault(k0, []).append(k1)
            adj.setdefault(k1, []).append(k0)

    visited: set[tuple[int, int, int]] = set()
    loops: list[np.ndarray] = []

    for start in adj:
        if start in visited:
            continue
        loop_pts = []
        cur = start
        prev = None
        while True:
            visited.add(cur)
            loop_pts.append(pts_map[cur])
            nxt = None
            for cand in adj.get(cur, []):
                if cand != prev and cand not in visited:
                    nxt = cand
                    break
            if nxt is None:
                break
            prev, cur = cur, nxt
        if len(loop_pts) >= 4:
            arr = np.array(loop_pts, dtype=np.float64)
            if _polygon_area_abs(arr) >= min_area_px2:
                loops.append(arr)

    loops.sort(key=_polygon_area_abs, reverse=True)
    return loops


def _rdp_indices(pts: np.ndarray, eps: float) -> list[int]:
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


def contour_to_smooth_svg_path(pts_dp: np.ndarray, rdp_eps: float = 0.24, precision: int = 2) -> str:
    """Convert a closed contour in 108dp coordinates into a smooth SVG cubic Bezier path,
    preserving sharp beak, tail, and leaf corners (turning angle > 36 deg).
    """
    area2 = float(
        np.sum(pts_dp[:, 0] * np.roll(pts_dp[:, 1], -1) - np.roll(pts_dp[:, 0], -1) * pts_dp[:, 1])
    )
    if area2 < 0:
        pts_dp = pts_dp[::-1].copy()

    tip_idx = int(np.argmax(pts_dp[:, 0]))
    pts_dp = np.roll(pts_dp, -tip_idx, axis=0)

    opp_idx = int(np.argmax(np.hypot(pts_dp[:, 0] - pts_dp[0, 0], pts_dp[:, 1] - pts_dp[0, 1])))
    if opp_idx == 0 or opp_idx >= len(pts_dp) - 1:
        return ""
    seg1 = pts_dp[: opp_idx + 1]
    seg2 = np.vstack([pts_dp[opp_idx:], pts_dp[0:1]])

    k1 = _rdp_indices(seg1, eps=rdp_eps)
    k2 = _rdp_indices(seg2, eps=rdp_eps)
    ctrl = np.vstack([seg1[k1[:-1]], seg2[k2[:-1]]])
    n = len(ctrl)
    if n < 3:
        return ""

    sharp = np.zeros(n, dtype=bool)
    sharp[0] = True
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

    def _fmt(v: float) -> str:
        s = f"{v:.{precision}f}"
        if "." in s:
            s = s.rstrip("0").rstrip(".")
        return "0" if s == "-0" else s

    def _pair(x: float, y: float) -> str:
        sx, sy = _fmt(x), _fmt(y)
        return f"{sx},{sy}"

    cmds = [f"M{_pair(ctrl[0, 0], ctrl[0, 1])}"]
    for i in range(n):
        p0 = ctrl[(i - 1) % n]
        p1 = ctrl[i]
        p2 = ctrl[(i + 1) % n]
        p3 = ctrl[(i + 2) % n]

        t1 = (p2 - p1) / 3.0 if sharp[i] else (p2 - p0) / 6.0
        t2 = (p2 - p1) / 3.0 if sharp[(i + 1) % n] else (p3 - p1) / 6.0

        chord = float(np.hypot(*(p2 - p1)))
        for is_t1, vec in ((True, t1), (False, t2)):
            vlen = float(np.hypot(vec[0], vec[1]))
            if vlen > chord * 0.45 and vlen > 1e-6:
                scaled = vec * (chord * 0.45 / vlen)
                if is_t1:
                    t1 = scaled
                else:
                    t2 = scaled

        c1 = p1 + t1
        c2 = p2 - t2
        cmds.append(f"C{_pair(c1[0], c1[1])} {_pair(c2[0], c2[1])} {_pair(p2[0], p2[1])}")
    cmds.append("Z")
    return "".join(cmds)


def project_near_eye_cutout_dp(
    sc: bpy.types.Scene,
    cam: bpy.types.Object,
    root: bpy.types.Object,
    lens: float,
    shift_x: float,
    shift_y: float,
) -> tuple[float, float, float]:
    """Project EyeR (the near eye facing the 52-degree camera) through Blender's perspective
    camera into 108dp adaptive-icon coordinates for the monochrome negative-space eye cutout.
    """
    pose_perched_bird(root)
    cam.data.lens = lens
    cam.data.shift_x = shift_x
    cam.data.shift_y = shift_y
    sc.render.resolution_x = ADAPTIVE_MASTER_RES
    sc.render.resolution_y = ADAPTIVE_MASTER_RES
    bpy.context.view_layer.update()

    eye = bpy.data.objects["EyeR"]
    depsgraph = bpy.context.evaluated_depsgraph_get()
    eye_eval = eye.evaluated_get(depsgraph)
    me = eye_eval.to_mesh()
    mw = eye_eval.matrix_world
    xs_dp, ys_dp = [], []
    for v in me.vertices:
        p_cam = world_to_camera_view(sc, cam, mw @ v.co)
        xs_dp.append(float(p_cam.x) * ADAPTIVE_CANVAS_DP)
        ys_dp.append((1.0 - float(p_cam.y)) * ADAPTIVE_CANVAS_DP)
    eye_eval.to_mesh_clear()

    ecx = 0.5 * (min(xs_dp) + max(xs_dp))
    ecy = 0.5 * (min(ys_dp) + max(ys_dp))
    rx = 0.5 * (max(xs_dp) - min(xs_dp))
    ry = 0.5 * (max(ys_dp) - min(ys_dp))
    r_raw = 0.62 * 0.5 * (rx + ry)
    r_dp = max(1.8, min(3.2, r_raw))
    print(
        f"Projected near EyeR for monochrome cutout: center=({ecx:.2f}dp, {ecy:.2f}dp), "
        f"r_raw={r_raw:.2f}dp -> clamped r={r_dp:.2f}dp"
    )
    return ecx, ecy, r_dp


def write_monochrome_xml(
    fg_rgba_864: np.ndarray,
    eye_geom: tuple[float, float, float],
    out_path: str,
    dilation_px: int = 2,
    rdp_eps: float = 0.24,
) -> tuple[np.ndarray, list[str]]:
    """Trace ALL closed contours of the lightly dilated perched-bird alpha silhouette
    plus the near eye cutout into a Material You VectorDrawable using evenOdd fillType.
    Returns (dilated_alpha_864, list_of_path_strings).
    """
    dilated_alpha = _dilate_alpha_disk(fg_rgba_864[:, :, 3], radius_px=dilation_px)
    contours_px = _trace_all_alpha_contours_marching_squares(
        dilated_alpha,
        level=0.5,
        min_area_px2=18.0,
    )
    res = dilated_alpha.shape[0]
    scale_dp = ADAPTIVE_CANVAS_DP / float(res)

    contour_paths = []
    for loop_px in contours_px:
        d = contour_to_smooth_svg_path(loop_px * scale_dp, rdp_eps=rdp_eps, precision=1)
        if d:
            contour_paths.append(d)

    eye_cx_dp, eye_cy_dp, eye_r_dp = eye_geom
    eye_d = (
        f"M{eye_cx_dp - eye_r_dp:.1f},{eye_cy_dp:.1f}"
        f"a{eye_r_dp:.1f},{eye_r_dp:.1f} 0 1,0 {2.0 * eye_r_dp:.1f},0"
        f"a{eye_r_dp:.1f},{eye_r_dp:.1f} 0 1,0 {-2.0 * eye_r_dp:.1f},0Z"
    )
    full_path_data = "".join(contour_paths + [eye_d])

    xml = f"""<?xml version="1.0" encoding="utf-8"?>
<!--
  Catbird Material You monochrome adaptive icon: multi-contour vector silhouette
  traced from the 3D perched Gray Catbird-on-a-branch Cycles render (preserving
  the interior gap between legs, belly, and branch, plus the near eye cutout via
  evenOdd), fitting strictly inside Android's 66dp/72dp safe zone.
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
    print(
        f"WROTE MONOCHROME XML  : {out_path} "
        f"({len(contour_paths)} contours + eye cutout, {len(full_path_data)} chars, dilation={dilation_px}px)"
    )
    return dilated_alpha, contour_paths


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
    coords = (np.arange(size, dtype=np.float32) + 0.5) / size * 2.0 - 1.0
    x = coords[None, :]
    y = coords[:, None]
    d_circ = np.sqrt(x * x + y * y) - 1.0
    r_br = 0.24
    qx = np.maximum(x - (1.0 - r_br), 0.0)
    qy = np.maximum(y - (1.0 - r_br), 0.0)
    d_sq = np.sqrt(qx * qx + qy * qy) - r_br
    in_br = (x > 0.0) & (y > 0.0)
    dist = np.where(in_br, np.minimum(d_circ, d_sq), d_circ)
    aa = 2.2 / size
    return np.clip(0.5 - dist / aa, 0.0, 1.0)


def composite_adaptive_viewport_72dp(
    fg_108_rgba: np.ndarray,
    out_res: int = 512,
    with_shadow: bool = False,
) -> np.ndarray:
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
        shadow_opacity=0.24 if with_shadow else 0.0,
        shadow_sigma=(out_res * 0.022) if with_shadow else 0.0,
        shadow_offset=(0, int(round(out_res * 0.011))),
    )


def write_legacy_mipmaps(fg_108_highres: np.ndarray, res_dir: str) -> None:
    master_res = 768
    comp_768 = composite_adaptive_viewport_72dp(fg_108_highres, out_res=master_res, with_shadow=True)

    m_sq = mask_rounded_square(master_res, radius_frac=0.22, inset_frac=0.03)
    sq_rgba_master = np.concatenate([comp_768, m_sq[:, :, None]], axis=2)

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
    mono_alpha_108: np.ndarray,
    eye_geom: tuple[float, float, float],
    tile: int,
    bg_hex: str = "#D3E3FD",
    fg_hex: str = "#041E49",
) -> np.ndarray:
    """Render a Material You monochrome preview from the dilated perched silhouette + eye cutout."""
    h = mono_alpha_108.shape[0]
    c0 = h // 6
    c1 = h - c0
    a72 = mono_alpha_108[c0:c1, c0:c1]
    a_tile = render_icons.resample_lanczos_srgb(
        np.repeat(a72[:, :, None], 3, axis=2), tile, tile
    )[:, :, 0]
    sil_mask = np.clip((a_tile - 0.35) / 0.30, 0.0, 1.0)

    ecx_dp, ecy_dp, er_dp = eye_geom
    px_per_dp = tile / 72.0
    ecx = (ecx_dp - 18.0) * px_per_dp
    ecy = (ecy_dp - 18.0) * px_per_dp
    er = er_dp * px_per_dp
    yy, xx = np.mgrid[0:tile, 0:tile].astype(np.float32)
    eye_dist = np.sqrt((xx + 0.5 - ecx) ** 2 + (yy + 0.5 - ecy) ** 2) - er
    eye_hole = np.clip(0.5 + eye_dist / 1.4, 0.0, 1.0)
    mono_alpha = sil_mask * eye_hole

    bg_lin = render_icons.srgb_to_linear(render_icons.hex_to_srgb(bg_hex))
    fg_lin = render_icons.srgb_to_linear(render_icons.hex_to_srgb(fg_hex))
    out_lin = fg_lin[None, None, :] * mono_alpha[:, :, None] + bg_lin[None, None, :] * (
        1.0 - mono_alpha[:, :, None]
    )
    return render_icons.linear_to_srgb(out_lin)


def build_android_qa_contact_sheet(
    res_dir: str,
    mono_alpha_864: np.ndarray,
    eye_geom: tuple[float, float, float],
    sprite_sizes_kb: dict[str, float],
    out_path: str,
) -> None:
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

    fg_432 = decode_webp_float_srgb(os.path.join(res_dir, "drawable-xxxhdpi", "ic_launcher_foreground.webp"))
    comp_tile = composite_adaptive_viewport_72dp(fg_432, out_res=tile, with_shadow=False)
    mono_tile = render_monochrome_preview_tile(mono_alpha_864, eye_geom, tile=tile)

    leg_sq_192 = render_icons.load_png_float_srgb(os.path.join(res_dir, "mipmap-xxxhdpi", "ic_launcher.png"))
    leg_rd_192 = render_icons.load_png_float_srgb(os.path.join(res_dir, "mipmap-xxxhdpi", "ic_launcher_round.png"))

    y_sec_a = pad_y
    draw_text(
        canvas,
        "A. ANDROID 3D PERCHED CATBIRD LAUNCHER ICON MASKS AND LEGACY MIPMAPS",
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
    draw_text(canvas, "LAUNCHER", x=left_gutter // 2, y=y_row1 + tile // 2 - 14, scale=2, color=(0.28, 0.32, 0.40))
    draw_text(canvas, "MASKS", x=left_gutter // 2, y=y_row1 + tile // 2 + 8, scale=2, color=(0.28, 0.32, 0.40))

    for idx, (label, rgb, alpha_m) in enumerate(row1_tiles):
        x0 = left_gutter + pad_x + idx * (tile + pad_x)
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

    y_sec_b = y_row1 + tile + label_h + pad_y + section_gap
    draw_text(
        canvas,
        "B. 7 PERCHED COMPANION 3D WEBP SPRITES (1.4X OVERHANG) ON LIGHT / DIM / TRUE BLACK",
        x=left_gutter + pad_x,
        y=y_sec_b + 10,
        scale=3,
        color=(0.10, 0.14, 0.22),
        align="left",
    )

    decoded_sprites: list[tuple[str, str, np.ndarray]] = []
    for sp in COMPANION_SPRITES:
        wp = os.path.join(res_dir, "drawable-nodpi", f"{sp['name']}.webp")
        arr = decode_webp_float_srgb(wp)
        arr_t = render_icons.resample_lanczos_srgb(arr, tile, tile)
        decoded_sprites.append((sp["name"], sp["label"], arr_t))

    themes = [
        ("LIGHT", "#FFFFFF"),
        ("DIM", "#1D1F26"),
        ("TRUE BLACK", "#000000"),
    ]

    y_rows_start = y_sec_b + header_h
    for r_idx, (t_name, bg_hex) in enumerate(themes):
        yr = y_rows_start + r_idx * sprite_row_h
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
# CLI & Main Pipeline
# ---------------------------------------------------------------------------

def parse_args() -> argparse.Namespace:
    argv = sys.argv[sys.argv.index("--") + 1 :] if "--" in sys.argv else []
    default_res = os.path.normpath(os.path.join(SCRIPT_DIR, "..", "app", "src", "main", "res"))
    parser = argparse.ArgumentParser(
        description="Render Catbird Android 3D Perched Catbird-on-a-Branch Icons & 7 Companion Sprites."
    )
    parser.add_argument(
        "--bird-art-dir",
        default=BIRD_ART_DIR,
        help="Path to canonical read-only Catbird/tools/bird-art directory",
    )
    parser.add_argument(
        "--catbird-repo",
        default=_resolve_catbird_repo(),
        help="Path to Catbird iOS repo (for Twig.usdz/Catbird.usdz resolution or origin/main extraction)",
    )
    parser.add_argument(
        "--source",
        default=DEFAULT_SOURCE_BLEND,
        help="Path to read-only Polish/Catbird.blend studio master",
    )
    parser.add_argument(
        "--twig-usdz",
        default=None,
        help="Optional explicit path to Twig.usdz",
    )
    parser.add_argument(
        "--catbird-usdz",
        default=None,
        help="Optional explicit path to Catbird.usdz (for curled gripping toes)",
    )
    parser.add_argument(
        "--android-res-dir",
        default=default_res,
        help="Destination Android res/ directory (default: Catbird/app/src/main/res)",
    )
    parser.add_argument("--samples", type=int, default=96, help="Cycles samples for launcher icon master (864px)")
    parser.add_argument("--sprite-samples", type=int, default=96, help="Cycles samples for companion sprites (1024->512px)")
    parser.add_argument("--webp-quality", type=int, default=92, help="Lossy WebP quality for foreground & sprites")
    parser.add_argument("--mono-dilation-px", type=int, default=2, help="Dilation radius (px at 864px) for monochrome vector")
    parser.add_argument("--mono-rdp-eps", type=float, default=0.45, help="RDP simplification epsilon (dp) for monochrome vector")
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

    with tempfile.TemporaryDirectory(prefix="catbird_branch_logo_") as tmp_dir:
        twig_usdz, catbird_usdz = resolve_usdz_pair(
            args.catbird_repo,
            args.twig_usdz,
            args.catbird_usdz,
            tmp_dir,
        )
        sc, root, cam, base_lens = load_perched_scene(args.source, twig_usdz, catbird_usdz)

        fg_864 = None
        mono_alpha_864 = None
        eye_geom = None
        icon_cam_state = None

        # 1. Android Adaptive Launcher Icon + Background + Multi-Contour Monochrome + Legacy Mipmaps
        if only is None or "icon" in only or "contact_sheet" in only:
            fg_864, icon_lens, icon_sx, icon_sy = solve_and_render_adaptive_icon(
                sc, root, cam, base_lens, samples=args.samples, tmp_dir=tmp_dir
            )
            icon_cam_state = (icon_lens, icon_sx, icon_sy)
            eye_geom = project_near_eye_cutout_dp(sc, cam, root, icon_lens, icon_sx, icon_sy)

            if only is None or "icon" in only:
                for folder, px in ADAPTIVE_FG_DENSITIES:
                    fg_d = render_icons.resample_lanczos_srgb(fg_864, px, px)
                    out_webp = os.path.join(res_dir, folder, "ic_launcher_foreground.webp")
                    sz = encode_webp_clean(
                        fg_d,
                        out_webp,
                        quality=args.webp_quality,
                        allow_lossless_if_smaller=True,
                    )
                    print(f"WROTE ADAPTIVE FG WEBP: {folder}/ic_launcher_foreground.webp ({px}x{px}, {sz / 1024:.1f} KB)")

                write_adaptive_background_xml(os.path.join(res_dir, "drawable", "ic_launcher_background.xml"))

                mono_alpha_864, _ = write_monochrome_xml(
                    fg_864,
                    eye_geom,
                    os.path.join(res_dir, "drawable", "ic_launcher_monochrome.xml"),
                    dilation_px=args.mono_dilation_px,
                    rdp_eps=args.mono_rdp_eps,
                )

                write_legacy_mipmaps(fg_864, res_dir)
            else:
                mono_alpha_864 = _dilate_alpha_disk(fg_864[:, :, 3], radius_px=args.mono_dilation_px)

        # 2. Seven 512x512 Transparent 3D Perched Companion Expression WebPs (1.4x Overhang Canvas)
        sprite_sizes_kb: dict[str, float] = {}
        nodpi_dir = os.path.join(res_dir, "drawable-nodpi")
        os.makedirs(nodpi_dir, exist_ok=True)

        need_sprites = only is None or "sprites" in only or any(sp["name"] in only for sp in COMPANION_SPRITES)
        if need_sprites:
            comp_lens, comp_sx, comp_sy = solve_companion_camera(sc, root, cam, base_lens, tmp_dir)
            cam.data.lens = comp_lens
            cam.data.shift_x = comp_sx
            cam.data.shift_y = comp_sy

            for sp in COMPANION_SPRITES:
                sp_name = sp["name"]
                out_webp = os.path.join(nodpi_dir, f"{sp_name}.webp")
                if only is not None and "sprites" not in only and sp_name not in only:
                    if os.path.isfile(out_webp):
                        sprite_sizes_kb[sp_name] = os.path.getsize(out_webp) / 1024.0
                    continue

                pose_perched_bird(root, **sp["pose"])
                rgba_1024 = render_scene_rgba(
                    sc,
                    res=1024,
                    samples=args.sprite_samples,
                    tmp_dir=tmp_dir,
                    tag=f"sprite_{sp_name}",
                )
                rgba_512 = render_icons.resample_lanczos_srgb(
                    rgba_1024,
                    COMPANION_SPRITE_RES,
                    COMPANION_SPRITE_RES,
                )

                nz = np.argwhere(rgba_512[:, :, 3] > 0.01)
                y0, x0 = int(nz[:, 0].min()), int(nz[:, 1].min())
                y1, x1 = int(nz[:, 0].max()), int(nz[:, 1].max())
                margin_px = min(x0, y0, COMPANION_SPRITE_RES - 1 - x1, COMPANION_SPRITE_RES - 1 - y1)
                if margin_px < 16:
                    raise RuntimeError(
                        f"Companion sprite {sp_name} clipped/too close to edge: "
                        f"margin={margin_px}px, bbox=({x0},{y0})-({x1},{y1})"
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
        else:
            for sp in COMPANION_SPRITES:
                out_webp = os.path.join(nodpi_dir, f"{sp['name']}.webp")
                if os.path.isfile(out_webp):
                    sprite_sizes_kb[sp["name"]] = os.path.getsize(out_webp) / 1024.0

        # 3. Studio QA Contact Sheet
        if args.contact_sheet and (only is None or "contact_sheet" in only or "icon" in only or "sprites" in only):
            assert mono_alpha_864 is not None and eye_geom is not None
            build_android_qa_contact_sheet(
                res_dir=res_dir,
                mono_alpha_864=mono_alpha_864,
                eye_geom=eye_geom,
                sprite_sizes_kb=sprite_sizes_kb,
                out_path=os.path.abspath(args.contact_sheet),
            )


if __name__ == "__main__":
    main()
