package com.excalidraw.spenlab

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock

/**
 * Method 4 Exported Receiver:
 * Allows MacroDroid, Tasker, Good Lock Routines+, or ADB to trigger S Pen Lab
 * via action `com.excalidraw.spenlab.ACTION_AUTOMATION_TRIGGER`.
 */
class AutomationTriggerReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_AUTOMATION_TRIGGER = "com.excalidraw.spenlab.ACTION_AUTOMATION_TRIGGER"
        const val EXTRA_SOURCE = "source"
    }

    override fun onReceive(context: Context, intent: Intent) {
        LabEventStore.init(context)
        val uptime = SystemClock.elapsedRealtime()
        val source = intent.getStringExtra(EXTRA_SOURCE) ?: "External Automation"
        LabEventStore.log(
            EventCategory.METHOD4_AUTOMATION,
            "Nhận Automation Trigger từ: $source",
            "action=${intent.action}"
        )

        val target = LabEventStore.state.value.launchTarget
        val launchIntent = if (target == LaunchTarget.EXCALIDRAW_CLONE) {
            val pkg = LabEventStore.findExcalidrawPackage(context)
            pkg?.let { context.packageManager.getLaunchIntentForPackage(it) }
                ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT) }
        } else {
            null
        } ?: Intent(context, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
            putExtra(SPenMonitorService.EXTRA_TRIGGER_SOURCE, "Cách 4 (Automation: $source)")
            putExtra(SPenMonitorService.EXTRA_TRIGGER_DETAIL, "Via BroadcastReceiver")
            putExtra(SPenMonitorService.EXTRA_EVENT_UPTIME_MS, uptime)
        }

        runCatching { context.startActivity(launchIntent) }
            .onFailure { err ->
                LabEventStore.log(
                    EventCategory.METHOD4_AUTOMATION,
                    "Automation startActivity bị chặn",
                    err.localizedMessage ?: err.toString()
                )
            }
    }
}
