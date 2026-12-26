package com.example.automation

import android.content.Context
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
    val isOn: Boolean?,
    val deviceId: String = ""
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
    private const val IP_CACHE_PREFS = "tapnc_kasa_ip_cache"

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
     * Executes a `kasa://<ip>/<off|on|toggle>[?bri=1..100&ct=2500..6500]` command directly against a
     * local TP-Link Kasa device. Automatically recovers when the router reassigns the bulb's DHCP IP
     * (via local UDP discovery + on-device IP remap cache) or when newer Kasa firmware moves from
     * port 9999 to KLAP port 80.
     */
    suspend fun executeKasaUri(
        rawUri: String,
        expectedAliasHint: String? = null,
        context: Context? = null,
        tapoCredentials: TapoCredentials? = null,
        onProgress: ((String) -> Unit)? = null
    ): KasaCommandResult = withContext(Dispatchers.IO) {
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

        val originalHost = parsed.host?.trim().orEmpty()
        if (originalHost.isEmpty() || !TapoLanController.isPrivateIpv4(originalHost)) {
            return@withContext KasaCommandResult(
                false,
                "Kasa target must be a private home Wi-Fi IPv4 address (e.g. kasa://192.168.1.42/toggle)"
            )
        }

        val actionSegment = parsed.path?.trim('/')?.lowercase().orEmpty().ifBlank { "toggle" }
        val (brightnessPct, colorTempKelvin) = LanDeviceIpCache.parseLightTuningParams(parsed.rawQuery)
        val port = KASA_PORT
        val cachedEntry = loadCachedHostMeta(context, originalHost)

        // 1. Try cached remapped IP first (if router previously changed this bulb's DHCP IP)
        val cachedRemapIp = cachedEntry?.remappedIp?.takeIf {
            it != originalHost && TapoLanController.isPrivateIpv4(it)
        }
        if (cachedRemapIp != null) {
            val remappedAttempt = runCatching {
                executeDirectKasaCommand(
                    host = cachedRemapIp,
                    port = port,
                    actionSegment = actionSegment,
                    brightnessPct = brightnessPct,
                    colorTempKelvin = colorTempKelvin,
                    onProgress = onProgress
                )
            }
            val remappedResult = remappedAttempt.getOrNull()
            if (remappedResult != null && remappedResult.result.succeeded) {
                saveCachedHostMeta(context, originalHost, cachedRemapIp, remappedResult.device)
                return@withContext remappedResult.result
            }
        }

        // 2. Try the original IP written on the NFC tag
        val primaryError = try {
            val direct = executeDirectKasaCommand(
                host = originalHost,
                port = port,
                actionSegment = actionSegment,
                brightnessPct = brightnessPct,
                colorTempKelvin = colorTempKelvin,
                onProgress = onProgress
            )
            if (direct.result.succeeded) {
                saveCachedHostMeta(context, originalHost, originalHost, direct.device)
            }
            return@withContext direct.result
        } catch (e: Exception) {
            e
        }

        // 3. Auto-recovery: scan local Wi-Fi UDP 9999 for DHCP IP change so physical NFC stickers keep working!
        val isConnRefused = primaryError.message?.contains("ECONNREFUSED", ignoreCase = true) == true
        onProgress?.invoke("Kasa IP changed — scanning Wi-Fi…")
        val discovered = runCatching { discoverDevices(timeoutMs = 1500L) }.getOrDefault(emptyList())
        val matched = findBestMatchingDevice(
            discovered = discovered,
            expectedAliasHint = expectedAliasHint,
            knownAlias = cachedEntry?.alias,
            knownDeviceId = cachedEntry?.deviceId
        )

        if (matched != null && matched.ip != originalHost && TapoLanController.isPrivateIpv4(matched.ip)) {
            DebugLogStore.i(
                LogCategory.EXECUTOR,
                "Auto-recovered Kasa DHCP IP change for '${matched.alias}' (${matched.model}) -> ${matched.ip}"
            )
            try {
                val recovered = executeDirectKasaCommand(
                    host = matched.ip,
                    port = port,
                    actionSegment = actionSegment,
                    brightnessPct = brightnessPct,
                    colorTempKelvin = colorTempKelvin,
                    onProgress = onProgress
                )
                if (recovered.result.succeeded) {
                    saveCachedHostMeta(context, originalHost, matched.ip, recovered.device ?: matched)
                    return@withContext KasaCommandResult(
                        succeeded = true,
                        message = "${recovered.result.message} (auto-updated IP)"
                    )
                }
                return@withContext recovered.result
            } catch (retryErr: Exception) {
                DebugLogStore.w(
                    LogCategory.EXECUTOR,
                    "Kasa auto-recovered IP ${matched.ip} failed",
                    retryErr.message
                )
            }
        }

        // 4. If port 9999 was actively refused, check whether the bulb upgraded to TP-Link KLAP (port 80)
        if (isConnRefused) {
            val querySuffix = parsed.rawQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
            if (tapoCredentials != null) {
                DebugLogStore.i(LogCategory.EXECUTOR, "Trying TP-Link KLAP fallback on $originalHost after port 9999 refusal")
                val klapRes = TapoLanController.executeTapoUri(
                    rawUri = "tapo://$originalHost/$actionSegment$querySuffix",
                    credentials = tapoCredentials,
                    expectedLabelHint = expectedAliasHint,
                    context = context,
                    onProgress = onProgress
                )
                if (klapRes.succeeded) {
                    return@withContext KasaCommandResult(true, "${klapRes.message} (KLAP fallback)")
                }
            } else {
                val klapDevices = runCatching { TapoLanController.discoverDevices(timeoutMs = 1100L) }.getOrDefault(emptyList())
                if (klapDevices.any { it.ip == originalHost }) {
                    DebugLogStore.w(LogCategory.EXECUTOR, "Detected KLAP firmware on $originalHost (port 9999 closed)")
                    return@withContext KasaCommandResult(
                        false,
                        "Kasa device at $originalHost uses newer KLAP firmware (port 9999 closed). Open Device Presets → TP-Link Tapo/Kasa KLAP to unlock with your TP-Link account."
                    )
                }
            }
        }

        DebugLogStore.e(LogCategory.EXECUTOR, "Kasa LAN command failed for $originalHost", throwable = primaryError)
        val hint = when {
            discovered.isNotEmpty() -> {
                val names = discovered.take(3).joinToString { it.alias }
                "Kasa bulb at $originalHost didn't match ($names found on Wi-Fi) — open Device Presets → Scan Wi-Fi to re-select it."
            }
            primaryError is SocketTimeoutException ->
                "Timed out reaching Kasa bulb at $originalHost — verify your phone is on the same Wi-Fi and the bulb has power."
            isConnRefused ->
                "Connection refused by $originalHost:9999 (0 Kasa bulbs replied on Wi-Fi) — the bulb's IP may have changed, it may be powered off at the switch, or your phone may be on another Wi-Fi/VPN."
            else -> "Kasa LAN error ($originalHost): ${primaryError.localizedMessage ?: primaryError::class.java.simpleName}"
        }
        KasaCommandResult(false, hint)
    }

    private data class DirectKasaExecution(
        val result: KasaCommandResult,
        val device: KasaDiscoveredDevice?
    )

    private fun executeDirectKasaCommand(
        host: String,
        port: Int,
        actionSegment: String,
        brightnessPct: Int? = null,
        colorTempKelvin: Int? = null,
        onProgress: ((String) -> Unit)? = null
    ): DirectKasaExecution {
        val sysInfoRaw = sendCommand(host, port, CMD_GET_SYSINFO, onProgress)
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
        val hasTuning = isBulb && desiredOn && (brightnessPct != null || colorTempKelvin != null)
        val cmdJson = buildKasaTransitionJson(
            isBulb = isBulb,
            desiredOn = desiredOn,
            brightnessPct = if (hasTuning) brightnessPct else null,
            colorTempKelvin = if (hasTuning) colorTempKelvin else null
        )

        var respRaw = sendCommand(host, port, cmdJson, onProgress)
        var errCode = extractErrorCode(respRaw)
        // If a non-tunable bulb rejected color_temp/brightness, cleanly fall back to plain on_off.
        if (errCode != 0 && hasTuning) {
            val fallbackJson = buildKasaTransitionJson(isBulb = true, desiredOn = desiredOn, brightnessPct = null, colorTempKelvin = null)
            respRaw = sendCommand(host, port, fallbackJson, onProgress)
            errCode = extractErrorCode(respRaw)
        }
        if (errCode != 0) {
            return DirectKasaExecution(
                result = KasaCommandResult(
                    succeeded = false,
                    message = "Kasa '$displayName' returned error code $errCode"
                ),
                device = device
            )
        }

        val stateWord = if (desiredOn) "ON" else "OFF"
        val tuningParts = buildList {
            if (hasTuning && brightnessPct != null) add("$brightnessPct%")
            if (hasTuning && colorTempKelvin != null) add("${colorTempKelvin}K")
        }
        val tuningSuffix = if (tuningParts.isNotEmpty()) " [${tuningParts.joinToString(", ")}]" else ""
        val modelSuffix = device?.model?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        return DirectKasaExecution(
            result = KasaCommandResult(
                succeeded = true,
                message = "Turned $stateWord '$displayName'$tuningSuffix$modelSuffix via local Wi-Fi"
            ),
            device = device
        )
    }

    internal fun buildKasaTransitionJson(
        isBulb: Boolean,
        desiredOn: Boolean,
        brightnessPct: Int? = null,
        colorTempKelvin: Int? = null
    ): String {
        val onOffInt = if (desiredOn) 1 else 0
        if (!isBulb) {
            return """{"system":{"set_relay_state":{"state":$onOffInt}}}"""
        }
        val fields = mutableListOf(
            "\"on_off\":$onOffInt",
            "\"transition_period\":250"
        )
        if (desiredOn) {
            brightnessPct?.let { fields.add("\"brightness\":${it.coerceIn(1, 100)}") }
            colorTempKelvin?.let {
                fields.add("\"color_temp\":${it.coerceIn(2500, 6500)}")
                fields.add("\"hue\":0")
                fields.add("\"saturation\":0")
            }
        }
        return """{"smartlife.iot.smartbulb.lightingservice":{"transition_light_state":{${fields.joinToString(",")}}}}"""
    }

    private data class CachedKasaHostMeta(
        val remappedIp: String?,
        val alias: String?,
        val deviceId: String?
    )

    private fun loadCachedHostMeta(context: Context?, originalHost: String): CachedKasaHostMeta? {
        val appCtx = context?.applicationContext ?: return null
        val prefs = appCtx.getSharedPreferences(IP_CACHE_PREFS, Context.MODE_PRIVATE)
        val remapped = prefs.getString("ip:$originalHost", null)?.trim()?.ifBlank { null }
        val alias = prefs.getString("alias:$originalHost", null)?.trim()?.ifBlank { null }
        val devId = prefs.getString("devId:$originalHost", null)?.trim()?.ifBlank { null }
        if (remapped == null && alias == null && devId == null) return null
        return CachedKasaHostMeta(remapped, alias, devId)
    }

    private fun saveCachedHostMeta(
        context: Context?,
        originalHost: String,
        resolvedIp: String,
        device: KasaDiscoveredDevice?
    ) {
        val appCtx = context?.applicationContext ?: return
        if (!TapoLanController.isPrivateIpv4(resolvedIp)) return
        val prefs = appCtx.getSharedPreferences(IP_CACHE_PREFS, Context.MODE_PRIVATE)
        prefs.edit().apply {
            putString("ip:$originalHost", resolvedIp)
            device?.alias?.takeIf { it.isNotBlank() }?.let { putString("alias:$originalHost", it) }
            device?.deviceId?.takeIf { it.isNotBlank() }?.let { putString("devId:$originalHost", it) }
        }.apply()
    }

    /**
     * Pure matcher that locates a Kasa device after a router DHCP IP change without risking
     * toggling an unrelated bulb when multiple Kasa devices exist on the LAN.
     */
    internal fun findBestMatchingDevice(
        discovered: List<KasaDiscoveredDevice>,
        expectedAliasHint: String?,
        knownAlias: String? = null,
        knownDeviceId: String? = null
    ): KasaDiscoveredDevice? {
        if (discovered.isEmpty()) return null
        val validPrivate = discovered.filter { TapoLanController.isPrivateIpv4(it.ip) }
        if (validPrivate.isEmpty()) return null

        // 1. Exact hardware deviceId match (strongest identity)
        if (!knownDeviceId.isNullOrBlank()) {
            validPrivate.firstOrNull { it.deviceId.equals(knownDeviceId.trim(), ignoreCase = true) }?.let { return it }
        }

        // 2. Exact normalized alias match (strips trailing "on" / "off" / "toggle")
        val candidateNames = listOfNotNull(knownAlias, expectedAliasHint)
            .map { normalizeAliasForMatch(it) }
            .filter { it.isNotBlank() }
        for (targetName in candidateNames) {
            validPrivate.firstOrNull { normalizeAliasForMatch(it.alias) == targetName }?.let { return it }
        }

        // 3. Unique substring match when action label includes extra words (e.g. "Kasa Bedroom Light")
        for (targetName in candidateNames) {
            val partial = validPrivate.filter { dev ->
                val normAlias = normalizeAliasForMatch(dev.alias)
                normAlias.isNotBlank() && (normAlias.contains(targetName) || targetName.contains(normAlias))
            }
            if (partial.size == 1) return partial.first()
        }

        // 4. Single-device LAN fallback (when user only has 1 Kasa device on Wi-Fi and no conflicting deviceId)
        if (validPrivate.size == 1 && knownDeviceId.isNullOrBlank()) {
            return validPrivate.first()
        }
        return null
    }

    private fun normalizeAliasForMatch(raw: String): String {
        return raw.trim()
            .lowercase()
            .replace(Regex("\\s*\\((toggle|on|off|kasa|tapo)\\)$"), "")
            .replace(Regex("\\s+(toggle|on|off)$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Sends a single Kasa JSON command over TCP port 9999 with automatic wake-up retry for
     * sleeping Wi-Fi bulbs (such as KL125/KL110 in DTIM power-save mode), falling back to a
     * dual-packet UDP query if TCP fails.
     */
    private fun sendCommand(
        host: String,
        port: Int,
        jsonCommand: String,
        onProgress: ((String) -> Unit)? = null
    ): String {
        val encrypted = encryptPayload(jsonCommand)
        val firstTcpErr = try {
            return sendTcpCommand(host, port, encrypted, connectTimeoutMs = 1500, readTimeoutMs = 2000)
        } catch (err: Exception) {
            err
        }

        // Sleeping Kasa bulbs frequently drop the first TCP SYN while waking from Wi-Fi power-save.
        // Send a lightweight UDP wake-up nudge and retry TCP immediately before giving up on TCP.
        if (firstTcpErr is SocketTimeoutException) {
            onProgress?.invoke("Waking Kasa bulb & retrying…")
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

            val deviceId = sysinfo.optString("deviceId").trim()
            KasaDiscoveredDevice(
                ip = ip,
                alias = alias,
                model = model,
                isBulb = isBulb,
                isOn = isOn,
                deviceId = deviceId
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
