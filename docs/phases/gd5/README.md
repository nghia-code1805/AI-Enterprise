# GĐ 5 · Mở rộng

- **Trạng thái:** Đang viết tài liệu (cổng GĐ 4 đã qua 2026-12-25). [Bản yêu cầu](yeu-cau.md) đã chốt 26 điểm; [bản thiết kế lát 0–1](thiet-ke.md) và [số liệu tính tay](data/README.md) đã duyệt; đang làm lát 0a
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 5](../../spec/05-phan-he.md) (CMMS, APS, WMS, PLM), [mục 9.6](../../spec/09-kien-truc.md)
- **Module chạm tới:** reporting (`bi`), integration-gateway, module mới khi cần

## Phạm vi (theo lộ trình)

Bảo trì thiết bị, lập lịch chi tiết (APS), kho nâng cao, BI, ứng dụng di động cho xưởng. Tích hợp máy chấm công, ngân hàng, thiết bị xưởng; tách module tải nặng khi cần.

## Việc chính

- [ ] Sổ kế toán (sổ cái, sổ chi tiết) in PDF và Excel theo mẫu TT99 (Q-25)
- [ ] Báo cáo & phân tích: DataSource trỏ bản sao chỉ đọc, view trong schema `bi` ([ADR 0060](../../adr/0060-bao-cao-doc-cheo-schema-bang-view.md)), giữ kết quả 15 giây
- [ ] Pool đọc của `reporting` (việc hoãn từ M6, [ADR 0019](../../adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md)): guard role mở kết nối lúc khởi động nên bản sao không với tới thì tiến trình không khởi động được; đổi thành guard mềm (bắt `DataAccessResourceFailureException`, ghi WARN, kiểm role ở lần mượn kết nối đầu), thêm timeout kết nối riêng, leak detection, thông điệp guard nêu tên pool
- [ ] Bảo trì thiết bị (CMMS), lập lịch chi tiết (APS), kho nâng cao (WMS), quản lý vòng đời sản phẩm (PLM)
- [ ] Ứng dụng di động / shopfloor-edge cho xưởng
- [ ] Tích hợp máy chấm công, ngân hàng, thiết bị xưởng qua integration-gateway
- [ ] Tách module chỉ khi có tín hiệu đo được (bảng ở [mục 9.6](../../spec/09-kien-truc.md#96-khi-nào-tách-thêm)); mỗi lần tách viết ADR

## Cổng kiểm tra

Không có cổng chung; mỗi hạng mục mở rộng tự định nghĩa tiêu chí nghiệm thu.

## Nhật ký

| Ngày | Việc đã làm | Ghi chú |
|---|---|---|
| 2026-12-25 | Viết [bản yêu cầu](yeu-cau.md): bảy phần, 26 điểm cần chốt, cổng đề xuất cho từng phần | Chưa có code. Phát hiện các mục đặc tả chưa nằm trong checklist nào: sổ kế toán in theo mẫu, gói lưu trữ và tiêu hủy, rà soát quyền hằng quý (Q-25) |
| 2026-12-25 | Viết [ADR 0060](../../adr/0060-bao-cao-doc-cheo-schema-bang-view.md), cập nhật ADR 0019 (kiểm quyền mềm), [bản thiết kế](thiet-ke.md) và [số liệu tính tay](data/README.md) cho lát 0–1; sửa đặc tả mục 5 (md và docx) | Chưa có code. Thử trên PostgreSQL 12 có sẵn ở máy vì Docker lỗi: materialized view không bật được RLS, view chặn đổi kiểu và xóa cột bảng gốc. `security_invoker` chưa thử (cần bản 15 trở lên), là việc đầu tiên của lát 0a. Cột của bảy mẫu sổ đọc từ bản quét Phụ lục III TT99; Điều 12, 13 chưa đọc được toàn văn |
