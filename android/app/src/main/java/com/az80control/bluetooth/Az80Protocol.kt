package com.az80control.bluetooth

import java.util.UUID

/**
 * Airoha RACE over RFCOMM protocol definitions for Technics EAH-AZ80.
 */
object Az80Protocol {
    val SPP_UUID: UUID = UUID.fromString("00000000-0000-0000-0099-aabbccddeeff")

    private const val HEADER_BYTE: Byte = 0x05
    private const val TYPE_COMMAND: Byte = 0x5A
    private const val TYPE_RESPONSE: Byte = 0x5B
    private const val TYPE_INDICATION: Byte = 0x5D

    const val RACE_ID_GET_A2DP_OPTION: Int = 0x0010
    const val RACE_ID_SET_A2DP_OPTION: Int = 0x0011
    const val RACE_ID_GET_MUSIC_VIDEO_BUFFER: Int = 0x003A
    const val RACE_ID_SET_MUSIC_VIDEO_BUFFER: Int = 0x003B
    const val RACE_ID_GET_CRADLE_BATTERY: Int = 0x0040
    const val RACE_ID_GET_GAME_MODE: Int = 0x0901
    const val RACE_ID_SET_GAME_MODE: Int = 0x1101
    const val RACE_ID_CHECK_AGENT_CHANNEL: Int = 0x0CD4
    const val RACE_ID_GET_TWS_BATTERY: Int = 0x0CD6
    const val RACE_ID_ROLE_SWITCH: Int = 0x0CD7

    enum class LatencyMode(val protocolByte: Byte, val label: String) {
        NORMAL(0x00, "Automatic"),
        SUPPRESS_INTERRUPTIONS(0x01, "Stable Audio"),
        LOW_LATENCY(0x02, "Low Latency")
    }

    enum class CodecPriority(val protocolByte: Byte, val label: String) {
        CONNECTIVITY(0x00, "Prioritize Connectivity"),
        SOUND_QUALITY(0x01, "Prioritize Sound Quality"),
        LDAC_PRIORITY(0x11, "Sound Quality + LDAC")
    }

    fun buildRacePacket(raceId: Int, payload: ByteArray = byteArrayOf()): ByteArray {
        val length = 2 + payload.size
        val out = ByteArray(6 + payload.size)
        out[0] = HEADER_BYTE
        out[1] = TYPE_COMMAND
        out[2] = (length and 0xFF).toByte()
        out[3] = ((length ushr 8) and 0xFF).toByte()
        out[4] = (raceId and 0xFF).toByte()
        out[5] = ((raceId ushr 8) and 0xFF).toByte()
        if (payload.isNotEmpty()) {
            payload.copyInto(out, destinationOffset = 6)
        }
        return out
    }

    fun buildSetModeCommand(mode: LatencyMode): ByteArray =
        buildRacePacket(RACE_ID_SET_MUSIC_VIDEO_BUFFER, byteArrayOf(mode.protocolByte))

    fun buildGetModeCommand(): ByteArray =
        buildRacePacket(RACE_ID_GET_MUSIC_VIDEO_BUFFER)

    fun buildGetCodecPriorityCommand(): ByteArray =
        buildRacePacket(RACE_ID_GET_A2DP_OPTION)

    fun buildSetCodecPriorityCommand(priority: CodecPriority): ByteArray =
        buildRacePacket(RACE_ID_SET_A2DP_OPTION, byteArrayOf(priority.protocolByte))

    fun buildGetBatteryCommand(agent: Boolean): ByteArray =
        buildRacePacket(RACE_ID_GET_TWS_BATTERY, byteArrayOf(if (agent) 0x00 else 0x01))

    fun buildGetCradleBatteryCommand(): ByteArray =
        buildRacePacket(RACE_ID_GET_CRADLE_BATTERY)

    fun buildCheckAgentChannelCommand(): ByteArray =
        buildRacePacket(RACE_ID_CHECK_AGENT_CHANNEL)

    fun buildRoleSwitchCommand(): ByteArray =
        buildRacePacket(RACE_ID_ROLE_SWITCH)

    fun buildGetGameModeCommand(): ByteArray =
        buildRacePacket(RACE_ID_GET_GAME_MODE, byteArrayOf(0x06, 0x00))

    fun buildSetGameModeCommand(enabled: Boolean): ByteArray =
        buildRacePacket(
            RACE_ID_SET_GAME_MODE,
            byteArrayOf(if (enabled) 0xA4.toByte() else 0xA5.toByte(), 0x00)
        )

    /**
     * Parses an incoming Airoha RACE response packet for GetMusicVideoBuffer (0x003A).
     * Expected format: [0x05, 0x5B, lenLo, lenHi, 0x3A, 0x00, status, mode]
     */
    fun parseGetModeResponse(packet: ByteArray): LatencyMode? {
        if (packet.size < 8) return null
        if (packet[0] != HEADER_BYTE || packet[1] != TYPE_RESPONSE) return null
        val raceId = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (raceId != RACE_ID_GET_MUSIC_VIDEO_BUFFER) return null
        val status = packet[6].toInt() and 0xFF
        if (status != 0) return null
        val modeByte = packet[7]
        return LatencyMode.entries.firstOrNull { it.protocolByte == modeByte }
    }

    /**
     * Parses a SetMusicVideoBuffer (0x003B) response status byte (0 = success).
     */
    fun parseSetModeAck(packet: ByteArray): Boolean? {
        if (packet.size < 7) return null
        if (packet[0] != HEADER_BYTE || packet[1] != TYPE_RESPONSE) return null
        val raceId = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (raceId != RACE_ID_SET_MUSIC_VIDEO_BUFFER) return null
        return (packet[6].toInt() and 0xFF) == 0
    }

    /**
     * Parses GetA2DPOption (0x0010, type 0x5B):
     * 0x11 (or bit 0x10) = Sound Quality + LDAC, 0x01 = Sound Quality (no LDAC), 0x00 = Connectivity.
     */
    fun parseGetCodecPriorityResponse(packet: ByteArray): CodecPriority? {
        if (packet.size < 8) return null
        if (packet[0] != HEADER_BYTE || packet[1] != TYPE_RESPONSE) return null
        val raceId = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (raceId != RACE_ID_GET_A2DP_OPTION) return null
        val status = packet[6].toInt() and 0xFF
        if (status != 0) return null
        val optionByte = packet[7].toInt() and 0xFF
        return when {
            (optionByte and 0x10) != 0 -> CodecPriority.LDAC_PRIORITY
            (optionByte and 0x01) != 0 -> CodecPriority.SOUND_QUALITY
            else -> CodecPriority.CONNECTIVITY
        }
    }

    fun parseSetCodecPriorityAck(packet: ByteArray): Boolean? {
        if (packet.size < 7) return null
        if (packet[0] != HEADER_BYTE || packet[1] != TYPE_RESPONSE) return null
        val raceId = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (raceId != RACE_ID_SET_A2DP_OPTION) return null
        return (packet[6].toInt() and 0xFF) == 0
    }

    /**
     * Parses GetGameMode (0x0901, type 0x5B): [05 5B 06 00 01 09 06 00 <state> <...>]
     */
    fun parseGetGameModeResponse(packet: ByteArray): Boolean? {
        if (packet.size < 9) return null
        if (packet[0] != HEADER_BYTE || packet[1] != TYPE_RESPONSE) return null
        val raceId = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (raceId != RACE_ID_GET_GAME_MODE) return null
        val status = packet[7].toInt() and 0xFF
        if (status != 0) return null
        return (packet[8].toInt() and 0xFF) != 0
    }

    fun parseSetGameModeAck(packet: ByteArray): Boolean? {
        if (packet.size < 7) return null
        if (packet[0] != HEADER_BYTE || packet[1] != TYPE_RESPONSE) return null
        val raceId = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (raceId != RACE_ID_SET_GAME_MODE) return null
        return (packet[6].toInt() and 0xFF) == 0
    }

    /**
     * Parses TWS earbud battery indication (0x0CD6, type 0x5D):
     * [0x05, 0x5D, lenLo, lenHi, 0xD6, 0x0C, status, agentOrClient, batteryPercent]
     */
    fun parseTwsBatteryIndication(packet: ByteArray): Pair<Boolean, Int>? {
        if (packet.size < 9) return null
        if (packet[0] != HEADER_BYTE || packet[1] != TYPE_INDICATION) return null
        val raceId = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (raceId != RACE_ID_GET_TWS_BATTERY) return null
        val status = packet[6].toInt() and 0xFF
        if (status != 0) return null
        val isAgent = (packet[7].toInt() and 0xFF) == 0
        val level = packet[8].toInt() and 0xFF
        if (level !in 0..100) return null
        return isAgent to level
    }

    /**
     * If a TWS battery indication (0x0CD6, type 0x5D) has a non-zero error status (e.g. bud
     * inside closed case), returns isAgent (true = Agent, false = Partner), else null.
     */
    fun parseTwsBatteryErrorSide(packet: ByteArray): Boolean? {
        if (packet.size < 8) return null
        if (packet[0] != HEADER_BYTE || packet[1] != TYPE_INDICATION) return null
        val raceId = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (raceId != RACE_ID_GET_TWS_BATTERY) return null
        val status = packet[6].toInt() and 0xFF
        if (status == 0) return null
        return (packet[7].toInt() and 0xFF) == 0
    }

    /**
     * Splits a raw RFCOMM byte stream buffer into complete RACE frames, returning
     * Pair(completePackets, remainingBytes).
     */
    fun extractRacePackets(buffer: ByteArray): Pair<List<ByteArray>, ByteArray> {
        val packets = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < buffer.size) {
            if ((buffer[offset].toInt() and 0x0F) != HEADER_BYTE.toInt()) {
                offset++
                continue
            }
            if (offset + 4 > buffer.size) break
            val payloadAndIdLen =
                (buffer[offset + 2].toInt() and 0xFF) or ((buffer[offset + 3].toInt() and 0xFF) shl 8)
            val totalLen = 4 + payloadAndIdLen
            if (totalLen < 6 || offset + totalLen > buffer.size) {
                if (totalLen < 6) {
                    offset++
                    continue
                }
                break
            }
            packets.add(buffer.copyOfRange(offset, offset + totalLen))
            offset += totalLen
        }
        val remainder = if (offset < buffer.size) buffer.copyOfRange(offset, buffer.size) else byteArrayOf()
        return packets to remainder
    }

    /**
     * Parses CheckAgentChannel (0x0CD4, type 0x5B):
     * [0x05, 0x5B, lenLo, lenHi, 0xD4, 0x0C, status, channel]
     * Returns true if Right earbud is currently Agent, false if Left is Agent.
     */
    fun parseCheckAgentChannelResponse(packet: ByteArray): Boolean? {
        if (packet.size < 8) return null
        if (packet[0] != HEADER_BYTE || packet[1] != TYPE_RESPONSE) return null
        val raceId = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (raceId != RACE_ID_CHECK_AGENT_CHANNEL) return null
        val status = packet[6].toInt() and 0xFF
        if (status != 0) return null
        return (packet[7].toInt() and 0xFF) == 1
    }

    /**
     * Parses RoleSwitch indication/ack (0x0CD7, type 0x5D or 0x5B):
     * Returns true if status == 0 (success).
     */
    fun parseRoleSwitchIndication(packet: ByteArray): Boolean? {
        if (packet.size < 7) return null
        if (packet[0] != HEADER_BYTE || packet[1] != TYPE_INDICATION) return null
        val raceId = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (raceId != RACE_ID_ROLE_SWITCH) return null
        return (packet[6].toInt() and 0xFF) == 0
    }

    /**
     * Parses cradle/case battery response (0x0040, type 0x5B).
     */
    fun parseCradleBatteryResponse(packet: ByteArray): Int? {
        if (packet.size < 8) return null
        if (packet[0] != HEADER_BYTE || packet[1] != TYPE_RESPONSE) return null
        val raceId = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (raceId != RACE_ID_GET_CRADLE_BATTERY) return null
        val status = packet[6].toInt() and 0xFF
        if (status != 0) return null
        val level = packet[7].toInt() and 0xFF
        return if (level in 0..100) level else null
    }

    fun isCradleBatteryErrorResponse(packet: ByteArray): Boolean {
        if (packet.size < 7) return false
        if (packet[0] != HEADER_BYTE || packet[1] != TYPE_RESPONSE) return false
        val raceId = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (raceId != RACE_ID_GET_CRADLE_BATTERY) return false
        return (packet[6].toInt() and 0xFF) != 0
    }
}
