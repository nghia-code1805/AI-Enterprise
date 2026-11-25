# CLAUDE.md

Hướng dẫn cho Claude Code (và người mới vào dự án) khi làm việc trong repo MEP.

## Dự án

MEP là hệ thống quản trị doanh nghiệp sản xuất (ERP) bán dạng SaaS multi-tenant, kế toán theo Thông tư 99/2025/TT-BTC. Kiến trúc: lõi modular monolith (Spring Boot 4.1 + Spring Modulith 2.1, Java 21) + một integration-gateway, trên một PostgreSQL.

- **Đặc tả:** `docs/spec/01..14-*.md`, chép từ file `Mô hình hệ thống doanh nghiệp sản xuất (MEP).docx` ở thư mục gốc (docx là bản gốc). Đọc mục liên quan trước khi làm một tính năng; số mục trong code/tài liệu ("mục 7") khớp số file.
- **Quyết định kiến trúc:** `docs/adr/`. **Thuật ngữ Việt ↔ tên trong code:** `docs/thuat-ngu.md`. **Quy ước database** (cột chung, kiểu, RLS, trigger, quyền, luật của `SchemaLintIT`): `docs/db/quy-uoc.md`.
- **Tiến độ:** `docs/phases/base/README.md` (nền tảng kỹ thuật, làm trước GĐ 0) và `docs/phases/gd0..gd5/README.md` — đánh dấu checklist và ghi nhật ký khi xong việc.
- **Hiện trạng:** nền tảng kỹ thuật làm xong M1 (rào chắn build), M2 (role DB, nhân dùng chung `platform.kernel`, hạ tầng test, `SchemaLintIT`), M3 (Keycloak, lõi là OAuth2 resource server, tenant lấy từ token, quyền kiểm ở service, `GET /api/me`, gateway gọi lõi bằng token dịch vụ), M4 (quy ước Web/API: lỗi `ProblemDetail` có mã `MEP-…`, JSON giữ chính xác, phân trang, `ETag`/`If-Match`, `Idempotency-Key`, `docs/api/openapi.json`) và M5 (cơ chế nghiệp vụ dùng chung ở `platform`: làm tròn `Amounts`, hàm `SECURITY DEFINER` đa tenant, khung job, outbox, change feed `GET /api/updates`, nhật ký thay đổi `@AuditTrail`, khung chứng từ `DocumentEntity` + `DocumentLifecycle`; ADR 0015–0017). M6 (vận hành và chịu tải), M7 (frontend base) và M8 (tài liệu và đồng bộ) chưa làm. 11 module có `XxxApi` rỗng (riêng `platform` có `PlatformApi`, `OutboxHandler`, `DocumentLifecycle`), 11 schema chưa có bảng nghiệp vụ; GĐ 0 chưa bắt đầu.

## Lệnh

JAVA_HOME mặc định của máy dev này là JDK 8 → trỏ sang JDK 21 trước khi build. Quên thì JDK 8 chết ngay với `Unrecognized option: --add-exports` (`.mvn/jvm.config` có cờ này), trước cả khi enforcer chạy; JDK 9–20 thì enforcer báo cần JDK 21:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.12.1'; $env:Path = "$env:JAVA_HOME\bin;$env:Path"
```

| Việc | Lệnh (PowerShell; bash dùng `./mvnw`) |
|---|---|
| Build + toàn bộ test | `.\mvnw.cmd -B verify` |
| Unit + kiểm tra tĩnh, không cần Docker | `.\mvnw.cmd -B verify -DskipITs` |
| Chỉ test tích hợp | `.\mvnw.cmd -B verify -DskipUTs` (chỉ `mep-core` có test `*IT`; `-DskipTests` bỏ cả unit lẫn IT) |
| Định dạng code trước khi commit | `.\mvnw.cmd spotless:apply` (CI chạy `spotless:check`; `verify` cũng chạy check và hỏng build khi sai định dạng) |
| Chỉ test ranh giới module | `.\mvnw.cmd -pl mep-core -am test "-Dtest=ModularityTests" "-Dsurefire.failIfNoSpecifiedTests=false"` |
| PostgreSQL + Keycloak dev (cổng 55432 và 8280) | `docker compose up -d` |
| Chạy core-api (cổng 8180, chạy Flyway) | `java -jar mep-core/target/mep-core-0.1.0-SNAPSHOT.jar` |
| Chạy core-api với người dùng mẫu (quyền cấu hình sẵn ở `application-dev.yml`) | `java -jar mep-core/target/mep-core-0.1.0-SNAPSHOT.jar --spring.profiles.active=api,dev` (`dev` đứng một mình thì mất `api`: không có controller (`@Profile("api")`), cổng rơi về 8080 mặc định; Flyway vẫn chạy) |
| Lấy token dev của `sales.a` (PowerShell: `curl.exe`) | `curl -d grant_type=password -d client_id=mep-dev-cli -d username=sales.a -d password=sales.a http://localhost:8280/realms/mep/protocol/openid-connect/token` → lấy `access_token` |
| Gọi thử lõi bằng token đó | `curl -H "Authorization: Bearer <access_token>" http://localhost:8180/api/me` |
| Xem tài liệu OpenAPI của lõi đang chạy (chỉ profile `dev`, [ADR 0014](docs/adr/0014-quy-uoc-rest-api.md)) | `curl http://localhost:8180/v3/api-docs` sau khi chạy với `--spring.profiles.active=api,dev`; production tắt (404) |
| Cập nhật `docs/api/openapi.json` sau khi đổi API (`OpenApiDocumentIT` đỏ khi file lệch với bản build sinh ra) | `.\mvnw.cmd -B -pl mep-core -am verify -DskipUTs "-Dit.test=OpenApiDocumentIT" "-Dmep.openapi.update=true" "-Dfailsafe.failIfNoSpecifiedTests=false" "-Dsurefire.failIfNoSpecifiedTests=false"` rồi commit file cùng thay đổi API; bash dùng `./mvnw` |
| Chạy core-worker (cổng 8181) | `java -jar mep-core/target/mep-core-0.1.0-SNAPSHOT.jar --spring.profiles.active=worker` |
| Chạy integration-gateway (cổng 8190) | `java -jar mep-integration/target/mep-integration-0.1.0-SNAPSHOT.jar` |

- Test `*IT` (như `SchemaMigrationIT`, `DatabaseRolesIT`) gắn `@MepIntegrationTest` (`mep-core/src/test/java/vn/mep/testsupport`): một PostgreSQL 17 Testcontainers dùng chung cả lượt chạy, chạy cùng script role `infra/db/init` như dev; cần Docker đang chạy, không có Docker thì tự bỏ qua. Test cần Docker đặt tên `*IT` (failsafe, chạy ở `verify`); unit, module, kiến trúc đặt tên `*Test` / `*Tests` (surefire).
- Báo cáo coverage JaCoCo: `<module>/target/site/jacoco` (unit) và `<module>/target/site/jacoco-it` (tích hợp).
- `ModularityTests` sinh sơ đồ module vào `mep-core/target/spring-modulith-docs`.
- Kết nối DB qua biến môi trường `MEP_DB_URL`, `MEP_DB_USER`, `MEP_DB_PASSWORD` (ứng dụng) và `MEP_DB_MIGRATION_USER`, `MEP_DB_MIGRATION_PASSWORD` (Flyway); mặc định khớp `docker-compose.yml`: PostgreSQL dev ở cổng **55432**.
- Ba role DB (ADR 0011): ứng dụng kết nối bằng `mep_app` (chỉ DML, chịu RLS), Flyway bằng `mep_owner` (chủ schema và bảng), báo cáo bằng `mep_readonly`; cả ba không phải superuser và không bỏ qua RLS. Role thứ tư `mep_cross_tenant` (`NOLOGIN BYPASSRLS`, [ADR 0016](docs/adr/0016-ham-security-definer-da-tenant.md)) chỉ làm chủ các hàm `SECURITY DEFINER` đa tenant; không đăng nhập được, chỉ `mep_owner` `SET ROLE` sang nó được. Mật khẩu trùng tên role chỉ dành cho dev/test. Role do `infra/db/init/*.sql` tạo, **chỉ chạy khi volume PostgreSQL còn trống**: volume dev tạo trước M2 phải làm mới bằng `docker compose down -v` rồi `docker compose up -d` (mất dữ liệu dev).
- Role `mep_cross_tenant` và việc thu `CONNECT`/`TEMPORARY` của PUBLIC trên database `mep` do `infra/db/init/03-cross-tenant.sql` làm (từ M5). Volume dev tạo trước M5 không cần `down -v`, chỉ chạy tay script (chạy lại không lỗi): `docker compose exec -T postgres psql -U mep -d mep -f /docker-entrypoint-initdb.d/03-cross-tenant.sql` (PowerShell; Git Bash cần `MSYS_NO_PATHCONV=1`). Khác `02-keycloak.sql` ở chỗ phải `-d mep` chứ không phải `-d postgres`, vì script thu quyền trên database đang kết nối. Chưa chạy thì migration `V202611241000` dừng với "Thiếu role mep_cross_tenant: chạy infra/db/init/03-cross-tenant.sql".
- Keycloak dev ([ADR 0013](docs/adr/0013-keycloak-xac-thuc-quyen-o-loi.md)): `http://localhost:8280`, quản trị realm master `admin`/`admin`, realm `mep` dạng code ở `infra/keycloak/realm-mep.json` (người dùng mẫu `admin.a`, `sales.a`, `salesmgr.a`, `accountant.a`, `chief.a` của tenant A và `admin.b`, `sales.b` của tenant B, mật khẩu trùng tên đăng nhập, chỉ dành cho dev/test). Token dev lấy qua client `mep-dev-cli` (chỉ dev/test). Database `keycloak` (role `keycloak`) do `infra/db/init/02-keycloak.sql` tạo trên cùng PostgreSQL. Volume dev tạo trước M3 chưa có database này: làm mới bằng `docker compose down -v` (mất dữ liệu dev), hoặc giữ dữ liệu bằng `docker compose up -d postgres`, rồi `docker compose exec -T postgres psql -U mep -d postgres -f /docker-entrypoint-initdb.d/02-keycloak.sql` (PowerShell; Git Bash đổi đường dẫn nên cần `MSYS_NO_PATHCONV=1`), rồi `docker compose up -d`. Script chạy lại không lỗi và chỉ tạo role/database `keycloak` rồi thu CONNECT/TEMP của PUBLIC trên database đó (chạy lại cũng áp thu quyền cho volume đã có database `keycloak`); role `mep_*` vẫn cần volume mới nếu volume tạo trước M2.
- Biến môi trường của M3 (mặc định dùng được ở máy dev): `MEP_OIDC_ISSUER` (issuer của realm, mặc định `http://localhost:8280/realms/mep`; lõi và gateway dùng; phải khớp từng ký tự với `iss` trong token, tức là cùng host và cổng mà client gọi Keycloak), `MEP_WEB_ORIGIN` (origin của giao diện cho CORS, mặc định `http://localhost:4200`), `MEP_CORE_URL` (địa chỉ lõi mà gateway gọi, mặc định `http://localhost:8180`), `MEP_GATEWAY_CLIENT_SECRET` (secret của client `mep-integration`, mặc định chỉ dùng cho dev; môi trường thật lấy từ kho bí mật), `KEYCLOAK_PORT` (cổng Keycloak của docker compose).
- Thử đường docker compose thật mà không đụng dữ liệu dev: chạy bằng project riêng (`docker compose -p mep-m3check …`) với `POSTGRES_PORT`, `KEYCLOAK_PORT` khác, rồi `down -v` cũng chỉ xóa project đó. Đừng chạy `down -v` ở project mặc định `mep`: đó là dữ liệu dev.
- Cổng mặc định cố ý tránh 5432/5433/8080/8081 (máy dev này có PostgreSQL cài sẵn và dự án `pos-ban-hang` đang dùng các cổng đó). Đổi bằng `POSTGRES_PORT`, `KEYCLOAK_PORT`, `MEP_API_PORT`, `MEP_WORKER_PORT`, `MEP_GATEWAY_PORT`.

## Cấu trúc

| Thư mục | Vai trò |
|---|---|
| `mep-core/` | Lõi: 1 JAR, profile `api` (mặc định) và `worker`; gói gốc `vn.mep` |
| `mep-integration/` | integration-gateway: hóa đơn điện tử, ngân hàng, BHXH, máy chấm công; không ghi sổ sách |
| `mep-contracts/` | DTO/hằng số dùng chung lõi ↔ gateway, Java thuần (không Spring) |
| `mep-web/` | Frontend Angular — chưa khởi tạo |
| `.claude/` | Bộ công cụ Claude Code: cách làm việc và điểm chưa chốt (`.claude/CLAUDE.md`), skills, agents, commands, rules theo đường dẫn, hooks — mục lục ở `.claude/README.md` |

| Module (`vn.mep.*`) | Schema | GĐ | Việc chính |
|---|---|---|---|
| `platform` | `plt` | 0 | Tenant, phân quyền, phê duyệt, đánh số chứng từ, nhật ký, tham số pháp lý, outbox |
| `masterdata` | `md` | 0 | Tổ chức, khách hàng, nhà cung cấp (+ liên kết bù trừ), mặt hàng, đơn vị tính, kho, vị trí |
| `accounting` | `acc` | 1 | Bộ hạch toán, sổ cái, công nợ, TSCĐ, giá thành, thuế, BCTC, khóa sổ |
| `finance` | `fin` | 1 | Thu chi, ngân hàng, dòng tiền, ngân sách, khoản vay |
| `sales` | `sal` | 2 | Bảng giá, báo giá, đơn bán, giao hàng, hóa đơn điện tử, hàng trả lại |
| `purchasing` | `pur` | 2 | Đề nghị mua, RFQ, đơn mua, đối chiếu 3 chiều |
| `inventory` | `inv` | 2 | Phiếu kho, tồn theo lô/vị trí, giữ hàng, giá xuất kho |
| `manufacturing` | `mfg` | 3 | BOM, routing, MPS, MRP, lệnh sản xuất, báo công đoạn |
| `quality` | `qms` | 3 | Kiểm tra đầu vào/quá trình/thành phẩm, NCR |
| `hr` | `hr` | 4 | Hồ sơ, chấm công, lương, bảo hiểm, thuế TNCN |
| `reporting` | `bi` | 5 | Báo cáo, dashboard; chỉ đọc, đọc từ bản sao |

Bố cục trong mỗi module:

```text
vn.mep.<module>/
├── package-info.java   @ApplicationModule(displayName, allowedDependencies)
├── XxxApi.java         interface công khai — module khác chỉ dùng cái này
├── events/             record sự kiện, @NamedInterface("events")
└── internal/           domain, web, infra và gói con nghiệp vụ — riêng tư
```

## Quy tắc module (bắt buộc — `ModularityTests` làm hỏng build nếu vi phạm)

1. Chiều phụ thuộc: phân hệ nghiệp vụ → `masterdata` → `platform`, không có chiều ngược lại. `platform` không phụ thuộc module nào; `masterdata` chỉ phụ thuộc `platform`.
2. Module khác chỉ được dùng `XxxApi` (gói gốc) và gói `events` (riêng `platform` còn mở gói `kernel`, [ADR 0012](docs/adr/0012-nhan-dung-chung-trong-platform.md)); không chạm `internal`.
3. `accounting` chỉ phụ thuộc `platform`, `masterdata` và `<module> :: events` của sales, purchasing, inventory, manufacturing, hr, finance; không gọi ngược để sửa dữ liệu nghiệp vụ.
4. Mỗi module một schema; không khóa ngoại, không join chéo schema; dữ liệu của module khác đọc qua API của nó.
5. Thêm module: tạo `package-info.java` có `@ApplicationModule` (lõi dùng `detection-strategy: explicitly-annotated`), thêm schema vào `spring.flyway.schemas`/`locations`, cập nhật danh sách trong `ModularityTests` và bảng trên. Không thêm module ngoài 11 module của đặc tả khi chưa có ADR.

## Quy tắc nghiệp vụ và kỹ thuật bắt buộc

- Tiền và số lượng dùng `BigDecimal`: VND scale 0; đơn giá, số lượng scale 4. Cấm `double`/`float` cho tiền và số lượng. Làm tròn (`HALF_UP`) chỉ qua `vn.mep.platform.kernel.Amounts` ([ADR 0015](docs/adr/0015-lam-tron-half-up.md)); `ROUNDING_ONLY_IN_AMOUNTS` chặn chỗ khác.
- Mọi bảng nghiệp vụ có `tenant_id` (và đơn vị khi cần phạm vi dữ liệu); cách ly bằng Row-Level Security: `enable` + `force`, policy `tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid`, biến phiên do transaction đặt ([ADR 0004](docs/adr/0004-multi-tenant-rls.md), [ADR 0011](docs/adr/0011-rls-bien-phien-va-role-database.md)). Khóa chính `uuid` v7 do ứng dụng sinh ([ADR 0010](docs/adr/0010-khoa-chinh-uuidv7-va-tenant-id-uuid.md)).
- Vòng đời chứng từ: Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ. Số chứng từ cấp **khi duyệt**, theo tenant + loại + năm. Người lập không được tự duyệt. Cài đặt bằng khung của `platform` ([ADR 0017](docs/adr/0017-co-che-nghiep-vu-dung-chung.md), mục "Khung chứng từ"): thực thể kế thừa `DocumentEntity`, trạng thái chỉ đổi qua `DocumentLifecycle` (`submit`/`approve`/`returnToDraft`/`markPosted`, trong transaction đang chạy), khung đã chặn tự duyệt, cấp số khi duyệt, hạn lưu trữ và mã băm; mã lỗi `MEP-PLT-*`. Sửa dòng con của chứng từ phải nạp chứng từ bằng `PESSIMISTIC_FORCE_INCREMENT` để `ETag` tăng theo; nạp bằng khóa này đã tăng `version` của gốc một lần, nên so `ETags.requireVersion(chứng từ, ifMatchVersion + 1)` (mẫu: `SampleVoucherService.editLine`).
- Đã ghi sổ thì không sửa, không xóa — chỉ lập chứng từ đảo. Không xóa cứng dữ liệu kế toán (thời hạn lưu trữ ở [mục 12](docs/spec/12-luu-tru.md)).
- Module nghiệp vụ **không ghi sổ cái**: ghi chứng từ + một dòng `plt.outbox_event` (qua `PlatformApi.publish`) trong cùng transaction; `accounting` hạch toán theo `acc.posting_rule` ([ADR 0002](docs/adr/0002-outbox-trong-postgresql.md), [ADR 0003](docs/adr/0003-hach-toan-qua-su-kien-va-posting-rule.md)).
- Tồn kho chỉ đổi qua phiếu kho (`inv.stock_move`) qua `InventoryApi`.
- Thuế suất, tỷ lệ bảo hiểm, giảm trừ gia cảnh, lương tối thiểu… đọc từ `plt.legal_param` theo ngày hiệu lực; không viết cứng con số ([ADR 0006](docs/adr/0006-tham-so-phap-ly-co-ngay-hieu-luc.md)).
- Không dùng TK 611, 631 (TT99 đã bỏ); chỉ kê khai thường xuyên.
- Nhật ký thay đổi (ai, lúc nào, cũ/mới) cho dữ liệu chủ, chứng từ và quyền: gắn `@AuditTrail` lên thực thể; chỉ ghi khi sửa qua JPA, SQL thuần và JPQL hàng loạt không để lại dấu vết ([ADR 0017](docs/adr/0017-co-che-nghiep-vu-dung-chung.md), mục "Nhật ký thay đổi").
- Outbox và change feed ([ADR 0017](docs/adr/0017-co-che-nghiep-vu-dung-chung.md)): `PlatformApi.publish` và `PlatformApi.notifyChange` chỉ gọi trong transaction đang chạy (ngoài transaction là lỗi). Bên nhận sự kiện cài `OutboxHandler<P>`: khai `permissions()` (không có quyền mặc định), chịu chạy lại, không giả định thứ tự sự kiện của một aggregate; mỗi cặp (sự kiện, handler) một transaction.
- Kiểm tra lúc ghi (giữ hàng, hạn mức công nợ, cấp số) dùng `SELECT … FOR UPDATE` trong transaction; phần hiển thị dùng polling 15 giây ([ADR 0007](docs/adr/0007-polling-15-giay.md)).
- Controller REST gắn `@Profile("api")`; job, poller outbox gắn `@Profile("worker")`.
- Danh tính và quyền ([ADR 0013](docs/adr/0013-keycloak-xac-thuc-quyen-o-loi.md)): Keycloak chỉ xác thực, lõi là OAuth2 resource server. Tenant và người dùng **chỉ** lấy từ claim `tenant_id` và `sub` của JWT đã kiểm chứng (issuer, audience `mep-core`, hạn theo bean `Clock`), đọc bằng `CurrentUser.current()` (`Optional`) hoặc `CurrentUser.require()` cho người dùng của request, `TenantContext` cho transaction; không bao giờ từ path, query, header, cookie hay body. Hai claim đó phải là UUID, sai hoặc thiếu thì 401.
- Quyền nghiệp vụ kiểm ở tầng service bằng `@PreAuthorize("hasAuthority('<mã quyền>')")`, mã dạng `<module>.<chức năng>:<hành động>` (mục 10.1); controller không tự kiểm. Quyền nạp ở lõi theo `(tenant, người dùng)` và cache 60 giây (`mep.security.permission-cache-ttl`): đổi quyền có hiệu lực trong vòng chừng đó.
- Chỉ filter bảo mật (`vn.mep.platform.internal.security`) và lớp có profile gộp **đúng** `@Profile("worker")` được mở, đổi hoặc gỡ phạm vi tenant bằng `TenantContext.runAs/callAs/callWithoutTenant` (quy tắc `TENANT_SCOPE_ONLY_IN_ENTRY_POINTS` của `ArchitectureRulesTest`): `{"api","worker"}` không được; lớp ẩn danh, lớp cục bộ và lớp lồng không `static` bên trong lớp worker đi theo lớp bao ngoài, còn lớp lồng `static` phải tự có `@Profile("worker")`. Job và handler của worker không tự gọi mà đi qua `WorkerScope`.
- Việc phải nhìn ngang các tenant ở database (dọn bản ghi quá hạn, liệt kê sự kiện outbox) viết thành hàm `SECURITY DEFINER` do role `mep_cross_tenant` làm chủ, chỉ trả id, tenant, số đếm ([ADR 0016](docs/adr/0016-ham-security-definer-da-tenant.md), mục Bẫy bên dưới); ứng dụng không bao giờ kết nối bằng role bỏ qua RLS.
- Job của worker ([ADR 0017](docs/adr/0017-co-che-nghiep-vu-dung-chung.md)): lớp `@Component @Profile("worker")` có `public void run()` gắn `@Scheduled` (cron ở `mep.jobs.<tên>.cron`) và `@SchedulerLock` (ShedLock, bảng `plt.shedlock`, `lockAtLeastFor` đọc từ `mep.jobs.<tên>.lock-at-least-for`, mặc định `PT30S`), thân gọi `JobRunner.run(tên, quyền, việc)`: ghi `plt.job_run` (`RUNNING` rồi `SUCCEEDED`/`FAILED`) bằng transaction riêng, lỗi của job không ném ra scheduler; `error_message` của lần `FAILED` không bao giờ chứa thông điệp lỗi SQL (có thể mang giá trị dòng của một tenant vào bảng chung không RLS), chỉ tên lớp và SQLState, chi tiết ở log `ERROR`. Phần việc chạy dưới `SystemActor` do `WorkerScope` đặt (quyền do job khai báo, `@PreAuthorize` ở service vẫn chạy), một tenant một transaction qua `WorkerScope.callInTenant`; `callInTenant`, `callGlobal` (và `JobRunner.run`) ném `IllegalStateException` nếu gọi trong một transaction đang chạy (tenant của transaction đã cố định từ lúc bắt đầu); xong thì `SecurityContext`, `TenantContext`, MDC `traceId` được trả về như cũ. `plt.shedlock` dùng cột `timestamp` (UTC) nên các bản worker không phụ thuộc múi giờ JVM; đừng đổi sang `timestamptz`. Dòng ghi bằng JDBC viết tay (ngoài JPA) lấy id từ `vn.mep.platform.kernel.Ids.newId()` (UUID v7, cùng bộ sinh với `BaseEntity`). Khung job (`JobRunner`, `WorkerScope`) nằm ở `vn.mep.platform.internal.job` nên module nghiệp vụ chưa dùng được; cách mở cổng còn là điểm chưa chốt (`.claude/CLAUDE.md`).
- Mọi package `@NullMarked` (JSpecify), NullAway chặn lúc biên dịch. Các quy tắc về tiền, `Clock`, profile, tenant, field injection, handler bất đồng bộ (`NO_ASYNC_REQUEST_HANDLING`), tham số `Pageable`/`Sort` của Spring Data ở controller (`NO_SPRING_DATA_PAGING_IN_CONTROLLERS`), chuyển trạng thái chứng từ ngoài `DocumentLifecycle` (`DOCUMENT_TRANSITIONS_ONLY_VIA_LIFECYCLE`), lớp con của `DocumentEntity` khai lại `mark…`/`requireDraft` (`DOCUMENT_ENTITY_SUBCLASSES_DO_NOT_SHADOW_LIFECYCLE`) do `ArchitectureRulesTest` chặn trong build ([ADR 0009](docs/adr/0009-rao-chan-chat-luong-tu-dong.md)); hook trong `.claude/` chỉ báo sớm.

## Web/API (bắt buộc — [ADR 0014](docs/adr/0014-quy-uoc-rest-api.md))

- **Lỗi:** mọi lỗi ra `ProblemDetail` (`application/problem+json`) có `code` ổn định `MEP-<NHÓM>-<TÊN>`, `traceId`, `errors[]` theo field và `detail` tiếng Việt; thân lỗi không có tên lớp, stack, thông điệp gốc của ngoại lệ hay SQL. Service ném `BusinessException(errorCode, detail[, violations])` với `CommonErrorCode` (nhóm `API`) hoặc `enum` mã riêng của module (cài đặt `ErrorCode`, đặt trong `internal` của module); controller không tự dựng thân lỗi. Thêm mã thì thêm cùng lúc một dòng ở [docs/api/ma-loi.md](docs/api/ma-loi.md) (`ErrorCodeCatalogTest` chặn lệch hai chiều, nhưng chỉ cho nhóm `MEP-API-*` của `CommonErrorCode` và `MEP-PLT-*` của `DocumentErrorCode` (khung chứng từ, đặt ở `kernel`): enum mã của module tự giữ khớp với bảng, thêm test cùng kiểu khi có enum đầu tiên). Giao diện rẽ nhánh theo `code`, không theo `detail`.
- **JSON (Jackson 3):** `BigDecimal` ra và vào là **chuỗi** (`toPlainString`, không ký pháp khoa học; đọc được cả số mà không mất chính xác); field lạ trong body, kể cả `tenantId`, là 400 `MEP-API-MALFORMED-BODY` (`tenantId` ở query và header vẫn bị bỏ qua); ngày giờ ISO-8601.
- **Phân trang:** danh sách offset nhận `PageQuery` kèm `@SortableBy({…})` (`page` từ 0, `size` 1–200 mặc định 20, ngoài khoảng là 400 không tự kẹp, `sort` chỉ theo thuộc tính cho phép, luôn thêm `id asc`); bảng lớn dùng keyset `CursorQuery`/`CursorPage` (`cursor` mờ đục, `nextCursor` là `null` khi hết). Controller không nhận `Pageable`/`Sort` của Spring Data: `Pageable` nhận `sort` theo mọi thuộc tính (kể cả lồng) nên lộ thứ tự theo thuộc tính không được xem ("sort oracle") và thuộc tính lạ ra 500; `NO_SPRING_DATA_PAGING_IN_CONTROLLERS` chặn trong build.
- **Sửa có `ETag`/`If-Match`:** `GET` trả `ETag: "<version>"` (`ETags.of`); `PUT`/`PATCH`/`DELETE` nhận `If-Match` (`required = false`), controller `ETags.parseIfMatch`, service `ETags.requireVersion` rồi `saveAndFlush`. Thiếu → 428 `MEP-API-PRECONDITION-REQUIRED`, sai dạng (`*`, danh sách, số không nháy) → 400 (ETag yếu `W/"3"` mà proxy nén đổi ra được nhận như `"3"`), lệch phiên bản → 409 `MEP-API-CONFLICT`.
- **`Idempotency-Key` cho `POST`:** bắt buộc cho mọi `POST /api/**` của người dùng (1–128 ký tự `[A-Za-z0-9._:-]`, giữ 24 giờ, body tối đa 1 MiB); cùng khóa thì phát lại phản hồi 2xx đã lưu (`Idempotent-Replayed: true`), khác nội dung thì 422. Filter mở một transaction bao cả request nên `POST` muốn trả `version` (ETag) phải `saveAndFlush` trước khi dựng phản hồi. Client dịch vụ đi qua không cần khóa.
- **Không handler bất đồng bộ** (`Callable`, `DeferredResult`, `CompletionStage`, `StreamingResponseBody`, `ResponseBodyEmitter`…): phần chạy ở luồng khác không có `TenantContext`, bảng có RLS thấy 0 dòng mà không báo lỗi. `NO_ASYNC_REQUEST_HANDLING` chặn trong build; xuất file làm đồng bộ.
- **`docs/api/openapi.json`** do springdoc sinh và giữ khớp với code (`OpenApiDocumentIT`): đổi API thì cập nhật file trong cùng commit, lệnh ở mục Lệnh. Giao diện sinh client từ file này.

## Flyway

- Migration ở `mep-core/src/main/resources/db/migration/<schema>/`, tên `V<yyyyMMddHHmm>__<schema>_<mô_tả>.sql` ([ADR 0005](docs/adr/0005-schema-va-flyway-theo-module.md)).
- Luôn ghi rõ schema (`create table sal.sales_order …`); không dựa vào `search_path`.
- Quy ước bảng (cột chung, kiểu, RLS đủ bộ, khóa ngoại ghép đầu – dòng, trigger dùng chung, quyền) ở `docs/db/quy-uoc.md`; `SchemaLintIT` làm hỏng build khi migration trái quy ước. Khung bảng sinh bằng `node .claude/skills/mep-migration/scripts/new-migration.mjs`.
- Không sửa migration đã chạy ở môi trường thật; đổi cấu trúc theo hai bước (thêm trước, xóa ở lần sau).
- Chỉ profile `api` chạy migration.

## Bẫy đã biết

- **FORCE RLS áp cả `mep_owner`:** migration dữ liệu (`insert`/`update`/`delete` trên bảng có `tenant_id`) phải tự đặt `set_config('app.tenant_id', '<uuid>', true)`; không đặt thì `insert` bị từ chối còn `update`/`delete` không thấy dòng nào. Migration đổi cấu trúc (DDL) không bị ảnh hưởng ([ADR 0011](docs/adr/0011-rls-bien-phien-va-role-database.md)).
- **Truy cập DB ngoài transaction không có tenant:** `app.tenant_id` do transaction đặt lúc bắt đầu, nên ngoài transaction đọc, sửa, xóa thấy 0 dòng (không báo lỗi, dễ lầm với "dữ liệu mất") còn `insert` bị từ chối `42501`. Phương thức CRUD kế thừa của repository Spring Data tự mở transaction; bẫy rơi vào `JdbcClient`/`EntityManager` dùng trần ngoài `@Transactional` và phương thức truy vấn khai báo thêm (`findBy…`, `@Query`) chưa gắn `@Transactional`. Tenant chỉ đọc một lần lúc bắt đầu transaction: đổi `TenantContext` giữa chừng không đổi tenant của transaction đang chạy. Ngữ cảnh gắn với luồng: chuyển việc sang luồng khác phải tự mở lại `TenantContext.runAs`.
- **Dùng kernel:** module nào dùng `TenantContext`, `BaseEntity`, `TenantEntity` khai báo `"platform :: kernel"` trong `allowedDependencies` (bên cạnh `"platform"`) khi module đã có danh sách này, nếu không `ModularityTests` đỏ ([ADR 0012](docs/adr/0012-nhan-dung-chung-trong-platform.md)).
- **Hàm `SECURITY DEFINER` đa tenant do `mep_cross_tenant` làm chủ** ([ADR 0016](docs/adr/0016-ham-security-definer-da-tenant.md), `docs/db/quy-uoc.md`): tạo và **thay** hàm đều trong khối `set role mep_cross_tenant; …; reset role;` (`mep_owner` chỉ có `SET`, không `INHERIT`, nên `create or replace` ngoài khối bị "must be owner"); `set search_path = pg_catalog, pg_temp`, thu `execute` của PUBLIC rồi cấp `mep_app`, chỉ trả id/tenant/số đếm (ba luật `SchemaLintIT`). `DatabaseRoleGuard` từ chối khởi động nếu role kết nối là thành viên của role superuser hoặc `BYPASSRLS`, nên `MEP_DB_USER` nhầm thành `mep_owner` cũng bị chặn. PUBLIC không còn `CONNECT`/`TEMPORARY` trên database: role mới (công cụ báo cáo, role thử nghiệm) phải được `grant connect on database mep` riêng.
- **Realm Keycloak chỉ import khi chưa có:** sửa `infra/keycloak/realm-mep.json` xong phải xóa realm `mep` trong Keycloak (hoặc làm mới volume) rồi khởi động lại mới thấy đổi. Tương tự `02-keycloak.sql` chỉ chạy khi volume PostgreSQL còn trống (cách giữ dữ liệu dev ở mục Lệnh).
- **Keycloak 24+ bỏ thuộc tính người dùng không khai trong user profile:** `tenant_id` phải khai ở user profile của realm (bắt buộc, kiểm mẫu UUID, chỉ quản trị sửa được) thì mới vào được token; người dùng mới thiếu nó thì token không có claim và lõi từ chối.
- **Token dịch vụ không có tenant:** token của client `mep-integration` không mang `tenant_id` (và `azp` phải khai ở `mep.security.service-clients`), nên không có `TenantContext`; truy cập bảng có RLS thấy 0 dòng, ghi bị từ chối. Cố ý đóng mặc định; cách để gateway làm việc thay mặt một tenant còn là điểm chưa chốt (`.claude/CLAUDE.md`).
- **Lõi từ chối khởi động nếu role DB là superuser hoặc `BYPASSRLS`:** `MEP_DB_USER` nhầm thành `postgres` làm mọi policy RLS vô hiệu mà không báo lỗi, nên `DatabaseRoleGuard` chặn ngay lúc dựng context (cả api lẫn worker).
- **`error_description` của `WWW-Authenticate` là tiếng Anh ASCII ngắn:** ngoại lệ có chủ ý của quy ước "thông điệp bằng tiếng Việt", vì RFC 6750 (mục 3) chỉ cho phép một tập ký tự hẹp ở đó và Spring Security âm thầm đổi mô tả vi phạm thành "Invalid token". Lý do tiếng Việt ghi ở log; thân `ProblemDetail` của 401/403 là tiếng Việt (làm ở M4), chỉ header `WWW-Authenticate` giữ ASCII. 403 chỉ có `WWW-Authenticate: Bearer` trần, không có `insufficient_scope`, vì principal là `MepAuthenticationToken`.
- **Đường công khai của lõi chỉ có ba nhóm:** `/actuator/health/**`; `GET /.well-known/oauth-protected-resource` cùng mọi đường dẫn con của nó (metadata RFC 9728: `resource`, `authorization_servers` trỏ về issuer, `bearer_methods_supported`; không lộ dữ liệu); `GET /v3/api-docs` và `/v3/api-docs/**` (tài liệu OpenAPI, chỉ có nội dung khi `springdoc.api-docs.enabled=true`, bật ở profile `dev`; mặc định 404). Actuator còn lại cần quyền `platform.actuator:read`, `/api/**` cần đăng nhập, mọi đường dẫn khác bị từ chối.
- **Khóa timeout HTTP client của Spring Boot 4 là `spring.http.clients.*`:** khóa cũ `spring.http.client.*` còn trong metadata (deprecated) nhưng không có tác dụng; đặt sai thì timeout bị bỏ qua mà không có lỗi (gateway đã dính ở M3).
- **Actuator của gateway:** gateway khai `prometheus` và `info` ở `management.endpoints.web.exposure` nhưng chuỗi bảo mật của nó chỉ mở `/actuator/health/**`, nên hai endpoint kia trả 403 cho tới khi thêm luật cho nơi lấy số liệu.
- **Starter của Spring Boot 4 đổi tên:** `spring-boot-starter-security-oauth2-resource-server`, `spring-boot-starter-security-oauth2-client`, `spring-boot-starter-restclient` (bean `RestClient.Builder`, timeout `spring.http.clients.*`), `spring-boot-starter-webmvc-test` (`@AutoConfigureMockMvc`) và `spring-boot-starter-security-test`. Tên cũ (như `spring-boot-starter-oauth2-client`) chỉ còn là bí danh hoặc không còn; thiếu starter đúng thì bean hoặc annotation tương ứng không có (`RestClient.Builder` không đi theo starter webmvc, `@AutoConfigureMockMvc` không nằm ở `spring-boot-starter-test`) và thông báo lỗi không nói rõ nguyên nhân.
- **Transaction bao request của `Idempotency-Key`:** filter mở transaction ở `POST /api/**` của người dùng và commit sau khi controller đã chạy, nên lỗi khóa lạc quan hay ràng buộc database có thể nổ lúc commit ở filter chứ không ở service (vẫn ra `ProblemDetail` đúng mã, ví dụ 409). Hệ quả khi viết service `POST`:
  - mỗi `POST` giữ một kết nối pool suốt request, kể cả lúc chờ advisory lock: nhiều lần gửi trùng cùng lúc có thể cạn pool;
  - `REQUIRES_NEW` ghi ra ngoài transaction của filter: phần đó mất bảo đảm đúng một lần và không rollback theo phản hồi lỗi;
  - `isolation` và `readOnly` của service bị Spring bỏ qua không báo khi tham gia transaction này: `POST` luôn chạy READ COMMITTED;
  - entity service trả về còn managed tới lúc commit: controller hay mapper gọi setter lên nó thì thay đổi bị ghi xuống;
  - lazy loading chạy được trong `POST` nhưng không trong `GET` (`open-in-view` tắt): nạp đủ dữ liệu trong service;
  - lỗi ràng buộc nổ lúc lưu bản ghi khóa (flush) trước commit, vẫn ra 409 đúng mã;
  - controller bắt lỗi của service `@Transactional` rồi vẫn trả 2xx thì chạy được ở `GET`/`PUT` (service có transaction riêng, rollback gọn) nhưng ở `POST` service tham gia transaction của filter: lỗi đã đánh dấu nó rollback-only, filter bỏ phản hồi 2xx và trả 500 `MEP-API-INTERNAL` (dữ liệu không được ghi); đừng nuốt lỗi của service ở controller;
  - `POST` nên trả thân nhỏ: phản hồi được đệm trong bộ nhớ và lưu nguyên vào `plt.idempotency_record` 24 giờ; xuất file và tìm kiếm phức tạp dùng `GET`, không dùng `POST`.
- **ETag theo `version` của gốc aggregate:** `ETags.of` lấy `version` của thực thể gốc, nên đổi một dòng con (dòng chứng từ…) mà không tăng `version` của gốc thì ETag đứng yên và `If-Match` cũ vẫn khớp, hai người sửa dòng con ghi đè nhau mà không có 409. Sửa dòng con phải tăng `version` của gốc. Với bảng chứng từ (trigger của bảng dòng lấy khóa chia sẻ trên đầu chứng từ) cách tăng là nạp gốc bằng `@Lock(PESSIMISTIC_FORCE_INCREMENT)` **trước** khi đụng dòng, **không** phải `OPTIMISTIC_FORCE_INCREMENT`: khóa lạc quan tăng `version` lúc commit, sau khi hai người sửa dòng đã cùng giữ khóa chia sẻ, rồi chờ nhau và PostgreSQL báo deadlock `40P01` (ra 503 `MEP-API-BUSY`) thay vì 409. Nạp bằng khóa pessimistic này đã tăng `version` của gốc một lần, nên so `If-Match` với `ETags.requireVersion(gốc, ifMatchVersion + 1)`; so với `ifMatchVersion` thì mọi lần sửa dòng đều ra 409. Với aggregate không có trigger dòng kiểu đó, `OPTIMISTIC_FORCE_INCREMENT` hoặc cập nhật chính gốc vẫn dùng được.
- **`Idempotency-Key` đọc body trước controller:** `multipart/form-data` (`getParts()`) và form urlencoded không dùng được ở `POST /api/**` của người dùng, file lớn hơn 1 MiB bị 413. Giai đoạn có upload đầu tiên phải xử lý riêng và ghi ADR mới.
- **Bản ghi `Idempotency-Key` quá hạn do job dọn:** `IdempotencyPurgeJob` (profile `worker`, cron `mep.jobs.idempotency-purge.cron`) xóa `plt.idempotency_record` quá `expires_at`; chạy lõi ở production thì phải có ít nhất một bản core-worker, nếu không bảng phình dần (bản ghi quá hạn vẫn được coi như chưa có). Ba job dọn còn lại: `outbox-purge`, `change-feed-purge`, `job-run-purge`.
- **Volume dev thiếu role `mep_cross_tenant`:** volume PostgreSQL tạo trước M5 chưa có role này, nên migration `V202611241000` dừng với "Thiếu role mep_cross_tenant: chạy infra/db/init/03-cross-tenant.sql". Không cần `down -v`: chạy tay script đó (lệnh ở mục Lệnh, chạy lại không lỗi).
- **Profile `worker` tắt Flyway:** `application-worker.yml` đặt `spring.flyway.enabled=false` (chỉ `api` migrate). Test chạy `api,worker` trong một context phải bật lại (`@MepWorkerIntegrationTest` làm sẵn); chạy riêng profile `worker` trên database trống thì thiếu bảng.
- **Sự kiện outbox `FAILED` không tự chạy lại:** sau `mep.outbox.max-attempts` (10) lần thất bại sự kiện thành `FAILED` và chờ người xử lý; chưa có công cụ đặt lại (làm ở GĐ 1, trước handler kế toán đầu tiên). Theo dõi bằng metric `mep.outbox.events` và `mep.outbox.pending.oldest.age`.
- **`GET /api/updates` trả `reset`:** khi `since` đã bị job `change-feed-purge` dọn (giữ 24 giờ) hoặc ở tương lai, `reset=true` kèm `version` hiện tại và không có thay đổi: giao diện tải lại toàn bộ rồi hỏi tiếp với `version` đó. Transaction có gọi `notifyChange` mở quá 24 giờ làm người đọc sót thay đổi; transaction của cùng tenant có `notifyChange` xếp hàng ở lúc commit.
- **Đổi tenant giữa transaction bị chặn:** `TenantConsistencyListener` ném `IllegalStateException` khi một `TenantEntity` được nạp, thêm, sửa hoặc xóa mà `tenantId` của nó khác `TenantContext` lúc đó (database vẫn ở tenant cũ nên RLS không tự báo); muốn làm việc cho tenant khác thì mở transaction mới trong phạm vi mới (qua `WorkerScope`).
- **`@Lob` trên PostgreSQL ánh xạ sang `oid`**, không phải `bytea`: cột `bytea` khai thuộc tính `byte[]` thường, không gắn `@Lob`.
- **springdoc 3 kéo Jackson 2 vào classpath chạy thật** (`com.fasterxml.jackson.core:jackson-databind`, `jackson-dataformat-yaml`, `jackson-datatype-jsr310`) cạnh Jackson 3 (`tools.jackson`) của Spring Boot 4. Code của lõi chỉ dùng `tools.jackson.*`: import nhầm `com.fasterxml.jackson.databind` vẫn biên dịch được nhưng mapper đó không có cấu hình ở `JacksonConfiguration`.
- **`/v3/api-docs` chỉ có ở profile `dev`** (và trong test của OpenAPI): chạy `--spring.profiles.active=api` thì 404. Muốn xem tài liệu ở máy dev, chạy `api,dev`.
- **Test `POST` phải có `Idempotency-Key`:** dùng `ApiRequests.postJson(uri, json)` (`vn.mep.testsupport.web`), không tự `post(uri)`; `POST` không có khóa bị 400 `MEP-API-IDEMPOTENCY-KEY-INVALID`. Gửi lại cùng khóa thì `postJson(uri, json, key)`; đừng thêm `.header("Idempotency-Key", …)` sau `postJson` (hai giá trị khóa bị 400).
- **core-worker khởi động sau core-api trên database mới:** cả hai profile chạy Hibernate với `ddl-auto: validate` (đặt ở `application.yml` dùng chung), còn Flyway chỉ chạy ở profile `api`. Khi đã có thực thể, worker khởi động trước khi core-api migrate xong sẽ báo thiếu bảng hoặc cột.
- **Vòng phụ thuộc với accounting:** accounting phụ thuộc `events` của sales, purchasing, inventory, manufacturing, hr, finance, nên các module này **không được gọi `AccountingApi`** — Spring Modulith coi là vòng. Khi cần dữ liệu kế toán (ví dụ dư nợ để kiểm tra hạn mức), dùng đảo phụ thuộc (module nghiệp vụ khai báo interface trong API của mình, accounting cài đặt) và ghi ADR — xem hệ quả của ADR 0003.
- **`vn.mep.contracts` nằm dưới `vn.mep`:** vì vậy lõi đặt `spring.modulith.detection-strategy: explicitly-annotated`; gói cấp 1 nào trong `mep-core` thiếu `@ApplicationModule` sẽ làm test fail.
- **JDK:** máy dev mặc định JDK 8; build bằng JDK 21. Quên đổi thì Maven chết ngay với `Unrecognized option: --add-exports` (từ `.mvn/jvm.config`), chưa tới enforcer.
- **Biên dịch tăng dần:** sau khi đổi cấu hình biên dịch (`pom.xml`, `.mvn/jvm.config`), chạy `clean` — biên dịch tăng dần có thể báo "Nothing to compile" và bỏ qua NullAway/Error Prone.
- **Spring Boot:** giữ nhánh 4.1.x (hỗ trợ mã nguồn mở đến 07/2027); nâng nhánh có kế hoạch mỗi năm, cùng bộ test đầy đủ.

## Quy ước

- Tên lớp, bảng, cột, API bằng tiếng Anh theo `docs/thuat-ngu.md`; tài liệu, Javadoc, comment và thông điệp cho người dùng bằng tiếng Việt.
- groupId và gói gốc: `vn.mep`.
- Đổi quyết định kiến trúc → thêm ADR từ `docs/adr/0000-template.md`.
- Sửa đặc tả → sửa cả `docs/spec` và file docx gốc.
