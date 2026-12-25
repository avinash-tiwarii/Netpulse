package com.netpulse.monitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.TrafficStats
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper

class NetMonitorService : Service() {

    companion object {
        const val CHANNEL_ID = "netpulse_live_banner"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.netpulse.monitor.ACTION_STOP"

        private const val SPEED_TICK_MS = 1000L
        private const val APP_POLL_EVERY_TICKS = 3
        private const val ACTIVE_WINDOW_MS = 60_000L

        fun start(context: Context) {
            val intent = Intent(context, NetMonitorService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, NetMonitorService::class.java)
            context.stopService(intent)
        }
    }

    private lateinit var statsHelper: NetworkStatsHelper
    private lateinit var notificationManager: NotificationManager
    private lateinit var workerThread: HandlerThread
    private lateinit var workerHandler: Handler
    private val mainHandler = Handler(Looper.getMainLooper())

    private var prevRxBytes: Long = -1L
    private var prevTxBytes: Long = -1L
    private var prevTimestampMs: Long = 0L
    private var tickCount: Int = 0

    // Tracks per-UID cumulative bytes from the previous poll to compute live deltas
    private val previousUidTotals = HashMap<Int, Long>()
    private val recentActiveUids = HashMap<Int, Pair<Long, Long>>() // uid -> (deltaBytes, lastActiveMs)
    private var cachedTodayMap: Map<Int, Pair<Long, Long>> = emptyMap()

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!MonitorStore.isRunning) return
            try {
                sampleAndPublish()
            } catch (_: Exception) {
            }
            workerHandler.postDelayed(this, SPEED_TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        statsHelper = NetworkStatsHelper(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()

        workerThread = HandlerThread("NetPulseWorker").apply { start() }
        workerHandler = Handler(workerThread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            getSharedPreferences(MonitorStore.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(MonitorStore.KEY_MONITOR_ENABLED, false)
                .apply()
            stopSelf()
            return START_NOT_STICKY
        }

        val initialNotif = buildNotification(
            downSpeed = 0L,
            upSpeed = 0L,
            networkLabel = statsHelper.getActiveNetworkLabel(),
            activeApps = emptyList(),
            hasUsagePerm = statsHelper.hasUsageAccessPermission()
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                initialNotif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotif)
        }

        if (!MonitorStore.isRunning) {
            MonitorStore.isRunning = true
            prevRxBytes = safeTrafficBytes(TrafficStats.getTotalRxBytes())
            prevTxBytes = safeTrafficBytes(TrafficStats.getTotalTxBytes())
            prevTimestampMs = System.currentTimeMillis()
            tickCount = 0
            workerHandler.removeCallbacks(pollRunnable)
            workerHandler.post(pollRunnable)
        }

        return START_STICKY
    }

    override fun onDestroy() {
        MonitorStore.isRunning = false
        workerHandler.removeCallbacks(pollRunnable)
        workerThread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun sampleAndPublish() {
        val now = System.currentTimeMillis()
        val curRx = safeTrafficBytes(TrafficStats.getTotalRxBytes())
        val curTx = safeTrafficBytes(TrafficStats.getTotalTxBytes())
        val elapsedMs = (now - prevTimestampMs).coerceAtLeast(250L)

        val downBps = if (prevRxBytes >= 0L && curRx >= prevRxBytes) {
            ((curRx - prevRxBytes) * 1000L) / elapsedMs
        } else 0L

        val upBps = if (prevTxBytes >= 0L && curTx >= prevTxBytes) {
            ((curTx - prevTxBytes) * 1000L) / elapsedMs
        } else 0L

        prevRxBytes = curRx
        prevTxBytes = curTx
        prevTimestampMs = now

        val hasUsagePerm = statsHelper.hasUsageAccessPermission()
        val hideSystem = getSharedPreferences(MonitorStore.PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(MonitorStore.KEY_HIDE_SYSTEM, false)

        if (hasUsagePerm && (tickCount % APP_POLL_EVERY_TICKS == 0)) {
            val todayTotals = statsHelper.queryTodayUidTotals()
            cachedTodayMap = todayTotals

            val isFirstSample = previousUidTotals.isEmpty()
            for ((uid, pair) in todayTotals) {
                val totalNow = pair.first + pair.second
                val prev = previousUidTotals[uid]
                if (!isFirstSample && prev != null && totalNow > prev) {
                    val delta = totalNow - prev
                    val existing = recentActiveUids[uid]
                    val accumulatedDelta = if (existing != null && (now - existing.second) <= ACTIVE_WINDOW_MS) {
                        existing.first + delta
                    } else {
                        delta
                    }
                    recentActiveUids[uid] = Pair(accumulatedDelta, now)
                }
                previousUidTotals[uid] = totalNow
            }

            // Expire apps that have not transferred data within the active window
            val iter = recentActiveUids.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (now - entry.value.second > ACTIVE_WINDOW_MS) {
                    iter.remove()
                }
            }
        }
        tickCount++

        val allItems = cachedTodayMap.map { (uid, pair) ->
            val recent = recentActiveUids[uid]
            statsHelper.resolveAppItem(
                uid = uid,
                wifiBytes = pair.first,
                mobileBytes = pair.second,
                recentDeltaBytes = recent?.first ?: 0L,
                lastActiveTimeMs = recent?.second ?: 0L
            )
        }.filter { !hideSystem || !it.isSystemApp }

        val activeApps = allItems
            .filter { it.recentDeltaBytes > 0L && (now - it.lastActiveTimeMs) <= ACTIVE_WINDOW_MS }
            .sortedByDescending { it.recentDeltaBytes }

        val topToday = allItems
            .sortedByDescending { it.todayTotalBytes }
            .take(30)

        val netLabel = statsHelper.getActiveNetworkLabel()

        val snapshot = LiveSnapshot(
            downBytesPerSec = downBps,
            upBytesPerSec = upBps,
            networkLabel = netLabel,
            activeApps = activeApps,
            topTodayApps = topToday,
            updatedAtMs = now,
            hasUsagePermission = hasUsagePerm
        )

        val notif = buildNotification(downBps, upBps, netLabel, activeApps, hasUsagePerm)
        notificationManager.notify(NOTIFICATION_ID, notif)

        mainHandler.post {
            MonitorStore.publish(snapshot)
        }
    }

    private fun buildNotification(
        downSpeed: Long,
        upSpeed: Long,
        networkLabel: String,
        activeApps: List<AppTrafficItem>,
        hasUsagePerm: Boolean
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, NetMonitorService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val speedHeader = "↓ ${NetworkStatsHelper.formatSpeed(downSpeed)}  ↑ ${NetworkStatsHelper.formatSpeed(upSpeed)}  •  $networkLabel"

        val shortLine = when {
            !hasUsagePerm -> "Grant Usage Access in NetPulse to see active app names"
            activeApps.isEmpty() -> "No active app spike in last 60s"
            else -> {
                val names = activeApps.take(3).joinToString(", ") { it.appName }
                val extra = if (activeApps.size > 3) " +${activeApps.size - 3}" else ""
                "Using net: $names$extra"
            }
        }

        val expandedText = if (!hasUsagePerm) {
            "Tap to open NetPulse and enable Usage Access so the banner can name active apps."
        } else if (activeApps.isEmpty()) {
            "Monitoring $networkLabel traffic. Active apps will appear here as Android reports per-app data."
        } else {
            activeApps.take(5).joinToString("\n") { item ->
                "• ${item.appName} (+${NetworkStatsHelper.formatBytes(item.recentDeltaBytes)} recent)"
            }
        }

        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_net_pulse),
            "Stop",
            stopPending
        ).build()

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_net_pulse)
            .setContentTitle(speedHeader)
            .setContentText(shortLine)
            .setStyle(Notification.BigTextStyle().bigText(expandedText))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(openPending)
            .addAction(stopAction)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun safeTrafficBytes(value: Long): Long {
        return if (value == TrafficStats.UNSUPPORTED.toLong() || value < 0L) 0L else value
    }
}
