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
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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

@Serializable
data class RaceButtonSlot(
    val slotId: String,
    val label: String,
    val bit: Int,
    val accent: String = "neutral",
    val visible: Boolean = true,
    val zone: String = "",
    val widthScale: Float = 1.0f,
    val heightScale: Float = 1.0f,
    val posX: Float? = null,
    val posY: Float? = null
)

object RaceButtonCatalog {
    data class BindingOption(val bit: Int, val shortLabel: String, val displayName: String)

    val options: List<BindingOption> = listOf(
        BindingOption(XInputButtons.A, "A", "A"),
        BindingOption(XInputButtons.B, "B", "B"),
        BindingOption(XInputButtons.X, "X", "X"),
        BindingOption(XInputButtons.Y, "Y", "Y"),
        BindingOption(XInputButtons.LB, "LB", "LB"),
        BindingOption(XInputButtons.RB, "RB", "RB"),
        BindingOption(XInputButtons.BACK, "BACK", "BACK / MAP"),
        BindingOption(XInputButtons.START, "START", "START / MENU"),
        BindingOption(XInputButtons.LEFT_THUMB, "L3", "L3 (LS)"),
        BindingOption(XInputButtons.RIGHT_THUMB, "R3", "R3 (RS)"),
        BindingOption(XInputButtons.DPAD_UP, "▲", "D-Pad Up"),
        BindingOption(XInputButtons.DPAD_DOWN, "▼", "D-Pad Down"),
        BindingOption(XInputButtons.DPAD_LEFT, "◀", "D-Pad Left"),
        BindingOption(XInputButtons.DPAD_RIGHT, "▶", "D-Pad Right")
    )

    val validBits: Set<Int> = options.map { it.bit }.toSet()

    val accentKeys: List<String> = listOf("neutral", "cyan", "emerald", "amber", "crimson", "violet")

    fun shortLabelFor(bit: Int): String =
        options.firstOrNull { it.bit == bit }?.shortLabel ?: "?"
}

object RaceButtonDefaults {
    val slotOrder: List<String> = listOf(
        "left_0", "left_1", "left_2",
        "right_0", "right_1", "right_2",
        "bottom_0", "bottom_1"
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun forLayout(layout: RaceLayout): List<RaceButtonSlot> = when (layout) {
        RaceLayout.FORZA -> listOf(
            RaceButtonSlot("left_0", "GEAR -", XInputButtons.X, "neutral"),
            RaceButtonSlot("left_1", "HANDBRAKE", XInputButtons.A, "crimson"),
            RaceButtonSlot("left_2", "REWIND", XInputButtons.Y, "amber"),
            RaceButtonSlot("right_0", "GEAR +", XInputButtons.B, "cyan"),
            RaceButtonSlot("right_1", "CAMERA", XInputButtons.RB, "neutral"),
            RaceButtonSlot("right_2", "CLUTCH", XInputButtons.LB, "neutral"),
            RaceButtonSlot("bottom_0", "MAP", XInputButtons.BACK, "neutral"),
            RaceButtonSlot("bottom_1", "MENU", XInputButtons.START, "neutral")
        )
        RaceLayout.CLASSIC -> listOf(
            RaceButtonSlot("left_0", "GEAR -", XInputButtons.LB, "neutral"),
            RaceButtonSlot("left_1", "HANDBRAKE", XInputButtons.A, "crimson"),
            RaceButtonSlot("left_2", "REWIND", XInputButtons.Y, "amber"),
            RaceButtonSlot("right_0", "GEAR +", XInputButtons.RB, "neutral"),
            RaceButtonSlot("right_1", "NITRO", XInputButtons.B, "cyan"),
            RaceButtonSlot("right_2", "ACTION", XInputButtons.X, "neutral"),
            RaceButtonSlot("bottom_0", "MAP", XInputButtons.BACK, "neutral"),
            RaceButtonSlot("bottom_1", "MENU", XInputButtons.START, "neutral")
        )
    }

    val validZones: Set<String> = setOf("left", "right", "bottom")

    fun effectiveZone(slot: RaceButtonSlot): String =
        if (slot.zone in validZones) slot.zone
        else when {
            slot.slotId.startsWith("left_") -> "left"
            slot.slotId.startsWith("right_") -> "right"
            else -> "bottom"
        }

    fun sanitizeSlot(slot: RaceButtonSlot, fallback: RaceButtonSlot): RaceButtonSlot {
        val safeBit = if (slot.bit in RaceButtonCatalog.validBits) slot.bit else fallback.bit
        val safeAccent = if (slot.accent in RaceButtonCatalog.accentKeys) slot.accent else fallback.accent
        val safeLabel = slot.label.trim().take(14).ifBlank { RaceButtonCatalog.shortLabelFor(safeBit) }
        val safeZone = if (slot.zone in validZones) slot.zone else ""
        val safeW = if (slot.widthScale.isFinite()) slot.widthScale.coerceIn(0.60f, 1.75f) else 1.0f
        val safeH = if (slot.heightScale.isFinite()) slot.heightScale.coerceIn(0.65f, 1.85f) else 1.0f
        val hasFreePos = slot.posX != null && slot.posY != null && slot.posX.isFinite() && slot.posY.isFinite()
        val safeX = if (hasFreePos) slot.posX!!.coerceIn(0f, 1f) else null
        val safeY = if (hasFreePos) slot.posY!!.coerceIn(0f, 1f) else null
        return RaceButtonSlot(
            slotId = fallback.slotId,
            label = safeLabel,
            bit = safeBit,
            accent = safeAccent,
            visible = slot.visible,
            zone = safeZone,
            widthScale = safeW,
            heightScale = safeH,
            posX = safeX,
            posY = safeY
        )
    }

    fun resolve(slots: List<RaceButtonSlot>, layout: RaceLayout): List<RaceButtonSlot> {
        val defaults = forLayout(layout)
        if (slots.isEmpty()) return defaults
        val byId = slots.associateBy { it.slotId }
        return defaults.map { def ->
            val custom = byId[def.slotId]
            if (custom != null) sanitizeSlot(custom, def) else def
        }
    }

    fun encodeSlots(slots: List<RaceButtonSlot>): String =
        if (slots.isEmpty()) "" else json.encodeToString(slots)

    fun decodeSlots(raw: String?): List<RaceButtonSlot> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString<List<RaceButtonSlot>>(raw)
        }.getOrDefault(emptyList())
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

enum class SteeringSensorSource(
    val wireName: String,
    val shortLabel: String,
    val subtitle: String,
    val androidSensorType: Int
) {
    AUTO("auto", "Auto (Best)", "Game Rotation → Rotation → Gravity → Accel", -1),
    GAME_ROTATION_VECTOR("game_rotation", "Game Rotation", "Gyro + Accel fusion (no magnetic drift)", Sensor.TYPE_GAME_ROTATION_VECTOR),
    ROTATION_VECTOR("rotation_vector", "Rotation (9-Axis)", "Gyro + Accel + Compass orientation", Sensor.TYPE_ROTATION_VECTOR),
    GYROSCOPE("gyroscope", "Raw Gyroscope", "Lowest-lag turn rate (tap Center if drift)", Sensor.TYPE_GYROSCOPE),
    GRAVITY("gravity", "Gravity Tilt", "Smooth gravity vector (ignores hand jolts)", Sensor.TYPE_GRAVITY),
    ACCELEROMETER("accelerometer", "Accelerometer", "Raw tilt (works without gyroscope)", Sensor.TYPE_ACCELEROMETER),
    GEOMAGNETIC_ROTATION_VECTOR("geomagnetic", "Geomagnetic", "Compass + Accel fusion (no gyro needed)", Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR);

    companion object {
        fun fromWire(value: String?): SteeringSensorSource =
            entries.firstOrNull { it.wireName == value } ?: AUTO
    }
}

data class SensorCapability(
    val source: SteeringSensorSource,
    val available: Boolean,
    val hardwareName: String,
    val maxHz: Int
)

enum class GamepadMotionTarget(
    val wireName: String,
    val label: String,
    val is2D: Boolean
) {
    LEFT_STICK_X("lx", "Left Stick X (Steer)", false),
    LEFT_STICK_XY("lxy", "Left Stick X + Y", true),
    RIGHT_STICK_X("rx", "Right Stick X (Look)", false),
    RIGHT_STICK_XY("rxy", "Right Stick X + Y", true);

    companion object {
        fun fromWire(value: String?): GamepadMotionTarget =
            entries.firstOrNull { it.wireName == value } ?: LEFT_STICK_X
    }
}

data class SteeringConfig(
    val sensitivity: Float = 1.0f,
    val maxAngleDeg: Float = 55f,
    val deadzone: Float = 0.03f,
    val linearity: Float = 1.35f,
    val smoothing: Float = 0.25f,
    val invert: Boolean = false,
    val customCurveEnabled: Boolean = false,
    val customCurve: List<Float> = DEFAULT_CUSTOM_CURVE,
    val sensorSource: SteeringSensorSource = SteeringSensorSource.AUTO
)

data class GamepadMotionConfig(
    val enabled: Boolean = false,
    val target: GamepadMotionTarget = GamepadMotionTarget.LEFT_STICK_X,
    val steering: SteeringConfig = SteeringConfig(
        maxAngleDeg = 50f,
        deadzone = 0.04f,
        linearity = 1.25f,
        smoothing = 0.22f
    )
)

data class RaceProfile(
    val presetId: String = "forza_race",
    val steering: SteeringConfig = SteeringConfig(),
    val pedalMode: PedalMode = PedalMode.ANALOG_UP,
    val pedalSteps: List<Int> = DEFAULT_PEDAL_STEPS,
    val layout: RaceLayout = RaceLayout.FORZA,
    val buttonSlots: List<RaceButtonSlot> = emptyList()
) {
    fun resolvedButtonSlots(): List<RaceButtonSlot> =
        RaceButtonDefaults.resolve(buttonSlots, layout)
}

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

    /** Pitch angle (forward/back tilt in degrees) from a remapped 3x3 rotation matrix. */
    fun extractPitchAngleDeg(remappedMatrix: FloatArray): Float {
        if (remappedMatrix.size < 9) return 0f
        val zOut = remappedMatrix[8].toDouble()
        val plane = hypot(remappedMatrix[6].toDouble(), remappedMatrix[7].toDouble()).coerceAtLeast(1e-4)
        return Math.toDegrees(atan2(zOut, plane)).toFloat()
    }

    /** Pitch angle (forward/back tilt in degrees) from raw gravity/accelerometer axes. */
    fun extractAccelPitchAngleDeg(ax: Float, ay: Float, az: Float): Float {
        val plane = hypot(ax.toDouble(), ay.toDouble()).coerceAtLeast(1e-4)
        return Math.toDegrees(atan2(az.toDouble(), plane)).toFloat()
    }

    /** Integrate raw gyroscope Z-axis angular velocity into wheel roll degrees with drift deadband. */
    fun integrateGyroRollDeg(
        currentDeg: Float,
        gzRadPerSec: Float,
        dtSec: Float,
        deadbandRadPerSec: Float = 0.015f
    ): Float {
        if (abs(gzRadPerSec) < deadbandRadPerSec) return currentDeg
        val dt = dtSec.coerceIn(0.001f, 0.05f)
        val deltaDeg = Math.toDegrees((gzRadPerSec * dt).toDouble()).toFloat()
        return (currentDeg - deltaDeg).coerceIn(-180f, 180f)
    }

    /** Integrate raw gyroscope Y-axis angular velocity into pitch degrees with drift deadband. */
    fun integrateGyroPitchDeg(
        currentDeg: Float,
        wyRadPerSec: Float,
        dtSec: Float,
        isReverseLandscape: Boolean,
        deadbandRadPerSec: Float = 0.015f
    ): Float {
        val rate = if (isReverseLandscape) -wyRadPerSec else wyRadPerSec
        if (abs(rate) < deadbandRadPerSec) return currentDeg
        val dt = dtSec.coerceIn(0.001f, 0.05f)
        val deltaDeg = Math.toDegrees((rate * dt).toDouble()).toFloat()
        return (currentDeg + deltaDeg).coerceIn(-180f, 180f)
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
    private var isRunning: Boolean = false

    @Volatile
    private var registeredSensorType: Int = -1

    @Volatile
    private var centerAngleDeg: Float? = null

    @Volatile
    private var centerPitchDeg: Float? = null

    @Volatile
    private var latestRawDeg: Float = 0f

    @Volatile
    private var latestRawPitchDeg: Float = 0f

    @Volatile
    private var filteredSteer: Float = 0f

    @Volatile
    private var filteredPitch: Float = 0f

    @Volatile
    private var gyroRollDeg: Float = 0f

    @Volatile
    private var gyroPitchDeg: Float = 0f

    @Volatile
    private var lastTimestampNs: Long = 0L

    private val _steerValue = MutableStateFlow(0f)
    val steerValue: StateFlow<Float> = _steerValue.asStateFlow()

    private val _pitchValue = MutableStateFlow(0f)
    val pitchValue: StateFlow<Float> = _pitchValue.asStateFlow()

    private val _wheelAngleDeg = MutableStateFlow(0f)
    val wheelAngleDeg: StateFlow<Float> = _wheelAngleDeg.asStateFlow()

    private val _rawRelativeDeg = MutableStateFlow(0f)
    val rawRelativeDeg: StateFlow<Float> = _rawRelativeDeg.asStateFlow()

    private val _activeSensorLabel = MutableStateFlow("Auto")
    val activeSensorLabel: StateFlow<String> = _activeSensorLabel.asStateFlow()

    val hasGyro: Boolean = rotationSensor != null

    private fun resolveBestFallbackSensor(): Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: accelSensor

    private fun resolveSensor(source: SteeringSensorSource): Sensor? {
        if (source == SteeringSensorSource.AUTO) return resolveBestFallbackSensor()
        return sensorManager.getDefaultSensor(source.androidSensorType) ?: resolveBestFallbackSensor()
    }

    fun queryCapabilities(): List<SensorCapability> =
        SteeringSensorSource.entries.map { src ->
            val sensorObj = if (src == SteeringSensorSource.AUTO) {
                resolveBestFallbackSensor()
            } else {
                sensorManager.getDefaultSensor(src.androidSensorType)
            }
            val maxHz = if (sensorObj != null && sensorObj.minDelay > 0) {
                (1_000_000 / sensorObj.minDelay).coerceIn(1, 1000)
            } else {
                0
            }
            SensorCapability(
                source = src,
                available = sensorObj != null,
                hardwareName = sensorObj?.name ?: "Not available",
                maxHz = maxHz
            )
        }

    fun updateConfig(next: SteeringConfig) {
        val targetSensor = resolveSensor(next.sensorSource)
        val targetType = targetSensor?.type ?: -1
        config = next
        if (isRunning && targetType != registeredSensorType) {
            sensorManager.unregisterListener(this)
            start()
        }
    }

    fun start() {
        isRunning = true
        centerAngleDeg = null
        centerPitchDeg = null
        filteredSteer = 0f
        filteredPitch = 0f
        gyroRollDeg = 0f
        gyroPitchDeg = 0f
        lastTimestampNs = 0L
        val activeSensor = resolveSensor(config.sensorSource)
        registeredSensorType = activeSensor?.type ?: -1
        _activeSensorLabel.value = activeSensor?.name ?: "No Sensor"
        if (activeSensor != null) {
            // Request 200 Hz explicitly; the hardware caps it at its real rate.
            sensorManager.registerListener(this, activeSensor, 5_000, 0)
        }
    }

    fun stop() {
        isRunning = false
        registeredSensorType = -1
        sensorManager.unregisterListener(this)
        _steerValue.value = 0f
        _pitchValue.value = 0f
        _wheelAngleDeg.value = 0f
        _rawRelativeDeg.value = 0f
    }

    fun calibrateCenter() {
        centerAngleDeg = latestRawDeg
        centerPitchDeg = latestRawPitchDeg
        gyroRollDeg = 0f
        gyroPitchDeg = 0f
        filteredSteer = 0f
        filteredPitch = 0f
    }

    override fun onSensorChanged(event: SensorEvent) {
        val dtSec = if (lastTimestampNs == 0L) {
            0.016f
        } else {
            ((event.timestamp - lastTimestampNs) / 1_000_000_000f).coerceIn(0.002f, 0.05f)
        }
        lastTimestampNs = event.timestamp

        val rot = displayRotationProvider()
        val isRevLandscape = rot == Surface.ROTATION_270
        val isGyro = event.sensor.type == Sensor.TYPE_GYROSCOPE

        val (rawRoll, rawPitch) = when (event.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR,
            Sensor.TYPE_ROTATION_VECTOR,
            Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                val (axisX, axisY) = when (rot) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                SensorManager.remapCoordinateSystem(rotationMatrix, axisX, axisY, remappedMatrix)
                SteeringMath.extractWheelAngleDeg(remappedMatrix) to
                    SteeringMath.extractPitchAngleDeg(remappedMatrix)
            }
            Sensor.TYPE_GRAVITY,
            Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                SteeringMath.extractAccelWheelAngleDeg(ax, ay, az, isRevLandscape) to
                    SteeringMath.extractAccelPitchAngleDeg(ax, ay, az)
            }
            Sensor.TYPE_GYROSCOPE -> {
                gyroRollDeg = SteeringMath.integrateGyroRollDeg(gyroRollDeg, event.values[2], dtSec)
                gyroPitchDeg = SteeringMath.integrateGyroPitchDeg(gyroPitchDeg, event.values[1], dtSec, isRevLandscape)
                gyroRollDeg to gyroPitchDeg
            }
            else -> return
        }

        latestRawDeg = rawRoll
        latestRawPitchDeg = rawPitch

        val relDeg: Float
        val relPitch: Float
        if (isGyro) {
            relDeg = rawRoll
            relPitch = rawPitch
        } else {
            val center = centerAngleDeg ?: rawRoll.also { centerAngleDeg = it }
            val centerP = centerPitchDeg ?: rawPitch.also { centerPitchDeg = it }
            relDeg = SteeringMath.normalizeAngleDiff(rawRoll - center)
            relPitch = SteeringMath.normalizeAngleDiff(rawPitch - centerP)
        }
        _rawRelativeDeg.value = relDeg

        val targetSteer = SteeringMath.mapAngleToSteer(relDeg, config)
        filteredSteer = SteeringMath.adaptiveSmooth(filteredSteer, targetSteer, dtSec, config.smoothing)
        _steerValue.value = filteredSteer
        _wheelAngleDeg.value = filteredSteer * config.maxAngleDeg

        val targetPitch = SteeringMath.mapAngleToSteer(relPitch, config)
        filteredPitch = SteeringMath.adaptiveSmooth(filteredPitch, targetPitch, dtSec, config.smoothing)
        _pitchValue.value = filteredPitch
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
