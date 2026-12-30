package com.example

import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.example.automation.BackgroundRoutineRunner
import com.example.firebase.configureAppCheck
import com.example.nfc.NfcBackgroundDispatcher
import com.example.nfc.NfcDispatchOutcome
import kotlinx.coroutines.launch

/**
 * Invisible, zero-animation NFC Intent-filter trampoline Activity (`showWhenLocked="true"`) that
 * receives system NDEF_DISCOVERED intents even while TapNC is minimized or on the lock screen
 * (when Android's "Require device unlock for NFC" setting is disabled).
 *
 * Delegates tag inspection & trust checks to [NfcBackgroundDispatcher], which starts the
 * [com.example.automation.TapNcExecutionService] Foreground Service immediately, then finishes
 * right away so no UI flashes or blocks touches.
 */
class NfcTapTrampolineActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        }
        disableWindowTransitions()
        configureAppCheck(this, intent)
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(incomingIntent: Intent?) {
        val appCtx = applicationContext
        lifecycleScope.launch {
            when (val outcome = NfcBackgroundDispatcher.dispatch(appCtx, incomingIntent)) {
                is NfcDispatchOutcome.DispatchedToForegroundService -> {
                    finishSilently()
                }
                is NfcDispatchOutcome.RequiresInteractiveUi -> {
                    forwardToMainActivity(outcome.tag, outcome.ndefMessage)
                }
                is NfcDispatchOutcome.Ignored -> {
                    outcome.toastMessage?.let { msg ->
                        BackgroundRoutineRunner.showBriefToast(appCtx, msg)
                    }
                    finishSilently()
                }
            }
        }
    }

    private fun forwardToMainActivity(tag: Tag, ndefMessage: NdefMessage?) {
        val forward = Intent(this, MainActivity::class.java).apply {
            action = NfcAdapter.ACTION_NDEF_DISCOVERED
            putExtra(NfcAdapter.EXTRA_TAG, tag)
            if (ndefMessage != null) {
                putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(ndefMessage))
            }
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        startActivity(forward)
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
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
