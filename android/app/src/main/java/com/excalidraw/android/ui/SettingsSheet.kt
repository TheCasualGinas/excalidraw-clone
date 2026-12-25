package com.excalidraw.android.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.excalidraw.android.model.FingerGestureAction
import com.excalidraw.android.model.GestureSettings
import com.excalidraw.android.model.ThemePreference
import com.excalidraw.android.spen.ShizukuSPenStatus
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    themePreference: ThemePreference,
    gestureSettings: GestureSettings,
    shizukuStatus: ShizukuSPenStatus,
    onDismiss: () -> Unit,
    onSelectTheme: (ThemePreference) -> Unit,
    onUpdateGestures: (GestureSettings) -> Unit,
    onToggleShizukuAutoLaunch: (Boolean) -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onToggleShizukuWake: (Boolean) -> Unit,
    onToggleShizukuInvert: (Boolean) -> Unit,
    onRequestNotesRole: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Cài đặt Bút, Cử chỉ & Giao diện",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            // 1. Theme (Follow System / Light / Dark)
            Text("Giao diện (Dark / Light Mode)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = themePreference == ThemePreference.SYSTEM,
                    onClick = { onSelectTheme(ThemePreference.SYSTEM) },
                    label = { Text("Theo thiết bị") }
                )
                FilterChip(
                    selected = themePreference == ThemePreference.LIGHT,
                    onClick = { onSelectTheme(ThemePreference.LIGHT) },
                    label = { Text("Sáng") }
                )
                FilterChip(
                    selected = themePreference == ThemePreference.DARK,
                    onClick = { onSelectTheme(ThemePreference.DARK) },
                    label = { Text("Tối") }
                )
            }

            HorizontalDivider()

            // 2. Smart Drawing: Procreate QuickShape
            Text("Tự sửa hình (QuickShape)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)

            val holdSecLabel = formatHoldSeconds(gestureSettings.quickShapeHoldMs)
            SettingSwitchRow(
                title = "Tự sửa hình kiểu Procreate (QuickShape)",
                subtitle = "Vẽ bằng bút rồi giữ yên ~$holdSecLabel: nắn Đường thẳng, Elip (giữ thêm → Tròn), Chữ nhật (giữ thêm → Vuông), Tam giác",
                checked = gestureSettings.quickShapeEnabled,
                onCheckedChange = { onUpdateGestures(gestureSettings.copy(quickShapeEnabled = it)) }
            )

            if (gestureSettings.quickShapeEnabled) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Thời gian giữ yên",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = holdSecLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = gestureSettings.quickShapeHoldMs
                            .coerceIn(GestureSettings.MIN_QUICK_SHAPE_HOLD_MS, GestureSettings.MAX_QUICK_SHAPE_HOLD_MS)
                            .toFloat(),
                        onValueChange = { raw ->
                            val snapped = ((raw / 50f).roundToInt() * 50).coerceIn(
                                GestureSettings.MIN_QUICK_SHAPE_HOLD_MS,
                                GestureSettings.MAX_QUICK_SHAPE_HOLD_MS
                            )
                            if (snapped != gestureSettings.quickShapeHoldMs) {
                                onUpdateGestures(gestureSettings.copy(quickShapeHoldMs = snapped))
                            }
                        },
                        valueRange = GestureSettings.MIN_QUICK_SHAPE_HOLD_MS.toFloat()..GestureSettings.MAX_QUICK_SHAPE_HOLD_MS.toFloat(),
                        steps = ((GestureSettings.MAX_QUICK_SHAPE_HOLD_MS - GestureSettings.MIN_QUICK_SHAPE_HOLD_MS) / 50) - 1,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(400 to "0.4s", 700 to "0.7s", 1000 to "1.0s", 1500 to "1.5s", 2000 to "2.0s").forEach { (ms, lbl) ->
                            FilterChip(
                                selected = gestureSettings.quickShapeHoldMs == ms,
                                onClick = { onUpdateGestures(gestureSettings.copy(quickShapeHoldMs = ms)) },
                                label = { Text(lbl, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }
            }

            HorizontalDivider()

            // 3. Stylus Priority & Customizable Finger Gestures
            Text("Thao tác Bút S Pen & Ngón tay", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Nút bên hông bút S Pen",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    com.excalidraw.android.model.SPenButtonMode.entries.forEach { mode ->
                        FilterChip(
                            selected = gestureSettings.sPenButtonMode == mode,
                            onClick = { onUpdateGestures(gestureSettings.copy(sPenButtonMode = mode)) },
                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }

            SettingSwitchRow(
                title = "Ưu tiên bút S Pen (mặc định dùng bút)",
                subtitle = "Bút luôn vẽ/tẩy; ngón tay thực hiện các cử chỉ tùy chỉnh bên dưới",
                checked = gestureSettings.stylusPriority,
                onCheckedChange = { onUpdateGestures(gestureSettings.copy(stylusPriority = it)) }
            )

            SettingSwitchRow(
                title = "Cảm ứng lực nhấn bút S Pen",
                subtitle = "Tự động đậm/nhạt theo lực đè bút (tắt đi để nét đều tăm tắp siêu mượt như vẽ tay)",
                checked = gestureSettings.stylusPressureEnabled,
                onCheckedChange = { onUpdateGestures(gestureSettings.copy(stylusPressureEnabled = it)) }
            )

            if (gestureSettings.stylusPriority) {
                GestureSelectorRow(
                    title = "Kéo 1 ngón tay",
                    selected = gestureSettings.oneFingerDrag,
                    options = GestureSettings.oneFingerDragOptions,
                    onSelect = { onUpdateGestures(gestureSettings.copy(oneFingerDrag = it)) }
                )
            }

            GestureSelectorRow(
                title = "Chạm 2 ngón tay",
                selected = gestureSettings.twoFingerTap,
                options = GestureSettings.multiTapOptions,
                onSelect = { onUpdateGestures(gestureSettings.copy(twoFingerTap = it)) }
            )

            GestureSelectorRow(
                title = "Chạm 3 ngón tay",
                selected = gestureSettings.threeFingerTap,
                options = GestureSettings.multiTapOptions,
                onSelect = { onUpdateGestures(gestureSettings.copy(threeFingerTap = it)) }
            )

            HorizontalDivider()

            // 4. Shizuku S Pen Auto-Launch (No-Root) & Lockscreen Notes Role
            Text("Rút S Pen tự mở app (Shizuku — Không Root)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)

            val shizukuDesc = when {
                !shizukuStatus.shizukuRunning -> "Shizuku chưa chạy — hãy mở app Shizuku bấm Start trước"
                !shizukuStatus.permissionGranted -> "Shizuku đang chạy — bấm Cấp quyền để kích hoạt"
                shizukuStatus.isListening -> "ĐANG LẮNG NGHE (${shizukuStatus.activeNode}) — rút S Pen là mở ngay!"
                shizukuStatus.pausedInForeground -> "ĐÃ SẴN SÀNG — tự động nghe ngầm khi bạn thoát app / tắt màn hình"
                else -> "Shizuku sẵn sàng — bật công tắc bên dưới"
            }

            SettingSwitchRow(
                title = "Tự mở Excalidraw khi rút S Pen",
                subtitle = shizukuDesc,
                checked = shizukuStatus.enabled,
                onCheckedChange = onToggleShizukuAutoLaunch
            )

            if (shizukuStatus.shizukuRunning && !shizukuStatus.permissionGranted) {
                FilledTonalButton(
                    onClick = onRequestShizukuPermission,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Cấp quyền Shizuku cho Excalidraw Sketch")
                }
            }

            if (shizukuStatus.enabled) {
                SettingSwitchRow(
                    title = "Đánh thức màn hình khi tắt",
                    subtitle = "Tự bật sáng màn hình khi rút S Pen lúc khóa máy",
                    checked = shizukuStatus.wakeScreen,
                    onCheckedChange = onToggleShizukuWake
                )
                SettingSwitchRow(
                    title = "Đảo cực cảm biến bút (0 ↔ 1)",
                    subtitle = "Bật nếu cắm bút vào lại mở app thay vì rút bút ra",
                    checked = shizukuStatus.invertPolarity,
                    onCheckedChange = onToggleShizukuInvert
                )
            }

            OutlinedButton(
                onClick = onRequestNotesRole,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Đặt làm App Ghi chú mặc định (phím tắt màn hình khóa)")
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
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
private fun GestureSelectorRow(
    title: String,
    selected: FingerGestureAction,
    options: List<FingerGestureAction>,
    onSelect: (FingerGestureAction) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            options.forEach { action ->
                FilterChip(
                    selected = selected == action,
                    onClick = { onSelect(action) },
                    label = { Text(action.label, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }
    }
}

private fun formatHoldSeconds(ms: Int): String {
    val clamped = ms.coerceIn(GestureSettings.MIN_QUICK_SHAPE_HOLD_MS, GestureSettings.MAX_QUICK_SHAPE_HOLD_MS)
    val sec = clamped / 1000f
    return if (clamped % 100 == 0) {
        String.format(Locale.US, "%.1fs", sec)
    } else {
        String.format(Locale.US, "%.2fs", sec)
    }
}
