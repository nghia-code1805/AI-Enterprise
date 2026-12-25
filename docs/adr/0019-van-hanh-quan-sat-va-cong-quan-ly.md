# ADR 0019: Vận hành, quan sát và cổng quản lý (M6)

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-30
- **Liên quan:** [kế hoạch M6](../superpowers/plans/2026-11-25-base-m6-van-hanh-chiu-tai.md), [ADR 0007](0007-polling-15-giay.md), [ADR 0011](0011-rls-bien-phien-va-role-database.md), [ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md), [ADR 0014](0014-quy-uoc-rest-api.md), [ADR 0017](0017-co-che-nghiep-vu-dung-chung.md), [docs/ops/trien-khai.md](../ops/trien-khai.md), [infra/docker/README.md](../../infra/docker/README.md), [infra/observability/README.md](../../infra/observability/README.md), [perf/k6/README.md](../../perf/k6/README.md)

Số 0018 để dành cho ADR frontend của M7 (ghi ở [kế hoạch base](../superpowers/specs/2026-11-22-base-be-fe-design.md)); ADR này lấy số 0019.

## Bối cảnh

Sau M5 lõi có đủ cơ chế nghiệp vụ nhưng chưa chạy được như một dịch vụ thật: log là văn bản, chưa có số liệu cho Prometheus, chưa có health cho hạ tầng, chưa tắt êm, chưa đóng ảnh Docker, chưa đo tải. M6 dựng phần đó trên cơ chế có sẵn của Spring Boot 4.1 (structured logging, Micrometer, actuator health group) và đặt ra sáu quyết định mà người vận hành và người viết code sau này phải biết, vì mỗi quyết định có một cách hỏng im lặng nếu hiểu sai. ADR này cũng ghi định dạng log, nguồn `traceId`, kết quả đo tải và quyết định về luồng ảo.

## Quyết định

### 1. Cổng quản lý riêng, không token, luật khớp theo cổng cục bộ

Health, probe và `/actuator/prometheus` chạy ở một cổng quản lý riêng: `MEP_API_MANAGEMENT_PORT` (8182), `MEP_WORKER_MANAGEMENT_PORT` (8183), `MEP_GATEWAY_MANAGEMENT_PORT` (8191). Prometheus và probe của hạ tầng không có token người dùng; thêm một client Keycloak cho Prometheus buộc đổi realm đã import và không áp dụng được cho gateway (không phải resource server).

- Chuỗi bảo mật chỉ mở `GET`/`HEAD` tới `/actuator/health/**`, `/actuator/info`, `/actuator/prometheus` không cần token **khi request đến đúng cổng quản lý**, so bằng cổng cục bộ của kết nối (`getLocalPort()`), không theo header nên `X-Forwarded-Port` hay `Host` không đổi được luật. Mọi thứ khác ở cổng đó nhận 404 (một filter đứng đầu chuỗi) và `denyAll` (lớp thứ hai). Lõi: `ManagementPortRules` ở `vn.mep.platform.internal.security`; gateway có bản riêng cùng tên ở `vn.mep.integration.core` (không phụ thuộc lõi).
- **Thất bại theo hướng đóng.** Luật chỉ khớp khi máy chủ quản lý thật sự tách (`ManagementPortType.DIFFERENT`) và cổng thật (`local.management.port`) khác `local.server.port`. Biến cổng rỗng (mẫu `${VAR:-}` của compose), bằng cổng ứng dụng, hoặc cổng chưa biết thì luật không bao giờ khớp và luật của cổng ứng dụng giữ nguyên. Lý do: ở chế độ cùng cổng Spring Boot đặt `local.management.port` thành bí danh của `local.server.port`, nên so số cổng thuần túy sẽ coi mọi request của người dùng là request quản lý (đóng `/api/**`, mở prometheus công khai). Đã bắt được ở review bằng một thăm dò thật; test MockMvc không thấy được vì không có máy chủ thật, nên có thêm `ManagementPortIT`, `GatewaySameManagementPortTest` và test ma trận `ManagementPortRulesTest`.
- **Hệ quả cho cổng ứng dụng:** khi có cổng quản lý riêng, actuator chỉ được phục vụ ở cổng đó; ở cổng ứng dụng của lõi `/actuator/health/**` là 404 (luật bảo mật cho qua nhưng không có endpoint), đường actuator khác là 401 khi chưa có token, 403 khi có token nhưng thiếu quyền và 404 khi có quyền (không bao giờ ra số liệu); gateway trả 403 cho mọi đường. Quyền `platform.actuator:read` vì thế không còn cho truy cập actuator ở cổng ứng dụng (quyền vẫn tồn tại trong `application-dev.yml`; việc bỏ nó là điểm xem lại ở GĐ 0, khi làm danh mục `plt.permission`).
- **Cổng quản lý không bao giờ được route qua load balancer công cộng hay mở ra internet**: nó bind mọi giao diện và không có token (chi phí nếu sai: số liệu và health đọc được không xác thực trong mạng nội bộ; số liệu không mang `tenantId`/`userId` nên không lộ danh tính). Compose dev chỉ publish ở `127.0.0.1`.

### 2. Tracing: lan truyền và gắn log; xuất span là tùy chọn

- Chỉ lan truyền W3C `traceparent` (`management.tracing.propagation.type: w3c`; header B3 bị bỏ qua) và gắn `traceId` vào log, `ProblemDetail` và `plt.audit_log`. Không có collector hay Tempo trong compose (đặc tả chỉ đòi Prometheus + Grafana).
- Xuất span ra ngoài mặc định tắt và cần **hai biến**: `MEP_OTLP_ENABLED=true` và `MEP_OTLP_ENDPOINT` là URL http(s) (ví dụ `http://collector:4318/v1/traces`). Không dùng chính khóa endpoint làm công tắc: Spring Boot dựng bộ xuất với mọi giá trị khác `false`, kể cả chuỗi rỗng, nên mẫu compose `MEP_OTLP_ENDPOINT: ${MEP_OTLP_ENDPOINT:-}` làm cả ba tiến trình không khởi động. Bật mà thiếu endpoint thì ứng dụng không khởi động (cố ý, `TracingConfigurationTest` giữ).
- Lấy mẫu (`MEP_TRACING_SAMPLING`): mặc định 0.1, profile `dev` 1.0, ứng dụng đo tải 0. Chỉ có cờ `sampled` của W3C: **client gửi `traceparent` có cờ `01` ép lấy mẫu khi đang bật xuất span**, nên khi mở xuất span ra ngoài cần cân nhắc ai được gọi vào lõi.
- **Sửa lại kế hoạch:** kế hoạch nói "worker không mở span"; điều đó **sai**. `@Scheduled` của Spring Boot mở observation (do đó span) cho mỗi lần chạy. Cách đúng: `traceId` của MDC (khóa `traceId`, thuộc tính request `vn.mep.traceId`, 32 ký tự hex) do **code MEP** đặt: `TraceIdFilter` (đứng ở `HIGHEST_PRECEDENCE + 2`, sau filter observation của Boot ở `+1`, lấy id từ span của request, lùi về id tự sinh; `AuditOriginFilter` ở `+3`) cho request, `WorkerScope` cho đoạn việc của worker. Bean `Slf4JEventListener` của MEP (`TracingMdcConfiguration`) ghi giá trị do tracer quản lý sang hai khóa riêng `otelTraceId` và `spanId`, không đè khóa `traceId` (khi chưa tách khóa, tracer xóa `traceId` của handler outbox sau mỗi lần kiểm quyền). **Giới hạn đã biết:** với job của worker, `traceId` trong MDC, `plt.job_run.trace_id` và nhật ký (do `WorkerScope` sinh) có thể khác trace id của span được xuất; log api và worker vẫn nối được nhau qua `trace_id` của sự kiện outbox.

### 3. Ứng dụng đo tải dựng từ classpath test

`vn.mep.testsupport.perf.PerfApplication` (profile `api,worker,dev,perf`, một JVM chạy cả api và worker, chứng từ mẫu `/api/test/vouchers`) chạy bằng `spring-boot:test-run`; không nằm trong JAR hay ảnh Docker. Pom gốc đặt `spring-boot.run.skip=true` (nếu không `-pl mep-core -am` lỗi "Unable to find a suitable main class" ở `mep-parent` và `mep-contracts`), `mep-core` và `mep-integration` đặt lại `false`. Ảnh Docker chỉ là JAR chạy thật nên k6 trên ảnh chỉ chạy được kịch bản `/api/updates`. Ứng dụng đo tải chạy migration của test (schema `tst`) nên **không bao giờ dùng chung database với lõi thật**. Chi phí nếu sai: số đo có worker tranh CPU với api (bất lợi hơn thật); tách hai tiến trình khi cần.

### 4. Chạy sau proxy: `server.forward-headers-strategy=native`

Tomcat `RemoteIpValve` lấy `client_ip` và scheme/host công khai từ `X-Forwarded-*` **chỉ khi** kết nối đến từ proxy khai ở `server.tomcat.remoteip.internal-proxies`; không dùng `framework` (tin mọi nguồn). Người vận hành đặt danh sách qua `MEP_TRUSTED_PROXIES`: **một regex Java khớp toàn bộ địa chỉ** (ví dụ `10\.0\.0\.5|10\.0\.1\..*`), do `TrustedProxiesEnvironmentPostProcessor` chuyển thành khóa Tomcat và chỉ khi biến có giá trị (khóa vắng thì Tomcat giữ mặc định; chuỗi rỗng sẽ bị hiểu là "không proxy nào đáng tin"). **Biến chưa đặt thì mặc định của Tomcat tin loopback và mọi dải riêng (10/8, 172.16/12, 192.168/16, 169.254/16, 100.64/10, IPv6 riêng), gồm cả mạng bridge của Docker**: client trong mạng riêng nối thẳng vào lõi giả được `X-Forwarded-For`, nên `client_ip` của nhật ký thay đổi giả được. Vì vậy ở production **bắt buộc đặt `MEP_TRUSTED_PROXIES` đúng địa chỉ proxy thật**. Compose dev không đặt nó (chấp nhận được ở dev). Gateway chưa có valve này.

### 5. Timeout phiên đặt ở Hikari `connection-init-sql`, không ở URL JDBC

`statement_timeout` 30 giây và `lock_timeout` 5 giây (`mep.db.session-statement-timeout`, `mep.db.session-lock-timeout`) áp cho mọi kết nối của pool, để câu lệnh chạy ngoài transaction (`plt.claim_outbox_events`, `plt.outbox_stats`, ShedLock lấy và nhả khóa) không còn chạy không giới hạn. Không đặt ở URL (`options=-c …`): `spring.flyway.url` dùng lại URL đó và migration dài không được phép bị cắt ở 30 giây. Trong transaction, `set_config(…, true)` của `TenantSessionJpaDialect` (`mep.db.*`: api 5 s/30 s, worker 10 s/5 phút) đè lên giá trị phiên rồi trả lại khi hết transaction, nên job dài của worker vẫn chạy được. Pool của `reporting` dùng lại câu init này.

### 6. Số hiệu ADR

ADR này là 0019; 0018 dành cho frontend (M7).

### Các quyết định kèm theo

**Log.** Console ra JSON một dòng theo ECS (`logging.structured.format.console: ecs`), cùng định dạng ở lõi và gateway để một công cụ gom log đọc được cả hai; profile `dev` trở về văn bản thường (chuỗi rỗng gỡ định dạng), ép lại JSON bằng `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` (compose làm vậy để thử đúng định dạng thật). Mọi khóa MDC thành trường cấp cao nhất: `traceId`; ở request có `tenantId`, `userId` (UUID, `LogContext`); ở đoạn việc của worker có `actor` (`job:<tên>`, `outbox:<handler>`) và `tenantId`, **không có `userId`**. `service.name` là `mep-core` cho cả api và worker (nhãn metric `role` mới phân biệt hai vai trò) và `mep-integration` cho gateway. Không dùng `logback-test.xml` (làm mất console JSON). Client ngắt kết nối (chỉ `ClientAbortException`/`AsyncRequestNotUsableException` mà chuỗi nguyên nhân không có lỗi transaction/SQL/JPA/DataAccess) không phải lỗi API: log `DEBUG`, không tính `mep.api.errors`, và response đặt status 500 để `IdempotencyFilter` không lưu bản ghi 2xx rỗng; ngắt kết nối trần dạng `IOException`/`EOFException` vẫn ra 500 kèm `ERROR`.

**Client được cấp token người dùng.** `mep.security.user-clients` (mặc định `mep-web`, profile `dev` thêm `mep-dev-cli`; rỗng thì lõi không khởi động): token có `tenant_id` mà `azp` thiếu hoặc không nằm trong danh sách bị 401, để client khác của realm (ví dụ client dịch vụ cấu hình nhầm) không thành người dùng của lõi. `MEP_OIDC_JWK_SET_URI` (lõi) và `MEP_OIDC_TOKEN_URI` (gateway) cho lõi và gateway gọi Keycloak bằng địa chỉ nội bộ trong khi `iss` vẫn là URL công khai. `GatewayStartupGuard` từ chối khởi động gateway khi `MEP_GATEWAY_CLIENT_SECRET` rỗng hoặc còn là secret dev mà profile `dev` không bật.

**Pool.** Pool chính tên `mep-app` (`MEP_DB_POOL_SIZE`, mặc định 10, cố định, `connection-timeout` 5 giây). Lõi có thêm DataSource chỉ đọc cho `reporting` (`reportingDataSource`, role `mep_readonly`, pool `mep-reporting`, tối đa 5, không `@Primary`, cũng qua `DatabaseRoleGuard`); trỏ sang bản sao đọc bằng `MEP_REPORTING_DB_*`. Guard của pool đọc mở một kết nối lúc khởi động: bản sao không với tới thì tiến trình không khởi động được (cố ý, để role sai không lọt); chỉ khi tiến trình đang chạy thì bản sao hỏng mới không ảnh hưởng readiness. Đổi guard thành mềm (bắt lỗi kết nối, ghi WARN, kiểm role ở lần mượn kết nối đầu) để bản sao hỏng lúc khởi động không chặn api là việc xem lại ở GĐ 5. Pool của test giảm còn 5 kết nối kèm `leak-detection-threshold` 60 giây, `max_connections` của container test 200 (trước 400).

**Cron có `zone`.** Cron theo `mep.jobs.zone` (mặc định `Asia/Ho_Chi_Minh`), không theo múi giờ JVM (container thường chạy UTC); quy tắc ArchUnit `SCHEDULED_CRON_HAS_ZONE` buộc mọi `@Scheduled` có `cron` khai `zone` không rỗng. Ảnh còn đặt `TZ=Asia/Ho_Chi_Minh`.

**Metric mới** (tên Prometheus): `mep_job_runs_total{job,result}` (`success`/`failure`), `mep_job_duration_seconds_{count,sum,max}{job}`, `mep_outbox_scan_errors_total`, `mep_api_errors_total{code,status}` (đếm ở `ApiProblems`, không đếm client ngắt kết nối). Chuỗi của job, handler outbox và lỗi quét được đăng ký giá trị 0 ngay lúc khởi động để `increase()` thấy từ đầu; `mep_api_errors_total` chỉ xuất hiện sau lỗi đầu tiên. Nhãn chung `application` (`mep-core`, `mep-integration`) và `role` (`api`, `worker`, `gateway`) do ứng dụng gắn; không bao giờ có `tenantId`/`userId` trong nhãn. **Giới hạn đã biết:** nhãn `result` chỉ có `success` và `failure` (không có `skipped`). Lần chạy bị bỏ qua vì `JobRunner` không ghi được dòng `RUNNING` của `plt.job_run` (`store.start` lỗi, thường do mất database) chỉ để lại log `ERROR` và không được đếm; lần mà khóa ShedLock đang do bản worker khác giữ thì thân job không chạy nên cũng không có gì để đếm. Vì vậy `JobFailing` không thấy job "chết" vì mất database; cảnh báo `OutboxScanFailing`, `TargetDown` và readiness phủ trường hợp đó.

**Histogram HTTP.** `management.metrics.distribution.slo.http.server.requests` đặt 10 mốc (25 ms … 10 s, có 300 ms vì mục tiêu của M6), ở lõi và gateway. Thêm số chuỗi thời gian = 10 bucket × số mẫu `uri` × `status` × `method` × `outcome` × `exception`; chọn mốc SLO thay cho `percentiles-histogram` (hàng chục bucket) để vừa với Prometheus dev. p95 là nội suy giữa hai mốc.

**Tắt êm.** `server.shutdown: graceful`, `spring.lifecycle.timeout-per-shutdown-phase: 30s` (cả lõi và gateway), worker thêm `await-termination` 30 giây cho scheduler. Khi bắt đầu tắt, readiness chuyển sang không nhận request trước. Thời gian chờ của nền tảng (`stop_grace_period`, `terminationGracePeriodSeconds`) phải **lớn hơn 30 giây** cho cả ba tiến trình, và chừa dư (khuyến nghị 45–60 giây): worker tắt khi job đang chạy mất tới ~30 giây rồi còn đóng kết nối DB.

**Health group.** `liveness` chỉ `livenessState` (không chạm database); `readiness` gồm `readinessState` và `db/dataSource` của lõi (pool `mep-app`); pool `mep-reporting` cố ý **không** thuộc readiness (khi tiến trình đang chạy, bản sao đọc hỏng không được rút api khỏi load balancer; `/actuator/health` tổng hợp vẫn gồm cả hai pool). Giới hạn: guard của pool đọc mở một kết nối lúc khởi động nên bản sao không với tới thì tiến trình không khởi động được (xem mục Pool); readiness của gateway chỉ là trạng thái tiến trình (gateway chưa có database).

**Quan sát.** Compose profile `observability` (Prometheus + Grafana; `infra/observability/`): ba scrape job `mep-core-api`, `mep-core-worker`, `mep-gateway` ở cổng quản lý, hai tệp cấu hình chọn bằng `PROMETHEUS_CONFIG` (`prometheus.yml` cho ứng dụng chạy ngoài compose, `prometheus.compose.yml` cho profile `app`). Scrape job gắn `job=<tên scrape job>` nên nhãn `job` của `mep_job_*` bị đổi thành **`exported_job`** (không bật `honor_labels`). Bảy luật cảnh báo (`OutboxOldestPendingTooOld`, `OutboxFailedEvents`, `OutboxScanFailing`, `JobFailing`, `TargetDown`, `ApiHighErrorRate`, `HikariPoolSaturated`) và hai dashboard là code trong repo. **Không có Alertmanager**: cảnh báo hiện ở Prometheus/Grafana; định tuyến thông báo thuộc triển khai thật. `ObservabilityAssetsIT` (và `PromQlMetricsTest`) làm hỏng build khi một luật hay dashboard dùng tên metric hoặc giá trị nhãn không còn trong thân scrape thật.

**Đóng gói.** Một ảnh `mep-core` cho cả api và worker (vai trò chọn bằng `SPRING_PROFILES_ACTIVE`), một ảnh `mep-integration`; JAR tách lớp, chạy người dùng không root, `HEALTHCHECK` gọi readiness trên cổng quản lý. Compose profile `app` + `infra/docker/smoke.sh` (project riêng `mep-m6check`, cổng publish bind `127.0.0.1`) chỉ để **thử đường Docker ở dev và CI**; cấu hình đó (profile `dev`, bí mật dev) không phải mẫu triển khai thật.

## Kết quả đo tải và quyết định luồng ảo

Cổng k6 (`perf/k6/all.js`): 500 người dùng hỏi `/api/updates` mỗi 15 giây cộng 5 chứng từ/giây (lập, gửi duyệt, duyệt), 10 phút, pool chính 10, database và Keycloak mới cho mỗi lần chạy, một máy (AMD Ryzen 7 5700G 16 luồng, 16 GB, Docker Desktop, JDK 21.0.12.1), api và worker chung một JVM, hai lần chỉ khác `spring.threads.virtual.enabled`:

| Chỉ số | Luồng ảo tắt | Luồng ảo bật |
|---|---|---|
| `updates` p50 / p95 / p99 (ms) | 5,35 / **6,56** / 8,83 | 5,48 / **6,97** / 9,67 |
| Các bước chứng từ p95 (ms) | 11,55 – 12,71 | 12,67 – 13,39 |
| Request lỗi (`http_req_failed`, gồm token) | 0 / 30.471 | 0 / 30.484 |
| `dropped_iterations` | 0 | 0 |
| `hikaricp_connections_pending` lớn nhất | 0 | 0 |
| Kết nối đang dùng lớn nhất / pool | 2 / 10 | 1 / 10 |
| Chứng từ `POSTED` / đã lập | 3000 / 3000 | 3001 / 3001 |
| Tuổi cũ nhất của sự kiện outbox chờ, lớn nhất | 3 s | 3 s |
| CPU tiến trình JVM trung bình | 1,1 % | 1,2 % |
| RSS lớn nhất của JVM | 390 MB | 408 MB |

Ngưỡng đạt ở cả hai cấu hình (p95 `updates` < 300 ms, lỗi < 0,1 %), dư địa khoảng 45 lần; không có nút thắt nên không sửa code. Độ trễ outbox trung bình 1,7 giây, lớn nhất 3,2 giây, do chu kỳ quét 3 giây chứ không do tải.

**Quyết định: giữ `spring.threads.virtual.enabled=false` làm mặc định.** Hai cấu hình cho kết quả như nhau trong sai số, nên luồng ảo không đem lợi ích đo được ở mức tải này; pool kết nối không bao giờ là nút thắt (pending 0, tối đa 2 trên 10 kết nối đang dùng). Ngược lại luồng ảo chỉ chuyển hàng đợi từ luồng Tomcat sang hàng đợi của pool. Bài đo cũng **không cho biết** `synchronized` của `AuditWriter` có ghim luồng ảo trên Java 21 hay không (không lấy thread dump, không chạy `-Djdk.tracePinnedThreads`): không có triệu chứng nên không có gì để điều tra.

**Giới hạn của bài đo, nói thẳng:** tải nhẹ so với máy (500 người dùng nghỉ 15 giây chỉ là chừng 33 request/giây; cả ứng dụng dùng ~1 % CPU của 16 luồng), nên các điểm nghi ngờ của M5 (khóa `synchronized` của `AuditWriter`, xóa change feed không chia lô, `outbox_stats` mỗi 3 giây, `to_jsonb` ở mỗi dòng) không hiện ra và không được chứng minh là vô hại ở tải cao; Prometheus và Grafana không dùng khi đo (lấy mẫu bằng `curl` cổng quản lý mỗi ~13 giây, nên `pending`/`active` lớn nhất bị chặn dưới bởi cách lấy mẫu; chỉ số không phụ thuộc lấy mẫu là `hikaricp_connections_acquire_seconds_max` 1,6 và 6,0 ms); `mep_outbox_lag_seconds` là summary chỉ có `_count/_sum/_max`, không có p95 (muốn có thì đặt `publishPercentiles` ở `OutboxMetrics` kèm sửa `ObservabilityAssetsIT` và dashboard); không đo gateway; một máy, không có proxy hay mạng thật giữa k6 và ứng dụng.

## Hệ quả

- Vận hành có một cổng quản lý không xác thực, một danh sách việc bắt buộc ở production (`docs/ops/trien-khai.md`: HTTPS, realm không có người dùng mẫu và `mep-dev-cli`, `mep.security.user-clients`, secret từ kho bí mật, `MEP_TRUSTED_PROXIES`, xuất span và lấy mẫu, DataSource đọc, không route cổng quản lý) và bảy cảnh báo có việc đầu tiên rõ ràng. Cấu hình sai thì hỏng theo hướng đóng ở những chỗ nguy hiểm nhất (cổng quản lý, `user-clients`, secret gateway), trừ `MEP_TRUSTED_PROXIES` (mặc định mở với dải riêng) nên phải có trong danh sách bắt buộc.
- Metric hay đổi tên là build đỏ chứ không phải dashboard trống; cái giá là mỗi lần thêm metric hay luật mới phải sửa cả code lẫn `alerts.yml`/dashboard trong cùng commit.
- Số chuỗi thời gian của `http_server_requests_seconds_bucket` tăng 10 lần so với không có histogram.
- Chưa có công cụ đặt lại sự kiện outbox `FAILED` (cảnh báo `OutboxFailedEvents` chỉ báo): làm ở GĐ 1, trước handler kế toán đầu tiên (điểm chưa chốt ở `.claude/CLAUDE.md`). Định tuyến cảnh báo (Alertmanager, trực) chưa có.

## Cập nhật 2026-12-25: kiểm quyền mềm cho kết nối đọc của báo cáo

Người dùng chốt ở GĐ 5 (Q-9 của [bản yêu cầu](../phases/gd5/yeu-cau.md)). Có hiệu lực từ lát 0 của GĐ 5, thay câu "bản sao không với tới thì tiến trình không khởi động được" ở mục "Pool":

- **Không nối được lúc khởi động:** ghi cảnh báo và vẫn khởi động. Quyền của tài khoản được kiểm ở lần nối được đầu tiên; chưa kiểm được thì báo cáo trả 503, phần khác chạy bình thường.
- **Nối được mà tài khoản là superuser hoặc bỏ qua được RLS:** vẫn từ chối khởi động như trước. Phát hiện muộn, lúc đang chạy, thì báo cáo trả 503 cho tới khi khởi động lại với cấu hình đúng.
- Kết nối chính không đổi: vẫn kiểm cứng lúc khởi động.
- Thêm thời gian chờ nối ở tầng driver, phát hiện kết nối bị giữ quá 60 giây, và tên pool trong thông báo lỗi.

Đánh đổi: tài khoản sai quyền trên một bản sao đang tắt không lộ ra lúc khởi động. Chấp nhận được vì không câu truy vấn nào chạy trước khi kiểm xong. Chi tiết ở [bản thiết kế](../phases/gd5/thiet-ke.md) mục 2.2.

## Xem lại khi

- Có backend tracing (collector, Tempo…): thêm `Observation` ở `WorkerScope` để trace liền mạch api → worker và để trace id của span khớp `traceId` của job; cân nhắc lại việc client ép lấy mẫu bằng cờ `01`.
- Tách worker khỏi api khi đo: đo lại và so với bảng trên; khi đó `role` của số liệu tách thành hai target.
- Có nhiều lớp proxy: cấu hình `MEP_TRUSTED_PROXIES` cho từng lớp hoặc `RemoteIpValve` (gồm cả gateway, hiện chưa có valve).
- Tải nặng hơn (nhiều chứng từ mỗi giây, nhiều người dùng hơn), hoặc nâng JDK 24+ (JEP 491 bỏ ghim luồng ảo ở `synchronized`): đo lại hai chế độ luồng ảo, lấy thread dump và `-Djdk.tracePinnedThreads`, rồi xét lại mặc định.
- Có Alertmanager hoặc blackbox exporter (cảnh báo theo readiness): thêm vào hạ tầng triển khai và cập nhật bảng cảnh báo.
- Nâng nhánh Spring Boot: `TracingConfigurationTest` (khóa OTLP) và `ObservabilityAssetsIT` báo trước nếu tên khóa hay tên metric đổi.
