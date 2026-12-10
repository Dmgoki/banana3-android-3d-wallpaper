#!/usr/bin/env python3
"""Verify extracted RGBA layers from prompts.json and generate a visual composite QA contact sheet."""

from __future__ import annotations

import argparse
import json
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw


def make_checkerboard(w: int, h: int, cell: int = 14) -> Image.Image:
    y, x = np.indices((h, w))
    b = ((x // cell) + (y // cell)) % 2
    dark = np.array([22, 24, 34], dtype=np.uint8)
    light = np.array([40, 44, 62], dtype=np.uint8)
    return Image.fromarray(np.where(b[..., None] == 0, dark, light), mode="RGB").convert("RGBA")


def main() -> None:
    parser = argparse.ArgumentParser(description="Verify extracted layers and build QA composite sheet.")
    parser.add_argument("--task-dir", required=True)
    args = parser.parse_args()

    task_dir = Path(args.task_dir).resolve()
    layers_dir = task_dir / "layers"
    qa_dir = task_dir / "qa"
    qa_dir.mkdir(parents=True, exist_ok=True)

    spec = json.loads((task_dir / "prompts.json").read_text(encoding="utf-8"))
    src_path = Path(spec["source_image"])
    if not src_path.is_absolute():
        src_path = (task_dir / src_path) if (task_dir / src_path).exists() else (Path.cwd() / src_path)

    tiles: list[tuple[str, Image.Image, bool]] = []
    if src_path.exists():
        tiles.append(("Original", Image.open(src_path).convert("RGBA"), False))

    report = []
    comp_items: list[tuple[float, Image.Image]] = []
    base_size = None
    src_ar = spec.get("source_aspect_ratio", "3:4")

    for lyr in spec["layers"]:
        fname = lyr["filename"]
        p = layers_dir / fname
        if not p.exists():
            continue
        im = Image.open(p)
        arr = np.asarray(im)
        expect_alpha = bool(lyr.get("transparent", False))
        has_alpha = im.mode in ("RGBA", "LA")
        alpha0_pct = float((arr[..., -1] == 0).mean() * 100.0) if has_alpha else 0.0
        warn = None
        if expect_alpha and (not has_alpha or alpha0_pct < 3.0):
            warn = f"Expected true RGBA transparency, got mode={im.mode} alpha0={alpha0_pct:.1f}%"
        report.append({
            "id": lyr["id"],
            "file": fname,
            "size": list(im.size),
            "mode": im.mode,
            "alpha0_pct": round(alpha0_pct, 2),
            "warning": warn,
        })
        rgba = im.convert("RGBA")
        tiles.append((f"{lyr['id']} ({im.mode})", rgba, expect_alpha))
        role = lyr.get("role", "")
        if "depth" not in role and lyr.get("aspect_ratio", src_ar) == src_ar:
            if base_size is None:
                base_size = rgba.size
            comp_items.append((float(lyr.get("z", 1000)), rgba.resize(base_size, Image.LANCZOS)))

    if comp_items:
        # Sort back-to-front (largest Z first)
        comp_items.sort(key=lambda t: -t[0])
        comp = comp_items[0][1].copy()
        for _, layer_im in comp_items[1:]:
            comp = Image.alpha_composite(comp, layer_im)
        comp.convert("RGB").save(qa_dir / "recomposited.png")
        tiles.append(("Re-Composited", comp, False))

    ch, cw, pad, hdr, cols = 480, 360, 18, 36, 4
    rows = max(1, (len(tiles) + cols - 1) // cols)
    sheet = Image.new("RGB", (pad + cols * (cw + pad), pad + rows * (ch + hdr + pad)), (14, 15, 22))
    draw = ImageDraw.Draw(sheet)
    chk = make_checkerboard(cw, ch, cell=12)

    for idx, (label, im, show_chk) in enumerate(tiles):
        r, c = divmod(idx, cols)
        x = pad + c * (cw + pad)
        y = pad + r * (ch + hdr + pad) + hdr
        scale = min(cw / im.width, ch / im.height)
        nw, nh = max(1, int(im.width * scale)), max(1, int(im.height * scale))
        thumb = im.resize((nw, nh), Image.LANCZOS)
        canvas = chk.copy() if show_chk else Image.new("RGBA", (cw, ch), (20, 22, 30, 255))
        canvas.alpha_composite(thumb, ((cw - nw) // 2, (ch - nh) // 2))
        sheet.paste(canvas.convert("RGB"), (x, y))
        is_comp = label == "Re-Composited"
        draw.rectangle([x - 2, y - 2, x + cw + 1, y + ch + 1], outline=(198, 132, 255) if is_comp else (70, 78, 108), width=2)
        draw.text((x + 4, y - hdr + 10), label, fill=(238, 240, 255))

    sheet_path = qa_dir / "qa_layers_composite.png"
    sheet.save(sheet_path)
    print(json.dumps({"ok": all(r["warning"] is None for r in report), "layers": report, "qa_sheet": str(sheet_path)}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
