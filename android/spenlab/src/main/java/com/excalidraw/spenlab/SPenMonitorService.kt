package com.excalidraw.spenlab

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.input.InputManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.InputDevice
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Method 1 Probe Service:
 * Runs a lightweight foreground service that dynamically registers a BroadcastReceiver
 * for `com.samsung.pen.INSERT` (and sibling pen actions) plus an InputDeviceListener.
 * When a detach (`penInsert=false`) arrives, attempts direct BAL-permitted launch (Overlay)
 * and optional FullScreenIntent lockscreen wake.
 */
class SPenMonitorService : Service() {

    companion object {
        const val ACTION_START = "com.excalidraw.spenlab.action.START_MONITOR"
        const val ACTION_STOP = "com.excalidraw.spenlab.action.STOP_MONITOR"
        const val ACTION_SIMULATE_DETACH = "com.excalidraw.spenlab.action.SIMULATE_DETACH"

        const val EXTRA_TRIGGER_SOURCE = "extra_trigger_source"
        const val EXTRA_TRIGGER_DETAIL = "extra_trigger_detail"
        const val EXTRA_EVENT_UPTIME_MS = "extra_event_uptime_ms"

        private const val CHANNEL_MONITOR = "spen_monitor_channel"
        private const val CHANNEL_WAKE = "spen_wake_channel"
        private const val NOTIF_MONITOR_ID = 1001
        private const val NOTIF_WAKE_ID = 1002
    }

    private var receiverRegistered = false
    private var inputManager: InputManager? = null

    private val penBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return
            when (action) {
                Intent.ACTION_SCREEN_OFF -> {
                    LabEventStore.log(EventCategory.SYSTEM, "Màn hình TẮT (SCREEN_OFF)")
                }

                Intent.ACTION_SCREEN_ON -> {
                    LabEventStore.log(EventCategory.SYSTEM, "Màn hình BẬT (SCREEN_ON)")
                }

                else -> {
                    handlePenBroadcast(intent, simulated = false)
                }
            }
        }
    }

    private val inputDeviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) {
            logStylusInputChange("InputDevice ADDED", deviceId)
        }

        override fun onInputDeviceRemoved(deviceId: Int) {
            LabEventStore.log(EventCategory.INPUT_DEVICE, "InputDevice REMOVED", "deviceId=$deviceId")
        }

        override fun onInputDeviceChanged(deviceId: Int) {
            logStylusInputChange("InputDevice CHANGED", deviceId)
        }
    }

    override fun onCreate() {
        super.onCreate()
        LabEventStore.init(this)
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                LabEventStore.log(EventCategory.METHOD1_BROADCAST, "Đã dừng SPenMonitorService")
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_SIMULATE_DETACH -> {
                val fake = Intent("com.samsung.pen.INSERT").apply {
                    putExtra("penInsert", false)
                    putExtra("simulated", true)
                }
                handlePenBroadcast(fake, simulated = true)
                return START_STICKY
            }
        }

        startInForeground()
        registerProbes()
        LabEventStore.setServiceRunning(true)
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterProbes()
        LabEventStore.setServiceRunning(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startInForeground() {
        val notif = buildMonitorNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIF_MONITOR_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIF_MONITOR_ID, notif)
        }
    }

    private fun registerProbes() {
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                SPenBroadcastParser.WATCHED_PEN_ACTIONS.forEach { addAction(it) }
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            ContextCompat.registerReceiver(
                this,
                penBroadcastReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            receiverRegistered = true
            LabEventStore.log(
                EventCategory.METHOD1_BROADCAST,
                "Service ĐANG NGHE S Pen",
                "Actions: ${SPenBroadcastParser.WATCHED_PEN_ACTIONS.joinToString()}"
            )
        }

        if (inputManager == null) {
            inputManager = getSystemService(Context.INPUT_SERVICE) as? InputManager
            inputManager?.registerInputDeviceListener(inputDeviceListener, null)
        }
    }

    private fun unregisterProbes() {
        if (receiverRegistered) {
            runCatching { unregisterReceiver(penBroadcastReceiver) }
            receiverRegistered = false
        }
        inputManager?.unregisterInputDeviceListener(inputDeviceListener)
        inputManager = null
    }

    private fun handlePenBroadcast(intent: Intent, simulated: Boolean) {
        val eventUptime = SystemClock.elapsedRealtime()
        val parsed = SPenBroadcastParser.parseIntent(intent)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val screenOn = pm.isInteractive
        val locked = km.isKeyguardLocked

        LabEventStore.recordPenBroadcast(parsed.slotState)
        val stateLabel = when (parsed.slotState) {
            PenSlotState.DETACHED -> "RÚT BÚT (DETACHED)"
            PenSlotState.INSERTED -> "GẮN BÚT (INSERTED)"
            PenSlotState.UNKNOWN -> "KHÔNG RÕ TRẠNG THÁI"
        }
        val prefix = if (simulated) "[GIẢ LẬP] " else ""
        LabEventStore.log(
            EventCategory.METHOD1_BROADCAST,
            "${prefix}Nhận ${parsed.action} → $stateLabel",
            "screenOn=$screenOn, locked=$locked | extras: ${parsed.extrasDump}"
        )

        updateMonitorNotification()

        val st = LabEventStore.state.value
        if (parsed.slotState == PenSlotState.DETACHED && st.autoLaunchOnDetach) {
            triggerAutoLaunch(
                source = if (simulated) "Cách 1 (Giả lập Broadcast)" else "Cách 1 (Broadcast ${parsed.action})",
                detail = "screenOn=$screenOn, locked=$locked, overlay=${Settings.canDrawOverlays(this)}",
                eventUptimeMs = eventUptime,
                screenOffOrLocked = !screenOn || locked,
                useFsiFallback = st.useFullScreenIntentOnLock,
                target = st.launchTarget
            )
        }
    }

    private fun triggerAutoLaunch(
        source: String,
        detail: String,
        eventUptimeMs: Long,
        screenOffOrLocked: Boolean,
        useFsiFallback: Boolean,
        target: LaunchTarget
    ) {
        val launchIntent = buildTargetLaunchIntent(target, source, detail, eventUptimeMs)

        // Attempt 1: Direct startActivity (works from background when SYSTEM_ALERT_WINDOW is granted)
        val directResult = runCatching { startActivity(launchIntent) }
        if (directResult.isSuccess) {
            LabEventStore.log(
                EventCategory.LAUNCH,
                "Đã gọi startActivity() → $target",
                "overlay=${Settings.canDrawOverlays(this)}, locked/off=$screenOffOrLocked"
            )
        } else {
            LabEventStore.log(
                EventCategory.LAUNCH,
                "startActivity() thất bại (có thể bị BAL chặn)",
                directResult.exceptionOrNull()?.toString() ?: "Unknown error"
            )
        }

        // Attempt 2: Full-Screen Intent notification when screen is off or locked
        if (screenOffOrLocked && useFsiFallback) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val canFsi = if (Build.VERSION.SDK_INT >= 34) nm.canUseFullScreenIntent() else true
            val pi = PendingIntent.getActivity(
                this,
                2001,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val wakeNotif = NotificationCompat.Builder(this, CHANNEL_WAKE)
                .setSmallIcon(R.drawable.ic_spen_lab)
                .setContentTitle("Phát hiện rút S Pen")
                .setContentText("Chạm để mở ngay ($target)")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setAutoCancel(true)
                .setTimeoutAfter(8_000L)
                .setFullScreenIntent(pi, true)
                .build()
            nm.notify(NOTIF_WAKE_ID, wakeNotif)
            LabEventStore.log(
                EventCategory.LAUNCH,
                "Đã gửi FullScreenIntent đánh thức màn hình",
                "canUseFullScreenIntent=$canFsi"
            )
        }
    }

    private fun buildTargetLaunchIntent(
        target: LaunchTarget,
        source: String,
        detail: String,
        eventUptimeMs: Long
    ): Intent {
        if (target == LaunchTarget.EXCALIDRAW_CLONE) {
            val pkg = LabEventStore.findExcalidrawPackage(this)
            if (pkg != null) {
                val exIntent = packageManager.getLaunchIntentForPackage(pkg)
                if (exIntent != null) {
                    exIntent.addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    )
                    return exIntent
                }
            }
            LabEventStore.log(
                EventCategory.SYSTEM,
                "Không tìm thấy Excalidraw Sketch — fallback về S Pen Lab"
            )
        }

        return Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
            putExtra(EXTRA_TRIGGER_SOURCE, source)
            putExtra(EXTRA_TRIGGER_DETAIL, detail)
            putExtra(EXTRA_EVENT_UPTIME_MS, eventUptimeMs)
        }
    }

    private fun logStylusInputChange(kind: String, deviceId: Int) {
        val dev = inputManager?.getInputDevice(deviceId) ?: return
        val hasStylus = (dev.sources and InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS ||
            (dev.sources and InputDevice.SOURCE_BLUETOOTH_STYLUS) == InputDevice.SOURCE_BLUETOOTH_STYLUS
        if (hasStylus) {
            LabEventStore.log(
                EventCategory.INPUT_DEVICE,
                "$kind (Stylus): ${dev.name}",
                "id=$deviceId, sources=0x${dev.sources.toString(16)}"
            )
        }
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val monitorChannel = NotificationChannel(
            CHANNEL_MONITOR,
            "S Pen Monitor (Cách 1)",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Dịch vụ chạy ngầm lắng nghe sự kiện rút bút S Pen"
            setShowBadge(false)
        }
        val wakeChannel = NotificationChannel(
            CHANNEL_WAKE,
            "S Pen Wake Launch",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Đánh thức màn hình khi rút S Pen ở màn hình khóa"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(monitorChannel)
        nm.createNotificationChannel(wakeChannel)
    }

    private fun buildMonitorNotification(): Notification {
        val st = LabEventStore.state.value
        val openPi = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getService(
            this,
            101,
            Intent(this, SPenMonitorService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_spen_lab)
            .setContentTitle("S Pen Lab đang lắng nghe rút bút")
            .setContentText("Đã bắt: ${st.receivedBroadcastCount} sự kiện • Bút: ${st.penSlotState.name}")
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(0, "Dừng", stopPi)
            .build()
    }

    private fun updateMonitorNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_MONITOR_ID, buildMonitorNotification())
    }
}
