# ADR 0009: Rào chắn chất lượng tự động trong build

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-22
- **Liên quan:** [kế hoạch base BE + FE](../superpowers/specs/2026-11-22-base-be-fe-design.md) (mốc M1; bảng quyết định ghi số 0016, nhưng ADR đánh số theo thứ tự viết nên là 0009), [ADR 0001](0001-modular-monolith-va-integration-gateway.md) (cơ sở cho enforcer "gateway không phụ thuộc lõi"), [mục 9](../spec/09-kien-truc.md)

## Bối cảnh

Hook trong `.claude/` chỉ nhắc khi một file vừa được ghi, và chỉ có tác dụng trong phiên Claude Code. Người dùng IDE, người viết tay và CI không đi qua hook. CI hiện chưa chặn được gì ngoài ranh giới module (`ModularityTests`) và migration. Các quy tắc bắt buộc của dự án (không `double` cho tiền, `@Profile` cho controller và job, tránh null không kiểm soát, ranh giới giữa các Maven module) vì vậy vẫn dựa vào trí nhớ người viết code.

Mục tiêu của base là mỗi mục tiêu chất lượng có một rào chắn tự động trong build, để vi phạm làm build đỏ đúng chỗ thay vì lọt vào review.

## Quyết định

- **Định dạng:** Spotless với palantir-java-format. `spotless:check` chạy trong `verify`; sửa bằng `spotless:apply`.
- **Null an toàn:** Error Prone + NullAway với `AnnotatedPackages=vn.mep`. Mọi package có `package-info.java` gắn `@NullMarked` (JSpecify); chỗ nào chấp nhận null thì khai báo `@Nullable` rõ ràng.
- **Kiến trúc:** ArchUnit. Các quy tắc là 11 hằng trong lớp `MepArchitectureRules` (gom trong `ALL`), chạy như test thường qua `ArchitectureRulesTest`; mỗi quy tắc có một mẫu vi phạm và một mẫu hợp lệ trong `archfixtures` để quy tắc viết sai (bắt thiếu hoặc bắt nhầm) lộ ra ngay. Gồm:
  - `NO_FLOATING_POINT`: cấm `double`/`float` (cả kiểu hộp `Double`/`Float`) ở field, tham số và kiểu trả về, và cấm gọi hoặc tham chiếu `BigDecimal.doubleValue()`/`floatValue()`;
  - `NO_BIGDECIMAL_FROM_DOUBLE`: cấm `new BigDecimal(double)`, `new BigDecimal(double, MathContext)` và `BigDecimal.valueOf(double)` (xét tham số đầu tiên là `double`; `valueOf(long)` và `valueOf(long, int)` vẫn hợp lệ);
  - `NO_DIVIDE_WITHOUT_SCALE`: `BigDecimal.divide` chỉ dùng dạng `(BigDecimal, int, RoundingMode)`;
  - `NO_SYSTEM_CLOCK`: cấm `now()` của `java.time` khi không truyền `Clock` và cấm `System.currentTimeMillis()` ở mọi nơi; `Clock.systemUTC()`, `Clock.systemDefaultZone()`, `Clock.system(ZoneId)` chỉ được gọi trong lớp `@Configuration` (kể cả qua meta-annotation) để khai báo bean; `System.nanoTime()` vẫn dùng được vì chỉ đo khoảng thời gian;
  - `CONTROLLERS_ONLY_IN_API_PROFILE`: controller phải có `@Profile("api")`;
  - `SCHEDULED_ONLY_IN_WORKER_PROFILE`: lớp có method `@Scheduled` phải có `@Profile("worker")`;
  - `CONTROLLERS_DO_NOT_USE_REPOSITORIES`: controller không phụ thuộc repository Spring Data, lớp gắn `@Repository` (kể cả qua meta-annotation), `JdbcClient`, `JdbcTemplate`, `NamedParameterJdbcTemplate` hay `EntityManager`;
  - `NO_FIELD_INJECTION`: cấm field gắn `@Autowired`, `@Value`, `jakarta.inject.Inject` hay `jakarta.annotation.Resource` (field của `record` được loại trừ vì giá trị đến qua constructor);
  - `TENANT_NOT_FROM_REQUEST`: cấm mọi method và constructor (không chỉ controller) có tham số gắn annotation lấy từ request (`@RequestParam`, `@PathVariable`, `@RequestHeader`, `@CookieValue`, `@MatrixVariable`) mà tên chứa "tenant"; tên lấy từ `value`/`name` của annotation, hoặc từ tên tham số khi annotation không ghi tên (build giữ `-parameters`);
  - `TENANT_SCOPE_ONLY_IN_ENTRY_POINTS` (thêm ở M3, 2026-11-23): mở hoặc đổi phạm vi tenant (`TenantContext.runAs`/`callAs`, kể cả tham chiếu method) chỉ ở chính `TenantContext`, gói `vn.mep.platform.internal.security` (filter bảo mật đặt tenant từ JWT đã kiểm chứng) và lớp gắn `@Profile("worker")` (job tự mở phạm vi cho từng tenant); code khác đổi tenant là cách vượt cách ly dữ liệu (xem [ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md));
  - `POSTING_TARGETS_NOTIFY_CHANGE` (thêm 2026-12-30): lớp cài `DocumentPostingTarget` phải gọi `PlatformApi.notifyChange`, để trang đang mở thấy chứng từ đã ghi sổ;
  - `EVERY_PACKAGE_NULL_MARKED`: mọi gói có `@NullMarked`.

  Ba quy tắc `NO_SYSTEM_CLOCK`, `CONTROLLERS_DO_NOT_USE_REPOSITORIES` và `NO_FIELD_INJECTION` được mở rộng ở M2 so với bản đầu của M1; danh sách trên là bản hiện hành, nguồn là [`MepArchitectureRules`](../../mep-core/src/test/java/vn/mep/MepArchitectureRules.java).

  Test chỉ kiểm classpath của `mep-core` (gồm `mep-contracts`), chưa kiểm `mep-integration`.
- **Ranh giới Maven module:** `maven-enforcer-plugin` với `bannedDependencies` cấm Spring trong `mep-contracts` (Java thuần) và cấm `mep-core` trong `mep-integration` (gateway không phụ thuộc lõi; chỉ dùng chung `mep-contracts`, theo ADR 0001).
- **Tách test:** unit test chạy bằng surefire; test dùng Testcontainers đặt tên `*IT` và chạy bằng failsafe (giai đoạn `integration-test`/`verify`).
- **CI hai job:** `static-and-unit` (`verify -DskipITs`, không cần Docker, báo lỗi nhanh) và `integration` (`verify -DskipUTs`, `needs: static-and-unit`). Lần chạy cũ của cùng nhánh hoặc PR bị hủy khi có commit mới (`concurrency`).
- **Dependabot:** hằng tuần cho `maven` và `github-actions`, gom nhóm `spring`, `static-analysis`, `testing`. Bỏ qua bản minor và major của Spring Boot và Spring Modulith: giữ nhánh 4.1 và 2.1, nâng nhánh có kế hoạch mỗi năm (`CLAUDE.md`). Ecosystem `npm` thêm ở M7 (khi có `mep-web`), `docker` thêm ở M6 (khi có Dockerfile).
- **Độ phủ:** JaCoCo chỉ lập báo cáo, chưa đặt ngưỡng ở M1.

Ngoài phạm vi ADR này: kiểm tra schema bằng catalog PostgreSQL (làm ở M2: `SchemaLintIT`, xem [quy ước database](../db/quy-uoc.md)).

## Hệ quả

- Build chậm hơn: Error Prone chạy cùng trình biên dịch, thêm Spotless và ArchUnit; test tích hợp tách riêng để lượt chạy nhanh (unit) không phải đợi Docker.
- IDE không chạy Error Prone, nên lỗi null chỉ hiện khi build bằng Maven; chạy `./mvnw verify` (hoặc ít nhất `compile`) trước khi đẩy code.
- Toàn bộ code hiện có đổi định dạng một lần khi bật Spotless; commit định dạng nằm riêng và được liệt kê trong `.git-blame-ignore-revs` (GitHub tự dùng; ở máy: `git config blame.ignoreRevsFile .git-blame-ignore-revs`) để `git blame` còn đọc được.
- Hook `.claude` vẫn giữ để báo sớm lúc sửa file; build là chốt chặn cuối, hai nơi không được mâu thuẫn. Thêm hoặc đổi quy tắc ở `MepArchitectureRules` thì xem lại hook và `.claude/rules/`.
- Xem lại ngưỡng JaCoCo khi đã có đủ code nghiệp vụ để số đo có ý nghĩa; đặt ngưỡng là một quyết định mới, viết ADR mới.
