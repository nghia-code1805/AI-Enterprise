# GĐ 5 · Mở rộng

- **Trạng thái:** Đang viết tài liệu (cổng GĐ 4 đã qua 2026-12-25). [Bản yêu cầu](yeu-cau.md) đã chốt 26 điểm; chưa có code
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 5](../../spec/05-phan-he.md) (CMMS, APS, WMS, PLM), [mục 9.6](../../spec/09-kien-truc.md)
- **Module chạm tới:** reporting (`bi`), integration-gateway, module mới khi cần

## Phạm vi (theo lộ trình)

Bảo trì thiết bị, lập lịch chi tiết (APS), kho nâng cao, BI, ứng dụng di động cho xưởng. Tích hợp máy chấm công, ngân hàng, thiết bị xưởng; tách module tải nặng khi cần.

## Việc chính

- [ ] Sổ kế toán (sổ cái, sổ chi tiết) in PDF và Excel theo mẫu TT99 (Q-25)
- [ ] Báo cáo & phân tích: DataSource trỏ bản sao chỉ đọc, view/materialized view trong schema `bi`, cache 15 giây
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
