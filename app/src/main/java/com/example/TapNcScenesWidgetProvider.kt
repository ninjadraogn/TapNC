package com.example

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.example.automation.RoutineShortcutManager
import com.example.automation.TagRuntimePrefs
import com.example.data.LocalTapFlowRepository
import com.example.data.RoutineDocument

/**
 * Multi-scene Android Home Screen Widget displaying up to 4 favorite / recent TapNC scenes
 * for instant 1-tap control without opening the app or tapping a physical NFC sticker.
 *
 * Security invariants:
 * - Each widget button uses an immutable PendingIntent targeting [RoutineShortcutActivity]
 *   with ONLY a strictly validated opaque routine ID — never raw URLs or credentials.
 */
class TapNcScenesWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (widgetId in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, widgetId)
        }
    }

    companion object {
        private val SLOT_VIEW_IDS = intArrayOf(
            R.id.widget_scene_1,
            R.id.widget_scene_2,
            R.id.widget_scene_3,
            R.id.widget_scene_4
        )

        fun selectWidgetEntries(
            routines: List<RoutineDocument>,
            favoriteIds: Set<String>
        ): List<TagRuntimePrefs.WidgetRoutineEntry> {
            return routines
                .filter { RoutineShortcutManager.isValidRoutineId(it.id) }
                .sortedWith(
                    compareByDescending<RoutineDocument> { it.id in favoriteIds }
                        .thenByDescending { it.updatedAt?.seconds ?: 0L }
                )
                .take(4)
                .map { routine ->
                    TagRuntimePrefs.WidgetRoutineEntry(
                        id = routine.id,
                        name = routine.name.trim().ifBlank { "TapNC Scene" },
                        room = routine.room.trim(),
                        isFavorite = routine.id in favoriteIds
                    )
                }
        }

        fun syncSnapshotAndRefresh(
            context: Context,
            routines: List<RoutineDocument>,
            favoriteIds: Set<String>
        ) {
            val appCtx = context.applicationContext
            val prefs = TagRuntimePrefs(appCtx)
            prefs.saveWidgetRoutinesSnapshot(selectWidgetEntries(routines, favoriteIds))
            refreshAllWidgets(appCtx)
        }

        fun refreshAllWidgets(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                val manager = AppWidgetManager.getInstance(appCtx)
                val ids = manager.getAppWidgetIds(
                    ComponentName(appCtx, TapNcScenesWidgetProvider::class.java)
                )
                for (id in ids) {
                    updateSingleWidget(appCtx, manager, id)
                }
            }
        }

        private fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val appCtx = context.applicationContext
            val prefs = TagRuntimePrefs(appCtx)
            var entries = prefs.loadWidgetRoutinesSnapshot()
            if (entries.isEmpty()) {
                val localRoutines = runCatching {
                    LocalTapFlowRepository.getInstance(appCtx).loadRoutinesSnapshotSync()
                }.getOrDefault(emptyList())
                if (localRoutines.isNotEmpty()) {
                    entries = selectWidgetEntries(localRoutines, prefs.getFavoriteRoutineIds())
                    prefs.saveWidgetRoutinesSnapshot(entries)
                }
            }

            val views = RemoteViews(appCtx.packageName, R.layout.widget_tapnc_scenes)

            // Header "Open" button opens MainActivity
            val openAppIntent = Intent(appCtx, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val openAppPending = PendingIntent.getActivity(
                appCtx,
                9000 + appWidgetId,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_open_app, openAppPending)

            if (entries.isEmpty()) {
                views.setViewVisibility(R.id.widget_empty_hint, View.VISIBLE)
                views.setViewVisibility(R.id.widget_row_top, View.GONE)
                views.setViewVisibility(R.id.widget_row_bottom, View.GONE)
                views.setOnClickPendingIntent(R.id.widget_empty_hint, openAppPending)
            } else {
                views.setViewVisibility(R.id.widget_empty_hint, View.GONE)
                views.setViewVisibility(R.id.widget_row_top, View.VISIBLE)
                views.setViewVisibility(
                    R.id.widget_row_bottom,
                    if (entries.size > 2) View.VISIBLE else View.GONE
                )

                SLOT_VIEW_IDS.forEachIndexed { idx, viewId ->
                    val entry = entries.getOrNull(idx)
                    if (entry != null && RoutineShortcutManager.isValidRoutineId(entry.id)) {
                        views.setViewVisibility(viewId, View.VISIBLE)
                        val label = if (entry.isFavorite) "★ ${entry.name}" else entry.name
                        views.setTextViewText(viewId, label.take(26))

                        val runIntent = Intent(appCtx, RoutineShortcutActivity::class.java).apply {
                            action = RoutineShortcutManager.ACTION_RUN_ROUTINE_SHORTCUT
                            putExtra(RoutineShortcutManager.EXTRA_ROUTINE_ID, entry.id)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                        val runPending = PendingIntent.getActivity(
                            appCtx,
                            (appWidgetId * 10) + idx + 1,
                            runIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                        views.setOnClickPendingIntent(viewId, runPending)
                    } else {
                        views.setViewVisibility(viewId, View.INVISIBLE)
                    }
                }
            }

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
