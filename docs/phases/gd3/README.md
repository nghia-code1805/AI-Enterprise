# GĐ 3 · Sản xuất và giá thành

- **Trạng thái:** Xong (bắt đầu 2026-12-23, xong 2026-12-24): 7/7 việc chính, cổng kiểm tra đã qua (2026-12-24). Trước khi bán thật còn cần giao diện nghiệp vụ và kế toán đối chiếu các điểm [CM]. Tài liệu: [bản yêu cầu](yeu-cau.md), [bản thiết kế](thiet-ke.md), [bộ số liệu cổng](data/README.md)
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 4.3](../../spec/04-quy-trinh.md), [mục 7](../../spec/07-gia-thanh.md)
- **Module chạm tới:** manufacturing (`mfg`), quality (`qms`), accounting (giá thành, `acc.cost_sheet`)

## Phạm vi (theo lộ trình)

BOM nhiều cấp, routing, MPS, MRP, lệnh sản xuất, cấp phát NVL, báo cáo công đoạn, kiểm tra chất lượng. Tập hợp 621, 622, 627 theo lệnh, phân bổ, đánh giá dở dang, tính giá thành.

## Việc chính

- [x] BOM nhiều cấp có phiên bản và ngày hiệu lực, tỷ lệ hao hụt; routing có thời gian chuẩn, đơn giá khoán công đoạn
- [x] MPS gộp dự báo + đơn hàng; MRP nổ BOM, trừ tồn và hàng đang về → đề nghị mua + lệnh dự kiến
- [x] Lệnh sản xuất; xuất NVL theo định mức (xuất vượt phải duyệt) → MFG-ISS; nhập kho sản phẩm giá tạm tính → MFG-RCV
- [x] Báo cáo công đoạn: giờ máy, giờ công, số đạt, số hỏng, người làm (dùng chung cho lương khoán GĐ 4)
- [x] Chất lượng: tiêu chuẩn kiểm tra, IQC/IPQC/QC thành phẩm, NCR
- [x] Giá thành theo lệnh, chạy đúng thứ tự 7 bước của [mục 7](../../spec/07-gia-thanh.md); trong một chứng từ chạy tháng tính lại được (ADR 0052); MFG-CLOSE chỉ sinh bút toán khi chứng từ được duyệt
- [x] Nhập lệnh đang làm và chi phí dở dang đầu kỳ (= số dư 154)

## Cổng kiểm tra

- [x] Giá thành lệnh mẫu (ghế G01) khớp bảng tính tay — ví dụ đặc tả: LSX-0001, 500 ghế, NVL 60 tr, nhân công 15 tr, SXC 10 tr, dở dang cuối kỳ 5 tr → 160.000 đ/ghế

## Bộ số liệu mẫu để qua cổng

[`data/README.md`](data/README.md): ba lệnh, hai cấp BOM, hai tháng giá thành, tính tay.

## Nhật ký

| Ngày | Việc đã làm | Ghi chú |
|---|---|---|
| 2026-12-23 | Viết bản yêu cầu [`yeu-cau.md`](yeu-cau.md): yêu cầu theo đặc tả, việc phải sửa ở phần đã có, 24 điểm cần chốt kèm đề xuất | Chờ người dùng chốt; sau đó tới ADR 0051–0055, thiết kế, bộ số liệu cổng |
| 2026-12-23 | Người dùng chốt 24 điểm; viết ADR 0051–0055 và bản thiết kế [`thiet-ke.md`](thiet-ke.md); sửa đặc tả mục 6, 7, 10.2 (md và docx) | Người dùng duyệt thiết kế cùng ngày, kể cả TK-1…TK-16 |
| 2026-12-23 | Viết bộ số liệu cổng [`data/README.md`](data/README.md), kiểm lại bằng phép tính độc lập | Phần vượt mức của giá thành phải nêu số hiệu tài khoản (bổ sung thiết kế mục 9.2) |
| 2026-12-23 | Lát 0 (nền): nhân viên `hr.employee` và `HrApi`; trung tâm công việc, BOM, quy trình công đoạn theo phiên bản có ngày hiệu lực, thông số hoạch định, giá kế hoạch; mẫu nhập `EMPLOYEE`, `BOM`, `ROUTING` | `ManufacturingDefinitionsIT`, `EmployeeIT`. Khác thiết kế: `HrApi` không có `employeeUsable` riêng (`employee(id)` trả cả trạng thái). Việc BOM và routing trong danh sách chưa đánh dấu tới khi lệnh sản xuất dùng tỷ lệ hao hụt ở lát 1. Tenant đã có phải giao tay quyền |
| 2026-12-24 | Lát 1 (lệnh sản xuất và phiếu kho của lệnh, ADR 0051): `mfg.production_order`, cài đặt dung sai, bốn loại phiếu kho của lệnh, luồng `STOCK_ISSUE_OVER_NORM`, giá tạm tính, chiều lệnh trên sổ cái và phiếu kế toán, sáu quy tắc MFG-ISS, MFG-RET, MFG-RCV, MFG-SCR và hai mã đảo | `ProductionOrderIT`. Khác thiết kế: [`thiet-ke.md`](thiet-ke.md) mục 15. Lệnh có quy trình chỉ nhập kho được sau khi có phiếu báo công đoạn (lát 2). Tenant đã có phải làm tay quyền, luồng và sáu quy tắc; sáu loại sự kiện mới nên dừng core-worker cũ trước |
| 2026-12-24 | Lát 2 (phiếu báo công đoạn, ADR 0054): `mfg.operation_report` và dòng, kiểm số đạt lũy kế theo công đoạn lúc duyệt, phiếu đảo, đóng lệnh chờ phiếu báo, `ManufacturingApi.orders` và `activity` cho giá thành | `OperationReportIT` (11 test). Khác thiết kế: [`thiet-ke.md`](thiet-ke.md) mục 15. `clean verify` 992 unit và 1.056 IT qua, kiểm khói Docker qua. Tenant đã có phải giao tay ba quyền; không có loại sự kiện mới |
| 2026-12-24 | Lát 3a (tính giá thành, ADR 0052): chứng từ `acc.costing_run` với bảng giá thành từng lệnh, chia 622, 627 theo tiêu thức của đơn vị, dở dang, phần vượt mức, chia chênh lệch so với giá tạm; lập, sửa phần nhập tay, tính lại, trình, trả về | `CostingTest` (14 test, khớp số tính tay hai tháng của bộ cổng), `CostingRunIT` (5 test). Khác thiết kế: [`thiet-ke.md`](thiet-ke.md) mục 15. `clean verify` 1.006 unit và 1.061 IT qua, kiểm khói Docker qua. Việc giá thành trong danh sách chưa đánh dấu tới khi có lát 3b (duyệt, MFG-CLOSE, đảo, chốt ngày, khóa kỳ). Tenant đã có phải giao tay ba quyền; không có loại sự kiện mới |
| 2026-12-24 | Lát 3b (ghi sổ giá thành, ADR 0052): duyệt đủ cấp ghi MFG-CLOSE (`COSTING`, `COSTING_LATE`) và chênh lệch vào giá trị tồn, chốt ngày của kho và xưởng (`StockDateGuard`), phiếu đảo, điều kiện khóa kỳ, dở dang theo lệnh trên đối chiếu tồn – sổ cái | `CostingRunIT` (12 test: bút toán khớp số tính tay, hàng rời kho sau cuối tháng với bình quân và FIFO, đảo rồi chốt lại ra cùng số, tháng thứ hai, duyệt đồng thời với phiếu kho), `CostingTest` (15 test). Khác thiết kế: [`thiet-ke.md`](thiet-ke.md) mục 15. `clean verify` 1.007 unit và 1.070 IT qua, kiểm khói Docker và `npm run verify` qua. Không thêm quyền, quy tắc hay loại sự kiện |
| 2026-12-24 | Lát 4 (kế hoạch và MRP, ADR 0053): dự báo, kế hoạch sản xuất tổng và số gợi ý theo tháng; MRP chạy theo yêu cầu ở core-worker, đề xuất mua hoặc làm chuyển thành đề nghị mua và lệnh nháp; ngày nhận dự kiến của dòng đơn mua; lệnh trỏ dòng đơn bán (MTO) | `MrpCalculatorTest` (9 test, ví dụ hai cấp khớp số tính tay ở [`data/README.md`](data/README.md) mục 9), `PlanningAndMrpIT` (10 test). Đo 1.000 mặt hàng, 12.000 đề xuất: khoảng 2,4 giây ở máy dev (ngưỡng của ADR là 30 giây). Khác thiết kế: [`thiet-ke.md`](thiet-ke.md) mục 15, đáng chú ý là MRP tính cả chứng từ nháp. `clean verify` 1.016 unit và 1.080 IT qua, kiểm khói Docker và `npm run verify` qua. Một loại sự kiện mới (`mfg.MrpRequested`) nên dừng core-worker cũ trước |
| 2026-12-24 | Lát 5 (chất lượng, module `quality`, [ADR 0055](../../adr/0055-kiem-tra-chat-luong-chan-nhap-kho.md)): tiêu chuẩn kiểm tra theo mặt hàng và khâu, phiếu kiểm tra IQC, IPQC, FQC, cổng `ReceiptInspection` chặn trình và duyệt phiếu nhập mua, nhập sản phẩm khi chưa có kết luận khớp số đạt và số không đạt, phiếu xử lý lỗi NCR, vai trò mẫu "Nhân viên chất lượng". Khác thiết kế: [`thiet-ke.md`](thiet-ke.md) mục 15. `clean verify` 1.017 unit và 1.088 IT qua, kiểm khói Docker và `npm run verify` qua. Không có loại sự kiện mới; tenant đã có phải tạo tay vai trò và giao quyền |
| 2026-12-24 | Lát 6 (dữ liệu đầu kỳ và test cổng), **xong GĐ 3**: mẫu nhập lệnh đang làm `OPENING_PRODUCTION_ORDER` và chi phí dở dang `OPENING_WIP` (phần thứ năm của chứng từ số dư đầu kỳ), đối chiếu 154, bút toán đầu kỳ tách 154 theo lệnh, tháng giá thành đầu tiên lấy đúng ba phần. Test cổng `Gd3GateIT` chạy 31 nghiệp vụ và hai tháng giá thành với bình quân di động và FIFO, có đảo rồi chốt lại; khớp số tính tay, `L1` ra 160.000 đ/ghế như ví dụ đặc tả | Test cổng tìm ra một lỗi của lát 3b: FIFO chia chênh lệch giá thành vào cả lớp của tháng trước; đã sửa, thêm test ở `CostingRunIT`. `OpeningProductionIT` kiểm ví dụ đầu kỳ. Khác thiết kế: [`thiet-ke.md`](thiet-ke.md) mục 15. `clean verify`: 1.020 unit qua; 1.093 IT qua, trong đó `ImportApiIT` đỏ ở lượt đầu vì đếm số mẫu nhập cũ, sửa rồi chạy lại riêng lớp đó. Kiểm khói Docker và `npm run verify` qua. Không thêm quyền, quy tắc hay loại sự kiện |
