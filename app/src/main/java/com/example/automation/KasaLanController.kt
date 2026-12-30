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
    suspend fun discoverDevices(timeoutMs: Long = 2600L): List<KasaDiscoveredDevice> =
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
                    soTimeout = 300
                }
                // Send 3 staggered passes across the full timeout window so sleeping Wi-Fi bulbs
                // on DTIM power-save beacons wake up and reply reliably.
                val passes = 3
                val passWindowMs = (timeoutMs / passes).coerceAtLeast(400L)
                repeat(passes) {
                    broadcastTargets.forEach { targetAddr ->
                        try {
                            val pkt = DatagramPacket(queryBytes, queryBytes.size, targetAddr, KASA_PORT)
                            socket.send(pkt)
                        } catch (_: Exception) {
                        }
                    }
                    val deadline = System.currentTimeMillis() + passWindowMs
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
                            // Keep waiting until the pass deadline so slower DTIM bulbs aren't missed.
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
     * (via local UDP discovery + unified on-device IP remap cache) or when newer Kasa firmware moves
     * from port 9999 to TP-Link KLAP (port 80 / UDP 20002).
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
        val sharedCachedEntry = LanDeviceIpCache.load(context, "kasa", originalHost)

        // 1. Try cached remapped IP first (checking both Kasa cache and shared Saved Devices cache)
        val cachedRemapIp = (cachedEntry?.remappedIp ?: sharedCachedEntry?.remappedIp)?.takeIf {
            it != originalHost && TapoLanController.isPrivateIpv4(it)
        }
        var sawConnRefusedOnCached = false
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
            sawConnRefusedOnCached = remappedAttempt.exceptionOrNull()?.message
                ?.contains("ECONNREFUSED", ignoreCase = true) == true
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

        // 3. Auto-recovery: multi-pass UDP 9999 scan for DHCP IP changes so physical NFC stickers keep working
        val sawConnRefusedOnOriginal = primaryError.message?.contains("ECONNREFUSED", ignoreCase = true) == true
        val isConnRefused = sawConnRefusedOnOriginal || sawConnRefusedOnCached
        onProgress?.invoke("Kasa IP changed — scanning Wi-Fi…")
        val discovered = runCatching { discoverDevices(timeoutMs = 2400L) }.getOrDefault(emptyList())
        val matched = findBestMatchingDevice(
            discovered = discovered,
            expectedAliasHint = expectedAliasHint,
            knownAlias = cachedEntry?.alias ?: sharedCachedEntry?.label,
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

        // 4. TP-Link KLAP (UDP 20002 / port 80) fallback: newer Kasa bulbs (e.g. KL125/KL130 firmware
        // updates) close port 9999 and only respond to KLAP. Always scan UDP 20002 when port 9999 fails.
        val querySuffix = parsed.rawQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
        val klapDevices = runCatching { TapoLanController.discoverDevices(timeoutMs = 1500L) }.getOrDefault(emptyList())
        val klapTargetIp = selectKlapFallbackIp(
            originalHost = originalHost,
            cachedRemapIp = cachedRemapIp,
            expectedAliasHint = expectedAliasHint ?: cachedEntry?.alias ?: sharedCachedEntry?.label,
            knownModel = sharedCachedEntry?.model,
            klapDevices = klapDevices,
            sawConnRefusedOnOriginal = sawConnRefusedOnOriginal,
            sawConnRefusedOnCached = sawConnRefusedOnCached
        )

        if (klapTargetIp != null) {
            if (tapoCredentials != null) {
                onProgress?.invoke("Trying TP-Link KLAP protocol…")
                DebugLogStore.i(
                    LogCategory.EXECUTOR,
                    "Trying TP-Link KLAP fallback on $klapTargetIp after port 9999 failure"
                )
                val klapRes = TapoLanController.executeTapoUri(
                    rawUri = "tapo://$klapTargetIp/$actionSegment$querySuffix",
                    credentials = tapoCredentials,
                    expectedLabelHint = expectedAliasHint,
                    context = context,
                    onProgress = onProgress
                )
                if (klapRes.succeeded) {
                    val matchedKlap = klapDevices.firstOrNull { it.ip == klapTargetIp }
                    saveCachedHostMeta(
                        context = context,
                        originalHost = originalHost,
                        resolvedIp = klapTargetIp,
                        device = KasaDiscoveredDevice(
                            ip = klapTargetIp,
                            alias = expectedAliasHint?.ifBlank { null } ?: matchedKlap?.model ?: "Kasa KLAP",
                            model = matchedKlap?.model ?: "KLAP",
                            isBulb = true,
                            isOn = null
                        )
                    )
                    return@withContext KasaCommandResult(true, "${klapRes.message} (KLAP fallback)")
                }
            } else if (klapDevices.any { it.ip == klapTargetIp }) {
                val matchedKlap = klapDevices.first { it.ip == klapTargetIp }
                DebugLogStore.w(
                    LogCategory.EXECUTOR,
                    "Detected KLAP firmware (${matchedKlap.model}) on $klapTargetIp (port 9999 closed)"
                )
                return@withContext KasaCommandResult(
                    false,
                    "Found newer TP-Link KLAP device (${matchedKlap.model} @ $klapTargetIp) — port 9999 is closed on newer firmware. Open Device Presets → TP-Link Tapo/Kasa KLAP to sign in once and select it."
                )
            }
        }

        DebugLogStore.e(LogCategory.EXECUTOR, "Kasa LAN command failed for $originalHost", throwable = primaryError)
        val hint = when {
            klapDevices.isNotEmpty() -> {
                val klapModels = klapDevices.take(3).joinToString { it.model }
                "Kasa bulb at $originalHost wasn't found on port 9999, but newer TP-Link KLAP devices ($klapModels) replied on Wi-Fi — open Device Presets → TP-Link Tapo/Kasa KLAP and Scan Wi-Fi."
            }
            discovered.isNotEmpty() -> {
                val names = discovered.take(3).joinToString { it.alias }
                "Kasa bulb at $originalHost didn't match ($names found on Wi-Fi) — verify the bulb is powered on at the wall switch, then open Device Presets → Scan Wi-Fi to re-select it."
            }
            primaryError is SocketTimeoutException ->
                "Timed out reaching Kasa bulb at $originalHost — verify your phone is on the same Wi-Fi and the bulb has power."
            isConnRefused ->
                "Connection refused on port 9999 (0 matching Kasa bulbs replied on Wi-Fi) — the bulb's IP may have changed, it may be powered off at the switch, or it may use newer KLAP firmware."
            else -> "Kasa LAN error ($originalHost): ${primaryError.localizedMessage ?: primaryError::class.java.simpleName}"
        }
        KasaCommandResult(false, hint)
    }

    /**
     * Pure-Kotlin selector that picks the safest private IPv4 target for TP-Link KLAP fallback
     * when legacy Kasa port 9999 fails. Rejects all non-private IPs.
     */
    internal fun selectKlapFallbackIp(
        originalHost: String,
        cachedRemapIp: String?,
        expectedAliasHint: String?,
        knownModel: String?,
        klapDevices: List<TapoDiscoveredDevice>,
        sawConnRefusedOnOriginal: Boolean = false,
        sawConnRefusedOnCached: Boolean = false
    ): String? {
        val privateKlap = klapDevices.filter { TapoLanController.isPrivateIpv4(it.ip) }
        if (TapoLanController.isPrivateIpv4(originalHost) && privateKlap.any { it.ip == originalHost }) {
            return originalHost
        }
        if (!cachedRemapIp.isNullOrBlank() &&
            TapoLanController.isPrivateIpv4(cachedRemapIp) &&
            privateKlap.any { it.ip == cachedRemapIp }
        ) {
            return cachedRemapIp
        }
        val matched = TapoLanController.findBestMatchingTapoDevice(
            discovered = privateKlap,
            expectedModelOrLabelHint = expectedAliasHint,
            knownModel = knownModel
        )
        if (matched != null && TapoLanController.isPrivateIpv4(matched.ip)) {
            return matched.ip
        }
        if (privateKlap.isEmpty()) {
            if (sawConnRefusedOnOriginal && TapoLanController.isPrivateIpv4(originalHost)) {
                return originalHost
            }
            if (sawConnRefusedOnCached && !cachedRemapIp.isNullOrBlank() && TapoLanController.isPrivateIpv4(cachedRemapIp)) {
                return cachedRemapIp
            }
        }
        return null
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
        LanDeviceIpCache.save(
            context = appCtx,
            deviceKind = "kasa",
            originalHost = originalHost,
            resolvedIp = resolvedIp,
            label = device?.alias,
            model = device?.model
        )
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
