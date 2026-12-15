# GĐ 1 · Lõi kế toán – tài chính

- **Trạng thái:** Chưa bắt đầu (chờ qua cổng GĐ 0)
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 6](../../spec/06-hach-toan.md), [mục 4.5](../../spec/04-quy-trinh.md), [mục 11](../../spec/11-so-du-dau-ky.md), [mục 12](../../spec/12-luu-tru.md)
- **Module chạm tới:** accounting (`acc`), finance (`fin`)

## Phạm vi (theo lộ trình)

Sổ cái, phiếu kế toán, công nợ theo hóa đơn, thu chi, ngân hàng, thuế GTGT, TSCĐ. Bộ hạch toán theo sự kiện, khóa kỳ, báo cáo tài chính theo TT99; nhập số dư đầu kỳ.

## Việc chính

- [x] Sổ cái: `acc.journal_entry, journal_line, fiscal_period`; bút toán chỉ đảo, không sửa; kiểm tra kỳ còn mở ([ADR 0032](../../adr/0032-so-cai-phieu-ke-toan-va-ky-ke-toan.md); kèm phiếu kế toán `acc.journal_voucher`)
- [x] Bộ hạch toán ở core-worker: đọc outbox, áp `acc.posting_rule`, kiểm tra Nợ = Có, hàng đợi sự kiện lỗi cho kế toán ([ADR 0003](../../adr/0003-hach-toan-qua-su-kien-va-posting-rule.md)) — [ADR 0033](../../adr/0033-bo-hach-toan-theo-su-kien.md)
- [ ] Công nợ mở theo từng hóa đơn (`acc.open_item`); bù trừ ACC-NET qua bảng liên kết. **Chuyển từ GĐ 0:** làm trước bảng liên kết bù trừ `md.customer_supplier_link` (cần duyệt, mỗi khách hàng một nhà cung cấp, gợi ý theo mã số thuế; ADR 0028, [mục 3](../../spec/03-du-lieu-chu.md))
- [ ] Đăng nhập hai lớp cho chức năng nhạy cảm của GĐ 1 ([ADR 0023](../../adr/0023-bat-buoc-mfa-theo-quyen.md)): thêm `finance.payment:approve`, `finance.cash-voucher:approve`, `accounting.period:approve|reopen` (đã có)… vào `plt.permission` (đảo phiếu kế toán là lập phiếu đảo `accounting.journal:create` rồi duyệt `:approve`, không có `accounting.journal:reverse`, ADR 0032) với `requires_mfa = true`; nhánh ngoại lệ Giám đốc của `DefaultDocumentLifecycle` (kiểm bằng `CurrentUser.hasPermission`) đòi step-up trước chứng từ nghiệp vụ đầu tiên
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
| 2026-12-14 | Sổ cái, phiếu kế toán và kỳ kế toán (ADR 0032): sổ cái `acc.journal_entry`/`journal_line` chỉ thêm, cửa ghi duy nhất `GeneralLedger.post` (cân, tài khoản hạch toán được, đối tượng và đơn vị dùng được, kỳ mở), database chặn lần cuối bằng `MEP06`/`MEP07`; phiếu kế toán `acc.journal_voucher` (`PKT-…`) duyệt đủ cấp thì ghi sổ cùng transaction, sai thì phiếu đảo; kỳ `acc.fiscal_period` theo tháng, năm tài chính = năm dương lịch, khóa theo thứ tự (`PeriodCloseCheck`), mở lại ngược thứ tự có lý do; tài khoản đã có bút toán không mở con, còn số dư không ngừng dùng. Test `LedgerDatabaseIT`, `JournalVoucherApiIT` (kể cả hai cuộc đua đồng thời); `verify` toàn bộ xanh (851 unit, 780 tích hợp, 52 gateway, không bỏ qua) | Người dùng chốt: phiếu đảo vẫn ghi sổ được khi đối tượng hay đơn vị của phiếu gốc đã ngừng dùng (chỉ cần có trong tenant; `GeneralLedger.post` buộc bút toán đảo là ảnh đổi bên của bút toán gốc). Tenant đã có phải giao tay quyền `accounting.period:*`. Sổ cái chưa có mã băm từng bút toán (việc 10) |
| 2026-12-14 | Bộ hạch toán theo sự kiện (ADR 0033): handler `PostingEventHandler` của `accounting` (mỗi loại sự kiện một bean, không profile) gọi `PostingEngine`: đọc trường chung `PostableEvent`, chọn quy tắc `acc.posting_rule` theo mã sự kiện và ngày chứng từ (dòng là cột có cấu trúc, không biểu thức), kiểm bằng `GeneralLedger.problemsOf` (không ném lỗi), ghi qua `GeneralLedger.post` với `source_event_id`, đặt chứng từ nguồn `POSTED` qua cổng `DocumentPostingTarget` (`platform.kernel`); lỗi nghiệp vụ thành dòng `ERROR` của hàng đợi `acc.posting_event` (outbox vẫn `DONE`), kế toán hạch toán lại hoặc bỏ qua có lý do (`/api/posting-events`), `MEP08` giữ trạng thái đi tiến; quy tắc ở `/api/posting-rules` (ghi cần MFA); khóa kỳ chờ sự kiện lỗi và sự kiện chưa hạch toán; công cụ đặt lại outbox `FAILED` cho `mep-ops` (`/api/operator/outbox-events`); `STOP_WORKERS_FIRST=1` cho bản thêm handler vào loại sự kiện đã có. Test `PostingEngineIT`, `PostingRuleApiIT`, `PostingDatabaseIT`, `PostingRuleEvaluatorTest`, `OutboxOperatorApiIT`; `verify` toàn bộ xanh sau đợt sửa của review (856 unit, 795 tích hợp, 52 gateway, không bỏ qua), `npm run verify` xanh | Người dùng chọn bốn khuyến nghị (cổng ở platform, bảng riêng của acc, cột có cấu trúc, quy tắc vận hành). Chưa có loại sự kiện nghiệp vụ thật nào và chưa có quy tắc mặc định: nạp cùng FIN-RCV/FIN-PAY (việc thu chi). Tenant đã có phải giao tay quyền `accounting.posting-rule:*`, `accounting.posting-event:*` |
| 2026-12-15 | Việc 3, lát 1/3: liên kết bù trừ `md.customer_supplier_link` (ADR 0028, mục "Cập nhật 2026-12-15"): đề nghị, duyệt bởi người khác, hủy, ngừng; chỉ nối khách hàng và nhà cung cấp đang dùng cùng mã số thuế gốc; mỗi bên tối đa một liên kết mở; gợi ý theo mã số thuế (`/api/customer-supplier-links/suggestions`). Test `CustomerSupplierLinkApiIT` | Người dùng chọn: mọi dòng 131/331 sinh khoản mở, khớp đích danh + tay, chứng từ bù trừ riêng, ba lát mỗi lát một commit. Lát 2 (khoản mở `acc.open_item`, ADR 0034) và lát 3 (chứng từ bù trừ ACC-NET) chưa làm, nên chưa đánh dấu việc 3. Tenant đã có phải giao tay quyền `masterdata.customer-supplier-link:*` |
| 2026-12-15 | Việc 3, lát 2/3: công nợ mở `acc.open_item` và khớp công nợ `acc.clearing`/`clearing_line` (ADR 0034): mỗi dòng sổ cái 131/331 có đối tượng là một khoản mở (dòng 131 bắt buộc khách hàng, 331 bắt buộc nhà cung cấp, `MEP-ACC-PARTNER-REQUIRED`); khớp tự động khi đảo và khi chỉ đích danh chứng từ (hai chiều, không phụ thuộc thứ tự sự kiện; dòng quy tắc có `settleDocType`/`settleDocField`, sự kiện có thể mang `dueDate`); khớp tay và hủy lần khớp (`/api/open-item-clearings`), xem `/api/open-items`. Test `OpenItemIT` (10: hai chiều đích danh, trả thừa, đảo, đối tượng bắt buộc, khớp tay và hủy, cách ly tenant qua API và SQL viết tay, quyền cột và trigger `MEP08` của lần khớp, khớp tay đồng thời, ghi sổ đồng thời với khớp tay, đường sự kiện), `PostingRuleEvaluatorTest` (id chỉ đích danh trống, vắng, sai), `LedgerDatabaseIT` sửa câu `truncate` (khóa ngoại của khoản mở chặn trước bằng `0A000`). `mvnw verify`: 857 unit, 810 tích hợp, 52 gateway, không bỏ qua; `npm run verify` xanh | Lát 3 (chứng từ bù trừ ACC-NET) chưa làm, nên chưa đánh dấu việc 3. Bút toán 131/331 ghi trước đợt này không có khoản mở (chỉ dữ liệu dev). Tenant đã có phải giao tay quyền `accounting.open-item:*` |
