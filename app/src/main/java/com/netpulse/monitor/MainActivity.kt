package com.netpulse.monitor

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var statsHelper: NetworkStatsHelper

    private lateinit var statusPill: TextView
    private lateinit var downSpeedText: TextView
    private lateinit var upSpeedText: TextView
    private lateinit var networkTypeText: TextView
    private lateinit var activeBannerPreview: TextView
    private lateinit var toggleServiceBtn: Button
    private lateinit var permissionCard: LinearLayout
    private lateinit var activeListContainer: LinearLayout
    private lateinit var todayListContainer: LinearLayout
    private lateinit var hideSystemCheck: CheckBox
    private lateinit var bootStartCheck: CheckBox

    private val snapshotListener: (LiveSnapshot) -> Unit = { snapshot ->
        runOnUiThread { renderSnapshot(snapshot) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        statsHelper = NetworkStatsHelper(this)
        setContentView(buildRootView())
        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        MonitorStore.addListener(snapshotListener)
        refreshPermissionBanner()
        updateToggleButton()
    }

    override fun onPause() {
        MonitorStore.removeListener(snapshotListener)
        super.onPause()
    }

    private fun buildRootView(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0D1117"))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(28))
        }
        scroll.addView(root)

        // Header row
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "NetPulse"
            textSize = 24f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#F0F6FC"))
        })
        titleCol.addView(TextView(this).apply {
            text = "Live internet & active app monitor"
            textSize = 13f
            setTextColor(Color.parseColor("#8B949E"))
        })
        headerRow.addView(titleCol)

        statusPill = TextView(this).apply {
            text = "STOPPED"
            textSize = 11f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#F0F6FC"))
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = pillDrawable("#30363D")
        }
        headerRow.addView(statusPill)
        root.addView(headerRow)

        // Permission warning card (shown only when Usage Access is missing)
        permissionCard = cardLayout("#2B1F10", "#F59E0B").apply {
            layoutParams = marginTopParams(14)
        }
        permissionCard.addView(TextView(this).apply {
            text = "Usage Access Required"
            textSize = 15f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#FBBF24"))
        })
        permissionCard.addView(TextView(this).apply {
            text = "Android requires Usage Access so NetPulse can identify which apps are consuming Wi-Fi or mobile data."
            textSize = 13f
            setTextColor(Color.parseColor("#E5E7EB"))
            setPadding(0, dp(4), 0, dp(10))
        })
        permissionCard.addView(styledButton("Grant Usage Access", "#F59E0B", "#111827") {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        })
        root.addView(permissionCard)

        // Live Speed + Banner Preview Card
        val speedCard = cardLayout("#161B22", "#30363D").apply {
            layoutParams = marginTopParams(14)
        }

        networkTypeText = TextView(this).apply {
            text = "Network: Checking..."
            textSize = 12f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
        }
        speedCard.addView(networkTypeText)

        val speedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(10))
        }
        downSpeedText = TextView(this).apply {
            text = "↓ 0 B/s"
            textSize = 22f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#34D399"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        upSpeedText = TextView(this).apply {
            text = "↑ 0 B/s"
            textSize = 22f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        speedRow.addView(downSpeedText)
        speedRow.addView(upSpeedText)
        speedCard.addView(speedRow)

        activeBannerPreview = TextView(this).apply {
            text = "Banner: Waiting for active monitor..."
            textSize = 13f
            setTextColor(Color.parseColor("#C9D1D9"))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = cardDrawable("#0D1117", "#21262D", 8)
        }
        speedCard.addView(activeBannerPreview)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        toggleServiceBtn = styledButton("Start Live Banner", "#238636", "#FFFFFF") {
            toggleMonitoring()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnRow.addView(toggleServiceBtn)

        val batteryBtn = styledButton("Battery Settings", "#21262D", "#C9D1D9") {
            openBatterySettings()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        }
        btnRow.addView(batteryBtn)
        speedCard.addView(btnRow)
        root.addView(speedCard)

        // Preferences row
        val prefs = getSharedPreferences(MonitorStore.PREFS_NAME, Context.MODE_PRIVATE)
        val prefsCard = cardLayout("#161B22", "#30363D").apply {
            layoutParams = marginTopParams(12)
        }
        hideSystemCheck = CheckBox(this).apply {
            text = "Hide system / OS UIDs"
            setTextColor(Color.parseColor("#C9D1D9"))
            isChecked = prefs.getBoolean(MonitorStore.KEY_HIDE_SYSTEM, false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(MonitorStore.KEY_HIDE_SYSTEM, checked).apply()
            }
        }
        bootStartCheck = CheckBox(this).apply {
            text = "Auto-start notification banner on boot"
            setTextColor(Color.parseColor("#C9D1D9"))
            isChecked = prefs.getBoolean(MonitorStore.KEY_START_ON_BOOT, true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(MonitorStore.KEY_START_ON_BOOT, checked).apply()
            }
        }
        prefsCard.addView(hideSystemCheck)
        prefsCard.addView(bootStartCheck)
        root.addView(prefsCard)

        // Active Apps Now Section
        root.addView(sectionHeader("Active Now (Last 60s)"))
        activeListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(activeListContainer)

        // Today's Top Usage Section
        root.addView(sectionHeader("Today's Per-App Usage (Tap App for Info)"))
        todayListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(todayListContainer)

        return scroll
    }

    private fun toggleMonitoring() {
        val prefs = getSharedPreferences(MonitorStore.PREFS_NAME, Context.MODE_PRIVATE)
        if (MonitorStore.isRunning) {
            prefs.edit().putBoolean(MonitorStore.KEY_MONITOR_ENABLED, false).apply()
            NetMonitorService.stop(this)
            Toast.makeText(this, "NetPulse banner stopped", Toast.LENGTH_SHORT).show()
        } else {
            if (!statsHelper.hasUsageAccessPermission()) {
                Toast.makeText(
                    this,
                    "Starting speed banner. Grant Usage Access to see app names.",
                    Toast.LENGTH_LONG
                ).show()
            }
            prefs.edit().putBoolean(MonitorStore.KEY_MONITOR_ENABLED, true).apply()
            NetMonitorService.start(this)
        }
        toggleServiceBtn.postDelayed({ updateToggleButton() }, 250L)
    }

    private fun updateToggleButton() {
        if (MonitorStore.isRunning) {
            statusPill.text = "LIVE"
            statusPill.background = pillDrawable("#1F6FEB")
            toggleServiceBtn.text = "Stop Live Banner"
            toggleServiceBtn.background = cardDrawable("#DA3633", "#DA3633", 8)
        } else {
            statusPill.text = "STOPPED"
            statusPill.background = pillDrawable("#30363D")
            toggleServiceBtn.text = "Start Live Banner"
            toggleServiceBtn.background = cardDrawable("#238636", "#238636", 8)
        }
    }

    private fun refreshPermissionBanner() {
        permissionCard.visibility =
            if (statsHelper.hasUsageAccessPermission()) View.GONE else View.VISIBLE
    }

    private fun renderSnapshot(snapshot: LiveSnapshot) {
        updateToggleButton()
        refreshPermissionBanner()

        networkTypeText.text = "Network: ${snapshot.networkLabel}"
        downSpeedText.text = "↓ ${NetworkStatsHelper.formatSpeed(snapshot.downBytesPerSec)}"
        upSpeedText.text = "↑ ${NetworkStatsHelper.formatSpeed(snapshot.upBytesPerSec)}"

        activeBannerPreview.text = when {
            !MonitorStore.isRunning -> "Banner: Stopped. Tap 'Start Live Banner' above."
            !snapshot.hasUsagePermission -> "Banner: Speed only (grant Usage Access for app names)"
            snapshot.activeApps.isEmpty() -> "Banner: Idle — no app data spike in last 60s"
            else -> {
                val names = snapshot.activeApps.take(3).joinToString(", ") { it.appName }
                "Banner: Using net → $names"
            }
        }

        activeListContainer.removeAllViews()
        if (snapshot.activeApps.isEmpty()) {
            activeListContainer.addView(emptyHint("No app activity detected in the last 60 seconds."))
        } else {
            for (item in snapshot.activeApps.take(10)) {
                activeListContainer.addView(buildAppRow(item, highlightActive = true))
            }
        }

        todayListContainer.removeAllViews()
        if (snapshot.topTodayApps.isEmpty()) {
            todayListContainer.addView(
                emptyHint(
                    if (snapshot.hasUsagePermission) "Start monitoring to load today's per-app breakdown."
                    else "Grant Usage Access above to list per-app Wi-Fi and Mobile totals."
                )
            )
        } else {
            for (item in snapshot.topTodayApps) {
                todayListContainer.addView(buildAppRow(item, highlightActive = false))
            }
        }
    }

    private fun buildAppRow(item: AppTrafficItem, highlightActive: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = cardDrawable(
                if (highlightActive) "#13232C" else "#161B22",
                if (highlightActive) "#38BDF8" else "#21262D",
                10
            )
            layoutParams = marginTopParams(8)
            isClickable = item.packageName != null
            if (item.packageName != null) {
                setOnClickListener { openAppDetails(item.packageName) }
            }
        }

        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        left.addView(TextView(this).apply {
            text = item.appName
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#F0F6FC"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        left.addView(TextView(this).apply {
            text = "Wi-Fi ${NetworkStatsHelper.formatBytes(item.todayWifiBytes)} • Mobile ${NetworkStatsHelper.formatBytes(item.todayMobileBytes)}"
            textSize = 12f
            setTextColor(Color.parseColor("#8B949E"))
        })
        row.addView(left)

        val right = TextView(this).apply {
            text = if (highlightActive) {
                "+${NetworkStatsHelper.formatBytes(item.recentDeltaBytes)}"
            } else {
                NetworkStatsHelper.formatBytes(item.todayTotalBytes)
            }
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(
                Color.parseColor(if (highlightActive) "#34D399" else "#C9D1D9")
            )
            setPadding(dp(8), 0, 0, 0)
        }
        row.addView(right)

        return row
    }

    private fun openAppDetails(pkg: String) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$pkg")
            }
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Exception) {
            openAppDetails(packageName)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }
    }

    private fun sectionHeader(title: String): TextView {
        return TextView(this).apply {
            text = title
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#8B949E"))
            setPadding(dp(2), dp(18), 0, dp(4))
        }
    }

    private fun emptyHint(msg: String): TextView {
        return TextView(this).apply {
            text = msg
            textSize = 13f
            setTextColor(Color.parseColor("#6E7681"))
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
    }

    private fun cardLayout(fillHex: String, strokeHex: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = cardDrawable(fillHex, strokeHex, 12)
        }
    }

    private fun styledButton(label: String, bgHex: String, textHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor(textHex))
            background = cardDrawable(bgHex, bgHex, 8)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener { onClick() }
        }
    }

    private fun cardDrawable(fillHex: String, strokeHex: String, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
            cornerRadius = dp(radiusDp).toFloat()
        }
    }

    private fun pillDrawable(fillHex: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(20).toFloat()
        }
    }

    private fun marginTopParams(topDp: Int): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(topDp) }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }
}
