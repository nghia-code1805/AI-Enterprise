# Giao diện nghiệp vụ

- **Trạng thái:** [Bản yêu cầu](yeu-cau.md) đã chốt 22 điểm; [bản thiết kế C1 lát 1](thiet-ke-c1-lat-1.md) và ADR 0072–0074 đã duyệt. Lát 1 của C1 (năm phần 1a–1e) đã xong. [Bản thiết kế lát 2](thiet-ke-c1-lat-2.md) (danh mục và nhập tệp) đã duyệt; phần 2a (lõi), 2b (danh mục nội bộ), 2c (nhà cung cấp, liên kết bù trừ) và 2d (nhập từ tệp) đã xong. [Bản thiết kế lát 3](thiet-ke-c1-lat-3.md) (người dùng, vai trò, luồng duyệt, cài đặt) đã duyệt; phần 3a (lõi) và 3b (người dùng, giao vai trò, yêu cầu tài khoản) đã xong.
- **Nguồn:** nhóm C của [danh sách việc tồn](../viec-ton.md)

## Việc chính

- [ ] **C1. Nền và quản trị**
  - [x] Lát 1: phần lõi (1a tìm và tra tên, 1b hàng chờ duyệt, 1c phạm vi đơn vị), khung màn hình và khách hàng (1d), đơn bán và trang chủ (1e)
  - [x] Lát 2: các danh mục còn lại và nhập tệp Excel (2a phần lõi, 2b danh mục nội bộ, 2c nhà cung cấp và liên kết bù trừ, 2d nhập tệp)
  - [ ] Lát 3: người dùng, vai trò, luồng duyệt, cài đặt, yêu cầu tài khoản
- [ ] **C2. Mua, bán, kho**
- [ ] **C3. Kế toán và tiền**
- [ ] **C4. Sản xuất và chất lượng**
- [ ] **C5. Nhân sự và lương**
- [ ] **C6. Báo cáo quản trị**

## Cổng kiểm tra

- [ ] Sáu luồng ở mục 9 của [bản yêu cầu](yeu-cau.md) chạy tự động trên trình duyệt

## Nhật ký

| Ngày | Việc |
|---|---|
| 2026-12-28 | Soát API và khung giao diện, viết bản yêu cầu với 22 điểm cần chốt. Phát hiện lõi chưa lọc chứng từ theo đơn vị khi xem, lệch đặc tả mục 10.1. Người dùng chốt cả 22 điểm theo đề xuất |
| 2026-12-28 | Viết ADR 0072–0074 và thiết kế C1 lát 1 (18 quyết định TK-206…TK-223). Thử tìm không dấu trên PostgreSQL 17: 50.000 mặt hàng khoảng 18 ms. Phát hiện năm phân hệ chưa kiểm đơn vị cả khi ghi. Người dùng duyệt cả 18 quyết định |
| 2026-12-28 | Code phần 1a của lát 1: tìm theo chữ không phân biệt dấu ở bảy danh mục, đơn bán, báo giá; `GET /api/labels/{loại}`; `/api/me` nêu quyền cần hai lớp. 1.296 test đơn vị và 1.478 test tích hợp qua, bỏ qua 1 (`ReportSpeedIT`); chạy thử bản đóng gói và nâng cấp với 20.000 khách hàng qua |
| 2026-12-28 | Code phần 1b của lát 1: mục lục chứng từ `plt.document_index`, hàng chờ duyệt (36 loại chứng từ, năm việc của danh mục), chứng từ của tôi, trạng thái duyệt của từng chứng từ. Hàng chờ và nút duyệt được so với kết quả bấm duyệt thật ở 11 kiểu người, sáu tình trạng. 1.302 test đơn vị và 1.500 test tích hợp, 0 hỏng, bỏ qua 1 (`ReportSpeedIT`); chạy thử bản đóng gói qua; nâng cấp từ 1a với 3.000 phiếu cũ: tất cả vào mục lục, đúng số liệu |
| 2026-12-28 | Code phần 1c của lát 1: báo giá và đơn bán lọc theo phạm vi đơn vị khi xem và khi ghi; vai trò duyệt giao ở đơn vị cấp trên có hiệu lực ở cấp dưới; `DocumentScopeCoverageTest` giữ 34 loại chưa áp. 1.303 test đơn vị và 1.508 test tích hợp, 0 hỏng, bỏ qua 1 (`ReportSpeedIT`); chạy thử bản đóng gói qua; không có migration, không đổi API |
| 2026-12-28 | Code phần 1d của lát 1: khung màn hình dùng chung (danh sách có bộ lọc trên địa chỉ trang, ô nhập, bảng dòng hàng, hỏi trước khi rời trang, hỏi hai lớp trước khi sửa) và màn hình khách hàng đủ bốn thẻ. Sửa một lỗi có từ trước: mỗi lần lọc danh sách tải hai lần. `npm run verify` qua (1.329 test giao diện, 155 test công cụ); 5 kịch bản trên trình duyệt với lõi và Keycloak thật qua, trong đó một kịch bản khách hàng hai người dùng; lõi 1.303 test đơn vị và 1.508 test tích hợp, 0 hỏng, bỏ qua 1 (`ReportSpeedIT`); chạy thử bản đóng gói qua. Thẻ tài khoản ngân hàng mới kiểm bằng test giao diện, chưa chạy trên lõi thật |
| 2026-12-28 | Code phần 1e, xong lát 1: màn hình đơn bán (danh sách, lập, sửa, gửi duyệt, duyệt, trả về, đóng), trang chủ, hàng chờ duyệt, số việc chờ ở menu, menu thu gọn trên điện thoại. `DocumentDesk` và danh mục loại chứng từ dùng lại cho các màn hình sau. Luồng bảy bước ở mục 8 của thiết kế chạy tự động với lõi, core-worker, Keycloak và vai trò mẫu thật. Chạy thật tìm ra: người đã trả về đơn không duyệt được lượt sau (luật có sẵn, hộp thoại nay báo trước), nhãn đọc của nút lẫn ký tự biểu tượng, lịch sử có dòng "Sửa" thừa sau mỗi lần gửi. `npm run verify` qua (1.392 test giao diện, 156 test công cụ); 6 kịch bản trên trình duyệt qua; lõi không đổi mã, 1.303 test đơn vị qua, test tích hợp không chạy lại (lần gần nhất ở phần 1d) |
| 2026-12-28 | Viết thiết kế C1 lát 2 (16 quyết định TK-224…TK-239). Khảo sát tìm ra năm chỗ lõi chưa đủ (LO-9…LO-13), đáng kể nhất: với vai trò mẫu, không ai nhập được tệp khách hàng, nhà cung cấp và số dư đầu kỳ. Người dùng duyệt cả 16 quyết định |
| 2026-12-28 | Code phần 2a của lát 2: vai trò mẫu nhập được tệp của mọi loại mình tạo được, chỉ thấy loại và lần nhập của mình, xem lỗi từng dòng qua API; địa chỉ, điện thoại của pháp nhân và chi nhánh, in trên sổ kế toán và gửi kèm hóa đơn điện tử. 1.305 test đơn vị và 1.513 test tích hợp qua, 0 hỏng, bỏ qua 1 (`ReportSpeedIT`); `npm run verify` qua (1.392 test giao diện, 156 test công cụ); chạy thử bản đóng gói qua. Đặc tả không phải sửa vì không nêu tới mức cột |
| 2026-12-28 | Code phần 2b của lát 2: màn hình cơ cấu tổ chức (cây), đơn vị tính, mặt hàng (đơn vị quy đổi, mã vạch), kho và vị trí (cây), ngoại tệ và tỷ giá. Nền chung cho danh mục tạo, sửa thẳng ở `features/masterdata/common`. Không đổi lõi, không có migration, không đổi API. `npm run verify` qua (1.436 test giao diện, 156 test công cụ, gói đầu 921 kB); xem 15 màn hình trên bản production với máy chủ giả. Bộ e2e với lõi thật chạy sau, cùng phần 2d: qua |
| 2026-12-28 | Code phần 2c của lát 2: màn hình nhà cung cấp, dùng chung form, thẻ và khung trang với khách hàng (`features/masterdata/partners`); liên kết bù trừ (cặp gợi ý cùng mã số thuế, đề nghị, duyệt, ngừng). Việc nhà cung cấp mới, đổi tên nhà cung cấp và liên kết bù trừ ở hàng chờ duyệt nay mở được. Duyệt đổi tên, mã số thuế hỏi xác thực hai lớp trước khi viết ý kiến. Không đổi lõi. `npm run verify` qua (1.456 test giao diện, 156 test công cụ, gói đầu 922 kB). Bộ e2e với lõi thật chạy sau, cùng phần 2d: qua |
| 2026-12-28 | Code phần 2d của lát 2: trang "Nhập từ tệp" cho cả 31 loại tệp (`features/imports`): tải mẫu, chọn hoặc kéo thả tệp, xem từng dòng lỗi, ghi hoặc hủy, lịch sử nhập; nút "Nhập từ tệp" ở danh sách khách hàng, nhà cung cấp, mặt hàng, kho. Danh mục loại tệp có test đối chiếu tên loại và quyền với lõi. Luồng tự động sáu bước của thiết kế viết ở `e2e/masterdata.spec.ts`. Không đổi lõi. `npm run verify` qua (1.481 test giao diện, 157 test công cụ, gói đầu 922 kB). Bộ e2e với lõi thật (bảy luồng) qua; lần đầu luồng danh mục đỏ ở bước cuối vì bài kiểm ghi thiếu loại tệp tồn kho đầu kỳ mà nhân viên bán hàng nhập được, sửa bài kiểm rồi chạy lại qua |
| 2026-12-28 | Viết thiết kế C1 lát 3 (18 quyết định TK-240…TK-257). Phát hiện ba lỗ hổng phân quyền ở lõi: quyền quản trị giao ở một chi nhánh dùng được cho cả doanh nghiệp, quản trị tự nâng quyền, thu hồi được người quản trị cuối cùng. Người dùng duyệt cả 18 quyết định |
| 2026-12-28 | Code phần 3a của lát 3 (lõi): ba luật quản trị (quyền phải giao ở toàn doanh nghiệp, không tự nâng quyền, luôn còn một người quản trị), lọc và tìm người dùng, vai trò; yêu cầu mở lại tài khoản; danh sách loại luồng duyệt và năm cảnh báo cấu hình; báo cáo ngoại lệ lúc giao vai trò; tra tên vai trò. 1.311 test đơn vị và 1.529 test tích hợp qua, 0 hỏng, bỏ qua 1 (`ReportSpeedIT`); `npm run verify` qua với kiểu API sinh lại (1.481 test giao diện, 157 test công cụ) |
| 2026-12-28 | Code phần 3b của lát 3: màn hình người dùng (tìm, lọc người chưa có vai trò), giao và thu hồi vai trò (buộc chọn nơi có hiệu lực, xung đột tách nhiệm thì Giám đốc nhập lý do hoặc quản trị sao chép liên kết gửi Giám đốc), khóa và mở lại tài khoản, yêu cầu tài khoản từng người hoặc từ tệp CSV, dòng nhắc ở trang chủ. Không đổi lõi. `npm run verify` qua (1.501 test giao diện, 157 test công cụ, gói đầu 922 kB); xem các màn hình trên bản production với máy chủ giả. Luồng với lõi thật viết ở phần 3d |
