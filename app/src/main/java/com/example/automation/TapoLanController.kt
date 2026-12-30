package com.example.automation

import android.content.Context
import android.util.Base64
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class TapoDiscoveredDevice(
    val ip: String,
    val model: String,
    val deviceType: String,
    val encryptType: String,
    val loginVersion: Int
)

data class TapoCommandResult(
    val succeeded: Boolean,
    val message: String
)

/**
 * Pure-Kotlin local LAN controller for TP-Link Tapo smart bulbs & plugs (including Tapo L535,
 * L530, L510, P100, P105, P110, etc.) using the TP-Link KLAP v2 (and KLAP v1 fallback) HTTP
 * protocol on port 80 and UDP port 20002 local discovery.
 *
 * Security notes:
 * - Only accepts private LAN IPv4 addresses (10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16).
 * - Credentials are supplied at runtime from TapoCredentialStore (never stored on NFC tags
 *   and never written to DebugLogStore).
 */
object TapoLanController {

    private const val DISCOVERY_PORT = 20002
    private const val CONNECT_TIMEOUT_MS = 4500
    private const val READ_TIMEOUT_MS = 5000

    /**
     * Builds the 16-byte TP-Link Discovery Protocol v2 probe for UDP port 20002.
     * Bytes 0..11 = 02 00 00 01 00 00 00 00 00 00 00 00
     * Bytes 12..15 = CRC32(bytes 0..11 + 5A 6B 7C 8D)
     */
    fun buildDiscoveryPacket(): ByteArray {
        val header = byteArrayOf(
            0x02, 0x00, 0x00, 0x01,
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
            0x5A, 0x6B, 0x7C, 0x8D.toByte()
        )
        val crc = CRC32().apply { update(header) }.value.toInt()
        val checksumBytes = intToBigEndian(crc)
        System.arraycopy(checksumBytes, 0, header, 12, 4)
        return header
    }

    /**
     * Parses a UDP port 20002 discovery response packet (16-byte binary header + JSON body).
     */
    fun parseDiscoveryResponse(packetBytes: ByteArray, length: Int, fallbackIp: String): TapoDiscoveredDevice? {
        if (length <= 16) return null
        return try {
            val jsonText = String(packetBytes, 16, length - 16, Charsets.UTF_8).trim()
            val startIdx = jsonText.indexOf('{')
            if (startIdx < 0) return null
            val root = JSONObject(jsonText.substring(startIdx))
            val result = root.optJSONObject("result") ?: return null
            val ip = result.optString("ip").ifBlank { fallbackIp }
            val model = result.optString("device_model").ifBlank {
                result.optString("model").ifBlank { "Tapo Device" }
            }
            val deviceType = result.optString("device_type").ifBlank { "SMART.TAPOBULB" }
            val schm = result.optJSONObject("mgt_encrypt_schm")
            val encryptType = schm?.optString("encrypt_type").orEmpty().ifBlank { "KLAP" }
            val loginVersion = schm?.optInt("lv", 2) ?: 2
            TapoDiscoveredDevice(
                ip = ip,
                model = model,
                deviceType = deviceType,
                encryptType = encryptType,
                loginVersion = loginVersion
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Broadcasts a UDP port 20002 discovery probe on local Wi-Fi interfaces to find Tapo bulbs/plugs.
     */
    suspend fun discoverDevices(timeoutMs: Long = 2200L): List<TapoDiscoveredDevice> =
        withContext(Dispatchers.IO) {
            val found = linkedMapOf<String, TapoDiscoveredDevice>()
            val probe = buildDiscoveryPacket()
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket().apply {
                    broadcast = true
                    soTimeout = 300
                }
                val targets = collectBroadcastAddresses()
                val passes = 3
                val passWindowMs = (timeoutMs / passes).coerceAtLeast(350L)
                repeat(passes) {
                    for (addr in targets) {
                        try {
                            socket.send(DatagramPacket(probe, probe.size, addr, DISCOVERY_PORT))
                        } catch (_: Exception) {
                        }
                    }
                    val deadline = System.currentTimeMillis() + passWindowMs
                    val buffer = ByteArray(4096)
                    while (System.currentTimeMillis() < deadline) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        try {
                            socket.receive(packet)
                            val senderIp = packet.address.hostAddress ?: continue
                            val device = parseDiscoveryResponse(packet.data, packet.length, senderIp)
                            if (device != null) {
                                found[device.ip] = device
                            }
                        } catch (_: SocketTimeoutException) {
                            // Wait through the full pass window so sleeping bulbs can reply.
                        }
                    }
                }
            } catch (e: Exception) {
                DebugLogStore.w(
                    LogCategory.EXECUTOR,
                    "Tapo LAN discovery error: ${e.localizedMessage ?: e::class.java.simpleName}"
                )
            } finally {
                try {
                    socket?.close()
                } catch (_: Exception) {
                }
            }
            val list = found.values.sortedBy { it.model.lowercase() }
            DebugLogStore.i(LogCategory.EXECUTOR, "Tapo LAN scan found ${list.size} device(s)")
            list
        }

    /**
     * Executes a `tapo://<local-ip>/<toggle|on|off>[?bri=1..100&ct=2500..6500]` URI directly over
     * local Wi-Fi using KLAP. Automatically retries once on sleeping bulbs and recovers from router
     * DHCP IP changes using UDP 20002 discovery + [LanDeviceIpCache].
     */
    suspend fun executeTapoUri(
        rawUri: String,
        credentials: TapoCredentials?,
        expectedLabelHint: String? = null,
        context: Context? = null,
        onProgress: ((String) -> Unit)? = null
    ): TapoCommandResult = withContext(Dispatchers.IO) {
        if (credentials == null || credentials.email.isBlank() || credentials.password.isBlank()) {
            return@withContext TapoCommandResult(
                succeeded = false,
                message = "Tapo credentials not saved on this phone yet. Open Device Presets → TP-Link Tapo and sign in once (saved encrypted on-device, never on the tag)."
            )
        }

        val parsed = try {
            URI(rawUri.trim())
        } catch (e: Exception) {
            return@withContext TapoCommandResult(false, "Invalid tapo:// URI: ${e.message}")
        }
        if (!parsed.rawUserInfo.isNullOrEmpty()) {
            DebugLogStore.security("Blocked Tapo URI containing embedded credentials")
            return@withContext TapoCommandResult(false, "Embedded credentials in tapo:// URI are not allowed.")
        }

        val originalHost = parsed.host?.trim().orEmpty()
        if (!isPrivateIpv4(originalHost)) {
            return@withContext TapoCommandResult(
                succeeded = false,
                message = "Tapo target must be a local Wi-Fi IPv4 address (e.g. tapo://192.168.1.45/toggle)"
            )
        }

        val actionPart = parsed.path?.trim('/')?.lowercase().orEmpty().ifBlank { "toggle" }
        val (brightnessPct, colorTempKelvin) = LanDeviceIpCache.parseLightTuningParams(parsed.rawQuery)
        val cached = LanDeviceIpCache.load(context, "tapo", originalHost)

        // 1. Try cached remapped IP first if router previously reassigned DHCP
        val cachedRemapIp = cached?.remappedIp?.takeIf { it != originalHost && isPrivateIpv4(it) }
        if (cachedRemapIp != null) {
            val cachedAttempt = executeTapoOnHost(
                host = cachedRemapIp,
                credentials = credentials,
                actionPart = actionPart,
                brightnessPct = brightnessPct,
                colorTempKelvin = colorTempKelvin,
                retryOnSleep = true,
                onProgress = onProgress
            )
            if (cachedAttempt.result.succeeded) {
                LanDeviceIpCache.save(context, "tapo", originalHost, cachedRemapIp, cachedAttempt.alias, cachedAttempt.model)
                return@withContext cachedAttempt.result
            }
        }

        // 2. Try the original IP written on the tag (with sleeping-bulb wake-up retry)
        val primaryAttempt = executeTapoOnHost(
            host = originalHost,
            credentials = credentials,
            actionPart = actionPart,
            brightnessPct = brightnessPct,
            colorTempKelvin = colorTempKelvin,
            retryOnSleep = true,
            onProgress = onProgress
        )
        if (primaryAttempt.result.succeeded) {
            LanDeviceIpCache.save(context, "tapo", originalHost, originalHost, primaryAttempt.alias, primaryAttempt.model)
            return@withContext primaryAttempt.result
        }

        // 3. Auto-recover DHCP IP via UDP 20002 scan when the host was unreachable (skip if auth mismatch)
        if (!primaryAttempt.authMismatch) {
            onProgress?.invoke("Tapo IP changed — scanning Wi-Fi…")
            val discovered = runCatching { discoverDevices(timeoutMs = 1500L) }.getOrDefault(emptyList())
            val matched = findBestMatchingTapoDevice(
                discovered = discovered,
                expectedModelOrLabelHint = expectedLabelHint,
                knownModel = cached?.model,
                excludeIp = originalHost
            )
            if (matched != null && isPrivateIpv4(matched.ip)) {
                DebugLogStore.i(LogCategory.EXECUTOR, "Auto-recovered Tapo DHCP IP -> ${matched.ip} (${matched.model})")
                val recovered = executeTapoOnHost(
                    host = matched.ip,
                    credentials = credentials,
                    actionPart = actionPart,
                    brightnessPct = brightnessPct,
                    colorTempKelvin = colorTempKelvin,
                    retryOnSleep = false,
                    onProgress = onProgress
                )
                if (recovered.result.succeeded) {
                    LanDeviceIpCache.save(context, "tapo", originalHost, matched.ip, recovered.alias, recovered.model ?: matched.model)
                    return@withContext TapoCommandResult(
                        succeeded = true,
                        message = "${recovered.result.message} (auto-updated IP)"
                    )
                }
            }
        }

        primaryAttempt.result
    }

    private data class TapoHostExecution(
        val result: TapoCommandResult,
        val alias: String? = null,
        val model: String? = null,
        val authMismatch: Boolean = false
    )

    private fun executeTapoOnHost(
        host: String,
        credentials: TapoCredentials,
        actionPart: String,
        brightnessPct: Int?,
        colorTempKelvin: Int?,
        retryOnSleep: Boolean,
        onProgress: ((String) -> Unit)?
    ): TapoHostExecution {
        var sessionResult = establishKlapSessionDetailed(host, credentials)
        if (sessionResult.session == null && !sessionResult.authMismatch && retryOnSleep) {
            onProgress?.invoke("Waking Tapo bulb & retrying…")
            DebugLogStore.d(LogCategory.EXECUTOR, "Tapo handshake1 initial failure at $host — retrying once")
            sessionResult = establishKlapSessionDetailed(host, credentials)
        }
        val session = sessionResult.session
            ?: return TapoHostExecution(
                result = TapoCommandResult(
                    succeeded = false,
                    message = "Tapo login failed at $host — verify your TP-Link email & password, ensure you're on home Wi-Fi, and in the Tapo app enable Me → Third-Party Services → Third-Party Compatibility."
                ),
                authMismatch = sessionResult.authMismatch
            )

        return try {
            val infoResp = sendKlapRequest(session, """{"method":"get_device_info"}""")
            val infoJson = JSONObject(infoResp)
            val infoErr = infoJson.optInt("error_code", -1)
            if (infoErr != 0) {
                return TapoHostExecution(
                    result = TapoCommandResult(
                        succeeded = false,
                        message = "Tapo device at $host returned error_code=$infoErr on get_device_info"
                    )
                )
            }
            val resultObj = infoJson.optJSONObject("result")
            val currentlyOn = resultObj?.optBoolean("device_on", false) ?: false
            val model = resultObj?.optString("model").orEmpty().ifBlank { "Tapo Light" }
            val nicknameRaw = resultObj?.optString("nickname").orEmpty()
            val alias = decodeBase64Nickname(nicknameRaw).ifBlank { model }

            val targetOn = when (actionPart) {
                "on", "1", "true" -> true
                "off", "0", "false" -> false
                else -> !currentlyOn
            }

            val hasTuning = targetOn && (brightnessPct != null || colorTempKelvin != null)
            val setCmd = buildTapoSetDeviceInfoJson(
                targetOn = targetOn,
                brightnessPct = if (hasTuning) brightnessPct else null,
                colorTempKelvin = if (hasTuning) colorTempKelvin else null
            )
            var setResp = sendKlapRequest(session, setCmd)
            var setErr = JSONObject(setResp).optInt("error_code", -1)
            if (setErr != 0 && hasTuning) {
                // Non-dimmable Tapo plug or non-CT bulb: retry with plain device_on.
                setResp = sendKlapRequest(session, buildTapoSetDeviceInfoJson(targetOn = targetOn, brightnessPct = null, colorTempKelvin = null))
                setErr = JSONObject(setResp).optInt("error_code", -1)
            }
            if (setErr == 0) {
                val tuningParts = buildList {
                    if (hasTuning && brightnessPct != null) add("$brightnessPct%")
                    if (hasTuning && colorTempKelvin != null) add("${colorTempKelvin}K")
                }
                val tuningSuffix = if (tuningParts.isNotEmpty()) " [${tuningParts.joinToString(", ")}]" else ""
                TapoHostExecution(
                    result = TapoCommandResult(
                        succeeded = true,
                        message = "Turned ${if (targetOn) "ON" else "OFF"} '$alias'$tuningSuffix ($model @ $host)"
                    ),
                    alias = alias,
                    model = model
                )
            } else {
                TapoHostExecution(
                    result = TapoCommandResult(
                        succeeded = false,
                        message = "Tapo set_device_info failed on $host (error_code=$setErr)"
                    ),
                    alias = alias,
                    model = model
                )
            }
        } catch (e: Exception) {
            TapoHostExecution(
                result = TapoCommandResult(
                    succeeded = false,
                    message = "Tapo local control error ($host): ${e.localizedMessage ?: e::class.java.simpleName}"
                )
            )
        }
    }

    internal fun buildTapoSetDeviceInfoJson(
        targetOn: Boolean,
        brightnessPct: Int? = null,
        colorTempKelvin: Int? = null
    ): String {
        val fields = mutableListOf("\"device_on\":$targetOn")
        if (targetOn) {
            brightnessPct?.let { fields.add("\"brightness\":${it.coerceIn(1, 100)}") }
            colorTempKelvin?.let { fields.add("\"color_temp\":${it.coerceIn(2500, 6500)}") }
        }
        return """{"method":"set_device_info","params":{${fields.joinToString(",")}}}"""
    }

    /**
     * Pure matcher to locate a Tapo device after a router DHCP IP reassignment while rejecting
     * non-private IPs and avoiding accidental collisions across multiple Tapo devices.
     */
    internal fun findBestMatchingTapoDevice(
        discovered: List<TapoDiscoveredDevice>,
        expectedModelOrLabelHint: String?,
        knownModel: String? = null,
        excludeIp: String? = null
    ): TapoDiscoveredDevice? {
        val validPrivate = discovered.filter {
            isPrivateIpv4(it.ip) && (excludeIp == null || it.ip != excludeIp)
        }
        if (validPrivate.isEmpty()) return null

        if (!knownModel.isNullOrBlank()) {
            val exactModel = validPrivate.filter { it.model.equals(knownModel.trim(), ignoreCase = true) }
            if (exactModel.size == 1) return exactModel.first()
        }

        val hint = expectedModelOrLabelHint?.let { LanDeviceIpCache.normalizeDeviceLabel(it) }.orEmpty()
        if (hint.isNotBlank()) {
            val modelMatches = validPrivate.filter { dev ->
                val normModel = dev.model.trim().lowercase()
                normModel.isNotBlank() && (hint.contains(normModel) || normModel.contains(hint))
            }
            if (modelMatches.size == 1) return modelMatches.first()
        }

        if (validPrivate.size == 1) return validPrivate.first()
        return null
    }

    // --- Pure KLAP v2 / v1 Cryptographic Helpers (unit-tested) ---

    internal data class KlapSession(
        val ip: String,
        val cookie: String,
        val cipher: KlapCipher
    )

    internal class KlapCipher(
        localSeed: ByteArray,
        remoteSeed: ByteArray,
        authHash: ByteArray
    ) {
        val key: ByteArray = sha256(concat("lsk".toByteArray(Charsets.UTF_8), localSeed, remoteSeed, authHash))
            .copyOfRange(0, 16)
        val ivPrefix: ByteArray
        val sigKey: ByteArray = sha256(concat("ldk".toByteArray(Charsets.UTF_8), localSeed, remoteSeed, authHash))
            .copyOfRange(0, 28)
        var seq: Int

        init {
            val ivHash = sha256(concat("iv".toByteArray(Charsets.UTF_8), localSeed, remoteSeed, authHash))
            ivPrefix = ivHash.copyOfRange(0, 12)
            seq = ByteBuffer.wrap(ivHash, 12, 4).order(ByteOrder.BIG_ENDIAN).int
        }

        fun nextSeq(): Int {
            seq += 1
            return seq
        }

        fun ivForSeq(sequence: Int): ByteArray = concat(ivPrefix, intToBigEndian(sequence))

        fun encrypt(plainText: String, sequence: Int): ByteArray {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ivForSeq(sequence)))
            val ciphertext = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val signature = sha256(concat(sigKey, intToBigEndian(sequence), ciphertext))
            return concat(signature, ciphertext)
        }

        fun decrypt(payload: ByteArray, sequence: Int): String {
            require(payload.size > 32) { "KLAP response too short (${payload.size}B)" }
            val receivedSig = payload.copyOfRange(0, 32)
            val ciphertext = payload.copyOfRange(32, payload.size)
            val expectedSig = sha256(concat(sigKey, intToBigEndian(sequence), ciphertext))
            if (!MessageDigest.isEqual(receivedSig, expectedSig)) {
                throw SecurityException("KLAP response signature verification failed")
            }
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ivForSeq(sequence)))
            return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }
    }

    internal fun computeKlapV2AuthHash(email: String, password: String): ByteArray {
        val uHash = sha1(email.toByteArray(Charsets.UTF_8))
        val pHash = sha1(password.toByteArray(Charsets.UTF_8))
        return sha256(concat(uHash, pHash))
    }

    internal fun computeKlapV1AuthHash(email: String, password: String): ByteArray {
        val uHash = md5(email.toByteArray(Charsets.UTF_8))
        val pHash = md5(password.toByteArray(Charsets.UTF_8))
        return md5(concat(uHash, pHash))
    }

    internal fun isPrivateIpv4(host: String): Boolean {
        val parts = host.split(".")
        if (parts.size != 4) return false
        val nums = parts.map { it.toIntOrNull() ?: return false }
        if (nums.any { it !in 0..255 }) return false
        return when {
            nums[0] == 10 -> true
            nums[0] == 172 && nums[1] in 16..31 -> true
            nums[0] == 192 && nums[1] == 168 -> true
            else -> false
        }
    }

    private data class KlapHandshakeOutcome(
        val session: KlapSession? = null,
        val authMismatch: Boolean = false
    )

    private fun establishKlapSessionDetailed(ip: String, credentials: TapoCredentials): KlapHandshakeOutcome {
        val localSeed = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val h1 = httpPostBinary("http://$ip/app/handshake1", localSeed, cookie = null)
        if (h1 == null || h1.statusCode != 200 || h1.body.size < 48 || h1.sessionCookie.isNullOrBlank()) {
            DebugLogStore.w(
                LogCategory.EXECUTOR,
                "Tapo handshake1 failed at $ip (HTTP ${h1?.statusCode ?: "no response"})"
            )
            return KlapHandshakeOutcome(session = null, authMismatch = false)
        }

        val remoteSeed = h1.body.copyOfRange(0, 16)
        val serverHash = h1.body.copyOfRange(16, 48)

        val candidateEmails = listOf(credentials.email.trim(), credentials.email.trim().lowercase()).distinct()

        var matchedAuthHash: ByteArray? = null
        var isV2 = true

        // 1. Check KLAP v2 (used by Tapo L535 fw 1.4.5 and all modern Tapo/Kasa firmware)
        for (emailCandidate in candidateEmails) {
            val authV2 = computeKlapV2AuthHash(emailCandidate, credentials.password)
            val expectedServerHash = sha256(concat(localSeed, remoteSeed, authV2))
            if (expectedServerHash.contentEquals(serverHash)) {
                matchedAuthHash = authV2
                isV2 = true
                break
            }
        }

        // 2. Fallback to KLAP v1 for older firmware devices
        if (matchedAuthHash == null) {
            for (emailCandidate in candidateEmails) {
                val authV1 = computeKlapV1AuthHash(emailCandidate, credentials.password)
                val expectedServerHash = sha256(concat(localSeed, authV1))
                if (expectedServerHash.contentEquals(serverHash)) {
                    matchedAuthHash = authV1
                    isV2 = false
                    break
                }
            }
        }

        if (matchedAuthHash == null) {
            DebugLogStore.w(LogCategory.EXECUTOR, "Tapo handshake1 challenge mismatch at $ip")
            return KlapHandshakeOutcome(session = null, authMismatch = true)
        }

        val clientHash = if (isV2) {
            sha256(concat(remoteSeed, localSeed, matchedAuthHash))
        } else {
            sha256(concat(remoteSeed, matchedAuthHash))
        }

        val h2 = httpPostBinary("http://$ip/app/handshake2", clientHash, cookie = h1.sessionCookie)
        if (h2 == null || h2.statusCode != 200) {
            DebugLogStore.w(
                LogCategory.EXECUTOR,
                "Tapo handshake2 failed at $ip (HTTP ${h2?.statusCode ?: "no response"})"
            )
            return KlapHandshakeOutcome(session = null, authMismatch = false)
        }

        return KlapHandshakeOutcome(
            session = KlapSession(
                ip = ip,
                cookie = h1.sessionCookie,
                cipher = KlapCipher(localSeed, remoteSeed, matchedAuthHash)
            ),
            authMismatch = false
        )
    }

    private fun sendKlapRequest(session: KlapSession, jsonCommand: String): String {
        val seq = session.cipher.nextSeq()
        val encryptedBody = session.cipher.encrypt(jsonCommand, seq)
        val resp = httpPostBinary(
            urlStr = "http://${session.ip}/app/request?seq=$seq",
            body = encryptedBody,
            cookie = session.cookie
        ) ?: throw IllegalStateException("No HTTP response from Tapo device")
        if (resp.statusCode != 200) {
            throw IllegalStateException("Tapo HTTP ${resp.statusCode} on /app/request")
        }
        return session.cipher.decrypt(resp.body, seq)
    }

    private data class BinaryHttpResponse(
        val statusCode: Int,
        val body: ByteArray,
        val sessionCookie: String?
    )

    private fun httpPostBinary(urlStr: String, body: ByteArray, cookie: String?): BinaryHttpResponse? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                doInput = true
                setRequestProperty("Content-Type", "application/octet-stream")
                if (!cookie.isNullOrBlank()) {
                    setRequestProperty("Cookie", cookie)
                }
                setFixedLengthStreamingMode(body.size)
            }
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val rawCookie = conn.getHeaderField("Set-Cookie")
            val sessionCookie = rawCookie
                ?.substringBefore(";")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseBytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            BinaryHttpResponse(code, responseBytes, sessionCookie)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun decodeBase64Nickname(encoded: String): String {
        if (encoded.isBlank()) return ""
        return try {
            String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8).trim()
        } catch (_: Exception) {
            encoded
        }
    }

    private fun collectBroadcastAddresses(): List<InetAddress> {
        val result = linkedSetOf<InetAddress>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                for (ifaceAddr in nif.interfaceAddresses) {
                    val bcast = ifaceAddr.broadcast
                    if (bcast is Inet4Address) {
                        result.add(bcast)
                    }
                }
            }
        } catch (_: Exception) {
        }
        try {
            result.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Exception) {
        }
        return result.toList()
    }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
    private fun sha1(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(bytes)
    private fun md5(bytes: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(bytes)

    private fun intToBigEndian(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value).array()

    private fun concat(vararg arrays: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (a in arrays) out.write(a)
        return out.toByteArray()
    }
}
