package com.motobuds.widget

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import java.io.IOException
import java.util.UUID

data class BtOperationResult(
    val success: Boolean,
    val deviceName: String,
    val battery: BudsBattery,
    val activeMode: NoiseMode? = null,
    val debugLog: String = ""
)

class MotoBudsBluetoothManager(private val context: Context) {

    private val adapter: BluetoothAdapter?
        get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    @SuppressLint("MissingPermission")
    fun findPairedMotoBuds(): BluetoothDevice? {
        val bonded = adapter?.bondedDevices ?: return null
        return bonded.firstOrNull { device ->
            val n = device.name?.lowercase() ?: ""
            n.contains("moto buds") || n.contains("motobuds")
        }
    }

    @SuppressLint("MissingPermission")
    fun readSystemBatteryFallback(device: BluetoothDevice): Int? {
        return try {
            val method = device.javaClass.getMethod("getBatteryLevel")
            val level = method.invoke(device) as? Int
            level?.takeIf { it in 0..100 }
        } catch (_: Exception) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun candidateUuids(device: BluetoothDevice): List<UUID> {
        val discovered = device.uuids?.map { it.uuid } ?: emptyList()
        val customDiscovered = discovered.filter { uuid ->
            val s = uuid.toString().lowercase()
            !s.endsWith("-0000-1000-8000-00805f9b34fb")
        }
        return (MotoBudsProtocol.KNOWN_SERVICE_UUIDS + customDiscovered).distinct()
    }

    @SuppressLint("MissingPermission")
    private fun openRfcommSocket(device: BluetoothDevice, log: StringBuilder): BluetoothSocket? {
        val uuids = candidateUuids(device)
        log.appendLine("Candidate UUIDs: ${uuids.joinToString()}")
        for (uuid in uuids) {
            try {
                val socket = device.createRfcommSocketToServiceRecord(uuid)
                socket.connect()
                log.appendLine("Connected RFCOMM: $uuid")
                return socket
            } catch (e: IOException) {
                log.appendLine("Failed $uuid: ${e.message}")
            }
        }
        return null
    }

    @SuppressLint("MissingPermission")
    fun sendNoiseMode(mode: NoiseMode): BtOperationResult {
        val log = StringBuilder()
        val device = findPairedMotoBuds()
            ?: return BtOperationResult(false, "Moto Buds 2 (Not Paired)", BudsBattery(), debugLog = "No paired Moto Buds found.")

        val fallback = readSystemBatteryFallback(device)
        val socket = openRfcommSocket(device, log)
            ?: return BtOperationResult(false, device.name ?: "Moto Buds 2", BudsBattery(fallbackCombined = fallback), debugLog = log.toString())

        return try {
            socket.use { sock ->
                val out = sock.outputStream
                val input = sock.inputStream

                val packet = MotoBudsProtocol.buildNoiseControlPacket(mode)
                log.appendLine("TX (${mode.label}): ${MotoBudsProtocol.bytesToHex(packet)}")
                out.write(packet)
                out.flush()

                Thread.sleep(150)
                val rxBuf = ByteArray(128)
                val readCount = if (input.available() > 0) input.read(rxBuf) else 0
                if (readCount > 0) {
                    log.appendLine("RX: ${MotoBudsProtocol.bytesToHex(rxBuf.copyOf(readCount))}")
                }

                // Also query battery on the same open socket
                val battPkt = MotoBudsProtocol.buildBatteryQueryPacket()
                out.write(battPkt)
                out.flush()
                Thread.sleep(150)
                val bRead = if (input.available() > 0) input.read(rxBuf) else 0
                val parsedBatt = if (bRead > 0) {
                    val bBytes = rxBuf.copyOf(bRead)
                    log.appendLine("RX Batt: ${MotoBudsProtocol.bytesToHex(bBytes)}")
                    MotoBudsProtocol.parseBatteryResponse(bBytes)
                } else null

                BtOperationResult(
                    success = true,
                    deviceName = device.name ?: "Moto Buds 2",
                    battery = parsedBatt ?: BudsBattery(fallbackCombined = fallback),
                    activeMode = mode,
                    debugLog = log.toString()
                )
            }
        } catch (e: Exception) {
            log.appendLine("Error: ${e.message}")
            BtOperationResult(false, device.name ?: "Moto Buds 2", BudsBattery(fallbackCombined = fallback), debugLog = log.toString())
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshBattery(): BtOperationResult {
        val log = StringBuilder()
        val device = findPairedMotoBuds()
            ?: return BtOperationResult(false, "Moto Buds 2 (Offline)", BudsBattery(), debugLog = "No paired Moto Buds found.")

        val fallback = readSystemBatteryFallback(device)
        val socket = openRfcommSocket(device, log)
            ?: return BtOperationResult(
                success = fallback != null,
                deviceName = device.name ?: "Moto Buds 2",
                battery = BudsBattery(fallbackCombined = fallback),
                debugLog = log.toString()
            )

        return try {
            socket.use { sock ->
                val out = sock.outputStream
                val input = sock.inputStream
                val pkt = MotoBudsProtocol.buildBatteryQueryPacket()
                log.appendLine("TX Batt: ${MotoBudsProtocol.bytesToHex(pkt)}")
                out.write(pkt)
                out.flush()
                Thread.sleep(180)
                val rxBuf = ByteArray(128)
                val count = if (input.available() > 0) input.read(rxBuf) else 0
                val parsed = if (count > 0) {
                    val bytes = rxBuf.copyOf(count)
                    log.appendLine("RX Batt: ${MotoBudsProtocol.bytesToHex(bytes)}")
                    MotoBudsProtocol.parseBatteryResponse(bytes)
                } else null

                BtOperationResult(
                    success = true,
                    deviceName = device.name ?: "Moto Buds 2",
                    battery = parsed ?: BudsBattery(fallbackCombined = fallback),
                    debugLog = log.toString()
                )
            }
        } catch (e: Exception) {
            log.appendLine("Error: ${e.message}")
            BtOperationResult(false, device.name ?: "Moto Buds 2", BudsBattery(fallbackCombined = fallback), debugLog = log.toString())
        }
    }
}
