package com.astrae.parallax3d.gl

import android.content.Context
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import com.astrae.parallax3d.sensor.GyroSensorController
import com.astrae.parallax3d.settings.ParallaxSettings
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan
import kotlin.random.Random

/**
 * Real-time 60-120fps OpenGL ES 3.0 3D Parallax & Relief Engine.
 * Shared seamlessly by both AstraeWallpaperService (Android Live Wallpaper)
 * and LauncherActivity (Game-Lobby Home Launcher).
 */
class ParallaxSceneRenderer(
    private val context: Context,
    val gyro: GyroSensorController,
    private val settings: ParallaxSettings
) : GLSurfaceView.Renderer {

    private var viewportW = 1080
    private var viewportH = 2400
    private var aspect = 0.45f

    private val projM = FloatArray(16)
    private val viewM = FloatArray(16)
    private val vpM = FloatArray(16)
    private val modelM = FloatArray(16)
    private val mvpM = FloatArray(16)

    // Shader programs
    private var bgProg = 0
    private var heroProg = 0
    private var propProg = 0
    private var spriteProg = 0
    private var particleProg = 0

    // Meshes (loaded from Blender 5.3 OBJs or procedural quads)
    private var bgQuad: ObjMesh? = null
    private var unitQuad: ObjMesh? = null
    private var heroMesh: ObjMesh? = null
    private var astrolabeOuter: ObjMesh? = null
    private var astrolabeInner: ObjMesh? = null
    private var starCrystal: ObjMesh? = null
    private var slashFrame: ObjMesh? = null

    // Textures
    private var texBg = 0
    private var texHero = 0
    private var texSparkles = 0
    private var texLogo = 0
    private var texNameplate = 0

    private var loadedSceneId = ""
    private var loadedSceneVersion = -1L

    // Timing & interactive VFX state
    private var lastFrameMs = 0L
    private var elapsedSec = 0f
    @Volatile private var pulseAge = 10f
    private val pendingBursts = ConcurrentLinkedQueue<Pair<Float, Float>>()

    // 3D Star Crystal placements (x, y, z, scale, rotSpeed, bobPhase, isCyan)
    private data class CrystalInstance(
        val x: Float, val y: Float, val z: Float,
        val scale: Float, val spin: Float, val phase: Float, val cyan: Boolean
    )
    private val crystals = listOf(
        CrystalInstance(-0.54f, 0.56f, 0.44f, 0.085f, 0.9f, 0.3f, false),
        CrystalInstance(-0.46f, -0.06f, 0.54f, 0.115f, -0.7f, 1.4f, false),
        CrystalInstance(-0.62f, -0.24f, 0.46f, 0.068f, 1.2f, 2.5f, true),
        CrystalInstance(0.46f, -0.44f, 0.56f, 0.105f, -0.85f, 3.8f, false),
        CrystalInstance(0.56f, 0.58f, -0.28f, 0.090f, 0.65f, 4.9f, true),
        CrystalInstance(-0.22f, 0.86f, 0.38f, 0.062f, -1.1f, 0.9f, true),
        CrystalInstance(0.32f, 0.92f, -0.42f, 0.078f, 0.8f, 2.1f, false),
        CrystalInstance(-0.42f, -0.78f, 0.34f, 0.074f, -0.95f, 5.2f, false),
        CrystalInstance(0.58f, 0.08f, -0.48f, 0.066f, 1.05f, 3.1f, true),
        CrystalInstance(0.14f, -0.86f, 0.48f, 0.056f, 1.3f, 1.7f, false)
    )

    // GPU Particle system: 64 ambient stardust + 64 burst sparks
    private class Particle(
        var x: Float, var y: Float, var z: Float,
        var vx: Float, var vy: Float, var vz: Float,
        var size: Float, var life: Float, var maxLife: Float,
        var hue: Float, val ambient: Boolean
    )
    private val particles = ArrayList<Particle>(140)
    private val particleFloats = FloatArray(140 * 6) // x, y, z, size, alpha, hue
    private val particleBuf: FloatBuffer = ByteBuffer.allocateDirect(particleFloats.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var particleVbo = 0

    // Optional live telemetry callback for Game HUD
    @Volatile var onTelemetryUpdate: ((tiltX: Float, tiltY: Float, fps: Int) -> Unit)? = null
    private var fpsCount = 0
    private var fpsLastMs = 0L
    private var currentFps = 60

    fun triggerMagicBurst(normX: Float, normY: Float) {
        pendingBursts.add(normX to normY)
        pulseAge = 0f
    }

    fun triggerExpressionPulse() {
        pulseAge = 0f
        pendingBursts.add(0.52f to 0.44f)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.055f, 0.058f, 0.085f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        bgProg = GlUtils.createProgram(BG_VS, BG_FS)
        heroProg = GlUtils.createProgram(HERO_VS, HERO_FS)
        propProg = GlUtils.createProgram(PROP_VS, PROP_FS)
        spriteProg = GlUtils.createProgram(SPRITE_VS, SPRITE_FS)
        particleProg = GlUtils.createProgram(PARTICLE_VS, PARTICLE_FS)

        // Overscanned 9:16 backdrop quad (covers extreme gyro tilts on any phone aspect ratio)
        bgQuad = ObjMesh.createQuad(4.45f, 7.90f)
        unitQuad = ObjMesh.createQuad(1.0f, 1.0f)

        // Load Blender 5.3 procedural 3D game-lobby props (reused across default & custom scenes!)
        val base = "scenes/kurosagi_mio"
        astrolabeOuter = ObjMesh.loadFromAsset(context, "$base/astrolabe_outer.obj")
        astrolabeInner = ObjMesh.loadFromAsset(context, "$base/astrolabe_inner.obj")
        starCrystal = ObjMesh.loadFromAsset(context, "$base/star_crystal.obj")
        slashFrame = ObjMesh.loadFromAsset(context, "$base/slash_frame.obj")

        initParticles()
        loadActiveScene(force = true)
        lastFrameMs = SystemClock.uptimeMillis()
        fpsLastMs = lastFrameMs
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportW = max(1, width)
        viewportH = max(1, height)
        aspect = viewportW.toFloat() / viewportH.toFloat()
        GLES30.glViewport(0, 0, viewportW, viewportH)
        Matrix.perspectiveM(projM, 0, 44f, aspect, 0.1f, 30f)
    }

    private fun deleteTex(id: Int): Int {
        if (id != 0) GLES30.glDeleteTextures(1, intArrayOf(id), 0)
        return 0
    }

    private fun loadActiveScene(force: Boolean = false) {
        val targetId = settings.activeSceneId
        val targetVer = settings.sceneVersion
        if (!force && targetId == loadedSceneId && targetVer == loadedSceneVersion) return

        texBg = deleteTex(texBg)
        texHero = deleteTex(texHero)
        texSparkles = deleteTex(texSparkles)
        texLogo = deleteTex(texLogo)
        texNameplate = deleteTex(texNameplate)
        heroMesh?.release()
        heroMesh = null

        val customDir = File(context.filesDir, "custom_scenes/$targetId")
        if (targetId != ParallaxSettings.DEFAULT_SCENE_ID && customDir.exists() && File(customDir, "L3_hero.png").exists()) {
            val bgFile = File(customDir, "L1_bg.jpg").takeIf { it.exists() } ?: File(customDir, "L1_bg.png")
            val heroFile = File(customDir, "L3_hero.png")
            val sparkFile = File(customDir, "L4_sparkles.png")
            val depthFile = File(customDir, "L5_depth.png")

            texBg = GlUtils.loadTextureFromFile(bgFile)
            texHero = GlUtils.loadTextureFromFile(heroFile)
            texSparkles = if (sparkFile.exists()) GlUtils.loadTextureFromFile(sparkFile) else 0

            val opts = BitmapFactory.Options().apply { inScaled = false }
            val heroBmp = BitmapFactory.decodeFile(heroFile.absolutePath, opts)
            val depthBmp = if (depthFile.exists()) BitmapFactory.decodeFile(depthFile.absolutePath, opts) else null
            heroMesh = if (heroBmp != null) {
                ObjMesh.buildReliefFromBitmaps(heroBmp, depthBmp, gridW = 68, gridH = 90, reliefDepth = 0.25f)
            } else {
                ObjMesh.createQuad(1.5f, 2.0f)
            }
            heroBmp?.recycle()
            depthBmp?.recycle()
        } else {
            val base = "scenes/kurosagi_mio"
            texBg = GlUtils.loadTextureFromAsset(context, "$base/L1_bg_phone.jpg")
            texHero = GlUtils.loadTextureFromAsset(context, "$base/L3_hero_mio.png")
            texSparkles = GlUtils.loadTextureFromAsset(context, "$base/L4_sparkles.png")
            texLogo = GlUtils.loadTextureFromAsset(context, "$base/logo_astrae.png")
            texNameplate = GlUtils.loadTextureFromAsset(context, "$base/nameplate_mio.png")
            heroMesh = ObjMesh.loadFromAsset(context, "$base/mio_relief.obj")
        }

        loadedSceneId = targetId
        loadedSceneVersion = targetVer
    }

    private fun initParticles() {
        particles.clear()
        val rng = Random(2026)
        repeat(64) {
            particles.add(
                Particle(
                    x = rng.nextFloat() * 2.6f - 1.3f,
                    y = rng.nextFloat() * 3.8f - 1.9f,
                    z = rng.nextFloat() * 1.9f - 1.0f,
                    vx = (rng.nextFloat() - 0.5f) * 0.06f,
                    vy = 0.08f + rng.nextFloat() * 0.14f,
                    vz = 0f,
                    size = 10f + rng.nextFloat() * 20f,
                    life = rng.nextFloat() * 6f,
                    maxLife = 6f,
                    hue = if (rng.nextFloat() > 0.3f) 0f else 1f, // 0=violet, 1=cyan
                    ambient = true
                )
            )
        }
        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        particleVbo = ids[0]
    }

    private fun spawnBurstAt(nx: Float, ny: Float) {
        val frustumH = 2f * 3.65f * tan(Math.toRadians(22.0)).toFloat()
        val frustumW = frustumH * aspect
        val wx = (nx - 0.5f) * frustumW * 0.85f
        val wy = (0.5f - ny) * frustumH * 0.85f
        val rng = Random(SystemClock.uptimeMillis())
        repeat(22) { i ->
            if (particles.size >= 136) {
                val oldIdx = particles.indexOfFirst { !it.ambient }
                if (oldIdx >= 0) particles.removeAt(oldIdx)
            }
            val ang = (2.0 * PI * i / 22.0).toFloat() + rng.nextFloat() * 0.25f
            val spd = 0.35f + rng.nextFloat() * 0.95f
            particles.add(
                Particle(
                    x = wx, y = wy, z = 0.45f + (rng.nextFloat() - 0.5f) * 0.25f,
                    vx = cos(ang) * spd,
                    vy = sin(ang) * spd + 0.15f,
                    vz = (rng.nextFloat() - 0.3f) * 0.4f,
                    size = 18f + rng.nextFloat() * 24f,
                    life = 0f,
                    maxLife = 0.75f + rng.nextFloat() * 0.55f,
                    hue = if (i % 3 == 0) 1f else 0f,
                    ambient = false
                )
            )
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs) / 1000f).coerceIn(0.001f, 0.05f)
        lastFrameMs = now
        elapsedSec += dt
        if (pulseAge < 4f) pulseAge += dt

        // Hot-reload if user switched scene in Nano Banana 3 Studio
        loadActiveScene(force = false)

        // Process queued touch magic bursts
        while (true) {
            val b = pendingBursts.poll() ?: break
            spawnBurstAt(b.first, b.second)
        }

        val preset = settings.depthPreset
        gyro.step(dt, settings.gyroSensitivity)
        val tx = gyro.tiltX
        val ty = gyro.tiltY

        // FPS & live telemetry update (~15Hz)
        fpsCount++
        if (now - fpsLastMs >= 500L) {
            currentFps = ((fpsCount * 1000L) / max(1L, now - fpsLastMs)).toInt().coerceIn(1, 144)
            fpsCount = 0
            fpsLastMs = now
        }
        onTelemetryUpdate?.invoke(tx, ty, currentFps)

        // True 3D perspective camera driven by hardware gyro
        val camX = tx * preset.camAmpX
        val camY = ty * preset.camAmpY
        val camZ = 3.65f - abs(tx) * preset.camDollyZ * 0.45f - abs(ty) * preset.camDollyZ * 0.25f
        val lookX = -tx * 0.14f
        val lookY = -ty * 0.10f
        Matrix.setLookAtM(viewM, 0, camX, camY, camZ, lookX, lookY, 0.05f, 0f, 1f, 0f)
        Matrix.multiplyMM(vpM, 0, projM, 0, viewM, 0)

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        // Compute adaptive hero scale & framing so Mio's full body from wand to loafers sits cleanly above the Game Dock
        val frustumHAtZero = 2f * 3.65f * tan(Math.toRadians(22.0)).toFloat()
        val frustumWAtZero = frustumHAtZero * aspect
        val heroScale = min(1.08f, max(0.78f, (frustumWAtZero * 1.14f) / 1.5f))
        val heroYOffset = 0.14f

        // 1. Far Diagonal Monochrome Background Plate (Z = -2.40)
        drawBackground(tx, ty)

        // 2 & 3. Blender 5.3 3D Slash Frame & Counter-Rotating Celestial Astrolabe Rings
        if (settings.showAstrolabe3D) {
            draw3DProps(tx, ty, camX, camY, camZ, heroScale, heroYOffset)
        }

        // 4. Floating 3D Graphic Emblems (Astrae Oratio logo & Kurosagi Mio nameplate)
        if (settings.showEmblems && loadedSceneId == ParallaxSettings.DEFAULT_SCENE_ID) {
            drawEmblems(frustumWAtZero, frustumHAtZero)
        }

        // 5. Dynamic Gyro-Opposite Soft Cast Shadow behind Mio (Z = -0.22)
        drawCastShadow(tx, ty, heroScale, heroYOffset)

        // 6. Hero Kurosagi Mio Blender 3D Relief Mesh with Dynamic Rim Lighting & Resonance Wave
        drawHeroRelief(tx, ty, camX, camY, camZ, preset.reliefScale * settings.reliefMultiplier, heroScale, heroYOffset)

        // 7. Foreground Magic Sparkles Layer (Z = +0.36)
        if (texSparkles != 0) {
            drawForegroundSparkles(heroScale, heroYOffset)
        }

        // 8. Blender 5.3 Faceted 3D 4-Point Star Crystals orbiting Mio
        if (settings.showAstrolabe3D) {
            draw3DStarCrystals(camX, camY, camZ, heroScale)
        }

        // 9. GPU 3D Stardust Motes & Interactive Touch Magic Burst Sparks
        if (settings.showParticles) {
            updateAndDrawParticles(dt)
        }
    }

    private fun drawBackground(tx: Float, ty: Float) {
        if (texBg == 0) return
        GLES30.glDepthMask(false)
        GLES30.glUseProgram(bgProg)
        Matrix.setIdentityM(modelM, 0)
        Matrix.translateM(modelM, 0, 0f, 0f, -2.40f)
        Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)

        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(bgProg, "uMvp"), 1, false, mvpM, 0)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(bgProg, "uTilt"), tx, ty)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(bgProg, "uTime"), elapsedSec)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texBg)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(bgProg, "uTex"), 0)

        bgQuad?.draw(
            GLES30.glGetAttribLocation(bgProg, "aPos"),
            -1,
            GLES30.glGetAttribLocation(bgProg, "aUv")
        )
        GLES30.glDepthMask(true)
    }

    private fun draw3DProps(
        tx: Float, ty: Float,
        camX: Float, camY: Float, camZ: Float,
        heroScale: Float, heroYOffset: Float
    ) {
        GLES30.glUseProgram(propProg)
        val uMvp = GLES30.glGetUniformLocation(propProg, "uMvp")
        val uModel = GLES30.glGetUniformLocation(propProg, "uModel")
        val uCamPos = GLES30.glGetUniformLocation(propProg, "uCamPos")
        val uBaseColor = GLES30.glGetUniformLocation(propProg, "uBaseColor")
        val uRimColor = GLES30.glGetUniformLocation(propProg, "uRimColor")
        val uAlpha = GLES30.glGetUniformLocation(propProg, "uAlpha")
        val uGlow = GLES30.glGetUniformLocation(propProg, "uGlow")
        val aPos = GLES30.glGetAttribLocation(propProg, "aPos")
        val aNrm = GLES30.glGetAttribLocation(propProg, "aNormal")

        GLES30.glUniform3f(uCamPos, camX, camY, camZ)

        // Diagonal 3D Slash Frame Shards (Z = -1.18)
        slashFrame?.let { mesh ->
            Matrix.setIdentityM(modelM, 0)
            Matrix.translateM(modelM, 0, 0f, heroYOffset, -1.18f)
            Matrix.scaleM(modelM, 0, heroScale * 1.05f, heroScale * 1.05f, heroScale)
            Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)
            GLES30.glUniformMatrix4fv(uMvp, 1, false, mvpM, 0)
            GLES30.glUniformMatrix4fv(uModel, 1, false, modelM, 0)
            GLES30.glUniform3f(uBaseColor, 0.14f, 0.12f, 0.24f)
            GLES30.glUniform3f(uRimColor, 0.80f, 0.52f, 1.0f)
            GLES30.glUniform1f(uAlpha, 0.82f)
            GLES30.glUniform1f(uGlow, 0.55f)
            mesh.draw(aPos, aNrm, -1)
        }

        // Outer Celestial Astrolabe Ring (Z = -0.92, slow clockwise rotation + gyro tilt response)
        astrolabeOuter?.let { mesh ->
            Matrix.setIdentityM(modelM, 0)
            Matrix.translateM(modelM, 0, 0.03f, heroYOffset + 0.12f, -0.92f)
            Matrix.rotateM(modelM, 0, 14f + ty * 12f, 1f, 0f, 0f)
            Matrix.rotateM(modelM, 0, -10f - tx * 14f, 0f, 1f, 0f)
            Matrix.rotateM(modelM, 0, elapsedSec * 5.5f, 0f, 0f, 1f)
            val s = heroScale * 0.78f
            Matrix.scaleM(modelM, 0, s, s, s)
            Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)
            GLES30.glUniformMatrix4fv(uMvp, 1, false, mvpM, 0)
            GLES30.glUniformMatrix4fv(uModel, 1, false, modelM, 0)
            GLES30.glUniform3f(uBaseColor, 0.18f, 0.14f, 0.30f)
            GLES30.glUniform3f(uRimColor, 0.82f, 0.50f, 1.0f)
            GLES30.glUniform1f(uAlpha, 0.88f)
            GLES30.glUniform1f(uGlow, 0.68f)
            mesh.draw(aPos, aNrm, -1)
        }

        // Inner Lunar-Crescent Arcane Ring (Z = -0.68, counter-rotating!)
        astrolabeInner?.let { mesh ->
            Matrix.setIdentityM(modelM, 0)
            Matrix.translateM(modelM, 0, 0.03f, heroYOffset + 0.12f, -0.68f)
            Matrix.rotateM(modelM, 0, -11f - ty * 10f, 1f, 0f, 0f)
            Matrix.rotateM(modelM, 0, 12f + tx * 12f, 0f, 1f, 0f)
            Matrix.rotateM(modelM, 0, -elapsedSec * 9.0f, 0f, 0f, 1f)
            val s = heroScale * 0.74f
            Matrix.scaleM(modelM, 0, s, s, s)
            Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)
            GLES30.glUniformMatrix4fv(uMvp, 1, false, mvpM, 0)
            GLES30.glUniformMatrix4fv(uModel, 1, false, modelM, 0)
            GLES30.glUniform3f(uBaseColor, 0.22f, 0.18f, 0.36f)
            GLES30.glUniform3f(uRimColor, 0.56f, 0.84f, 1.0f)
            GLES30.glUniform1f(uAlpha, 0.90f)
            GLES30.glUniform1f(uGlow, 0.80f)
            mesh.draw(aPos, aNrm, -1)
        }
    }

    private fun drawEmblems(frustumW: Float, frustumH: Float) {
        GLES30.glDepthMask(false)
        GLES30.glUseProgram(spriteProg)
        val uMvp = GLES30.glGetUniformLocation(spriteProg, "uMvp")
        val uTint = GLES30.glGetUniformLocation(spriteProg, "uTint")
        val uTex = GLES30.glGetUniformLocation(spriteProg, "uTex")
        val aPos = GLES30.glGetAttribLocation(spriteProg, "aPos")
        val aUv = GLES30.glGetAttribLocation(spriteProg, "aUv")

        // Subtle floating Astrae Oratio logo (upper-left mid-back plane, Z = -0.46)
        if (texLogo != 0) {
            val logoW = frustumW * 0.48f
            val logoH = logoW * (167f / 696f)
            Matrix.setIdentityM(modelM, 0)
            Matrix.translateM(modelM, 0, -frustumW * 0.23f, frustumH * 0.30f, -0.46f)
            Matrix.scaleM(modelM, 0, logoW, logoH, 1f)
            Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)
            GLES30.glUniformMatrix4fv(uMvp, 1, false, mvpM, 0)
            GLES30.glUniform4f(uTint, 1f, 1f, 1f, 0.82f)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texLogo)
            GLES30.glUniform1i(uTex, 0)
            unitQuad?.draw(aPos, -1, aUv)
        }

        // Kurosagi Mio brush signature & nameplate (lower-right mid-back plane, positioned cleanly above HUD dialogue!)
        if (texNameplate != 0) {
            val npW = frustumW * 0.27f
            val npH = npW * (372f / 335f)
            Matrix.setIdentityM(modelM, 0)
            Matrix.translateM(modelM, 0, frustumW * 0.34f, -frustumH * 0.13f, -0.34f)
            Matrix.scaleM(modelM, 0, npW, npH, 1f)
            Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)
            GLES30.glUniformMatrix4fv(uMvp, 1, false, mvpM, 0)
            GLES30.glUniform4f(uTint, 1f, 1f, 1f, 0.92f)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texNameplate)
            GLES30.glUniform1i(uTex, 0)
            unitQuad?.draw(aPos, -1, aUv)
        }
        GLES30.glDepthMask(true)
    }

    private fun drawCastShadow(tx: Float, ty: Float, heroScale: Float, heroYOffset: Float) {
        if (texHero == 0) return
        GLES30.glDepthMask(false)
        GLES30.glUseProgram(spriteProg)
        Matrix.setIdentityM(modelM, 0)
        // Shadow shifts OPPOSITE gyro tilt for deep floating-in-midair stereoscopic pop!
        val sx = -tx * 0.14f + 0.045f
        val sy = -ty * 0.08f - 0.045f + heroYOffset
        Matrix.translateM(modelM, 0, sx, sy, -0.22f)
        Matrix.scaleM(modelM, 0, 1.5f * heroScale * 1.03f, 2.0f * heroScale * 1.03f, 1f)
        Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)

        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(spriteProg, "uMvp"), 1, false, mvpM, 0)
        // Deep violet-charcoal silhouette shadow
        GLES30.glUniform4f(GLES30.glGetUniformLocation(spriteProg, "uTint"), 0.04f, 0.01f, 0.10f, 0.36f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texHero)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(spriteProg, "uTex"), 0)

        unitQuad?.draw(
            GLES30.glGetAttribLocation(spriteProg, "aPos"),
            -1,
            GLES30.glGetAttribLocation(spriteProg, "aUv")
        )
        GLES30.glDepthMask(true)
    }

    private fun drawHeroRelief(
        tx: Float, ty: Float,
        camX: Float, camY: Float, camZ: Float,
        reliefStrength: Float,
        heroScale: Float,
        heroYOffset: Float
    ) {
        val mesh = heroMesh ?: return
        if (texHero == 0) return

        GLES30.glUseProgram(heroProg)
        // Subtle living breathing hover + micro-sway
        val breatheY = sin(elapsedSec * 1.85f) * 0.014f
        val swayDeg = sin(elapsedSec * 1.05f) * 0.65f

        Matrix.setIdentityM(modelM, 0)
        Matrix.translateM(modelM, 0, 0f, heroYOffset + breatheY, 0.0f)
        Matrix.rotateM(modelM, 0, swayDeg, 0f, 0f, 1f)
        Matrix.scaleM(modelM, 0, heroScale, heroScale, heroScale)
        Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)

        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(heroProg, "uMvp"), 1, false, mvpM, 0)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(heroProg, "uModel"), 1, false, modelM, 0)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(heroProg, "uCamPos"), camX, camY, camZ)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(heroProg, "uReliefStrength"), reliefStrength)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(heroProg, "uTilt"), tx, ty)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(heroProg, "uPulseAge"), pulseAge)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texHero)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(heroProg, "uTex"), 0)

        mesh.draw(
            GLES30.glGetAttribLocation(heroProg, "aPos"),
            GLES30.glGetAttribLocation(heroProg, "aNormal"),
            GLES30.glGetAttribLocation(heroProg, "aUv")
        )
    }

    private fun drawForegroundSparkles(heroScale: Float, heroYOffset: Float) {
        GLES30.glDepthMask(false)
        GLES30.glUseProgram(spriteProg)
        val floatX = cos(elapsedSec * 1.2f) * 0.014f
        val floatY = sin(elapsedSec * 2.1f) * 0.020f
        val pulse = 0.78f + 0.22f * sin(elapsedSec * 3.4f)

        Matrix.setIdentityM(modelM, 0)
        Matrix.translateM(modelM, 0, floatX, heroYOffset + floatY, 0.38f)
        Matrix.scaleM(modelM, 0, 1.5f * heroScale, 2.0f * heroScale, 1f)
        Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)

        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(spriteProg, "uMvp"), 1, false, mvpM, 0)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(spriteProg, "uTint"), 1f, 0.96f, 1f, pulse)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texSparkles)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(spriteProg, "uTex"), 0)

        unitQuad?.draw(
            GLES30.glGetAttribLocation(spriteProg, "aPos"),
            -1,
            GLES30.glGetAttribLocation(spriteProg, "aUv")
        )
        GLES30.glDepthMask(true)
    }

    private fun draw3DStarCrystals(camX: Float, camY: Float, camZ: Float, heroScale: Float) {
        val mesh = starCrystal ?: return
        GLES30.glUseProgram(propProg)
        val uMvp = GLES30.glGetUniformLocation(propProg, "uMvp")
        val uModel = GLES30.glGetUniformLocation(propProg, "uModel")
        val uCamPos = GLES30.glGetUniformLocation(propProg, "uCamPos")
        val uBaseColor = GLES30.glGetUniformLocation(propProg, "uBaseColor")
        val uRimColor = GLES30.glGetUniformLocation(propProg, "uRimColor")
        val uAlpha = GLES30.glGetUniformLocation(propProg, "uAlpha")
        val uGlow = GLES30.glGetUniformLocation(propProg, "uGlow")
        val aPos = GLES30.glGetAttribLocation(propProg, "aPos")
        val aNrm = GLES30.glGetAttribLocation(propProg, "aNormal")

        GLES30.glUniform3f(uCamPos, camX, camY, camZ)

        for (c in crystals) {
            val bob = sin(elapsedSec * 1.7f + c.phase) * 0.035f
            val twinkle = 0.72f + 0.28f * sin(elapsedSec * 3.1f + c.phase * 1.7f)
            Matrix.setIdentityM(modelM, 0)
            Matrix.translateM(modelM, 0, c.x * heroScale, c.y * heroScale + bob, c.z)
            Matrix.rotateM(modelM, 0, elapsedSec * 34f * c.spin + c.phase * 57f, 0f, 1f, 0.25f)
            Matrix.rotateM(modelM, 0, sin(elapsedSec + c.phase) * 18f, 1f, 0f, 0f)
            val s = c.scale * heroScale * (0.90f + 0.15f * twinkle)
            Matrix.scaleM(modelM, 0, s, s, s)
            Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)

            GLES30.glUniformMatrix4fv(uMvp, 1, false, mvpM, 0)
            GLES30.glUniformMatrix4fv(uModel, 1, false, modelM, 0)
            if (c.cyan) {
                GLES30.glUniform3f(uBaseColor, 0.58f, 0.88f, 1.0f)
                GLES30.glUniform3f(uRimColor, 0.90f, 0.98f, 1.0f)
            } else {
                GLES30.glUniform3f(uBaseColor, 0.86f, 0.58f, 1.0f)
                GLES30.glUniform3f(uRimColor, 1.0f, 0.86f, 1.0f)
            }
            GLES30.glUniform1f(uAlpha, 0.90f)
            GLES30.glUniform1f(uGlow, 0.95f * twinkle)
            mesh.draw(aPos, aNrm, -1)
        }
    }

    private fun updateAndDrawParticles(dt: Float) {
        var count = 0
        val iter = particles.iterator()
        while (iter.hasNext()) {
            val p = iter.next()
            p.life += dt
            if (p.ambient) {
                p.x += p.vx * dt + sin(elapsedSec * 1.1f + p.life) * 0.025f * dt
                p.y += p.vy * dt
                if (p.y > 2.0f) p.y = -2.0f
                if (p.x > 1.4f) p.x = -1.4f
                if (p.x < -1.4f) p.x = 1.4f
                val tw = 0.40f + 0.60f * abs(sin(elapsedSec * 2.2f + p.life * 1.9f))
                val baseIdx = count * 6
                particleFloats[baseIdx] = p.x
                particleFloats[baseIdx + 1] = p.y
                particleFloats[baseIdx + 2] = p.z
                particleFloats[baseIdx + 3] = p.size
                particleFloats[baseIdx + 4] = tw * 0.85f
                particleFloats[baseIdx + 5] = p.hue
                count++
            } else {
                if (p.life >= p.maxLife) {
                    iter.remove()
                    continue
                }
                p.x += p.vx * dt
                p.y += p.vy * dt
                p.z += p.vz * dt
                p.vx *= (1f - dt * 2.1f)
                p.vy *= (1f - dt * 2.1f)
                val progress = p.life / p.maxLife
                val alpha = (1f - progress) * (1f - progress)
                val baseIdx = count * 6
                particleFloats[baseIdx] = p.x
                particleFloats[baseIdx + 1] = p.y
                particleFloats[baseIdx + 2] = p.z
                particleFloats[baseIdx + 3] = p.size * (1f - progress * 0.4f)
                particleFloats[baseIdx + 4] = alpha
                particleFloats[baseIdx + 5] = p.hue
                count++
            }
        }
        if (count == 0) return

        particleBuf.clear()
        particleBuf.put(particleFloats, 0, count * 6)
        particleBuf.position(0)

        GLES30.glDepthMask(false)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE) // Additive luminous glow!
        GLES30.glUseProgram(particleProg)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(particleProg, "uVp"), 1, false, vpM, 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(particleProg, "uDensityScale"), viewportW / 1080f)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, particleVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, count * 6 * 4, particleBuf, GLES30.GL_DYNAMIC_DRAW)

        val stride = 6 * 4
        val aPos = GLES30.glGetAttribLocation(particleProg, "aPos")
        val aMeta = GLES30.glGetAttribLocation(particleProg, "aMeta")
        GLES30.glEnableVertexAttribArray(aPos)
        GLES30.glVertexAttribPointer(aPos, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(aMeta)
        GLES30.glVertexAttribPointer(aMeta, 3, GLES30.GL_FLOAT, false, stride, 3 * 4)

        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, count)

        GLES30.glDisableVertexAttribArray(aPos)
        GLES30.glDisableVertexAttribArray(aMeta)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(true)
    }

    fun release() {
        bgQuad?.release(); unitQuad?.release(); heroMesh?.release()
        astrolabeOuter?.release(); astrolabeInner?.release()
        starCrystal?.release(); slashFrame?.release()
        texBg = deleteTex(texBg); texHero = deleteTex(texHero)
        texSparkles = deleteTex(texSparkles); texLogo = deleteTex(texLogo); texNameplate = deleteTex(texNameplate)
        if (particleVbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(particleVbo), 0)
    }

    companion object {
        // Flip UV.y (1.0 - aUv.y) to bridge Blender bottom-left UV with Android Bitmap top-left upload!
        private const val BG_VS = """#version 300 es
            uniform mat4 uMvp;
            in vec3 aPos;
            in vec2 aUv;
            out vec2 vUv;
            void main() {
                vUv = vec2(aUv.x, 1.0 - aUv.y);
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """

        private const val BG_FS = """#version 300 es
            precision mediump float;
            uniform sampler2D uTex;
            uniform vec2 uTilt;
            uniform float uTime;
            in vec2 vUv;
            out vec4 fragColor;
            void main() {
                vec3 col = texture(uTex, vUv).rgb;
                // Subtle violet ambient aura shifting with gyro behind Mio
                vec2 auraCenter = vec2(0.48 - uTilt.x * 0.08, 0.44 + uTilt.y * 0.06);
                float d = length((vUv - auraCenter) * vec2(0.85, 1.35));
                float aura = smoothstep(0.55, 0.0, d) * (0.11 + 0.03 * sin(uTime * 1.4));
                // Apply aura mainly on the dark obsidian side so alabaster side stays crisp!
                float darkMask = smoothstep(0.65, 0.15, dot(col, vec3(0.333)));
                col += vec3(0.52, 0.28, 0.90) * aura * darkMask;
                // Delicate cinematic vignette
                vec2 vc = vUv * 2.0 - 1.0;
                float vig = 1.0 - 0.18 * smoothstep(0.45, 1.45, dot(vc, vc));
                fragColor = vec4(col * vig, 1.0);
            }
        """

        private const val HERO_VS = """#version 300 es
            uniform mat4 uMvp;
            uniform mat4 uModel;
            uniform float uReliefStrength;
            in vec3 aPos;
            in vec3 aNormal;
            in vec2 aUv;
            out vec2 vUv;
            out vec3 vWorldPos;
            out vec3 vWorldNormal;
            out float vRelief;
            void main() {
                vec3 pos = vec3(aPos.x, aPos.y, aPos.z * uReliefStrength);
                vec3 nrm = normalize(vec3(aNormal.x * uReliefStrength, aNormal.y * uReliefStrength, max(aNormal.z, 0.15)));
                vec4 wp = uModel * vec4(pos, 1.0);
                vWorldPos = wp.xyz;
                vWorldNormal = normalize(mat3(uModel) * nrm);
                vUv = vec2(aUv.x, 1.0 - aUv.y);
                vRelief = aPos.z;
                gl_Position = uMvp * vec4(pos, 1.0);
            }
        """

        private const val HERO_FS = """#version 300 es
            precision highp float;
            uniform sampler2D uTex;
            uniform vec3 uCamPos;
            uniform vec2 uTilt;
            uniform float uPulseAge;
            in vec2 vUv;
            in vec3 vWorldPos;
            in vec3 vWorldNormal;
            in float vRelief;
            out vec4 fragColor;
            void main() {
                vec4 tex = texture(uTex, vUv);
                if (tex.a < 0.025) discard;

                vec3 N = normalize(vWorldNormal);
                vec3 V = normalize(uCamPos - vWorldPos);
                float ndotv = clamp(dot(N, V), 0.0, 1.0);

                // Crisp grazing-angle dual-tone Fresnel rim light driven by Blender 3D normals + gyro tilt
                float fresnel = pow(1.0 - ndotv, 3.0);
                vec3 lightViolet = normalize(vec3(-0.7 + uTilt.x * 0.65, 0.65 - uTilt.y * 0.45, 0.55));
                vec3 lightCyan = normalize(vec3(0.75 + uTilt.x * 0.5, -0.25 + uTilt.y * 0.45, 0.50));
                float rimV = max(dot(N, lightViolet), 0.0) * fresnel;
                float rimC = max(dot(N, lightCyan), 0.0) * fresnel;

                vec3 color = tex.rgb;
                color += vec3(0.76, 0.44, 1.0) * rimV * 0.48;
                color += vec3(0.45, 0.86, 1.0) * rimC * 0.30;

                // Subtle specular sheen across forward-protruding 3D relief zones (wand, book, bangs)
                float spec = pow(max(dot(reflect(-lightViolet, N), V), 0.0), 18.0) * smoothstep(0.08, 0.24, vRelief);
                color += vec3(0.95, 0.80, 1.0) * spec * 0.16;

                // Interactive Holographic Magic Resonance Wave when tapped!
                if (uPulseAge < 1.15) {
                    float wavePos = uPulseAge * 1.45 - 0.15;
                    float diag = (1.0 - vUv.y) * 0.85 + vUv.x * 0.25;
                    float band = exp(-pow((diag - wavePos) * 14.0, 2.0));
                    float fade = 1.0 - smoothstep(0.55, 1.15, uPulseAge);
                    color += mix(vec3(0.82, 0.48, 1.0), vec3(0.55, 0.92, 1.0), vUv.x) * band * fade * 0.65;
                }

                fragColor = vec4(clamp(color, 0.0, 1.0), tex.a);
            }
        """

        private const val PROP_VS = """#version 300 es
            uniform mat4 uMvp;
            uniform mat4 uModel;
            in vec3 aPos;
            in vec3 aNormal;
            out vec3 vWorldPos;
            out vec3 vWorldNormal;
            void main() {
                vec4 wp = uModel * vec4(aPos, 1.0);
                vWorldPos = wp.xyz;
                vWorldNormal = normalize(mat3(uModel) * aNormal);
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """

        private const val PROP_FS = """#version 300 es
            precision highp float;
            uniform vec3 uCamPos;
            uniform vec3 uBaseColor;
            uniform vec3 uRimColor;
            uniform float uAlpha;
            uniform float uGlow;
            in vec3 vWorldPos;
            in vec3 vWorldNormal;
            out vec4 fragColor;
            void main() {
                vec3 N = normalize(vWorldNormal);
                vec3 V = normalize(uCamPos - vWorldPos);
                vec3 L1 = normalize(vec3(-0.6, 0.8, 0.9));
                vec3 L2 = normalize(vec3(0.8, -0.5, 0.7));

                float diff1 = max(abs(dot(N, L1)), 0.0);
                float diff2 = max(abs(dot(N, L2)), 0.0);
                vec3 H1 = normalize(L1 + V);
                float spec = pow(max(abs(dot(N, H1)), 0.0), 28.0);
                float fres = pow(1.0 - clamp(abs(dot(N, V)), 0.0, 1.0), 2.2);

                vec3 col = uBaseColor * (0.45 + 0.65 * diff1 + 0.30 * diff2)
                         + uRimColor * (fres * 0.85 + uGlow * 0.55)
                         + vec3(1.0, 0.94, 1.0) * spec * 0.75;
                fragColor = vec4(clamp(col, 0.0, 1.0), uAlpha);
            }
        """

        private const val SPRITE_VS = """#version 300 es
            uniform mat4 uMvp;
            in vec3 aPos;
            in vec2 aUv;
            out vec2 vUv;
            void main() {
                vUv = vec2(aUv.x, 1.0 - aUv.y);
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """

        private const val SPRITE_FS = """#version 300 es
            precision mediump float;
            uniform sampler2D uTex;
            uniform vec4 uTint;
            in vec2 vUv;
            out vec4 fragColor;
            void main() {
                vec4 tex = texture(uTex, vUv);
                float a = tex.a * uTint.a;
                if (a < 0.01) discard;
                // When tint is near-black shadow, tint replaces RGB smoothly while keeping crisp silhouette
                vec3 rgb = (uTint.r < 0.15 && uTint.g < 0.15 && uTint.b < 0.15) ? uTint.rgb : (tex.rgb * uTint.rgb);
                fragColor = vec4(rgb, a);
            }
        """

        private const val PARTICLE_VS = """#version 300 es
            uniform mat4 uVp;
            uniform float uDensityScale;
            in vec3 aPos;
            in vec3 aMeta; // x=size, y=alpha, z=hue
            out float vAlpha;
            out float vHue;
            void main() {
                vec4 clip = uVp * vec4(aPos, 1.0);
                gl_Position = clip;
                gl_PointSize = clamp((aMeta.x * 3.6 / max(clip.w, 0.6)) * uDensityScale, 4.0, 72.0);
                vAlpha = aMeta.y;
                vHue = aMeta.z;
            }
        """

        private const val PARTICLE_FS = """#version 300 es
            precision mediump float;
            in float vAlpha;
            in float vHue;
            out vec4 fragColor;
            void main() {
                // Crisp procedural 4-point glowing anime star sprite!
                vec2 p = gl_PointCoord * 2.0 - 1.0;
                float r = length(p);
                if (r > 1.0) discard;
                float crossStar = exp(-abs(p.x) * 7.5) * exp(-abs(p.y) * 1.9)
                                + exp(-abs(p.y) * 7.5) * exp(-abs(p.x) * 1.9);
                float core = exp(-r * r * 14.0);
                float halo = exp(-r * r * 3.2) * 0.42;
                float intensity = clamp(core + crossStar * 0.72 + halo, 0.0, 1.4);
                vec3 violetCol = vec3(0.86, 0.56, 1.0);
                vec3 cyanCol = vec3(0.54, 0.88, 1.0);
                vec3 col = mix(violetCol, cyanCol, vHue);
                col = mix(col, vec3(1.0), core * 0.75);
                fragColor = vec4(col * intensity, clamp(intensity * vAlpha, 0.0, 1.0));
            }
        """
    }
}
