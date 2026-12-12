package com.velodeck.app

import com.velodeck.app.core.Protocol
import com.velodeck.app.core.XInputButtons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ProtocolTest {

    @Test
    fun parseCursorPacketReadsPositionAndVisibility() {
        val buf = ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('V'.code.toByte())
        buf.put('C'.code.toByte())
        buf.putShort(16384.toShort())
        buf.putShort(65535.toShort())
        buf.put(0x01.toByte())
        val parsed = Protocol.parseCursorPacket(buf.array())
        assertNotNull(parsed)
        assertEquals(16384 / 65535f, parsed!!.x, 1e-4f)
        assertEquals(1f, parsed.y, 1e-4f)
        assertEquals(true, parsed.visible)

        val hidden = buf.array().copyOf().also { it[6] = 0 }
        assertEquals(false, Protocol.parseCursorPacket(hidden)!!.visible)
        assertNull(Protocol.parseCursorPacket(byteArrayOf('V'.code.toByte(), 'S'.code.toByte(), 0, 0, 0, 0, 0)))
        assertNull(Protocol.parseCursorPacket(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
    }

    @Test
    fun packRaceProducesExpected9Bytes() {
        val bytes = Protocol.packRace(
            steer = 1f,
            throttle = 0.5f,
            brake = 0f,
            buttons = XInputButtons.A or XInputButtons.RB
        )
        assertEquals(9, bytes.size)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(Protocol.PKT_RACE, buf.get())
        assertEquals(32767.toShort(), buf.short)
        assertEquals(32768.toShort(), buf.short)
        assertEquals(0.toShort(), buf.short)
        assertEquals((XInputButtons.A or XInputButtons.RB).toShort(), buf.short)
    }

    @Test
    fun packGamepadProducesExpected15Bytes() {
        val bytes = Protocol.packGamepad(-1f, 1f, 0f, 0f, 1f, 0f, XInputButtons.START)
        assertEquals(15, bytes.size)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(Protocol.PKT_GAMEPAD, buf.get())
        assertEquals((-32767).toShort(), buf.short)
        assertEquals(32767.toShort(), buf.short)
    }

    @Test
    fun parseQrPayloadValidatesFields() {
        val ok = Protocol.parseQrPayload("""{"v":1,"host":"192.168.1.100","port":8765,"pin":"482910","name":"DESKTOP-PC"}""")
        assertNotNull(ok)
        assertEquals("192.168.1.100", ok!!.host)
        assertEquals("482910", ok.pin)

        assertNull(Protocol.parseQrPayload("""{"host":"","pin":"123456"}"""))
        assertNull(Protocol.parseQrPayload("not-json"))
    }

    @Test
    fun packMouseMoveProducesExpected5Bytes() {
        val bytes = Protocol.packMouseMove(12.5f, -4.5f)
        assertEquals(5, bytes.size)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(Protocol.PKT_MOUSE_MOVE, buf.get())
        assertEquals(125.toShort(), buf.short)
        assertEquals((-45).toShort(), buf.short)
    }

    @Test
    fun parseScreenFrameHandlesVsHeaderAndPlainJpeg() {
        val header = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
        header.put('V'.code.toByte())
        header.put('S'.code.toByte())
        header.putShort(32768.toShort())
        header.putShort(65535.toShort())
        header.put(0xFF.toByte())
        header.put(0xD8.toByte())
        header.put(0xFF.toByte())

        val parsed = Protocol.parseScreenFrame(header.array())
        assertEquals(32768f / 65535f, parsed.cursorX, 1e-4f)
        assertEquals(1.0f, parsed.cursorY, 1e-4f)
        assertEquals(6, parsed.jpegOffset)
        assertEquals(3, parsed.jpegLength)

        val plain = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        val fallback = Protocol.parseScreenFrame(plain)
        assertEquals(0, fallback.jpegOffset)
        assertEquals(3, fallback.jpegLength)
    }

    @Test
    fun packUdpPingProducesExpected5Bytes() {
        val bytes = Protocol.packUdpPing(0x12345678)
        assertEquals(5, bytes.size)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(Protocol.PKT_UDP_PING, buf.get())
        assertEquals(0x12345678, buf.int)
    }

    @Test
    fun parsePcCameraFrameReadsHeaderAndPayload() {
        val raw = byteArrayOf('P'.code.toByte(), 'M'.code.toByte(), 0x01, 0x00, 0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        val parsed = Protocol.parsePcCameraFrame(raw)
        assertNotNull(parsed)
        assertEquals(1, parsed!!.flags)
        assertEquals(4, parsed.jpegOffset)
        assertEquals(3, parsed.jpegLength)
        assertNull(Protocol.parsePcCameraFrame(byteArrayOf('V'.code.toByte(), 'S'.code.toByte(), 0, 0, 0)))
    }

    @Test
    fun parsePcAudioPacketReadsRateLevelAndOffset() {
        val buf = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('P'.code.toByte())
        buf.put('A'.code.toByte())
        buf.putShort(240.toShort()) // 24000 Hz
        buf.putShort(32767.toShort())
        buf.putShort(1000.toShort())
        buf.putShort((-1000).toShort())
        val parsed = Protocol.parsePcAudioPacket(buf.array())
        assertNotNull(parsed)
        assertEquals(24000, parsed!!.sampleRateHz)
        assertEquals(32767f / 65535f, parsed.level, 1e-4f)
        assertEquals(6, parsed.pcmOffset)
        assertEquals(4, parsed.pcmLength)
        assertNull(Protocol.parsePcAudioPacket(byteArrayOf('P'.code.toByte(), 'A'.code.toByte(), 0, 0, 0, 0)))
    }
}
