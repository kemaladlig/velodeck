package com.velodeck.app.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

@Serializable
enum class ControllerOutputMode(val label: String) {
    RACE("Direksiyon / vJoy"),
    GAMEPAD("Xbox 360 Kolu")
}

@Serializable
enum class CustomWidgetType(val label: String, val description: String) {
    BUTTON("Buton", "Dokunmatik basılı tut veya kilitle (Toggle) tuşu"),
    SLIDER("Kaydırak", "Direksiyon veya gaz/fren için yatay/dikey kaydırak"),
    TOUCH_ZONE("Dokunmatik Alan", "İmleçsiz serbest yönlendirme veya analog alan"),
    PEDAL("Pedal", "Analog veya %25/%50/%100 kademeli dikey pedal"),
    THUMBSTICK("Analog Çubuk", "Klasik 2D yön çubuğu"),
    DPAD("D-Pad", "4 yönlü dijital kontrol kümesi")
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
    STEER("Direksiyon (X)", isBidirectional = true),
    STEER_LEFT("Sola Dön ◀", isSteerButton = true),
    STEER_RIGHT("Sağa Dön ▶", isSteerButton = true),
    THROTTLE("Gaz (RT)", isUnitAxis = true),
    BRAKE("Fren (LT)", isUnitAxis = true),
    LEFT_STICK("Sol Analog (2D)", isBidirectional = true, is2DStick = true),
    RIGHT_STICK("Sağ Analog (2D)", isBidirectional = true, is2DStick = true),
    LEFT_STICK_X("Sol Analog X", isBidirectional = true),
    RIGHT_STICK_X("Sağ Analog X", isBidirectional = true),
    DPAD_CLUSTER("D-Pad (4 Yön)"),

    BTN_A("A", buttonBit = XInputButtons.A),
    BTN_B("B", buttonBit = XInputButtons.B),
    BTN_X("X", buttonBit = XInputButtons.X),
    BTN_Y("Y", buttonBit = XInputButtons.Y),
    BTN_LB("LB", buttonBit = XInputButtons.LB),
    BTN_RB("RB", buttonBit = XInputButtons.RB),
    BTN_BACK("BACK", buttonBit = XInputButtons.BACK),
    BTN_START("START", buttonBit = XInputButtons.START),
    BTN_LS("LS (Sol Bas)", buttonBit = XInputButtons.LEFT_THUMB),
    BTN_RS("RS (Sağ Bas)", buttonBit = XInputButtons.RIGHT_THUMB),
    BTN_DPAD_UP("Yön ▲", buttonBit = XInputButtons.DPAD_UP),
    BTN_DPAD_DOWN("Yön ▼", buttonBit = XInputButtons.DPAD_DOWN),
    BTN_DPAD_LEFT("Yön ◀", buttonBit = XInputButtons.DPAD_LEFT),
    BTN_DPAD_RIGHT("Yön ▶", buttonBit = XInputButtons.DPAD_RIGHT);

    companion object {
        val allButtons: List<WidgetBinding> = entries.filter { it.buttonBit != 0 }

        fun allowedFor(type: CustomWidgetType): List<WidgetBinding> = when (type) {
            CustomWidgetType.BUTTON -> listOf(STEER_LEFT, STEER_RIGHT) + allButtons
            CustomWidgetType.SLIDER -> listOf(STEER, LEFT_STICK_X, RIGHT_STICK_X, THROTTLE, BRAKE)
            CustomWidgetType.TOUCH_ZONE -> listOf(STEER, LEFT_STICK_X, LEFT_STICK, RIGHT_STICK, RIGHT_STICK_X)
            CustomWidgetType.PEDAL -> listOf(THROTTLE, BRAKE)
            CustomWidgetType.THUMBSTICK -> listOf(LEFT_STICK, RIGHT_STICK)
            CustomWidgetType.DPAD -> listOf(DPAD_CLUSTER)
        }
    }
}

@Serializable
enum class WidgetShape(val label: String) {
    RECT("Kare/Kutu"),
    PILL("Kapsül"),
    ROUND("Yuvarlak")
}

@Serializable
enum class WidgetAccent(val label: String) {
    CYAN("Camgöbeği"),
    EMERALD("Zümrüt"),
    AMBER("Kehribar"),
    CRIMSON("Kırmızı"),
    VIOLET("Mor"),
    NEUTRAL("Nötr")
}

@Serializable
enum class SliderBehavior(val label: String) {
    AUTO_CENTER("Bırakınca Merkezle"),
    STICKY("Son Konumda Kal")
}

@Serializable
enum class ZoneMode(val label: String) {
    ABSOLUTE("Sabit Alan"),
    RELATIVE("Göreli Sürükle")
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
    val steerStrength: Float = 1.0f
)

@Serializable
data class CustomControllerLayout(
    val id: String,
    val name: String,
    val outputMode: ControllerOutputMode = ControllerOutputMode.RACE,
    val gridSnap: Boolean = true,
    val widgets: List<CustomWidget> = emptyList()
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
        name = "Forza Kaydıraklı Direksiyon",
        outputMode = ControllerOutputMode.RACE,
        gridSnap = true,
        widgets = listOf(
            CustomWidget(
                id = "w_steer_slider",
                type = CustomWidgetType.SLIDER,
                binding = WidgetBinding.STEER,
                label = "DİREKSİYON",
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
                label = "VİTES - (X)",
                x = 0.03f, y = 0.08f, w = 0.14f, h = 0.22f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.VIOLET
            ),
            CustomWidget(
                id = "w_shift_up",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_B,
                label = "VİTES + (B)",
                x = 0.19f, y = 0.08f, w = 0.14f, h = 0.22f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.EMERALD
            ),
            CustomWidget(
                id = "w_rewind",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_Y,
                label = "GERİ SAR",
                x = 0.35f, y = 0.08f, w = 0.12f, h = 0.22f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.AMBER
            ),
            CustomWidget(
                id = "w_handbrake",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_A,
                label = "EL FRENİ",
                x = 0.49f, y = 0.48f, w = 0.16f, h = 0.30f,
                shape = WidgetShape.ROUND,
                accent = WidgetAccent.CRIMSON
            ),
            CustomWidget(
                id = "w_back",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_BACK,
                label = "HARİTA",
                x = 0.49f, y = 0.08f, w = 0.08f, h = 0.16f,
                shape = WidgetShape.PILL,
                accent = WidgetAccent.NEUTRAL
            ),
            CustomWidget(
                id = "w_start",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_START,
                label = "MENÜ",
                x = 0.58f, y = 0.08f, w = 0.08f, h = 0.16f,
                shape = WidgetShape.PILL,
                accent = WidgetAccent.NEUTRAL
            ),
            CustomWidget(
                id = "w_brake_pedal",
                type = CustomWidgetType.PEDAL,
                binding = WidgetBinding.BRAKE,
                label = "FREN",
                x = 0.68f, y = 0.08f, w = 0.14f, h = 0.84f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.CRIMSON,
                pedalMode = PedalMode.STEPPED_3.wireName
            ),
            CustomWidget(
                id = "w_gas_pedal",
                type = CustomWidgetType.PEDAL,
                binding = WidgetBinding.THROTTLE,
                label = "GAZ",
                x = 0.84f, y = 0.08f, w = 0.14f, h = 0.84f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.EMERALD,
                pedalMode = PedalMode.STEPPED_3.wireName
            )
        )
    )

    val forzaTouchXbox = CustomControllerLayout(
        id = "tpl_forza_zone",
        name = "Forza Alanlı Xbox",
        outputMode = ControllerOutputMode.GAMEPAD,
        gridSnap = true,
        widgets = listOf(
            CustomWidget(
                id = "w_zone_steer",
                type = CustomWidgetType.TOUCH_ZONE,
                binding = WidgetBinding.LEFT_STICK_X,
                label = "DOKUNMATİK ALAN (DÖNÜŞ)",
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
                label = "VİTES -",
                x = 0.47f, y = 0.12f, w = 0.10f, h = 0.22f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.VIOLET
            ),
            CustomWidget(
                id = "w_btn_b",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_B,
                label = "VİTES +",
                x = 0.58f, y = 0.12f, w = 0.10f, h = 0.22f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.EMERALD
            ),
            CustomWidget(
                id = "w_btn_a",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_A,
                label = "EL FRENİ (A)",
                x = 0.47f, y = 0.38f, w = 0.21f, h = 0.24f,
                shape = WidgetShape.PILL,
                accent = WidgetAccent.CRIMSON
            ),
            CustomWidget(
                id = "w_btn_y",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_Y,
                label = "GERİ SAR (Y)",
                x = 0.47f, y = 0.66f, w = 0.21f, h = 0.24f,
                shape = WidgetShape.PILL,
                accent = WidgetAccent.AMBER
            ),
            CustomWidget(
                id = "w_zone_lt",
                type = CustomWidgetType.PEDAL,
                binding = WidgetBinding.BRAKE,
                label = "FREN (LT)",
                x = 0.70f, y = 0.10f, w = 0.13f, h = 0.80f,
                accent = WidgetAccent.CRIMSON,
                pedalMode = PedalMode.ANALOG_UP.wireName
            ),
            CustomWidget(
                id = "w_zone_rt",
                type = CustomWidgetType.PEDAL,
                binding = WidgetBinding.THROTTLE,
                label = "GAZ (RT)",
                x = 0.85f, y = 0.10f, w = 0.13f, h = 0.80f,
                accent = WidgetAccent.EMERALD,
                pedalMode = PedalMode.ANALOG_UP.wireName
            )
        )
    )

    val classicCustomXbox = CustomControllerLayout(
        id = "tpl_classic_xbox",
        name = "Özelleştirilebilir Xbox",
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
        name = "Boş Şablon",
        outputMode = ControllerOutputMode.RACE,
        gridSnap = true,
        widgets = listOf(
            CustomWidget(
                id = "w_blank_slider", type = CustomWidgetType.SLIDER, binding = WidgetBinding.STEER,
                label = "KAYDIRAK", x = 0.06f, y = 0.35f, w = 0.40f, h = 0.32f, shape = WidgetShape.PILL, accent = WidgetAccent.CYAN
            ),
            CustomWidget(
                id = "w_blank_a", type = CustomWidgetType.BUTTON, binding = WidgetBinding.BTN_A,
                label = "A", x = 0.78f, y = 0.36f, w = 0.14f, h = 0.28f, shape = WidgetShape.ROUND, accent = WidgetAccent.EMERALD
            )
        )
    )

    val buttonSteerRace = CustomControllerLayout(
        id = "tpl_button_steer_race",
        name = "Tuşlu Yarış (Sol/Sağ)",
        outputMode = ControllerOutputMode.RACE,
        gridSnap = true,
        widgets = listOf(
            CustomWidget(
                id = "w_steer_left",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.STEER_LEFT,
                label = "SOL ◀",
                x = 0.03f, y = 0.44f, w = 0.21f, h = 0.46f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.CYAN,
                steerStrength = 1.0f
            ),
            CustomWidget(
                id = "w_steer_right",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.STEER_RIGHT,
                label = "SAĞ ▶",
                x = 0.26f, y = 0.44f, w = 0.21f, h = 0.46f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.CYAN,
                steerStrength = 1.0f
            ),
            CustomWidget(
                id = "w_bs_shift_down",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_X,
                label = "VİTES -",
                x = 0.03f, y = 0.08f, w = 0.14f, h = 0.24f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.VIOLET
            ),
            CustomWidget(
                id = "w_bs_shift_up",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_B,
                label = "VİTES +",
                x = 0.19f, y = 0.08f, w = 0.14f, h = 0.24f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.EMERALD
            ),
            CustomWidget(
                id = "w_bs_rewind",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_Y,
                label = "GERİ SAR",
                x = 0.35f, y = 0.08f, w = 0.12f, h = 0.24f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.AMBER
            ),
            CustomWidget(
                id = "w_bs_handbrake",
                type = CustomWidgetType.BUTTON,
                binding = WidgetBinding.BTN_A,
                label = "EL FRENİ",
                x = 0.49f, y = 0.50f, w = 0.16f, h = 0.34f,
                shape = WidgetShape.ROUND,
                accent = WidgetAccent.CRIMSON
            ),
            CustomWidget(
                id = "w_bs_brake",
                type = CustomWidgetType.PEDAL,
                binding = WidgetBinding.BRAKE,
                label = "FREN",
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
                label = "GAZ",
                x = 0.84f, y = 0.08f, w = 0.14f, h = 0.84f,
                shape = WidgetShape.RECT,
                accent = WidgetAccent.EMERALD,
                pedalMode = PedalMode.STEPPED_3.wireName,
                pedalSteps = DEFAULT_PEDAL_STEPS
            )
        )
    )

    val all: List<CustomControllerLayout> = listOf(
        forzaSliderWheel,
        buttonSteerRace,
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
            steerStrength = widget.steerStrength.coerceIn(0.25f, 1.0f),
            label = widget.label.take(24).ifBlank { safeBinding.label }
        )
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
        outputs: Map<String, WidgetOutput>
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
        return CombinedRaceFrame(
            steer = Protocol.clampSigned(steer),
            throttle = Protocol.clampUnit(throttle),
            brake = Protocol.clampUnit(brake),
            buttons = buttons
        )
    }

    fun aggregateGamepad(
        widgets: List<CustomWidget>,
        outputs: Map<String, WidgetOutput>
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

    fun sanitizeLayout(layout: CustomControllerLayout): CustomControllerLayout {
        val cleanWidgets = layout.widgets.take(36).map { clampWidget(it, gridSnap = false) }
        return layout.copy(
            name = layout.name.trim().take(32).ifBlank { "Özel Düzen" },
            widgets = cleanWidgets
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
