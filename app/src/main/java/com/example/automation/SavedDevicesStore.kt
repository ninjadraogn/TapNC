package com.example.automation

import android.content.Context
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

/**
 * Reusable saved smart-home device descriptor persisted privately on-device.
 *
 * Security invariants:
 * - Stores ONLY non-secret device metadata (friendly name, platform, local IP / .local host / entity ID, model).
 * - NEVER stores passwords, API keys, Bearer tokens, or IFTTT webhook keys.
 * - Enforces private RFC-1918 LAN IPv4 or `.local` hostname checks for LAN devices so saved targets
 *   cannot point to public internet hosts or loopback/cloud-metadata addresses.
 */
data class SavedSmartDevice(
    val id: String,
    val name: String,
    val platform: SmartLightPlatform,
    val hostOrEntity: String,
    val model: String = "",
    val lastReachable: Boolean? = null,
    val lastLatencyMs: Long? = null,
    val lastCheckedAtMs: Long = 0L
)

data class DeviceHealthCheckResult(
    val deviceId: String,
    val reachable: Boolean,
    val latencyMs: Long,
    val detail: String,
    val updatedHost: String? = null
)

class SavedDevicesStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    fun loadAll(): List<SavedSmartDevice> = synchronized(lock) {
        val raw = prefs.getString(KEY_DEVICES_JSON, null) ?: return emptyList()
        parseDevicesJson(raw)
    }

    fun upsertDevice(
        name: String,
        platform: SmartLightPlatform,
        hostOrEntity: String,
        model: String = ""
    ): SavedSmartDevice? {
        val cleanHost = hostOrEntity.trim()
        if (!isValidDeviceTarget(platform, cleanHost)) return null
        val cleanName = name.trim().take(48).ifBlank { "${platform.displayName} Device" }
        val cleanModel = model.trim().take(40)

        return synchronized(lock) {
            val current = loadAll().toMutableList()
            val existingIdx = current.indexOfFirst {
                it.platform == platform && (
                    it.hostOrEntity.equals(cleanHost, ignoreCase = true) ||
                        (it.name.equals(cleanName, ignoreCase = true) && it.model.equals(cleanModel, ignoreCase = true))
                    )
            }
            val saved = if (existingIdx >= 0) {
                val prev = current[existingIdx]
                prev.copy(
                    name = cleanName,
                    hostOrEntity = cleanHost,
                    model = cleanModel.ifBlank { prev.model }
                ).also { current[existingIdx] = it }
            } else {
                SavedSmartDevice(
                    id = "dev_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                    name = cleanName,
                    platform = platform,
                    hostOrEntity = cleanHost,
                    model = cleanModel
                ).also { current.add(0, it) }
            }
            persistLocked(current.take(MAX_SAVED_DEVICES))
            saved
        }
    }

    fun updateDeviceHealth(result: DeviceHealthCheckResult): List<SavedSmartDevice> = synchronized(lock) {
        val now = System.currentTimeMillis()
        val updated = loadAll().map { dev ->
            if (dev.id == result.deviceId) {
                val nextHost = result.updatedHost?.takeIf { isValidDeviceTarget(dev.platform, it) } ?: dev.hostOrEntity
                dev.copy(
                    hostOrEntity = nextHost,
                    lastReachable = result.reachable,
                    lastLatencyMs = result.latencyMs,
                    lastCheckedAtMs = now
                )
            } else {
                dev
            }
        }
        persistLocked(updated)
        updated
    }

    fun deleteDevice(deviceId: String): List<SavedSmartDevice> = synchronized(lock) {
        val updated = loadAll().filterNot { it.id == deviceId }
        persistLocked(updated)
        updated
    }

    private fun persistLocked(devices: List<SavedSmartDevice>) {
        prefs.edit().putString(KEY_DEVICES_JSON, serializeDevicesJson(devices)).apply()
    }

    companion object {
        private const val PREFS_NAME = "tapnc_saved_devices_v1"
        private const val KEY_DEVICES_JSON = "devices_json"
        private const val MAX_SAVED_DEVICES = 60

        private val SAFE_MDNS_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9\\-]{0,62}\\.local(:[0-9]{2,5})?$")
        private val SAFE_HA_ENTITY_REGEX = Regex("^[a-z0-9_]{1,40}\\.[a-z0-9_]{1,80}$")
        private val SAFE_HOST_PORT_REGEX = Regex("^([0-9.]+)(?::([0-9]{2,5}))?$")
        private val SAFE_SIMPLE_ID_REGEX = Regex("^[A-Za-z0-9_\\-]{2,64}$")

        /**
         * Validates that a saved device target is safe (private RFC-1918 LAN IPv4, `.local` mDNS,
         * or strict entity/device ID) and NEVER contains embedded credentials, schemes, or public IPs.
         */
        fun isValidDeviceTarget(platform: SmartLightPlatform, rawTarget: String): Boolean {
            val target = rawTarget.trim()
            if (target.isEmpty() || target.length > 120) return false
            if (target.contains("@") || target.contains("://") || target.contains("\n") || target.contains("\r")) {
                return false
            }

            return when (platform) {
                SmartLightPlatform.TPLINK_KASA,
                SmartLightPlatform.TPLINK_TAPO,
                SmartLightPlatform.ROKU_TV,
                SmartLightPlatform.SONOS,
                SmartLightPlatform.PHILIPS_HUE,
                SmartLightPlatform.SHELLY,
                SmartLightPlatform.WLED,
                SmartLightPlatform.TASMOTA -> TapoLanController.isPrivateIpv4(target)

                SmartLightPlatform.ESPHOME,
                SmartLightPlatform.OPENHAB -> {
                    if (SAFE_MDNS_REGEX.matches(target)) return true
                    val match = SAFE_HOST_PORT_REGEX.matchEntire(target) ?: return false
                    val ip = match.groupValues[1]
                    val port = match.groupValues[2].toIntOrNull()
                    TapoLanController.isPrivateIpv4(ip) && (port == null || port in 1..65535)
                }

                SmartLightPlatform.HOME_ASSISTANT -> SAFE_HA_ENTITY_REGEX.matches(target.lowercase())

                SmartLightPlatform.WAKE_ON_LAN -> WakeOnLanController.isValidMacAddress(target)

                SmartLightPlatform.SMARTTHINGS,
                SmartLightPlatform.HUBITAT,
                SmartLightPlatform.SWITCHBOT -> SAFE_SIMPLE_ID_REGEX.matches(target)

                else -> false
            }
        }

        fun defaultProbePort(platform: SmartLightPlatform): Int? = when (platform) {
            SmartLightPlatform.TPLINK_KASA -> 9999
            SmartLightPlatform.TPLINK_TAPO -> 80
            SmartLightPlatform.ROKU_TV -> 8060
            SmartLightPlatform.SONOS -> 1400
            SmartLightPlatform.PHILIPS_HUE,
            SmartLightPlatform.SHELLY,
            SmartLightPlatform.WLED,
            SmartLightPlatform.TASMOTA,
            SmartLightPlatform.ESPHOME -> 80
            SmartLightPlatform.OPENHAB -> 8080
            else -> null
        }

        /**
         * Performs a real local-LAN reachability check (TCP connect / Kasa UDP probe).
         * If a Kasa, Tapo, Roku, or Sonos device changed IP via DHCP, optionally rescans LAN
         * and returns the refreshed private IPv4 in [DeviceHealthCheckResult.updatedHost].
         */
        suspend fun checkDeviceHealth(
            context: Context,
            device: SavedSmartDevice,
            allowDhcpRefresh: Boolean = true
        ): DeviceHealthCheckResult = withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            val port = defaultProbePort(device.platform)
                ?: return@withContext DeviceHealthCheckResult(
                    deviceId = device.id,
                    reachable = true,
                    latencyMs = 0L,
                    detail = "Cloud/hub device saved (${device.hostOrEntity})"
                )

            val hostOnly = device.hostOrEntity.substringBefore(':').trim()
            val explicitPort = device.hostOrEntity.substringAfter(':', "").toIntOrNull()
            val effectivePort = explicitPort?.takeIf { it in 1..65535 } ?: port

            if (!TapoLanController.isPrivateIpv4(hostOnly) && !hostOnly.endsWith(".local", ignoreCase = true)) {
                return@withContext DeviceHealthCheckResult(
                    deviceId = device.id,
                    reachable = false,
                    latencyMs = 0L,
                    detail = "Blocked non-private LAN host"
                )
            }

            // 1. Direct TCP connect check
            val tcpOk = probeTcpPort(hostOnly, effectivePort, timeoutMs = 1500)
            if (tcpOk) {
                val elapsed = System.currentTimeMillis() - start
                return@withContext DeviceHealthCheckResult(
                    deviceId = device.id,
                    reachable = true,
                    latencyMs = elapsed,
                    detail = "Online on Wi-Fi (${elapsed}ms)"
                )
            }

            // 2. For Kasa bulbs, also check KLAP port 80 before declaring unreachable
            if (device.platform == SmartLightPlatform.TPLINK_KASA && probeTcpPort(hostOnly, 80, timeoutMs = 1200)) {
                val elapsed = System.currentTimeMillis() - start
                return@withContext DeviceHealthCheckResult(
                    deviceId = device.id,
                    reachable = true,
                    latencyMs = elapsed,
                    detail = "Online via KLAP (${elapsed}ms)"
                )
            }

            // 3. Optional DHCP IP auto-refresh on local Wi-Fi
            if (allowDhcpRefresh) {
                val refreshedIp = discoverRefreshedIp(context, device)
                if (refreshedIp != null && refreshedIp != hostOnly && TapoLanController.isPrivateIpv4(refreshedIp)) {
                    val elapsed = System.currentTimeMillis() - start
                    DebugLogStore.i(
                        LogCategory.EXECUTOR,
                        "Saved device '${device.name}' IP refreshed on Wi-Fi",
                        "oldIp=$hostOnly, newIp=$refreshedIp"
                    )
                    return@withContext DeviceHealthCheckResult(
                        deviceId = device.id,
                        reachable = true,
                        latencyMs = elapsed,
                        detail = "IP updated to $refreshedIp (${elapsed}ms)",
                        updatedHost = refreshedIp
                    )
                }
            }

            val elapsed = System.currentTimeMillis() - start
            DeviceHealthCheckResult(
                deviceId = device.id,
                reachable = false,
                latencyMs = elapsed,
                detail = "Offline or sleeping at $hostOnly:$effectivePort"
            )
        }

        private suspend fun discoverRefreshedIp(context: Context, device: SavedSmartDevice): String? {
            return when (device.platform) {
                SmartLightPlatform.TPLINK_KASA -> {
                    val found = KasaLanController.discoverDevices(timeoutMs = 1800)
                    val best = KasaLanController.findBestMatchingDevice(found, expectedAliasHint = device.name)
                    best?.ip?.also {
                        LanDeviceIpCache.save(context, "kasa", device.hostOrEntity, it, label = best.alias, model = best.model)
                    }
                }
                SmartLightPlatform.TPLINK_TAPO -> {
                    val found = TapoLanController.discoverDevices(timeoutMs = 1800)
                    val best = TapoLanController.findBestMatchingTapoDevice(found, expectedModelOrLabelHint = device.name)
                    best?.ip?.also {
                        LanDeviceIpCache.save(context, "tapo", device.hostOrEntity, it, label = device.name, model = best.model)
                    }
                }
                SmartLightPlatform.ROKU_TV -> {
                    val found = RokuEcpController.discoverRokuDevices(timeoutMs = 1800)
                    val best = RokuEcpController.findBestMatchingRokuDevice(found, expectedNameHint = device.name)
                    best?.ip?.also {
                        LanDeviceIpCache.save(context, "roku", device.hostOrEntity, it, label = best.name, model = best.model)
                    }
                }
                SmartLightPlatform.SONOS -> {
                    val found = SonosLanController.discoverSonosDevices(timeoutMs = 1800)
                    val best = SonosLanController.findBestMatchingSonosDevice(found, expectedRoomHint = device.name)
                    best?.ip?.also {
                        LanDeviceIpCache.save(context, "sonos", device.hostOrEntity, it, label = best.roomName, model = best.model)
                    }
                }
                else -> null
            }
        }

        private fun probeTcpPort(host: String, port: Int, timeoutMs: Int): Boolean {
            return runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), timeoutMs)
                }
                true
            }.getOrDefault(false)
        }

        internal fun serializeDevicesJson(devices: List<SavedSmartDevice>): String {
            val arr = JSONArray()
            devices.forEach { d ->
                arr.put(
                    JSONObject().apply {
                        put("id", d.id)
                        put("name", d.name)
                        put("platform", d.platform.name)
                        put("hostOrEntity", d.hostOrEntity)
                        put("model", d.model)
                        d.lastReachable?.let { put("lastReachable", it) }
                        d.lastLatencyMs?.let { put("lastLatencyMs", it) }
                        put("lastCheckedAtMs", d.lastCheckedAtMs)
                    }
                )
            }
            return arr.toString()
        }

        internal fun parseDevicesJson(raw: String): List<SavedSmartDevice> {
            return runCatching {
                val arr = JSONArray(raw)
                val out = mutableListOf<SavedSmartDevice>()
                for (i in 0 until minOf(arr.length(), MAX_SAVED_DEVICES)) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val platform = SmartLightPlatform.entries.firstOrNull {
                        it.name == obj.optString("platform")
                    } ?: continue
                    val hostOrEntity = obj.optString("hostOrEntity").trim()
                    if (!isValidDeviceTarget(platform, hostOrEntity)) continue
                    out += SavedSmartDevice(
                        id = obj.optString("id").ifBlank { "dev_$i" },
                        name = obj.optString("name").ifBlank { platform.displayName },
                        platform = platform,
                        hostOrEntity = hostOrEntity,
                        model = obj.optString("model"),
                        lastReachable = if (obj.has("lastReachable")) obj.optBoolean("lastReachable") else null,
                        lastLatencyMs = if (obj.has("lastLatencyMs")) obj.optLong("lastLatencyMs") else null,
                        lastCheckedAtMs = obj.optLong("lastCheckedAtMs", 0L)
                    )
                }
                out
            }.getOrDefault(emptyList())
        }
    }
}
