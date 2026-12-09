package com.az80control.bluetooth

import com.az80control.bluetooth.Az80Protocol.LatencyMode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Az80ProtocolTest {
    @Test
    fun buildSetModeCommand_encodesNormalAndLowLatency() {
        assertArrayEquals(
            byteArrayOf(0x05, 0x5A, 0x03, 0x00, 0x3B, 0x00, 0x00),
            Az80Protocol.buildSetModeCommand(LatencyMode.NORMAL)
        )
        assertArrayEquals(
            byteArrayOf(0x05, 0x5A, 0x03, 0x00, 0x3B, 0x00, 0x02),
            Az80Protocol.buildSetModeCommand(LatencyMode.LOW_LATENCY)
        )
    }

    @Test
    fun buildGetModeCommand_encodesExpectedHeaderAndId() {
        assertArrayEquals(
            byteArrayOf(0x05, 0x5A, 0x02, 0x00, 0x3A, 0x00),
            Az80Protocol.buildGetModeCommand()
        )
    }

    @Test
    fun parseGetModeResponse_decodesValidAndRejectsErrorStatus() {
        val okLowLatency = byteArrayOf(0x05, 0x5B, 0x04, 0x00, 0x3A, 0x00, 0x00, 0x02)
        assertEquals(LatencyMode.LOW_LATENCY, Az80Protocol.parseGetModeResponse(okLowLatency))

        val errorStatus = byteArrayOf(0x05, 0x5B, 0x04, 0x00, 0x3A, 0x00, 0x01, 0x02)
        assertNull(Az80Protocol.parseGetModeResponse(errorStatus))
    }

    @Test
    fun parseSetModeAck_decodesSuccessAndFailure() {
        assertEquals(
            true,
            Az80Protocol.parseSetModeAck(byteArrayOf(0x05, 0x5B, 0x03, 0x00, 0x3B, 0x00, 0x00))
        )
        assertEquals(
            false,
            Az80Protocol.parseSetModeAck(byteArrayOf(0x05, 0x5B, 0x03, 0x00, 0x3B, 0x00, 0xFF.toByte()))
        )
    }

    @Test
    fun parseBatteryResponses_decodesTwsAndCradle() {
        val twsAgent = byteArrayOf(0x05, 0x5D, 0x05, 0x00, 0xD6.toByte(), 0x0C, 0x00, 0x00, 78)
        assertEquals(true to 78, Az80Protocol.parseTwsBatteryIndication(twsAgent))

        val cradle = byteArrayOf(0x05, 0x5B, 0x04, 0x00, 0x40, 0x00, 0x00, 50)
        assertEquals(50, Az80Protocol.parseCradleBatteryResponse(cradle))

        val combined = twsAgent + cradle
        val (frames, rem) = Az80Protocol.extractRacePackets(combined)
        assertEquals(2, frames.size)
        assertEquals(0, rem.size)
    }

    @Test
    fun codecPriorityCommandsAndResponses_encodeAndDecode() {
        assertArrayEquals(
            byteArrayOf(0x05, 0x5A, 0x02, 0x00, 0x10, 0x00),
            Az80Protocol.buildGetCodecPriorityCommand()
        )
        assertArrayEquals(
            byteArrayOf(0x05, 0x5A, 0x03, 0x00, 0x11, 0x00, 0x01),
            Az80Protocol.buildSetCodecPriorityCommand(Az80Protocol.CodecPriority.SOUND_QUALITY)
        )
        assertEquals(
            Az80Protocol.CodecPriority.CONNECTIVITY,
            Az80Protocol.parseGetCodecPriorityResponse(byteArrayOf(0x05, 0x5B, 0x04, 0x00, 0x10, 0x00, 0x00, 0x00))
        )
        assertEquals(
            Az80Protocol.CodecPriority.SOUND_QUALITY,
            Az80Protocol.parseGetCodecPriorityResponse(byteArrayOf(0x05, 0x5B, 0x04, 0x00, 0x10, 0x00, 0x00, 0x01))
        )
        assertEquals(
            Az80Protocol.CodecPriority.LDAC_PRIORITY,
            Az80Protocol.parseGetCodecPriorityResponse(byteArrayOf(0x05, 0x5B, 0x04, 0x00, 0x10, 0x00, 0x00, 0x11))
        )
    }

    @Test
    fun roleSwitchAndAgentChannel_encodeAndDecode() {
        assertArrayEquals(
            byteArrayOf(0x05, 0x5A, 0x02, 0x00, 0xD4.toByte(), 0x0C),
            Az80Protocol.buildCheckAgentChannelCommand()
        )
        assertArrayEquals(
            byteArrayOf(0x05, 0x5A, 0x02, 0x00, 0xD7.toByte(), 0x0C),
            Az80Protocol.buildRoleSwitchCommand()
        )
        assertEquals(
            true,
            Az80Protocol.parseCheckAgentChannelResponse(
                byteArrayOf(0x05, 0x5B, 0x04, 0x00, 0xD4.toByte(), 0x0C, 0x00, 0x01)
            )
        )
        assertEquals(
            false,
            Az80Protocol.parseCheckAgentChannelResponse(
                byteArrayOf(0x05, 0x5B, 0x04, 0x00, 0xD4.toByte(), 0x0C, 0x00, 0x00)
            )
        )
        assertEquals(
            true,
            Az80Protocol.parseRoleSwitchIndication(
                byteArrayOf(0x05, 0x5D, 0x03, 0x00, 0xD7.toByte(), 0x0C, 0x00)
            )
        )
    }
}
