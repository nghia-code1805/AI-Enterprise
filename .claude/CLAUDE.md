# Làm việc với Claude trong repo MEP

File này bổ sung cho `CLAUDE.md` ở thư mục gốc — Claude Code nạp cả hai mỗi phiên. Quy tắc dự án chỉ ghi ở file gốc; ở đây là cách làm việc và các điểm còn mở. Cấu trúc thư mục `.claude/`: `.claude/README.md`.

## Cách làm việc

- Việc nghiệp vụ (một mục trong checklist GĐ, chứng từ, bảng, API) → skill `mep-feature`. Tra cứu đặc tả → `/spec`. Xem tiến độ → `/phase-status`.
- Kiểm chứng trước khi báo xong: `/verify` (hoặc `/modularity` khi chỉ đổi ranh giới module). Báo đúng kết quả, kể cả test bị bỏ qua vì không có Docker.
- Review theo quy tắc dự án trước khi commit: `/review-mep`.
- Gặp chỗ đặc tả chưa nói, hoặc một điểm trong bảng dưới → hỏi người dùng hoặc đề xuất ADR (skill `mep-adr`); không tự quyết ngầm trong code.

## Hook đang bật (`.claude/settings.json`)

- **Đầu phiên:** nhánh git, JDK của `JAVA_HOME`, giai đoạn đang làm và việc kế tiếp.
- **Sau mỗi lần ghi file:** soát quy ước (ranh giới module, migration (kể cả bảng có `tenant_id` thiếu `force row level security` hoặc policy thiếu `nullif(`), BigDecimal, tham số pháp lý, `@Profile`, tenant lấy từ request…). Chốt chặn của quy ước bảng là `SchemaLintIT` (`docs/db/quy-uoc.md`). Thông báo "vi phạm quy tắc bắt buộc" thì sửa ngay; "dấu hiệu cần tự kiểm tra" thì xét, là dương tính giả thì bỏ qua.
- **Trước khi sửa migration đã lên `main`:** hỏi lại người dùng.

## Điểm chưa chốt

Chốt điểm nào thì viết ADR và xóa dòng đó khỏi bảng này.

| Điểm | Chốt khi | Ghi chú |
|---|---|---|
| Định dạng số chứng từ | `plt.doc_sequence` (GĐ 0) | Theo tenant + loại + năm |
| Ai đặt trạng thái `POSTED` cho chứng từ nghiệp vụ | Bộ hạch toán (GĐ 1) | accounting không được sửa dữ liệu nghiệp vụ; module nghiệp vụ không được phụ thuộc accounting |
| sales đọc dư nợ để kiểm tra hạn mức công nợ | GĐ 2 | Checklist GĐ 2 đã ghi "Quyết định cần chốt"; mẫu đảo phụ thuộc trong skill `mep-module-boundary` |
| Scale ngoại tệ và tỷ giá | Lần đầu có ngoại tệ (ACC-FX) | Đặc tả mới chốt VND scale 0; đơn giá, số lượng scale 4 |
| Phiên bản Angular, thư viện UI | Khởi tạo `mep-web` | Quy ước đã có ở `mep-web/README.md` |
| Gateway gọi lõi thay mặt một tenant | Tích hợp đầu tiên (hóa đơn điện tử, ngân hàng…) | Token dịch vụ của `mep-integration` không có `tenant_id` nên truy cập DB thấy 0 dòng (ADR 0013). Hai hướng: token exchange của Keycloak lấy token mang `tenant_id`, hoặc hàm `SECURITY DEFINER` ở lõi nhận mã job rồi tự tra tenant. `POST` có ghi của client dịch vụ cũng chưa có cơ chế `Idempotency-Key` (filter chỉ áp cho người dùng, ADR 0014) nên gateway phải tự chống ghi hai lần khi gửi lại |
| Bộ hành động của mã quyền | Làm danh mục `plt.permission` (GĐ 0) | Mục 10.1 liệt kê xem/tạo/sửa/duyệt/hủy/xuất file, nhưng có quyền nhạy cảm (mở lại kỳ đã khóa, sửa tham số pháp lý) và dữ liệu dev đang dùng `manage`, `close` ở `application-dev.yml`. Quyền vận hành toàn SaaS (ví dụ `platform.actuator:read`) không được giao theo tenant: quyền theo tenant chỉ cho dữ liệu của tenant đó; dữ liệu dev đang cấp `platform.actuator:read` cho `admin.a`/`admin.b` chỉ để thử |
| Thêm handler cho loại sự kiện đã có | Trước handler kế toán đầu tiên (GĐ 1) | Worker chỉ đếm handler trong sổ đăng ký của chính nó (`OutboxProcessor.markDone` → `OutboxStore.markDoneIfComplete`), nên khi triển khai cuốn chiếu bản worker cũ có thể đặt `DONE` cho sự kiện trước khi handler mới chạy, và handler mới chạy không lần nào mà không có lỗi (ví dụ loại X có `h1`, GĐ 1 thêm `ke-toan`: bản cũ `{h1}` đặt `DONE`). "Worker mới lên trước api mới" chỉ che loại sự kiện mới. Hướng: dừng hết worker cũ khi đưa handler mới lên, hoặc công cụ phát lại (replay/backfill) theo từng handler, hoặc lưu tập handler mong đợi theo loại sự kiện. Chi tiết ở ADR 0017 (Hệ quả) |

## Bộ công cụ Claude (harness)

**Mục tiêu:** mỗi việc của MEP đi hết đặc tả → thiết kế → code → test → review → ghi tiến độ mà không phá quy tắc dự án.

**Kích hoạt:** việc triển khai nghiệp vụ dùng skill `mep-feature`; skill này gọi các skill và agent còn lại khi cần. Câu hỏi đơn giản thì trả lời trực tiếp.

**Lịch sử thay đổi:**

| Ngày | Thay đổi | Đối tượng | Lý do |
|---|---|---|---|
| 2026-11-22 | Khởi tạo `.claude/`: CLAUDE.md, settings, 9 rules, 8 skills, 5 agents, 6 commands, 3 hooks | toàn bộ | Dựng bộ công cụ trước khi bắt đầu GĐ 0 |
| 2026-11-22 | Hook `session-context` nhận giai đoạn `base` (đứng trước `gd0`); `/phase-status` và skill `mep-phase` nhận `base`. `check-conventions` chỉ còn báo sớm, chốt chặn là `ArchitectureRulesTest`, NullAway, Spotless và enforcer trong build (ADR 0009); `rules/java-backend.md`, `rules/testing.md`, agent `mep-test-engineer` cập nhật theo | hook, commands, skills, rules, agents | Xong M1 của base: rào chắn chất lượng chuyển từ hook sang build, hai nơi không được mâu thuẫn |
| 2026-11-22 | `new-migration.mjs` sinh khung theo `docs/db/quy-uoc.md` (bỏ dòng "KHUNG MẪU", audit `not null` không default, `force row level security`, policy `nullif`, trigger dùng hàm chung của `plt`); `rules/flyway-migrations.md`, `rules/java-backend.md`, `rules/testing.md`, skill `mep-migration`, agent `mep-test-engineer` khớp theo; hook `check-conventions` cảnh báo bảng `tenant_id` thiếu `force row level security` hoặc policy thiếu `nullif(`; xóa hai điểm chưa chốt (khóa chính, biến phiên RLS) vì đã có ADR 0010–0011 | script, hook, rules, skills, agents, CLAUDE.md | Xong M2 của base: quy ước database chốt thành tài liệu và máy kiểm (`SchemaLintIT`), công cụ phải cùng nói một điều |
| 2026-11-23 | Xong M3 (Keycloak, bảo mật lõi): `CLAUDE.md` thêm lệnh dev (compose có Keycloak, profile `api,dev`, lấy token `mep-dev-cli`), biến `MEP_OIDC_ISSUER`/`MEP_WEB_ORIGIN`/`MEP_CORE_URL`/`MEP_GATEWAY_CLIENT_SECRET`/`KEYCLOAK_PORT`, quy tắc danh tính và quyền, các bẫy mới; `rules/java-backend.md` mô tả luồng JWT → `MepAuthenticationToken` → `TenantContextFilter` và rule `TENANT_SCOPE_ONLY_IN_ENTRY_POINTS`; `rules/testing.md` và agent `mep-test-engineer` thêm `@WithMepUser`, `LocalJwtIssuer`, `MepKeycloak`/`KeycloakIT`, lớp mẫu `@TestComponent`, `MepTestStateReset`; ba điểm chưa chốt mới (gateway thay mặt tenant, bộ hành động của mã quyền, method security cho job worker) | CLAUDE.md, `.claude/CLAUDE.md`, rules, agent | Hết M3 của base: lõi có xác thực và phân quyền thật, công cụ và quy tắc phải nói cùng một điều với code |
| 2026-11-23 | Xong M4 (quy ước Web/API, ADR 0014): `CLAUDE.md` thêm mục "Web/API" (lỗi `ProblemDetail` + `BusinessException`, `BigDecimal` dạng chuỗi và field lạ → 400, `PageQuery`/`CursorQuery`, `ETag`/`If-Match`, `Idempotency-Key`, cấm handler bất đồng bộ, `openapi.json`), hai dòng bảng Lệnh (xem và cập nhật `openapi.json`), đường công khai thêm `/v3/api-docs`, các bẫy mới (đổi tên starter của Spring Boot 4, transaction bao request của `Idempotency-Key` và hệ quả, upload, `@Lob` thành `oid`, Jackson 2 do springdoc 3 kéo vào, `/v3/api-docs` chỉ ở profile `dev`, test `POST` phải có khóa); `rules/java-backend.md` thêm mục Web/API và rule `NO_ASYNC_REQUEST_HANDLING`; `rules/testing.md` thêm `ApiRequests.postJson`, MockMvc đa luồng, hai dòng bảng loại test (lỗi API, hợp đồng); `rules/frontend.md` thêm hợp đồng API; agent `mep-test-engineer` và skill `mep-feature` khớp theo; không thêm điểm chưa chốt mới | CLAUDE.md, `.claude/CLAUDE.md`, rules, agent, skill | Hết M4 của base: mọi API của lõi nói cùng một ngôn ngữ lỗi và hợp đồng, công cụ và quy tắc phải nói cùng một điều với code |
| 2026-11-24 | Đợt sửa sau review cuối M4: `CLAUDE.md` và `rules/java-backend.md`, `rules/testing.md` thêm quy tắc ArchUnit thứ 13 `NO_SPRING_DATA_PAGING_IN_CONTROLLERS` (cấm controller nhận `Pageable`/`Sort`), `If-Match` nhận cả `W/"n"`, lỗi kết nối/timeout của database ra 503 `MEP-API-BUSY`, ba hệ quả mới của `POST` (controller không nuốt lỗi của service, thân phản hồi nhỏ, ETag theo `version` của gốc aggregate); điểm chưa chốt "Gateway gọi lõi thay mặt một tenant" thêm việc `Idempotency-Key` cho `POST` của client dịch vụ | CLAUDE.md, `.claude/CLAUDE.md`, rules | Review toàn nhánh M4 tìm ra ba lỗi Important; tài liệu và rule phải khớp code sau khi sửa |
| 2026-11-24 | M5 task 4 (khung job, ADR 0017): `CLAUDE.md` đổi quy tắc tenant (chỉ profile `worker` đúng một giá trị; lớp ẩn danh, cục bộ và lớp lồng không static đi theo lớp bao ngoài, lớp lồng static phải tự có profile; job qua `WorkerScope`) và thêm bullet job của worker (`@Scheduled` + `@SchedulerLock` + `JobRunner`, `SystemActor`, `plt.job_run`); `rules/java-backend.md` khớp theo (`Clock.tick*`, `@Schedules`, rule tenant); xóa điểm chưa chốt "Method security cho job worker" vì đã chốt ở ADR 0017. Vòng sửa 1 sau review (T4-1, T4-2): `plt.shedlock` đổi sang cột `timestamp` (UTC) nên không còn quy tắc "cùng múi giờ JVM"; `WorkerScope` từ chối mở phạm vi trong transaction và `callGlobal` gỡ tenant ngoài (`TenantContext.callWithoutTenant`, rule `TENANT_SCOPE_ONLY_IN_ENTRY_POINTS` nhận thêm tên này); `error_message` của `job_run` không chứa thông điệp SQL; `lock-at-least-for` cấu hình được; `Ids.newId()` cho id ngoài JPA | CLAUDE.md, `.claude/CLAUDE.md`, rules | Khung job và danh tính hệ thống của worker có thật; quy tắc và điểm chưa chốt phải nói cùng một điều với code |
| 2026-11-25 | M5 task 9 (khung chứng từ, ADR 0017): `CLAUDE.md` bullet vòng đời chứng từ trỏ tới khung (`DocumentEntity` + `DocumentLifecycle`, mã lỗi `MEP-PLT-*`, sửa dòng con bằng `PESSIMISTIC_FORCE_INCREMENT`) và thêm quy tắc ArchUnit `DOCUMENT_TRANSITIONS_ONLY_VIA_LIFECYCLE` vào danh sách do `ArchitectureRulesTest` chặn; `rules/java-backend.md` thêm quy tắc đó và bullet "Chứng từ" ở mục Thực thể JPA; `rules/testing.md` đổi `CommonErrorCodeTest` thành `ErrorCodeCatalogTest` (hai enum, nhóm `API` và `PLT`) và thêm quy tắc mới vào dòng kiến trúc; skill `mep-document` chỉ vào khung thay vì cài lại vòng đời | CLAUDE.md, `.claude/CLAUDE.md`, rules, skill | Khung chứng từ có thật ở `platform`; quy tắc, skill và tên test phải nói cùng một điều với code |
