#!/usr/bin/env python3
"""
Render a 60fps true-perspective 2.5D gyro-simulation preview MP4 (9:16 portrait)
from Nano Banana 3 layers, including depth-displaced hero Mio relief, dynamic cast shadow,
rotating occult arcane ring accent, violet stardust motes, and 4-frame QA contact sheet.
"""

from __future__ import annotations

import argparse
import json
import math
import subprocess
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw


def rot_xy(yaw: float, pitch: float) -> np.ndarray:
    cy, sy = math.cos(yaw), math.sin(yaw)
    cp, sp = math.cos(pitch), math.sin(pitch)
    Ry = np.array([[cy, 0, sy], [0, 1, 0], [-sy, 0, cy]], dtype=np.float64)
    Rx = np.array([[1, 0, 0], [0, cp, -sp], [0, sp, cp]], dtype=np.float64)
    return Rx @ Ry


def plane_homography(
    w: int,
    h: int,
    f: float,
    z_plane: float,
    cam_pos: tuple[float, float, float],
    yaw: float,
    pitch: float,
    zoom: float,
    offset: tuple[float, float] = (0.0, 0.0),
    scale: float = 1.0,
) -> np.ndarray:
    cx, cy = w * 0.5, h * 0.5
    src = np.array([[0, 0], [w, 0], [w, h], [0, h]], dtype=np.float32)
    s = z_plane / f
    ox, oy = offset
    world = []
    for u, v in src:
        ru = cx + (u - cx) * scale + ox
        rv = cy + (v - cy) * scale + oy
        world.append([(ru - cx) * s, (rv - cy) * s, z_plane])
    world = np.array(world, dtype=np.float64)
    R = rot_xy(yaw, pitch)
    pc = (world - np.array(cam_pos, dtype=np.float64)) @ R
    fe = f * zoom
    dst = [[cx + fe * (X / max(Z, 10.0)), cy + fe * (Y / max(Z, 10.0))] for X, Y, Z in pc]
    return cv2.getPerspectiveTransform(src, np.array(dst, dtype=np.float32))


def alpha_over(dst: np.ndarray, src: np.ndarray, alpha_mul: float = 1.0) -> None:
    a = np.clip(src[..., 3:4] * alpha_mul, 0.0, 1.0)
    dst[:] = src[..., :3] * a + dst * (1.0 - a)


def warp_relief_layer(
    rgba: np.ndarray,
    depth: np.ndarray,
    dx_px: float,
    dy_px: float,
    base_x: np.ndarray,
    base_y: np.ndarray,
) -> np.ndarray:
    """Apply smooth per-pixel 2.5D depth relief displacement (closer pixels shift more!)."""
    # Center depth around 0.45 so mid-body stays anchored while hands/book pop forward and bag recedes
    rel = (depth - 0.45)
    map_x = (base_x - dx_px * rel).astype(np.float32)
    map_y = (base_y - dy_px * rel).astype(np.float32)
    return cv2.remap(
        rgba,
        map_x,
        map_y,
        interpolation=cv2.INTER_LINEAR,
        borderMode=cv2.BORDER_CONSTANT,
        borderValue=(0.0, 0.0, 0.0, 0.0),
    )


def fit_3x4_into_9x16(im: Image.Image, W: int, H: int, y_shift_frac: float = 0.02, scale_w: float = 1.08) -> np.ndarray:
    """Place a 3:4 RGBA layer cleanly inside a 9:16 portrait canvas preserving full character silhouette."""
    tw = int(round(W * scale_w))
    th = int(round(tw * im.height / im.width))
    resized = im.resize((tw, th), Image.LANCZOS)
    canvas = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    ox = (W - tw) // 2
    oy = (H - th) // 2 + int(round(H * y_shift_frac))
    canvas.alpha_composite(resized, (ox, oy))
    return np.asarray(canvas, dtype=np.float32) / 255.0


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--task-dir", required=True)
    parser.add_argument("--width", type=int, default=720)
    parser.add_argument("--height", type=int, default=1280)
    parser.add_argument("--fps", type=int, default=60)
    parser.add_argument("--duration", type=float, default=6.0)
    args = parser.parse_args()

    task_dir = Path(args.task_dir).resolve()
    layers_dir = task_dir / "layers"
    qa_dir = task_dir / "qa"
    qa_dir.mkdir(parents=True, exist_ok=True)

    W, H = args.width, args.height
    FPS = args.fps
    DUR = args.duration
    N = int(round(FPS * DUR))
    F = 1150.0
    ZOOM = 1.14

    bg_path = layers_dir / "L1_bg_phone.png"
    if not bg_path.exists():
        bg_path = layers_dir / "L1_bg.png"
    bg_im = Image.open(bg_path).convert("RGBA").resize((W, H), Image.LANCZOS)
    bg_arr = np.asarray(bg_im, dtype=np.float32) / 255.0
    bg_arr[..., :3] = cv2.GaussianBlur(bg_arr[..., :3], (0, 0), sigmaX=1.2)

    hero_im = Image.open(layers_dir / "L3_hero_mio.png").convert("RGBA")
    hero_arr = fit_3x4_into_9x16(hero_im, W, H, y_shift_frac=0.03, scale_w=1.08)

    depth_im = Image.open(layers_dir / "L5_depth_map.png").convert("L")
    depth_rgba = Image.merge("RGBA", (depth_im, depth_im, depth_im, Image.new("L", depth_im.size, 255)))
    depth_arr = fit_3x4_into_9x16(depth_rgba, W, H, y_shift_frac=0.03, scale_w=1.08)[..., 0]
    depth_arr = cv2.GaussianBlur(depth_arr, (0, 0), sigmaX=7.0)

    spark_path = layers_dir / "L4_sparkles.png"
    spark_arr = (
        fit_3x4_into_9x16(Image.open(spark_path).convert("RGBA"), W, H, y_shift_frac=0.03, scale_w=1.08)
        if spark_path.exists()
        else None
    )

    emb_path = layers_dir / "L2_emblem.png"
    emb_arr = (
        fit_3x4_into_9x16(Image.open(emb_path).convert("RGBA"), W, H, y_shift_frac=0.03, scale_w=1.02)
        if emb_path.exists()
        else None
    )

    # Precompute dynamic cast shadow silhouette of hero
    shadow_alpha = cv2.GaussianBlur(hero_arr[..., 3], (0, 0), sigmaX=18.0) * 0.42
    shadow_rgba = np.zeros((H, W, 4), dtype=np.float32)
    shadow_rgba[..., 0] = 0.08
    shadow_rgba[..., 1] = 0.03
    shadow_rgba[..., 2] = 0.16
    shadow_rgba[..., 3] = shadow_alpha

    # Vignette
    yy = np.linspace(-1.0, 1.0, H, dtype=np.float32)[:, None]
    xx = np.linspace(-1.0, 1.0, W, dtype=np.float32)[None, :]
    r2 = xx * xx * 0.85 + yy * yy
    vig = (1.0 - 0.18 * np.clip((r2 - 0.35) / 1.15, 0.0, 1.0) ** 1.5)[..., None]

    base_x, base_y = np.meshgrid(np.arange(W, dtype=np.float32), np.arange(H, dtype=np.float32))

    # Violet stardust particles
    rng = np.random.default_rng(77)
    parts = [
        {
            "x0": rng.uniform(0.04, 0.96) * W,
            "y0": rng.uniform(0.04, 0.96) * H,
            "d": rng.uniform(0.5, 1.8),
            "sy": rng.uniform(0.08, 0.18) * H,
            "sw": rng.uniform(10.0, 26.0),
            "ph": rng.uniform(0, 2 * math.pi),
            "r": rng.uniform(1.6, 4.2),
            "tw": rng.uniform(0, 2 * math.pi),
            "alt": bool(rng.random() > 0.35),
        }
        for _ in range(44)
    ]

    out_mp4 = qa_dir / "preview_gyro_60fps.mp4"
    cmd = [
        "ffmpeg", "-y", "-f", "rawvideo", "-vcodec", "rawvideo",
        "-pix_fmt", "rgb24", "-s", f"{W}x{H}", "-r", str(FPS), "-i", "-",
        "-c:v", "libx264", "-preset", "fast", "-crf", "17",
        "-pix_fmt", "yuv420p", "-movflags", "+faststart", str(out_mp4),
    ]
    proc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stderr=subprocess.PIPE)

    qa_idx = {0: "0.0s", int(N * 0.25): "1.5s", int(N * 0.5): "3.0s", int(N * 0.75): "4.5s"}
    qa_frames = {}

    for i in range(N):
        t = i / N
        th = 2.0 * math.pi * t
        # Simulated smartphone gyro figure-8 tilt
        gx = math.sin(th)
        gy = math.sin(2.0 * th) * 0.55

        cam_x = 58.0 * gx
        cam_y = 22.0 * gy
        cam_z = 75.0 * (1.0 - math.cos(th))
        yaw = math.radians(-2.2 * gx)
        pitch = math.radians(1.1 * gy)
        cam_pos = (cam_x, cam_y, cam_z)

        # L1 Far Background
        H1 = plane_homography(W, H, F, 2400.0, cam_pos, yaw, pitch, ZOOM)
        frame = cv2.warpPerspective(bg_arr[..., :3], H1, (W, H), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE)

        # Subtle rotating violet arcane ring behind Mio
        ring_layer = np.zeros((H, W, 3), dtype=np.float32)
        rcx = int(W * 0.52 - cam_x * 0.45)
        rcy = int(H * 0.46 - cam_y * 0.45)
        rad = int(W * 0.36)
        cv2.circle(ring_layer, (rcx, rcy), rad, (0.68, 0.42, 0.98), 2, cv2.LINE_AA)
        cv2.circle(ring_layer, (rcx, rcy), int(rad * 0.84), (0.50, 0.72, 0.95), 1, cv2.LINE_AA)
        for k in range(12):
            a = th * 0.5 + k * (2.0 * math.pi / 12.0)
            p1 = (int(rcx + rad * 0.84 * math.cos(a)), int(rcy + rad * 0.84 * math.sin(a)))
            p2 = (int(rcx + rad * 1.06 * math.cos(a)), int(rcy + rad * 1.06 * math.sin(a)))
            cv2.line(ring_layer, p1, p2, (0.78, 0.52, 1.0), 1, cv2.LINE_AA)
        ring_glow = cv2.GaussianBlur(ring_layer, (0, 0), sigmaX=3.5)
        frame = np.clip(frame + ring_layer * 0.45 + ring_glow * 0.55, 0.0, 1.0)

        # L2 Mid-back emblem
        if emb_arr is not None:
            H2 = plane_homography(W, H, F, 1650.0, cam_pos, yaw, pitch, ZOOM)
            w2 = cv2.warpPerspective(emb_arr, H2, (W, H), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=(0, 0, 0, 0))
            alpha_over(frame, w2, 0.85)

        # Dynamic Gyro Cast Shadow behind Mio
        Hs = plane_homography(W, H, F, 1280.0, cam_pos, yaw, pitch, ZOOM, offset=(-24.0 * gx + 12.0, -10.0 * gy + 16.0))
        ws = cv2.warpPerspective(shadow_rgba, Hs, (W, H), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=(0, 0, 0, 0))
        alpha_over(frame, ws, 1.0)

        # L3 Hero Mio with real per-pixel depth relief warp + subtle breathing!
        breathe_y = 4.0 * math.sin(2.0 * th)
        mio_relief = warp_relief_layer(hero_arr, depth_arr, dx_px=26.0 * gx, dy_px=12.0 * gy, base_x=base_x, base_y=base_y)
        H3 = plane_homography(W, H, F, 980.0, cam_pos, yaw, pitch, ZOOM, offset=(0.0, breathe_y))
        w3 = cv2.warpPerspective(mio_relief, H3, (W, H), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=(0, 0, 0, 0))
        alpha_over(frame, w3, 1.0)

        # L4 Foreground Magic Sparkles
        if spark_arr is not None:
            pulse = 0.78 + 0.22 * math.sin(3.0 * th)
            H4 = plane_homography(W, H, F, 620.0, cam_pos, yaw, pitch, ZOOM, offset=(5.0 * math.cos(th), -7.0 * math.sin(2.0 * th)))
            w4 = cv2.warpPerspective(spark_arr, H4, (W, H), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=(0, 0, 0, 0))
            alpha_over(frame, w4, pulse)

        # 3D Stardust Motes FX
        fx_layer = np.zeros((H, W, 3), dtype=np.float32)
        for p in parts:
            sx = (p["x0"] + p["sw"] * math.sin(th + p["ph"]) - cam_x * p["d"] * 1.1) % W
            sy = (p["y0"] - p["sy"] * t - cam_y * p["d"] * 1.1) % H
            tw = 0.45 + 0.55 * math.sin(2.0 * th + p["tw"])
            col = (0.86 * tw, 0.56 * tw, 1.0 * tw) if p["alt"] else (0.64 * tw, 0.88 * tw, 1.0 * tw)
            cv2.circle(fx_layer, (int(sx), int(sy)), max(2, int(p["r"])), col, -1, cv2.LINE_AA)
        fx_glow = cv2.GaussianBlur(fx_layer, (0, 0), sigmaX=4.0)
        frame = np.clip(frame + fx_layer * 0.48 + fx_glow * 0.85, 0.0, 1.0)

        frame = np.clip(frame * vig, 0.0, 1.0)
        u8 = (frame * 255.0).astype(np.uint8)
        proc.stdin.write(u8.tobytes())
        if i in qa_idx:
            qa_frames[qa_idx[i]] = u8.copy()

    proc.stdin.close()
    err = proc.stderr.read().decode("utf-8", errors="replace")
    if proc.wait() != 0:
        raise RuntimeError(f"ffmpeg failed: {err[-500:]}")

    # 4-frame QA sheet
    ch = 640
    cw = int(round(ch * W / H))
    pad, hdr = 16, 40
    sheet = Image.new("RGB", (pad + 4 * (cw + pad), pad + hdr + ch + pad), (14, 15, 22))
    draw = ImageDraw.Draw(sheet)
    for idx, (lbl, arr_u8) in enumerate(qa_frames.items()):
        im = Image.fromarray(arr_u8, "RGB").resize((cw, ch), Image.LANCZOS)
        x, y = pad + idx * (cw + pad), pad + hdr
        sheet.paste(im, (x, y))
        draw.rectangle([x - 2, y - 2, x + cw + 1, y + ch + 1], outline=(180, 120, 255), width=2)
        draw.text((x + 4, pad + 12), f"Gyro Sim @ {lbl}", fill=(240, 240, 255))
    qa_sheet = qa_dir / "qa_video_keyframes.png"
    sheet.save(qa_sheet)
    print(json.dumps({"ok": True, "mp4": str(out_mp4), "qa_sheet": str(qa_sheet)}, indent=2))


if __name__ == "__main__":
    main()
