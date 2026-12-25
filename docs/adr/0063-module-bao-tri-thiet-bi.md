# ADR 0063: Bảo trì thiết bị là module thứ 12, phiếu bảo trì không mang tiền

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-25
- **Liên quan:** [mục 5](../spec/05-phan-he.md), [9](../spec/09-kien-truc.md), [13](../spec/13-lo-trinh.md); ADR 0001 (modular monolith), 0003 (hạch toán qua sự kiện), 0046 (phiếu kho), 0047 (đảo phụ thuộc), 0064 (việc theo lịch); bản yêu cầu GĐ 5 Q-15, Q-16, Q-18, BT-1 đến BT-6

## Bối cảnh

Đặc tả chỉ nhắc bảo trì thiết bị (CMMS) như một việc của giai đoạn mở rộng. Lõi có đúng 11 module; thêm module phải có ADR.

Bảo trì chạm nhiều nơi: trung tâm công việc của `manufacturing`, phiếu xuất của `inventory`, hóa đơn dịch vụ của `purchasing`, thẻ tài sản của `accounting`. Lịch xưởng (lát 6) lại cần giờ dừng máy, nên `manufacturing` cần dữ liệu của bảo trì. Đặt phụ thuộc sai chiều là thành vòng.

Người dùng đã chốt Q-15, Q-16, Q-18 ngày 2026-12-25.

## Quyết định

1. **Module `maintenance`, schema `mnt`.** Khai `platform`, `platform :: kernel`, `masterdata`, `inventory`, `manufacturing`, `purchasing`, `accounting`. **Không module nào khai `maintenance`.** `reporting` đọc bảng `mnt` qua view của `bi` như mọi module khác.
2. **Module khác cần dữ liệu bảo trì thì khai cổng, `maintenance` cài.** Lịch xưởng ở lát 6 dùng cách này: `manufacturing` khai cổng hỏi thời gian máy không dùng được.
3. **`maintenance` được gọi `AccountingApi`**, vì `accounting` không phụ thuộc nó. Chỉ dùng để đọc thẻ tài sản cố định. Lệnh cấm gọi `AccountingApi` vẫn giữ với sáu phân hệ mà `accounting` phụ thuộc.
4. **Phiếu bảo trì là phiếu làm việc:** có mã `PBT-<năm>-<6 chữ số>`, không trình duyệt, không phải chứng từ, không bút toán, không sự kiện hạch toán.
5. **Tiền chỉ phát sinh ở chứng từ đã có duyệt.** Phụ tùng ra kho bằng phiếu xuất dùng chung (INV-OH) lập từ phiếu bảo trì. Dịch vụ thuê ngoài là hóa đơn mua dịch vụ (PUR-SVC). Phiếu bảo trì chỉ ghi lại số tiền của các chứng từ đó.
6. **Sửa chữa lớn không tự động.** Phiếu lưu số chứng từ 242 hoặc ghi tăng do kế toán lập, không cộng vào chi phí.

Phương án đã loại:

- **Đặt trong `manufacturing`.** Module này đã lớn nhất và thiết bị không chỉ ở xưởng (xe tải, điều hòa). Khách không sản xuất cũng cần bảo trì.
- **Loại phiếu kho và mã sự kiện riêng cho bảo trì.** Bút toán giống hệt INV-OH. Thêm mã sự kiện thì mỗi doanh nghiệp đã có phải thêm quy tắc và phải dừng worker khi triển khai, mà không được gì hơn.
- **Phiếu bảo trì có duyệt.** Hai lần duyệt cho cùng một khoản tiền.

## Hệ quả

- Lõi có 12 module: sửa đặc tả mục 5, 9, 10.2 (md và docx), `ModularityTests`, danh sách schema, quy tắc trong `CLAUDE.md` và `.claude/rules/module-boundaries.md`, danh sách phân hệ của giao diện. Làm cùng lát 4a.
- Database đã có dữ liệu cần thêm schema `mnt`. Migration đầu của module tự tạo schema, không dựa vào tùy chọn tạo schema của Flyway; phải thử trên database đã chạy các migration cũ.
- `accounting`, `purchasing` không biết phiếu bảo trì. Xem một bút toán 627 thì lần ngược được tới phiếu xuất kho, rồi từ phiếu xuất tới phiếu bảo trì.
- Tiền công của thợ bảo trì trong doanh nghiệp không tính vào chi phí của thiết bị, vì đã nằm trong bảng lương.
- Xem lại khi: bảo trì cần tự ghi sổ (ví dụ trích trước chi phí sửa chữa), hoặc khách muốn bán riêng module này.
