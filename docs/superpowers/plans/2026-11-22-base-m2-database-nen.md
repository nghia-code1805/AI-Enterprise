# Base M2 · Database nền và hạ tầng test — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ứng dụng chạy bằng role `mep_app` (không bỏ qua RLS), mỗi transaction tự đặt `app.tenant_id` và timeout, có thực thể nền dùng chung, hàm trigger chặn xóa/sửa chứng từ, kiểm tra schema bằng catalog và bộ hạ tầng test tích hợp dùng một container PostgreSQL chung.

**Architecture:** Role DB tạo bằng script `infra/db/init/01-roles.sql` dùng chung cho docker-compose và Testcontainers; Flyway chạy bằng `mep_owner` (chủ schema), mỗi schema có migration cấp quyền + default privileges. Kernel đặt trong `vn.mep.platform.kernel` (mở ra bằng `@NamedInterface("kernel")`), phần cài đặt trong `vn.mep.platform.internal.*`. Biến phiên đặt trong `JpaDialect.beginTransaction` bằng `set_config(…, true)` nên mọi transaction (JPA và `JdbcClient` cùng kết nối) đều mang tenant; thiếu tenant thì policy trả 0 dòng.

**Tech Stack:** Java 21, Spring Boot 4.1.3 (Spring Data JPA, Hibernate 7), PostgreSQL 17, Flyway, Testcontainers, datasource-proxy 1.11.1, ArchUnit, JUnit 5 + AssertJ.

**Spec:** `docs/superpowers/specs/2026-11-22-base-be-fe-design.md` (mục "M2 · Database nền và hạ tầng test"); ADR 0004 (RLS), ADR 0005 (Flyway theo schema), ADR 0009 (rào chắn).

## Global Constraints

- Build bằng JDK 21: `$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.12.1'; $env:Path = "$env:JAVA_HOME\bin;$env:Path"` (PowerShell) hoặc `export JAVA_HOME='/c/Program Files/Java/jdk-21.0.12.1'; export PATH="$JAVA_HOME/bin:$PATH"` (bash). Lệnh: `./mvnw -B verify` (cần Docker), `./mvnw -B verify -DskipITs`, `./mvnw spotless:apply` trước mỗi commit. Đổi `pom.xml` thì chạy `clean`.
- Tên lớp, bảng, cột, phương thức test bằng tiếng Anh; Javadoc, comment, thông điệp lỗi, comment SQL bằng tiếng Việt có dấu.
- Mọi package mới trong code main có `package-info.java` gắn `@NullMarked` (`org.jspecify.annotations.NullMarked`); giá trị có thể null ghi `org.jspecify.annotations.Nullable`.
- Migration main: `mep-core/src/main/resources/db/migration/<schema>/V<yyyyMMddHHmm>__<schema>_<mô_tả>.sql`, luôn ghi rõ schema, chỉ chạm schema của thư mục. Không sửa 11 file `V2026112200NN__<schema>_init.sql` đã có trên `main`.
- Role DB đúng tên: `mep_owner` (Flyway, chủ schema/bảng), `mep_app` (ứng dụng), `mep_readonly` (báo cáo). Cả ba `NOSUPERUSER NOBYPASSRLS`. Mật khẩu dev/test trùng tên role.
- Policy RLS đúng biểu thức: `tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid` (cả `using` và `with check`), kèm `enable row level security` và `force row level security`.
- Cột thời điểm dùng `timestamptz`; tiền `numeric(19,0)`, đơn giá/số lượng `numeric(19,4)`; cấm `real`, `double precision`, `money`, `float`; cấm `double`/`float` trong Java.
- Không gọi `LocalDate.now()`/`Instant.now()` không tham số; dùng bean `Clock`.
- Test cần Docker đặt tên `*IT` và gắn `@MepIntegrationTest`; unit test đặt `*Test`. So sánh `BigDecimal` bằng `isEqualByComparingTo`.
- Commit sau mỗi task, message tiếng Việt dạng `feat(m2): …`/`test(m2): …`/`docs(m2): …`, dòng cuối `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Không `--no-verify`, không `--amend`, không push.
- Ghi file bằng đường dẫn tuyệt đối dưới `C:\Users\ADMIN\Documents\java\claude\Enterprise` (PowerShell .NET hiểu đường dẫn tương đối theo thư mục khác).

## Review Focus

- Sau `SET LOCAL` đầu tiên, phiên giữ biến `app.tenant_id` = chuỗi rỗng; transaction sau không có tenant phải thấy 0 dòng chứ không lỗi `invalid input syntax for type uuid` → Task 2, `transactionWithoutTenantSeesNoRowsInsteadOfFailing`.
- Truy vấn ngoài transaction (autocommit, `JdbcClient` gọi trực tiếp) không có tenant phải thấy 0 dòng → Task 2, `queryOutsideTransactionSeesNoRows`.
- Biến phiên không được rò sang lần mượn kết nối sau trong pool → Task 2, `tenantSettingDoesNotLeakToNextUseOfPooledConnection`.
- `TenantContext.runAs` lồng nhau hoặc ném lỗi phải khôi phục ngữ cảnh bên ngoài → Task 2, `TenantContextTest`.
- Thực thể đã tách khỏi phiên (detached) của tenant A đem lưu trong phiên tenant B không được ghi gì → Task 3, `detachedEntityOfTenantACannotBeSavedInTenantB`.

## Cấu trúc file

| File | Trách nhiệm |
|---|---|
| `infra/db/init/01-roles.sql` | Tạo 3 role, quyền trên database (chạy một lần khi khởi tạo) |
| `db/migration/<schema>/V20261122130N__<schema>_grants.sql` | `usage` trên schema + default privileges cho bảng/sequence tạo sau |
| `db/migration/plt/V202611221320__plt_shared_trigger_functions.sql` | 3 hàm trigger dùng chung |
| `vn/mep/platform/kernel/` | `TenantContext`, `BaseEntity`, `TenantEntity` (named interface `kernel`) |
| `vn/mep/platform/internal/persistence/` | `DbSessionProperties`, `TenantSessionJpaDialect`, `PersistenceConfiguration` (tx manager, auditing) |
| `vn/mep/platform/internal/time/TimeConfiguration.java` | Bean `Clock` múi giờ `Asia/Ho_Chi_Minh` |
| `src/test/java/vn/mep/testsupport/` | `MepPostgres`, `MepIntegrationTest`, `MepTestDatabaseConfiguration`, `MepSchemas`, `TenantFixtures`, `MutableClock`, `SqlCounter`, `SqlStates`, `Concurrency` |
| `src/test/java/vn/mep/testsupport/sample/` | `SampleDocument`, `SampleDocumentLine`, `SampleStatus`, `SampleDocumentRepository` |
| `src/test/java/vn/mep/testsupport/schemalint/` | `SchemaLinter`, `SchemaViolation`, `LintRule` |
| `src/test/resources/db/testmigration/` | Schema `tst` và bảng mẫu (chỉ ở test) |
| `src/test/resources/db/lint/` | `bad-conventions.sql`, `good-conventions.sql` cho tự kiểm của linter |
| `docs/db/quy-uoc.md`, ADR 0010–0012 | Quy ước bảng và quyết định |

---

### Task 1: Role DB, Flyway chạy bằng `mep_owner`, nền `@MepIntegrationTest`

**Files:**
- Create: `infra/db/init/01-roles.sql`
- Modify: `docker-compose.yml` (service `postgres`: thêm volume `./infra/db/init:/docker-entrypoint-initdb.d:ro`)
- Modify: `mep-core/src/main/resources/application.yml` (datasource, flyway)
- Create: 11 migration `mep-core/src/main/resources/db/migration/<schema>/V<ver>__<schema>_grants.sql`, `<ver>` = plt `202611221301`, md `202611221302`, sal `202611221303`, pur `202611221304`, inv `202611221305`, mfg `202611221306`, qms `202611221307`, hr `202611221308`, acc `202611221309`, fin `202611221310`, bi `202611221311`
- Create: `mep-core/src/test/java/vn/mep/testsupport/{MepSchemas,MepPostgres,MepIntegrationTest,MepTestDatabaseConfiguration}.java`
- Modify: `mep-core/src/test/java/vn/mep/SchemaMigrationIT.java`
- Create: `mep-core/src/test/java/vn/mep/DatabaseRolesIT.java`
- Modify: `CLAUDE.md` (bảng Lệnh và các gạch đầu dòng dưới bảng: biến môi trường, role, làm mới volume)

**Interfaces:**
- Produces: `MepSchemas.MODULE_SCHEMAS` (`List<String>` theo thứ tự `plt, md, sal, pur, inv, mfg, qms, hr, acc, fin, bi`); `MepPostgres.jdbcUrl()`, `MepPostgres.jdbcAs(String user) : JdbcTemplate` (mật khẩu = tên role, `SimpleDriverDataSource`), hằng `OWNER = "mep_owner"`, `APP = "mep_app"`, `READONLY = "mep_readonly"`; annotation `@MepIntegrationTest`; `@TestConfiguration MepTestDatabaseConfiguration` (các task sau thêm bean vào đây).

- [ ] **Step 1: Viết `infra/db/init/01-roles.sql`**

Chạy bằng superuser lúc khởi tạo database, chạy lại được (mỗi `create role` bọc trong `do $$ … if not exists (select from pg_roles where rolname = …) …`). Ba role `login nosuperuser nocreatedb nocreaterole nobypassrls`, mật khẩu = tên role. Quyền database dùng `current_database()` để chạy được cả với DB `mep` (compose) và `test` (Testcontainers): `grant connect, create on database … to mep_owner`, `grant connect on database … to mep_app, mep_readonly` (qua `execute format('… %I …', current_database())`). Comment đầu file: mật khẩu chỉ cho dev/test, môi trường thật tạo role với mật khẩu riêng; ADR 0011.

- [ ] **Step 2: Viết 11 migration cấp quyền** — mỗi file đúng 5 câu, thay `<s>` bằng schema của thư mục, kèm một dòng comment tiếng Việt:

```sql
grant usage on schema <s> to mep_app, mep_readonly;
alter default privileges for role mep_owner in schema <s> grant select, insert, update, delete on tables to mep_app;
alter default privileges for role mep_owner in schema <s> grant select on tables to mep_readonly;
alter default privileges for role mep_owner in schema <s> grant usage, select on sequences to mep_app;
alter default privileges for role mep_owner in schema <s> grant select on sequences to mep_readonly;
```

- [ ] **Step 3: Sửa `application.yml`**: `spring.datasource.username: ${MEP_DB_USER:mep_app}`, `password: ${MEP_DB_PASSWORD:mep_app}`; thêm `spring.flyway.url: ${spring.datasource.url}`, `spring.flyway.user: ${MEP_DB_MIGRATION_USER:mep_owner}`, `spring.flyway.password: ${MEP_DB_MIGRATION_PASSWORD:mep_owner}`. Giữ nguyên phần còn lại.

- [ ] **Step 4: Viết hạ tầng test**

`MepPostgres` (final, static): container `postgres:17-alpine` khởi động một lần khi lớp được nạp, không dừng (Ryuk dọn). Chép từng file `*.sql` (sắp theo tên) trong thư mục `infra/db/init` vào `/docker-entrypoint-initdb.d/` bằng `withCopyFileToContainer(MountableFile.forHostPath(file), "/docker-entrypoint-initdb.d/" + tên)`; thư mục tìm bằng cách đi từ `Path.of("").toAbsolutePath()` lên cha cho tới khi thấy `infra/db/init`, không thấy thì ném `IllegalStateException` nêu rõ thư mục đã dò.

`@MepIntegrationTest`: `@Target(TYPE) @Retention(RUNTIME) @Documented @Inherited @SpringBootTest @Testcontainers(disabledWithoutDocker = true) @Import(MepTestDatabaseConfiguration.class)`. Nếu `@Testcontainers` không có tác dụng khi làm meta-annotation (test vẫn chạy khi không có Docker), thay bằng `ExecutionCondition` riêng dựa trên `DockerClientFactory.instance().isDockerAvailable()` và ghi vào báo cáo.

`MepTestDatabaseConfiguration` (`@TestConfiguration(proxyBeanMethods = false)`): bean `DynamicPropertyRegistrar` đặt `spring.datasource.url` = `MepPostgres.jdbcUrl()`, `spring.datasource.username/password` = `mep_app`, `spring.flyway.user/password` = `mep_owner`.

- [ ] **Step 5: Viết test thất bại `DatabaseRolesIT`** (`@MepIntegrationTest`, `JdbcTemplate` của ứng dụng):
  - `applicationConnectsAsMepAppWithoutBypassingRls`: `select current_user, r.rolsuper, r.rolbypassrls from pg_roles r where r.rolname = current_user` → `mep_app`, `false`, `false`.
  - `flywayRunsAsOwnerOfEveryModuleSchema`: `select nspname, pg_get_userbyid(nspowner) from pg_namespace where nspname = any(?)` với 11 schema → đủ 11 dòng, chủ đều là `mep_owner`.
  - `appAndReadonlyRolesCanUseButNotCreateInEveryModuleSchema`: với từng schema, `has_schema_privilege('mep_app', s, 'USAGE')` và `has_schema_privilege('mep_readonly', s, 'USAGE')` là `true`, `has_schema_privilege('mep_app', s, 'CREATE')` là `false`.
  - `defaultPrivilegesGrantDmlToAppAndSelectToReadonly`: `select n.nspname, d.defaclacl::text from pg_default_acl d join pg_namespace n on n.oid = d.defaclnamespace where d.defaclobjtype = 'r' and pg_get_userbyid(d.defaclrole) = 'mep_owner'` → đủ 11 schema, mỗi acl chứa `mep_app=arwd/mep_owner` và `mep_readonly=r/mep_owner`.

- [ ] **Step 6: Chạy để thấy đỏ trước khi thêm migration/cấu hình** (hoặc ghi rõ thứ tự đã làm): `./mvnw -B verify -pl mep-core -DskipUTs -Dit.test=DatabaseRolesIT` → FAIL.

- [ ] **Step 7: Chuyển `SchemaMigrationIT` sang `@MepIntegrationTest`** (bỏ `@Container`, `@ServiceConnection`, `@Testcontainers`); truy vấn `plt.flyway_schema_history` qua `MepPostgres.jdbcAs(MepPostgres.OWNER)` vì `mep_app` không có quyền trên bảng lịch sử Flyway. Hai test hiện có giữ nguyên ý nghĩa; danh sách schema lấy từ `MepSchemas.MODULE_SCHEMAS`.

- [ ] **Step 8: Chạy toàn bộ** `./mvnw -B clean verify` → `DatabaseRolesIT` 4 test, `SchemaMigrationIT` 2 test PASS, unit test giữ nguyên số lượng.

- [ ] **Step 9: Cập nhật `CLAUDE.md`**: dòng biến môi trường thêm `MEP_DB_MIGRATION_USER`, `MEP_DB_MIGRATION_PASSWORD`; ứng dụng kết nối bằng `mep_app`, Flyway bằng `mep_owner` (ADR 0011); role tạo bởi `infra/db/init` chỉ khi volume mới — volume dev tạo trước M2 phải làm mới bằng `docker compose down -v` rồi `docker compose up -d` (mất dữ liệu dev); test `*IT` dùng `@MepIntegrationTest`.

- [ ] **Step 10: `./mvnw spotless:apply`, commit** `feat(m2): role DB, Flyway chạy bằng mep_owner, nền @MepIntegrationTest`.

---

### Task 2: `TenantContext` và transaction đặt biến phiên

**Files:**
- Create: `mep-core/src/main/java/vn/mep/platform/kernel/{package-info,TenantContext}.java`
- Create: `mep-core/src/main/java/vn/mep/platform/internal/persistence/{package-info,DbSessionProperties,TenantSessionJpaDialect,PersistenceConfiguration}.java`
- Create: `mep-core/src/main/java/vn/mep/platform/internal/time/{package-info,TimeConfiguration}.java`
- Modify: `mep-core/src/main/resources/application.yml` (`mep.db.lock-timeout: 5s`, `mep.db.statement-timeout: 30s`), `application-worker.yml` (`mep.db.lock-timeout: 10s`, `mep.db.statement-timeout: 5m`)
- Modify: `mep-core/src/main/java/vn/mep/masterdata/package-info.java`, `.../accounting/package-info.java` (thêm `"platform :: kernel"` vào `allowedDependencies`)
- Create: `mep-core/src/test/resources/db/testmigration/V202611221400__tst_sample_document.sql`
- Modify: `MepTestDatabaseConfiguration` (thêm `FlywayConfigurationCustomizer`)
- Create: `mep-core/src/test/java/vn/mep/testsupport/TenantFixtures.java`
- Test: `mep-core/src/test/java/vn/mep/platform/kernel/TenantContextTest.java`, `mep-core/src/test/java/vn/mep/platform/TenantIsolationIT.java`, `mep-core/src/test/java/vn/mep/platform/TransactionSessionSettingsIT.java`

**Interfaces:**
- Consumes: `@MepIntegrationTest`, `MepTestDatabaseConfiguration` (Task 1).
- Produces:
  - `public final class TenantContext` (kernel): `static final UUID SYSTEM_USER_ID = new UUID(0L, 0L)`; `static Optional<UUID> currentTenantId()`; `static Optional<UUID> currentUserId()`; `static UUID requireTenantId()` (thiếu → `IllegalStateException` thông điệp tiếng Việt chứa "tenant"); `static <T extends @Nullable Object> T callAs(UUID tenantId, UUID userId, Supplier<T> action)`; `static void runAs(UUID tenantId, UUID userId, Runnable action)`.
  - `@ConfigurationProperties("mep.db") record DbSessionProperties(Duration lockTimeout, Duration statementTimeout)` — constructor từ chối giá trị null/âm/0.
  - Bean `transactionManager` (`JpaTransactionManager` dùng `TenantSessionJpaDialect`); bean `Clock`.
  - `TenantFixtures`: `TENANT_A = 0193a000-0000-7000-8000-00000000000a`, `TENANT_B = 0193a000-0000-7000-8000-00000000000b`, `USER_A = 0193a000-0000-7000-8000-0000000000a1`, `USER_B = 0193a000-0000-7000-8000-0000000000b1`; `static <T> T asTenant(UUID tenantId, Supplier<T> action)` (user = `USER_A` cho `TENANT_A`, `USER_B` cho `TENANT_B`, còn lại `SYSTEM_USER_ID`); `static void runAsTenant(UUID tenantId, Runnable action)`.
  - Bảng `tst.sample_document` (cột ở Step 1).

- [ ] **Step 1: Viết test migration `V202611221400__tst_sample_document.sql`** (chạy bằng `mep_owner`): `create schema tst` + comment; 5 câu cấp quyền như Task 1 cho `tst`; bảng

```sql
create table tst.sample_document (
    id uuid primary key,
    tenant_id uuid not null,
    code varchar(30) not null,
    amount numeric(19,0) not null,
    status text not null check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    version bigint not null,
    created_at timestamptz not null,
    created_by uuid not null,
    updated_at timestamptz not null,
    updated_by uuid not null
);
```

kèm `comment on table` tiếng Việt, index `sample_document_tenant_idx (tenant_id)`, `enable` + `force row level security`, policy `sample_document_tenant_isolation` đúng biểu thức ở Global Constraints. Thêm vào `MepTestDatabaseConfiguration` một `FlywayConfigurationCustomizer` nối `classpath:db/testmigration` vào danh sách `locations` hiện có (không thay thế).

- [ ] **Step 2: Viết `TenantContextTest` (unit, thất bại)**: `noTenantOutsideScope` (rỗng cả tenant lẫn user); `callAsExposesTenantAndUserAndReturnsValue`; `nestedScopeRestoresOuterScope`; `scopeIsClearedEvenWhenActionThrows` (sau ngoại lệ, `currentTenantId()` trở về giá trị ngoài); `requireTenantIdFailsWithVietnameseMessage`; `nullArgumentsAreRejected` (`NullPointerException`).

- [ ] **Step 3: Cài `TenantContext`** — `ThreadLocal` giữ cặp (tenant, user), lồng nhau thì lưu và khôi phục trong `finally`. Javadoc: M3 điền từ JWT bằng filter; job worker dùng `runAs` với `SYSTEM_USER_ID`; không tự truyền sang luồng khác. `package-info` của `vn.mep.platform.kernel` gắn `@NullMarked` và `@org.springframework.modulith.NamedInterface("kernel")`.

- [ ] **Step 4: Viết test tích hợp (thất bại)**. `TenantIsolationIT` dùng `TransactionTemplate`, `JdbcClient`, `TenantFixtures`; mỗi test tự sinh id/code riêng (DB dùng chung giữa các test):
  - `tenantBCannotReadTenantARowsWithHandwrittenSql`: A chèn 1 dòng; B `select count(*) … where id = :id` → 0; A → 1.
  - `tenantBCannotUpdateOrDeleteTenantARows`: B `update`/`delete … where id = :id` → 0 dòng bị ảnh hưởng; A thấy dòng không đổi.
  - `insertingRowForAnotherTenantIsRejected`: trong B chèn dòng `tenant_id = TENANT_A` → ngoại lệ, SQLState `42501`.
  - `transactionWithoutTenantSeesNoRowsInsteadOfFailing`: sau một transaction của A trên cùng luồng, transaction không có `TenantContext` đếm cả bảng → 0, không ngoại lệ.
  - `queryOutsideTransactionSeesNoRows`: `JdbcClient` không transaction, không tenant → 0.
  - `tenantSettingDoesNotLeakToNextUseOfPooledConnection`: sau transaction của A, ba lần liên tiếp ngoài transaction `select coalesce(current_setting('app.tenant_id', true), '')` → `""`.
  - `requiresNewTransactionAlsoCarriesTenant`: trong transaction của A, transaction `PROPAGATION_REQUIRES_NEW` đọc `current_setting('app.tenant_id')` → `TENANT_A.toString()`.

  `TransactionSessionSettingsIT`: `transactionSetsLockAndStatementTimeouts` (`show lock_timeout` = `5s`, `show statement_timeout` = `30s`); `readOnlyTransactionGetsTheSameSettings`; `settingsRevertAfterCommit` (ngoài transaction `show statement_timeout` = `0`); `tenantIdComesFromTenantContext`.

- [ ] **Step 5: Cài phần main**
  - `TenantSessionJpaDialect extends HibernateJpaDialect`: override `beginTransaction(EntityManager, TransactionDefinition)`: gọi `super`, rồi `em.unwrap(Session.class).doWork(conn -> …)` chạy **một** `PreparedStatement`: `select set_config('app.tenant_id', ?, true), set_config('lock_timeout', ?, true), set_config('statement_timeout', ?, true)` với tenant (`toString()` hoặc `""` khi không có) và số mili-giây (`String.valueOf(duration.toMillis())`). Lỗi ở đây để `JpaTransactionManager.doBegin` đóng EntityManager và ném `CannotCreateTransactionException`.
  - `PersistenceConfiguration` (`@Configuration(proxyBeanMethods = false)`, `@EnableConfigurationProperties(DbSessionProperties.class)`): bean `transactionManager` = `new JpaTransactionManager(emf)` rồi `setJpaDialect(new TenantSessionJpaDialect(props))`; nếu Boot 4 có `TransactionManagerCustomizers` thì nhận qua `ObjectProvider` và áp dụng.
  - `TimeConfiguration`: bean `Clock` = `Clock.system(ZoneId.of("Asia/Ho_Chi_Minh"))`.
  - Javadoc nêu: mọi truy cập DB phải nằm trong transaction (ngoài transaction không có tenant → 0 dòng); đổi tenant giữa chừng transaction không có tác dụng.

- [ ] **Step 6: Chạy** `./mvnw -B clean verify` → toàn bộ test mới PASS, `ModularityTests` PASS (named interface `platform :: kernel` hợp lệ), `ArchitectureRulesTest` PASS.

- [ ] **Step 7: spotless, commit** `feat(m2): TenantContext và transaction đặt app.tenant_id, lock_timeout, statement_timeout`.

---

### Task 3: Thực thể nền `BaseEntity`/`TenantEntity` và JPA auditing

**Files:**
- Create: `mep-core/src/main/java/vn/mep/platform/kernel/{BaseEntity,TenantEntity}.java`
- Modify: `PersistenceConfiguration` (`@EnableJpaAuditing(auditorAwareRef = "mepAuditorAware", dateTimeProviderRef = "mepDateTimeProvider")`, hai bean cùng tên)
- Modify: `application.yml` (`spring.jpa.hibernate.ddl-auto: validate`)
- Create: `mep-core/src/test/java/vn/mep/testsupport/MutableClock.java`; bean `@Primary MutableClock` trong `MepTestDatabaseConfiguration`
- Create: `mep-core/src/test/java/vn/mep/testsupport/sample/{SampleStatus,SampleDocument,SampleDocumentRepository}.java`
- Test: `mep-core/src/test/java/vn/mep/testsupport/MutableClockTest.java`, `mep-core/src/test/java/vn/mep/platform/BaseEntityIT.java`; thêm 2 test JPA vào `TenantIsolationIT`

**Interfaces:**
- Consumes: `TenantContext`, `TenantFixtures`, `tst.sample_document` (Task 2).
- Produces:
  - `@MappedSuperclass @EntityListeners(AuditingEntityListener.class) public abstract class BaseEntity`: `id` (`@Id @UuidGenerator(style = UuidGenerator.Style.VERSION_7)`, `UUID`, nullable trước khi lưu), `version` (`@Version Long`), `createdAt` (`@CreatedDate Instant`, `created_at`, không cập nhật), `createdBy` (`@CreatedBy UUID`, `created_by`, không cập nhật), `updatedAt` (`@LastModifiedDate Instant`, `updated_at`), `updatedBy` (`@LastModifiedBy UUID`, `updated_by`). Getter `@Nullable getId()`, `UUID requireId()` (chưa lưu → `IllegalStateException`), `@Nullable getVersion()`, getter audit. `equals`: cùng lớp thực (`Hibernate.getClass`) và `id` khác null bằng nhau; `hashCode` = `Hibernate.getClass(this).hashCode()`.
  - `@MappedSuperclass public abstract class TenantEntity extends BaseEntity`: `tenantId` (`tenant_id`, không cập nhật); `@Nullable getTenantId()`; `@PrePersist`/`@PreUpdate` kiểm tra: chưa có thì gán `TenantContext.requireTenantId()`, đã có mà khác tenant hiện tại → `IllegalStateException` (thông điệp tiếng Việt).
  - `MutableClock extends Clock`: `MutableClock(Instant initial, ZoneId zone)`, `setInstant(Instant)`, `advance(Duration)`, an toàn đa luồng; bean test mặc định `Instant.parse("2026-01-15T01:00:00Z")`, `Asia/Ho_Chi_Minh`.
  - `SampleDocument extends TenantEntity` (`@Table(schema = "tst", name = "sample_document")`): `SampleDocument(String code, BigDecimal amount)` (trạng thái `DRAFT`), `getCode()`, `rename(String)`, `getAmount()`, `getStatus()`, `changeStatus(SampleStatus)`; `amount` `@Column(precision = 19, scale = 0)`; `status` `@Enumerated(EnumType.STRING)`. `SampleStatus { DRAFT, PENDING_APPROVAL, APPROVED, POSTED }`. `SampleDocumentRepository extends JpaRepository<SampleDocument, UUID>`.

- [ ] **Step 1: Viết `MutableClockTest`** (`advanceMovesInstant`, `setInstantOverridesInstant`, `zoneIsKept`) và `BaseEntityIT` (thất bại; mỗi test tự đặt `MutableClock`):
  - `persistAssignsUuidV7IdAndAuditColumnsFromClockAndTenantContext`: đồng hồ `2026-01-15T01:00:00Z`, lưu trong tenant A → `id.version() == 7`, `version == 0`, `createdAt` = instant đồng hồ, `createdBy == USER_A`, `updatedAt == createdAt`, `tenantId == TENANT_A`.
  - `updateIncrementsVersionAndRefreshesModifiedAuditColumns`: tiến đồng hồ 1 giờ, đổi `code` → `version == 1`, `updatedAt` = instant mới, `createdAt` không đổi.
  - `staleUpdateFailsWithOptimisticLock`: bản tách rời `version 0`, transaction khác cập nhật lên 1, lưu bản cũ → `ObjectOptimisticLockingFailureException`.
  - `persistWithoutTenantContextFails`: lưu ngoài `TenantContext` → ngoại lệ, không có dòng nào được ghi.

  `TenantIsolationIT` thêm: `tenantBCannotSeeTenantAEntitiesThroughJpa` (`findById` rỗng, `findAll()` không chứa id); `detachedEntityOfTenantACannotBeSavedInTenantB` (nạp trong A, `save` trong B → ngoại lệ; B đếm 0 dòng với id đó, A thấy dòng không đổi).

- [ ] **Step 2: Chạy để thấy đỏ** `./mvnw -B verify -pl mep-core -Dit.test=BaseEntityIT,TenantIsolationIT -Dtest=MutableClockTest`.

- [ ] **Step 3: Cài `BaseEntity`, `TenantEntity`, auditing** — `mepAuditorAware` trả `TenantContext.currentUserId()`; `mepDateTimeProvider` trả `Optional.of(clock.instant())` từ bean `Clock`. Đặt `ddl-auto: validate` (nếu Hibernate báo lệch kiểu `text` ↔ enum thì chỉnh ánh xạ của `SampleDocument`, không nới `validate`).

- [ ] **Step 4: Chạy** `./mvnw -B clean verify` → PASS.

- [ ] **Step 5: spotless, commit** `feat(m2): BaseEntity, TenantEntity (UUIDv7, @Version, auditing theo Clock và TenantContext)`.

---

### Task 4: Hàm trigger dùng chung trong `plt`

**Files:**
- Create: `mep-core/src/main/resources/db/migration/plt/V202611221320__plt_shared_trigger_functions.sql`
- Create: `mep-core/src/test/resources/db/testmigration/V202611221410__tst_sample_triggers.sql`
- Create: `mep-core/src/test/java/vn/mep/testsupport/SqlStates.java`
- Test: `mep-core/src/test/java/vn/mep/platform/SharedTriggersIT.java`

**Interfaces:**
- Consumes: `tst.sample_document`, `TenantFixtures`.
- Produces: hàm trigger `plt.forbid_delete_unless_draft()` (SQLSTATE `MEP01`), `plt.forbid_change_when_posted()` (`MEP02`), `plt.append_only()` (`MEP03`); bảng `tst.sample_log`; `SqlStates.of(Throwable) : @Nullable String` (SQLState của `SQLException` đầu tiên trong chuỗi nguyên nhân).

- [ ] **Step 1: Viết `SharedTriggersIT` (thất bại)**, thao tác bằng `JdbcClient` trong transaction của tenant A:
  - `draftDocumentCanBeDeleted`.
  - `deletingNonDraftDocumentIsRejected` (`@ParameterizedTest` với `PENDING_APPROVAL`, `APPROVED`, `POSTED`) → SQLState `MEP01`, thông điệp chứa `chứng từ đảo`.
  - `postedDocumentCannotBeUpdated` → `MEP02`.
  - `approvedDocumentCanBeMovedToPosted` (cập nhật `APPROVED` → `POSTED` thành công).
  - `appendOnlyTableAcceptsInsertButRejectsUpdateAndDelete` → insert được; update và delete → `MEP03`.

- [ ] **Step 2: Viết migration `plt`** — ba hàm `language plpgsql`, `returns trigger`, mỗi hàm có `comment on function` tiếng Việt:
  - `forbid_delete_unless_draft`: `old.status <> 'DRAFT'` → `raise exception using errcode = 'MEP01', message = format('Không xóa được %s.%s id=%s: chỉ chứng từ nháp mới được xóa; chứng từ đã duyệt hoặc đã ghi sổ chỉ hủy bằng chứng từ đảo (mục 12.2).', tg_table_schema, tg_table_name, old.id)`; ngược lại `return old`.
  - `forbid_change_when_posted`: `old.status = 'POSTED'` → `MEP02`, thông điệp "Chứng từ đã ghi sổ không được sửa, chỉ lập chứng từ đảo" kèm bảng và id; ngược lại `return new`.
  - `append_only`: luôn `MEP03`, thông điệp "Bảng %s.%s chỉ được thêm dòng, không sửa, không xóa".
  - Comment đầu file: bảng dùng hai hàm đầu phải có cột `id` và `status`; trigger gắn trong migration của schema sở hữu bảng (`execute function plt.…`).

- [ ] **Step 3: Viết test migration `tst`**: trigger `sample_document_forbid_delete` (`before delete … for each row execute function plt.forbid_delete_unless_draft()`), `sample_document_forbid_change_when_posted` (`before update`); bảng `tst.sample_log (id uuid primary key, tenant_id uuid not null, message text not null, created_at timestamptz not null)` đủ comment, index tenant, RLS + FORCE + policy, trigger `sample_log_append_only` (`before update or delete … for each row execute function plt.append_only()`).

- [ ] **Step 4: Chạy** `./mvnw -B clean verify` → PASS.

- [ ] **Step 5: spotless, commit** `feat(m2): hàm trigger dùng chung chặn xóa/sửa chứng từ và bảng chỉ thêm`.

---

### Task 5: `SchemaLintIT` — kiểm tra quy ước bằng catalog

**Files:**
- Create: `mep-core/src/test/java/vn/mep/testsupport/schemalint/{LintRule,SchemaViolation,SchemaLinter}.java`
- Create: `mep-core/src/test/resources/db/lint/bad-conventions.sql`, `good-conventions.sql`
- Test: `mep-core/src/test/java/vn/mep/SchemaLintIT.java`

**Interfaces:**
- Consumes: `MepSchemas.MODULE_SCHEMAS`, `MepPostgres.jdbcAs`, các bảng `tst` (Task 2, 4).
- Produces: `enum LintRule { PRIMARY_KEY_NOT_ID_UUID, TABLE_COMMENT_MISSING, GLOBAL_TABLE_WITHOUT_MARKER, TENANT_ID_NOT_UUID_NOT_NULL, RLS_NOT_ENABLED, RLS_NOT_FORCED, TENANT_POLICY_MISSING, FLOATING_POINT_OR_MONEY_COLUMN, NUMERIC_WITHOUT_PRECISION, TIMESTAMP_WITHOUT_TIME_ZONE, CROSS_SCHEMA_FOREIGN_KEY, FOREIGN_KEY_WITHOUT_INDEX, ENUM_TYPE }`; `record SchemaViolation(LintRule rule, String object, String detail)` (`object` dạng `schema.bảng` hoặc `schema.bảng.cột`, `toString` dễ đọc); `SchemaLinter(JdbcTemplate jdbc)` với `List<SchemaViolation> lint(Collection<String> schemas, Map<String, String> exemptTables)` (khóa `schema.bảng`, giá trị là lý do).

Luật (bảng = `pg_class.relkind in ('r','p')` không phải partition con, trong các schema được kiểm, trừ bảng miễn):

| Luật | Vi phạm khi |
|---|---|
| `PRIMARY_KEY_NOT_ID_UUID` | Không có khóa chính đúng một cột tên `id` kiểu `uuid` |
| `TABLE_COMMENT_MISSING` | Bảng không có comment hoặc comment rỗng |
| `GLOBAL_TABLE_WITHOUT_MARKER` | Không có cột `tenant_id` và comment không bắt đầu bằng `global:` |
| `TENANT_ID_NOT_UUID_NOT_NULL` | Có `tenant_id` nhưng không phải `uuid not null` |
| `RLS_NOT_ENABLED` / `RLS_NOT_FORCED` | Có `tenant_id` mà `relrowsecurity` / `relforcerowsecurity` là `false` |
| `TENANT_POLICY_MISSING` | Có `tenant_id` mà không có policy áp cho mọi lệnh (`polcmd = '*'`) có biểu thức `using` (viết thường, bỏ khoảng trắng thừa) chứa `nullif(current_setting('app.tenant_id'` |
| `FLOATING_POINT_OR_MONEY_COLUMN` | Cột `real`, `double precision`, `money` |
| `NUMERIC_WITHOUT_PRECISION` | Cột `numeric` không khai báo độ chính xác (`atttypmod = -1`) |
| `TIMESTAMP_WITHOUT_TIME_ZONE` | Cột `timestamp without time zone` |
| `CROSS_SCHEMA_FOREIGN_KEY` | Khóa ngoại trỏ sang bảng ở schema khác |
| `FOREIGN_KEY_WITHOUT_INDEX` | Không có index nào mà các cột đầu (đúng số cột của khóa ngoại) trùng tập cột khóa ngoại |
| `ENUM_TYPE` | Có kiểu `enum` (`pg_type.typtype = 'e'`) trong schema được kiểm |

- [ ] **Step 1: Viết fixture** — `bad-conventions.sql` tạo schema `lint_bad` và một schema phụ `lint_bad_other` (bảng đích cho khóa ngoại chéo), mỗi bảng vi phạm đúng một luật, tên cố định: `lint_bad.pk_not_uuid` (PK `bigint`), `lint_bad.no_comment`, `lint_bad.global_without_marker`, `lint_bad.tenant_id_text` (`tenant_id text` + RLS đủ), `lint_bad.rls_disabled`, `lint_bad.rls_not_forced`, `lint_bad.policy_missing` (RLS bật + FORCE, không policy), `lint_bad.float_column` (`double precision`), `lint_bad.unbounded_numeric`, `lint_bad.naive_timestamp`, `lint_bad.cross_schema_fk` (FK sang `lint_bad_other.target`), `lint_bad.fk_without_index`, kiểu `lint_bad.doc_status as enum (…)`. Các bảng khác trong fixture phải hợp lệ ở mọi luật còn lại. `good-conventions.sql` tạo schema `lint_good` gồm một bảng tenant đầy đủ (RLS + FORCE + policy chuẩn, comment), một bảng global (comment `global: …`), một bảng dòng có FK + index.

- [ ] **Step 2: Viết `SchemaLintIT` (thất bại)**:
  - `everyMigratedTableFollowsTheConventions`: lint `MODULE_SCHEMAS` + `tst` qua `jdbcAs(OWNER)`, miễn `plt.flyway_schema_history` (lý do "Bảng lịch sử do Flyway tự tạo") → rỗng; khi đỏ, thông điệp liệt kê từng vi phạm.
  - `linterReportsEveryRuleOnTheBadFixture`: trên một kết nối `mep_owner` (`SingleConnectionDataSource`, `autoCommit = false`) chạy `bad-conventions.sql`, lint `lint_bad` → chứa đúng các cặp (luật, đối tượng) của Step 1 và mỗi giá trị `LintRule` xuất hiện ít nhất một lần; cuối test `rollback`.
  - `linterAcceptsTheGoodFixture`: tương tự với `good-conventions.sql` → rỗng; `rollback`.

- [ ] **Step 3: Cài `SchemaLinter`** — mỗi luật một truy vấn catalog (`pg_class`, `pg_namespace`, `pg_attribute`, `pg_constraint`, `pg_index`, `pg_policy`, `pg_type`, `obj_description`), không dùng `information_schema` cho phần quyền/RLS.

- [ ] **Step 4: Chạy** `./mvnw -B clean verify` → PASS.

- [ ] **Step 5: spotless, commit** `test(m2): SchemaLintIT kiểm tra quy ước bảng bằng catalog PostgreSQL`.

---

### Task 6: Đếm câu SQL và chạy đồng thời

**Files:**
- Modify: `pom.xml` (property `datasource-proxy.version` = `1.11.1`, mục `dependencyManagement` cho `net.ttddyy:datasource-proxy`)
- Modify: `mep-core/pom.xml` (dependency test `net.ttddyy:datasource-proxy`)
- Modify: `MepTestDatabaseConfiguration` (`static BeanPostProcessor` bọc `DataSource` bằng `ProxyDataSourceBuilder.create(ds).name("mep").countQuery().build()`, bỏ qua nếu đã là `ProxyDataSource`)
- Create: `mep-core/src/test/java/vn/mep/testsupport/{SqlCounter,Concurrency}.java`
- Create: `mep-core/src/test/resources/db/testmigration/V202611221420__tst_sample_document_line.sql`
- Create: `mep-core/src/test/java/vn/mep/testsupport/sample/SampleDocumentLine.java`; Modify: `SampleDocument` (danh sách dòng), `SampleDocumentRepository`
- Test: `mep-core/src/test/java/vn/mep/testsupport/ConcurrencyTest.java`, `mep-core/src/test/java/vn/mep/platform/SqlCounterIT.java`, `mep-core/src/test/java/vn/mep/platform/ConcurrentUpdateIT.java`

**Interfaces:**
- Consumes: `SampleDocument`, `TenantFixtures`, `MutableClock`.
- Produces:
  - `SqlCounter` (static): `reset()`, `assertSelectCount(long)`, `assertInsertCount(long)`, `assertUpdateCount(long)`, `assertDeleteCount(long)`, `assertTotalCount(long)` — đọc `QueryCountHolder.getGrandTotal()`; sai thì `AssertionError` nêu số thực tế. Javadoc: gọi `reset()` **bên trong** transaction (câu `set_config` lúc mở transaction cũng là một SELECT).
  - `Concurrency.runTogether(int parties, Duration timeout, Callable<T> task) : List<Concurrency.Outcome<T>>` — `parties` luồng, chờ nhau ở một `CyclicBarrier` rồi mới chạy `task`; quá `timeout` → `AssertionError`. `record Outcome<T>(@Nullable T value, @Nullable Throwable error)` với `isSuccess()`.
  - `tst.sample_document_line (id uuid pk, tenant_id uuid not null, document_id uuid not null references tst.sample_document (id), line_no integer not null, quantity numeric(19,4) not null, version, created_at, created_by, updated_at, updated_by)` + comment, index `tenant_id`, index `document_id`, RLS + FORCE + policy.
  - `SampleDocumentLine extends TenantEntity` (`@ManyToOne(fetch = LAZY)` tới `SampleDocument`); `SampleDocument.addLine(int lineNo, BigDecimal quantity)`, `getLines()` (`@OneToMany(mappedBy = "document", cascade = ALL)`); repository: `List<SampleDocument> findByCodeStartingWith(String prefix)` và `@Query("select distinct d from SampleDocument d left join fetch d.lines where d.code like concat(:prefix, '%')") List<SampleDocument> findWithLinesByCodePrefix(@Param("prefix") String prefix)`.

- [ ] **Step 1: Viết `ConcurrencyTest` (unit)**: `allPartiesRunAtTheSameTime` (mỗi task `countDown` một `CountDownLatch(parties)` rồi `await` nó với timeout ngắn — chỉ qua được khi mọi task chạy cùng lúc); `failuresAreReturnedAsOutcomes`; `timeoutFailsWithAssertionError`.

- [ ] **Step 2: Viết `SqlCounterIT` và `ConcurrentUpdateIT` (thất bại)**:
  - `lazyLinesCauseOneSelectPerDocument`: trong A tạo 3 chứng từ × 2 dòng (prefix riêng); transaction mới: `reset()`, `findByCodeStartingWith`, chạm `getLines().size()` từng chứng từ → `assertSelectCount(4)` qua và `assertSelectCount(1)` ném `AssertionError`.
  - `fetchJoinLoadsDocumentsAndLinesInOneSelect`: `findWithLinesByCodePrefix` → `assertSelectCount(1)`.
  - `concurrentUpdatesOfTheSameVersionLetExactlyOneWin`: `runTogether(2, …)`; mỗi task trong A mở transaction, nạp cùng chứng từ, chờ một `CyclicBarrier(2)` riêng của test, đổi `code` → đúng 1 thành công, 1 lỗi là `ObjectOptimisticLockingFailureException`; chứng từ cuối cùng `version == 1`.

- [ ] **Step 3: Cài** phụ thuộc, BeanPostProcessor, `SqlCounter`, `Concurrency`, test migration, `SampleDocumentLine`, phần thêm của `SampleDocument`/repository.

- [ ] **Step 4: Chạy** `./mvnw -B clean verify` → PASS (kể cả `SchemaLintIT` với bảng dòng mới).

- [ ] **Step 5: spotless, commit** `test(m2): đếm câu SQL (datasource-proxy) và helper chạy đồng thời`.

---

### Task 7: ArchUnit — các việc hoãn từ M1

**Files:**
- Modify: `mep-core/src/test/java/vn/mep/MepArchitectureRules.java`, `mep-core/src/test/java/archfixtures/**`, `mep-core/src/test/java/vn/mep/ArchitectureRulesTest.java`
- Modify (nếu cần cho fixture): `mep-core/pom.xml` thêm dependency test `jakarta.inject:jakarta.inject-api` (phiên bản do Spring Boot quản lý)

**Interfaces:**
- Consumes: quy ước thêm rule đã có (hằng `public static final ArchRule`, đưa vào `ALL`, mỗi rule một mẫu vi phạm + một mẫu hợp lệ trong `archfixtures` và test tương ứng).
- Produces: ba rule hiện có được mở rộng, giữ nguyên tên hằng.

- [ ] **Step 1: Viết fixture và test thất bại** cho từng mở rộng:
  - `NO_FIELD_INJECTION` thêm field gắn `@Value`, `jakarta.inject.Inject`, `jakarta.annotation.Resource` (so theo tên annotation). Vi phạm: một lớp cho mỗi annotation. Hợp lệ: `record` có `@Value` trên component (annotation lan xuống field của record — không được tính), constructor có tham số `@Value`.
  - `CONTROLLERS_DO_NOT_USE_REPOSITORIES` đổi sang "không phụ thuộc" (`dependOnClassesThat`) các lớp: con của `org.springframework.data.repository.Repository`, gắn (kể cả meta) `@Repository`, hoặc là `JdbcClient`, `JdbcTemplate`, `NamedParameterJdbcTemplate`, `jakarta.persistence.EntityManager`. Vi phạm: controller dùng lớp `@Repository` tự viết bằng `JdbcClient`; controller dùng trực tiếp `JdbcClient`. Hợp lệ: controller gọi service.
  - `NO_SYSTEM_CLOCK` thêm: cấm gọi `System.currentTimeMillis()` ở mọi nơi; cấm `Clock.systemUTC()`, `Clock.systemDefaultZone()`, `Clock.system(ZoneId)` ngoài lớp gắn (kể cả meta) `@Configuration`. Vi phạm: service gọi `System.currentTimeMillis()`, service gọi `Clock.systemUTC()`. Hợp lệ: lớp `@Configuration` khai báo bean `Clock`. `System.nanoTime()` vẫn được phép (đo khoảng thời gian).

- [ ] **Step 2: Chạy thấy đỏ** `./mvnw -B test -pl mep-core -Dtest=ArchitectureRulesTest`.

- [ ] **Step 3: Sửa ba rule**, cập nhật mô tả (`because(...)`) tiếng Việt.

- [ ] **Step 4: Chạy** `./mvnw -B clean verify` → PASS; code main (gồm `TimeConfiguration`) không vi phạm.

- [ ] **Step 5: spotless, commit** `feat(m2): mở rộng rule ArchUnit — @Value/@Inject/@Resource, repository tự viết, Clock.system*`.

---

### Task 8: Tài liệu, quy ước DB, ADR và cổng M2

**Files:**
- Create: `docs/adr/0010-khoa-chinh-uuidv7-va-tenant-id-uuid.md`, `docs/adr/0011-rls-bien-phien-va-role-database.md`, `docs/adr/0012-nhan-dung-chung-trong-platform.md` (theo `docs/adr/0000-template.md`, trạng thái "Đã chấp nhận", ngày 2026-11-22)
- Modify: `docs/README.md` (bảng ADR)
- Create: `docs/db/quy-uoc.md`
- Modify: `.claude/skills/mep-migration/scripts/new-migration.mjs`, `.claude/skills/mep-migration/SKILL.md`, `.claude/rules/flyway-migrations.md`, `.claude/hooks/check-conventions.mjs`
- Modify: `.claude/rules/testing.md`, `.claude/rules/java-backend.md`, `.claude/agents/mep-test-engineer.md`
- Modify: `.claude/CLAUDE.md`, `CLAUDE.md`, `docs/phases/base/README.md`

**Interfaces:**
- Consumes: mọi quyết định của Task 1–7 (tên role, biểu thức policy, SQLSTATE `MEP01–03`, `TenantContext`, `@MepIntegrationTest`, `SchemaLintIT`, `SqlCounter`).

- [ ] **Step 1: ADR**
  - 0010: khóa chính `uuid` v7 sinh ở ứng dụng (`@UuidGenerator(style = VERSION_7)`), `tenant_id uuid`; lý do (không lộ số lượng, chuyển tenant sang DB riêng không đổi id, index tuần tự hơn v4); hệ quả (id null trước khi lưu, `equals` theo id, `@Version Long` để Spring Data nhận biết bản ghi mới).
  - 0011: ba role và quyền (owner chạy Flyway, app NOBYPASSRLS, readonly), FORCE RLS, biến phiên `app.tenant_id` đặt bằng `set_config(…, true)` trong `JpaDialect.beginTransaction` cùng `lock_timeout`/`statement_timeout` (api 5s/30s, worker 10s/5m), biểu thức `nullif(…)` đóng mặc định; hệ quả: mọi truy cập DB nằm trong transaction; migration dữ liệu trên bảng tenant phải tự đặt `app.tenant_id` vì FORCE RLS áp cả owner; worker đa tenant dùng hàm `SECURITY DEFINER` (làm ở M5). Bổ sung ADR 0004, không thay thế.
  - 0012: nhân dùng chung đặt trong `platform`, mở bằng `@NamedInterface("kernel")`; module muốn dùng khai báo `"platform :: kernel"` trong `allowedDependencies`; không thêm module Maven.
- [ ] **Step 2: `docs/db/quy-uoc.md`** — tên bảng/cột (snake_case tiếng Anh theo `docs/thuat-ngu.md`), cột chung (`id`, `tenant_id`, `version`, `created_at/by`, `updated_at/by` đều `not null`, không `default now()` — ứng dụng đặt theo `Clock`), mẫu đầu–dòng chứng từ (bảng dòng có `<đầu>_id` + FK + index trong cùng schema), tham chiếu chéo schema chỉ lưu id không FK, `timestamptz`, trạng thái `text` + `check` (không enum PG), chuỗi có giới hạn nghiệp vụ dùng `varchar(n)`, tiền/đơn giá/số lượng, mẫu RLS đầy đủ, bảng global (`-- global:` + comment `global: …`), hàm trigger dùng chung và SQLSTATE `MEP01–03`, quyền (default privileges — bảng chỉ thêm thì `revoke update, delete`), comment tiếng Việt cho mọi bảng; mục "Máy kiểm" trỏ `SchemaLintIT` và bảng luật.
- [ ] **Step 3: Script và quy tắc migration** — `new-migration.mjs`: bỏ các dòng "KHUNG MẪU", mẫu `--table` theo `docs/db/quy-uoc.md` (audit `not null` không default, `version bigint not null`, policy `nullif`, `force row level security`, comment bảng), mẫu `--document` dùng `plt.forbid_delete_unless_draft()` và `plt.forbid_change_when_posted()` thay hàm riêng mỗi schema, `status text … check`. Chạy thử script cho một schema vào thư mục tạm/`--dry-run` (nếu có) để xác nhận đầu ra, không để lại file. `SKILL.md`, `rules/flyway-migrations.md` khớp mẫu mới. Hook `check-conventions.mjs`: thêm cảnh báo khi bảng có `tenant_id` thiếu `force row level security` hoặc policy thiếu `nullif(` (chỉ báo sớm; chốt chặn là `SchemaLintIT`).
- [ ] **Step 4: Quy tắc test/backend** — `rules/testing.md`: bảng "Loại test" thêm dòng kiến trúc `ArchitectureRulesTest` và dòng `SchemaLintIT`; dòng "Tích hợp DB" dùng `@MepIntegrationTest` (container chung, kết nối `mep_app`), `TenantFixtures`, `MutableClock`, `SqlCounter`, `Concurrency`. `rules/java-backend.md`: mục Multi-tenant nêu `TenantContext` và việc transaction tự đặt biến phiên; quy tắc ArchUnit mở rộng ở Task 7. `agents/mep-test-engineer.md` nhắc `ArchitectureRulesTest`, `SchemaLintIT`, `@MepIntegrationTest`.
- [ ] **Step 5: `CLAUDE.md` và `.claude/CLAUDE.md`** — `.claude/CLAUDE.md`: xóa hai dòng "Kiểu khóa chính, kiểu `tenant_id`" và "Biến phiên RLS và cách đặt trong transaction" khỏi "Điểm chưa chốt", thêm dòng lịch sử ngày 2026-11-22. `CLAUDE.md`: dòng RLS dẫn ADR 0011; "Bẫy đã biết" thêm: FORCE RLS áp cả `mep_owner` (migration dữ liệu phải đặt `app.tenant_id`), truy cập DB ngoài transaction thấy 0 dòng, module dùng kernel khai báo `"platform :: kernel"`.
- [ ] **Step 6: Cổng M2** — `./mvnw -B clean verify` với Docker → xanh, ghi số test từng plugin và số test bị bỏ qua. Cố ý phá: thêm tạm `mep-core/src/test/resources/db/testmigration/V202611221490__tst_lint_probe.sql` tạo bảng `tst.lint_probe (id uuid primary key, tenant_id uuid not null)` có comment nhưng không bật RLS → `SchemaLintIT.everyMigratedTableFollowsTheConventions` đỏ với `RLS_NOT_ENABLED`, `RLS_NOT_FORCED`, `TENANT_POLICY_MISSING`; xóa file → xanh lại.
- [ ] **Step 7: Tiến độ** — `docs/phases/base/README.md`: đánh dấu `[x]` M2 (kèm ADR 0010–0012), trạng thái `Đang làm — M3`, thêm dòng nhật ký 2026-11-22 (số test, kết quả cố ý phá, ghi chú volume dev cần làm mới).
- [ ] **Step 8: Kiểm liên kết tài liệu** bằng script kiểm liên kết đã có trong repo (nếu có) → 0 liên kết hỏng.
- [ ] **Step 9: Commit** `docs(m2): ADR 0010–0012, quy ước database, cập nhật quy tắc và tiến độ`.
