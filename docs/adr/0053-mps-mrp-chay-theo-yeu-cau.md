# ADR 0053: MPS và MRP chạy khi người dùng yêu cầu, qua outbox

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-23
- **Liên quan:** mục 4.3 bước 1–2, mục 9.1; ADR 0002 (outbox), ADR 0017 (khung job); bản yêu cầu GĐ 3 Q-4, Q-6, H-1 đến H-5; điểm chưa chốt "Job `@Scheduled` của module nghiệp vụ" của `.claude/CLAUDE.md`

## Bối cảnh

MRP phải chạy ở core-worker để không làm chậm màn hình nhập liệu. Khung job hiện chỉ `platform` dùng được, và mở nó cho module nghiệp vụ là một điểm chưa chốt. Trong khi đó module nghiệp vụ đã có một đường chạy việc ở worker: handler outbox, theo tenant, có thử lại, có quyền khai báo.

Đặc tả không nói MRP chạy theo lịch hay theo yêu cầu, và không nói các thông số hoạch định (thời gian chờ, tồn an toàn, bội số lô) nằm ở đâu.

Người dùng chốt theo đề xuất ngày 2026-12-23.

## Quyết định

1. **MRP chạy theo yêu cầu.** `POST /api/mrp-runs` ghi một dòng `mfg.mrp_run` và phát sự kiện `mfg.MrpRequested` cùng transaction; handler ở worker tính và ghi đề xuất. Mỗi tenant một lần chạy đang mở. Giao diện biết xong qua `GET /api/updates`.
2. **Tính lại toàn bộ mỗi lần.** Đề xuất chưa chuyển đổi của lần chạy trước bị thay. Đề xuất không phải chứng từ: người dùng chọn rồi chuyển thành đề nghị mua hoặc lệnh sản xuất **nháp**, sau đó đi luồng duyệt thường.
3. **MPS là danh sách kế hoạch do người lập kế hoạch giữ** (mặt hàng, ngày cần, số lượng). Hệ thống gợi ý từ số lớn hơn giữa dự báo tháng và đơn bán chưa giao; người dùng sửa được. MRP chỉ đọc kế hoạch này, không tự đọc đơn bán.
4. **Thông số hoạch định ở `mfg.item_planning`**, không ở `md.item`: mỗi loại dữ liệu một chủ, và chỉ sản xuất dùng.
5. **Không tính năng lực máy.** Ngày bắt đầu lùi theo thời gian chờ.
6. **`manufacturing` phụ thuộc gói gốc `sales` và `purchasing`** để đọc đơn bán chưa giao, đơn mua chưa nhận và tạo đề nghị mua nháp. Hai module kia không biết `manufacturing`.

Phương án đã loại:

- **Job hằng đêm.** Cần mở khung job, và người lập kế hoạch vẫn muốn chạy lại ngay sau khi sửa.
- **Chạy trong request.** Trái mục 9.1.
- **Để `sales` gọi `manufacturing` khi có đơn MTO.** Tạo vòng phụ thuộc.

## Hệ quả

- Không cần hạ tầng mới. Điểm chưa chốt về job của module nghiệp vụ **vẫn mở**.
- Worker xử lý sự kiện lần lượt, nên một lần MRP dài làm chậm việc hạch toán của mọi tenant trong lúc đó. Chấp nhận khi MRP chạy vài giây; phải đo ở lát MRP.
- Handler không được ném lỗi nghiệp vụ (sẽ bị thử lại vô ích): lỗi như BOM thiếu ghi vào kết quả của lần chạy.
- Xem lại khi: MRP chạy quá khoảng 30 giây, hoặc doanh nghiệp cần chạy theo lịch.
