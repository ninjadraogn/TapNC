package com.example.automation

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.R
import com.example.RoutineShortcutActivity
import com.example.TapNcQuickTileService
import com.example.data.RoutineDocument
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory

/**
 * Manages pinned Home Screen shortcuts and Quick Settings tile refreshes for TapNC routines.
 *
 * Security invariants:
 * - Shortcuts carry ONLY an opaque, strictly validated [RoutineDocument.id] — never raw URLs,
 *   LAN IPs, credentials, or arbitrary action payloads.
 * - Uses an explicit Intent targeting [RoutineShortcutActivity] with our private action constant.
 */
object RoutineShortcutManager {

    const val ACTION_RUN_ROUTINE_SHORTCUT = "com.aistudio.tapflow.qkznvx.action.RUN_ROUTINE_SHORTCUT"
    const val EXTRA_ROUTINE_ID = "extra_routine_id"

    private val SAFE_ROUTINE_ID_REGEX = Regex("^[A-Za-z0-9_\\-]{1,128}$")

    fun isValidRoutineId(routineId: String?): Boolean {
        val trimmed = routineId?.trim().orEmpty()
        return trimmed.isNotEmpty() && SAFE_ROUTINE_ID_REGEX.matches(trimmed)
    }

    fun buildShortcutId(routineId: String): String {
        val safe = routineId.trim().replace(Regex("[^A-Za-z0-9_\\-]"), "_").take(60)
        return "tapnc_scene_$safe"
    }

    /**
     * Requests the Android launcher to pin a 1-tap Home Screen shortcut for [routine].
     * Requires zero manifest permissions.
     */
    fun pinRoutineToHomeScreen(context: Context, routine: RoutineDocument): Pair<Boolean, String> {
        val appCtx = context.applicationContext
        val routineId = routine.id.trim()
        if (!isValidRoutineId(routineId)) {
            return false to "Save this routine first before pinning a home shortcut."
        }
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(appCtx)) {
            return false to "Your launcher does not support pinned shortcuts."
        }

        val shortLabel = routine.name.trim().ifBlank { "TapNC Scene" }.take(24)
        val longLabel = routine.name.trim().ifBlank { "TapNC Scene" }.take(48)

        val launchIntent = Intent(appCtx, RoutineShortcutActivity::class.java).apply {
            action = ACTION_RUN_ROUTINE_SHORTCUT
            putExtra(EXTRA_ROUTINE_ID, routineId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        val shortcut = ShortcutInfoCompat.Builder(appCtx, buildShortcutId(routineId))
            .setShortLabel(shortLabel)
            .setLongLabel(longLabel)
            .setIcon(IconCompat.createWithResource(appCtx, R.mipmap.ic_launcher))
            .setIntent(launchIntent)
            .build()

        return try {
            val accepted = ShortcutManagerCompat.requestPinShortcut(appCtx, shortcut, null)
            if (accepted) {
                DebugLogStore.i(LogCategory.APP, "Requested Home Screen shortcut for '$shortLabel'")
                true to "Shortcut requested for '$shortLabel' — confirm on your Home screen."
            } else {
                false to "Launcher declined the shortcut request."
            }
        } catch (e: Exception) {
            DebugLogStore.e(LogCategory.APP, "Home Screen shortcut pin failed", throwable = e)
            false to "Could not pin shortcut: ${e.localizedMessage ?: "launcher error"}"
        }
    }

    /**
     * Prompts Android's Quick Settings shade to refresh [TapNcQuickTileService]'s label/subtitle.
     */
    fun requestQuickTileRefresh(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val appCtx = context.applicationContext
        runCatching {
            TileService.requestListeningState(
                appCtx,
                ComponentName(appCtx, TapNcQuickTileService::class.java)
            )
        }
    }
}
