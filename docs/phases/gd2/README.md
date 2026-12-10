# GĐ 2 · Mua – Bán – Kho (MVP)

- **Trạng thái:** Chưa bắt đầu (chờ qua cổng GĐ 1)
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 4.1, 4.2](../../spec/04-quy-trinh.md), [mục 6](../../spec/06-hach-toan.md), [mục 9.7](../../spec/09-kien-truc.md)
- **Module chạm tới:** purchasing (`pur`), sales (`sal`), inventory (`inv`), integration-gateway (hóa đơn điện tử)

## Phạm vi (theo lộ trình)

Đơn mua, nhập kho, hóa đơn mua vào; đơn bán, xuất kho, hóa đơn điện tử, hàng trả lại. Tồn theo lô và vị trí, tính giá xuất kho, hạch toán tự động.

## Việc chính

- [ ] Kho: `inv.stock_move` là đường duy nhất làm đổi tồn; tồn theo lô, serial, vị trí; giữ hàng bằng khóa dòng; giá xuất (bình quân cuối kỳ, bình quân di động, FIFO)
- [ ] Mua: đề nghị mua, RFQ, đơn mua duyệt theo hạn mức, nhận hàng + IQC, hóa đơn mua vào, đối chiếu 3 chiều; sự kiện PUR-GR, PUR-INV, PUR-SVC, FA-ACQ
- [ ] Bán: bảng giá, báo giá, đơn bán (hạn mức công nợ + ATP), giao hàng, hóa đơn điện tử qua gateway (trạng thái "chờ phát hành" khi lỗi), hàng trả lại; sự kiện SAL-DLV, SAL-INV, SAL-RET
- [ ] Kiểm kê: INV-ADJ (duyệt bởi kế toán trưởng và giám đốc), INV-OH
- [ ] **Quyết định cần chốt:** sales đọc dư nợ phải thu để kiểm tra hạn mức mà không tạo vòng phụ thuộc với accounting — viết ADR mới (xem hệ quả của [ADR 0003](../../adr/0003-hach-toan-qua-su-kien-va-posting-rule.md))
- [ ] **Quyết định cần chốt:** sửa hạn mức công nợ (và tên, mã số thuế) của khách hàng đã `ACTIVE` có cần duyệt lại hoặc quyền riêng không; thủ kho có ghi được vị trí của kho khác không ([ADR 0028](../../adr/0028-du-lieu-chu-md.md))
- [ ] `GET /api/updates?since=` cho thông báo chờ duyệt, trạng thái hóa đơn điện tử ([ADR 0007](../../adr/0007-polling-15-giay.md))
- [ ] Nhập tồn kho đầu kỳ và đơn hàng đang dở ([mục 11.1](../../spec/11-so-du-dau-ky.md))

## Cổng kiểm tra (Cổng MVP — có thể bán sau cổng này)

- [ ] Chạy hết vòng bán và vòng mua
- [ ] Tồn trên sổ kho bằng số dư TK 152, 155, 156

## Bộ số liệu mẫu để qua cổng

Chưa có. Đặt kịch bản vòng bán/mua và bảng đối chiếu tồn – sổ cái vào `docs/phases/gd2/data/`.

## Nhật ký

| Ngày | Việc đã làm | Ghi chú |
|---|---|---|
