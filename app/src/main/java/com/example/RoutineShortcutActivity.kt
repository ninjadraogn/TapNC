package com.example

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.example.automation.BackgroundRoutineRunner
import com.example.automation.RoutineShortcutManager
import com.example.data.TriggerSource
import com.example.diagnostics.DebugLogStore
import com.example.firebase.configureAppCheck

/**
 * Transparent, no-history Activity that validates a pinned Home Screen shortcut or
 * Home Screen widget tap, hands execution off immediately to the process-scoped
 * [BackgroundRoutineRunner], and exits right away without blocking touches or flashing UI.
 *
 * Security invariants:
 * - Strictly validates [Intent.getAction] == [RoutineShortcutManager.ACTION_RUN_ROUTINE_SHORTCUT].
 * - Validates [RoutineShortcutManager.EXTRA_ROUTINE_ID] against an allowlisted ID regex.
 * - Executes ONLY routines loaded from the user's own [com.example.data.LocalTapFlowRepository]
 *   or authenticated [com.example.data.TapFlowRepository] — never runs arbitrary URLs, LAN IPs,
 *   or action payloads from Intent extras.
 */
class RoutineShortcutActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableWindowTransitions()
        configureAppCheck(this, intent)
        handleShortcutIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutIntent(intent)
    }

    private fun handleShortcutIntent(incoming: Intent?) {
        if (incoming?.action != RoutineShortcutManager.ACTION_RUN_ROUTINE_SHORTCUT) {
            DebugLogStore.security(
                "Ignored unexpected action on Home Shortcut runner",
                "action=${incoming?.action}"
            )
            finishSilently()
            return
        }

        val routineId = incoming.getStringExtra(RoutineShortcutManager.EXTRA_ROUTINE_ID)?.trim().orEmpty()
        if (!RoutineShortcutManager.isValidRoutineId(routineId)) {
            DebugLogStore.security("Ignored malformed routine ID on Home Shortcut runner")
            finishSilently()
            return
        }

        // Hand off to process-scoped background runner and exit the transparent Activity immediately
        BackgroundRoutineRunner.enqueueSavedRoutine(
            context = applicationContext,
            routineId = routineId,
            triggerSource = TriggerSource.HOME_SHORTCUT
        )
        finishSilently()
    }

    private fun disableWindowTransitions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun finishSilently() {
        finish()
        disableWindowTransitions()
    }
}
