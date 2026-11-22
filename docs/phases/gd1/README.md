# GĐ 1 · Lõi kế toán – tài chính

- **Trạng thái:** Chưa bắt đầu (chờ qua cổng GĐ 0)
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 6](../../spec/06-hach-toan.md), [mục 4.5](../../spec/04-quy-trinh.md), [mục 11](../../spec/11-so-du-dau-ky.md), [mục 12](../../spec/12-luu-tru.md)
- **Module chạm tới:** accounting (`acc`), finance (`fin`)

## Phạm vi (theo lộ trình)

Sổ cái, phiếu kế toán, công nợ theo hóa đơn, thu chi, ngân hàng, thuế GTGT, TSCĐ. Bộ hạch toán theo sự kiện, khóa kỳ, báo cáo tài chính theo TT99; nhập số dư đầu kỳ.

## Việc chính

- [ ] Sổ cái: `acc.journal_entry, journal_line, fiscal_period`; bút toán chỉ đảo, không sửa; kiểm tra kỳ còn mở
- [ ] Bộ hạch toán ở core-worker: đọc outbox, áp `acc.posting_rule`, kiểm tra Nợ = Có, hàng đợi sự kiện lỗi cho kế toán ([ADR 0003](../../adr/0003-hach-toan-qua-su-kien-va-posting-rule.md))
- [ ] Công nợ mở theo từng hóa đơn (`acc.open_item`); bù trừ ACC-NET qua bảng liên kết
- [ ] Thu chi, quỹ, tài khoản ngân hàng, sao kê (`fin.*`); sự kiện FIN-RCV, FIN-PAY
- [ ] Thuế GTGT (ACC-VAT), TSCĐ và khấu hao (FA-ACQ, ACC-DEP), chi phí chờ phân bổ (ACC-ALLOC), đánh giá ngoại tệ (ACC-FX)
- [ ] Kết chuyển ACC-CLOSE (911 → 421) và khóa kỳ (chỉ khi outbox không còn sự kiện chờ/lỗi của kỳ)
- [ ] Báo cáo tình hình tài chính, KQKD, LCTT theo mẫu TT99; xuất PDF/Excel
- [ ] Nhập số dư đầu kỳ: sổ cái, tiền, công nợ, TSCĐ, 242 (quy trình 5 bước, mục 11.2)
- [ ] Không xóa cứng: trigger chặn `DELETE` chứng từ đã ghi sổ; `retention_class`, `retention_until`, mã băm SHA-256 ([mục 12](../../spec/12-luu-tru.md))

## Cổng kiểm tra

- [ ] Lập báo cáo tài chính một kỳ mẫu khớp số tính tay

## Bộ số liệu mẫu để qua cổng

Chưa có. Đặt bảng tính tay và dữ liệu nghiệp vụ mẫu vào `docs/phases/gd1/data/`.

## Nhật ký

| Ngày | Việc đã làm | Ghi chú |
|---|---|---|
