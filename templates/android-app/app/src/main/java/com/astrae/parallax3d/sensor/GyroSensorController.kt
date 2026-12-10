package com.astrae.parallax3d.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Hardware-fused 6-axis Gyroscope + Accelerometer 3D camera controller.
 * Uses TYPE_GAME_ROTATION_VECTOR (zero magnetic drift) with ergonomic auto-recentering
 * and critically-damped spring physics so tilting feels crisp, weighty, and buttery-smooth
 * whether holding the phone upright or lying down.
 */
class GyroSensorController(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val primarySensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val rotMatrix = FloatArray(9)
    private val orientation = FloatArray(3)

    private var hasBaseline = false
    private var baseRoll = 0f
    private var basePitch = 0f

    @Volatile private var rawTargetX = 0f
    @Volatile private var rawTargetY = 0f
    @Volatile private var touchBiasX = 0f
    @Volatile private var touchBiasY = 0f
    @Volatile private var pageOffsetX = 0f
    @Volatile private var isListening = false
    @Volatile private var sensorReceived = false

    // Spring-damped normalized output [-1, 1]
    var tiltX: Float = 0f
        private set
    var tiltY: Float = 0f
        private set

    private var velX = 0f
    private var velY = 0f
    private var idleTime = 0f

    val hasHardwareSensor: Boolean
        get() = primarySensor != null

    val isActive: Boolean
        get() = isListening && sensorReceived

    fun start() {
        if (isListening) return
        hasBaseline = false
        primarySensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            isListening = true
        }
    }

    fun stop() {
        if (!isListening) return
        sensorManager.unregisterListener(this)
        isListening = false
    }

    fun recenter() {
        hasBaseline = false
    }

    fun setWallpaperPageOffset(offset01: Float) {
        // Maps home-screen horizontal swipe [0..1] to subtle [-0.45..+0.45] parallax shift
        pageOffsetX = (offset01 - 0.5f) * 0.9f
    }

    fun applyTouchBias(normX: Float, normY: Float) {
        touchBiasX = (normX * 2f - 1f).coerceIn(-1f, 1f) * 0.85f
        touchBiasY = (1f - normY * 2f).coerceIn(-1f, 1f) * 0.70f
    }

    fun decayTouchBias(dt: Float) {
        val factor = (1f - dt * 3.5f).coerceIn(0f, 1f)
        touchBiasX *= factor
        touchBiasY *= factor
    }

    /** Advance critically-damped spring physics + subtle ambient breathing motion. */
    fun step(dtSec: Float, sensitivity: Float) {
        val dt = dtSec.coerceIn(0.001f, 0.05f)
        idleTime += dt
        decayTouchBias(dt)

        // Subtle organic ambient drift (barely perceptible when holding still, keeps scene alive!)
        val ambientAmp = if (sensorReceived) 0.075f else 0.34f
        val ambX = sin(idleTime * 0.85f) * ambientAmp
        val ambY = sin(idleTime * 1.35f + 0.7f) * (ambientAmp * 0.65f)

        val goalX = tanh(((rawTargetX * sensitivity) + touchBiasX + pageOffsetX + ambX).toDouble()).toFloat()
        val goalY = tanh(((rawTargetY * sensitivity) + touchBiasY + ambY).toDouble()).toFloat()

        // Critically-damped spring (omega = 9.5 rad/s -> responsive yet velvety smooth)
        val omega = 9.5f
        val ax = omega * omega * (goalX - tiltX) - 2f * omega * velX
        val ay = omega * omega * (goalY - tiltY) - 2f * omega * velY
        velX += ax * dt
        velY += ay * dt
        tiltX = (tiltX + velX * dt).coerceIn(-1.15f, 1.15f)
        tiltY = (tiltY + velY * dt).coerceIn(-1.15f, 1.15f)
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR,
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                SensorManager.getOrientation(rotMatrix, orientation)
                // Portrait phone: orientation[2] = roll (left/right tilt), orientation[1] = pitch (up/down tilt)
                val pitch = orientation[1]
                val roll = orientation[2]
                if (!hasBaseline) {
                    baseRoll = roll
                    basePitch = pitch
                    hasBaseline = true
                } else {
                    // Slow ergonomic drift-centering toward current comfortable holding angle
                    baseRoll += angleDiff(roll, baseRoll) * 0.008f
                    basePitch += angleDiff(pitch, basePitch) * 0.008f
                }
                val dRoll = angleDiff(roll, baseRoll)
                val dPitch = angleDiff(pitch, basePitch)
                // ~25 deg tilt -> full parallax range
                rawTargetX = (dRoll / 0.44f).coerceIn(-1.6f, 1.6f)
                rawTargetY = (-dPitch / 0.40f).coerceIn(-1.6f, 1.6f)
                sensorReceived = true
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0] / 9.81f
                val ay = (event.values[1] - 6.0f) / 9.81f
                rawTargetX = (-ax * 1.4f).coerceIn(-1.4f, 1.4f)
                rawTargetY = (ay * 1.4f).coerceIn(-1.4f, 1.4f)
                sensorReceived = true
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun angleDiff(target: Float, base: Float): Float {
        var d = target - base
        while (d > PI) d -= (2.0 * PI).toFloat()
        while (d < -PI) d += (2.0 * PI).toFloat()
        return d
    }
}
