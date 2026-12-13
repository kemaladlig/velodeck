package com.velodeck.app.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

@Serializable
data class QrPairingPayload(
    val v: Int = 1,
    val host: String,
    val port: Int = 8765,
    val pin: String,
    val name: String = ""
)

data class ScreenFrame(
    val cursorX: Float,
    val cursorY: Float,
    val jpegOffset: Int,
    val jpegLength: Int
)

data class CursorPacket(
    val x: Float,
    val y: Float,
    val visible: Boolean
)

data class MonitorInfo(
    val index: Int,
    val width: Int,
    val height: Int
)

data class FileRoot(
    val label: String,
    val path: String
)

data class FileEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val mtime: Long
)

data class FileListing(
    val path: String,
    val parent: String,
    val entries: List<FileEntry>
)

data class ForzaTelemetry(
    val isRaceOn: Boolean = false,
    val rpm: Int = 0,
    val maxRpm: Int = 0,
    val rpmRatio: Float = 0f,
    val speedKmh: Float = 0f,
    val gear: String = "N",
    val tireSlip: Float = 0f
)

data class GpuStats(
    val name: String,
    val utilPct: Float,
    val tempC: Float,
    val vramUsedMb: Float,
    val vramTotalMb: Float
)

data class ProcessRamInfo(
    val name: String,
    val ramMb: Float
)

data class SystemStats(
    val cpuPct: Float = 0f,
    val cpuMhz: Int = 0,
    val cpuCores: Int = 0,
    val ramPct: Float = 0f,
    val ramUsedGb: Float = 0f,
    val ramTotalGb: Float = 0f,
    val diskPct: Float = 0f,
    val diskUsedGb: Float = 0f,
    val diskTotalGb: Float = 0f,
    val downMbps: Float = 0f,
    val upMbps: Float = 0f,
    val uptimeSec: Long = 0L,
    val gpu: GpuStats? = null,
    val topProcesses: List<ProcessRamInfo> = emptyList()
)

data class AppUpdateInfo(
    val ok: Boolean,
    val currentVersion: String,
    val latestVersion: String,
    val updateAvailable: Boolean,
    val releaseUrl: String,
    val apkUrl: String = "",
    val error: String = ""
)

data class AudioSessionInfo(
    val id: String,
    val name: String,
    val exe: String,
    val volume: Float,
    val muted: Boolean,
    val active: Boolean,
    val isSystem: Boolean
)

data class AudioMixerState(
    val available: Boolean = false,
    val masterVolume: Float = 1f,
    val masterMuted: Boolean = false,
    val sessions: List<AudioSessionInfo> = emptyList()
)

object XInputButtons {
    const val DPAD_UP = 0x0001
    const val DPAD_DOWN = 0x0002
    const val DPAD_LEFT = 0x0004
    const val DPAD_RIGHT = 0x0008
    const val START = 0x0010
    const val BACK = 0x0020
    const val LEFT_THUMB = 0x0040
    const val RIGHT_THUMB = 0x0080
    const val LB = 0x0100
    const val RB = 0x0200
    const val A = 0x1000
    const val B = 0x2000
    const val X = 0x4000
    const val Y = 0x8000
}

enum class DeckMode(val wireName: String) {
    HOME("home"),
    RACE("race"),
    GAMEPAD("gamepad"),
    CUSTOM_PAD("custom_pad"),
    TOUCHPAD("touchpad"),
    CAMERA("camera"),
    SCREEN("screen"),
    FILES("files"),
    MACROS("macros"),
    MONITOR("monitor"),
    MIXER("mixer"),
    PC_MEDIA("pc_media")
}

data class PcMediaDevice(
    val index: Int,
    val name: String,
    val isVirtualCable: Boolean = false
)

data class PcMediaInventory(
    val allowed: Boolean = false,
    val cameras: List<PcMediaDevice> = emptyList(),
    val mics: List<PcMediaDevice> = emptyList(),
    val outputs: List<PcMediaDevice> = emptyList()
)

data class PcCameraFrame(
    val jpegOffset: Int,
    val jpegLength: Int,
    val flags: Int
)

data class PcAudioPacket(
    val sampleRateHz: Int,
    val level: Float,
    val pcmOffset: Int,
    val pcmLength: Int
)

enum class ScreenStreamState {
    IDLE,
    CONNECTING,
    STREAMING,
    RECONNECTING
}

enum class ControlTransportPath {
    WS_TCP,
    UDP_FAST
}

object Protocol {
    const val PKT_RACE: Byte = 0x01
    const val PKT_GAMEPAD: Byte = 0x02
    const val PKT_MOUSE_MOVE: Byte = 0x03
    const val PKT_UDP_PING: Byte = 0x04
    const val PKT_MOUSE_STATE: Byte = 0x05
    const val SCREEN_ACK_BYTE: Byte = 0x06
    const val PKT_MOUSE_ABS: Byte = 0x07

    const val ABS_ACTION_MOVE = 0
    const val ABS_ACTION_DOWN = 1
    const val ABS_ACTION_UP = 2
    const val ABS_ACTION_CLICK = 3
    const val ABS_ACTION_RIGHT_CLICK = 4

    const val MOUSE_BTN_LEFT = 0x01
    const val MOUSE_BTN_RIGHT = 0x02
    const val MOUSE_BTN_MIDDLE = 0x04

    private val json = Json { ignoreUnknownKeys = true }

    fun parseQrPayload(raw: String): QrPairingPayload? {
        return runCatching {
            val parsed = json.decodeFromString<QrPairingPayload>(raw.trim())
            if (parsed.host.isNotBlank() && parsed.pin.length >= 4 && parsed.port in 1..65535) {
                parsed
            } else {
                null
            }
        }.getOrNull()
    }

    fun clampSigned(value: Float): Float =
        if (value.isNaN()) 0f else value.coerceIn(-1f, 1f)

    fun clampUnit(value: Float): Float =
        if (value.isNaN()) 0f else value.coerceIn(0f, 1f)

    fun packRace(
        steer: Float,
        throttle: Float,
        brake: Float,
        buttons: Int,
        out: ByteArray = ByteArray(9)
    ): ByteArray {
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(PKT_RACE)
        buf.putShort((clampSigned(steer) * 32767f).roundToInt().toShort())
        buf.putShort((clampUnit(throttle) * 65535f).roundToInt().coerceIn(0, 65535).toShort())
        buf.putShort((clampUnit(brake) * 65535f).roundToInt().coerceIn(0, 65535).toShort())
        buf.putShort((buttons and 0xFFFF).toShort())
        return out
    }

    fun packGamepad(
        lx: Float,
        ly: Float,
        rx: Float,
        ry: Float,
        lt: Float,
        rt: Float,
        buttons: Int,
        out: ByteArray = ByteArray(15)
    ): ByteArray {
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(PKT_GAMEPAD)
        buf.putShort((clampSigned(lx) * 32767f).roundToInt().toShort())
        buf.putShort((clampSigned(ly) * 32767f).roundToInt().toShort())
        buf.putShort((clampSigned(rx) * 32767f).roundToInt().toShort())
        buf.putShort((clampSigned(ry) * 32767f).roundToInt().toShort())
        buf.putShort((clampUnit(lt) * 65535f).roundToInt().coerceIn(0, 65535).toShort())
        buf.putShort((clampUnit(rt) * 65535f).roundToInt().coerceIn(0, 65535).toShort())
        buf.putShort((buttons and 0xFFFF).toShort())
        return out
    }

    fun packMouseMove(
        dx: Float,
        dy: Float,
        out: ByteArray = ByteArray(5)
    ): ByteArray {
        val sx = (dx * 10f).let { if (it.isNaN()) 0 else it.roundToInt().coerceIn(-32767, 32767) }
        val sy = (dy * 10f).let { if (it.isNaN()) 0 else it.roundToInt().coerceIn(-32767, 32767) }
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(PKT_MOUSE_MOVE)
        buf.putShort(sx.toShort())
        buf.putShort(sy.toShort())
        return out
    }

    fun packUdpPing(nonce: Int): ByteArray {
        val out = ByteArray(5)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(PKT_UDP_PING)
        buf.putInt(nonce)
        return out
    }

    fun packMouseState(
        epoch: Int,
        seq: Int,
        cumDx10: Int,
        cumDy10: Int,
        cumSx10: Int,
        cumSy10: Int,
        heldMask: Int,
        leftTaps: Int,
        rightTaps: Int,
        middleTaps: Int,
        out: ByteArray = ByteArray(20)
    ): ByteArray {
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(PKT_MOUSE_STATE)
        buf.put((epoch and 0xFF).toByte())
        buf.putShort((seq and 0xFFFF).toShort())
        buf.putInt(cumDx10)
        buf.putInt(cumDy10)
        buf.putShort((cumSx10 and 0xFFFF).toShort())
        buf.putShort((cumSy10 and 0xFFFF).toShort())
        buf.put((heldMask and 0x07).toByte())
        buf.put((leftTaps and 0xFF).toByte())
        buf.put((rightTaps and 0xFF).toByte())
        buf.put((middleTaps and 0xFF).toByte())
        return out
    }

    fun absActionToId(action: String): Int = when (action) {
        "down" -> ABS_ACTION_DOWN
        "up" -> ABS_ACTION_UP
        "click" -> ABS_ACTION_CLICK
        "right_click" -> ABS_ACTION_RIGHT_CLICK
        else -> ABS_ACTION_MOVE
    }

    /** Packs an ordered 10-byte absolute mouse packet (`0x07`) for UDP or WS binary transport. */
    fun packMouseAbs(
        epoch: Int,
        seq: Int,
        nx: Float,
        ny: Float,
        monitor: Int = 1,
        actionId: Int = ABS_ACTION_MOVE,
        out: ByteArray = ByteArray(10)
    ): ByteArray {
        val nxU16 = (nx.coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(0, 65535)
        val nyU16 = (ny.coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(0, 65535)
        val mon = monitor.coerceIn(1, 255)
        val act = actionId.coerceIn(0, ABS_ACTION_RIGHT_CLICK)
        out[0] = PKT_MOUSE_ABS
        out[1] = (epoch and 0xFF).toByte()
        out[2] = (seq and 0xFF).toByte()
        out[3] = ((seq ushr 8) and 0xFF).toByte()
        out[4] = (nxU16 and 0xFF).toByte()
        out[5] = ((nxU16 ushr 8) and 0xFF).toByte()
        out[6] = (nyU16 and 0xFF).toByte()
        out[7] = ((nyU16 ushr 8) and 0xFF).toByte()
        out[8] = (mon and 0xFF).toByte()
        out[9] = (act and 0xFF).toByte()
        return out
    }

    /** Parses an 11-byte authenticated UDP cursor packet (`4-byte udp_key + VC`). */
    fun parseUdpCursorPacket(
        bytes: ByteArray,
        length: Int,
        keyBytes: ByteArray
    ): CursorPacket? {
        if (length != 11 || keyBytes.size != 4) return null
        if (bytes[0] != keyBytes[0] ||
            bytes[1] != keyBytes[1] ||
            bytes[2] != keyBytes[2] ||
            bytes[3] != keyBytes[3]
        ) return null
        if (bytes[4] != 'V'.code.toByte() || bytes[5] != 'C'.code.toByte()) return null
        val buf = ByteBuffer.wrap(bytes, 6, 5).order(ByteOrder.LITTLE_ENDIAN)
        val cx = (buf.short.toInt() and 0xFFFF) / 65535f
        val cy = (buf.short.toInt() and 0xFFFF) / 65535f
        val flags = buf.get().toInt() and 0xFF
        return CursorPacket(cx, cy, (flags and 0x01) != 0)
    }

    fun parseScreenFrame(bytes: ByteArray): ScreenFrame {
        if (bytes.size > 6 && bytes[0] == 'V'.code.toByte() && bytes[1] == 'S'.code.toByte()) {
            val buf = ByteBuffer.wrap(bytes, 2, 4).order(ByteOrder.LITTLE_ENDIAN)
            val cx = (buf.short.toInt() and 0xFFFF) / 65535f
            val cy = (buf.short.toInt() and 0xFFFF) / 65535f
            return ScreenFrame(cx, cy, 6, bytes.size - 6)
        }
        return ScreenFrame(0.5f, 0.5f, 0, bytes.size)
    }

    /** Parses the 7-byte `VC` cursor packet streamed between screen frames; null for anything else. */
    fun parseCursorPacket(bytes: ByteArray): CursorPacket? {
        if (bytes.size != 7 || bytes[0] != 'V'.code.toByte() || bytes[1] != 'C'.code.toByte()) return null
        val buf = ByteBuffer.wrap(bytes, 2, 5).order(ByteOrder.LITTLE_ENDIAN)
        val cx = (buf.short.toInt() and 0xFFFF) / 65535f
        val cy = (buf.short.toInt() and 0xFFFF) / 65535f
        val flags = buf.get().toInt() and 0xFF
        return CursorPacket(cx, cy, (flags and 0x01) != 0)
    }

    /** Parses the `PM` header frame streamed from `/ws/pc-camera`. */
    fun parsePcCameraFrame(bytes: ByteArray): PcCameraFrame? {
        if (bytes.size <= 4 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'M'.code.toByte()) return null
        val flags = bytes[2].toInt() and 0xFF
        return PcCameraFrame(jpegOffset = 4, jpegLength = bytes.size - 4, flags = flags)
    }

    /** Parses the 6-byte `PA` PCM16 chunk streamed from `/ws/pc-audio`. */
    fun parsePcAudioPacket(bytes: ByteArray): PcAudioPacket? {
        if (bytes.size <= 6 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'A'.code.toByte()) return null
        val buf = ByteBuffer.wrap(bytes, 2, 4).order(ByteOrder.LITTLE_ENDIAN)
        val rateDiv100 = buf.short.toInt() and 0xFFFF
        val levelU16 = buf.short.toInt() and 0xFFFF
        val sampleRate = (rateDiv100 * 100).coerceIn(8000, 48000)
        return PcAudioPacket(
            sampleRateHz = sampleRate,
            level = levelU16 / 65535f,
            pcmOffset = 6,
            pcmLength = bytes.size - 6
        )
    }
}
