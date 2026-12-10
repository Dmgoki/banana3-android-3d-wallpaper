#!/usr/bin/env python3
"""
Optimize and package a task's Nano Banana 3 RGBA layers & Blender 3D OBJ meshes
into the Android OpenGL ES 3.0 app template's assets folder.
"""

from __future__ import annotations

import argparse
import json
import shutil
from pathlib import Path

from PIL import Image


def find_first(directory: Path, patterns: tuple[str, ...]) -> Path | None:
    for pat in patterns:
        matches = sorted(directory.glob(pat))
        if matches:
            return matches[0]
    return None


def make_transparent_stub(path: Path, size: tuple[int, int] = (16, 16)) -> None:
    Image.new("RGBA", size, (0, 0, 0, 0)).save(path, format="PNG")


def main() -> None:
    parser = argparse.ArgumentParser(description="Package Nano Banana 3 layers and Blender OBJs for Android APK.")
    parser.add_argument("--task-dir", required=True)
    parser.add_argument("--android-dir", required=True)
    parser.add_argument("--scene-id", default="kurosagi_mio", help="Target folder inside assets/scenes/ (default matches template)")
    args = parser.parse_args()

    task_dir = Path(args.task_dir).resolve()
    layers_dir = task_dir / "layers"
    meshes_dir = task_dir / "meshes"
    dst = Path(args.android_dir).resolve() / "app" / "src" / "main" / "assets" / "scenes" / args.scene_id
    dst.mkdir(parents=True, exist_ok=True)

    bg_src = find_first(layers_dir, ("L1_bg_phone*.png", "L1_bg*.png", "*bg*.png"))
    hero_src = find_first(layers_dir, ("L3_hero*.png", "*hero*.png"))
    spark_src = find_first(layers_dir, ("L4_spark*.png", "*spark*.png", "*fx*.png"))
    depth_src = find_first(layers_dir, ("L5_depth*.png", "*depth*.png"))
    if not bg_src or not hero_src:
        raise SystemExit(f"Missing bg or hero layer in {layers_dir}")

    Image.open(bg_src).convert("RGB").resize((1080, 1920), Image.LANCZOS).save(
        dst / "L1_bg_phone.jpg", format="JPEG", quality=92, optimize=True
    )
    hero_im = Image.open(hero_src).convert("RGBA")
    tw = 1080
    th = max(1, int(round(tw * hero_im.height / hero_im.width)))
    hero_im.resize((tw, th), Image.LANCZOS).save(dst / "L3_hero_mio.png", format="PNG", optimize=True)

    if spark_src:
        sp = Image.open(spark_src).convert("RGBA")
        sp.resize((768, max(1, int(round(768 * sp.height / sp.width)))), Image.LANCZOS).save(
            dst / "L4_sparkles.png", format="PNG", optimize=True
        )
    else:
        make_transparent_stub(dst / "L4_sparkles.png")

    if depth_src:
        dp = Image.open(depth_src).convert("L")
        dp.resize((512, max(1, int(round(512 * dp.height / dp.width)))), Image.LANCZOS).save(
            dst / "L5_depth_map.png", format="PNG", optimize=True
        )

    for opt_name in ("logo_astrae.png", "nameplate_mio.png", "expr_1.png", "expr_2.png", "expr_3.png"):
        p = layers_dir / opt_name
        if p.exists():
            shutil.copy2(p, dst / opt_name)
        else:
            make_transparent_stub(dst / opt_name)

    for mesh_name in ("mio_relief.obj", "astrolabe_outer.obj", "astrolabe_inner.obj", "star_crystal.obj", "slash_frame.obj", "scene_manifest.json"):
        p = meshes_dir / mesh_name
        if p.exists():
            shutil.copy2(p, dst / mesh_name)

    total_mb = sum(p.stat().st_size for p in dst.iterdir() if p.is_file()) / (1024 * 1024)
    print(json.dumps({"ok": True, "asset_dir": str(dst), "files": len(list(dst.iterdir())), "total_mb": round(total_mb, 2)}, indent=2))


if __name__ == "__main__":
    main()
