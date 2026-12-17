package com.example.automation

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
                    soTimeout = 350
                }
                val targets = collectBroadcastAddresses()
                repeat(2) {
                    for (addr in targets) {
                        try {
                            socket.send(DatagramPacket(probe, probe.size, addr, DISCOVERY_PORT))
                        } catch (_: Exception) {
                        }
                    }
                    val deadline = System.currentTimeMillis() + (timeoutMs / 2)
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
                            break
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
     * Executes a `tapo://<local-ip>/<toggle|on|off>` URI directly over local Wi-Fi using KLAP.
     */
    suspend fun executeTapoUri(
        rawUri: String,
        credentials: TapoCredentials?
    ): TapoCommandResult = withContext(Dispatchers.IO) {
        if (credentials == null || credentials.email.isBlank() || credentials.password.isBlank()) {
            return@withContext TapoCommandResult(
                succeeded = false,
                message = "Tapo credentials not saved on this phone yet. Open Device Presets → TP-Link Tapo and sign in once (saved encrypted on-device, never on the tag)."
            )
        }

        val cleaned = rawUri.trim().removePrefix("tapo://").removePrefix("TAPO://")
        val hostPart = cleaned.substringBefore("/").substringBefore(":").trim()
        val actionPart = cleaned.substringAfter("/", "toggle").substringBefore("?").lowercase()

        if (!isPrivateIpv4(hostPart)) {
            return@withContext TapoCommandResult(
                succeeded = false,
                message = "Tapo target must be a local Wi-Fi IPv4 address (e.g. tapo://192.168.1.45/toggle)"
            )
        }

        val session = establishKlapSession(hostPart, credentials)
            ?: return@withContext TapoCommandResult(
                succeeded = false,
                message = "Tapo login failed at $hostPart — verify your TP-Link email & password, ensure you're on home Wi-Fi, and in the Tapo app enable Me → Third-Party Services → Third-Party Compatibility."
            )

        try {
            val infoResp = sendKlapRequest(session, """{"method":"get_device_info"}""")
            val infoJson = JSONObject(infoResp)
            val infoErr = infoJson.optInt("error_code", -1)
            if (infoErr != 0) {
                return@withContext TapoCommandResult(
                    succeeded = false,
                    message = "Tapo device at $hostPart returned error_code=$infoErr on get_device_info"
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

            val setCmd = """{"method":"set_device_info","params":{"device_on":$targetOn}}"""
            val setResp = sendKlapRequest(session, setCmd)
            val setJson = JSONObject(setResp)
            val setErr = setJson.optInt("error_code", -1)
            if (setErr == 0) {
                TapoCommandResult(
                    succeeded = true,
                    message = "Turned ${if (targetOn) "ON" else "OFF"} '$alias' ($model @ $hostPart)"
                )
            } else {
                TapoCommandResult(
                    succeeded = false,
                    message = "Tapo set_device_info failed on $hostPart (error_code=$setErr)"
                )
            }
        } catch (e: Exception) {
            TapoCommandResult(
                succeeded = false,
                message = "Tapo local control error ($hostPart): ${e.localizedMessage ?: e::class.java.simpleName}"
            )
        }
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

    private fun establishKlapSession(ip: String, credentials: TapoCredentials): KlapSession? {
        val localSeed = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val h1 = httpPostBinary("http://$ip/app/handshake1", localSeed, cookie = null)
        if (h1 == null || h1.statusCode != 200 || h1.body.size < 48 || h1.sessionCookie.isNullOrBlank()) {
            DebugLogStore.w(
                LogCategory.EXECUTOR,
                "Tapo handshake1 failed at $ip (HTTP ${h1?.statusCode ?: "no response"})"
            )
            return null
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
            return null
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
            return null
        }

        return KlapSession(
            ip = ip,
            cookie = h1.sessionCookie,
            cipher = KlapCipher(localSeed, remoteSeed, matchedAuthHash)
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
