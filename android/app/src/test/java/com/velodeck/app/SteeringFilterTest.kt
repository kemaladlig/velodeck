package com.velodeck.app

import com.velodeck.app.core.GamepadMotionTarget
import com.velodeck.app.core.PedalMode
import com.velodeck.app.core.RaceButtonCatalog
import com.velodeck.app.core.RaceButtonDefaults
import com.velodeck.app.core.RaceButtonSlot
import com.velodeck.app.core.RaceLayout
import com.velodeck.app.core.RacePresets
import com.velodeck.app.core.SteeringConfig
import com.velodeck.app.core.SteeringMath
import com.velodeck.app.core.SteeringSensorSource
import com.velodeck.app.core.XInputButtons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class SteeringFilterTest {

    @Test
    fun deadzoneZeroesSmallTilt() {
        val cfg = SteeringConfig(maxAngleDeg = 60f, deadzone = 0.05f, linearity = 1.5f)
        assertEquals(0f, SteeringMath.mapAngleToSteer(2f, cfg), 1e-5f)
        assertEquals(0f, SteeringMath.mapAngleToSteer(-2.5f, cfg), 1e-5f)
    }

    @Test
    fun fullAngleSaturatesAndInvertsCleanly() {
        val cfg = SteeringConfig(maxAngleDeg = 55f, deadzone = 0.04f, linearity = 1.4f, invert = false)
        assertEquals(1f, SteeringMath.mapAngleToSteer(55f, cfg), 1e-5f)
        assertEquals(-1f, SteeringMath.mapAngleToSteer(-90f, cfg), 1e-5f)

        val inverted = cfg.copy(invert = true)
        assertEquals(-1f, SteeringMath.mapAngleToSteer(55f, inverted), 1e-5f)
    }

    @Test
    fun sensitivityScalesEffectiveSteeringResponse() {
        val base = SteeringConfig(sensitivity = 1.0f, maxAngleDeg = 60f, deadzone = 0f, linearity = 1.0f)
        val high = base.copy(sensitivity = 1.5f)
        assertEquals(0.5f, SteeringMath.mapAngleToSteer(30f, base), 1e-5f)
        assertEquals(0.75f, SteeringMath.mapAngleToSteer(30f, high), 1e-5f)
        assertEquals(1f, SteeringMath.mapAngleToSteer(40f, high), 1e-5f)
    }

    @Test
    fun normalizeAngleDiffWrapsAcross180() {
        assertEquals(20f, SteeringMath.normalizeAngleDiff(-340f), 1e-4f)
        assertEquals(-20f, SteeringMath.normalizeAngleDiff(340f), 1e-4f)
    }

    @Test
    fun extractWheelAngleDegIsGimbalLockFreeUprightAndPastVertical() {
        // Upright steering wheel tilted 30 deg right: worldUp projected onto -X_right by sin(30),
        // and along +Y_up by cos(30), with Z_out = 0
        val rad = Math.toRadians(30.0)
        val uprightMat = FloatArray(9).apply {
            this[6] = (-sin(rad)).toFloat()
            this[7] = (cos(rad)).toFloat()
            this[8] = 0f
        }
        assertEquals(30f, SteeringMath.extractWheelAngleDeg(uprightMat), 1e-3f)

        // Leaned slightly past vertical (negative Z projection) must keep exact same sign & magnitude
        val pastVertMat = FloatArray(9).apply {
            this[6] = (-sin(rad)).toFloat()
            this[7] = (cos(rad) * 0.8).toFloat()
            this[8] = (-cos(rad) * 0.6).toFloat()
        }
        assertEquals(30f, SteeringMath.extractWheelAngleDeg(pastVertMat), 1e-3f)

        // Flat on table (Y_up = 0, Z_out = cos(30))
        val flatMat = FloatArray(9).apply {
            this[6] = (-sin(rad)).toFloat()
            this[7] = 0f
            this[8] = (cos(rad)).toFloat()
        }
        assertEquals(30f, SteeringMath.extractWheelAngleDeg(flatMat), 1e-3f)
    }

    @Test
    fun extractAccelWheelAngleDegMatchesBothLandscapeRotations() {
        // Turning right in normal landscape (ROTATION_90): +ay > 0 gives positive angle
        val g = 9.81f
        val rad = Math.toRadians(25.0)
        val ax = (g * cos(rad)).toFloat()
        val ay = (g * sin(rad)).toFloat()
        assertEquals(25f, SteeringMath.extractAccelWheelAngleDeg(ax, ay, 0f, isReverseLandscape = false), 1e-3f)
        assertEquals(-25f, SteeringMath.extractAccelWheelAngleDeg(ax, ay, 0f, isReverseLandscape = true), 1e-3f)
    }

    @Test
    fun adaptiveSmoothRespondsFasterToRapidCounterSteer() {
        val slowCorrection = SteeringMath.adaptiveSmooth(current = 0.20f, target = 0.24f, dtSec = 0.01f, smoothing = 0.45f)
        val fastSnap = SteeringMath.adaptiveSmooth(current = -0.50f, target = 0.80f, dtSec = 0.01f, smoothing = 0.45f)
        val slowRatio = (slowCorrection - 0.20f) / 0.04f
        val fastRatio = (fastSnap - (-0.50f)) / 1.30f
        assertTrue("Expected fast counter-steer ratio ($fastRatio) > slow tremor ratio ($slowRatio)", fastRatio > slowRatio)
        assertEquals(0f, SteeringMath.adaptiveSmooth(current = 0.001f, target = 0f, dtSec = 0.01f, smoothing = 0.3f), 1e-6f)
    }

    @Test
    fun mapPedalTouchCoversAllThreeModes() {
        val h = 400f
        assertEquals(1f, SteeringMath.mapPedalTouch(350f, h, PedalMode.DIGITAL), 1e-5f)

        // ANALOG_UP: bottom -> low, top 18% -> 100%
        val lowUp = SteeringMath.mapPedalTouch(390f, h, PedalMode.ANALOG_UP)
        val midUp = SteeringMath.mapPedalTouch(200f, h, PedalMode.ANALOG_UP)
        val topUp = SteeringMath.mapPedalTouch(40f, h, PedalMode.ANALOG_UP)
        assertTrue(lowUp in 0.06f..0.15f)
        assertTrue(midUp in 0.45f..0.75f)
        assertEquals(1f, topUp, 1e-5f)

        // ANALOG_DOWN: top -> low, >= 72% down -> 100%
        val topDown = SteeringMath.mapPedalTouch(10f, h, PedalMode.ANALOG_DOWN)
        val botDown = SteeringMath.mapPedalTouch(300f, h, PedalMode.ANALOG_DOWN)
        assertTrue(topDown in 0.06f..0.15f)
        assertEquals(1f, botDown, 1e-5f)

        // STEPPED_3: locked bands 25% / 50% / 100%
        assertEquals(PedalMode.STEPPED_3, PedalMode.fromWire("stepped_3"))
        assertEquals(1.00f, SteeringMath.mapPedalTouch(50f, h, PedalMode.STEPPED_3), 1e-5f)
        assertEquals(0.50f, SteeringMath.mapPedalTouch(200f, h, PedalMode.STEPPED_3), 1e-5f)
        assertEquals(0.25f, SteeringMath.mapPedalTouch(350f, h, PedalMode.STEPPED_3), 1e-5f)
    }

    @Test
    fun racePresetsAreValidAndWithinClampedBounds() {
        assertTrue(RacePresets.all.size >= 5)
        for (preset in RacePresets.all) {
            val s = preset.profile.steering
            assertTrue(s.sensitivity in 0.5f..2.0f)
            assertTrue(s.maxAngleDeg in 25f..90f)
            assertTrue(s.deadzone in 0f..0.20f)
            assertTrue(s.linearity in 0.7f..2.5f)
            assertTrue(s.smoothing in 0f..0.65f)
        }
    }

    @Test
    fun customCurveSanitizesMonotonicityAndEvaluatesExactKnots() {
        val sanitized = SteeringMath.sanitizeCustomCurve(listOf(0.45f, 0.20f, 0.30f, 0.10f))
        assertEquals(listOf(0.45f, 0.45f, 0.45f, 0.45f), sanitized)

        val curve = listOf(0.12f, 0.34f, 0.68f, 0.92f)
        assertEquals(0f, SteeringMath.evaluateCustomCurve(0f, curve), 1e-4f)
        assertEquals(0.12f, SteeringMath.evaluateCustomCurve(0.25f, curve), 1e-4f)
        assertEquals(0.34f, SteeringMath.evaluateCustomCurve(0.50f, curve), 1e-4f)
        assertEquals(0.68f, SteeringMath.evaluateCustomCurve(0.75f, curve), 1e-4f)
        assertEquals(0.92f, SteeringMath.evaluateCustomCurve(1.00f, curve), 1e-4f)

        // Monotonically non-decreasing across samples
        var prev = 0f
        for (i in 0..40) {
            val v = SteeringMath.evaluateCustomCurve(i / 40f, curve)
            assertTrue("Expected monotone curve at step $i ($v >= $prev)", v + 1e-6f >= prev)
            prev = v
        }
    }

    @Test
    fun mapAngleToSteerUsesCustomCurveWhenEnabled() {
        val cfg = SteeringConfig(
            sensitivity = 1.0f,
            maxAngleDeg = 50f,
            deadzone = 0.0f,
            linearity = 2.0f,
            customCurveEnabled = true,
            customCurve = listOf(0.40f, 0.70f, 0.85f, 0.90f)
        )
        // 50% of 50 deg = 25 deg -> 0.70 from custom curve (not 0.5^2 = 0.25)
        assertEquals(0.70f, SteeringMath.mapAngleToSteer(25f, cfg), 1e-3f)
        // Full lock capped at y4 = 0.90
        assertEquals(0.90f, SteeringMath.mapAngleToSteer(50f, cfg), 1e-3f)
        assertEquals(-0.90f, SteeringMath.mapAngleToSteer(-50f, cfg.copy(invert = false)), 1e-3f)
    }

    @Test
    fun sanitizePedalStepsAndCustomStepMappingWorkCorrectly() {
        assertEquals(listOf(25, 50, 100), SteeringMath.sanitizePedalSteps(listOf(50)))
        assertEquals(listOf(15, 40, 75, 100), SteeringMath.sanitizePedalSteps(listOf(120, 75, 2, 15, 40, 75, 100)))

        val custom4 = listOf(10, 35, 70, 100)
        val h = 400f
        assertEquals(1.00f, SteeringMath.mapPedalTouch(20f, h, PedalMode.STEPPED_3, custom4), 1e-5f)
        assertEquals(0.70f, SteeringMath.mapPedalTouch(150f, h, PedalMode.STEPPED_3, custom4), 1e-5f)
        assertEquals(0.35f, SteeringMath.mapPedalTouch(250f, h, PedalMode.STEPPED_3, custom4), 1e-5f)
        assertEquals(0.10f, SteeringMath.mapPedalTouch(380f, h, PedalMode.STEPPED_3, custom4), 1e-5f)
    }

    @Test
    fun raceButtonSlotsResolveSanitizeAndRoundTrip() {
        val custom = listOf(
            RaceButtonSlot("left_0", "  CORNER HORN  ", XInputButtons.RIGHT_THUMB, "violet", true),
            RaceButtonSlot("bottom_1", "BAD", 0x9999, "invalid_color", false)
        )
        val resolved = RaceButtonDefaults.resolve(custom, RaceLayout.FORZA)
        assertEquals(8, resolved.size)
        val left0 = resolved.first { it.slotId == "left_0" }
        assertEquals("CORNER HORN", left0.label)
        assertEquals(XInputButtons.RIGHT_THUMB, left0.bit)
        assertEquals("violet", left0.accent)

        val bottom1 = resolved.first { it.slotId == "bottom_1" }
        assertEquals(XInputButtons.START, bottom1.bit)
        assertEquals("neutral", bottom1.accent)
        assertEquals(false, bottom1.visible)

        val encoded = RaceButtonDefaults.encodeSlots(custom)
        val decoded = RaceButtonDefaults.decodeSlots(encoded)
        assertEquals(2, decoded.size)
        assertEquals("L3", RaceButtonCatalog.shortLabelFor(XInputButtons.LEFT_THUMB))
    }

    @Test
    fun sensorSourcesAndGyroIntegrationMapCleanly() {
        assertEquals(SteeringSensorSource.GYROSCOPE, SteeringSensorSource.fromWire("gyroscope"))
        assertEquals(SteeringSensorSource.AUTO, SteeringSensorSource.fromWire("unknown"))
        assertEquals(GamepadMotionTarget.RIGHT_STICK_XY, GamepadMotionTarget.fromWire("rxy"))
        assertEquals(GamepadMotionTarget.LEFT_STICK_X, GamepadMotionTarget.fromWire(null))

        // Deadband ignores micro drift
        assertEquals(0f, SteeringMath.integrateGyroRollDeg(0f, 0.005f, 0.02f), 1e-5f)
        // Turning clockwise (-Z rad/s) integrates to positive right roll
        val rolled = SteeringMath.integrateGyroRollDeg(0f, -1.0f, 0.05f)
        assertEquals(Math.toDegrees(0.05).toFloat(), rolled, 1e-3f)
        assertEquals(180f, SteeringMath.integrateGyroRollDeg(179f, -5.0f, 0.05f), 1e-5f)

        val pNorm = SteeringMath.integrateGyroPitchDeg(0f, 1.0f, 0.05f, isReverseLandscape = false)
        val pRev = SteeringMath.integrateGyroPitchDeg(0f, 1.0f, 0.05f, isReverseLandscape = true)
        assertEquals(-pNorm, pRev, 1e-4f)

        // Pitch extraction from rotation matrix and accelerometer
        val rad = Math.toRadians(30.0)
        val mat = FloatArray(9).apply {
            this[6] = 0f
            this[7] = cos(rad).toFloat()
            this[8] = sin(rad).toFloat()
        }
        assertEquals(30f, SteeringMath.extractPitchAngleDeg(mat), 1e-3f)
        assertEquals(30f, SteeringMath.extractAccelPitchAngleDeg(cos(rad).toFloat(), 0f, sin(rad).toFloat()), 1e-3f)
    }

    @Test
    fun raceButtonSizeZoneAndFreePosSanitizeAndDecodeLegacyJson() {
        val custom = listOf(
            RaceButtonSlot(
                slotId = "left_0",
                label = "SHIFT-",
                bit = XInputButtons.X,
                accent = "cyan",
                visible = true,
                zone = "right",
                widthScale = 3.0f,
                heightScale = 0.2f,
                posX = 1.4f,
                posY = -0.2f
            ),
            RaceButtonSlot(
                slotId = "right_0",
                label = "SHIFT+",
                bit = XInputButtons.B,
                accent = "amber",
                visible = true,
                zone = "invalid",
                widthScale = Float.NaN,
                heightScale = 1.25f,
                posX = 0.5f,
                posY = null
            )
        )
        val resolved = RaceButtonDefaults.resolve(custom, RaceLayout.FORZA)
        val l0 = resolved.first { it.slotId == "left_0" }
        assertEquals("right", RaceButtonDefaults.effectiveZone(l0))
        assertEquals(1.75f, l0.widthScale, 1e-5f)
        assertEquals(0.65f, l0.heightScale, 1e-5f)
        assertEquals(1.0f, l0.posX!!, 1e-5f)
        assertEquals(0.0f, l0.posY!!, 1e-5f)

        val r0 = resolved.first { it.slotId == "right_0" }
        assertEquals("right", RaceButtonDefaults.effectiveZone(r0))
        assertEquals(1.0f, r0.widthScale, 1e-5f)
        assertEquals(1.25f, r0.heightScale, 1e-5f)
        assertEquals(null, r0.posX)
        assertEquals(null, r0.posY)

        // Legacy JSON missing zone/widthScale/heightScale/posX/posY decodes with defaults
        val legacy = """[{"slotId":"left_0","label":"GEAR -","bit":16384,"accent":"neutral","visible":true}]"""
        val decoded = RaceButtonDefaults.decodeSlots(legacy)
        assertEquals(1, decoded.size)
        assertEquals(1.0f, decoded[0].widthScale, 1e-5f)
        assertEquals("left", RaceButtonDefaults.effectiveZone(decoded[0]))
        assertEquals(null, decoded[0].posX)
    }
}
