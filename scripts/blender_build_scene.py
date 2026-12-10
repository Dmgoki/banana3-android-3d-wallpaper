#!/usr/bin/env python3
r"""
Universal Blender 5.x Headless 3D Relief & Game-Prop Builder for Android OpenGL ES 3.0.

Usage:
  blender --background --python blender_build_scene.py -- --task-dir <task_dir> [--hero L3_hero.png] [--depth L5_depth_map.png] [--bg L1_bg_phone.png] [--accent-hex "#C47DFF"]

Outputs into <task-dir>/meshes/:
  - mio_relief.obj         : Silhouette-pruned, edge-dilated 3D relief mesh (OpenGL Y-up, +Z forward)
  - astrolabe_outer.obj    : Ornate celestial outer ring with ticks & cardinal spikes
  - astrolabe_inner.obj    : Counter-rotating inner lunar-crescent arcane ring
  - star_crystal.obj       : Faceted 4-point 3D star jewel prism
  - slash_frame.obj        : Stylized beveled 3D diagonal framing shards
  - scene_manifest.json    : Vertex/triangle counts & metadata
And renders an upright 3-angle QA sheet to <task-dir>/qa/qa_blender_3d_preview.png.
"""

from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path

import bpy
import bmesh
from mathutils import Euler, Matrix, Vector
import numpy as np


def parse_args() -> argparse.Namespace:
    argv = sys.argv
    argv = argv[argv.index("--") + 1 :] if "--" in argv else []
    p = argparse.ArgumentParser()
    p.add_argument("--task-dir", required=True)
    p.add_argument("--hero", default=None, help="Hero RGBA filename in layers/ (auto-detected if omitted)")
    p.add_argument("--depth", default=None, help="Depth map filename in layers/ (auto-detected if omitted)")
    p.add_argument("--bg", default=None, help="Background plate filename in layers/ (auto-detected if omitted)")
    p.add_argument("--accent-hex", default="#C47DFF")
    p.add_argument("--grid-w", type=int, default=120)
    p.add_argument("--grid-h", type=int, default=160)
    p.add_argument("--relief-depth", type=float, default=0.26)
    return p.parse_args(argv)


def hex_to_rgb(h: str) -> tuple[float, float, float]:
    h = h.lstrip("#")
    if len(h) != 6:
        return (0.77, 0.49, 1.0)
    return tuple(int(h[i : i + 2], 16) / 255.0 for i in (0, 2, 4))


def find_layer_file(layers_dir: Path, explicit: str | None, patterns: tuple[str, ...]) -> Path | None:
    if explicit:
        p = layers_dir / explicit
        return p if p.exists() else None
    for pat in patterns:
        matches = sorted(layers_dir.glob(pat))
        if matches:
            return matches[0]
    return None


def clear_scene() -> None:
    bpy.ops.wm.read_factory_settings(use_empty=True)


def load_image_numpy(path: Path) -> np.ndarray:
    img = bpy.data.images.load(str(path), check_existing=True)
    w, h = img.size[0], img.size[1]
    return np.array(img.pixels[:], dtype=np.float32).reshape((h, w, 4))


def gaussian_blur_2d(arr: np.ndarray, radius: int) -> np.ndarray:
    if radius <= 0:
        return arr
    sigma = max(0.5, radius / 2.2)
    x = np.arange(-radius, radius + 1, dtype=np.float32)
    k = np.exp(-0.5 * (x / sigma) ** 2)
    k /= k.sum()
    pad_x = np.pad(arr, ((0, 0), (radius, radius)), mode="edge")
    tmp = np.zeros_like(arr)
    for i, w in enumerate(k):
        tmp += w * pad_x[:, i : i + arr.shape[1]]
    pad_y = np.pad(tmp, ((radius, radius), (0, 0)), mode="edge")
    out = np.zeros_like(arr)
    for i, w in enumerate(k):
        out += w * pad_y[i : i + arr.shape[0], :]
    return out


def dilate_depth_from_mask(depth: np.ndarray, mask: np.ndarray, iterations: int = 16) -> np.ndarray:
    cur = depth.copy()
    valid = mask.copy()
    for _ in range(iterations):
        acc = np.zeros_like(cur)
        cnt = np.zeros_like(cur)
        for dy, dx in ((-1, 0), (1, 0), (0, -1), (0, 1), (-1, -1), (-1, 1), (1, -1), (1, 1)):
            v_shift = np.roll(valid, shift=(dy, dx), axis=(0, 1))
            d_shift = np.roll(cur, shift=(dy, dx), axis=(0, 1))
            if dy > 0:
                v_shift[:dy, :] = False
            elif dy < 0:
                v_shift[dy:, :] = False
            if dx > 0:
                v_shift[:, :dx] = False
            elif dx < 0:
                v_shift[:, dx:] = False
            acc += np.where(v_shift, d_shift, 0.0)
            cnt += v_shift.astype(np.float32)
        newly = (~valid) & (cnt > 0)
        cur = np.where(newly, acc / np.maximum(cnt, 1.0), cur)
        valid = valid | newly
    return cur


def resample_bilinear(arr: np.ndarray, out_h: int, out_w: int) -> np.ndarray:
    in_h, in_w = arr.shape
    ys = np.linspace(0, in_h - 1, out_h, dtype=np.float32)
    xs = np.linspace(0, in_w - 1, out_w, dtype=np.float32)
    y0, x0 = np.floor(ys).astype(np.int32), np.floor(xs).astype(np.int32)
    y1, x1 = np.minimum(y0 + 1, in_h - 1), np.minimum(x0 + 1, in_w - 1)
    wy, wx = (ys - y0)[:, None], (xs - x0)[None, :]
    top = arr[y0[:, None], x0[None, :]] * (1.0 - wx) + arr[y0[:, None], x1[None, :]] * wx
    bot = arr[y1[:, None], x0[None, :]] * (1.0 - wx) + arr[y1[:, None], x1[None, :]] * wx
    return top * (1.0 - wy) + bot * wy


def build_hero_relief_mesh(
    hero_path: Path, depth_path: Path, grid_w: int, grid_h: int, relief_depth: float
) -> bpy.types.Object:
    hero_rgba = load_image_numpy(hero_path)
    depth_rgba = load_image_numpy(depth_path)
    ih, iw, _ = hero_rgba.shape
    aspect = iw / max(1, ih)

    alpha_hi = hero_rgba[..., 3]
    depth_hi = 0.299 * depth_rgba[..., 0] + 0.587 * depth_rgba[..., 1] + 0.114 * depth_rgba[..., 2]

    vh, vw = grid_h + 1, grid_w + 1
    alpha_g = resample_bilinear(alpha_hi, vh, vw)
    depth_g = resample_bilinear(depth_hi, vh, vw)

    fg_mask = (alpha_g > 0.12) & (depth_g > 0.04)
    if fg_mask.sum() < 50:
        fg_mask = alpha_g > 0.12

    fg_vals = depth_g[fg_mask]
    lo = float(np.percentile(fg_vals, 3)) if fg_vals.size > 0 else 0.0
    hi = float(np.percentile(fg_vals, 98)) if fg_vals.size > 0 else 1.0
    norm_depth = 0.15 + 0.85 * np.clip((depth_g - lo) / max(hi - lo, 0.05), 0.0, 1.0)

    extrap = dilate_depth_from_mask(norm_depth, fg_mask, iterations=14)
    smooth_depth = gaussian_blur_2d(extrap, radius=3)
    dist_alpha = gaussian_blur_2d((alpha_g > 0.08).astype(np.float32), radius=5)
    final_z = (smooth_depth * 0.88 + dist_alpha * 0.12) * relief_depth

    plane_h = 2.0
    plane_w = plane_h * aspect
    keep_alpha = gaussian_blur_2d((alpha_g > 0.015).astype(np.float32), radius=2) > 0.01

    bm = bmesh.new()
    uv_layer = bm.loops.layers.uv.new("UVMap")
    vert_map: dict[tuple[int, int], bmesh.types.BMVert] = {}

    def get_vert(iy: int, ix: int) -> bmesh.types.BMVert:
        v = vert_map.get((iy, ix))
        if v is None:
            u, vv = ix / grid_w, iy / grid_h
            v = bm.verts.new(((u - 0.5) * plane_w, (vv - 0.5) * plane_h, float(final_z[iy, ix])))
            vert_map[(iy, ix)] = v
        return v

    for iy in range(grid_h):
        for ix in range(grid_w):
            if not (keep_alpha[iy, ix] or keep_alpha[iy, ix + 1] or keep_alpha[iy + 1, ix] or keep_alpha[iy + 1, ix + 1]):
                continue
            face = bm.faces.new((get_vert(iy, ix), get_vert(iy, ix + 1), get_vert(iy + 1, ix + 1), get_vert(iy + 1, ix)))
            face.smooth = True
            uvs = [
                (ix / grid_w, iy / grid_h),
                ((ix + 1) / grid_w, iy / grid_h),
                ((ix + 1) / grid_w, (iy + 1) / grid_h),
                (ix / grid_w, (iy + 1) / grid_h),
            ]
            for loop, uv in zip(face.loops, uvs):
                loop[uv_layer].uv = uv

    bmesh.ops.triangulate(bm, faces=bm.faces)
    bm.normal_update()
    mesh = bpy.data.meshes.new("HeroReliefMesh")
    bm.to_mesh(mesh)
    bm.free()
    obj = bpy.data.objects.new("HeroRelief", mesh)
    bpy.context.collection.objects.link(obj)
    return obj


def build_astrolabe_outer() -> bpy.types.Object:
    bm = bmesh.new()

    def add_ring(radius: float, tube: float, segs: int = 80, ring_segs: int = 10, z_off: float = 0.0) -> None:
        grid = []
        for i in range(segs):
            th = 2.0 * math.pi * i / segs
            ct, st = math.cos(th), math.sin(th)
            ring = []
            for j in range(ring_segs):
                ph = 2.0 * math.pi * j / ring_segs
                r = radius + tube * math.cos(ph)
                ring.append(bm.verts.new((r * ct, r * st, z_off + tube * math.sin(ph) * 0.65)))
            grid.append(ring)
        for i in range(segs):
            ni = (i + 1) % segs
            for j in range(ring_segs):
                nj = (j + 1) % ring_segs
                bm.faces.new((grid[i][j], grid[ni][j], grid[ni][nj], grid[i][nj])).smooth = True

    add_ring(1.24, 0.022, 80, 10)
    add_ring(1.36, 0.008, 80, 8, 0.02)
    add_ring(1.13, 0.009, 72, 8, -0.015)

    for k in range(24):
        ang = 2.0 * math.pi * k / 24.0
        is_major, is_mid = (k % 6 == 0), (k % 3 == 0)
        r_in = 1.13
        r_out = 1.37 if is_major else (1.31 if is_mid else 1.27)
        half_w = 0.018 if is_major else (0.011 if is_mid else 0.006)
        thick = 0.018 if is_major else 0.010
        mat = Matrix.Rotation(ang, 4, "Z") @ Matrix.Translation(((r_in + r_out) * 0.5, 0.0, 0.0))
        for v in bmesh.ops.create_cube(bm, size=1.0)["verts"]:
            v.co.x *= (r_out - r_in)
            v.co.y *= (half_w * 2.0)
            v.co.z *= thick
            v.co = mat @ v.co

    for k in range(4):
        mat = Matrix.Rotation(k * math.pi * 0.5 + math.pi * 0.25, 4, "Z")
        vo, vi = bm.verts.new(mat @ Vector((1.56, 0, 0))), bm.verts.new(mat @ Vector((1.18, 0, 0)))
        vl, vr = bm.verts.new(mat @ Vector((1.34, 0.045, 0))), bm.verts.new(mat @ Vector((1.34, -0.045, 0)))
        vt, vb = bm.verts.new(mat @ Vector((1.34, 0, 0.028))), bm.verts.new(mat @ Vector((1.34, 0, -0.028)))
        for tri in ((vo, vl, vt), (vl, vi, vt), (vi, vr, vt), (vr, vo, vt), (vl, vo, vb), (vi, vl, vb), (vr, vi, vb), (vo, vr, vb)):
            bm.faces.new(tri)

    bmesh.ops.triangulate(bm, faces=bm.faces)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.normal_update()
    mesh = bpy.data.meshes.new("AstrolabeOuterMesh")
    bm.to_mesh(mesh)
    bm.free()
    obj = bpy.data.objects.new("AstrolabeOuter", mesh)
    bpy.context.collection.objects.link(obj)
    return obj


def build_astrolabe_inner() -> bpy.types.Object:
    bm = bmesh.new()
    segs, r_base, tube, ring_segs = 64, 0.88, 0.014, 8
    grid = []
    for i in range(segs):
        th = 2.0 * math.pi * i / segs
        ct, st = math.cos(th), math.sin(th)
        grid.append([bm.verts.new(((r_base + tube * math.cos(2 * math.pi * j / ring_segs)) * ct,
                                   (r_base + tube * math.cos(2 * math.pi * j / ring_segs)) * st,
                                   tube * math.sin(2 * math.pi * j / ring_segs) * 0.7)) for j in range(ring_segs)])
    for i in range(segs):
        ni = (i + 1) % segs
        for j in range(ring_segs):
            nj = (j + 1) % ring_segs
            bm.faces.new((grid[i][j], grid[ni][j], grid[ni][nj], grid[i][nj])).smooth = True

    arc_steps = 36
    arc_grid = []
    for i in range(arc_steps + 1):
        t = i / arc_steps
        ang = math.radians(55.0 + 170.0 * t)
        taper = math.sin(math.pi * t) ** 0.75
        w_rad, thick, r_mid = 0.008 + 0.095 * taper, 0.006 + 0.022 * taper, 0.94 + 0.03 * taper
        ct, st = math.cos(ang), math.sin(ang)
        arc_grid.append([
            bm.verts.new(((r_mid - w_rad * 0.5) * ct, (r_mid - w_rad * 0.5) * st, 0.0)),
            bm.verts.new((r_mid * ct, r_mid * st, thick)),
            bm.verts.new(((r_mid + w_rad * 0.5) * ct, (r_mid + w_rad * 0.5) * st, 0.0)),
            bm.verts.new((r_mid * ct, r_mid * st, -thick)),
        ])
    for i in range(arc_steps):
        for j in range(4):
            nj = (j + 1) % 4
            bm.faces.new((arc_grid[i][j], arc_grid[i + 1][j], arc_grid[i + 1][nj], arc_grid[i][nj])).smooth = True

    for offset_deg in (0.0, 45.0):
        for k in range(4):
            a0, a1 = math.radians(offset_deg + k * 90.0), math.radians(offset_deg + (k + 1) * 90.0)
            p0, p1 = Vector((r_base * math.cos(a0), r_base * math.sin(a0), 0)), Vector((r_base * math.cos(a1), r_base * math.sin(a1), 0))
            vec = p1 - p0
            mat = Matrix.Translation((p0 + p1) * 0.5) @ Matrix.Rotation(math.atan2(vec.y, vec.x), 4, "Z")
            for v in bmesh.ops.create_cube(bm, size=1.0)["verts"]:
                v.co.x *= vec.length
                v.co.y *= 0.009
                v.co.z *= 0.009
                v.co = mat @ v.co

    bmesh.ops.triangulate(bm, faces=bm.faces)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.normal_update()
    mesh = bpy.data.meshes.new("AstrolabeInnerMesh")
    bm.to_mesh(mesh)
    bm.free()
    obj = bpy.data.objects.new("AstrolabeInner", mesh)
    bpy.context.collection.objects.link(obj)
    return obj


def build_star_crystal() -> bpy.types.Object:
    bm = bmesh.new()
    front, back = bm.verts.new((0, 0, 0.24)), bm.verts.new((0, 0, -0.24))
    ring = [bm.verts.new(p) for p in (
        (0, 1, 0), (0.22, 0.22, 0), (0.76, 0, 0), (0.22, -0.22, 0),
        (0, -1, 0), (-0.22, -0.22, 0), (-0.76, 0, 0), (-0.22, 0.22, 0),
    )]
    for i in range(len(ring)):
        ni = (i + 1) % len(ring)
        bm.faces.new((front, ring[ni], ring[i])).smooth = False
        bm.faces.new((back, ring[i], ring[ni])).smooth = False
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.normal_update()
    mesh = bpy.data.meshes.new("StarCrystalMesh")
    bm.to_mesh(mesh)
    bm.free()
    obj = bpy.data.objects.new("StarCrystal", mesh)
    bpy.context.collection.objects.link(obj)
    return obj


def build_slash_frame() -> bpy.types.Object:
    bm = bmesh.new()
    rot = Matrix.Rotation(math.radians(52.0), 4, "Z")
    for perp, along, length, width, thick, z in (
        (0.02, 0.0, 3.6, 0.018, 0.028, 0.0),
        (-0.045, 0.25, 2.8, 0.008, 0.018, 0.04),
        (0.085, -0.30, 2.4, 0.007, 0.015, -0.03),
    ):
        mat = rot @ Matrix.Translation((along, perp, z))
        for v in bmesh.ops.create_cube(bm, size=1.0)["verts"]:
            v.co.x *= length; v.co.y *= width; v.co.z *= thick; v.co = mat @ v.co
    for ax, ay, az, alen, aw, ath in ((-0.62, 0.92, 0.12, 0.34, 0.025, 0.022), (0.60, -0.88, 0.10, 0.38, 0.028, 0.024)):
        mat = Matrix.Translation((ax, ay, az)) @ rot
        for v in bmesh.ops.create_cube(bm, size=1.0)["verts"]:
            v.co.x *= alen; v.co.y *= aw; v.co.z *= ath; v.co = mat @ v.co
    bmesh.ops.triangulate(bm, faces=bm.faces)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.normal_update()
    mesh = bpy.data.meshes.new("SlashFrameMesh")
    bm.to_mesh(mesh)
    bm.free()
    obj = bpy.data.objects.new("SlashFrame", mesh)
    bpy.context.collection.objects.link(obj)
    return obj


def export_obj_opengl_identity(obj: bpy.types.Object, filepath: Path) -> dict:
    """CRITICAL: Export with forward_axis='Y', up_axis='Z' (identity!) so Y-up/+Z coordinates stay verbatim for OpenGL ES."""
    bpy.ops.object.select_all(action="DESELECT")
    obj.select_set(True)
    bpy.context.view_layer.objects.active = obj
    bpy.ops.wm.obj_export(
        filepath=str(filepath),
        export_selected_objects=True,
        export_normals=True,
        export_uv=True,
        export_materials=False,
        export_triangulated_mesh=True,
        forward_axis="Y",
        up_axis="Z",
    )
    m = obj.data
    return {"file": filepath.name, "vertices": len(m.vertices), "triangles": len(m.polygons), "size_kb": round(filepath.stat().st_size / 1024.0, 1)}


def render_qa_preview(
    task_dir: Path, hero_path: Path, bg_path: Path, accent_rgb: tuple[float, float, float],
    hero_obj, outer_obj, inner_obj, star_obj, slash_obj,
) -> None:
    qa_dir = task_dir / "qa"
    qa_dir.mkdir(parents=True, exist_ok=True)
    scene = bpy.context.scene
    avail = [e.identifier for e in scene.render.bl_rna.properties["engine"].enum_items]
    for cand in ("BLENDER_EEVEE", "BLENDER_EEVEE_NEXT", "CYCLES"):
        if cand in avail:
            scene.render.engine = cand
            break
    if scene.render.engine == "CYCLES":
        scene.cycles.samples = 16
    scene.render.resolution_x, scene.render.resolution_y = 450, 800
    scene.render.image_settings.file_format = "PNG"

    world = bpy.data.worlds.new("PreviewWorld")
    scene.world = world
    world.use_nodes = True
    if (bg_n := world.node_tree.nodes.get("Background")):
        bg_n.inputs[0].default_value = (0.04, 0.04, 0.06, 1.0)

    bpy.ops.mesh.primitive_plane_add(size=1.0, location=(0.0, 0.0, -1.6))
    bg_plane = bpy.context.active_object
    bg_plane.scale = (3.4, 6.0, 1.0)
    bg_mat = bpy.data.materials.new("BgMat")
    bg_mat.use_nodes = True
    nt = bg_mat.node_tree
    nt.nodes.clear()
    out_n, em_n, tex_n = nt.nodes.new("ShaderNodeOutputMaterial"), nt.nodes.new("ShaderNodeEmission"), nt.nodes.new("ShaderNodeTexImage")
    tex_n.image = bpy.data.images.load(str(bg_path), check_existing=True)
    nt.links.new(tex_n.outputs["Color"], em_n.inputs["Color"])
    nt.links.new(em_n.outputs["Emission"], out_n.inputs["Surface"])
    bg_plane.data.materials.append(bg_mat)

    hero_mat = bpy.data.materials.new("HeroMat")
    hero_mat.use_nodes = True
    nt = hero_mat.node_tree
    nt.nodes.clear()
    out_n = nt.nodes.new("ShaderNodeOutputMaterial")
    mix_s, trans_s, add_s = nt.nodes.new("ShaderNodeMixShader"), nt.nodes.new("ShaderNodeBsdfTransparent"), nt.nodes.new("ShaderNodeAddShader")
    em_s, rim_em = nt.nodes.new("ShaderNodeEmission"), nt.nodes.new("ShaderNodeEmission")
    rim_em.inputs["Color"].default_value = (*accent_rgb, 1.0)
    lw, mul_n = nt.nodes.new("ShaderNodeLayerWeight"), nt.nodes.new("ShaderNodeMath")
    lw.inputs["Blend"].default_value = 0.08
    mul_n.operation = "MULTIPLY"
    mul_n.inputs[1].default_value = 0.55
    tex_m = nt.nodes.new("ShaderNodeTexImage")
    tex_m.image = bpy.data.images.load(str(hero_path), check_existing=True)
    nt.links.new(tex_m.outputs["Color"], em_s.inputs["Color"])
    nt.links.new(lw.outputs["Facing"], mul_n.inputs[0])
    nt.links.new(mul_n.outputs["Value"], rim_em.inputs["Strength"])
    nt.links.new(em_s.outputs["Emission"], add_s.inputs[0])
    nt.links.new(rim_em.outputs["Emission"], add_s.inputs[1])
    nt.links.new(tex_m.outputs["Alpha"], mix_s.inputs["Fac"])
    nt.links.new(trans_s.outputs["BSDF"], mix_s.inputs[1])
    nt.links.new(add_s.outputs["Shader"], mix_s.inputs[2])
    nt.links.new(mix_s.outputs["Shader"], out_n.inputs["Surface"])
    hero_obj.data.materials.append(hero_mat)

    astro_mat = bpy.data.materials.new("AstroMat")
    astro_mat.use_nodes = True
    if (bsdf := astro_mat.node_tree.nodes.get("Principled BSDF")):
        bsdf.inputs["Base Color"].default_value = (accent_rgb[0] * 0.25, accent_rgb[1] * 0.25, accent_rgb[2] * 0.35, 1.0)
        bsdf.inputs["Metallic"].default_value = 0.85
        bsdf.inputs["Roughness"].default_value = 0.22
        if "Emission Color" in bsdf.inputs:
            bsdf.inputs["Emission Color"].default_value = (*accent_rgb, 1.0)
            bsdf.inputs["Emission Strength"].default_value = 1.4

    outer_obj.location, outer_obj.scale = (0.04, 0.12, -0.68), (0.76, 0.76, 0.76)
    outer_obj.rotation_euler = Euler((math.radians(14), math.radians(-12), math.radians(18)), "XYZ")
    outer_obj.data.materials.append(astro_mat)
    inner_obj.location, inner_obj.scale = (0.04, 0.12, -0.48), (0.72, 0.72, 0.72)
    inner_obj.rotation_euler = Euler((math.radians(-10), math.radians(15), math.radians(-24)), "XYZ")
    inner_obj.data.materials.append(astro_mat)
    slash_obj.location = (0.0, 0.0, -0.42)
    slash_obj.data.materials.append(astro_mat)

    star_mat = bpy.data.materials.new("StarMat")
    star_mat.use_nodes = True
    if (sb := star_mat.node_tree.nodes.get("Principled BSDF")):
        sb.inputs["Base Color"].default_value = (1.0, 0.9, 1.0, 1.0)
        if "Emission Color" in sb.inputs:
            sb.inputs["Emission Color"].default_value = (*accent_rgb, 1.0)
            sb.inputs["Emission Strength"].default_value = 2.6
    star_obj.data.materials.append(star_mat)
    pts = [(-0.56, 0.52, 0.42, 0.09), (-0.48, -0.08, 0.52, 0.12), (0.48, -0.46, 0.54, 0.11), (0.56, 0.62, -0.25, 0.09)]
    star_obj.location, star_obj.scale = pts[0][:3], (pts[0][3],) * 3
    for i, (sx, sy, sz, ss) in enumerate(pts[1:], 1):
        d = star_obj.copy(); d.location = (sx, sy, sz); d.scale = (ss,) * 3
        d.rotation_euler = Euler((0.2 * i, 0.4 * i, 0.15 * i), "XYZ")
        bpy.context.collection.objects.link(d)

    cam_data = bpy.data.cameras.new("PreviewCam")
    cam_data.lens = 42.0
    cam_obj = bpy.data.objects.new("PreviewCam", cam_data)
    bpy.context.collection.objects.link(cam_obj)
    scene.camera = cam_obj

    target, world_up = Vector((0.0, 0.0, 0.05)), Vector((0.0, 1.0, 0.0))
    rendered = []
    for name, pos in (("left_tilt", Vector((-0.62, 0.14, 3.35))), ("center", Vector((0.0, 0.0, 3.45))), ("right_tilt", Vector((0.62, -0.14, 3.35)))):
        z_cam = (pos - target).normalized()
        x_cam = world_up.cross(z_cam).normalized()
        y_cam = z_cam.cross(x_cam).normalized()
        cam_obj.matrix_world = Matrix((
            (x_cam.x, y_cam.x, z_cam.x, pos.x),
            (x_cam.y, y_cam.y, z_cam.y, pos.y),
            (x_cam.z, y_cam.z, z_cam.z, pos.z),
            (0.0, 0.0, 0.0, 1.0),
        ))
        out_p = qa_dir / f"blender_{name}.png"
        scene.render.filepath = str(out_p)
        bpy.ops.render.render(write_still=True)
        rendered.append(out_p)

    imgs = [load_image_numpy(p) for p in rendered]
    h, w, _ = imgs[0].shape
    pad = 16
    sheet = np.zeros((pad * 2 + h, pad + 3 * (w + pad), 4), dtype=np.float32)
    sheet[..., :3], sheet[..., 3] = (0.05, 0.055, 0.08), 1.0
    for i, im in enumerate(imgs):
        sheet[pad : pad + h, pad + i * (w + pad) : pad + i * (w + pad) + w, :] = im
    out_img = bpy.data.images.new("QA_Sheet", width=sheet.shape[1], height=sheet.shape[0], alpha=False)
    out_img.pixels = sheet.ravel().tolist()
    out_img.filepath_raw = str(qa_dir / "qa_blender_3d_preview.png")
    out_img.file_format = "PNG"
    out_img.save()


def main() -> None:
    args = parse_args()
    task_dir = Path(args.task_dir).resolve()
    layers_dir = task_dir / "layers"
    meshes_dir = task_dir / "meshes"
    meshes_dir.mkdir(parents=True, exist_ok=True)
    clear_scene()

    hero_path = find_layer_file(layers_dir, args.hero, ("L3_hero*.png", "*hero*.png"))
    depth_path = find_layer_file(layers_dir, args.depth, ("L5_depth*.png", "*depth*.png"))
    bg_path = find_layer_file(layers_dir, args.bg, ("L1_bg_phone*.png", "L1_bg*.png", "*bg*.png"))
    if not hero_path or not depth_path or not bg_path:
        raise SystemExit(f"Missing required layers in {layers_dir} (hero={hero_path}, depth={depth_path}, bg={bg_path})")

    hero_obj = build_hero_relief_mesh(hero_path, depth_path, args.grid_w, args.grid_h, args.relief_depth)
    outer_obj = build_astrolabe_outer()
    inner_obj = build_astrolabe_inner()
    star_obj = build_star_crystal()
    slash_obj = build_slash_frame()

    manifest = {
        "blender_version": bpy.app.version_string,
        "relief_depth": args.relief_depth,
        "meshes": [
            export_obj_opengl_identity(hero_obj, meshes_dir / "mio_relief.obj"),
            export_obj_opengl_identity(outer_obj, meshes_dir / "astrolabe_outer.obj"),
            export_obj_opengl_identity(inner_obj, meshes_dir / "astrolabe_inner.obj"),
            export_obj_opengl_identity(star_obj, meshes_dir / "star_crystal.obj"),
            export_obj_opengl_identity(slash_obj, meshes_dir / "slash_frame.obj"),
        ],
    }
    (meshes_dir / "scene_manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    render_qa_preview(task_dir, hero_path, bg_path, hex_to_rgb(args.accent_hex), hero_obj, outer_obj, inner_obj, star_obj, slash_obj)
    print(json.dumps({"ok": True, "manifest": manifest}, indent=2), flush=True)


if __name__ == "__main__":
    main()
