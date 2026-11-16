# Thiết kế: App kiểm tra máy theo khu vực bằng RFID (fixedAsset_v2)

Ngày: 2026-11-16 · Thiết bị: Chainway C72 (UHF RFID, Android)

## 1. Mục đích

Người dùng cầm C72 đi trong xưởng, bật quét, và biết ngay máy nào trong khu vực đã quét thấy, máy nào còn thiếu. Kết quả thiếu mã nào của từng khu vực được lưu lại để xem và xuất sau.

Bản này chỉ kiểm tra sự có mặt theo danh sách đã cấu hình trong DB. Ghi kết quả hay log khu vực vào SQL Server để sang bản sau, khi người dùng cấp thêm quyền ghi.

## 2. Mục tiêu / Không làm / Không được xảy ra

**Mục tiêu**
- Hai chế độ quét: **1 khu vực** và **nhiều khu vực** (mục 6).
- Quét RFID liên tục bằng nút cò, đánh dấu máy đã quét theo thời gian thực, mỗi khu vực có bộ đếm `đã quét / tổng`.
- Lưu lại mã thiếu của từng khu vực, xem lịch sử, xuất CSV.

**Không làm (bản này)**
- Ghi bất kỳ dữ liệu nào vào SQL Server.
- Gắn thẻ hoặc sửa liên kết thẻ ↔ máy trên app.
- Đăng nhập hay phân quyền người dùng.
- Chạy offline (mạng Wi-Fi ổn định toàn xưởng, do người dùng xác nhận).

**Không được xảy ra**
- Tài khoản hay mật khẩu SQL Server nằm trên máy C72.
- Ở chế độ 1 khu vực: tính máy của khu vực khác vào khu vực đang quét, hoặc tự đổi khu vực.
- Lẫn máy giữa các xưởng có cùng tên `PositionAA`.

## 3. Dữ liệu nguồn (đã kiểm tra trên DB ngày 2026-11-16)

| Bảng | Cột dùng | Ghi chú |
|---|---|---|
| `KVH.dbo.FixedAssetRFID` | `CodeRFID` (EPC, hex in hoa, 24 ký tự), `CodeMachine` | Hiện có 3 dòng, quan hệ 1 thẻ ↔ 1 máy |
| `F2Database.dbo.F2_FIXED_ASSET` | `MachineCode` (duy nhất), `FAName`, `Factory`, `Floor`, `PositionAA` | 2.474 máy |

- Nối 2 bảng qua `FixedAssetRFID.CodeMachine = F2_FIXED_ASSET.MachineCode`. Hai bảng nằm ở 2 database khác nhau trên cùng server `192.168.122.2`.
- **Khu vực = cặp (`Factory`, `PositionAA`)**, vì `PositionAA` trùng tên giữa các xưởng (ví dụ A1-1 có 21 máy ở Factory 2 và 5 máy ở Factory 3). Đã thống nhất với người dùng.
- Danh sách máy cần kiểm của một khu vực = **toàn bộ máy** có cùng (`Factory`, `PositionAA`). Máy **chưa gắn thẻ vẫn tính là thiếu**, người dùng sẽ gắn bổ sung sau.
- Có 2 máy không có `PositionAA`: loại khỏi danh sách khu vực.

## 4. Cách tiếp cận

| Cách | Ưu | Nhược |
|---|---|---|
| **A. API Spring Boot ↔ App (đã chọn)** | Tài khoản SQL chỉ nằm trên server. Bản sau thêm ghi log dễ. | Phải chạy thêm API trên máy chủ nội bộ. |
| B. App nối thẳng SQL bằng JDBC | Nhanh, không cần backend | Tài khoản nằm trên thiết bị cầm tay. Bị loại. |
| C. Xuất file nạp vào máy | Không cần Wi-Fi | Dữ liệu dễ cũ, nạp tay. Bị loại. |

Người dùng chọn **A**.

## 5. Backend: mở rộng `Mobile_BE\scan-machine-api`

Code có sẵn: Java 17, Spring Boot 4.1.2 (webmvc + jdbc), `mssql-jdbc`, cổng 8080. Hiện DataSource autoconfig đang bị tắt và mới có `GET /api/ping`.

- Bật DataSource. Server, user và mật khẩu đọc từ **biến môi trường hoặc file cấu hình ngoài repo**, không commit vào code.
- Tài khoản: dùng **tài khoản hiện có**, có quyền SELECT trên cả 2 DB. Dùng **một DataSource** (kết nối vào `F2Database`) và truy vấn chéo DB bằng tên đầy đủ `KVH.dbo.FixedAssetRFID`. *Đề xuất của Claude:* về lâu dài nên tạo login chỉ đọc riêng cho API.
- Truy vấn bằng `JdbcTemplate`. Các endpoint đều trả JSON và chỉ đọc:

| Endpoint | Trả về |
|---|---|
| `GET /api/ping` | có sẵn, app dùng để kiểm tra kết nối |
| `GET /api/factories` | danh sách `Factory` |
| `GET /api/areas?factory=` | `[{factory, positionAA, total, tagged}]` |
| `GET /api/areas/machines?factory=&positionAA=` | `[{machineCode, faName, floor, codeRFID \| null}]` |
| `GET /api/tags` | `[{codeRFID, machineCode, factory, positionAA}]`: toàn bộ thẻ, dùng để tra thẻ thuộc khu vực nào |

## 6. App Android: `fixedAsset_v2`

**Nền tảng:** Kotlin, XML layout + ViewBinding (giống `scan_machine`), SDK `DeviceAPI_V2.0.3_20260313.aar`. Phần quét tái sử dụng logic đã chạy được trong `scan_machine/MainActivity.kt`:
- `RFIDWithUHFUART` init ngoài UI thread, `startInventoryTag()` / `stopInventory()`.
- Callback gộp thẻ trùng theo EPC, làm mới UI khoảng 200 ms một lần.
- Nút cò (keycode 139, 280, 291–296, 311–315, 591–596) bật/tắt quét. `free()` khi thoát.

Phần quét được tách khỏi Activity thành một lớp riêng để các màn hình dùng chung.

### 6.1 Màn hình

1. **Trang chính**
   - Chọn chế độ: **1 khu vực** / **nhiều khu vực**.
   - Ở chế độ 1 khu vực: chọn Xưởng, rồi chọn khu vực trong danh sách dạng `A1-1 · 21 máy · 3 đã gắn thẻ` (có ô tìm kiếm). Hoặc bóp cò quét luôn để thẻ đầu tiên tự xác định khu vực.
   - Nếu đang có phiên dở thì chỉ hiện "Tiếp tục phiên".
2. **Quét: chế độ 1 khu vực**
   ```
   Factory 2 · A1-1                 3 / 21
   [ ĐANG QUÉT ]  (bóp cò để bật/tắt)
   ⚠ A-2001 thuộc Factory 3 · A5 (sai khu vực)
   ✗ A-1508  CNC Auto Lathe ...      chưa quét
   ✗ A-xxxx  ...                     chưa gắn thẻ
   ✓ A-1039  CNC Swiss Type ...      đã quét
   [ HỦY ]                  [ FINISH ]
   ```
3. **Quét: chế độ nhiều khu vực**
   ```
   [ ĐANG QUÉT ]   2 khu vực
   ▼ Factory 2 · A1-1        3 / 21   (thiếu 18)
      ✗ A-1508 ...   ✗ A-xxxx ...   ✓ A-1039 ...
   ▶ Factory 3 · A5          12 / 46  (thiếu 34)
   [ HỦY ]                  [ FINISH ]
   ```
   Mỗi khu vực là một bảng thu gọn được, xếp theo thứ tự xuất hiện. Khu vực đủ máy được gắn nhãn "Đủ".
4. **Lịch sử:** các phiên đã kết thúc (chế độ, khu vực, `đã quét/tổng`, Hoàn thành/Thiếu, thời gian). Chạm vào để xem chi tiết từng khu vực, mã thiếu và máy sai khu vực. Có nút xuất CSV cho từng phiên, và nút "Xuất tất cả" ở màn Lịch sử.
5. **Cài đặt:** địa chỉ API (ví dụ `http://<ip>:8080`) kèm nút "Kiểm tra kết nối", và **công suất đọc** của đầu RFID (thanh trượt, để giảm việc đọc nhầm thẻ của khu vực bên cạnh).

Trạng thái mỗi máy: **Đã quét** / **Chưa quét** (có thẻ nhưng chưa thấy) / **Chưa gắn thẻ**. Hai trạng thái sau đều tính là thiếu. Trong bảng, máy thiếu xếp lên trên.

### 6.2 Luật trong phiên quét

Chung cho cả hai chế độ:
- Khi bắt đầu phiên, app tải `/api/tags`. EPC đọc được được chuẩn hóa (trim, in hoa) rồi tra trong danh sách này.
- Thẻ không có trong bảng: bỏ qua.
- **Chỉ có 1 phiên mở tại một thời điểm.** Phiên dở được lưu xuống máy, nên tắt app hay khởi động lại vẫn tiếp tục được.
- **Hủy:** xác nhận, rồi xóa phiên, không lưu vào lịch sử.
- **Finish khi còn thiếu:** xác nhận "Còn thiếu N máy, kết thúc?", rồi lưu phiên trạng thái **Thiếu** kèm mã thiếu của từng khu vực.
- Mất mạng khi tải dữ liệu: báo lỗi và có nút thử lại. Không có chế độ offline.

**Chế độ 1 khu vực**
- Khu vực = khu vực người dùng chọn. Nếu chưa chọn thì lấy khu vực của **thẻ hợp lệ đầu tiên** quét được. Sau đó khu vực bị khóa cho đến khi Finish hoặc Hủy.
- Thẻ thuộc khu vực đang quét: đánh dấu máy là Đã quét (chỉ lần đầu).
- Thẻ thuộc khu vực khác: hiện **banner** "Máy M thuộc F · P, sai khu vực. Cần Finish khu vực hiện tại trước", kèm tiếng bíp **một lần cho mỗi thẻ trong phiên**. Không chặn thao tác, không tính vào phiên. Thẻ này được **ghi lại là máy sai khu vực**.
- Quét đủ `đã quét = tổng` thì dừng quét, phiên **Hoàn thành** và tự lưu.

**Chế độ nhiều khu vực**
- Gặp thẻ của một khu vực chưa có trong phiên: gọi `/api/areas/machines` và thêm bảng mới cho khu vực đó, rồi đánh dấu máy.
- Không có cảnh báo khác khu vực, cũng không có "máy sai khu vực".
- Không tự kết thúc. Người dùng bấm Finish để lưu tất cả khu vực đã xuất hiện. Phiên **Hoàn thành** nếu mọi khu vực đều đủ, ngược lại là **Thiếu**.

### 6.3 Lưu trữ trên máy (Room)

- `ScanSession`: id, mode (`SINGLE` / `MULTI`), startedAt, finishedAt, status (`IN_PROGRESS` / `COMPLETED` / `INCOMPLETE`).
- `SessionArea`: sessionId, factory, positionAA, total, found, addedAt.
- `SessionItem`: sessionId, factory, positionAA, machineCode, faName, codeRFID (nullable), state (`SCANNED` / `NOT_SCANNED` / `NO_TAG`), scannedAt.
- `MisplacedTag` (chỉ dùng ở chế độ 1 khu vực): sessionId, codeRFID, machineCode, factory, positionAA (khu vực thật của máy), seenAt.
- Danh sách máy của khu vực được chụp lại tại thời điểm khu vực được thêm vào phiên.
- CSV (UTF-8 có BOM để Excel đọc được tiếng Việt) xuất vào thư mục Download. Mỗi dòng là một máy, cột: SessionId, Mode, Factory, PositionAA, MachineCode, FAName, CodeRFID, TrangThai (`DA_QUET` / `CHUA_QUET` / `CHUA_GAN_THE` / `SAI_KHU_VUC`), ThoiGianQuet, SessionStart, SessionEnd.

**Mạng:** HTTP nội bộ qua Wi-Fi, cần cho phép cleartext tới IP nội bộ.

## 7. Để người làm tự quyết

- Thư viện HTTP/JSON (ví dụ Retrofit + OkHttp), cách tổ chức ViewModel/coroutine.
- Chi tiết giao diện, màu sắc (có thể dùng lại `bg_pill_ok` / `bg_pill_missing` của `scan_machine`). Giá trị mặc định của công suất đọc.
- Cách chạy API (máy chủ nào, đóng gói service).
- Kiểm thử: luật phiên của cả hai chế độ viết dạng unit test không phụ thuộc SDK. Phần SDK kiểm tra trực tiếp trên C72.
