package com.astrae.parallax3d.wallpaper

import android.content.Context
import android.opengl.GLSurfaceView
import android.service.wallpaper.WallpaperService
import android.view.MotionEvent
import android.view.SurfaceHolder
import com.astrae.parallax3d.gl.ParallaxSceneRenderer
import com.astrae.parallax3d.sensor.GyroSensorController
import com.astrae.parallax3d.settings.ParallaxSettings

/**
 * True Android Live Wallpaper Service backed by OpenGL ES 3.0 + Hardware 6-Axis Gyroscope.
 * Automatically pauses GPU rendering and gyroscope sampling whenever the screen is off
 * or obscured by another app for near-zero idle battery impact.
 */
class AstraeWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = AstraeGLEngine()

    private inner class AstraeGLEngine : Engine() {
        private var glView: WallpaperGLSurfaceView? = null
        private var gyroController: GyroSensorController? = null
        private var renderer: ParallaxSceneRenderer? = null
        private var widthPx = 1080f
        private var heightPx = 2400f

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            setTouchEventsEnabled(true)

            val settings = ParallaxSettings(this@AstraeWallpaperService)
            val gyro = GyroSensorController(this@AstraeWallpaperService)
            val sceneRenderer = ParallaxSceneRenderer(this@AstraeWallpaperService, gyro, settings)

            gyroController = gyro
            renderer = sceneRenderer

            glView = WallpaperGLSurfaceView(this@AstraeWallpaperService).apply {
                setEGLContextClientVersion(3)
                setEGLConfigChooser(8, 8, 8, 8, 16, 0)
                preserveEGLContextOnPause = true
                setRenderer(sceneRenderer)
                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder?, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            widthPx = width.coerceAtLeast(1).toFloat()
            heightPx = height.coerceAtLeast(1).toFloat()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            if (visible) {
                gyroController?.start()
                glView?.onResume()
            } else {
                gyroController?.stop()
                glView?.onPause()
            }
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int
        ) {
            super.onOffsetsChanged(xOffset, yOffset, xOffsetStep, yOffsetStep, xPixelOffset, yPixelOffset)
            gyroController?.setWallpaperPageOffset(xOffset)
        }

        override fun onTouchEvent(event: MotionEvent?) {
            super.onTouchEvent(event)
            if (event == null) return
            val nx = (event.x / widthPx).coerceIn(0f, 1f)
            val ny = (event.y / heightPx).coerceIn(0f, 1f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    renderer?.triggerMagicBurst(nx, ny)
                    gyroController?.applyTouchBias(nx, ny)
                }
                MotionEvent.ACTION_MOVE -> {
                    gyroController?.applyTouchBias(nx, ny)
                }
            }
        }

        override fun onDestroy() {
            super.onDestroy()
            gyroController?.stop()
            glView?.onDestroyWallpaper()
            glView = null
            renderer = null
            gyroController = null
        }

        private inner class WallpaperGLSurfaceView(ctx: Context) : GLSurfaceView(ctx) {
            override fun getHolder(): SurfaceHolder = surfaceHolder
            fun onDestroyWallpaper() {
                super.onDetachedFromWindow()
            }
        }
    }
}
