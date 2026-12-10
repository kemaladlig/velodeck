package com.velodeck.app

import com.velodeck.app.core.ControllerOutputMode
import com.velodeck.app.core.CustomControllerLayout
import com.velodeck.app.core.CustomControllerMath
import com.velodeck.app.core.CustomControllerPresets
import com.velodeck.app.core.CustomWidget
import com.velodeck.app.core.CustomWidgetType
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
        assertEquals("Forza Alanlı Xbox", single!!.name)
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
}
