# ADR 0032: Sổ cái chỉ thêm, phiếu kế toán là chứng từ riêng, kỳ kế toán theo tháng dương lịch

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-13
- **Liên quan:** [mục 5](../spec/05-phan-he.md), [mục 6](../spec/06-hach-toan.md), [mục 10.2, 10.4](../spec/10-phan-quyen.md), [mục 12](../spec/12-luu-tru.md), ADR 0003, ADR 0017, ADR 0020, ADR 0022, ADR 0025, ADR 0029

## Bối cảnh

Việc đầu tiên của GĐ 1 là sổ cái: `acc.journal_entry`, `journal_line`, `fiscal_period`; bút toán chỉ đảo, không sửa; kiểm kỳ còn mở. Đặc tả mục 5 liệt kê `journal_entry, journal_line` là bảng và "phiếu kế toán" là chứng từ; `docs/thuat-ngu.md` ghi "Bút toán (phiếu kế toán)" là `JournalEntry`, tức một bảng cho cả hai.

Bút toán vào sổ cái đến từ nhiều nguồn: phiếu kế toán người lập (Kế toán trưởng duyệt, mục 10.4), sự kiện của module nghiệp vụ (SAL-INV, PUR-GR…, việc 2 của GĐ 1, ADR 0003), chứng từ số dư đầu kỳ (mục 11.2, "ghi thẳng, không đi qua outbox") và bút toán kết chuyển cuối kỳ. Khung chứng từ (`DocumentLifecycle`, ADR 0017, 0022) luôn đòi một người dùng duyệt: `ConfiguredApprovalFlowResolver.onSubmit` trả `PENDING` cho mọi chứng từ, không có đường "duyệt tự động". Bút toán sinh từ sự kiện không có người lập hay người duyệt (chứng từ gốc đã được duyệt ở module nghiệp vụ), nên không đi qua khung được nếu `journal_entry` là chứng từ.

Năm tài chính: Luật Kế toán cho phép năm tài chính bắt đầu ở đầu một quý, nhưng khung chứng từ đang cấp số theo năm dương lịch của ngày chứng từ (ADR 0025) và tính hạn lưu theo năm dương lịch (ADR 0017).

## Quyết định

Người dùng chốt hai điểm ngày 2026-12-13.

**1. Tách sổ cái khỏi phiếu kế toán.**

- **Sổ cái** `acc.journal_entry` + `acc.journal_line`: **chỉ thêm** (trigger `plt.append_only()` cho `update`/`delete`/`truncate`, `mep_app` bị thu `update, delete`), không phải chứng từ (không kế thừa `DocumentEntity`, không có trạng thái). Mọi nguồn ghi vào đây qua một cửa duy nhất là `GeneralLedger.post` (`vn.mep.accounting.internal.gl`), chạy trong transaction của người gọi. Đầu bút toán ghi ngày hạch toán (`entry_date` = ngày chứng từ), kỳ (`fiscal_period_id`), đơn vị, nguồn (`source_type`: `MANUAL`, `EVENT`, `OPENING`, `CLOSING`; lát này chỉ có `MANUAL`), chứng từ nguồn (`source_doc_type`, `source_doc_id`, `source_doc_no`), sự kiện nguồn (`source_event_id`, duy nhất trong tenant: một sự kiện không sinh hai bút toán, dành cho việc 2), bút toán bị đảo (`reversal_of_id`, duy nhất: mỗi bút toán đảo được một lần), tổng tiền và hạn lưu (`R10`, 31/12 năm của ngày hạch toán + 10 năm). Dòng có số hiệu tài khoản, tài khoản cấp 1 (`system_code`, để gom báo cáo), Nợ hoặc Có (đúng một bên dương, VND scale 0), diễn giải và các chiều phân tích: đối tượng công nợ (`partner_type` `CUSTOMER`/`SUPPLIER` + `partner_id`) và đơn vị chịu chi phí (`org_unit_id`, mục "trung tâm chi phí" của `md.org_unit`).
- **Phiếu kế toán** `acc.journal_voucher` + `acc.journal_voucher_line`: chứng từ theo khung (`DocumentEntity`, loại `JOURNAL_VOUCHER`, mã số `PKT`, `PKT-2026-000001`), lớp lưu trữ `R10`, mức tách nhiệm `FULL`, giá trị chọn luồng duyệt là tổng Nợ. Nháp sửa được (thay cả bộ dòng), trình, trả về, duyệt; **duyệt đủ cấp thì trong cùng transaction ghi một bút toán `MANUAL` vào sổ cái rồi đánh dấu phiếu `POSTED`** (khung tính mã băm). Đảo: `POST /api/journal-vouchers/{id}/reverse` lập phiếu nháp có `reversal_of_id` trỏ phiếu gốc đã ghi sổ, dòng đảo Nợ/Có của phiếu gốc và không sửa được; phiếu đảo đi hết vòng duyệt, khi ghi sổ thì bút toán của nó trỏ `reversal_of_id` về bút toán của phiếu gốc. Không đảo phiếu đảo; mỗi phiếu chỉ có một phiếu đảo (chỉ mục duy nhất); xóa phiếu đảo còn nháp thì lập lại được. Phiếu đảo là đường sửa sai duy nhất nên **không bị chặn vì đối tượng của phiếu gốc nay đã ngừng dùng** (người dùng chốt 2026-12-14): khi trình và ghi sổ bút toán đảo, khách hàng, nhà cung cấp và đơn vị chỉ cần có trong tenant ở mọi trạng thái (`MasterDataApi.customerExists`/`supplierExists`, `OrgUnitDirectory.exists`), còn tài khoản và kỳ vẫn kiểm như thường; đổi lại `GeneralLedger.post` từ chối bút toán đảo không phải ảnh đổi bên đúng của bút toán gốc (cùng đơn vị, cùng tài khoản, đối tượng, đơn vị chịu chi phí, Nợ và Có đổi chỗ), nên cách kiểm nới tay chỉ lặp lại tham chiếu đã có trong sổ.
- **Kiểm trước khi ghi sổ** (`GeneralLedger.post`, mục 6 "Quy tắc hạch toán mẫu"): ít nhất hai dòng, mỗi dòng đúng một bên dương, tổng Nợ = tổng Có (`compareTo`, scale 0) → `MEP-ACC-UNBALANCED`; mỗi tài khoản **hạch toán được** tại ngày hạch toán → `MEP-ACC-ACCOUNT-NOT-POSTABLE`: tài khoản chi tiết của tenant đang dùng và chưa có con, hoặc tài khoản lá của danh mục mà tenant chưa mở tài khoản chi tiết dưới nó; chính nó và chuỗi cha trong danh mục còn hiệu lực theo `effective_from`/`effective_to` tại ngày hạch toán (ADR 0029, "Còn mở" (2)); kỳ chứa ngày hạch toán có và đang mở, khóa dòng kỳ `FOR SHARE` → `MEP-ACC-PERIOD-NOT-OPEN`. Database là lớp chặn cuối: trigger `acc.check_journal_entry_period()` (trước khi thêm đầu bút toán, đọc kỳ `FOR SHARE`, SQLSTATE `MEP07`) và constraint trigger hoãn tới commit `acc.check_journal_entry_balanced()` (sau khi thêm đầu hoặc dòng: đủ hai dòng, Nợ = Có = tổng của đầu, SQLSTATE `MEP06`); thêm dòng vào bút toán của transaction trước cũng bị chặn vì làm lệch tổng.
- **Khóa giữa ghi sổ và cây tài khoản:** ghi sổ giữ khóa advisory **chia sẻ** `acc.account` theo tenant; mở tài khoản chi tiết và ngừng dùng tài khoản giữ khóa **độc quyền** cùng khóa đó (`AccountService` đã có). Nhờ vậy việc "tài khoản chưa có con" không đổi giữa lúc kiểm và lúc commit, còn các lần ghi sổ không chặn nhau. Kèm hai ràng buộc còn nợ của ADR 0029: không mở tài khoản chi tiết dưới một tài khoản (chi tiết hoặc lá của danh mục) đã có bút toán → `MEP-ACC-ACCOUNT-HAS-ENTRIES` (nó sẽ thành tài khoản tổng hợp mà còn số phát sinh); không ngừng dùng tài khoản còn số dư → `MEP-ACC-ACCOUNT-HAS-BALANCE`.
- Đọc sổ cái: `GET /api/journal-entries` (lọc khoảng ngày, nguồn; phân trang) và `GET /api/journal-entries/{id}` (kèm dòng), quyền `accounting.journal:read`.

Phương án đã loại: một bảng `journal_entry` kế thừa `DocumentEntity` cho mọi nguồn. Giữ đúng tên bảng của đặc tả nhưng buộc khung chứng từ có đường "duyệt tự động" cho người lập là hệ thống, tức nới chính chỗ chặn tự lập tự duyệt và tách nhiệm của `platform` cho một nhu cầu của riêng sổ cái; bút toán sự kiện còn mang trạng thái và số `PKT` vô nghĩa.

**2. Kỳ kế toán là tháng dương lịch, năm tài chính trùng năm dương lịch.** `acc.fiscal_period` mỗi dòng một tháng (`fiscal_year`, `period_no` 1–12, `start_date`, `end_date`, `status` `OPEN`/`CLOSED`, người và lúc khóa, lý do mở lại gần nhất); không xóa. Kỳ không tự sinh: Kế toán trưởng **mở năm tài chính** (`POST /api/fiscal-years`, quyền mới `accounting.period:create`) thì có đủ 12 kỳ đang mở; năm mới phải liền kề các năm đã có (năm đầu tùy ý, sau đó chỉ năm lớn nhất + 1 hoặc nhỏ nhất − 1), và không mở năm nhỏ nhất − 1 khi đã có kỳ khóa (năm đó nằm trước kỳ đã khóa, ghi sổ vào đó làm đổi số dư đầu của kỳ đã khóa) → `MEP-ACC-FISCAL-YEAR-INVALID`. Ngày chứng từ không thuộc kỳ nào hoặc thuộc kỳ đã khóa thì không ghi sổ được.

- **Khóa kỳ** `POST /api/fiscal-periods/{id}/close` (quyền có sẵn `accounting.period:approve`, cần MFA, `If-Match`): theo thứ tự thời gian (kỳ ngay trước, nếu có, đã khóa) và không còn phiếu kế toán nháp, chờ duyệt hay đã duyệt mà chưa ghi sổ có ngày trong kỳ → `MEP-ACC-PERIOD-ORDER`, `MEP-ACC-PERIOD-HAS-PENDING`. Điều kiện "outbox không còn sự kiện chờ hoặc lỗi của kỳ" và kết chuyển ACC-CLOSE thêm ở việc 7 của GĐ 1, khi bộ hạch toán có thật.
- **Mở lại kỳ** `POST /api/fiscal-periods/{id}/reopen` (quyền nhạy cảm có sẵn `accounting.period:reopen`, cần MFA, `If-Match`, lý do 10–500 ký tự bắt buộc, mục 10.4): đi ngược thứ tự (kỳ ngay sau, nếu có, đang mở). Lý do ghi ở cột `reopen_reason` và qua `@AuditTrail` vào nhật ký thay đổi (lịch sử mọi lần mở lại).
- Mở năm, khóa và mở lại kỳ xếp hàng bằng khóa advisory `acc.fiscal_period` theo tenant; ghi sổ chỉ khóa `FOR SHARE` đúng dòng kỳ của nó nên chờ lần khóa kỳ đang dở và ngược lại.
- Xem kỳ: `GET /api/fiscal-periods?year=` (tối đa 12 dòng, không phân trang), quyền mới `accounting.period:read`.

Phương án đã loại (lúc này): năm tài chính bắt đầu ở tháng tùy chọn. Kéo theo đổi năm của số chứng từ và hạn lưu trong khung chứng từ của `platform`; chưa có khách nào cần. Thêm khi có, bằng ADR mới.

**3. Quyền.** Phiếu kế toán dùng mã đã có trong danh mục: `accounting.journal:read|create|approve`; đảo là lập phiếu đảo (`:create`) rồi duyệt (`:approve`), **không** thêm hành động `reverse` vì ADR 0020 chỉ có tám hành động (việc 4 của GĐ 1 ghi `accounting.journal:reverse` là tên dự kiến, nay bỏ); xóa phiếu nháp cần `:create`. Hai mã mới thêm vào `plt.permission`: `accounting.period:read` (Kế toán viên, Kế toán trưởng, Giám đốc) và `accounting.period:create` (Kế toán trưởng). Luồng duyệt mặc định của `JOURNAL_VOUCHER` là một cấp (không có `plt.approval_flow` nào thì như M5); doanh nghiệp tự cấu hình cấp Kế toán trưởng ở `/api/approval-flows`.

## Hệ quả

- **Lệch đặc tả:** mục 5 thêm `journal_voucher` vào danh sách bảng và nói rõ phiếu kế toán là chứng từ, bút toán là dòng sổ cái chỉ thêm; `docs/thuat-ngu.md` tách "Bút toán" (`JournalEntry`) và "Phiếu kế toán" (`JournalVoucher`). Đã sửa cả Markdown và docx gốc cùng đợt.
- Bộ hạch toán (việc 2), chứng từ số dư đầu kỳ (việc 9) và kết chuyển (việc 7) ghi vào sổ cái bằng `GeneralLedger.post` với `source_type` tương ứng, không đi qua khung chứng từ; bút toán sự kiện mang `source_event_id`. Ai đặt `POSTED` cho chứng từ nghiệp vụ vẫn là điểm chưa chốt (việc 2).
- Một bút toán sai đã ghi sổ chỉ sửa bằng phiếu đảo có duyệt, kể cả bút toán sự kiện; nhưng bút toán sự kiện nên đảo bằng chứng từ đảo của module nghiệp vụ (hàng bán trả lại, hủy hóa đơn), nên phiếu đảo lát này chỉ đảo phiếu kế toán.
- `GeneralLedger.post` không tự kiểm quyền (worker và service khác gọi nó dưới quyền của chính chúng); chỉ service có `@PreAuthorize` được gọi nó.
- Phiếu kế toán và sổ cái chưa lọc theo phạm vi đơn vị của người xem (như danh mục, ADR 0028); lọc khi làm báo cáo theo đơn vị.
- Dòng tài khoản công nợ (131, 331…) chưa **buộc** có đối tượng: quy tắc này đi cùng công nợ mở `acc.open_item` (việc 3).
- Vai trò mẫu (`DefaultRoleTemplates`) chỉ áp cho tenant khởi tạo sau đợt này: tenant đã có (staging, dữ liệu GĐ 0) phải giao tay `accounting.period:read|create` cho Kế toán trưởng (và `:read` cho Kế toán viên, Giám đốc) trước khi mở năm tài chính, như tiền lệ của `platform.import-batch:*` (ADR 0030).
- Số tiền mỗi dòng và tổng Nợ, tổng Có tối đa 19 chữ số (cột `numeric(19,0)`), kiểm ở `GeneralLedger.requireWellFormed` thành 400 theo field thay vì tràn số ở database.
- `MEP06`, `MEP07` là lỗi lập trình (service đã kiểm dưới cùng khóa): ra 500 `MEP-API-INTERNAL`, không phải mã nghiệp vụ.
- Sổ cái chưa có mã băm từng bút toán và job tính lại hằng tháng (mục 12.2): làm ở việc 10 của GĐ 1; phiếu kế toán đã có mã băm của khung chứng từ.
- Xem lại khi có khách cần năm tài chính lệch năm dương lịch, hoặc khi bút toán sự kiện cần sửa không qua chứng từ đảo.

## Cập nhật 2026-12-17: duyệt phiếu đảo cần MFA

Phiếu đảo vẫn duyệt bằng `accounting.journal:approve` chung với phiếu thường (không có `accounting.journal:reverse`), nhưng `JournalVoucherService.approve` đòi đăng nhập hai lớp ở mọi cấp khi phiếu có `reversalOfId` ([ADR 0023](0023-bat-buoc-mfa-theo-quyen.md), mục "Cập nhật 2026-12-17"). Lập phiếu đảo không đòi.

## Cập nhật 2026-12-31: ai xem được sổ cái, và bút toán của một chứng từ

- Phiếu kế toán xem và ghi theo đơn vị của phiếu. Sổ cái, kỳ kế toán cần quyền giao ở toàn doanh nghiệp ([ADR 0074](0074-pham-vi-don-vi-khi-xem-va-ghi-chung-tu.md), mục "Cập nhật 2026-12-31: kế toán").
- `GET /api/journal-entries/of-document?documentType=&documentId=` trả mọi bút toán của một chứng từ kèm dòng, cho khối "Bút toán" ở trang chứng từ. Danh sách sổ cái lọc thêm theo số hiệu tài khoản, đối tượng, đơn vị và chữ.
