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

**Lỗi là `ProblemDetail` (RFC 9457), `Content-Type: application/problem+json`.** Các member: `type` = `urn:mep:problem:<code>`, `title` (tiêu đề tiếng Việt của mã), `status`, `detail` (tiếng Việt, cụ thể, hiển thị được cho người dùng), `instance` (đường dẫn request, không kèm query), `code`, `traceId`, và `errors` luôn có mặt (mảng rỗng khi không có lỗi theo field; mỗi phần tử `{field, message}`). Thân lỗi không bao giờ chứa tên lớp Java, stack, thông điệp gốc của ngoại lệ, tên ràng buộc database hay câu SQL. Header `WWW-Authenticate` của 401 giữ `error_description` tiếng Anh ASCII ([ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md)); thân lỗi của 401/403 là tiếng Việt.

**Mã lỗi ổn định, đặt ở `vn.mep.platform.kernel`.** `ErrorCode` (`code()`, `httpStatus()`, `title()`), `CommonErrorCode` (19 mã nhóm `API`), `FieldViolation(field, message)`, `BusinessException(errorCode, detail[, violations])` là kiểu công khai của kernel ([ADR 0012](0012-nhan-dung-chung-trong-platform.md)). Mã khớp `^MEP-[A-Z]{2,4}-[A-Z0-9]+(-[A-Z0-9]+)*$` và duy nhất; lỗi chung của web dùng nhóm `API`, module nghiệp vụ dùng nhóm theo schema (`MEP-SAL-…`) bằng `enum` riêng cài đặt `ErrorCode`. Bảng mã, khi nào dùng và giao diện nên làm gì ở [docs/api/ma-loi.md](../api/ma-loi.md); `CommonErrorCodeTest` làm hỏng build nếu một mã chưa có mặt ở đó. `REQUEST_REJECTED` là mã dự phòng cho lỗi 4xx chưa có mã riêng (ví dụ `ResponseStatusException(418)`): `status` của thân lỗi là status thật, 400 chỉ là giá trị danh nghĩa. `detail` của `BusinessException` là câu hiển thị được cho người dùng; thông điệp ghi log (`getMessage()`) có dạng `<mã>: <detail>`.

**`traceId`.** 32 ký tự hex thường (dạng trace-id của W3C), sinh mỗi request, đặt ở MDC key `traceId` và request attribute `vn.mep.traceId`. Lỗi 500 ghi log mức `ERROR` kèm `traceId` và stack; thân phản hồi chỉ có `traceId`, không có nguyên nhân.

**JSON (Jackson 3, `tools.jackson`).**
- `BigDecimal` ghi thành chuỗi dạng thường (`toPlainString`, không ký pháp khoa học); đọc được cả chuỗi lẫn số mà không mất chính xác (`USE_BIG_DECIMAL_FOR_FLOATS` bật).
- Field lạ là lỗi (400 `MEP-API-MALFORMED-BODY`).
- Ngày giờ ISO-8601: `Instant` → `"2026-11-23T03:04:05Z"`, `LocalDate` → `"2026-11-23"`. Số nguyên vẫn là số JSON.

**Phân trang offset.** `page` bắt đầu từ 0 (mặc định 0); `size` mặc định 20, từ 1 đến 200, ngoài khoảng thì 400 `MEP-API-INVALID-PARAMETER` (không tự kẹp: kẹp âm thầm làm giao diện tưởng đã lấy đủ). `sort=<thuộc tính>,asc|desc` lặp lại được, chỉ nhận thuộc tính trong danh sách cho phép của endpoint, hướng mặc định `asc`; luôn thêm `id asc` cuối cùng để thứ tự ổn định.

**Phân trang keyset** cho bảng lớn. `cursor` mờ đục: base64url không padding của 16 byte UUID (22 ký tự), `size` như trên. Thứ tự theo `id` (UUID v7 tăng theo thời gian, [ADR 0010](0010-khoa-chinh-uuidv7-va-tenant-id-uuid.md)); `nextCursor` là `null` khi hết.

**`ETag` và `If-Match`.** `version` của thực thể (khóa lạc quan) là ETag mạnh `"<version>"` (ví dụ `"3"`). Sửa thiếu `If-Match` → 428 `MEP-API-PRECONDITION-REQUIRED`; `If-Match` sai dạng (`*`, `W/"3"`, danh sách, không phải số) → 400 `MEP-API-INVALID-PARAMETER`; lệch phiên bản → 409 `MEP-API-CONFLICT`. Lỗi khóa lạc quan của Hibernate lúc commit cũng ra 409 `MEP-API-CONFLICT`.

**`Idempotency-Key`.**
- Bắt buộc cho mọi `POST` dưới `/api/**` mà principal là `CurrentUser`. Dạng hợp lệ, sau khi bỏ cặp nháy kép bao ngoài nếu có: 1–128 ký tự `[A-Za-z0-9._:-]`. Thiếu hoặc sai dạng → 400 `MEP-API-IDEMPOTENCY-KEY-INVALID`.
- Phạm vi khóa `(tenant, người dùng, khóa)`; giữ 24 giờ (`mep.web.idempotency.ttl`). Bảng `plt.idempotency_record` có RLS đủ bộ như mọi bảng có `tenant_id`.
- Body tối đa 1 MiB = 1048576 byte (`mep.web.idempotency.max-request-size`); quá thì 413 `MEP-API-PAYLOAD-TOO-LARGE`.
- Dấu vân tay: SHA-256 hex của `METHOD + " " + requestURI + ("?" + query nếu có) + "\n"` nối với các byte của body. Cùng khóa, khác dấu vân tay → 422 `MEP-API-IDEMPOTENCY-KEY-REUSED`.
- Chỉ lưu phản hồi 2xx: `status`, body, `Content-Type`, `Location`, `ETag`. Phát lại kèm header `Idempotent-Replayed: true`. Phản hồi lỗi không lưu, nên lần gửi lại cùng khóa chạy lại từ đầu.
- Chờ khóa quá `lock_timeout` → 409 `MEP-API-IDEMPOTENCY-IN-PROGRESS`.

**Cơ chế: một transaction bao cả request.** Filter `Idempotency-Key` đứng trong chuỗi bảo mật, sau `TenantContextFilter`. Nó mở một transaction (tenant đã đặt), lấy advisory lock theo khóa, tra bản ghi, chạy controller, lưu phản hồi 2xx rồi commit chung với dữ liệu nghiệp vụ; phản hồi chỉ được gửi sau khi commit. Nhờ vậy không có cửa sổ "đã ghi dữ liệu nhưng chưa ghi khóa" hay ngược lại: hai request cùng khóa tuần tự hóa ở advisory lock, và request sau thấy bản ghi của request trước đã commit.

**springdoc.** `org.springdoc:springdoc-openapi-starter-webmvc-api:3.2.0`. `/v3/api-docs` chỉ bật khi `springdoc.api-docs.enabled=true` (bật ở profile `dev` và trong test, không bật ở production). Bản đã commit ở `docs/api/openapi.json`; một test so sánh bản sinh ra với bản đã commit làm hỏng build khi lệch, cập nhật bằng `-Dmep.openapi.update=true`. Giao diện sinh client TypeScript từ file này (M7).

**Không đặt phiên bản trong URL.** Đường dẫn giữ dạng `/api/<tài nguyên>` (như `/api/updates` ở đặc tả). Cần versioning về sau thì dùng cơ chế API versioning theo header của Spring Framework 7, không đổi đường dẫn đã công bố.

**Ba việc hoãn từ M3 được làm ở M4:** thân `ProblemDetail` tiếng Việt cho 401/403; handler bất đồng bộ bị cấm (xem dưới) thay vì để chạy không có tenant; bẫy đổi tên starter của Spring Boot 4 ghi vào `CLAUDE.md`.

### Bốn điểm lệch có chủ ý so với kế hoạch base

1. **Job dọn `plt.idempotency_record` dời sang M5.** `FORCE ROW LEVEL SECURITY` áp cả `mep_owner`, và luật `TENANT_POLICY_WEAKENED` của `SchemaLintIT` cấm policy permissive thứ hai, nên worker không xóa chéo tenant được nếu chưa có hàm `SECURITY DEFINER` đa tenant; [ADR 0011](0011-rls-bien-phien-va-role-database.md) hẹn cơ chế đó ở M5 (`plt.claim_outbox_events`). M4 chỉ có cột `expires_at`: bản ghi quá hạn được coi như chưa có. Nếu sai thì cái giá là bảng dev phình thêm tới M5.
2. **Field `tenantId` (và mọi field lạ) trong body bị từ chối 400**, không còn "bỏ qua" như test M3. Đây là hệ quả của quy tắc "Jackson từ chối field lạ" và khớp `CLAUDE.md` ("bỏ qua hoặc từ chối"). `tenantId` ở query và header vẫn bị bỏ qua.
3. **`Idempotency-Key` chỉ áp cho `POST` dưới `/api/**` của người dùng (`CurrentUser`).** Client dịch vụ không có tenant nên không ghi được bảng có RLS; họ đi qua mà không cần khóa. Xem lại cùng điểm chưa chốt "Gateway gọi lõi thay mặt một tenant". `PUT`/`PATCH`/`DELETE` không cần khóa vì đã có `If-Match`.
4. **Handler bất đồng bộ bị cấm** (`Callable`, `DeferredResult`, `StreamingResponseBody`…) bằng ArchUnit, cho tới khi có cách truyền tenant sang luồng async: `TenantContextFilter` bỏ qua async dispatch nên các handler này chạy không có tenant, thấy 0 dòng mà không báo lỗi. Xuất file làm đồng bộ.

## Hệ quả

- **Một "ngôn ngữ" lỗi cho mọi module.** Giao diện viết một bộ xử lý lỗi theo `code`; module mới chỉ thêm `enum` mã riêng và một dòng ở `docs/api/ma-loi.md`. Đổi tên hay đổi nghĩa mã đã công bố là phá hợp đồng: thêm mã mới, giữ mã cũ.
- **Hạ tầng web ở `vn.mep.platform.internal.web`**: filter `traceId`, một bảng ánh xạ lỗi → `ProblemDetail`, `@RestControllerAdvice`, `ErrorController` cho `/error`, cấu hình Jackson, resolver phân trang, springdoc. Controller chỉ ném `BusinessException` hoặc để ngoại lệ chuẩn nổi lên; không tự dựng thân lỗi.
- **Bắt buộc `Idempotency-Key` làm mọi `POST` của người dùng tốn một transaction bao request và một lần ghi `plt.idempotency_record`.** Hệ quả cho service: nếu `POST` muốn trả `version` mới (ETag) trong phản hồi thì phải `saveAndFlush` trước khi dựng phản hồi, vì `version` chỉ có sau khi flush. Lỗi lúc commit (khóa lạc quan, ràng buộc database) xảy ra sau khi controller đã chạy nhưng trước khi phản hồi được gửi, nên vẫn ra `ProblemDetail` đúng mã (409), và không lưu gì vì transaction bị hủy.
- **Chi phí của advisory lock:** hai request cùng `(tenant, người dùng, khóa)` chạy tuần tự; request sau chờ tối đa `lock_timeout` rồi trả 409 `MEP-API-IDEMPOTENCY-IN-PROGRESS`. Giao diện gửi lại cùng khóa thì nhận lại kết quả của lần đầu.
- **Bảng `plt.idempotency_record` phình tới M5** (điểm lệch 1); dev/test chấp nhận, production không bật trước khi có job dọn.
- **Gateway chưa gọi được `POST` có ghi** cho tới khi chốt cách làm việc thay mặt một tenant (điểm lệch 3).
- **Số hiệu ADR của kế hoạch base lệch từ 0009:** bảng quyết định của kế hoạch ghi REST là 0012 và làm tròn là 0014. ADR làm tròn (M5, `Amounts`) lấy số kế tiếp còn trống khi viết, và kế hoạch được sửa theo.
- **Xem lại khi:** bật tracing ở M6 (nguồn `traceId` chuyển sang tracer, giữ nguyên dạng 32 hex và tên MDC); có tích hợp đầu tiên của gateway (client dịch vụ và khóa chống gửi trùng cho `POST` của họ); có cách truyền tenant sang luồng async (bỏ lệnh cấm ở điểm lệch 4); M5 có hàm đa tenant cho job dọn (điểm lệch 1).
