# Base M4 · Quy ước Web/API — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Mọi API của lõi nói cùng một "ngôn ngữ": lỗi là `ProblemDetail` (RFC 9457) có mã `MEP-…` ổn định, `detail` tiếng Việt, `errors[]` theo field và `traceId`; JSON giữ chính xác tiền và số lượng (`BigDecimal` là chuỗi) và từ chối field lạ; danh sách có phân trang offset (sort theo danh sách cho phép) và keyset; sửa có `ETag`/`If-Match`; `POST` có `Idempotency-Key` chạy đúng một lần; `openapi.json` sinh trong build và được giữ khớp với bản đã commit.

**Architecture:** Kiểu công khai (mã lỗi, `BusinessException`, phân trang, `ETags`) nằm ở `vn.mep.platform.kernel` (ADR 0012). Hạ tầng web nằm ở `vn.mep.platform.internal.web`: filter `traceId`, `ApiProblems` (một bảng ánh xạ lỗi → `ProblemDetail`), `@RestControllerAdvice`, `ErrorController` cho `/error`, cấu hình Jackson 3, resolver phân trang và springdoc. `Idempotency-Key` là một filter trong chuỗi bảo mật, đứng sau `TenantContextFilter`. Filter này mở **một transaction bao cả request**: advisory lock theo khóa, tra bản ghi, chạy controller, lưu phản hồi 2xx, rồi commit chung với dữ liệu nghiệp vụ. Nhờ vậy không có cửa sổ ghi hai lần, và phản hồi chỉ được gửi sau khi commit.

**Tech Stack:** Java 21, Spring Boot 4.1.3 (Spring Framework 7, Spring Security 7, Jackson 3 `tools.jackson`), Hibernate Validator (`spring-boot-starter-validation`), springdoc-openapi 3.2.0 (`springdoc-openapi-starter-webmvc-api`), PostgreSQL 17, Testcontainers, MockMvc, ArchUnit, JUnit 5 + AssertJ.

**Spec:** `docs/superpowers/specs/2026-11-22-base-be-fe-design.md`, mục "M4 · Quy ước Web/API" và dòng quyết định REST. Bảng của spec ghi số 0012 cho ADR này, nhưng số thực tế là **0014** vì 0009–0013 đã dùng. Đặc tả liên quan: `docs/spec/09-kien-truc.md` (9.2, 9.4), ADR 0004, 0007, 0011, 0012, 0013.

Việc hoãn từ M3 đưa vào mốc này (memory `project-base-m1-viec-de-sau`):
- Thân `ProblemDetail` tiếng Việt cho 401/403; header `WWW-Authenticate` vẫn ASCII.
- Async dispatch chạy không có tenant (`TenantContextFilter` bỏ qua async).
- Ghi bẫy đổi tên starter của Boot 4 vào `CLAUDE.md`.

**Lệch spec có chủ ý (ruling của controller, ghi vào ADR 0014):**
1. **Job dọn `plt.idempotency_record` dời sang M5.** `FORCE ROW LEVEL SECURITY` áp cả `mep_owner`. Luật `TENANT_POLICY_WEAKENED` cấm policy permissive thứ hai. Vì vậy worker không thể xóa chéo tenant nếu chưa có cơ chế hàm `SECURITY DEFINER` đa tenant; ADR 0011 đã hẹn cơ chế này ở M5 (`plt.claim_outbox_events`). M4 chỉ có cột `expires_at`: bản ghi quá hạn được coi như chưa có. Nếu sai thì cái giá là bảng dev phình thêm tới M5.
2. **Field `tenantId` (và mọi field lạ) trong body bị từ chối 400**, không còn "bỏ qua" như test M3. Đây là hệ quả trực tiếp của quy tắc "Jackson từ chối field lạ" và khớp `CLAUDE.md` ("bỏ qua hoặc từ chối"). `tenantId` trên query và header vẫn bị bỏ qua.
3. **`Idempotency-Key` chỉ áp cho `POST` dưới `/api/**` của người dùng (`CurrentUser`).** Client dịch vụ không có tenant nên không ghi được bảng có RLS; họ đi qua mà không cần khóa. Xem lại cùng điểm chưa chốt "Gateway gọi lõi thay mặt một tenant". `PUT`/`PATCH`/`DELETE` không cần khóa vì đã có `If-Match`.
4. **Handler bất đồng bộ bị cấm** (`Callable`, `DeferredResult`, `StreamingResponseBody`…) bằng ArchUnit, cho tới khi có cách truyền tenant sang luồng async. Hiện các handler này chạy không có tenant, thấy 0 dòng mà không báo lỗi. Xuất file làm đồng bộ.

## Global Constraints

- **Build:** dùng JDK 21. Bash: `export JAVA_HOME='/c/Program Files/Java/jdk-21.0.12.1'; export PATH="$JAVA_HOME/bin:$PATH"`. PowerShell: `$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.12.1'; $env:Path = "$env:JAVA_HOME\bin;$env:Path"`.
  - Lệnh: `./mvnw -B verify` (cần Docker), `./mvnw -B verify -DskipITs`; chạy một module thì thêm `-pl <module> -am`.
  - Chạy `./mvnw spotless:apply` trước mỗi commit. Đổi `pom.xml` thì chạy `clean`.
- **Ngôn ngữ:** tên lớp, bảng, cột, phương thức test, mã lỗi bằng tiếng Anh; Javadoc, comment, `title`/`detail`/`message` của lỗi bằng tiếng Việt có dấu. Riêng `error_description` của `WWW-Authenticate` vẫn là tiếng Anh ASCII (Ruling 4 của M3).
- **Null:** mọi package mới (main và test) có `package-info.java` gắn `@NullMarked`; giá trị có thể null ghi `org.jspecify.annotations.Nullable`.
- **Tenant:** tenant và người dùng chỉ lấy từ `CurrentUser`/`TenantContext`, không bao giờ từ request. Không gọi `TenantContext.runAs/callAs` ngoài gói `internal.security` và lớp `@Profile("worker")`.
- **Mã lỗi:** khớp `^MEP-[A-Z]{2,4}-[A-Z0-9]+(-[A-Z0-9]+)*$` và là duy nhất. Lỗi chung của web dùng nhóm `API` (bảng ở Task 1); module nghiệp vụ sau này dùng nhóm theo schema (`MEP-SAL-…`).
- **Thân lỗi** `Content-Type: application/problem+json`, có các member:
  - `type` = `urn:mep:problem:<code>` (ví dụ `urn:mep:problem:MEP-API-VALIDATION`);
  - `title` = tiêu đề tiếng Việt của mã;
  - `status`;
  - `detail` (tiếng Việt, cụ thể);
  - `instance` = `request.getRequestURI()` (không kèm query);
  - `code`;
  - `traceId`;
  - `errors` luôn có mặt (mảng rỗng khi không có lỗi field), mỗi phần tử `{ "field": "...", "message": "..." }`.
  
  Không bao giờ chứa tên lớp Java, stack, thông điệp gốc của ngoại lệ, tên ràng buộc database hay câu SQL.
- **`traceId`:** 32 ký tự hex thường (dạng trace-id của W3C), sinh mỗi request; MDC key `traceId`; request attribute `vn.mep.traceId`. Lỗi 500 ghi log mức `ERROR` kèm `traceId` và stack.
- **JSON (Jackson 3):** `BigDecimal` ghi thành chuỗi dạng thường (`toPlainString`, không ký pháp khoa học); đọc được cả chuỗi lẫn số mà không mất chính xác; `USE_BIG_DECIMAL_FOR_FLOATS` bật; field lạ thì lỗi; ngày giờ ISO-8601 (`Instant` → `"2026-11-23T03:04:05Z"`, `LocalDate` → `"2026-11-23"`); số nguyên vẫn là số JSON.
- **Phân trang offset:**
  - `page` bắt đầu từ 0, mặc định 0;
  - `size` mặc định 20, từ 1 đến 200, ngoài khoảng thì 400 (không tự kẹp);
  - `sort=<thuộc tính>,asc|desc` lặp lại được, chỉ nhận thuộc tính trong danh sách cho phép; hướng mặc định `asc`;
  - luôn thêm `id asc` cuối cùng để thứ tự ổn định.
- **Phân trang keyset:** `cursor` mờ đục (base64url không padding của 16 byte UUID, 22 ký tự), `size` như trên. Thứ tự theo `id` (UUID v7, tăng theo thời gian); `nextCursor` là `null` khi hết.
- **ETag/If-Match:**
  - ETag mạnh `"<version>"` (ví dụ `"3"`);
  - thiếu `If-Match` → 428 `MEP-API-PRECONDITION-REQUIRED`;
  - `If-Match` sai dạng (`*`, `W/"3"`, danh sách, không phải số) → 400 `MEP-API-INVALID-PARAMETER`;
  - lệch phiên bản → 409 `MEP-API-CONFLICT`.
- **`Idempotency-Key`:**
  - Bắt buộc cho mọi `POST` dưới `/api/**` mà principal là `CurrentUser`.
  - Dạng hợp lệ, sau khi bỏ cặp nháy kép bao ngoài nếu có: 1–128 ký tự `[A-Za-z0-9._:-]`.
  - Phạm vi khóa: `(tenant, người dùng, khóa)`; giữ 24 giờ (`mep.web.idempotency.ttl`).
  - Body tối đa 1 MiB = 1048576 byte (`mep.web.idempotency.max-request-size`); quá thì 413.
  - Dấu vân tay: SHA-256 hex của `METHOD + " " + requestURI + ("?" + query nếu có) + "\n"` nối với các byte của body.
  - Chỉ lưu phản hồi 2xx: `status`, body, `Content-Type`, `Location`, `ETag`. Phát lại kèm header `Idempotent-Replayed: true`.
  - Cùng khóa, khác dấu vân tay → 422.
  - Thiếu khóa hoặc sai dạng → 400.
  - Chờ khóa quá `lock_timeout` → 409 `MEP-API-IDEMPOTENCY-IN-PROGRESS`.
- **springdoc:**
  - Thư viện `org.springdoc:springdoc-openapi-starter-webmvc-api:3.2.0`.
  - `/v3/api-docs` chỉ bật khi `springdoc.api-docs.enabled=true` (bật ở profile `dev` và trong test).
  - Bản đã commit ở `docs/api/openapi.json`; cập nhật bằng `-Dmep.openapi.update=true`.
- **Code:**
  - Controller REST gắn `@Profile("api")`; lớp mẫu (controller, service probe) chỉ có ở test, gắn `@TestComponent` và nạp bằng `@Import`.
  - Không `double`/`float`; không `Instant.now()`/`LocalDate.now()` không tham số, dùng bean `Clock`.
  - Không `@Lob` cho cột `bytea`: trên PostgreSQL, `@Lob` ánh xạ sang `oid`.
- **Test:** test cần Docker đặt tên `*IT` và gắn `@MepIntegrationTest`; unit test đặt tên `*Test`. Mọi `*IT` dùng chung một database, nên mã dữ liệu phải duy nhất cho từng test.
- **Commit:** commit sau mỗi task.
  - Message tiếng Việt dạng `feat(m4): …`, `test(m4): …`, `docs(m4): …`.
  - Dòng cuối là `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
  - Không `--no-verify`, không `--amend`, không push.
- **File:** ghi bằng đường dẫn tuyệt đối dưới `C:\Users\ADMIN\Documents\java\claude\Enterprise`. Không sửa migration đã có trên `main`; migration mới đặt tên `V<yyyyMMddHHmm>__plt_<mô_tả>.sql`.

## Review Focus

- **Lỗi không lường (500):** thân lỗi không lộ thông điệp, tên lớp hay stack của ngoại lệ; có `traceId`, và chính `traceId` đó nằm trong dòng log `ERROR` → Task 3, `unexpectedErrorHidesDetailsButCarriesTraceId`.
- **Bấm đúp:** cùng `Idempotency-Key` gửi đồng thời hai lần → đúng một lần ghi; hai phản hồi cùng status và body, một phản hồi mang `Idempotent-Replayed` → Task 8, `concurrentDuplicatesWriteOnce`.
- **Rò `traceId`:** `traceId` không sót sang request sau trên cùng luồng; mỗi request một `traceId`; lần chuyển `/error` giữ `traceId` của request gốc → Task 3, `TraceIdFilterTest`.
- **Ngôn ngữ của thông điệp:** client gửi `Accept-Language: en-US` → thông điệp kiểm tra dữ liệu vẫn tiếng Việt → Task 3, `validationMessagesStayVietnameseWhateverAcceptLanguage`.
- **Chính xác của số:** `new BigDecimal("1E+3")` ghi ra `"1000"`; `2^53+1` và `0.1` gửi dạng số JSON vẫn đọc đúng tuyệt đối; số nguyên không bị đổi thành chuỗi → Task 2, `JacksonConventionsTest`.

## Cấu trúc file

| File | Trách nhiệm |
|---|---|
| `docs/adr/0014-quy-uoc-rest-api.md`, `docs/api/ma-loi.md` | Quyết định REST; danh mục mã lỗi sống (thêm dần theo module) |
| `vn/mep/platform/kernel/` `ErrorCode`, `CommonErrorCode`, `BusinessException`, `FieldViolation` | Mã lỗi và ngoại lệ nghiệp vụ dùng chung |
| `vn/mep/platform/kernel/` `PageQuery`, `SortableBy`, `PageResult`, `CursorQuery`, `CursorPage`, `ETags` | Phân trang, keyset, phiên bản ↔ ETag |
| `vn/mep/platform/internal/web/` `TraceIds`, `TraceIdFilter`, `WebConfiguration` | `traceId` theo request, đăng ký filter và resolver |
| `vn/mep/platform/internal/web/` `ApiProblems`, `ApiExceptionHandler`, `ApiErrorController` | Lỗi → `ProblemDetail` (một bảng ánh xạ), advice, `/error` |
| `vn/mep/platform/internal/web/` `JacksonConfiguration` | Quy ước JSON |
| `vn/mep/platform/internal/web/` `PageQueryArgumentResolver`, `CursorQueryArgumentResolver` | Đọc tham số phân trang |
| `vn/mep/platform/internal/web/OpenApiConfiguration.java` | Thông tin API, bearer, `BigDecimal` là chuỗi |
| `vn/mep/platform/internal/web/idempotency/` | `IdempotencyRecord`, `IdempotencyRecordRepository`, `IdempotencyStore`, `IdempotencyFilter`, `IdempotencyProperties`, `IdempotencyConfiguration`, `CachedBodyRequest` |
| `vn/mep/platform/internal/security/` `ProblemAuthenticationEntryPoint`, `ProblemAccessDeniedHandler` | Thân 401/403, giữ `WWW-Authenticate` |
| `db/migration/plt/V202611231000__plt_idempotency_record.sql` | Bảng `plt.idempotency_record` |
| `src/main/resources/ValidationMessages.properties` | Thông điệp Bean Validation tiếng Việt |
| test `vn/mep/testsupport/web/` | `ApiRequests` (POST kèm khóa), `ErrorProbeController`, `MoneyProbeController` |
| test `vn/mep/testsupport/sample/` | Mở rộng controller/service/repository mẫu: trang, keyset, GET/PUT có ETag, `submit` |

---

### Task 1: ADR 0014 và mã lỗi dùng chung

**Files:**
- Create: `docs/adr/0014-quy-uoc-rest-api.md`, `docs/api/ma-loi.md`
- Create: `mep-core/src/main/java/vn/mep/platform/kernel/ErrorCode.java`, `CommonErrorCode.java`, `BusinessException.java`, `FieldViolation.java`
- Modify: `docs/README.md` (thêm dòng ADR 0014 vào bảng ADR), `mep-core/src/main/java/vn/mep/platform/kernel/package-info.java` (Javadoc liệt kê kiểu mới)
- Test: `mep-core/src/test/java/vn/mep/platform/kernel/CommonErrorCodeTest.java`, `BusinessExceptionTest.java`

**Interfaces:**
- Produces:
  - `public interface ErrorCode { String code(); int httpStatus(); String title(); }`
  - `public enum CommonErrorCode implements ErrorCode`, với các hằng dưới đây.
  - `public record FieldViolation(String field, String message)`.
  - `public class BusinessException extends RuntimeException`, có hai constructor `(ErrorCode errorCode, String detail)` và `(ErrorCode errorCode, String detail, List<FieldViolation> violations)` (bản sao bất biến); các getter `errorCode()`, `detail()`, `violations()`; `getMessage()` trả `code + ": " + detail` để ghi log.

| Hằng | `code` | `httpStatus` | `title` |
|---|---|---|---|
| `VALIDATION` | `MEP-API-VALIDATION` | 400 | Dữ liệu không hợp lệ |
| `MALFORMED_BODY` | `MEP-API-MALFORMED-BODY` | 400 | Nội dung gửi lên không đọc được |
| `INVALID_PARAMETER` | `MEP-API-INVALID-PARAMETER` | 400 | Tham số không hợp lệ |
| `IDEMPOTENCY_KEY_INVALID` | `MEP-API-IDEMPOTENCY-KEY-INVALID` | 400 | Thiếu hoặc sai khóa chống gửi trùng |
| `REQUEST_REJECTED` | `MEP-API-REQUEST-REJECTED` | 400 | Yêu cầu bị từ chối |
| `UNAUTHENTICATED` | `MEP-API-UNAUTHENTICATED` | 401 | Chưa đăng nhập hoặc phiên đã hết hạn |
| `FORBIDDEN` | `MEP-API-FORBIDDEN` | 403 | Không có quyền thực hiện |
| `NOT_FOUND` | `MEP-API-NOT-FOUND` | 404 | Không tìm thấy |
| `METHOD_NOT_ALLOWED` | `MEP-API-METHOD-NOT-ALLOWED` | 405 | Phương thức không được hỗ trợ |
| `NOT_ACCEPTABLE` | `MEP-API-NOT-ACCEPTABLE` | 406 | Không trả được định dạng yêu cầu |
| `CONFLICT` | `MEP-API-CONFLICT` | 409 | Dữ liệu đã bị người khác sửa |
| `DATA_INTEGRITY` | `MEP-API-DATA-INTEGRITY` | 409 | Dữ liệu vi phạm ràng buộc |
| `IDEMPOTENCY_IN_PROGRESS` | `MEP-API-IDEMPOTENCY-IN-PROGRESS` | 409 | Yêu cầu trùng đang được xử lý |
| `PAYLOAD_TOO_LARGE` | `MEP-API-PAYLOAD-TOO-LARGE` | 413 | Nội dung gửi lên quá lớn |
| `UNSUPPORTED_MEDIA_TYPE` | `MEP-API-UNSUPPORTED-MEDIA-TYPE` | 415 | Kiểu nội dung không được hỗ trợ |
| `IDEMPOTENCY_KEY_REUSED` | `MEP-API-IDEMPOTENCY-KEY-REUSED` | 422 | Khóa chống gửi trùng đã dùng cho yêu cầu khác |
| `PRECONDITION_REQUIRED` | `MEP-API-PRECONDITION-REQUIRED` | 428 | Thiếu phiên bản dữ liệu (If-Match) |
| `INTERNAL` | `MEP-API-INTERNAL` | 500 | Lỗi hệ thống |
| `BUSY` | `MEP-API-BUSY` | 503 | Hệ thống đang bận, vui lòng thử lại |

`REQUEST_REJECTED` là mã dự phòng cho lỗi 4xx chưa có mã riêng, ví dụ `ResponseStatusException(418)`. Khi dùng mã này, `status` của thân lỗi là status thật; 400 chỉ là giá trị danh nghĩa.

- [ ] **Step 1: Viết test hỏng.** Tạo `CommonErrorCodeTest` với ba test:
  - `codesMatchTheConventionAndAreUnique`: mọi `code()` khớp regex ở Global Constraints và không trùng nhau.
  - `titlesAreVietnameseAndStatusesAreHttpErrors`: `title()` không rỗng, `httpStatus()` trong khoảng 400–599.
  - `everyCodeIsListedInTheCatalog`: đọc `docs/api/ma-loi.md` (tìm bằng cách đi ngược từ `user.dir` tới thư mục chứa `docs/api`), khẳng định chứa từng `code()`. Đây là chốt chặn lệch giữa enum và tài liệu.
  
  Tạo `BusinessExceptionTest` với test `keepsCodeDetailAndAnImmutableCopyOfViolations`: sửa list gốc sau khi tạo ngoại lệ thì `violations()` không đổi; `getMessage()` bắt đầu bằng mã.
- [ ] **Step 2:** Chạy `./mvnw -B -pl mep-core -am test -Dtest='CommonErrorCodeTest,BusinessExceptionTest' -Dsurefire.failIfNoSpecifiedTests=false`. Kỳ vọng: FAIL (biên dịch).
- [ ] **Step 3: Cài kiểu ở `vn.mep.platform.kernel`** theo khối Interfaces. Javadoc tiếng Việt giải thích:
  - mã ổn định để giao diện rẽ nhánh;
  - `detail` là câu hiển thị được cho người dùng.
- [ ] **Step 4: Viết `docs/api/ma-loi.md`.**
  - Bảng: mã, HTTP, tiêu đề, khi nào dùng, giao diện nên làm gì (409 CONFLICT → hộp thoại "dữ liệu đã bị người khác sửa", tải lại; 401 → đăng nhập lại; 503 → thử lại sau).
  - Dạng thân lỗi (các member ở Global Constraints).
  - Quy tắc đặt mã cho module (`MEP-<SCHEMA>-…`, thêm dòng vào đây cùng lúc với enum của module).
- [ ] **Step 5: Viết ADR 0014** theo `docs/adr/0000-template.md`, trạng thái "Đã chấp nhận", ngày 2026-11-23.
  - Bối cảnh: JS mất chính xác khi số lớn hơn 2^53 hoặc là số thập phân; bấm đúp và gửi lại; hai người cùng sửa; giao diện cần rẽ nhánh theo mã lỗi.
  - Quyết định: toàn bộ Global Constraints từ mục "Mã lỗi" tới "springdoc".
  - Cơ chế `Idempotency-Key`: transaction bao request + advisory lock. Hệ quả: service trong `POST` muốn trả `version` mới (ETag) phải `saveAndFlush` trước khi dựng phản hồi; lỗi lúc commit (khóa lạc quan, ràng buộc) vẫn ra `ProblemDetail` đúng mã.
  - Không đặt phiên bản trong URL; dự phòng versioning theo header của Spring Framework 7.
  - Bốn mục "Lệch spec có chủ ý" ở đầu plan.
  - Xem lại khi bật tracing (M6: nguồn `traceId` chuyển sang tracer) và khi có tích hợp đầu tiên (client dịch vụ và khóa).
  
  Thêm dòng vào bảng ADR của `docs/README.md`.
- [ ] **Step 6:** Chạy lại lệnh ở Step 2. Kỳ vọng: PASS. Sau đó chạy `./mvnw -B -pl mep-core -am test -Dtest='ArchitectureRulesTest,ModularityTests' -Dsurefire.failIfNoSpecifiedTests=false`. Kỳ vọng: PASS.
- [ ] **Step 7:** Commit `feat(m4): mã lỗi MEP-API-* và BusinessException dùng chung, ADR 0014 quy ước REST`.

### Task 2: Quy ước JSON (Jackson 3)

**Files:**
- Create: `mep-core/src/main/java/vn/mep/platform/internal/web/package-info.java`, `JacksonConfiguration.java`
- Test: `mep-core/src/test/java/vn/mep/platform/internal/web/JacksonConventionsTest.java`

**Interfaces:**
- Produces: bean `JsonMapperBuilderCustomizer` (Boot 4: `org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer`). Customizer này đặt toàn bộ quy ước bằng code, không bằng `spring.jackson.*` trong yml, để test bằng `ApplicationContextRunner` kiểm đúng cấu hình thật. Spring MVC dùng chung `JsonMapper` này.

- [ ] **Step 1: Viết test hỏng.** `JacksonConventionsTest` dùng `ApplicationContextRunner` với `AutoConfigurations.of(JacksonAutoConfiguration.class)` cộng `JacksonConfiguration`, lấy bean `JsonMapper`. Dùng record test nhỏ khai báo trong lớp test. Các test:
  - `bigDecimalIsWrittenAsPlainString`:
    - `new BigDecimal("1E+3")` → `"amount":"1000"`;
    - `new BigDecimal("12345678901234567890.1234")` → chuỗi y nguyên;
    - `new BigDecimal("0.10")` → `"0.10"` (giữ scale).
  - `bigDecimalIsReadExactlyFromStringOrNumber`:
    - `{"amount":"0.1"}` và `{"amount":0.1}` đều `isEqualByComparingTo("0.1")`;
    - `{"amount":9007199254740993}` → `9007199254740993`.
  - `floatsInUntypedPayloadBecomeBigDecimal`: `readValue("{\"x\":1.1}", Map.class).get("x")` là `BigDecimal`.
  - `unknownPropertyIsRejected`: field lạ ném `UnrecognizedPropertyException` (`tools.jackson.databind.exc`).
  - `instantsAndDatesAreIso8601`: `Instant.parse("2026-11-23T03:04:05Z")` → `"2026-11-23T03:04:05Z"`, `LocalDate.of(2026, 11, 23)` → `"2026-11-23"`, đọc ngược lại đúng giá trị.
  - `integersStayJsonNumbers`: field `long count = 5` → `"count":5`.
- [ ] **Step 2:** Chạy `./mvnw -B -pl mep-core -am test -Dtest=JacksonConventionsTest -Dsurefire.failIfNoSpecifiedTests=false`. Kỳ vọng: FAIL.
- [ ] **Step 3: Cài `JacksonConfiguration`** (`@Configuration(proxyBeanMethods = false)`). Customizer làm bốn việc:
  - bật `DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES` và `DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS`;
  - đặt config override cho `BigDecimal.class` thành `JsonFormat.Value.forShape(JsonFormat.Shape.STRING)`;
  - bật `StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN`;
  - tắt ghi ngày dạng timestamp (Jackson 3 có `DateTimeFeature`; kiểm tên thật bằng `javap` trên jar `tools.jackson.core:jackson-databind` trong `~/.m2`).
  
  Comment nêu lý do (ADR 0014; JS mất chính xác). Javadoc ghi: đọc `BigDecimal` từ số JSON vẫn chính xác vì Jackson đọc từ văn bản của token.
- [ ] **Step 4:** Chạy lại lệnh ở Step 2. Kỳ vọng: PASS.
- [ ] **Step 5:** Commit `feat(m4): JSON giữ chính xác BigDecimal dạng chuỗi, từ chối field lạ, ngày ISO-8601`.

### Task 3: Lỗi thành `ProblemDetail` và `traceId`

**Files:**
- Modify: `mep-core/pom.xml`: thêm `spring-boot-starter-validation`; comment ghi rằng phiên bản do Boot quản lý.
- Create (`vn.mep.platform.internal.web`): `TraceIds.java`, `TraceIdFilter.java`, `WebConfiguration.java`, `ApiProblems.java`, `ApiExceptionHandler.java`, `ApiErrorController.java`
- Create: `mep-core/src/main/resources/ValidationMessages.properties`
- Create (test `vn.mep.testsupport.web`): `package-info.java`, `ApiRequests.java`, `ErrorProbeController.java`
- Modify: `mep-core/src/test/java/vn/mep/platform/AuthorizationGateIT.java`
- Test: `mep-core/src/test/java/vn/mep/platform/internal/web/TraceIdFilterTest.java`, `ApiProblemsTest.java`; `mep-core/src/test/java/vn/mep/platform/ApiErrorHandlingIT.java`

**Interfaces:**
- Consumes: `ErrorCode`, `CommonErrorCode`, `BusinessException`, `FieldViolation` (Task 1); `JsonMapper` (Task 2).
- Produces:
  - `public final class TraceIds`, gồm:
    - các hằng `MDC_KEY = "traceId"`, `REQUEST_ATTRIBUTE = "vn.mep.traceId"`;
    - `static String newTraceId()` (32 hex thường);
    - `static String current(HttpServletRequest request)`: lấy request attribute, không có thì lấy MDC, không có nữa thì sinh mới và gắn vào request.
  - `TraceIdFilter extends OncePerRequestFilter`: chạy cả lần chuyển ERROR (`shouldNotFilterErrorDispatch()` trả `false`). Dùng lại attribute đã có, đặt MDC, gỡ MDC trong `finally`. Đăng ký ở `WebConfiguration` bằng `FilterRegistrationBean`, order `Ordered.HIGHEST_PRECEDENCE`, dispatcher types `REQUEST`, `ERROR`. Không profile: dùng cho cả api lẫn worker.
  - `public class ApiProblems` (bean `@Component`, nhận `JsonMapper`), gồm:
    - `ProblemDetail of(ErrorCode code, String detail, List<FieldViolation> violations, HttpServletRequest request)`;
    - `ProblemDetail of(ErrorCode code, int status, String detail, List<FieldViolation> violations, HttpServletRequest request)`, cho mã dự phòng;
    - `ProblemDetail fromException(Throwable ex, HttpServletRequest request)`: đây là **bảng ánh xạ duy nhất** cho lỗi không thuộc MVC; ngoại lệ bị bọc trong `ServletException` thì đi theo chuỗi `getCause()`;
    - `static ErrorCode codeForStatus(int status)`;
    - `void write(HttpServletResponse response, ProblemDetail problem)`: đặt status và `application/problem+json`, ghi bằng `JsonMapper`. Filter và entry point dùng hàm này.
  - `ApiExceptionHandler extends ResponseEntityExceptionHandler` (`@RestControllerAdvice`).
  - `ApiErrorController implements ErrorController` (`@RestController @Profile("api")`, ánh xạ `${server.error.path:${error.path:/error}}`, mọi phương thức).
  - Test helper `ApiRequests`: `static MockHttpServletRequestBuilder postJson(String uri, String json)` (kèm `Idempotency-Key` ngẫu nhiên) và `static String newIdempotencyKey()`. Test về sau gửi `POST` qua helper này.

Ánh xạ của `fromException`. Ngoài các dòng dưới đây, ngoại lệ nào cũng ra `INTERNAL` 500; với 500, ghi log `ERROR` kèm `traceId` và stack.

| Ngoại lệ | Mã | `detail` |
|---|---|---|
| `BusinessException` | mã của nó | `detail()` + `violations()` |
| `OptimisticLockingFailureException` | `CONFLICT` | "Dữ liệu đã bị người khác sửa. Hãy tải lại rồi thử lại." |
| `PessimisticLockingFailureException`, `QueryTimeoutException` | `BUSY` | không lộ SQL |
| `DataIntegrityViolationException` | `DATA_INTEGRITY` | câu chung, không tên ràng buộc |
| `AccessDeniedException` | `FORBIDDEN` | |
| `AuthenticationException` | `UNAUTHENTICATED` | |
| `jakarta.validation.ConstraintViolationException` | `VALIDATION` | `errors[]` từ property path |

Ánh xạ của advice cho các ngoại lệ chuẩn của MVC: override `handleExceptionInternal` và các hook tương ứng; với ngoại lệ không thuộc MVC, `@ExceptionHandler` gọi `ApiProblems.fromException`.

| Ngoại lệ MVC | Mã | Ghi chú |
|---|---|---|
| `MethodArgumentNotValidException`, `HandlerMethodValidationException` | `VALIDATION` | `errors[]`, field theo đường dẫn JSON như `lines[0].quantity` |
| `HttpMessageNotReadableException` | `MALFORMED_BODY` | Có `errors[]` khi biết field: field lạ → message "Trường không được hỗ trợ"; sai kiểu → "Sai kiểu dữ liệu". Field lấy từ `JacksonException.getPath()`. JSON sai cú pháp → detail chung, không chép thông điệp của parser |
| Thiếu tham số, sai kiểu tham số (`MissingServletRequestParameterException`, `ServletRequestBindingException`, `TypeMismatchException`) | `INVALID_PARAMETER` | `errors[]` theo tên tham số |
| `NoResourceFoundException` | `NOT_FOUND` | |
| `HttpRequestMethodNotSupportedException` | `METHOD_NOT_ALLOWED` | |
| `HttpMediaTypeNotAcceptableException` | `NOT_ACCEPTABLE` | |
| `HttpMediaTypeNotSupportedException` | `UNSUPPORTED_MEDIA_TYPE` | |
| `MaxUploadSizeExceededException` | `PAYLOAD_TOO_LARGE` | |
| `ErrorResponseException` khác | `codeForStatus(status)` | |

`codeForStatus` trả:
- 401 → `UNAUTHENTICATED`, 403 → `FORBIDDEN`, 404 → `NOT_FOUND`, 405 → `METHOD_NOT_ALLOWED`, 406 → `NOT_ACCEPTABLE`, 409 → `CONFLICT`, 413 → `PAYLOAD_TOO_LARGE`, 415 → `UNSUPPORTED_MEDIA_TYPE`, 428 → `PRECONDITION_REQUIRED`, 503 → `BUSY`;
- 4xx khác → `REQUEST_REJECTED`;
- 5xx khác → `INTERNAL`.

`ApiErrorController` đọc `jakarta.servlet.error.status_code` (mặc định 500) và `jakarta.servlet.error.exception`. Có ngoại lệ thì dùng `fromException`; không có thì dùng `codeForStatus` kèm câu chung.

`ValidationMessages.properties` (UTF-8, tiếng Việt) phủ các khóa `jakarta.validation.constraints.*.message` sau:
- `NotNull` và `NotBlank` → "không được để trống";
- `NotEmpty`, `Size`, `Min`, `Max`, `DecimalMin`, `DecimalMax`, `Digits`, `Positive`, `PositiveOrZero`, `Negative`, `NegativeOrZero`, `Pattern`, `Email`, `Past`, `PastOrPresent`, `Future`, `FutureOrPresent`.

Placeholder `{min}`, `{max}`, `{integer}`, `{fraction}`, `{value}` dùng như bản gốc của Hibernate Validator.

- [ ] **Step 1: Viết test hỏng.**
  - **`TraceIdFilterTest`** (unit, `MockHttpServletRequest`, chain giả ghi lại MDC lúc chạy):
    - `setsTraceIdForTheRequestAndClearsMdcAfterwards`: trong chain, MDC có 32 hex; sau filter, MDC rỗng kể cả khi chain ném lỗi;
    - `eachRequestGetsItsOwnTraceId`;
    - `errorDispatchReusesTheOriginalTraceId`: request có sẵn attribute, dispatcher `ERROR` → MDC bằng đúng giá trị đó.
  - **`ApiProblemsTest`** (unit, `JsonMapper` thật), gồm `mapsExceptionsToCodes` dạng `@ParameterizedTest` cho bảng `fromException` cộng `ServletException` bọc `OptimisticLockingFailureException` → `CONFLICT`, và các test:
    - `problemCarriesTypeCodeTraceIdInstanceAndErrors`: `type` = `urn:mep:problem:MEP-API-NOT-FOUND`, `instance` không chứa query, `errors` là mảng rỗng;
    - `writeSetsProblemJsonContentType`;
    - `codeForStatusFallsBack`: 418 → `REQUEST_REJECTED` với status 418; 502 → `INTERNAL`.
  - **`ErrorProbeController`** (`@TestComponent @RestController @Profile("api")`, `/api/test/errors`) có các endpoint:
    - `POST /validated` nhận `@Valid ProbeRequest(@NotBlank String name, @NotNull @Digits(integer = 19, fraction = 0) BigDecimal amount)`;
    - `GET /business` ném `BusinessException(NOT_FOUND, "Không tìm thấy chứng từ mẫu SD-404")`;
    - `GET /optimistic`, `/lock-timeout`, `/integrity`, `/denied`, `/unexpected`: lần lượt ném `ObjectOptimisticLockingFailureException`, `CannotAcquireLockException`, `DataIntegrityViolationException("duplicate key value violates unique constraint \"sample_document_code_uq\"")`, `AccessDeniedException`, `IllegalStateException("bí mật nội bộ password=xyz")`;
    - `GET /typed?count=` với `int count`;
    - `GET /required` với `@RequestParam String q`.
  - **`ApiErrorHandlingIT`** (`@MepIntegrationTest @AutoConfigureMockMvc @Import(ErrorProbeController.class) @WithMepUser`, dùng `@ExtendWith(OutputCaptureExtension.class)` khi cần log). Mỗi test khẳng định `status`, `Content-Type` `application/problem+json`, `$.code`, `$.type`, `$.title`, `$.status`, `$.instance`, và `$.traceId` khớp `^[0-9a-f]{32}$`. Danh sách test:
    - `validationErrorListsFieldsInVietnamese`: body `{"name":" ","amount":"1"}` → 400 `MEP-API-VALIDATION`, phần tử `errors` có field `name` với message "không được để trống";
    - `validationMessagesStayVietnameseWhateverAcceptLanguage`: như trên, kèm header `Accept-Language: en-US`;
    - `unknownFieldIsRejected`: thêm `"tenantId":"…"` → 400 `MEP-API-MALFORMED-BODY`, có lỗi field `tenantId`;
    - `wrongTypeNamesTheField`: `"amount":"abc"` → 400 `MEP-API-MALFORMED-BODY`, có lỗi field `amount`;
    - `malformedJsonIsRejectedWithoutParserDetails`: body `{"name":` → 400; body không chứa `tools.jackson` hay `Exception`;
    - `businessExceptionKeepsItsCodeAndDetail`: 404, detail đúng câu đã ném;
    - `optimisticLockIsConflict`: 409 `MEP-API-CONFLICT`;
    - `lockTimeoutIsBusy`: 503 `MEP-API-BUSY`;
    - `integrityViolationHidesConstraintName`: 409 `MEP-API-DATA-INTEGRITY`, body không chứa `sample_document_code_uq`;
    - `accessDeniedIsForbidden`: 403 `MEP-API-FORBIDDEN`;
    - `unexpectedErrorHidesDetailsButCarriesTraceId`: 500 `MEP-API-INTERNAL`; body không chứa `bí mật`, `password`, `IllegalStateException`; log đã bắt chứa đúng `traceId` của body;
    - `typeMismatchOnQueryParameterIsInvalidParameter`: `?count=abc` → 400, có lỗi field `count`;
    - `missingRequiredParameterIsInvalidParameter`: lỗi field `q`;
    - `unknownApiPathIsNotFound`: `GET /api/khong-ton-tai` → 404 `MEP-API-NOT-FOUND`;
    - `unsupportedMethodIsMethodNotAllowed`: `DELETE /api/me` → 405;
    - `errorDispatchRendersProblemDetail`: dựng lại lần chuyển ERROR như `SecurityWebIT.errorDispatchKeepsOriginalStatusButDirectAccessIsDenied`, với attribute status 500, exception `OptimisticLockingFailureException` và `vn.mep.traceId` = `"0123456789abcdef0123456789abcdef"` → 409 `MEP-API-CONFLICT`, `$.traceId` đúng giá trị đó.
  - **`AuthorizationGateIT`**: đổi mọi `POST` sang `ApiRequests.postJson`, rồi tách `clientSuppliedTenantIsIgnored` thành hai test:
    - `clientSuppliedTenantInQueryOrHeaderIsIgnored`: không có `tenantId` trong body; 201, chứng từ thuộc tenant A;
    - `clientSuppliedTenantInBodyIsRejected`: 400 `MEP-API-MALFORMED-BODY`; mã chứng từ không có ở tenant A lẫn tenant B.
    
    Javadoc dẫn ADR 0014 và lệch spec số 2.
- [ ] **Step 2:** Chạy `./mvnw -B -pl mep-core -am verify -Dtest='TraceIdFilterTest,ApiProblemsTest' -Dit.test='ApiErrorHandlingIT,AuthorizationGateIT' -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`. Kỳ vọng: FAIL.
- [ ] **Step 3: Cài các lớp theo khối Interfaces và các bảng ánh xạ.**
  - Advice override `handleExceptionInternal` để mọi ngoại lệ chuẩn đi qua `ApiProblems`, rồi trả `ResponseEntity<Object>` kèm header `Content-Type: application/problem+json`.
  - Kiểm bằng `$.code` rằng member mở rộng của `ProblemDetail` (`properties`) nằm ở cấp gốc của JSON với Jackson 3. Nếu không, đăng ký mixin `ProblemDetailJacksonMixin` của Spring vào customizer của Task 2.
  - Kiểm `ErrorMvcAutoConfiguration` lùi khi đã có bean `ErrorController`; worker vẫn dùng `BasicErrorController`, đó là điều cố ý.
- [ ] **Step 4:** Chạy lại lệnh ở Step 2. Kỳ vọng: PASS. Sau đó chạy `./mvnw -B -pl mep-core -am verify -DskipITs`. Kỳ vọng: PASS (gồm `ArchitectureRulesTest`).
- [ ] **Step 5:** Commit `feat(m4): lỗi API thành ProblemDetail có mã MEP-API-*, traceId và thông điệp tiếng Việt`.

### Task 4: Thân lỗi 401/403 của tầng bảo mật và chặn handler bất đồng bộ

**Files:**
- Create: `mep-core/src/main/java/vn/mep/platform/internal/security/ProblemAuthenticationEntryPoint.java`, `ProblemAccessDeniedHandler.java`
- Modify: `mep-core/src/main/java/vn/mep/platform/internal/security/SecurityConfiguration.java`
- Modify: `mep-core/src/test/java/vn/mep/MepArchitectureRules.java`, `mep-core/src/test/java/archfixtures/ArchFixtures.java`, `mep-core/src/test/java/vn/mep/ArchitectureRulesTest.java`
- Test: `mep-core/src/test/java/vn/mep/platform/SecurityWebIT.java` (thêm test)

**Interfaces:**
- Consumes: `ApiProblems.of(...)`, `ApiProblems.write(...)` (Task 3).
- Produces:
  - `ProblemAuthenticationEntryPoint(AuthenticationEntryPoint delegate, ApiProblems problems)`: gọi delegate `BearerTokenAuthenticationEntryPoint` trước (đặt 401 và `WWW-Authenticate`, không đổi), rồi ghi thân `UNAUTHENTICATED`.
  - `ProblemAccessDeniedHandler(AccessDeniedHandler delegate, ApiProblems problems)`: tương tự, với `BearerTokenAccessDeniedHandler` và thân `FORBIDDEN`.
  - Hai lớp được gắn ở cả `exceptionHandling(...)` lẫn `oauth2ResourceServer(...)`.
  - Rule mới `MepArchitectureRules.NO_ASYNC_REQUEST_HANDLING`, đưa vào `ALL` (12 rule).

`detail` của 401: "Thiếu token, token không hợp lệ hoặc đã hết hạn. Hãy đăng nhập lại." `detail` của 403: "Bạn không có quyền thực hiện thao tác này."

Rule `NO_ASYNC_REQUEST_HANDLING` báo lỗi khi phương thức của lớp meta-annotated `@Controller` trả về một trong các kiểu sau, hoặc trả `ResponseEntity<…>` có tham số kiểu là một trong số đó:
- `Callable`, `WebAsyncTask`, `DeferredResult`;
- `CompletionStage` và kiểu con;
- `StreamingResponseBody`, `ResponseBodyEmitter` và kiểu con (`SseEmitter`).

Thông điệp `because` nói: `TenantContextFilter` chỉ bọc lần dispatch đầu, nên phần chạy async không có tenant và thấy 0 dòng mà không báo lỗi (lệch spec số 4, ADR 0014); xuất file làm đồng bộ.

Fixture trong `ArchFixtures`:
- một controller vi phạm trả `Callable<String>`;
- một controller vi phạm trả `ResponseEntity<StreamingResponseBody>`;
- một controller hợp lệ trả `ResponseEntity<String>`.

Test theo đúng mẫu các rule đã có.

- [ ] **Step 1: Viết test hỏng.**
  - Trong `SecurityWebIT`:
    - `missingTokenGetsProblemBodyAndBearerChallenge`: `GET /api/me` không token → 401, `WWW-Authenticate` bắt đầu bằng `Bearer`, `Content-Type` `application/problem+json`, `$.code` = `MEP-API-UNAUTHENTICATED`, có `$.traceId`;
    - `invalidTokenKeepsAsciiChallengeAndGetsVietnameseBody`: token sai dạng → header vẫn qua `Rfc6750Syntax.HEADER_VALUE`, `$.detail` là câu tiếng Việt ở trên;
    - `forbiddenActuatorGetsProblemBody`: người dùng thiếu `platform.actuator:read` gọi `/actuator/prometheus` → 403, `$.code` = `MEP-API-FORBIDDEN`.
  - Trong `ArchitectureRulesTest`: các test của rule mới.
- [ ] **Step 2:** Chạy `./mvnw -B -pl mep-core -am verify -Dtest=ArchitectureRulesTest -Dit.test=SecurityWebIT -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`. Kỳ vọng: FAIL.
- [ ] **Step 3:** Cài hai lớp, gắn vào `SecurityConfiguration`, thêm rule cùng fixture. Cập nhật Javadoc của `SecurityConfiguration`: từ chối có thân `ProblemDetail`.
- [ ] **Step 4:** Chạy lại lệnh ở Step 2. Kỳ vọng: PASS. Mọi test cũ của `SecurityWebIT` (header RFC 6750, CORS, metadata) vẫn xanh.
- [ ] **Step 5:** Commit `feat(m4): 401/403 có thân ProblemDetail tiếng Việt, giữ WWW-Authenticate; cấm handler bất đồng bộ`.

### Task 5: Phân trang offset có sort theo danh sách cho phép, và keyset

**Files:**
- Create (`vn.mep.platform.kernel`): `PageQuery.java`, `SortableBy.java`, `PageResult.java`, `CursorQuery.java`, `CursorPage.java`
- Create (`vn.mep.platform.internal.web`): `PageQueryArgumentResolver.java`, `CursorQueryArgumentResolver.java`
- Modify: `WebConfiguration.java` (implements `WebMvcConfigurer`, thêm hai resolver)
- Modify (test): `SampleDocumentRepository.java`, `SampleDocumentService.java`, `SampleDocumentController.java`
- Test: `mep-core/src/test/java/vn/mep/platform/kernel/PageQueryTest.java`, `CursorQueryTest.java`, `mep-core/src/test/java/vn/mep/platform/PaginationIT.java`

**Interfaces:**
- Consumes: `BusinessException`, `CommonErrorCode.INVALID_PARAMETER`, `FieldViolation` (Task 1).
- Produces:
  - `public record PageQuery(int page, int size, Sort sort)`, gồm:
    - các hằng `DEFAULT_SIZE = 20`, `MAX_SIZE = 200`;
    - `static PageQuery parse(@Nullable String page, @Nullable String size, List<String> sort, Set<String> allowedSort, @Nullable String defaultSort)`: sai thì ném `BusinessException(INVALID_PARAMETER, …)`, `errors[]` có field `page`, `size` hoặc `sort`, và message `sort` liệt kê các thuộc tính cho phép;
    - `Pageable toPageable()`: luôn nối `Sort.Order.asc("id")` cuối nếu `sort` chưa có `id`.
  - `@Target(PARAMETER) @Retention(RUNTIME) public @interface SortableBy { String[] value(); String defaultSort() default ""; }`. Tên thuộc tính trong API chính là tên thuộc tính của thực thể. Tham số `PageQuery` không gắn `@SortableBy` thì mọi `sort` đều 400, thứ tự chỉ theo `id`.
  - `public record PageResult<T>(List<T> items, int page, int size, long totalItems, int totalPages)` với `static <T> PageResult<T> of(Page<T> page)` và `<R> PageResult<R> map(Function<? super T, ? extends R> mapper)`.
  - `public record CursorQuery(@Nullable UUID after, int size)`, gồm:
    - `static CursorQuery parse(@Nullable String cursor, @Nullable String size)`: cursor sai thì 400 với field `cursor`;
    - `Limit limitPlusOne()` (`Limit.of(size + 1)`).
  - `public record CursorPage<T>(List<T> items, @Nullable String nextCursor)` với `static <T> CursorPage<T> of(List<T> rows, int size, Function<? super T, UUID> idOf)`: nếu `rows` dài hơn `size` thì cắt còn `size` và mã hóa id của phần tử cuối thành `nextCursor`.
  - Mã hóa và giải mã cursor là helper `private` dùng chung trong kernel (base64url không padding của 16 byte), không mở ra API.
  - Resolver nhận tham số kiểu `PageQuery` (đọc `page`, `size`, `sort[]` và `@SortableBy` trên tham số) và `CursorQuery` (đọc `cursor`, `size`).

Endpoint mẫu (test), quyền `tst.sample:read`, service `@Transactional(readOnly = true)`:
- `GET /api/test/sample-documents/page?codePrefix=` với `@SortableBy(value = {"code", "amount", "createdAt"}, defaultSort = "code,asc") PageQuery` → `PageResult<SampleDocumentView>`, dùng repository `Page<SampleDocument> findByCodeStartingWith(String prefix, Pageable pageable)`;
- `GET /api/test/sample-documents/feed?codePrefix=` với `CursorQuery` → `CursorPage<SampleDocumentView>`, dùng `findByCodeStartingWithOrderByIdAsc(String prefix, Limit limit)` và `findByCodeStartingWithAndIdGreaterThanOrderByIdAsc(String prefix, UUID after, Limit limit)`.

`SampleDocumentView` thêm `amount` (`BigDecimal`) và `version` (`long`).

- [ ] **Step 1: Viết test hỏng.**
  - **`PageQueryTest`:**
    - `defaultsArePageZeroSizeTwentyAndDefaultSort`;
    - `rejectsSizeOutsideOneToTwoHundred` (0, 201, `"abc"`);
    - `rejectsNegativeOrNonNumericPage`;
    - `rejectsSortOnPropertyNotAllowed` (message liệt kê `amount, code, createdAt`);
    - `rejectsUnknownDirection` (`code,up`);
    - `appendsIdAscAsTieBreaker`;
    - `withoutAllowedSortAnySortIsRejected`.
  - **`CursorQueryTest`:**
    - `roundTripsAnIdThroughTheCursor` (qua `CursorPage.of` rồi `CursorQuery.parse`);
    - `rejectsGarbageCursor` (`"!!"`, chuỗi base64 không đủ 16 byte);
    - `nextCursorIsNullOnLastPage`.
  - **`PaginationIT`:** tạo 5 chứng từ tenant A với tiền tố mã riêng, 3 chứng từ cùng `amount`; tạo thêm 1 chứng từ cùng tiền tố ở tenant B.
    - `pagesAreStableWhenSortValuesTie`: `sort=amount&size=2` qua 3 trang ra đủ 5 mã, không trùng, không sót;
    - `pageResultReportsTotals`: `totalItems` 5, `totalPages` 3;
    - `sizeAboveMaximumIsRejected`: `size=201` → 400 `MEP-API-INVALID-PARAMETER`, có lỗi field `size`;
    - `sortOnUnlistedPropertyIsRejected`: `sort=tenantId` → 400;
    - `feedWalksAllRowsWithCursorAndStops`: `size=2`, theo `nextCursor` tới khi `null`, ra đủ 5 mã theo thứ tự `id` tăng;
    - `otherTenantRowsNeverAppear`: mã của tenant B không xuất hiện trong trang lẫn feed.
- [ ] **Step 2:** Chạy `./mvnw -B -pl mep-core -am verify -Dtest='PageQueryTest,CursorQueryTest' -Dit.test=PaginationIT -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`. Kỳ vọng: FAIL.
- [ ] **Step 3:** Cài theo khối Interfaces. Javadoc của `CursorQuery` ghi:
  - thứ tự theo UUID v7 chỉ đúng khi so sánh trong PostgreSQL (so byte không dấu); không sắp xếp UUID bằng `UUID.compareTo` của Java;
  - keyset hiện chỉ theo `id`; thứ tự khác thì dùng phân trang offset.
- [ ] **Step 4:** Chạy lại lệnh ở Step 2. Kỳ vọng: PASS.
- [ ] **Step 5:** Commit `feat(m4): phân trang offset có sort theo danh sách cho phép và keyset theo id`.

### Task 6: `ETag`/`If-Match` theo `version`

**Files:**
- Create: `mep-core/src/main/java/vn/mep/platform/kernel/ETags.java`
- Modify (test): `SampleDocumentService.java`, `SampleDocumentController.java`
- Test: `mep-core/src/test/java/vn/mep/platform/kernel/ETagsTest.java`, `mep-core/src/test/java/vn/mep/platform/ConditionalUpdateIT.java`

**Interfaces:**
- Consumes: `BaseEntity.getVersion()`, `BusinessException`, `CommonErrorCode` (Task 1).
- Produces:
  - `public final class ETags`, gồm:
    - `static String of(long version)` → `"\"" + version + "\""`;
    - `static String of(BaseEntity entity)`: ném `IllegalStateException` khi chưa lưu;
    - `static long parseIfMatch(@Nullable String ifMatch)`: null hoặc rỗng → `PRECONDITION_REQUIRED`; sai dạng → `INVALID_PARAMETER` với field `If-Match`;
    - `static void requireVersion(BaseEntity entity, long expectedVersion)`: lệch thì ném `CONFLICT`.
  - Controller nhận `@RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch` và tự gọi `parseIfMatch` (để thiếu header ra 428, không ra 400 của MVC). Service gọi `requireVersion`.

Endpoint mẫu (test):
- `GET /api/test/sample-documents/{id}` (`tst.sample:read`) → 200, header `ETag`; không thấy thì `BusinessException(NOT_FOUND, "Không tìm thấy chứng từ mẫu <id>")`.
- `PUT /api/test/sample-documents/{id}` (`tst.sample:update`), body `{"code":…}`. Service `rename(UUID id, long expectedVersion, String code)`: `requireVersion`, `rename`, `saveAndFlush`. Trả 200, body có `version` mới và header `ETag` mới.

- [ ] **Step 1: Viết test hỏng.**
  - **`ETagsTest`:**
    - `formatsStrongETag` (`3` → `"\"3\""`);
    - `parsesQuotedNumber`;
    - `missingIfMatchIsPreconditionRequired` (null, `""`);
    - `malformedIfMatchIsInvalidParameter` (`*`, `W/"3"`, `"3", "4"`, `3` không nháy, `"abc"`, `"-1"`);
    - `versionMismatchIsConflict`.
  - **`ConditionalUpdateIT`** (`@WithMepUser(permissions = {"tst.sample:read","tst.sample:update"})`, tạo chứng từ bằng `asTenant`):
    - `getReturnsETagOfCurrentVersion`;
    - `updateWithCurrentETagSucceedsAndReturnsNextETag`: ETag mới bằng `version` đọc lại từ DB;
    - `updateWithStaleETagIsConflict`: 409 `MEP-API-CONFLICT`, dữ liệu không đổi;
    - `updateWithoutIfMatchIsPreconditionRequired`: 428 `MEP-API-PRECONDITION-REQUIRED`;
    - `updateWithMalformedIfMatchIsInvalidParameter`: 400;
    - `concurrentUpdatesWithSameETagLetOnlyOneWin`: `Concurrency.runTogether(2, …)`, mỗi luồng tự gắn `authentication(...)` vào request vì `SecurityContext` không truyền sang luồng; kết quả một 200 và một 409;
    - `unknownIdIsNotFound`: 404 `MEP-API-NOT-FOUND`.
- [ ] **Step 2:** Chạy `./mvnw -B -pl mep-core -am verify -Dtest=ETagsTest -Dit.test=ConditionalUpdateIT -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`. Kỳ vọng: FAIL.
- [ ] **Step 3:** Cài `ETags` và các endpoint mẫu.
- [ ] **Step 4:** Chạy lại lệnh ở Step 2. Kỳ vọng: PASS.
- [ ] **Step 5:** Commit `feat(m4): ETag/If-Match theo version, lệch phiên bản trả 409`.

### Task 7: Bảng và kho lưu `Idempotency-Key`

**Files:**
- Create: `mep-core/src/main/resources/db/migration/plt/V202611231000__plt_idempotency_record.sql`
- Create (`vn.mep.platform.internal.web.idempotency`): `package-info.java`, `IdempotencyRecord.java`, `IdempotencyRecordRepository.java`, `IdempotencyStore.java`
- Modify: `docs/thuat-ngu.md` (thêm "khóa chống gửi trùng" ↔ `idempotency_key`/`IdempotencyRecord`)
- Test: `mep-core/src/test/java/vn/mep/platform/internal/web/idempotency/IdempotencyStoreIT.java`

**Interfaces:**
- Produces:
  - Thực thể `IdempotencyRecord extends TenantEntity`, ánh xạ `plt.idempotency_record`:
    - field `userId`, `idempotencyKey`, `requestHash`, `requestMethod`, `requestPath`, `responseStatus` (`int`);
    - `@Nullable` cho `responseContentType`, `responseLocation`, `responseEtag`;
    - `byte[] responseBody` (không `@Lob`), `Instant expiresAt`;
    - constructor đủ field; getter (trả bản sao của `responseBody`).
  - `IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, UUID>` với `Optional<IdempotencyRecord> findByUserIdAndIdempotencyKey(UUID userId, String idempotencyKey)` (tenant do RLS lọc).
  - `IdempotencyStore` (`@Component`, nhận repository và `JdbcClient`), mọi phương thức bắt buộc đang trong transaction:
    - `void lock(UUID tenantId, UUID userId, String key)`: chạy `select pg_advisory_xact_lock(hashtextextended(:k, 0))` với `k = tenantId + ":" + userId + ":" + key`. Khóa giữ tới hết transaction. Chờ quá `lock_timeout` thì `CannotAcquireLockException`. Trùng giá trị băm chỉ làm hai khóa khác nhau chờ nhau, không sai kết quả.
    - `Optional<IdempotencyRecord> find(UUID userId, String key)`.
    - `void delete(IdempotencyRecord record)`: xóa rồi `flush`, để `save` một bản ghi mới cùng khóa trong cùng transaction không vấp index duy nhất.
    - `IdempotencyRecord save(IdempotencyRecord record)`.

Migration:
- Bảng `plt.idempotency_record` gồm:
  - `id uuid primary key`, `tenant_id uuid not null`;
  - `user_id uuid not null`;
  - `idempotency_key varchar(128) not null`;
  - `request_hash varchar(64) not null`, `request_method varchar(10) not null`, `request_path text not null`;
  - `response_status integer not null`;
  - `response_content_type text`, `response_location text`, `response_etag text`;
  - `response_body bytea not null`;
  - `expires_at timestamptz not null`;
  - `version bigint not null`, `created_at timestamptz not null`, `created_by uuid not null`, `updated_at timestamptz not null`, `updated_by uuid not null`.
- `create unique index idempotency_record_key_uq on plt.idempotency_record (tenant_id, user_id, idempotency_key)`. Index này bắt đầu bằng `tenant_id` nên không cần `…_tenant_idx`.
- RLS đủ bộ chuẩn: `enable`, `force`, policy `idempotency_record_tenant_isolation` đúng biểu thức chuẩn.
- Comment tiếng Việt cho bảng và các cột chính. Comment bảng ghi rằng job dọn bản ghi quá hạn làm ở M5 (ADR 0014).
- Không `default` cho `id`, `version`, `created_*`, `updated_*`. Không thêm policy hay quyền nào khác: quyền DML đến từ default privileges của `plt`.

- [ ] **Step 1: Viết test hỏng.** `IdempotencyStoreIT` (`@MepIntegrationTest`, `TransactionTemplate`, `TenantFixtures`):
  - `savedRecordIsFoundByUserAndKey`: đủ field, `responseBody` đúng từng byte;
  - `recordsAreIsolatedByTenant`: lưu dưới tenant A, tìm dưới tenant B → rỗng;
  - `recordsAreScopedPerUser`: tìm bằng người dùng khác cùng tenant → rỗng;
  - `sameTenantUserAndKeyCannotBeStoredTwice`: lưu lần hai trong transaction khác → `DataIntegrityViolationException`;
  - `deleteThenSaveSameKeyInOneTransactionWorks`;
  - `lockOnSameKeySerializesTransactions`: luồng 1 khóa K rồi giữ bằng latch; luồng 2 khóa K chỉ qua được sau khi luồng 1 commit (dùng mốc thời gian hoặc `CountDownLatch`); khóa K' của luồng 3 không phải chờ;
  - `lockWaitBeyondLockTimeoutFails`: luồng 2 chờ K quá `lock_timeout` 5s → `CannotAcquireLockException` (hoặc lớp cha `PessimisticLockingFailureException`). Test chậm khoảng 5 giây là chấp nhận được; ghi rõ trong Javadoc;
  - `lockOutsideTransactionIsRejected`: gọi `lock` ngoài transaction → `IllegalTransactionStateException`. Gắn `@Transactional(propagation = MANDATORY)` lên `IdempotencyStore`.
- [ ] **Step 2:** Chạy `./mvnw -B -pl mep-core -am verify -DskipUTs -Dit.test='IdempotencyStoreIT,SchemaLintIT,SchemaMigrationIT' -Dfailsafe.failIfNoSpecifiedTests=false -Dsurefire.failIfNoSpecifiedTests=false`. Kỳ vọng: FAIL (chưa có bảng hoặc lớp).
- [ ] **Step 3:** Viết migration, thực thể, repository, store. `ddl-auto: validate` phải qua: `byte[]` ↔ `bytea`.
- [ ] **Step 4:** Chạy lại lệnh ở Step 2. Kỳ vọng: PASS; `SchemaLintIT` không báo gì cho bảng mới.
- [ ] **Step 5:** Commit `feat(m4): bảng plt.idempotency_record và kho lưu có khóa advisory theo khóa chống gửi trùng`.

### Task 8: Filter `Idempotency-Key` (cổng M4)

**Files:**
- Create (`vn.mep.platform.internal.web.idempotency`): `IdempotencyProperties.java`, `IdempotencyFilter.java`, `CachedBodyRequest.java`, `IdempotencyConfiguration.java`
- Modify: `mep-core/src/main/java/vn/mep/platform/internal/security/SecurityConfiguration.java` (gắn filter; CORS: thêm `Idempotent-Replayed` vào exposed headers), `mep-core/src/main/resources/application.yml` (`mep.web.idempotency.ttl: 24h`, `max-request-size: 1MB`)
- Modify (test): `SampleDocumentService.java`, `SampleDocumentController.java` (thêm `submit`)
- Test: `mep-core/src/test/java/vn/mep/platform/internal/web/idempotency/IdempotencyFilterTest.java`, `mep-core/src/test/java/vn/mep/platform/IdempotencyIT.java`

**Interfaces:**
- Consumes: `IdempotencyStore`, `IdempotencyRecord` (Task 7); `ApiProblems` (Task 3); `ETags` (Task 6); `CurrentUser.current()`; bean `Clock`; `PlatformTransactionManager`.
- Produces:
  - `@ConfigurationProperties("mep.web.idempotency") record IdempotencyProperties(Duration ttl, DataSize maxRequestSize)`, kiểm cả hai lớn hơn 0.
  - `IdempotencyFilter extends OncePerRequestFilter`. Không khai báo thành bean kiểu `Filter` tự đăng ký. `IdempotencyConfiguration` khai bean `IdempotencyFilter` kèm `FilterRegistrationBean` có `setEnabled(false)` (lý do như Javadoc của `TenantContextFilter`). `SecurityConfiguration` nhận bean này và gọi `addFilterAfter(idempotencyFilter, TenantContextFilter.class)`.
  - Header phát lại: `Idempotent-Replayed: true`.

Luồng của filter, viết đúng thứ tự này:

1. Đi tiếp ngay, không làm gì, khi phương thức khác `POST`, hoặc đường dẫn (bỏ context path) không bắt đầu bằng `/api/`, hoặc `CurrentUser.current()` rỗng (client dịch vụ, lệch spec số 3).
2. Đọc `Idempotency-Key`, bỏ cặp nháy kép bao ngoài nếu có. Thiếu hoặc sai dạng → 400 `IDEMPOTENCY_KEY_INVALID`.
3. `Content-Length` lớn hơn giới hạn → 413 `PAYLOAD_TOO_LARGE`, không đọc body. Nếu không, đọc tối đa giới hạn + 1 byte; vượt thì cũng 413. Bọc request bằng `CachedBodyRequest` để phục vụ lại đúng các byte đó qua `getInputStream()`/`getReader()`.
4. Tính dấu vân tay theo Global Constraints.
5. Mở transaction (`TransactionTemplate` hoặc `PlatformTransactionManager`, propagation `REQUIRED`). Trong transaction:
   - a. `store.lock(...)`. Gặp `PessimisticLockingFailureException` → rollback, trả 409 `IDEMPOTENCY_IN_PROGRESS`.
   - b. `store.find(...)`:
     - có bản ghi với `expiresAt` ≤ `clock.instant()` → `store.delete`, đi tiếp như chưa có;
     - có bản ghi, dấu vân tay khác → rollback, 422 `IDEMPOTENCY_KEY_REUSED`;
     - có bản ghi, dấu vân tay trùng → rollback, phát lại status, `Content-Type`, `Location`, `ETag` và body đã lưu, kèm `Idempotent-Replayed: true`.
   - c. `chain.doFilter(cachedRequest, cachingResponse)`, với `cachingResponse` là `ContentCachingResponseWrapper`, để chưa có byte nào ra client trước khi commit.
   - d. Status 2xx và transaction không bị đánh dấu rollback-only → `store.save(new IdempotencyRecord(…, expiresAt = clock.instant() + ttl))` rồi commit.
   - e. Status không phải 2xx → rollback. Không lưu gì, nên client được thử lại cùng khóa.
   - f. Status 2xx nhưng transaction bị đánh dấu rollback-only → rollback, bỏ phản hồi đã đệm, trả 500 `INTERNAL`, ghi log `ERROR`.
6. Commit ném ngoại lệ (khóa lạc quan, ràng buộc lúc flush) → bỏ phản hồi đã đệm, trả `ApiProblems.fromException` (ví dụ 409 `CONFLICT`). Ngoại lệ bay ra từ `chain` → rollback rồi ném lại.
   - Cách bỏ phản hồi đã đệm, dùng cho cả bước 5f và bước 6: chụp lại mọi header đã có trên response **trước khi** gọi `chain` (CORS và các filter trước đã đặt). Khi phải bỏ, xóa body đã đệm, gọi `reset()` trên response gốc (response gốc chưa commit vì body còn nằm trong bộ đệm), rồi đặt lại các header đã chụp. Như vậy `Location`/`ETag` của lần ghi thất bại không lọt ra, còn header CORS vẫn còn để trình duyệt đọc được thân lỗi.
7. Commit xong mới `copyBodyToResponse()`.

Service mẫu (test) thêm `submit(UUID id, long expectedVersion)` với `@PreAuthorize("hasAuthority('tst.sample:update')")`: `requireVersion`, chuyển `DRAFT` sang `PENDING_APPROVAL`, rồi **`saveAndFlush`**. Endpoint `POST /api/test/sample-documents/{id}/submit` nhận `If-Match` và trả 200 kèm `ETag` mới. Lần gọi này chứng minh quy tắc flush của ADR 0014.

- [ ] **Step 1: Viết test hỏng.**
  - **`IdempotencyFilterTest`** (unit, Mockito cho store và `ApiProblems` thật). Transaction manager giả: một `AbstractPlatformTransactionManager` nhỏ ghi lại commit và rollback. Các test:
    - `getAndNonApiPostPassThrough`;
    - `serviceClientPostPassesThroughWithoutKey`;
    - `missingOrMalformedKeyIsBadRequest` (thiếu, rỗng, 129 ký tự, có khoảng trắng; `"abc-123"` có nháy kép thì hợp lệ);
    - `oversizedBodyIsPayloadTooLargeWithoutCallingChain` (theo `Content-Length` và theo số byte đọc được);
    - `lockTimeoutIsInProgressConflict`;
    - `successfulResponseIsStoredOnlyAfterChainAndCommitted`;
    - `errorResponseIsRolledBackAndNotStored`;
    - `rollbackOnlyWithSuccessStatusBecomesInternalError`;
    - `commitFailureWithOptimisticLockBecomesConflict`.
  - **`IdempotencyIT`** (`@MepIntegrationTest @AutoConfigureMockMvc @Import` lớp mẫu, `@WithMepUser(permissions = {"tst.sample:create","tst.sample:read","tst.sample:update"})`):
    - `sameKeyTwiceWritesOnceAndReplays`: **cổng M4**. Lần 1 ra 201 với body, `Location` nếu có, `ETag`. Lần 2 cùng khóa, cùng body ra 201, body giống từng byte, có `Idempotent-Replayed: true`. Tenant A có đúng 1 chứng từ mang mã đó.
    - `sameKeyDifferentBodyIsUnprocessable`: 422 `MEP-API-IDEMPOTENCY-KEY-REUSED`, vẫn 1 dòng.
    - `postWithoutKeyIsRejectedAndWritesNothing`: 400 `MEP-API-IDEMPOTENCY-KEY-INVALID`.
    - `concurrentDuplicatesWriteOnce`: `Concurrency.runTogether(2, …)`, mỗi luồng gắn `authentication(...)` của cùng người dùng. Hai phản hồi 201 cùng body, đúng một phản hồi có `Idempotent-Replayed`, có 1 dòng.
    - `failedRequestIsNotStoredSoRetryWithSameKeySucceeds`: lần 1 `USER_A` thiếu quyền `tst.sample:create` (gắn `authentication(...)` riêng cho request) → 403; lần 2 cùng `USER_A`, cùng khóa, cùng body, đủ quyền → 201, không có `Idempotent-Replayed`, đúng 1 dòng.
    - `commitFailureDiscardsBufferedHeaders`: dùng lại cơ chế của `transitionResponseCarriesTheCommittedVersion` để gây lỗi khóa lạc quan, hoặc khẳng định qua `IdempotencyFilterTest`. Phản hồi lỗi không mang `ETag`/`Location` của lần ghi thất bại; nếu request có `Origin` hợp lệ thì vẫn có `Access-Control-Allow-Origin`. Chọn mức unit khi khó gây lỗi commit thật bằng MockMvc; ghi lý do trong Javadoc.
    - `keysAreScopedPerUser`: người dùng khác cùng tenant A (`authentication(...)` với `userId` khác) dùng cùng khóa → ghi mới, không phát lại.
    - `keysAreScopedPerTenant`: người dùng tenant B dùng cùng khóa → ghi mới ở tenant B.
    - `expiredKeyIsTreatedAsNew`: `MutableClock.advance(24h + 1s)` → cùng khóa ghi thêm dòng mới.
    - `transitionResponseCarriesTheCommittedVersion`: `POST …/submit` với `If-Match` → `ETag` trong phản hồi bằng `version` đọc lại từ DB; dùng ETag đó cho `PUT` tiếp theo thì 200.
    - `replayDoesNotRunTheServiceAgain`: đếm bằng `SqlCounter`, hoặc khẳng định `updatedAt` và `version` của chứng từ không đổi sau lần phát lại `submit`.
- [ ] **Step 2:** Chạy `./mvnw -B -pl mep-core -am verify -Dtest=IdempotencyFilterTest -Dit.test=IdempotencyIT -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`. Kỳ vọng: FAIL.
- [ ] **Step 3:** Cài theo luồng trên.
  - Javadoc của `IdempotencyFilter` giải thích: transaction bao request nên ghi đúng một lần; advisory lock để bản trùng chờ rồi được phát lại; quy tắc `saveAndFlush`; vì sao bỏ qua client dịch vụ.
  - Comment trong `SecurityConfiguration` ghi thứ tự filter: Bearer → `TenantContextFilter` → `IdempotencyFilter`.
- [ ] **Step 4:** Chạy lại lệnh ở Step 2. Kỳ vọng: PASS. Sau đó chạy `./mvnw -B -pl mep-core -am verify`. Kỳ vọng: toàn bộ xanh; các test `POST` cũ đã đi qua `ApiRequests.postJson` từ Task 3.
- [ ] **Step 5:** Commit `feat(m4): Idempotency-Key cho POST — transaction bao request, phát lại phản hồi cũ, 422 khi khác nội dung`.

### Task 9: `openapi.json` trong build

**Files:**
- Modify: `pom.xml` (property `springdoc.version` 3.2.0 + `dependencyManagement`), `mep-core/pom.xml` (`springdoc-openapi-starter-webmvc-api`)
- Modify: `mep-core/src/main/resources/application.yml` (`springdoc.api-docs.enabled: false`, `springdoc.override-with-generic-response: false`, `springdoc.writer-with-order-by-keys: true`), `application-dev.yml` (`springdoc.api-docs.enabled: true`)
- Modify: `SecurityConfiguration.java` (cho phép công khai `GET /v3/api-docs` và `GET /v3/api-docs/**`; Javadoc giải thích rằng ở môi trường thật springdoc tắt nên ra 404)
- Create: `mep-core/src/main/java/vn/mep/platform/internal/web/OpenApiConfiguration.java`, `docs/api/openapi.json`
- Create (test): `vn/mep/testsupport/web/MoneyProbeController.java`
- Test: `mep-core/src/test/java/vn/mep/platform/OpenApiDocumentIT.java`, `OpenApiConventionsIT.java`

**Interfaces:**
- Produces: bean `OpenAPI` với:
  - `info.title` "MEP Core API", `info.version` "1" (phiên bản hợp đồng, không phải phiên bản JAR), description tiếng Việt;
  - `servers` = `[{"url": "/"}]` để bản sinh ra ổn định;
  - security scheme `bearer` (HTTP, `bearerFormat` JWT), áp làm yêu cầu chung.
  
  `BigDecimal` thành `type: string, format: decimal` qua `SpringDocUtils.getConfig().replaceWithSchema(...)` trong khối static của `OpenApiConfiguration`.

- [ ] **Step 1: Viết test hỏng.**
  - **`OpenApiDocumentIT`** (`@MepIntegrationTest @AutoConfigureMockMvc @TestPropertySource(properties = "springdoc.api-docs.enabled=true")`, **không** `@Import` lớp mẫu nào). Test `committedOpenApiMatchesTheBuild`:
    - `GET /v3/api-docs` không token → 200;
    - ghi bản pretty, khóa đã sắp xếp, vào `mep-core/target/openapi/openapi.json`;
    - so cây JSON với `docs/api/openapi.json`, tìm file bằng cách đi ngược từ `user.dir`. Lệch thì fail với thông điệp tiếng Việt kèm lệnh `./mvnw -B -pl mep-core -am verify -DskipUTs -Dit.test=OpenApiDocumentIT -Dmep.openapi.update=true -Dfailsafe.failIfNoSpecifiedTests=false -Dsurefire.failIfNoSpecifiedTests=false`;
    - khi `mep.openapi.update=true` thì ghi đè `docs/api/openapi.json` rồi pass.
    
    Test thứ hai `documentHasCoreEndpointsOnly`: có `/api/me`, không có đường dẫn nào bắt đầu bằng `/api/test`.
  - **`OpenApiConventionsIT`** (cùng property, `@Import(MoneyProbeController.class)`; probe trả `record MoneyProbe(BigDecimal amount, Instant at, LocalDate day, long count)` ở `GET /api/test/money-probe`):
    - `bigDecimalIsDocumentedAsString`: schema `MoneyProbe.properties.amount.type` = `string`;
    - `datesAreDocumentedAsIsoStrings`: `at` có `format` `date-time`, `day` có `format` `date`;
    - `countStaysInteger`;
    - `bearerSecuritySchemeIsDeclared`.
  - **Trong `SecurityWebIT`:** `apiDocsAreNotFoundWhenSpringdocIsDisabled`: context mặc định có `springdoc.api-docs.enabled=false` → `GET /v3/api-docs` ra 404, không ra 401/403.
- [ ] **Step 2:** Chạy `./mvnw -B -pl mep-core -am verify -DskipUTs -Dit.test='OpenApiDocumentIT,OpenApiConventionsIT,SecurityWebIT' -Dfailsafe.failIfNoSpecifiedTests=false -Dsurefire.failIfNoSpecifiedTests=false`. Kỳ vọng: FAIL.
- [ ] **Step 3:** Thêm phụ thuộc và cấu hình. Chạy `clean` vì `pom.xml` đổi. Sinh `docs/api/openapi.json` lần đầu bằng `-Dmep.openapi.update=true` rồi đọc lại: chỉ có `/api/me`, schema `MeResponse`, `GrantResponse`, `PrincipalKind`. Nếu thấy `/error` (do `ApiErrorController`), gắn `@io.swagger.v3.oas.annotations.Hidden` lên lớp đó rồi sinh lại.
- [ ] **Step 4:** Chạy lại lệnh ở Step 2 (không có cờ update). Kỳ vọng: PASS.
- [ ] **Step 5:** Commit `feat(m4): springdoc sinh openapi.json, bản commit ở docs/api được build giữ khớp`.

### Task 10: Đồng bộ tài liệu, công cụ và cổng M4

**Files:**
- Modify: `CLAUDE.md`, `.claude/CLAUDE.md`, `.claude/rules/java-backend.md`, `.claude/rules/testing.md`, `.claude/rules/frontend.md`, `.claude/agents/mep-test-engineer.md`, `.claude/skills/mep-feature/SKILL.md` (chỉ khi skill có bước controller/API), `docs/phases/base/README.md`, `docs/db/quy-uoc.md` (dòng về `plt.idempotency_record` nếu cần)

- [ ] **Step 1: `CLAUDE.md`.** Thêm mục quy tắc "Web/API (ADR 0014)", mỗi ý ngắn, nội dung lấy từ Global Constraints:
  - `BusinessException` + `CommonErrorCode` / mã module, `ProblemDetail`;
  - `BigDecimal` là chuỗi; field lạ thì 400;
  - `PageQuery`/`@SortableBy`, `CursorQuery`;
  - `ETags` / `If-Match`;
  - `Idempotency-Key` cho `POST`; `saveAndFlush` khi `POST` trả `version`;
  - không handler async;
  - `docs/api/openapi.json` cùng lệnh cập nhật.
  
  Thêm vào mục Bẫy:
  - Starter của Boot 4 đổi tên: `spring-boot-starter-security-oauth2-resource-server`, `…-security-oauth2-client`, `…-restclient`, `…-webmvc-test`, `…-security-test`.
  - Transaction mở từ filter `Idempotency-Key` trong `POST`: lỗi khóa lạc quan có thể nổ lúc commit ở filter chứ không ở service.
  - `@Lob` trên PostgreSQL thành `oid`.
  - `/v3/api-docs` chỉ có ở profile `dev`.
  - Test gửi `POST` phải có `Idempotency-Key` (`ApiRequests.postJson`).
  
  Thêm `springdoc` vào bảng Lệnh (cập nhật `openapi.json`).
- [ ] **Step 2: `.claude/rules/java-backend.md`.** Thêm mục "Web/API": cách ném lỗi nghiệp vụ, controller nhận `If-Match`, `PageQuery`, service `POST` dùng `saveAndFlush` khi trả version, không async. Kể thêm rule `NO_ASYNC_REQUEST_HANDLING` trong đoạn "Máy chặn".
- [ ] **Step 3: `.claude/rules/testing.md`.** Thêm `ApiRequests.postJson`; MockMvc chạy đa luồng phải gắn `authentication(...)` cho từng request; dòng bảng loại test cho lỗi API (`ApiErrorHandlingIT`) và hợp đồng (`OpenApiDocumentIT`). Agent `mep-test-engineer` khớp theo.
- [ ] **Step 4: `.claude/rules/frontend.md`.** Một đoạn: client sinh từ `docs/api/openapi.json`; lỗi đọc theo `docs/api/ma-loi.md`; tiền là chuỗi.
- [ ] **Step 5: `.claude/CLAUDE.md`.** Thêm dòng lịch sử ngày 2026-11-23 cho M4: các file đã đổi, lý do. Không thêm điểm chưa chốt mới, trừ khi task trước phát sinh.
- [ ] **Step 6: Kiểm chứng cổng.**
  - Chạy `./mvnw -B clean verify` (Docker đang chạy). Ghi số test theo plugin và module; số test bị bỏ qua phải là 0.
  - Cố ý phá rồi hoàn tác, mỗi lần chạy riêng test liên quan:
    - (a) bỏ `FAIL_ON_UNKNOWN_PROPERTIES` → `JacksonConventionsTest.unknownPropertyIsRejected` và `ApiErrorHandlingIT.unknownFieldIsRejected` đỏ;
    - (b) bỏ dòng `addFilterAfter(idempotencyFilter …)` → `IdempotencyIT.sameKeyTwiceWritesOnceAndReplays` đỏ;
    - (c) cho `ApiProblems.fromException` chép `ex.getMessage()` vào `detail` → `unexpectedErrorHidesDetailsButCarriesTraceId` đỏ.
  - Hoàn tác xong, build xanh lại.
- [ ] **Step 7: `docs/phases/base/README.md`.** Đánh dấu `- [x] M4` kèm liên kết ADR 0014; trạng thái "Đang làm — M5". Thêm dòng nhật ký 2026-11-23: số test, kết quả cố ý phá, bốn lệch spec, việc chuyển sang M5 (job dọn `plt.idempotency_record`). Chạy script kiểm liên kết tương đối nếu repo có, nếu không thì grep thủ công các liên kết mới.
- [ ] **Step 8:** Commit `docs(m4): quy ước Web/API vào CLAUDE.md, rules, agent; nhật ký M4`.
