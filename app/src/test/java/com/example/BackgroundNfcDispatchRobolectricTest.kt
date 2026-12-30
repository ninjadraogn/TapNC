package com.example

import android.app.Application
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Bundle
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.automation.BackgroundRoutineRunner
import com.example.automation.TagRuntimePrefs
import com.example.automation.TapNcExecutionService
import com.example.data.ExecutionStatus
import com.example.data.LocalTapFlowRepository
import com.example.data.TriggerSource
import com.example.nfc.NfcBackgroundDispatcher
import com.example.nfc.NfcDispatchOutcome
import com.example.nfc.Ntag215Constants
import com.example.nfc.Ntag215PayloadCodec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Robolectric end-to-end verification of TapNC's Background NFC Intent Filter Dispatcher
 * and `shortService` Foreground Service ([TapNcExecutionService]) while the app is minimized
 * or on the lock screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackgroundNfcDispatchRobolectricTest {

    private fun buildMockTag(uidBytes: ByteArray): Tag {
        val method = Tag::class.java.methods.first { it.name == "createMockTag" }
        return when (method.parameterCount) {
            4 -> method.invoke(null, uidBytes, intArrayOf(), emptyArray<Bundle>(), 0L) as Tag
            else -> method.invoke(null, uidBytes, intArrayOf(), emptyArray<Bundle>()) as Tag
        }
    }

    private fun buildNdefDiscoveryIntent(uidBytes: ByteArray, routineJson: String): Intent {
        val tag = buildMockTag(uidBytes)
        val ndefMessage: NdefMessage = Ntag215PayloadCodec.buildNdefMessage(
            minifiedJson = routineJson,
            includeAar = true,
            aarPackageName = "com.aistudio.tapflow.qkznvx"
        )
        return Intent(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            type = Ntag215Constants.TAPFLOW_MIME_TYPE
            putExtra(NfcAdapter.EXTRA_TAG, tag)
            putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(ndefMessage))
        }
    }

    @Test
    fun manifestRoutesNdefMimeToLockScreenTrampolineAndProtectsForegroundService() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pm = app.packageManager

        val probeIntent = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            type = Ntag215Constants.TAPFLOW_MIME_TYPE
        }
        val resolvedActivities = pm.queryIntentActivities(probeIntent, 0)
        assertTrue(
            "Expected NfcTapTrampolineActivity to match TapNC MIME NDEF_DISCOVERED",
            resolvedActivities.any { it.activityInfo.name == NfcTapTrampolineActivity::class.java.name }
        )

        val serviceInfo = pm.getServiceInfo(
            ComponentName(app, TapNcExecutionService::class.java),
            0
        )
        assertFalse("TapNcExecutionService MUST NOT be exported", serviceInfo.exported)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE,
            serviceInfo.foregroundServiceType
        )
    }

    @Test
    fun simulatedBackgroundNdefIntentDispatchesAndExecutesInForegroundService() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.clearStartedServices()
        shadowApp.clearNextStartedActivities()

        val prefs = TagRuntimePrefs(app)
        prefs.setLocalOfflineMode(true)
        prefs.setSilentTapMode(true)
        prefs.setMuteTapFeedback(true)

        val uidBytes = byteArrayOf(0x04, 0xA1.toByte(), 0xB2.toByte(), 0xC3.toByte(), 0x11, 0x22, 0x33)
        val uidHex = Ntag215PayloadCodec.formatUidHex(uidBytes)
        val routineJson = """{"v":1,"n":"Night Quiet","a":[{"t":"vol","l":"Quiet Media","u":"media:25"}]}"""
        prefs.trustGuestTag(uidHex, routineJson)

        val ndefIntent = buildNdefDiscoveryIntent(uidBytes, routineJson)

        // Simulate Android dispatching NDEF_DISCOVERED while TapNC is minimized in the background
        val activityController = Robolectric.buildActivity(NfcTapTrampolineActivity::class.java, ndefIntent)
            .create()
        val trampoline = activityController.get()

        // Wait briefly for the async Dispatchers.IO tag inspection + dispatch to complete
        val deadline = System.currentTimeMillis() + 3000L
        var startedServiceIntent: Intent? = null
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            startedServiceIntent = shadowApp.nextStartedService
            if (startedServiceIntent != null && trampoline.isFinishing) break
            Thread.sleep(25)
        }

        // 1. Trampoline must exit immediately without opening MainActivity
        assertTrue("Trampoline Activity should finish immediately after handing off to FGS", trampoline.isFinishing)
        assertNull("MainActivity must NOT be opened for a trusted background tag", shadowApp.nextStartedActivity)

        // 2. Foreground Service must be started with ONLY an opaque UUID job token (zero secrets/payloads in extras)
        assertNotNull("Expected TapNcExecutionService to be started", startedServiceIntent)
        assertEquals(TapNcExecutionService::class.java.name, startedServiceIntent!!.component?.className)
        val jobId = startedServiceIntent.getStringExtra("com.aistudio.tapflow.qkznvx.extra.JOB_ID")
        assertTrue("Expected valid UUID job token", BackgroundRoutineRunner.isValidJobToken(jobId))
        assertFalse(
            "Service intent extras must not leak raw routine JSON",
            startedServiceIntent.extras?.toString().orEmpty().contains("Quiet Media")
        )

        // 3. Drive TapNcExecutionService lifecycle and verify foreground promotion + actual execution + log persistence
        val serviceController = Robolectric.buildService(TapNcExecutionService::class.java, startedServiceIntent)
            .create()
            .startCommand(0, 1)
        val service = serviceController.get()
        val shadowService = Shadows.shadowOf(service)

        assertNotNull(
            "TapNcExecutionService must promote itself to foreground with a notification",
            shadowService.lastForegroundNotification
        )

        // Wait for the coroutine job inside TapNcExecutionService to finish & persist the execution log
        val repo = LocalTapFlowRepository.getInstance(app)
        var loggedSuccess = false
        val execDeadline = System.currentTimeMillis() + 3000L
        while (System.currentTimeMillis() < execDeadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val logs = repo.observeExecutionLogs().first()
            if (logs.any {
                    it.routineName == "Night Quiet" &&
                        it.triggerSource == TriggerSource.NFC_TAP.name &&
                        it.status == ExecutionStatus.SUCCESS.name
                }
            ) {
                loggedSuccess = true
                break
            }
            Thread.sleep(25)
        }

        assertTrue("Expected foreground service to execute routine and record NFC_TAP SUCCESS log", loggedSuccess)
    }

    @Test
    fun untrustedStickerPausedEvenWhenBackgroundAndLockScreenAreActive() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.clearStartedServices()

        val prefs = TagRuntimePrefs(app)
        prefs.setLocalOfflineMode(true)
        prefs.setSilentTapMode(true)

        val keyguard = app.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(keyguard).setKeyguardLocked(true)

        // Sticker UID was NEVER written or trusted by this user
        val unknownUid = byteArrayOf(0x04, 0x99.toByte(), 0x88.toByte(), 0x77, 0x66, 0x55, 0x44)
        val untrustedJson = """{"v":1,"n":"Suspicious Tag","a":[{"t":"vol","l":"Max Vol","u":"media:100"}]}"""
        val intent = buildNdefDiscoveryIntent(unknownUid, untrustedJson)

        val outcome = NfcBackgroundDispatcher.dispatch(app, intent)
        assertTrue(
            "Untrusted tag must NEVER auto-execute in background or lock screen",
            outcome is NfcDispatchOutcome.RequiresInteractiveUi
        )
        assertEquals("untrusted_tag", (outcome as NfcDispatchOutcome.RequiresInteractiveUi).reason)
        assertNull("Foreground service must NOT start for untrusted sticker", shadowApp.nextStartedService)
    }

    @Test
    fun trustedStickerDispatchesToForegroundServiceWhenScreenIsLocked() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.clearStartedServices()

        val prefs = TagRuntimePrefs(app)
        prefs.setLocalOfflineMode(true)
        prefs.setSilentTapMode(true)
        prefs.setMuteTapFeedback(true)

        val keyguard = app.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(keyguard).setKeyguardLocked(true)

        val trustedUid = byteArrayOf(0x04, 0x55, 0x44, 0x33, 0x22, 0x11, 0x09)
        val uidHex = Ntag215PayloadCodec.formatUidHex(trustedUid)
        val routineJson = """{"v":1,"n":"Lockscreen Dim","a":[{"t":"vol","l":"Low Vol","u":"media:10"}]}"""
        prefs.trustGuestTag(uidHex, routineJson)

        val intent = buildNdefDiscoveryIntent(trustedUid, routineJson)
        val outcome = NfcBackgroundDispatcher.dispatch(app, intent)

        assertTrue(
            "Trusted sticker should dispatch immediately to Foreground Service while locked",
            outcome is NfcDispatchOutcome.DispatchedToForegroundService
        )
        val started = shadowApp.nextStartedService
        assertNotNull("Expected TapNcExecutionService to be started while locked", started)
        assertEquals(TapNcExecutionService::class.java.name, started!!.component?.className)
    }
}
