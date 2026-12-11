# ADR 0014: Quy ước REST API — lỗi `ProblemDetail` có mã `MEP-…`, JSON giữ chính xác, phân trang, `ETag`, `Idempotency-Key`

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-23
- **Liên quan:** [kế hoạch base BE + FE](../superpowers/specs/2026-11-22-base-be-fe-design.md) (mốc M4; bảng của kế hoạch ghi số 0012 cho ADR này, số thực tế là 0014 vì 0009–0013 đã dùng), [mục 9.2](../spec/09-kien-truc.md), [mục 9.4](../spec/09-kien-truc.md), [ADR 0004](0004-multi-tenant-rls.md), [ADR 0007](0007-polling-15-giay.md), [ADR 0011](0011-rls-bien-phien-va-role-database.md), [ADR 0012](0012-nhan-dung-chung-trong-platform.md), [ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md); danh mục mã lỗi: [docs/api/ma-loi.md](../api/ma-loi.md)

## Bối cảnh

Giao diện Angular và integration-gateway sẽ gọi hàng trăm endpoint của lõi. Nếu mỗi module tự quy ước thì giao diện phải viết từng trường hợp riêng; bốn rủi ro cần chặn từ đầu, vì sửa sau khi đã có endpoint thật là đổi hợp đồng:

- **JavaScript mất chính xác.** Số JSON đọc vào `number` (double) mất chính xác khi lớn hơn 2^53 và với số thập phân. Tiền và số lượng của MEP là `BigDecimal` (VND scale 0, đơn giá và số lượng scale 4): một đơn giá `0.1` hay một tổng tiền lớn không được đổi giá trị khi qua trình duyệt.
- **Bấm đúp và gửi lại.** Mạng chậm, người dùng bấm hai lần, trình duyệt hay proxy thử lại: một `POST` tạo chứng từ không được tạo hai chứng từ.
- **Hai người cùng sửa.** Người sau không được ghi đè mất thay đổi của người trước mà không biết.
- **Giao diện cần rẽ nhánh theo loại lỗi.** "Dữ liệu đã bị người khác sửa" khác "chưa đăng nhập" khác "hệ thống bận": phải có một mã ổn định, không phải đoán từ câu chữ.

Cùng lúc, M3 hoãn lại ba việc cho M4: thân lỗi tiếng Việt cho 401/403, handler bất đồng bộ chạy không có tenant, và ghi bẫy đổi tên starter của Spring Boot 4.

## Quyết định

**Lỗi là `ProblemDetail` (RFC 9457), `Content-Type: application/problem+json`.** Các member: `type` = `urn:mep:problem:<code>`, `title` (tiêu đề tiếng Việt của mã), `status`, `detail` (tiếng Việt, cụ thể, hiển thị được cho người dùng), `instance` (đường dẫn request, không kèm query), `code`, `traceId`, và `errors` luôn có mặt (mảng rỗng khi không có lỗi theo field; mỗi phần tử `{field, message}`). Thân lỗi không bao giờ chứa tên lớp Java, stack, thông điệp gốc của ngoại lệ, tên ràng buộc database hay câu SQL. Header `WWW-Authenticate` của 401 giữ `error_description` tiếng Anh ASCII ([ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md)); thân lỗi của 401/403 là tiếng Việt. Phản hồi 403 chỉ mang `WWW-Authenticate: Bearer` trần, không có `error="insufficient_scope"`: principal của lõi là `MepAuthenticationToken`, không phải token OAuth2 của Spring Security, và RFC 6750 chỉ khuyến nghị (SHOULD) gợi ý đó.

**Mã lỗi ổn định, đặt ở `vn.mep.platform.kernel`.** `ErrorCode` (`code()`, `httpStatus()`, `title()`), `CommonErrorCode` (19 mã nhóm `API`), `FieldViolation(field, message)`, `BusinessException(errorCode, detail[, violations])` là kiểu công khai của kernel ([ADR 0012](0012-nhan-dung-chung-trong-platform.md)). Mã khớp `^MEP-[A-Z]{2,4}-[A-Z0-9]+(-[A-Z0-9]+)*$` và duy nhất; lỗi chung của web dùng nhóm `API`, module nghiệp vụ dùng nhóm theo schema (`MEP-SAL-…`) bằng `enum` riêng cài đặt `ErrorCode`, đặt trong `internal` của module đó (chỉ module đó ném lỗi này); hợp đồng công khai là chuỗi mã ở `docs/api/ma-loi.md`, không phải kiểu Java. Bảng mã, khi nào dùng và giao diện nên làm gì ở [docs/api/ma-loi.md](../api/ma-loi.md); `CommonErrorCodeTest` làm hỏng build nếu một mã chưa có mặt ở đó. `REQUEST_REJECTED` là mã dự phòng cho lỗi 4xx chưa có mã riêng (ví dụ `ResponseStatusException(418)`): `status` của thân lỗi là status thật, 400 chỉ là giá trị danh nghĩa. `detail` của `BusinessException` là câu hiển thị được cho người dùng; thông điệp ghi log (`getMessage()`) có dạng `<mã>: <detail>`.

**`traceId`.** 32 ký tự hex thường (dạng trace-id của W3C), sinh mỗi request, đặt ở MDC key `traceId` và request attribute `vn.mep.traceId`. Lỗi 500 ghi log mức `ERROR` kèm `traceId` và stack; thân phản hồi chỉ có `traceId`, không có nguyên nhân.

**JSON (Jackson 3, `tools.jackson`).**
- `BigDecimal` ghi thành chuỗi dạng thường (`toPlainString`, không ký pháp khoa học); đọc được cả chuỗi lẫn số mà không mất chính xác (`USE_BIG_DECIMAL_FOR_FLOATS` bật).
- Field lạ là lỗi (400 `MEP-API-MALFORMED-BODY`).
- Ngày giờ ISO-8601: `Instant` → `"2026-11-23T03:04:05Z"`, `LocalDate` → `"2026-11-23"`. Số nguyên vẫn là số JSON.

**Phân trang offset.** `page` bắt đầu từ 0 (mặc định 0); `size` mặc định 20, từ 1 đến 200, ngoài khoảng thì 400 `MEP-API-INVALID-PARAMETER` (không tự kẹp: kẹp âm thầm làm giao diện tưởng đã lấy đủ). `sort=<thuộc tính>,asc|desc` lặp lại được, chỉ nhận thuộc tính trong danh sách cho phép của endpoint, hướng mặc định `asc`; luôn thêm `id asc` cuối cùng để thứ tự ổn định. Ba điểm siết khác: một thuộc tính xuất hiện hai lần trong `sort` thì 400 (không tự lấy lần đầu hay lần cuối); `page × size` vượt `Integer.MAX_VALUE` thì 400 (Spring Data đổi offset sang `int` và sẽ ném 500; dữ liệu lớn dùng keyset); tham số rỗng (`page=`, `size=`, `sort=`, `cursor=`) coi như vắng mặt và nhận giá trị mặc định. Lỗi nào cũng là `MEP-API-INVALID-PARAMETER` với `errors[]` theo field.

**Phân trang keyset** cho bảng lớn. `cursor` mờ đục: base64url không padding của 16 byte UUID (22 ký tự), `size` như trên. Thứ tự theo `id` (UUID v7 tăng theo thời gian, [ADR 0010](0010-khoa-chinh-uuidv7-va-tenant-id-uuid.md)); `nextCursor` là `null` khi hết. Cursor chỉ nhận đúng dạng do lõi sinh ra: sai độ dài, ký tự ngoài bảng base64url hoặc bit thừa ở ký tự cuối khác 0 (một `id` chỉ có đúng một cursor, nên cursor sửa tay không âm thầm trỏ về cùng vị trí) thì 400 `MEP-API-INVALID-PARAMETER`; `cursor=` rỗng thì quay về trang đầu.

**`ETag` và `If-Match`.** `version` của thực thể (khóa lạc quan) là ETag mạnh `"<version>"` (ví dụ `"3"`). Sửa thiếu `If-Match` → 428 `MEP-API-PRECONDITION-REQUIRED`; `If-Match` sai dạng (`*`, danh sách, không phải số, `W/` không kèm giá trị trong nháy kép) → 400 `MEP-API-INVALID-PARAMETER`; lệch phiên bản → 409 `MEP-API-CONFLICT`. ETag yếu `W/"3"` được nhận như `"3"` (điểm lệch 5): proxy nén đổi ETag mạnh thành yếu, và lõi chỉ phát ETag là số `version` nên dạng yếu vẫn xác định đúng phiên bản. Lỗi khóa lạc quan của Hibernate lúc commit cũng ra 409 `MEP-API-CONFLICT`.

**`Idempotency-Key`.**
- Bắt buộc cho mọi `POST` dưới `/api/**` mà principal là `CurrentUser`. Dạng hợp lệ, sau khi bỏ cặp nháy kép bao ngoài nếu có: 1–128 ký tự `[A-Za-z0-9._:-]`. Thiếu hoặc sai dạng → 400 `MEP-API-IDEMPOTENCY-KEY-INVALID`.
- Phạm vi khóa `(tenant, người dùng, khóa)`; giữ 24 giờ (`mep.web.idempotency.ttl`). Bảng `plt.idempotency_record` có RLS đủ bộ như mọi bảng có `tenant_id`.
- Body tối đa 1 MiB = 1048576 byte (`mep.web.idempotency.max-request-size`); quá thì 413 `MEP-API-PAYLOAD-TOO-LARGE`.
- Dấu vân tay: SHA-256 hex của `METHOD + " " + requestURI + ("?" + query nếu có) + "\n"` nối với các byte của body. Cùng khóa, khác dấu vân tay → 422 `MEP-API-IDEMPOTENCY-KEY-REUSED`.
- Chỉ lưu phản hồi 2xx: `status`, body, `Content-Type`, `Location`, `ETag`. Phát lại kèm header `Idempotent-Replayed: true`. Phản hồi lỗi không lưu, nên lần gửi lại cùng khóa chạy lại từ đầu.
- Chờ khóa của chính `Idempotency-Key` quá `lock_timeout` → 409 `MEP-API-IDEMPOTENCY-IN-PROGRESS`. Hết thời gian chờ khóa hay kết nối ở nơi khác là 503 `MEP-API-BUSY`.
- **Chưa dùng được cho upload.** Bộ lọc đọc body trước controller để tính dấu vân tay, nên `multipart/form-data` (`getParts()`) và form urlencoded không dùng được ở `POST /api/**` của người dùng, và file lớn hơn 1 MiB bị 413. Giai đoạn đầu tiên có upload (chứng từ đính kèm, nhập số dư đầu kỳ từ file) phải xử lý riêng và ghi ADR mới: đường tải lên tách khỏi `POST` nghiệp vụ, hoặc khóa chống gửi trùng theo mã tải lên.

**Cơ chế: một transaction bao cả request.** Filter `Idempotency-Key` đứng trong chuỗi bảo mật, sau `TenantContextFilter`. Nó mở một transaction (tenant đã đặt), lấy advisory lock theo khóa, tra bản ghi, chạy controller, lưu phản hồi 2xx rồi commit chung với dữ liệu nghiệp vụ; phản hồi chỉ được gửi sau khi commit. Nhờ vậy không có cửa sổ "đã ghi dữ liệu nhưng chưa ghi khóa" hay ngược lại: hai request cùng khóa tuần tự hóa ở advisory lock, và request sau thấy bản ghi của request trước đã commit.

**springdoc.** `org.springdoc:springdoc-openapi-starter-webmvc-api:3.2.0`. `/v3/api-docs` chỉ bật khi `springdoc.api-docs.enabled=true` (bật ở profile `dev` và trong test, không bật ở production). Bản đã commit ở `docs/api/openapi.json`; một test so sánh bản sinh ra với bản đã commit làm hỏng build khi lệch, cập nhật bằng `-Dmep.openapi.update=true`. Giao diện sinh client TypeScript từ file này (M7).

**Không đặt phiên bản trong URL.** Đường dẫn giữ dạng `/api/<tài nguyên>` (như `/api/updates` ở đặc tả). Cần versioning về sau thì dùng cơ chế API versioning theo header của Spring Framework 7, không đổi đường dẫn đã công bố.

**Ba việc hoãn từ M3 được làm ở M4:** thân `ProblemDetail` tiếng Việt cho 401/403; handler bất đồng bộ bị cấm (xem dưới) thay vì để chạy không có tenant; bẫy đổi tên starter của Spring Boot 4 ghi vào `CLAUDE.md`.

### Sáu điểm lệch có chủ ý so với kế hoạch base

1. **Job dọn `plt.idempotency_record` dời sang M5.** `FORCE ROW LEVEL SECURITY` áp cả `mep_owner`, và luật `TENANT_POLICY_WEAKENED` của `SchemaLintIT` cấm policy permissive thứ hai, nên worker không xóa chéo tenant được nếu chưa có hàm `SECURITY DEFINER` đa tenant; [ADR 0011](0011-rls-bien-phien-va-role-database.md) hẹn cơ chế đó ở M5 (`plt.claim_outbox_events`). M4 chỉ có cột `expires_at`: bản ghi quá hạn được coi như chưa có. Nếu sai thì cái giá là bảng dev phình thêm tới M5.
2. **Field `tenantId` (và mọi field lạ) trong body bị từ chối 400**, không còn "bỏ qua" như test M3. Đây là hệ quả của quy tắc "Jackson từ chối field lạ" và đã ghi ở `.claude/rules/java-backend.md` (mục Multi-tenant và phân quyền). `tenantId` ở query và header vẫn bị bỏ qua.
3. **`Idempotency-Key` chỉ áp cho `POST` dưới `/api/**` của người dùng (`CurrentUser`).** Client dịch vụ không có tenant nên không ghi được bảng có RLS; họ đi qua mà không cần khóa. Xem lại cùng điểm chưa chốt "Gateway gọi lõi thay mặt một tenant". `PUT`/`PATCH`/`DELETE` không cần khóa vì đã có `If-Match`.
4. **Handler bất đồng bộ bị cấm** (`Callable`, `DeferredResult`, `StreamingResponseBody`…) bằng ArchUnit, cho tới khi có cách truyền tenant sang luồng async: `TenantContextFilter` bỏ qua async dispatch nên các handler này chạy không có tenant, thấy 0 dòng mà không báo lỗi. Xuất file làm đồng bộ.
5. **`If-Match: W/"n"` được chấp nhận như `"n"`** (kế hoạch ghi `W/"3"` là sai dạng → 400). Proxy nén (nginx gzip, Cloudflare) đổi ETag mạnh `"3"` thành `W/"3"`, nên client sau proxy gửi lại dạng yếu và bị 400 oan. Lõi chỉ phát ETag là số `version` và so sánh số, nên dạng yếu không gây nhầm phiên bản. Vẫn từ chối `*`, danh sách, số không nháy và `W/` không nháy (`ETags.parseIfMatch`). Ruling của controller trong đợt sửa cuối M4.
6. **`codeForStatus(409)` không còn là `CONFLICT`.** 409 chung (ví dụ `ResponseStatusException(409)` của code chưa dùng `BusinessException`) ra `MEP-API-REQUEST-REJECTED` và giữ status 409; `MEP-API-CONFLICT` chỉ dành cho khóa lạc quan và `If-Match` lệch (đã ánh xạ tường minh), vì giao diện rẽ nhánh "tải lại bản ghi" theo mã này. Ruling của controller trong đợt sửa cuối M4.

## Hệ quả

- **Một "ngôn ngữ" lỗi cho mọi module.** Giao diện viết một bộ xử lý lỗi theo `code`; module mới chỉ thêm `enum` mã riêng và một dòng ở `docs/api/ma-loi.md`. Đổi tên hay đổi nghĩa mã đã công bố là phá hợp đồng: thêm mã mới, giữ mã cũ.
- **Hạ tầng web ở `vn.mep.platform.internal.web`**: filter `traceId`, một bảng ánh xạ lỗi → `ProblemDetail`, `@RestControllerAdvice`, `ErrorController` cho `/error`, cấu hình Jackson, resolver phân trang, springdoc. Controller chỉ ném `BusinessException` hoặc để ngoại lệ chuẩn nổi lên; không tự dựng thân lỗi.
- **Bắt buộc `Idempotency-Key` làm mọi `POST` của người dùng tốn một transaction bao request và một lần ghi `plt.idempotency_record`.** Hệ quả cho service: nếu `POST` muốn trả `version` mới (ETag) trong phản hồi thì phải `saveAndFlush` trước khi dựng phản hồi, vì `version` chỉ có sau khi flush. Lỗi lúc commit (khóa lạc quan, ràng buộc database) xảy ra sau khi controller đã chạy nhưng trước khi phản hồi được gửi, nên vẫn ra `ProblemDetail` đúng mã (409), và không lưu gì vì transaction bị hủy.
- **Hệ quả của transaction bao request (`IdempotencyFilter`)**, mọi service và controller của `POST` người dùng phải tính tới:
  - mỗi `POST /api/**` của người dùng giữ một kết nối pool suốt request, kể cả lúc chờ advisory lock tới `lock_timeout`: nhiều lần gửi trùng cùng lúc có nguy cơ cạn pool;
  - phản hồi được đệm tới sau commit, nên client không thấy 2xx cho dữ liệu cuối cùng không được ghi;
  - service dùng `REQUIRES_NEW` ghi ra ngoài transaction của filter: phần đó mất bảo đảm đúng một lần và không rollback theo phản hồi lỗi;
  - `isolation` và `readOnly` của service khi tham gia transaction của filter bị Spring bỏ qua mà không báo: mọi `POST` chạy READ COMMITTED (và phải là READ COMMITTED để "khóa rồi tra" đúng, xem Javadoc của filter);
  - entity mà service trả về còn managed tới lúc filter commit: controller hay mapper gọi setter lên nó thì thay đổi bị ghi xuống database;
  - lazy loading chạy được trong `POST` (còn transaction) nhưng không chạy trong `GET`: code chạy thử ở `POST` có thể nổ ở `GET` (`spring.jpa.open-in-view` đã tắt);
  - lỗi ràng buộc database nổ lúc lưu bản ghi khóa (flush) trước commit, nên vẫn ra 409 đúng mã chứ không thành 500;
  - controller bắt lỗi của service `@Transactional` rồi vẫn trả 2xx chạy được ở `GET`/`PUT` (service có transaction riêng) nhưng ở `POST` service tham gia transaction của filter, nên lỗi đã đánh dấu nó rollback-only: filter bỏ phản hồi 2xx và trả 500, dữ liệu không được ghi;
  - `POST` nên trả thân nhỏ: phản hồi được đệm trong bộ nhớ và lưu nguyên vào `plt.idempotency_record` 24 giờ (kích thước body gửi lên đã giới hạn 1 MiB, thân trả về thì không); xuất file và tìm kiếm phức tạp dùng `GET`.
- **ETag là `version` của gốc aggregate.** Sửa dòng con (dòng chứng từ…) mà không tăng `version` của gốc thì ETag đứng yên và `If-Match` cũ vẫn khớp, hai người sửa dòng con ghi đè nhau không có 409. Mọi thao tác sửa dòng con phải tăng `version` của gốc (`OPTIMISTIC_FORCE_INCREMENT` hoặc cập nhật chính gốc); chỗ làm đầu tiên là chứng từ có dòng ở GĐ 0–2. **Bổ sung ở M5:** với bảng chứng từ, trigger của bảng dòng lấy khóa chia sẻ trên đầu chứng từ nên `OPTIMISTIC_FORCE_INCREMENT` (tăng `version` lúc commit) làm hai người sửa dòng cùng lúc chờ nhau và gặp deadlock `40P01`; dùng `PESSIMISTIC_FORCE_INCREMENT` nạp gốc trước khi sửa dòng, xem [ADR 0017](0017-co-che-nghiep-vu-dung-chung.md), mục "Khung chứng từ" (sửa dòng con và `ETag`).
- **Chi phí của advisory lock:** hai request cùng `(tenant, người dùng, khóa)` chạy tuần tự; request sau chờ tối đa `lock_timeout` rồi trả 409 `MEP-API-IDEMPOTENCY-IN-PROGRESS`. Giao diện gửi lại cùng khóa thì nhận lại kết quả của lần đầu.
- **springdoc 3 kéo Jackson 2 vào classpath chạy thật** (`com.fasterxml.jackson.core:jackson-databind`, `jackson-dataformat-yaml`, `jackson-datatype-jsr310`), cạnh Jackson 3 (`tools.jackson`) của Spring Boot 4: springdoc dùng Jackson 2 để dựng tài liệu OpenAPI, còn mọi thứ của lõi (cấu hình JSON, `ApiProblems`, test) dùng Jackson 3. Code của lõi chỉ import `tools.jackson.*`; IDE gợi ý nhầm `com.fasterxml.jackson.databind` thì build vẫn qua nhưng cấu hình ở `JacksonConfiguration` không áp cho mapper đó.
- **Bảng `plt.idempotency_record` phình tới M5** (điểm lệch 1); dev/test chấp nhận, production chưa nên chạy trước khi có job dọn (mọi `POST` của người dùng đều ghi một bản ghi).
- **Gateway chưa gọi được `POST` có ghi** cho tới khi chốt cách làm việc thay mặt một tenant (điểm lệch 3).
- **Số hiệu ADR của kế hoạch base lệch từ 0009:** bảng quyết định của kế hoạch ghi REST là 0012 và làm tròn là 0014. ADR làm tròn (M5, `Amounts`) lấy số kế tiếp còn trống khi viết, và kế hoạch được sửa theo.
- **Xem lại khi:** bật tracing ở M6 (nguồn `traceId` chuyển sang tracer, giữ nguyên dạng 32 hex và tên MDC); có tích hợp đầu tiên của gateway (client dịch vụ và khóa chống gửi trùng cho `POST` của họ); có cách truyền tenant sang luồng async (bỏ lệnh cấm ở điểm lệch 4); M5 có hàm đa tenant cho job dọn (điểm lệch 1).

## Cập nhật 2026-12-11: ngoại lệ của tải tệp nhập danh mục

`POST /api/import-batches` ([ADR 0030](0030-nhap-danh-muc-hang-loat.md)) là đường duy nhất của người dùng được miễn `Idempotency-Key`: thân tệp thô tới 10 MiB vượt giới hạn đọc vào bộ nhớ 1 MiB của filter, và việc gửi trùng đã có cách chống riêng (mã băm nội dung tệp). Bộ lọc so khớp đúng đường dẫn này; `commit` và `cancel` của lô vẫn cần khóa và `If-Match`.
