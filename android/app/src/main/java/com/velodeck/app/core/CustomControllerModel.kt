package com.velodeck.app.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

@Serializable
enum class ControllerOutputMode(val label: String) {
    RACE("Wheel / vJoy"),
    GAMEPAD("Xbox 360 Pad")
}

@Serializable
enum class CustomWidgetType(val label: String, val description: String) {
    BUTTON("Button", "Hold or toggle a button"),
    SLIDER("Slider", "Horizontal/vertical slider for steering or pedals"),
    TOUCH_ZONE("Touch Area", "Free-direction or analog touch area"),
    PEDAL("Pedal", "Analog or stepped vertical pedal"),
    THUMBSTICK("Analog Stick", "Classic 2D stick"),
    DPAD("D-Pad", "4-way digital pad"),
    KEY_BUTTON("Keyboard Key", "Mimics any PC key (W, Space, F5, Shift+W)")
}

@Serializable
enum class WidgetBinding(
    val label: String,
    val buttonBit: Int = 0,
    val isBidirectional: Boolean = false,
    val isUnitAxis: Boolean = false,
    val is2DStick: Boolean = false,
    val isSteerButton: Boolean = false
) {
    STEER("Steering (X)", isBidirectional = true),
    STEER_LEFT("Turn Left ◀", isSteerButton = true),
    STEER_RIGHT("Turn Right ▶", isSteerButton = true),
    THROTTLE("Throttle (RT)", isUnitAxis = true),
    BRAKE("Brake (LT)", isUnitAxis = true),
    LEFT_STICK("Left Stick (2D)", isBidirectional = true, is2DStick = true),
    RIGHT_STICK("Right Stick (2D)", isBidirectional = true, is2DStick = true),
    LEFT_STICK_X("Left Stick X", isBidirectional = true),
    RIGHT_STICK_X("Right Stick X", isBidirectional = true),
    DPAD_CLUSTER("D-Pad (4-way)"),
    KEYBOARD_KEY("Keyboard Key"),

    BTN_A("A", buttonBit = XInputButtons.A),
    BTN_B("B", buttonBit = XInputButtons.B),
    BTN_X("X", buttonBit = XInputButtons.X),
    BTN_Y("Y", buttonBit = XInputButtons.Y),
    BTN_LB("LB", buttonBit = XInputButtons.LB),
    BTN_RB("RB", buttonBit = XInputButtons.RB),
    BTN_BACK("BACK", buttonBit = XInputButtons.BACK),
    BTN_START("START", buttonBit = XInputButtons.START),
    BTN_LS("LS (L3)", buttonBit = XInputButtons.LEFT_THUMB),
    BTN_RS("RS (R3)", buttonBit = XInputButtons.RIGHT_THUMB),
    BTN_DPAD_UP("D-Pad ▲", buttonBit = XInputButtons.DPAD_UP),
    BTN_DPAD_DOWN("D-Pad ▼", buttonBit = XInputButtons.DPAD_DOWN),
    BTN_DPAD_LEFT("D-Pad ◀", buttonBit = XInputButtons.DPAD_LEFT),
    BTN_DPAD_RIGHT("D-Pad ▶", buttonBit = XInputButtons.DPAD_RIGHT);

    companion object {
        val allButtons: List<WidgetBinding> = entries.filter { it.buttonBit != 0 }

        fun allowedFor(type: CustomWidgetType): List<WidgetBinding> = when (type) {
            CustomWidgetType.BUTTON -> listOf(STEER_LEFT, STEER_RIGHT) + allButtons
            CustomWidgetType.SLIDER -> listOf(STEER, LEFT_STICK_X, RIGHT_STICK_X, THROTTLE, BRAKE)
            CustomWidgetType.TOUCH_ZONE -> listOf(STEER, LEFT_STICK_X, LEFT_STICK, RIGHT_STICK, RIGHT_STICK_X)
            CustomWidgetType.PEDAL -> listOf(THROTTLE, BRAKE)
            CustomWidgetType.THUMBSTICK -> listOf(LEFT_STICK, RIGHT_STICK)
            CustomWidgetType.DPAD -> listOf(DPAD_CLUSTER)
            CustomWidgetType.KEY_BUTTON -> listOf(KEYBOARD_KEY)
        }
    }
}

@Serializable
enum class WidgetShape(val label: String) {
    RECT("Box"),
    PILL("Pill"),
    ROUND("Round")
}

@Serializable
enum class WidgetAccent(val label: String) {
    CYAN("Cyan"),
    EMERALD("Emerald"),
    AMBER("Amber"),
    CRIMSON("Crimson"),
    VIOLET("Violet"),
    NEUTRAL("Neutral")
}

@Serializable
enum class SliderBehavior(val label: String) {
    AUTO_CENTER("Auto-center"),
    STICKY("Sticky")
}

@Serializable
enum class ZoneMode(val label: String) {
    ABSOLUTE("Absolute"),
    RELATIVE("Relative Drag")
}

@Serializable
enum class SteerButtonMode(val label: String, val description: String) {
    ARCADE("Instant (Arcade)", "Full power applies instantly while held"),
    PROGRESSIVE("Ramped (Progressive)", "Power ramps up for smooth lane changes")
}

/**
 * Catalog of PC keys a KEY_BUTTON widget can mimic. Wire names must stay in
 * sync with `SAFE_KEYS` in `pc/server/input_engine.py`; the spec sent to the
 * PC ("shift+w") is validated against that allowlist there as well.
 */
object KeyboardKeyCatalog {
    data class KeyOption(val wire: String, val label: String)

    /** Modifier wire names in canonical press order. */
    val modifierWires: List<String> = listOf("ctrl", "shift", "alt", "win")

    val modifiers: List<KeyOption> = listOf(
        KeyOption("ctrl", "Ctrl"),
        KeyOption("shift", "Shift"),
        KeyOption("alt", "Alt"),
        KeyOption("win", "Win")
    )

    val keys: List<KeyOption> = buildList {
        for (c in 'a'..'z') add(KeyOption(c.toString(), c.uppercaseChar().toString()))
        for (d in 0..9) add(KeyOption(d.toString(), d.toString()))
        for (f in 1..12) add(KeyOption("f$f", "F$f"))
        add(KeyOption("space", "Space"))
        add(KeyOption("enter", "Enter"))
        add(KeyOption("escape", "Esc"))
        add(KeyOption("tab", "Tab"))
        add(KeyOption("backspace", "⌫"))
        add(KeyOption("delete", "Del"))
        add(KeyOption("insert", "Ins"))
        add(KeyOption("home", "Home"))
        add(KeyOption("end", "End"))
        add(KeyOption("pageup", "PgUp"))
        add(KeyOption("pagedown", "PgDn"))
        add(KeyOption("up", "↑"))
        add(KeyOption("down", "↓"))
        add(KeyOption("left", "←"))
        add(KeyOption("right", "→"))
        add(KeyOption("capslock", "Caps"))
        add(KeyOption("minus", "-"))
        add(KeyOption("equal", "="))
        add(KeyOption("comma", ","))
        add(KeyOption("period", "."))
        add(KeyOption("slash", "/"))
        add(KeyOption("backslash", "\\"))
        add(KeyOption("semicolon", ";"))
        add(KeyOption("apostrophe", "'"))
        add(KeyOption("lbracket", "["))
        add(KeyOption("rbracket", "]"))
        add(KeyOption("grave", "`"))
        for (d in 0..9) add(KeyOption("numpad$d", "Num$d"))
    }

    private val wireSet: Set<String> = keys.map { it.wire }.toSet()

    fun isValidKey(wire: String): Boolean = wire in wireSet

    fun labelFor(wire: String): String = keys.firstOrNull { it.wire == wire }?.label ?: wire.uppercase()

    fun normalizeKey(raw: String): String {
        val clean = raw.trim().lowercase()
        return if (clean in wireSet) clean else "w"
    }

    /** Canonical comma-joined modifier list ("shift,win"); unknown/duplicate entries dropped. */
    fun normalizeMods(raw: String): String {
        val wanted = raw.split(",").map { it.trim().lowercase() }.toSet()
        return modifierWires.filter { it in wanted }.joinToString(",")
    }

    fun modsList(raw: String): List<String> {
        val clean = normalizeMods(raw)
        return if (clean.isEmpty()) emptyList() else clean.split(",")
    }

    /** Wire spec sent to the PC, e.g. "shift+w". */
    fun spec(key: String, mods: String): String =
        (modsList(mods) + normalizeKey(key)).joinToString("+")

    /** Human readable spec for labels/inspector, e.g. "Shift + W". */
    fun displaySpec(key: String, mods: String): String =
        (modsList(mods).map { mod -> modifiers.first { it.wire == mod }.label } + labelFor(normalizeKey(key)))
            .joinToString(" + ")
}

@Serializable
data class CustomWidget(
    val id: String,
    val type: CustomWidgetType,
    val binding: WidgetBinding,
    val label: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val shape: WidgetShape = WidgetShape.RECT,
    val accent: WidgetAccent = WidgetAccent.CYAN,
    val toggleMode: Boolean = false,
    val horizontal: Boolean = true,
    val sliderBehavior: SliderBehavior = SliderBehavior.AUTO_CENTER,
    val zoneMode: ZoneMode = ZoneMode.ABSOLUTE,
    val pedalMode: String = PedalMode.STEPPED_3.wireName,
    val pedalSteps: List<Int> = DEFAULT_PEDAL_STEPS,
    val sensitivity: Float = 1.0f,
    val deadzone: Float = 0.04f,
    val stepped: Boolean = false,
    val steerStrength: Float = 1.0f,
    val steerMode: SteerButtonMode = SteerButtonMode.ARCADE,
    val steerRampMs: Int = 450,
    val steerStepped: Boolean = false,
    val steerSteps: List<Int> = listOf(35, 70, 100),
    /** KEY_BUTTON only: PC key wire name ("w", "space", "f5", ...). */
    val keyboardKey: String = "w",
    /** KEY_BUTTON only: comma-joined modifier wire names ("shift,ctrl"), canonical order. */
    val keyboardMods: String = ""
)

@Serializable
enum class CustomMotionTarget(val wireName: String, val label: String, val is2D: Boolean) {
    STEER("steer", "Steering (X)", false),
    LEFT_STICK_X("lx", "Left Stick X", false),
    LEFT_STICK_XY("lxy", "Left Stick X + Y", true),
    RIGHT_STICK_X("rx", "Right Stick X", false),
    RIGHT_STICK_XY("rxy", "Right Stick X + Y", true)
}

@Serializable
data class CustomMotionConfig(
    val enabled: Boolean = false,
    val target: CustomMotionTarget = CustomMotionTarget.STEER,
    val sensitivity: Float = 1.0f,
    val maxAngleDeg: Float = 55f,
    val deadzone: Float = 0.03f,
    val linearity: Float = 1.35f,
    val smoothing: Float = 0.25f,
    val invert: Boolean = false,
    val sensorSource: String = SteeringSensorSource.AUTO.wireName
) {
    fun toSteeringConfig(): SteeringConfig = SteeringConfig(
        sensitivity = sensitivity.coerceIn(0.5f, 2.0f),
        maxAngleDeg = maxAngleDeg.coerceIn(25f, 90f),
        deadzone = deadzone.coerceIn(0f, 0.20f),
        linearity = linearity.coerceIn(0.7f, 2.5f),
        smoothing = smoothing.coerceIn(0f, 0.65f),
        invert = invert,
        sensorSource = SteeringSensorSource.fromWire(sensorSource)
    )
}

@Serializable
data class CustomControllerLayout(
    val id: String,
    val name: String,
    val outputMode: ControllerOutputMode = ControllerOutputMode.RACE,
    val gridSnap: Boolean = true,
    val widgets: List<CustomWidget> = emptyList(),
    val motion: CustomMotionConfig = CustomMotionConfig()
)

data class WidgetOutput(
    val x: Float = 0f,
    val y: Float = 0f,
    val unit: Float = 0f,
    val buttonMask: Int = 0
)

data class CombinedRaceFrame(
    val steer: Float,
    val throttle: Float,
    val brake: Float,
    val buttons: Int
)

data class CombinedGamepadFrame(
    val lx: Float,
    val ly: Float,
    val rx: Float,
    val ry: Float,
    val lt: Float,
    val rt: Float,
    val buttons: Int
)

object CustomControllerPresets {
    val forzaSliderWheel = CustomControllerLayout(
        id = "tpl_forza_slider",
        name = "Forza Slider Wheel",
        outputMode = ControllerOutputMode.RACE,
        gridSnap = true,
        widgets = listOf(
            CustomWidget(
                id = "w_steer_slider",
                type = CustomWidgetType.SLIDER,
                binding = WidgetBinding.STEER,
                label = "STEERING",
                x = 0.03f, y = 0.44f, w = 0.44f, h = 0.34f,
                shape = WidgetShape.PILL,
                accent = WidgetAccent.CYAN,
                horizontal = true,
                sliderBehavior = SliderBehavior.AUTO_CENTER,
                sensitivity = 1.0f,
                deadzone = 0.03f
            ),
            CustomWidget(
                id = "w_shift_down",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_X,
                label = "GEAR - (X)",
                x = 0.03f, y = 0.08f, w = 0.14f, h = 0.22f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.VIOLET
            ),
            CustomWidget(
                id = "w_shift_up",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_B,
                label = "GEAR + (B)",
                x = 0.19f, y = 0.08f, w = 0.14f, h = 0.22f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.EMERALD
            ),
            CustomWidget(
                id = "w_rewind",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_Y,
                label = "REWIND",
                x = 0.35f, y = 0.08f, w = 0.12f, h = 0.22f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.AMBER
            ),
            CustomWidget(
                id = "w_handbrake",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_A,
                label = "HANDBRAKE",
                x = 0.49f, y = 0.48f, w = 0.16f, h = 0.30f,
                shape = WidgetShape.ROUND,
                accent = WidgetAccent.CRIMSON
            ),
            CustomWidget(
                id = "w_back",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_BACK,
                label = "MAP",
                x = 0.49f, y = 0.08f, w = 0.08f, h = 0.16f,
                shape = WidgetShape.PILL,
                accent = WidgetAccent.NEUTRAL
            ),
            CustomWidget(
                id = "w_start",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_START,
                label = "MENU",
                x = 0.58f, y = 0.08f, w = 0.08f, h = 0.16f,
                shape = WidgetShape.PILL,
                accent = WidgetAccent.NEUTRAL
            ),
            CustomWidget(
                id = "w_brake_pedal",
                type = CustomWidgetType.PEDAL,
                binding = WidgetBinding.BRAKE,
                label = "BRAKE",
                x = 0.68f, y = 0.08f, w = 0.14f, h = 0.84f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.CRIMSON,
                pedalMode = PedalMode.STEPPED_3.wireName
            ),
            CustomWidget(
                id = "w_gas_pedal",
                type = CustomWidgetType.PEDAL,
                binding = WidgetBinding.THROTTLE,
                label = "THROTTLE",
                x = 0.84f, y = 0.08f, w = 0.14f, h = 0.84f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.EMERALD,
                pedalMode = PedalMode.STEPPED_3.wireName
            )
        )
    )

    val forzaTouchXbox = CustomControllerLayout(
        id = "tpl_forza_zone",
        name = "Forza Touch Xbox",
        outputMode = ControllerOutputMode.GAMEPAD,
        gridSnap = true,
        widgets = listOf(
            CustomWidget(
                id = "w_zone_steer",
                type = CustomWidgetType.TOUCH_ZONE,
                binding = WidgetBinding.LEFT_STICK_X,
                label = "TOUCH AREA (STEER)",
                x = 0.03f, y = 0.12f, w = 0.42f, h = 0.78f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.CYAN,
                zoneMode = ZoneMode.ABSOLUTE,
                sensitivity = 1.0f,
                deadzone = 0.04f
            ),
            CustomWidget(
                id = "w_btn_x",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_X,
                label = "GEAR -",
                x = 0.47f, y = 0.12f, w = 0.10f, h = 0.22f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.VIOLET
            ),
            CustomWidget(
                id = "w_btn_b",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_B,
                label = "GEAR +",
                x = 0.58f, y = 0.12f, w = 0.10f, h = 0.22f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.EMERALD
            ),
            CustomWidget(
                id = "w_btn_a",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_A,
                label = "HANDBRAKE (A)",
                x = 0.47f, y = 0.38f, w = 0.21f, h = 0.24f,
                shape = WidgetShape.PILL,
                accent = WidgetAccent.CRIMSON
            ),
            CustomWidget(
                id = "w_btn_y",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_Y,
                label = "REWIND (Y)",
                x = 0.47f, y = 0.66f, w = 0.21f, h = 0.24f,
                shape = WidgetShape.PILL,
                accent = WidgetAccent.AMBER
            ),
            CustomWidget(
                id = "w_zone_lt",
                type = CustomWidgetType.PEDAL,
                binding = WidgetBinding.BRAKE,
                label = "BRAKE (LT)",
                x = 0.70f, y = 0.10f, w = 0.13f, h = 0.80f,
                accent = WidgetAccent.CRIMSON,
                pedalMode = PedalMode.ANALOG_UP.wireName
            ),
            CustomWidget(
                id = "w_zone_rt",
                type = CustomWidgetType.PEDAL,
                binding = WidgetBinding.THROTTLE,
                label = "THROTTLE (RT)",
                x = 0.85f, y = 0.10f, w = 0.13f, h = 0.80f,
                accent = WidgetAccent.EMERALD,
                pedalMode = PedalMode.ANALOG_UP.wireName
            )
        )
    )

    val classicCustomXbox = CustomControllerLayout(
        id = "tpl_classic_xbox",
        name = "Custom Xbox",
        outputMode = ControllerOutputMode.GAMEPAD,
        gridSnap = true,
        widgets = listOf(
            CustomWidget(
                id = "w_lb", type = CustomWidgetType.BUTTON, binding = WidgetBinding.BTN_LB,
                label = "LB", x = 0.03f, y = 0.06f, w = 0.13f, h = 0.14f, shape = WidgetShape.PILL, accent = WidgetAccent.NEUTRAL
            ),
            CustomWidget(
                id = "w_lt", type = CustomWidgetType.PEDAL, binding = WidgetBinding.BRAKE,
                label = "LT", x = 0.18f, y = 0.06f, w = 0.11f, h = 0.30f, accent = WidgetAccent.CRIMSON, pedalMode = PedalMode.ANALOG_DOWN.wireName
            ),
            CustomWidget(
                id = "w_rt", type = CustomWidgetType.PEDAL, binding = WidgetBinding.THROTTLE,
                label = "RT", x = 0.71f, y = 0.06f, w = 0.11f, h = 0.30f, accent = WidgetAccent.EMERALD, pedalMode = PedalMode.ANALOG_DOWN.wireName
            ),
            CustomWidget(
                id = "w_rb", type = CustomWidgetType.BUTTON, binding = WidgetBinding.BTN_RB,
                label = "RB", x = 0.84f, y = 0.06f, w = 0.13f, h = 0.14f, shape = WidgetShape.PILL, accent = WidgetAccent.NEUTRAL
            ),
            CustomWidget(
                id = "w_ls", type = CustomWidgetType.THUMBSTICK, binding = WidgetBinding.LEFT_STICK,
                label = "L", x = 0.04f, y = 0.38f, w = 0.24f, h = 0.54f, shape = WidgetShape.ROUND, accent = WidgetAccent.CYAN
            ),
            CustomWidget(
                id = "w_dpad", type = CustomWidgetType.DPAD, binding = WidgetBinding.DPAD_CLUSTER,
                label = "D-PAD", x = 0.30f, y = 0.50f, w = 0.18f, h = 0.42f, shape = WidgetShape.RECT, accent = WidgetAccent.NEUTRAL
            ),
            CustomWidget(
                id = "w_rs", type = CustomWidgetType.THUMBSTICK, binding = WidgetBinding.RIGHT_STICK,
                label = "R", x = 0.52f, y = 0.50f, w = 0.20f, h = 0.44f, shape = WidgetShape.ROUND, accent = WidgetAccent.CYAN
            ),
            CustomWidget(
                id = "w_y", type = CustomWidgetType.BUTTON, binding = WidgetBinding.BTN_Y,
                label = "Y", x = 0.81f, y = 0.40f, w = 0.08f, h = 0.17f, shape = WidgetShape.ROUND, accent = WidgetAccent.AMBER
            ),
            CustomWidget(
                id = "w_x", type = CustomWidgetType.BUTTON, binding = WidgetBinding.BTN_X,
                label = "X", x = 0.73f, y = 0.56f, w = 0.08f, h = 0.17f, shape = WidgetShape.ROUND, accent = WidgetAccent.CYAN
            ),
            CustomWidget(
                id = "w_b", type = CustomWidgetType.BUTTON, binding = WidgetBinding.BTN_B,
                label = "B", x = 0.89f, y = 0.56f, w = 0.08f, h = 0.17f, shape = WidgetShape.ROUND, accent = WidgetAccent.CRIMSON
            ),
            CustomWidget(
                id = "w_a", type = CustomWidgetType.BUTTON, binding = WidgetBinding.BTN_A,
                label = "A", x = 0.81f, y = 0.72f, w = 0.08f, h = 0.17f, shape = WidgetShape.ROUND, accent = WidgetAccent.EMERALD
            )
        )
    )

    val blankCanvas = CustomControllerLayout(
        id = "tpl_blank",
        name = "Blank Canvas",
        outputMode = ControllerOutputMode.RACE,
        gridSnap = true,
        widgets = listOf(
            CustomWidget(
                id = "w_blank_slider", type = CustomWidgetType.SLIDER, binding = WidgetBinding.STEER,
                label = "SLIDER", x = 0.06f, y = 0.35f, w = 0.40f, h = 0.32f, shape = WidgetShape.PILL, accent = WidgetAccent.CYAN
            ),
            CustomWidget(
                id = "w_blank_a", type = CustomWidgetType.BUTTON, binding = WidgetBinding.BTN_A,
                label = "A", x = 0.78f, y = 0.36f, w = 0.14f, h = 0.28f, shape = WidgetShape.ROUND, accent = WidgetAccent.EMERALD
            )
        )
    )

    val buttonSteerRace = CustomControllerLayout(
        id = "tpl_button_steer_race",
        name = "Button Steering",
        outputMode = ControllerOutputMode.RACE,
        gridSnap = true,
        widgets = listOf(
            CustomWidget(
                id = "w_steer_left",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.STEER_LEFT,
                label = "LEFT ◀",
                x = 0.03f, y = 0.44f, w = 0.21f, h = 0.46f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.CYAN,
                steerStrength = 1.0f
            ),
            CustomWidget(
                id = "w_steer_right",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.STEER_RIGHT,
                label = "RIGHT ▶",
                x = 0.26f, y = 0.44f, w = 0.21f, h = 0.46f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.CYAN,
                steerStrength = 1.0f
            ),
            CustomWidget(
                id = "w_bs_shift_down",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_X,
                label = "GEAR -",
                x = 0.03f, y = 0.08f, w = 0.14f, h = 0.24f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.VIOLET
            ),
            CustomWidget(
                id = "w_bs_shift_up",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_B,
                label = "GEAR +",
                x = 0.19f, y = 0.08f, w = 0.14f, h = 0.24f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.EMERALD
            ),
            CustomWidget(
                id = "w_bs_rewind",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_Y,
                label = "REWIND",
                x = 0.35f, y = 0.08f, w = 0.12f, h = 0.24f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.AMBER
            ),
            CustomWidget(
                id = "w_bs_handbrake",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_A,
                label = "HANDBRAKE",
                x = 0.49f, y = 0.50f, w = 0.16f, h = 0.34f,
                shape = WidgetShape.ROUND,
                accent = WidgetAccent.CRIMSON
            ),
            CustomWidget(
                id = "w_bs_brake",
                type = CustomWidgetType.PEDAL,
                binding = WidgetBinding.BRAKE,
                label = "BRAKE",
                x = 0.68f, y = 0.08f, w = 0.14f, h = 0.84f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.CRIMSON,
                pedalMode = PedalMode.STEPPED_3.wireName,
                pedalSteps = DEFAULT_PEDAL_STEPS
            ),
            CustomWidget(
                id = "w_bs_gas",
                type = CustomWidgetType.PEDAL,
                binding = WidgetBinding.THROTTLE,
                label = "THROTTLE",
                x = 0.84f, y = 0.08f, w = 0.14f, h = 0.84f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.EMERALD,
                pedalMode = PedalMode.STEPPED_3.wireName,
                pedalSteps = DEFAULT_PEDAL_STEPS
            )
        )
    )

    val keyboardRace = CustomControllerLayout(
        id = "tpl_keyboard_race",
        name = "Keyboard Racing (WASD)",
        outputMode = ControllerOutputMode.RACE,
        gridSnap = true,
        widgets = listOf(
            CustomWidget(
                id = "w_kb_w", type = CustomWidgetType.KEY_BUTTON, binding = WidgetBinding.KEYBOARD_KEY,
                label = "W", x = 0.28f, y = 0.06f, w = 0.13f, h = 0.34f,
                shape = WidgetShape.RECT, accent = WidgetAccent.EMERALD, keyboardKey = "w"
            ),
            CustomWidget(
                id = "w_kb_a", type = CustomWidgetType.KEY_BUTTON, binding = WidgetBinding.KEYBOARD_KEY,
                label = "A", x = 0.13f, y = 0.44f, w = 0.13f, h = 0.34f,
                shape = WidgetShape.RECT, accent = WidgetAccent.CYAN, keyboardKey = "a"
            ),
            CustomWidget(
                id = "w_kb_s", type = CustomWidgetType.KEY_BUTTON, binding = WidgetBinding.KEYBOARD_KEY,
                label = "S", x = 0.28f, y = 0.44f, w = 0.13f, h = 0.34f,
                shape = WidgetShape.RECT, accent = WidgetAccent.CRIMSON, keyboardKey = "s"
            ),
            CustomWidget(
                id = "w_kb_d", type = CustomWidgetType.KEY_BUTTON, binding = WidgetBinding.KEYBOARD_KEY,
                label = "D", x = 0.43f, y = 0.44f, w = 0.13f, h = 0.34f,
                shape = WidgetShape.RECT, accent = WidgetAccent.CYAN, keyboardKey = "d"
            ),
            CustomWidget(
                id = "w_kb_space", type = CustomWidgetType.KEY_BUTTON, binding = WidgetBinding.KEYBOARD_KEY,
                label = "SPACE", x = 0.60f, y = 0.58f, w = 0.22f, h = 0.34f,
                shape = WidgetShape.PILL, accent = WidgetAccent.VIOLET, keyboardKey = "space"
            ),
            CustomWidget(
                id = "w_kb_shift", type = CustomWidgetType.KEY_BUTTON, binding = WidgetBinding.KEYBOARD_KEY,
                label = "SHIFT", x = 0.85f, y = 0.08f, w = 0.12f, h = 0.26f,
                shape = WidgetShape.RECT, accent = WidgetAccent.AMBER, keyboardKey = "shift"
            ),
            CustomWidget(
                id = "w_kb_e", type = CustomWidgetType.KEY_BUTTON, binding = WidgetBinding.KEYBOARD_KEY,
                label = "E", x = 0.85f, y = 0.40f, w = 0.12f, h = 0.26f,
                shape = WidgetShape.RECT, accent = WidgetAccent.NEUTRAL, keyboardKey = "e"
            ),
            CustomWidget(
                id = "w_kb_f5", type = CustomWidgetType.KEY_BUTTON, binding = WidgetBinding.KEYBOARD_KEY,
                label = "F5", x = 0.03f, y = 0.08f, w = 0.10f, h = 0.20f,
                shape = WidgetShape.PILL, accent = WidgetAccent.NEUTRAL, keyboardKey = "f5"
            )
        )
    )

    val all: List<CustomControllerLayout> = listOf(
        forzaSliderWheel,
        buttonSteerRace,
        keyboardRace,
        forzaTouchXbox,
        classicCustomXbox,
        blankCanvas
    )

    fun defaultById(id: String): CustomControllerLayout? = all.firstOrNull { it.id == id }
}

object CustomControllerMath {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun snap(v: Float, step: Float = 0.02f): Float =
        (v / step).roundToInt() * step

    fun clampWidget(widget: CustomWidget, gridSnap: Boolean = false): CustomWidget {
        val rawW = widget.w.coerceIn(0.06f, 0.90f)
        val rawH = widget.h.coerceIn(0.08f, 0.94f)
        val w = if (gridSnap) snap(rawW).coerceIn(0.06f, 0.90f) else rawW
        val h = if (gridSnap) snap(rawH).coerceIn(0.08f, 0.94f) else rawH
        val maxX = (1f - w).coerceAtLeast(0f)
        val maxY = (1f - h).coerceAtLeast(0f)
        val rawX = widget.x.coerceIn(0f, maxX)
        val rawY = widget.y.coerceIn(0f, maxY)
        val x = if (gridSnap) snap(rawX).coerceIn(0f, maxX) else rawX
        val y = if (gridSnap) snap(rawY).coerceIn(0f, maxY) else rawY
        val sens = widget.sensitivity.coerceIn(0.4f, 2.5f)
        val dz = widget.deadzone.coerceIn(0f, 0.25f)
        val allowed = WidgetBinding.allowedFor(widget.type)
        val safeBinding = if (widget.binding in allowed) widget.binding else allowed.first()
        return widget.copy(
            x = x,
            y = y,
            w = w,
            h = h,
            sensitivity = sens,
            deadzone = dz,
            binding = safeBinding,
            pedalSteps = SteeringMath.sanitizePedalSteps(widget.pedalSteps),
            steerStrength = widget.steerStrength.coerceIn(0.05f, 1.0f),
            steerRampMs = widget.steerRampMs.coerceIn(120, 1500),
            steerSteps = SteeringMath.sanitizePedalSteps(widget.steerSteps),
            keyboardKey = KeyboardKeyCatalog.normalizeKey(widget.keyboardKey),
            keyboardMods = KeyboardKeyCatalog.normalizeMods(widget.keyboardMods),
            label = widget.label.take(24).ifBlank { safeBinding.label }
        )
    }

    /** Wire spec ("shift+w") a KEY_BUTTON widget sends to the PC on press/release. */
    fun keyboardSpec(widget: CustomWidget): String =
        KeyboardKeyCatalog.spec(widget.keyboardKey, widget.keyboardMods)

    /** Human readable spec ("Shift + W") used for widget captions. */
    fun keyboardDisplay(widget: CustomWidget): String =
        KeyboardKeyCatalog.displaySpec(widget.keyboardKey, widget.keyboardMods)

    /**
     * Progressive steer button power factor in [0.35, 1.0].
     * Starts at 35% so the first frames are not dead, then ramps linearly.
     */
    fun steerRampFraction(elapsedMs: Long, rampMs: Int): Float {
        val ramp = rampMs.coerceAtLeast(1)
        val t = (elapsedMs.toFloat() / ramp).coerceIn(0f, 1f)
        return 0.35f + 0.65f * t
    }

    /**
     * Maps a STEER_LEFT / STEER_RIGHT button touch directly to signed steering in [-1.0, 1.0]
     * using either a fixed percentage (`steerStrength` in 5%..100%) or horizontal stepped zones.
     * For STEER_LEFT, outer-left edge is sharpest; for STEER_RIGHT, outer-right edge is sharpest.
     */
    fun mapSteerButtonOutput(
        touchX: Float,
        width: Float,
        widget: CustomWidget
    ): Float {
        val sign = if (widget.binding == WidgetBinding.STEER_LEFT) -1f else 1f
        if (!widget.steerStepped) {
            return sign * widget.steerStrength.coerceIn(0.05f, 1.0f)
        }
        val clean = SteeringMath.sanitizePedalSteps(widget.steerSteps)
        val w = width.coerceAtLeast(1f)
        val frac = (touchX / w).coerceIn(0f, 0.9999f)
        val directedFrac = if (widget.binding == WidgetBinding.STEER_LEFT) (1f - frac) else frac
        val idx = (directedFrac * clean.size).toInt().coerceIn(0, clean.size - 1)
        return sign * (clean[idx] / 100f)
    }

    fun mapSliderTouch(
        localPos: Float,
        span: Float,
        horizontal: Boolean,
        bidirectional: Boolean,
        deadzone: Float,
        sensitivity: Float,
        stepped: Boolean,
        steps: List<Int> = DEFAULT_PEDAL_STEPS
    ): Float {
        val s = span.coerceAtLeast(1f)
        val frac = if (horizontal) {
            (localPos / s).coerceIn(0f, 1f)
        } else {
            (1f - localPos / s).coerceIn(0f, 1f)
        }
        val dz = deadzone.coerceIn(0f, 0.25f)
        val sens = sensitivity.coerceIn(0.4f, 2.5f)

        fun snapStep(n: Float): Float {
            if (!stepped) return n
            val clean = SteeringMath.sanitizePedalSteps(steps)
            val idx = (n * clean.size).toInt().coerceIn(0, clean.size - 1)
            return clean[idx] / 100f
        }

        if (!bidirectional) {
            if (frac <= dz) return 0f
            val norm = (((frac - dz) / (1f - dz)) * sens).coerceIn(0f, 1f)
            return snapStep(norm)
        }

        val signed = ((frac * 2f - 1f) * sens).coerceIn(-1f, 1f)
        val mag = abs(signed)
        if (mag <= dz) return 0f
        val norm = ((mag - dz) / (1f - dz)).coerceIn(0f, 1f)
        val snapped = snapStep(norm)
        return if (signed >= 0f) snapped else -snapped
    }

    fun mapTouchZone(
        posX: Float,
        posY: Float,
        width: Float,
        height: Float,
        anchorX: Float,
        anchorY: Float,
        mode: ZoneMode,
        deadzone: Float,
        sensitivity: Float
    ): Pair<Float, Float> {
        val w = width.coerceAtLeast(1f)
        val h = height.coerceAtLeast(1f)
        val sens = sensitivity.coerceIn(0.4f, 2.5f)
        val dz = deadzone.coerceIn(0f, 0.25f)

        val rawX: Float
        val rawY: Float
        if (mode == ZoneMode.ABSOLUTE) {
            rawX = (((posX / w) * 2f - 1f) * sens).coerceIn(-1f, 1f)
            rawY = -(((posY / h) * 2f - 1f) * sens).coerceIn(-1f, 1f)
        } else {
            val scale = (minOf(w, h) * 0.42f).coerceAtLeast(1f)
            rawX = (((posX - anchorX) / scale) * sens).coerceIn(-1f, 1f)
            rawY = -(((posY - anchorY) / scale) * sens).coerceIn(-1f, 1f)
        }

        fun applyDz(v: Float): Float {
            val m = abs(v)
            if (m <= dz) return 0f
            val n = ((m - dz) / (1f - dz)).coerceIn(0f, 1f)
            return if (v >= 0f) n else -n
        }
        return applyDz(rawX) to applyDz(rawY)
    }

    fun mapThumbstick(dx: Float, dy: Float, maxRadius: Float): Pair<Float, Float> {
        val r = maxRadius.coerceAtLeast(1f)
        val dist = hypot(dx, dy)
        if (dist < 1e-4f) return 0f to 0f
        val mag = (dist / r).coerceIn(0f, 1f)
        val nx = ((dx / dist) * mag).coerceIn(-1f, 1f)
        val ny = (-(dy / dist) * mag).coerceIn(-1f, 1f)
        return nx to ny
    }

    fun mapDpadTouch(posX: Float, posY: Float, width: Float, height: Float): Int {
        val dx = posX - width / 2f
        val dy = posY - height / 2f
        val minDim = minOf(width, height).coerceAtLeast(1f)
        if (hypot(dx, dy) < minDim * 0.14f) return 0
        var mask = 0
        val threshX = width * 0.16f
        val threshY = height * 0.16f
        if (dx < -threshX) mask = mask or XInputButtons.DPAD_LEFT
        if (dx > threshX) mask = mask or XInputButtons.DPAD_RIGHT
        if (dy < -threshY) mask = mask or XInputButtons.DPAD_UP
        if (dy > threshY) mask = mask or XInputButtons.DPAD_DOWN
        return mask
    }

    private fun dominantSigned(cur: Float, candidate: Float): Float =
        if (abs(candidate) > abs(cur)) candidate else cur

    fun aggregateRace(
        widgets: List<CustomWidget>,
        outputs: Map<String, WidgetOutput>,
        motionRoll: Float = 0f,
        motion: CustomMotionConfig? = null
    ): CombinedRaceFrame {
        var steer = 0f
        var btnSteerLeft = 0f
        var btnSteerRight = 0f
        var throttle = 0f
        var brake = 0f
        var buttons = 0

        for (w in widgets) {
            val out = outputs[w.id] ?: continue
            buttons = buttons or (out.buttonMask and 0xFFFF)
            when (w.binding) {
                WidgetBinding.STEER,
                WidgetBinding.LEFT_STICK,
                WidgetBinding.LEFT_STICK_X -> steer = dominantSigned(steer, out.x)
                WidgetBinding.STEER_LEFT -> btnSteerLeft = maxOf(btnSteerLeft, abs(out.x))
                WidgetBinding.STEER_RIGHT -> btnSteerRight = maxOf(btnSteerRight, abs(out.x))
                WidgetBinding.THROTTLE -> throttle = maxOf(throttle, out.unit)
                WidgetBinding.BRAKE -> brake = maxOf(brake, out.unit)
                else -> Unit
            }
        }
        val btnSteer = btnSteerRight - btnSteerLeft
        steer = dominantSigned(steer, btnSteer)
        if (motion != null && motion.enabled) {
            steer = dominantSigned(steer, Protocol.clampSigned(motionRoll))
        }
        return CombinedRaceFrame(
            steer = Protocol.clampSigned(steer),
            throttle = Protocol.clampUnit(throttle),
            brake = Protocol.clampUnit(brake),
            buttons = buttons
        )
    }

    fun aggregateGamepad(
        widgets: List<CustomWidget>,
        outputs: Map<String, WidgetOutput>,
        motionRoll: Float = 0f,
        motionPitch: Float = 0f,
        motion: CustomMotionConfig? = null
    ): CombinedGamepadFrame {
        var lx = 0f
        var ly = 0f
        var rx = 0f
        var ry = 0f
        var lt = 0f
        var rt = 0f
        var btnSteerLeft = 0f
        var btnSteerRight = 0f
        var buttons = 0

        for (w in widgets) {
            val out = outputs[w.id] ?: continue
            buttons = buttons or (out.buttonMask and 0xFFFF)
            when (w.binding) {
                WidgetBinding.LEFT_STICK -> {
                    lx = dominantSigned(lx, out.x)
                    ly = dominantSigned(ly, out.y)
                }
                WidgetBinding.STEER,
                WidgetBinding.LEFT_STICK_X -> {
                    lx = dominantSigned(lx, out.x)
                }
                WidgetBinding.STEER_LEFT -> btnSteerLeft = maxOf(btnSteerLeft, abs(out.x))
                WidgetBinding.STEER_RIGHT -> btnSteerRight = maxOf(btnSteerRight, abs(out.x))
                WidgetBinding.RIGHT_STICK -> {
                    rx = dominantSigned(rx, out.x)
                    ry = dominantSigned(ry, out.y)
                }
                WidgetBinding.RIGHT_STICK_X -> {
                    rx = dominantSigned(rx, out.x)
                }
                WidgetBinding.BRAKE -> lt = maxOf(lt, out.unit)
                WidgetBinding.THROTTLE -> rt = maxOf(rt, out.unit)
                else -> Unit
            }
        }
        val btnSteer = btnSteerRight - btnSteerLeft
        lx = dominantSigned(lx, btnSteer)
        if (motion != null && motion.enabled) {
            val roll = Protocol.clampSigned(motionRoll)
            val pitch = Protocol.clampSigned(motionPitch)
            when (motion.target) {
                CustomMotionTarget.STEER,
                CustomMotionTarget.LEFT_STICK_X -> lx = dominantSigned(lx, roll)
                CustomMotionTarget.LEFT_STICK_XY -> {
                    lx = dominantSigned(lx, roll)
                    ly = dominantSigned(ly, pitch)
                }
                CustomMotionTarget.RIGHT_STICK_X -> rx = dominantSigned(rx, roll)
                CustomMotionTarget.RIGHT_STICK_XY -> {
                    rx = dominantSigned(rx, roll)
                    ry = dominantSigned(ry, pitch)
                }
            }
        }
        return CombinedGamepadFrame(
            lx = Protocol.clampSigned(lx),
            ly = Protocol.clampSigned(ly),
            rx = Protocol.clampSigned(rx),
            ry = Protocol.clampSigned(ry),
            lt = Protocol.clampUnit(lt),
            rt = Protocol.clampUnit(rt),
            buttons = buttons
        )
    }

    fun sanitizeMotion(m: CustomMotionConfig): CustomMotionConfig = m.copy(
        sensitivity = if (m.sensitivity.isFinite()) m.sensitivity.coerceIn(0.5f, 2.0f) else 1.0f,
        maxAngleDeg = if (m.maxAngleDeg.isFinite()) m.maxAngleDeg.coerceIn(25f, 90f) else 55f,
        deadzone = if (m.deadzone.isFinite()) m.deadzone.coerceIn(0f, 0.20f) else 0.03f,
        linearity = if (m.linearity.isFinite()) m.linearity.coerceIn(0.7f, 2.5f) else 1.35f,
        smoothing = if (m.smoothing.isFinite()) m.smoothing.coerceIn(0f, 0.65f) else 0.25f,
        sensorSource = SteeringSensorSource.fromWire(m.sensorSource).wireName
    )

    fun sanitizeLayout(layout: CustomControllerLayout): CustomControllerLayout {
        val cleanWidgets = layout.widgets.take(36).map { clampWidget(it, gridSnap = false) }
        return layout.copy(
            name = layout.name.trim().take(32).ifBlank { "Custom Layout" },
            widgets = cleanWidgets,
            motion = sanitizeMotion(layout.motion)
        )
    }

    fun encodeLayouts(layouts: List<CustomControllerLayout>): String =
        json.encodeToString(layouts.map { sanitizeLayout(it) })

    fun decodeLayouts(raw: String?): List<CustomControllerLayout> {
        if (raw.isNullOrBlank()) return CustomControllerPresets.all
        val decoded = runCatching {
            json.decodeFromString<List<CustomControllerLayout>>(raw)
        }.getOrNull()
        val clean = decoded?.map { sanitizeLayout(it) }?.filter { it.id.isNotBlank() }.orEmpty()
        return clean.ifEmpty { CustomControllerPresets.all }
    }

    fun encodeSingleLayout(layout: CustomControllerLayout): String =
        json.encodeToString(sanitizeLayout(layout))

    fun decodeSingleLayout(raw: String): CustomControllerLayout? {
        return runCatching {
            val parsed = json.decodeFromString<CustomControllerLayout>(raw.trim())
            sanitizeLayout(parsed)
        }.getOrNull()
    }
}
