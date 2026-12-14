package com.motobuds.widget

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.CRC32

enum class NoiseMode(val label: String, val modeByte: Byte, val subModeByte: Byte = 0x00) {
    OFF("Off", 0x00, 0x00),
    TRANSPARENCY("Transp", 0x02, 0x00),
    ANC("ANC", 0x01, 0x01),
    ADAPTIVE("Adapt", 0x01, 0x03)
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
 * Motorola Moto Buds Classic Bluetooth SPP / RFCOMM PDU framing.
 *
 * Frame layout (22 + N bytes):
 *   HEAD (4B: "HEAD") + TotalLen (2B LE: 8 + N) +
 *   Opcode (2B BE) + Type (1B: 0x80 req) + Result (1B: 0x00) +
 *   PayloadLen (2B LE: N) + Seq (2B LE) + Payload (NB) +
 *   CRC32 (4B LE over HEAD..Payload) + TAIL (4B: "TAIL")
 */
object MotoBudsProtocol {
    val KNOWN_SERVICE_UUIDS: List<UUID> = listOf(
        UUID.fromString("fc9d9fe0-4899-11ee-be56-0242ac120002"),
        UUID.fromString("192d0100-4899-11ee-be56-0242ac120002"),
        UUID.fromString("18290100-4899-11ee-be56-0242ac120002")
    )

    const val OPCODE_BATTERY_QUERY: Short = 0x0005
    const val OPCODE_BATTERY_NOTIFY: Short = 0x0009
    const val OPCODE_ANC_READ: Short = 0x0200
    const val OPCODE_NOISE_CONTROL: Short = 0x0201
    const val OPCODE_ANC_NOTIFY: Short = 0x0204

    private val HEAD = byteArrayOf(0x48, 0x45, 0x41, 0x44) // "HEAD"
    private val TAIL = byteArrayOf(0x54, 0x41, 0x49, 0x4C) // "TAIL"

    private var seqCounter: Short = 1

    fun buildPacket(opcode: Short, payload: ByteArray = ByteArray(0)): ByteArray {
        val seq = seqCounter++
        val coreLen = 8 + payload.size
        val crcInputLen = 4 + 2 + coreLen // HEAD(4) + TotalLen(2) + Core(8 + N)
        val totalPacketLen = crcInputLen + 4 + 4 // + CRC32(4) + TAIL(4)

        val buf = ByteBuffer.allocate(totalPacketLen).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(HEAD)
        buf.putShort(coreLen.toShort())
        // Opcode is Big-Endian
        buf.put(((opcode.toInt() shr 8) and 0xFF).toByte())
        buf.put((opcode.toInt() and 0xFF).toByte())
        buf.put(0x80.toByte()) // Type: Request with Ack
        buf.put(0x00.toByte()) // Result: Success
        buf.putShort(payload.size.toShort())
        buf.putShort(seq)
        if (payload.isNotEmpty()) {
            buf.put(payload)
        }

        val crc = CRC32()
        crc.update(buf.array(), 0, crcInputLen)
        buf.putInt(crc.value.toInt())
        buf.put(TAIL)
        return buf.array()
    }

    fun buildBatteryQueryPacket(): ByteArray = buildPacket(OPCODE_BATTERY_QUERY)

    fun buildAncQueryPacket(): ByteArray = buildPacket(OPCODE_ANC_READ)

    fun buildNoiseControlPacket(mode: NoiseMode): ByteArray {
        val payload = byteArrayOf(mode.modeByte, mode.subModeByte)
        return buildPacket(OPCODE_NOISE_CONTROL, payload)
    }

    fun parseBatteryResponse(raw: ByteArray): BudsBattery? {
        var i = 0
        while (i <= raw.size - 17) {
            if (raw[i] == HEAD[0] && raw[i + 1] == HEAD[1] && raw[i + 2] == HEAD[2] && raw[i + 3] == HEAD[3]) {
                val opcode = ((raw[i + 6].toInt() and 0xFF) shl 8) or (raw[i + 7].toInt() and 0xFF)
                if (opcode == 0x0005 || opcode == 0x0009) {
                    val leftRaw = raw[i + 14].toInt() and 0xFF
                    val rightRaw = raw[i + 15].toInt() and 0xFF
                    val caseRaw = raw[i + 16].toInt() and 0xFF
                    val left = if (leftRaw in 0..100) leftRaw else null
                    val right = if (rightRaw in 0..100) rightRaw else null
                    val caseLevel = if (caseRaw in 0..100) caseRaw else null
                    if (left != null || right != null || caseLevel != null) {
                        return BudsBattery(left = left, right = right, caseLevel = caseLevel)
                    }
                }
            }
            i++
        }
        return null
    }

    fun parseAncResponse(raw: ByteArray): NoiseMode? {
        var i = 0
        while (i <= raw.size - 16) {
            if (raw[i] == HEAD[0] && raw[i + 1] == HEAD[1] && raw[i + 2] == HEAD[2] && raw[i + 3] == HEAD[3]) {
                val opcode = ((raw[i + 6].toInt() and 0xFF) shl 8) or (raw[i + 7].toInt() and 0xFF)
                if (opcode == 0x0200 || opcode == 0x0204) {
                    val mode = raw[i + 14].toInt() and 0xFF
                    val subMode = raw[i + 15].toInt() and 0xFF
                    return when {
                        mode == 0x00 -> NoiseMode.OFF
                        mode == 0x02 -> NoiseMode.TRANSPARENCY
                        mode == 0x01 && subMode == 0x03 -> NoiseMode.ADAPTIVE
                        mode == 0x01 -> NoiseMode.ANC
                        else -> null
                    }
                }
            }
            i++
        }
        return null
    }

    fun bytesToHex(bytes: ByteArray): String = bytes.joinToString(" ") { "%02X".format(it) }
}
