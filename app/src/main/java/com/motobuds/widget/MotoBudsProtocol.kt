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
    const val OPCODE_NOISE_CONTROL: Short = 0x0201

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

    fun buildNoiseControlPacket(mode: NoiseMode): ByteArray =
        buildPacket(OPCODE_NOISE_CONTROL, byteArrayOf(mode.modeByte, mode.subModeByte))

    /**
     * Parses a Moto Buds SPP battery response (opcode 0x0005 or 0x0009).
     * Frame starts with "HEAD" (4B) + TotalLen (2B) + Opcode (2B BE) + ... + Payload at offset 14.
     */
    fun parseBatteryResponse(raw: ByteArray): BudsBattery? {
        if (raw.size < 22) return null
        // Find "HEAD" magic in buffer
        var start = -1
        for (i in 0..(raw.size - 22)) {
            if (raw[i] == 0x48.toByte() && raw[i + 1] == 0x45.toByte() &&
                raw[i + 2] == 0x41.toByte() && raw[i + 3] == 0x44.toByte()
            ) {
                start = i
                break
            }
        }
        if (start < 0) return null

        val opcode = (((raw[start + 6].toInt() and 0xFF) shl 8) or (raw[start + 7].toInt() and 0xFF)).toShort()
        if (opcode != OPCODE_BATTERY_QUERY && opcode != OPCODE_BATTERY_NOTIFY) return null

        val payloadStart = start + 14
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
