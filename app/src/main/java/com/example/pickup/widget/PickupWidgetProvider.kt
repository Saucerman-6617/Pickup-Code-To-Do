package com.example.pickup.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import com.example.pickup.data.PickupRepository
import com.example.pickup.data.WidgetConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PickupWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_MARK_TAKEN = "com.example.pickup.action.MARK_TAKEN"
        const val ACTION_REFRESH = "com.example.pickup.action.REFRESH"
        const val EXTRA_ITEM_ID = "extra_item_id"
        const val EXTRA_APPWIDGET_ID = "extra_appwidget_id"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id -> WidgetRefresher.render(context, manager, id) }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        WidgetRefresher.render(context, manager, appWidgetId)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_MARK_TAKEN -> {
                val itemId = intent.getLongExtra(EXTRA_ITEM_ID, -1L)
                if (itemId > 0) {
                    val pending = goAsync()
                    scope.launch {
                        try {
                            PickupRepository.markTaken(context.applicationContext, itemId)
                        } finally {
                            pending.finish()
                        }
                    }
                }
            }

            ACTION_REFRESH -> WidgetRefresher.refresh(context.applicationContext)

            AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED -> {
                val id = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID
                )
                if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    WidgetRefresher.render(context.applicationContext, AppWidgetManager.getInstance(context), id)
                }
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { WidgetConfig.delete(context, it) }
    }
}
