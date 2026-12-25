# GĐ 5 · Mở rộng

- **Trạng thái:** Đang làm (cổng GĐ 4 đã qua 2026-12-25). [Bản yêu cầu](yeu-cau.md) đã chốt 26 điểm; [bản thiết kế lát 0–1](thiet-ke.md) và [số liệu tính tay](data/README.md) đã duyệt; lát 0a, 0b xong, kế tiếp lát 1a
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 5](../../spec/05-phan-he.md) (CMMS, APS, WMS, PLM), [mục 9.6](../../spec/09-kien-truc.md)
- **Module chạm tới:** reporting (`bi`), integration-gateway, module mới khi cần

## Phạm vi (theo lộ trình)

Bảo trì thiết bị, lập lịch chi tiết (APS), kho nâng cao, BI, ứng dụng di động cho xưởng. Tích hợp máy chấm công, ngân hàng, thiết bị xưởng; tách module tải nặng khi cần.

## Việc chính

- [ ] Sổ kế toán (sổ cái, sổ chi tiết) in PDF và Excel theo mẫu TT99 (Q-25)
- [ ] Báo cáo & phân tích: DataSource trỏ bản sao chỉ đọc, view trong schema `bi` ([ADR 0060](../../adr/0060-bao-cao-doc-cheo-schema-bang-view.md)), giữ kết quả 15 giây
- [x] Pool đọc của `reporting` (việc hoãn từ M6, [ADR 0019](../../adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md)): guard role mở kết nối lúc khởi động nên bản sao không với tới thì tiến trình không khởi động được; đổi thành guard mềm (bắt `DataAccessResourceFailureException`, ghi WARN, kiểm role ở lần mượn kết nối đầu), thêm timeout kết nối riêng, leak detection, thông điệp guard nêu tên pool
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
| 2026-12-25 | Lát 0a, nền báo cáo: cổng đọc `ReportingQueries`, kiểm quyền mềm của pool đọc, `ReportScopes`, `ReportReader` (giữ 15 giây), thu quyền của `mep_app` ở `bi`, bốn view tên, năm luật lint cho view, mã `MEP-BI-UNAVAILABLE` | Verify: 1.174 unit và 1.158 test tích hợp qua, không bỏ qua test nào; `ReportingQueriesIT` (5 test) viết sau lượt đó, chạy riêng và qua. `security_invoker` đã thử trên PostgreSQL 17. Chưa có endpoint, nên mã quyền `reporting.*` thêm ở lát 0b và 1a. Chưa thử với bản sao thật. HawkScan không quét được (tài khoản trả 402). Hook soát quy ước còn chặn việc tạo lại view `bi` trong migration của module khác (ADR 0060 cho phép): sửa khi có migration đầu tiên cần |
| 2026-12-25 | Lát 0b, doanh thu và lãi gộp (BC-1, BC-2): năm view, bảng `acc.costing_run_late_variance`, `GET /api/reports/sales` (tháng, khách hàng, mặt hàng, đơn vị), `/export` (Excel), `/reconciliation` với 511, 521, 632, quyền `reporting.sales:*`, mã `MEP-BI-TOO-LARGE` | Verify: 1.176 unit và 1.170 test tích hợp qua, không bỏ qua test nào; kiểm tra giao diện qua. `Gd2GateIT`, `Gd3GateIT` so báo cáo và đối chiếu với [số liệu tính tay](data/README.md), khớp. Tốc độ với 100.000 dòng đo ở lát 1a; chưa thử với bản sao thật. HawkScan vẫn không quét được (tài khoản trả 402) |
