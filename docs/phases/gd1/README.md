# GĐ 1 · Lõi kế toán – tài chính

- **Trạng thái:** Chưa bắt đầu (chờ qua cổng GĐ 0)
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 6](../../spec/06-hach-toan.md), [mục 4.5](../../spec/04-quy-trinh.md), [mục 11](../../spec/11-so-du-dau-ky.md), [mục 12](../../spec/12-luu-tru.md)
- **Module chạm tới:** accounting (`acc`), finance (`fin`)

## Phạm vi (theo lộ trình)

Sổ cái, phiếu kế toán, công nợ theo hóa đơn, thu chi, ngân hàng, thuế GTGT, TSCĐ. Bộ hạch toán theo sự kiện, khóa kỳ, báo cáo tài chính theo TT99; nhập số dư đầu kỳ.

## Việc chính

- [ ] Sổ cái: `acc.journal_entry, journal_line, fiscal_period`; bút toán chỉ đảo, không sửa; kiểm tra kỳ còn mở
- [ ] Bộ hạch toán ở core-worker: đọc outbox, áp `acc.posting_rule`, kiểm tra Nợ = Có, hàng đợi sự kiện lỗi cho kế toán ([ADR 0003](../../adr/0003-hach-toan-qua-su-kien-va-posting-rule.md))
- [ ] Công nợ mở theo từng hóa đơn (`acc.open_item`); bù trừ ACC-NET qua bảng liên kết. **Chuyển từ GĐ 0:** làm trước bảng liên kết bù trừ `md.customer_supplier_link` (cần duyệt, mỗi khách hàng một nhà cung cấp, gợi ý theo mã số thuế; ADR 0028, [mục 3](../../spec/03-du-lieu-chu.md))
- [ ] Đăng nhập hai lớp cho chức năng nhạy cảm của GĐ 1 ([ADR 0023](../../adr/0023-bat-buoc-mfa-theo-quyen.md)): thêm `finance.payment:approve`, `finance.cash-voucher:approve`, `accounting.journal:reverse`… vào `plt.permission` với `requires_mfa = true`; nhánh ngoại lệ Giám đốc của `DefaultDocumentLifecycle` (kiểm bằng `CurrentUser.hasPermission`) đòi step-up trước chứng từ nghiệp vụ đầu tiên
- [ ] Thu chi, quỹ, tài khoản ngân hàng, sao kê (`fin.*`); sự kiện FIN-RCV, FIN-PAY. **Chuyển từ GĐ 0:** `md.customer_bank_account` và `md.supplier_bank_account` (số tài khoản là dữ liệu nhạy cảm: `masterdata.supplier-bank-account:update` đã có trong danh mục, thêm `:read` cùng cờ nhạy cảm), và `notifyChange` cho dữ liệu chủ lát 1 (đơn vị tổ chức, đơn vị tính, kho, vị trí)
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
