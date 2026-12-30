package com.example

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.automation.BackgroundRoutineRunner
import com.example.automation.RoutineShortcutManager
import com.example.automation.TagRuntimePrefs
import com.example.data.TriggerSource
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android Quick Settings Tile that runs the user's pinned TapNC routine directly from the
 * notification shade in the background via [BackgroundRoutineRunner], so collapsing the shade
 * never cancels Kasa/Tapo retries or Wait Delay steps.
 *
 * Uses only the standard system-bound [android.Manifest.permission.BIND_QUICK_SETTINGS_TILE]
 * and loads routines exclusively from the user's own saved store.
 */
class TapNcQuickTileService : TileService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val isRunning = AtomicBoolean(false)

    override fun onStartListening() {
        super.onStartListening()
        refreshTileVisuals(running = isRunning.get())
    }

    override fun onClick() {
        super.onClick()
        val appCtx = applicationContext
        val prefs = TagRuntimePrefs(appCtx)
        val routineId = prefs.getQuickTileRoutineId()

        if (!RoutineShortcutManager.isValidRoutineId(routineId)) {
            BackgroundRoutineRunner.showBriefToast(
                appCtx,
                "Open TapNC and tap the Quick Tile icon on any scene to pin it."
            )
            refreshTileVisuals(running = false)
            return
        }

        if (!isRunning.compareAndSet(false, true)) {
            return
        }

        refreshTileVisuals(running = true)

        val enqueued = BackgroundRoutineRunner.enqueueSavedRoutine(
            context = appCtx,
            routineId = routineId!!,
            triggerSource = TriggerSource.QUICK_TILE,
            onComplete = { _, _ ->
                isRunning.set(false)
                mainHandler.post {
                    runCatching { refreshTileVisuals(running = false) }
                }
            }
        )
        if (!enqueued) {
            isRunning.set(false)
            refreshTileVisuals(running = false)
        }
    }

    private fun refreshTileVisuals(running: Boolean) {
        val tile = qsTile ?: return
        val prefs = TagRuntimePrefs(applicationContext)
        val routineId = prefs.getQuickTileRoutineId()
        val routineName = prefs.getQuickTileRoutineName().orEmpty().ifBlank { "TapNC Scene" }

        tile.label = if (routineId != null) routineName.take(24) else "TapNC"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                routineId == null -> "Pin a scene"
                running -> "Running…"
                else -> "Tap to run"
            }
        }
        tile.state = when {
            routineId == null -> Tile.STATE_INACTIVE
            running -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.updateTile()
    }
}
