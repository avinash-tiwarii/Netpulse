package com.netpulse.monitor

import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Process
import java.util.Calendar
import java.util.Locale

class NetworkStatsHelper(private val context: Context) {

    private val networkStatsManager =
        context.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val packageManager = context.packageManager

    private data class UidInfo(
        val appName: String,
        val packageName: String?,
        val isSystemApp: Boolean
    )

    private val uidInfoCache = HashMap<Int, UidInfo>()

    fun hasUsageAccessPermission(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun getActiveNetworkLabel(): String {
        val network = connectivityManager.activeNetwork ?: return "Offline"
        val caps = connectivityManager.getNetworkCapabilities(network) ?: return "Offline"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "Online"
        }
    }

    /**
     * Queries today's cumulative bytes per UID across both Wi-Fi and Mobile networks.
     * Returns Map<uid, Pair<wifiBytes, mobileBytes>>.
     */
    fun queryTodayUidTotals(): Map<Int, Pair<Long, Long>> {
        val now = System.currentTimeMillis()
        val startOfDay = getStartOfTodayMs()

        val wifiMap = queryNetworkType(ConnectivityManager.TYPE_WIFI, startOfDay, now)
        val mobileMap = queryNetworkType(ConnectivityManager.TYPE_MOBILE, startOfDay, now)

        val allUids = HashSet<Int>(wifiMap.size + mobileMap.size)
        allUids.addAll(wifiMap.keys)
        allUids.addAll(mobileMap.keys)

        val merged = HashMap<Int, Pair<Long, Long>>(allUids.size)
        for (uid in allUids) {
            val wifi = wifiMap[uid] ?: 0L
            val mobile = mobileMap[uid] ?: 0L
            if (wifi + mobile > 0L) {
                merged[uid] = Pair(wifi, mobile)
            }
        }
        return merged
    }

    @Suppress("DEPRECATION")
    private fun queryNetworkType(networkType: Int, startMs: Long, endMs: Long): Map<Int, Long> {
        val totals = HashMap<Int, Long>()
        var stats: NetworkStats? = null
        try {
            // Passing null subscriberId works on Android 10+ for both Wi-Fi and Mobile
            // without requiring READ_PHONE_STATE.
            stats = networkStatsManager.querySummary(networkType, null, startMs, endMs)
            val bucket = NetworkStats.Bucket()
            while (stats.hasNextBucket()) {
                stats.getNextBucket(bucket)
                val uid = bucket.uid
                val bytes = bucket.rxBytes + bucket.txBytes
                if (bytes > 0L) {
                    totals[uid] = (totals[uid] ?: 0L) + bytes
                }
            }
        } catch (_: SecurityException) {
            // Permission not granted yet
        } catch (_: Exception) {
            // Ignore transient OS query failures
        } finally {
            try {
                stats?.close()
            } catch (_: Exception) {
            }
        }
        return totals
    }

    fun resolveAppItem(
        uid: Int,
        wifiBytes: Long,
        mobileBytes: Long,
        recentDeltaBytes: Long,
        lastActiveTimeMs: Long
    ): AppTrafficItem {
        val info = getUidInfo(uid)
        return AppTrafficItem(
            uid = uid,
            appName = info.appName,
            packageName = info.packageName,
            todayWifiBytes = wifiBytes,
            todayMobileBytes = mobileBytes,
            recentDeltaBytes = recentDeltaBytes,
            lastActiveTimeMs = lastActiveTimeMs,
            isSystemApp = info.isSystemApp
        )
    }

    private fun getUidInfo(uid: Int): UidInfo {
        uidInfoCache[uid]?.let { return it }

        val special = when (uid) {
            NetworkStats.Bucket.UID_REMOVED -> UidInfo("Removed Apps", null, true)
            NetworkStats.Bucket.UID_TETHERING -> UidInfo("Hotspot / Tethering", null, true)
            1000 -> UidInfo("Android System", "android", true)
            0 -> UidInfo("OS / Kernel", null, true)
            else -> null
        }
        if (special != null) {
            uidInfoCache[uid] = special
            return special
        }

        val packages = packageManager.getPackagesForUid(uid)
        if (!packages.isNullOrEmpty()) {
            val pkg = packages[0]
            try {
                val appInfo = packageManager.getApplicationInfo(pkg, 0)
                val label = packageManager.getApplicationLabel(appInfo)?.toString()?.trim()
                    .orEmpty().ifEmpty { pkg }
                val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                val displayName = if (packages.size > 1) "$label (+${packages.size - 1})" else label
                val resolved = UidInfo(displayName, pkg, isSystem)
                uidInfoCache[uid] = resolved
                return resolved
            } catch (_: PackageManager.NameNotFoundException) {
                val fallback = UidInfo(pkg, pkg, false)
                uidInfoCache[uid] = fallback
                return fallback
            }
        }

        val unknown = UidInfo("System UID $uid", null, true)
        uidInfoCache[uid] = unknown
        return unknown
    }

    private fun getStartOfTodayMs(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    companion object {
        fun formatSpeed(bytesPerSec: Long): String {
            return "${formatBytes(bytesPerSec)}/s"
        }

        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
            val gb = mb / 1024.0
            return String.format(Locale.US, "%.2f GB", gb)
        }
    }
}
