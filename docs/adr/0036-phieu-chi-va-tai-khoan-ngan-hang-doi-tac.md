# ADR 0036: Phiếu chi FIN-PAY, tài khoản ngân hàng đối tác và cấp duyệt thêm sau khi đổi tài khoản

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-15
- **Liên quan:** [mục 4.2](../spec/04-quy-trinh.md), [mục 5](../spec/05-phan-he.md), [mục 6](../spec/06-hach-toan.md), [mục 10.3](../spec/10-phan-quyen.md), ADR 0020, ADR 0022, ADR 0023, ADR 0028, ADR 0033, ADR 0034, ADR 0035

## Bối cảnh

Lát 2 của việc 4, GĐ 1: tài khoản ngân hàng của khách hàng và nhà cung cấp (việc chuyển từ GĐ 0) và phiếu chi trả tiền nhà cung cấp (FIN-PAY). Mục 10.3 đặt hai quy tắc phải thành code ở đây: sửa tài khoản ngân hàng nhà cung cấp và duyệt thanh toán là hai việc phải tách người, và **thanh toán trong 7 ngày sau khi đổi tài khoản nhận cần thêm một cấp duyệt** (đổi tài khoản là dấu hiệu gian lận quen thuộc). Cặp tách nhiệm `SOD-CASH-REQUEST` còn khai mã quyền chưa có (ADR 0035).

## Quyết định

Người dùng chọn các khuyến nghị (2026-12-15).

**1. Tài khoản ngân hàng đối tác** (`masterdata.internal.bank`): `md.supplier_bank_account` và `md.customer_bank_account` (RLS, không xóa cứng, ngừng dùng bằng `status`, mỗi đối tác một tài khoản đang dùng cho mỗi số tài khoản, không phân biệt hoa thường). Quyền: nhà cung cấp `masterdata.supplier-bank-account:read` (**nhạy cảm**, không MFA) và `:update` (nhạy cảm, MFA, đã có từ GĐ 0; thêm, sửa, ngừng dùng và dùng lại cùng quyền này); khách hàng `masterdata.customer-bank-account:read|update` (không nhạy cảm: tiền đi vào). Tài khoản nhà cung cấp có cột `details_changed_at`, đặt lúc thêm và khi **ngân hàng, số tài khoản hoặc chủ tài khoản đổi**, không đổi khi ngừng dùng hay dùng lại. Cột riêng thay vì `updated_at` (ADR 0028 hẹn dùng `updated_at`) vì `updated_at` đổi cả khi ngừng dùng hay sửa không liên quan, làm quy tắc 7 ngày bắt thừa. `MasterDataApi.supplierBankAccount(supplierId, accountId)` trả bản ghi (kèm khóa chia sẻ) cho `finance`, không kiểm quyền đọc: chứng từ thanh toán chép bản chụp và kiểm lại.

**2. Phiếu chi `fin.payment` (FIN-PAY).** Một bảng cho đề nghị chi lẫn phiếu chi (đề nghị chi là phiếu còn nháp). Chứng từ `PAYMENT`, số `PC-<năm>-<6 chữ số>`, `R10`, tách nhiệm `FULL`, luồng duyệt theo số tiền. Có nhà cung cấp đang dùng, quỹ đang dùng cùng đơn vị với phiếu, các dòng `fin.payment_line` chỉ đích danh chứng từ công nợ được đóng (chỉ `JOURNAL_VOUCHER`), phần dư là tiền ứng trước cho nhà cung cấp. Duyệt đủ cấp thì phát `fin.SupplierPaymentMade`; bộ hạch toán ghi Nợ 331 theo nhà cung cấp (đóng khoản công nợ được chỉ đích danh, phần dư thành khoản mở bên Nợ) / Có tài khoản quỹ bằng quy tắc mặc định FIN-PAY, và đặt `POSTED` qua `PaymentPostingTarget`. Chưa có phiếu đảo (như phiếu thu).

**3. Bản chụp tài khoản nhận.** Quỹ `BANK` thì phiếu bắt buộc chọn tài khoản ngân hàng đang dùng của chính nhà cung cấp đó; quỹ `CASH` thì không được chọn. Phiếu chép bản chụp (ngân hàng, số tài khoản, chủ tài khoản, `details_changed_at`) lúc lập và lúc sửa nháp. Lúc **trình** và mỗi lần **duyệt**, phiếu kiểm tài khoản hiện tại còn đúng bản chụp, nếu không thì `409 MEP-FIN-PAYEE-CHANGED`: người duyệt trả về nháp, người lập lưu lại (chép tài khoản mới) rồi trình lại. Tránh thế người duyệt ký một số tài khoản đã bị thay sau lưng. Phiếu chi chỉ hiển thị số tài khoản **che còn bốn số cuối** (`payeeAccountNoMasked`), vì `finance.payment:read` không nhạy cảm; số đầy đủ chỉ ở `/api/suppliers/{id}/bank-accounts`.

**4. Cấp duyệt thêm: mở rộng khung chứng từ.** `DocumentEntity.extraApprovalLevels()` (mặc định 0) chảy qua `DocumentRef.extraLevels` vào hai bộ chọn luồng: tổng số cấp là số cấp của luồng (hoặc 1 khi không có luồng) cộng số cấp thêm; các cấp thêm dùng vai trò của **cấp cuối của luồng** (không có luồng thì không kiểm vai trò) và tách nhiệm `FULL` bảo đảm đó là người khác với mọi người đã duyệt (ngoại lệ của Giám đốc không bỏ được xung đột "đã duyệt một cấp khác", ADR 0022). Phiếu chi quyết định lúc **trình**: tài khoản nhận có `details_changed_at` sau (lúc trình trừ 7 ngày) thì `extra_approval_levels = 1`, lưu vào cột để **đứng yên suốt lượt duyệt** (không tính lại theo giờ ở mỗi lần duyệt, kẻo số cấp đổi giữa chừng); trả về nháp rồi trình lại thì tính lại. Hằng 7 ngày nằm ở `PaymentService.RECENT_CHANGE_DAYS` (theo mục 10.3, không phải tham số pháp lý). Chọn mở rộng khung thay vì để `finance` tự hỏi một lần duyệt nữa vì luồng duyệt, tách nhiệm và lịch sử `plt.document_event` đã có sẵn ở khung.

**5. `SOD-CASH-REQUEST` đổi sang `finance.receipt:create` (giữ quỹ, thu tiền mặt) đối với `finance.payment:create` (lập đề nghị chi).** Không có hành động `post`: ghi sổ do bộ hạch toán làm (thay mô tả `finance.receipt:create|post` của ADR 0035). Vai trò mẫu đổi theo: Kế toán viên lập phiếu chi và chỉ xem phiếu thu, quản lý tài khoản ngân hàng đối tác; Thủ quỹ lập phiếu thu và chỉ xem phiếu chi (đúng mục 10.2 "không lập đề nghị thanh toán"); Kế toán trưởng duyệt cả hai và xem tài khoản ngân hàng đối tác. Cặp `SOD-SUPPLIER-BANK-PAYMENT` (`supplier-bank-account:update` đối với `payment:approve`) giữ nguyên và đã có tác dụng vì cả hai mã nay đều có trong danh mục.

## Hệ quả

- Quyền mới `finance.payment:read|create|approve`, `masterdata.supplier-bank-account:read`, `masterdata.customer-bank-account:read|update`. `finance.payment:approve` **bắt đăng nhập hai lớp** (`requires_mfa = true` cùng migration, theo ADR 0023: duyệt chi là chức năng duyệt chi đầu tiên; người dùng chọn làm ngay ở lát 2, thay vì hoãn sang lát 4 như ADR 0035 dự kiến), nên ở dev duyệt phiếu chi cần tắt MFA bằng profile `dev` hoặc đi luồng trình duyệt; lát 4 còn lại các quyền chi tiền khác. **Tenant đã có phải giao tay quyền và vai trò mẫu mới** và đổi quyền của Kế toán viên, Thủ quỹ (bỏ `receipt:create` khỏi Kế toán viên) để khỏi vướng cặp tách nhiệm.
- **Tenant đã khởi tạo trước bản này không có quy tắc FIN-PAY** (như FIN-RCV ở ADR 0035): thêm tay qua `/api/posting-rules`. Đây là loại sự kiện thứ hai: bản phát hành thêm handler mới phải **dừng core-worker cũ trước khi thay core-api** (`STOP_WORKERS_FIRST=1`), nếu không worker cũ nhận sự kiện FIN-PAY chưa có handler.
- Tài khoản nhận mới đổi làm phiếu cần hai người duyệt; tổ chức chỉ có một người giữ quyền duyệt chi thì phiếu đó không duyệt xong được (có chủ ý, như tách nhiệm `FULL`).
- Phiếu chi tiền mặt không có tài khoản nhận nên không có cấp thêm; quy tắc 7 ngày chỉ cho chi qua tài khoản ngân hàng.
- `settleDocId` không được `finance` kiểm và phạm vi đơn vị của người duyệt chưa kiểm, như phiếu thu (ADR 0035).
- So sánh 7 ngày dùng bean `Clock`, không dùng giờ máy (test dùng `MutableClock`).
- Chứng từ khai cấp duyệt thêm phải có mức tách nhiệm `WORKFLOW` hoặc `FULL` (khung ném `IllegalStateException` với `CREATOR`), vì chỉ hai mức đó chặn người đã duyệt một cấp khác.
- `@AuditTrail` của tài khoản ngân hàng và phiếu chi lưu nguyên số tài khoản vào `plt.audit_log`: API đọc nhật ký làm sau này phải che các cột `account_no`, `payee_account_no`.

## Cập nhật 2026-12-17: tài khoản ngân hàng khách hàng cần MFA

`masterdata.customer-bank-account:update` đặt `requires_mfa = true` ([ADR 0023](0023-bat-buoc-mfa-theo-quyen.md), mục "Cập nhật 2026-12-17"): tài khoản này là nơi hoàn tiền cho khách, cùng nhóm với tài khoản nhà cung cấp. `:read` vẫn không nhạy cảm và không cần MFA.

## Cập nhật 2026-12-26: đã có phiếu đảo

Phiếu chi nhà cung cấp đã ghi sổ đảo được bằng `POST /api/payments/{id}/reverse` ([ADR 0067](0067-dao-chung-tu-hach-toan-theo-su-kien.md)). Phiếu đảo chép bản chụp tài khoản nhận và không cần cấp duyệt thêm vì tiền không đi ra.

## Cập nhật 2026-12-26 (trả tiền khách hàng)

Phiếu chi có thêm loại trả tiền khách hàng `CUSTOMER_REFUND` ([ADR 0069](0069-huy-thay-the-hoa-don-ban-va-tra-tien-khach.md)). Tài khoản của khách hàng vì vậy cũng là nơi tiền đi ra: có mốc `details_changed_at`, bản chụp và quy tắc 7 ngày như tài khoản nhà cung cấp, và cặp tách nhiệm `SOD-CUSTOMER-BANK-PAYMENT`.

## Cập nhật 2026-12-31: không trả hai lần một hóa đơn (giao diện C3 phần 1a)

Trước đây phiếu chi không so với số còn nợ. Hai phiếu cùng trả một hóa đơn đều duyệt được, phiếu thứ hai lặng lẽ thành tiền trả trước.

- Mỗi dòng của phiếu chi nhà cung cấp, phiếu thu khách hàng và phiếu thu nhà cung cấp hoàn tiền không được vượt **số còn mở trừ phần phiếu khác đang giữ** (`409 MEP-FIN-EXCEEDS-OPEN-AMOUNT`, mỗi dòng một lỗi). Phiếu chờ duyệt, hoặc đã duyệt mà chưa vào sổ, là đang giữ. Xét dưới khóa theo đối tác lúc trình và ở mỗi lần duyệt.
- Tiền thừa vẫn trả, thu được: để ở phần chưa phân bổ, thành tiền trả trước.
- Dòng nêu chứng từ **chưa vào sổ** thì không chặn, chỉ có `warnings`: hai chứng từ có thể vào sổ theo thứ tự bất kỳ.
- `GET /api/payments/open-debts?supplierId=` và `GET /api/receipts/open-debts?customerId=|supplierId=` liệt kê từng khoản kèm số còn đóng được. Người lập phiếu chọn từ đó, không cần quyền xem công nợ của kế toán.
- Cổng `CustomerCredits` của ADR 0069 thành `PartnerBalances`, dùng cho cả bốn chiều nợ. Trả tiền khách hàng giữ luật chặt và mã lỗi riêng.
- Quy tắc mặc định FIN-RCV, FIN-PAY, FIN-CUS-REF, FIN-SUP-REF có thêm dòng đọc `openItemLines`. Doanh nghiệp đã có phải sửa tay, không thì phiếu đóng nợ đầu kỳ vào hàng đợi lỗi vì Nợ khác Có.
- Giám đốc giữ thêm `finance.payment:approve`, để có người thứ hai duyệt khi tài khoản nhận vừa đổi.
