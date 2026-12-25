package com.excalidraw.android.spen

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.excalidraw.android.BuildConfig
import com.excalidraw.android.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import rikka.shizuku.Shizuku

data class ShizukuSPenStatus(
    val shizukuRunning: Boolean = false,
    val permissionGranted: Boolean = false,
    val enabled: Boolean = false,
    val isListening: Boolean = false,
    val pausedInForeground: Boolean = false,
    val wakeScreen: Boolean = true,
    val invertPolarity: Boolean = false,
    val activeNode: String = ""
)

object ShizukuSPenManager {

    private const val PREFS = "excalidraw_spen_prefs"
    private const val KEY_ENABLED = "spen_shizuku_enabled"
    private const val KEY_WAKE = "spen_shizuku_wake"
    private const val KEY_INVERT = "spen_shizuku_invert"
    private const val REQ_CODE = 8401

    private val _status = MutableStateFlow(ShizukuSPenStatus())
    val status: StateFlow<ShizukuSPenStatus> = _status.asStateFlow()

    @Volatile private var appContext: Context? = null
    @Volatile private var service: IAppSPenShellService? = null
    @Volatile private var appInForeground: Boolean = false
    private var listenersAdded = false
    private var lastLaunchUptimeMs = 0L

    private val binderReceived = Shizuku.OnBinderReceivedListener {
        refresh()
        ensureWatchingIfEnabled()
    }

    private val binderDead = Shizuku.OnBinderDeadListener {
        service = null
        _status.update { it.copy(shizukuRunning = false, isListening = false, pausedInForeground = false, activeNode = "") }
    }

    private val permResult = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == REQ_CODE) {
            refresh()
            if (result == PackageManager.PERMISSION_GRANTED && _status.value.enabled) {
                startListeningWithKeepAlive()
            }
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) {
                service = IAppSPenShellService.Stub.asInterface(binder)
                if (_status.value.enabled) {
                    if (appInForeground) {
                        _status.update { it.copy(isListening = false, pausedInForeground = true) }
                    } else {
                        startWatchingInternal()
                    }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            _status.update { it.copy(isListening = false, pausedInForeground = false, activeNode = "") }
        }
    }

    private val callback = object : IAppSPenCallback.Stub() {
        override fun onPenSwitch(code: String?, value: String?, rawLine: String?) {
            val st = _status.value
            if (!st.enabled || appInForeground) return
            if (isPenDetached(code.orEmpty(), value.orEmpty(), st.invertPolarity)) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastLaunchUptimeMs < 650L) return
                lastLaunchUptimeMs = now
                val ctx = appContext ?: return
                val comp = "${ctx.packageName}/${MainActivity::class.java.name}"
                runCatching { service?.launchExcalidraw(comp, st.wakeScreen) }
            }
        }

        override fun onStatus(message: String?) = Unit
    }

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _status.update {
            it.copy(
                enabled = prefs.getBoolean(KEY_ENABLED, false),
                wakeScreen = prefs.getBoolean(KEY_WAKE, true),
                invertPolarity = prefs.getBoolean(KEY_INVERT, false)
            )
        }
        if (!listenersAdded) {
            Shizuku.addBinderReceivedListenerSticky(binderReceived)
            Shizuku.addBinderDeadListener(binderDead)
            Shizuku.addRequestPermissionResultListener(permResult)
            listenersAdded = true
        }
        refresh()
        if (_status.value.enabled && _status.value.shizukuRunning && _status.value.permissionGranted) {
            startListeningWithKeepAlive()
        }
    }

    /**
     * Pauses `getevent` while Excalidraw is already on screen so 240Hz Wacom S Pen hover/draw
     * events on `sec_e-pen` never flood the Shizuku shell process with CPU wakeups while drawing.
     * Immediately resumes listening the moment the user leaves the app or turns off the screen.
     */
    fun setAppInForeground(inForeground: Boolean) {
        if (appInForeground == inForeground) return
        appInForeground = inForeground
        val st = _status.value
        if (!st.enabled || !st.shizukuRunning || !st.permissionGranted) return
        if (inForeground) {
            pauseWatchingForForeground()
        } else {
            ensureWatchingIfEnabled()
        }
    }

    fun refresh() {
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = if (running) {
            runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        } else {
            false
        }
        _status.update { it.copy(shizukuRunning = running, permissionGranted = granted) }
    }

    fun requestPermission() {
        refresh()
        if (!_status.value.shizukuRunning) return
        if (_status.value.permissionGranted) {
            if (_status.value.enabled) startListeningWithKeepAlive()
            return
        }
        runCatching { Shizuku.requestPermission(REQ_CODE) }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
        _status.update { it.copy(enabled = enabled, pausedInForeground = false) }
        if (enabled) {
            refresh()
            if (_status.value.shizukuRunning && !_status.value.permissionGranted) {
                requestPermission()
            } else if (_status.value.shizukuRunning && _status.value.permissionGranted) {
                startListeningWithKeepAlive()
            }
        } else {
            stopWatchingInternal()
            val stopIntent = Intent(context, SPenKeepAliveService::class.java).apply {
                action = SPenKeepAliveService.ACTION_STOP
            }
            runCatching { context.startService(stopIntent) }
        }
    }

    fun setWakeScreen(context: Context, wake: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_WAKE, wake).apply()
        _status.update { it.copy(wakeScreen = wake) }
    }

    fun setInvertPolarity(context: Context, invert: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_INVERT, invert).apply()
        _status.update { it.copy(invertPolarity = invert) }
    }

    fun ensureWatchingIfEnabled() {
        val st = _status.value
        if (!st.enabled || !st.shizukuRunning || !st.permissionGranted) return
        if (service == null) {
            bindService()
        } else if (appInForeground) {
            pauseWatchingForForeground()
        } else if (!st.isListening) {
            startWatchingInternal()
        }
    }

    private fun startListeningWithKeepAlive() {
        val ctx = appContext ?: return
        val startIntent = Intent(ctx, SPenKeepAliveService::class.java).apply {
            action = SPenKeepAliveService.ACTION_START
        }
        runCatching { ContextCompat.startForegroundService(ctx, startIntent) }
        ensureWatchingIfEnabled()
    }

    private fun bindService() {
        val ctx = appContext ?: return
        val args = Shizuku.UserServiceArgs(
            ComponentName(ctx.packageName, AppSPenShellUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("excalidraw_spen")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
            .tag("excalidraw_spen_service")
        runCatching { Shizuku.bindUserService(args, connection) }
    }

    private fun startWatchingInternal() {
        val svc = service ?: return
        Thread {
            if (appInForeground || !_status.value.enabled) return@Thread
            val node = runCatching { svc.startWatching(callback) }.getOrDefault("")
            val ok = node.isNotBlank() && !node.startsWith("ERROR")
            _status.update {
                it.copy(
                    isListening = ok,
                    pausedInForeground = false,
                    activeNode = if (ok) node else ""
                )
            }
        }.start()
    }

    private fun pauseWatchingForForeground() {
        val svc = service
        _status.update { it.copy(isListening = false, pausedInForeground = true) }
        if (svc != null) {
            Thread {
                runCatching { svc.stopWatching() }
            }.start()
        }
    }

    fun stopWatchingInternal() {
        val svc = service
        Thread {
            runCatching { svc?.stopWatching() }
            _status.update { it.copy(isListening = false, pausedInForeground = false, activeNode = "") }
        }.start()
    }

    fun isPenDetached(code: String, value: String, invertPolarity: Boolean): Boolean =
        SPenEventParser.isPenDetached(code, value, invertPolarity)
}

object SPenEventParser {
    fun isPenDetached(code: String, value: String, invertPolarity: Boolean): Boolean {
        val c = code.trim().uppercase()
        val isPenCode = c.contains("PEN") || c.contains("STYLUS") ||
            c == "0013" || c == "SW_0013" || c == "001A" || c == "SW_001A" || c == "0015" || c == "SW_0015"
        if (!isPenCode) return false
        val v = value.trim().uppercase()
        val asserted = when (v) {
            "DOWN", "1", "00000001", "TRUE" -> true
            "UP", "0", "00000000", "FALSE" -> false
            else -> return false
        }
        val inserted = if (invertPolarity) !asserted else asserted
        return !inserted
    }
}
