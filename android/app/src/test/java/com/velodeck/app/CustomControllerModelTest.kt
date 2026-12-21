package com.velodeck.app

import com.velodeck.app.core.ControllerOutputMode
import com.velodeck.app.core.CustomControllerLayout
import com.velodeck.app.core.CustomControllerMath
import com.velodeck.app.core.CustomControllerPresets
import com.velodeck.app.core.CustomMotionConfig
import com.velodeck.app.core.CustomMotionTarget
import com.velodeck.app.core.CustomWidget
import com.velodeck.app.core.CustomWidgetType
import com.velodeck.app.core.KeyboardKeyCatalog
import com.velodeck.app.core.SteerButtonMode
import com.velodeck.app.core.WidgetBinding
import com.velodeck.app.core.WidgetOutput
import com.velodeck.app.core.XInputButtons
import com.velodeck.app.core.ZoneMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomControllerModelTest {

    @Test
    fun sliderMappingCoversBidirectionalDeadzoneAndSteppedDetents() {
        // Center deadzone returns 0
        assertEquals(
            0f,
            CustomControllerMath.mapSliderTouch(
                localPos = 200f,
                span = 400f,
                horizontal = true,
                bidirectional = true,
                deadzone = 0.08f,
                sensitivity = 1.0f,
                stepped = false
            ),
            1e-5f
        )

        // Full left / full right edges
        assertEquals(
            -1f,
            CustomControllerMath.mapSliderTouch(0f, 400f, horizontal = true, bidirectional = true, deadzone = 0.05f, sensitivity = 1.0f, stepped = false),
            1e-5f
        )
        assertEquals(
            1f,
            CustomControllerMath.mapSliderTouch(400f, 400f, horizontal = true, bidirectional = true, deadzone = 0.05f, sensitivity = 1.0f, stepped = false),
            1e-5f
        )

        // Unidirectional stepped throttle detents: 25%, 50%, 100%
        assertEquals(0.25f, CustomControllerMath.mapSliderTouch(80f, 400f, horizontal = true, bidirectional = false, deadzone = 0f, sensitivity = 1.0f, stepped = true), 1e-5f)
        assertEquals(0.50f, CustomControllerMath.mapSliderTouch(200f, 400f, horizontal = true, bidirectional = false, deadzone = 0f, sensitivity = 1.0f, stepped = true), 1e-5f)
        assertEquals(1.00f, CustomControllerMath.mapSliderTouch(350f, 400f, horizontal = true, bidirectional = false, deadzone = 0f, sensitivity = 1.0f, stepped = true), 1e-5f)
    }

    @Test
    fun touchZoneMapsAbsoluteAndRelativeCoordinatesCorrectly() {
        // Absolute top-right corner
        val (ax, ay) = CustomControllerMath.mapTouchZone(
            posX = 400f, posY = 0f, width = 400f, height = 300f,
            anchorX = 0f, anchorY = 0f, mode = ZoneMode.ABSOLUTE, deadzone = 0f, sensitivity = 1.0f
        )
        assertEquals(1f, ax, 1e-5f)
        assertEquals(1f, ay, 1e-5f)

        // Relative drag from anchor
        val (rx, ry) = CustomControllerMath.mapTouchZone(
            posX = 100f, posY = 200f, width = 400f, height = 400f,
            anchorX = 268f, anchorY = 200f, mode = ZoneMode.RELATIVE, deadzone = 0f, sensitivity = 1.0f
        )
        assertEquals(-1f, rx, 1e-5f)
        assertEquals(0f, ry, 1e-5f)
    }

    @Test
    fun aggregateRaceAndGamepadCombinesWidgetsWithoutConflict() {
        val widgets = listOf(
            CustomWidget("slider", CustomWidgetType.SLIDER, WidgetBinding.STEER, "Steer", 0f, 0f, 0.4f, 0.3f),
            CustomWidget("gas", CustomWidgetType.PEDAL, WidgetBinding.THROTTLE, "Gas", 0.8f, 0f, 0.1f, 0.8f),
            CustomWidget("brake", CustomWidgetType.PEDAL, WidgetBinding.BRAKE, "Brake", 0.6f, 0f, 0.1f, 0.8f),
            CustomWidget("btn_a", CustomWidgetType.BUTTON, WidgetBinding.BTN_A, "A", 0.5f, 0.5f, 0.1f, 0.2f),
            CustomWidget("dpad", CustomWidgetType.DPAD, WidgetBinding.DPAD_CLUSTER, "D", 0.4f, 0.4f, 0.2f, 0.3f)
        )
        val outputs = mapOf(
            "slider" to WidgetOutput(x = -0.65f),
            "gas" to WidgetOutput(unit = 0.50f),
            "brake" to WidgetOutput(unit = 0.25f),
            "btn_a" to WidgetOutput(buttonMask = XInputButtons.A),
            "dpad" to WidgetOutput(buttonMask = XInputButtons.DPAD_UP or XInputButtons.DPAD_RIGHT)
        )

        val race = CustomControllerMath.aggregateRace(widgets, outputs)
        assertEquals(-0.65f, race.steer, 1e-5f)
        assertEquals(0.50f, race.throttle, 1e-5f)
        assertEquals(0.25f, race.brake, 1e-5f)
        assertEquals(XInputButtons.A or XInputButtons.DPAD_UP or XInputButtons.DPAD_RIGHT, race.buttons)

        val pad = CustomControllerMath.aggregateGamepad(widgets, outputs)
        assertEquals(-0.65f, pad.lx, 1e-5f)
        assertEquals(0.50f, pad.rt, 1e-5f)
        assertEquals(0.25f, pad.lt, 1e-5f)
        assertEquals(race.buttons, pad.buttons)
    }

    @Test
    fun layoutsJsonRoundTripAndCorruptionFallback() {
        val layouts = CustomControllerPresets.all
        val encoded = CustomControllerMath.encodeLayouts(layouts)
        val decoded = CustomControllerMath.decodeLayouts(encoded)
        assertEquals(layouts.size, decoded.size)
        assertEquals(ControllerOutputMode.RACE, decoded.first().outputMode)

        val fallback = CustomControllerMath.decodeLayouts("{corrupt json")
        assertTrue(fallback.isNotEmpty())
        assertEquals(CustomControllerPresets.forzaSliderWheel.id, fallback.first().id)

        val single = CustomControllerMath.decodeSingleLayout(CustomControllerMath.encodeSingleLayout(CustomControllerPresets.forzaTouchXbox))
        assertNotNull(single)
        assertEquals("Forza Touch Xbox", single!!.name)
    }

    @Test
    fun clampWidgetKeepsBoundsInsideCanvasAndSnapsToGrid() {
        val raw = CustomWidget(
            id = "w1",
            type = CustomWidgetType.BUTTON,
            binding = WidgetBinding.BTN_B,
            label = "Shift+",
            x = 0.95f,
            y = -0.2f,
            w = 0.21f,
            h = 0.25f
        )
        val clamped = CustomControllerMath.clampWidget(raw, gridSnap = true)
        assertTrue(clamped.x + clamped.w <= 1.0001f)
        assertTrue(clamped.y >= 0f)
        // Incompatible binding on PEDAL falls back to allowed binding
        val badPedal = CustomWidget("p1", CustomWidgetType.PEDAL, WidgetBinding.BTN_A, "", 0f, 0f, 0.1f, 0.5f)
        val fixedPedal = CustomControllerMath.clampWidget(badPedal)
        assertEquals(WidgetBinding.THROTTLE, fixedPedal.binding)
    }

    @Test
    fun steerLeftAndRightButtonsAggregateAndCancelCleanly() {
        val widgets = listOf(
            CustomWidget("left", CustomWidgetType.BUTTON, WidgetBinding.STEER_LEFT, "SOL", 0f, 0f, 0.2f, 0.3f, steerStrength = 0.8f),
            CustomWidget("right", CustomWidgetType.BUTTON, WidgetBinding.STEER_RIGHT, "SAĞ", 0.2f, 0f, 0.2f, 0.3f, steerStrength = 1.0f)
        )
        val onlyLeft = CustomControllerMath.aggregateRace(widgets, mapOf("left" to WidgetOutput(x = -0.8f)))
        assertEquals(-0.8f, onlyLeft.steer, 1e-5f)

        val onlyRight = CustomControllerMath.aggregateGamepad(widgets, mapOf("right" to WidgetOutput(x = 1.0f)))
        assertEquals(1.0f, onlyRight.lx, 1e-5f)

        val bothEqual = CustomControllerMath.aggregateRace(
            widgets,
            mapOf("left" to WidgetOutput(x = -0.7f), "right" to WidgetOutput(x = 0.7f))
        )
        assertEquals(0.0f, bothEqual.steer, 1e-5f)
    }

    @Test
    fun steerButtonProgressiveModeRampsAndSurvivesRoundTrip() {
        assertEquals(0.35f, CustomControllerMath.steerRampFraction(0L, 450), 1e-5f)
        assertEquals(0.675f, CustomControllerMath.steerRampFraction(225L, 450), 1e-5f)
        assertEquals(1.0f, CustomControllerMath.steerRampFraction(450L, 450), 1e-5f)
        assertEquals(1.0f, CustomControllerMath.steerRampFraction(5000L, 450), 1e-5f)

        val widget = CustomWidget(
            id = "steer_prog",
            type = CustomWidgetType.BUTTON,
            binding = WidgetBinding.STEER_LEFT,
            label = "SOL",
            x = 0f, y = 0f, w = 0.2f, h = 0.3f,
            steerStrength = 2f,
            steerMode = SteerButtonMode.PROGRESSIVE,
            steerRampMs = 9999
        )
        val layout = CustomControllerLayout("prog", "Progressive", ControllerOutputMode.RACE, false, listOf(widget))
        val decoded = CustomControllerMath.decodeSingleLayout(CustomControllerMath.encodeSingleLayout(layout))
        assertNotNull(decoded)
        val decodedWidget = decoded!!.widgets.first()
        assertEquals(SteerButtonMode.PROGRESSIVE, decodedWidget.steerMode)
        assertEquals(1.0f, decodedWidget.steerStrength, 1e-5f)
        assertEquals(1500, decodedWidget.steerRampMs)
    }

    @Test
    fun legacyLayoutJsonWithoutSteerModeDefaultsToArcade() {
        val legacyJson = """
            {"id":"legacy","name":"Eski","outputMode":"RACE","gridSnap":false,"widgets":[
              {"id":"l","type":"BUTTON","binding":"STEER_LEFT","label":"SOL","x":0.0,"y":0.0,"w":0.2,"h":0.3}
            ]}
        """.trimIndent()
        val decoded = CustomControllerMath.decodeSingleLayout(legacyJson)
        assertNotNull(decoded)
        val widget = decoded!!.widgets.first()
        assertEquals(SteerButtonMode.ARCADE, widget.steerMode)
        assertEquals(450, widget.steerRampMs)
    }

    @Test
    fun buttonSteerPresetAndPedalStepsRoundTrip() {
        val preset = CustomControllerPresets.defaultById(CustomControllerPresets.buttonSteerRace.id)
        assertNotNull(preset)
        assertTrue(preset!!.widgets.any { it.binding == WidgetBinding.STEER_LEFT })
        assertTrue(preset.widgets.any { it.binding == WidgetBinding.STEER_RIGHT })

        val customStepsWidget = CustomWidget(
            id = "p_custom",
            type = CustomWidgetType.PEDAL,
            binding = WidgetBinding.THROTTLE,
            label = "GAZ",
            x = 0.8f, y = 0.1f, w = 0.14f, h = 0.8f,
            pedalSteps = listOf(10, 30, 60, 100)
        )
        val layout = CustomControllerLayout("usr_steps", "Step Test", ControllerOutputMode.RACE, true, listOf(customStepsWidget))
        val decoded = CustomControllerMath.decodeSingleLayout(CustomControllerMath.encodeSingleLayout(layout))
        assertNotNull(decoded)
        assertEquals(listOf(10, 30, 60, 100), decoded!!.widgets.first().pedalSteps)
    }

    @Test
    fun keyboardKeyWidgetSanitizesSpecAndIgnoresPadOutputs() {
        val widget = CustomWidget(
            id = "k1",
            type = CustomWidgetType.KEY_BUTTON,
            binding = WidgetBinding.KEYBOARD_KEY,
            label = "Shift W",
            x = 0f, y = 0f, w = 0.15f, h = 0.25f,
            keyboardKey = "W",
            keyboardMods = "win,shift,shift,bogus"
        )
        val clamped = CustomControllerMath.clampWidget(widget)
        assertEquals("w", clamped.keyboardKey)
        assertEquals("shift,win", clamped.keyboardMods)
        assertEquals("shift+win+w", CustomControllerMath.keyboardSpec(clamped))
        assertEquals("Shift + Win + W", CustomControllerMath.keyboardDisplay(clamped))

        // Unknown keys fall back to "w"; catalog covers letters/digits/F-keys.
        assertEquals("w", KeyboardKeyCatalog.normalizeKey("no_such_key"))
        assertEquals("f5", KeyboardKeyCatalog.normalizeKey(" F5 "))
        assertEquals("space", KeyboardKeyCatalog.normalizeKey("space"))
        assertEquals("", KeyboardKeyCatalog.normalizeMods("bogus,also_bad"))

        // Keyboard buttons never leak into race/gamepad frames.
        val padBtn = CustomWidget("a", CustomWidgetType.BUTTON, WidgetBinding.BTN_A, "A", 0f, 0f, 0.1f, 0.2f)
        val outputs = mapOf(
            "k1" to WidgetOutput(),
            "a" to WidgetOutput(buttonMask = XInputButtons.A)
        )
        val race = CustomControllerMath.aggregateRace(listOf(clamped, padBtn), outputs)
        assertEquals(0f, race.steer, 1e-5f)
        assertEquals(XInputButtons.A, race.buttons)
        val pad = CustomControllerMath.aggregateGamepad(listOf(clamped, padBtn), outputs)
        assertEquals(XInputButtons.A, pad.buttons)

        // Round-trip + legacy JSON without keyboard fields.
        val layout = CustomControllerLayout("kb", "KB", ControllerOutputMode.RACE, false, listOf(clamped))
        val decoded = CustomControllerMath.decodeSingleLayout(CustomControllerMath.encodeSingleLayout(layout))
        assertNotNull(decoded)
        assertEquals("w", decoded!!.widgets.first().keyboardKey)
        assertEquals("shift,win", decoded.widgets.first().keyboardMods)

        val legacyJson = """
            {"id":"legacy_kb","name":"Eski KB","outputMode":"RACE","gridSnap":false,"widgets":[
              {"id":"k","type":"KEY_BUTTON","binding":"KEYBOARD_KEY","label":"W","x":0.0,"y":0.0,"w":0.15,"h":0.25}
            ]}
        """.trimIndent()
        val legacy = CustomControllerMath.decodeSingleLayout(legacyJson)
        assertNotNull(legacy)
        assertEquals("w", legacy!!.widgets.first().keyboardKey)
        assertEquals("", legacy.widgets.first().keyboardMods)
    }

    @Test
    fun keyboardRacePresetContainsWasdKeyButtons() {
        val preset = CustomControllerPresets.defaultById(CustomControllerPresets.keyboardRace.id)
        assertNotNull(preset)
        val keyWidgets = preset!!.widgets.filter { it.type == CustomWidgetType.KEY_BUTTON }
        assertEquals(8, keyWidgets.size)
        assertTrue(keyWidgets.any { it.keyboardKey == "w" })
        assertTrue(keyWidgets.any { it.keyboardKey == "a" })
        assertTrue(keyWidgets.any { it.keyboardKey == "s" })
        assertTrue(keyWidgets.any { it.keyboardKey == "d" })
        assertTrue(keyWidgets.any { it.keyboardKey == "space" })
        assertTrue(keyWidgets.all { it.binding == WidgetBinding.KEYBOARD_KEY })
    }

    @Test
    fun steerButtonPercentageAndSteppedZonesMapCleanly() {
        val fixedLeft = CustomWidget(
            id = "sl_35",
            type = CustomWidgetType.BUTTON,
            binding = WidgetBinding.STEER_LEFT,
            label = "SOL",
            x = 0f, y = 0f, w = 0.2f, h = 0.3f,
            steerStrength = 0.35f,
            steerStepped = false
        )
        assertEquals(-0.35f, CustomControllerMath.mapSteerButtonOutput(50f, 200f, fixedLeft), 1e-5f)

        val tinyRight = CustomControllerMath.clampWidget(
            fixedLeft.copy(binding = WidgetBinding.STEER_RIGHT, steerStrength = 0.01f)
        )
        assertEquals(0.05f, tinyRight.steerStrength, 1e-5f)
        assertEquals(0.05f, CustomControllerMath.mapSteerButtonOutput(10f, 100f, tinyRight), 1e-5f)

        // Stepped zones: STEER_RIGHT increases left -> right; STEER_LEFT increases right -> left
        val steppedRight = CustomWidget(
            id = "sr_step",
            type = CustomWidgetType.BUTTON,
            binding = WidgetBinding.STEER_RIGHT,
            label = "SAĞ",
            x = 0.2f, y = 0f, w = 0.2f, h = 0.3f,
            steerStepped = true,
            steerSteps = listOf(25, 50, 100)
        )
        assertEquals(0.25f, CustomControllerMath.mapSteerButtonOutput(15f, 300f, steppedRight), 1e-5f)
        assertEquals(0.50f, CustomControllerMath.mapSteerButtonOutput(150f, 300f, steppedRight), 1e-5f)
        assertEquals(1.00f, CustomControllerMath.mapSteerButtonOutput(285f, 300f, steppedRight), 1e-5f)

        val steppedLeft = steppedRight.copy(id = "sl_step", binding = WidgetBinding.STEER_LEFT)
        assertEquals(-1.00f, CustomControllerMath.mapSteerButtonOutput(15f, 300f, steppedLeft), 1e-5f)
        assertEquals(-0.50f, CustomControllerMath.mapSteerButtonOutput(150f, 300f, steppedLeft), 1e-5f)
        assertEquals(-0.25f, CustomControllerMath.mapSteerButtonOutput(285f, 300f, steppedLeft), 1e-5f)

        // Multiple left steer buttons at different percentages aggregate cleanly
        val left30 = fixedLeft.copy(id = "l30", steerStrength = 0.30f)
        val left100 = fixedLeft.copy(id = "l100", steerStrength = 1.00f)
        val agg30 = CustomControllerMath.aggregateRace(listOf(left30, left100), mapOf("l30" to WidgetOutput(x = -0.30f)))
        assertEquals(-0.30f, agg30.steer, 1e-5f)
        val agg100 = CustomControllerMath.aggregateRace(listOf(left30, left100), mapOf("l100" to WidgetOutput(x = -1.00f)))
        assertEquals(-1.00f, agg100.steer, 1e-5f)

        val layout = CustomControllerLayout("step_btn", "Stepped", ControllerOutputMode.RACE, false, listOf(steppedLeft))
        val decoded = CustomControllerMath.decodeSingleLayout(CustomControllerMath.encodeSingleLayout(layout))
        assertNotNull(decoded)
        assertTrue(decoded!!.widgets.first().steerStepped)
        assertEquals(listOf(25, 50, 100), decoded.widgets.first().steerSteps)
    }

    @Test
    fun motionSensorAggregatesAndSanitizesBackwardCompatibly() {
        val widgets = listOf(
            CustomWidget("sl", CustomWidgetType.SLIDER, WidgetBinding.STEER, "Steer", 0f, 0f, 0.4f, 0.3f)
        )
        val disabled = CustomMotionConfig(enabled = false, target = CustomMotionTarget.STEER)
        val enabledRace = CustomMotionConfig(enabled = true, target = CustomMotionTarget.STEER)

        assertEquals(0f, CustomControllerMath.aggregateRace(widgets, emptyMap(), motionRoll = 0.7f, motion = disabled).steer, 1e-5f)
        assertEquals(0.7f, CustomControllerMath.aggregateRace(widgets, emptyMap(), motionRoll = 0.7f, motion = enabledRace).steer, 1e-5f)
        // Dominant touch input overrides smaller sensor tilt
        assertEquals(-0.9f, CustomControllerMath.aggregateRace(widgets, mapOf("sl" to WidgetOutput(x = -0.9f)), motionRoll = 0.4f, motion = enabledRace).steer, 1e-5f)

        val enabledRxy = CustomMotionConfig(enabled = true, target = CustomMotionTarget.RIGHT_STICK_XY)
        val padFrame = CustomControllerMath.aggregateGamepad(emptyList(), emptyMap(), motionRoll = 0.55f, motionPitch = -0.4f, motion = enabledRxy)
        assertEquals(0f, padFrame.lx, 1e-5f)
        assertEquals(0.55f, padFrame.rx, 1e-5f)
        assertEquals(-0.4f, padFrame.ry, 1e-5f)

        val sanitized = CustomControllerMath.sanitizeMotion(
            CustomMotionConfig(enabled = true, sensitivity = 9f, maxAngleDeg = 5f, deadzone = 1f, linearity = 0.1f, smoothing = 2f, sensorSource = "bogus")
        )
        assertEquals(2.0f, sanitized.sensitivity, 1e-5f)
        assertEquals(25f, sanitized.maxAngleDeg, 1e-5f)
        assertEquals(0.20f, sanitized.deadzone, 1e-5f)
        assertEquals(0.7f, sanitized.linearity, 1e-5f)
        assertEquals(0.65f, sanitized.smoothing, 1e-5f)
        assertEquals("auto", sanitized.sensorSource)

        // Legacy layout JSON without "motion" field decodes safely with motion disabled
        val legacyJson = """{"id":"old","name":"Legacy","outputMode":"RACE","gridSnap":true,"widgets":[]}"""
        val decoded = CustomControllerMath.decodeSingleLayout(legacyJson)
        assertNotNull(decoded)
        assertEquals(false, decoded!!.motion.enabled)
    }
}
