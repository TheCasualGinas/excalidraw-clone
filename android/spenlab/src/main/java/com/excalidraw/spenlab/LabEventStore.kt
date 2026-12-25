package com.excalidraw.spenlab

import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class EventCategory(val tag: String) {
    METHOD1_BROADCAST("C1:BROADCAST"),
    METHOD2_ROLE_NOTES("C2:NOTES_ROLE"),
    METHOD3_SAMSUNG("C3:SAMSUNG"),
    METHOD4_AUTOMATION("C4:AUTO"),
    LAUNCH("LAUNCH"),
    INPUT_DEVICE("INPUT"),
    SYSTEM("SYS")
}

enum class LaunchTarget {
    SELF_LAB,
    EXCALIDRAW_CLONE
}

data class LabEvent(
    val id: Long,
    val timeText: String,
    val category: EventCategory,
    val title: String,
    val detail: String
)

data class LaunchBanner(
    val source: String,
    val detail: String,
    val latencyMs: Long?,
    val timestampText: String
)

data class LabState(
    val isServiceRunning: Boolean = false,
    val autoLaunchOnDetach: Boolean = true,
    val useFullScreenIntentOnLock: Boolean = true,
    val launchTarget: LaunchTarget = LaunchTarget.SELF_LAB,
    val penSlotState: PenSlotState = PenSlotState.UNKNOWN,
    val receivedBroadcastCount: Int = 0,
    val lastLaunchBanner: LaunchBanner? = null,
    val events: List<LabEvent> = emptyList()
)

object LabEventStore {
    private const val PREFS_NAME = "spen_lab_prefs"
    private const val KEY_AUTO_LAUNCH = "auto_launch"
    private const val KEY_FSI_LOCK = "fsi_lock"
    private const val KEY_TARGET = "launch_target"
    private const val MAX_EVENTS = 120

    private val _state = MutableStateFlow(LabState())
    val state: StateFlow<LabState> = _state.asStateFlow()

    private var nextId = 1L
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val autoLaunch = prefs.getBoolean(KEY_AUTO_LAUNCH, true)
        val fsi = prefs.getBoolean(KEY_FSI_LOCK, true)
        val targetName = prefs.getString(KEY_TARGET, LaunchTarget.SELF_LAB.name)
        val target = runCatching { LaunchTarget.valueOf(targetName ?: "") }
            .getOrDefault(LaunchTarget.SELF_LAB)
        _state.update {
            it.copy(
                autoLaunchOnDetach = autoLaunch,
                useFullScreenIntentOnLock = fsi,
                launchTarget = target
            )
        }
    }

    fun setServiceRunning(running: Boolean) {
        _state.update { it.copy(isServiceRunning = running) }
    }

    fun setAutoLaunchOnDetach(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_LAUNCH, enabled).apply()
        _state.update { it.copy(autoLaunchOnDetach = enabled) }
    }

    fun setUseFullScreenIntentOnLock(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_FSI_LOCK, enabled).apply()
        _state.update { it.copy(useFullScreenIntentOnLock = enabled) }
    }

    fun setLaunchTarget(context: Context, target: LaunchTarget) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_TARGET, target.name).apply()
        _state.update { it.copy(launchTarget = target) }
    }

    fun recordPenBroadcast(slotState: PenSlotState) {
        _state.update {
            it.copy(
                penSlotState = if (slotState != PenSlotState.UNKNOWN) slotState else it.penSlotState,
                receivedBroadcastCount = it.receivedBroadcastCount + 1
            )
        }
    }

    fun setLaunchBanner(source: String, detail: String, latencyMs: Long?) {
        val nowStr = synchronized(timeFormat) { timeFormat.format(Date()) }
        _state.update {
            it.copy(
                lastLaunchBanner = LaunchBanner(
                    source = source,
                    detail = detail,
                    latencyMs = latencyMs,
                    timestampText = nowStr
                )
            )
        }
    }

    fun dismissBanner() {
        _state.update { it.copy(lastLaunchBanner = null) }
    }

    fun log(category: EventCategory, title: String, detail: String = "") {
        val nowStr = synchronized(timeFormat) { timeFormat.format(Date()) }
        val event = LabEvent(
            id = nextId++,
            timeText = nowStr,
            category = category,
            title = title,
            detail = detail
        )
        _state.update { current ->
            val updated = (listOf(event) + current.events).take(MAX_EVENTS)
            current.copy(events = updated)
        }
    }

    fun clearLogs() {
        _state.update { it.copy(events = emptyList(), lastLaunchBanner = null) }
    }

    fun findExcalidrawPackage(context: Context): String? {
        val pm = context.packageManager
        val candidates = listOf("com.excalidraw.android", "com.excalidraw.android.debug")
        return candidates.firstOrNull { pkg ->
            try {
                pm.getLaunchIntentForPackage(pkg) != null
            } catch (_: Exception) {
                false
            }
        }
    }

    fun buildDiagnosticReport(context: Context): String {
        val st = _state.value
        val overlayOk = Settings.canDrawOverlays(context)
        val notifOk = if (Build.VERSION.SDK_INT >= 33) {
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOk = pm.isIgnoringBatteryOptimizations(context.packageName)
        val fsiOk = if (Build.VERSION.SDK_INT >= 34) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.canUseFullScreenIntent()
        } else {
            true
        }
        val (roleAvail, roleHeld) = queryNotesRole(context)
        val excalidrawPkg = findExcalidrawPackage(context) ?: "chưa cài"

        val sb = StringBuilder()
        sb.appendLine("=== S PEN LAUNCH LAB DIAGNOSTIC REPORT ===")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        sb.appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("Build: ${Build.DISPLAY}")
        sb.appendLine("Permissions: Overlay=$overlayOk | Notif=$notifOk | BatteryUnrestricted=$batteryOk | FullScreenIntent=$fsiOk")
        sb.appendLine("Method 2 (ROLE_NOTES): available=$roleAvail | held=$roleHeld")
        sb.appendLine("Method 1 (Service): running=${st.isServiceRunning} | broadcasts=${st.receivedBroadcastCount} | lastPenState=${st.penSlotState}")
        val sh = ShizukuSPenBridge.shizukuState.value
        sb.appendLine("Shizuku: alive=${sh.binderAlive} | perm=${sh.permissionGranted} | uid=${sh.shizukuUid} | bound=${sh.userServiceBound} | watching=${sh.isWatchingEvdev} (${sh.activeEvdevNode})")
        sb.appendLine("Excalidraw Sketch installed: $excalidrawPkg")
        if (sh.lastProbeOutput.isNotBlank()) {
            sb.appendLine(sh.lastProbeOutput.trim())
        }
        sb.appendLine("--- Event Timeline (newest first) ---")
        if (st.events.isEmpty()) {
            sb.appendLine("(Chưa có sự kiện nào)")
        } else {
            for (ev in st.events.take(40)) {
                sb.append("[${ev.timeText}] [${ev.category.tag}] ${ev.title}")
                if (ev.detail.isNotBlank()) sb.append(" — ${ev.detail}")
                sb.appendLine()
            }
        }
        return sb.toString()
    }

    fun queryNotesRole(context: Context): Pair<Boolean, Boolean> {
        if (Build.VERSION.SDK_INT < 34) return false to false
        return try {
            val rm = context.getSystemService(RoleManager::class.java)
            val avail = rm?.isRoleAvailable(RoleManager.ROLE_NOTES) ?: false
            val held = rm?.isRoleHeld(RoleManager.ROLE_NOTES) ?: false
            avail to held
        } catch (_: Exception) {
            false to false
        }
    }
}
