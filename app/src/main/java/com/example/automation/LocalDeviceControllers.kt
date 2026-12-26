package com.example.automation

import android.content.Context
import android.net.Uri
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

data class RokuDeviceItem(
    val ip: String,
    val name: String,
    val model: String
)

/**
 * Direct local-LAN controller for Roku TVs & Streaming Sticks using the official
 * Roku External Control Protocol (ECP) on TCP port 8060 — zero cloud, zero API key.
 *
 * URI format:
 * - roku://<private_ip>/keypress/<Key>   (e.g. Power, PowerOff, VolumeMute, Play, Home, InputHDMI1)
 * - roku://<private_ip>/launch/<AppId>   (e.g. 12 = Netflix, 837 = YouTube, 291097 = Disney+)
 */
object RokuEcpController {

    private val SAFE_KEY_REGEX = Regex("^[A-Za-z0-9_]{1,32}$")
    private val SAFE_APP_ID_REGEX = Regex("^[0-9]{1,12}$")
    private val EMPTY_BODY = ByteArray(0).toRequestBody(null)

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    suspend fun discoverRokuDevices(timeoutMs: Int = 1400): List<RokuDeviceItem> = withContext(Dispatchers.IO) {
        val foundIps = linkedSetOf<String>()
        val searchPayload = (
            "M-SEARCH * HTTP/1.1\r\n" +
                "Host: 239.255.255.250:1900\r\n" +
                "Man: \"ssdp:discover\"\r\n" +
                "ST: roku:ecp\r\n" +
                "MX: 1\r\n\r\n"
            ).toByteArray(Charsets.UTF_8)

        runCatching {
            DatagramSocket().use { socket ->
                socket.soTimeout = 350
                val group = InetAddress.getByName("239.255.255.250")
                socket.send(DatagramPacket(searchPayload, searchPayload.size, group, 1900))
                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(pkt)
                        val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        val locLine = text.lineSequence().firstOrNull {
                            it.startsWith("LOCATION:", ignoreCase = true)
                        }
                        val host = locLine?.substringAfter(":")?.trim()?.let { rawLoc ->
                            runCatching { java.net.URI(rawLoc).host }.getOrNull()
                        } ?: pkt.address?.hostAddress
                        if (!host.isNullOrBlank() && TapoLanController.isPrivateIpv4(host)) {
                            foundIps.add(host)
                        }
                    } catch (_: SocketTimeoutException) {
                        // continue until deadline
                    }
                }
            }
        }

        val devices = foundIps.map { ip ->
            fetchRokuDeviceInfo(ip) ?: RokuDeviceItem(ip = ip, name = "Roku ($ip)", model = "Roku ECP")
        }.sortedBy { it.name.lowercase() }

        DebugLogStore.i(LogCategory.EXECUTOR, "Roku SSDP scan found ${devices.size} device(s)")
        devices
    }

    private fun fetchRokuDeviceInfo(ip: String): RokuDeviceItem? {
        return runCatching {
            val req = Request.Builder()
                .url("http://$ip:8060/query/device-info")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val xml = resp.body?.string().orEmpty()
                val friendly = extractXmlTag(xml, "user-device-name")
                    ?: extractXmlTag(xml, "friendly-device-name")
                    ?: extractXmlTag(xml, "default-device-name")
                    ?: "Roku ($ip)"
                val model = extractXmlTag(xml, "model-name") ?: "Roku TV / Player"
                RokuDeviceItem(ip = ip, name = friendly.trim(), model = model.trim())
            }
        }.getOrNull()
    }

    private fun extractXmlTag(xml: String, tag: String): String? {
        val open = "<$tag>"
        val close = "</$tag>"
        val start = xml.indexOf(open)
        if (start < 0) return null
        val end = xml.indexOf(close, start + open.length)
        if (end < 0) return null
        return xml.substring(start + open.length, end).takeIf { it.isNotBlank() }
    }

    suspend fun executeRokuUri(
        rawUri: String,
        expectedNameHint: String? = null,
        context: Context? = null,
        onProgress: ((String) -> Unit)? = null
    ): PlatformCommandResult = withContext(Dispatchers.IO) {
        val parsed = runCatching { Uri.parse(rawUri.trim()) }.getOrNull()
            ?: return@withContext PlatformCommandResult(false, "Invalid Roku URI.")
        if (!parsed.userInfo.isNullOrEmpty()) {
            DebugLogStore.security("Blocked Roku URI containing embedded credentials")
            return@withContext PlatformCommandResult(false, "Embedded credentials in Roku URI are not allowed.")
        }
        val originalIp = parsed.host?.trim().orEmpty()
        if (!TapoLanController.isPrivateIpv4(originalIp)) {
            DebugLogStore.security("Blocked Roku command to non-private host", "host=$originalIp")
            return@withContext PlatformCommandResult(false, "Roku IP '$originalIp' must be a private local Wi-Fi IPv4 address.")
        }
        val segments = parsed.pathSegments.orEmpty()
        val mode = segments.getOrNull(0)?.lowercase().orEmpty()
        val value = segments.getOrNull(1)?.trim().orEmpty()

        val ecpPath = when (mode) {
            "keypress" -> {
                if (!SAFE_KEY_REGEX.matches(value)) {
                    DebugLogStore.security("Blocked invalid Roku keypress value", "value=$value")
                    return@withContext PlatformCommandResult(false, "Invalid Roku keypress '$value'")
                }
                "/keypress/$value"
            }
            "launch" -> {
                if (!SAFE_APP_ID_REGEX.matches(value)) {
                    DebugLogStore.security("Blocked invalid Roku app ID", "value=$value")
                    return@withContext PlatformCommandResult(false, "Invalid Roku app ID '$value'")
                }
                "/launch/$value"
            }
            else -> return@withContext PlatformCommandResult(false, "Expected roku://<ip>/keypress/<Key> or roku://<ip>/launch/<AppId>")
        }

        val cached = LanDeviceIpCache.load(context, "roku", originalIp)
        val cachedRemapIp = cached?.remappedIp?.takeIf { it != originalIp && TapoLanController.isPrivateIpv4(it) }
        if (cachedRemapIp != null) {
            val cachedRes = runRokuPost(cachedRemapIp, ecpPath, mode, value)
            if (cachedRes != null && cachedRes.succeeded) {
                LanDeviceIpCache.save(context, "roku", originalIp, cachedRemapIp, cached.label, cached.model)
                return@withContext cachedRes
            }
        }

        val primaryRes = runRokuPost(originalIp, ecpPath, mode, value)
        if (primaryRes != null && primaryRes.succeeded) {
            LanDeviceIpCache.save(context, "roku", originalIp, originalIp, expectedNameHint ?: cached?.label, cached?.model)
            return@withContext primaryRes
        }

        // Retry once on timeout (waking sleeping Roku TV) before scanning SSDP for DHCP IP change
        if (primaryRes == null) {
            onProgress?.invoke("Waking Roku TV & retrying…")
            val retryRes = runRokuPost(originalIp, ecpPath, mode, value)
            if (retryRes != null && retryRes.succeeded) {
                LanDeviceIpCache.save(context, "roku", originalIp, originalIp, expectedNameHint ?: cached?.label, cached?.model)
                return@withContext retryRes
            }
            onProgress?.invoke("Roku IP changed — scanning Wi-Fi…")
            val discovered = runCatching { discoverRokuDevices(timeoutMs = 1300) }.getOrDefault(emptyList())
            val matched = findBestMatchingRokuDevice(
                discovered = discovered,
                expectedNameHint = expectedNameHint,
                knownName = cached?.label,
                excludeIp = originalIp
            )
            if (matched != null && TapoLanController.isPrivateIpv4(matched.ip)) {
                DebugLogStore.i(LogCategory.EXECUTOR, "Auto-recovered Roku DHCP IP for '${matched.name}' -> ${matched.ip}")
                val recovered = runRokuPost(matched.ip, ecpPath, mode, value)
                if (recovered != null && recovered.succeeded) {
                    LanDeviceIpCache.save(context, "roku", originalIp, matched.ip, matched.name, matched.model)
                    return@withContext PlatformCommandResult(true, "${recovered.message} (auto-updated IP)")
                }
            }
            return@withContext PlatformCommandResult(
                false,
                "Roku LAN error ($originalIp): couldn't reach Roku on Wi-Fi — verify phone & TV share Wi-Fi."
            )
        }
        primaryRes
    }

    private fun runRokuPost(ip: String, ecpPath: String, mode: String, value: String): PlatformCommandResult? {
        return try {
            val req = Request.Builder()
                .url("http://$ip:8060$ecpPath")
                .post(EMPTY_BODY)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val verb = if (mode == "launch") "Launched Roku app #$value" else "Sent Roku '$value'"
                    PlatformCommandResult(true, "$verb on $ip via local Wi-Fi")
                } else {
                    PlatformCommandResult(false, "Roku HTTP ${resp.code} ${resp.message} (check Settings → System → Advanced → Control by mobile apps)".trim())
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun findBestMatchingRokuDevice(
        discovered: List<RokuDeviceItem>,
        expectedNameHint: String?,
        knownName: String? = null,
        excludeIp: String? = null
    ): RokuDeviceItem? {
        val validPrivate = discovered.filter {
            TapoLanController.isPrivateIpv4(it.ip) && (excludeIp == null || it.ip != excludeIp)
        }
        if (validPrivate.isEmpty()) return null
        val candidates = listOfNotNull(knownName, expectedNameHint)
            .map { LanDeviceIpCache.normalizeDeviceLabel(it) }
            .filter { it.isNotBlank() }
        for (target in candidates) {
            validPrivate.firstOrNull { LanDeviceIpCache.normalizeDeviceLabel(it.name) == target }?.let { return it }
        }
        for (target in candidates) {
            val partial = validPrivate.filter { dev ->
                val norm = LanDeviceIpCache.normalizeDeviceLabel(dev.name)
                norm.isNotBlank() && (norm.contains(target) || target.contains(norm))
            }
            if (partial.size == 1) return partial.first()
        }
        if (validPrivate.size == 1) return validPrivate.first()
        return null
    }
}

data class SonosDeviceItem(
    val ip: String,
    val roomName: String,
    val model: String
)

/**
 * Direct local-LAN controller for Sonos speakers via UPnP SOAP on TCP port 1400 — zero cloud, zero API key.
 *
 * URI format:
 * - sonos://<private_ip>/play | pause | next | prev | mute | unmute | vol/<0..100>
 */
object SonosLanController {

    private val XML_MEDIA_TYPE = "text/xml; charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    suspend fun discoverSonosDevices(timeoutMs: Int = 1400): List<SonosDeviceItem> = withContext(Dispatchers.IO) {
        val foundIps = linkedSetOf<String>()
        val searchPayload = (
            "M-SEARCH * HTTP/1.1\r\n" +
                "Host: 239.255.255.250:1900\r\n" +
                "Man: \"ssdp:discover\"\r\n" +
                "ST: urn:schemas-upnp-org:device:ZonePlayer:1\r\n" +
                "MX: 1\r\n\r\n"
            ).toByteArray(Charsets.UTF_8)

        runCatching {
            DatagramSocket().use { socket ->
                socket.soTimeout = 350
                val group = InetAddress.getByName("239.255.255.250")
                socket.send(DatagramPacket(searchPayload, searchPayload.size, group, 1900))
                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(pkt)
                        val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        val locLine = text.lineSequence().firstOrNull {
                            it.startsWith("LOCATION:", ignoreCase = true)
                        }
                        val host = locLine?.substringAfter(":")?.trim()?.let { rawLoc ->
                            runCatching { java.net.URI(rawLoc).host }.getOrNull()
                        } ?: pkt.address?.hostAddress
                        if (!host.isNullOrBlank() && TapoLanController.isPrivateIpv4(host)) {
                            foundIps.add(host)
                        }
                    } catch (_: SocketTimeoutException) {
                    }
                }
            }
        }

        val devices = foundIps.map { ip ->
            fetchSonosDeviceInfo(ip) ?: SonosDeviceItem(ip = ip, roomName = "Sonos ($ip)", model = "Sonos Speaker")
        }.sortedBy { it.roomName.lowercase() }
        DebugLogStore.i(LogCategory.EXECUTOR, "Sonos SSDP scan found ${devices.size} speaker(s)")
        devices
    }

    private fun fetchSonosDeviceInfo(ip: String): SonosDeviceItem? {
        if (!TapoLanController.isPrivateIpv4(ip)) return null
        return runCatching {
            val req = Request.Builder()
                .url("http://$ip:1400/xml/device_description.xml")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val xml = resp.body?.string().orEmpty()
                val room = extractXmlTag(xml, "roomName")
                    ?: extractXmlTag(xml, "friendlyName")
                    ?: "Sonos ($ip)"
                val model = extractXmlTag(xml, "modelName") ?: "Sonos Speaker"
                SonosDeviceItem(ip = ip, roomName = room.trim(), model = model.trim())
            }
        }.getOrNull()
    }

    private fun extractXmlTag(xml: String, tag: String): String? {
        val open = "<$tag>"
        val close = "</$tag>"
        val start = xml.indexOf(open)
        if (start < 0) return null
        val end = xml.indexOf(close, start + open.length)
        if (end < 0) return null
        return xml.substring(start + open.length, end).takeIf { it.isNotBlank() }
    }

    suspend fun executeSonosUri(
        rawUri: String,
        expectedRoomHint: String? = null,
        context: Context? = null,
        onProgress: ((String) -> Unit)? = null
    ): PlatformCommandResult = withContext(Dispatchers.IO) {
        val parsed = runCatching { Uri.parse(rawUri.trim()) }.getOrNull()
            ?: return@withContext PlatformCommandResult(false, "Invalid Sonos URI.")
        if (!parsed.userInfo.isNullOrEmpty()) {
            DebugLogStore.security("Blocked Sonos URI containing embedded credentials")
            return@withContext PlatformCommandResult(false, "Embedded credentials in Sonos URI are not allowed.")
        }
        val originalIp = parsed.host?.trim().orEmpty()
        if (!TapoLanController.isPrivateIpv4(originalIp)) {
            DebugLogStore.security("Blocked Sonos command to non-private host", "host=$originalIp")
            return@withContext PlatformCommandResult(false, "Sonos speaker IP '$originalIp' must be a private local Wi-Fi IPv4 address.")
        }
        val segments = parsed.pathSegments.orEmpty()
        val cmd = segments.getOrNull(0)?.lowercase().orEmpty()

        val soap = when (cmd) {
            "play" -> SoapCall(
                path = "/MediaRenderer/AVTransport/Control",
                service = "urn:schemas-upnp-org:service:AVTransport:1",
                action = "Play",
                innerXml = "<InstanceID>0</InstanceID><Speed>1</Speed>",
                desc = "Started playback"
            )
            "pause" -> SoapCall(
                path = "/MediaRenderer/AVTransport/Control",
                service = "urn:schemas-upnp-org:service:AVTransport:1",
                action = "Pause",
                innerXml = "<InstanceID>0</InstanceID>",
                desc = "Paused playback"
            )
            "next" -> SoapCall(
                path = "/MediaRenderer/AVTransport/Control",
                service = "urn:schemas-upnp-org:service:AVTransport:1",
                action = "Next",
                innerXml = "<InstanceID>0</InstanceID>",
                desc = "Skipped to next track"
            )
            "prev" -> SoapCall(
                path = "/MediaRenderer/AVTransport/Control",
                service = "urn:schemas-upnp-org:service:AVTransport:1",
                action = "Previous",
                innerXml = "<InstanceID>0</InstanceID>",
                desc = "Went to previous track"
            )
            "mute" -> SoapCall(
                path = "/MediaRenderer/RenderingControl/Control",
                service = "urn:schemas-upnp-org:service:RenderingControl:1",
                action = "SetMute",
                innerXml = "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredMute>1</DesiredMute>",
                desc = "Muted Sonos"
            )
            "unmute" -> SoapCall(
                path = "/MediaRenderer/RenderingControl/Control",
                service = "urn:schemas-upnp-org:service:RenderingControl:1",
                action = "SetMute",
                innerXml = "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredMute>0</DesiredMute>",
                desc = "Unmuted Sonos"
            )
            "vol", "volume" -> {
                val level = segments.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 100)
                    ?: return@withContext PlatformCommandResult(false, "Expected sonos://<ip>/vol/<0-100>")
                SoapCall(
                    path = "/MediaRenderer/RenderingControl/Control",
                    service = "urn:schemas-upnp-org:service:RenderingControl:1",
                    action = "SetVolume",
                    innerXml = "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>$level</DesiredVolume>",
                    desc = "Set Sonos volume to $level%"
                )
            }
            else -> return@withContext PlatformCommandResult(
                false,
                "Unsupported Sonos command '$cmd' (use play, pause, next, prev, mute, unmute, or vol/<0-100>)"
            )
        }

        val envelope = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:${soap.action} xmlns:u="${soap.service}">${soap.innerXml}</u:${soap.action}>
  </s:Body>
</s:Envelope>"""

        val cached = LanDeviceIpCache.load(context, "sonos", originalIp)
        val cachedRemapIp = cached?.remappedIp?.takeIf { it != originalIp && TapoLanController.isPrivateIpv4(it) }
        if (cachedRemapIp != null) {
            val cachedRes = runSonosSoap(cachedRemapIp, soap, envelope)
            if (cachedRes != null && cachedRes.succeeded) {
                LanDeviceIpCache.save(context, "sonos", originalIp, cachedRemapIp, cached.label, cached.model)
                return@withContext cachedRes
            }
        }

        val primaryRes = runSonosSoap(originalIp, soap, envelope)
        if (primaryRes != null && primaryRes.succeeded) {
            LanDeviceIpCache.save(context, "sonos", originalIp, originalIp, expectedRoomHint ?: cached?.label, cached?.model)
            return@withContext primaryRes
        }

        if (primaryRes == null) {
            onProgress?.invoke("Waking Sonos speaker & retrying…")
            val retryRes = runSonosSoap(originalIp, soap, envelope)
            if (retryRes != null && retryRes.succeeded) {
                LanDeviceIpCache.save(context, "sonos", originalIp, originalIp, expectedRoomHint ?: cached?.label, cached?.model)
                return@withContext retryRes
            }
            onProgress?.invoke("Sonos IP changed — scanning Wi-Fi…")
            val discovered = runCatching { discoverSonosDevices(timeoutMs = 1300) }.getOrDefault(emptyList())
            val matched = findBestMatchingSonosDevice(
                discovered = discovered,
                expectedRoomHint = expectedRoomHint,
                knownRoom = cached?.label,
                excludeIp = originalIp
            )
            if (matched != null && TapoLanController.isPrivateIpv4(matched.ip)) {
                DebugLogStore.i(LogCategory.EXECUTOR, "Auto-recovered Sonos DHCP IP for '${matched.roomName}' -> ${matched.ip}")
                val recovered = runSonosSoap(matched.ip, soap, envelope)
                if (recovered != null && recovered.succeeded) {
                    LanDeviceIpCache.save(context, "sonos", originalIp, matched.ip, matched.roomName, matched.model)
                    return@withContext PlatformCommandResult(true, "${recovered.message} (auto-updated IP)")
                }
            }
            return@withContext PlatformCommandResult(
                false,
                "Sonos LAN error ($originalIp): couldn't reach Sonos speaker on Wi-Fi."
            )
        }
        primaryRes
    }

    private fun runSonosSoap(ip: String, soap: SoapCall, envelope: String): PlatformCommandResult? {
        return try {
            val req = Request.Builder()
                .url("http://$ip:1400${soap.path}")
                .header("SOAPACTION", "\"${soap.service}#${soap.action}\"")
                .post(envelope.toRequestBody(XML_MEDIA_TYPE))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    PlatformCommandResult(true, "${soap.desc} on Sonos ($ip)")
                } else {
                    PlatformCommandResult(false, "Sonos HTTP ${resp.code} ${resp.message}".trim())
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun findBestMatchingSonosDevice(
        discovered: List<SonosDeviceItem>,
        expectedRoomHint: String?,
        knownRoom: String? = null,
        excludeIp: String? = null
    ): SonosDeviceItem? {
        val validPrivate = discovered.filter {
            TapoLanController.isPrivateIpv4(it.ip) && (excludeIp == null || it.ip != excludeIp)
        }
        if (validPrivate.isEmpty()) return null
        val candidates = listOfNotNull(knownRoom, expectedRoomHint)
            .map { LanDeviceIpCache.normalizeDeviceLabel(it) }
            .filter { it.isNotBlank() }
        for (target in candidates) {
            validPrivate.firstOrNull { LanDeviceIpCache.normalizeDeviceLabel(it.roomName) == target }?.let { return it }
        }
        for (target in candidates) {
            val partial = validPrivate.filter { dev ->
                val norm = LanDeviceIpCache.normalizeDeviceLabel(dev.roomName)
                norm.isNotBlank() && (norm.contains(target) || target.contains(norm))
            }
            if (partial.size == 1) return partial.first()
        }
        if (validPrivate.size == 1) return validPrivate.first()
        return null
    }

    private data class SoapCall(
        val path: String,
        val service: String,
        val action: String,
        val innerXml: String,
        val desc: String
    )
}

/**
 * Wake-on-LAN (WoL) UDP Magic Packet sender for waking desktop PCs, Macs, Steam Decks,
 * NAS servers, and homelab boxes on tap — fits easily on tiny 144B NTAG213 stickers!
 *
 * URI format: wol://<MAC_ADDRESS>  (e.g. wol://AA:BB:CC:DD:EE:FF or wol://AABBCCDDEEFF)
 */
object WakeOnLanController {

    fun normalizeMac(rawMac: String): String? {
        val hexOnly = rawMac.trim().uppercase().replace(":", "").replace("-", "").replace(".", "")
        if (hexOnly.length != 12 || !hexOnly.all { it in '0'..'9' || it in 'A'..'F' }) {
            return null
        }
        return hexOnly.chunked(2).joinToString(":")
    }

    fun isValidMacAddress(rawMac: String): Boolean = normalizeMac(rawMac) != null

    /**
     * Builds the standard 102-byte Wake-on-LAN magic packet:
     * 6 bytes of 0xFF followed by 16 repetitions of the target 6-byte MAC address.
     */
    fun buildMagicPacket(macAddress: String): ByteArray {
        val normalized = normalizeMac(macAddress)
            ?: throw IllegalArgumentException("Invalid MAC address '$macAddress' (expected AA:BB:CC:DD:EE:FF)")
        val macBytes = normalized.split(':').map { it.toInt(16).toByte() }.toByteArray()
        val packet = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) {
            packet[i] = 0xFF.toByte()
        }
        for (rep in 0 until 16) {
            System.arraycopy(macBytes, 0, packet, 6 + rep * 6, 6)
        }
        return packet
    }

    suspend fun executeWolUri(rawUri: String): PlatformCommandResult = withContext(Dispatchers.IO) {
        val trimmed = rawUri.trim()
        val withoutScheme = trimmed.removePrefix("wol://").removePrefix("WOL://")
        val rawMac = withoutScheme.substringBefore('?').substringBefore('/').trim()
        val mac = normalizeMac(rawMac)
            ?: return@withContext PlatformCommandResult(false, "Invalid MAC address '$rawMac' (use AA:BB:CC:DD:EE:FF)")

        val magicPacket = buildMagicPacket(mac)
        val targets = linkedSetOf<InetAddress>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.interfaceAddresses) {
                    val bcast = addr.broadcast
                    if (bcast is Inet4Address) {
                        targets.add(bcast)
                    }
                }
            }
        }
        runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }

        try {
            var sentCount = 0
            DatagramSocket().use { socket ->
                socket.broadcast = true
                for (target in targets) {
                    runCatching {
                        socket.send(DatagramPacket(magicPacket, magicPacket.size, target, 9))
                        sentCount++
                    }
                }
            }
            if (sentCount > 0) {
                PlatformCommandResult(true, "Sent Wake-on-LAN magic packet to $mac (UDP port 9)")
            } else {
                PlatformCommandResult(false, "Unable to broadcast Wake-on-LAN packet — verify Wi-Fi is connected.")
            }
        } catch (e: Exception) {
            PlatformCommandResult(false, "Wake-on-LAN error: ${e.localizedMessage ?: e::class.java.simpleName}")
        }
    }
}

/**
 * Direct local-LAN REST API controller for ESPHome devices (smart switches, fans, garage doors,
 * blinds/covers, buttons, relays, lights) — zero cloud, zero hub required!
 *
 * URI format: esphome://<private_ip_or_local>/<domain>/<entity_id>/<action>
 */
object EspHomeLanController {

    private val ALLOWED_DOMAINS = setOf("switch", "light", "fan", "cover", "button", "lock")
    private val ALLOWED_ACTIONS = setOf("toggle", "turn_on", "turn_off", "press", "open", "close", "stop", "lock", "unlock")
    private val SAFE_ENTITY_REGEX = Regex("^[A-Za-z0-9_\\-]{1,80}$")
    private val EMPTY_BODY = ByteArray(0).toRequestBody(null)

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    /**
     * Pure-JVM validator that parses and constructs a safe local-LAN ESPHome URL, rejecting
     * embedded credentials (user:pass@host), non-private hosts, invalid ports, and disallowed
     * domains/entities/actions. Returns Pair(safeUrl, null) on success or Pair(null, errorMsg) on failure.
     */
    internal fun buildValidatedEspHomeUrl(rawUri: String): Pair<String?, String?> {
        val trimmed = rawUri.trim()
        if (trimmed.contains('\r') || trimmed.contains('\n')) {
            return null to "Invalid ESPHome URI."
        }
        val parsed = runCatching { java.net.URI(trimmed) }.getOrNull()
            ?: return null to "Invalid ESPHome URI."
        if (!parsed.rawUserInfo.isNullOrEmpty()) {
            return null to "Embedded credentials in ESPHome URI are not allowed."
        }
        val host = parsed.host?.trim()?.lowercase()?.trim('[', ']').orEmpty()
        if (host.isEmpty() || !RoutineExecutor.isPrivateLanHost(host)) {
            return null to "ESPHome host '$host' must be a private LAN IPv4 or .local hostname."
        }
        val port = parsed.port
        if (port != -1 && port !in 1..65535) {
            return null to "Invalid ESPHome port."
        }
        val segments = parsed.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
        val domain = segments.getOrNull(0)?.lowercase().orEmpty()
        val entityId = segments.getOrNull(1)?.trim().orEmpty()
        val action = segments.getOrNull(2)?.lowercase().orEmpty()

        if (domain !in ALLOWED_DOMAINS) {
            return null to "Unsupported ESPHome domain '$domain'"
        }
        if (!SAFE_ENTITY_REGEX.matches(entityId)) {
            return null to "Invalid ESPHome entity ID '$entityId'"
        }
        if (action !in ALLOWED_ACTIONS) {
            return null to "Unsupported ESPHome action '$action'"
        }

        val portPart = if (port in 1..65535) ":$port" else ""
        val targetUrl = "http://$host$portPart/$domain/$entityId/$action"
        val urlErr = RoutineExecutor.validateWebhookUrl(targetUrl)
        if (urlErr != null) {
            return null to urlErr
        }
        return targetUrl to null
    }

    suspend fun executeEspHomeUri(rawUri: String): PlatformCommandResult = withContext(Dispatchers.IO) {
        val (targetUrl, validationError) = buildValidatedEspHomeUrl(rawUri)
        if (targetUrl == null) {
            val err = validationError ?: "Invalid ESPHome URI."
            DebugLogStore.security("Blocked unsafe ESPHome URI", err)
            return@withContext PlatformCommandResult(false, err)
        }
        val parsed = runCatching { java.net.URI(targetUrl) }.getOrNull()
        val host = parsed?.host.orEmpty()
        val segments = parsed?.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
        val domain = segments.getOrNull(0).orEmpty()
        val entityId = segments.getOrNull(1).orEmpty()
        val action = segments.getOrNull(2).orEmpty()

        try {
            val req = Request.Builder()
                .url(targetUrl)
                .post(EMPTY_BODY)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    PlatformCommandResult(true, "ESPHome $domain/$entityId → $action via local Wi-Fi")
                } else {
                    PlatformCommandResult(false, "ESPHome HTTP ${resp.code} ${resp.message}".trim())
                }
            }
        } catch (e: Exception) {
            PlatformCommandResult(false, "ESPHome LAN error ($host): ${e.localizedMessage ?: e::class.java.simpleName}")
        }
    }
}
