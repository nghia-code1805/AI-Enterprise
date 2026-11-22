# ADR 0009: Rào chắn chất lượng tự động trong build

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-22
- **Liên quan:** [kế hoạch base BE + FE](../superpowers/specs/2026-11-22-base-be-fe-design.md) (mốc M1; bảng quyết định ghi số 0016, nhưng ADR đánh số theo thứ tự viết nên là 0009), [ADR 0005](0005-schema-va-flyway-theo-module.md), [mục 9](../spec/09-kien-truc.md)

## Bối cảnh

Hook trong `.claude/` chỉ nhắc khi một file vừa được ghi, và chỉ có tác dụng trong phiên Claude Code. Người dùng IDE, người viết tay và CI không đi qua hook. CI hiện chưa chặn được gì ngoài ranh giới module (`ModularityTests`) và migration. Các quy tắc bắt buộc của dự án (không `double` cho tiền, `@Profile` cho controller và job, tránh null không kiểm soát, ranh giới giữa các Maven module) vì vậy vẫn dựa vào trí nhớ người viết code.

Mục tiêu của base là mỗi mục tiêu chất lượng có một rào chắn tự động trong build, để vi phạm làm build đỏ đúng chỗ thay vì lọt vào review.

## Quyết định

- **Định dạng:** Spotless với palantir-java-format. `spotless:check` chạy trong `verify`; sửa bằng `spotless:apply`.
- **Null an toàn:** Error Prone + NullAway với `AnnotatedPackages=vn.mep`. Mọi package có `package-info.java` gắn `@NullMarked` (JSpecify); chỗ nào chấp nhận null thì khai báo `@Nullable` rõ ràng.
- **Kiến trúc:** ArchUnit, các quy tắc gom trong lớp `MepArchitectureRules` và chạy như test thường. Gồm: cấm `double`/`float` trong code main; cấm `LocalDate/LocalDateTime/Instant.now()` không qua `Clock`; cấm `new BigDecimal(double)`; `@RestController` phải có `@Profile("api")`; `@Scheduled` phải có `@Profile("worker")`; controller không gọi repository; cấm field injection.
- **Ranh giới Maven module:** `maven-enforcer-plugin` cấm Spring trong `mep-contracts` (Java thuần) và cấm `mep-core` trong `mep-integration` (gateway không phụ thuộc lõi; chỉ dùng chung `mep-contracts`).
- **Tách test:** unit test chạy bằng surefire; test dùng Testcontainers đặt tên `*IT` và chạy bằng failsafe (giai đoạn `integration-test`/`verify`).
- **Độ phủ:** JaCoCo chỉ lập báo cáo, chưa đặt ngưỡng ở M1.

Ngoài phạm vi ADR này: kiểm tra schema bằng catalog PostgreSQL (làm ở M2) và Dependabot; hai việc đó ghi ở mốc của chúng.

## Hệ quả

- Build chậm hơn: Error Prone chạy cùng trình biên dịch, thêm Spotless và ArchUnit; test tích hợp tách riêng để lượt chạy nhanh (unit) không phải đợi Docker.
- IDE không chạy Error Prone, nên lỗi null chỉ hiện khi build bằng Maven; chạy `./mvnw verify` (hoặc ít nhất `compile`) trước khi đẩy code.
- Toàn bộ code hiện có đổi định dạng một lần khi bật Spotless; làm trong một commit riêng để `git blame` còn đọc được.
- Hook `.claude` vẫn giữ để báo sớm lúc sửa file; build là chốt chặn cuối, hai nơi không được mâu thuẫn. Thêm hoặc đổi quy tắc ở `MepArchitectureRules` thì xem lại hook và `.claude/rules/`.
- Xem lại ngưỡng JaCoCo khi đã có đủ code nghiệp vụ để số đo có ý nghĩa; đặt ngưỡng là một quyết định mới, viết ADR mới.
