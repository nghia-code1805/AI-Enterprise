# Tài liệu MEP

Đặc tả gốc là file `Mô hình hệ thống doanh nghiệp sản xuất (MEP).docx` (21/11/2026; sửa 07/12/2026: Keycloak ở mục 9.2, 9.4, 10.5 theo [ADR 0013](adr/0013-keycloak-xac-thuc-quyen-o-loi.md); ảnh Docker và cổng quản lý ở mục 9.2 theo [ADR 0019](adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md)) ở thư mục gốc repo. Thư mục `spec/` là bản Markdown của nó, **mỗi file một mục, giữ nguyên số mục**, để đọc và so sánh thay đổi trong Git.

## Đặc tả (`spec/`)

| Mục | File | Nội dung |
|---|---|---|
| 1 | [01-tom-tat-gia-dinh.md](spec/01-tom-tat-gia-dinh.md) | Tóm tắt, doanh nghiệp mẫu, 9 phân hệ, 6 nguyên tắc thiết kế |
| 2 | [02-ban-do-phan-he.md](spec/02-ban-do-phan-he.md) | Bản đồ phân hệ, luồng sự kiện về Kế toán |
| 3 | [03-du-lieu-chu.md](spec/03-du-lieu-chu.md) | 10 nhóm dữ liệu chủ, liên kết bù trừ khách hàng – nhà cung cấp |
| 4 | [04-quy-trinh.md](spec/04-quy-trinh.md) | O2C, P2P, Plan-to-Produce, Hire-to-Pay, Record-to-Report |
| 5 | [05-phan-he.md](spec/05-phan-he.md) | Chức năng, chứng từ, bảng cốt lõi của từng phân hệ |
| 6 | [06-hach-toan.md](spec/06-hach-toan.md) | Ma trận hạch toán tự động theo TT99, quy tắc hạch toán mẫu |
| 7 | [07-gia-thanh.md](spec/07-gia-thanh.md) | Giá thành theo lệnh, thứ tự chạy cuối kỳ |
| 8 | [08-nhan-su-luong.md](spec/08-nhan-su-luong.md) | Công thức lương, tham số pháp lý 2026 |
| 9 | [09-kien-truc.md](spec/09-kien-truc.md) | Kiến trúc kỹ thuật, cấu trúc code, outbox, rủi ro, thời gian thực |
| 10 | [10-phan-quyen.md](spec/10-phan-quyen.md) | Phân quyền, vai trò mẫu, tách nhiệm, phê duyệt theo hạn mức |
| 11 | [11-so-du-dau-ky.md](spec/11-so-du-dau-ky.md) | Số dư đầu kỳ, chuyển dữ liệu khách mới |
| 12 | [12-luu-tru.md](spec/12-luu-tru.md) | Lưu trữ, tiêu hủy theo NĐ 174/2016 |
| 13 | [13-lo-trinh.md](spec/13-lo-trinh.md) | Lộ trình 6 giai đoạn, 5 cổng kiểm tra |
| 14 | [14-phap-ly.md](spec/14-phap-ly.md) | Căn cứ pháp lý và nguồn |

Hình gốc trong docx: [`spec/images/`](spec/images/) (bản đồ phân hệ, sơ đồ triển khai, lộ trình); mỗi hình có bản chữ trong file mục tương ứng.

## Quyết định kiến trúc (`adr/`)

| ADR | Quyết định |
|---|---|
| [0001](adr/0001-modular-monolith-va-integration-gateway.md) | Lõi modular monolith + một integration-gateway |
| [0002](adr/0002-outbox-trong-postgresql.md) | Hàng đợi sự kiện là bảng outbox trong PostgreSQL |
| [0003](adr/0003-hach-toan-qua-su-kien-va-posting-rule.md) | Phân hệ không tự ghi sổ cái; hạch toán theo quy tắc cấu hình |
| [0004](adr/0004-multi-tenant-rls.md) | Multi-tenant bằng `tenant_id` + Row-Level Security |
| [0005](adr/0005-schema-va-flyway-theo-module.md) | Mỗi module một schema và một thư mục Flyway |
| [0006](adr/0006-tham-so-phap-ly-co-ngay-hieu-luc.md) | Tham số pháp lý có ngày hiệu lực |
| [0007](adr/0007-polling-15-giay.md) | Polling 15 giây thay vì WebSocket/SSE |
| [0008](adr/0008-tach-bang-khach-hang-nha-cung-cap.md) | Tách bảng khách hàng / nhà cung cấp + bảng liên kết bù trừ |
| [0009](adr/0009-rao-chan-chat-luong-tu-dong.md) | Rào chắn chất lượng tự động trong build (Spotless, NullAway, ArchUnit, enforcer, failsafe) |
| [0010](adr/0010-khoa-chinh-uuidv7-va-tenant-id-uuid.md) | Khóa chính `uuid` v7 sinh ở ứng dụng, `tenant_id` kiểu `uuid` |
| [0011](adr/0011-rls-bien-phien-va-role-database.md) | Ba role database, RLS bắt buộc (cả chủ bảng) và biến phiên `app.tenant_id` theo transaction |
| [0012](adr/0012-nhan-dung-chung-trong-platform.md) | Nhân dùng chung đặt trong `platform`, mở bằng named interface `kernel` |
| [0013](adr/0013-keycloak-xac-thuc-quyen-o-loi.md) | Keycloak chỉ xác thực (một realm `mep`, claim `tenant_id`, audience `mep-core`); quyền nghiệp vụ và phạm vi đơn vị ở lõi |
| [0014](adr/0014-quy-uoc-rest-api.md) | Quy ước REST: lỗi `ProblemDetail` có mã `MEP-…` ổn định, `BigDecimal` dạng chuỗi, phân trang offset/keyset, `ETag`/`If-Match`, `Idempotency-Key` ([mã lỗi](api/ma-loi.md)) |
| [0015](adr/0015-lam-tron-half-up.md) | Làm tròn `HALF_UP` một lần ở cuối phép tính, VND scale 0, đơn giá và số lượng scale 4; chỉ `Amounts` làm tròn (ArchUnit chặn) |
| [0016](adr/0016-ham-security-definer-da-tenant.md) | Role `mep_cross_tenant` (`NOLOGIN BYPASSRLS`) làm chủ hàm `SECURITY DEFINER` đa tenant, quy tắc viết hàm, ba luật lint, `DatabaseRoleGuard` từ chối thành viên role bỏ qua RLS, thu `CONNECT`/`TEMPORARY` của PUBLIC |
| [0017](adr/0017-co-che-nghiep-vu-dung-chung.md) | Cơ chế nghiệp vụ dùng chung của `platform` (M5): job của worker (ShedLock, `plt.job_run`, một tenant một transaction), `SystemActor` cho `@PreAuthorize` ở worker, bảng chỉ thêm không có `version`/`updated_*`, outbox (`PlatformApi.publish` cùng transaction, xử lý theo cặp sự kiện–handler, mapper JSON khoan dung), change feed (`PlatformApi.notifyChange`, `seq` cấp lúc commit theo tenant, `GET /api/updates` có `reset`/`hasMore`, dọn sau 24 giờ), nhật ký thay đổi (`@AuditTrail` ghi `plt.audit_log` cùng transaction), chặn đổi tenant giữa transaction, khung chứng từ (`DocumentEntity` + `DocumentLifecycle`: cấp số khi duyệt, chặn tự duyệt, hạn lưu trữ, mã băm) |
| [0018](adr/0018-frontend-angular-mep-ui.md) | Frontend `mep-web` (M7): một ứng dụng Angular 22 zoneless, ranh giới lớp do plugin ESLint `mep` (PrimeNG chỉ trong `shared/ui`, hai cổng `@ui` và `@ui/shell`), kiểu API sinh từ `openapi.json` bằng `@hey-api/openapi-ts` (`check:api`), đăng nhập code + PKCE với token ở `sessionStorage`, cấu hình chạy `/config.json`, `IdempotentCommand` và chuỗi interceptor `problem → retry → idempotency → auth`, lỗi theo `code` (`ERROR_POLICY`, `check:error-codes`), một vòng hỏi `/api/updates` 15 giây, SignalStore `withPagedList`/`withDocument`, tiền là chuỗi (chỉ `shared/decimal` tính), `mep-ui` trên PrimeNG 22 (giấy phép PrimeUI thương mại, khóa ở cấu hình chạy), Playwright trên stack thật dưới CSP chặt ([mep-web/README.md](../mep-web/README.md)) |
| [0019](adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md) | Vận hành, quan sát và cổng quản lý (M6; viết trước ADR 0018 của M7): cổng quản lý riêng không token (luật khớp theo cổng cục bộ, thất bại theo hướng đóng), tracing chỉ lan truyền và gắn log (xuất span cần `MEP_OTLP_ENABLED` + `MEP_OTLP_ENDPOINT`), `traceId` do code MEP đặt, ứng dụng đo tải dựng từ classpath test, `forward-headers-strategy=native` với `MEP_TRUSTED_PROXIES`, timeout phiên ở Hikari `connection-init-sql`, log JSON ECS, cron có `zone`, metric và cảnh báo, kết quả đo k6 và quyết định giữ luồng ảo tắt ([hướng dẫn vận hành](ops/trien-khai.md)) |
| [0020](adr/0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md) | Người dùng, vai trò, quyền và phạm vi dữ liệu ở lõi (GĐ 0): `plt.permission` là bảng global còn `role`, `role_permission`, `user_role`, `app_user` theo tenant (RLS); `user_role.org_unit_id` được để trống = toàn tenant (`nulls not distinct`); mã quyền dùng bảy hành động `read/create/update/approve/cancel/export/post` cộng `reopen`, quyền nhạy cảm là chức năng riêng có cờ `sensitive`; `DatabasePermissionResolver` thay nguồn cấu hình ở môi trường thật, cache 60 giây giữ nguyên |
| [0021](adr/0021-so-tenant-plt-tenant.md) | Sổ tenant `plt.tenant` (GĐ 0): bảng theo tenant (`id = tenant_id`), đăng ký và đổi trạng thái qua hàm `SECURITY DEFINER` ghi `plt.tenant_event`, bên vận hành đi qua token dịch vụ với quyền `operator.*` ngoài danh mục quyền, worker khởi tạo tenant (vai trò mẫu, quản trị viên đầu tiên), trạng thái kiểm mỗi request qua cache 30 giây, tên tenant ở `/api/me` |
| [0022](adr/0022-tach-nhiem-nguoi-duyet-da-sua-hoac-trinh.md) | Tách nhiệm khi người duyệt đã sửa hoặc trình chứng từ (GĐ 0): mức `CREATOR`/`WORKFLOW`/`FULL` khai trên từng loại chứng từ, lịch sử `plt.document_event` (không đọc `audit_log`), luồng duyệt theo hạn mức, ngoại lệ của Giám đốc mặc định tắt và luôn lên báo cáo hậu kiểm |
| [0023](adr/0023-bat-buoc-mfa-theo-quyen.md) | Bắt buộc MFA theo quyền (GĐ 0–1): cờ `requires_mfa` trên `plt.permission`, lõi kiểm `acr` và `auth_time` của token mỗi request (không gộp vào cache quyền), báo thiếu theo RFC 9470 (401 `insufficient_user_authentication`), không gán cho service account |
| [0024](adr/0024-tai-khoan-nguoi-dung-hang-doi-yeu-cau.md) | Tài khoản người dùng của tenant (GĐ 0): hàng đợi yêu cầu `plt.account_request` do `mep-ops` xử lý, credential ghi Keycloak chỉ ở `mep-ops`, import CSV, `TenantResolver` là nơi duy nhất xác định tenant, hướng nâng cấp Keycloak Organizations (>= 26.7) |
| [0025](adr/0025-dinh-dang-va-cap-so-chung-tu.md) | Định dạng và cách cấp số chứng từ (GĐ 0): `<mã loại>-<năm>-<6 chữ số>`, liên tục không hở nhờ bộ đếm `plt.doc_sequence` tăng trong transaction duyệt, năm theo ngày chứng từ, mã loại do thực thể khai (`numberPrefix()`) |
| [0026](adr/0026-y-kien-cua-nguoi-duyet.md) | Ý kiến của người trình, trả về và duyệt (GĐ 0): cột `comment` của `plt.document_event`, bắt buộc khi trả về nháp, dấu ngoại lệ tách nhiệm thành cột riêng, lịch sử đọc bằng `DocumentLifecycle.history` |
| [0027](adr/0027-tham-so-phap-ly-chi-ben-van-hanh-ghi.md) | Tham số pháp lý `plt.legal_param` (GĐ 0): bảng dùng chung chỉ thêm dòng, chỉ bên vận hành ghi (qua hàm `SECURITY DEFINER`), gỡ quyền `platform.legal-param:update` của tenant, tra theo ngày nghiệp vụ bằng `PlatformApi.legalParam`, nạp số liệu 2026 |
| [0028](adr/0028-du-lieu-chu-md.md) | Dữ liệu chủ `md` (GĐ 0): chỉ duyệt khách hàng và nhà cung cấp (người khác người tạo), thêm `md.uom` và hai bảng tài khoản ngân hàng ngoài mục 5, cây tổ chức một bảng, nhóm hạch toán là nhãn trong code, `OrgUnitDirectory` đảo phụ thuộc để kiểm đơn vị khi giao vai trò |
| [0029](adr/0029-he-thong-tai-khoan-tt99.md) | Hệ thống tài khoản TT99 (GĐ 0): danh mục toàn cục `acc.system_account` chỉ đọc (đổi bằng migration) và tài khoản chi tiết `acc.account` theo tenant; dữ liệu 71 tài khoản chờ Phụ lục II |
| [0030](adr/0030-nhap-danh-muc-hang-loat.md) | Nhập danh mục hàng loạt (GĐ 0): tệp `.xlsx`/`.csv` thô vào vùng tạm `plt.import_batch`, lỗi theo dòng, ghi qua service của module (khách hàng, nhà cung cấp vào `DRAFT`), cổng cắm `ImportTarget`; đường duy nhất miễn `Idempotency-Key` |
| [0031](adr/0031-staging-va-trien-khai-cuon-chieu.md) | Staging cục bộ (Docker Compose + nginx, hai core-api) và triển khai cuốn chiếu không gián đoạn (GĐ 0): rút node khỏi nginx trước khi dừng êm, hoàn tác khi node mới không khỏe, kịch bản đo tải liên tục; giới hạn của staging một máy |
| [0032](adr/0032-so-cai-phieu-ke-toan-va-ky-ke-toan.md) | Sổ cái, phiếu kế toán và kỳ kế toán (GĐ 1): sổ cái `acc.journal_entry`/`journal_line` chỉ thêm, mọi nguồn qua `GeneralLedger.post`; phiếu kế toán `acc.journal_voucher` là chứng từ riêng, duyệt đủ cấp thì ghi sổ, sai thì phiếu đảo; kỳ theo tháng, năm tài chính = năm dương lịch, khóa theo thứ tự, mở lại ngược thứ tự kèm lý do |
| [0033](adr/0033-bo-hach-toan-theo-su-kien.md) | Bộ hạch toán theo sự kiện (GĐ 1): handler outbox của `accounting` áp `acc.posting_rule` (cột có cấu trúc, không biểu thức), lỗi nghiệp vụ vào hàng đợi `acc.posting_event` cho kế toán hạch toán lại hoặc bỏ qua; chứng từ nguồn sang `POSTED` qua cổng `DocumentPostingTarget` do module nguồn cài; thêm handler cho loại sự kiện đã có thì dừng worker cũ trước; công cụ đặt lại sự kiện outbox `FAILED` |
| [0034](adr/0034-cong-no-mo-va-bu-tru.md) | Công nợ mở (GĐ 1): mọi dòng sổ cái 131/331 là một khoản mở `acc.open_item` (dòng 131/331 bắt buộc có đối tượng đúng loại), khớp đích danh theo chứng từ, khớp khi đảo hoặc khớp tay, không tự khớp ngầm; bù trừ ACC-NET bằng chứng từ riêng có duyệt cho cặp đã liên kết |
| [0035](adr/0035-quy-tien-va-phieu-thu.md) | Quỹ tiền và phiếu thu (GĐ 1): quỹ `fin.cash_account` lưu số hiệu tài khoản sổ cái (111/112), phiếu thu FIN-RCV là loại sự kiện đầu tiên mang bút toán (Nợ tài khoản quỹ / Có 131, đóng chứng từ chỉ đích danh, phần dư là tiền ứng trước), quy tắc hạch toán mặc định nạp khi khởi tạo tenant qua `TenantInitializer` |
| [0036](adr/0036-phieu-chi-va-tai-khoan-ngan-hang-doi-tac.md) | Phiếu chi và tài khoản ngân hàng đối tác (GĐ 1): `md.supplier_bank_account`/`customer_bank_account` (quyền nhạy cảm, mốc `details_changed_at`), phiếu chi FIN-PAY có bản chụp tài khoản nhận kiểm lại lúc trình và duyệt, cấp duyệt thêm khi tài khoản đổi trong 7 ngày (`DocumentEntity.extraApprovalLevels`), `SOD-CASH-REQUEST` đổi sang `receipt:create` đối với `payment:create` |
| [0037](adr/0037-sao-ke-ngan-hang-va-doi-chieu.md) | Sao kê ngân hàng và đối chiếu (GĐ 1): `fin.bank_statement`/`bank_statement_line` nhập qua API, khớp tay có gợi ý một–một với phiếu thu và phiếu chi đã duyệt của cùng quỹ, bỏ qua dòng ngoài hệ thống kèm lý do, không tạo bút toán, không MFA |
| [0038](adr/0038-tai-san-co-dinh-va-khau-hao.md) | Tài sản cố định và khấu hao (GĐ 1): thẻ `acc.fixed_asset` sinh khi duyệt chứng từ ghi tăng FA-ACQ, chạy khấu hao ACC-DEP đường thẳng theo tháng do người dùng lập có duyệt, chặn khấu hao hai lần bằng hao mòn lũy kế lúc tính, đảo cần MFA |
| [0039](adr/0039-chi-phi-cho-phan-bo-242.md) | Chi phí chờ phân bổ TK 242 (GĐ 1): thẻ `acc.deferred_expense` sinh khi duyệt chứng từ ghi nhận (Nợ 242 / Có 331), chạy phân bổ ACC-ALLOC đường thẳng theo tháng do người dùng lập có duyệt, dùng lại công thức và cách chặn phân bổ hai lần của khấu hao, đảo cần MFA |
| [0040](adr/0040-khau-tru-thue-gtgt.md) | Khấu trừ thuế GTGT cuối tháng ACC-VAT (GĐ 1): chứng từ chạy tháng do người dùng lập có duyệt, hệ thống tính số khấu trừ (số nhỏ hơn giữa dư Nợ 133 và dư Có 33311) từ số dư sổ cái, ghi Nợ 33311 / Có 133; đúng thứ tự tháng, đảo cần MFA |
| [0041](adr/0041-ngoai-te-ty-gia-va-danh-gia-lai-acc-fx.md) | Ngoại tệ, tỷ giá và đánh giá lại ACC-FX (GĐ 1): `md.currency`/`md.exchange_rate`, tỷ giá VND/1 ngoại tệ scale 4, chiều ngoại tệ trên dòng sổ cái và phiếu kế toán, chứng từ chạy tháng đánh giá lại Nợ/Có 413 rồi kết chuyển 515/635; công nợ 131/331 ngoại tệ để GĐ 2 |
| [0042](adr/0042-ket-chuyen-xac-dinh-ket-qua-acc-close.md) | Kết chuyển xác định kết quả kinh doanh ACC-CLOSE (GĐ 1): chứng từ chạy tháng 521 → 511, doanh thu và chi phí → 911, 911 → 4212, bút toán nguồn `CLOSING`, chứng từ bổ sung thay cho đảo, khóa kỳ chặn khi còn số dư chưa kết chuyển; 4212 → 4211 đầu năm để việc riêng |
| [0043](adr/0043-bao-cao-tai-chinh-tt99.md) | Báo cáo tài chính B01, B02, B03 theo TT99 (GĐ 1): tính từ sổ cái lúc xem (không lưu bản), mẫu chỉ tiêu là dữ liệu trong code với phép đọc số dư theo số hiệu hoặc theo đối tượng, nhãn báo cáo trên tài khoản chi tiết (dài hạn, tương đương tiền, lãi vay), LCTT trực tiếp suy từ đối ứng, xuất PDF (PDFBox) và Excel; lưu bản ký để việc riêng |
| [0044](adr/0044-toan-ven-chung-tu-da-ghi-so.md) | Toàn vẹn chứng từ đã ghi sổ (GĐ 1): `SchemaLintIT` buộc bảng chứng từ và bảng dòng gắn đủ trigger dùng chung; job `document-integrity` hằng tháng băm lại chứng từ `POSTED`, sự cố ghi vào `plt.document_integrity_issue` (chỉ thêm) và làm lần chạy `FAILED`; sổ cái dựa vào cơ chế chỉ thêm |
| [0045](adr/0045-so-du-dau-ky.md) | Số dư đầu kỳ (GĐ 1): một chứng từ `OPENING_BALANCE` mỗi tenant, nạp năm phần qua khung nhập (phần chi phí dở dang theo lệnh thêm ở GĐ 3), đối chiếu tổng với chi tiết, duyệt cấp cuối thì ghi một bút toán `OPENING` ngày đầu tháng (131/331 theo từng hóa đơn), tạo thẻ TSCĐ (hao mòn mốc) và thẻ 242; không bút toán nào trước ngày chuyển đổi |
| [0046](adr/0046-phieu-kho-va-gia-xuat-kho.md) | Phiếu kho (GĐ 2): chứng từ của `inventory` (nhập `PNK`, xuất `PXK`, chuyển `PCK`) do thủ kho xác nhận bằng duyệt, tham chiếu đơn mua/đơn bán qua cổng `StockMoveSource` do module nguồn cài; duyệt đủ cấp là ghi sổ dưới khóa dòng tồn; không tồn âm; giá xuất biết ngay lúc xuất (bình quân di động hoặc FIFO theo tenant ở `inv.costing_policy`, giá theo mặt hàng × kho); chênh lệch giá hóa đơn mua là bản ghi `inv.cost_adjustment`; lô, serial, giữ hàng |
| [0047](adr/0047-han-muc-cong-no-dao-phu-thuoc.md) | Hạn mức công nợ (GĐ 2): `sales` khai cổng `ReceivableExposure`, `accounting` cài bằng `acc.open_item` (đảo phụ thuộc); mức dùng = khoản mở 131 + đơn đã duyệt chưa hóa đơn; kiểm dưới khóa theo khách hàng; mọi đơn qua luồng duyệt, vượt hạn mức đi luồng TPKD rồi GĐ |
| [0048](adr/0048-hach-toan-mua-ban-hang.md) | Hạch toán mua bán (GĐ 2): PUR-GR Có 3388 theo nhà cung cấp, PUR-INV chuyển sang một khoản mở 331 cho hóa đơn (lệch mục 6); SAL-DLV ghi 632 lúc giao, gửi bán qua 157; SAL-INV Có 33311; chiết khấu thương mại trừ trên dòng, sau bán qua 521 |
| [0049](adr/0049-hoa-don-dien-tu-va-cong-tich-hop.md) | Hóa đơn điện tử và cổng tích hợp (GĐ 2): việc `plt.integration_job` gửi sang gateway kèm khóa idempotency; gateway ghi kết quả qua hàm `SECURITY DEFINER` tự tra tenant, job của `platform` áp kết quả bằng `IntegrationResultHandler`; nhà cung cấp sau cổng `EInvoiceProvider`, MVP có bản giả lập; SAL-INV phát khi hóa đơn đã phát hành |
| [0050](adr/0050-tang-han-muc-cong-no-can-duyet.md) | Tăng hạn mức công nợ cần người khác duyệt (GĐ 2): giảm có hiệu lực ngay, tăng là đề nghị `md.customer_credit_limit_change` chờ người giữ `masterdata.customer-credit-limit:approve` khác người đề nghị duyệt; thay phần hạn mức của ADR 0028 |
| [0051](adr/0051-lenh-san-xuat-va-phieu-kho-cua-lenh.md) | Lệnh sản xuất (GĐ 3): chứng từ `LSX`, nguồn của bốn loại phiếu kho (xuất NVL, trả NVL, nhập sản phẩm, nhập phế liệu), khóa cổng `StockMoveSource` theo cặp loại nguồn và loại phiếu; xuất vượt định mức đi luồng `STOCK_ISSUE_OVER_NORM`; thêm MFG-RET, MFG-SCR và các mã đảo |
| [0052](adr/0052-gia-thanh-theo-lenh.md) | Giá thành theo lệnh (GĐ 3): một chứng từ chạy tháng `COSTING_RUN` thay bảy job của mục 7, chiều `production_order_id` trên sổ cái, chênh lệch chia theo tồn cuối tháng, `accounting` được gọi hàm điều chỉnh giá trị tồn, chốt giá thành là khóa ngày của kho và xưởng |
| [0053](adr/0053-mps-mrp-chay-theo-yeu-cau.md) | MPS và MRP (GĐ 3): chạy khi người dùng yêu cầu qua outbox ở worker, tính lại toàn bộ, đề xuất chuyển thành chứng từ nháp; không tính năng lực máy |
| [0054](adr/0054-nguoi-lam-o-xuong-va-nhan-vien-toi-thieu.md) | Người làm ở xưởng (GĐ 3): công nhân không đăng nhập, quản đốc lập phiếu báo công đoạn và chọn nhân viên; `hr.employee` tối thiểu làm sớm; `hr` không phụ thuộc `manufacturing` |
| [0055](adr/0055-kiem-tra-chat-luong-chan-nhap-kho.md) | Chất lượng (GĐ 3): mặt hàng có tiêu chuẩn thì phiếu nhập phải có phiếu kiểm tra đã kết luận, qua cổng `ReceiptInspection` do `inventory` khai, `quality` cài; NCR là chứng từ |
| [0056](adr/0056-hop-dong-lao-dong-va-du-lieu-ca-nhan.md) | Hợp đồng và dữ liệu cá nhân (GĐ 4): hợp đồng, phụ lục là chứng từ có duyệt; giấy tờ, tài khoản, lương ở bảng riêng với ba quyền đọc nhạy cảm; nhật ký chỉ ghi "đã đổi"; sổ cái không theo dõi 334 theo nhân viên |
| [0057](adr/0057-khoan-luong-co-cong-thuc.md) | Khoản lương (GĐ 4): biểu thức hẹp do hệ thống tự đọc, có phiên bản theo ngày hiệu lực; bảo hiểm và thuế không sửa được công thức; ba cách tính thuế cho mỗi khoản |
| [0058](adr/0058-bang-luong-theo-thang.md) | Bảng lương (GĐ 4): một chứng từ mỗi pháp nhân mỗi tháng, tính ở worker, hai sự kiện HR-PAY và HR-INS; 622 theo lệnh chỉ với lương sản phẩm; chốt tháng đối với phiếu báo công đoạn, giá thành và khóa kỳ |
| [0059](adr/0059-chi-luong-nop-bao-hiem-va-thue.md) | Chi lương (GĐ 4): phiếu chi thêm loại lương, tạm ứng, bảo hiểm, thuế (FIN-SAL); `finance` phụ thuộc `hr`, `hr` giữ số phải trả và danh sách từng người |
| [0060](adr/0060-bao-cao-doc-cheo-schema-bang-view.md) | Báo cáo (GĐ 5): view trong `bi` nối thẳng bảng của module khác, chỉ đọc, `security_invoker` để RLS vẫn chặn; không dùng materialized view; `mep_app` không có quyền ở `bi`; giữ kết quả 15 giây trong bộ nhớ từng core-api |
| [0061](adr/0061-lenh-chuyen-tien.md) | Lệnh chuyển tiền (GĐ 5): danh sách gom phiếu chi đã duyệt, không phải chứng từ; tài khoản nhận theo phiếu đã duyệt; người xuất tệp khác người duyệt; danh sách lương không lưu ở `finance` |
| [0062](adr/0062-cham-cong-tu-luot-quet-the.md) | Chấm công từ lượt quẹt thẻ (GĐ 5): chỉ điền bảng công nháp; quên quẹt thì bổ sung lượt; ở lại quá ca phải xác nhận; không nhận dữ liệu sinh trắc; mỗi máy một khóa, gateway không lưu lượt quẹt |
| [0063](adr/0063-module-bao-tri-thiet-bi.md) | Bảo trì thiết bị (GĐ 5): module thứ 12 `maintenance`, schema `mnt`, không module nào phụ thuộc nó; phiếu bảo trì không duyệt, không mang tiền; phụ tùng qua phiếu xuất dùng chung có sẵn |
| [0064](adr/0064-viec-theo-lich-cua-module-nghiep-vu.md) | Việc theo lịch của module nghiệp vụ (GĐ 5): module khai việc qua cổng `ScheduledTenantTask`, `platform` lo lịch, khóa, danh tính và đi qua từng doanh nghiệp |
| [0065](adr/0065-xep-lich-xuong.md) | Xếp lịch xưởng (GĐ 5): xếp theo quy tắc lệnh gấp trước, chính xác tới phút, chạy ở worker; lịch không đổi lệnh; giờ bảo trì qua cổng do `maintenance` cài; giờ kế hoạch chốt mỗi đêm |
| [0066](adr/0066-nhan-dien-cong-nhan-o-tram.md) | Nhận diện công nhân ở trạm (GĐ 5): trạm một tài khoản, công nhân dùng thẻ và PIN do `hr` giữ; trạm chỉ sinh phiếu báo công đoạn nháp |
| [0067](adr/0067-dao-chung-tu-hach-toan-theo-su-kien.md) | Đảo chứng từ hạch toán theo sự kiện (bổ sung lát 1): bút toán đảo lấy từ bút toán gốc, gỡ khớp công nợ đích danh, phiếu đảo cần đăng nhập hai lớp |
| [0068](adr/0068-hang-tra-nha-cung-cap-va-chi-phi-mua-hang.md) | Hàng trả nhà cung cấp, đảo hóa đơn mua, chi phí mua hàng (bổ sung lát 2): hai chứng từ gặp nhau ở 3388 theo giá tạm, đảo bằng ảnh bút toán gốc cộng bút toán chia lại giá trị tồn |
| [0069](adr/0069-huy-thay-the-hoa-don-ban-va-tra-tien-khach.md) | Hủy, thay thế hóa đơn bán và trả tiền cho khách (bổ sung lát 3): hủy chỉ khi bị từ chối dứt khoát; hóa đơn thay thế đảo bút toán cũ, tiền đã thu đi theo hóa đơn mới; trả khách theo từng khoản đang nợ |
| [0070](adr/0070-ghi-giam-tai-san-co-dinh-va-chi-phi-cho-phan-bo.md) | Ghi giảm tài sản cố định và chi phí chờ phân bổ (bổ sung lát 4): một chứng từ cho hai loại thẻ, tự ghi nốt khấu hao tháng ghi giảm, hóa đơn gắn sau, báo cáo bù trừ 711 với 811 |
| [0071](adr/0071-thue-tndn-va-chuyen-loi-nhuan-dau-nam.md) | Thuế thu nhập doanh nghiệp và chuyển lợi nhuận đầu năm (bổ sung lát 5): thuế tính lũy kế từ đầu năm, ghi phần chênh; nộp thuế là một loại phiếu chi; chưa chuyển 4212 sang 4211 thì chưa khóa tháng 1 |
| [0072](adr/0072-tim-theo-chu-va-tra-ten-dung-chung.md) | Tìm theo chữ và tra tên dùng chung (giao diện C1): tham số `q` không phân biệt dấu, một API tra mã và tên theo id, không cài extension |
| [0073](adr/0073-muc-luc-chung-tu-va-hang-cho-duyet.md) | Mục lục chứng từ và hàng chờ duyệt (giao diện C1): `plt.document_index` do khung chứng từ tự ghi, luật duyệt nằm một chỗ cho cả nút bấm lẫn hàng chờ |
| [0074](adr/0074-pham-vi-don-vi-khi-xem-va-ghi-chung-tu.md) | Phạm vi đơn vị khi xem và ghi chứng từ (giao diện C1): một luật gồm cả cấp dưới, ngoài phạm vi thì 404, áp dần theo từng đợt màn hình |
| [0075](adr/0075-in-chung-tu-dung-luc-in-khong-luu.md) | In chứng từ (giao diện C2): PDF dựng lúc in, không lưu; bản nháp có dòng báo trên mỗi trang; không có quyền xem giá thì không có cột giá |

Quyết định mới: chép [0000-template.md](adr/0000-template.md), đánh số tiếp.

## Quy ước database (`db/`)

[db/quy-uoc.md](db/quy-uoc.md): cột chung, mẫu bảng đầu – dòng, Row-Level Security, hàm trigger dùng chung, quyền, và danh sách luật mà `SchemaLintIT` kiểm trong build.

## API (`api/`)

Hợp đồng REST của lõi ([ADR 0014](adr/0014-quy-uoc-rest-api.md)):

- [api/ma-loi.md](api/ma-loi.md): dạng thân lỗi `ProblemDetail`, bảng mã lỗi `MEP-…` (khi nào xảy ra, giao diện nên làm gì) và quy tắc đặt mã cho module. `ErrorCodeCatalogTest` giữ bảng này khớp với hai enum `CommonErrorCode` (nhóm `API`) và `DocumentErrorCode` (nhóm `PLT`, khung chứng từ).
- [api/openapi.json](api/openapi.json): tài liệu OpenAPI do build sinh ra (springdoc); `OpenApiDocumentIT` làm hỏng build khi API đổi mà file chưa cập nhật. Giao diện sinh client TypeScript từ file này. Lệnh cập nhật ở `CLAUDE.md`, mục Lệnh.

## Vận hành (`ops/`)

[ops/trien-khai.md](ops/trien-khai.md): triển khai thật của lõi, gateway và giao diện: biến môi trường theo vai trò, cổng, danh sách bắt buộc ở production, thứ tự khởi động, tắt êm, giao diện (`config.json`, cache, CSP, realm), đọc dashboard và việc đầu tiên khi từng cảnh báo kêu ([ADR 0019](adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md), [ADR 0018](adr/0018-frontend-angular-mep-ui.md)). Ảnh Docker và compose để thử: [infra/docker/README.md](../infra/docker/README.md); quan sát: [infra/observability/README.md](../infra/observability/README.md); đo tải: [perf/k6/README.md](../perf/k6/README.md).

## Giai đoạn (`phases/`)

Mỗi giai đoạn một thư mục: phạm vi, việc chính, cổng kiểm tra, bộ số liệu mẫu, nhật ký.

[Base](phases/base/README.md) (nền tảng kỹ thuật BE + FE, làm trước GĐ 0) · [GĐ 0](phases/gd0/README.md) · [GĐ 1](phases/gd1/README.md) · [GĐ 2](phases/gd2/README.md) · [GĐ 3](phases/gd3/README.md) · [GĐ 4](phases/gd4/README.md) · [GĐ 5](phases/gd5/README.md)

Việc còn lại của mọi giai đoạn và thứ tự làm: [viec-ton.md](phases/viec-ton.md). Đợt bổ sung sau GĐ 5: [bo-sung](phases/bo-sung/README.md). Đợt giao diện: [giao-dien](phases/giao-dien/README.md).

## Khác

- [thuat-ngu.md](thuat-ngu.md): thuật ngữ Việt ↔ tên lớp/bảng, mã sự kiện hạch toán, viết tắt.
- Sơ đồ module sinh tự động khi chạy test: `mep-core/target/spring-modulith-docs/`.
