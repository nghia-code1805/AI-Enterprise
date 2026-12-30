# ADR 0035: Quỹ tiền, phiếu thu FIN-RCV, quy tắc hạch toán mặc định nạp theo tenant

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-15
- **Liên quan:** [mục 4.1](../spec/04-quy-trinh.md), [mục 5](../spec/05-phan-he.md), [mục 6](../spec/06-hach-toan.md), [mục 10.3](../spec/10-phan-quyen.md), ADR 0003, ADR 0017, ADR 0022, ADR 0025, ADR 0033, ADR 0034

## Bối cảnh

Việc 4 của GĐ 1 là thu chi, quỹ, tài khoản ngân hàng và sao kê (`fin.*`), với sự kiện FIN-RCV và FIN-PAY. Việc lớn, làm theo bốn lát, mỗi lát một commit: (1) quỹ và phiếu thu, kèm `notifyChange` cho dữ liệu chủ lát 1; (2) tài khoản ngân hàng của đối tác và phiếu chi; (3) sao kê và đối chiếu; (4) đăng nhập hai lớp cho quyền tiền của GĐ 1. ADR này ghi quyết định của lát 1.

Lát 1 là **loại sự kiện thật đầu tiên mang bút toán** (ADR 0033 hẹn "quy tắc mặc định nạp cùng loại sự kiện đầu tiên"), nên phải chốt ba điểm mà các lát sau dùng lại:

1. **Quỹ có tài khoản sổ cái nào?** `finance` không được gọi `accounting` (vòng phụ thuộc), mà dòng Nợ của FIN-RCV phải là tài khoản của quỹ nhận tiền (111, 112 hoặc tài khoản chi tiết của doanh nghiệp dưới chúng).
2. **Quy tắc hạch toán mặc định nằm ở đâu?** `acc.posting_rule` là dữ liệu của tenant (RLS), chưa có chỗ nào nạp.
3. **Phiếu thu đóng công nợ nào?** Quy tắc chỉ định loại chứng từ được đóng cố định theo dòng quy tắc.

## Quyết định

Người dùng chọn các khuyến nghị (2026-12-15): bốn lát; quỹ lưu số hiệu tài khoản sổ cái; một bảng `payment` cho đề nghị chi và phiếu chi (lát 2).

**1. Quỹ `fin.cash_account`.** Mã không đổi (duy nhất không phân biệt hoa thường, xếp hàng bằng khóa advisory `fin.cash_account` theo tenant), loại `CASH` hoặc `BANK`, số hiệu tài khoản sổ cái `ledger_account_code`, đơn vị giữ quỹ; tài khoản ngân hàng thêm tên ngân hàng và số tài khoản. Số hiệu bắt đầu bằng `111` (tiền mặt) hoặc `112` (ngân hàng) theo Phụ lục II TT99 (danh mục chỉ có hai số hiệu này ở cấp 1, tài khoản chi tiết của doanh nghiệp mở dưới chúng); `finance` **không kiểm** số hiệu có hạch toán được không: sai thì sự kiện vào hàng đợi lỗi của kế toán (ADR 0033). Không xóa cứng; ngừng dùng quỹ còn phiếu chưa ghi sổ bị `MEP-FIN-IN-USE` (cổng `CashAccountUsage`, mỗi gói chứng từ cài một bean). Chứng từ chọn quỹ giữ khóa chia sẻ `FOR SHARE` trên dòng quỹ, ngừng dùng khóa `FOR UPDATE`, nên hai bên xếp hàng.

**2. Phiếu thu `fin.receipt` (FIN-RCV).** Chứng từ `RECEIPT`, số `PT-<năm>-<6 chữ số>`, lưu `R10`, tách nhiệm `FULL`, chọn luồng duyệt theo số tiền thu. Có khách hàng đang dùng, quỹ đang dùng **cùng đơn vị** với phiếu, số tiền VND nguyên dương, tên người nộp. Các dòng `fin.receipt_line` chỉ đích danh chứng từ công nợ mà phiếu đóng (loại, id, số tiền; mỗi chứng từ một dòng; tổng không vượt số thu); **phần chưa phân bổ là tiền ứng trước** của khách hàng nằm lại làm khoản mở bên Có 131 (ADR 0034). Duyệt đủ cấp thì cùng transaction phát sự kiện `fin.CustomerPaymentReceived` ra outbox; bút toán do bộ hạch toán ghi sau đó và `ReceiptPostingTarget` đặt `POSTED` (ADR 0033). Module `finance` không ghi sổ cái.

**3. Loại chứng từ được đóng.** Dòng quy tắc có `settle_doc_type` cố định, nên mỗi loại chứng từ công nợ có một danh sách riêng trong sự kiện. Lát 1 chỉ hỗ trợ `JOURNAL_VOUCHER` (công nợ nhập qua phiếu kế toán, danh sách `journalVoucherLines`); hóa đơn bán hàng thêm danh sách `salesInvoiceLines` và một dòng quy tắc thứ tư ở GĐ 2. Loại khác bị `400 MEP-API-VALIDATION`.

**4. Quy tắc mặc định nạp khi khởi tạo tenant.** `platform.kernel.TenantInitializer` (`name()`, `initializeCurrentTenant()`): module làm chủ dữ liệu cài một bean, `TenantProvisioner` gọi tất cả trong transaction của bước khởi tạo (job `tenant-provisioning` của worker) sau vai trò mẫu. `accounting` cài `DefaultPostingRules`: nạp quy tắc FIN-RCV (Nợ tài khoản quỹ theo `cashAccountCode` / Có 131 theo từng dòng đóng chứng từ / Có 131 phần chưa phân bổ), hiệu lực từ 2000-01-01, chạy lại không hại (mã sự kiện đã có quy tắc thì bỏ qua). Mỗi loại sự kiện mang bút toán thêm quy tắc của nó vào danh sách này.

## Hệ quả

- **Tenant đã khởi tạo trước bản này không có quy tắc FIN-RCV:** phiếu thu của họ duyệt được nhưng sự kiện vào hàng đợi lỗi `MEP-ACC-POSTING-RULE-NOT-FOUND`; kế toán thêm quy tắc qua `/api/posting-rules` rồi hạch toán lại. Không có migration dữ liệu nạp hộ (quy tắc là dữ liệu của tenant, ngày hiệu lực do tenant chọn).
- **Bản phát hành này thêm handler cho loại sự kiện mới** (chưa phát hành loại này trước đó nên không cần dừng worker cũ; quy tắc `STOP_WORKERS_FIRST=1` áp từ loại sự kiện thứ hai trở đi khi loại đã có trên môi trường thật).
- **Phiếu thu chưa có phiếu đảo.** Thu sai thì kế toán lập phiếu kế toán điều chỉnh; cột `reversal_of_id` có vì khung `DocumentEntity` ánh xạ nó. Làm phiếu đảo khi có yêu cầu thật (phải đảo cả khớp công nợ đích danh, cùng cách ACC-NET).
- Phiếu thu nháp hay chờ duyệt **không chặn khóa kỳ** (khác phiếu kế toán): chỉ sự kiện outbox chưa hạch toán và dòng `ERROR` chặn (ADR 0033). Phiếu đã duyệt mà chưa ghi sổ nằm ở outbox nên vẫn bị chặn.
- Quỹ tạo bằng `POST /api/cash-accounts` đã đủ cho phiếu thu; **số dư quỹ và sổ quỹ** là báo cáo ở lát sau (đọc từ sổ cái theo tài khoản, không lưu số dư).
- Quyền mới `finance.cash-account:read|create|update`, `finance.receipt:read|create|approve`, chưa nhạy cảm và chưa cần MFA (lát 4). Vai trò mẫu: Kế toán viên (quỹ đủ quyền, phiếu thu lập), Kế toán trưởng (xem quỹ, duyệt phiếu thu), Thủ quỹ (xem quỹ, lập phiếu thu). Tenant đã có phải giao tay.
- **Quỹ khó ngừng dùng khi sự kiện bị bỏ qua:** kế toán bỏ qua (`ignore`) sự kiện FIN-RCV lỗi thì phiếu ở lại `APPROVED` (ADR 0033) và, vì chưa có phiếu đảo, chặn ngừng dùng quỹ đó mãi. Giới hạn đã biết, có đường gỡ: hạch toán lại (`retry`) sau khi thêm quy tắc; phiếu đảo ở lát sau sẽ giải quyết dứt điểm.
- **`settleDocId` không được `finance` kiểm** (không có API đọc công nợ của `accounting`, và đảo phụ thuộc chưa cần): id sai thì dòng Có 131 thành khoản mở treo chờ khớp tay. Giao diện chọn chứng từ từ `/api/open-items`, không cho gõ id.
- **Phạm vi đơn vị của người giữ quyền chưa kiểm** khi lập và duyệt phiếu (như phiếu kế toán): `OrgScope` còn ở `masterdata.internal`; làm khi có cổng phạm vi ở `platform`.
- **Cặp tách nhiệm `SOD-CASH-REQUEST`** của `DutyPairs` còn khai `finance.cash-voucher:*`, mã không có trong danh mục; lát 2 đổi sang `finance.receipt:create` và `finance.payment:create` cùng migration thêm quyền phiếu chi (đã làm, [ADR 0036](0036-phieu-chi-va-tai-khoan-ngan-hang-doi-tac.md); không có hành động `post`).
- Đồng thời `notifyChange` cho dữ liệu chủ lát 1 (đơn vị tổ chức `md.org_unit`, đơn vị tính `md.uom`, kho `md.warehouse`, vị trí `md.location`), việc chuyển từ GĐ 0.

## Cập nhật 2026-12-26: đã có phiếu đảo

Phiếu thu đã ghi sổ đảo được bằng `POST /api/receipts/{id}/reverse` ([ADR 0067](0067-dao-chung-tu-hach-toan-theo-su-kien.md)). Phiếu bị kế toán bỏ qua ở hàng đợi vẫn ở `APPROVED` nên vẫn chưa đảo được: hạch toán lại trước.

## Cập nhật 2026-12-31: đóng nợ đầu kỳ, phiếu thu ngân hàng, sổ quỹ (giao diện C3 phần 1a)

- Phiếu thu đóng được từng khoản khách hàng còn nợ, kể cả nợ đầu kỳ, và không vượt số còn nợ. Luật chung với phiếu chi ở [ADR 0036](0036-phieu-chi-va-tai-khoan-ngan-hang-doi-tac.md), mục "Cập nhật 2026-12-31".
- Quyền mới `finance.bank-receipt:create`: lập, sửa, trình, xóa, đảo phiếu thu **chỉ vào quỹ ngân hàng**. Vai trò mẫu "Kế toán viên" giữ quyền này, vì họ đối chiếu sao kê. Tiền mặt vẫn cần `finance.receipt:create` (Thủ quỹ), nên cặp `SOD-CASH-REQUEST` không đổi: không ai vừa giữ tiền mặt vừa lập đề nghị chi.
- Phạm vi đơn vị của quỹ, phiếu thu, phiếu chi, sao kê, lệnh chuyển tiền đã kiểm ([ADR 0074](0074-pham-vi-don-vi-khi-xem-va-ghi-chung-tu.md)).
- **Số dư và sổ quỹ** lấy từ sổ cái qua cổng `CashLedger` (gói gốc `finance`, `accounting` cài), cùng phép đọc với sổ S07a, S08. Sổ cái ghi theo số hiệu tài khoản: hai quỹ chung một số hiệu thì số dư là của cả hai và được ghi rõ; quỹ kia ngoài phạm vi người xem thì không cho xem số.
