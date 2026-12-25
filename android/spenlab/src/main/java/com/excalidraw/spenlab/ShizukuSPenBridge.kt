package com.excalidraw.spenlab

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import rikka.shizuku.Shizuku

data class ShizukuUiState(
    val binderAlive: Boolean = false,
    val permissionGranted: Boolean = false,
    val shizukuUid: Int = -1,
    val userServiceBound: Boolean = false,
    val isWatchingEvdev: Boolean = false,
    val activeEvdevNode: String = "",
    val invertPolarity: Boolean = false,
    val wakeScreenOnDetach: Boolean = true,
    val autoLaunchViaShizuku: Boolean = true,
    val lastProbeOutput: String = ""
)

/**
 * Manages Shizuku binder connection, permission, UserService binding, and instant
 * kernel S Pen detach -> app launch (via shell `am start` — no Root required!).
 */
object ShizukuSPenBridge {

    private const val REQ_CODE_SHIZUKU = 9001

    private val _shizukuState = MutableStateFlow(ShizukuUiState())
    val shizukuState: StateFlow<ShizukuUiState> = _shizukuState.asStateFlow()

    @Volatile private var shellService: ISPenShellService? = null
    @Volatile private var appContext: Context? = null
    private var listenersRegistered = false
    private var lastTriggerUptimeMs = 0L

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
        LabEventStore.log(
            EventCategory.SYSTEM,
            "Shizuku Binder ĐÃ KẾT NỐI",
            "uid=${runCatching { Shizuku.getUid() }.getOrDefault(-1)}"
        )
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        shellService = null
        _shizukuState.update {
            it.copy(
                binderAlive = false,
                userServiceBound = false,
                isWatchingEvdev = false
            )
        }
        LabEventStore.log(EventCategory.SYSTEM, "Shizuku Binder đã ngắt")
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { reqCode, grantResult ->
        if (reqCode == REQ_CODE_SHIZUKU) {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            refreshStatus()
            LabEventStore.log(EventCategory.SYSTEM, "Quyền Shizuku: $granted")
            if (granted) {
                bindUserService()
            }
        }
    }

    private val userServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) {
                shellService = ISPenShellService.Stub.asInterface(binder)
                _shizukuState.update { it.copy(userServiceBound = true) }
                LabEventStore.log(
                    EventCategory.METHOD1_BROADCAST,
                    "Shizuku UserService ĐÃ SẴN SÀNG",
                    "Chạy với quyền shell (UID ${runCatching { Shizuku.getUid() }.getOrDefault(-1)})"
                )
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shellService = null
            _shizukuState.update { it.copy(userServiceBound = false, isWatchingEvdev = false) }
            LabEventStore.log(EventCategory.SYSTEM, "Shizuku UserService đã ngắt")
        }
    }

    private val evdevCallback = object : ISPenCallback.Stub() {
        override fun onPenEvent(devicePath: String?, code: String?, value: String?, rawLine: String?) {
            val c = code.orEmpty()
            val v = value.orEmpty()
            val raw = rawLine.orEmpty()
            val st = _shizukuState.value
            val slot = EvdevPenParser.interpretPenSwitch(c, v, st.invertPolarity)

            LabEventStore.recordPenBroadcast(slot)
            val label = when (slot) {
                PenSlotState.DETACHED -> "RÚT BÚT (DETACHED)"
                PenSlotState.INSERTED -> "GẮN BÚT (INSERTED)"
                PenSlotState.UNKNOWN -> "EV_SW ($c = $v)"
            }
            LabEventStore.log(
                EventCategory.METHOD1_BROADCAST,
                "[Shizuku evdev] $label",
                "$devicePath | $raw"
            )

            if (slot == PenSlotState.DETACHED && st.autoLaunchViaShizuku) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastTriggerUptimeMs < 600L) return
                lastTriggerUptimeMs = now
                launchTargetViaShizuku(raw, now)
            }
        }

        override fun onLog(message: String?) {
            if (!message.isNullOrBlank()) {
                LabEventStore.log(EventCategory.SYSTEM, "[Shizuku] $message")
            }
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        if (!listenersRegistered) {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionListener)
            listenersRegistered = true
        }
        refreshStatus()
        if (_shizukuState.value.binderAlive && _shizukuState.value.permissionGranted && shellService == null) {
            bindUserService()
        }
    }

    fun refreshStatus() {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = if (alive) {
            runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        } else {
            false
        }
        val uid = if (alive) runCatching { Shizuku.getUid() }.getOrDefault(-1) else -1
        _shizukuState.update {
            it.copy(
                binderAlive = alive,
                permissionGranted = granted,
                shizukuUid = uid,
                userServiceBound = shellService != null
            )
        }
    }

    fun requestPermission() {
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            LabEventStore.log(EventCategory.SYSTEM, "Shizuku chưa chạy — hãy mở app Shizuku bấm Start")
            return
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            refreshStatus()
            bindUserService()
            return
        }
        Shizuku.requestPermission(REQ_CODE_SHIZUKU)
    }

    fun bindUserService() {
        val ctx = appContext ?: return
        if (!_shizukuState.value.binderAlive || !_shizukuState.value.permissionGranted) return
        val args = Shizuku.UserServiceArgs(
            ComponentName(ctx.packageName, SPenShellUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("spen_shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
            .tag("spen_shell_service")
        runCatching { Shizuku.bindUserService(args, userServiceConnection) }
            .onFailure { err ->
                LabEventStore.log(EventCategory.SYSTEM, "bindUserService lỗi", err.localizedMessage.orEmpty())
            }
    }

    fun probeHardwareAsync() {
        val svc = shellService
        if (svc == null) {
            LabEventStore.log(EventCategory.SYSTEM, "UserService chưa kết nối — bấm Kết nối Shizuku trước")
            bindUserService()
            return
        }
        Thread {
            val out = runCatching { svc.probeHardware() }
                .getOrElse { "Lỗi probeHardware: ${it.localizedMessage}" }
            _shizukuState.update { it.copy(lastProbeOutput = out) }
            LabEventStore.log(EventCategory.METHOD1_BROADCAST, "Quét phần cứng Note 10 xong", out.lines().take(5).joinToString(" | "))
        }.start()
    }

    fun setWatching(enabled: Boolean) {
        val svc = shellService
        if (svc == null) {
            LabEventStore.log(EventCategory.SYSTEM, "Chưa kết nối Shizuku UserService")
            bindUserService()
            return
        }
        Thread {
            if (enabled) {
                val node = runCatching { svc.startWatching("", evdevCallback) }
                    .getOrElse { "ERROR: ${it.localizedMessage}" }
                val ok = !node.startsWith("ERROR")
                _shizukuState.update {
                    it.copy(isWatchingEvdev = ok, activeEvdevNode = if (ok) node else "")
                }
                LabEventStore.log(EventCategory.METHOD1_BROADCAST, "Shizuku getevent: $node")
            } else {
                runCatching { svc.stopWatching() }
                _shizukuState.update { it.copy(isWatchingEvdev = false, activeEvdevNode = "") }
                LabEventStore.log(EventCategory.METHOD1_BROADCAST, "Đã dừng Shizuku getevent")
            }
        }.start()
    }

    fun setInvertPolarity(invert: Boolean) {
        _shizukuState.update { it.copy(invertPolarity = invert) }
    }

    fun setWakeScreenOnDetach(wake: Boolean) {
        _shizukuState.update { it.copy(wakeScreenOnDetach = wake) }
    }

    fun setAutoLaunchViaShizuku(enabled: Boolean) {
        _shizukuState.update { it.copy(autoLaunchViaShizuku = enabled) }
    }

    private fun launchTargetViaShizuku(rawLine: String, eventUptimeMs: Long) {
        val ctx = appContext ?: return
        val svc = shellService ?: return
        val target = LabEventStore.state.value.launchTarget
        val wake = _shizukuState.value.wakeScreenOnDetach

        val component = if (target == LaunchTarget.EXCALIDRAW_CLONE) {
            val pkg = LabEventStore.findExcalidrawPackage(ctx)
            if (pkg != null) "$pkg/com.excalidraw.android.MainActivity" else "${ctx.packageName}/${MainActivity::class.java.name}"
        } else {
            "${ctx.packageName}/${MainActivity::class.java.name}"
        }

        val ok = runCatching { svc.launchActivity(component, wake) }.getOrDefault(false)
        val elapsed = SystemClock.elapsedRealtime() - eventUptimeMs
        LabEventStore.log(
            EventCategory.LAUNCH,
            "Shizuku am start → $component (ok=$ok)",
            "elapsed=${elapsed}ms, wake=$wake | $rawLine"
        )
        if (ok && target == LaunchTarget.SELF_LAB) {
            LabEventStore.setLaunchBanner("Shizuku evdev (SW_PEN_INSERTED)", rawLine, elapsed)
        }
    }
}
