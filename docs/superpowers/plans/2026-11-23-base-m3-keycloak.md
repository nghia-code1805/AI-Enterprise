# Base M3 · Danh tính và bảo mật (Keycloak) — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Lõi chỉ nhận request có JWT do Keycloak (realm `mep`) cấp cho audience `mep-core`; tenant và người dùng lấy từ claim (không bao giờ từ request) và được đặt vào `TenantContext` cho cả request; quyền nghiệp vụ nạp ở lõi (bản đọc cấu hình, có cache) và kiểm ở tầng service; có `GET /api/me`; gateway gọi lõi bằng token client credentials.

**Architecture:** Keycloak chỉ xác thực. `JwtDecoder` của lõi kiểm chữ ký (JWKS), issuer, audience `mep-core`, thời hạn theo bean `Clock`. Bộ chuyển `Jwt → MepAuthenticationToken` đọc `sub`/`tenant_id`, nạp quyền qua SPI `PermissionResolver` (bọc cache Caffeine) bên trong `TenantContext.callAs`. Filter `TenantContextFilter` đứng sau `BearerTokenAuthenticationFilter`, bọc phần còn lại của chain trong `TenantContext.runAs`, nên transaction (M2) đặt `app.tenant_id` theo token. Token client credentials (không có `tenant_id`) thành `ServiceClient`, không có tenant — mọi truy cập DB của nó thấy 0 dòng (đóng mặc định).

**Tech Stack:** Java 21, Spring Boot 4.1.3 (Spring Security 7, OAuth2 Resource Server, OAuth2 Client), Caffeine, Keycloak 26.x, PostgreSQL 17, Testcontainers (`GenericContainer` cho Keycloak), spring-security-test, MockMvc, ArchUnit, JUnit 5 + AssertJ.

**Spec:** `docs/superpowers/specs/2026-11-22-base-be-fe-design.md` (mục "M3 · Danh tính và bảo mật (Keycloak)" và dòng quyết định Keycloak — số ADR thực tế là **0013** vì 0009–0012 đã dùng); đặc tả `docs/spec/10-phan-quyen.md` (10.1 mô hình quyền, 10.2 vai trò mẫu), `docs/spec/09-kien-truc.md` (9.2); ADR 0004, 0011, 0012. Việc hoãn từ M2 (review cuối): kiểm role DB lúc khởi động, rule giới hạn chỗ gọi `TenantContext.callAs/runAs`, reset trạng thái test, các test/Javadoc nhỏ.

## Global Constraints

- Build bằng JDK 21: `$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.12.1'; $env:Path = "$env:JAVA_HOME\bin;$env:Path"` (PowerShell) hoặc `export JAVA_HOME='/c/Program Files/Java/jdk-21.0.12.1'; export PATH="$JAVA_HOME/bin:$PATH"` (bash). Lệnh: `./mvnw -B verify` (cần Docker), `./mvnw -B verify -DskipITs`, chạy riêng một module thì `-pl <module> -am`. `./mvnw spotless:apply` trước mỗi commit. Đổi `pom.xml` thì chạy `clean`.
- Tên lớp, bảng, cột, phương thức test, mã quyền bằng tiếng Anh; Javadoc, comment, thông điệp lỗi bằng tiếng Việt có dấu.
- Mọi package mới (main và test) có `package-info.java` gắn `@NullMarked`; giá trị có thể null ghi `org.jspecify.annotations.Nullable`.
- Tenant và người dùng **chỉ** lấy từ claim của JWT đã kiểm chứng (`tenant_id`, `sub`); không bao giờ từ path, query, header, cookie hay body. `sub` và `tenant_id` phải là UUID.
- Keycloak 26.x (tag `quay.io/keycloak/keycloak:26.<n>` mới nhất kéo được, ghi literal ở compose và `MepKeycloak`, mỗi chỗ comment trỏ chỗ kia); realm `mep`; cổng dev `${KEYCLOAK_PORT:-8280}`; database `keycloak` (role `keycloak`) trên cùng PostgreSQL dev.
- Audience bắt buộc: `mep-core`. Issuer: `${MEP_OIDC_ISSUER:http://localhost:8280/realms/mep}` (khóa `spring.security.oauth2.resourceserver.jwt.issuer-uri`). Origin FE: `${MEP_WEB_ORIGIN:http://localhost:4200}`.
- Mã quyền dạng `<module>.<chức năng>:<hành động>` (mục 10.1), ví dụ `sales.order:approve`. Hành động: `read`, `create`, `update`, `approve`, `cancel`, `export`, `manage`.
- Controller REST gắn `@Profile("api")`; lớp mẫu (controller/service) chỉ có ở test.
- Không gọi `LocalDate.now()`/`Instant.now()` không tham số; dùng bean `Clock`. Không `double`/`float`.
- Test cần Docker đặt tên `*IT` và gắn `@MepIntegrationTest`; unit test đặt `*Test`.
- Mật khẩu, secret trong realm và yml chỉ dành cho dev/test (giống quy ước role DB); comment ghi rõ.
- Commit sau mỗi task, message tiếng Việt dạng `feat(m3): …`/`test(m3): …`/`docs(m3): …`, dòng cuối `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Không `--no-verify`, không `--amend`, không push.
- Ghi file bằng đường dẫn tuyệt đối dưới `C:\Users\ADMIN\Documents\java\claude\Enterprise`.
- Không chạm volume dev của người dùng (`docker compose down -v` trên project `mep` là mất dữ liệu): kiểm đường compose bằng project riêng (`-p mep-m3check`) với cổng khác.

## Review Focus

- Người dùng tự sửa `tenant_id` của mình qua Account Console/Account REST API của Keycloak → không đổi được (thuộc tính chỉ admin sửa) → Task 2, `userCannotChangeOwnTenantId`.
- Token ký đúng nhưng không dành cho lõi (thiếu audience `mep-core`, ví dụ token của client `admin-cli` có sẵn trong realm) hoặc issuer khác, hoặc hết hạn → 401 → Task 3 `MepJwtValidatorsTest`; Task 5 `tokenWithoutCoreAudienceIsRejected`.
- Claim `tenant_id` rỗng, không phải UUID, hoặc `sub` không phải UUID, hoặc thiếu `tenant_id` mà `azp` không phải client dịch vụ đã khai → 401 (không 500, không chạy thiếu tenant) → Task 3, `MepJwtAuthenticationConverterTest`.
- Client gửi tenant lên (query `tenantId`, header `X-Tenant-Id`, field `tenantId` trong body JSON) → bị bỏ qua, dữ liệu theo tenant của token → Task 4, `clientSuppliedTenantIsIgnored`.
- Quyền thay đổi: cache theo khóa (tenant, người dùng) không lẫn giữa tenant; hết TTL thì nạp lại → Task 4, `CachingPermissionResolverTest`.

## Cấu trúc file

| File | Trách nhiệm |
|---|---|
| `infra/db/init/02-keycloak.sql` | Role và database `keycloak` (chạy một lần khi volume trống) |
| `infra/keycloak/realm-mep.json` | Realm dạng code: user profile, client, mapper, người dùng mẫu |
| `docker-compose.yml` | Thêm service `keycloak` |
| `docs/adr/0013-keycloak-xac-thuc-quyen-o-loi.md` | Quyết định Keycloak |
| `vn/mep/platform/kernel/CurrentUser.java`, `PermissionGrant.java` | Người dùng đăng nhập và một quyền (kèm phạm vi) — dùng chung |
| `vn/mep/platform/internal/security/` | `SecurityConfiguration`, `MepSecurityProperties`, `MepJwtValidators`, `MepJwtAuthenticationConverter`, `MepAuthenticationToken`, `ServiceClient`, `TenantContextFilter`, `PermissionResolver`, `StaticPermissionResolver`, `CachingPermissionResolver` |
| `vn/mep/platform/internal/security/web/MeController.java` | `GET /api/me` |
| `vn/mep/platform/internal/persistence/DatabaseRoleGuard.java` | Từ chối khởi động khi role DB bỏ qua được RLS |
| `mep-contracts/.../vn/mep/contracts/security/` | `MeResponse`, `PrincipalKind`, `GrantResponse` |
| `mep-core/src/main/resources/application-dev.yml` | Quyền tĩnh cho người dùng mẫu (chỉ máy dev) |
| `mep-integration/.../vn/mep/integration/core/` | `CoreApiClient`, `CoreApiClientConfiguration`, `GatewaySecurityConfiguration` |
| test `vn/mep/testsupport/security/` | `WithMepUser`, `WithMepUserSecurityContextFactory`, `MepKeycloak` |
| test `vn/mep/testsupport/sample/` | `SampleDocumentService`, `SampleDocumentController`, `TenantProbeController` (chỉ test) |

---

### Task 1: Gia cố nền tenant và DB (việc hoãn từ M2)

**Files:**
- Create: `mep-core/src/main/java/vn/mep/platform/internal/persistence/DatabaseRoleGuard.java`, test `mep-core/src/test/java/vn/mep/platform/internal/persistence/DatabaseRoleGuardIT.java`
- Modify: `mep-core/src/test/java/vn/mep/MepArchitectureRules.java`, `ArchitectureRulesTest.java`, `archfixtures/ArchFixtures.java`
- Modify: `testsupport/MepIntegrationTest.java`, `testsupport/MutableClock.java`; create `testsupport/MepTestStateReset.java`
- Modify: `DatabaseRolesIT.java`, `platform/BaseEntityIT.java`, `platform/TransactionSessionSettingsIT.java`; create `platform/internal/persistence/TenantSessionJpaDialectTest.java`
- Modify (Javadoc): `kernel/BaseEntity.java`, `internal/persistence/TenantSessionJpaDialect.java` (~dòng 27–28), `internal/persistence/PersistenceConfiguration.java` (~dòng 26)

**Interfaces:**
- Produces: `DatabaseRoleGuard(JdbcClient jdbc)` với `public void verify()` (ném `IllegalStateException`), là bean `SmartInitializingSingleton` gọi `verify()` lúc khởi động ở mọi profile; rule `MepArchitectureRules.TENANT_SCOPE_ONLY_IN_ENTRY_POINTS` (thêm vào `ALL`); `MutableClock.reset()`; extension `MepTestStateReset` gắn sẵn trong `@MepIntegrationTest`.

- [ ] **Step 1: Test đỏ cho `DatabaseRoleGuard`** — `DatabaseRoleGuardIT`: `guardAcceptsApplicationRole` (guard dựng trên `mep_app` → `verify()` không ném); `guardRejectsSuperuser` (guard dựng trên superuser của container Testcontainers — user/mật khẩu mặc định `test`/`test`, lấy qua `MepPostgres` → `verify()` ném `IllegalStateException`, thông điệp chứa tên role và chữ `BYPASSRLS`). Truy vấn: `select rolsuper or rolbypassrls from pg_roles where rolname = current_user`. Thông điệp: `"Role database '%s' là superuser hoặc có BYPASSRLS: Row-Level Security bị bỏ qua, từ chối khởi động (ADR 0011)."`.
- [ ] **Step 2: Cài `DatabaseRoleGuard`**, chạy IT → xanh; toàn bộ IT hiện có vẫn xanh (ứng dụng test chạy bằng `mep_app`).
- [ ] **Step 3: Rule `TENANT_SCOPE_ONLY_IN_ENTRY_POINTS`** — không lớp nào được truy cập (gọi hoặc tham chiếu method) `TenantContext.callAs`/`runAs`, trừ: chính `TenantContext`; lớp trong gói `vn.mep.platform.internal.security..`; lớp gắn (kể cả meta) `@Profile` có giá trị `"worker"`. `because`: tenant của request chỉ do filter bảo mật đặt từ JWT, job worker tự mở phạm vi; code khác đổi tenant là cách vượt cách ly (ADR 0011; review cuối M2). Fixture vi phạm: service gọi `TenantContext.runAs(UUID.fromString(header), …)`; service dùng `TenantContext::callAs` dạng method reference. Fixture hợp lệ: job `@Profile("worker")` gọi `runAs`; lớp `vn.mep.platform.internal.security.fixture.SecurityEntryPointFixture` (đặt trong **test sources**, có `package-info` `@NullMarked`) gọi `runAs` — test import đích danh lớp này. Chạy thấy đỏ, sửa rule, xanh; `productionCodeFollowsEveryRule` xanh.
- [ ] **Step 4: Reset trạng thái test** — `MutableClock` nhớ thời điểm khởi tạo, thêm `reset()`; `MepTestStateReset implements BeforeEachCallback` lấy `MutableClock` từ `SpringExtension.getApplicationContext(context)` gọi `reset()` và gọi `SqlCounter.reset()`; thêm `@ExtendWith(MepTestStateReset.class)` vào `@MepIntegrationTest`. Test: `MutableClockTest.resetReturnsToInitialInstant`.
- [ ] **Step 5: Test còn thiếu từ M2**
  - `DatabaseRolesIT.everyRoleIsNeitherSuperuserNorBypassRls`: cả `mep_owner`, `mep_app`, `mep_readonly` có `rolsuper = false` và `rolbypassrls = false`.
  - `BaseEntityIT.updatedByChangesWhenAnotherUserUpdates`: tạo bằng `USER_A`, sửa dưới cùng tenant bằng người dùng khác → `createdBy = USER_A`, `updatedBy` = người dùng mới, `updatedAt` theo `MutableClock` đã tiến.
  - `TransactionSessionSettingsIT.tenantIdComesFromTenantContext`: đọc `pg_backend_pid()` và `current_setting('app.tenant_id', true)` trong **một** câu SQL ở lần mượn kết nối sau (như `settingsRevertAfterCommit`).
  - `TenantSessionJpaDialectTest.setConfigFailureIsNotSwallowed` (unit, Mockito): `EntityManager.unwrap(Session.class)` trả `Session` mà công việc JDBC ném `HibernateException` → `beginTransaction(...)` ném lại (kiểu do code hiện tại quyết định, khẳng định đúng kiểu đó), không nuốt.
- [ ] **Step 6: Javadoc** — `BaseEntity`: `hashCode()` trên proxy tách rời chưa nạp cũng làm Hibernate nạp proxy (cùng hạn chế với `proxy.equals`); `TenantSessionJpaDialect`, `PersistenceConfiguration`: ngoài transaction thì đọc/sửa/xóa thấy 0 dòng, `insert` bị từ chối `42501`.
- [ ] **Step 7:** `./mvnw -B clean verify` → xanh. Spotless, commit `feat(m3): gia cố nền tenant — kiểm role DB lúc khởi động, giới hạn chỗ đổi tenant, reset trạng thái test`.

---

### Task 2: Keycloak dev — realm dạng code, compose, ADR 0013

**Files:**
- Create: `infra/db/init/02-keycloak.sql`, `infra/keycloak/realm-mep.json`, `docs/adr/0013-keycloak-xac-thuc-quyen-o-loi.md`
- Modify: `docker-compose.yml`, `docs/README.md` (bảng ADR)
- Create test: `mep-core/src/test/java/vn/mep/testsupport/security/MepKeycloak.java`, `mep-core/src/test/java/vn/mep/testsupport/security/KeycloakRealmIT.java` (+ `package-info`)

**Interfaces:**
- Produces: hằng số người dùng mẫu (dùng ở Task 4–5, 7): tenant A `0193a000-0000-7000-8000-00000000000a`, tenant B `0193a000-0000-7000-8000-00000000000b` (trùng `TenantFixtures.TENANT_A/B`). Người dùng (`username` / `id` = `sub`; mật khẩu = username):

  | username | id | tenant | vai trò mục 10.2 |
  |---|---|---|---|
  | `admin.a` | `0193a000-0000-7000-8000-0000000000a0` | A | Quản trị doanh nghiệp |
  | `sales.a` | `0193a000-0000-7000-8000-0000000000a1` (= `TenantFixtures.USER_A`) | A | Nhân viên bán hàng |
  | `salesmgr.a` | `0193a000-0000-7000-8000-0000000000a2` | A | Trưởng phòng kinh doanh |
  | `accountant.a` | `0193a000-0000-7000-8000-0000000000a3` | A | Kế toán viên |
  | `chief.a` | `0193a000-0000-7000-8000-0000000000a4` | A | Kế toán trưởng |
  | `admin.b` | `0193a000-0000-7000-8000-0000000000b0` | B | Quản trị doanh nghiệp |
  | `sales.b` | `0193a000-0000-7000-8000-0000000000b1` (= `TenantFixtures.USER_B`) | B | Nhân viên bán hàng |

- Produces: clients `mep-web` (public, standard flow, PKCE `S256`, redirect `http://localhost:4200/*`, web origin `http://localhost:4200`, không direct grants), `mep-integration` (confidential, chỉ service account, secret `mep-integration-dev-secret`), `mep-dev-cli` (public, **chỉ** direct access grants — dùng cho curl và test; comment dev/test only). Cả ba có audience mapper `mep-core` (access token); `mep-web` và `mep-dev-cli` có mapper thuộc tính người dùng `tenant_id` → claim `tenant_id` (access token, ID token, userinfo). `MepKeycloak.issuer(): String`, `MepKeycloak.passwordToken(String username): String` (qua `mep-dev-cli`), `MepKeycloak.clientCredentialsToken(): String` (qua `mep-integration`), `MepKeycloak.adminCliToken(String username): String` (client `admin-cli` có sẵn, không có audience `mep-core`).

- [ ] **Step 1: `02-keycloak.sql`** — tạo role `keycloak` (login, mật khẩu `keycloak`, `nosuperuser nobypassrls`) và database `keycloak` owner `keycloak`, chạy lại không lỗi (`create database` không chạy được trong `do $$`: dùng `select … where not exists … \gexec` của psql). Comment tiếng Việt như `01-roles.sql`.
- [ ] **Step 2: `realm-mep.json`** — realm `mep`, `bruteForceProtected: true`, `revokeRefreshToken: true`, `refreshTokenMaxReuse: 0`, `accessTokenLifespan: 300`. **User profile** khai thuộc tính `tenant_id` (bắt buộc với người dùng, validator pattern UUID chữ thường, quyền `view: ["admin","user"]`, `edit: ["admin"]`) — Keycloak 24+ tắt thuộc tính không khai báo, thiếu bước này thì claim rỗng. Không khai `clientScopes` (để Keycloak tự tạo scope mặc định, gồm `basic` mang `sub`). Ba client và bảy người dùng theo Interfaces; người dùng `enabled`, `emailVerified`, không `requiredActions`.
- [ ] **Step 3: compose** — service `keycloak`: image Keycloak 26.x, `command: start-dev --import-realm`, env `KC_DB=postgres`, `KC_DB_URL=jdbc:postgresql://postgres:5432/keycloak`, `KC_DB_USERNAME/PASSWORD=keycloak`, `KC_BOOTSTRAP_ADMIN_USERNAME/PASSWORD=admin` (dev), `KC_HEALTH_ENABLED=true`; cổng `${KEYCLOAK_PORT:-8280}:8080`; volume `./infra/keycloak:/opt/keycloak/data/import:ro`; `depends_on: postgres: condition: service_healthy`. Comment: realm chỉ import khi chưa có (sửa realm thì xóa realm hoặc làm mới volume); `02-keycloak.sql` chỉ chạy khi volume trống.
- [ ] **Step 4: `MepKeycloak`** — container `GenericContainer` dùng chung cả lượt chạy (singleton static như `MepPostgres`, không cần thư viện ngoài), `start-dev --import-realm`, chép `infra/keycloak/realm-mep.json` vào `/opt/keycloak/data/import/`, `KC_HEALTH_ENABLED=true`, chờ `GET /health/ready` trên cổng quản trị 9000 trả 200. Issuer = `http://<host>:<cổng 8080 đã map>/realms/mep`. Lấy token bằng `RestClient` (form `grant_type=password` / `client_credentials`).
- [ ] **Step 5: `KeycloakRealmIT`** (gắn `@Testcontainers(disabledWithoutDocker = true)`, không cần Spring): 
  - `userTokenCarriesTenantAndUuidSubject`: token `sales.a` có `tenant_id` = tenant A, `sub` = `…a1`, `aud` chứa `mep-core`, `azp` = `mep-dev-cli`.
  - `serviceTokenHasNoTenant`: token client credentials của `mep-integration` không có `tenant_id`, `azp` = `mep-integration`, `aud` chứa `mep-core`.
  - `adminCliTokenLacksCoreAudience`: token `admin-cli` của `sales.a` không có `mep-core` trong `aud`.
  - `userCannotChangeOwnTenantId`: `sales.a` gọi Account REST API (`POST {issuer}/account` với `attributes.tenant_id` = tenant B, token của `sales.a`) → lỗi hoặc bị bỏ qua; đọc lại bằng admin API (`KC_BOOTSTRAP_ADMIN_*`) → `tenant_id` vẫn là tenant A. (Account API cần token có audience `account`: lấy token `sales.a` qua `mep-dev-cli` có scope phù hợp, hoặc ghi rõ cách đã dùng trong report.)
  Giải mã payload JWT bằng Base64URL + Jackson trong test (không kiểm chữ ký ở đây).
- [ ] **Step 6: ADR 0013** theo `0000-template.md` ("Đã chấp nhận", 2026-11-23): Keycloak 26.x một realm `mep`; **Keycloak chỉ xác thực**, quyền nghiệp vụ và phạm vi đơn vị ở lõi (mục 10.1; base: bản đọc cấu hình, GĐ 0: bảng `plt`); claim `tenant_id` từ thuộc tính người dùng chỉ admin sửa; audience `mep-core`; ba client và vì sao có `mep-dev-cli`; token dịch vụ không có tenant (đóng mặc định); lệch mục 9.2 (đặc tả ghi JWT tự cấp, "sau thay bằng Keycloak") — sửa đặc tả và docx ở M8; điểm mở: gateway gọi lõi thay mặt một tenant (token exchange hay hàm `SECURITY DEFINER` theo mã job) chốt khi làm tích hợp. Thêm dòng vào bảng ADR của `docs/README.md`.
- [ ] **Step 7:** `./mvnw -B -pl mep-core -am verify -DskipUTs -Dit.test=KeycloakRealmIT -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false` → 4 test xanh. `docker compose config` hợp lệ. Spotless, commit `feat(m3): Keycloak dev — realm mep dạng code, database keycloak, ADR 0013`.

---

### Task 3: Xác thực JWT, ngữ cảnh tenant theo request, bảo vệ web

**Files:**
- Modify: `mep-core/pom.xml` — `spring-boot-starter-security`, `spring-boot-starter-oauth2-resource-server`; test: `spring-boot-starter-security-test` (Boot 4.1 không có thì `org.springframework.security:spring-security-test`), và starter/module test MockMvc nếu Boot 4.1 tách riêng (phiên bản do Boot quản lý)
- Create: `vn/mep/platform/kernel/CurrentUser.java`, `PermissionGrant.java`; `vn/mep/platform/internal/security/*` (trừ `CachingPermissionResolver`, `web/`) + `package-info`
- Modify: `mep-core/src/main/resources/application.yml`
- Create test: `testsupport/security/WithMepUser.java`, `WithMepUserSecurityContextFactory.java`; `testsupport/sample/TenantProbeController.java`; `platform/internal/security/MepJwtValidatorsTest.java`, `MepJwtAuthenticationConverterTest.java`, `StaticPermissionResolverTest.java`; `platform/SecurityWebIT.java`

**Interfaces:**
- Consumes: `TenantContext.callAs/runAs` (M2), rule Task 1 (gói `internal.security` được phép gọi).
- Produces:
  - `record PermissionGrant(String permission, @Nullable UUID orgUnitId)` — `orgUnitId` null = toàn tenant.
  - `record CurrentUser(UUID userId, UUID tenantId, String username, String displayName, Set<PermissionGrant> grants)` với `boolean hasPermission(String permission)`, `static Optional<CurrentUser> current()` (đọc principal của `SecurityContextHolder`), `static CurrentUser require()` (ném `IllegalStateException` tiếng Việt).
  - `record ServiceClient(String clientId, Set<String> permissions)`.
  - `public final class MepAuthenticationToken extends AbstractAuthenticationToken` — principal là `CurrentUser` hoặc `ServiceClient`; authorities = tên quyền (`SimpleGrantedAuthority`); constructor công khai (test dùng).
  - `interface PermissionResolver { Set<PermissionGrant> grantsOf(UUID tenantId, UUID userId); }` — SPI nội bộ platform (GĐ 0 cài bằng bảng `plt`).
  - `StaticPermissionResolver(MepSecurityProperties)` đọc `mep.security.static-grants` (map `userId → List<String>` tên quyền; grant có `orgUnitId` null).
  - `@ConfigurationProperties("mep.security") record MepSecurityProperties(String audience /* mep-core */, List<String> corsAllowedOrigins, Duration permissionCacheTtl /* 60s */, Map<UUID, List<String>> staticGrants, Map<String, List<String>> serviceClients)`; `application.yml`: `service-clients.mep-integration: [integration.callback:write]`, `cors-allowed-origins: ${MEP_WEB_ORIGIN:http://localhost:4200}`.
  - `MepJwtValidators.of(String issuer, String audience, Clock clock): OAuth2TokenValidator<Jwt>` (issuer đúng, `aud` chứa audience, thời hạn với lệch đồng hồ 30s theo `clock`); bean `JwtDecoder` = `NimbusJwtDecoder.withJwkSetUri(issuer + "/protocol/openid-connect/certs")` + validator này (không gọi Keycloak lúc khởi động).
  - `MepJwtAuthenticationConverter implements Converter<Jwt, MepAuthenticationToken>`.
  - `@WithMepUser(String tenant = "0193a000-0000-7000-8000-00000000000a", String user = "0193a000-0000-7000-8000-0000000000a1", String username = "sales.a", String[] permissions = {})` (giá trị mặc định là chuỗi của `TenantFixtures.TENANT_A`/`USER_A` vì thuộc tính annotation phải là hằng) → `MepAuthenticationToken` với `CurrentUser` (không qua resolver).
  - `TenantProbeController` (test, `@TestComponent @RestController @Profile("api")`, nạp bằng `@Import`): `GET /api/test/tenant-probe` nhận cả `@RequestParam(required=false) tenantId` và header `X-Tenant-Id` nhưng trả `{"tenantId": TenantContext.currentTenantId(), "userId": …}`.

- [ ] **Step 1: Unit test đỏ**
  - `MepJwtValidatorsTest` (token dựng bằng `Jwt.withTokenValue(...)`, `Clock` cố định): đúng issuer + aud + còn hạn → hợp lệ; issuer khác → lỗi; `aud` không chứa `mep-core` → lỗi; hết hạn quá 30s → lỗi; hết hạn trong 30s → hợp lệ.
  - `MepJwtAuthenticationConverterTest`: claim đủ → principal `CurrentUser` (userId = `sub`, tenantId = `tenant_id`, username = `preferred_username`, displayName = `name`, rơi về username), authorities = quyền resolver trả; resolver được gọi **trong** `TenantContext` của tenant/người dùng đó (resolver giả ghi lại `TenantContext.currentTenantId()`); `tenant_id` rỗng / không phải UUID → `InvalidBearerTokenException`; `sub` không phải UUID → `InvalidBearerTokenException`; không `tenant_id`, `azp` = `mep-integration` → `ServiceClient` với quyền `integration.callback:write`; không `tenant_id`, `azp` lạ → `InvalidBearerTokenException`.
  - `StaticPermissionResolverTest`: người dùng có cấu hình → đúng tập grant (orgUnitId null); không có → tập rỗng.
- [ ] **Step 2: Cài kernel `CurrentUser`/`PermissionGrant` và các lớp `internal.security`** theo Interfaces; xanh.
- [ ] **Step 3: IT đỏ `SecurityWebIT`** (`@MepIntegrationTest @AutoConfigureMockMvc @Import(TenantProbeController.class)`):
  - `requestWithoutTokenIsUnauthorized`: `GET /api/test/tenant-probe` không token → 401, header `WWW-Authenticate` bắt đầu `Bearer`.
  - `@WithMepUser` `filterPutsTokenTenantIntoTenantContext`: gọi probe kèm `?tenantId=<B>` và `X-Tenant-Id: <B>` → body có `tenantId` = A, `userId` = USER_A.
  - `healthIsPublic`: `GET /actuator/health` không token → 200.
  - `prometheusNeedsActuatorPermission`: không token → 401; `@WithMepUser` không quyền → 403; `@WithMepUser(permissions = "platform.actuator:read")` → 200.
  - `securityHeadersArePresent` (trên probe, có `@WithMepUser`): `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'`, `Cache-Control` chứa `no-store`.
  - `corsPreflightFromWebOriginIsAllowed`: `OPTIONS /api/test/tenant-probe` với `Origin: http://localhost:4200`, `Access-Control-Request-Method: POST`, `Access-Control-Request-Headers: authorization,idempotency-key,if-match` → 200, `Access-Control-Allow-Origin: http://localhost:4200`; origin `http://evil.example` → 403.
  - `unknownPathIsDenied`: `@WithMepUser` gọi `GET /internal/anything` → 403.
- [ ] **Step 4: `SecurityConfiguration`** — `@EnableWebSecurity`, `@EnableMethodSecurity`; một `SecurityFilterChain`: stateless, tắt CSRF/form login/HTTP Basic; CORS từ `MepSecurityProperties` cho `/api/**` (method `GET, POST, PUT, PATCH, DELETE`; header `Authorization, Content-Type, Idempotency-Key, If-Match`; expose `ETag, Location`; `maxAge` 3600; không credentials); header như Step 3; quy tắc: `/actuator/health`, `/actuator/health/**` permitAll → `/actuator/**` `hasAuthority("platform.actuator:read")` → `/api/**` authenticated → còn lại `denyAll`; resource server JWT dùng `MepJwtAuthenticationConverter`; `TenantContextFilter` (`OncePerRequestFilter`) `addFilterAfter(…, BearerTokenAuthenticationFilter.class)` — principal `CurrentUser` thì bọc phần còn lại của chain trong `TenantContext.runAs(tenantId, userId, …)`, `ServiceClient` hoặc ẩn danh thì đi tiếp không đặt tenant. Cấu hình chung cho cả hai profile (worker chỉ có actuator).
- [ ] **Step 5:** `./mvnw -B clean verify` → xanh (mọi IT cũ không dùng HTTP nên không bị ảnh hưởng). Spotless, commit `feat(m3): xác thực JWT Keycloak, TenantContext theo token, bảo vệ web và actuator`.

---

### Task 4: Quyền có cache, kiểm ở tầng service, `GET /api/me`, cổng cách ly

**Files:**
- Modify: `mep-core/pom.xml` — `com.github.ben-manes.caffeine:caffeine` (phiên bản do Boot quản lý)
- Create: `vn/mep/platform/internal/security/CachingPermissionResolver.java`, `vn/mep/platform/internal/security/web/MeController.java` (+ `package-info`); `mep-contracts/src/main/java/vn/mep/contracts/security/{MeResponse,PrincipalKind,GrantResponse,package-info}.java`
- Create: `mep-core/src/main/resources/application-dev.yml`
- Create test: `platform/internal/security/CachingPermissionResolverTest.java`; `testsupport/sample/SampleDocumentService.java`, `SampleDocumentController.java`; `platform/AuthorizationGateIT.java`

**Interfaces:**
- Consumes: Task 3 (`PermissionResolver`, `MepAuthenticationToken`, `CurrentUser`, `ServiceClient`, `@WithMepUser`); bảng mẫu `tst.sample_document` và `SampleDocumentRepository` (M2).
- Produces:
  - `CachingPermissionResolver(PermissionResolver delegate, Duration ttl, Ticker ticker)` — Caffeine, khóa `(tenantId, userId)`, `expireAfterWrite(ttl)`, tối đa 10 000 mục; bean chính là bản cache bọc `StaticPermissionResolver`, `Ticker.systemTicker()` (đo khoảng thời gian, không phải giờ hệ thống).
  - `record MeResponse(PrincipalKind kind, String name, @Nullable UUID userId, @Nullable UUID tenantId, @Nullable String displayName, List<String> permissions, List<GrantResponse> grants)`; `enum PrincipalKind { USER, SERVICE }`; `record GrantResponse(String permission, @Nullable UUID orgUnitId)` — Java thuần trong `mep-contracts`. `permissions` sắp theo bảng chữ cái, không trùng. Với `ServiceClient`: `name` = clientId, các trường người dùng null, `grants` rỗng.
  - `GET /api/me` (`@Profile("api")`): trả `MeResponse` của principal hiện tại.
  - `application-dev.yml` (profile `dev`): `mep.security.static-grants` cho 7 người dùng Task 2 — `admin.a`/`admin.b`: `platform.user:manage`, `platform.actuator:read`; `sales.a`/`sales.b`: `sales.quote:create`, `sales.order:read`, `sales.order:create`; `salesmgr.a`: `sales.order:read`, `sales.order:approve`; `accountant.a`: `accounting.journal:read`, `accounting.journal:create`; `chief.a`: `accounting.journal:read`, `accounting.journal:approve`, `accounting.period:close`. Comment: chỉ máy dev, GĐ 0 thay bằng bảng `plt`.
  - Test: `SampleDocumentService` (`@TestComponent @Service`): `List<SampleDocument> list()` gắn `@PreAuthorize("hasAuthority('tst.sample:read')")`, `SampleDocument create(String code)` gắn `@PreAuthorize("hasAuthority('tst.sample:create')")`, cả hai `@Transactional`; `SampleDocumentController` (`@TestComponent @RestController @Profile("api")`): `GET /api/test/sample-documents`, `POST /api/test/sample-documents` nhận body JSON `{"code": …}` (bỏ qua mọi field khác) — **không** có tham số tenant.

- [ ] **Step 1: Unit test đỏ `CachingPermissionResolverTest`** (resolver giả đếm số lần gọi, `Ticker` giả): `cachesPerTenantAndUser` (gọi 2 lần cùng khóa → delegate 1 lần); `differentTenantsDoNotShareEntries` (cùng userId, tenant khác → delegate 2 lần, kết quả riêng); `reloadsAfterTtl` (tiến ticker quá TTL → gọi lại, thấy quyền mới).
- [ ] **Step 2: Cài `CachingPermissionResolver`**, đổi bean `PermissionResolver` thành bản cache; xanh.
- [ ] **Step 3: IT đỏ `AuthorizationGateIT`** (`@MepIntegrationTest @AutoConfigureMockMvc @Import({SampleDocumentService.class, SampleDocumentController.class})`; dữ liệu mẫu: mỗi tenant một dòng `tst.sample_document`, chèn bằng `TenantFixtures`):
  - `missingPermissionIsForbiddenAtServiceLayer`: `@WithMepUser` không quyền → `POST` → 403; gọi thẳng `SampleDocumentService.create` (không qua web) trong `TenantContext` tenant A → `AccessDeniedException`.
  - `tenantASeesOnlyItsOwnDocuments`: `@WithMepUser(tenant A, permissions = "tst.sample:read")` → `GET` chỉ có dòng của A.
  - `clientSuppliedTenantIsIgnored`: `@WithMepUser(tenant A, permissions = "tst.sample:create")` → `POST /api/test/sample-documents?tenantId=<B>` header `X-Tenant-Id: <B>` body `{"code":"X-1","tenantId":"<B>"}` → 2xx; đọc lại qua `SampleDocumentRepository` trong `TenantFixtures.asTenant(TENANT_A, …)` → có dòng `X-1`; trong `asTenant(TENANT_B, …)` → không có `X-1` (FORCE RLS áp cả `mep_owner`, nên không đọc vòng bằng owner).
  - `meReturnsCurrentUser`: `@WithMepUser(tenant A, user USER_A, username "sales.a", permissions = {"sales.order:read","sales.order:create"})` → `GET /api/me` JSON: `kind` = `USER`, `name` = `sales.a`, `userId`, `tenantId`, `permissions` = `["sales.order:create","sales.order:read"]`.
  - `meReturnsServiceClient`: SecurityContext là `MepAuthenticationToken` với `ServiceClient("mep-integration", {"integration.callback:write"})` → `kind` = `SERVICE`, `tenantId` null, `name` = `mep-integration`.
- [ ] **Step 4: Cài `MeController` và các record contracts**; xanh.
- [ ] **Step 5:** `./mvnw -B clean verify` → xanh. Spotless, commit `feat(m3): quyền có cache theo tenant, kiểm ở tầng service, GET /api/me`.

---

### Task 5: Đầu–cuối với Keycloak thật

**Files:**
- Create test: `mep-core/src/test/java/vn/mep/platform/KeycloakIT.java`

**Interfaces:**
- Consumes: `MepKeycloak` (Task 2), toàn bộ Task 3–4, `application-dev.yml`.

- [ ] **Step 1: Viết `KeycloakIT`** (`@MepIntegrationTest @AutoConfigureMockMvc @ActiveProfiles({"api","dev"}) @Import({SampleDocumentService.class, SampleDocumentController.class})`; `@DynamicPropertySource` đặt `spring.security.oauth2.resourceserver.jwt.issuer-uri` = `MepKeycloak.issuer()`), gửi token thật trong header `Authorization: Bearer …`:
  - `realUserTokenReachesApiMe`: token `sales.a` → `GET /api/me` → `kind` USER, `userId` `…a1`, `tenantId` A, `permissions` = `["sales.order:create","sales.order:read","sales.quote:create"]` (từ `application-dev.yml`).
  - `realTokenOfTenantBDoesNotSeeTenantAData`: cấp `tst.sample:read` cho `admin.b` qua `@TestPropertySource` (danh sách của `admin.b` bị thay hẳn — không đụng `sales.a` để test trên giữ đúng quyền dev); chèn một dòng cho mỗi tenant; token `admin.b` → `GET /api/test/sample-documents` chỉ có dòng của B.
  - `serviceTokenIsRecognisedWithoutTenant`: token client credentials `mep-integration` → `GET /api/me` → `kind` SERVICE, `tenantId` null.
  - `tokenWithoutCoreAudienceIsRejected`: token `admin-cli` của `sales.a` → `GET /api/me` → 401.
  - `garbageTokenIsRejected`: `Bearer abc.def.ghi` → 401.
- [ ] **Step 2:** chạy riêng `KeycloakIT` → 5 xanh; sửa nếu lệch (ví dụ issuer có/không dấu `/` cuối, cổng map). Spotless, commit `test(m3): đầu–cuối Keycloak thật — /api/me, cách ly tenant, audience`.

---

### Task 6: Gateway gọi lõi bằng client credentials

**Files:**
- Modify: `mep-integration/pom.xml` — `spring-boot-starter-oauth2-client` (kéo theo Spring Security); test: `spring-boot-starter-security-test` hoặc tương đương như Task 3
- Create: `mep-integration/src/main/java/vn/mep/integration/core/{CoreApiClient,CoreApiClientConfiguration,GatewaySecurityConfiguration,package-info}.java`
- Modify: `mep-integration/src/main/resources/application.yml`
- Create test: `mep-integration/src/test/java/vn/mep/integration/core/CoreApiClientTest.java`

**Interfaces:**
- Consumes: `MeResponse` (`mep-contracts`, Task 4).
- Produces: `CoreApiClient.me(): MeResponse` (`GET {mep.core.base-url}/api/me`); `RestClient` có `OAuth2ClientHttpRequestInterceptor` dùng registration `mep-core` (`client_credentials`, client `mep-integration`, secret `${MEP_GATEWAY_CLIENT_SECRET:mep-integration-dev-secret}`, `token-uri: ${MEP_OIDC_ISSUER:http://localhost:8280/realms/mep}/protocol/openid-connect/token` — **không** dùng `issuer-uri` để khởi động không gọi Keycloak); manager `AuthorizedClientServiceOAuth2AuthorizedClientManager` (chạy ngoài request) với principal cố định `mep-integration`; `mep.core.base-url: ${MEP_CORE_URL:http://localhost:8180}`. `GatewaySecurityConfiguration`: `/actuator/health/**` permitAll, còn lại `denyAll` (gateway chưa nhận request nghiệp vụ nào).

- [ ] **Step 1: Test đỏ `CoreApiClientTest`** — dựng `CoreApiClient` trên `RestClient.Builder` gắn `MockRestServiceServer` và `OAuth2AuthorizedClientManager` giả trả access token `test-token`: `meSendsBearerTokenAndParsesResponse` (request `GET http://core.test/api/me` có `Authorization: Bearer test-token`; JSON `{"kind":"SERVICE","name":"mep-integration","permissions":["integration.callback:write"],"grants":[]}` → `MeResponse` đúng).
- [ ] **Step 2: Cài**; `IntegrationGatewayApplicationTests` (context load không Keycloak) vẫn xanh; thêm `actuatorHealthIsPublicAndOtherPathsAreDenied` (MockMvc: `/actuator/health` 200, `/anything` 403 — không có cơ chế xác thực nào nên Spring Security dùng entry point 403).
- [ ] **Step 3:** `./mvnw -B -pl mep-integration -am verify` → xanh. Spotless, commit `feat(m3): gateway gọi lõi bằng token client credentials`.

---

### Task 7: Tài liệu, kiểm đường compose thật và cổng M3

**Files:**
- Modify: `CLAUDE.md`, `.claude/CLAUDE.md`, `.claude/rules/java-backend.md`, `.claude/rules/testing.md`, `.claude/agents/mep-test-engineer.md`, `docs/phases/base/README.md`, `.env.example` (nếu có)

- [ ] **Step 1: `CLAUDE.md`** — bảng Lệnh: `docker compose up -d` chạy PostgreSQL + Keycloak (8280, admin dev `admin`/`admin`); chạy core-api ở máy dev với người dùng mẫu: `--spring.profiles.active=api,dev`; lấy token dev: `curl -d grant_type=password -d client_id=mep-dev-cli -d username=sales.a -d password=sales.a http://localhost:8280/realms/mep/protocol/openid-connect/token`; biến `MEP_OIDC_ISSUER`, `MEP_WEB_ORIGIN`, `MEP_CORE_URL`, `MEP_GATEWAY_CLIENT_SECRET`, `KEYCLOAK_PORT`. Quy tắc bắt buộc: tenant/người dùng chỉ từ claim, quyền kiểm ở service bằng `@PreAuthorize("hasAuthority('<mã quyền>')")`, `CurrentUser.current()`; dẫn ADR 0013. Bẫy đã biết: realm chỉ import khi chưa có; `02-keycloak.sql` chỉ chạy khi volume trống (volume dev cũ phải làm mới); Keycloak 24+ bỏ thuộc tính người dùng không khai trong user profile; token dịch vụ không có tenant nên truy cập DB thấy 0 dòng; chỉ filter bảo mật và job `@Profile("worker")` được gọi `TenantContext.runAs/callAs` (rule `TENANT_SCOPE_ONLY_IN_ENTRY_POINTS`); lõi từ chối khởi động nếu role DB là superuser/BYPASSRLS.
- [ ] **Step 2: `.claude/`** — `rules/java-backend.md` (mục Multi-tenant và phân quyền: luồng JWT → `MepAuthenticationToken` → `TenantContextFilter`; `@PreAuthorize` ở service; rule mới); `rules/testing.md` (`@WithMepUser`, `MepKeycloak`, `KeycloakIT`, lớp mẫu `@TestComponent` nạp bằng `@Import`, `MepTestStateReset`); `agents/mep-test-engineer.md` nhắc `@WithMepUser`/`KeycloakIT`; `.claude/CLAUDE.md`: thêm dòng "Gateway gọi lõi thay mặt một tenant" vào Điểm chưa chốt (chốt khi làm tích hợp đầu tiên; ghi chú: token exchange hoặc hàm `SECURITY DEFINER` theo mã job — ADR 0013), thêm dòng lịch sử 2026-11-23.
- [ ] **Step 3: Kiểm đường compose thật (không đụng volume `mep`)** — `POSTGRES_PORT=55442 KEYCLOAK_PORT=8290 docker compose -p mep-m3check up -d`; chờ Keycloak sẵn sàng; build JAR; chạy core-api `--spring.profiles.active=api,dev` với `MEP_DB_URL=jdbc:postgresql://localhost:55442/mep`, `MEP_OIDC_ISSUER=http://localhost:8290/realms/mep`, `MEP_API_PORT=8189`; lấy token `sales.a` qua `mep-dev-cli`; `GET http://localhost:8189/api/me` → `kind` USER, `tenantId` A; `GET /actuator/health` → `UP`; dừng JAR; `docker compose -p mep-m3check down -v`. Ghi lệnh và kết quả vào report.
- [ ] **Step 4: Cổng M3** — `./mvnw -B clean verify` với Docker → xanh, ghi số test từng plugin/module và số bị bỏ qua. Cố ý phá: bỏ tạm dòng `addFilterAfter(TenantContextFilter …)` → `AuthorizationGateIT.tenantASeesOnlyItsOwnDocuments` và `SecurityWebIT.filterPutsTokenTenantIntoTenantContext` đỏ; hoàn tác → xanh. Bỏ tạm kiểm audience trong `MepJwtValidators` → `MepJwtValidatorsTest` và `KeycloakIT.tokenWithoutCoreAudienceIsRejected` đỏ; hoàn tác → xanh.
- [ ] **Step 5: Tiến độ** — `docs/phases/base/README.md`: `[x]` M3 (kèm ADR 0013), trạng thái `Đang làm — M4`, dòng nhật ký 2026-11-23 (số test, kết quả cố ý phá, kết quả kiểm compose).
- [ ] **Step 6:** kiểm liên kết tương đối trong các file `.md` đã sửa (script tạm ngoài repo) → 0 hỏng. Commit `docs(m3): Keycloak, quy tắc bảo mật, cổng M3`.
