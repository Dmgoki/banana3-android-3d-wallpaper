---
name: banana3-android-3d-wallpaper
description: >-
  End-to-end pipeline that turns a single flat illustration or photo into a
  gyroscope-reactive Android 3D Live Wallpaper and anime RPG Game-Lobby Home
  Launcher APK. Uses Gemini Nano Banana 3 (gemini-nano-banana-3 via v1beta) for
  depth analysis, 2K native RGBA layer decomposition, and 3D depth maps;
  Blender 5.x for silhouette-pruned 3D relief meshes and procedural 3D props
  (astrolabe rings, faceted star crystals, slash frames); and Kotlin + OpenGL
  ES 3.0 for a ready-to-install APK with live emulator verification. Use
  whenever the user asks to turn an image into a 3D gyro Android live
  wallpaper, 2.5D/3D parallax phone background app, or game-style Android
  launcher using Nano Banana 3 and/or Blender.
---

# Banana 3 → Blender 3D → Android Gyro Live Wallpaper & Game Launcher

Turn ONE flat image into a ready-to-install **Android OpenGL ES 3.0 3D Live Wallpaper + Anime RPG Game-Lobby Launcher APK** powered by hardware 6-axis gyroscope (`TYPE_GAME_ROTATION_VECTOR`), Blender-sculpted 3D character relief, dynamic rim lighting, and an in-app Nano Banana 3 custom-image studio.

*(Below, `<SKILL_DIR>` is the directory containing this `SKILL.md`.)*

## Prerequisites Check

Before starting, verify local tools:
- **Python 3.10+** with `google-genai >= 3.2.0`, `pillow`, `numpy`, `opencv-python-headless`
- **Gemini API key** with access to `models/gemini-nano-banana-3` (pass ONLY via environment variable `GEMINI_API_KEY`; NEVER hardcode into source files or APKs!)
- **Blender 4.2+ / 5.x** (e.g. `C:\Program Files\Blender Foundation\Blender 5.3\blender.exe`)
- **Android SDK** (`LOCALAPPDATA\Android\Sdk`) + **JDK 17/21** (e.g. `C:\Program Files\Android\Android Studio\jbr`)
- Optional: **FFmpeg** (for 60fps PC preview MP4) and an Android Emulator AVD (for live APK screenshot QA)

Consult [prompting-and-depth-guide.md](./references/prompting-and-depth-guide.md) and [android-gles3-gotchas.md](./references/android-gles3-gotchas.md) for critical API, Blender axis, and Windows/Android rules.

---

## Workflow

### Step 1 — Inspect Artwork & Author `prompts.md` + `prompts.json`
1. Create a task workspace `<work_dir>/tasks/<scene_slug>/` with subfolders `layers/`, `meshes/`, `qa/`, and copy the user's image to `original_raw.<ext>`.
2. Visually inspect the image (dimensions, aspect ratio, hero subject, foreground VFX, typography/emblems, optional expression thumbnails, color palette).
3. Save `prompts.md` and `prompts.json` inside `tasks/<scene_slug>/` defining:
   - `L1_bg.png` (source aspect, `2K`, opaque clean plate for QA)
   - `L1_bg_phone.png` (`9:16`, `2K`, opaque extended smartphone backdrop for zero-border gyro tilt)
   - `L3_hero.png` (source aspect, `2K`, **native 4-channel RGBA** hero cutout — NEVER mention green screen!)
   - `L4_sparkles.png` (source aspect, `2K`, **native RGBA** foreground sparkles/petals/VFX, if present)
   - `L5_depth_map.png` (source aspect, `2K`, smooth grayscale 3D heightfield of ONLY the hero silhouette on pure `#000000` background)
   - Optional `L2_emblem.png` (native RGBA logo/nameplate) and `expression_boxes_norm` (if the artwork has expression portraits).

### Step 2 — Run Nano Banana 3 Depth Analysis & Layer Extraction
Run [analyze_and_split.py](./scripts/analyze_and_split.py) (uses `v1beta` Interactions API for native RGBA PNGs, capped at 3 concurrent calls):

```powershell
$env:GEMINI_API_KEY = "<USER_API_KEY>"
python "<SKILL_DIR>/scripts/analyze_and_split.py" --prompts "tasks/<scene_slug>/prompts.json" --max-workers 3
```

Then run [verify_layers.py](./scripts/verify_layers.py) and **visually inspect** `tasks/<scene_slug>/qa/qa_layers_composite.png` (confirm `L3_hero` / `L4_sparkles` have true `RGBA` transparency, `L5_depth_map` is smooth and pixel-locked, and `L1_bg_phone` has zero borders):

```powershell
python "<SKILL_DIR>/scripts/verify_layers.py" --task-dir "tasks/<scene_slug>"
```

If `L2_emblem.png` was extracted, crop standalone `logo_astrae.png` / `nameplate_mio.png` sub-assets cleanly so narrow `9:20` screens never clip typography.

### Step 3 — Build 3D Relief Mesh & Procedural Game Props in Blender
Run [blender_build_scene.py](./scripts/blender_build_scene.py) in headless Blender (pass `--accent-hex` from `depth_analysis.json`):

```powershell
& "<BLENDER_EXE>" --background --python "<SKILL_DIR>/scripts/blender_build_scene.py" -- --task-dir "tasks/<scene_slug>" --accent-hex "#C47DFF"
```

Verify BOTH:
1. First vertices of `tasks/<scene_slug>/meshes/mio_relief.obj` have upright OpenGL axes (`|y| <= 1.0`, small positive `z` relief).
2. Visually inspect `tasks/<scene_slug>/qa/qa_blender_3d_preview.png` (all 3 angles upright, clean silhouette, zero tearing).

### Step 4 — Optional 60fps PC Gyro-Parallax Preview MP4
If FFmpeg is installed, render a 60fps preview video + 4-frame QA sheet:

```powershell
python "<SKILL_DIR>/scripts/render_preview_video.py" --task-dir "tasks/<scene_slug>"
```

### Step 5 — Instantiate & Theme the Android OpenGL ES 3.0 App
1. Copy `<SKILL_DIR>/templates/android-app` to `<work_dir>/android-app`.
2. Write `<work_dir>/android-app/local.properties` with the local Android SDK path (`sdk.dir=...`).
3. Optimize and bundle the generated textures and Blender OBJ meshes with [package_android_assets.py](./scripts/package_android_assets.py):
   ```powershell
   python "<SKILL_DIR>/scripts/package_android_assets.py" --task-dir "tasks/<scene_slug>" --android-dir "android-app"
   ```
4. Adapt theme colors (`res/values/colors.xml`), app/wallpaper names (`res/values/strings.xml`), rim-light RGBs (`ParallaxSceneRenderer.kt`), and lobby dialogue/expression UI (`LauncherActivity.kt`) to fit the new artwork.

### Step 6 — Compile APK, Verify Assets & Run Live Emulator QA
1. Compile the debug APK (note: `android.overridePathCheck=true` is already set in `gradle.properties` for non-ASCII Windows paths):
   ```powershell
   $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
   $env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
   Push-Location "android-app"; .\gradlew.bat assembleDebug; Pop-Location
   Copy-Item "android-app\app\build\outputs\apk\debug\app-debug.apk" "<SceneName>-3D.apk" -Force
   ```
2. Verify packaged assets inside the APK and confirm zero hardcoded API keys exist in the workspace.
3. If an Android Emulator AVD exists (`emulator -list-avds`), boot headless (`-no-window -no-audio -gpu auto`), `adb install -r`, launch `.launcher.LauncherActivity`, capture live screenshots via `adb shell screencap -p /sdcard/qa.png` + `adb pull` (never PS 5.1 `>` redirect!), visually inspect with `read_file`, check `logcat` for zero shader/runtime errors, and cleanly `adb emu kill`.
