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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.excalidraw.android.io.HandwritingModelState
import com.excalidraw.android.model.FingerGestureAction
import com.excalidraw.android.model.GestureSettings
import com.excalidraw.android.model.ThemePreference
import com.excalidraw.android.spen.ShizukuSPenStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    themePreference: ThemePreference,
    gestureSettings: GestureSettings,
    shizukuStatus: ShizukuSPenStatus,
    handwritingModelState: HandwritingModelState = HandwritingModelState.NotDownloaded,
    hasImagePermission: Boolean = false,
    onDismiss: () -> Unit,
    onSelectTheme: (ThemePreference) -> Unit,
    onUpdateGestures: (GestureSettings) -> Unit,
    onDownloadHandwritingModel: () -> Unit = {},
    onRequestImagePermission: () -> Unit = {},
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

            // 2. Smart Drawing: Procreate QuickShape & Vietnamese/English Handwriting -> Script Text
            Text("Tự sửa hình & Chữ viết tay (Offline)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)

            SettingSwitchRow(
                title = "Tự sửa hình kiểu Procreate (QuickShape)",
                subtitle = "Vẽ bằng bút rồi giữ yên ~0.4s: nắn Đường thẳng, Elip (giữ thêm → Tròn), Chữ nhật (giữ thêm → Vuông), Tam giác",
                checked = gestureSettings.quickShapeEnabled,
                onCheckedChange = { onUpdateGestures(gestureSettings.copy(quickShapeEnabled = it)) }
            )

            SettingSwitchRow(
                title = "Chuyển chữ viết tay Việt + Anh → Text Script",
                subtitle = "Hiện nút 'Aa → Chữ' ngay phía trên thanh công cụ để đổi nét viết tay thành 1 dòng chữ font viết tay",
                checked = gestureSettings.handwritingToTextEnabled,
                onCheckedChange = { onUpdateGestures(gestureSettings.copy(handwritingToTextEnabled = it)) }
            )

            if (gestureSettings.handwritingToTextEnabled) {
                SettingSwitchRow(
                    title = "Tự động đổi chữ sau khi ngừng viết (~1.2s)",
                    subtitle = "Tự chuyển dòng chữ vừa viết mà không cần bấm nút (bấm Undo để quay lại nét viết tay)",
                    checked = gestureSettings.autoConvertHandwriting,
                    onCheckedChange = { onUpdateGestures(gestureSettings.copy(autoConvertHandwriting = it)) }
                )

                val modelLabel = when (handwritingModelState) {
                    HandwritingModelState.Ready -> "Gói nhận diện Việt + Anh (Offline): Đã sẵn sàng ✓"
                    HandwritingModelState.Downloading -> "Đang tải gói nhận diện Việt + Anh (~20 MB)..."
                    HandwritingModelState.NotDownloaded -> "Chưa tải gói offline (~20 MB — tự tải 1 lần khi dùng)"
                    is HandwritingModelState.Error -> "Lỗi tải gói: ${handwritingModelState.message}"
                }
                Text(
                    text = modelLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (handwritingModelState !is HandwritingModelState.Ready &&
                    handwritingModelState !is HandwritingModelState.Downloading
                ) {
                    FilledTonalButton(
                        onClick = onDownloadHandwritingModel,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Tải trước gói chữ Việt + Anh (Offline)")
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

            SettingSwitchRow(
                title = "Chụp màn hình → Rút bút tự dán (<30s)",
                subtitle = if (hasImagePermission || shizukuStatus.isListening) {
                    "Sẵn sàng ✓ — chụp màn hình rồi rút S Pen trong 30s sẽ tự mở Infinite Mode và dán ảnh làm lớp nền"
                } else {
                    "Bật Shizuku hoặc cấp quyền đọc Ảnh để tự dán ảnh chụp màn hình vào Infinite Mode"
                },
                checked = gestureSettings.autoImportScreenshotOnSPen,
                onCheckedChange = { enable ->
                    onUpdateGestures(gestureSettings.copy(autoImportScreenshotOnSPen = enable))
                    if (enable && !hasImagePermission && !shizukuStatus.isListening) {
                        onRequestImagePermission()
                    }
                }
            )

            if (gestureSettings.autoImportScreenshotOnSPen && !hasImagePermission) {
                FilledTonalButton(
                    onClick = onRequestImagePermission,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Cấp quyền đọc Ảnh chụp màn hình")
                }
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
