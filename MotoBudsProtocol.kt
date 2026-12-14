package com.motobuds.widget

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.CRC32

enum class NoiseMode(val label: String, val modeByte: Byte) {
    OFF("Off", 0x00),
    TRANSPARENCY("Transp", 0x01),
    ANC("ANC", 0x02),
    ADAPTIVE("Adapt", 0x03)
}

data class BudsBattery(
    val left: Int? = null,
    val right: Int? = null,
    val caseLevel: Int? = null,
    val fallbackCombined: Int? = null
) {
    fun formatShort(): String {
        return when {
            left != null && right != null && caseLevel != null -> "L:$left% R:$right% C:$caseLevel%"
            left != null && right != null -> "L:$left% R:$right%"
            fallbackCombined != null && fallbackCombined in 0..100 -> "$fallbackCombined%"
            else -> "--%"
        }
    }
}

/**
 * Motorola Moto Buds RFCOMM PDU framing based on open-source reverse engineering
 * (ThisWasAryan/MotoBudsDesktopUtility & Wireless-Device-Battery-Monitor).
 *
 * Frame layout: 8-byte core header + payload + 4-byte CRC32.
 * Moto Buds 2 firmware revisions may vary on ANC/battery opcodes; use the in-app
 * RFCOMM Debug Log to verify raw responses if a command needs adjustment.
 */
object MotoBudsProtocol {
    val KNOWN_SERVICE_UUIDS: List<UUID> = listOf(
        UUID.fromString("192d0100-4899-11ee-be56-0242ac120002"),
        UUID.fromString("18290100-4899-11ee-be56-0242ac120002")
    )

    const val OPCODE_BATTERY_QUERY: Short = 0x0005
    const val OPCODE_NOISE_CONTROL: Short = 0x000B

    private var seqCounter: Byte = 1

    fun buildPacket(opcode: Short, payload: ByteArray = ByteArray(0)): ByteArray {
        val seq = seqCounter++
        val bodyLen = 8 + payload.size
        val buf = ByteBuffer.allocate(bodyLen + 4).order(ByteOrder.LITTLE_ENDIAN)
        // 8-byte core header: magic(2) + seq(1) + flags(1) + opcode(2) + payloadLen(2)
        buf.put(0xAA.toByte())
        buf.put(0x55.toByte())
        buf.put(seq)
        buf.put(0x00)
        buf.putShort(opcode)
        buf.putShort(payload.size.toShort())
        if (payload.isNotEmpty()) {
            buf.put(payload)
        }
        val crc = CRC32()
        crc.update(buf.array(), 0, bodyLen)
        buf.putInt(crc.value.toInt())
        return buf.array()
    }

    fun buildBatteryQueryPacket(): ByteArray = buildPacket(OPCODE_BATTERY_QUERY)

    fun buildNoiseControlPacket(mode: NoiseMode): ByteArray =
        buildPacket(OPCODE_NOISE_CONTROL, byteArrayOf(mode.modeByte))

    /**
     * Parses a Moto Buds battery response (opcode 0x0005).
     * Battery values in Motorola responses typically use bit 7 for charging flag
     * and bits 0..6 for percentage (0..100).
     */
    fun parseBatteryResponse(raw: ByteArray): BudsBattery? {
        if (raw.size < 11) return null
        val opcode = ByteBuffer.wrap(raw, 4, 2).order(ByteOrder.LITTLE_ENDIAN).short
        if (opcode != OPCODE_BATTERY_QUERY) return null

        val payloadStart = 8
        val leftRaw = raw.getOrNull(payloadStart)?.toInt()?.and(0x7F)
        val rightRaw = raw.getOrNull(payloadStart + 1)?.toInt()?.and(0x7F)
        val caseRaw = raw.getOrNull(payloadStart + 2)?.toInt()?.and(0x7F)

        val l = leftRaw?.takeIf { it in 0..100 }
        val r = rightRaw?.takeIf { it in 0..100 }
        val c = caseRaw?.takeIf { it in 0..100 }
        if (l == null && r == null && c == null) return null
        return BudsBattery(left = l, right = r, caseLevel = c)
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02X".format(it) }
}
