# banana3-android-3d-wallpaper

**English** | [日本語](README_ja.md)

> **Turn ONE flat illustration or photo into a hardware-gyroscope Android 3D Live Wallpaper & Anime RPG Game-Lobby Home Launcher APK using Gemini Nano Banana 3, Blender 5.x, and OpenGL ES 3.0.**

![3D Gyro Wallpaper & Launcher Pipeline Showcase](assets/showcase_promo.png)

![Nano Banana 3 2K Native RGBA Layer Decomposition & Depth Map](assets/showcase_layers.png)

Inspired by [maobao-ai/banana3-25d-parallax](https://github.com/maobao-ai/banana3-25d-parallax), this Agent Skill goes beyond flat video parallax to generate genuine **real-time interactive 3D Android apps**:

```mermaid
flowchart LR
    A["Single Flat Image"] --> B["Nano Banana 3 (v1beta)\nDepth Analysis + 2K Native RGBA\n+ Grayscale Depth Map"]
    B --> C["Blender 5.x (Headless)\nSilhouette-Pruned 3D Relief OBJ\n+ Procedural 3D Props"]
    C --> D["Kotlin + OpenGL ES 3.0\n6-Axis Gyro Spring Camera\n+ Rim Light + GPU Particles"]
    D --> E["Android APK\nLive Wallpaper + Home Launcher\n+ In-App NB3 Studio"]
```

---

## Features

* **Nano Banana 3 (`gemini-nano-banana-3`) Multi-Layer Native RGBA & Depth Extraction**:
  * Automatically analyzes depth planes, lighting direction, and color palette (`depth_analysis.json`).
  * Uses the `v1beta` Interactions API in rate-limit-safe batches (max 3 concurrent calls) to output true **4-channel 2K RGBA PNGs** (zero green-screen keying!) and a smooth continuous **3D heightfield depth map** — while cleanly stripping baked-in UI, borders, or watermarks.
* **Blender 5.x Headless 3D Relief & Procedural Prop Pipeline**:
  * Builds an **edge-dilated, silhouette-pruned 3D relief mesh** (`mio_relief.obj`) with smooth vertex normals so the hero subject genuinely protrudes in 3D space and catches angle-reactive Fresnel rim lighting as you tilt your phone.
  * Generates lightweight procedural 3D props (rotating celestial astrolabe rings, faceted 3D star crystals, diagonal slash frames — easily swapped for curved 3D sakura petals, lens-flare halos, etc.) exported with OpenGL Y-up identity axes (`forward_axis="Y"`, `up_axis="Z"`).
  * Renders an upright 3-angle Blender QA contact sheet (`left_tilt / center / right_tilt`) for instant visual inspection.
* **Ready-to-Install Android OpenGL ES 3.0 APK (Live Wallpaper + Game-Lobby Launcher)**:
  * **Android Live Wallpaper (`WallpaperService`)**: Driven by `Sensor.TYPE_GAME_ROTATION_VECTOR` (drift-free 6-axis gyro + accelerometer fusion) with ergonomic auto-recentering, critically-damped spring camera physics, launcher swipe parallax (`onOffsetsChanged`), touch magic bursts, and automatic GPU/sensor pause when screen is off.
  * **Anime RPG Game-Lobby Companion & Optional Home Launcher (`CATEGORY_HOME`)**: Live digital clock, battery gauge, real-time gyro telemetry, interactive character dialogue with typewriter animation, skewed command dock, full searchable App Drawer, 1-tap `Set as Live Wallpaper` & `Set as Home Launcher`, Clean 3D View toggle, and live Depth/Gyro/Relief tuning sliders.
  * **In-App Nano Banana 3 Studio**: Pick any image from Android gallery and convert it to a live 3D relief wallpaper directly on-device (API key stored privately on device only, never hardcoded).
* **60fps PC Parallax Preview**: Optional OpenCV + FFmpeg renderer for quick desktop review.

---

## Requirements

1. **Agent Environment**: [Google Antigravity](https://antigravity.google/) (or any compatible Agent Skills runner)
2. **Gemini API Key** with access to `models/gemini-nano-banana-3` (set via `GEMINI_API_KEY` env var at runtime)
3. **Python 3.10+** (`pip install -r requirements.txt`)
4. **Blender 4.2+ / 5.x** (headless CLI)
5. **Android SDK** (API 35) & **JDK 17 / 21** (e.g. bundled with Android Studio)
6. *(Optional)* **FFmpeg** (for 60fps MP4 preview) and an Android Emulator AVD (for automated live screenshot QA)

---

## Installation

### Global Install in Antigravity (Recommended)

**Windows (PowerShell):**
```powershell
git clone https://github.com/Dmgoki/banana3-android-3d-wallpaper.git "$env:USERPROFILE\.gemini\config\skills\banana3-android-3d-wallpaper"
pip install -r "$env:USERPROFILE\.gemini\config\skills\banana3-android-3d-wallpaper\requirements.txt"
```

**macOS / Linux:**
```bash
git clone https://github.com/Dmgoki/banana3-android-3d-wallpaper.git ~/.gemini/config/skills/banana3-android-3d-wallpaper
pip install -r ~/.gemini/config/skills/banana3-android-3d-wallpaper/requirements.txt
```

### Workspace-Local Install
```bash
git clone https://github.com/Dmgoki/banana3-android-3d-wallpaper.git .agents/skills/banana3-android-3d-wallpaper
```

---

## Usage

Drop any illustration or photo into Antigravity and prompt:

```text
Use banana3-android-3d-wallpaper to turn this image into a gyro-reactive 3D Android live wallpaper and game-style launcher APK.
```

---

## Repository Structure

```text
banana3-android-3d-wallpaper/
├── SKILL.md                               # Main Agent Skill runbook
├── README.md / README_ja.md               # English & Japanese docs
├── requirements.txt                       # Python dependencies
├── references/
│   ├── prompting-and-depth-guide.md       # Nano Banana 3 v1beta RGBA & depth prompting rules
│   └── android-gles3-gotchas.md           # Battle-tested Blender / OpenGL ES / Windows / Android fixes
├── scripts/
│   ├── analyze_and_split.py               # Nano Banana 3 depth analysis + batched max-3 RGBA extractor
│   ├── verify_layers.py                   # Alpha channel verifier & composite QA contact sheet
│   ├── blender_build_scene.py             # Blender 5.x headless 3D relief + procedural props + QA render
│   ├── render_preview_video.py            # 60fps 2.5D gyro-sim preview MP4 renderer
│   └── package_android_assets.py          # Mobile texture optimizer & asset bundler
└── templates/
    └── android-app/                       # Clean Kotlin + OpenGL ES 3.0 Wallpaper & Launcher project template
```

---

## License

[MIT](LICENSE)
