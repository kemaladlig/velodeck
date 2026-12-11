package com.velodeck.app.core

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

enum class PedalMode(val wireName: String, val shortLabel: String) {
    ANALOG_UP("analog_up", "Analog Up"),
    ANALOG_DOWN("analog_down", "Analog Down"),
    STEPPED_3("stepped_3", "Stepped"),
    DIGITAL("digital", "Arcade %100");

    companion object {
        fun fromWire(value: String?): PedalMode =
            entries.firstOrNull { it.wireName == value } ?: ANALOG_UP
    }
}

val DEFAULT_PEDAL_STEPS: List<Int> = listOf(25, 50, 100)

enum class RaceLayout(val wireName: String, val shortLabel: String) {
    FORZA("forza", "Forza (X/B Shift)"),
    CLASSIC("classic", "Classic (LB/RB)");

    companion object {
        fun fromWire(value: String?): RaceLayout =
            entries.firstOrNull { it.wireName == value } ?: FORZA
    }
}

val DEFAULT_CUSTOM_CURVE: List<Float> = listOf(0.25f, 0.50f, 0.75f, 1.00f)

data class CurveTemplate(
    val id: String,
    val label: String,
    val points: List<Float>
)

object CurveTemplates {
    val all: List<CurveTemplate> = listOf(
        CurveTemplate("linear", "Linear (1:1)", listOf(0.25f, 0.50f, 0.75f, 1.00f)),
        CurveTemplate("precision", "Precision Center", listOf(0.12f, 0.34f, 0.68f, 1.00f)),
        CurveTemplate("drift", "Fast Drift", listOf(0.38f, 0.68f, 0.88f, 1.00f)),
        CurveTemplate("highway", "Highway", listOf(0.08f, 0.24f, 0.56f, 0.92f))
    )
}

data class SteeringConfig(
    val sensitivity: Float = 1.0f,
    val maxAngleDeg: Float = 55f,
    val deadzone: Float = 0.03f,
    val linearity: Float = 1.35f,
    val smoothing: Float = 0.25f,
    val invert: Boolean = false,
    val customCurveEnabled: Boolean = false,
    val customCurve: List<Float> = DEFAULT_CUSTOM_CURVE
)

data class RaceProfile(
    val presetId: String = "forza_race",
    val steering: SteeringConfig = SteeringConfig(),
    val pedalMode: PedalMode = PedalMode.ANALOG_UP,
    val pedalSteps: List<Int> = DEFAULT_PEDAL_STEPS,
    val layout: RaceLayout = RaceLayout.FORZA
)

data class RacePreset(
    val id: String,
    val label: String,
    val subtitle: String,
    val profile: RaceProfile,
    val isCustom: Boolean = false
)

object RacePresets {
    val all: List<RacePreset> = listOf(
        RacePreset(
            id = "forza_race",
            label = "Forza Race",
            subtitle = "Balanced cornering, high precision",
            profile = RaceProfile(
                presetId = "forza_race",
                steering = SteeringConfig(
                    sensitivity = 1.0f,
                    maxAngleDeg = 55f,
                    deadzone = 0.03f,
                    linearity = 1.35f,
                    smoothing = 0.25f
                ),
                pedalMode = PedalMode.ANALOG_UP,
                layout = RaceLayout.FORZA
            )
        ),
        RacePreset(
            id = "forza_drift",
            label = "Forza Drift",
            subtitle = "Fast counter-steer, sharp response",
            profile = RaceProfile(
                presetId = "forza_drift",
                steering = SteeringConfig(
                    sensitivity = 1.25f,
                    maxAngleDeg = 45f,
                    deadzone = 0.02f,
                    linearity = 1.05f,
                    smoothing = 0.14f
                ),
                pedalMode = PedalMode.ANALOG_UP,
                layout = RaceLayout.FORZA
            )
        ),
        RacePreset(
            id = "forza_highway",
            label = "Forza Speed",
            subtitle = "Highway stability at 350+ km/h",
            profile = RaceProfile(
                presetId = "forza_highway",
                steering = SteeringConfig(
                    sensitivity = 0.85f,
                    maxAngleDeg = 65f,
                    deadzone = 0.04f,
                    linearity = 1.65f,
                    smoothing = 0.34f
                ),
                pedalMode = PedalMode.ANALOG_UP,
                layout = RaceLayout.FORZA
            )
        ),
        RacePreset(
            id = "arcade",
            label = "Arcade / Crew",
            subtitle = "Short range, full pedal in one touch",
            profile = RaceProfile(
                presetId = "arcade",
                steering = SteeringConfig(
                    sensitivity = 1.15f,
                    maxAngleDeg = 45f,
                    deadzone = 0.04f,
                    linearity = 1.15f,
                    smoothing = 0.20f
                ),
                pedalMode = PedalMode.DIGITAL,
                layout = RaceLayout.CLASSIC
            )
        ),
        RacePreset(
            id = "ets2",
            label = "Sim / ETS 2",
            subtitle = "Wide wheel, soft center",
            profile = RaceProfile(
                presetId = "ets2",
                steering = SteeringConfig(
                    sensitivity = 0.90f,
                    maxAngleDeg = 85f,
                    deadzone = 0.03f,
                    linearity = 1.75f,
                    smoothing = 0.36f
                ),
                pedalMode = PedalMode.ANALOG_UP,
                layout = RaceLayout.CLASSIC
            )
        )
    )

    fun byId(id: String): RacePreset? = all.firstOrNull { it.id == id }

    fun labelFor(id: String, customPresets: List<RacePreset> = emptyList()): String =
        customPresets.firstOrNull { it.id == id }?.label
            ?: byId(id)?.label
            ?: "Custom"
}

/** Pure mathematical steering, adaptive smoothing, and pedal curve transforms — shared with unit tests. */
object SteeringMath {
    fun normalizeAngleDiff(angleDeg: Float): Float {
        var diff = angleDeg
        while (diff > 180f) diff -= 360f
        while (diff < -180f) diff += 360f
        return diff
    }

    /**
     * Gravity-projected wheel roll from a remapped 3x3 rotation matrix.
     * Avoids getOrientation() gimbal lock and 180-deg flip when holding the phone upright.
     */
    fun extractWheelAngleDeg(remappedMatrix: FloatArray): Float {
        if (remappedMatrix.size < 9) return 0f
        val worldUpRight = remappedMatrix[6].toDouble()
        val perp = hypot(remappedMatrix[7].toDouble(), remappedMatrix[8].toDouble()).coerceAtLeast(1e-4)
        return Math.toDegrees(atan2(-worldUpRight, perp)).toFloat()
    }

    /**
     * Gravity-projected wheel angle from raw accelerometer axes, invariant to screen pitch.
     */
    fun extractAccelWheelAngleDeg(
        ax: Float,
        ay: Float,
        az: Float,
        isReverseLandscape: Boolean
    ): Float {
        val upScreenRight = if (isReverseLandscape) ay else -ay
        val perp = hypot(ax.toDouble(), az.toDouble()).coerceAtLeast(1e-4)
        return Math.toDegrees(atan2(-upScreenRight.toDouble(), perp)).toFloat()
    }

    fun sanitizeCustomCurve(points: List<Float>): List<Float> {
        if (points.size != 4 || points.any { it.isNaN() || it.isInfinite() }) {
            return DEFAULT_CUSTOM_CURVE
        }
        val out = FloatArray(4) { i -> points[i].coerceIn(0f, 1f) }
        for (i in 1 until 4) {
            if (out[i] < out[i - 1]) out[i] = out[i - 1]
        }
        out[3] = out[3].coerceIn(0.35f, 1f)
        return List(4) { i -> (out[i] * 10000f).roundToInt() / 10000f }
    }

    /**
     * Fritsch-Carlson PCHIP monotone cubic Hermite spline across knots [0, 0.25, 0.5, 0.75, 1.0].
     */
    fun evaluateCustomCurve(norm: Float, points: List<Float>): Float {
        if (norm.isNaN() || norm <= 0f) return 0f
        val pts = sanitizeCustomCurve(points)
        val ys = floatArrayOf(0f, pts[0], pts[1], pts[2], pts[3])
        if (norm >= 1f) return ys[4]

        val h = 0.25f
        val d = FloatArray(4) { k -> (ys[k + 1] - ys[k]) / h }
        val m = FloatArray(5)
        m[0] = d[0]
        m[4] = d[3]
        for (k in 1..3) {
            m[k] = if (d[k - 1] <= 0f || d[k] <= 0f) {
                0f
            } else {
                (2f * d[k - 1] * d[k]) / (d[k - 1] + d[k])
            }
        }
        if (m[0] > 3f * d[0]) m[0] = 3f * d[0]
        if (m[4] > 3f * d[3]) m[4] = 3f * d[3]

        val idx = (norm / h).toInt().coerceIn(0, 3)
        val x0 = idx * h
        val t = (norm - x0) / h
        val t2 = t * t
        val t3 = t2 * t
        val h00 = 2f * t3 - 3f * t2 + 1f
        val h10 = t3 - 2f * t2 + t
        val h01 = -2f * t3 + 3f * t2
        val h11 = t3 - t2
        val valOut = h00 * ys[idx] + h10 * h * m[idx] + h01 * ys[idx + 1] + h11 * h * m[idx + 1]
        return valOut.coerceIn(0f, 1f)
    }

    fun mapAngleToSteer(
        relativeDeg: Float,
        config: SteeringConfig
    ): Float {
        val maxAngle = config.maxAngleDeg.coerceIn(25f, 110f)
        val sens = config.sensitivity.coerceIn(0.5f, 2.0f)
        val raw = ((relativeDeg * sens) / maxAngle).coerceIn(-1f, 1f)
        val signed = if (config.invert) -raw else raw
        val dz = config.deadzone.coerceIn(0f, 0.35f)
        val mag = abs(signed)
        if (mag <= dz) return 0f
        val norm = ((mag - dz) / (1f - dz)).coerceIn(0f, 1f)
        val curved = if (config.customCurveEnabled) {
            evaluateCustomCurve(norm, config.customCurve)
        } else {
            val exp = config.linearity.coerceIn(0.6f, 3.0f)
            norm.pow(exp)
        }
        return if (signed >= 0f) curved else -curved
    }

    /**
     * Velocity-adaptive EMA filter: suppresses hand tremor during steady cruising while
     * dropping lag during rapid counter-steer or drift corrections.
     */
    fun adaptiveSmooth(
        current: Float,
        target: Float,
        dtSec: Float,
        smoothing: Float
    ): Float {
        val dt = dtSec.coerceIn(0.002f, 0.05f)
        val s = smoothing.coerceIn(0f, 0.85f)
        if (s <= 0.001f) return target.coerceIn(-1f, 1f)

        val speed = abs(target - current) / dt
        val baseTau = s * 0.14f
        val tau = baseTau / (1f + speed * 0.65f)
        val alpha = (dt / (tau + dt)).coerceIn(0.05f, 1f)
        val next = current + alpha * (target - current)
        return if (abs(next) < 0.002f && target == 0f) 0f else next.coerceIn(-1f, 1f)
    }

    fun sanitizePedalSteps(steps: List<Int>): List<Int> {
        val cleaned = steps
            .asSequence()
            .filter { it in 5..100 }
            .distinct()
            .sorted()
            .take(6)
            .toList()
        return if (cleaned.size < 2) DEFAULT_PEDAL_STEPS else cleaned
    }

    fun mapPedalTouch(
        touchY: Float,
        height: Float,
        mode: PedalMode,
        steps: List<Int> = DEFAULT_PEDAL_STEPS
    ): Float {
        if (mode == PedalMode.DIGITAL) return 1f
        val h = height.coerceAtLeast(1f)
        val rawFrac = (touchY / h).coerceIn(0f, 1f)
        if (mode == PedalMode.STEPPED_3) {
            val clean = sanitizePedalSteps(steps)
            val n = clean.size
            val idxFromTop = (rawFrac * n).toInt().coerceIn(0, n - 1)
            return clean[n - 1 - idxFromTop] / 100f
        }
        val lin = when (mode) {
            PedalMode.ANALOG_UP -> ((1f - rawFrac) / 0.82f).coerceIn(0f, 1f)
            PedalMode.ANALOG_DOWN -> (rawFrac / 0.72f).coerceIn(0f, 1f)
            PedalMode.STEPPED_3, PedalMode.DIGITAL -> 1f
        }
        if (lin >= 0.98f) return 1f
        return (0.06f + 0.94f * lin.pow(1.15f)).coerceIn(0.06f, 1f)
    }
}

class SteeringSensor(
    context: Context,
    private val displayRotationProvider: () -> Int
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotationSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val accelSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)

    @Volatile
    var config: SteeringConfig = SteeringConfig()

    @Volatile
    private var centerAngleDeg: Float? = null

    @Volatile
    private var latestRawDeg: Float = 0f

    @Volatile
    private var filteredSteer: Float = 0f

    @Volatile
    private var lastTimestampNs: Long = 0L

    private val _steerValue = MutableStateFlow(0f)
    val steerValue: StateFlow<Float> = _steerValue.asStateFlow()

    private val _wheelAngleDeg = MutableStateFlow(0f)
    val wheelAngleDeg: StateFlow<Float> = _wheelAngleDeg.asStateFlow()

    private val _rawRelativeDeg = MutableStateFlow(0f)
    val rawRelativeDeg: StateFlow<Float> = _rawRelativeDeg.asStateFlow()

    val hasGyro: Boolean = rotationSensor != null

    fun start() {
        centerAngleDeg = null
        filteredSteer = 0f
        lastTimestampNs = 0L
        val activeSensor = rotationSensor ?: accelSensor
        if (activeSensor != null) {
            // SENSOR_DELAY_GAME is only ~50 Hz nominal (and some OEMs batch/throttle
            // it further), which makes the gauge judder against a 60 Hz display.
            // Request 200 Hz explicitly; the hardware caps it at its real rate.
            sensorManager.registerListener(this, activeSensor, 5_000, 0)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
        _steerValue.value = 0f
        _wheelAngleDeg.value = 0f
        _rawRelativeDeg.value = 0f
    }

    fun calibrateCenter() {
        centerAngleDeg = latestRawDeg
    }

    override fun onSensorChanged(event: SensorEvent) {
        val rawDeg = when (event.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR,
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                val rot = displayRotationProvider()
                val (axisX, axisY) = when (rot) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                SensorManager.remapCoordinateSystem(rotationMatrix, axisX, axisY, remappedMatrix)
                SteeringMath.extractWheelAngleDeg(remappedMatrix)
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                val rot = displayRotationProvider()
                SteeringMath.extractAccelWheelAngleDeg(ax, ay, az, rot == Surface.ROTATION_270)
            }
            else -> return
        }

        val dtSec = if (lastTimestampNs == 0L) {
            0.016f
        } else {
            ((event.timestamp - lastTimestampNs) / 1_000_000_000f).coerceIn(0.002f, 0.05f)
        }
        lastTimestampNs = event.timestamp

        latestRawDeg = rawDeg
        val center = centerAngleDeg ?: rawDeg.also { centerAngleDeg = it }
        val relDeg = SteeringMath.normalizeAngleDiff(rawDeg - center)
        _rawRelativeDeg.value = relDeg

        val target = SteeringMath.mapAngleToSteer(relDeg, config)
        filteredSteer = SteeringMath.adaptiveSmooth(filteredSteer, target, dtSec, config.smoothing)

        _steerValue.value = filteredSteer
        _wheelAngleDeg.value = filteredSteer * config.maxAngleDeg
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
