# Excalidraw Android (Native Kotlin / Jetpack Compose)

Ứng dụng vẽ phác thảo siêu nhẹ (offline 100%) được thiết kế riêng cho Android và tối ưu độ trễ thấp cho bút **Samsung S Pen** trên màn hình dọc **412dp**.

## Điểm nổi bật về kiến trúc

- **Tối ưu S Pen độ trễ thấp (`SketchCanvasView`)**:
  - Ưu tiên `MotionEvent.TOOL_TYPE_STYLUS` để vẽ trực tiếp (kèm `requestUnbufferedDispatch` giảm trễ hàng đợi vsync và ghép toàn bộ điểm lịch sử `historySize` 120Hz/240Hz).
  - Tự động nhận lực nhấn (`pressure`) để tạo nét thanh/đậm mượt mà.
  - **Nút bấm bên hông S Pen** (`BUTTON_STYLUS_PRIMARY` / `BUTTON_STYLUS_SECONDARY`): nhấn giữ (khi hover hoặc đang vẽ) chuyển tức thì sang **Eraser** (hiển thị vòng tẩy đỏ và badge `Eraser`), nhả ra quay lại công cụ cũ ngay lập tức.
  - **Ngón tay (`TOOL_TYPE_FINGER`)**: ở chế độ mặc định **S Pen Priority**, 1 ngón dùng để pan và 2 ngón để pinch-zoom, chống chạm lòng bàn tay (palm rejection). Có nút chuyển nhanh sang chế độ **Touch + S Pen** trên thanh công cụ trên cùng.

- **Hệ thống Layer gọn nhẹ cho màn hình dọc 412dp (`LayerPanelSheet`)**:
  - Mỗi layer có: **tên**, **thứ tự `zIndex`**, **ẩn/hiện (`isVisible`)**, **khóa (`isLocked`)**, **độ mờ (`opacity` 0%–100%)** và **thumbnail xem trước trực tiếp**.
  - Panel trượt (ModalBottomSheet) hỗ trợ thêm, xóa, đổi tên, nhân bản, gộp xuống (`Merge down`) và **kéo-thả (`≡`) để đổi thứ tự z-index**.

- **Cache bitmap 3 tầng (`LayerCacheManager`)**:
  - Tách riêng 3 bộ đệm bitmap: `belowActiveBitmap` (các layer dưới layer đang vẽ), `activeStaticBitmap` (các nét đã vẽ trên layer hiện tại, tối ưu append O(1) khi thêm nét mới), và `aboveActiveBitmap` (các layer phía trên).
  - Trong lúc S Pen đang kéo nét (`ACTION_MOVE`), không dựng lại cache nào — chỉ blit 3 bitmap và vẽ duy nhất nét đang kéo.
  - Khi pan/zoom bằng ngón tay, áp dụng biến đổi `Matrix` tức thì lên 3 bitmap cache để đạt 60–120fps và chỉ rasterize lại sắc nét khi kết thúc cử chỉ.

- **Lưu trữ & Xuất file offline hoàn toàn**:
  - Đóng gói sẵn font viết tay `Virgil` (`res/font/virgil_regular.ttf`) trong APK, không cần mạng.
  - Tự động lưu bản nháp đa layer vào bộ nhớ riêng của app (`autosave.excalidrawproj.json`).
  - **Lưu/Mở dự án gốc** (`.excalidrawproj.json`): giữ nguyên 100% thông tin layer (tên, z-index, ẩn/hiện, khóa, độ mờ).
  - **Xuất `.excalidraw` (v2)**: flatten các layer đang hiện theo đúng thứ tự `zIndex` từ dưới lên trên và nhân độ mờ layer vào từng đối tượng; tương thích với Excalidraw Web/Desktop.
  - **Xuất PNG** (gộp các layer đang hiện) & **Xuất SVG** (giữ cấu trúc nhóm `<g>` theo layer), hỗ trợ lưu qua SAF hoặc chia sẻ trực tiếp qua Android Share Sheet.

## Cách build

```bash
cd android
gradle testDebugUnitTest assembleDebug
```

File APK đầu ra: `android/app/build/outputs/apk/debug/app-debug.apk`.
