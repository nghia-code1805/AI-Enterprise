# M6 · Vận hành và chịu tải — Kế hoạch triển khai

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Lõi và gateway chạy được như dịch vụ thật (log JSON, tracing, metric, health, tắt êm, container) và qua cổng k6: 500 người dùng hỏi `/api/updates` mỗi 15 giây cùng luồng tạo/duyệt chứng từ mẫu, p95 < 300 ms, lỗi < 0,1%.

**Architecture:** Dựa trên cơ chế có sẵn của Spring Boot 4.1 (structured logging, Micrometer, `spring-boot-starter-opentelemetry`, actuator health group); phần của MEP là nối `traceId`/`tenantId`/`userId` vào log, đặt cổng quản lý (metric) ra cổng riêng không đi qua load balancer, đóng gói Docker, dựng ngăn xếp quan sát (Prometheus + Grafana, dashboard và luật cảnh báo là code trong repo, có test chống lệch với metric thật), và kịch bản k6 chạy trên một ứng dụng đo tải dựng từ classpath test (chứng từ mẫu không có trong JAR). Mọi mục tiêu có rào chắn tự động; chỗ nào chưa có thì thêm quy tắc ArchUnit hoặc test chống lệch.

**Tech Stack:** Spring Boot 4.1.3, Micrometer (Prometheus, Tracing, OTel bridge), HikariCP, Docker (layered jar, compose profile `app` và `observability`), Prometheus, Grafana, k6 (chạy bằng Docker).

**Spec:** `docs/superpowers/specs/2026-11-22-base-be-fe-design.md`, mục "M6 · Vận hành và chịu tải". Việc chuyển sang M6 do M4 và M5 để lại: `docs/phases/base/README.md` (dòng nhật ký 2026-11-24 và 2026-11-25) và memory `project-base-m1-viec-de-sau` (mục M6).

## Global Constraints

- JDK 21 (`C:\Program Files\Java\jdk-21.0.12.1`; Bash: `export JAVA_HOME='/c/Program Files/Java/jdk-21.0.12.1'; export PATH="$JAVA_HOME/bin:$PATH"`). Build bằng `./mvnw`; `spotless:apply` trước khi commit; sau khi đổi `pom.xml` chạy `clean`.
- Spring Boot giữ nhánh 4.1.x (4.1.3). Phiên bản thư viện mới thêm lấy từ BOM của Boot, không ghi số phiên bản trong pom nếu BOM đã quản lý.
- Tên lớp, bảng, cột, metric bằng tiếng Anh; tài liệu, Javadoc, comment, thông điệp cho người dùng bằng tiếng Việt có dấu đầy đủ. Quy ước: `.claude/rules/*.md`, `CLAUDE.md` gốc.
- `traceId` giữ dạng 32 ký tự hex thường, hai tên cũ không đổi: MDC key `traceId`, request attribute `vn.mep.traceId` (`TraceIds`); thân `ProblemDetail`, dòng `plt.audit_log.trace_id`, dòng log của cùng một request phải mang cùng một giá trị.
- Không đưa `tenantId`/`userId` vào nhãn (tag) của metric Prometheus (bùng nổ số chuỗi, lộ id): chỉ vào log và trace.
- Không thêm endpoint công khai (không xác thực) trên cổng ứng dụng. Cổng quản lý riêng chỉ phục vụ `/actuator/**`; `/api/**` ở đó phải 404.
- Mọi `@Scheduled` có `cron` phải khai `zone` (quy tắc ArchUnit mới ở Task 3). Cron theo `Asia/Ho_Chi_Minh`, không theo múi giờ JVM.
- Kết nối database của ứng dụng không bao giờ là superuser/`BYPASSRLS` (`DatabaseRoleGuard`); mọi `DataSource` mới của ứng dụng cũng qua guard này.
- Không sửa migration đã có trên `main`. M6 không cần migration mới (nếu thấy cần thì dừng và hỏi).
- Docker Desktop được phép tự bật. Không chạy `docker compose down -v` ở project `mep` (dữ liệu dev); thử compose bằng project riêng `-p mep-m6check` với cổng khác.
- Test cần Docker đặt tên `*IT` và gắn `@MepIntegrationTest`/`@MepWorkerIntegrationTest`; không tạo context Spring khác nhau không cần thiết (mỗi context cache một pool Hikari); test `POST` dùng `ApiRequests.postJson`.
- Commit mỗi task; trailer theo model đang chạy; không `--no-verify`, không `--amend`, không push.

## Quyết định có chủ ý (ruling của controller, ghi vào ADR 0019 ở Task 11)

1. **Metric ra cổng quản lý riêng, không dùng token.** `management.server.port` khác cổng ứng dụng (`MEP_API_MANAGEMENT_PORT` 8182, `MEP_WORKER_MANAGEMENT_PORT` 8183, `MEP_GATEWAY_MANAGEMENT_PORT` 8191); chuỗi bảo mật cho phép `/actuator/**` không xác thực **chỉ** khi request đến cổng quản lý (so `request.getLocalPort()`); trên cổng ứng dụng giữ nguyên (health công khai, phần còn lại cần `platform.actuator:read`, gateway từ chối). Lý do: Prometheus không có token người dùng; thêm client Keycloak cho Prometheus buộc đổi realm đã import và không áp dụng được cho gateway (không phải resource server). Chi phí nếu sai: metric đọc được không xác thực trong mạng nội bộ; triển khai thật phải không route cổng quản lý ra ngoài (ghi ở `docs/ops/trien-khai.md`) và metric không mang `tenantId` (Global Constraints). Cổng 8180/8181/8190 giữ nguyên.
2. **Tracing: lan truyền và gắn log, xuất span tùy chọn.** `management.tracing.sampling.probability` mặc định 1.0 ở dev, 0.1 mặc định chạy thật; không có OTLP endpoint thì không xuất (không thêm collector/Tempo vào compose: spec chỉ đòi Prometheus + Grafana). Worker không mở span: `WorkerScope` vẫn tự sinh `traceId` cho mỗi đoạn việc; handler outbox dùng `trace_id` của sự kiện nên log api và worker nối được bằng id. Chi phí nếu sai: chưa có trace liền mạch api → worker trong backend tracing; thêm `Observation` ở `WorkerScope` sau, không đổi hợp đồng `traceId`.
3. **Ứng dụng đo tải dựng từ classpath test**, không đưa chứng từ mẫu vào JAR: `vn.mep.testsupport.perf.PerfApplication` chạy bằng `spring-boot:test-run`. Docker image chỉ là JAR chạy thật nên k6 trên image chỉ chạy kịch bản `/api/updates`. Một JVM chạy cả `api` và `worker`. Chi phí nếu sai: số đo có worker tranh CPU với api (bất lợi hơn thật, nên an toàn); tách hai tiến trình sau nếu cần.
4. **Chạy sau proxy: `server.forward-headers-strategy=native`** (Tomcat `RemoteIpValve`) chỉ tin proxy trong `server.tomcat.remoteip.internal-proxies` (mặc định của Tomcat: dải riêng và loopback), không dùng `framework` (tin mọi nguồn). Chi phí nếu sai: `client_ip` của nhật ký là địa chỉ proxy; cấu hình lại dải proxy tin cậy là đủ.
5. **`statement_timeout`/`lock_timeout` mặc định của phiên đặt ở Hikari `connection-init-sql`**, không đặt ở URL JDBC: URL dùng chung với Flyway (`spring.flyway.url`), mà migration dài không được phép bị cắt. Giá trị trong transaction vẫn do `TenantSessionJpaDialect` đặt theo từng transaction và đè giá trị phiên.
6. **Số hiệu ADR của M6 là 0019**; 0018 để dành cho ADR frontend của M7 (spec và memory đã ghi).

## Review Focus

Đầu vào hoặc tình huống spec không nói nhưng người vận hành sẽ gặp, từ dễ dính nhất:

1. **Cổng quản lý lộ ra ngoài.** `/api/**`, `/v3/api-docs` trên cổng quản lý phải 404; `/actuator/prometheus` trên cổng ứng dụng vẫn 401/403 như cũ. Test ở Task 7.
2. **`traceId` lệch giữa các nơi** (log, `ProblemDetail`, `audit_log`, lỗi 401 do chuỗi bảo mật, lần chuyển `/error`) khi bật tracing; request mang `traceparent` giả (độ dài sai, toàn số 0). Test ở Task 4.
3. **`X-Forwarded-For` giả từ nguồn không tin cậy** không được vào `audit_log.client_ip`; header nhiều giá trị/ký tự lạ vẫn được làm sạch (`sanitizeClientIp`). Test ở Task 5.
4. **Tắt êm giữa chừng:** `SIGTERM` khi request đang chạy phải cho chạy xong, health readiness chuyển `OUT_OF_SERVICE` trước khi ngừng nhận; job worker đang chạy không bị cắt giữa transaction. Test ở Task 7.
5. **Metric/dashboard/luật cảnh báo trỏ tên metric không tồn tại** (đổi tên lúc nào không ai thấy). Test chống lệch ở Task 9.

---

### Task 1: Hikari, timeout phiên database, pool của test

**Files:**
- Modify: `mep-core/src/main/resources/application.yml`, `application-worker.yml`
- Modify: `mep-core/src/test/java/vn/mep/testsupport/MepTestDatabaseConfiguration.java`, `MepPostgres.java`
- Create: `mep-core/src/test/java/vn/mep/platform/SessionDefaultsIT.java`
- Modify: `docs/phases/base/README.md` (nhật ký, ở Task 11, không ở đây)

**Interfaces:**
- Consumes: `DbSessionProperties` (`mep.db.*`), `TenantSessionJpaDialect`.
- Produces: biến môi trường `MEP_DB_POOL_SIZE` (mặc định 10), `MEP_DB_POOL_MIN_IDLE` (mặc định bằng pool size); khóa cấu hình `mep.db.session-statement-timeout` và `mep.db.session-lock-timeout` (Duration) được dùng làm giá trị `connection-init-sql`.

- [ ] **Step 1: Write the failing test** `SessionDefaultsIT` (`@MepWorkerIntegrationTest`, vì cần đọc cả cấu hình worker): (a) lấy một kết nối thẳng từ `DataSource` ngoài transaction, `show statement_timeout` = `30s`, `show lock_timeout` = `5s`; (b) trong `@Transactional` của profile api giá trị là `30s`/`5s` từ `mep.db.*` (đè lên phiên); (c) câu `pg_sleep(35)` ngoài transaction bị hủy với SQLState `57014` (dùng `statement_timeout` thấp bằng cách đặt `mep.db.session-statement-timeout=2s` qua `@TestPropertySource` trong một nested test class riêng nếu việc đó không tạo thêm context; nếu tạo thêm context thì bỏ (c) và khẳng định (a)); (d) Flyway không bị ảnh hưởng: `spring.flyway.url` không chứa `statement_timeout`.
- [ ] **Step 2: Run it to verify it fails** — `./mvnw -B -pl mep-core -am verify -DskipUTs "-Dit.test=SessionDefaultsIT" "-Dfailsafe.failIfNoSpecifiedTests=false" "-Dsurefire.failIfNoSpecifiedTests=false"`; expected: (a) thấy giá trị mặc định `0`.
- [ ] **Step 3: Implement.** `application.yml`: `spring.datasource.hikari.connection-init-sql` đặt `statement_timeout` và `lock_timeout` từ `mep.db.session-*` (mặc định `30s` và `5s`; hai câu trong một chuỗi phân tách bằng `;` nếu pgjdbc chấp nhận, nếu không thì đặt qua `DataSourceProperties`/customizer — implementer kiểm bằng test), `maximum-pool-size: ${MEP_DB_POOL_SIZE:10}`, `minimum-idle: ${MEP_DB_POOL_MIN_IDLE:${MEP_DB_POOL_SIZE:10}}`, giữ `connection-timeout: 5000`; thêm `max-lifetime` thấp hơn `idle_in_transaction`/timeout của proxy database (mặc định 30 phút là đủ, ghi lý do ở comment) và `keepalive-time: 5m`? Không thêm nếu không có lý do đo được. `application-worker.yml`: `session-statement-timeout: 5m`? Không: câu ngoài transaction của worker (claim, stats, ShedLock) đều ngắn, giữ 30s; ghi comment nói rõ vì sao job dài vẫn chạy (timeout trong transaction đè phiên).
- [ ] **Step 4: Test pool nhỏ.** `MepTestDatabaseConfiguration.mepDatabaseProperties()` thêm `spring.datasource.hikari.maximum-pool-size=5`, `minimum-idle=1`, `leak-detection-threshold=60000`, `spring.datasource.hikari.pool-name` không đặt. `MepPostgres.MAX_CONNECTIONS` từ 400 xuống 200 **chỉ khi** Step 5 xanh với giá trị đó; nếu có test đỏ vì thiếu kết nối thì giữ 400 và ghi lý do vào comment (không che rò kết nối: tìm nguồn).
- [ ] **Step 5: Run the full IT suite** — `./mvnw -B verify -DskipUTs` (nền, log ra scratchpad); mọi IT xanh; `grep -c "Apparent connection leak" ` trong log = 0. Test đa luồng cần > 5 kết nối cùng lúc (`ConnectionPoolIT`, `Concurrency`) thì chỉnh test, không chỉnh pool.
- [ ] **Step 6: Commit** `feat(m6): timeout phiên database ở Hikari, pool của test 5 kết nối có leak detection`

### Task 2: DataSource đọc cho `reporting`

**Files:**
- Create: `mep-core/src/main/java/vn/mep/platform/internal/persistence/ReportingDataSourceConfiguration.java`
- Modify: `mep-core/src/main/resources/application.yml`, `application-dev.yml` (không cần nếu mặc định đúng), `mep-core/src/main/java/vn/mep/platform/internal/persistence/DatabaseRoleGuard.java` (chỉ nếu phải nhận thêm DataSource)
- Create: `mep-core/src/test/java/vn/mep/platform/ReportingDataSourceIT.java`

**Interfaces:**
- Produces: bean `reportingDataSource` (HikariDataSource, **không** `@Primary`) và `reportingJdbcClient` (`JdbcClient`), khóa `mep.reporting.datasource.{url,username,password,maximum-pool-size}`; mặc định url = url chính, user `mep_readonly`/mật khẩu `mep_readonly` (dev). Biến môi trường `MEP_REPORTING_DB_URL`, `MEP_REPORTING_DB_USER`, `MEP_REPORTING_DB_PASSWORD`.
- Consumes: `DatabaseRoleGuard` (từ chối superuser/`BYPASSRLS`).

- [ ] **Step 1: Write the failing test** `ReportingDataSourceIT`: (a) context có đúng một `DataSource` `@Primary` và nó kết nối bằng `mep_app` (`select current_user`), `reportingDataSource` kết nối bằng `mep_readonly`; Flyway/JPA vẫn dùng bean chính; (b) trên `reportingJdbcClient`, `insert` vào `plt.job_run` bị từ chối (SQLState `42501`); (c) ngoài transaction/không đặt `app.tenant_id`, đọc bảng có RLS thấy 0 dòng, trong transaction có `set_config('app.tenant_id', <tenant>, true)` thấy dòng của tenant đó và không thấy tenant khác (dùng `TenantFixtures`); (d) `mep.reporting.datasource.username=postgres` làm context không khởi động (kiểm bằng `ApplicationContextRunner`/test đơn vị của guard, không dựng context thứ hai nặng).
- [ ] **Step 2: Run it to verify it fails** (lệnh như Task 1, `-Dit.test=ReportingDataSourceIT`).
- [ ] **Step 3: Implement.** Bean chính phải được khai tường minh `@Primary` (Boot lùi `DataSourceAutoConfiguration` khi có `DataSource` khác: khai `DataSourceProperties` + `@ConfigurationProperties("spring.datasource.hikari")` cho bean chính để giữ hành vi hiện có, hoặc dùng `@ConditionalOnMissingBean`-an-toàn; implementer chọn cách giữ nguyên `spring.datasource.*`). Pool đọc nhỏ (`maximum-pool-size` 5, `minimum-idle` 0), cùng `connection-init-sql` timeout như Task 1, `readOnly=true` ở Hikari. Đặt trong `platform.internal.persistence` (dùng lại `DatabaseRoleGuard`); module `reporting` dùng bằng `@Qualifier("reportingJdbcClient")`. `reporting` chưa có code nên chưa cần đụng module này; ghi trong Javadoc cách dùng và bẫy RLS (đọc ngoài transaction có tenant thấy 0 dòng). Gắn bean cho cả profile api và worker (pool tạo lười, không giữ kết nối khi chưa dùng).
- [ ] **Step 4: Run** `ReportingDataSourceIT`, `DatabaseRolesIT`, `ModularityTests`, `ArchitectureRulesTest` — xanh.
- [ ] **Step 5: Commit** `feat(m6): DataSource chỉ đọc cho reporting (mep_readonly), qua DatabaseRoleGuard`

### Task 3: Job — múi giờ cron và metric; counter lỗi quét outbox và lỗi API

**Files:**
- Modify: `IdempotencyPurgeJob`, `OutboxPurgeJob`, `ChangeFeedPurgeJob`, `JobRunPurgeJob` (mỗi `@Scheduled` thêm `zone`), `application-worker.yml` (`mep.jobs.zone`)
- Modify: `JobRunner` (metric), `OutboxPoller`/`OutboxMetrics` (counter lỗi quét), `ApiProblems` (counter lỗi API)
- Modify: `mep-core/src/test/java/vn/mep/MepArchitectureRules.java`, `ArchitectureRulesTest.java` (quy tắc mới và fixture)
- Test: `JobRunnerIT` (mở rộng), `OutboxProcessorIT` hoặc test đơn vị mới của poller, `ApiErrorHandlingIT` (mở rộng)

**Interfaces:**
- Produces (tên Micrometer → tên Prometheus): `mep.job.runs{job,result=success|failure}` → `mep_job_runs_total`; `mep.job.duration{job}` (Timer) → `mep_job_duration_seconds_*`; `mep.outbox.scan.errors` → `mep_outbox_scan_errors_total`; `mep.api.errors{code,status}` → `mep_api_errors_total` (nhãn `code` là mã `MEP-…` của `ErrorCode`, hữu hạn). Khóa `mep.jobs.zone` mặc định `Asia/Ho_Chi_Minh`; quy tắc ArchUnit `SCHEDULED_CRON_HAS_ZONE`.

- [ ] **Step 1: Write the failing tests.** (a) ArchUnit `SCHEDULED_CRON_HAS_ZONE`: mọi phương thức gắn `@Scheduled` có `cron` không rỗng phải có `zone` không rỗng; thêm fixture vi phạm trong `ArchFixtures` theo mẫu các quy tắc trước (quy tắc đỏ trên fixture, xanh trên code thật — sau Step 3). (b) `JobRunnerIT`: chạy một job thành công và một job ném lỗi, `MeterRegistry` có `mep.job.runs` đếm đúng theo `result` và Timer ghi một mẫu; nhãn không có tenant. (c) Poller: khi `OutboxProcessor.processBatch()` ném `RuntimeException`, `mep.outbox.scan.errors` tăng 1 và lần quét sau vẫn chạy (không nuốt mất lỗi ở log). (d) `ApiErrorHandlingIT`: một lỗi `MEP-API-NOT-FOUND` và một `MEP-API-VALIDATION` tăng `mep.api.errors` đúng nhãn `code` và `status`; kể cả lỗi dựng ở filter (401 do chuỗi bảo mật) vì nó đi qua `ApiProblems`.
- [ ] **Step 2: Run each to verify they fail.**
- [ ] **Step 3: Implement.** `zone = "${mep.jobs.zone:Asia/Ho_Chi_Minh}"` ở bốn job; `JobRunner` đăng ký metric bằng `MeterRegistry` (inject qua constructor; nhãn `job` là tên job, hữu hạn); đếm lỗi quét ở nơi `OutboxPoller` đang `log.error`; `ApiProblems` đếm ở chỗ dựng `ProblemDetail` chung (một điểm, không rải); gom tên metric thành hằng số ở lớp metric tương ứng để dashboard (Task 9) dùng cùng tên.
- [ ] **Step 4: Run** `ArchitectureRulesTest`, `JobRunnerIT`, `OutboxProcessorIT`, `ApiErrorHandlingIT`, `ApiProblemsTest` — xanh.
- [ ] **Step 5: Commit** `feat(m6): cron job theo múi giờ nghiệp vụ, metric job, counter lỗi quét outbox và lỗi API`

### Task 4: Tracing OpenTelemetry và nguồn của `traceId`

**Files:**
- Modify: `mep-core/pom.xml`, `mep-integration/pom.xml` (`spring-boot-starter-opentelemetry`)
- Modify: `TraceIds`, `TraceIdFilter`, `WebConfiguration` (thứ tự filter), `AuditOriginFilter` (nếu cần), `application.yml` (`management.tracing.*`, `management.opentelemetry.*`)
- Create: `mep-core/src/test/java/vn/mep/platform/TraceIdPropagationIT.java`; `mep-integration/src/test/java/.../CoreCallTracingTest.java`

**Interfaces:**
- Consumes: `TraceIds.MDC_KEY`, `TraceIds.REQUEST_ATTRIBUTE`, `TraceIdFilter`, `AuditOriginFilter`, `PlatformApi.publish` (lưu `trace_id` của request vào sự kiện outbox).
- Produces: `TraceIds.current(request)` trả `traceId` của span đang chạy khi có tracer, ngược lại sinh như cũ; khóa `management.tracing.sampling.probability` (`${MEP_TRACING_SAMPLING:0.1}`; profile dev 1.0), `management.opentelemetry.tracing.export.otlp.endpoint` đọc từ `MEP_OTLP_ENDPOINT` (rỗng = không xuất).

- [ ] **Step 1: Write the failing test** `TraceIdPropagationIT`. Observation filter của Boot không chạy ở MockMvc nên dùng máy chủ thật: tạo meta-annotation `@MepWebServerIntegrationTest` ở `vn.mep.testsupport` (= `@MepWorkerIntegrationTest` + `webEnvironment = RANDOM_PORT` + `management.server.port=0`) và dùng lại nguyên cấu hình đó ở Task 5 và 7 để ba nhóm test chia sẻ một context (mỗi context giữ một pool): (a) request thường: `traceId` trong `ProblemDetail` của lỗi 404 = MDC `traceId` ghi lại ở một dòng log trong request (dùng `OutputCaptureExtension` hoặc appender test) = `trace_id` của dòng `plt.audit_log` do một `POST` mẫu tạo ra = `trace_id` của dòng `plt.outbox_event` cùng request; (b) request mang `traceparent` hợp lệ: cả bốn nơi mang đúng trace id đó; (c) `traceparent` sai (độ dài sai, toàn số 0, không hex): bị bỏ qua, sinh id mới 32 hex, không lỗi 400/500; (d) 401 do chuỗi bảo mật (không token) và lần chuyển `/error` cũng mang cùng `traceId` như nhau trong `ProblemDetail` và header phản hồi nếu có; (e) hai request liên tiếp trên cùng luồng không rò MDC (`traceId` của request trước không còn).
- [ ] **Step 2: Run to verify it fails** (trước khi thêm starter, test (b) đỏ).
- [ ] **Step 3: Implement.** Thêm starter; cẩn thận hai cái bẫy đã biết: observation filter của Boot đứng ở `HIGHEST_PRECEDENCE + 1`, trùng chỗ `AuditOriginFilter` (xem `WebConfiguration`), và `TraceIdFilter` hiện đứng **trước** nên đặt MDC trước khi span mở (tracer sẽ ghi đè MDC `traceId` bằng id của nó rồi trả về giá trị cũ khi span đóng). Hướng: `TraceIdFilter` đứng ngay sau observation filter và lấy id từ `Tracer.currentSpan()` (Micrometer `Tracer` là bean tùy chọn, `ObjectProvider`), lùi về sinh ngẫu nhiên khi không có span; giữ lỗi 401 từ chuỗi bảo mật mang đúng id (chuỗi bảo mật đứng sau). Nếu thứ tự này làm test (d) đỏ thì implementer ghi lại lựa chọn khác trong báo cáo. `PlatformApi.publish` đã đọc `trace_id` từ `TraceIds`/MDC — kiểm không đổi hành vi. Gateway: `RestClient.Builder` của Boot tự thêm `traceparent` khi có tracing; `CoreCallTracingTest` (không cần Docker) dựng `MockRestServiceServer` hoặc server nhỏ, khẳng định request ra lõi có header `traceparent`. Không thêm collector vào compose.
- [ ] **Step 4: Run** `TraceIdPropagationIT`, `ApiErrorHandlingIT`, `AuditLogIT`, `OutboxProcessorIT`, `SecurityWebIT`, test gateway — xanh.
- [ ] **Step 5: Commit** `feat(m6): tracing OpenTelemetry, traceId lấy từ span, gateway lan truyền traceparent`

### Task 5: Chạy sau proxy và cấu hình cho production

**Files:**
- Modify: `application.yml` (`server.forward-headers-strategy`, `mep.security.jwk-set-uri`, `mep.security.user-clients`), `application-dev.yml`
- Modify: `SecurityConfiguration` (decoder dùng `jwk-set-uri` nếu khai), `MepSecurityProperties`, `MepJwtAuthenticationConverter` (allowlist client người dùng)
- Modify: `mep-integration/.../CoreApiClientConfiguration.java`, `mep-integration/src/main/resources/application.yml` (`MEP_OIDC_TOKEN_URI`, chặn secret dev)
- Test: `ForwardedHeadersIT` (mới, `RANDOM_PORT`), `MepJwtAuthenticationConverterTest`, `MepSecurityPropertiesTest`, test gateway (`GatewayStartupGuardTest` mới)

**Interfaces:**
- Produces: `MEP_TRUSTED_PROXIES` (regex nối vào `server.tomcat.remoteip.internal-proxies`, rỗng = mặc định của Tomcat); `mep.security.jwk-set-uri` (tùy chọn, `MEP_OIDC_JWK_SET_URI`; khi có thì dùng thay `{issuer}/protocol/openid-connect/certs`, vẫn kiểm `iss` theo `issuer-uri`); `mep.security.user-clients` (danh sách `azp` được phép cho token có `tenant_id`; mặc định production `mep-web`, profile dev thêm `mep-dev-cli`); gateway: `MEP_OIDC_TOKEN_URI` (tùy chọn) và từ chối khởi động nếu `client-secret` còn là giá trị dev mà profile `dev` không bật.

- [ ] **Step 1: Write the failing tests.** (a) `ForwardedHeadersIT` (`@MepWebServerIntegrationTest`, Tomcat thật): `GET /api/updates` có token, header `X-Forwarded-For: 203.0.113.7` từ loopback (tin cậy) → `plt.audit_log`/`AuditOrigin.clientIp` của request ghi `203.0.113.7` (dùng endpoint mẫu có ghi `@AuditTrail`); khi `server.tomcat.remoteip.internal-proxies=10\.9\.9\.9` (loopback không tin) header bị bỏ, ghi địa chỉ kết nối; giá trị nhiều chặng, IPv6 và chuỗi rác được làm sạch như `sanitizeClientIp`; metadata `GET /.well-known/oauth-protected-resource` có `resource` theo `X-Forwarded-Proto`/`Host` khi proxy tin cậy gửi, và theo `Host` thật khi không. Hai kịch bản tin/không tin cậy đòi hai giá trị cấu hình: dùng hai test class riêng và chấp nhận thêm một context, hoặc một `@Nested` — chọn cách ít context nhất. (b) Converter: token có `tenant_id` và `azp=mep-dev-cli` bị 401 khi `user-clients=[mep-web]`; `azp=mep-web` qua; token dịch vụ (không `tenant_id`) không chịu ràng buộc này. (c) `JwtDecoder` dùng `jwk-set-uri` khi khai (đọc URL của decoder qua test đơn vị cấu hình) và vẫn từ chối `iss` sai. (d) `GatewayStartupGuardTest` (`ApplicationContextRunner`): secret dev + không có profile `dev` → context lỗi với thông điệp nói rõ biến cần đặt; có profile `dev` hoặc secret khác → khởi động.
- [ ] **Step 2: Run each to verify it fails.**
- [ ] **Step 3: Implement.** `application.yml`: `server.forward-headers-strategy: native` và `server.tomcat.remoteip.internal-proxies: ${MEP_TRUSTED_PROXIES:...}` (nếu để mặc định Tomcat thì không khai khóa, tránh viết lại regex của Tomcat sai). Allowlist mặc định chặt, `application-dev.yml` mở thêm `mep-dev-cli`; các test của lõi dùng token của `LocalJwtIssuer`/Keycloak với `azp` nào thì chỉnh cấu hình test cho khớp (`@MepIntegrationTest` hoặc `application` của test) thay vì nới mặc định. Gateway: fail-fast bằng `SmartInitializingSingleton`/`EnvironmentPostProcessor` đơn giản; `CoreApiClientConfiguration` dùng `MEP_OIDC_TOKEN_URI` khi khai (compose cần gọi `http://keycloak:8080/...` trong khi `iss` vẫn `http://localhost:8280/...`).
- [ ] **Step 4: Run** các test trên cùng `SecurityWebIT`, `KeycloakIT`, `AuthorizationGateIT`, `CoreApiClientTimeoutTest` — xanh.
- [ ] **Step 5: Commit** `feat(m6): chạy sau proxy (forward headers tin cậy), jwk-set-uri tùy chọn, allowlist client người dùng, gateway từ chối secret dev ngoài profile dev`

### Task 6: Log JSON và MDC `tenantId`/`userId`

**Files:**
- Modify: `application.yml`, `application-dev.yml` (`logging.structured.*`), `TenantContextFilter` (đặt/gỡ MDC), `WorkerScope` (MDC trong đoạn việc worker), `ApiExceptionHandler`/`ApiProblems` (khách hàng ngắt kết nối)
- Create: `mep-core/src/test/resources/logback-test.xml` (hạ nhiễu, nếu cần)
- Test: `StructuredLoggingIT` (mới), `TenantContextFilterTest` (mở rộng), `WorkerScopeTest` (mở rộng), `ApiErrorHandlingIT` (client ngắt kết nối)
- Modify: `mep-integration/src/main/resources/application.yml` (cùng định dạng log)

**Interfaces:**
- Produces: MDC key `tenantId`, `userId` (UUID dạng chuỗi) có trong mọi dòng log khi có người dùng/tenant; dòng log console JSON mặc định (production), văn bản thường ở profile `dev`.

- [ ] **Step 1: Write the failing tests.** (a) `StructuredLoggingIT` (`OutputCaptureExtension` trên console, hoặc appender): gọi một API có token → các dòng log của request là JSON hợp lệ một dòng, có `traceId` và `tenantId`/`userId` đúng với token, có timestamp ISO-8601, không có lẫn dòng văn bản; log lỗi `ERROR` có trường stack trace dạng chuỗi, không vỡ thành nhiều dòng; request không đăng nhập (401): có `traceId`, không có `tenantId`/`userId`. (b) `TenantContextFilterTest`: MDC `tenantId`/`userId` được đặt trong lúc xử lý và gỡ về giá trị trước đó kể cả khi lỗi (không rò sang request sau trên cùng luồng). (c) `WorkerScopeTest`: trong `callInTenant` MDC có `tenantId` (không có `userId` thật: dùng tên `SystemActor`? — chọn khóa `actor` thay vì giả `userId`; ghi lại lựa chọn), xong thì trả về như cũ. (d) Client ngắt kết nối giữa chừng (mô phỏng bằng ngoại lệ `DisconnectedClientHelper` nhận ra, ví dụ `ClientAbortException`): ghi log mức `DEBUG`/`INFO` không stack, không còn `ERROR`, không cố ghi thân lỗi; lỗi khác vẫn `ERROR` kèm `traceId`.
- [ ] **Step 2: Run each to verify it fails.**
- [ ] **Step 3: Implement.** `logging.structured.format.console: ecs` (hoặc `logstash`; chọn định dạng mà Boot đưa toàn bộ MDC thành trường — kiểm bằng test (a); ghi lựa chọn và lý do vào ADR 0019). Profile `dev` đặt lại thành văn bản thường bằng cách Boot cho phép (khóa rỗng/không đặt); in `traceId` ở mẫu văn bản dev. `TenantContextFilter` đặt MDC sau khi xác thực xong và gỡ trong `finally` (cùng mẫu `TraceIdFilter`). Nhiễu log trong test (HHH000247 và các WARN lặp) hạ bằng `logback-test.xml` nếu có; không che WARN/ERROR thật. Gateway cùng định dạng, MDC `traceId` lấy từ tracer.
- [ ] **Step 4: Run** các test trên cùng toàn bộ `*Test` đơn vị (định dạng log đổi không được làm test khác đỏ vì so chuỗi log).
- [ ] **Step 5: Commit** `feat(m6): log JSON có traceId/tenantId/userId, client ngắt kết nối không còn ERROR`

### Task 7: Cổng quản lý, health group, tắt êm

**Files:**
- Modify: `application.yml`, `application-api.yml`, `application-worker.yml`, `mep-integration/.../application.yml` (`management.server.port`, `management.endpoint.health.group.*`, `server.shutdown: graceful`, `spring.lifecycle.timeout-per-shutdown-phase`)
- Modify: `SecurityConfiguration` (lõi), `GatewaySecurityConfiguration` (gateway): luật theo cổng quản lý
- Create: `ManagementPortIT` (lõi, `RANDOM_PORT` + `management.server.port` ngẫu nhiên), `GatewayManagementTest`, `GracefulShutdownIT`
- Modify: `SecurityWebIT`, `WorkerProfileIT`, `GatewaySecurityTest` nếu giả định cổng chung (các test chạy MockMvc vẫn dùng cổng ứng dụng: không đổi hành vi của chúng)

**Interfaces:**
- Produces: `MEP_API_MANAGEMENT_PORT` (8182), `MEP_WORKER_MANAGEMENT_PORT` (8183), `MEP_GATEWAY_MANAGEMENT_PORT` (8191); health group `liveness` (chỉ `livenessState`) và `readiness` (`readinessState` + `db`; gateway chỉ `readinessState`); `management.endpoints.web.exposure.include: health,info,prometheus`.

- [ ] **Step 1: Write the failing tests.** (a) `ManagementPortIT` (`@MepWebServerIntegrationTest`, có worker nên có `mep_outbox_*`): trên cổng quản lý `GET /actuator/prometheus` không token → 200 và thân chứa `jvm_memory_used_bytes`, `hikaricp_connections_active`, `http_server_requests_seconds_count`, `mep_outbox_events`; thân không chứa UUID nào của tenant sau khi gọi API với hai tenant; `/actuator/health/readiness` 200 có `db`; `GET /api/me`, `/v3/api-docs`, `/anything` trên cổng quản lý → 404 (không phải 401/200); trên **cổng ứng dụng** `/actuator/prometheus` vẫn 401 không token, 403 thiếu quyền, 200 có `platform.actuator:read`. (b) `GatewayManagementTest`: cùng ý, gateway: prometheus 200 trên cổng quản lý, 403 trên cổng ứng dụng, health công khai cả hai. (c) Readiness: khi database không tới được (đổi `DataSource` trỏ cổng sai trong context test nhỏ hoặc dùng `HealthIndicator` giả) → `DOWN` 503; liveness vẫn `UP`. (d) `GracefulShutdownIT`: khởi động ứng dụng thật bằng `SpringApplicationBuilder` trên cổng ngẫu nhiên với endpoint đồng bộ chậm của test (`@RestController` test `/api/test/slow?ms=1500`), gửi request rồi gọi `context.close()` từ luồng khác: request hoàn tất 200 chứ không bị cắt; request mới sau khi bắt đầu tắt bị từ chối kết nối; chấp nhận một context thêm vì không dùng chung được. Worker: `shutdown` đang có job chạy (job thử chờ 1 giây) thì job xong rồi mới tắt (đã có `await-termination`; test xác nhận bằng `JobProbeService`).
- [ ] **Step 2: Run each to verify it fails.**
- [ ] **Step 3: Implement.** Luật bảo mật cho cổng quản lý: một `RequestMatcher` kiểm `request.getLocalPort() == <cổng quản lý>` (đọc `local.management.port` hoặc `WebServerApplicationContext`/`ManagementServerProperties`), đặt **trước** luật `/actuator/**`, cho phép `/actuator/health/**`, `/actuator/info`, `/actuator/prometheus` không xác thực, mọi thứ khác trên cổng đó `denyAll` hoặc để 404 (Spring MVC không có handler thì 404; xác minh `/api/**` ra 404 chứ không 401). Nếu `management.server.port` không khai (test MockMvc, không có cổng riêng) thì matcher không bao giờ khớp. Nếu Spring Security trong ngữ cảnh con của cổng quản lý không dùng chung chuỗi lọc như dự đoán, implementer ghi lại hành vi thực tế và chọn cách đơn giản nhất giữ đúng các khẳng định (a)–(b); không mở rộng quyền ngoài những gì test này cho phép. `server.shutdown: graceful`, `timeout-per-shutdown-phase: 30s` (worker: bằng `await-termination-period` hiện có). `management.metrics.tags.application` (`mep-core` hoặc `mep-integration`) ở cấu hình chung và `management.metrics.tags.role` (`api` ở `application-api.yml`, `worker` ở `application-worker.yml`) để Prometheus phân biệt ba target (Task 9 dùng nhãn này); `HEALTHCHECK` của Dockerfile (Task 8) phải dùng công cụ có trong ảnh, kiểm trước.
- [ ] **Step 4: Run** các test trên, `SecurityWebIT`, `WorkerProfileIT`, `GatewaySecurityTest` — xanh.
- [ ] **Step 5: Commit** `feat(m6): cổng quản lý riêng cho metric, health group có database, tắt êm`

### Task 8: Dockerfile, compose profile `app`, CI dựng ảnh

**Files:**
- Create: `mep-core/Dockerfile`, `mep-integration/Dockerfile`, `.dockerignore`, `infra/docker/README.md`
- Modify: `docker-compose.yml` (profile `app`: `core-api`, `core-worker`, `integration-gateway`; healthcheck Keycloak; bind `127.0.0.1:`), `.github/workflows/ci.yml` (job `docker-build`)
- Create: `infra/docker/smoke.sh` (dựng, chạy compose project riêng, kiểm health và gọi `/api/me` bằng token Keycloak thật, dọn dẹp)

**Interfaces:**
- Produces: ảnh `mep-core` (một ảnh dùng cho cả hai vai trò, chọn bằng `SPRING_PROFILES_ACTIVE=api|worker`) và `mep-integration`; compose service `core-api` (8180, quản lý 8182), `core-worker` (8181, 8183), `integration-gateway` (8190, 8191), chỉ chạy khi `--profile app`.
- Consumes: biến môi trường của Task 1, 5, 7; `MEP_OIDC_ISSUER`, `MEP_OIDC_JWK_SET_URI`, `MEP_OIDC_TOKEN_URI`.

- [ ] **Step 1: Write the failing check** — `infra/docker/smoke.sh` (bash, chạy được ở Git Bash và CI): `./mvnw -B package -DskipTests` → `docker build` hai ảnh → `docker compose -p mep-m6check --profile app up -d` với `POSTGRES_PORT`, `KEYCLOAK_PORT`, `MEP_API_PORT`… khác mặc định → chờ readiness của ba dịch vụ trên cổng quản lý → lấy token `sales.a` ở cổng Keycloak của project thử → `GET /api/me` trên core-api trả 200 và đúng `tenantId` → gateway `readiness` UP → thân log của core-api là JSON có `traceId` → `docker compose -p mep-m6check down -v` (chỉ project này). Trước khi có Dockerfile script thất bại ở bước `docker build`.
- [ ] **Step 2: Run it to verify it fails** (`bash infra/docker/smoke.sh`).
- [ ] **Step 3: Implement.** Dockerfile nhiều giai đoạn dùng JAR đã build (`COPY mep-core/target/mep-core-*.jar`) tách lớp bằng chế độ công cụ của Boot (`java -Djarmode=tools -jar … extract --layers --launcher`; implementer kiểm lệnh đúng cho Boot 4.1), nền `eclipse-temurin:21-jre`, chạy người dùng không phải root, `ENV TZ=Asia/Ho_Chi_Minh`, `JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"`, `EXPOSE`, `HEALTHCHECK` gọi readiness trên cổng quản lý. Compose: môi trường cho issuer là `http://localhost:8280/realms/mep` (khớp `iss` của token do client ngoài lấy) nhưng `MEP_OIDC_JWK_SET_URI`/`MEP_OIDC_TOKEN_URI` trỏ `http://keycloak:8080/...`; Keycloak cần `KC_HOSTNAME` (URL công khai) và `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true` để `iss` luôn là URL công khai dù gọi qua mạng compose — implementer kiểm bằng `smoke.sh` và ghi giá trị đúng. `core-worker` khởi động sau `core-api` khỏe (`depends_on: condition: service_healthy`) vì Flyway chỉ chạy ở api. Cổng `postgres` và `keycloak` bind `127.0.0.1:`; thêm healthcheck cho Keycloak (HTTP trên cổng quản lý của Keycloak, hoặc `restart: on-failure`); comment dev-only cho `KC_DB_PASSWORD`. Mặc định `docker compose up -d` (không profile) giữ nguyên hành vi cũ. CI: job `docker-build` (needs `static-and-unit`) chạy `bash infra/docker/smoke.sh`.
- [ ] **Step 4: Run** `bash infra/docker/smoke.sh` — qua toàn bộ các bước; `actionlint` cho workflow nếu có (`docker run --rm -v … rhysd/actionlint`); `./mvnw -B verify -DskipITs` vẫn xanh.
- [ ] **Step 5: Commit** `feat(m6): Dockerfile lõi và gateway, compose profile app, CI dựng ảnh và kiểm khói`

### Task 9: Ngăn xếp quan sát — Prometheus, Grafana, cảnh báo, chống lệch

**Files:**
- Modify: `docker-compose.yml` (profile `observability`: `prometheus`, `grafana`)
- Create: `infra/observability/prometheus/prometheus.yml`, `infra/observability/prometheus/alerts.yml`, `infra/observability/grafana/provisioning/datasources/prometheus.yml`, `infra/observability/grafana/provisioning/dashboards/dashboards.yml`, `infra/observability/grafana/dashboards/mep-overview.json`, `mep-outbox-jobs.json`
- Create: `mep-core/src/test/java/vn/mep/platform/ObservabilityAssetsIT.java`, `infra/observability/README.md`

**Interfaces:**
- Consumes: tên metric thật của Task 3, 7 (`mep_job_runs_total`, `mep_job_duration_seconds_*`, `mep_outbox_events`, `mep_outbox_pending_oldest_age_seconds`, `mep_outbox_lag_seconds_*`, `mep_outbox_handler_runs_total`, `mep_outbox_scan_errors_total`, `mep_api_errors_total`, `http_server_requests_seconds_*`, `hikaricp_connections_*`, `jvm_*`).
- Produces: Prometheus trên 9090, Grafana trên 3000 (đổi bằng `PROMETHEUS_PORT`, `GRAFANA_PORT`), chỉ bind `127.0.0.1`; scrape ba cổng quản lý (`host.docker.internal` khi chạy ứng dụng ngoài compose, tên service khi dùng profile `app`).

- [ ] **Step 1: Write the failing test** `ObservabilityAssetsIT` (`@MepWorkerIntegrationTest`): quét `GET` thân `/actuator/prometheus` qua MockMvc có quyền `platform.actuator:read` (sau khi chạy một job, một request lỗi và một sự kiện outbox để các chuỗi có mặt) → tập tên metric; đọc `alerts.yml` và các dashboard JSON, trích tên metric trong mọi `expr` (regex trên chuỗi, bỏ hàm và nhãn) → mọi tên đều có trong thân scrape (hoặc thuộc một danh sách ngoại lệ ghi rõ lý do, ví dụ metric chỉ xuất hiện khi có lỗi: khi đó test tự tạo tình huống thay vì thêm ngoại lệ); dashboard là JSON hợp lệ có `uid` duy nhất và mỗi panel có `title`; `alerts.yml` là YAML hợp lệ có ít nhất các luật: `OutboxOldestPendingTooOld` (tuổi sự kiện chờ cũ nhất > 5 phút trong 5 phút), `OutboxFailedEvents` (`mep_outbox_events{status="failed"} > 0`), `OutboxScanFailing` (`increase(mep_outbox_scan_errors_total[5m]) > 0`), `JobFailing` (`increase(mep_job_runs_total{result="failure"}[1h]) > 0`), `ApiReadinessDown`/`TargetDown` (`up == 0`), `ApiHighErrorRate` (5xx/ tổng > 1% trong 10 phút), `HikariPoolSaturated` (đã dùng ≥ 90% pool trong 5 phút). Test không phụ thuộc Prometheus/Grafana đang chạy.
- [ ] **Step 2: Run to verify it fails** (chưa có file).
- [ ] **Step 3: Implement** các file cấu hình và dashboard (JSON viết tay gọn: tổng quan HTTP rate/p95 theo `uri`, lỗi theo `code`, JVM heap/GC/luồng, Hikari active/pending, readiness; trang outbox và job: sự kiện chờ/lỗi, tuổi cũ nhất, độ trễ xử lý, kết quả handler, job thành công/thất bại và thời lượng); dùng nhãn `application` do `management.metrics.tags.application` (`mep-core`, `mep-integration`) và `role` (`api`/`worker`) đặt ở cấu hình chung để phân biệt ba target (thêm vào Task 7 nếu đã tắt; ghi lại nếu phải sửa). Compose profile `observability` mount thư mục `infra/observability`. `promtool check rules` qua Docker (`docker run --rm --entrypoint promtool -v …:/rules prom/prometheus check rules /rules/alerts.yml`) chạy trong bước dưới; không đưa vào test Java.
- [ ] **Step 4: Run** `ObservabilityAssetsIT`; `promtool check rules` và `promtool check config` bằng Docker; khởi động `docker compose -p mep-m6check --profile observability up -d` (cổng khác mặc định), gọi `GET /api/v1/targets` của Prometheus và `GET /api/health` của Grafana, rồi `down -v` project thử; không cần ảnh chụp dashboard.
- [ ] **Step 5: Commit** `feat(m6): ngăn xếp quan sát (Prometheus, Grafana, cảnh báo outbox/job), test chống lệch tên metric`

### Task 10: Kịch bản k6 và ứng dụng đo tải

**Files:**
- Create: `mep-core/src/test/java/vn/mep/testsupport/perf/PerfApplication.java`, `PerfConfiguration.java`, `mep-core/src/test/resources/application-perf.yml`
- Create: `perf/k6/updates.js`, `perf/k6/voucher-flow.js`, `perf/k6/lib/auth.js`, `perf/k6/run.sh`, `perf/k6/README.md`
- Modify: `mep-core/pom.xml` (cấu hình `spring-boot:test-run` nếu cần `mainClass`)
- Test: `PerfApplicationIT` (khởi động ứng dụng đo tải trên Testcontainers, gọi qua HTTP một vòng tạo → gửi duyệt → duyệt chứng từ mẫu)

**Interfaces:**
- Produces: lệnh `./mvnw -pl mep-core -am spring-boot:test-run -Dspring-boot.run.profiles=api,worker,dev,perf` chạy lõi (api và worker một JVM) với chứng từ mẫu `/api/test/vouchers`, migration test (schema `tst`), quyền `tst.voucher:*` cấp cho `sales.a`, `salesmgr.a`, `sales.b`, `admin.b` (người lập và người duyệt khác nhau cùng tenant: tenant A `sales.a` lập, `salesmgr.a` duyệt; tenant B `sales.b` lập, `admin.b` duyệt) và `platform.actuator:read`; `perf/k6/run.sh <kịch-bản> [BASE_URL]` chạy k6 bằng Docker (`grafana/k6`), kết quả tóm tắt in ra và ghi `perf/k6/results/<thời điểm>.json` (thư mục git-ignored).

- [ ] **Step 1: Write the failing test** `PerfApplicationIT`: ứng dụng đo tải khởi động (profile `api,worker,dev,perf`), token từ `LocalJwtIssuer`/Keycloak của testsupport; `sales.a` `POST /api/test/vouchers` → `submit` → `salesmgr.a` `approve` (mỗi `POST` có `Idempotency-Key`) → trong tối đa 10 giây worker xử lý sự kiện (chứng từ chuyển `POSTED`) → `GET /api/updates?since=<version>` của `sales.a` trả thay đổi.
- [ ] **Step 2: Run to verify it fails.**
- [ ] **Step 3: Implement.** `PerfApplication` là `main` trong test sources chạy `MepApplication` cộng `PerfConfiguration` (import `SampleVoucher*`, bật thư mục migration test bằng `FlywayConfigurationCustomizer` như `MepTestDatabaseConfiguration`; **không** kéo `MutableClock`, `sqlCountingDataSource`, Testcontainers: ứng dụng này kết nối PostgreSQL của compose dev hoặc `MEP_DB_URL`). `application-perf.yml`: `spring.flyway.enabled=true`, `mep.worker.scheduling.enabled=true`, `static-grants` cho các sub của realm dev, `mep.security.user-clients` gồm `mep-dev-cli`, pool theo biến môi trường, `management.server.port` như Task 7. Quy tắc `ModularityTests`/ArchUnit chỉ quét code main nên `PerfApplication` ở test sources không vướng; xác nhận. `perf/k6/lib/auth.js`: lấy token người dùng bằng `mep-dev-cli` (password grant), làm mới khi còn dưới 60 giây (token sống 300 giây). `updates.js`: kịch bản `constant-vus` 500 VU, mỗi VU `GET /api/updates?since=<version cuối>` rồi `sleep(15)` có lệch ngẫu nhiên 0–15 giây ở vòng đầu (tránh đồng bộ đồng loạt), người dùng chia đều cho các tenant; ngưỡng `http_req_failed: rate<0.001`, `http_req_duration{name:updates}: p(95)<300`. `voucher-flow.js`: kịch bản `constant-arrival-rate` (mặc định 5 chứng từ/giây, cấu hình bằng biến môi trường) lập → gửi duyệt → duyệt, `Idempotency-Key` theo lần lặp, kiểm 2xx và `ETag`; ngưỡng cùng bộ. Cả hai kịch bản chạy cùng lúc trong `perf/k6/all.js` (scenarios) cho cổng; `run.sh updates` dùng được trên ảnh Docker (không cần chứng từ mẫu). Dữ liệu sinh ra nằm ở tenant mẫu của dev: ghi trong README cách dọn (`delete` bằng tài khoản `mep_owner`, hoặc dùng project compose riêng cho đo tải).
- [ ] **Step 4: Run** `PerfApplicationIT`; chạy khói k6 ngắn (30 giây, 20 VU) bằng `run.sh` với ứng dụng đo tải chạy thật trên project compose riêng; kịch bản không lỗi cú pháp, ngưỡng tính được.
- [ ] **Step 5: Commit** `feat(m6): ứng dụng đo tải từ classpath test và kịch bản k6 cho /api/updates và luồng chứng từ`

### Task 11: Cổng đo, ADR 0019, tài liệu và đóng mốc

**Files:**
- Create: `docs/adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md`, `docs/ops/trien-khai.md`
- Modify: `docs/README.md` (bảng ADR), `CLAUDE.md` (Hiện trạng, Lệnh, biến môi trường, bẫy), `.claude/CLAUDE.md` (lịch sử, điểm chưa chốt), `.claude/rules/java-backend.md`, `.claude/rules/testing.md`, `docs/phases/base/README.md` (checklist `[x] M6`, cổng k6, nhật ký), `docs/superpowers/specs/2026-11-22-base-be-fe-design.md` (số ADR 0019 cho M6)
- Modify: hook `.claude/hooks/session-context.mjs` nếu giai đoạn đang làm suy ra từ checklist (kiểm), và memory `project-base-m1-viec-de-sau` do người điều phối làm, không ở task này

**Interfaces:**
- Consumes: kết quả mọi task trước.

- [ ] **Step 1: Chạy cổng đo.** Dựng project compose riêng cho đo tải (`-p mep-m6perf`, cổng khác), chạy ứng dụng đo tải (`api,worker,dev,perf`, pool 10), chạy `perf/k6/all.js` 10 phút, **hai lần**: `spring.threads.virtual.enabled=false` rồi `true` (lưu ý Java 21: `synchronized` của `AuditWriter` làm luồng ảo bị ghim; ghi nhận số đo chứ không đoán). Ghi cho mỗi lần: p50/p95/p99 của `updates` và của các bước chứng từ, tỷ lệ lỗi, `hikaricp_connections_pending` lớn nhất, tuổi cũ nhất của outbox, `mep_outbox_lag` p95, CPU/RAM JVM (từ Prometheus profile `observability` hoặc `/actuator/metrics`). Cổng đạt: p95 `updates` < 300 ms và lỗi < 0,1% ở ít nhất một cấu hình; chọn mặc định `spring.threads.virtual.enabled` theo số đo và ghi lý do. **Không đạt** thì dừng task, xác định nút thắt bằng số đo (các điểm đã nêu ở nhật ký M5: khóa `synchronized` của `AuditWriter`, xóa change feed không chia lô, `outbox_stats` mỗi 3 giây, `to_jsonb` ở mỗi dòng), sửa nút thắt nhỏ có bằng chứng, đo lại; sửa lớn thì báo người điều phối.
- [ ] **Step 2: ADR 0019** (mẫu `docs/adr/0000-template.md`): quyết định 1–6 của đầu plan, định dạng log chọn ở Task 6, nguồn `traceId`, giá trị session timeout, kết quả đo và quyết định luồng ảo, "Xem lại khi" (có tracing backend; tách worker khỏi api khi đo; nhiều proxy). Thêm dòng vào bảng ADR trong `docs/README.md` (0019, ghi chú 0018 để dành cho frontend).
- [ ] **Step 3: `docs/ops/trien-khai.md`**: biến môi trường theo vai trò (bảng), cổng, cổng quản lý không được route ra ngoài load balancer, danh sách bắt buộc cho production (HTTPS và realm không có người dùng mẫu/`mep-dev-cli`, `mep.security.user-clients`, secret từ kho bí mật, `MEP_TRUSTED_PROXIES`, `MEP_OTLP_ENDPOINT`/tỉ lệ lấy mẫu, DataSource đọc), thứ tự khởi động (api migrate trước worker), tắt êm, cách đọc dashboard và xử lý từng cảnh báo.
- [ ] **Step 4: Đồng bộ tài liệu.** `CLAUDE.md`: Hiện trạng (M6 xong), bảng Lệnh (compose profile `app` và `observability`, `smoke.sh`, k6, ứng dụng đo tải, cổng quản lý), biến môi trường mới, bẫy (`connection-init-sql` thay vì URL vì Flyway; `forward-headers-strategy` và dải proxy; luật cổng quản lý; MDC/ordering của `TraceIdFilter`; cron phải có `zone`; ứng dụng đo tải không vào JAR; xóa bẫy "Actuator của gateway" vì đã giải), hook và rule ArchUnit mới (`SCHEDULED_CRON_HAS_ZONE`) vào danh sách do `ArchitectureRulesTest` chặn; `.claude/rules/java-backend.md` và `testing.md` khớp (pool test 5, `leak-detection`, `ObservabilityAssetsIT`, `OutputCapture` cho log JSON); `.claude/CLAUDE.md` thêm dòng lịch sử 2026-11-2x và cập nhật điểm chưa chốt nếu M6 đóng được dòng nào (không có dòng nào đóng thì ghi "không đổi"); `docs/phases/base/README.md`: `[x] M6`, cổng k6 `[x]` kèm bảng số đo trong Nhật ký, các việc chuyển sang M7/M8/GĐ 0 mới phát sinh.
- [ ] **Step 5: Clean verify toàn reactor** `./mvnw -B clean verify` (Docker bật; nền, log vào scratchpad); ghi số test mỗi module vào nhật ký; hai lần cố ý phá, đỏ đúng chỗ rồi hoàn tác: (a) bỏ `zone` khỏi một `@Scheduled` → `ArchitectureRulesTest` đỏ; (b) đổi tên một metric trong `OutboxMetrics` → `ObservabilityAssetsIT` đỏ.
- [ ] **Step 6: Commit** theo từng phần (`docs(m6): …`); không đánh dấu `[x]` trước khi Step 1 và 5 qua.
