package com.example.automation

import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.charset.StandardCharsets

data class KasaDiscoveredDevice(
    val ip: String,
    val alias: String,
    val model: String,
    val isBulb: Boolean,
    val isOn: Boolean?
)

data class KasaCommandResult(
    val succeeded: Boolean,
    val message: String
)

/**
 * Direct local-LAN controller for TP-Link Kasa smart bulbs (e.g. KL125, KL110, KL130, LB1xx)
 * and smart plugs (HS100, HS105, KP115) using the Kasa XOR autokey protocol on port 9999.
 * Zero cloud account, zero IFTTT key, zero external hub required.
 */
object KasaLanController {

    private const val KASA_PORT = 9999
    private const val XOR_INITIAL_KEY = 171 // 0xAB
    private const val CMD_GET_SYSINFO = """{"system":{"get_sysinfo":{}}}"""

    /**
     * Encrypts plaintext JSON using the TP-Link Kasa autokey XOR cipher (no TCP length header).
     */
    fun encryptPayload(plainText: String): ByteArray {
        val plain = plainText.toByteArray(StandardCharsets.UTF_8)
        var key = XOR_INITIAL_KEY
        val out = ByteArray(plain.size)
        for (i in plain.indices) {
            val cipherByte = key xor (plain[i].toInt() and 0xFF)
            key = cipherByte
            out[i] = cipherByte.toByte()
        }
        return out
    }

    /**
     * Decrypts TP-Link Kasa XOR-encrypted bytes back to UTF-8 JSON.
     */
    fun decryptPayload(cipher: ByteArray, length: Int = cipher.size): String {
        var key = XOR_INITIAL_KEY
        val out = ByteArray(length)
        for (i in 0 until length) {
            val cipherByte = cipher[i].toInt() and 0xFF
            val plainByte = key xor cipherByte
            key = cipherByte
            out[i] = plainByte.toByte()
        }
        return String(out, StandardCharsets.UTF_8)
    }

    /**
     * Broadcasts a Kasa get_sysinfo discovery packet on UDP port 9999 across all local IPv4 subnets
     * and collects every responding TP-Link Kasa bulb/plug on the user's Wi-Fi.
     */
    suspend fun discoverDevices(timeoutMs: Long = 2200L): List<KasaDiscoveredDevice> =
        withContext(Dispatchers.IO) {
            val found = linkedMapOf<String, KasaDiscoveredDevice>()
            val queryBytes = encryptPayload(CMD_GET_SYSINFO)
            val broadcastTargets = collectBroadcastAddresses()

            DebugLogStore.i(
                LogCategory.EXECUTOR,
                "Scanning Wi-Fi for TP-Link Kasa devices",
                "targets=${broadcastTargets.joinToString { it.hostAddress ?: "?" }}"
            )

            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket().apply {
                    broadcast = true
                    soTimeout = 450
                }
                // Send twice (200ms apart) so Wi-Fi bulbs sleeping on DTIM beacons wake up reliably
                repeat(2) { pass ->
                    broadcastTargets.forEach { targetAddr ->
                        try {
                            val pkt = DatagramPacket(queryBytes, queryBytes.size, targetAddr, KASA_PORT)
                            socket.send(pkt)
                        } catch (_: Exception) {
                        }
                    }
                    val deadline = System.currentTimeMillis() + (if (pass == 0) timeoutMs / 2 else timeoutMs / 2)
                    val recvBuf = ByteArray(4096)
                    while (System.currentTimeMillis() < deadline) {
                        val recvPkt = DatagramPacket(recvBuf, recvBuf.size)
                        try {
                            socket.receive(recvPkt)
                            val ip = recvPkt.address.hostAddress ?: continue
                            val jsonStr = decryptPayload(recvPkt.data, recvPkt.length)
                            parseSysInfoDevice(ip, jsonStr)?.let { dev ->
                                found[ip] = dev
                            }
                        } catch (_: SocketTimeoutException) {
                            break
                        } catch (_: Exception) {
                        }
                    }
                }
            } catch (e: Exception) {
                DebugLogStore.w(LogCategory.EXECUTOR, "Kasa UDP discovery error", e.message)
            } finally {
                try {
                    socket?.close()
                } catch (_: Exception) {
                }
            }

            val result = found.values.sortedBy { it.alias.lowercase() }
            DebugLogStore.i(
                LogCategory.EXECUTOR,
                "Kasa Wi-Fi scan found ${result.size} device(s)",
                result.joinToString { "${it.alias} (${it.model} @ ${it.ip})" }
            )
            result
        }

    /**
     * Executes a `kasa://<ip>/<off|on|toggle>` command directly against a local TP-Link Kasa device.
     */
    suspend fun executeKasaUri(rawUri: String): KasaCommandResult = withContext(Dispatchers.IO) {
        val parsed = try {
            URI(rawUri.trim())
        } catch (e: Exception) {
            return@withContext KasaCommandResult(false, "Invalid kasa:// URI: ${e.message}")
        }

        if (!parsed.rawUserInfo.isNullOrEmpty()) {
            DebugLogStore.security("Blocked Kasa URI containing embedded credentials")
            return@withContext KasaCommandResult(
                false,
                "Embedded credentials in kasa:// URI are not allowed."
            )
        }

        val host = parsed.host?.trim().orEmpty()
        if (host.isEmpty() || !TapoLanController.isPrivateIpv4(host)) {
            return@withContext KasaCommandResult(
                false,
                "Kasa target must be a private home Wi-Fi IPv4 address (e.g. kasa://192.168.1.42/toggle)"
            )
        }

        val actionSegment = parsed.path?.trim('/')?.lowercase().orEmpty().ifBlank { "toggle" }
        val port = KASA_PORT

        try {
            // Step 1: Query sysinfo to detect bulb vs plug and current on/off state
            val sysInfoRaw = sendCommand(host, port, CMD_GET_SYSINFO)
            val device = parseSysInfoDevice(host, sysInfoRaw)
            val isBulb = device?.isBulb ?: true
            val currentOn = device?.isOn
            val displayName = device?.alias?.ifBlank { host } ?: host

            val desiredOn: Boolean = when (actionSegment) {
                "on", "1", "true" -> true
                "off", "0", "false" -> false
                "toggle" -> !(currentOn ?: true)
                else -> !(currentOn ?: true)
            }

            val onOffInt = if (desiredOn) 1 else 0
            val cmdJson = if (isBulb) {
                """{"smartlife.iot.smartbulb.lightingservice":{"transition_light_state":{"on_off":$onOffInt,"transition_period":250}}}"""
            } else {
                """{"system":{"set_relay_state":{"state":$onOffInt}}}"""
            }

            val respRaw = sendCommand(host, port, cmdJson)
            val errCode = extractErrorCode(respRaw)
            if (errCode != 0) {
                return@withContext KasaCommandResult(
                    succeeded = false,
                    message = "Kasa '$displayName' returned error code $errCode"
                )
            }

            val stateWord = if (desiredOn) "ON" else "OFF"
            val modelSuffix = device?.model?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
            KasaCommandResult(
                succeeded = true,
                message = "Turned $stateWord '$displayName'$modelSuffix via local Wi-Fi"
            )
        } catch (e: Exception) {
            DebugLogStore.e(LogCategory.EXECUTOR, "Kasa LAN command failed for $host", throwable = e)
            val hint = when {
                e is SocketTimeoutException -> "Timed out reaching Kasa bulb at $host — verify your phone is on the same Wi-Fi and the bulb has power."
                e.message?.contains("ECONNREFUSED", ignoreCase = true) == true ->
                    "Connection refused by $host:9999 — confirm the bulb's IP in Device Presets (Scan Wi-Fi) or check if it uses newer KLAP firmware."
                else -> "Kasa LAN error ($host): ${e.localizedMessage ?: e::class.java.simpleName}"
            }
            KasaCommandResult(false, hint)
        }
    }

    /**
     * Sends a single Kasa JSON command over TCP port 9999 with automatic wake-up retry for
     * sleeping Wi-Fi bulbs (such as KL125/KL110 in DTIM power-save mode), falling back to a
     * dual-packet UDP query if TCP fails.
     */
    private fun sendCommand(host: String, port: Int, jsonCommand: String): String {
        val encrypted = encryptPayload(jsonCommand)
        val firstTcpErr = try {
            return sendTcpCommand(host, port, encrypted, connectTimeoutMs = 1500, readTimeoutMs = 2000)
        } catch (err: Exception) {
            err
        }

        // Sleeping Kasa bulbs frequently drop the first TCP SYN while waking from Wi-Fi power-save.
        // Send a lightweight UDP wake-up nudge and retry TCP immediately before giving up on TCP.
        if (firstTcpErr is SocketTimeoutException) {
            DebugLogStore.d(
                LogCategory.EXECUTOR,
                "Kasa TCP 9999 initial timeout for $host — waking bulb and retrying TCP",
                firstTcpErr.message
            )
            sendUdpWakePulse(host, port)
            try {
                return sendTcpCommand(host, port, encrypted, connectTimeoutMs = 2200, readTimeoutMs = 2500)
            } catch (retryErr: Exception) {
                DebugLogStore.d(
                    LogCategory.EXECUTOR,
                    "Kasa TCP 9999 retry failed for $host — falling back to UDP",
                    retryErr.message
                )
                return try {
                    sendUdpCommand(host, port, encrypted)
                } catch (udpErr: Exception) {
                    DebugLogStore.d(LogCategory.EXECUTOR, "Kasa UDP 9999 fallback also failed for $host", udpErr.message)
                    throw retryErr
                }
            }
        }

        DebugLogStore.d(LogCategory.EXECUTOR, "Kasa TCP 9999 fallback to UDP for $host", firstTcpErr.message)
        return try {
            sendUdpCommand(host, port, encrypted)
        } catch (udpErr: Exception) {
            DebugLogStore.d(LogCategory.EXECUTOR, "Kasa UDP 9999 fallback also failed for $host", udpErr.message)
            throw firstTcpErr
        }
    }

    private fun sendUdpWakePulse(host: String, port: Int) {
        try {
            val probe = encryptPayload(CMD_GET_SYSINFO)
            DatagramSocket().use { socket ->
                val addr = InetAddress.getByName(host)
                socket.send(DatagramPacket(probe, probe.size, addr, port))
            }
        } catch (_: Exception) {
        }
    }

    private fun sendTcpCommand(
        host: String,
        port: Int,
        encryptedPayload: ByteArray,
        connectTimeoutMs: Int = 2000,
        readTimeoutMs: Int = 2500
    ): String {
        Socket().use { socket ->
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
            socket.soTimeout = readTimeoutMs
            val out = DataOutputStream(socket.getOutputStream())
            out.writeInt(encryptedPayload.size) // 4-byte big-endian length header
            out.write(encryptedPayload)
            out.flush()

            val input = DataInputStream(socket.getInputStream())
            val respLen = input.readInt()
            if (respLen <= 0 || respLen > 65536) {
                throw IllegalStateException("Unexpected Kasa TCP response length: $respLen")
            }
            val respBuf = ByteArray(respLen)
            input.readFully(respBuf)
            return decryptPayload(respBuf)
        }
    }

    private fun sendUdpCommand(host: String, port: Int, encryptedPayload: ByteArray): String {
        DatagramSocket().use { socket ->
            socket.soTimeout = 1000
            val addr = InetAddress.getByName(host)
            val sendPkt = DatagramPacket(encryptedPayload, encryptedPayload.size, addr, port)
            val recvBuf = ByteArray(4096)
            var lastTimeout: SocketTimeoutException? = null
            repeat(2) {
                socket.send(sendPkt)
                val recvPkt = DatagramPacket(recvBuf, recvBuf.size)
                try {
                    socket.receive(recvPkt)
                    return decryptPayload(recvPkt.data, recvPkt.length)
                } catch (e: SocketTimeoutException) {
                    lastTimeout = e
                }
            }
            throw lastTimeout ?: SocketTimeoutException("Timed out waiting for Kasa UDP reply from $host")
        }
    }

    internal fun parseSysInfoDevice(ip: String, jsonStr: String): KasaDiscoveredDevice? {
        return try {
            val root = JSONObject(jsonStr)
            val sysinfo = root.optJSONObject("system")?.optJSONObject("get_sysinfo") ?: return null
            val alias = sysinfo.optString("alias").ifBlank { "Kasa Device" }
            val model = sysinfo.optString("model").ifBlank { "TP-Link Kasa" }
            val micType = sysinfo.optString("mic_type").ifBlank { sysinfo.optString("type") }
            val isBulb = sysinfo.has("light_state") ||
                micType.contains("SMARTBULB", ignoreCase = true) ||
                model.startsWith("KL", ignoreCase = true) ||
                model.startsWith("LB", ignoreCase = true)

            val isOn: Boolean? = if (isBulb) {
                val ls = sysinfo.optJSONObject("light_state")
                if (ls != null && ls.has("on_off")) ls.optInt("on_off") == 1 else null
            } else if (sysinfo.has("relay_state")) {
                sysinfo.optInt("relay_state") == 1
            } else {
                null
            }

            KasaDiscoveredDevice(
                ip = ip,
                alias = alias,
                model = model,
                isBulb = isBulb,
                isOn = isOn
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun extractErrorCode(respJson: String): Int {
        return try {
            val root = JSONObject(respJson)
            val bulbResp = root
                .optJSONObject("smartlife.iot.smartbulb.lightingservice")
                ?.optJSONObject("transition_light_state")
            if (bulbResp != null) return bulbResp.optInt("err_code", 0)

            val plugResp = root.optJSONObject("system")?.optJSONObject("set_relay_state")
            if (plugResp != null) return plugResp.optInt("err_code", 0)
            0
        } catch (_: Exception) {
            0
        }
    }

    private fun collectBroadcastAddresses(): List<InetAddress> {
        val out = linkedSetOf<InetAddress>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val ni = interfaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                for (ifa in ni.interfaceAddresses) {
                    val addr = ifa.address
                    val bcast = ifa.broadcast
                    if (addr is Inet4Address && bcast != null) {
                        out.add(bcast)
                    }
                }
            }
        } catch (_: Exception) {
        }
        try {
            out.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Exception) {
        }
        return out.toList()
    }
}
