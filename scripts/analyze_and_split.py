#!/usr/bin/env python3
"""
Universal Nano Banana 3 (gemini-nano-banana-3) Depth Analysis & Batched Layer Extractor.
Reads GEMINI_API_KEY from environment (never hardcode keys in source!).
Uses v1beta Interactions API so response_format.mime_type='image/png' outputs true 4-channel RGBA PNGs.
"""

from __future__ import annotations

import argparse
import base64
import concurrent.futures
import io
import json
import os
import sys
import time
from pathlib import Path
from typing import Any

import numpy as np
from google import genai
from PIL import Image, ImageDraw


def load_image_b64(path: Path) -> tuple[str, str]:
    ext = path.suffix.lower()
    mime = "image/jpeg" if ext in (".jpg", ".jpeg") else "image/png"
    return base64.b64encode(path.read_bytes()).decode("utf-8"), mime


def run_depth_analysis(
    client: genai.Client, model: str, b64: str, mime: str, out_path: Path
) -> dict[str, Any]:
    prompt = (
        "Perform a detailed 3D spatial depth and parallax analysis of this illustration/photo "
        "for a gyroscope-driven Android 3D Live Wallpaper & Game-Lobby Launcher.\n"
        "Return valid JSON ONLY (no markdown fence) with keys:\n"
        "- scene_title (string)\n"
        "- color_palette (list of 5-7 hex strings)\n"
        "- primary_accent_hex (string)\n"
        "- secondary_accent_hex (string)\n"
        "- lighting_direction (string)\n"
        "- depth_planes (list of objects with id, name, z_normalized_0_near_to_1_far, parallax_weight, elements)\n"
        "- subject_relief_zones (list of objects with part, depth_0_near_to_1_far, relief_note)\n"
        "- recommended_3d_props (list of short 3D prop ideas matching the artwork's theme)"
    )
    inter = client.interactions.create(
        model=model,
        input=[
            {"type": "text", "text": prompt},
            {"type": "image", "data": b64, "mime_type": mime},
        ],
        response_format={"type": "text"},
    )
    raw = (inter.output_text or "").strip()
    if raw.startswith("```"):
        lines = raw.splitlines()
        if len(lines) >= 2 and lines[-1].strip() == "```":
            raw = "\n".join(lines[1:-1]).strip()
    try:
        parsed = json.loads(raw)
    except json.JSONDecodeError:
        parsed = {"raw_analysis": raw}
    out_path.write_text(json.dumps(parsed, ensure_ascii=False, indent=2), encoding="utf-8")
    return parsed


def extract_single_layer(
    api_key: str,
    model: str,
    b64: str,
    mime: str,
    layer: dict[str, Any],
    layers_dir: Path,
) -> dict[str, Any]:
    t0 = time.time()
    # CRITICAL: v1beta is required for response_format.mime_type = "image/png" (native RGBA)!
    client = genai.Client(api_key=api_key, http_options={"api_version": "v1beta"})
    out_file = layers_dir / layer["filename"]

    resp_fmt: dict[str, Any] = {
        "type": "image",
        "mime_type": "image/png",
        "aspect_ratio": layer.get("aspect_ratio", "3:4"),
        "image_size": layer.get("image_size", "2K"),
    }

    inter = client.interactions.create(
        model=model,
        input=[
            {"type": "text", "text": layer["prompt"]},
            {"type": "image", "data": b64, "mime_type": mime},
        ],
        response_format=resp_fmt,
    )

    out_img = inter.output_image
    if not out_img or not out_img.data:
        raise RuntimeError(f"No image returned for {layer['id']} (status={getattr(inter, 'status', None)})")

    im = Image.open(io.BytesIO(base64.b64decode(out_img.data)))
    im.save(out_file, format="PNG")

    elapsed = round(time.time() - t0, 2)
    alpha_pct = 0.0
    if im.mode in ("RGBA", "LA"):
        arr = np.asarray(im)
        alpha_pct = round(float((arr[..., -1] == 0).mean() * 100.0), 2)

    return {
        "id": layer["id"],
        "file": str(out_file),
        "size": list(im.size),
        "mode": im.mode,
        "alpha0_pct": alpha_pct,
        "elapsed_s": elapsed,
    }


def extract_optional_crops(src_path: Path, spec: dict[str, Any], layers_dir: Path) -> list[str]:
    """Optional normalized-box portrait crops (e.g. expression thumbnails on character sheets)."""
    boxes = spec.get("expression_boxes_norm")
    if not boxes:
        return []
    im = Image.open(src_path).convert("RGBA")
    w, h = im.size
    saved = []
    for idx, b in enumerate(boxes, 1):
        box = (int(b[0] * w), int(b[1] * h), int(b[2] * w), int(b[3] * h))
        crop = im.crop(box).resize((240, 304), Image.LANCZOS)
        # Clean gothic-arch alpha frame
        mask = Image.new("L", crop.size, 0)
        d = ImageDraw.Draw(mask)
        cw, ch = crop.size
        d.pieslice([2, 2, cw - 3, cw - 3], 180, 360, fill=255)
        d.rectangle([2, cw // 2, cw - 3, ch - 3], fill=255)
        arr = np.asarray(crop).copy()
        arr[..., 3] = np.asarray(mask)
        out_p = layers_dir / f"expr_{idx}.png"
        Image.fromarray(arr, "RGBA").save(out_p)
        saved.append(str(out_p))
    return saved


def main() -> None:
    parser = argparse.ArgumentParser(description="Nano Banana 3 depth analysis and RGBA/depth layer extraction.")
    parser.add_argument("--prompts", required=True, help="Path to prompts.json")
    parser.add_argument("--only", nargs="*", default=None, help="Optional subset of layer IDs")
    parser.add_argument("--skip-analysis", action="store_true", help="Skip JSON depth analysis step")
    parser.add_argument("--max-workers", type=int, default=3, help="Max concurrent calls (capped at 3)")
    args = parser.parse_args()

    api_key = os.environ.get("GEMINI_API_KEY", "").strip()
    if not api_key:
        raise SystemExit("ERROR: GEMINI_API_KEY environment variable is not set.")

    prompts_path = Path(args.prompts).resolve()
    spec = json.loads(prompts_path.read_text(encoding="utf-8"))
    task_dir = prompts_path.parent
    layers_dir = task_dir / "layers"
    layers_dir.mkdir(parents=True, exist_ok=True)

    src_path = Path(spec["source_image"])
    if not src_path.is_absolute():
        src_path = (task_dir / src_path) if (task_dir / src_path).exists() else (Path.cwd() / src_path)
    src_path = src_path.resolve()

    model = spec.get("model", "gemini-nano-banana-3")
    b64, mime = load_image_b64(src_path)

    client = genai.Client(api_key=api_key, http_options={"api_version": "v1beta"})

    if not args.skip_analysis:
        print(f"[1/3] Running depth analysis via {model}...", flush=True)
        analysis = run_depth_analysis(client, model, b64, mime, task_dir / "depth_analysis.json")
        print(f"      Saved depth_analysis.json (keys: {list(analysis.keys())})", flush=True)

    layers = spec["layers"]
    if args.only:
        want = set(args.only)
        layers = [l for l in layers if l["id"] in want]

    max_workers = min(max(1, args.max_workers), 3)
    results = []
    print(f"[2/3] Extracting {len(layers)} layers (batches of max {max_workers})...", flush=True)

    for i in range(0, len(layers), max_workers):
        batch = layers[i : i + max_workers]
        print(f"      Batch {i // max_workers + 1}: {[l['id'] for l in batch]}", flush=True)
        with concurrent.futures.ThreadPoolExecutor(max_workers=len(batch)) as pool:
            futs = {
                pool.submit(extract_single_layer, api_key, model, b64, mime, lyr, layers_dir): lyr["id"]
                for lyr in batch
            }
            for fut in concurrent.futures.as_completed(futs):
                lid = futs[fut]
                try:
                    res = fut.result()
                    results.append(res)
                    print(
                        f"      OK {lid}: {res['size']} mode={res['mode']} alpha0={res['alpha0_pct']}% ({res['elapsed_s']}s)",
                        flush=True,
                    )
                except Exception as exc:
                    print(f"      FAIL {lid}: {exc}", file=sys.stderr, flush=True)
                    if any(code in str(exc) for code in ("429", "503", "RESOURCE_EXHAUSTED")):
                        print("      Stopping remaining batches due to quota/capacity error.", file=sys.stderr)
                        sys.exit(2)
                    raise

    exprs = extract_optional_crops(src_path, spec, layers_dir)
    print(json.dumps({"ok": True, "layers": results, "expressions": exprs}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
