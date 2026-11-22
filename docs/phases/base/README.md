# Base · Nền tảng kỹ thuật BE + FE (trước GĐ 0)

- **Trạng thái:** Đang làm — M2
- **Đặc tả:** [Kế hoạch dựng base BE + FE trước GĐ 0](../../superpowers/specs/2026-11-22-base-be-fe-design.md) (quyết định kỹ thuật, các mốc M1–M8)
- **Module chạm tới:** platform (`plt`, nhân dùng chung), mọi module (`@NullMarked`, quy tắc ArchUnit), `mep-integration`, `mep-contracts`, `mep-web`

## Phạm vi

Mọi cơ chế kỹ thuật dùng chung, làm trước GĐ 0: rào chắn chất lượng trong build, database nền và hạ tầng test, danh tính (Keycloak) và bảo mật, quy ước Web/API, outbox, nhật ký thay đổi, khung chứng từ, vận hành và chịu tải, frontend base. GĐ 0 chỉ còn phần nghiệp vụ. Mỗi mốc là một plan triển khai riêng và kết thúc khi `verify` xanh; đánh dấu `- [x]` ở đây khi mốc đã xong và đã kiểm chứng.

## Việc chính

- [x] M1 · Nền build và chất lượng (BE) — Spotless, Error Prone + NullAway, ArchUnit, surefire/failsafe, JaCoCo, enforcer, CI hai job, Dependabot ([ADR 0009](../../adr/0009-rao-chan-chat-luong-tu-dong.md))
- [ ] M2 · Database nền và hạ tầng test — role DB, migration nền `plt`, kernel thực thể, `SchemaLintIT`, `@MepIntegrationTest`
- [ ] M3 · Danh tính và bảo mật (Keycloak) — OAuth2 resource server, `CurrentUser`/`TenantContext`, `GET /api/me`
- [ ] M4 · Quy ước Web/API — `ProblemDetail`, Jackson, phân trang, `ETag`/`If-Match`, `Idempotency-Key`, `openapi.json`
- [ ] M5 · Cơ chế nghiệp vụ dùng chung — outbox, nhật ký thay đổi, change feed, khung chứng từ, job, `Amounts`
- [ ] M6 · Vận hành và chịu tải — log JSON, tracing, metric, Dockerfile, k6
- [ ] M7 · Frontend base (`mep-web`, làm được từ sau M4) — Angular 22, `mep-ui`, auth, polling, SignalStore
- [ ] M8 · Tài liệu và đồng bộ — ADR, đặc tả + docx, `CLAUDE.md`, rules

## Cổng kiểm tra

- [ ] Cố ý vi phạm từng loại quy tắc → CI đỏ đúng chỗ
- [ ] k6: p95 < 300 ms, lỗi < 0,1% với 500 người dùng hỏi /api/updates mỗi 15 giây

## Bộ số liệu mẫu để qua cổng

Chưa có. Kịch bản k6 đặt ở `perf/k6/` (M6); kết quả đo ghi vào bảng Nhật ký. Kịch bản cố ý vi phạm quy tắc do từng mốc mô tả trong plan của mốc đó.

## Nhật ký

| Ngày | Việc đã làm | Ghi chú |
|---|---|---|
| 2026-11-22 | Duyệt kế hoạch base (design doc) | Keycloak, PrimeNG, NgRx SignalStore |
| 2026-11-22 | Xong M1: `clean verify` xanh với Docker — surefire mep-core 49 test (`ArchitectureRulesTest` 45, `ModularityTests` 4), mep-integration 1, failsafe `SchemaMigrationIT` 2, không test nào bị bỏ qua | Đã cố ý phá từng rào chắn của M1, build đỏ đúng chỗ: Spotless (thụt lề thừa), NullAway (`return null`), `NO_FLOATING_POINT`, `CONTROLLERS_ONLY_IN_API_PROFILE`, `ModularityTests` (`masterdata` → `sales`), enforcer (`spring-core` trong `mep-contracts`); hoàn tác xong build xanh lại. CI và Dependabot mới soát bằng actionlint, chưa chạy trên GitHub (repo chưa có remote). Cổng "cố ý vi phạm từng loại quy tắc" chưa đánh dấu vì các mốc sau còn thêm quy tắc (ví dụ `SchemaLintIT` ở M2) |
