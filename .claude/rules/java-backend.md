---
paths:
  - "mep-core/src/main/java/**"
  - "mep-integration/src/main/java/**"
  - "mep-contracts/src/main/java/**"
---

# Quy ước Java backend

Bổ sung cách làm cụ thể cho mục "Quy tắc nghiệp vụ và kỹ thuật bắt buộc" của `CLAUDE.md` gốc (không nhắc lại phần đã có ở đó).

**Máy chặn, không chỉ nhắc:** các quy tắc dưới đây về `double`/`float`, `BigDecimal` (tạo từ `double`, `divide` thiếu scale, làm tròn ngoài `Amounts` — `ROUNDING_ONLY_IN_AMOUNTS`; `double`/`float` bị bắt cả khi nằm trong mảng hay tham số kiểu như `List<Double>`), `Clock`, `@Profile` của controller và job, controller gọi repository, field injection, tenant từ request, chỗ được đổi phạm vi tenant (`TENANT_SCOPE_ONLY_IN_ENTRY_POINTS`), handler bất đồng bộ (`NO_ASYNC_REQUEST_HANDLING`), tham số `Pageable`/`Sort` của Spring Data ở controller (`NO_SPRING_DATA_PAGING_IN_CONTROLLERS`) và `@NullMarked` do `ArchitectureRulesTest` chặn (`mep-core/src/test/java/vn/mep/`). Phạm vi chặn là code trong `mep-core` và `mep-contracts`; `mep-integration` chưa được kiểm (hook vẫn báo sớm ở đó). Hook sau mỗi lần ghi file chỉ báo sớm. Muốn thêm quy tắc thì thêm hằng `public static final ArchRule` vào `MepArchitectureRules`, đưa vào `ALL`, và thêm vào `archfixtures.ArchFixtures` một mẫu vi phạm cùng một mẫu hợp lệ kèm test tương ứng; quy tắc viết sai sẽ lộ ra ở hai mẫu đó.

Năm quy tắc cần nói rõ hơn, ba mở rộng ở M2 và hai mới ở M4 (đủ chi tiết ở [ADR 0009](../../docs/adr/0009-rao-chan-chat-luong-tu-dong.md), [ADR 0014](../../docs/adr/0014-quy-uoc-rest-api.md) và `MepArchitectureRules`):

- **Giờ hệ thống:** ngoài `now()` không truyền `Clock`, còn cấm `System.currentTimeMillis()` ở mọi nơi và `Clock.systemUTC()`, `Clock.systemDefaultZone()`, `Clock.system(ZoneId)`, `Clock.tickMillis/tickSeconds/tickMinutes(ZoneId)` ngoài lớp `@Configuration` (chỉ `TimeConfiguration` dựng `Clock` thật). `System.nanoTime()` vẫn dùng được để đo khoảng thời gian.
- **Controller và dữ liệu:** controller không phụ thuộc repository Spring Data, lớp gắn `@Repository` (kể cả repository tự viết bằng `JdbcClient`), `JdbcClient`, `JdbcTemplate`, `NamedParameterJdbcTemplate` hay `EntityManager`; đi qua service.
- **Field injection:** cấm field gắn `@Autowired`, `@Value`, `jakarta.inject.Inject` hay `jakarta.annotation.Resource`; tiêm qua constructor (thành phần của `record` được miễn).
- **Handler bất đồng bộ (`NO_ASYNC_REQUEST_HANDLING`):** lớp `@Controller`/`@RestController` không có phương thức trả về `Callable`, `WebAsyncTask`, `DeferredResult`, `CompletionStage`, `StreamingResponseBody`, `ResponseBodyEmitter` (kể cả bọc trong `ResponseEntity<…>`). `TenantContextFilter` chỉ bọc lần dispatch đầu của request: phần chạy ở luồng khác không có `TenantContext`, bảng có RLS thấy 0 dòng mà không báo lỗi. Xuất file làm đồng bộ cho tới khi có cách truyền tenant sang luồng async.
- **Phân trang của Spring Data (`NO_SPRING_DATA_PAGING_IN_CONTROLLERS`):** lớp `@Controller`/`@RestController` không có phương thức nào (kể cả thừa hưởng) nhận tham số `Pageable` hay `Sort` của Spring Data, kể cả kiểu con như `PageRequest`. `Pageable` nhận `sort` theo mọi thuộc tính, kể cả thuộc tính lồng: client dò được thứ tự theo thuộc tính không được xem ("sort oracle") và thuộc tính lạ ra 500. Dùng `PageQuery` kèm `@SortableBy`; service và repository vẫn nhận `Pageable` bình thường.

## Tiền và số lượng

- Tạo `BigDecimal` từ chuỗi hoặc số nguyên: `new BigDecimal("1250.5")`, `BigDecimal.valueOf(1_000_000L)`. Không dùng `new BigDecimal(double)`: nó giữ nguyên sai số nhị phân.
- So sánh bằng `compareTo`, không bằng `equals` (`1.0` và `1.00` không `equals`).
- **Làm tròn** ([ADR 0015](../../docs/adr/0015-lam-tron-half-up.md)): `HALF_UP`, VND scale 0, đơn giá và số lượng scale 4, làm tròn một lần ở cuối phép tính (không làm tròn thừa số hay tỷ lệ trước khi nhân). Chỉ `vn.mep.platform.kernel.Amounts` làm tròn: `vnd`, `quantity`, `unitPrice`, `lineAmount(quantity, unitPrice)`, `vndPercentOf(base, ratePercent)`, `divide(dividend, divisor, scale)`. Ngoài `Amounts`, `setScale`/`divide`/`round` có `RoundingMode` hay `MathContext` bị `ROUNDING_ONLY_IN_AMOUNTS` chặn trong build; `setScale(int)` không kèm chế độ làm tròn vẫn dùng được. Cần cách làm tròn chưa có thì thêm vào `Amounts`. Ngoại tệ và tỷ giá chưa có (điểm chưa chốt).
- JPA: `@Column(precision = 19, scale = 0)` cho tiền VND, `scale = 4` cho đơn giá/số lượng; khớp kiểu `numeric` trong migration.
- JSON: field DTO kiểu `BigDecimal`; bean `JsonMapper` của lõi (`JacksonConfiguration`) ghi thành chuỗi `toPlainString` và đọc cả chuỗi lẫn số không mất chính xác. Khi tự đọc payload động (`JsonNode`, `Map`) bằng mapper khác thì bật `DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS` để số không bị đọc thành `double`.

## Multi-tenant và phân quyền

- `tenant_id` lấy từ claim trong JWT (security context), không nhận từ path, query, header hay body. Client gửi `tenantId` ở query hoặc header thì bỏ qua; ở body thì bị từ chối 400 `MEP-API-MALFORMED-BODY` như mọi field lạ (ADR 0014).
- **Luồng xác thực của lõi** ([ADR 0013](../../docs/adr/0013-keycloak-xac-thuc-quyen-o-loi.md), gói `vn.mep.platform.internal.security`): JWT của Keycloak được kiểm chữ ký (khóa tải từ JWKS ở lần giải mã đầu, khởi động không gọi Keycloak), rồi kiểm issuer, audience `mep-core`, `exp` bắt buộc và hạn theo bean `Clock`, header `typ`, và từ chối token có claim `cnf` (ràng buộc khóa người gửi, lõi không hỗ trợ) (`MepJwtValidators`, dựng trên bộ kiểm mặc định của Spring Security) → `MepJwtAuthenticationConverter` dựng `MepAuthenticationToken`, principal là `CurrentUser` (token có `tenant_id`) hoặc `ServiceClient` (token không có `tenant_id`, `azp` nằm trong `mep.security.service-clients`) → `TenantContextFilter` bọc phần còn lại của chuỗi filter trong `TenantContext.runAs` **chỉ cho người dùng**. `sub` hoặc `tenant_id` không phải UUID, hoặc thiếu mà `azp` không phải client dịch vụ đã khai → 401. Token dịch vụ không có tenant nên truy cập DB thấy 0 dòng, đúng như thiết kế.
- **Tenant và người dùng trong code:** `CurrentUser.current()` (`Optional`, rỗng khi chưa đăng nhập hoặc là client dịch vụ) hoặc `CurrentUser.require()` (ném `IllegalStateException`) cho người dùng của request; `TenantContext` cho tenant và người dùng của transaction. Không đọc `SecurityContextHolder` rải rác. `error_description` của `WWW-Authenticate` là tiếng Anh ASCII ngắn (RFC 6750 mục 3), lý do tiếng Việt ghi ở log: ngoại lệ hẹp của quy ước thông điệp tiếng Việt; thân `ProblemDetail` của 401/403 vẫn tiếng Việt.
- **Quy tắc `TENANT_SCOPE_ONLY_IN_ENTRY_POINTS`:** `TenantContext.runAs/callAs` (kể cả tham chiếu method) chỉ được gọi ở chính `TenantContext`, gói `vn.mep.platform.internal.security` và lớp có profile gộp **đúng** `{"worker"}` (hiện là `WorkerScope`; `@Profile({"api","worker"})` không được miễn; lớp ẩn danh, lớp cục bộ và lớp lồng không `static` được miễn khi một lớp bao ngoài của chúng được miễn, còn lớp lồng `static` phải tự có `@Profile("worker")`). Cũng áp cho `TenantContext.callWithoutTenant` (gỡ tenant). Service, controller, listener… muốn chạy dưới tenant khác là cách vượt cách ly; cần thì đi qua job của worker và `WorkerScope` ([ADR 0017](../../docs/adr/0017-co-che-nghiep-vu-dung-chung.md)).
- Tenant và người dùng của phiên nằm ở `TenantContext` (`vn.mep.platform.kernel`, module khác khai `"platform :: kernel"` trong `allowedDependencies`, ADR 0012). Request thật: `TenantContextFilter` điền từ JWT. Job của worker: `WorkerScope.callInTenant(tenantId, …)` (đặt `TenantContext` với `SYSTEM_USER_ID`, danh tính hệ thống và `traceId`), chỉ gọi ngoài transaction. Ngữ cảnh gắn với luồng và **không tự truyền sang luồng khác**: code chuyển việc sang executor tự mở lại phạm vi trong luồng đó.
- **Transaction tự đặt biến phiên.** `TenantSessionJpaDialect` chạy `set_config(…, true)` cho `app.tenant_id`, `lock_timeout` và `statement_timeout` ở đầu mọi transaction (ADR 0011): code nghiệp vụ không tự gọi `set_config`. Hệ quả: mọi truy cập database phải nằm trong transaction (ngoài transaction đọc, sửa, xóa thấy 0 dòng không báo lỗi, còn `insert` bị từ chối `42501`; CRUD kế thừa của repository Spring Data tự mở transaction, còn `JdbcClient`/`EntityManager` trần và phương thức truy vấn khai báo thêm `findBy…`/`@Query` thì phải nằm trong `@Transactional`); tenant đọc một lần lúc bắt đầu nên đổi `TenantContext` giữa chừng không đổi tenant của transaction đang chạy, muốn đổi thì mở transaction mới (`REQUIRES_NEW`) trong phạm vi mới. Timeout: api 5 giây khóa / 30 giây câu lệnh, worker 10 giây / 5 phút (`mep.db.*`).
- Thực thể kế thừa `TenantEntity`: lưu mới thì `tenantId` lấy từ `TenantContext`, flush khi tenant của phiên đã đổi sang tenant khác thì ném `IllegalStateException` ở tầng ứng dụng, trước lỗi vi phạm policy của database; thực thể detached lưu dưới tenant khác thì RLS cùng `@Version` chặn (`ObjectOptimisticLockingFailureException`); `tenantId` không bao giờ nhận từ request.
- Kiểm tra quyền ở tầng service: `@PreAuthorize("hasAuthority('sales.order:approve')")`, quyền dạng `<module>.<chức năng>:<hành động>` (mục 10.1). Controller không tự kiểm tra quyền; lớp mẫu dùng làm ví dụ chỉ có ở test, không có trong JAR. Quyền nạp ở lõi qua `PermissionResolver`, cache theo `(tenant, người dùng)` với TTL `mep.security.permission-cache-ttl` (60 giây): đổi quyền có hiệu lực trong vòng TTL. Nguồn quyền hiện là `mep.security.static-grants` ở profile `dev` (chạy `--spring.profiles.active=api,dev`); GĐ 0 thay bằng bảng `plt`, cache giữ nguyên.
- **Đường truy cập của lõi** (`SecurityConfiguration`): `/actuator/health/**` và `GET /.well-known/oauth-protected-resource` cùng mọi đường dẫn con của nó (metadata RFC 9728: `resource`, `authorization_servers` trỏ về issuer, `bearer_methods_supported`) công khai, cùng `GET /v3/api-docs` và `/v3/api-docs/**` (OpenAPI của springdoc, chỉ có nội dung khi `springdoc.api-docs.enabled=true`: profile `dev` và test của OpenAPI, còn lại 404); actuator còn lại cần `platform.actuator:read`; `/api/**` cần đăng nhập; mọi đường dẫn khác bị từ chối. Không phiên, không CSRF (token ở header `Authorization`); CORS chỉ cho `/api/**` và origin `MEP_WEB_ORIGIN`.
- Phạm vi dữ liệu theo đơn vị (kho, phân xưởng) lọc trong truy vấn cùng lúc với tenant.

## Web/API ([ADR 0014](../../docs/adr/0014-quy-uoc-rest-api.md))

Quy tắc ngắn ở `CLAUDE.md` gốc (mục "Web/API"); đây là cách viết code. Mã lỗi và tiêu đề: [docs/api/ma-loi.md](../../docs/api/ma-loi.md).

- **Ném lỗi nghiệp vụ** ở service: `throw new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy đơn hàng " + code)` cho lỗi chung, hoặc mã riêng của module: `enum SalesErrorCode implements ErrorCode` đặt trong `internal` của module (`CREDIT_LIMIT_EXCEEDED("MEP-SAL-CREDIT-LIMIT-EXCEEDED", 409, "Vượt hạn mức công nợ")`), kèm một dòng ở `docs/api/ma-loi.md`. Lỗi theo field: `new BusinessException(code, detail, List.of(new FieldViolation("lines[0].quantity", "…")))`. `detail` là câu tiếng Việt hiển thị được cho người dùng: không đưa tên lớp, SQL hay thông điệp của ngoại lệ gốc vào. Không `@ResponseStatus` trên ngoại lệ tự viết (bị bỏ qua, ra 500 `MEP-API-INTERNAL`), không tự dựng `ResponseEntity` lỗi ở controller, không bắt rồi nuốt `BusinessException`.
- **Dữ liệu vào:** DTO của `@RequestBody` kiểm bằng Jakarta Validation (`@Valid`, `@NotBlank`, `@Size`…) → 400 `MEP-API-VALIDATION` kèm `errors[]`; field lạ trong body → 400 `MEP-API-MALFORMED-BODY`. Tiền, số lượng là `BigDecimal` ở DTO; JSON tự thành chuỗi.
- **Danh sách offset:** controller nhận `@SortableBy(value = {"code", "createdAt"}, defaultSort = "code,asc") PageQuery page`, gọi repository bằng `page.toPageable()` (đã thêm `id asc`) và trả `PageResult.of(springDataPage)`. Tên thuộc tính ở `@SortableBy` là tên thuộc tính của thực thể. Không nhận `Pageable`/`Sort` của Spring Data ở controller (`NO_SPRING_DATA_PAGING_IN_CONTROLLERS` chặn trong build). Bảng lớn: nhận `CursorQuery`, truy vấn `id > after` theo `id` tăng dần với `cursor.limitPlusOne()` dòng (để database sắp xếp và so sánh UUID, không dùng `UUID.compareTo`), trả `CursorPage.of(rows, size, idOf)`.
- **Sửa một bản ghi** (`PUT`/`PATCH`/`DELETE`): `GET` trả `ResponseEntity` có `.eTag(ETags.of(entity))`; controller nhận `@RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch` (`required = false` để thiếu header ra 428 thay vì 400 của Spring MVC), gọi `ETags.parseIfMatch(ifMatch)` rồi truyền số phiên bản vào service; service nạp bản ghi, `ETags.requireVersion(entity, expected)`, sửa, `saveAndFlush`; controller trả `.eTag(ETags.of(saved))` mới. ETag là `version` của **gốc aggregate**: sửa dòng con (dòng chứng từ…) phải tăng `version` của gốc (khóa `OPTIMISTIC_FORCE_INCREMENT` hoặc cập nhật chính gốc), nếu không ETag đứng yên và `If-Match` cũ vẫn khớp. Phân tích `If-Match` ở controller chạy trước `@PreAuthorize` của service: người thiếu quyền mà thiếu `If-Match` nhận 428/400 thay vì 403 (không lộ dữ liệu).
- **`POST`:** controller không đọc `Idempotency-Key` (filter xử lý). Tạo mới trả `201` kèm `Location`; muốn trả `ETag` của phiên bản đã ghi thì service `saveAndFlush` trước khi dựng phản hồi (`version` chỉ có sau flush, và commit nằm ở filter). Thân trả về nên nhỏ (phản hồi được đệm và lưu nguyên vào `plt.idempotency_record` 24 giờ; xuất file, tìm kiếm phức tạp dùng `GET`), và controller không bắt lỗi của service rồi trả 2xx: ở `POST` lỗi đó đã đánh dấu transaction của filter rollback-only nên filter trả 500. Service `POST` chạy trong transaction của filter: `isolation`/`readOnly`/`REQUIRES_NEW` không có tác dụng như thường lệ, lazy loading chỉ chạy được ở `POST`; chi tiết ở `CLAUDE.md`, mục Bẫy.
- **Không handler bất đồng bộ** (xem quy tắc ở đầu file).
- **Jackson:** chỉ `tools.jackson.*` (Jackson 3). springdoc 3 kéo Jackson 2 (`com.fasterxml.jackson.databind`) vào classpath chạy thật; import nhầm thì biên dịch được nhưng mapper đó không có cấu hình chung (`BigDecimal` dạng chuỗi, từ chối field lạ).
- **`openapi.json`:** thêm hoặc đổi endpoint, DTO thì chạy lệnh cập nhật `docs/api/openapi.json` (`CLAUDE.md`, mục Lệnh) và commit file cùng thay đổi; `OpenApiDocumentIT` làm hỏng build nếu quên. `ErrorProbeController`, `MoneyProbeController` và các lớp mẫu khác chỉ có ở test nên không vào tài liệu.

## Thực thể JPA

- Kế thừa `TenantEntity` (bảng có `tenant_id`) hoặc `BaseEntity` (bảng không có `tenant_id`): `id` UUID v7 do Hibernate cấp lúc lưu (không tự gán, chưa lưu thì `null`, chỗ bắt buộc đã lưu dùng `requireId()`), `version` `@Version Long`, nhật ký tạo/sửa do Spring Data auditing đặt theo `Clock` và `TenantContext` (ADR 0010). Cột khớp quy ước ở `docs/db/quy-uoc.md`.
- `equals` theo `id` (thực thể chưa lưu chỉ bằng chính nó), `hashCode` theo lớp; không ghi đè hai hàm này theo cách khác.
- Danh sách dòng con nạp lười: kiểm bằng `SqlCounter` để không bị N+1 (dùng `join fetch` hoặc nạp theo lô).
- Dòng ghi bằng JDBC viết tay (ngoài JPA: nhật ký job, outbox, change feed, nhật ký thay đổi) lấy id từ `vn.mep.platform.kernel.Ids.newId()` (UUID v7, cùng bộ sinh với `BaseEntity`), không dùng `UUID.randomUUID()` (v4) hay gọi lớp nội bộ của Hibernate.

## Hai vai trò tiến trình

- `@RestController` gắn `@Profile("api")`. Job, `@Scheduled` (kể cả nhiều lịch gói thành `@Schedules`), poller outbox gắn `@Profile("worker")`; job dựng theo mẫu `@SchedulerLock` + `JobRunner` của ADR 0017.
- Không gọi HTTP ra ngoài trong transaction ghi DB. Việc gửi sang integration-gateway đi qua outbox, do worker thực hiện.

## Transaction và đồng thời

- Kiểm tra lúc ghi (giữ hàng, hạn mức công nợ, cấp số chứng từ) khóa dòng: `@Lock(LockModeType.PESSIMISTIC_WRITE)` hoặc `SELECT … FOR UPDATE`. Poller outbox dùng `FOR UPDATE SKIP LOCKED`.
- Chứng từ và dòng `plt.outbox_event` ghi trong cùng một `@Transactional`.
- Sửa chứng từ dùng khóa lạc quan (`@Version`) để hai người sửa cùng lúc không ghi đè nhau.
- `spring.jpa.open-in-view` đã tắt: nạp đủ dữ liệu trong service, không lazy-load ở controller (lazy loading ở `POST /api/**` chạy được vì transaction của filter `Idempotency-Key` còn mở, nhưng ở `GET` thì không: đừng dựa vào đó).

## Ngày giờ

- Inject `java.time.Clock`, không gọi `LocalDate.now()` trực tiếp trong logic nghiệp vụ (để test được ca chuyển giao tham số pháp lý, kỳ kế toán). Không tự dựng `Clock.system…` ở code nghiệp vụ: bean `Clock` thật chỉ có ở `TimeConfiguration` (múi giờ `Asia/Ho_Chi_Minh`).
- Ngày chứng từ (`doc_date`) quyết định kỳ kế toán và tham số pháp lý, không phải ngày hệ thống lúc ghi.

## Null

- Mọi package có `@NullMarked` (`org.jspecify.annotations.NullMarked` trong `package-info.java`): tham số, giá trị trả về, field mặc định không null. NullAway (Error Prone) chặn lúc build ở code main của `vn.mep`; code test tắt NullAway nhưng vẫn chạy Error Prone.
- NullAway kiểm theo `AnnotatedPackages=vn.mep`, nên package thiếu `@NullMarked` vẫn bị kiểm. `@NullMarked` là khai báo JSpecify cho IDE và công cụ khác, và được quy tắc `EVERY_PACKAGE_NULL_MARKED` bắt buộc.
- Giá trị có thể null phải ghi `@Nullable` của JSpecify (`org.jspecify.annotations.Nullable`), không dùng `@Nullable` của thư viện khác.
- Package mới phải có `package-info.java` gắn `@NullMarked`; `ArchitectureRulesTest` kiểm tra.
- Thêm annotation processor mới (MapStruct, Hibernate...) vào `annotationProcessorPaths` của `maven-compiler-plugin` ở pom cha: khi đã khai báo danh sách này, javac không tự tìm processor trên classpath.

## Đặt tên và ngôn ngữ

- Tên lớp, bảng, cột theo `docs/thuat-ngu.md`. Thuật ngữ mới thì thêm vào đó trước rồi mới đặt tên trong code.
- Javadoc, comment và thông điệp cho người dùng bằng tiếng Việt. Comment giải thích *vì sao*, dẫn mục đặc tả hoặc ADR khi có (ví dụ `// mục 10.3: người lập không được tự duyệt`).
