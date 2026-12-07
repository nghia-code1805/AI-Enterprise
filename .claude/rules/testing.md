---
paths:
  - "mep-core/src/test/**"
  - "mep-integration/src/test/**"
  - "mep-contracts/src/test/**"
---

# Viết test

Agent `mep-test-engineer` làm theo các quy ước này.

## Loại test

| Loại | Khi nào | Cách |
|---|---|---|
| Unit | Logic thuần: tính tiền, công thức lương, chuyển trạng thái chứng từ | JUnit 5 + AssertJ, không Spring, không DB |
| Module | Một module với ranh giới thật | `@ApplicationModuleTest` (Spring Modulith); bean của module khác dùng mock |
| Tích hợp DB | RLS, khóa dòng, cấp số, trigger, migration, truy vấn native | Gắn `@MepIntegrationTest` (`vn.mep.testsupport`), tên lớp `*IT`: một PostgreSQL 17 Testcontainers dùng chung cả lượt chạy, cùng script role `infra/db/init` như dev; ứng dụng kết nối bằng `mep_app` (chịu RLS), Flyway chạy bằng `mep_owner`; không có Docker thì tự bỏ qua. Công cụ đi kèm: `TenantFixtures`, `MutableClock`, `SqlCounter`, `Concurrency` (xem dưới) |
| Kiến trúc — ranh giới module | Phụ thuộc giữa module | `ModularityTests` — chỉ sửa danh sách module khi có ADR thêm module |
| Kiến trúc — quy tắc code | Tiền, `Clock`, `@Profile`, tenant từ request, chỗ được mở, đổi hay gỡ phạm vi tenant (`TENANT_SCOPE_ONLY_IN_ENTRY_POINTS`; chỉ áp cho code chính, test vẫn dùng `TenantFixtures.asTenant`/`runAsTenant`), field injection, handler bất đồng bộ (`NO_ASYNC_REQUEST_HANDLING`), `Pageable`/`Sort` của Spring Data ở controller (`NO_SPRING_DATA_PAGING_IN_CONTROLLERS`), chuyển trạng thái chứng từ (`DOCUMENT_TRANSITIONS_ONLY_VIA_LIFECYCLE`), lớp con của `DocumentEntity` khai lại `mark…`/`requireDraft` (`DOCUMENT_ENTITY_SUBCLASSES_DO_NOT_SHADOW_LIFECYCLE`), cron của `@Scheduled` thiếu `zone` (`SCHEDULED_CRON_HAS_ZONE`), `@NullMarked` | `ArchitectureRulesTest` chạy các hằng trong `MepArchitectureRules` trên code thật và trên mẫu ở `archfixtures` (mỗi quy tắc một mẫu vi phạm, một mẫu hợp lệ); thêm quy tắc xem `rules/java-backend.md` |
| Tích hợp có worker | Job, `WorkerScope`, outbox (`OutboxProcessor`), luồng chứng từ đi hết api → outbox → worker | Gắn `@MepWorkerIntegrationTest` thay cho `@MepIntegrationTest` (xem dưới): `JobRunnerIT`, `WorkerMethodSecurityIT`, `OutboxProcessorIT`, `DocumentFlowGateIT`. Test chỉ chạy profile `worker` (không `api`) như `WorkerProfileIT` khai riêng |
| Quy ước schema | Mọi bảng đã migrate: RLS đủ bộ, policy chuẩn, khóa chính `id uuid`, comment, kiểu số/thời điểm, khóa ngoại | `SchemaLintIT` (`*IT`, cần Docker): `SchemaLinter` đọc catalog PostgreSQL, đủ luật ở `docs/db/quy-uoc.md`. Bảng mới vi phạm thì sửa migration, không nới luật |
| Bảo mật và quyền | Xác thực JWT, tenant theo token, quyền ở service, đường truy cập của web | Test web dựng bằng `@WithMepUser` (không cần token) hoặc token ký tay của `LocalJwtIssuer`; đường thật với Keycloak ở `KeycloakIT` (xem dưới). Tên `*IT` vì dùng PostgreSQL |
| Lỗi API và quy ước REST | Mọi lỗi thành `ProblemDetail` đúng mã `MEP-…`, `traceId`, không lộ nguyên nhân; phân trang, `ETag`/`If-Match`, `Idempotency-Key` | `ApiErrorHandlingIT` (lỗi qua chuỗi filter và Spring MVC thật, dùng `ErrorProbeController`), `PaginationIT`, `ConditionalUpdateIT`, `IdempotencyIT`; unit `JacksonConventionsTest`, `ApiProblemsTest`, `ErrorCodeCatalogTest` (mã trong `CommonErrorCode` và `DocumentErrorCode` khớp bảng của `docs/api/ma-loi.md` hai chiều, không trùng giữa hai enum). Endpoint thăm dò chỉ có ở test (`vn.mep.testsupport.web`, `vn.mep.testsupport.sample`), nạp bằng `@Import` |
| Máy chủ web thật, cổng quản lý, proxy, trace | Phần MockMvc không chạy: cổng quản lý (`ManagementPortIT`), `X-Forwarded-*` từ proxy tin cậy và không tin cậy (`ForwardedHeadersIT`), `traceparent` và thứ tự filter (`TraceIdPropagationIT`), log JSON ECS và MDC (`StructuredLoggingIT`), tắt êm (`GracefulShutdownIT`, dựng context riêng, ~15 giây) | `@MepWebServerIntegrationTest` (xem dưới). Unit không Spring: `ManagementPortRulesTest` (ma trận cổng), `TracingConfigurationTest`, `ProxyConfigurationTest`, `ManagementConfigurationTest`, `ReadinessHealthGroupTest`, `LoggingFormatTest` (đọc console bằng `OutputCapture`) |
| Chống lệch cấu hình quan sát | Luật cảnh báo hay dashboard dùng tên metric/giá trị nhãn không còn trong code | `ObservabilityAssetsIT` (`@MepWebServerIntegrationTest`: chạy lõi thật, tạo lỗi API và một lần chạy job, đọc `/actuator/prometheus` ở cổng quản lý rồi đối chiếu `infra/observability/`; thân scrape ghi ở `mep-core/target/observability/scrape.txt`) và `PromQlMetricsTest` (bộ trích tên metric từ PromQL). Đổi tên metric mà quên `alerts.yml`/dashboard thì build đỏ |
| Pool, phiên database, DataSource đọc | Timeout phiên, leak, pool đọc | `SessionDefaultsIT` (`connection-init-sql`: mọi kết nối của pool có `statement_timeout`/`lock_timeout`; Flyway không bị cắt), `ReportingDataSourceIT`, `ReportingDataSourceGuardIT`, `ConnectionPoolIT` |
| Đo tải | Ứng dụng đo tải dựng được và đi hết luồng chứng từ | `PerfApplicationIT` (ngoại lệ có chủ ý của "một context dùng chung": context riêng và database riêng `mep_perf_it`, profile `perf`); cấu hình `application-perf.yml` chỉ ở test. Kịch bản k6 ở `perf/k6/`, không chạy trong build |
| Hợp đồng API | Đổi API mà quên cập nhật `docs/api/openapi.json`; tài liệu nói sai kiểu dữ liệu trên dây | `OpenApiDocumentIT` (bản build sinh ra phải khớp bản đã commit; cập nhật bằng `-Dmep.openapi.update=true`, lệnh ở `CLAUDE.md`) và `OpenApiConventionsIT` (`BigDecimal` là chuỗi, ngày giờ ISO-8601, mọi API khai cách gửi token). `OpenApiDocumentIT` dùng context mặc định, không `@Import` lớp mẫu nào |
| Frontend (`mep-web`) | Code Angular, luật ESLint `mep`, script `check:*`, đường đăng nhập và polling trên trình duyệt thật | Vitest qua `ng test` (spec cạnh file), `node --test` cho `eslint/` và `scripts/` (`npm run test:tools`), Playwright trên stack thật bằng `bash e2e/stack.sh test` (project `mep-m7check`); cổng là `npm run verify` (job `web` của CI). Quy tắc ở [`rules/frontend.md`](frontend.md), mục Test |

Không mock database cho test RLS, khóa dòng hay trigger: hành vi đó chỉ có ở PostgreSQL thật.

### Công cụ của test tích hợp (`mep-core/src/test/java/vn/mep/testsupport`)

- `TenantFixtures`: hai tenant và hai người dùng cố định (`TENANT_A`, `TENANT_B`, `USER_A`, `USER_B`); `asTenant(tenant, () -> …)` và `runAsTenant` chạy một đoạn code dưới `TenantContext` của tenant đó. Mọi truy cập DB trong test nằm trong transaction (`TransactionTemplate` hoặc `@Transactional`), vì ngoài transaction không có `app.tenant_id`: đọc, sửa, xóa thấy 0 dòng, `insert` bị từ chối `42501`. Test chứng minh không rò biến phiên giữa hai lần dùng connection phải lấy `pg_backend_pid()` ở cả hai lần và khẳng định trùng; không thì chưa chắc pool đã trả lại đúng connection đó và test xanh vô nghĩa.
- `MutableClock`: bean `Clock` `@Primary` của test, đặt (`setInstant`) hoặc tiến (`advance`) được; mỗi test tự đặt lại thời điểm ở đầu test.
- `SqlCounter`: đếm câu SQL theo loại để bắt N+1 (`reset()` rồi `assertSelectCount(n)`…). Gọi `reset()` **sau khi** transaction đã mở, vì câu `set_config` đặt biến phiên lúc bắt đầu transaction cũng được đếm là một SELECT.
- `Concurrency.runTogether(parties, timeout, task)`: chạy một việc trên nhiều luồng bắt đầu cùng lúc, cho test khóa dòng, khóa lạc quan, cấp số đồng thời. `TenantContext` và transaction không tự truyền sang luồng làm việc: task tự mở lại phạm vi tenant và transaction.
- `SqlStates.of(thrown)`: lấy SQLState từ chuỗi nguyên nhân của lỗi (như `MEP01`–`MEP04` của trigger dùng chung, `42501` của RLS), thay vì so khớp kiểu ngoại lệ bọc ngoài.
- `MepPostgres.jdbcAs(MepPostgres.OWNER)` mở kết nối bằng role khác (`OWNER`, `APP`, `READONLY`) tới cùng container, cho test kiểm quyền và `SchemaLintIT`. Bảng mẫu của test nằm ở schema `tst` (`src/test/resources/db/testmigration`, `vn.mep.testsupport.sample`), không có trong JAR chạy thật.
- `MepTestStateReset`: gắn sẵn trong `@MepIntegrationTest`, đặt `MutableClock` và `SqlCounter` về ban đầu trước mỗi test, vì context Spring và PostgreSQL dùng chung cả lượt chạy. Test không tự dọn hai thứ này.

### Test có worker: `@MepWorkerIntegrationTest` (`vn.mep.testsupport`)

Meta-annotation gồm `@MepIntegrationTest`, `@AutoConfigureMockMvc`, `@ActiveProfiles({"api", "worker"})` và các thuộc tính:

- `mep.worker.scheduling.enabled=false`: không bật `@EnableScheduling`, nên không job hay poller nào tự chạy giữa các test. Test gọi thẳng `run()` của job và **`OutboxProcessor.processBatch()`** thay vì chờ poller (poller chạy theo giờ thật, test chờ nó thì chậm và không ổn định).
- `spring.flyway.enabled=true`: `application-worker.yml` tắt Flyway (chỉ profile `api` migrate), nên context `api,worker` của test bật lại.
- `mep.jobs.<tên>.lock-at-least-for=PT0S` cho bốn job: ShedLock mặc định giữ khóa tối thiểu 30 giây sau khi job xong, nên không gọi `run()` lần hai trong một lượt test được; `PT0S` mà khóa vẫn là khóa thật (`WorkerProfileIT` kiểm nó vẫn chặn khi có bản khác đang giữ).
- **Một context Spring dùng chung:** context chỉ được dùng chung giữa các lớp test khi cấu hình giống hệt, mà mỗi context giữ một pool Hikari (5 kết nối). Vì vậy lớp test dùng annotation này **không thêm `@Import`, `@TestPropertySource`, `@MockitoBean` hay `@DynamicPropertySource` riêng**: mỗi thứ đó tách ra một context mới (token ký tay của `LocalJwtIssuer` cũng vậy, vì cần `issuer-uri` qua `@DynamicPropertySource`; dùng `TestPrincipals` thay). Bean mẫu chỉ dành cho worker (`JobProbeService`, các handler outbox mẫu, `SampleVoucherApprovedHandler`…) thêm vào `@Import` của **chính annotation này**, không `@Import` riêng từng lớp.
- Test cần cấu hình khác thì chấp nhận một context riêng và nói rõ lý do ở Javadoc của lớp.

`MepPostgres` dựng container PostgreSQL với `max_connections=200` (mặc định 100 không đủ khi nhiều context cùng giữ pool; `SchemaLintIT`, chạy sau cùng, từng báo "remaining connection slots are reserved"). Pool của test là 5 kết nối, `minimum-idle` 1, `leak-detection-threshold` 60 giây (`MepTestDatabaseConfiguration`): kết nối mượn quá 60 giây mà chưa trả thì Hikari ghi "Apparent connection leak detected" kèm stack. Thêm context mới là thêm tối đa 5 kết nối: đừng nâng con số này mà không hỏi vì sao thêm context.

### Máy chủ web thật: `@MepWebServerIntegrationTest` (`vn.mep.testsupport`)

Như `@MepWorkerIntegrationTest` nhưng `webEnvironment = RANDOM_PORT` và `management.server.port=0` (cổng quản lý ngẫu nhiên), dùng cho phần MockMvc không chạy: filter của container (observation, lần chuyển lỗi sang `/error`), header HTTP thật, cổng quản lý, luồng Tomcat. Client gọi HTTP tới `@LocalServerPort` và cổng quản lý (`local.management.port`); người dùng `ACTUATOR_READER` (quyền `platform.actuator:read`) dùng để chứng minh quyền đó không mở actuator ở cổng ứng dụng; token ký tay bằng `LocalJwtIssuer` (`MepWebServerContextInitializer` đặt issuer và kết nối database sớm vì web server khởi động trước `DynamicPropertyRegistrar`). Proxy tin cậy thu về loopback `127.0.0.1` (nguồn không tin cậy là `127.0.0.2`, nối bằng `HttpClient.localAddress`). Cùng quy tắc một context: **không thêm cấu hình riêng**; bean thăm dò mới (`TraceProbeController`, `MdcRecordingFilter`…) thêm vào `MepWebServerTestConfiguration`. Hai bẫy của test máy chủ thật: (1) test pausing của Spring làm cổng quản lý đổi giữa các context (`spring.test.context.cache.pause=ON_CONTEXT_SWITCH` bind lại cổng 0), nên đọc cổng ở mỗi lần dùng, đừng nhớ; (2) context tự dựng trong test (như `GracefulShutdownIT`, `PerfApplication`) phải loại `test-classes` khỏi bước quét component và tránh kéo bean mẫu của test khác.

**Log và test:** console của context Spring là JSON ECS (không phải văn bản): khẳng định bằng trường JSON (`log.level`, `traceId`, `error.stack_trace`). Test dựng lại hệ thống log của Boot (`LoggingFormatTest`, `GatewayLoggingFormatTest`) phải khôi phục logback ở `@AfterEach` (`LoggerContext.reset()` + `ContextInitializer.autoConfig()`, trả thuộc tính hệ thống `CONSOLE_LOG_*`, `LOG_*`, `PID`), nếu không `OutputCaptureExtension` ở test sau trong cùng JVM nhận đầu ra rỗng tùy thứ tự lớp (kiểm bằng `-Dsurefire.runOrder=alphabetical` và `reversealphabetical`). Không thêm `logback-test.xml` (làm mất console JSON); `@MepWorkerIntegrationTest` và `@MepWebServerIntegrationTest` cùng mang `QUIET_SQL_ERROR_LOG_PROPERTY` (hạ log lỗi SQL ồn của Hibernate): giữ hai nơi đồng bộ. `@MepIntegrationTest` mang `mep.security.user-clients=mep-web,mep-dev-cli` (`LocalJwtIssuer` phát token `azp=mep-dev-cli`).

`TestPrincipals` (`vn.mep.testsupport`): dựng `MepAuthenticationToken` cho request MockMvc (`.with(authentication(TestPrincipals.user(tenant, userId, "mã.quyền:hành động")))`) hoặc gắn vào `SecurityContext`, không qua JWT và không qua `PermissionResolver`; `newUser(tenant, …)` cho người dùng id ngẫu nhiên, `userIdOf(token)`. Một nơi dùng chung thay cho các bản chép ở từng IT, và không đụng cấu hình context.

### Công cụ bảo mật (`mep-core/src/test/java/vn/mep/testsupport/security`)

- `@WithMepUser(tenant, user, username, permissions)`: chạy test dưới một người dùng đã đăng nhập, không cần token. Dựng thẳng `MepAuthenticationToken` với `CurrentUser` từ các thuộc tính của annotation, **không qua `PermissionResolver`**: quyền là danh sách `permissions` ghi tại chỗ. Mặc định là `sales.a` của tenant A (khớp `TenantFixtures.TENANT_A`/`USER_A`). Với MockMvc, `TenantContextFilter` đặt `TenantContext` từ principal này như request thật.
- `LocalJwtIssuer`: cấp JWT RS256 ký tay trong bộ nhớ và phục vụ JWKS qua HTTP trên cổng loopback, nên `JwtDecoder` thật của lõi (chữ ký, issuer, audience, hạn) chạy mà không cần Docker cho Keycloak. Đặt `issuer()` vào `spring.security.oauth2.resourceserver.jwt.issuer-uri` bằng `@DynamicPropertySource`. Chỉ để thử đường xác thực (mã lỗi, header 401), không thay cho Keycloak thật.
- `MepKeycloak` + `KeycloakIT`/`KeycloakRealmIT`: Keycloak thật (Testcontainers, tag ghi cùng chỗ với `docker-compose.yml`, nạp đúng `infra/keycloak/realm-mep.json`), chứng minh đầu–cuối người dùng mẫu → token → `/api/me`, cách ly tenant và từ chối audience. Token thật mang thời điểm thật còn `MutableClock` của test đứng ở một mốc cố định trong quá khứ, nên test dùng token thật đặt `MutableClock` về giờ thật ở `@BeforeEach` (sau `MepTestStateReset`); nếu không, việc kiểm hạn mất nghĩa và token đã hết hạn thật vẫn lọt qua.
- Lớp mẫu (controller, service như `SampleDocumentController`, `SampleDocumentService`, `TenantProbeController`) chỉ có ở test, trong `vn.mep.testsupport.sample`: gắn `@TestComponent` và nạp vào test cần bằng `@Import(…)`; không đặt chúng vào code main (lõi chưa có controller nghiệp vụ nào ngoài `GET /api/me`).
- `@ActiveProfiles` thay hẳn profile mặc định: test cần quyền mẫu của profile `dev` khai `@ActiveProfiles({"api", "dev"})` (thiếu `api` thì không có controller).
- MockMvc xóa `SecurityContext` sau mỗi `perform`: muốn gọi service trực tiếp bằng người dùng đó thì gọi **trước** `perform`. Mọi `*IT` dùng chung một database nên dùng mã (code, tên) không trùng giữa các test.
- **`POST` cần `Idempotency-Key`:** dựng request bằng `ApiRequests.postJson(uri, json)` (`vn.mep.testsupport.web`): body JSON kèm khóa UUID mới, như giao diện sinh cho mỗi lần bấm gửi. Gửi lại cùng khóa thì `postJson(uri, json, key)`; đừng thêm `.header("Idempotency-Key", …)` sau `postJson` (hai giá trị khóa bị 400). `POST` tự dựng bằng `post(uri)` không có khóa bị 400 `MEP-API-IDEMPOTENCY-KEY-INVALID`.
- **MockMvc chạy nhiều luồng** (`Concurrency.runTogether` gọi `mvc.perform` trong luồng làm việc): `SecurityContext` của `@WithMepUser` không sang luồng khác, nên mỗi request tự gắn người dùng bằng `.with(authentication(user))` (`SecurityMockMvcRequestPostProcessors`); lấy `user` từ `SecurityContextHolder` ở luồng test **trước** khi tách luồng (xem `IdempotencyIT.concurrentDuplicatesWriteOnce`).
- **Kiểm lỗi API theo `code`, không theo `detail`:** khẳng định `$.code`, `$.status`, `$.errors[*].field`, `$.traceId` khớp `^[0-9a-f]{32}$` và thân không chứa tên lớp hay SQL; `detail` chỉ kiểm khi chính câu chữ là hành vi cần ghim.

## Test bắt buộc theo loại thay đổi

- Bảng có `tenant_id`: phiên tenant B không đọc, không ghi được dữ liệu tenant A (cả truy vấn viết tay).
- Chứng từ: đi đúng vòng đời; người lập không tự duyệt được; số chứng từ chỉ cấp khi duyệt, không trùng khi hai người duyệt đồng thời; đã ghi sổ thì không sửa/xóa, chỉ đảo; không lùi trạng thái đã duyệt (`MEP04`) và không sửa dòng khi đầu đã ghi sổ (`SharedTriggersIT`, `DocumentLifecycleIT`, cổng `DocumentFlowGateIT`).
- Sự kiện hạch toán: bút toán đúng tài khoản theo mục 6, tổng Nợ = tổng Có; kỳ đã khóa hoặc thiếu quy tắc → sự kiện chuyển trạng thái lỗi; một sự kiện xử lý hai lần không sinh hai bút toán.
- Tham số pháp lý: tra theo ngày, ca chuyển giao giữa hai mức.
- Quyền: thiếu quyền → bị từ chối ở tầng service.
- Outbox: sự kiện chỉ ghi khi transaction của chứng từ commit (rollback thì không có); handler lỗi không làm handler khác của cùng sự kiện chạy lại; xử lý hai lần không nhân đôi kết quả (`OutboxStoreIT`, `OutboxProcessorIT`).
- Change feed và nhật ký thay đổi: ghi cùng transaction và mất theo khi rollback, mỗi thay đổi đúng một dòng nhật ký, không rò dòng chờ ghi sang transaction kế tiếp, đổi tenant giữa transaction bị chặn (`ChangeFeedIT`, `UpdatesApiIT`, `AuditLogIT`, `TenantConsistencyIT`). Nhật ký chỉ bắt thay đổi qua JPA: thực thể có `@AuditTrail` mà test sửa bằng SQL thuần thì không có dòng nào, đó là giới hạn đã biết chứ không phải lỗi.

## Quy ước

- Đặt tên theo plugin chạy test: test cần Docker/Testcontainers đặt tên `*IT` (maven-failsafe-plugin, chạy ở `verify`); unit, module, kiến trúc đặt tên `*Test` / `*Tests` (maven-surefire-plugin). Failsafe hiện chỉ khai báo ở `mep-core`: module khác muốn có `*IT` phải khai báo thêm `maven-failsafe-plugin`, nếu không test không chạy.
- Báo cáo coverage JaCoCo: `target/site/jacoco` (unit) và `target/site/jacoco-it` (tích hợp) của từng module. Bỏ qua unit: `-DskipUTs`; bỏ qua IT: `-DskipITs`; bỏ qua cả hai: `-DskipTests`.
- So sánh `BigDecimal` bằng `isEqualByComparingTo`, không `isEqualTo`.
- Tên phương thức test tiếng Anh mô tả hành vi (như `ModularityTests`); Javadoc/comment tiếng Việt, dẫn mục đặc tả khi test một quy tắc nghiệp vụ.
- Dữ liệu mẫu theo doanh nghiệp mẫu của đặc tả: ghế G01 (khung gỗ, ốc vít, sơn, thùng carton; 5 công đoạn), lệnh LSX-0001 (mục 7), ví dụ lương 20 triệu (mục 8). Bộ số liệu dùng để qua cổng giai đoạn đặt ở `docs/phases/<base|gdN>/data/`.
- Inject `Clock` cố định (unit test) hoặc dùng `MutableClock` (test tích hợp) thay vì phụ thuộc ngày chạy test.
- Không có Docker thì test Testcontainers tự bỏ qua — khi báo kết quả phải nói rõ test nào đã bị bỏ qua.
