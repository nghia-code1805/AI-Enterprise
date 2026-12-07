# Kế hoạch: Dựng base backend + frontend trước GĐ 0

## Context

Hiện repo mới có khung: 11 module rỗng (`XxxApi` trống), 11 schema chỉ có `COMMENT`, `ModularityTests` + `SchemaMigrationTests`; `mep-web` chưa khởi tạo. Chưa có cơ chế chạy thật nào (tenant, bảo mật, lỗi API, outbox…).

Người dùng muốn trước GĐ 0 có một **base BE + FE chuyên sâu, giải được bài toán phức tạp, ổn định cao: dễ bảo trì, chịu tải tốt, ít lỗi vặt**. Đã chốt với người dùng:

- **Phạm vi:** base = mọi *cơ chế* kỹ thuật (kể cả tenant/RLS, bảo mật JWT, outbox, nhật ký thay đổi, khung chứng từ, `/api/updates`, chống gửi trùng, job). GĐ 0 chỉ còn phần *nghiệp vụ*: đăng ký tenant, người dùng/vai trò/quyền, cấu hình đăng nhập 2 lớp, luồng phê duyệt, đánh số chứng từ, tham số pháp lý, dữ liệu chủ, TK TT99, nhập Excel, staging.
- **Đăng nhập:** Keycloak ngay từ đầu (lệch mục 9.2 → ADR + sửa đặc tả và docx).
- **FE:** Angular 22 + PrimeNG (bọc trong lớp `mep-ui`) + Signals/NgRx SignalStore.

Nguyên tắc xuyên suốt: **mỗi mục tiêu chất lượng có một rào chắn tự động trong CI**, không dựa vào trí nhớ người viết code (hook `.claude` hiện chỉ cảnh báo lúc sửa file; base đưa các quy tắc đó vào build).

Ngoài phạm vi: bản đồ ~225 bảng và chi tiết cột GĐ 0 (việc thiết kế database đang bàn dở) — base chỉ làm phần **quy ước chung** của thiết kế đó; bản đồ làm tiếp sau base.

## Quyết định kỹ thuật (mỗi dòng → một ADR, viết ở đầu mốc tương ứng)

| # | Quyết định | Lý do |
|---|---|---|
| 0009 | Rào chắn chất lượng: JSpecify `@NullMarked` + NullAway (Error Prone), Spotless, ArchUnit, kiểm tra schema bằng catalog PostgreSQL, JaCoCo; Dependabot | Bắt NPE, sai quy ước, sai schema lúc build |
| 0010 | Khóa chính `uuid` v7 sinh ở ứng dụng (Hibernate 7 `@UuidGenerator(style = VERSION_7)`); `tenant_id uuid` | Không lộ số lượng, chuyển tenant sang DB riêng không đổi id, index tuần tự hơn UUIDv4 |
| 0011 | RLS: biến phiên `app.tenant_id` đặt bằng `set_config(…, true)` ngay khi transaction bắt đầu (tùy biến `JpaTransactionManager.doBegin`); policy `tenant_id = current_setting('app.tenant_id', true)::uuid` → thiếu biến thì 0 dòng (đóng mặc định). 3 role DB: `mep_owner` (Flyway, chủ bảng), `mep_app` (chạy ứng dụng, NOBYPASSRLS), `mep_readonly` (báo cáo). Vẫn `FORCE ROW LEVEL SECURITY`. Worker lấy sự kiện đa tenant qua hàm `SECURITY DEFINER plt.claim_outbox_events(batch)`, xử lý từng sự kiện trong transaction riêng có đặt tenant | Không role ứng dụng nào được bỏ qua RLS, kể cả worker |
| 0012 | Nhân dùng chung (kernel) đặt trong `platform`, mở ra bằng `@NamedInterface` (lớp thực thể nền, khung chứng từ, tiền, lỗi, phân trang, ngữ cảnh người dùng); dịch vụ (outbox, nhật ký, change feed) qua `PlatformApi` | Đúng chiều phụ thuộc nghiệp vụ → platform; không thêm module Maven |
| 0013 | Keycloak 26.x, một realm `mep`; thuộc tính user `tenant_id` → claim `tenant_id`; client `mep-web` (public, PKCE, refresh token xoay vòng), `mep-integration` (client credentials). **Keycloak chỉ xác thực**; quyền nghiệp vụ + phạm vi đơn vị vẫn ở `plt` (mục 10.1), lõi nạp theo `sub` + tenant, cache ngắn | Phạm vi dữ liệu theo từng lần giao vai trò không biểu diễn được bằng role Keycloak |
| 0014 | Quy ước REST: lỗi RFC 9457 `ProblemDetail` + `code` ổn định (`MEP-…`), `detail` tiếng Việt, `errors[]` theo field, `traceId`; `BigDecimal` truyền dạng **chuỗi**; Jackson từ chối field lạ; phân trang offset (tối đa 200) + keyset cho bảng lớn; `version` ↔ `ETag`/`If-Match` → 409; `Idempotency-Key` bắt buộc cho POST tạo/chuyển trạng thái (`plt.idempotency_record`, cùng khóa khác nội dung → 422); không đặt phiên bản trong URL (giữ `/api/updates` như đặc tả), dự phòng versioning theo header của Spring Framework 7 | JS mất chính xác số > 2^53 và số thập phân; chặn bấm đúp/gửi lại; chặn ghi đè khi hai người sửa |
| 0015 | Làm tròn: `RoundingMode.HALF_UP`, gom ở `vn.mep.platform.kernel` (lớp `Amounts`); đã chấp nhận | Đóng điểm chưa chốt; mọi phép chia đi qua một chỗ |
| 0016 | Role `mep_cross_tenant` (`NOLOGIN BYPASSRLS`) làm chủ các hàm `SECURITY DEFINER` đa tenant (`plt.claim_outbox_events`, các hàm dọn dữ liệu quá hạn): hàm do `mep_owner` làm chủ vẫn thấy 0 dòng vì `FORCE ROW LEVEL SECURITY` áp cả chủ bảng | Quyền bỏ qua RLS chỉ tồn tại trong thân một hàm hẹp, không gắn với cả tiến trình worker |
| 0017 | Cơ chế nghiệp vụ dùng chung của `platform` (M5): job của worker, `SystemActor`, outbox, change feed, nhật ký thay đổi, khung chứng từ | Gom các quyết định nhỏ của M5 vào một ADR |
| 0018 | Frontend: Angular 22 (standalone, zoneless, strict), PrimeNG 22 chỉ dùng qua `mep-ui`, NgRx SignalStore, Vitest + Playwright, client TypeScript sinh từ OpenAPI | Đổi/nâng PrimeNG chỉ sửa một lớp; hợp đồng BE–FE kiểm tra bằng máy |
| 0019 | Vận hành, quan sát và cổng quản lý (M6): cổng quản lý riêng không token, tracing chỉ lan truyền và gắn log, ứng dụng đo tải dựng từ classpath test, `forward-headers-strategy=native` + `MEP_TRUSTED_PROXIES`, timeout phiên ở Hikari `connection-init-sql`, log JSON, kết quả đo k6 và quyết định luồng ảo | Gom các quyết định vận hành của M6 vào một ADR (0018 để dành cho frontend) |

Chọn thêm (ghi trong ADR liên quan): JPA cho ghi, `JdbcClient` cho truy vấn đọc phức tạp/khóa `SKIP LOCKED` (không jOOQ); MapStruct với `unmappedTargetPolicy = ERROR`; ShedLock cho job worker; `@Retryable`/`@ConcurrencyLimit` của Spring Framework 7 cho gọi ra ngoài; k6 (chạy bằng Docker) cho kiểm tra tải; Keycloak dev cổng **8280**, DB `keycloak` trên cùng PostgreSQL dev.

## Các mốc (mỗi mốc = một plan triển khai riêng, kết thúc với `verify` xanh)

### M1 · Nền build và chất lượng (BE)
- pom cha: Spotless (palantir-java-format), Error Prone + NullAway (JSpecify), tách surefire (unit) / failsafe (`*IT`, Testcontainers), JaCoCo; nâng Spring Boot lên bản vá 4.1.x mới nhất (giữ nhánh 4.1 theo CLAUDE.md).
- `package-info` các module thêm `@NullMarked`.
- `mep-core/src/test/java/vn/mep/ArchitectureRulesTest.java` (ArchUnit) — đưa quy tắc của `.claude/hooks/check-conventions.mjs` vào build: cấm `double/float` trong code main; cấm `LocalDate/LocalDateTime/Instant.now()` không qua `Clock`; cấm `new BigDecimal(double)`; `@RestController` phải `@Profile("api")`, `@Scheduled` phải `@Profile("worker")`; controller không gọi repository; cấm field injection.
- `.github/dependabot.yml` (maven, npm, github-actions, docker); CI tách job unit / IT.
- **Cổng:** cố ý vi phạm từng quy tắc → build đỏ; hoàn tác → xanh.

### M2 · Database nền và hạ tầng test
- Role DB: script khởi tạo dùng chung cho `docker-compose.yml` (`/docker-entrypoint-initdb.d`) và Testcontainers (`withInitScript`); Flyway chạy bằng `mep_owner` (`spring.flyway.user`), ứng dụng bằng `mep_app`.
- Migration nền `plt`: quyền + `ALTER DEFAULT PRIVILEGES` cho 11 schema, hàm trigger dùng chung (`plt.forbid_delete_unless_draft`, `plt.forbid_change_when_posted`, `plt.append_only`).
- Kernel: `BaseEntity` (id v7, audit cột, `@Version`), `TenantEntity`; JPA auditing lấy người dùng từ security context; bean `Clock`; transaction manager đặt `app.tenant_id`, `lock_timeout` (api 5s), `statement_timeout` (api 30s, worker dài hơn).
- `docs/db/quy-uoc.md`: quy ước bảng (tên, cột chung, mẫu đầu–dòng chứng từ, tham chiếu chéo schema không FK, `timestamptz`, trạng thái là `text` + `check` thay vì enum PG, `comment` tiếng Việt). Cập nhật `.claude/skills/mep-migration/scripts/new-migration.mjs` theo quyết định đã chốt, bỏ dòng "KHUNG MẪU".
- `SchemaLintIT` (catalog): mọi bảng có PK `id uuid`; có `tenant_id` thì RLS bật + `FORCE` + có policy; không `tenant_id` thì comment bắt đầu `global:`; không cột `real/double/money`; không FK chéo schema; không `timestamp` thiếu múi giờ; mọi cột FK có index.
- Hạ tầng test: `@MepIntegrationTest` (một container PostgreSQL dùng chung cho cả lượt chạy, kết nối bằng `mep_app` để RLS có hiệu lực thật), `TenantFixtures`, `MutableClock`, đếm câu SQL bằng datasource-proxy (`assertSelectCount` chặn N+1), helper chạy đồng thời (barrier). Bảng/thực thể mẫu chỉ ở test (`src/test/resources/db/testmigration`, gói `vn.mep.testsupport.sample`).
- **Cổng:** test cách ly tenant trên bảng mẫu (đọc, ghi, truy vấn viết tay) chạy bằng `mep_app`; migration mẫu sai quy ước làm `SchemaLintIT` đỏ.

### M3 · Danh tính và bảo mật (Keycloak)
- `docker-compose.yml`: thêm Keycloak (cổng 8280), realm dạng code `infra/keycloak/realm-mep.json` (2 tenant mẫu, vài người dùng theo vai trò mục 10.2, mapper `tenant_id`, client `mep-web`, `mep-integration`).
- Lõi: OAuth2 resource server; `CurrentUser`/`TenantContext` lấy từ claim (không bao giờ từ path/body); interface nội bộ `PermissionResolver` của `platform` (`vn.mep.platform.internal.security`, không phải SPI cho module khác cài; base: bản đọc cấu hình cho dev/test; GĐ 0 thay bằng bảng `plt`), cache Caffeine TTL ngắn; `@EnableMethodSecurity`; `GET /api/me` (người dùng, tenant, quyền, phạm vi); actuator tách quyền; CORS cho origin FE; header bảo mật.
- Gateway: lấy token client credentials để gọi lõi.
- Test: `@WithMepUser(tenant, permissions)` (spring-security-test); một `KeycloakIT` dùng Keycloak thật (Testcontainers) lấy token → gọi `/api/me`.
- **Cổng:** thiếu quyền → 403 ở tầng service; token tenant A không thấy dữ liệu tenant B; client gửi `tenantId` bị bỏ qua.

### M4 · Quy ước Web/API
- Kernel web: `BusinessException` + bảng mã lỗi, `@RestControllerAdvice` → `ProblemDetail` (validation, optimistic lock → 409, `AccessDenied` → 403, lỗi không lường → 500 kèm `traceId`, không lộ stack).
- Jackson 3: `BigDecimal` dạng chuỗi, `USE_BIG_DECIMAL_FOR_FLOATS`, `FAIL_ON_UNKNOWN_PROPERTIES`, ngày ISO.
- `PageResult`, tham số sort theo danh sách cho phép, keyset cursor; `ETag`/`If-Match`; filter `Idempotency-Key` + bảng `plt.idempotency_record` + job dọn.
- springdoc 3.x xuất `openapi.json` vào build (dùng cho FE sinh client và kiểm tra lệch hợp đồng).
- **Cổng:** test MockMvc cho từng loại lỗi; cùng `Idempotency-Key` gửi 2 lần → một lần ghi, lần sau trả lại kết quả cũ.

### M5 · Cơ chế nghiệp vụ dùng chung
- **Outbox** (ADR 0002): `plt.outbox_event` (index theo trạng thái, `available_at`), `PlatformApi.publish(...)` bắt buộc trong transaction đang mở; worker quét 2–5 giây qua `claim_outbox_events`, registry handler theo loại sự kiện, thử lại có giãn cách, trạng thái lỗi, bảng ghi nhận đã xử lý (xử lý lại không trùng), metric (chờ, lỗi, độ trễ), job dọn.
- **Nhật ký thay đổi:** Hibernate event listener ghi `plt.audit_log` (ai, lúc nào, từ đâu, field cũ/mới dạng `jsonb`, `traceId`) trong cùng transaction; bảng chỉ thêm (revoke + trigger).
- **Change feed:** `plt.change_feed` + `PlatformApi.notifyChange(topic, id)` + `GET /api/updates?since=` (trả rỗng khi không có gì mới), job dọn.
- **Khung chứng từ:** `DocumentStatus`, `DocumentEntity` (cột của `--document`), bộ kiểm tra chuyển trạng thái, chặn người lập tự duyệt, hai điểm mở rộng nội bộ của `platform` `DocumentNumberAllocator`/`ApprovalFlowResolver`, đúng một bean mỗi loại, module nghiệp vụ không cài (base: bản giả cho test; GĐ 0 làm thật), `content_hash` SHA-256 trên JSON chuẩn hóa, tính `retention_until`.
- **Job:** ShedLock (`plt.shedlock`, global) + `plt.job_run`; mọi job `@Profile("worker")`.
- **Tiền:** `Amounts` (scale VND 0, đơn giá/số lượng 4, làm tròn theo ADR 0015).
- **Cổng (chứng từ mẫu chỉ ở test, đi hết luồng):** tạo → gửi duyệt → duyệt (cấp số giả) → đúng một dòng outbox → worker xử lý → change feed có bản ghi; rollback thì không có outbox; hai luồng duyệt đồng thời không trùng; xóa chứng từ không phải nháp bị trigger chặn; nhật ký đủ cũ/mới.

### M6 · Vận hành và chịu tải
- Log JSON có sẵn của Boot (`logging.structured.format.console`), MDC `traceId/tenantId/userId`; tracing OpenTelemetry; metric Prometheus; health group (readiness có DB); `server.shutdown=graceful`; HikariCP định cỡ + timeout; DataSource bản sao chỉ đọc cho `reporting` (dev trỏ về DB chính bằng `mep_readonly`).
- `Dockerfile` cho lõi và gateway (layered jar); `docker-compose` profile `observability` (Prometheus + Grafana, dashboard JSON trong repo).
- `perf/k6/`: 500 người dùng hỏi `/api/updates` mỗi 15 giây + luồng tạo/duyệt chứng từ mẫu; ngưỡng p95 < 300 ms, lỗi < 0,1%. Bật/tắt virtual threads quyết định theo số đo, ghi kết quả vào nhật ký base.
- **Cổng:** k6 đạt ngưỡng trên máy dev, kết quả ghi lại.

### M7 · Frontend base (`mep-web`, làm được từ sau M4)
- `ng new` Angular 22 (standalone, zoneless, strict, SCSS), npm, Node 24; ESLint (angular-eslint) + Prettier; Vitest; Playwright.
- Cấu trúc: `core/` (auth, http, lỗi, cấu hình, polling, quyền, layout), `shared/ui` = `mep-ui` (bảng lazy phía server, ô tiền, ô số lượng, ô ngày, ô tra cứu từ xa, nhãn trạng thái chứng từ, thanh thao tác theo vòng đời, lịch sử duyệt, hiển thị lỗi field), `shared/` (pipe VND/số lượng/ngày vi-VN, `*mepCan`, tiện ích decimal.js), `api/` (sinh từ `openapi.json`, không sửa tay), `features/<module>/` lazy theo 11 module. ESLint cấm feature import `primeng/*` trực tiếp và cấm feature import lẫn nhau.
- Auth: `angular-auth-oidc-client` (code + PKCE, Keycloak), interceptor chỉ gắn token cho URL lõi, guard; quyền lấy từ `/api/me`.
- HTTP: interceptor `Idempotency-Key` (một khóa cho một lần bấm, giữ nguyên khi thử lại), `ProblemDetail` → lỗi field trên form / hộp thoại 409 "dữ liệu đã bị người khác sửa" / 401 đăng nhập lại; GET thử lại có giãn cách.
- Số: tiền/số lượng giữ dạng chuỗi, tính hiển thị bằng decimal.js, cấm `Number()`/`parseFloat` trên các field này (ESLint).
- `UpdatesService`: một vòng hỏi 15 giây cho cả app, dừng khi tab ẩn, hỏi ngay khi hiện lại, giãn cách khi lỗi; store đăng ký theo topic.
- NgRx SignalStore: feature dùng lại `withPagedList` (phân trang/sort/lọc/loading/lỗi) và `withDocument` (tải, lưu kèm `If-Match`, chuyển trạng thái).
- Shell: menu theo route + quyền, header (tenant, người dùng), breadcrumb, locale `vi`, bản dịch PrimeNG tiếng Việt, theme Aura chỉnh token; trang `/dev/showcase` (chỉ bản dev) trình bày `mep-ui`.
- Hợp đồng: CI sinh lại client từ `openapi.json` mới và báo lỗi nếu lệch bản đã commit.
- **Cổng:** lint, test, build (ngân sách bundle) xanh; Playwright chạy trên stack thật (compose: PostgreSQL + Keycloak + lõi): đăng nhập → shell hiện tên/tenant → `/api/me` → polling chạy, dừng khi ẩn tab.
- **Lệch có chủ ý khi làm (ghi ở [ADR 0018](../../adr/0018-frontend-angular-mep-ui.md)):**
  - Bộ sinh client chỉ sinh **kiểu** (`@hey-api/openapi-ts`, plugin `@hey-api/typescript`, không SDK); gọi lõi qua `ApiClient` viết tay trên `HttpClient`. "CI sinh lại client" là `npm run check:api` (sinh lại kiểu, so từng byte).
  - Token nằm ở `sessionStorage` (mặc định của thư viện), không thuần bộ nhớ: lưu thuần bộ nhớ thì mất `code_verifier`/`state` khi chuyển hẳn sang Keycloak rồi quay về.
  - `Idempotency-Key` không do interceptor sinh: khóa tạo ở chỗ gọi bằng `IdempotentCommand` (một khóa cho một lần bấm, `retry()` giữ khóa); interceptor chỉ gắn header và chặn `POST` thiếu khóa.
  - PrimeNG bị cấm ở mọi nơi ngoài `shared/ui` (kể cả `core`), không chỉ ở feature. `mep-ui` có thêm cổng thứ hai `@ui/shell` cho gốc ứng dụng và `core` (barrel `@ui` ở gói đầu kéo cả PrimeNG vào, 0,9 → 1,5 MB); `core` chỉ `import type` từ `@ui`.
  - `*mepCan` ở `shared/permissions` đọc token `PERMISSIONS` do `core` cấp (từ `/api/me`), vì `shared` không được import `core`.
  - Header hiện mã tenant rút gọn (`0193a000…000a`, `title` là UUID đầy đủ) thay vì tên tenant: `/api/me` chưa có tên (bảng `plt.tenant` ở GĐ 0).
  - PrimeNG 22 **không phải mã nguồn mở** (giấy phép PrimeUI thương mại; Community miễn phí có điều kiện, cần khóa): người dùng quyết giữ PrimeNG và tự cấp khóa, đặt ở `config.json` lúc chạy, không bao giờ commit; phương án rút lui là Angular Material/CDK sau cùng ranh giới `shared/ui`.

### M8 · Tài liệu và đồng bộ (làm dần trong từng mốc, chốt ở cuối)
- ADR 0009–0019 (số hiệu thực tế, xem bảng ở trên; 0018 là ADR frontend của M7, 0019 là ADR vận hành của M6); cập nhật bảng ADR trong `docs/README.md`.
- Đặc tả mục 9.2/9.3/10.5 thêm Keycloak — sửa cả `docs/spec` và file docx (skill `mep-spec-sync`).
- `docs/phases/base/README.md` (checklist M1–M7, cổng, nhật ký); sửa checklist GĐ 0: các mục cơ chế ghi "cơ chế ở base", GĐ 0 giữ phần nghiệp vụ; hook `.claude/hooks/session-context.mjs` coi base là giai đoạn đang làm.
- `CLAUDE.md` (lệnh FE, Keycloak, unit/IT, cách dùng kernel), `.claude/CLAUDE.md` (xóa các điểm đã chốt: khóa chính, biến phiên RLS, làm tròn, Angular/UI), `.claude/rules/java-backend.md`, `frontend.md`, `testing.md`, `mep-web/README.md`.

Thứ tự: M1 → M2 → M3 → M4 → M5 → M6; M7 bắt đầu sau M4, chạy song song M5–M6.

## Tệp chính sẽ đụng tới
- `pom.xml`, `mep-core/pom.xml`, `mep-integration/pom.xml`
- `mep-core/src/main/java/vn/mep/platform/**` (kernel, internal: tenant, security, web, outbox, audit, changefeed, document, job)
- `mep-core/src/main/resources/application*.yml`, `db/migration/plt/V…__plt_*.sql`
- `mep-core/src/test/java/vn/mep/**` (ArchitectureRulesTest, SchemaLintIT, testsupport)
- `docker-compose.yml`, `infra/db/init/*.sql`, `infra/keycloak/realm-mep.json`, `perf/k6/*.js`, `Dockerfile`s
- `mep-web/**` (dự án Angular mới)
- `.github/workflows/ci.yml`, `.github/dependabot.yml`
- Tài liệu như M8; `.claude/skills/mep-migration/scripts/new-migration.mjs`

## Kiểm chứng tổng thể
1. `JAVA_HOME` = JDK 21; `.\mvnw.cmd -B verify` → unit + IT xanh (Docker chạy), báo rõ test bị bỏ qua nếu có.
2. `docker compose up -d` (PostgreSQL 55432, Keycloak 8280) → chạy lõi api/worker → đăng nhập bằng người dùng mẫu, `GET /api/me` đúng tenant/quyền; `/actuator/health` UP.
3. `cd mep-web; npm ci; npm run lint; npm test; npm run build; npx playwright test` → xanh.
4. `docker run grafana/k6 run perf/k6/…` → đạt ngưỡng; ghi số liệu vào nhật ký base.
5. Thử phá rào chắn (một vi phạm mỗi loại: `double` cho tiền, bảng thiếu RLS, controller thiếu `@Profile`, feature import `primeng`) → CI đỏ đúng chỗ.
6. Rà `docs/` bằng script kiểm liên kết đã có (0 liên kết hỏng); docx và `docs/spec` khớp ở mục đã sửa.
