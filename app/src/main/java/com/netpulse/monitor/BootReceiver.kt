package com.netpulse.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val prefs = context.getSharedPreferences(MonitorStore.PREFS_NAME, Context.MODE_PRIVATE)
            val enabled = prefs.getBoolean(MonitorStore.KEY_MONITOR_ENABLED, false)
            val startOnBoot = prefs.getBoolean(MonitorStore.KEY_START_ON_BOOT, true)
            if (enabled && startOnBoot) {
                NetMonitorService.start(context)
            }
        }
    }
}
