package com.example.automation

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

enum class TagBehaviorMode(val shortCode: String, val displayLabel: String) {
    STANDARD("std", "Single Routine"),
    TOGGLE("tog", "Toggle (On ↔ Off)"),
    TIME_OF_DAY("tod", "Time-of-Day Schedule");

    companion object {
        fun fromCodeSafe(raw: String?): TagBehaviorMode {
            val normalized = raw?.trim()?.lowercase() ?: return STANDARD
            if (normalized == "tgl") return TOGGLE
            return entries.firstOrNull {
                it.shortCode.equals(normalized, ignoreCase = true) || it.name.equals(normalized, ignoreCase = true)
            } ?: STANDARD
        }
    }
}

/**
 * Per-UID smart behavior override stored locally so even already-written or permanently
 * read-only NTAG215 tags can use Toggle (On <-> Off) or Time-of-Day rules bound to Cloud Routines.
 */
data class TagSmartRule(
    val tagUid: String,
    val mode: TagBehaviorMode = TagBehaviorMode.STANDARD,
    val primaryRoutineId: String = "",
    val secondaryRoutineId: String = "",
    val startHour: Int = 21,
    val endHour: Int = 6
)

/**
 * Lightweight local runtime preferences for:
 * - Silent Background Tap Execution mode
 * - Per-tag Toggle state (State A vs State B)
 * - Per-tag Smart Rule overrides (Toggle / Time-of-Day bound to cloud routines)
 */
class TagRuntimePrefs(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isSilentTapMode(): Boolean = prefs.getBoolean(KEY_SILENT_TAP_MODE, true)

    fun setSilentTapMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SILENT_TAP_MODE, enabled).apply()
    }

    /**
     * When true, suppresses TapFlow's haptic vibration and requests NFC Reader Mode
     * FLAG_READER_NO_PLATFORM_SOUNDS while TapFlow is open so tag taps are silent.
     */
    fun isMuteTapFeedback(): Boolean = prefs.getBoolean(KEY_MUTE_TAP_FEEDBACK, true)

    fun setMuteTapFeedback(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_MUTE_TAP_FEEDBACK, enabled).apply()
    }

    /**
     * When true, TapNC runs completely offline on-device without Google Sign-In or Firebase Firestore.
     */
    fun isLocalOfflineMode(): Boolean = prefs.getBoolean(KEY_LOCAL_OFFLINE_MODE, false)

    fun setLocalOfflineMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOCAL_OFFLINE_MODE, enabled).apply()
    }

    /**
     * Guided Simple Mode is the default (false). When true, Studio & Lab reveal power-user Pro Tools
     * (raw JSON, Schema Validator, chip selector, hex dumps, hardware locks, batch clone).
     */
    fun isProToolsEnabled(): Boolean = prefs.getBoolean(KEY_PRO_TOOLS_ENABLED, false)

    fun setProToolsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PRO_TOOLS_ENABLED, enabled).apply()
    }

    fun getQuickTileRoutineId(): String? =
        prefs.getString(KEY_QUICK_TILE_ROUTINE_ID, null)?.trim()?.ifBlank { null }

    fun getQuickTileRoutineName(): String? =
        prefs.getString(KEY_QUICK_TILE_ROUTINE_NAME, null)?.trim()?.ifBlank { null }

    fun setQuickTileRoutine(routineId: String, routineName: String) {
        prefs.edit()
            .putString(KEY_QUICK_TILE_ROUTINE_ID, routineId.trim())
            .putString(KEY_QUICK_TILE_ROUTINE_NAME, routineName.trim().take(48))
            .apply()
    }

    fun clearQuickTileRoutine() {
        prefs.edit()
            .remove(KEY_QUICK_TILE_ROUTINE_ID)
            .remove(KEY_QUICK_TILE_ROUTINE_NAME)
            .apply()
    }

    fun getFavoriteRoutineIds(): Set<String> {
        return prefs.getStringSet(KEY_FAVORITE_ROUTINE_IDS, emptySet())
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            ?: emptySet()
    }

    fun toggleFavoriteRoutineId(routineId: String): Set<String> {
        val clean = routineId.trim()
        if (clean.isEmpty()) return getFavoriteRoutineIds()
        val updated = getFavoriteRoutineIds().toMutableSet()
        if (!updated.add(clean)) {
            updated.remove(clean)
        }
        prefs.edit().putStringSet(KEY_FAVORITE_ROUTINE_IDS, updated).apply()
        return updated
    }

    data class WidgetRoutineEntry(
        val id: String,
        val name: String,
        val room: String,
        val isFavorite: Boolean
    )

    fun saveWidgetRoutinesSnapshot(entries: List<WidgetRoutineEntry>) {
        val arr = JSONArray()
        entries.take(4).forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id.trim().take(128))
                    put("name", item.name.trim().take(48))
                    put("room", item.room.trim().take(28))
                    put("fav", item.isFavorite)
                }
            )
        }
        prefs.edit().putString(KEY_WIDGET_ROUTINES_SNAPSHOT, arr.toString()).apply()
    }

    fun loadWidgetRoutinesSnapshot(): List<WidgetRoutineEntry> {
        val raw = prefs.getString(KEY_WIDGET_ROUTINES_SNAPSHOT, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = mutableListOf<WidgetRoutineEntry>()
            for (i in 0 until minOf(arr.length(), 4)) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                val name = obj.optString("name").trim()
                if (id.isNotEmpty() && name.isNotEmpty()) {
                    out += WidgetRoutineEntry(
                        id = id,
                        name = name,
                        room = obj.optString("room").trim(),
                        isFavorite = obj.optBoolean("fav", false)
                    )
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    /**
     * Returns whether the NEXT tap for this tagUid should run State B (true) or State A (false).
     */
    fun getNextToggleState(tagUid: String): Boolean {
        val key = toggleKey(tagUid)
        return prefs.getBoolean(key, false)
    }

    /**
     * Flips and persists the toggle state for a tagUid, returning the state that was just selected
     * (false = State A / ON, true = State B / OFF).
     */
    fun consumeAndFlipToggleState(tagUid: String): Boolean {
        val key = toggleKey(tagUid)
        val current = prefs.getBoolean(key, false)
        prefs.edit().putBoolean(key, !current).apply()
        return current
    }

    fun getSmartRule(tagUid: String): TagSmartRule? {
        val raw = prefs.getString(ruleKey(tagUid), null) ?: return null
        return try {
            val obj = JSONObject(raw)
            TagSmartRule(
                tagUid = tagUid,
                mode = TagBehaviorMode.fromCodeSafe(obj.optString("mode")),
                primaryRoutineId = obj.optString("primaryRoutineId", ""),
                secondaryRoutineId = obj.optString("secondaryRoutineId", ""),
                startHour = obj.optInt("startHour", 21).coerceIn(0, 23),
                endHour = obj.optInt("endHour", 6).coerceIn(0, 23)
            )
        } catch (_: Exception) {
            null
        }
    }

    fun getAllSmartRules(): Map<String, TagSmartRule> {
        val out = mutableMapOf<String, TagSmartRule>()
        for ((k, v) in prefs.all) {
            if (k.startsWith(RULE_PREFIX) && v is String) {
                val uid = k.removePrefix(RULE_PREFIX)
                getSmartRule(uid)?.let { out[uid] = it }
            }
        }
        return out
    }

    fun saveSmartRule(rule: TagSmartRule) {
        if (rule.mode == TagBehaviorMode.STANDARD) {
            clearSmartRule(rule.tagUid)
            return
        }
        val obj = JSONObject().apply {
            put("mode", rule.mode.shortCode)
            put("primaryRoutineId", rule.primaryRoutineId)
            put("secondaryRoutineId", rule.secondaryRoutineId)
            put("startHour", rule.startHour.coerceIn(0, 23))
            put("endHour", rule.endHour.coerceIn(0, 23))
        }
        prefs.edit().putString(ruleKey(rule.tagUid), obj.toString()).apply()
    }

    fun clearSmartRule(tagUid: String) {
        prefs.edit().remove(ruleKey(tagUid)).apply()
    }

    /**
     * Returns true only when [tagUid] was previously trusted by the user on this phone
     * AND its raw NDEF payload still matches the pinned SHA-256 digest (blocks bait-and-switch tampering).
     */
    fun isGuestTagTrusted(tagUid: String, rawPayload: String): Boolean {
        if (tagUid.isBlank() || rawPayload.isBlank()) return false
        val expectedHash = prefs.getString(trustedGuestKey(tagUid), null) ?: return false
        val actualHash = sha256Hex(rawPayload)
        return MessageDigest.isEqual(
            expectedHash.toByteArray(StandardCharsets.US_ASCII),
            actualHash.toByteArray(StandardCharsets.US_ASCII)
        )
    }

    fun trustGuestTag(tagUid: String, rawPayload: String) {
        if (tagUid.isBlank() || rawPayload.isBlank()) return
        prefs.edit().putString(trustedGuestKey(tagUid), sha256Hex(rawPayload)).apply()
    }

    fun revokeTrustedGuestTag(tagUid: String) {
        prefs.edit().remove(trustedGuestKey(tagUid)).apply()
    }

    companion object {
        private const val PREFS_NAME = "tapflow_runtime_prefs"
        private const val KEY_SILENT_TAP_MODE = "silent_tap_mode"
        private const val KEY_MUTE_TAP_FEEDBACK = "mute_tap_feedback"
        private const val KEY_LOCAL_OFFLINE_MODE = "local_offline_mode"
        private const val KEY_PRO_TOOLS_ENABLED = "pro_tools_enabled"
        private const val KEY_QUICK_TILE_ROUTINE_ID = "quick_tile_routine_id"
        private const val KEY_QUICK_TILE_ROUTINE_NAME = "quick_tile_routine_name"
        private const val KEY_FAVORITE_ROUTINE_IDS = "favorite_routine_ids"
        private const val KEY_WIDGET_ROUTINES_SNAPSHOT = "widget_routines_snapshot"
        private const val TOGGLE_PREFIX = "toggle_state_"
        private const val RULE_PREFIX = "smart_rule_"
        private const val TRUSTED_GUEST_PREFIX = "trusted_guest_sha256_"

        private fun normalizeUid(uid: String): String = uid.trim().uppercase()
        private fun toggleKey(uid: String): String = TOGGLE_PREFIX + normalizeUid(uid)
        private fun ruleKey(uid: String): String = RULE_PREFIX + normalizeUid(uid)
        private fun trustedGuestKey(uid: String): String = TRUSTED_GUEST_PREFIX + normalizeUid(uid)

        internal fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(StandardCharsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        }

        /**
         * Evaluates whether [currentHour] (0..23) falls inside [startHour, endHour).
         * Supports both daytime ranges (e.g. 6..21) and overnight wrap-around ranges (e.g. 21..6).
         */
        fun isHourInWindow(currentHour: Int, startHour: Int, endHour: Int): Boolean {
            val h = currentHour.coerceIn(0, 23)
            val s = startHour.coerceIn(0, 23)
            val e = endHour.coerceIn(0, 23)
            return if (s == e) {
                true
            } else if (s < e) {
                h in s until e
            } else {
                h >= s || h < e
            }
        }
    }
}
