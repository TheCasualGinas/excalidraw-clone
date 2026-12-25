package com.excalidraw.spenlab

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat

private val LabColorScheme = lightColorScheme(
    primary = Color(0xFF0F766E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCCFBF1),
    onPrimaryContainer = Color(0xFF042F2E),
    secondary = Color(0xFF6965DB),
    surface = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF4F6F8),
    onSurface = Color(0xFF111827),
    onSurfaceVariant = Color(0xFF4B5563),
    outlineVariant = Color(0xFFDDE3EA),
    error = Color(0xFFDC2626)
)

class MainActivity : ComponentActivity() {

    private var refreshTick by mutableIntStateOf(0)
    private var liveStylusReadout by mutableStateOf("Chạm hoặc đưa đầu S Pen lại gần (hover) vào vùng này để đọc sự kiện phần cứng...")

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        LabEventStore.log(EventCategory.SYSTEM, "Quyền thông báo: $granted")
        refreshTick++
    }

    private val roleNotesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val (_, held) = LabEventStore.queryNotesRole(this)
        LabEventStore.log(
            EventCategory.METHOD2_ROLE_NOTES,
            "Kết quả xin ROLE_NOTES: held=$held",
            "resultCode=${result.resultCode}"
        )
        refreshTick++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        LabEventStore.init(this)
        ShizukuSPenBridge.init(this)
        handleIncomingIntent(intent, isNewIntent = false)

        setContent {
            MaterialTheme(colorScheme = LabColorScheme) {
                val state by LabEventStore.state.collectAsState()
                val shizukuState by ShizukuSPenBridge.shizukuState.collectAsState()
                val currentTick = refreshTick

                SPenLabApp(
                    state = state,
                    shizukuState = shizukuState,
                    refreshTick = currentTick,
                    liveStylusReadout = liveStylusReadout,
                    onStylusProbeEvent = { readout, logTitle, logDetail ->
                        liveStylusReadout = readout
                        if (logTitle != null) {
                            LabEventStore.log(EventCategory.METHOD3_SAMSUNG, logTitle, logDetail.orEmpty())
                        }
                    },
                    onToggleService = { start -> toggleMonitorService(start) },
                    onSimulateDetach = { simulateDetachBroadcast() },
                    onRequestNotifications = { requestNotificationPermission() },
                    onOpenOverlaySettings = { openOverlaySettings() },
                    onRequestBatteryIgnore = { requestIgnoreBatteryOptimizations() },
                    onOpenFullScreenIntentSettings = { openFullScreenIntentSettings() },
                    onRequestRoleNotes = { requestNotesRole() },
                    onTestCreateNoteIntent = { triggerLocalCreateNoteIntent() },
                    onOpenSamsungSPenSettings = { openSamsungSPenSettings() },
                    onTestAutomationTrigger = { sendSimulatedAutomationBroadcast() },
                    onOpenExcalidraw = { launchExcalidrawDirectly() },
                    onCopyText = { label, text -> copyToClipboard(label, text) },
                    onCopyReport = { copyToClipboard("Báo cáo S Pen Lab", LabEventStore.buildDiagnosticReport(this)) },
                    context = this
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent, isNewIntent = true)
    }

    override fun onResume() {
        super.onResume()
        ShizukuSPenBridge.refreshStatus()
        refreshTick++
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val isStylusKey = code == KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY ||
            code == KeyEvent.KEYCODE_STYLUS_BUTTON_SECONDARY ||
            code == KeyEvent.KEYCODE_STYLUS_BUTTON_TERTIARY ||
            code == KeyEvent.KEYCODE_STYLUS_BUTTON_TAIL ||
            KeyEvent.keyCodeToString(code).contains("STYLUS", ignoreCase = true) ||
            KeyEvent.keyCodeToString(code).contains("PEN", ignoreCase = true)

        if (isStylusKey) {
            val actName = if (event.action == KeyEvent.ACTION_DOWN) "DOWN" else "UP"
            val name = KeyEvent.keyCodeToString(code)
            liveStylusReadout = "KeyEvent: $name ($actName) scan=${event.scanCode}"
            LabEventStore.log(
                EventCategory.METHOD3_SAMSUNG,
                "Phát hiện KeyEvent bút: $name ($actName)",
                "keyCode=$code, scanCode=${event.scanCode}"
            )
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleIncomingIntent(intent: Intent?, isNewIntent: Boolean) {
        if (intent == null) return
        val nowUptime = SystemClock.elapsedRealtime()
        val action = intent.action.orEmpty()
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val locked = km.isKeyguardLocked

        val triggerSource = intent.getStringExtra(SPenMonitorService.EXTRA_TRIGGER_SOURCE)
        if (triggerSource != null) {
            val detail = intent.getStringExtra(SPenMonitorService.EXTRA_TRIGGER_DETAIL).orEmpty()
            val sentUptime = intent.getLongExtra(SPenMonitorService.EXTRA_EVENT_UPTIME_MS, -1L)
            val latency = if (sentUptime > 0L) (nowUptime - sentUptime).coerceAtLeast(0L) else null
            LabEventStore.setLaunchBanner(triggerSource, detail, latency)
            LabEventStore.log(
                EventCategory.LAUNCH,
                "App đã MỞ thành công từ $triggerSource",
                "latency=${latency ?: "?"}ms, locked=$locked, isNewIntent=$isNewIntent | $detail"
            )
            return
        }

        if (action == Intent.ACTION_CREATE_NOTE) {
            val useStylus = if (Build.VERSION.SDK_INT >= 34) {
                intent.getBooleanExtra(Intent.EXTRA_USE_STYLUS_MODE, false)
            } else {
                false
            }
            LabEventStore.setLaunchBanner(
                source = "Cách 2 (ACTION_CREATE_NOTE / ROLE_NOTES)",
                detail = "EXTRA_USE_STYLUS_MODE=$useStylus, locked=$locked",
                latencyMs = null
            )
            LabEventStore.log(
                EventCategory.METHOD2_ROLE_NOTES,
                "Mở qua ACTION_CREATE_NOTE!",
                "useStylusMode=$useStylus, locked=$locked"
            )
            return
        }

        if (action == Intent.ACTION_VIEW && intent.data?.scheme == "spenlab") {
            val src = intent.data?.getQueryParameter("source") ?: "deep-link"
            LabEventStore.setLaunchBanner(
                source = "Cách 4 (Deep Link: $src)",
                detail = intent.dataString.orEmpty(),
                latencyMs = null
            )
            LabEventStore.log(
                EventCategory.METHOD4_AUTOMATION,
                "Mở qua Deep Link spenlab://launch",
                "uri=${intent.dataString}, locked=$locked"
            )
            return
        }

        if (!isNewIntent) {
            LabEventStore.log(
                EventCategory.SYSTEM,
                "Mở S Pen Launch Lab (${Build.MANUFACTURER} ${Build.MODEL})",
                "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), locked=$locked"
            )
        }
    }

    private fun toggleMonitorService(start: Boolean) {
        if (start) {
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            val i = Intent(this, SPenMonitorService::class.java).apply {
                action = SPenMonitorService.ACTION_START
            }
            ContextCompat.startForegroundService(this, i)
        } else {
            val i = Intent(this, SPenMonitorService::class.java).apply {
                action = SPenMonitorService.ACTION_STOP
            }
            startService(i)
        }
    }

    private fun simulateDetachBroadcast() {
        val i = Intent(this, SPenMonitorService::class.java).apply {
            action = SPenMonitorService.ACTION_SIMULATE_DETACH
        }
        ContextCompat.startForegroundService(this, i)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            Toast.makeText(this, "Android < 13 đã tự cấp quyền thông báo", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }
            .onFailure { Toast.makeText(this, "Không mở được cài đặt Overlay", Toast.LENGTH_SHORT).show() }
    }

    private fun requestIgnoreBatteryOptimizations() {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }
            .onFailure {
                runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            }
    }

    private fun openFullScreenIntentSettings() {
        if (Build.VERSION.SDK_INT >= 34) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                Uri.parse("package:$packageName")
            )
            runCatching { startActivity(intent) }
                .onFailure { Toast.makeText(this, "Không mở được cài đặt Full-Screen Intent", Toast.LENGTH_SHORT).show() }
        } else {
            Toast.makeText(this, "Android < 14 đã mặc định bật Full-Screen Intent", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestNotesRole() {
        if (Build.VERSION.SDK_INT < 34) {
            LabEventStore.log(EventCategory.METHOD2_ROLE_NOTES, "Thiết bị API ${Build.VERSION.SDK_INT} < 34 (Android 14)")
            Toast.makeText(this, "ROLE_NOTES chỉ có từ Android 14+", Toast.LENGTH_SHORT).show()
            return
        }
        val rm = getSystemService(RoleManager::class.java)
        if (rm == null || !rm.isRoleAvailable(RoleManager.ROLE_NOTES)) {
            LabEventStore.log(
                EventCategory.METHOD2_ROLE_NOTES,
                "isRoleAvailable(ROLE_NOTES) = false trên thiết bị này",
                "One UI thường tắt chuẩn ROLE_NOTES của AOSP và dùng cơ chế riêng"
            )
            Toast.makeText(this, "Thiết bị này không bật chuẩn ROLE_NOTES (isRoleAvailable=false)", Toast.LENGTH_LONG).show()
            return
        }
        val reqIntent = rm.createRequestRoleIntent(RoleManager.ROLE_NOTES)
        roleNotesLauncher.launch(reqIntent)
    }

    private fun triggerLocalCreateNoteIntent() {
        val intent = Intent(Intent.ACTION_CREATE_NOTE).apply {
            setClass(this@MainActivity, MainActivity::class.java)
            if (Build.VERSION.SDK_INT >= 34) {
                putExtra(Intent.EXTRA_USE_STYLUS_MODE, true)
            }
        }
        startActivity(intent)
    }

    private fun openSamsungSPenSettings() {
        val candidates = listOf(
            Intent("com.samsung.settings.SPEN_SETTINGS"),
            Intent().setComponent(
                ComponentName(
                    "com.android.settings",
                    "com.android.settings.Settings\$SPenSettingsActivity"
                )
            ),
            Intent().setComponent(
                ComponentName(
                    "com.samsung.android.service.aircommand",
                    "com.samsung.android.service.aircommand.settings.AirCommandSettingsActivity"
                )
            ),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (cand in candidates) {
            val ok = runCatching {
                startActivity(cand)
                LabEventStore.log(
                    EventCategory.METHOD3_SAMSUNG,
                    "Mở Cài đặt S Pen",
                    cand.action ?: cand.component?.flattenToShortString().orEmpty()
                )
                true
            }.getOrDefault(false)
            if (ok) return
        }
    }

    private fun sendSimulatedAutomationBroadcast() {
        val intent = Intent(AutomationTriggerReceiver.ACTION_AUTOMATION_TRIGGER).apply {
            setPackage(packageName)
            putExtra(AutomationTriggerReceiver.EXTRA_SOURCE, "Lab Self-Test")
        }
        sendBroadcast(intent)
    }

    private fun launchExcalidrawDirectly() {
        val pkg = LabEventStore.findExcalidrawPackage(this)
        if (pkg == null) {
            Toast.makeText(this, "Chưa thấy app Excalidraw Sketch trên máy", Toast.LENGTH_SHORT).show()
            return
        }
        packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "Đã copy: $label", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun SPenLabApp(
    state: LabState,
    shizukuState: ShizukuUiState,
    refreshTick: Int,
    liveStylusReadout: String,
    onStylusProbeEvent: (readout: String, logTitle: String?, logDetail: String?) -> Unit,
    onToggleService: (Boolean) -> Unit,
    onSimulateDetach: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestBatteryIgnore: () -> Unit,
    onOpenFullScreenIntentSettings: () -> Unit,
    onRequestRoleNotes: () -> Unit,
    onTestCreateNoteIntent: () -> Unit,
    onOpenSamsungSPenSettings: () -> Unit,
    onTestAutomationTrigger: () -> Unit,
    onOpenExcalidraw: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onCopyReport: () -> Unit,
    context: Context
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "S Pen Launch Lab v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        FilledTonalButton(
                            onClick = onCopyReport,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copy Log", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    // Live auto-launch confirmation banner
                    state.lastLaunchBanner?.let { banner ->
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF0F766E),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "MỞ THÀNH CÔNG: ${banner.source}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    val latText = banner.latencyMs?.let { "Độ trễ: ${it}ms • " }.orEmpty()
                                    Text(
                                        text = "$latText${banner.timestampText} • ${banner.detail}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFCCFBF1)
                                    )
                                }
                                IconButton(
                                    onClick = { LabEventStore.dismissBanner() },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Đóng", tint = Color.White, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar(modifier = Modifier.navigationBarsPadding()) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.Bolt, contentDescription = null) },
                    label = { Text("Shizuku") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.EditNote, contentDescription = null) },
                    label = { Text("Cách 2") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Draw, contentDescription = null) },
                    label = { Text("Test bút") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                    label = { Text("Cách 4") }
                )
                NavigationBarItem(
                    selected = selectedTab == 4,
                    onClick = { selectedTab = 4 },
                    icon = { Icon(Icons.Rounded.Terminal, contentDescription = null) },
                    label = { Text("Log (${state.events.size})") }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.surfaceContainer)
        ) {
            when (selectedTab) {
                0 -> Method1ShizukuAndBroadcastTab(
                    state = state,
                    shizukuState = shizukuState,
                    refreshTick = refreshTick,
                    context = context,
                    onToggleService = onToggleService,
                    onSimulateDetach = onSimulateDetach,
                    onRequestNotifications = onRequestNotifications,
                    onOpenOverlaySettings = onOpenOverlaySettings,
                    onRequestBatteryIgnore = onRequestBatteryIgnore,
                    onOpenFullScreenIntentSettings = onOpenFullScreenIntentSettings,
                    onOpenSamsungSPenSettings = onOpenSamsungSPenSettings,
                    onOpenExcalidraw = onOpenExcalidraw
                )

                1 -> Method2NotesRoleTab(
                    refreshTick = refreshTick,
                    context = context,
                    onRequestRoleNotes = onRequestRoleNotes,
                    onTestCreateNoteIntent = onTestCreateNoteIntent
                )

                2 -> Method3SamsungProbeTab(
                    liveStylusReadout = liveStylusReadout,
                    onStylusProbeEvent = onStylusProbeEvent,
                    onOpenSamsungSPenSettings = onOpenSamsungSPenSettings
                )

                3 -> Method4AutomationTab(
                    onCopyText = onCopyText,
                    onTestAutomationTrigger = onTestAutomationTrigger,
                    onCopyReport = onCopyReport
                )

                4 -> LiveEventLogTab(
                    events = state.events,
                    onCopyReport = onCopyReport,
                    onClear = { LabEventStore.clearLogs() }
                )
            }
        }
    }
}

@Composable
private fun Method1ShizukuAndBroadcastTab(
    state: LabState,
    shizukuState: ShizukuUiState,
    refreshTick: Int,
    context: Context,
    onToggleService: (Boolean) -> Unit,
    onSimulateDetach: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestBatteryIgnore: () -> Unit,
    onOpenFullScreenIntentSettings: () -> Unit,
    onOpenSamsungSPenSettings: () -> Unit,
    onOpenExcalidraw: () -> Unit
) {
    val overlayOk = remember(refreshTick) { Settings.canDrawOverlays(context) }
    val notifOk = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= 33) {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }
    val batteryOk = remember(refreshTick) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }
    val fsiOk = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= 34) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.canUseFullScreenIntent()
        } else true
    }
    val excalidrawPkg = remember(refreshTick) { LabEventStore.findExcalidrawPackage(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Primary card for Evolution X / AOSP Android 16 (No Root): Shizuku Kernel evdev
        SectionCard(
            title = "Shizuku Kernel S Pen (Evolution X 16 — Không Root)",
            subtitle = "Đọc thẳng công tắc phần cứng EV_SW (SW_PEN_INSERTED) bằng quyền shell của Shizuku và gọi mở app tức thì."
        ) {
            StatusMetricRow(
                "Trạng thái Shizuku",
                if (shizukuState.binderAlive) "ĐANG CHẠY (UID ${shizukuState.shizukuUid})" else "Chưa chạy — mở app Shizuku bấm Start",
                shizukuState.binderAlive
            )
            StatusMetricRow(
                "Quyền Shizuku & Shell Service",
                when {
                    shizukuState.userServiceBound -> "ĐÃ KẾT NỐI SẴN SÀNG"
                    shizukuState.permissionGranted -> "Đã cấp quyền (đang bind...)"
                    else -> "Chưa cấp quyền"
                },
                shizukuState.userServiceBound
            )
            if (shizukuState.activeEvdevNode.isNotBlank()) {
                StatusMetricRow("Đang nghe node", shizukuState.activeEvdevNode, true)
            }

            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (!shizukuState.permissionGranted) {
                            ShizukuSPenBridge.requestPermission()
                        } else {
                            ShizukuSPenBridge.bindUserService()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (!shizukuState.permissionGranted) "1. Cấp quyền Shizuku" else "Kết nối lại",
                        maxLines = 1
                    )
                }
                FilledTonalButton(
                    onClick = { ShizukuSPenBridge.probeHardwareAsync() },
                    enabled = shizukuState.userServiceBound,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("2. Quét phần cứng", maxLines = 1)
                }
            }

            Spacer(Modifier.height(8.dp))

            SwitchRow(
                title = "3. Bật nghe rút S Pen qua Shizuku (getevent)",
                subtitle = if (shizukuState.isWatchingEvdev) {
                    "ĐANG NGHE — thu nhỏ app rồi thử rút S Pen ra!"
                } else {
                    "Đọc thẳng interrupt kernel (~0ms, không tốn pin)"
                },
                checked = shizukuState.isWatchingEvdev,
                onCheckedChange = { enable ->
                    if (enable && !state.isServiceRunning) {
                        // Keep a tiny foreground service alive so Android 16 doesn't freeze our process in background
                        onToggleService(true)
                    }
                    ShizukuSPenBridge.setWatching(enable)
                }
            )

            SwitchRow(
                title = "Tự mở App ngay khi rút bút (am start)",
                subtitle = "Dùng quyền shell mở app ngay cả khi đang ở màn hình khác",
                checked = shizukuState.autoLaunchViaShizuku,
                onCheckedChange = { ShizukuSPenBridge.setAutoLaunchViaShizuku(it) }
            )

            SwitchRow(
                title = "Đánh thức màn hình nếu đang tắt",
                subtitle = "Gửi KEYCODE_WAKEUP trước khi mở app",
                checked = shizukuState.wakeScreenOnDetach,
                onCheckedChange = { ShizukuSPenBridge.setWakeScreenOnDetach(it) }
            )

            SwitchRow(
                title = "Đảo cực tín hiệu (0 ↔ 1)",
                subtitle = "Bật nếu thấy cắm bút vào lại mở app thay vì rút bút ra",
                checked = shizukuState.invertPolarity,
                onCheckedChange = { ShizukuSPenBridge.setInvertPolarity(it) }
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
            Text("App đích mở ra khi rút S Pen:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.launchTarget == LaunchTarget.EXCALIDRAW_CLONE,
                    onClick = { LabEventStore.setLaunchTarget(context, LaunchTarget.EXCALIDRAW_CLONE) },
                    label = {
                        Text(if (excalidrawPkg != null) "Excalidraw Sketch ✓" else "Excalidraw (chưa cài)")
                    }
                )
                FilterChip(
                    selected = state.launchTarget == LaunchTarget.SELF_LAB,
                    onClick = { LabEventStore.setLaunchTarget(context, LaunchTarget.SELF_LAB) },
                    label = { Text("S Pen Lab (đo ms)") }
                )
            }

            if (shizukuState.lastProbeOutput.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = shizukuState.lastProbeOutput.trim(),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }

        SectionCard(
            title = "Trạng thái khe S Pen & Broadcast dự phòng (One UI)",
            subtitle = "Theo dõi số lần bắt được sự kiện rút/cắm bút."
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Trạng thái khe S Pen", style = MaterialTheme.typography.labelSmall)
                    Text(
                        text = when (state.penSlotState) {
                            PenSlotState.DETACHED -> "ĐÃ RÚT BÚT (DETACHED)"
                            PenSlotState.INSERTED -> "ĐANG GẮN TRONG MÁY (INSERTED)"
                            PenSlotState.UNKNOWN -> "Chưa nhận sự kiện — hãy rút/cắm bút"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = "${state.receivedBroadcastCount} lần",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = onSimulateDetach,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Test giả lập", maxLines = 1)
                }
                if (excalidrawPkg != null) {
                    OutlinedButton(onClick = onOpenExcalidraw) {
                        Text("Mở Excalidraw")
                    }
                }
            }
        }

        SectionCard(
            title = "Quyền giữ dịch vụ chạy bền trên Android 16",
            subtitle = "Chỉ cần bật Thông báo & Không giới hạn pin để Shizuku listener không bị đóng băng."
        ) {
            PermissionRow("1. Thông báo (giữ Foreground Service)", notifOk, onRequestNotifications)
            PermissionRow("2. Không giới hạn pin (tránh đóng băng nền)", batteryOk, onRequestBatteryIgnore)
            PermissionRow("3. Xuất hiện trên cùng (tùy chọn)", overlayOk, onOpenOverlaySettings)
            PermissionRow("4. Full-Screen Intent (tùy chọn)", fsiOk, onOpenFullScreenIntentSettings)
        }
    }
}

@Composable
private fun Method2NotesRoleTab(
    refreshTick: Int,
    context: Context,
    onRequestRoleNotes: () -> Unit,
    onTestCreateNoteIntent: () -> Unit
) {
    val (available, held) = remember(refreshTick) { LabEventStore.queryNotesRole(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SectionCard(
            title = "Cách 2: Android 14+ ROLE_NOTES & ACTION_CREATE_NOTE",
            subtitle = "Kiểm tra xem Samsung One UI trên máy bạn có mở chuẩn Ghi chú mặc định của Android 14+ hay không."
        ) {
            StatusMetricRow("Phiên bản Android", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            StatusMetricRow("RoleManager.isRoleAvailable(ROLE_NOTES)", if (available) "CÓ HỖ TRỢ (true)" else "KHÔNG BẬT (false)", available)
            StatusMetricRow("RoleManager.isRoleHeld(ROLE_NOTES)", if (held) "ĐANG GIỮ QUYỀN (true)" else "Chưa giữ (false)", held)

            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onRequestRoleNotes,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Xin quyền App Ghi chú mặc định (ROLE_NOTES)")
            }

            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = onTestCreateNoteIntent,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Test giả lập gọi ACTION_CREATE_NOTE")
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = "Giải thích: Nếu 'isRoleAvailable = false', Samsung One UI trên máy bạn đã tắt API chuẩn AOSP ROLE_NOTES để ưu tiên Samsung Notes — khi đó Cách 1 (Broadcast) hoặc Cách 3/4 sẽ là hướng tối ưu.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Method3SamsungProbeTab(
    liveStylusReadout: String,
    onStylusProbeEvent: (String, String?, String?) -> Unit,
    onOpenSamsungSPenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SectionCard(
            title = "Cách 3: Hệ sinh thái Samsung (Air Actions / Air Command)",
            subtitle = "Mở nhanh Cài đặt S Pen để test gán app và kiểm tra tín hiệu nút bấm/hover trực tiếp."
        ) {
            Button(
                onClick = onOpenSamsungSPenSettings,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Mở Cài đặt S Pen của Samsung")
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = "• Thử 3A (S23U/S24U có BLE): Cài đặt → S Pen → Thao tác không chạm → Nhấn giữ nút bút → chọn Excalidraw Sketch hoặc S Pen Launch Lab.\n" +
                    "• Thử 3B (mọi máy S Pen): Cài đặt → S Pen → Khi tháo S Pen → Mở Lệnh không chạm → ghim Excalidraw Sketch lên đầu.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SectionCard(
            title = "Bàn test phần cứng S Pen (Hover / Lực nhấn / Nút hông)",
            subtitle = "Rê đầu bút (hover), chạm, hoặc bấm nút bên hông S Pen vào khung bên dưới."
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFFE6FFFA))
                    .border(1.5.dp, Color(0xFF0F766E), RoundedCornerShape(14.dp))
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        object : View(ctx) {
                            private var lastButtonState = 0
                            override fun onHoverEvent(event: MotionEvent): Boolean {
                                reportMotion("HOVER", event)
                                return true
                            }

                            override fun onTouchEvent(event: MotionEvent): Boolean {
                                reportMotion("TOUCH", event)
                                return true
                            }

                            private fun reportMotion(phase: String, e: MotionEvent) {
                                val tool = if (e.pointerCount > 0) e.getToolType(0) else -1
                                val toolStr = when (tool) {
                                    MotionEvent.TOOL_TYPE_STYLUS -> "STYLUS"
                                    MotionEvent.TOOL_TYPE_ERASER -> "ERASER"
                                    MotionEvent.TOOL_TYPE_FINGER -> "FINGER"
                                    else -> "OTHER($tool)"
                                }
                                val btn = e.buttonState
                                val btnStr = buildString {
                                    if ((btn and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0) append("STYLUS_PRI ")
                                    if ((btn and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0) append("STYLUS_SEC ")
                                    if (isEmpty()) append("NONE")
                                }.trim()
                                val tilt = e.getAxisValue(MotionEvent.AXIS_TILT)
                                val readout = "$phase • tool=$toolStr • action=${MotionEvent.actionToString(e.actionMasked)}\n" +
                                    "buttons=$btnStr • pressure=${"%.2f".format(e.pressure)} • tilt=${"%.2f".format(tilt)}"
                                val shouldLog = btn != lastButtonState ||
                                    e.actionMasked == MotionEvent.ACTION_DOWN ||
                                    e.actionMasked == MotionEvent.ACTION_HOVER_ENTER
                                lastButtonState = btn
                                onStylusProbeEvent(
                                    readout,
                                    if (shouldLog) "Stylus $phase ($toolStr, btn=$btnStr)" else null,
                                    if (shouldLog) "pressure=${"%.2f".format(e.pressure)}, action=${MotionEvent.actionToString(e.actionMasked)}" else null
                                )
                            }
                        }
                    }
                )

                Text(
                    text = liveStylusReadout,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFF042F2E),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(12.dp)
                )
            }
        }
    }
}

@Composable
private fun Method4AutomationTab(
    onCopyText: (String, String) -> Unit,
    onTestAutomationTrigger: () -> Unit,
    onCopyReport: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SectionCard(
            title = "Cách 4: MacroDroid / Tasker / Good Lock Routines+",
            subtitle = "Các thông số copy sẵn để kiểm thử kích hoạt từ ứng dụng tự động hóa bên thứ 3."
        ) {
            CopyableParamRow("Intent Action bắt rút S Pen", "com.samsung.pen.INSERT", onCopyText)
            CopyableParamRow("Extra (Boolean)", "penInsert = false", onCopyText)
            CopyableParamRow("Package Excalidraw Sketch", "com.excalidraw.android", onCopyText)
            CopyableParamRow("Deep Link mở S Pen Lab", "spenlab://launch?source=macrodroid", onCopyText)
            CopyableParamRow("Broadcast Trigger S Pen Lab", AutomationTriggerReceiver.ACTION_AUTOMATION_TRIGGER, onCopyText)

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = onTestAutomationTrigger,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Test Broadcast C4")
                }
                Button(
                    onClick = onCopyReport,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Copy toàn bộ báo cáo")
                }
            }
        }
    }
}

@Composable
private fun LiveEventLogTab(
    events: List<LabEvent>,
    onCopyReport: () -> Unit,
    onClear: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(onClick = onCopyReport, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Copy báo cáo gửi lại")
            }
            OutlinedButton(onClick = onClear) {
                Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Xóa")
            }
        }

        Spacer(Modifier.height(8.dp))

        if (events.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Chưa có log nào.\nHãy bật Cách 1 rồi thử rút/cắm S Pen!",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(events, key = { it.id }) { ev ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = ev.category.tag,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = ev.timeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = ev.title,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (ev.detail.isNotBlank()) {
                                Text(
                                    text = ev.detail,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = if (granted) Color(0xFF15803D) else Color(0xFFDC2626),
            modifier = Modifier.size(19.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = if (granted) "Đã bật" else "Cấp quyền →",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (granted) Color(0xFF15803D) else MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun StatusMetricRow(label: String, value: String, highlightPositive: Boolean? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = when (highlightPositive) {
                true -> Color(0xFF15803D)
                false -> Color(0xFFB45309)
                null -> MaterialTheme.colorScheme.onSurface
            }
        )
    }
}

@Composable
private fun CopyableParamRow(label: String, value: String, onCopy: (String, String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable { onCopy(label, value) }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
        }
        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
    }
}
