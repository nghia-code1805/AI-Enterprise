# GĐ 0 · Nền tảng và dữ liệu chủ

- **Trạng thái:** Chưa bắt đầu — khung code (11 module rỗng, 11 schema, ModularityTests) đã dựng ngày 2026-11-22.
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 3](../../spec/03-du-lieu-chu.md), [mục 9](../../spec/09-kien-truc.md), [mục 10](../../spec/10-phan-quyen.md), [mục 11](../../spec/11-so-du-dau-ky.md)
- **Module chạm tới:** platform (`plt`), masterdata (`md`), accounting (`acc`, chỉ hệ thống tài khoản)

## Phạm vi (theo lộ trình)

Hạ tầng: load balancer, 2 bản core-api, core-worker, PostgreSQL chính + bản sao chỉ đọc, integration-gateway. Tenant, phân quyền và phê duyệt, đánh số chứng từ, tham số pháp lý; danh mục và hệ thống tài khoản TT99.

## Việc chính

Cơ chế kỹ thuật dùng chung đã làm ở [base](../base/README.md) (M1–M7); các dòng dưới ghi rõ phần nào là cơ chế ở base, phần nào GĐ 0 còn phải làm.

- [x] Sổ tenant `plt.tenant`: tạo doanh nghiệp thuê mới, trạng thái hoạt động (kiểm ở mỗi request), job chạy theo từng tenant đọc danh sách ở đây. Cơ chế ở base (M2): RLS, role database, biến phiên và test cách ly tenant trong CI ([ADR 0004](../../adr/0004-multi-tenant-rls.md), [ADR 0011](../../adr/0011-rls-bien-phien-va-role-database.md)) Làm xong theo [ADR 0021](../../adr/0021-so-tenant-plt-tenant.md): đăng ký/tạm ngưng qua client dịch vụ vận hành (`/api/operator/tenants`, quyền `operator.*` ngoài danh mục), mỗi request người dùng kiểm tenant còn hoạt động (403 `MEP-PLT-TENANT-INACTIVE`, cache 30 giây), job `tenant-provisioning` khởi tạo vai trò mẫu và quản trị viên đầu tiên, `TenantDirectory` cho job theo từng tenant, `tenantName` trong `/api/me`.
- [x] Xác thực: lõi là OAuth2 resource server nhận JWT của Keycloak, `@PreAuthorize` ở tầng service — xong ở base (M3, [ADR 0013](../../adr/0013-keycloak-xac-thuc-quyen-o-loi.md))
- [x] Người dùng, vai trò, quyền, giao vai trò theo đơn vị (`plt.app_user, role, permission, role_permission, user_role`); quyền nhạy cảm tách riêng. Thay nguồn quyền cấu hình của dev (`mep.security.static-grants`) bằng bảng; cache quyền 60 giây đã có ở base (M3). Có entity gắn `@AuditTrail`, API `/api/roles`, `/api/permissions`, `/api/users`, cảnh báo cặp tách nhiệm kèm ngoại lệ do Giám đốc xác nhận và mười một vai trò mẫu (`DefaultRoleProvisioner` do job `tenant-provisioning` gọi khi tạo tenant, [ADR 0021](../../adr/0021-so-tenant-plt-tenant.md); chưa có giao diện). Mô hình, bộ hành động của mã quyền và phạm vi đơn vị đã chốt ở [ADR 0020](../../adr/0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md)
- [ ] Quản trị doanh nghiệp tạo người dùng của tenant mình ([mục 10.2](../../spec/10-phan-quyen.md), [ADR 0024](../../adr/0024-tai-khoan-nguoi-dung-hang-doi-yeu-cau.md)): hàng đợi `plt.account_request` do `mep-ops` xử lý (credential Keycloak chỉ ở `mep-ops`), import CSV khi onboard tenant, job `account-provisioning` tạo hồ sơ; việc **đã làm**: không (chỉ ADR). Kèm: gom việc xác định tenant về `TenantResolver` (một chỗ duy nhất đọc claim)
- [x] Luồng phê duyệt cấu hình được và tách nhiệm người duyệt ([ADR 0022](../../adr/0022-tach-nhiem-nguoi-duyet-da-sua-hoac-trinh.md)): `plt.approval_flow`, `approval_flow_level`, `document_event` (thay `approval_step` của đặc tả) (SUBMIT/RETURN/APPROVE/EDIT), cài `ApprovalFlowResolver` thật thay luồng một cấp mặc định, mức `SeparationLevel` khai trên từng loại chứng từ, ngoại lệ Giám đốc (`plt.tenant_setting`, `plt.separation_exception`, báo cáo hậu kiểm). Cảnh báo cặp tách nhiệm lúc giao vai trò đã xong ở dòng người dùng, vai trò, quyền; chặn cứng "tự lập tự duyệt" đã có ở base (M5, [ADR 0017](../../adr/0017-co-che-nghiep-vu-dung-chung.md))
- [ ] Đánh số chứng từ khi duyệt, theo tenant + loại + năm (`plt.doc_sequence`, khóa dòng): bộ cấp số thật thay `UnconfiguredDocumentNumberAllocator` (hiện từ chối duyệt), gỡ `SampleVoucherNumberAllocator`/`PerfNumberAllocator` của test, chốt định dạng số. Cơ chế ở base (M5): khung chứng từ gọi `DocumentNumberAllocator` lúc duyệt
- [x] Nhật ký thay đổi không xóa được (`plt.audit_log`, chỉ thêm; `@AuditTrail` ghi cùng transaction) — xong ở base (M5, [ADR 0017](../../adr/0017-co-che-nghiep-vu-dung-chung.md)); thực thể dữ liệu chủ, chứng từ và quyền của GĐ 0 gắn `@AuditTrail` khi làm
- [ ] Tham số pháp lý có ngày hiệu lực + nạp số liệu 2026 ([ADR 0006](../../adr/0006-tham-so-phap-ly-co-ngay-hieu-luc.md), [mục 8](../../spec/08-nhan-su-luong.md))
- [x] Bảng `plt.outbox_event` và khung worker lấy sự kiện `FOR UPDATE SKIP LOCKED` — xong ở base (M5, [ADR 0002](../../adr/0002-outbox-trong-postgresql.md), [ADR 0017](../../adr/0017-co-che-nghiep-vu-dung-chung.md))
- [ ] Dữ liệu chủ: tổ chức, khách hàng, nhà cung cấp, liên kết bù trừ, mặt hàng (nhóm hạch toán), đơn vị tính, kho, vị trí
- [ ] Hệ thống tài khoản TT99 (71 TK cấp 1) + tài khoản chi tiết của tenant (`acc.account`)
- [ ] Nhập danh mục qua `plt.import_batch` (mẫu Excel, vùng tạm, file lỗi theo dòng)
- [ ] Đăng nhập hai lớp theo quyền ([mục 10.5](../../spec/10-phan-quyen.md), [ADR 0023](../../adr/0023-bat-buoc-mfa-theo-quyen.md)): cột `plt.permission.requires_mfa`, lõi kiểm `acr` và `auth_time` của token, lỗi step-up 401 theo RFC 9470, realm Keycloak có mức xác thực, giao diện xử lý 401 step-up; làm xong **trước chức năng duyệt chi đầu tiên (GĐ 1)**
- [ ] Hạ tầng staging + rolling deploy. Cơ chế ở base (M6): ảnh Docker, probe liveness/readiness, tắt êm ([ADR 0019](../../adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md), [hướng dẫn triển khai](../../ops/trien-khai.md))

## Việc chuyển từ M7 (frontend)

Việc review cuối M7 đã hoãn có chủ ý, theo lúc cần làm (đánh dấu khi xong, không phải checklist của cổng):

- Khi có **endpoint danh sách hay chứng từ đầu tiên**: test kiểu cho bản chép `PageResult`/`DocumentStatus` (khẳng định kiểu sinh ra gán được cho bản chép, hoặc bỏ bản chép); hàm phân trang số học; `putWithETag`/`patchWithETag`/`postWithETag` ở `ApiClient`; thân `204` (null); trang rỗng sau khi xóa hết bản ghi của trang cuối; chuyển trạng thái chứng từ có cần `If-Match` không; `required` trên thân request của kiểu sinh; `StringSchema` (kiểu `decimal`) cho DTO tiền.
- Khi có **trường `LocalDate` đầu tiên**: `viDate` mới xử lý `Instant`/`OffsetDateTime`, thêm ca ngày không giờ.
- Khi có **xuất file đầu tiên**: thân lỗi dạng blob (đọc `problem+json` từ `Blob` để ra đúng `ApiError`).
- **Gói a11y và tra cứu**: `mep-money` đang `display: block`; id `aria` của `mep-field-error`; `aria-label` của ô tra cứu; kịch bản e2e tra cứu ("gõ ab, bấm mục đầu trong 300 ms…"); watchdog và nút "Quay lại" ở màn `logoutFailed`; liên kết "bỏ qua tới nội dung" (skip link); đích của `retryLogin('/')`.
- Khi lõi trả **tên tenant** ở `/api/me`: shell hiện tên thay cho mã.
- **Quyết định giấy phép PrimeNG/PrimeUI** trước khi phát hành thật (hiện e2e chạy với khóa tùy chọn qua môi trường, `MEP_E2E_PRIME_LICENSE_KEY`).
- **CI GitHub đã chạy lần đầu (2026-12-07):** cả năm job qua, `integration` đỏ chập chờn một lần ở `OutboxStoreIT` rồi xanh khi re-run; theo dõi điểm chưa chốt "`OutboxStoreIT` đỏ chập chờn trên CI" ở `.claude/CLAUDE.md`. Còn theo dõi thời gian và RAM của `web-e2e` trên ubuntu (khoảng 3 phút lần đầu).

## Việc chuyển từ M8 (tài liệu)

- **Hình chưa có Keycloak:** hai hình vẽ trước khi chọn Keycloak, kèm đoạn "Nội dung hình" (bản chữ) đi cùng:
  - `docs/spec/images/deployment.png` (mục 9.2) và hình tương ứng trong docx gốc; bảng thành phần 9.2 đã có hàng Keycloak, đoạn "Công nghệ" đã nói hai ảnh Docker và cổng quản lý.
  - `docs/spec/images/roadmap.png` (mục 13) và hình trong docx; bảng "Nội dung hình" của mục 13 liệt kê hạ tầng GĐ 0 (load balancer, 2 bản core-api, core-worker, PostgreSQL chính + bản sao, integration-gateway) chưa có Keycloak.

  Sửa thì vẽ lại hình và sửa cùng lúc ảnh PNG, hình trong docx và bản chữ; không sửa riêng Markdown (chữ sẽ lệch hình).
- **Việc review đã hoãn tới M8 nhưng M8 không làm** (M8 chỉ sửa tài liệu, comment và Javadoc; không đổi hành vi code, build hay hook, không thêm test cần Docker). Làm khi chạm phần liên quan, sớm nhất là GĐ 0:
  - Hạ tầng test của M6: `ObservabilityAssetsIT` kiểm cả nhãn trong `by(...)`/`on(...)`/`legendFormat` và biến template (hiện kiểm tên metric và giá trị nhãn trong bộ chọn); test một `local.*` và header `Host` của gateway; `SessionDefaultsIT` còn yếu; database `mep_perf_it` còn sót sau test; loại trừ `aopalliance`; guard database tường minh cho `PerfApplication.main` (hiện dựa vào Flyway từ chối lịch sử migration lạ).
  - `infra/docker/smoke.sh` và Docker: kiểm `traceparent`, ngân sách chờ, `pg_isready -h 127.0.0.1`, build trùng, đọc `JAVA_TOOL_OPTIONS`, vai trò container chỉ suy từ `SPRING_PROFILES_ACTIVE`, restart policy, `client_ip` trên Docker Desktop.
  - Quan sát: `traceId` của `WorkerScope` so với span, `service.name`, `actor` của outbox, test MDC của gateway.
  - `SchemaLintIT`: fixture cho khóa ngoại nhiều cột, index partial, policy có `polcmd` khác `*` hoặc `RESTRICTIVE`; luật cho view/materialized view thiếu `security_invoker`.
  - Hook `check-conventions`: bắt `@CookieValue`/`@MatrixVariable` (tenant từ request), `search_path = pg_temp, public` và `truncate` trong khối `do $$`.
  - Build: phiên bản Spotless/palantir đang ghi literal trong pom; enforcer cấm `org.springframework*:*` ở `mep-contracts`; khai failsafe ở pom cha khi có `*IT` ngoài `mep-core`.
  - Quy tắc code: chặn `DecimalFormat` mặc định (`HALF_EVEN`) ngoài `Amounts`.
  - Comment và Javadoc nhỏ chưa sửa: dòng bị Spotless gãy (`OpenApiConfiguration`, `ApiProblems`, `ApiProblemsTest`), dòng trống trước marker ở `ArchFixtures`, Javadoc `mappedBy` + `@OptimisticLock` của nhật ký thay đổi, câu chữ `DOCUMENT_GUARD_DETAIL`, nhánh savepoint chưa có đường gọi trong `RecordedChanges`. Comment trong migration đã lên `main` (comment bị Spotless cắt, comment nội dòng `outbox_event.last_error`) không sửa; `comment on column` đã đúng.
  - Quy tắc còn lặp ở nhiều nơi (`CLAUDE.md`, `.claude/rules`, skill, agent): M8 chỉ gộp chỗ chồng nhau rõ (bullet `TenantContext` của `rules/java-backend.md`); rút gọn hẳn cần một đợt riêng.
  - CI (từ M1): `spotless:check` báo muộn (chạy cuối `verify`); job integration lặp các bước kiểm tĩnh; tải `surefire-reports` lên khi đỏ; `cancel-in-progress` hủy cả lượt chạy trên `main`. Cổng "cố ý vi phạm → CI đỏ" của base tick có điều kiện: CI đã chạy (2026-12-07) nhưng chưa ai phá riêng từng rào chắn trên CI thật.
  - Lỗi API (từ M4): dùng `DisconnectedClientHelper` cho client ngắt kết nối; observation và metric cho lỗi do advice xử lý; `isBusy` chưa nhận `SQLTransientConnectionException` trần; lớp SQLState `08` gồm cả `08P01` (lỗi giao thức, không phải mất kết nối); `log.error` ở nhánh đã commit của `ApiProblems.write`; log ồn trong test (HHH000247, WARN); IT cho 406/415/413, `POST /v3/api-docs` → 401, ghim `springdoc.api-docs.version`.
  - Kiến trúc và test (từ M5): `@Profile` ghép từ stereotype chưa được luật nhận ra; `InstantSource.system()` lọt `NO_SYSTEM_CLOCK`; `TraceIds` nên chuyển về `kernel`; test `trace_id` dài quá 32 ký tự; test job `FAILED` khi caller rollback-only; test ShedLock khi dòng khóa bị xóa.
  - Test (từ M3–M6): cảnh báo Mockito tự gắn agent (self-attach) khi chạy test; hành vi của `@MepIntegrationTest` khi máy không có Docker; `MepTestStateResetIT` lặp literal thời điểm và phụ thuộc `@Order`; `TenantSessionJpaDialectTest` gắn vào nội bộ Spring/Hibernate.
  - Khi thêm annotation processor đầu tiên (MapStruct, Hibernate): thêm `-XepOpt:NullAway:TreatGeneratedAsUnannotated=true` cùng lúc.

## Cổng kiểm tra

- [ ] Tạo doanh nghiệp thuê mới, nạp đủ danh mục mẫu
- [ ] Triển khai lại không làm gián đoạn người dùng

## Bộ số liệu mẫu để qua cổng

Chưa có. Đặt file (danh mục mẫu, kịch bản kiểm tra) vào `docs/phases/gd0/data/` và liệt kê ở đây.

## Nhật ký

| Ngày | Việc đã làm | Ghi chú |
|---|---|---|
| 2026-11-22 | Dựng khung code và tài liệu | Spring Boot 4.1.3, Spring Modulith 2.1.3 |
| 2026-12-07 | Đối chiếu checklist với base (M8) | Ba dòng cơ chế đã xong ở base được đánh dấu (xác thực M3; nhật ký thay đổi, outbox M5); các dòng khác ghi phần cơ chế ở base và phần GĐ 0 còn làm; thêm dòng "quản trị doanh nghiệp tạo người dùng" và hai điểm chưa chốt (MFA theo vai trò, tạo người dùng); việc review hoãn tới M8 mà M8 không làm ghi ở mục "Việc chuyển từ M8" |
| 2026-12-08 | Việc 2 (người dùng, vai trò, quyền), phần lược đồ và nạp quyền | [ADR 0020](../../adr/0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md); migration `V202612081000` (`plt.permission` global, `app_user`, `role`, `role_permission`, `user_role`); `DatabasePermissionResolver` nạp quyền từ bảng, hợp với `static-grants` của dev/test; `PermissionCatalogIT`, `DatabasePermissionResolverIT`. **Chưa tick** dòng checklist: còn thực thể JPA gắn `@AuditTrail`, service và API quản lý vai trò/giao vai trò, cảnh báo cặp xung đột, vai trò mẫu cho tenant mới (cần `plt.tenant`) |
| 2026-12-08 | Việc 2 xong: thực thể, service, API, tách nhiệm, vai trò mẫu | `AccessService`, `AccessController` (`/api/roles`, `/api/permissions`, `/api/users`, `/api/user-roles`), `DutyPairs` + `plt.duty_exception` (migration `V202612081100`, quyền `platform.role:cancel`, `platform.user-role:approve`), `DefaultRoleTemplates`/`DefaultRoleProvisioner`, bộ sinh id giữ id đặt sẵn cho `AppUser`; tám mã lỗi `MEP-PLT-*` (`AccessErrorCode`); `AccessServiceIT`, `AccessApiIT`, `DutyPairsTest`, `DefaultRoleTemplatesTest`; `openapi.json` và kiểu giao diện sinh lại. Còn lại ngoài dòng này: gọi `provision()` khi tạo tenant (cùng `plt.tenant`), kiểm `org_unit_id` có thật (cùng dữ liệu chủ), giao diện quản lý vai trò. Chi tiết quyết định ở mục "Cập nhật 2026-12-08" của ADR 0020 |
| 2026-12-08 | Việc 1 xong: sổ tenant `plt.tenant` | [ADR 0021](../../adr/0021-so-tenant-plt-tenant.md); migration `V202612081200` (`plt.tenant`, `plt.tenant_event` chỉ thêm, bốn hàm `SECURITY DEFINER` `register_tenant`/`set_tenant_status`/`list_active_tenants`/`list_tenants_to_provision`); `vn.mep.platform.internal.tenant` (`TenantOperatorService`, `TenantOperatorController`, `TenantStatusChecker`, `TenantDirectory`, `TenantProvisioner` + job `tenant-provisioning`, `TenantInfo`, `DevTenantSeeder`); `TenantContextFilter` từ chối tenant chưa đăng ký hay tạm ngưng; `tenantName` ở `/api/me` và header `mep-web`; test migration đăng ký tenant A/B; test `TenantOperatorServiceIT`, `TenantApiIT`, `TenantProvisioningJobIT`, `PermissionCatalogIT` (quyền `operator.*` ngoài danh mục) | Chưa có Keycloak client `mep-ops` trong realm: đội vận hành tạo và khai ở `mep.security.service-clients` (`docs/ops/trien-khai.md`) |
| 2026-12-09 | Luồng duyệt cấu hình được và tách nhiệm người duyệt xong | [ADR 0022](../../adr/0022-tach-nhiem-nguoi-duyet-da-sua-hoac-trinh.md) (kèm mục "Cập nhật 2026-12-09"); migration `V202612091000` (`plt.document_event` chỉ thêm, `approval_flow`, `approval_flow_level`, `tenant_setting`, `separation_exception` chỉ thêm; quyền `platform.approval-flow:*`, `tenant-setting:*`, `separation-exception:*`); `ConfiguredApprovalFlowResolver`, `SeparationRules`, listener Hibernate ghi `EDIT`, `DocumentLine`, ngoại lệ Giám đốc, API `/api/approval-flows`, `/api/tenant-settings`, `/api/separation-exceptions`; quy tắc ArchUnit `DOCUMENT_LINES_DECLARE_DOCUMENT_LINE`. Review tìm ra hai lỗi: duyệt đồng thời không khóa dòng và ngoại lệ bỏ được xung đột "duyệt hai cấp", đã sửa kèm test. Còn mở: đặc tả mục 5/10.4 và docx còn nói `approval_step` và "ý kiến người duyệt" (chưa sửa), chưa ghim luồng lúc trình | `verify` đầy đủ xanh trước khi sửa theo review; các test liên quan chạy lại xanh sau đó |
