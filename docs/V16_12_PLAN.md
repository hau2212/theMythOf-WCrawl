# V_16.12_beta: Tái kiến trúc toàn diện UI/UX (Linear / Vercel Minimalist) & Đồng bộ hai chiều WCrawl Web + Swing

Nền: `V_15.11_beta`. Đổi kiến trúc lớp giao diện (đồng bộ 2 chiều toàn bộ thuật toán `Engine` với WCrawl Web App + thống nhất hệ thiết kế Linear/Vercel trên cả Web & Swing) kèm nâng cấp toàn diện tính năng, thao tác, nút, góc bo, bảng, form -> **V_16.12_beta** (`major=16`, `minor=12`, kênh `beta`).

## 1. Bộ kỹ năng & tiêu chuẩn UI/UX áp dụng

1. **`ui-ux-pro-max`** (Design System Intelligence — App Shell, Density `8/10`, Variance `3/10`, Motion `2/10`):
   - Bố cục App Shell tiêu chuẩn công cụ kỹ thuật: Sidebar nhóm tác vụ + Thanh điều khiển ngữ cảnh cố định + Bảng mật độ cao có lọc nhanh + Drawer chi tiết Master-Detail.
   - Quy tắc chống nhảy layout (Content Jumping & Compact Label Overflow): khóa không gian số bằng `tabular-nums`, cố định độ rộng tối thiểu của badge/pill đếm số, `min-width: 0` trên mọi phần tử co giãn, không bao giờ để chip/badge rớt xuống dòng 2.
2. **`web-design-guidelines`** (Vercel Web Interface Guidelines):
   - `scrollbar-gutter: stable` chống giật trang khi thanh cuộn xuất hiện/ẩn.
   - Tách lớp Modal / Command Palette (`Ctrl+K`) độc lập hoàn toàn khỏi luồng cập nhật nền 2 giây, giữ nguyên vị trí cuộn (`scrollTop`) và trạng thái mở `<details>` / focus ô nhập liệu.
   - Mọi ô nhập trong Form đều có `<label>` hiển thị rõ, gợi ý ngắn và báo lỗi ngay cạnh trường (inline validation).
3. **`frontend-design`** (Anthropic Design Studio Principles):
   - **Tĩnh lặng khi bình thường, chỉ lên màu khi cần chú ý**: nền trung tính Slate sạch sẽ, **1 màu nhấn duy nhất** (Cobalt Blue trên Web / Accent của theme trên Swing), loại bỏ hoàn toàn nền cầu vồng loang lổ trên cây nhánh; màu ngữ nghĩa (Đỏ / Cam / Vàng / Xanh) chỉ xuất hiện cho trạng thái kết luận hoặc cảnh báo.
   - **Bo góc đồng bộ 6px – 10px**: nút / ô nhập / chip `6px`, thẻ / khung bảng / modal `10px`, công tắc gạt `999px` (pill).

## 2. Chống tuyệt đối lỗi nhảy chữ, cắt chữ (Zero Layout Shift)

| Nơi gặp ở bản cũ | Nguyên nhân | Cách giải quyết triệt để ở V_16.12 |
|---|---|---|
| Thanh trên cùng Swing (`MainPanel`) | Nút & nhãn dồn quá 1100px (`1180px`), chữ bị cắt `"Ord..."`, `"Chi ..."`, `"De..."`, số đếm đổi chữ số làm dịch nút bên cạnh | Thu gọn kiến trúc 1 dòng chuẩn `< 960px`, đặt `minWidth` cố định theo chữ số cho các `Pill` số đếm, tối ưu `Breadcrumb` bo góc 6px gọn sắc nét |
| Thanh phụ `TreeTab` (`"6 nhánh, 11 API · Nhánh đang"` bị cắt cụt) | Hai `FlowLayout` trái-phải tranh chỗ trong cùng 1 hàng với 9 nút bên phải | Chuyển sang `BorderLayout` chuẩn với ≤ 5 cụm thao tác chính, gom thao tác phụ gọn gàng, nhãn tóm tắt tự co giãn mượt không bao giờ đứt chữ |
| Cây nhánh Swing (`BranchColorPainter`) | Tô nền `0.6` đè màu cầu vồng đậm lên toàn bộ chiều ngang từng dòng | Giữ vạch chỉ báo mảnh 3px tinh tế ở mép trái, giảm nền nhánh về mức cực dịu (`0.06`), bỏ viền rối cho trạng thái bình thường |
| Bản Web WCrawl (`app.js`) | `refresh()` mỗi 2 giây gọi `replaceChildren` xóa trắng DOM, đóng `<details>`, mất cuộn, giật thanh cuộn | Tách `#modalRoot` & `#paletteRoot` khỏi `#main`; hoãn vẽ lại bảng khi đang bôi đen hoặc gõ trong `#main`; bảo toàn `scrollTop` / `scrollLeft` & trạng thái mở; thêm `scrollbar-gutter: stable` + `tabular-nums` |

## 3. Đồng bộ đầy đủ thao tác Web WCrawl với thuật toán `Engine` (Không che dữ liệu cá nhân)

Theo yêu cầu sử dụng cá nhân trên máy cục bộ (`127.0.0.1` + khóa phiên `HttpOnly; SameSite=Strict` + kiểm tra `Host` / `Origin` + `X-WCrawl: 1`):
- **Hiển thị nguyên bản 100% (không che token / cookie / mật khẩu)** trên giao diện Web cục bộ: Raw HTTP Request & Response đầy đủ header `Authorization` / `Cookie`, đầy đủ giá trị Header/Cookie của từng Vai trò kèm giải mã JWT trực tiếp, đầy đủ cấu hình Server Tracking & Elastic.
- **Mọi thao tác cốt lõi thực hiện trực tiếp trên Web, gọi đúng thuật toán chuẩn của `Engine`**:
  1. **Điều khiển nhanh & Command Palette (`Ctrl+K`)**: bật/tắt Ghi API, bật/tắt Tự gửi theo vai trò, đổi/tạo Nhánh đang ghi, đổi Tài khoản Crawl, bật/tắt & cấu hình Cổng chặn Proxy, hủy hàng đợi đang gửi, tìm nhanh & chạy lệnh bằng bàn phím.
  2. **API & Chi tiết (Master-Detail 4 tab)**: lọc theo trạng thái / method / nhánh, chọn nhiều dòng để Xác nhận nhánh / Chuyển nhánh / Test quyền / Đẩy Repeater / Ẩn / Xóa; **Composer Sửa & Gửi trực tiếp** (chọn Bản gốc hoặc Vai trò, sửa Raw HTTP, Gửi thử ngay trên luồng nền `JCrawl-web-N` không chặn EDT, Lưu vào API, Khôi phục bản gốc).
  3. **Nhánh**: xem cây phân cấp & bảng, đặt làm nhánh đang ghi, tạo nhánh mới/nhánh con, đổi tên/gộp nhánh (kèm xem trước số nhánh con & API ảnh hưởng), xóa nhánh.
  4. **Phân quyền & Vai trò**: chạy Test quyền hàng loạt hoặc từng vai trò; thêm/sửa/xóa/bật-tắt Vai trò và toàn bộ quy tắc Header/Cookie (`REPLACE`, `ADD`, `REMOVE`, `COOKIE_SET`, `COOKIE_REMOVE`), kiểm tra hạn JWT trực quan.
  5. **Lỗi (`BugMark`)**: tạo lỗi mới, đổi mức độ / trạng thái (`Đang nghi ngờ`, `Đã xác nhận`, `Đã sửa`, `Bỏ qua`), sửa ghi chú, xóa lỗi.
  6. **Chờ xử lý (Inbox)**: sửa trực tiếp Raw Request đang chặn ở Proxy trước khi `Cho qua` / `Cho qua không lưu` / `Để sau` / `Hủy`; xác nhận hoặc đổi nhánh cho API mới ngay tại chỗ; duyệt `Chờ đẩy` Elastic.
  7. **Excel, Server & Cài đặt**: nạp danh sách mục tiêu (dán trực tiếp bảng TSV/CSV từ Excel hoặc đường dẫn file `.xlsx`), đọc lại Round từ Server, sửa Tên / Ghi chú / Phụ trách trên Server, chỉnh sửa và lưu trực tiếp toàn bộ Cài đặt `Config` (có kiểm tra Regex tức thì).

## 4. Kiểm thử & Xác minh

- Toàn bộ bộ test hiện có (57 suite, 251 test) + bộ test mới `V1612WebAndUiTest` xanh 100% (`./gradlew build`, `verifyJar`).
- Thanh đầu trang Swing đạt chuẩn `<= 1100px` ở mọi chế độ (khắc phục dứt điểm 3 test tràn khung cũ) và hiển thị trọn nhãn nút không cắt chữ.
- Kiểm tra trực quan bằng ảnh chụp thật cả Swing (`FlatLightLaf` / `FlatDarkLaf`) và Web WCrawl (`docs/images/v16_12_web_tong-quan.png`, `docs/images/v16_12_web_api_dark.png`, Modal, Command Palette, Mobile 375px `scrollW <= clientW`).
