package com.example.automation

import android.content.Context

data class CachedLanHostMeta(
    val remappedIp: String?,
    val label: String?,
    val model: String?
)

/**
 * Shared private on-device IP remap cache for local smart-home controllers (Tapo, Roku, Sonos)
 * so physical NFC stickers keep working automatically after router DHCP leases change.
 *
 * Security notes:
 * - Stored in MODE_PRIVATE SharedPreferences (`tapnc_lan_ip_cache`).
 * - Strictly enforces [TapoLanController.isPrivateIpv4] on both reads and writes so public IPs
 *   are never cached or dialed.
 */
object LanDeviceIpCache {

    private const val PREFS_NAME = "tapnc_lan_ip_cache"

    fun load(context: Context?, deviceKind: String, originalHost: String): CachedLanHostMeta? {
        val appCtx = context?.applicationContext ?: return null
        val keyPrefix = "${deviceKind.lowercase()}:${originalHost.trim()}"
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val remapped = prefs.getString("ip:$keyPrefix", null)
            ?.trim()
            ?.takeIf { TapoLanController.isPrivateIpv4(it) }
        val label = prefs.getString("label:$keyPrefix", null)?.trim()?.ifBlank { null }
        val model = prefs.getString("model:$keyPrefix", null)?.trim()?.ifBlank { null }
        if (remapped == null && label == null && model == null) return null
        return CachedLanHostMeta(remapped, label, model)
    }

    fun save(
        context: Context?,
        deviceKind: String,
        originalHost: String,
        resolvedIp: String,
        label: String? = null,
        model: String? = null
    ) {
        val appCtx = context?.applicationContext ?: return
        val cleanOriginal = originalHost.trim()
        val cleanResolved = resolvedIp.trim()
        if (!TapoLanController.isPrivateIpv4(cleanOriginal) || !TapoLanController.isPrivateIpv4(cleanResolved)) {
            return
        }
        val keyPrefix = "${deviceKind.lowercase()}:$cleanOriginal"
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().apply {
            putString("ip:$keyPrefix", cleanResolved)
            label?.trim()?.takeIf { it.isNotBlank() }?.let { putString("label:$keyPrefix", it.take(80)) }
            model?.trim()?.takeIf { it.isNotBlank() }?.let { putString("model:$keyPrefix", it.take(80)) }
        }.apply()
    }

    /**
     * Normalizes device names / action labels for resilient DHCP auto-recovery matching.
     */
    internal fun normalizeDeviceLabel(raw: String): String {
        return raw.trim()
            .lowercase()
            .replace(Regex("\\s*\\((toggle|on|off|kasa|tapo|roku|sonos)\\)$"), "")
            .replace(Regex("^(kasa|tapo|roku|sonos)\\s+"), "")
            .replace(Regex("\\s+(turn\\s+on|turn\\s+off|toggle|on|off|play|pause|mute|unmute|power(\\s+toggle)?|tv\\s+off)$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Parses optional smart-light brightness (`bri=1..100`) and warmth/color temperature
     * (`ct=2500..6500` Kelvin) query parameters from a URI query string cleanly on pure JVM.
     */
    internal fun parseLightTuningParams(rawQuery: String?): Pair<Int?, Int?> {
        if (rawQuery.isNullOrBlank()) return null to null
        var bri: Int? = null
        var ct: Int? = null
        for (pair in rawQuery.split('&')) {
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val key = pair.substring(0, eqIdx).trim().lowercase()
            val value = pair.substring(eqIdx + 1).trim()
            when (key) {
                "bri", "brightness" -> value.toIntOrNull()?.let { bri = it.coerceIn(1, 100) }
                "ct", "color_temp", "kelvin" -> value.toIntOrNull()?.let { ct = it.coerceIn(2500, 6500) }
            }
        }
        return bri to ct
    }
}
