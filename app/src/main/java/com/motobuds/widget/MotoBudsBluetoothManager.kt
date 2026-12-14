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
    fun openRfcommSocketPublic(device: BluetoothDevice, log: StringBuilder = StringBuilder()): BluetoothSocket? {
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
    private fun openRfcommSocket(device: BluetoothDevice, log: StringBuilder): BluetoothSocket? {
        return openRfcommSocketPublic(device, log)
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
                out.write(packet)
                out.flush()
                log.appendLine("TX (${mode.label}): ${MotoBudsProtocol.bytesToHex(packet)}")

                val battPkt = MotoBudsProtocol.buildBatteryQueryPacket()
                out.write(battPkt)
                out.flush()
                log.appendLine("TX (Battery): ${MotoBudsProtocol.bytesToHex(battPkt)}")

                Thread.sleep(250)
                var parsedBattery: BudsBattery? = null
                if (input.available() > 0) {
                    val buf = ByteArray(512)
                    val read = input.read(buf)
                    if (read > 0) {
                        val resp = buf.copyOf(read)
                        log.appendLine("RX: ${MotoBudsProtocol.bytesToHex(resp)}")
                        parsedBattery = MotoBudsProtocol.parseBatteryResponse(resp)
                    }
                }

                val finalBattery = parsedBattery ?: BudsBattery(fallbackCombined = fallback)
                BtOperationResult(true, device.name ?: "Moto Buds 2", finalBattery, activeMode = mode, debugLog = log.toString())
            }
        } catch (e: IOException) {
            log.appendLine("RFCOMM I/O Error: ${e.message}")
            BtOperationResult(false, device.name ?: "Moto Buds 2", BudsBattery(fallbackCombined = fallback), debugLog = log.toString())
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshBattery(): BtOperationResult {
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

                val pkt = MotoBudsProtocol.buildBatteryQueryPacket()
                out.write(pkt)
                out.flush()
                log.appendLine("TX (Battery): ${MotoBudsProtocol.bytesToHex(pkt)}")

                val ancPkt = MotoBudsProtocol.buildAncQueryPacket()
                out.write(ancPkt)
                out.flush()
                log.appendLine("TX (ANC): ${MotoBudsProtocol.bytesToHex(ancPkt)}")

                Thread.sleep(300)
                var parsedBattery: BudsBattery? = null
                var parsedMode: NoiseMode? = null
                val buf = ByteArray(1024)
                var attempts = 0
                while (attempts < 4 && (parsedBattery == null || parsedMode == null)) {
                    if (input.available() > 0) {
                        val read = input.read(buf)
                        if (read > 0) {
                            val resp = buf.copyOf(read)
                            log.appendLine("RX: ${MotoBudsProtocol.bytesToHex(resp)}")
                            if (parsedBattery == null) {
                                parsedBattery = MotoBudsProtocol.parseBatteryResponse(resp)
                            }
                            if (parsedMode == null) {
                                parsedMode = MotoBudsProtocol.parseAncResponse(resp)
                            }
                        }
                    } else {
                        Thread.sleep(150)
                    }
                    attempts++
                }

                val finalBattery = parsedBattery ?: BudsBattery(fallbackCombined = fallback)
                BtOperationResult(true, device.name ?: "Moto Buds 2", finalBattery, activeMode = parsedMode, debugLog = log.toString())
            }
        } catch (e: IOException) {
            log.appendLine("RFCOMM I/O Error: ${e.message}")
            BtOperationResult(false, device.name ?: "Moto Buds 2", BudsBattery(fallbackCombined = fallback), debugLog = log.toString())
        }
    }
}
