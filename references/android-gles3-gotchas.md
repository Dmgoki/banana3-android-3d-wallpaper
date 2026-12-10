# Battle-Tested Windows / Blender / OpenGL ES 3.0 / Android Gotchas

Keep these hard-won fixes in mind so every build succeeds cleanly on the first pass:

1. **Blender 4.x / 5.x OBJ Axis Mapping (`wm.obj_export`)**
   - `bpy.ops.wm.obj_export` assumes Blender Z-up by default. When a Python script generates coordinates already in OpenGL Y-up / +Z-toward-viewer space, you MUST pass `forward_axis="Y", up_axis="Z"` (Blender's identity mapping). Passing `forward_axis="NEGATIVE_Z", up_axis="Y"` rotates the mesh 90° around X and lays the character flat!
   - Always spot-check the first few `v x y z` lines of `mio_relief.obj` (`|y|` ~ height up to `1.0`, `z` ~ small relief `0.0..0.26`).

2. **Blender Y-Up Preview Camera Roll**
   - In Blender, `direction.to_track_quat("-Z", "Y")` locks camera Y to world Z, causing tilted side cameras to roll 90°. Always construct an explicit Y-up `lookAt` matrix (`world_up = Vector((0, 1, 0))`).

3. **OpenGL ES UV Flip Between Blender & Android `BitmapFactory`**
   - Blender UV `(0, 0)` is bottom-left; Android `GLUtils.texImage2D` uploads row 0 as top (`v = 0`).
   - All textured vertex shaders in the template apply `vUv = vec2(aUv.x, 1.0 - aUv.y)` so Blender OBJs and quads render 100% upright with zero CPU bitmap flipping.

4. **Windows Non-ASCII Workspace Paths (e.g., Japanese folder names) + AGP**
   - Android Gradle Plugin aborts on Windows paths containing non-ASCII characters unless `android.overridePathCheck=true` is present in `gradle.properties`. The template already includes it.
   - Always generate `local.properties` pointing to the detected Android SDK (`sdk.dir=C\:\\Users\\...\\Android\\Sdk`) and set `JAVA_HOME` to Android Studio's JBR (`C:\Program Files\Android\Android Studio\jbr`) if `java` is not on PATH.

5. **Android Full-Screen Edge-to-Edge Without Intrusive System Popup**
   - Do NOT call `WindowInsetsControllerCompat.hide(Type.navigationBars())` on a Home Launcher / Lobby screen — Android 14/15 pops a white "Viewing full screen — Got it" modal over the top of the character.
   - Use pure transparent edge-to-edge (`WindowCompat.setDecorFitsSystemWindows(window, false)`) with `paddingBottom="34dp"` on the HUD container instead.

6. **Windows PowerShell 5.1 Binary Screenshot Capture (`adb`)**
   - Never use `adb exec-out screencap -p > out.png` in Windows PowerShell 5.1 (PS 5.1 `>` UTF-16 encodes piped stdout and corrupts PNG headers!).
   - Always capture via:
     ```powershell
     & $adb shell screencap -p /sdcard/qa.png
     & $adb pull /sdcard/qa.png "qa.png"
     & $adb shell rm -f /sdcard/qa.png
     ```
