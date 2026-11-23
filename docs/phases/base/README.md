# Base · Nền tảng kỹ thuật BE + FE (trước GĐ 0)

- **Trạng thái:** Đang làm — M4
- **Đặc tả:** [Kế hoạch dựng base BE + FE trước GĐ 0](../../superpowers/specs/2026-11-22-base-be-fe-design.md) (quyết định kỹ thuật, các mốc M1–M8)
- **Module chạm tới:** platform (`plt`, nhân dùng chung), mọi module (`@NullMarked`, quy tắc ArchUnit), `mep-integration`, `mep-contracts`, `mep-web`

## Phạm vi

Mọi cơ chế kỹ thuật dùng chung, làm trước GĐ 0: rào chắn chất lượng trong build, database nền và hạ tầng test, danh tính (Keycloak) và bảo mật, quy ước Web/API, outbox, nhật ký thay đổi, khung chứng từ, vận hành và chịu tải, frontend base. GĐ 0 chỉ còn phần nghiệp vụ. Mỗi mốc là một plan triển khai riêng và kết thúc khi `verify` xanh; đánh dấu `- [x]` ở đây khi mốc đã xong và đã kiểm chứng.

## Việc chính

- [x] M1 · Nền build và chất lượng (BE) — Spotless, Error Prone + NullAway, ArchUnit, surefire/failsafe, JaCoCo, enforcer, CI hai job, Dependabot ([ADR 0009](../../adr/0009-rao-chan-chat-luong-tu-dong.md))
- [x] M2 · Database nền và hạ tầng test — role DB, migration nền `plt`, kernel thực thể, `SchemaLintIT`, `@MepIntegrationTest` ([ADR 0010](../../adr/0010-khoa-chinh-uuidv7-va-tenant-id-uuid.md), [ADR 0011](../../adr/0011-rls-bien-phien-va-role-database.md), [ADR 0012](../../adr/0012-nhan-dung-chung-trong-platform.md); quy ước ở [docs/db/quy-uoc.md](../../db/quy-uoc.md))
- [x] M3 · Danh tính và bảo mật (Keycloak) — OAuth2 resource server, `CurrentUser`/`TenantContext`, `GET /api/me` ([ADR 0013](../../adr/0013-keycloak-xac-thuc-quyen-o-loi.md))
- [ ] M4 · Quy ước Web/API — `ProblemDetail`, Jackson, phân trang, `ETag`/`If-Match`, `Idempotency-Key`, `openapi.json`
- [ ] M5 · Cơ chế nghiệp vụ dùng chung — outbox, nhật ký thay đổi, change feed, khung chứng từ, job, `Amounts`
- [ ] M6 · Vận hành và chịu tải — log JSON, tracing, metric, Dockerfile, k6
- [ ] M7 · Frontend base (`mep-web`, làm được từ sau M4) — Angular 22, `mep-ui`, auth, polling, SignalStore
- [ ] M8 · Tài liệu và đồng bộ — ADR, đặc tả + docx, `CLAUDE.md`, rules

## Cổng kiểm tra

- [ ] Cố ý vi phạm từng loại quy tắc → CI đỏ đúng chỗ
- [ ] k6: p95 < 300 ms, lỗi < 0,1% với 500 người dùng hỏi /api/updates mỗi 15 giây

## Bộ số liệu mẫu để qua cổng

Chưa có. Kịch bản k6 đặt ở `perf/k6/` (M6); kết quả đo ghi vào bảng Nhật ký. Kịch bản cố ý vi phạm quy tắc do từng mốc mô tả trong plan của mốc đó.

## Nhật ký

| Ngày | Việc đã làm | Ghi chú |
|---|---|---|
| 2026-11-22 | Duyệt kế hoạch base (design doc) | Keycloak, PrimeNG, NgRx SignalStore |
| 2026-11-22 | Xong M1: `clean verify` xanh với Docker — surefire mep-core 49 test (`ArchitectureRulesTest` 45, `ModularityTests` 4), mep-integration 1, failsafe `SchemaMigrationIT` 2, không test nào bị bỏ qua | Đã cố ý phá từng rào chắn của M1, build đỏ đúng chỗ: Spotless (thụt lề thừa), NullAway (`return null`), `NO_FLOATING_POINT`, `CONTROLLERS_ONLY_IN_API_PROFILE`, `ModularityTests` (`masterdata` → `sales`), enforcer (`spring-core` trong `mep-contracts`); hoàn tác xong build xanh lại. CI và Dependabot mới soát bằng actionlint, chưa chạy trên GitHub (repo chưa có remote). Cổng "cố ý vi phạm từng loại quy tắc" chưa đánh dấu vì các mốc sau còn thêm quy tắc (ví dụ `SchemaLintIT` ở M2) |
| 2026-11-23 | Xong M2: `clean verify` xanh với Docker — surefire mep-core 91 test (`ArchitectureRulesTest` 61, `ModularityTests` 4, `TenantContextTest` 10, `DbSessionPropertiesTest` 7, `ConcurrencyTest` 6, `MutableClockTest` 3), mep-integration 1, mep-contracts không có test; failsafe mep-core 40 test (`TenantIsolationIT` 9, `SharedTriggersIT` 7, `BaseEntityIT` 5, `DatabaseRolesIT` 4, `SqlCounterIT` 4, `TransactionSessionSettingsIT` 4, `SchemaLintIT` 4, `SchemaMigrationIT` 2, `ConcurrentUpdateIT` 1); tổng 132 test, không test nào bị bỏ qua | Cố ý phá `SchemaLintIT`: thêm tạm bảng `tst.lint_probe (id uuid primary key, tenant_id uuid not null)` có comment nhưng không bật RLS → `everyMigratedTableFollowsTheConventions` đỏ với đúng ba vi phạm `RLS_NOT_ENABLED`, `RLS_NOT_FORCED`, `TENANT_POLICY_MISSING`; xóa file thì xanh lại. Khung `--document` của `new-migration.mjs` chạy thử trong schema `tst`: migrate được và qua `SchemaLintIT`. **PostgreSQL dev tạo trước M2 phải làm mới** (`docker compose down -v` rồi `docker compose up -d`, mất dữ liệu dev) vì script role `infra/db/init` chỉ chạy khi volume trống. Cổng "cố ý vi phạm từng loại quy tắc" vẫn để trống vì các mốc sau còn thêm quy tắc |
| 2026-11-23 | Review cuối M2 và một đợt sửa: trigger chặn xóa không để lọt `status` NULL (`is distinct from`), `SchemaLintIT` xét RLS trên cả partition con, `BaseEntity.equals` không khởi tạo proxy, test chống rò khẳng định đúng connection (`pg_backend_pid`), tài liệu nói đúng hành vi ngoài transaction. `clean verify` xanh với Docker: surefire mep-core 91, mep-integration 1; failsafe mep-core 47; 0 test bị bỏ qua | Hạn cứng ở M5: luật lint khóa ngoại ghép `(tenant_id, <đầu>_id)`, chặn lùi trạng thái `APPROVED → DRAFT`, siết quyền PUBLIC trước hàm `SECURITY DEFINER` đầu tiên. M3: kiểm role không phải superuser/BYPASSRLS lúc khởi động, rule giới hạn chỗ gọi `TenantContext.runAs`. Migration `V202611221320` sửa tại chỗ trước khi gộp — database dev đã chạy bản cũ phải `docker compose down -v` |
| 2026-11-23 | Xong M3: `clean verify` xanh với Docker — surefire mep-core 173 test (`ArchitectureRulesTest` 68, `MepJwtAuthenticationConverterTest` 30, `MepJwtValidatorsTest` 16, `TenantContextTest` 10, `DbSessionPropertiesTest` 7, `CurrentUserTest` 7, `ConcurrencyTest` 6, `TenantContextFilterTest` 6, `MepSecurityPropertiesTest` 6, `CachingPermissionResolverTest` 5, `MutableClockTest` 5, `ModularityTests` 4, `StaticPermissionResolverTest` 2, `TenantSessionJpaDialectTest` 1), mep-integration 12 (`CoreApiClientWiringTest` 5, `CoreApiClientTest` 2, `CoreApiClientTimeoutTest` 2, `GatewaySecurityTest` 2, `IntegrationGatewayApplicationTests` 1), mep-contracts không có test; failsafe mep-core 101 (`SecurityWebIT` 23, `KeycloakRealmIT` 11, `TenantIsolationIT` 11, `SharedTriggersIT` 10, `AuthorizationGateIT` 7, `BaseEntityIT` 7, `DatabaseRolesIT` 5, `KeycloakIT` 5, `SchemaLintIT` 5, `DatabaseRoleGuardIT` 4, `SqlCounterIT` 4, `TransactionSessionSettingsIT` 4, `SchemaMigrationIT` 2, `MepTestStateResetIT` 2, `ConcurrentUpdateIT` 1); tổng 286 test, không test nào bị bỏ qua | Cố ý phá, đỏ đúng chỗ rồi hoàn tác (build xanh lại, 286 test): (a) bỏ `addFilterAfter(TenantContextFilter …)` ở `SecurityConfiguration` → `AuthorizationGateIT.tenantASeesOnlyItsOwnDocuments` (danh sách rỗng), `SecurityWebIT.filterPutsTokenTenantIntoTenantContext` (`tenantId` null), kèm `validSignedTokenIsAcceptedAndTenantComesFromItsClaims` và `AuthorizationGateIT.clientSuppliedTenantIsIgnored` đỏ; (b) bỏ kiểm audience khỏi `MepJwtValidators.of` → 5 test của `MepJwtValidatorsTest` (`rejectsTokenWithoutAudience`, `rejectsAudienceWithoutCoreService`…) và `KeycloakIT.tokenWithoutCoreAudienceIsRejected` đỏ (token vẫn bị từ chối vì thiếu `tenant_id`, nhưng lý do không còn là audience, đúng điều test ghim). Kiểm đường compose thật bằng project riêng `mep-m3check` (PostgreSQL 55442, Keycloak 8290, core-api 8189 với `--spring.profiles.active=api,dev`): token `sales.a` qua `mep-dev-cli` → `GET /api/me` trả `kind` USER, tenant A `0193a000-0000-7000-8000-00000000000a`; `/actuator/health` UP; `down -v` chỉ xóa project đó. **PostgreSQL dev tạo trước M3 chưa có database `keycloak`**: làm mới bằng `docker compose down -v` rồi `docker compose up -d` (mất dữ liệu dev), hoặc giữ dữ liệu bằng cách chạy lại `infra/db/init/02-keycloak.sql` (cách làm ở `CLAUDE.md`, mục Lệnh). Mở: gateway gọi lõi thay mặt một tenant, bộ hành động của mã quyền (`.claude/CLAUDE.md`) |
