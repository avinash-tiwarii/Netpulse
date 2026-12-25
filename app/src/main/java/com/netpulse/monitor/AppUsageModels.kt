package com.netpulse.monitor

import android.graphics.drawable.Drawable

data class AppTrafficItem(
    val uid: Int,
    val appName: String,
    val packageName: String?,
    val todayWifiBytes: Long,
    val todayMobileBytes: Long,
    val recentDeltaBytes: Long,
    val lastActiveTimeMs: Long,
    val isSystemApp: Boolean
) {
    val todayTotalBytes: Long
        get() = todayWifiBytes + todayMobileBytes
}

data class LiveSnapshot(
    val downBytesPerSec: Long = 0L,
    val upBytesPerSec: Long = 0L,
    val networkLabel: String = "Offline",
    val activeApps: List<AppTrafficItem> = emptyList(),
    val topTodayApps: List<AppTrafficItem> = emptyList(),
    val updatedAtMs: Long = 0L,
    val hasUsagePermission: Boolean = false
)

object MonitorStore {
    const val PREFS_NAME = "netpulse_prefs"
    const val KEY_MONITOR_ENABLED = "monitor_enabled"
    const val KEY_HIDE_SYSTEM = "hide_system_apps"
    const val KEY_START_ON_BOOT = "start_on_boot"

    @Volatile
    var isRunning: Boolean = false

    @Volatile
    var latestSnapshot: LiveSnapshot = LiveSnapshot()

    private val listeners = mutableSetOf<(LiveSnapshot) -> Unit>()

    @Synchronized
    fun addListener(listener: (LiveSnapshot) -> Unit) {
        listeners.add(listener)
        listener(latestSnapshot)
    }

    @Synchronized
    fun removeListener(listener: (LiveSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    @Synchronized
    fun publish(snapshot: LiveSnapshot) {
        latestSnapshot = snapshot
        for (l in listeners) {
            l(snapshot)
        }
    }
}
