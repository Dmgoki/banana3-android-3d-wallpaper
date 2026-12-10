# Nano Banana 3 Prompting & Depth Layering Guide

## 1. API Requirements (`gemini-nano-banana-3`)

- **Model**: `gemini-nano-banana-3`
- **API Version**: **MUST use `v1beta`** (`genai.Client(api_key=..., http_options={"api_version": "v1beta"})` or `https://generativelanguage.googleapis.com/v1beta/interactions`).
  - `v1` rejects `response_format.mime_type = "image/png"` (supports only `image/jpeg`). `v1beta` outputs genuine **4-channel native RGBA `.png`**.
- **Concurrency Cap**: Max **3 concurrent calls** per batch (respects quota & rate limits; stop immediately on HTTP `429` or `503`).
- **Security**: NEVER hardcode API keys into scripts, `prompts.json`, or Android source/APK files. Pass via `$env:GEMINI_API_KEY` (Windows) / `GEMINI_API_KEY` (Unix) at generation time only.

## 2. Standard 6-Asset Smartphone 3D Layer Set

For tall portrait Android displays (`9:16`–`9:21`) paired with an arbitrary artwork aspect ratio (e.g., `3:4` or `2:3`):

1. **`L1_bg.png`** (same aspect as source, `2K`, opaque): Clean background plate with character, foreground FX, text, portraits, and watermarks seamlessly removed and inpainted. Used for pixel-locked composite QA.
2. **`L1_bg_phone.png`** (`9:16`, `2K`, opaque): Extended tall smartphone background plate matching the exact graphic aesthetic, lighting, and texture with zero borders or text — gives generous overscan headroom for 3D gyro tilting on tall phones.
3. **`L3_hero.png`** (source aspect, `2K`, **native RGBA**): Isolated hero subject and held props only.
4. **`L4_sparkles.png`** (source aspect, `2K`, **native RGBA**): Isolated foreground floating VFX (sparkles, petals, embers, magic runes, petals, snow) only.
5. **`L5_depth_map.png`** (source aspect, `2K`, grayscale): Smooth continuous 3D surface heightfield of ONLY the hero silhouette (`#000000` outside silhouette; `#FFFFFF` nearest parts like outstretched hands/weapons/front bangs; mid-gray torso/face; darker gray rear limbs/bag).
6. **`L2_emblem.png`** (optional, source aspect, `2K`, **native RGBA**): Title logo / brush signature / typographic elements if the artwork has graphic design typography worth floating on an intermediate Z-plane.

## 3. Critical Prompt Invariants

- **Never mention green screen (`#00FF00`) or solid fallback colors** when extracting transparent RGBA layers! Always specify verbatim:
  > `Output a PNG with a 100% true transparent alpha background (no solid color fill, no white background, no black background, no checkerboard pattern).`
- **Always enforce pixel-lock**:
  > `Preserve exact original framing, pose, colors, lineart, lighting, and exact pixel coordinates—do not crop, zoom, pan, redraw, add borders, or shift any element.`
- **Depth map smoothness**: Explicitly forbid flat posterized bands, outlines, and text; name the nearest body parts/props (brightest white) vs farthest back parts (darker gray) based on visual inspection of the uploaded image.

## 4. Theming the Android App to Match Any Artwork

Inspect `depth_analysis.json` (`color_palette`, `primary_accent_hex`, `secondary_accent_hex`) and customize:
- `app/src/main/res/values/colors.xml`: update `astrae_violet`, `astrae_cyan`, `astrae_obsidian`.
- `app/src/main/res/values/strings.xml`: update `app_name`, `wallpaper_label`, `wallpaper_description`.
- `app/src/main/java/com/astrae/parallax3d/launcher/LauncherActivity.kt`: update `mioQuotes` (dialogue lines) and hide `expressionRail` / `dialogueBox` if the source artwork is a pure landscape or portrait without expression thumbnails.
- `app/src/main/java/com/astrae/parallax3d/gl/ParallaxSceneRenderer.kt`: adjust rim-light RGB vectors (`lightViolet` / `lightCyan`) and 3D prop colors to match the character's palette.
